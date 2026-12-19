#pragma once

#include "engine_types.hpp"

namespace localvault {

// Abstract plugin interface enabling llama.cpp, LiteRT-LM, or ExecuTorch
// adapters to swap cleanly behind EngineOrchestrator without altering Kotlin code.
class IInferenceEngine {
public:
    virtual ~IInferenceEngine() = default;

    virtual EngineModality modality() const noexcept = 0;
    virtual const char* backend_name() const noexcept = 0;
    virtual bool is_loaded() const noexcept = 0;
    virtual uint64_t estimated_memory_bytes() const noexcept = 0;

    virtual EngineStatus load(const RuntimeConfig& config) = 0;
    virtual void unload() noexcept = 0;
    virtual void cancel_active() noexcept = 0;
};

class ITextVisionEngine : public IInferenceEngine {
public:
    EngineModality modality() const noexcept override { return EngineModality::TextVision; }

    virtual EngineStatus generate_stream(
        const std::string& formatted_prompt,
        const std::string& image_path,
        const SamplingParams& params,
        const TokenCallback& callback
    ) = 0;

    virtual BenchmarkResult run_benchmark(int32_t prefill_tokens, int32_t decode_tokens) = 0;
    virtual std::string detected_chat_template() const noexcept = 0;
};

class IAudioEngine : public IInferenceEngine {
public:
    EngineModality modality() const noexcept override { return EngineModality::Audio; }

    virtual EngineStatus load_stt(const std::string& whisper_model_path, int32_t threads) = 0;
    virtual EngineStatus load_tts(const std::string& tts_model_path, const std::string& tokens_path, int32_t threads) = 0;
    virtual EngineStatus transcribe_pcm(const float* samples, size_t count, std::string& out_text) = 0;
    virtual EngineStatus synthesize_text(const std::string& text, float speed, const AudioPcmCallback& callback) = 0;
};

class IImageGenEngine : public IInferenceEngine {
public:
    EngineModality modality() const noexcept override { return EngineModality::ImageGen; }

    virtual EngineStatus generate_image(
        const ImageGenParams& params,
        const ProgressCallback& progress
    ) = 0;
};

class IVideoGenEngine : public IInferenceEngine {
public:
    EngineModality modality() const noexcept override { return EngineModality::VideoGen; }

    virtual EngineStatus generate_video(
        const VideoGenParams& params,
        const ProgressCallback& progress
    ) = 0;
};

} // namespace localvault
