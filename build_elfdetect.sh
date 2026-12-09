#!/bin/bash
set -euo pipefail

NDK_PATH="${ANDROID_HOME:-/opt/android-sdk}/ndk/27.2.12479018"
if [ ! -d "$NDK_PATH" ]; then
    NDK_PATH="/opt/android-sdk-arm64/ndk/27.2.12479018"
fi
if [ ! -d "$NDK_PATH" ]; then
    echo "NDK not found at $NDK_PATH"
    echo "Set ANDROID_HOME or install NDK r27c"
    exit 1
fi

TOOLCHAIN="$NDK_PATH/toolchains/llvm/prebuilt/linux-x86_64"
CC="$TOOLCHAIN/bin/aarch64-linux-android31-clang"
AR="$TOOLCHAIN/bin/llvm-ar"
STRIP="$TOOLCHAIN/bin/llvm-strip"

SRC_DIR="/root/projects/vscode/vscode-android/native/elfdetect"
OUT_DIR="/root/projects/vscode/vscode-android/android-app/app/src/main/jniLibs/arm64-v8a"

mkdir -p "$OUT_DIR"

echo "Building elfdetect..."
$CC -shared -fPIC -O2 \
    -I"$SRC_DIR" \
    "$SRC_DIR/elfdetect.c" \
    -o "$OUT_DIR/libelfdetect.so" \
    -llog -ldl

$STRIP "$OUT_DIR/libelfdetect.so"

echo "Built: $OUT_DIR/libelfdetect.so"
ls -la "$OUT_DIR/libelfdetect.so"

echo "Copying prebuilt libraries..."
cp /root/projects/vscode/vscode-android/prebuilt/pty.node "$OUT_DIR/libpty.so"
cp /root/projects/vscode/vscode-android/prebuilt/watcher.node "$OUT_DIR/libwatcher.so"
cp /root/projects/vscode/vscode-android/prebuilt/sqlite3.node "$OUT_DIR/libvscodesqlite3.so"
cp /root/projects/vscode/vscode-android/prebuilt/spdlog.node "$OUT_DIR/libspdlog.so"
cp /root/projects/vscode/vscode-android/prebuilt/argon2.node "$OUT_DIR/libargon2.so"

echo "Done. jniLibs contents:"
ls -la "$OUT_DIR/"