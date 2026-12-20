cmake_minimum_required(VERSION 3.22.1)

project(llama_latest_engine
    VERSION 2.0.0
    DESCRIPTION "LocalVault Latest llama.cpp Engine (libllama_latest.so)"
    LANGUAGES C CXX
)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_C_VISIBILITY_PRESET hidden)
set(CMAKE_VISIBILITY_INLINES_HIDDEN ON)

set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)

option(LOCALVAULT_ENABLE_VULKAN "Enable Vulkan GPU offload in Latest engine" OFF)
option(LOCALVAULT_ENABLE_MULTIMODAL "Enable clip/mtmd vision projector support" ON)
option(LOCALVAULT_ENABLE_WHISPER "Enable optional whisper.cpp offline STT linkage" OFF)
option(LOCALVAULT_ENABLE_SHERPA_ONNX "Enable optional Sherpa-ONNX linkage" OFF)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_USE_CPU ON CACHE BOOL "" FORCE)
set(GGML_VULKAN ${LOCALVAULT_ENABLE_VULKAN} CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

set(CPP_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/..")
set(LLAMA_CPP_DIR "${CPP_ROOT}/llama_latest" CACHE PATH "Path to latest llama.cpp master source")
if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    if(EXISTS "${CPP_ROOT}/llama.cpp/CMakeLists.txt")
        set(LLAMA_CPP_DIR "${CPP_ROOT}/llama.cpp")
    else()
        message(FATAL_ERROR "Latest llama.cpp source not found at ${LLAMA_CPP_DIR}")
    endif()
endif()

add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_BINARY_DIR}/llama_subbuild" EXCLUDE_FROM_ALL)

add_library(llama_latest SHARED
    "${CPP_ROOT}/llama_jni.cpp"
)

target_include_directories(llama_latest PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include"
)

target_compile_definitions(llama_latest PRIVATE
    LOCALVAULT_ENGINE_LATEST=1
    LOCALVAULT_ENGINE_NAME="LATEST"
)

target_compile_options(llama_latest PRIVATE
    -O3
    -fno-rtti
    -Wall
    -Wextra
    -Wno-unused-parameter
    -ffunction-sections
    -fdata-sections
    $<$<STREQUAL:${ANDROID_ABI},arm64-v8a>:-march=armv8-a+fp+simd>
)

if(LOCALVAULT_ENABLE_VULKAN)
    target_compile_definitions(llama_latest PRIVATE LOCALVAULT_HAS_VULKAN=1)
endif()

# Strict symbol isolation: -Bsymbolic keeps internal calls local, version script hides all llama_/ggml_ symbols.
target_link_options(llama_latest PRIVATE
    "-Wl,--gc-sections"
    "-Wl,--exclude-libs,ALL"
    "-Wl,-Bsymbolic"
    "-Wl,--version-script=${CPP_ROOT}/exports_latest.map"
    "-Wl,--no-undefined"
    "-Wl,-z,max-page-size=16384"
)
if(CMAKE_BUILD_TYPE STREQUAL "Release")
    target_link_options(llama_latest PRIVATE "-Wl,-s")
endif()

find_library(ANDROID_LOG_LIB log REQUIRED)
find_library(ANDROID_SYS_LIB android REQUIRED)

target_link_libraries(llama_latest PRIVATE
    llama
    ggml
    ${ANDROID_LOG_LIB}
    ${ANDROID_SYS_LIB}
)
