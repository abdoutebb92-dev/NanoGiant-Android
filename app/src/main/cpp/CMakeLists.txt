cmake_minimum_required(VERSION 3.22.1)

project("nanogiant" VERSION 1.0.0 LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Helio G200 (2x Cortex-A76 + 6x Cortex-A55, ARMv8.2-A) flags:
# Enable dotprod + fp16 vector instructions, fast FP contraction, and ThinLTO.
if(ANDROID_ABI STREQUAL "arm64-v8a")
    add_compile_options(-O3 -march=armv8.2-a+dotprod+fp16 -ffp-contract=fast -fomit-frame-pointer -flto=thin)
    add_link_options(-flto=thin)
endif()

set(LLAMA_SRC "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/llama.cpp")
if(NOT EXISTS "${LLAMA_SRC}/CMakeLists.txt")
    message(FATAL_ERROR "Missing third_party/llama.cpp. Run: git clone --depth 1 https://github.com/ggml-org/llama.cpp third_party/llama.cpp")
endif()

add_subdirectory("${LLAMA_SRC}" build-llama)

add_library(nanogiant SHARED
    nanogiant_jni.cpp
)

target_include_directories(nanogiant PRIVATE
    "${LLAMA_SRC}"
    "${LLAMA_SRC}/common"
    "${LLAMA_SRC}/include"
    "${LLAMA_SRC}/ggml/include"
    "${LLAMA_SRC}/ggml/src"
)

target_link_libraries(nanogiant
    llama
    llama-common
    android
    log
)
