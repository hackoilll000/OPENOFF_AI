#include "engine_interface.hpp"

#include <atomic>
#include <memory>

namespace localvault {

// Strictly tier-gated VideoGenEngine:
// - Tier 0: Blocked to prevent guaranteed Android LMKD kills.
// - Tier 1/2: Path B keyframe + RIFE-lite interpolation pipeline.
// - Tier 3 (12 GB+ RAM): Path A quantized short-clip diffusion pipeline.
class VideoGenEngine final : public IVideoGenEngine {
public:
    VideoGenEngine() = default;
    ~VideoGenEngine() override { unload(); }

    const char* backend_name() const noexcept override { return "Tier-Gated Video Pipeline"; }
    bool is_loaded() const noexcept override { return loaded_; }
    uint64_t estimated_memory_bytes() const noexcept override { return est_mem_bytes_; }

    EngineStatus load(const RuntimeConfig& config) override {
        (void)config;
        // Require explicit tier check through EngineOrchestrator::load_video_engine.
        return EngineStatus::ErrTierBlocked;
    }

    EngineStatus generate_video(const VideoGenParams& params, const ProgressCallback& progress) override {
        (void)progress;
        if (params.device_tier < 2) {
            return EngineStatus::ErrTierBlocked;
        }
        return EngineStatus::ErrNotCompiled;
    }

    void unload() noexcept override {
        loaded_ = false;
        est_mem_bytes_ = 0;
    }

    void cancel_active() noexcept override {
        cancel_flag_.store(true, std::memory_order_relaxed);
    }

private:
    std::atomic<bool> cancel_flag_{false};
    bool loaded_ = false;
    uint64_t est_mem_bytes_ = 0;
};

std::unique_ptr<IVideoGenEngine> create_video_gen_engine() {
    return std::make_unique<VideoGenEngine>();
}

} // namespace localvault
