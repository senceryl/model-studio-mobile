#!/usr/bin/env bash
set -euo pipefail

# Rebuilds optional prebuilt helpers (libtermux_sh.so, libxdg_open.so, libdevice_ctl.so).
# Gradle always compiles libstudio_pty.so from source to avoid duplicate JNI entries
# for Android ARM64 (arm64-v8a) with 16 KB ELF page alignment on Termux ARM64 or an Android NDK host.
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
mkdir -p "$SCRIPT_DIR/../app/src/main/jniLibs/arm64-v8a"
OUT_DIR="$(cd "$SCRIPT_DIR/../app/src/main/jniLibs/arm64-v8a" && pwd)"

CC="${CC:-}"
if [ -z "$CC" ]; then
  if command -v aarch64-linux-android26-clang >/dev/null 2>&1; then
    CC="aarch64-linux-android26-clang"
  elif [ "$(uname -m)" = "aarch64" ] && command -v clang >/dev/null 2>&1; then
    CC="clang"
  else
    echo "ERROR: Install clang on Termux ARM64 or add Android NDK aarch64-linux-android26-clang to PATH." >&2
    exit 1
  fi
fi

PAGE_FLAGS="-Wl,-z,max-page-size=16384 -Wl,--build-id=sha1"

echo "Compiling 16 KB-aligned native helpers with $CC -> $OUT_DIR"
"$CC" -O2 -fPIE -pie $PAGE_FLAGS -Wall -Wextra -o "$OUT_DIR/libtermux_sh.so" "$SCRIPT_DIR/termux_sh.c"
"$CC" -O2 -fPIE -pie $PAGE_FLAGS -Wall -Wextra -o "$OUT_DIR/libxdg_open.so" "$SCRIPT_DIR/xdg_open.c"
"$CC" -O2 -fPIE -pie $PAGE_FLAGS -Wall -Wextra -o "$OUT_DIR/libdevice_ctl.so" "$SCRIPT_DIR/device_ctl.c"
chmod 0755 "$OUT_DIR/libtermux_sh.so" "$OUT_DIR/libxdg_open.so" "$OUT_DIR/libdevice_ctl.so"
echo "Done."
