# ARM KleidiAI & SIMD Dispatch Configuration
# Guarantees optimal performance on ARM64 (NEON, dotprod, fp16)
# with graceful NEON fallback on older armeabi-v7a / Cortex-A53 devices.
# KleidiAI FetchContent download is opt-in so offline/deterministic builds succeed.

option(LOCALVAULT_ENABLE_KLEIDIAI "Enable KleidiAI micro-kernel FetchContent download" OFF)
set(LOCALVAULT_ARCH_FLAGS "")

if(ANDROID)
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        if(LOCALVAULT_ENABLE_KLEIDIAI)
            set(GGML_CPU_KLEIDIAI ON CACHE BOOL "Enable ARM KleidiAI optimized micro-kernels" FORCE)
        else()
            set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "Disable FetchContent KleidiAI for offline builds" FORCE)
        endif()
        set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "Use single tuned ABI variant for mobile APK size" FORCE)
        list(APPEND LOCALVAULT_ARCH_FLAGS
            "-march=armv8.2-a+dotprod+fp16"
            "-mtune=cortex-a76"
        )
        message(STATUS "LocalVault SIMD: arm64-v8a dotprod/fp16 (KleidiAI=${GGML_CPU_KLEIDIAI})")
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
    set(GGML_CPU_KLEIDIAI ${LOCALVAULT_ENABLE_KLEIDIAI} CACHE BOOL "Enable KleidiAI on Apple Silicon" FORCE)
    list(APPEND LOCALVAULT_ARCH_FLAGS "-mcpu=apple-m1")
    message(STATUS "LocalVault SIMD: Apple Silicon ARM64 (KleidiAI=${GGML_CPU_KLEIDIAI})")
endif()
