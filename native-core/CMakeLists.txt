# LocalVault Universal Offline Multi-Modal AI Core — CMake Build System
# Supports:
#   - Android NDK r27+ (arm64-v8a with KleidiAI SIMD dispatch, armeabi-v7a NEON fallback)
#   - iOS 16+ / macOS Apple Silicon (Metal GPU backend, static XCFramework output)
#
# Submodule layout expected under native-core/third_party/:
#   - llama.cpp/             (Text, Code, Vision mmproj, ggml + KleidiAI)
#   - whisper.cpp/           (Quantized GGML Speech-to-Text)
#   - stable-diffusion.cpp/  (Tiled-VAE SD 1.5 / SD-Turbo / LCM / Flux)
#   - sherpa-onnx/           (Prebuilt or source Kokoro-82M / Piper TTS + Silero VAD)

cmake_minimum_required(VERSION 3.22.1)

project(localvault_core
    VERSION 1.0.0
    DESCRIPTION "100% Offline Multi-Modal Mobile AI Inference Core"
    LANGUAGES C CXX
)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

# Hide all internal symbols by default; only JNI / C-Interop entrypoints are exported.
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_C_VISIBILITY_PRESET hidden)
set(CMAKE_VISIBILITY_INLINES_HIDDEN ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

list(APPEND CMAKE_MODULE_PATH "${CMAKE_CURRENT_SOURCE_DIR}/cmake")

include(EngineOptions)
include(KleidiAIConfig)

# Enable Interprocedural Optimization (LTO) for Release builds when supported by toolchain.
include(CheckIPOSupported)
check_ipo_supported(RESULT LOCALVAULT_IPO_SUPPORTED OUTPUT LOCALVAULT_IPO_ERROR)
if(LOCALVAULT_IPO_SUPPORTED AND CMAKE_BUILD_TYPE STREQUAL "Release")
    set(CMAKE_INTERPROCEDURAL_OPTIMIZATION ON)
    message(STATUS "LocalVault: LTO enabled for Release build")
else()
    message(STATUS "LocalVault: LTO disabled (${LOCALVAULT_IPO_ERROR})")
endif()

# Enforce Android 16 KB page-size alignment and dead-code stripping.
set(LOCALVAULT_LINK_FLAGS "")
if(ANDROID)
    list(APPEND LOCALVAULT_LINK_FLAGS
        "-Wl,--gc-sections"
        "-Wl,--exclude-libs,ALL"
        "-Wl,-z,max-page-size=16384"
    )
    if(CMAKE_BUILD_TYPE STREQUAL "Release")
        list(APPEND LOCALVAULT_LINK_FLAGS "-Wl,-s")
    endif()
endif()

# ---------------------------------------------------------------------------
# Third-party inference backends (added when submodule sources are present)
# ---------------------------------------------------------------------------
set(THIRD_PARTY_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party")
set(LOCALVAULT_ENGINE_DEFS "")
set(LOCALVAULT_ENGINE_LIBS "")
set(LOCALVAULT_ENGINE_INCLUDES "")

# 1. llama.cpp (+ ggml with KleidiAI / Vulkan / Metal)
set(LLAMA_CPP_DIR "${THIRD_PARTY_DIR}/llama.cpp")
if(LOCALVAULT_ENABLE_LLAMA AND EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    # Strict privacy & mobile footprint flags
    set(LLAMA_OPENSSL OFF CACHE BOOL "Disable OpenSSL in llama.cpp" FORCE)
    set(LLAMA_CURL OFF CACHE BOOL "Disable libcurl in llama.cpp" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)

    set(GGML_LLAMAFILE OFF CACHE BOOL "Disable llamafile for mobile" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "Disable OpenMP to avoid big.LITTLE contention" FORCE)
    set(GGML_NATIVE OFF CACHE BOOL "Disable host march for cross-compilation" FORCE)
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "Link backends statically into localvault_core" FORCE)

    if(APPLE)
        set(GGML_METAL ON CACHE BOOL "Enable Apple Metal backend" FORCE)
        set(GGML_METAL_EMBED_LIBRARY ON CACHE BOOL "Embed Metal shader library" FORCE)
    else()
        set(GGML_METAL OFF CACHE BOOL "" FORCE)
    endif()

    if(LOCALVAULT_ENABLE_VULKAN AND ANDROID)
        find_package(Vulkan QUIET)
        if(Vulkan_FOUND)
            set(GGML_VULKAN ON CACHE BOOL "Enable Vulkan GPU layer offload" FORCE)
            list(APPEND LOCALVAULT_ENGINE_DEFS LOCALVAULT_HAS_VULKAN=1)
        else()
            set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
        endif()
    else()
        set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
    endif()

    add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_BINARY_DIR}/llama_build" EXCLUDE_FROM_ALL)
    list(APPEND LOCALVAULT_ENGINE_LIBS llama ggml)
    list(APPEND LOCALVAULT_ENGINE_INCLUDES
        "${LLAMA_CPP_DIR}/include"
        "${LLAMA_CPP_DIR}/ggml/include"
    )
    list(APPEND LOCALVAULT_ENGINE_DEFS LOCALVAULT_HAS_LLAMA=1)
    message(STATUS "LocalVault: llama.cpp backend ENABLED (KleidiAI=${GGML_CPU_KLEIDIAI})")
else()
    message(WARNING "LocalVault: llama.cpp submodule missing or disabled; compiling stub interface")
endif()

# 2. whisper.cpp (GGML Speech-to-Text reusing ggml when available)
set(WHISPER_CPP_DIR "${THIRD_PARTY_DIR}/whisper.cpp")
if(LOCALVAULT_ENABLE_WHISPER AND EXISTS "${WHISPER_CPP_DIR}/CMakeLists.txt")
    set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(WHISPER_SDL2 OFF CACHE BOOL "" FORCE)
    set(WHISPER_USE_SYSTEM_GGML ON CACHE BOOL "Share llama.cpp ggml target" FORCE)
    add_subdirectory("${WHISPER_CPP_DIR}" "${CMAKE_BINARY_DIR}/whisper_build" EXCLUDE_FROM_ALL)
    list(APPEND LOCALVAULT_ENGINE_LIBS whisper)
    list(APPEND LOCALVAULT_ENGINE_INCLUDES "${WHISPER_CPP_DIR}/include")
    list(APPEND LOCALVAULT_ENGINE_DEFS LOCALVAULT_HAS_WHISPER=1)
    message(STATUS "LocalVault: whisper.cpp backend ENABLED")
endif()

# 3. stable-diffusion.cpp (Tiled VAE, TAESD, clip_on_cpu)
set(SD_CPP_DIR "${THIRD_PARTY_DIR}/stable-diffusion.cpp")
if(LOCALVAULT_ENABLE_SD AND EXISTS "${SD_CPP_DIR}/CMakeLists.txt")
    set(SD_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(SD_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(SD_USE_SYSTEM_GGML ON CACHE BOOL "Share ggml runtime to avoid duplicate symbols" FORCE)
    add_subdirectory("${SD_CPP_DIR}" "${CMAKE_BINARY_DIR}/sd_build" EXCLUDE_FROM_ALL)
    list(APPEND LOCALVAULT_ENGINE_LIBS stable-diffusion)
    list(APPEND LOCALVAULT_ENGINE_INCLUDES "${SD_CPP_DIR}")
    list(APPEND LOCALVAULT_ENGINE_DEFS LOCALVAULT_HAS_SD=1)
    message(STATUS "LocalVault: stable-diffusion.cpp backend ENABLED")
endif()

# 4. Sherpa-ONNX (Kokoro-82M / Piper TTS + Silero VAD)
set(SHERPA_ONNX_PREBUILT_DIR "${THIRD_PARTY_DIR}/sherpa-onnx/${CMAKE_ANDROID_ARCH_ABI}")
if(LOCALVAULT_ENABLE_SHERPA AND EXISTS "${SHERPA_ONNX_PREBUILT_DIR}/include/sherpa-onnx/c-api/c-api.h")
    add_library(sherpa_onnx_c_api SHARED IMPORTED)
    set_target_properties(sherpa_onnx_c_api PROPERTIES
        IMPORTED_LOCATION "${SHERPA_ONNX_PREBUILT_DIR}/lib/libsherpa-onnx-c-api.so"
        INTERFACE_INCLUDE_DIRECTORIES "${SHERPA_ONNX_PREBUILT_DIR}/include"
    )
    list(APPEND LOCALVAULT_ENGINE_LIBS sherpa_onnx_c_api)
    list(APPEND LOCALVAULT_ENGINE_INCLUDES "${SHERPA_ONNX_PREBUILT_DIR}/include")
    list(APPEND LOCALVAULT_ENGINE_DEFS LOCALVAULT_HAS_SHERPA_ONNX=1)
    message(STATUS "LocalVault: Sherpa-ONNX prebuilt backend ENABLED for ${CMAKE_ANDROID_ARCH_ABI}")
endif()

# ---------------------------------------------------------------------------
# LocalVault Core C++20 sources (populated in Phase 2)
# ---------------------------------------------------------------------------
set(LOCALVAULT_CORE_SOURCES
    src/engine_orchestrator.cpp
    src/device_hardware_probe.cpp
    src/text_vision_engine.cpp
    src/audio_engine.cpp
    src/image_gen_engine.cpp
    src/video_gen_engine.cpp
)

if(ANDROID)
    list(APPEND LOCALVAULT_CORE_SOURCES src/jni_bridge.cpp)
    add_library(${PROJECT_NAME} SHARED ${LOCALVAULT_CORE_SOURCES})
    find_library(ANDROID_LOG_LIB log REQUIRED)
    find_library(ANDROID_SYS_LIB android REQUIRED)
    target_link_libraries(${PROJECT_NAME} PRIVATE ${ANDROID_LOG_LIB} ${ANDROID_SYS_LIB})
elseif(APPLE)
    list(APPEND LOCALVAULT_CORE_SOURCES src/ios_c_interop.mm)
    add_library(${PROJECT_NAME} STATIC ${LOCALVAULT_CORE_SOURCES})
    target_link_libraries(${PROJECT_NAME} PRIVATE
        "-framework Foundation"
        "-framework Metal"
        "-framework Accelerate"
    )
else()
    add_library(${PROJECT_NAME} STATIC ${LOCALVAULT_CORE_SOURCES})
endif()

target_include_directories(${PROJECT_NAME}
    PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}/include"
    PRIVATE ${LOCALVAULT_ENGINE_INCLUDES}
)

target_compile_definitions(${PROJECT_NAME} PRIVATE
    ${LOCALVAULT_ENGINE_DEFS}
    LOCALVAULT_VERSION="${PROJECT_VERSION}"
)

target_compile_options(${PROJECT_NAME} PRIVATE
    ${LOCALVAULT_ARCH_FLAGS}
    -O3
    -fno-exceptions
    -fno-rtti
    -Wall
    -Wextra
    -Wno-unused-parameter
    -ffunction-sections
    -fdata-sections
)

target_link_options(${PROJECT_NAME} PRIVATE ${LOCALVAULT_LINK_FLAGS})
target_link_libraries(${PROJECT_NAME} PRIVATE ${LOCALVAULT_ENGINE_LIBS})
