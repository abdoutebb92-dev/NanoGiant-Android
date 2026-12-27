# NanoGiant-Android

An experimental on-device reasoning system built around [llama.cpp](https://github.com/ggml-org/llama.cpp), targeting Android ARM64 devices.

## Goals

- Run a compact GGUF language model locally.
- Build the inference engine with ARM KleidiAI kernels where supported.
- Add a task router, retrieval-augmented generation (RAG), expert prompts/adapters, and answer verification.
- Measure quality, latency, memory use, and thermal behavior before making performance claims.

> NanoGiant does not turn a 1B model into a general-purpose 30B model. The goal is to improve task-specific results through tools, retrieval, specialization, and additional inference-time computation.

## Repository layout

- `scripts/build-termux.sh`: native build inside Termux on an ARM64 Android device.
- `scripts/build-android-ndk.sh`: cross-compile llama.cpp for Android ARM64 using the NDK.
- `.github/workflows/android-build.yml`: reproducible GitHub Actions Android build.
- `nanogiant/`: initial orchestration prototype.

The upstream llama.cpp source is cloned during builds; it is not copied or forked into this repository.

## Build on the phone (Termux)

Install the build tools:

```bash
pkg update
pkg install git cmake ninja clang make
```

Then run:

```bash
git clone https://github.com/abdoutebb92-dev/NanoGiant-Android.git
cd NanoGiant-Android
bash scripts/build-termux.sh
```

The script enables `GGML_CPU_KLEIDIAI`. CMake fetches the pinned KleidiAI release source when configuring the upstream project. An enabled CMake option means the optimized kernels are compiled where applicable; it does not mean every operator uses KleidiAI.

## Build with Android NDK

Set `ANDROID_NDK` to an installed NDK directory and run:

```bash
export ANDROID_NDK=/path/to/android-ndk
bash scripts/build-android-ndk.sh
```

## Current status

This is the initial project scaffold. Runtime routing, RAG, adapters, and evaluation are planned components, not yet a completed integrated application.

## Performance validation

Always compare:
1. upstream llama.cpp CPU build;
2. the same build with KleidiAI enabled;
3. identical model file, prompt, context length, thread count, and thermal conditions.

Record prompt processing speed, generation tokens/second, peak memory, and device temperature.
