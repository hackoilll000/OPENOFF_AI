#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cctype>
#include <cstdint>
#include <cstring>
#include <deque>
#include <fstream>
#include <mutex>
#include <sstream>
#include <string>
#include <sys/stat.h>
#include <thread>
#include <unistd.h>
#include <vector>

#include "llama.h"

#if defined(LOCALVAULT_HAS_MTMD)
#  include "mtmd.h"
#elif defined(LOCALVAULT_HAS_CLIP)
#  include "clip.h"
#endif

#if defined(LOCALVAULT_ENGINE_LEGACY)
#  define LV_NS legacy
#  define LV_LOG_TAG "LocalVaultLegacy"
#  define LV_ENGINE_LABEL "LEGACY"
#  define LV_JNI_FN(name) Java_com_example_core_nativebridge_LlamaLegacyBridge_##name
#else
#  define LV_NS latest
#  define LV_LOG_TAG "LocalVaultLlama"
#  define LV_ENGINE_LABEL "UNIFIED"
#  define LV_JNI_FN(name) Java_com_example_core_nativebridge_LlamaLatestBridge_##name
#endif

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LV_LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LV_LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LV_LOG_TAG, __VA_ARGS__)

namespace localvault::LV_NS {

constexpr uint32_t GGUF_MAGIC_LE = 0x46554747U; // "GGUF"
constexpr size_t MAX_ERROR_LOG_BYTES = 8192;
constexpr size_t LOG_RING_CAPACITY = 64;

constexpr jint STATUS_OK = 0;
constexpr jint STATUS_INVALID_ARG = -2;
constexpr jint STATUS_OUT_OF_MEMORY = -3;
constexpr jint STATUS_FILE_NOT_FOUND = -4;
constexpr jint STATUS_LOAD_FAILED = -5;
constexpr jint STATUS_INFERENCE_FAILED = -6;
constexpr jint STATUS_CANCELLED = -7;
constexpr jint STATUS_UNSUPPORTED_MODEL = -8;

std::mutex g_engine_mutex;
std::mutex g_log_mutex;
std::string g_last_native_error;
std::deque<std::string> g_log_ring_buffer;

llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
#if defined(LOCALVAULT_HAS_MTMD)
mtmd_context* g_mtmd_ctx = nullptr;
#elif defined(LOCALVAULT_HAS_CLIP)
clip_ctx* g_clip_ctx = nullptr;
#endif
bool g_backend_initialized = false;
bool g_is_embedding_mode = false;
bool g_has_vision_projector = false;
int32_t g_active_threads = 0;
int32_t g_active_ctx = 0;
std::string g_active_backend = "CPU";
std::string g_chat_template;
std::string g_model_arch;
std::string g_paired_mmproj_path;

std::atomic<bool> g_stop_requested{false};
std::atomic<double> g_last_ttft_ms{0.0};
std::atomic<double> g_last_decode_tps{0.0};
std::atomic<int32_t> g_last_token_count{0};

void append_ring_line_locked(const char* level_tag, const char* text) {
    if (!text || !text[0]) return;
    std::string line(text);
    while (!line.empty() && (line.back() == '\n' || line.back() == '\r')) {
        line.pop_back();
    }
    if (line.empty()) return;
    std::string tagged = std::string("[") + level_tag + "] " + line;
    g_log_ring_buffer.push_back(std::move(tagged));
    while (g_log_ring_buffer.size() > LOG_RING_CAPACITY) {
        g_log_ring_buffer.pop_front();
    }
}

void clear_native_error_log() {
    std::lock_guard<std::mutex> lk(g_log_mutex);
    g_last_native_error.clear();
}

void append_native_error_line(const char* text) {
    if (!text || !text[0]) return;
    std::lock_guard<std::mutex> lk(g_log_mutex);
    append_ring_line_locked("ERR", text);
    if (!g_last_native_error.empty() && g_last_native_error.back() != '\n') {
        g_last_native_error.push_back('\n');
    }
    g_last_native_error.append(text);
    if (g_last_native_error.size() > MAX_ERROR_LOG_BYTES) {
        g_last_native_error.erase(0, g_last_native_error.size() - MAX_ERROR_LOG_BYTES);
    }
}

std::string get_native_error_log() {
    std::lock_guard<std::mutex> lk(g_log_mutex);
    return g_last_native_error;
}

std::string get_ring_buffer_dump() {
    std::lock_guard<std::mutex> lk(g_log_mutex);
    std::ostringstream oss;
    for (const auto& entry : g_log_ring_buffer) {
        oss << entry << '\n';
    }
    return oss.str();
}

void native_llama_log_callback(ggml_log_level level, const char* text, void* /* user_data */) {
    if (!text || !text[0]) return;
    if (level == GGML_LOG_LEVEL_ERROR) {
        __android_log_print(ANDROID_LOG_ERROR, "llama", "%s", text);
        __android_log_print(ANDROID_LOG_ERROR, LV_LOG_TAG, "%s", text);
        append_native_error_line(text);
    } else if (level == GGML_LOG_LEVEL_WARN) {
        __android_log_print(ANDROID_LOG_WARN, "llama", "%s", text);
        __android_log_print(ANDROID_LOG_WARN, LV_LOG_TAG, "%s", text);
        {
            std::lock_guard<std::mutex> lk(g_log_mutex);
            append_ring_line_locked("WARN", text);
        }
        if (std::strstr(text, "failed") ||
            std::strstr(text, "invalid") ||
            std::strstr(text, "error") ||
            std::strstr(text, "unsupported") ||
            std::strstr(text, "unknown") ||
            std::strstr(text, "mismatch") ||
            std::strstr(text, "out of memory") ||
            std::strstr(text, "mmproj") ||
            std::strstr(text, "clip")) {
            append_native_error_line(text);
        }
    } else if (level == GGML_LOG_LEVEL_INFO) {
        if (std::strstr(text, "llama_model_load") ||
            std::strstr(text, "llm_load_tensors") ||
            std::strstr(text, "arch") ||
            std::strstr(text, "n_ctx") ||
            std::strstr(text, "mmap") ||
            std::strstr(text, "vulkan") ||
            std::strstr(text, "memory")) {
            __android_log_print(ANDROID_LOG_INFO, LV_LOG_TAG, "%s", text);
            std::lock_guard<std::mutex> lk(g_log_mutex);
            append_ring_line_locked("INFO", text);
        }
    }
}

std::string to_lower_copy(std::string s) {
    std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return s;
}

inline void compat_model_free(llama_model* model) {
#if defined(LOCALVAULT_ENGINE_LEGACY)
    llama_free_model(model);
#else
    llama_model_free(model);
#endif
}

inline llama_model* compat_load_model(const char* path, llama_model_params params) {
#if defined(LOCALVAULT_ENGINE_LEGACY)
    return llama_load_model_from_file(path, params);
#else
    return llama_model_load_from_file(path, params);
#endif
}

inline llama_context* compat_new_context(llama_model* model, llama_context_params params) {
#if defined(LOCALVAULT_ENGINE_LEGACY)
    return llama_new_context_with_model(model, params);
#else
    return llama_init_from_model(model, params);
#endif
}

inline void compat_clear_memory(llama_context* ctx) {
#if defined(LOCALVAULT_ENGINE_LEGACY)
    llama_kv_cache_clear(ctx);
#else
    llama_memory_clear(llama_get_memory(ctx), true);
#endif
}

inline bool compat_is_eog(const llama_model* model, llama_token tok) {
#if defined(LOCALVAULT_ENGINE_LEGACY)
    return llama_token_is_eog(model, tok);
#else
    return llama_vocab_is_eog(llama_model_get_vocab(model), tok);
#endif
}

inline int compat_tokenize(
    const llama_model* model,
    const char* text,
    int text_len,
    llama_token* tokens,
    int n_tokens_max
) {
#if defined(LOCALVAULT_ENGINE_LEGACY)
    return llama_tokenize(model, text, text_len, tokens, n_tokens_max, true, true);
#else
    return llama_tokenize(llama_model_get_vocab(model), text, text_len, tokens, n_tokens_max, true, true);
#endif
}

inline int compat_token_to_piece(const llama_model* model, llama_token tok, char* buf, int length) {
#if defined(LOCALVAULT_ENGINE_LEGACY)
    return llama_token_to_piece(model, tok, buf, length, 0, false);
#else
    return llama_token_to_piece(llama_model_get_vocab(model), tok, buf, length, 0, false);
#endif
}

std::string jstring_to_std(JNIEnv* env, jstring jstr) {
    if (!jstr) return {};
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (!chars) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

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

size_t find_complete_utf8_prefix_len(const std::string& buf) {
    const size_t n = buf.size();
    if (n == 0) return 0;
    size_t back = 0;
    while (back < n && back < 4) {
        const unsigned char c = static_cast<unsigned char>(buf[n - 1 - back]);
        if ((c & 0x80) == 0) return n;
        if ((c & 0xC0) == 0xC0) {
            const size_t needed = (c >= 0xF0) ? 4 : (c >= 0xE0) ? 3 : 2;
            const size_t available = back + 1;
            return (available >= needed) ? n : (n - available);
        }
        back++;
    }
    return n;
}

bool read_gguf_magic_and_version(const std::string& path, uint32_t& out_version, uint64_t& out_tensor_count) {
    std::ifstream in(path, std::ios::binary);
    if (!in.is_open()) return false;
    uint32_t magic = 0;
    uint32_t version = 0;
    in.read(reinterpret_cast<char*>(&magic), sizeof(magic));
    in.read(reinterpret_cast<char*>(&version), sizeof(version));
    if (in.gcount() != sizeof(version) || magic != GGUF_MAGIC_LE) return false;
    out_version = version;
    if (version == 1) {
        uint32_t tc = 0;
        in.read(reinterpret_cast<char*>(&tc), sizeof(tc));
        out_tensor_count = tc;
    } else if (version == 2 || version == 3) {
        uint64_t tc = 0;
        in.read(reinterpret_cast<char*>(&tc), sizeof(tc));
        out_tensor_count = tc;
    } else {
        out_tensor_count = 0;
    }
    return true;
}

int32_t compute_optimal_threads(int32_t requested) {
    const unsigned int hw = std::thread::hardware_concurrency();
    const int32_t cores = hw > 0 ? static_cast<int32_t>(hw) : 4;
    const int32_t auto_cap = std::min(4, std::max(1, cores / 2));
    if (requested <= 0) return auto_cap;
    return std::max(1, std::min(requested, 6));
}

int64_t read_mem_kv_bytes(const char* target_key) {
    std::ifstream meminfo("/proc/meminfo");
    if (!meminfo.is_open()) return 0;
    std::string key;
    int64_t kb = 0;
    std::string unit;
    while (meminfo >> key >> kb >> unit) {
        if (key == target_key) return kb * 1024LL;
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

void unload_projector_locked() {
#if defined(LOCALVAULT_HAS_MTMD)
    if (g_mtmd_ctx) {
        mtmd_free(g_mtmd_ctx);
        g_mtmd_ctx = nullptr;
    }
#elif defined(LOCALVAULT_HAS_CLIP)
    if (g_clip_ctx) {
        clip_free(g_clip_ctx);
        g_clip_ctx = nullptr;
    }
#endif
    g_has_vision_projector = false;
    g_paired_mmproj_path.clear();
}

void unload_locked() {
    unload_projector_locked();
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        compat_model_free(g_model);
        g_model = nullptr;
    }
    g_chat_template.clear();
    g_model_arch.clear();
    g_is_embedding_mode = false;
    g_active_threads = 0;
    g_active_ctx = 0;
    g_active_backend = "CPU";
}

bool try_load_projector_locked(const std::string& mmproj_path, bool use_gpu, int32_t threads) {
    if (mmproj_path.empty() || !g_model) return false;
    unload_projector_locked();
#if defined(LOCALVAULT_HAS_MTMD)
    mtmd_context_params mp = mtmd_context_params_default();
    mp.use_gpu = use_gpu;
    mp.print_timings = false;
    mp.n_threads = std::max(1, threads);
    mp.verbosity = GGML_LOG_LEVEL_WARN;
    LOGI("[%s] Loading multimodal projector via mtmd_init_from_file: %s", LV_ENGINE_LABEL, mmproj_path.c_str());
    g_mtmd_ctx = mtmd_init_from_file(mmproj_path.c_str(), g_model, mp);
    if (!g_mtmd_ctx) {
        append_native_error_line("mtmd_init_from_file failed for vision projector.");
        return false;
    }
    g_has_vision_projector = true;
    g_paired_mmproj_path = mmproj_path;
    return true;
#elif defined(LOCALVAULT_HAS_CLIP)
    LOGI("[%s] Loading vision projector via clip_model_load: %s", LV_ENGINE_LABEL, mmproj_path.c_str());
    g_clip_ctx = clip_model_load(mmproj_path.c_str(), /* verbosity */ 1);
    if (!g_clip_ctx) {
        append_native_error_line("clip_model_load failed for vision projector.");
        return false;
    }
    g_has_vision_projector = true;
    g_paired_mmproj_path = mmproj_path;
    return true;
#else
    append_native_error_line("Vision projector provided, but this native build does not include mtmd/clip support.");
    return false;
#endif
}

std::string apply_chat_template_safe(const std::string& system_prompt, const std::string& user_prompt) {
    std::vector<llama_chat_message> messages;
    if (!system_prompt.empty()) {
        messages.push_back({"system", system_prompt.c_str()});
    }
    messages.push_back({"user", user_prompt.c_str()});

    const char* tmpl = g_chat_template.empty() ? nullptr : g_chat_template.c_str();
    if (tmpl != nullptr) {
        int32_t needed = llama_chat_apply_template(
#if defined(LOCALVAULT_ENGINE_LEGACY)
            nullptr,
#endif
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
#if defined(LOCALVAULT_ENGINE_LEGACY)
                nullptr,
#endif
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
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(jmsg);
}

void emit_token(JNIEnv* env, jobject callback, jmethodID on_token, const std::string& chunk) {
    if (!callback || !on_token || chunk.empty()) return;
    jstring jtok = utf8_to_jstring_safe(env, chunk);
    if (!jtok) return;
    env->CallVoidMethod(callback, on_token, jtok);
    if (env->ExceptionCheck()) {
        LOGW("Kotlin onToken callback threw exception; aborting stream");
        env->ExceptionClear();
        g_stop_requested.store(true, std::memory_order_relaxed);
    }
    env->DeleteLocalRef(jtok);
}

bool try_load_model_and_context(
    const std::string& path,
    bool use_mmap,
    int32_t n_gpu_layers,
    uint32_t effective_ctx,
    uint32_t effective_batch,
    int32_t effective_threads,
    bool is_embedding
) {
    llama_model_params mparams = llama_model_default_params();
    mparams.use_mmap = use_mmap;
    mparams.use_mlock = false;
    mparams.n_gpu_layers = n_gpu_layers;

    LOGI("[%s] Loading GGUF: %s (mmap=%d, ctx=%u, batch=%u, gpu_layers=%d, threads=%d, embed=%d)",
         LV_ENGINE_LABEL, path.c_str(), use_mmap ? 1 : 0, effective_ctx, effective_batch, n_gpu_layers, effective_threads, is_embedding ? 1 : 0);
    g_model = compat_load_model(path.c_str(), mparams);
    if (!g_model) {
        LOGW("[%s] Model load failed (mmap=%d, gpu_layers=%d)", LV_ENGINE_LABEL, use_mmap ? 1 : 0, n_gpu_layers);
        return false;
    }

    // Defensive check: never keep a standalone CLIP projector inside g_model.
    // All real LLM architectures (lfm3, lfm2, llama, qwen2/3, gemma2/3, phi3/4, deepseek, etc.) pass cleanly.
    const std::string arch_lower = to_lower_copy(read_model_meta_string(g_model, "general.architecture"));
    if (arch_lower == "clip" || arch_lower == "mmproj") {
        append_native_error_line("Standalone vision projector (general.architecture='clip') must be paired with a base VLM model instead of loaded directly.");
        unload_locked();
        return false;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = effective_ctx;
    cparams.n_batch = std::max(64u, std::min(effective_batch, effective_ctx));
    cparams.n_threads = effective_threads;
    cparams.n_threads_batch = effective_threads;
    cparams.embeddings = is_embedding;
    if (!is_embedding) {
        cparams.type_k = GGML_TYPE_Q8_0;
        cparams.type_v = GGML_TYPE_Q8_0;
    }

    g_ctx = compat_new_context(g_model, cparams);
    if (!g_ctx) {
        LOGW("[%s] Context init failed (mmap=%d, ctx=%u, threads=%d, embed=%d)",
             LV_ENGINE_LABEL, use_mmap ? 1 : 0, effective_ctx, effective_threads, is_embedding ? 1 : 0);
        unload_locked();
        return false;
    }
    return true;
}

jint init_model_internal(
    const std::string& path,
    const std::string& mmproj_path,
    jint nCtx,
    jint nThreads,
    jboolean useMmap,
    jboolean useVulkanGpu,
    jboolean isEmbedding
) {
    if (path.empty()) return STATUS_INVALID_ARG;

    clear_native_error_log();
    struct stat st{};
    if (stat(path.c_str(), &st) != 0 || st.st_size < 24) {
        append_native_error_line("Model file is missing or truncated (< 24 bytes).");
        return STATUS_FILE_NOT_FOUND;
    }

    uint32_t gguf_version = 0;
    uint64_t tensor_count = 0;
    if (!read_gguf_magic_and_version(path, gguf_version, tensor_count)) {
        append_native_error_line("Invalid or missing GGUF magic header ('GGUF').");
        return STATUS_FILE_NOT_FOUND;
    }
    if (gguf_version < 2 || gguf_version > 3) {
        std::ostringstream oss;
        oss << "Unsupported GGUF header version " << gguf_version << " (expected v2 or v3).";
        append_native_error_line(oss.str().c_str());
        return STATUS_UNSUPPORTED_MODEL;
    }

    if (!mmproj_path.empty()) {
        uint32_t m_ver = 0;
        uint64_t m_tc = 0;
        if (!read_gguf_magic_and_version(mmproj_path, m_ver, m_tc)) {
            append_native_error_line("Paired vision projector (mmproj) is unreadable or fails GGUF magic header validation.");
            return STATUS_FILE_NOT_FOUND;
        }
    }

    std::lock_guard<std::mutex> lock(g_engine_mutex);
    g_stop_requested.store(true, std::memory_order_relaxed);
    unload_locked();
    g_stop_requested.store(false, std::memory_order_relaxed);

    // Always attach llama_log_set before llama_backend_init so exact native errors reach the UI.
    if (!g_backend_initialized) {
        llama_log_set(native_llama_log_callback, nullptr);
        llama_backend_init();
        g_backend_initialized = true;
    } else {
        llama_log_set(native_llama_log_callback, nullptr);
    }

    const bool embed_mode = (isEmbedding == JNI_TRUE);
    const int32_t effective_threads = compute_optimal_threads(nThreads);
    constexpr int64_t GIB = 1024LL * 1024LL * 1024LL;
    const int64_t total_bytes = read_mem_kv_bytes("MemTotal:");
    const uint32_t device_ctx_cap = (total_bytes >= 11LL * GIB) ? 4096u : 2048u;
    uint32_t effective_ctx = static_cast<uint32_t>(
        std::max(512, std::min(static_cast<int>(nCtx), static_cast<int>(device_ctx_cap)))
    );

    const int64_t avail_bytes = read_mem_kv_bytes("MemAvailable:");
    if (avail_bytes > 0) {
        if (avail_bytes < (2LL * GIB) && effective_ctx > 1024u) {
            effective_ctx = 1024u;
        }
        if (avail_bytes < static_cast<int64_t>(1.2 * double(GIB)) && effective_ctx > 512u) {
            effective_ctx = 512u;
        }
    }

    const bool prefer_mmap = (useMmap == JNI_TRUE);
    const bool want_vulkan = (useVulkanGpu == JNI_TRUE) && !embed_mode;
    std::string chosen_backend = std::string(LV_ENGINE_LABEL) + (embed_mode ? " CPU (Embed)" : " CPU");

#if defined(LOCALVAULT_HAS_VULKAN)
    if (want_vulkan) {
        if (try_load_model_and_context(path, prefer_mmap, 99, effective_ctx, 256u, effective_threads, embed_mode)) {
            chosen_backend = std::string(LV_ENGINE_LABEL) + (prefer_mmap ? " Vulkan" : " Vulkan (no-mmap)");
        } else if (prefer_mmap) {
            const uint32_t fallback_ctx = std::min(effective_ctx, 1024u);
            if (try_load_model_and_context(path, false, 99, fallback_ctx, 256u, effective_threads, embed_mode)) {
                effective_ctx = fallback_ctx;
                chosen_backend = std::string(LV_ENGINE_LABEL) + " Vulkan (no-mmap fallback)";
            }
        }
    }
#endif

    // Tier 1: Requested CPU config
    if (!g_model || !g_ctx) {
        if (try_load_model_and_context(path, prefer_mmap, 0, effective_ctx, 256u, effective_threads, embed_mode)) {
            if (!prefer_mmap) chosen_backend = std::string(LV_ENGINE_LABEL) + (embed_mode ? " CPU Embed (no-mmap)" : " CPU (no-mmap)");
        }
    }

    // Tier 2: CPU no-mmap <= 1024 ctx
    if (!g_model || !g_ctx) {
        const uint32_t safe_ctx = std::min(effective_ctx, 1024u);
        LOGW("[%s] Tier-2 fallback: use_mmap=false, n_ctx=%u, n_batch=256", LV_ENGINE_LABEL, safe_ctx);
        if (try_load_model_and_context(path, false, 0, safe_ctx, 256u, effective_threads, embed_mode)) {
            effective_ctx = safe_ctx;
            chosen_backend = std::string(LV_ENGINE_LABEL) + (want_vulkan ? " CPU [Vulkan→no-mmap]" : " CPU (no-mmap/1024)");
        }
    }

    // Tier 3: Ultra-safe minimal CPU config for tight RAM / fragmented heaps
    if (!g_model || !g_ctx) {
        const int32_t min_threads = std::min(2, effective_threads);
        LOGW("[%s] Tier-3 ultra-safe CPU fallback: use_mmap=false, n_ctx=512, n_batch=128, threads=%d", LV_ENGINE_LABEL, min_threads);
        if (try_load_model_and_context(path, false, 0, 512u, 128u, min_threads, embed_mode)) {
            effective_ctx = 512u;
            chosen_backend = std::string(LV_ENGINE_LABEL) + " CPU (Safe-512)";
        } else {
            if (get_native_error_log().empty()) {
                append_native_error_line("llama_model_load_from_file returned null after Tier-1, Tier-2 (no-mmap/1024), and Tier-3 (Safe-512) CPU attempts.");
            }
            return STATUS_LOAD_FAILED;
        }
    }

    // Automatically attach paired multimodal projector (mmproj-*.gguf) when supplied
    if (!mmproj_path.empty() && !embed_mode) {
        if (try_load_projector_locked(mmproj_path, want_vulkan, effective_threads)) {
            chosen_backend += " + Vision";
        } else {
            LOGW("[%s] Base VLM loaded without projector (mmproj attach failed).", LV_ENGINE_LABEL);
        }
    }

    g_is_embedding_mode = embed_mode;
    g_active_threads = effective_threads;
    g_active_ctx = static_cast<int32_t>(effective_ctx);
    g_active_backend = chosen_backend;
    g_chat_template = read_model_meta_string(g_model, "tokenizer.chat_template");
    g_model_arch = read_model_meta_string(g_model, "general.architecture");

    LOGI("[%s] Ready (arch=%s, tensors=%llu, backend=%s, ctx=%d, threads=%d, embed=%d, vision=%d)",
         LV_ENGINE_LABEL,
         g_model_arch.c_str(),
         static_cast<unsigned long long>(tensor_count),
         g_active_backend.c_str(),
         g_active_ctx,
         g_active_threads,
         g_is_embedding_mode ? 1 : 0,
         g_has_vision_projector ? 1 : 0);
    return STATUS_OK;
}

} // namespace localvault::LV_NS

extern "C" {

JNIEXPORT jint JNICALL
LV_JNI_FN(nativeInitModel)(
    JNIEnv* env,
    jobject /* thiz */,
    jstring modelPath,
    jint nCtx,
    jint nThreads,
    jboolean useMmap,
    jboolean useVulkanGpu
) {
    return localvault::LV_NS::init_model_internal(
        localvault::LV_NS::jstring_to_std(env, modelPath),
        /* mmproj_path */ {},
        nCtx,
        nThreads,
        useMmap,
        useVulkanGpu,
        JNI_FALSE
    );
}

JNIEXPORT jint JNICALL
LV_JNI_FN(nativeInitModelSmart)(
    JNIEnv* env,
    jobject /* thiz */,
    jstring modelPath,
    jstring mmprojPath,
    jint nCtx,
    jint nThreads,
    jboolean useMmap,
    jboolean useVulkanGpu,
    jboolean isEmbedding
) {
    return localvault::LV_NS::init_model_internal(
        localvault::LV_NS::jstring_to_std(env, modelPath),
        localvault::LV_NS::jstring_to_std(env, mmprojPath),
        nCtx,
        nThreads,
        useMmap,
        useVulkanGpu,
        isEmbedding
    );
}

JNIEXPORT jboolean JNICALL
LV_JNI_FN(nativeHasMultimodalSupport)(JNIEnv*, jobject) {
#if defined(LOCALVAULT_HAS_MTMD) || defined(LOCALVAULT_HAS_CLIP)
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jboolean JNICALL
LV_JNI_FN(nativeHasVisionProjectorLoaded)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> lock(localvault::LV_NS::g_engine_mutex);
    return localvault::LV_NS::g_has_vision_projector ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
LV_JNI_FN(nativeGetLastError)(JNIEnv* env, jobject) {
    return localvault::LV_NS::utf8_to_jstring_safe(env, localvault::LV_NS::get_native_error_log());
}

JNIEXPORT jstring JNICALL
LV_JNI_FN(nativeGetLogRingBuffer)(JNIEnv* env, jobject) {
    return localvault::LV_NS::utf8_to_jstring_safe(env, localvault::LV_NS::get_ring_buffer_dump());
}

JNIEXPORT jstring JNICALL
LV_JNI_FN(nativeHealthCheck)(JNIEnv* env, jobject) {
    using namespace localvault::LV_NS;
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    std::ostringstream oss;
    oss << "engine=" << LV_ENGINE_LABEL
        << " loaded=" << ((g_model && g_ctx) ? "true" : "false")
        << " arch=" << (g_model_arch.empty() ? "none" : g_model_arch)
        << " ctx=" << g_active_ctx
        << " backend=" << g_active_backend
        << " embed=" << (g_is_embedding_mode ? "true" : "false")
        << " vision=" << (g_has_vision_projector ? "true" : "false");
    return utf8_to_jstring_safe(env, oss.str());
}

JNIEXPORT jstring JNICALL
LV_JNI_FN(nativeGetEngineVersion)(JNIEnv* env, jobject) {
    std::string ver = std::string(LV_ENGINE_LABEL) + " (llama.cpp JNI";
#if defined(LOCALVAULT_HAS_MTMD)
    ver += " + mtmd";
#elif defined(LOCALVAULT_HAS_CLIP)
    ver += " + clip";
#endif
    ver += ")";
    return localvault::LV_NS::utf8_to_jstring_safe(env, ver);
}

JNIEXPORT jstring JNICALL
LV_JNI_FN(nativeGetActiveBackend)(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(localvault::LV_NS::g_engine_mutex);
    return localvault::LV_NS::utf8_to_jstring_safe(env, localvault::LV_NS::g_active_backend);
}

JNIEXPORT void JNICALL
LV_JNI_FN(nativeGenerateStream)(
    JNIEnv* env,
    jobject /* thiz */,
    jstring prompt,
    jstring systemPrompt,
    jfloat temperature,
    jfloat topP,
    jint maxTokens,
    jobject callback
) {
    using namespace localvault::LV_NS;

    jclass cb_class = env->GetObjectClass(callback);
    jmethodID on_token = env->GetMethodID(cb_class, "onToken", "(Ljava/lang/String;)V");
    jmethodID on_complete = env->GetMethodID(cb_class, "onComplete", "()V");
    jmethodID on_error = env->GetMethodID(cb_class, "onError", "(Ljava/lang/String;)V");
    if (!on_token || !on_complete || !on_error) {
        env->DeleteLocalRef(cb_class);
        return;
    }

    const std::string user_prompt = jstring_to_std(env, prompt);
    const std::string sys_prompt = jstring_to_std(env, systemPrompt);

    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (!g_model || !g_ctx) {
        emit_error(env, callback, on_error, "No model is loaded in native memory.");
        env->DeleteLocalRef(cb_class);
        return;
    }
    if (g_is_embedding_mode) {
        emit_error(env, callback, on_error, "Loaded model is an embedding/reranker model. Chat completion is disabled.");
        env->DeleteLocalRef(cb_class);
        return;
    }

    g_stop_requested.store(false, std::memory_order_relaxed);
    const auto t_start = std::chrono::steady_clock::now();

    const std::string formatted = apply_chat_template_safe(sys_prompt, user_prompt);
    const int n_max_prompt = static_cast<int>(formatted.size()) + 32;
    std::vector<llama_token> tokens(static_cast<size_t>(n_max_prompt));
    const int n_prompt = compat_tokenize(g_model, formatted.c_str(), static_cast<int>(formatted.size()), tokens.data(), static_cast<int>(tokens.size()));
    if (n_prompt <= 0) {
        emit_error(env, callback, on_error, "Failed to tokenize prompt for loaded GGUF model.");
        env->DeleteLocalRef(cb_class);
        return;
    }
    tokens.resize(static_cast<size_t>(n_prompt));

    compat_clear_memory(g_ctx);
    llama_batch prompt_batch = llama_batch_get_one(tokens.data(), n_prompt);
    if (llama_decode(g_ctx, prompt_batch) != 0) {
        std::string err = get_native_error_log();
        if (err.empty()) err = "llama_decode failed during prompt prefill (prompt may exceed n_ctx).";
        emit_error(env, callback, on_error, err);
        env->DeleteLocalRef(cb_class);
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
        if (g_stop_requested.load(std::memory_order_relaxed)) break;
        const llama_token next_tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (compat_is_eog(g_model, next_tok)) break;

        if (!got_first_token) {
            got_first_token = true;
            t_decode_start = std::chrono::steady_clock::now();
            g_last_ttft_ms.store(std::chrono::duration<double, std::milli>(t_decode_start - t_start).count(), std::memory_order_relaxed);
        }

        char piece[256];
        const int n_piece = compat_token_to_piece(g_model, next_tok, piece, sizeof(piece));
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
            std::string err = get_native_error_log();
            if (err.empty()) err = "llama_decode failed during token generation.";
            emit_error(env, callback, on_error, err);
            env->DeleteLocalRef(cb_class);
            return;
        }
    }

    if (!utf8_buffer.empty()) {
        emit_token(env, callback, on_token, utf8_buffer);
    }

    const auto t_end = std::chrono::steady_clock::now();
    const double decode_sec = std::chrono::duration<double>(t_end - t_decode_start).count();
    g_last_decode_tps.store((decode_sec > 0.01 && generated_count > 0) ? (generated_count / decode_sec) : 0.0, std::memory_order_relaxed);
    g_last_token_count.store(generated_count, std::memory_order_relaxed);

    llama_sampler_free(smpl);
    env->CallVoidMethod(callback, on_complete);
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(cb_class);
}

JNIEXPORT jfloatArray JNICALL
LV_JNI_FN(nativeComputeEmbedding)(
    JNIEnv* env,
    jobject /* thiz */,
    jstring text
) {
    using namespace localvault::LV_NS;
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (!g_model || !g_ctx || !g_is_embedding_mode) {
        append_native_error_line("Embedding model is not loaded with embeddings=true.");
        return nullptr;
    }
    const std::string input = jstring_to_std(env, text);
    if (input.empty()) return nullptr;

    std::vector<llama_token> tokens(input.size() + 32);
    const int n_tok = compat_tokenize(g_model, input.c_str(), static_cast<int>(input.size()), tokens.data(), static_cast<int>(tokens.size()));
    if (n_tok <= 0) {
        append_native_error_line("Failed to tokenize embedding input.");
        return nullptr;
    }
    tokens.resize(static_cast<size_t>(std::min(n_tok, g_active_ctx)));

    compat_clear_memory(g_ctx);
    llama_batch batch = llama_batch_get_one(tokens.data(), static_cast<int>(tokens.size()));
    if (llama_decode(g_ctx, batch) != 0) {
        append_native_error_line("llama_decode failed during embedding extraction.");
        return nullptr;
    }

    const int n_embd = llama_model_n_embd(g_model);
    const float* embd = llama_get_embeddings_seq(g_ctx, 0);
    if (!embd) embd = llama_get_embeddings(g_ctx);
    if (!embd || n_embd <= 0) {
        append_native_error_line("Model returned null embeddings buffer.");
        return nullptr;
    }

    jfloatArray out = env->NewFloatArray(n_embd);
    if (!out) return nullptr;
    env->SetFloatArrayRegion(out, 0, n_embd, embd);
    return out;
}

JNIEXPORT void JNICALL
LV_JNI_FN(nativeStopGeneration)(JNIEnv*, jobject) {
    localvault::LV_NS::g_stop_requested.store(true, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
LV_JNI_FN(nativeUnload)(JNIEnv*, jobject) {
    using namespace localvault::LV_NS;
    g_stop_requested.store(true, std::memory_order_relaxed);
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    unload_locked();
}

JNIEXPORT jboolean JNICALL
LV_JNI_FN(nativeIsModelLoaded)(JNIEnv*, jobject) {
    using namespace localvault::LV_NS;
    return (g_model != nullptr && g_ctx != nullptr) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jdoubleArray JNICALL
LV_JNI_FN(nativeGetMetrics)(JNIEnv* env, jobject) {
    using namespace localvault::LV_NS;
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
LV_JNI_FN(nativeBenchmark)(JNIEnv*, jobject, jint prefillTokens, jint decodeTokens) {
    using namespace localvault::LV_NS;
    std::lock_guard<std::mutex> lock(g_engine_mutex);
    if (!g_model || !g_ctx) return STATUS_LOAD_FAILED;
    if (g_is_embedding_mode) return STATUS_OK;
    g_stop_requested.store(false, std::memory_order_relaxed);

    compat_clear_memory(g_ctx);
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
