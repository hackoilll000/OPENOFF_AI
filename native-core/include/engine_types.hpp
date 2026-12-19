#pragma once

#include <cstdint>
#include <functional>
#include <string>
#include <vector>

namespace localvault {

enum class EngineModality : uint8_t {
    None = 0,
    TextVision = 1,
    Audio = 2,
    ImageGen = 3,
    VideoGen = 4,
};

enum class EngineStatus : int32_t {
    Ok = 0,
    ErrNotCompiled = -1,
    ErrInvalidArgument = -2,
    ErrOutOfMemory = -3,
    ErrFileNotFound = -4,
    ErrLoadFailed = -5,
    ErrInferenceFailed = -6,
    ErrCancelled = -7,
    ErrTierBlocked = -8,
    ErrAlreadyLoaded = -9,
};

enum class KvCacheType : uint8_t {
    F16 = 0,
    Q8_0 = 1,
    Q4_0 = 2,
};

struct RuntimeConfig {
    std::string model_path;
    std::string mmproj_path;
    int32_t n_ctx = 2048;
    int32_t n_batch = 256;
    int32_t n_threads = 4;
    int32_t n_threads_batch = 6;
    int32_t n_gpu_layers = 0;
    bool use_mmap = true;
    bool use_mlock = false;
    bool flash_attn = true;
    KvCacheType kv_cache_type = KvCacheType::Q8_0;
    uint64_t usable_ram_budget_bytes = 0;
};

struct SamplingParams {
    float temperature = 0.7f;
    float top_p = 0.9f;
    int32_t top_k = 40;
    float min_p = 0.05f;
    float repeat_penalty = 1.1f;
    int32_t max_tokens = 512;
    std::string grammar_gbnf;
};

struct ImageGenParams {
    std::string prompt;
    std::string negative_prompt;
    int32_t width = 512;
    int32_t height = 512;
    int32_t steps = 6;
    float cfg_scale = 2.0f;
    int64_t seed = -1;
    bool vae_tiling = true;
    bool clip_on_cpu = true;
    bool enable_taesd_preview = true;
    std::string output_path;
};

struct VideoGenParams {
    std::string prompt;
    std::string input_image_path;
    int32_t width = 384;
    int32_t height = 384;
    int32_t frame_count = 16;
    int32_t fps = 8;
    int32_t device_tier = 0;
    std::string output_path;
};

struct BenchmarkResult {
    double prefill_tokens_per_sec = 0.0;
    double decode_tokens_per_sec = 0.0;
    double ttft_ms = 0.0;
    uint64_t peak_rss_bytes = 0;
    EngineStatus status = EngineStatus::Ok;
};

struct NativeHardwareInfo {
    uint64_t total_ram_bytes = 0;
    uint64_t available_ram_bytes = 0;
    uint32_t logical_cores = 0;
    uint32_t perf_cores = 0;
    uint32_t eff_cores = 0;
    bool has_neon = false;
    bool has_dotprod = false;
    bool has_fp16 = false;
    bool has_i8mm = false;
    bool has_bf16 = false;
    bool has_sve = false;
    bool has_kleidiai = false;
    bool has_vulkan = false;
    std::string abi;
    std::string cpu_flags;
};

using TokenCallback = std::function<bool(const std::string& token, bool is_done)>;
using ProgressCallback = std::function<bool(int32_t step, int32_t total_steps, const std::string& preview_path)>;
using AudioPcmCallback = std::function<void(const int16_t* pcm, size_t sample_count, int32_t sample_rate)>;

} // namespace localvault
