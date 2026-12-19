# ARM KleidiAI & SIMD Dispatch Configuration
# Guarantees optimal performance on ARM64 (NEON, dotprod, fp16, i8mm, SVE/SME2)
# with graceful NEON fallback on older armeabi-v7a / Cortex-A53 devices.

set(LOCALVAULT_ARCH_FLAGS "")

if(ANDROID)
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        set(GGML_CPU_KLEIDIAI ON CACHE BOOL "Enable ARM KleidiAI optimized micro-kernels" FORCE)
        set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "Use runtime KleidiAI dispatch instead of fat variants" FORCE)
        # Baseline ARMv8.2-A with dynamic feature detection for i8mm/SVE/SME2 inside KleidiAI
        list(APPEND LOCALVAULT_ARCH_FLAGS
            "-march=armv8.2-a+dotprod+fp16"
            "-mtune=cortex-a76"
        )
        message(STATUS "LocalVault SIMD: arm64-v8a with KleidiAI + dotprod/fp16 baseline")
    elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
        set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "KleidiAI requires AArch64" FORCE)
        list(APPEND LOCALVAULT_ARCH_FLAGS
            "-mfpu=neon-vfpv4"
            "-mfloat-abi=softfp"
        )
        message(STATUS "LocalVault SIMD: armeabi-v7a graceful NEON fallback")
    elseif(ANDROID_ABI STREQUAL "x86_64")
        set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "KleidiAI requires AArch64" FORCE)
        list(APPEND LOCALVAULT_ARCH_FLAGS "-msse4.2")
        message(STATUS "LocalVault SIMD: x86_64 emulator/dev build")
    endif()
elseif(APPLE)
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "Enable KleidiAI on Apple Silicon" FORCE)
    list(APPEND LOCALVAULT_ARCH_FLAGS "-mcpu=apple-m1")
    message(STATUS "LocalVault SIMD: Apple Silicon ARM64 with KleidiAI + Metal")
endif()
