#include "device_hardware_probe.hpp"

#include <algorithm>
#include <cctype>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <sstream>
#include <thread>
#include <vector>

#if defined(__linux__) || defined(__ANDROID__)
#include <sys/sysinfo.h>
#include <unistd.h>
#endif

namespace localvault {

namespace {

uint64_t parse_meminfo_kb(const char* key) noexcept {
    std::ifstream file("/proc/meminfo");
    if (!file.is_open()) return 0;
    std::string line;
    const size_t key_len = std::strlen(key);
    while (std::getline(file, line)) {
        if (line.compare(0, key_len, key) == 0) {
            const char* p = line.c_str() + key_len;
            while (*p && !std::isdigit(static_cast<unsigned char>(*p))) ++p;
            char* end = nullptr;
            unsigned long long kb = std::strtoull(p, &end, 10);
            return static_cast<uint64_t>(kb) * 1024ULL;
        }
    }
    return 0;
}

std::string read_cpu_features() noexcept {
    std::ifstream file("/proc/cpuinfo");
    if (!file.is_open()) return "";
    std::string line;
    while (std::getline(file, line)) {
        if (line.rfind("Features", 0) == 0 || line.rfind("flags", 0) == 0) {
            auto colon = line.find(':');
            if (colon != std::string::npos) {
                return line.substr(colon + 1);
            }
        }
    }
    return "";
}

void probe_cpu_topology(uint32_t& logical, uint32_t& perf, uint32_t& eff) noexcept {
    logical = std::max(1u, std::thread::hardware_concurrency());
    std::vector<uint64_t> max_freqs;
    max_freqs.reserve(logical);

    for (uint32_t i = 0; i < logical; ++i) {
        std::string path = "/sys/devices/system/cpu/cpu" + std::to_string(i) + "/cpufreq/cpuinfo_max_freq";
        std::ifstream f(path);
        uint64_t khz = 0;
        if (f.is_open()) {
            f >> khz;
        }
        max_freqs.push_back(khz);
    }

    uint64_t min_f = 0;
    uint64_t max_f = 0;
    for (uint64_t freq : max_freqs) {
        if (freq == 0) continue;
        if (min_f == 0 || freq < min_f) min_f = freq;
        if (freq > max_f) max_f = freq;
    }

    if (max_f == 0 || min_f == max_f) {
        perf = logical;
        eff = 0;
        return;
    }

    // Cores above 85% of peak frequency (or above midpoint) count as P-cores for decode scheduling.
    const uint64_t threshold = min_f + ((max_f - min_f) * 35) / 100;
    perf = 0;
    eff = 0;
    for (uint64_t freq : max_freqs) {
        if (freq >= threshold) {
            ++perf;
        } else {
            ++eff;
        }
    }
    if (perf == 0) {
        perf = std::max(1u, logical / 2);
        eff = logical - perf;
    }
}

bool contains_flag(const std::string& flags, const char* token) noexcept {
    const size_t tlen = std::strlen(token);
    size_t pos = 0;
    while ((pos = flags.find(token, pos)) != std::string::npos) {
        bool left_ok = (pos == 0) || std::isspace(static_cast<unsigned char>(flags[pos - 1]));
        size_t end = pos + tlen;
        bool right_ok = (end >= flags.size()) || std::isspace(static_cast<unsigned char>(flags[end]));
        if (left_ok && right_ok) return true;
        pos = end;
    }
    return false;
}

} // namespace

uint64_t DeviceHardwareProbe::read_mem_available_bytes() noexcept {
#if defined(__linux__) || defined(__ANDROID__)
    uint64_t avail = parse_meminfo_kb("MemAvailable:");
    if (avail > 0) return avail;
    struct sysinfo info {};
    if (sysinfo(&info) == 0) {
        return static_cast<uint64_t>(info.freeram) * static_cast<uint64_t>(info.mem_unit);
    }
#endif
    return 0;
}

uint64_t DeviceHardwareProbe::read_process_rss_bytes() noexcept {
#if defined(__linux__) || defined(__ANDROID__)
    std::ifstream statm("/proc/self/statm");
    if (!statm.is_open()) return 0;
    uint64_t vsize_pages = 0;
    uint64_t rss_pages = 0;
    statm >> vsize_pages >> rss_pages;
    long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) page_size = 4096;
    return rss_pages * static_cast<uint64_t>(page_size);
#else
    return 0;
#endif
}

NativeHardwareInfo DeviceHardwareProbe::probe() noexcept {
    NativeHardwareInfo info{};

#if defined(__linux__) || defined(__ANDROID__)
    info.total_ram_bytes = parse_meminfo_kb("MemTotal:");
    info.available_ram_bytes = read_mem_available_bytes();
    info.cpu_flags = read_cpu_features();
#endif

    probe_cpu_topology(info.logical_cores, info.perf_cores, info.eff_cores);

#if defined(__aarch64__)
    info.abi = "arm64-v8a";
    info.has_neon = true;
    info.has_dotprod = contains_flag(info.cpu_flags, "asimddp");
    info.has_fp16 = contains_flag(info.cpu_flags, "fphp") || contains_flag(info.cpu_flags, "asimdhp");
    info.has_i8mm = contains_flag(info.cpu_flags, "i8mm");
    info.has_bf16 = contains_flag(info.cpu_flags, "bf16");
    info.has_sve = contains_flag(info.cpu_flags, "sve");
#if defined(GGML_USE_KLEIDIAI) || defined(__ARM_FEATURE_DOTPROD)
    info.has_kleidiai = true;
#endif
#elif defined(__arm__)
    info.abi = "armeabi-v7a";
    info.has_neon = contains_flag(info.cpu_flags, "neon");
#elif defined(__x86_64__)
    info.abi = "x86_64";
#else
    info.abi = "unknown";
#endif

#if defined(LOCALVAULT_HAS_VULKAN)
    info.has_vulkan = true;
#endif
    return info;
}

} // namespace localvault
