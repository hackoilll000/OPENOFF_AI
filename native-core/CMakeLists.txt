cmake_minimum_required(VERSION 3.22.1)
project(localvault_core LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

include(${CMAKE_CURRENT_SOURCE_DIR}/cmake/EngineOptions.cmake)

set(THIRD_PARTY_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party")
set(LV_INCLUDE_DIRS "${CMAKE_CURRENT_SOURCE_DIR}/include")
set(LV_LINK_LIBS log android atomic)
set(LV_COMPILE_DEFS "")

# ------------------------------------------------------------------------------
# stable-diffusion.cpp (offline image/video diffusion)
# ------------------------------------------------------------------------------
set(SD_DIR "${THIRD_PARTY_DIR}/stable-diffusion.cpp")
if (LOCALVAULT_ENABLE_SD)
    if (NOT EXISTS "${SD_DIR}/CMakeLists.txt" OR NOT IS_DIRECTORY "${SD_DIR}/src" OR NOT EXISTS "${SD_DIR}/ggml/CMakeLists.txt")
        message(FATAL_ERROR
            "LOCALVAULT_ENABLE_SD=ON but stable-diffusion.cpp is incomplete at ${SD_DIR}. "
            "Run ./native-core/scripts/vendor_deps.sh to clone stable-diffusion.cpp with src/ and ggml/.")
    endif()
    set(SD_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(SD_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(SD_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(SD_WEBP OFF CACHE BOOL "" FORCE)
    set(SD_CUDA OFF CACHE BOOL "" FORCE)
    set(SD_METAL OFF CACHE BOOL "" FORCE)
    set(SD_HIPBLAS OFF CACHE BOOL "" FORCE)
    set(SD_SYCL OFF CACHE BOOL "" FORCE)
    set(SD_MUSA OFF CACHE BOOL "" FORCE)
    set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(GGML_VULKAN ${LOCALVAULT_ENABLE_VULKAN} CACHE BOOL "" FORCE)
    add_subdirectory("${SD_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/sd_build" EXCLUDE_FROM_ALL)
    list(APPEND LV_INCLUDE_DIRS "${SD_DIR}")
    list(APPEND LV_LINK_LIBS stable-diffusion)
    list(APPEND LV_COMPILE_DEFS LOCALVAULT_HAS_SD=1)
endif()

# ------------------------------------------------------------------------------
# Optional llama.cpp inside unified core (app already ships librnllama*.so via AAR)
# ------------------------------------------------------------------------------
set(LLAMA_DIR "${THIRD_PARTY_DIR}/llama.cpp")
if (LOCALVAULT_ENABLE_LLAMA)
    if (EXISTS "${LLAMA_DIR}/CMakeLists.txt" AND IS_DIRECTORY "${LLAMA_DIR}/src")
        set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
        set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
        set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
        set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
        set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
        set(GGML_VULKAN ${LOCALVAULT_ENABLE_VULKAN} CACHE BOOL "" FORCE)
        add_subdirectory("${LLAMA_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama_build" EXCLUDE_FROM_ALL)
        list(APPEND LV_INCLUDE_DIRS "${LLAMA_DIR}/include")
        list(APPEND LV_LINK_LIBS llama)
        list(APPEND LV_COMPILE_DEFS LOCALVAULT_HAS_LLAMA=1)
    else()
        message(STATUS "llama.cpp source not vendored at ${LLAMA_DIR}; app uses bundled librnllama*.so.")
    endif()
endif()

# ------------------------------------------------------------------------------
# Optional whisper.cpp STT
# ------------------------------------------------------------------------------
set(WHISPER_DIR "${THIRD_PARTY_DIR}/whisper.cpp")
if (LOCALVAULT_ENABLE_WHISPER)
    if (EXISTS "${WHISPER_DIR}/CMakeLists.txt" AND IS_DIRECTORY "${WHISPER_DIR}/src")
        set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
        set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
        add_subdirectory("${WHISPER_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/whisper_build" EXCLUDE_FROM_ALL)
        list(APPEND LV_INCLUDE_DIRS "${WHISPER_DIR}/include")
        list(APPEND LV_LINK_LIBS whisper)
        list(APPEND LV_COMPILE_DEFS LOCALVAULT_HAS_WHISPER=1)
    else()
        message(STATUS "whisper.cpp source not vendored at ${WHISPER_DIR}; skipping native whisper link.")
    endif()
endif()

# ------------------------------------------------------------------------------
# Optional Sherpa-ONNX prebuilt TTS/VAD
# ------------------------------------------------------------------------------
set(SHERPA_DIR "${THIRD_PARTY_DIR}/sherpa-onnx")
if (LOCALVAULT_ENABLE_SHERPA)
    if (EXISTS "${SHERPA_DIR}/include/sherpa-onnx/c-api/c-api.h" AND EXISTS "${SHERPA_DIR}/lib/${ANDROID_ABI}/libsherpa-onnx-c-api.so")
        add_library(sherpa_onnx_prebuilt SHARED IMPORTED)
        set_target_properties(sherpa_onnx_prebuilt PROPERTIES
            IMPORTED_LOCATION "${SHERPA_DIR}/lib/${ANDROID_ABI}/libsherpa-onnx-c-api.so")
        list(APPEND LV_INCLUDE_DIRS "${SHERPA_DIR}/include")
        list(APPEND LV_LINK_LIBS sherpa_onnx_prebuilt)
        list(APPEND LV_COMPILE_DEFS LOCALVAULT_HAS_SHERPA_ONNX=1)
    else()
        message(STATUS "sherpa-onnx prebuilt not present for ${ANDROID_ABI}; skipping.")
    endif()
endif()

# ------------------------------------------------------------------------------
# Unified LocalVault native shared library (liblocalvault_core.so)
# ------------------------------------------------------------------------------
add_library(localvault_core SHARED
    src/device_hardware_probe.cpp
    src/engine_orchestrator.cpp
    src/text_vision_engine.cpp
    src/audio_engine.cpp
    src/image_gen_engine.cpp
    src/video_gen_engine.cpp
    src/jni_bridge.cpp
)

target_include_directories(localvault_core PRIVATE ${LV_INCLUDE_DIRS})
target_compile_definitions(localvault_core PRIVATE ${LV_COMPILE_DEFS})
target_compile_options(localvault_core PRIVATE
    -O3
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -Wall
    -Wextra
)
# Android 15+/16+ 16 KB ELF page alignment requirement
target_link_options(localvault_core PRIVATE
    -Wl,--gc-sections
    -Wl,-z,max-page-size=16384
)
target_link_libraries(localvault_core PRIVATE ${LV_LINK_LIBS})
