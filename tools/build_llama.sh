#!/bin/sh
# Builds llama.cpp (MIT, https://github.com/ggml-org/llama.cpp), the engine of the small model for commands, for Android arm64.
# Needs git, cmake and the NDK in ANDROID_NDK_HOME.
set -eu
cd "$(dirname "$0")/.."
REV=5090ef2882aa8c665218b633b840ef48afd186c0
SRC=${LLAMA:-$PWD/.llama}
OUT=$PWD/native-libs/arm64-v8a/llama
if [ ! -d "$SRC" ]; then
    git clone -q --filter=blob:none --no-checkout https://github.com/ggml-org/llama.cpp "$SRC"
    git -C "$SRC" checkout -q "$REV"
fi
# Only the processor: an answer of a dozen tokens is no quicker on the NPU.
cmake -S "$SRC" -B "$SRC/build-android" -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-31 -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
    -DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16 -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF \
    -DLLAMA_BUILD_COMMON=OFF -DLLAMA_BUILD_TOOLS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_SERVER=OFF
cmake --build "$SRC/build-android" --target llama -j "$(getconf _NPROCESSORS_ONLN)"
mkdir -p "$OUT"
find "$SRC/build-android" -name '*.a' -exec cp {} "$OUT/" \;
cp "$SRC"/include/llama.h "$SRC"/ggml/include/*.h "$OUT/"
