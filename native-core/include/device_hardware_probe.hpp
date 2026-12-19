#pragma once

#include "engine_types.hpp"

namespace localvault {

class DeviceHardwareProbe {
public:
    static NativeHardwareInfo probe() noexcept;
    static uint64_t read_process_rss_bytes() noexcept;
    static uint64_t read_mem_available_bytes() noexcept;
};

} // namespace localvault
