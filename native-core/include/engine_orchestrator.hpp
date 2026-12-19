#pragma once

#include "engine_interface.hpp"
#include <memory>
#include <mutex>

namespace localvault {

// Enforces Single Heavy Model Residency: automatically unloads any active heavy
// modality (TextVision, ImageGen, VideoGen) before loading another so Android LMKD
// never kills the process on 4 GB and 6 GB RAM devices.
class EngineOrchestrator {
public:
    static EngineOrchestrator& instance();

    EngineOrchestrator(const EngineOrchestrator&) = delete;
    EngineOrchestrator& operator=(const EngineOrchestrator&) = delete;

    EngineStatus load_text_vision(const RuntimeConfig& config);
    EngineStatus generate_text_stream(
        const std::string& formatted_prompt,
        const std::string& image_path,
        const SamplingParams& params,
        const TokenCallback& callback
    );
    BenchmarkResult benchmark_text_vision(int32_t prefill_tokens, int32_t decode_tokens);
    std::string active_chat_template() const;

    EngineStatus load_audio_stt(const std::string& model_path, int32_t threads);
    EngineStatus load_audio_tts(const std::string& model_path, const std::string& tokens_path, int32_t threads);
    EngineStatus transcribe_pcm(const float* samples, size_t count, std::string& out_text);
    EngineStatus synthesize_speech(const std::string& text, float speed, const AudioPcmCallback& callback);

    EngineStatus load_image_engine(const RuntimeConfig& config);
    EngineStatus generate_image(const ImageGenParams& params, const ProgressCallback& progress);

    EngineStatus load_video_engine(const RuntimeConfig& config, int32_t device_tier);
    EngineStatus generate_video(const VideoGenParams& params, const ProgressCallback& progress);

    void unload_heavy_engines() noexcept;
    void unload_all() noexcept;
    void cancel_active() noexcept;

    EngineModality active_heavy_modality() const noexcept;
    bool has_native_llama() const noexcept;
    bool has_native_whisper() const noexcept;
    bool has_native_sd() const noexcept;
    bool has_native_sherpa() const noexcept;

private:
    EngineOrchestrator();
    ~EngineOrchestrator();

    void evict_heavy_except_locked(EngineModality keep) noexcept;

    mutable std::mutex mutex_;
    EngineModality active_heavy_ = EngineModality::None;
    std::unique_ptr<ITextVisionEngine> text_vision_;
    std::unique_ptr<IAudioEngine> audio_;
    std::unique_ptr<IImageGenEngine> image_gen_;
    std::unique_ptr<IVideoGenEngine> video_gen_;
};

} // namespace localvault
