#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <mutex>
#include <sstream>
#include <string>
#include <thread>
#include <unistd.h>
#include <vector>

#include "llama.h"

#define LOG_TAG "LocalVaultJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr uint32_t GGUF_MAGIC_LE = 0x46554747U; // "GGUF"

constexpr jint STATUS_OK = 0;
constexpr jint STATUS_INVALID_ARG = -2;
constexpr jint STATUS_OUT_OF_MEMORY = -3;
constexpr jint STATUS_FILE_NOT_FOUND = -4;
constexpr jint STATUS_LOAD_FAILED = -5;
constexpr jint STATUS_INFERENCE_FAILED = -6;
constexpr jint STATUS_CANCELLED = -7;

std::mutex g_engine_mutex;
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
bool g_backend_initialized = false;
int32_t g_active_threads = 0;
int32_t g_active_ctx = 0;
std::string g_active_backend = "CPU";
std::string g_chat_template;
std::string g_model_arch;

std::atomic<bool> g_stop_requested{false};
std::atomic<double> g_last_ttft_ms{0.0};
std::atomic<double> g_last_decode_tps{0.0};
std::atomic<int32_t> g_last_token_count{0};

std::string jstring_to_std(JNIEnv* env, jstring jstr) {
    if (!jstr) return {};
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (!chars) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

/**
 * Safely converts standard UTF-8 (including 3-byte Devanagari/Hindi and 4-byte emojis)
 * into a Java jstring using UTF-16 code units + surrogate pairs via NewString().
 * This completely avoids ART CheckJNI aborts from NewStringUTF on non-Modified UTF-8.
 */
jstring utf8_to_jstring_safe(JNIEnv* env, const std::string& utf8) {
    std::vector<jchar> utf16;
    utf16.reserve(utf8.size());

    size_t i = 0;
    const size_t n = utf8.size();
    while (i < n) {
        uint32_t cp = 0;
        const unsigned char b0 = static_cast<unsigned char>(utf8[i]);
        if (b0 < 0x80) {
            cp = b0;
            i += 1;
        } else if ((b0 & 0xE0) == 0xC0 && i + 1 < n) {
            const unsigned char b1 = static_cast<unsigned char>(utf8[i + 1]);
            if ((b1 & 0xC0) == 0x80) {
                cp = ((b0 & 0x1F) << 6) | (b1 & 0x3F);
                i += 2;
            } else {
                cp = 0xFFFD;
                i += 1;
            }
        } else if ((b0 & 0xF0) == 0xE0 && i + 2 < n) {
            const unsigned char b1 = static_cast<unsigned char>(utf8[i + 1]);
            const unsigned char b2 = static_cast<unsigned char>(utf8[i + 2]);
            if ((b1 & 0xC0) == 0x80 && (b2 & 0xC0) == 0x80) {
                cp = ((b0 & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                i += 3;
            } else {
                cp = 0xFFFD;
                i += 1;
            }
        } else if ((b0 & 0xF8) == 0xF0 && i + 3 < n) {
            const unsigned char b1 = static_cast<unsigned char>(utf8[i + 1]);
            const unsigned char b2 = static_cast<unsigned char>(utf8[i + 2]);
            const unsigned char b3 = static_cast<unsigned char>(utf8[i + 3]);
            if ((b1 & 0xC0) == 0x80 && (b2 & 0xC0) == 0x80 && (b3 & 0xC0) == 0x80) {
                cp = ((b0 & 0x07) << 18) | ((b1 & 0x3F) << 12) | ((b2 & 0x3F) << 6) | (b3 & 0x3F);
                i += 4;
            } else {
                cp = 0xFFFD;
                i += 1;
            }
        } else {
            cp = 0xFFFD;
            i += 1;
        }

        if (cp <= 0xFFFF) {
            utf16.push_back(static_cast<jchar>(cp));
        } else if (cp <= 0x10FFFF) {
            cp -= 0x10000;
            utf16.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
            utf16.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        } else {
            utf16.push_back(static_cast<jchar>(0xFFFD));
        }
    }

    return env->NewString(utf16.data(), static_cast<jsize>(utf16.size()));
}

/**
 * Returns the byte length of the longest complete UTF-8 prefix in `buf`.
 * Incomplete trailing multi-byte sequences stay buffered for the next token.
 */
size_t find_complete_utf8_prefix_len(const std::string& buf) {
    const size_t n = buf.size();
    if (n == 0) return 0;

    // Inspect up to the last 3 bytes for an incomplete lead byte.
    size_t back = 0;
    while (back < n && back < 4) {
        const unsigned char c = static_cast<unsigned char>(buf[n - 1 - back]);
        if ((c & 0x80) == 0) {
            return n; // ASCII terminates cleanly
        }
        if ((c & 0xC0) == 0xC0) {
            const size_t needed = (c >= 0xF0) ? 4 : (c >= 0xE0) ? 3 : 2;
            const size_t available = back + 1;
            return (available >= needed) ? n : (n - available);
        }
        back++;
    }
    return n;
}

bool verify_gguf_magic(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in.is_open()) return false;
    uint32_t magic = 0;
    in.read(reinterpret_cast<char*>(&magic), sizeof(magic));
    return in.gcount() == sizeof(magic) && magic == GGUF_MAGIC_LE;
}

int32_t compute_optimal_threads(int32_t requested) {
    const unsigned int hw = std::thread::hardware_concurrency();
    const int32_t cores = hw > 0 ? static_cast<int32_t>(hw) : 4;
    const int32_t auto_cap = std::min(4, std::max(1, cores / 2));
    if (requested <= 0) return auto_cap;
    return std::max(1, std::min(requested, 6));
}

int64_t read_mem_total_bytes() {
    std::ifstream meminfo("/proc/meminfo");
    if (!meminfo.is_open()) return 0;
    std::string key;
    int64_t kb = 0;
    std::string unit;
    while (meminfo >> key >> kb >> unit) {
        if (key == "MemTotal:") {
            return kb * 1024LL;
        }
    }
    return 0;
}

int64_t read_process_rss_bytes() {
    std::ifstream statm("/proc/self/statm");
    if (!statm.is_open()) return 0;
    long size_pages = 0;
    long rss_pages = 0;
    statm >> size_pages >> rss_pages;
    const long page_size = sysconf(_SC_PAGESIZE);
    return (rss_pages > 0 && page_size > 0) ? static_cast<int64_t>(rss_pages) * static_cast<int64_t>(page_size) : 0;
}

int64_t read_mem_available_bytes() {
    std::ifstream meminfo("/proc/meminfo");
    if (!meminfo.is_open()) return 0;
    std::string key;
    int64_t kb = 0;
    std::string unit;
    while (meminfo >> key >> kb >> unit) {
        if (key == "MemAvailable:") {
            return kb * 1024LL;
        }
    }
    return 0;
}

std::string read_model_meta_string(const llama_model* model, const char* key) {
    if (!model) return {};
    int32_t len = llama_model_meta_val_str(model, key, nullptr, 0);
    if (len <= 0) return {};
    std::string out(static_cast<size_t>(len) + 1, '\0');
    int32_t written = llama_model_meta_val_str(model, key, out.data(), out.size());
    if (written <= 0) return {};
    out.resize(static_cast<size_t>(written));
    return out;
}

void unload_locked() {
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_chat_template.clear();
    g_model_arch.clear();
    g_active_threads = 0;
    g_active_ctx = 0;
    g_active_backend = "CPU";
}

std::string apply_chat_template_safe(
    const std::string& system_prompt,
    const std::string& user_prompt
) {
    std::vector<llama_chat_message> messages;
    if (!system_prompt.empty()) {
        messages.push_back({"system", system_prompt.c_str()});
    }
    messages.push_back({"user", user_prompt.c_str()});

    const char* tmpl = g_chat_template.empty() ? nullptr : g_chat_template.c_str();
    if (tmpl != nullptr) {
        int32_t needed = llama_chat_apply_template(
            tmpl,
            messages.data(),
            messages.size(),
            true,
            nullptr,
            0
        );
        if (needed > 0) {
            std::string formatted(static_cast<size_t>(needed) + 1, '\0');
            int32_t written = llama_chat_apply_template(
                tmpl,
                messages.data(),
                messages.size(),
                true,
                formatted.data(),
                static_cast<int32_t>(formatted.size())
            );
            if (written > 0) {
                formatted.resize(static_cast<size_t>(written));
                return formatted;
            }
        }
    }

    // Architecture-aware fallback when GGUF omits tokenizer.chat_template
    std::ostringstream oss;
    if (g_model_arch.find("gemma") != std::string::npos) {
        if (!system_prompt.empty()) {
            oss << "<start_of_turn>user\n" << system_prompt << "\n\n" << user_prompt << "<end_of_turn>\n<start_of_turn>model\n";
        } else {
            oss << "<start_of_turn>user\n" << user_prompt << "<end_of_turn>\n<start_of_turn>model\n";
        }
    } else if (g_model_arch.find("llama") != std::string::npos) {
        oss << "<|begin_of_text|>";
        if (!system_prompt.empty()) {
            oss << "<|start_header_id|>system<|end_header_id|>\n\n" << system_prompt << "<|eot_id|>";
        }
        oss << "<|start_header_id|>user<|end_header_id|>\n\n" << user_prompt << "<|eot_id|><|start_header_id|>assistant<|end_header_id|>\n\n";
    } else if (g_model_arch.find("phi") != std::string::npos) {
        if (!system_prompt.empty()) {
            oss << "<|system|>\n" << system_prompt << "<|end|>\n";
        }
        oss << "<|user|>\n" << user_prompt << "<|end|>\n<|assistant|>\n";
    } else {
        // ChatML default (Qwen2.5, Mistral-ChatML, Hermes, Dolphin, etc.)
        if (!system_prompt.empty()) {
            oss << "<|im_start|>system\n" << system_prompt << "<|im_end|>\n";
        }
        oss << "<|im_start|>user\n" << user_prompt << "<|im_end|>\n<|im_start|>assistant\n";
    }
    return oss.str();
}

void emit_error(JNIEnv* env, jobject callback, jmethodID on_error, const std::string& msg) {
    if (!callback || !on_error) return;
    jstring jmsg = utf8_to_jstring_safe(env, msg);
    if (!jmsg) return;
    env->CallVoidMethod(callback, on_error, jmsg);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }
    env->DeleteLocalRef(jmsg);
}

void emit_token(JNIEnv* env, jobject callback, jmethodID on_token, const std::string& chunk) {
    if (!callback || !on_token || chunk.empty()) return;
    jstring jtok = utf8_to_jstring_safe(env, chunk);
    if (!jtok) return;
    env->CallVoidMethod(callback, on_token, jtok);
    if (env->ExceptionCheck()) {
        LOGW("Kotlin onToken callback threw exception; clearing and aborting stream");
        env->ExceptionClear();
        g_stop_requested.store(true, std::memory_order_relaxed);
    }
    env->DeleteLocalRef(jtok);
}

} // namespace

extern "C" {

static bool try_load_model_and_context(
    const std::string& path,
    bool use_mmap,
    int32_t n_gpu_layers,
    uint32_t effective_ctx,
    int32_t effective_threads
) {
    llama_model_params mparams = llama_model_default_params();
    mparams.use_mmap = use_mmap;
    mparams.use_mlock = false; // Never pin pages on mobile Android devices.
    mparams.n_gpu_layers = n_gpu_layers;

    LOGI("Loading GGUF model: %s (use_mmap=%d, n_gpu_layers=%d)",
         path.c_str(), use_mmap ? 1 : 0, n_gpu_layers);
    g_model = llama_model_load_from_file(path.c_str(), mparams);
    if (!g_model) {
        LOGW("llama_model_load_from_file failed (use_mmap=%d, n_gpu_layers=%d)",
             use_mmap ? 1 : 0, n_gpu_layers);
        return false;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = effective_ctx;
    cparams.n_batch = std::min(256u, effective_ctx);
    cparams.n_threads = effective_threads;
    cparams.n_threads_batch = effective_threads;
    cparams.type_k = GGML_TYPE_Q8_0;
    cparams.type_v = GGML_TYPE_Q8_0;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        LOGW("llama_init_from_model failed (use_mmap=%d, n_gpu_layers=%d, ctx=%u, threads=%d)",
             use_mmap ? 1 : 0, n_gpu_layers, effective_ctx, effective_threads);
        unload_locked();
        return false;
    }
    return true;
}

JNIEXPORT jint JNICALL
Java_com_example_core_nativebridge_LlamaEngine_nativeInitModel(
    JNIEnv* env,
    jobject /* thiz */,
    jstring modelPath,
    jint nCtx,
    jint nThreads,
    jboolean useMmap,
    jboolean useVulkanGpu
) {
    const std::string path = jstring_to_std(env, modelPath);
    if (path.empty()) return STATUS_INVALID_ARG;

    if (!verify_gguf_magic(path)) {
        LOGE("Invalid or missing GGUF file: %s", path.c_str());
        return STATUS_FILE_NOT_FOUND;
    }

    std::lock_guard<std::mutex> lock(g_engine_mutex);
    g_stop_requested.store(true, std::memory_order_relaxed);
    unload_locked();
    g_stop_requested.store(false, std::memory_order_relaxed);

    if (!g_backend_initialized) {
        llama_backend_init();
        g_backend_initialized = true;
    }

    const int32_t effective_threads = compute_optimal_threads(nThreads);
    constexpr int64_t GIB = 1024LL * 1024LL * 1024LL;
    const int64_t total_bytes = read_mem_total_bytes();
    const uint32_t device_ctx_cap = (total_bytes >= 11LL * GIB) ? 4096u : 2048u;
    uint32_t effective_ctx = static_cast<uint32_t>(
        std::max(512, std::min(static_cast<int>(nCtx), static_cast<int>(device_ctx_cap)))
    );

    // Native pre-flight RAM guardrail: step down context if MemAvailable is tight.
    const int64_t avail_bytes = read_mem_available_bytes();
    if (avail_bytes > 0) {
        if (avail_bytes < (2LL * GIB) && effective_ctx > 1024u) {
            LOGW("Low MemAvailable (%.1f GB); stepping down n_ctx %u -> 1024",
                 avail_bytes / double(GIB), effective_ctx);
            effective_ctx = 1024u;
        }
        if (avail_bytes < static_cast<int64_t>(1.2 * double(GIB)) && effective_ctx > 512u) {
            LOGW("Very low MemAvailable (%.1f GB); stepping down n_ctx %u -> 512",
                 avail_bytes / double(GIB), effective_ctx);
            effective_ctx = 512u;
        }
    }

    const bool prefer_mmap = (useMmap == JNI_TRUE);
    bool want_vulkan = (useVulkanGpu == JNI_TRUE);
    std::string chosen_backend = "CPU";

#if defined(LOCALVAULT_HAS_VULKAN)
    if (want_vulkan) {
        if (try_load_model_and_context(path, prefer_mmap, 99, effective_ctx, effective_threads)) {
            chosen_backend = prefer_mmap ? "Vulkan" : "Vulkan (no-mmap)";
        } else if (prefer_mmap && try_load_model_and_context(path, false, 99, effective_ctx, effective_threads)) {
            chosen_backend = "Vulkan (no-mmap fallback)";
        } else {
            LOGW("Vulkan backend failed; falling back automatically to CPU (n_gpu_layers=0).");
            chosen_backend = "Vulkan->CPU fallback";
        }
    }
#else
    if (want_vulkan) {
        LOGI("Vulkan requested but binary was built CPU-only for portability; using CPU.");
        chosen_backend = "CPU (Vulkan unavailable in build)";
    }
#endif

    // Universal CPU fallback with automatic use_mmap=true -> use_mmap=false retry
    if (!g_model || !g_ctx) {
        if (try_load_model_and_context(path, prefer_mmap, 0, effective_ctx, effective_threads)) {
            if (chosen_backend == "CPU" && !prefer_mmap) chosen_backend = "CPU (no-mmap)";
        } else if (prefer_mmap) {
            LOGW("mmap load failed for %s; retrying with use_mmap=false", path.c_str());
            if (try_load_model_and_context(path, false, 0, effective_ctx, effective_threads)) {
                chosen_backend = (want_vulkan ? "Vulkan->CPU (no-mmap fallback)" : "CPU (no-mmap fallback)");
            } else {
                LOGE("All load attempts failed (mmap + no-mmap) for %s", path.c_str());
                return STATUS_LOAD_FAILED;
            }
        } else {
            LOGE("Model load failed for %s", path.c_str());
            return STATUS_LOAD_FAILED;
        }
    }

    g_active_threads = effective_threads;
    g_active_ctx = static_cast<int32_t>(effective_ctx);
    g_active_backend = chosen_backend;
    g_chat_template = read_model_meta_string(g_model, "tokenizer.chat_template");
    g_model_arch = read_model_meta_string(g_model, "general.architecture");

    LOGI("Model ready (arch=%s, backend=%s, ctx=%d, threads=%d, has_template=%d)",
         g_model_arch.c_str(), g_active_backend.c_str(), g_active_ctx, g_active_threads,
         g_chat_template.empty() ? 0 : 1);
    return STATUS_OK;
}

JNIEXPORT jstring JNICALL
Java_com_example_core_nativebridge_LlamaEngine_nativeGetActiveBackend(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    return utf8_to_jstring_safe(env, g_active_backend);
}

JNIEXPORT void JNICALL
Java_com_example_core_nativebridge_LlamaEngine_nativeGenerateStream(
    JNIEnv* env,
    jobject /* thiz */,
    jstring prompt,
    jstring systemPrompt,
    jfloat temperature,
    jfloat topP,
    jint maxTokens,
    jobject callback
) {
    jclass cb_class = env->GetObjectClass(callback);
    jmethodID on_token = env->GetMethodID(cb_class, "onToken", "(Ljava/lang/String;)V");
    jmethodID on_complete = env->GetMethodID(cb_class, "onComplete", "()V");
    jmethodID on_error = env->GetMethodID(cb_class, "onError", "(Ljava/lang/String;)V");
    if (!on_token || !on_complete || !on_error) {
        LOGE("Missing callback methods on LlamaStreamCallback");
        return;
    }

    const std::string user_prompt = jstring_to_std(env, prompt);
    const std::string sys_prompt = jstring_to_std(env, systemPrompt);

    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (!g_model || !g_ctx) {
        emit_error(env, callback, on_error, "No model is loaded in native memory.");
        return;
    }

    g_stop_requested.store(false, std::memory_order_relaxed);
    const auto t_start = std::chrono::steady_clock::now();

    const std::string formatted = apply_chat_template_safe(sys_prompt, user_prompt);
    const llama_vocab* vocab = llama_model_get_vocab(g_model);

    const int n_max_prompt = static_cast<int>(formatted.size()) + 32;
    std::vector<llama_token> tokens(static_cast<size_t>(n_max_prompt));
    const int n_prompt = llama_tokenize(
        vocab,
        formatted.c_str(),
        static_cast<int>(formatted.size()),
        tokens.data(),
        static_cast<int>(tokens.size()),
        true,
        true
    );
    if (n_prompt <= 0) {
        emit_error(env, callback, on_error, "Failed to tokenize prompt for loaded GGUF model.");
        return;
    }
    tokens.resize(static_cast<size_t>(n_prompt));

    // Clear KV cache cleanly using the current llama.cpp memory API.
    llama_memory_clear(llama_get_memory(g_ctx), true);

    llama_batch prompt_batch = llama_batch_get_one(tokens.data(), n_prompt);
    if (llama_decode(g_ctx, prompt_batch) != 0) {
        emit_error(env, callback, on_error, "llama_decode failed during prompt prefill (prompt may exceed n_ctx).");
        return;
    }

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler* smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(64, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(std::clamp(static_cast<float>(topP), 0.1f, 1.0f), 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(std::max(0.05f, static_cast<float>(temperature))));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string utf8_buffer;
    bool got_first_token = false;
    int32_t generated_count = 0;
    const int32_t limit = std::max(1, std::min(static_cast<int>(maxTokens), g_active_ctx));
    auto t_decode_start = t_start;

    for (int32_t i = 0; i < limit; ++i) {
        if (g_stop_requested.load(std::memory_order_relaxed)) {
            break;
        }

        const llama_token next_tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, next_tok)) {
            break;
        }

        if (!got_first_token) {
            got_first_token = true;
            t_decode_start = std::chrono::steady_clock::now();
            const double ttft = std::chrono::duration<double, std::milli>(t_decode_start - t_start).count();
            g_last_ttft_ms.store(ttft, std::memory_order_relaxed);
        }

        char piece[256];
        const int n_piece = llama_token_to_piece(vocab, next_tok, piece, sizeof(piece), 0, false);
        if (n_piece > 0) {
            utf8_buffer.append(piece, static_cast<size_t>(n_piece));
            const size_t safe_len = find_complete_utf8_prefix_len(utf8_buffer);
            if (safe_len > 0) {
                emit_token(env, callback, on_token, utf8_buffer.substr(0, safe_len));
                utf8_buffer.erase(0, safe_len);
            }
        }
        generated_count++;

        llama_token tok_copy = next_tok;
        llama_batch next_batch = llama_batch_get_one(&tok_copy, 1);
        if (llama_decode(g_ctx, next_batch) != 0) {
            llama_sampler_free(smpl);
            emit_error(env, callback, on_error, "llama_decode failed during token generation.");
            return;
        }
    }

    // Flush any remaining buffered bytes cleanly (safe UTF-8 replacement if truncated).
    if (!utf8_buffer.empty()) {
        emit_token(env, callback, on_token, utf8_buffer);
        utf8_buffer.clear();
    }

    const auto t_end = std::chrono::steady_clock::now();
    const double decode_sec = std::chrono::duration<double>(t_end - t_decode_start).count();
    const double tps = (decode_sec > 0.01 && generated_count > 0) ? (generated_count / decode_sec) : 0.0;
    g_last_decode_tps.store(tps, std::memory_order_relaxed);
    g_last_token_count.store(generated_count, std::memory_order_relaxed);

    llama_sampler_free(smpl);
    env->CallVoidMethod(callback, on_complete);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }
    env->DeleteLocalRef(cb_class);
}

JNIEXPORT void JNICALL
Java_com_example_core_nativebridge_LlamaEngine_nativeStopGeneration(JNIEnv*, jobject) {
    g_stop_requested.store(true, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
Java_com_example_core_nativebridge_LlamaEngine_nativeUnload(JNIEnv*, jobject) {
    g_stop_requested.store(true, std::memory_order_relaxed);
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    unload_locked();
}

JNIEXPORT jboolean JNICALL
Java_com_example_core_nativebridge_LlamaEngine_nativeIsModelLoaded(JNIEnv*, jobject) {
    return (g_model != nullptr && g_ctx != nullptr) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jdoubleArray JNICALL
Java_com_example_core_nativebridge_LlamaEngine_nativeGetMetrics(JNIEnv* env, jobject) {
    // [rssBytes, activeThreads, ttftMs, decodeTps, lastTokenCount, activeCtx]
    jdoubleArray out = env->NewDoubleArray(6);
    if (!out) return nullptr;
    jdouble vals[6] = {
        static_cast<jdouble>(read_process_rss_bytes()),
        static_cast<jdouble>(g_active_threads),
        g_last_ttft_ms.load(std::memory_order_relaxed),
        g_last_decode_tps.load(std::memory_order_relaxed),
        static_cast<jdouble>(g_last_token_count.load(std::memory_order_relaxed)),
        static_cast<jdouble>(g_active_ctx),
    };
    env->SetDoubleArrayRegion(out, 0, 6, vals);
    return out;
}

JNIEXPORT jint JNICALL
Java_com_example_core_nativebridge_LlamaEngine_nativeBenchmark(
    JNIEnv*,
    jobject,
    jint prefillTokens,
    jint decodeTokens
) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (!g_model || !g_ctx) return STATUS_LOAD_FAILED;
    g_stop_requested.store(false, std::memory_order_relaxed);

    llama_memory_clear(llama_get_memory(g_ctx), true);
    const int n_p = std::max(8, std::min(static_cast<int>(prefillTokens), 256));
    std::vector<llama_token> prompt(static_cast<size_t>(n_p), 1);

    const auto t0 = std::chrono::steady_clock::now();
    llama_batch pbatch = llama_batch_get_one(prompt.data(), n_p);
    if (llama_decode(g_ctx, pbatch) != 0) return STATUS_INFERENCE_FAILED;
    const auto t1 = std::chrono::steady_clock::now();
    g_last_ttft_ms.store(std::chrono::duration<double, std::milli>(t1 - t0).count(), std::memory_order_relaxed);

    const int n_d = std::max(8, std::min(static_cast<int>(decodeTokens), 128));
    llama_token tok = 1;
    const auto t2 = std::chrono::steady_clock::now();
    for (int i = 0; i < n_d; ++i) {
        if (g_stop_requested.load(std::memory_order_relaxed)) return STATUS_CANCELLED;
        llama_batch dbatch = llama_batch_get_one(&tok, 1);
        if (llama_decode(g_ctx, dbatch) != 0) return STATUS_INFERENCE_FAILED;
    }
    const auto t3 = std::chrono::steady_clock::now();
    const double dsec = std::chrono::duration<double>(t3 - t2).count();
    g_last_decode_tps.store(dsec > 0.0 ? (n_d / dsec) : 0.0, std::memory_order_relaxed);
    g_last_token_count.store(n_d, std::memory_order_relaxed);
    return STATUS_OK;
}

} // extern "C"
