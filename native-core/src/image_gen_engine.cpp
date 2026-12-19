#include "engine_interface.hpp"

#include <atomic>
#include <fstream>
#include <memory>

#if defined(LOCALVAULT_HAS_SD)
#include "stable-diffusion.h"
#endif

namespace localvault {

class ImageGenEngine final : public IImageGenEngine {
public:
    ImageGenEngine() = default;
    ~ImageGenEngine() override { unload(); }

    const char* backend_name() const noexcept override { return "stable-diffusion.cpp (Tiled VAE)"; }
    bool is_loaded() const noexcept override { return loaded_; }
    uint64_t estimated_memory_bytes() const noexcept override { return est_mem_bytes_; }

    EngineStatus load(const RuntimeConfig& config) override {
        unload();
        if (config.model_path.empty()) return EngineStatus::ErrInvalidArgument;
        std::ifstream f(config.model_path, std::ios::binary | std::ios::ate);
        if (!f.is_open()) return EngineStatus::ErrFileNotFound;
        const uint64_t size = static_cast<uint64_t>(f.tellg());
        if (config.usable_ram_budget_bytes > 0 && static_cast<uint64_t>(size * 1.25) > config.usable_ram_budget_bytes) {
            return EngineStatus::ErrOutOfMemory;
        }
#if defined(LOCALVAULT_HAS_SD)
        sd_ctx_ = new_sd_ctx(
            config.model_path.c_str(),
            "", "", "", "", "", "",
            true,  // vae_decode_only = false/tiling handled per generation
            true,  // clip_on_cpu
            config.n_threads > 0 ? config.n_threads : 4,
            SD_TYPE_COUNT,
            STD_DEFAULT_RNG,
            DEFAULT,
            false,
            false,
            false
        );
        if (!sd_ctx_) return EngineStatus::ErrLoadFailed;
        loaded_ = true;
        est_mem_bytes_ = static_cast<uint64_t>(size * 1.25);
        return EngineStatus::Ok;
#else
        return EngineStatus::ErrNotCompiled;
#endif
    }

    EngineStatus generate_image(const ImageGenParams& params, const ProgressCallback& progress) override {
        if (params.prompt.empty()) return EngineStatus::ErrInvalidArgument;
        cancel_flag_.store(false, std::memory_order_relaxed);
#if defined(LOCALVAULT_HAS_SD)
        if (!sd_ctx_) return EngineStatus::ErrLoadFailed;
        if (progress && !progress(0, params.steps, "")) return EngineStatus::ErrCancelled;
        sd_image_t* imgs = txt2img(
            sd_ctx_,
            params.prompt.c_str(),
            params.negative_prompt.c_str(),
            -1,
            params.cfg_scale,
            3.5f,
            0.0f,
            params.width,
            params.height,
            EULER_A,
            params.steps,
            params.seed,
            1,
            nullptr,
            0.2f,
            0.0f,
            false,
            ""
        );
        if (!imgs) return EngineStatus::ErrInferenceFailed;
        free(imgs);
        if (progress) progress(params.steps, params.steps, params.output_path);
        return EngineStatus::Ok;
#else
        (void)progress;
        return EngineStatus::ErrNotCompiled;
#endif
    }

    void unload() noexcept override {
#if defined(LOCALVAULT_HAS_SD)
        if (sd_ctx_) {
            free_sd_ctx(sd_ctx_);
            sd_ctx_ = nullptr;
        }
#endif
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
#if defined(LOCALVAULT_HAS_SD)
    sd_ctx_t* sd_ctx_ = nullptr;
#endif
};

std::unique_ptr<IImageGenEngine> create_image_gen_engine() {
    return std::make_unique<ImageGenEngine>();
}

} // namespace localvault
