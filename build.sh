#!/usr/bin/env bash
set -euo pipefail

[[ -f "$HOME/.cargo/env" ]] && source "$HOME/.cargo/env"

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MODULE_DIR="$ROOT_DIR/module"
BIN_OUT_DIR="$MODULE_DIR/bin"
DIST_DIR="$ROOT_DIR/dist"
VERSION="${CREDGUARD_VERSION:-${VERSION:-v0.4.0-beta.1}}"
ZIP_PATH="$DIST_DIR/credguard-$VERSION.zip"

BUILD_EBPF=1
BUILD_USERSPACE=1
BUILD_PROBE=0
MAKE_ZIP=1
TARGET_MODE="auto"

while [[ $# -gt 0 ]]; do
  case "$1" in
    --ebpf-only)
      BUILD_USERSPACE=0
      shift
      ;;
    --userspace-only)
      BUILD_EBPF=0
      shift
      ;;
    --skip-zip)
      MAKE_ZIP=0
      shift
      ;;
    --build-probe)
      BUILD_PROBE=1
      shift
      ;;
    --target)
      TARGET_MODE="${2:-}"
      if [[ -z "$TARGET_MODE" ]]; then
        echo "ERROR: --target requires auto, android, or musl" >&2
        exit 1
      fi
      shift 2
      ;;
    -h|--help)
      echo "Usage: ./build.sh [--ebpf-only] [--userspace-only] [--build-probe] [--skip-zip] [--target auto|android|musl]"
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

find_android_linker() {
  local linker="${CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER:-}"
  if [[ -n "$linker" && -x "$linker" ]]; then
    printf '%s\n' "$linker"
    return 0
  fi

  local ndk_root="${ANDROID_NDK_HOME:-${NDK_HOME:-}}"
  if [[ -n "$ndk_root" ]]; then
    local clang_dir="$ndk_root/toolchains/llvm/prebuilt/linux-x86_64/bin"
    if [[ -x "$clang_dir/aarch64-linux-android35-clang" ]]; then
      printf '%s\n' "$clang_dir/aarch64-linux-android35-clang"
      return 0
    fi
    linker="$(find "$clang_dir" -maxdepth 1 -name 'aarch64-linux-android*-clang' 2>/dev/null | sort -V | tail -n1 || true)"
    if [[ -n "$linker" && -x "$linker" ]]; then
      printf '%s\n' "$linker"
      return 0
    fi
  fi
  return 1
}

mkdir -p "$BIN_OUT_DIR"

if [[ "$BUILD_EBPF" -eq 1 ]]; then
  if ! command -v bpf-linker >/dev/null 2>&1; then
    echo "ERROR: bpf-linker not found in PATH." >&2
    echo "Install it in WSL/Linux first: cargo install bpf-linker" >&2
    exit 1
  fi

  EBPF_TARGET_DIR="${CARGO_TARGET_DIR:-$ROOT_DIR/credguard-ebpf/target}"
  echo "==> Building credguard-ebpf (bpfel-unknown-none)..."
  (
    cd "$ROOT_DIR/credguard-ebpf"
    CARGO_TARGET_DIR="$EBPF_TARGET_DIR" cargo build --release
  )

  cp "$EBPF_TARGET_DIR/bpfel-unknown-none/release/credguard-ebpf" \
    "$BIN_OUT_DIR/credguard.bpf.o"
  echo "    Wrote $BIN_OUT_DIR/credguard.bpf.o"
fi

build_rust_package() {
  local pkg="$1"
  local user_target_dir="$2"
  local rust_target="$3"
  local android_linker="$4"

  if [[ "$rust_target" == "aarch64-linux-android" ]]; then
    echo "==> Building $pkg ($rust_target) using $android_linker..."
    CARGO_TARGET_DIR="$user_target_dir" \
    CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$android_linker" \
    RUSTFLAGS="${RUSTFLAGS:-} -C link-arg=-Wl,-z,max-page-size=16384" \
      cargo build --manifest-path "$ROOT_DIR/Cargo.toml" \
      -p "$pkg" \
      --target "$rust_target" \
      --release
  else
    if ! rustup target list --installed | grep -qx 'aarch64-unknown-linux-musl'; then
      echo "ERROR: Target aarch64-unknown-linux-musl not installed." >&2
      echo "Run: rustup target add aarch64-unknown-linux-musl" >&2
      exit 1
    fi
    local host_triple rust_lld
    host_triple="$(rustc -vV | awk '/^host:/{print $2}')"
    rust_lld="$(rustc --print sysroot)/lib/rustlib/$host_triple/bin/rust-lld"
    if [[ ! -x "$rust_lld" ]]; then
      echo "ERROR: rust-lld not found at $rust_lld" >&2
      exit 1
    fi
    echo "==> Building static $pkg ($rust_target) using $rust_lld..."
    CARGO_TARGET_DIR="$user_target_dir" \
    CARGO_TARGET_AARCH64_UNKNOWN_LINUX_MUSL_LINKER="$rust_lld" \
    RUSTFLAGS="${RUSTFLAGS:-} -Z unstable-options -C linker-flavor=gnu-lld -C link-self-contained=yes -C target-feature=+crt-static" \
      cargo build --manifest-path "$ROOT_DIR/Cargo.toml" \
      -p "$pkg" \
      --target "$rust_target" \
      --release
  fi
}

resolve_rust_target() {
  local android_linker="$1"
  case "$TARGET_MODE" in
    android)
      if [[ -z "$android_linker" ]]; then
        echo "ERROR: Missing aarch64-linux-android linker in Linux/WSL." >&2
        echo "Set ANDROID_NDK_HOME or CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER." >&2
        exit 1
      fi
      printf '%s\n' "aarch64-linux-android"
      ;;
    musl)
      printf '%s\n' "aarch64-unknown-linux-musl"
      ;;
    auto)
      if [[ -n "$android_linker" ]]; then
        printf '%s\n' "aarch64-linux-android"
      elif rustup target list --installed | grep -qx 'aarch64-unknown-linux-musl'; then
        printf '%s\n' "aarch64-unknown-linux-musl"
      else
        echo "ERROR: No Android NDK linker found and aarch64-unknown-linux-musl is not installed." >&2
        echo "Either run 'rustup target add aarch64-unknown-linux-musl' (zero NDK static build)" >&2
        echo "or set ANDROID_NDK_HOME=/path/to/linux-android-ndk." >&2
        exit 1
      fi
      ;;
    *)
      echo "ERROR: Invalid --target '$TARGET_MODE' (expected auto, android, or musl)" >&2
      exit 1
      ;;
  esac
}

if [[ "$BUILD_USERSPACE" -eq 1 || "$BUILD_PROBE" -eq 1 ]]; then
  USER_TARGET_DIR="${CARGO_TARGET_DIR:-$ROOT_DIR/target}"
  ANDROID_LINKER="$(find_android_linker || true)"
  RUST_TARGET="$(resolve_rust_target "$ANDROID_LINKER")"

  if [[ "$BUILD_USERSPACE" -eq 1 ]]; then
    build_rust_package "credguard" "$USER_TARGET_DIR" "$RUST_TARGET" "$ANDROID_LINKER"
    cp "$USER_TARGET_DIR/$RUST_TARGET/release/credguard" \
      "$BIN_OUT_DIR/credguard"
    echo "    Wrote $BIN_OUT_DIR/credguard"
  fi

  if [[ "$BUILD_PROBE" -eq 1 ]]; then
    build_rust_package "probe-bin" "$USER_TARGET_DIR" "$RUST_TARGET" "$ANDROID_LINKER"
    PROBE_JNI_DIR="$ROOT_DIR/android/probe/src/main/jniLibs/arm64-v8a"
    mkdir -p "$PROBE_JNI_DIR"
    cp "$USER_TARGET_DIR/$RUST_TARGET/release/probe-bin" \
      "$PROBE_JNI_DIR/libprobe_bin.so"
    echo "    Wrote $PROBE_JNI_DIR/libprobe_bin.so"
  fi
fi

if [[ "$MAKE_ZIP" -eq 1 ]]; then
  if [[ ! -f "$BIN_OUT_DIR/credguard.bpf.o" || ! -f "$BIN_OUT_DIR/credguard" ]]; then
    echo "ERROR: module/bin/credguard.bpf.o and module/bin/credguard must both exist to package zip." >&2
    exit 1
  fi

  mkdir -p "$DIST_DIR"
  rm -f "$ZIP_PATH"

  STAGE_DIR="$(mktemp -d "${TMPDIR:-/tmp}/credguard-pkg.XXXXXX")"
  trap 'rm -rf "$STAGE_DIR"' EXIT
  cp -a "$MODULE_DIR/." "$STAGE_DIR/"
  find "$STAGE_DIR" -type d -exec chmod 0755 {} +
  find "$STAGE_DIR" -type f -exec chmod 0644 {} +
  chmod 0755 "$STAGE_DIR/bin/credguard"
  for script_file in \
    "$STAGE_DIR/customize.sh" \
    "$STAGE_DIR/service.sh" \
    "$STAGE_DIR/uninstall.sh" \
    "$STAGE_DIR/META-INF/com/google/android/update-binary"; do
    if [[ -f "$script_file" ]]; then
      chmod 0755 "$script_file"
    fi
  done

  if command -v zip >/dev/null 2>&1; then
    (cd "$STAGE_DIR" && zip -qr -9 "$ZIP_PATH" .)
  elif command -v python3 >/dev/null 2>&1; then
    python3 - "$STAGE_DIR" "$ZIP_PATH" <<'PY'
import os, stat, sys, zipfile
src, dst = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(dst, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
    for root, dirs, files in os.walk(src):
        dirs.sort()
        for f in sorted(files):
            full = os.path.join(root, f)
            rel = os.path.relpath(full, src).replace(os.sep, "/")
            st = os.stat(full)
            info = zipfile.ZipInfo(rel)
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = (stat.S_IMODE(st.st_mode) & 0o777) << 16
            with open(full, "rb") as fh:
                zf.writestr(info, fh.read())
PY
  else
    echo "ERROR: neither 'zip' nor 'python3' found to package module zip." >&2
    exit 1
  fi

  rm -rf "$STAGE_DIR"
  trap - EXIT
  echo "==> Packaged $ZIP_PATH"
fi
