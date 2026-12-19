#!/usr/bin/env bash
set -euo pipefail
NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_ROOT:-${ANDROID_NDK_HOME:-}}}"
[ -d "$NDK" ] || { echo "Android NDK not found on this runner"; exit 1; }
rm -rf /tmp/qjs-src
git clone --depth 1 https://github.com/quickjs-ng/quickjs.git /tmp/qjs-src
for ABI in arm64-v8a armeabi-v7a; do
  B="/tmp/qjs-build-$ABI"
  cmake -S /tmp/qjs-src -B "$B" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-24 \
    -DCMAKE_BUILD_TYPE=Release
  cmake --build "$B" -j"$(nproc)" --target qjs_exe || cmake --build "$B" -j"$(nproc)"
  BIN="$(find "$B" -maxdepth 2 -type f -name qjs | head -1)"
  [ -n "$BIN" ] || { echo "qjs was not built for $ABI"; exit 1; }
  mkdir -p "app/src/main/jniLibs/$ABI"
  cp "$BIN" "app/src/main/jniLibs/$ABI/libqjs.so"
  echo "built $ABI: $(ls -l "app/src/main/jniLibs/$ABI/libqjs.so")"
done
