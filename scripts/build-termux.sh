#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LLAMA_DIR="${ROOT}/third_party/llama.cpp"
BUILD_DIR="${ROOT}/build-termux"
INSTALL_DIR="${ROOT}/termux-install"

for tool in cmake clang++ ninja git; do
  if ! command -v "${tool}" >/dev/null 2>&1; then
    echo "Missing ${tool}. Install: pkg install git cmake ninja clang"
    exit 1
  fi
done

mkdir -p "${ROOT}/third_party"
if [ ! -d "${LLAMA_DIR}/.git" ]; then
  git clone --depth 1 https://github.com/ggml-org/llama.cpp "${LLAMA_DIR}"
else
  git -C "${LLAMA_DIR}" pull --ff-only
fi

cmake -S "${LLAMA_DIR}" -B "${BUILD_DIR}" -G Ninja \\
  -DCMAKE_BUILD_TYPE=Release \\
  -DGGML_CPU_KLEIDIAI=ON \\
  -DGGML_OPENMP=OFF \\
  -DGGML_LLAMAFILE=OFF \\
  -DGGML_NATIVE=OFF \\
  -DLLAMA_OPENSSL=OFF \\
  -DLLAMA_BUILD_TESTS=OFF \\
  -DLLAMA_BUILD_TOOLS=OFF \\
  -DLLAMA_BUILD_EXAMPLES=ON \\
  -DLLAMA_BUILD_SERVER=OFF \\
  -DLLAMA_BUILD_APP=OFF

cmake --build "${BUILD_DIR}" --parallel "${BUILD_JOBS:-4}"
cmake --install "${BUILD_DIR}" --prefix "${INSTALL_DIR}"

test -x "${INSTALL_DIR}/bin/llama-cli"

echo
echo "Termux CLI build completed: ${INSTALL_DIR}"
grep -E '^GGML_CPU_KLEIDIAI:' "${BUILD_DIR}/CMakeCache.txt" || true
