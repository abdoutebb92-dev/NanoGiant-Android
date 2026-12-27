#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LLAMA_DIR="${ROOT}/third_party/llama.cpp"
BUILD_DIR="${ROOT}/build-termux"

if ! command -v cmake >/dev/null 2>&1 || ! command -v clang++ >/dev/null 2>&1; then
  echo "Missing build tools. Install: pkg install git cmake ninja clang make"
  exit 1
fi

mkdir -p "${ROOT}/third_party"
if [ ! -d "${LLAMA_DIR}/.git" ]; then
  git clone --depth 1 https://github.com/ggml-org/llama.cpp "${LLAMA_DIR}"
else
  git -C "${LLAMA_DIR}" fetch --depth 1 origin
  git -C "${LLAMA_DIR}" pull --ff-only
fi

cmake -S "${LLAMA_DIR}" -B "${BUILD_DIR}" -G Ninja \
  -DCMAKE_BUILD_TYPE=Release \
  -DGGML_CPU_KLEIDIAI=ON \
  -DGGML_OPENMP=OFF \
  -DGGML_LLAMAFILE=OFF \
  -DGGML_NATIVE=OFF \
  -DLLAMA_BUILD_TESTS=OFF \
  -DLLAMA_BUILD_EXAMPLES=ON \
  -DLLAMA_BUILD_SERVER=ON

cmake --build "${BUILD_DIR}" --parallel "${BUILD_JOBS:-4}"

echo
echo "Build completed: ${BUILD_DIR}"
echo "KleidiAI CMake setting:"
grep -E '^GGML_CPU_KLEIDIAI:' "${BUILD_DIR}/CMakeCache.txt" || true
