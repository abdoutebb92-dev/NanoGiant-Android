#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LLAMA_DIR="${ROOT}/third_party/llama.cpp"
BUILD_DIR="${ROOT}/build-android-arm64"

: "${ANDROID_NDK:?Set ANDROID_NDK to the Android NDK installation directory}"

if [ ! -d "${ANDROID_NDK}" ]; then
  echo "ANDROID_NDK directory does not exist: ${ANDROID_NDK}"
  exit 1
fi

mkdir -p "${ROOT}/third_party"
if [ ! -d "${LLAMA_DIR}/.git" ]; then
  git clone --depth 1 https://github.com/ggml-org/llama.cpp "${LLAMA_DIR}"
fi

cmake -S "${LLAMA_DIR}" -B "${BUILD_DIR}" -G Ninja \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_TOOLCHAIN_FILE="${ANDROID_NDK}/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-28 \
  -DGGML_CPU_KLEIDIAI=ON \
  -DGGML_NATIVE=OFF \
  -DGGML_OPENMP=OFF \
  -DGGML_LLAMAFILE=OFF \
  -DLLAMA_BUILD_TESTS=OFF \
  -DLLAMA_BUILD_EXAMPLES=ON \
  -DLLAMA_BUILD_SERVER=OFF

cmake --build "${BUILD_DIR}" --parallel "${BUILD_JOBS:-4}"

echo
echo "Android ARM64 build completed: ${BUILD_DIR}"
grep -E '^GGML_CPU_KLEIDIAI:' "${BUILD_DIR}/CMakeCache.txt" || true
