#!/bin/bash
# Builds raya-camera.zip, the Zygisk module; needs ANDROID_HOME with an NDK
set -euo pipefail
cd "$(dirname "$0")/.."
NDK=${ANDROID_NDK_HOME:-$(ls -d "$ANDROID_HOME"/ndk/* | sort -V | tail -1)}
TOOLS=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
JAR=$(ls -d "$ANDROID_HOME"/platforms/android-3[0-9]*/android.jar | sort -V | tail -1)
OUT=build/module; rm -rf $OUT; mkdir -p $OUT/classes $OUT/zip/zygisk
javac -Xlint:-options --release 11 -cp "$JAR" -d $OUT/classes module/src/ochki/*.java
"$TOOLS/d8" --release --min-api 31 --lib "$JAR" --output $OUT $(find $OUT/classes -name '*.class')
cp module/files/* $OUT/zip/; cp $OUT/classes.dex $OUT/zip/hook.dex
"$(ls -d "$NDK"/toolchains/llvm/prebuilt/*/bin | head -1)/aarch64-linux-android31-clang++" -std=c++20 -O2 -Wall -fPIC -shared -static-libstdc++ -fno-exceptions -fno-rtti -fvisibility=hidden \
  -Wl,-z,max-page-size=16384 -Wl,--no-undefined -o $OUT/zip/zygisk/arm64-v8a.so module/src/module.cpp -llog -landroid -lnativewindow
(cd $OUT/zip && zip -qr ../raya-camera.zip .)
unzip -l $OUT/raya-camera.zip
# Read by the root manager, which then offers the new version
sed -n 's/^version=//p;s/^versionCode=//p' module/files/module.prop | paste -sd' ' | { read -r v c; echo "{\"version\": \"$v\", \"versionCode\": $c, \"zipUrl\": \"https://github.com/davnozdu/raya/releases/download/apk/raya-camera.zip\", \"changelog\": \"https://raw.githubusercontent.com/davnozdu/raya/main/README.md\"}"; } > $OUT/raya-camera.json
cat $OUT/raya-camera.json
