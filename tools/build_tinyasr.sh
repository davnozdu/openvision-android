#!/bin/sh
# Builds libtinyasr.a (GPL-3.0, https://github.com/dkaraush/tinyasr) for Android arm64. Needs rustup, cargo, git.
set -eu
cd "$(dirname "$0")/.."
REV=e20edf8ddb7e5b29e5565ad5bbf35b15285e59f0
SRC=${TINYASR:-$PWD/.tinyasr}
if [ ! -d "$SRC" ]; then
    git clone -q --filter=blob:none --no-checkout https://github.com/dkaraush/tinyasr "$SRC"
    git -C "$SRC" checkout -q "$REV"
fi
rustup target add aarch64-linux-android
(cd "$SRC" && cargo build --release --lib --features c-api --target aarch64-linux-android)
mkdir -p native-libs/arm64-v8a
cp "$SRC/target/aarch64-linux-android/release/libtinyasr.a" native-libs/arm64-v8a/
