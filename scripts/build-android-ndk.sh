#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LLAMA_DIR="${ROOT}/third_party/llama.cpp"
BUILD_DIR="${ROOT}/build-android-arm64"
INSTALL_DIR="${ROOT}/android-install"

: "${ANDROID_NDK:?Set ANDROID_NDK to the Android NDK installation directory}"

if [ ! -f "${ANDROID_NDK}/build/cmake/android.toolchain.cmake" ]; then
  echo "Invalid ANDROID_NDK: missing build/cmake/android.toolchain.cmake"
  exit 1
fi

mkdir -p "${ROOT}/third_party"
if [ ! -d "${LLAMA_DIR}/.git" ]; then
  git clone --depth 1 https://github.com/ggml-org/llama.cpp "${LLAMA_DIR}"
fi

cmake -S "${LLAMA_DIR}" -B "${BUILD_DIR}" -G Ninja \\
  -DCMAKE_BUILD_TYPE=Release \\
  -DCMAKE_TOOLCHAIN_FILE="${ANDROID_NDK}/build/cmake/android.toolchain.cmake" \\
  -DANDROID_ABI=arm64-v8a \\
  -DANDROID_PLATFORM=android-28 \\
  -DGGML_CPU_KLEIDIAI=ON \\
  -DGGML_NATIVE=OFF \\
  -DGGML_OPENMP=OFF \\
  -DGGML_LLAMAFILE=OFF \\
  -DLLAMA_OPENSSL=OFF \\
  -DLLAMA_BUILD_TESTS=OFF \\
  -DLLAMA_BUILD_TOOLS=OFF \\
  -DLLAMA_BUILD_EXAMPLES=ON \\
  -DLLAMA_BUILD_SERVER=OFF \\
  -DLLAMA_BUILD_APP=OFF

cmake --build "${BUILD_DIR}" --config Release --parallel "${BUILD_JOBS:-4}"
cmake --install "${BUILD_DIR}" --prefix "${INSTALL_DIR}" --config Release

test -x "${INSTALL_DIR}/bin/llama-cli"

echo
echo "Android ARM64 CLI build completed: ${INSTALL_DIR}"
grep -E '^GGML_CPU_KLEIDIAI:' "${BUILD_DIR}/CMakeCache.txt" || true
