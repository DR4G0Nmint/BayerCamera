#!/bin/sh
# Build bayer_hook.so for aarch64 Android.
set -e
cd "$(dirname "$0")"

NDK="${ANDROID_NDK_HOME:-$HOME/Android/Sdk/ndk}"
if [ ! -d "$NDK/toolchains" ]; then
    v=$(ls "$NDK" | sort -V | tail -1)
    NDK="$NDK/$v"
fi
CLANG=$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/aarch64-linux-android*-clang | sort -V | tail -1)
echo "Using $CLANG"
OUT="../../app/src/main/assets/bayer_hook.so"
mkdir -p "$(dirname "$OUT")"
"$CLANG" -shared -fPIC -O2 -s -fno-exceptions -fno-rtti \
    -o "$OUT" bayer_hook.c -ldl
ls -l "$OUT"
