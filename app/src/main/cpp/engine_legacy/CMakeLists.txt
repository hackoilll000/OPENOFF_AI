cmake_minimum_required(VERSION 3.22.1)

project(llama_legacy_engine
    VERSION 1.0.0
    DESCRIPTION "LocalVault Legacy llama.cpp Engine (libllama_legacy.so)"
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

set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_USE_CPU ON CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

set(CPP_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/..")
set(LLAMA_CPP_DIR "${CPP_ROOT}/llama_legacy" CACHE PATH "Path to stable legacy llama.cpp source")
if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "Legacy llama.cpp source not found at ${LLAMA_CPP_DIR}")
endif()

add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_BINARY_DIR}/llama_subbuild" EXCLUDE_FROM_ALL)

add_library(llama_legacy SHARED
    "${CPP_ROOT}/llama_jni.cpp"
)

target_include_directories(llama_legacy PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include"
)

target_compile_definitions(llama_legacy PRIVATE
    LOCALVAULT_ENGINE_LEGACY=1
    LOCALVAULT_ENGINE_NAME="LEGACY"
)

target_compile_options(llama_legacy PRIVATE
    -O3
    -fno-rtti
    -Wall
    -Wextra
    -Wno-unused-parameter
    -ffunction-sections
    -fdata-sections
)

# Strict symbol isolation: -Bsymbolic + exports_legacy.map prevents ANY symbol collision with libllama_latest.so.
target_link_options(llama_legacy PRIVATE
    "-Wl,--gc-sections"
    "-Wl,--exclude-libs,ALL"
    "-Wl,-Bsymbolic"
    "-Wl,--version-script=${CPP_ROOT}/exports_legacy.map"
    "-Wl,--no-undefined"
    "-Wl,-z,max-page-size=16384"
)
if(CMAKE_BUILD_TYPE STREQUAL "Release")
    target_link_options(llama_legacy PRIVATE "-Wl,-s")
endif()

find_library(ANDROID_LOG_LIB log REQUIRED)
find_library(ANDROID_SYS_LIB android REQUIRED)

target_link_libraries(llama_legacy PRIVATE
    llama
    ggml
    ${ANDROID_LOG_LIB}
    ${ANDROID_SYS_LIB}
)
