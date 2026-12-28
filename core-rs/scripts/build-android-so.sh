#!/usr/bin/env bash
# Build 16KB ELF-aligned Android arm64-v8a libmio_ffi.so on Linux/macOS (CI & local parity with build-android-so.ps1).
set -euo pipefail

PROFILE="${1:-release}"
if [[ "$PROFILE" != "release" && "$PROFILE" != "debug" ]]; then
  echo "Usage: $0 [release|debug]" >&2
  exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
CORE_RS="$REPO_ROOT/core-rs"
OUT_DIR="$REPO_ROOT/android/platform/rustcore/src/main/jniLibs/arm64-v8a"

NDK_ROOT="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [[ -z "$NDK_ROOT" ]]; then
  SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  if [[ -z "$SDK_ROOT" || ! -d "$SDK_ROOT/ndk" ]]; then
    echo "error: ANDROID_NDK_HOME / ANDROID_HOME/ndk not found" >&2
    exit 1
  fi
  NDK_ROOT="$(find "$SDK_ROOT/ndk" -mindepth 1 -maxdepth 1 -type d | sort -r | head -n 1)"
fi
if [[ -z "$NDK_ROOT" || ! -d "$NDK_ROOT" ]]; then
  echo "error: resolved Android NDK directory does not exist: $NDK_ROOT" >&2
  exit 1
fi

UNAME_S="$(uname -s)"
UNAME_M="$(uname -m)"
case "$UNAME_S" in
  Linux*) HOST_TAG="linux-x86_64" ;;
  Darwin*)
    if [[ -d "$NDK_ROOT/toolchains/llvm/prebuilt/darwin-arm64" && "$UNAME_M" == "arm64" ]]; then
      HOST_TAG="darwin-arm64"
    else
      HOST_TAG="darwin-x86_64"
    fi
    ;;
  *)
    echo "error: unsupported host OS for build-android-so.sh: $UNAME_S (use build-android-so.ps1 on Windows)" >&2
    exit 1
    ;;
esac

BIN_DIR="$NDK_ROOT/toolchains/llvm/prebuilt/$HOST_TAG/bin"
CLANG="$BIN_DIR/aarch64-linux-android26-clang"
AR="$BIN_DIR/llvm-ar"
READELF="$BIN_DIR/llvm-readelf"

for tool in "$CLANG" "$AR" "$READELF"; do
  if [[ ! -x "$tool" ]]; then
    echo "error: missing NDK toolchain binary: $tool" >&2
    exit 1
  fi
done

echo "[mio-android-so] NDK: $NDK_ROOT"
echo "[mio-android-so] Target: aarch64-linux-android ($PROFILE)"

export CC_aarch64_linux_android="$CLANG"
export AR_aarch64_linux_android="$AR"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CLANG"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_AR="$AR"

RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384"
if [[ "$PROFILE" == "release" ]]; then
  RUSTFLAGS="$RUSTFLAGS -C force-unwind-tables=no"
  export CFLAGS_aarch64_linux_android="-Oz -fno-asynchronous-unwind-tables -fno-unwind-tables"
fi
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="$RUSTFLAGS"

# Ensure crates are fetched in clean CI environments before seeding LP64 AArch64 QuickJS bindings.
cargo fetch --manifest-path "$CORE_RS/Cargo.toml" --target aarch64-linux-android

CARGO_HOME_DIR="${CARGO_HOME:-$HOME/.cargo}"
REGISTRY_SRC="$CARGO_HOME_DIR/registry/src"
if [[ -d "$REGISTRY_SRC" ]]; then
  while IFS= read -r -d '' rquickjs_dir; do
    b_dir="$rquickjs_dir/src/bindings"
    dst="$b_dir/aarch64-linux-android.rs"
    gnu="$b_dir/aarch64-unknown-linux-gnu.rs"
    musl="$b_dir/aarch64-unknown-linux-musl.rs"
    if [[ ! -f "$dst" && -f "$gnu" && -f "$musl" ]]; then
      if cmp -s "$gnu" "$musl"; then
        cp -f "$gnu" "$dst"
        echo "[mio-android-so] Seeded LP64 AArch64 QuickJS binding: $dst"
      fi
    fi
  done < <(find "$REGISTRY_SRC" -mindepth 2 -maxdepth 2 -type d -name "rquickjs-sys-*" -print0)
fi

BUILD_ARGS=(build --manifest-path "$CORE_RS/Cargo.toml" -p mio-ffi --target aarch64-linux-android)
if [[ "$PROFILE" == "release" ]]; then
  BUILD_ARGS+=(--release)
fi

cargo "${BUILD_ARGS[@]}"

TARGET_DIR="${CARGO_TARGET_DIR:-$CORE_RS/target}"
SO_SRC="$TARGET_DIR/aarch64-linux-android/$PROFILE/libmio_ffi.so"
if [[ ! -f "$SO_SRC" ]]; then
  echo "error: compiled artifact not found: $SO_SRC" >&2
  exit 1
fi

mkdir -p "$OUT_DIR"
SO_DST="$OUT_DIR/libmio_ffi.so"
cp -f "$SO_SRC" "$SO_DST"

SIZE_BYTES="$(wc -c < "$SO_DST" | tr -d ' ')"
GIT_REV="$(git -C "$REPO_ROOT" rev-parse --short HEAD 2>/dev/null || echo unknown)"
if command -v sha256sum >/dev/null 2>&1; then
  SO_SHA="$(sha256sum "$SO_DST" | awk '{print $1}')"
else
  SO_SHA="$(shasum -a 256 "$SO_DST" | awk '{print $1}')"
fi
echo "[mio-android-so] Output: $SO_DST ($SIZE_BYTES bytes, git=$GIT_REV, sha256=${SO_SHA:0:16})"

echo "[mio-android-so] ELF LOAD alignment check:"
BAD_ALIGN=0
while IFS= read -r line; do
  echo "  $line"
  if [[ ! "$line" =~ 0x4000[[:space:]]*$ ]]; then
    BAD_ALIGN=1
  fi
done < <("$READELF" -lW "$SO_DST" | grep "LOAD")

if [[ "$BAD_ALIGN" -ne 0 ]]; then
  echo "error: 16KB ELF alignment gate failed (LOAD segment not aligned to 0x4000)" >&2
  exit 1
fi
