cmake_minimum_required(VERSION 3.22.1)

project(localvault_core
    VERSION 1.0.0
    DESCRIPTION "LocalVault Offline llama.cpp C++20 Inference Engine"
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

# Mobile-optimized llama.cpp build options (no tests, servers, curl, or OpenSSL)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)

option(LOCALVAULT_ENABLE_VULKAN "Build llama.cpp with optional Vulkan GPU offload support" OFF)

set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "Disable OpenMP to avoid missing libomp.so and SIGILL on older SoCs" FORCE)
set(GGML_USE_CPU ON CACHE BOOL "" FORCE)
if(LOCALVAULT_ENABLE_VULKAN)
    set(GGML_VULKAN ON CACHE BOOL "Enable Vulkan GPU offload backend" FORCE)
else()
    set(GGML_VULKAN OFF CACHE BOOL "Default CPU-only backend for universal stability" FORCE)
endif()
set(BUILD_SHARED_LIBS OFF CACHE BOOL "Link llama/ggml statically into liblocalvault_core.so" FORCE)

# Resolve llama.cpp source directory (supports both app/src/main/cpp/llama.cpp and native-core/third_party/llama.cpp)
set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp")
if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../native-core/third_party/llama.cpp")
endif()

if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR
        "LocalVault: llama.cpp source not found. "
        "Clone https://github.com/ggml-org/llama.cpp into app/src/main/cpp/llama.cpp "
        "or check out git submodules recursively."
    )
endif()

message(STATUS "LocalVault: Using llama.cpp at ${LLAMA_CPP_DIR}")
add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_BINARY_DIR}/llama_build" EXCLUDE_FROM_ALL)

add_library(localvault_core SHARED
    llama_jni.cpp
)

target_include_directories(localvault_core PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include"
)

target_compile_options(localvault_core PRIVATE
    -O3
    -fno-rtti
    -Wall
    -Wextra
    -Wno-unused-parameter
    -ffunction-sections
    -fdata-sections
)

if(ANDROID_ABI STREQUAL "armeabi-v7a")
    message(STATUS "LocalVault: Applying safe 32-bit NEON flags for armeabi-v7a")
    target_compile_options(localvault_core PRIVATE -mfpu=neon-vfpv4)
    target_compile_definitions(localvault_core PRIVATE GGML_USE_CPU=1 LOCALVAULT_ABI_32BIT=1)
endif()

if(LOCALVAULT_ENABLE_VULKAN)
    target_compile_definitions(localvault_core PRIVATE LOCALVAULT_HAS_VULKAN=1)
endif()

# Android 15+/16+ 16 KB page-size alignment, strict symbol resolution, and dead-code stripping
target_link_options(localvault_core PRIVATE
    "-Wl,--gc-sections"
    "-Wl,--exclude-libs,ALL"
    "-Wl,--no-undefined"
    "-Wl,-z,max-page-size=16384"
)
if(CMAKE_BUILD_TYPE STREQUAL "Release")
    target_link_options(localvault_core PRIVATE "-Wl,-s")
endif()

find_library(ANDROID_LOG_LIB log REQUIRED)
find_library(ANDROID_SYS_LIB android REQUIRED)

target_link_libraries(localvault_core PRIVATE
    llama
    ggml
    ${ANDROID_LOG_LIB}
    ${ANDROID_SYS_LIB}
)
