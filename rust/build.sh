#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT_DIR/rust"

echo "==> [1/3] Running Rust workspace unit tests..."
cargo test --workspace

echo "==> [2/3] Building native PC binary (coloros-globalizer)..."
cargo build --release -p globalizer-pc
cp -f target/release/coloros-globalizer "$ROOT_DIR/coloros-globalizer"
chmod +x "$ROOT_DIR/coloros-globalizer"
echo "    -> $ROOT_DIR/coloros-globalizer ($(du -h "$ROOT_DIR/coloros-globalizer" | awk '{print $1}'))"

if command -v cargo-ndk >/dev/null 2>&1; then
  echo "==> [3/3] Building Android arm64-v8a JNI library (libglobalizer_jni.so)..."
  cargo ndk -t arm64-v8a -P 31 -o "$ROOT_DIR/android/app/src/main/jniLibs" build --release -p globalizer-jni
  echo "    -> $ROOT_DIR/android/app/src/main/jniLibs/arm64-v8a/libglobalizer_jni.so"
else
  echo "==> [3/3] Skipping Android JNI (install cargo-ndk + Android NDK to build .so)"
fi
