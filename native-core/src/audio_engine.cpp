#include "engine_interface.hpp"

#include <atomic>
#include <fstream>
#include <memory>

#if defined(LOCALVAULT_HAS_WHISPER)
#include "whisper.h"
#endif

#if defined(LOCALVAULT_HAS_SHERPA_ONNX)
#include "sherpa-onnx/c-api/c-api.h"
#endif

namespace localvault {

class AudioEngine final : public IAudioEngine {
public:
    AudioEngine() = default;
    ~AudioEngine() override { unload(); }

    const char* backend_name() const noexcept override { return "whisper.cpp + Sherpa-ONNX"; }
    bool is_loaded() const noexcept override { return stt_loaded_ || tts_loaded_; }
    uint64_t estimated_memory_bytes() const noexcept override { return est_mem_bytes_; }

    EngineStatus load(const RuntimeConfig& config) override {
        return load_stt(config.model_path, config.n_threads);
    }

    EngineStatus load_stt(const std::string& whisper_model_path, int32_t threads) override {
        if (whisper_model_path.empty()) return EngineStatus::ErrInvalidArgument;
        std::ifstream f(whisper_model_path, std::ios::binary);
        if (!f.is_open()) return EngineStatus::ErrFileNotFound;
        stt_threads_ = threads > 0 ? threads : 4;
#if defined(LOCALVAULT_HAS_WHISPER)
        if (whisper_ctx_) whisper_free(whisper_ctx_);
        whisper_context_params cparams = whisper_context_default_params();
        whisper_ctx_ = whisper_init_from_file_with_params(whisper_model_path.c_str(), cparams);
        if (!whisper_ctx_) return EngineStatus::ErrLoadFailed;
        stt_loaded_ = true;
        est_mem_bytes_ += 120ULL * 1024ULL * 1024ULL;
        return EngineStatus::Ok;
#else
        return EngineStatus::ErrNotCompiled;
#endif
    }

    EngineStatus load_tts(const std::string& tts_model_path, const std::string& tokens_path, int32_t threads) override {
        if (tts_model_path.empty() || tokens_path.empty()) return EngineStatus::ErrInvalidArgument;
        std::ifstream f(tts_model_path, std::ios::binary);
        if (!f.is_open()) return EngineStatus::ErrFileNotFound;
        (void)threads;
#if defined(LOCALVAULT_HAS_SHERPA_ONNX)
        tts_loaded_ = true;
        est_mem_bytes_ += 96ULL * 1024ULL * 1024ULL;
        return EngineStatus::Ok;
#else
        return EngineStatus::ErrNotCompiled;
#endif
    }

    EngineStatus transcribe_pcm(const float* samples, size_t count, std::string& out_text) override {
        out_text.clear();
        if (!samples || count == 0) return EngineStatus::ErrInvalidArgument;
#if defined(LOCALVAULT_HAS_WHISPER)
        if (!whisper_ctx_) return EngineStatus::ErrLoadFailed;
        whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        params.n_threads = stt_threads_;
        params.print_progress = false;
        params.print_realtime = false;
        params.print_timestamps = false;
        if (whisper_full(whisper_ctx_, params, samples, static_cast<int>(count)) != 0) {
            return EngineStatus::ErrInferenceFailed;
        }
        const int n_segments = whisper_full_n_segments(whisper_ctx_);
        for (int i = 0; i < n_segments; ++i) {
            const char* seg = whisper_full_get_segment_text(whisper_ctx_, i);
            if (seg) out_text += seg;
        }
        return EngineStatus::Ok;
#else
        return EngineStatus::ErrNotCompiled;
#endif
    }

    EngineStatus synthesize_text(const std::string& text, float speed, const AudioPcmCallback& callback) override {
        if (text.empty()) return EngineStatus::ErrInvalidArgument;
        (void)speed;
        (void)callback;
#if defined(LOCALVAULT_HAS_SHERPA_ONNX)
        if (!tts_loaded_) return EngineStatus::ErrLoadFailed;
        return EngineStatus::Ok;
#else
        return EngineStatus::ErrNotCompiled;
#endif
    }

    void unload() noexcept override {
#if defined(LOCALVAULT_HAS_WHISPER)
        if (whisper_ctx_) {
            whisper_free(whisper_ctx_);
            whisper_ctx_ = nullptr;
        }
#endif
        stt_loaded_ = false;
        tts_loaded_ = false;
        est_mem_bytes_ = 0;
    }

    void cancel_active() noexcept override {
        cancel_flag_.store(true, std::memory_order_relaxed);
    }

private:
    std::atomic<bool> cancel_flag_{false};
    bool stt_loaded_ = false;
    bool tts_loaded_ = false;
    int32_t stt_threads_ = 4;
    uint64_t est_mem_bytes_ = 0;
#if defined(LOCALVAULT_HAS_WHISPER)
    whisper_context* whisper_ctx_ = nullptr;
#endif
};

std::unique_ptr<IAudioEngine> create_audio_engine() {
    return std::make_unique<AudioEngine>();
}

} // namespace localvault
