cmake_minimum_required(VERSION 3.22.1)

project(localvault_unified_llama
    VERSION 3.0.0
    DESCRIPTION "LocalVault Unified llama.cpp Native Engine (ggml + clip + mtmd multimodal)"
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

option(LOCALVAULT_ENABLE_VULKAN "Enable Vulkan GPU offload in unified llama.cpp engine" OFF)
option(LOCALVAULT_ENABLE_MULTIMODAL "Enable clip/mtmd vision projector support" ON)
option(LOCALVAULT_ENABLE_WHISPER "Enable optional whisper.cpp offline STT static linkage" OFF)
option(LOCALVAULT_ENABLE_SHERPA_ONNX "Enable optional Sherpa-ONNX offline TTS/STT linkage" OFF)

set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)

set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_USE_CPU ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN ${LOCALVAULT_ENABLE_VULKAN} CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

# Locate the single up-to-date llama.cpp checkout
set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp" CACHE PATH "Path to unified llama.cpp source tree")
if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/llama_latest/CMakeLists.txt")
        set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama_latest")
    elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../../../native-core/third_party/llama_latest/CMakeLists.txt")
        set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../native-core/third_party/llama_latest")
    else()
        message(FATAL_ERROR "Unified llama.cpp source not found. Clone ggml-org/llama.cpp into app/src/main/cpp/llama.cpp.")
    endif()
endif()

message(STATUS "LocalVault Unified Engine: Building libllama_latest.so from ${LLAMA_CPP_DIR}")

# Detect multimodal libraries (modern tools/mtmd preferred, legacy examples/llava/clip fallback)
set(HAS_MTMD_SOURCE OFF)
set(HAS_CLIP_SOURCE OFF)
if(LOCALVAULT_ENABLE_MULTIMODAL)
    if(EXISTS "${LLAMA_CPP_DIR}/tools/mtmd/CMakeLists.txt")
        set(HAS_MTMD_SOURCE ON)
        set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
        message(STATUS "LocalVault Multimodal: Enabling mtmd (tools/mtmd)")
    elseif(EXISTS "${LLAMA_CPP_DIR}/examples/llava/clip.cpp")
        set(HAS_CLIP_SOURCE ON)
        message(STATUS "LocalVault Multimodal: Enabling legacy clip.cpp (examples/llava)")
    else()
        message(WARNING "LocalVault Multimodal: Neither tools/mtmd nor examples/llava/clip.cpp found; building text+embedding engine only.")
    endif()
endif()

# Single add_subdirectory guarantees zero duplicate ggml/llama target collisions
add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_BINARY_DIR}/llama_subbuild" EXCLUDE_FROM_ALL)

set(JNI_SOURCES
    "${CMAKE_CURRENT_SOURCE_DIR}/llama_jni.cpp"
)

if(HAS_CLIP_SOURCE AND NOT HAS_MTMD_SOURCE)
    list(APPEND JNI_SOURCES "${LLAMA_CPP_DIR}/examples/llava/clip.cpp")
endif()

add_library(llama_latest SHARED ${JNI_SOURCES})

target_include_directories(llama_latest PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include"
    "${LLAMA_CPP_DIR}/common"
)

if(HAS_MTMD_SOURCE)
    target_include_directories(llama_latest PRIVATE "${LLAMA_CPP_DIR}/tools/mtmd")
    target_compile_definitions(llama_latest PRIVATE LOCALVAULT_HAS_MTMD=1)
elseif(HAS_CLIP_SOURCE)
    target_include_directories(llama_latest PRIVATE "${LLAMA_CPP_DIR}/examples/llava")
    target_compile_definitions(llama_latest PRIVATE LOCALVAULT_HAS_CLIP=1)
endif()

if(LOCALVAULT_ENABLE_WHISPER)
    target_compile_definitions(llama_latest PRIVATE LOCALVAULT_HAS_WHISPER_BRIDGE=1)
endif()
if(LOCALVAULT_ENABLE_SHERPA_ONNX)
    target_compile_definitions(llama_latest PRIVATE LOCALVAULT_HAS_SHERPA_BRIDGE=1)
endif()

target_compile_definitions(llama_latest PRIVATE
    LOCALVAULT_ENGINE_UNIFIED=1
    LOCALVAULT_ENGINE_LATEST=1
    LOCALVAULT_ENGINE_NAME="UNIFIED"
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

# Strict symbol isolation + 16 KB page alignment for Android 15/16+
target_link_options(llama_latest PRIVATE
    "-Wl,--gc-sections"
    "-Wl,--exclude-libs,ALL"
    "-Wl,-Bsymbolic"
    "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports_latest.map"
    "-Wl,--no-undefined"
    "-Wl,-z,max-page-size=16384"
)
if(CMAKE_BUILD_TYPE STREQUAL "Release")
    target_link_options(llama_latest PRIVATE "-Wl,-s")
endif()

find_library(ANDROID_LOG_LIB log REQUIRED)
find_library(ANDROID_SYS_LIB android REQUIRED)

set(LINK_LIBS
    llama
    ggml
    ${ANDROID_LOG_LIB}
    ${ANDROID_SYS_LIB}
)

if(TARGET mtmd)
    list(APPEND LINK_LIBS mtmd)
endif()
if(TARGET common)
    list(APPEND LINK_LIBS common)
endif()

target_link_libraries(llama_latest PRIVATE ${LINK_LIBS})
