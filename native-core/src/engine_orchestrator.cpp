#include "engine_orchestrator.hpp"

namespace localvault {

std::unique_ptr<ITextVisionEngine> create_text_vision_engine();
std::unique_ptr<IAudioEngine> create_audio_engine();
std::unique_ptr<IImageGenEngine> create_image_gen_engine();
std::unique_ptr<IVideoGenEngine> create_video_gen_engine();

EngineOrchestrator& EngineOrchestrator::instance() {
    static EngineOrchestrator inst;
    return inst;
}

EngineOrchestrator::EngineOrchestrator()
    : text_vision_(create_text_vision_engine()),
      audio_(create_audio_engine()),
      image_gen_(create_image_gen_engine()),
      video_gen_(create_video_gen_engine()) {}

EngineOrchestrator::~EngineOrchestrator() {
    unload_all();
}

void EngineOrchestrator::evict_heavy_except_locked(EngineModality keep) noexcept {
    if (keep != EngineModality::TextVision && text_vision_ && text_vision_->is_loaded()) {
        text_vision_->unload();
    }
    if (keep != EngineModality::ImageGen && image_gen_ && image_gen_->is_loaded()) {
        image_gen_->unload();
    }
    if (keep != EngineModality::VideoGen && video_gen_ && video_gen_->is_loaded()) {
        video_gen_->unload();
    }
    if (keep == EngineModality::None) {
        active_heavy_ = EngineModality::None;
    }
}

EngineStatus EngineOrchestrator::load_text_vision(const RuntimeConfig& config) {
    std::lock_guard<std::mutex> lock(mutex_);
    evict_heavy_except_locked(EngineModality::TextVision);
    const EngineStatus status = text_vision_->load(config);
    active_heavy_ = (status == EngineStatus::Ok) ? EngineModality::TextVision : EngineModality::None;
    return status;
}

EngineStatus EngineOrchestrator::generate_text_stream(
    const std::string& formatted_prompt,
    const std::string& image_path,
    const SamplingParams& params,
    const TokenCallback& callback
) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!text_vision_ || !text_vision_->is_loaded()) return EngineStatus::ErrNotCompiled;
    return text_vision_->generate_stream(formatted_prompt, image_path, params, callback);
}

BenchmarkResult EngineOrchestrator::benchmark_text_vision(int32_t prefill_tokens, int32_t decode_tokens) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!text_vision_ || !text_vision_->is_loaded()) {
        BenchmarkResult res{};
        res.status = has_native_llama() ? EngineStatus::ErrLoadFailed : EngineStatus::ErrNotCompiled;
        return res;
    }
    return text_vision_->run_benchmark(prefill_tokens, decode_tokens);
}

std::string EngineOrchestrator::active_chat_template() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return text_vision_ ? text_vision_->detected_chat_template() : "";
}

EngineStatus EngineOrchestrator::load_audio_stt(const std::string& model_path, int32_t threads) {
    std::lock_guard<std::mutex> lock(mutex_);
    return audio_->load_stt(model_path, threads);
}

EngineStatus EngineOrchestrator::load_audio_tts(const std::string& model_path, const std::string& tokens_path, int32_t threads) {
    std::lock_guard<std::mutex> lock(mutex_);
    return audio_->load_tts(model_path, tokens_path, threads);
}

EngineStatus EngineOrchestrator::transcribe_pcm(const float* samples, size_t count, std::string& out_text) {
    std::lock_guard<std::mutex> lock(mutex_);
    return audio_->transcribe_pcm(samples, count, out_text);
}

EngineStatus EngineOrchestrator::synthesize_speech(const std::string& text, float speed, const AudioPcmCallback& callback) {
    std::lock_guard<std::mutex> lock(mutex_);
    return audio_->synthesize_text(text, speed, callback);
}

EngineStatus EngineOrchestrator::load_image_engine(const RuntimeConfig& config) {
    std::lock_guard<std::mutex> lock(mutex_);
    evict_heavy_except_locked(EngineModality::ImageGen);
    const EngineStatus status = image_gen_->load(config);
    active_heavy_ = (status == EngineModality::Ok) ? EngineModality::ImageGen : EngineModality::None;
    return status;
}

EngineStatus EngineOrchestrator::generate_image(const ImageGenParams& params, const ProgressCallback& progress) {
    std::lock_guard<std::mutex> lock(mutex_);
    return image_gen_->generate_image(params, progress);
}

EngineStatus EngineOrchestrator::load_video_engine(const RuntimeConfig& config, int32_t device_tier) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (device_tier < 2) return EngineStatus::ErrTierBlocked;
    evict_heavy_except_locked(EngineModality::VideoGen);
    const EngineStatus status = video_gen_->load(config);
    active_heavy_ = (status == EngineStatus::Ok) ? EngineModality::VideoGen : EngineModality::None;
    return status;
}

EngineStatus EngineOrchestrator::generate_video(const VideoGenParams& params, const ProgressCallback& progress) {
    std::lock_guard<std::mutex> lock(mutex_);
    return video_gen_->generate_video(params, progress);
}

void EngineOrchestrator::unload_heavy_engines() noexcept {
    std::lock_guard<std::mutex> lock(mutex_);
    evict_heavy_except_locked(EngineModality::None);
}

void EngineOrchestrator::unload_all() noexcept {
    std::lock_guard<std::mutex> lock(mutex_);
    evict_heavy_except_locked(EngineModality::None);
    if (audio_) audio_->unload();
}

void EngineOrchestrator::cancel_active() noexcept {
    if (text_vision_) text_vision_->cancel_active();
    if (image_gen_) image_gen_->cancel_active();
    if (video_gen_) video_gen_->cancel_active();
    if (audio_) audio_->cancel_active();
}

EngineModality EngineOrchestrator::active_heavy_modality() const noexcept {
    std::lock_guard<std::mutex> lock(mutex_);
    return active_heavy_;
}

bool EngineOrchestrator::has_native_llama() const noexcept {
#if defined(LOCALVAULT_HAS_LLAMA)
    return true;
#else
    return false;
#endif
}

bool EngineOrchestrator::has_native_whisper() const noexcept {
#if defined(LOCALVAULT_HAS_WHISPER)
    return true;
#else
    return false;
#endif
}

bool EngineOrchestrator::has_native_sd() const noexcept {
#if defined(LOCALVAULT_HAS_SD)
    return true;
#else
    return false;
#endif
}

bool EngineOrchestrator::has_native_sherpa() const noexcept {
#if defined(LOCALVAULT_HAS_SHERPA_ONNX)
    return true;
#else
    return false;
#endif
}

} // namespace localvault
