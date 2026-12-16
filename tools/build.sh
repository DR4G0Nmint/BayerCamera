#!/bin/sh
# Build bayer_cap as a static aarch64 binary and put it in the app assets.
# Set ANDROID_NDK_HOME if the default path is wrong.
set -e
cd "$(dirname "$0")"

NDK="${ANDROID_NDK_HOME:-$HOME/Android/Sdk/ndk}"
if [ ! -d "$NDK" ]; then
    echo "NDK not found. Set ANDROID_NDK_HOME." >&2
    exit 1
fi
if [ ! -d "$NDK/toolchains" ]; then
    v=$(ls "$NDK" | sort -V | tail -1)
    NDK="$NDK/$v"
fi

CLANG=$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/aarch64-linux-android*-clang | sort -V | tail -1)
OUT="../app/src/main/assets/bayer_cap"
echo "Using $CLANG"
"$CLANG" -O2 -static -s -o "$OUT" bayer_cap.c
ls -l "$OUT"
