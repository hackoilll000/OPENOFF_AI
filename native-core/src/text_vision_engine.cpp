#include "engine_interface.hpp"
#include "device_hardware_probe.hpp"

#include <atomic>
#include <chrono>
#include <cstring>
#include <fstream>
#include <memory>

#if defined(LOCALVAULT_HAS_LLAMA)
#include "llama.h"
#endif

namespace localvault {

class TextVisionEngine final : public ITextVisionEngine {
public:
    TextVisionEngine() = default;
    ~TextVisionEngine() override { unload(); }

    const char* backend_name() const noexcept override {
#if defined(LOCALVAULT_HAS_LLAMA)
        return "llama.cpp (KleidiAI)";
#else
        return "llama.cpp (unlinked)";
#endif
    }

    bool is_loaded() const noexcept override {
#if defined(LOCALVAULT_HAS_LLAMA)
        return model_ != nullptr && ctx_ != nullptr;
#else
        return false;
#endif
    }

    uint64_t estimated_memory_bytes() const noexcept override { return est_mem_bytes_; }
    std::string detected_chat_template() const noexcept override { return chat_template_; }

    EngineStatus load(const RuntimeConfig& config) override {
        unload();
        cancel_flag_.store(false, std::memory_order_relaxed);

        if (config.model_path.empty()) return EngineStatus::ErrInvalidArgument;
        std::ifstream test_file(config.model_path, std::ios::binary | std::ios::ate);
        if (!test_file.is_open()) return EngineStatus::ErrFileNotFound;
        const uint64_t file_size = static_cast<uint64_t>(test_file.tellg());
        test_file.close();

        // Mandatory native RAM guardrail before invoking mmap / allocations.
        if (config.usable_ram_budget_bytes > 0) {
            const uint64_t min_required = static_cast<uint64_t>(file_size * 1.15);
            if (min_required > config.usable_ram_budget_bytes) {
                return EngineStatus::ErrOutOfMemory;
            }
        }

#if defined(LOCALVAULT_HAS_LLAMA)
        llama_backend_init();

        llama_model_params mparams = llama_model_default_params();
        mparams.use_mmap = config.use_mmap;
        mparams.use_mlock = config.use_mlock;
        mparams.n_gpu_layers = config.n_gpu_layers;

        model_ = llama_model_load_from_file(config.model_path.c_str(), mparams);
        if (!model_) {
            llama_backend_free();
            return EngineStatus::ErrLoadFailed;
        }

        llama_context_params cparams = llama_context_default_params();
        cparams.n_ctx = static_cast<uint32_t>(config.n_ctx > 0 ? config.n_ctx : 2048);
        cparams.n_batch = static_cast<uint32_t>(config.n_batch > 0 ? config.n_batch : 256);
        cparams.n_threads = config.n_threads > 0 ? config.n_threads : 4;
        cparams.n_threads_batch = config.n_threads_batch > 0 ? config.n_threads_batch : cparams.n_threads;
        cparams.flash_attn = config.flash_attn;

        switch (config.kv_cache_type) {
            case KvCacheType::Q4_0:
                cparams.type_k = GGML_TYPE_Q4_0;
                cparams.type_v = GGML_TYPE_Q4_0;
                break;
            case KvCacheType::Q8_0:
                cparams.type_k = GGML_TYPE_Q8_0;
                cparams.type_v = GGML_TYPE_Q8_0;
                break;
            case KvCacheType::F16:
            default:
                cparams.type_k = GGML_TYPE_F16;
                cparams.type_v = GGML_TYPE_F16;
                break;
        }

        ctx_ = llama_init_from_model(model_, cparams);
        if (!ctx_) {
            llama_model_free(model_);
            model_ = nullptr;
            llama_backend_free();
            return EngineStatus::ErrOutOfMemory;
        }

        char tmpl_buf[128] = {0};
        const int32_t len = llama_model_meta_val_str(model_, "tokenizer.chat_template", tmpl_buf, sizeof(tmpl_buf));
        chat_template_ = len > 0 ? std::string(tmpl_buf) : "chatml";
        est_mem_bytes_ = static_cast<uint64_t>(file_size * 1.15);
        active_config_ = config;
        return EngineStatus::Ok;
#else
        (void)file_size;
        return EngineStatus::ErrNotCompiled;
#endif
    }

    void unload() noexcept override {
        cancel_flag_.store(true, std::memory_order_relaxed);
#if defined(LOCALVAULT_HAS_LLAMA)
        if (ctx_) {
            llama_free(ctx_);
            ctx_ = nullptr;
        }
        if (model_) {
            llama_model_free(model_);
            model_ = nullptr;
        }
        llama_backend_free();
#endif
        est_mem_bytes_ = 0;
        chat_template_.clear();
    }

    void cancel_active() noexcept override {
        cancel_flag_.store(true, std::memory_order_relaxed);
    }

    EngineStatus generate_stream(
        const std::string& formatted_prompt,
        const std::string& image_path,
        const SamplingParams& params,
        const TokenCallback& callback
    ) override {
        (void)image_path;
#if defined(LOCALVAULT_HAS_LLAMA)
        if (!is_loaded()) return EngineStatus::ErrLoadFailed;
        cancel_flag_.store(false, std::memory_order_relaxed);

        const llama_vocab* vocab = llama_model_get_vocab(model_);
        const int n_prompt_max = static_cast<int>(formatted_prompt.size()) + 16;
        std::vector<llama_token> tokens(static_cast<size_t>(n_prompt_max));
        const int n_prompt = llama_tokenize(
            vocab,
            formatted_prompt.c_str(),
            static_cast<int>(formatted_prompt.size()),
            tokens.data(),
            static_cast<int>(tokens.size()),
            true,
            true
        );
        if (n_prompt < 0) return EngineStatus::ErrInferenceFailed;
        tokens.resize(static_cast<size_t>(n_prompt));

        llama_kv_cache_clear(ctx_);

        llama_batch batch = llama_batch_get_one(tokens.data(), n_prompt);
        if (llama_decode(ctx_, batch) != 0) {
            return EngineStatus::ErrInferenceFailed;
        }

        llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
        llama_sampler* smpl = llama_sampler_chain_init(sparams);
        llama_sampler_chain_add(smpl, llama_sampler_init_penalties(64, params.repeat_penalty, 0.0f, 0.0f));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(params.top_k));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(params.top_p, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_min_p(params.min_p, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(params.temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

        for (int32_t i = 0; i < params.max_tokens; ++i) {
            if (cancel_flag_.load(std::memory_order_relaxed)) {
                llama_sampler_free(smpl);
                return EngineStatus::ErrCancelled;
            }
            llama_token tok = llama_sampler_sample(smpl, ctx_, -1);
            if (llama_vocab_is_eog(vocab, tok)) {
                if (callback) callback("", true);
                break;
            }
            char buf[256];
            const int n = llama_token_to_piece(vocab, tok, buf, sizeof(buf), 0, true);
            if (n > 0 && callback) {
                const bool keep_going = callback(std::string(buf, static_cast<size_t>(n)), false);
                if (!keep_going) {
                    llama_sampler_free(smpl);
                    return EngineStatus::ErrCancelled;
                }
            }
            llama_batch next_batch = llama_batch_get_one(&tok, 1);
            if (llama_decode(ctx_, next_batch) != 0) {
                llama_sampler_free(smpl);
                return EngineStatus::ErrInferenceFailed;
            }
        }
        llama_sampler_free(smpl);
        return EngineStatus::Ok;
#else
        (void)formatted_prompt;
        (void)params;
        (void)callback;
        return EngineStatus::ErrNotCompiled;
#endif
    }

    BenchmarkResult run_benchmark(int32_t prefill_tokens, int32_t decode_tokens) override {
        BenchmarkResult res{};
#if defined(LOCALVAULT_HAS_LLAMA)
        if (!is_loaded()) {
            res.status = EngineStatus::ErrLoadFailed;
            return res;
        }
        llama_kv_cache_clear(ctx_);
        std::vector<llama_token> prompt(static_cast<size_t>(prefill_tokens > 0 ? prefill_tokens : 64), 1);
        const auto t0 = std::chrono::steady_clock::now();
        llama_batch pbatch = llama_batch_get_one(prompt.data(), static_cast<int>(prompt.size()));
        if (llama_decode(ctx_, pbatch) != 0) {
            res.status = EngineStatus::ErrInferenceFailed;
            return res;
        }
        const auto t1 = std::chrono::steady_clock::now();
        const double prefill_sec = std::chrono::duration<double>(t1 - t0).count();
        res.ttft_ms = prefill_sec * 1000.0;
        res.prefill_tokens_per_sec = prefill_sec > 0.0 ? (prompt.size() / prefill_sec) : 0.0;

        llama_token tok = 1;
        const int32_t count = decode_tokens > 0 ? decode_tokens : 32;
        const auto t2 = std::chrono::steady_clock::now();
        for (int32_t i = 0; i < count; ++i) {
            if (cancel_flag_.load(std::memory_order_relaxed)) {
                res.status = EngineStatus::ErrCancelled;
                return res;
            }
            llama_batch dbatch = llama_batch_get_one(&tok, 1);
            if (llama_decode(ctx_, dbatch) != 0) {
                res.status = EngineStatus::ErrInferenceFailed;
                return res;
            }
        }
        const auto t3 = std::chrono::steady_clock::now();
        const double decode_sec = std::chrono::duration<double>(t3 - t2).count();
        res.decode_tokens_per_sec = decode_sec > 0.0 ? (count / decode_sec) : 0.0;
        res.peak_rss_bytes = DeviceHardwareProbe::read_process_rss_bytes();
        res.status = EngineStatus::Ok;
        return res;
#else
        (void)prefill_tokens;
        (void)decode_tokens;
        res.status = EngineStatus::ErrNotCompiled;
        return res;
#endif
    }

private:
    std::atomic<bool> cancel_flag_{false};
    uint64_t est_mem_bytes_ = 0;
    std::string chat_template_;
    RuntimeConfig active_config_{};
#if defined(LOCALVAULT_HAS_LLAMA)
    llama_model* model_ = nullptr;
    llama_context* ctx_ = nullptr;
#endif
};

std::unique_ptr<ITextVisionEngine> create_text_vision_engine() {
    return std::make_unique<TextVisionEngine>();
}

} // namespace localvault
