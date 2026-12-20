#include "engine_interface.hpp"

#include <atomic>
#include <cstring>
#include <fstream>
#include <memory>
#include <mutex>

#if defined(__ANDROID__)
#include <android/log.h>
#define LV_LOGI(...) __android_log_print(ANDROID_LOG_INFO, "LocalVaultSD", __VA_ARGS__)
#define LV_LOGW(...) __android_log_print(ANDROID_LOG_WARN, "LocalVaultSD", __VA_ARGS__)
#define LV_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "LocalVaultSD", __VA_ARGS__)
#else
#define LV_LOGI(...) ((void)0)
#define LV_LOGW(...) ((void)0)
#define LV_LOGE(...) ((void)0)
#endif

#if defined(LOCALVAULT_HAS_SD)
#include "stable-diffusion.h"

#define STB_IMAGE_WRITE_STATIC
#define STB_IMAGE_WRITE_IMPLEMENTATION
#include "stb_image_write.h"
#endif

namespace localvault {

namespace {

#if defined(LOCALVAULT_HAS_SD)
void sd_log_bridge(enum sd_log_level_t level, const char* text, void*) {
    if (!text) return;
    switch (level) {
        case SD_LOG_ERROR:
            LV_LOGE("%s", text);
            break;
        case SD_LOG_WARN:
            LV_LOGW("%s", text);
            break;
        case SD_LOG_INFO:
            LV_LOGI("%s", text);
            break;
        default:
            break;
    }
}

struct ProgressBridgeState {
    const ProgressCallback* callback = nullptr;
    std::atomic<bool>* cancel_flag = nullptr;
    sd_ctx_t* ctx = nullptr;
    int32_t fallback_total = 1;
};

void sd_progress_bridge(const sd_generation_progress_t* progress, void* userdata) {
    if (!progress || !userdata) return;
    auto* state = static_cast<ProgressBridgeState*>(userdata);
    if (state->cancel_flag && state->cancel_flag->load(std::memory_order_relaxed)) {
        if (state->ctx) {
            sd_cancel_generation(state->ctx, SD_CANCEL_ALL);
        }
        return;
    }
    if (!progress->stage || std::strcmp(progress->stage, "sampling") != 0) {
        return;
    }
    if (!state->callback || !(*state->callback)) return;
    const int32_t total = progress->total > 0 ? static_cast<int32_t>(progress->total) : state->fallback_total;
    const int32_t completed = static_cast<int32_t>(progress->completed);
    const bool keep_going = (*state->callback)(completed, total, "");
    if (!keep_going) {
        if (state->cancel_flag) state->cancel_flag->store(true, std::memory_order_relaxed);
        if (state->ctx) sd_cancel_generation(state->ctx, SD_CANCEL_ALL);
    }
}

EngineStatus map_sd_status(sd_status_t status) noexcept {
    switch (status) {
        case SD_STATUS_OK:
            return EngineStatus::Ok;
        case SD_STATUS_INVALID_ARGUMENT:
        case SD_STATUS_UNKNOWN_KEY:
        case SD_STATUS_TYPE_MISMATCH:
        case SD_STATUS_OUT_OF_RANGE:
            return EngineStatus::ErrInvalidArgument;
        case SD_STATUS_OUT_OF_MEMORY:
            return EngineStatus::ErrOutOfMemory;
        case SD_STATUS_LOAD_FAILED:
            return EngineStatus::ErrLoadFailed;
        case SD_STATUS_CANCELLED:
            return EngineStatus::ErrCancelled;
        default:
            return EngineStatus::ErrInferenceFailed;
    }
}
#endif

} // namespace

class ImageGenEngine final : public IImageGenEngine {
public:
    ImageGenEngine() = default;
    ~ImageGenEngine() override { unload(); }

    const char* backend_name() const noexcept override {
#if defined(LOCALVAULT_HAS_SD)
        return "stable-diffusion.cpp (Tiled VAE)";
#else
        return "stable-diffusion.cpp (unlinked)";
#endif
    }

    bool is_loaded() const noexcept override { return loaded_; }
    uint64_t estimated_memory_bytes() const noexcept override { return est_mem_bytes_; }

    EngineStatus load(const RuntimeConfig& config) override {
        unload();
        if (config.model_path.empty()) return EngineStatus::ErrInvalidArgument;
        std::ifstream f(config.model_path, std::ios::binary | std::ios::ate);
        if (!f.is_open()) return EngineStatus::ErrFileNotFound;
        const uint64_t size = static_cast<uint64_t>(f.tellg());
        f.close();
        if (size == 0) return EngineStatus::ErrLoadFailed;

        if (config.usable_ram_budget_bytes > 0 && static_cast<uint64_t>(size * 1.25) > config.usable_ram_budget_bytes) {
            return EngineStatus::ErrOutOfMemory;
        }
#if defined(LOCALVAULT_HAS_SD)
        sd_set_log_callback(sd_log_bridge, nullptr, false);

        sd_ctx_opt_t* ctx_opt = sd_ctx_opt_create();
        if (!ctx_opt) return EngineStatus::ErrOutOfMemory;

        const int64_t threads = config.n_threads > 0 ? static_cast<int64_t>(config.n_threads) : 4;
        sd_status_t st = sd_opt_set_string(ctx_opt, "model_path", config.model_path.c_str());
        if (st == SD_STATUS_OK) st = sd_opt_set_int(ctx_opt, "n_threads", threads);
        if (st == SD_STATUS_OK) st = sd_opt_set_bool(ctx_opt, "enable_mmap", config.use_mmap);
        if (st == SD_STATUS_OK) st = sd_opt_set_bool(ctx_opt, "auto_fit", true);
        if (st == SD_STATUS_OK) st = sd_opt_set_bool(ctx_opt, "run_once", false);
        if (st != SD_STATUS_OK) {
            LV_LOGE("Failed to configure sd_ctx_opt: %s", sd_get_last_error() ? sd_get_last_error() : "unknown");
            sd_opt_free(ctx_opt);
            return map_sd_status(st);
        }

        sd_ctx_t* created = nullptr;
        st = sd_ctx_create(ctx_opt, &created);
        sd_opt_free(ctx_opt);
        if (st != SD_STATUS_OK || !created) {
            LV_LOGE("sd_ctx_create failed: %s", sd_get_last_error() ? sd_get_last_error() : "unknown");
            return st != SD_STATUS_OK ? map_sd_status(st) : EngineStatus::ErrLoadFailed;
        }

        if (!sd_ctx_supports_image_generation(created)) {
            LV_LOGE("Model does not support image generation: %s", sd_get_last_error() ? sd_get_last_error() : "unsupported");
            sd_ctx_free(created);
            return EngineStatus::ErrLoadFailed;
        }

        {
            std::lock_guard<std::mutex> lock(cancel_mutex_);
            sd_ctx_ = created;
        }
        loaded_ = true;
        est_mem_bytes_ = static_cast<uint64_t>(size * 1.25);
        LV_LOGI("Loaded diffusion model: %s (%s)", config.model_path.c_str(), sd_get_model_version_name(created));
        return EngineStatus::Ok;
#else
        (void)size;
        return EngineStatus::ErrNotCompiled;
#endif
    }

    EngineStatus generate_image(const ImageGenParams& params, const ProgressCallback& progress) override {
        if (params.prompt.empty()) return EngineStatus::ErrInvalidArgument;
        cancel_flag_.store(false, std::memory_order_relaxed);
#if defined(LOCALVAULT_HAS_SD)
        sd_ctx_t* ctx = nullptr;
        {
            std::lock_guard<std::mutex> lock(cancel_mutex_);
            ctx = sd_ctx_;
        }
        if (!ctx) return EngineStatus::ErrLoadFailed;

        sd_cancel_generation(ctx, SD_CANCEL_RESET);
        if (progress && !progress(0, params.steps, "")) {
            return EngineStatus::ErrCancelled;
        }

        ProgressBridgeState bridge{};
        bridge.callback = &progress;
        bridge.cancel_flag = &cancel_flag_;
        bridge.ctx = ctx;
        bridge.fallback_total = params.steps > 0 ? params.steps : 1;

        sd_progress_options_t progress_opts{};
        progress_opts.console_progress = false;
        progress_opts.preview.mode = "none";
        progress_opts.preview.interval = 0;
        progress_opts.preview.denoised = false;
        progress_opts.preview.noisy = false;
        sd_ctx_set_progress_callback(ctx, sd_progress_bridge, &bridge, &progress_opts);

        sd_img_gen_opt_t* img_opt = sd_img_gen_opt_create();
        if (!img_opt) {
            sd_ctx_set_progress_callback(ctx, nullptr, nullptr, nullptr);
            return EngineStatus::ErrOutOfMemory;
        }

        sd_status_t st = sd_opt_set_string(img_opt, "prompt", params.prompt.c_str());
        if (st == SD_STATUS_OK && !params.negative_prompt.empty()) {
            st = sd_opt_set_string(img_opt, "negative_prompt", params.negative_prompt.c_str());
        }
        if (st == SD_STATUS_OK) st = sd_opt_set_int(img_opt, "width", params.width);
        if (st == SD_STATUS_OK) st = sd_opt_set_int(img_opt, "height", params.height);
        if (st == SD_STATUS_OK) st = sd_opt_set_int(img_opt, "sample.steps", params.steps);
        if (st == SD_STATUS_OK) st = sd_opt_set_float(img_opt, "sample.guidance.txt_cfg", params.cfg_scale);
        if (st == SD_STATUS_OK) st = sd_opt_set_int(img_opt, "seed", params.seed);
        if (st == SD_STATUS_OK) st = sd_opt_set_int(img_opt, "batch_count", 1);
        if (st == SD_STATUS_OK) st = sd_opt_set_string(img_opt, "sample.method", "auto");
        if (st == SD_STATUS_OK) st = sd_opt_set_bool(img_opt, "vae_tiling.enabled", params.vae_tiling);

        if (st != SD_STATUS_OK) {
            LV_LOGE("Failed to set sd_img_gen_opt: %s", sd_get_last_error() ? sd_get_last_error() : "unknown");
            sd_opt_free(img_opt);
            sd_ctx_set_progress_callback(ctx, nullptr, nullptr, nullptr);
            return map_sd_status(st);
        }

        sd_result_t* result = nullptr;
        st = sd_generate_image(ctx, img_opt, &result);
        sd_opt_free(img_opt);
        sd_ctx_set_progress_callback(ctx, nullptr, nullptr, nullptr);

        if (st != SD_STATUS_OK || !result) {
            LV_LOGE("sd_generate_image failed (status=%d): %s", static_cast<int>(st),
                    sd_get_last_error() ? sd_get_last_error() : "unknown");
            if (result) sd_result_free(result);
            return st != SD_STATUS_OK ? map_sd_status(st) : EngineStatus::ErrInferenceFailed;
        }

        if (cancel_flag_.load(std::memory_order_relaxed)) {
            sd_result_free(result);
            return EngineStatus::ErrCancelled;
        }

        bool wrote_output = false;
        const size_t img_count = sd_result_get_image_count(result);
        if (img_count > 0) {
            const sd_tensor_t* img = sd_result_get_image(result, 0);
            if (img && sd_tensor_type(img) == SD_TENSOR_U8 && sd_tensor_rank(img) == 3) {
                const int64_t channels = sd_tensor_dim(img, 0);
                const int64_t width = sd_tensor_dim(img, 1);
                const int64_t height = sd_tensor_dim(img, 2);
                const void* data = sd_tensor_data(img);
                if (!params.output_path.empty() && data && width > 0 && height > 0 && (channels == 3 || channels == 4 || channels == 1)) {
                    const int ok = stbi_write_png(
                        params.output_path.c_str(),
                        static_cast<int>(width),
                        static_cast<int>(height),
                        static_cast<int>(channels),
                        data,
                        static_cast<int>(width * channels)
                    );
                    wrote_output = (ok != 0);
                }
            }
        }
        sd_result_free(result);

        if (!params.output_path.empty() && !wrote_output) {
            LV_LOGE("Failed to write PNG output to %s", params.output_path.c_str());
            return EngineStatus::ErrInferenceFailed;
        }
        if (progress) progress(params.steps, params.steps, params.output_path);
        return EngineStatus::Ok;
#else
        (void)progress;
        return EngineStatus::ErrNotCompiled;
#endif
    }

    void unload() noexcept override {
        cancel_flag_.store(true, std::memory_order_relaxed);
#if defined(LOCALVAULT_HAS_SD)
        sd_ctx_t* to_free = nullptr;
        {
            std::lock_guard<std::mutex> lock(cancel_mutex_);
            to_free = sd_ctx_;
            sd_ctx_ = nullptr;
        }
        if (to_free) {
            sd_cancel_generation(to_free, SD_CANCEL_ALL);
            sd_ctx_free(to_free);
        }
#endif
        loaded_ = false;
        est_mem_bytes_ = 0;
    }

    void cancel_active() noexcept override {
        cancel_flag_.store(true, std::memory_order_relaxed);
#if defined(LOCALVAULT_HAS_SD)
        std::lock_guard<std::mutex> lock(cancel_mutex_);
        if (sd_ctx_) {
            sd_cancel_generation(sd_ctx_, SD_CANCEL_ALL);
        }
#endif
    }

private:
    std::atomic<bool> cancel_flag_{false};
    bool loaded_ = false;
    uint64_t est_mem_bytes_ = 0;
#if defined(LOCALVAULT_HAS_SD)
    std::mutex cancel_mutex_;
    sd_ctx_t* sd_ctx_ = nullptr;
#endif
};

std::unique_ptr<IImageGenEngine> create_image_gen_engine() {
    return std::make_unique<ImageGenEngine>();
}

} // namespace localvault
