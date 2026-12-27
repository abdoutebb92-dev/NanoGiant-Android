#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LLAMA_DIR="${ROOT}/third_party/llama.cpp"
BUILD_DIR="${ROOT}/build-android-arm64"
INSTALL_DIR="${ROOT}/android-install"

: "${ANDROID_NDK:?Set ANDROID_NDK to the Android NDK installation directory}"
test -f "${ANDROID_NDK}/build/cmake/android.toolchain.cmake" || {
  echo "Invalid ANDROID_NDK: missing build/cmake/android.toolchain.cmake"
  exit 1
}

mkdir -p "${ROOT}/third_party"
if [ ! -d "${LLAMA_DIR}/.git" ]; then
  git clone --depth 1 https://github.com/ggml-org/llama.cpp "${LLAMA_DIR}"
fi

cmake -S "${LLAMA_DIR}" -B "${BUILD_DIR}" -G Ninja \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_TOOLCHAIN_FILE="${ANDROID_NDK}/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-28 \
  -DGGML_CPU_ARM_ARCH="armv8.2-a+dotprod+fp16" \
  -DGGML_CPU_KLEIDIAI=ON \
  -DGGML_NATIVE=OFF \
  -DGGML_OPENMP=OFF \
  -DGGML_LLAMAFILE=OFF \
  -DLLAMA_OPENSSL=OFF \
  -DLLAMA_BUILD_TESTS=OFF \
  -DLLAMA_BUILD_TOOLS=ON \
  -DLLAMA_BUILD_EXAMPLES=OFF \
  -DLLAMA_BUILD_SERVER=ON \
  -DLLAMA_BUILD_APP=OFF

cmake --build "${BUILD_DIR}" --config Release --parallel "${BUILD_JOBS:-4}" --target llama-cli

rm -rf "${INSTALL_DIR}"
install -D -m 755 "${BUILD_DIR}/bin/llama-cli" "${INSTALL_DIR}/bin/llama-cli"
find "${BUILD_DIR}/bin" -maxdepth 1 -type f -name 'lib*.so' -exec cp -a -t "${INSTALL_DIR}/bin/" {} +
test -n "$(find "${INSTALL_DIR}/bin" -maxdepth 1 -type f -name 'lib*.so' -print -quit)"
test -x "${INSTALL_DIR}/bin/llama-cli"

echo "Android ARM64 CLI staged at: ${INSTALL_DIR}"
file "${INSTALL_DIR}/bin/llama-cli"
