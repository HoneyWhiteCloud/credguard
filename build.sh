#!/usr/bin/env bash
set -euo pipefail

# shellcheck source=/dev/null
[[ -f "$HOME/.cargo/env" ]] && source "$HOME/.cargo/env"

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MODULE_DIR="$ROOT_DIR/module"
BIN_OUT_DIR="$MODULE_DIR/bin"
DIST_DIR="${CREDGUARD_DIST_DIR:-$ROOT_DIR/dist}"
VERSION="${CREDGUARD_VERSION:-${VERSION:-v0.4.0}}"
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
    AYA_BPF_TARGET_ARCH=aarch64 \
    RUSTFLAGS="${RUSTFLAGS:-} --cfg=bpf_target_arch=\"aarch64\"" \
    CARGO_TARGET_DIR="$EBPF_TARGET_DIR" \
      cargo build --release
  )

  cp "$EBPF_TARGET_DIR/bpfel-unknown-none/release/credguard-ebpf" \
    "$BIN_OUT_DIR/credguard.bpf.o"
  echo "    Wrote $BIN_OUT_DIR/credguard.bpf.o"

  if command -v python3 >/dev/null 2>&1; then
    python3 - "$BIN_OUT_DIR/credguard.bpf.o" <<'PY'
import struct, sys

path = sys.argv[1]
data = open(path, "rb").read()
e_shoff, = struct.unpack_from("<Q", data, 40)
e_shentsize, e_shnum, e_shstrndx = struct.unpack_from("<HHH", data, 58)
def shdr(i):
    return struct.unpack_from("<IIQQQQIIQQ", data, e_shoff + i * e_shentsize)
shstr_off, shstr_sz = shdr(e_shstrndx)[4], shdr(e_shstrndx)[5]
shstr = data[shstr_off:shstr_off + shstr_sz]
def sname(off, tbl=shstr):
    end = tbl.find(b"\x00", off)
    return tbl[off:end].decode("utf-8", "replace")

syms = []
for i in range(e_shnum):
    h = shdr(i)
    if h[1] == 2:  # SHT_SYMTAB
        str_h = shdr(h[6])
        strtab = data[str_h[4]:str_h[4] + str_h[5]]
        for off in range(h[4], h[4] + h[5], 24):
            st_name, *_ = struct.unpack_from("<IBBHQQ", data, off)
            syms.append(sname(st_name, strtab))

allowed_intrinsics = {"memcpy", "memmove", "memset"}
bad_regs = []
bad_subcalls = []
max_probe_stack = 0
max_text_stack = 0

for i in range(e_shnum):
    sh_name, sh_type, sh_flags, _, sh_offset, sh_size, *_ = shdr(i)
    name = sname(sh_name)
    if sh_type == 9:  # SHT_REL
        for off in range(sh_offset, sh_offset + sh_size, 16):
            r_offset, r_info = struct.unpack_from("<QQ", data, off)
            if (r_info & 0xFFFFFFFF) == 10:  # R_BPF_64_32 BPF-to-BPF call
                sym_idx = r_info >> 32
                sym = syms[sym_idx] if sym_idx < len(syms) else f"#{sym_idx}"
                if sym not in allowed_intrinsics:
                    bad_subcalls.append((name, r_offset // 8, sym))
        continue
    if not (sh_flags & 0x4) or sh_size == 0:
        continue
    sec_stack = 0
    for j in range(sh_size // 8):
        op, regs, off, imm = struct.unpack_from("<BBhi", data, sh_offset + j * 8)
        dst = regs & 0xF
        src = (regs >> 4) & 0xF
        if dst >= 11 or src >= 11:
            bad_regs.append((name, j, dst, src))
        if (dst == 10 or src == 10) and off < 0 and (-off) > sec_stack:
            sec_stack = -off
    if name == ".text":
        max_text_stack = max(max_text_stack, sec_stack)
    else:
        max_probe_stack = max(max_probe_stack, sec_stack)

total_stack = max_probe_stack + max_text_stack
if bad_regs or bad_subcalls or max_text_stack > 0 or total_stack > 448:
    print(f"ERROR: BPF bytecode verification gate failed for {path}:", file=sys.stderr)
    print(
        f"  invalid_regs(>=r11)={len(bad_regs)} user_subcalls={len(bad_subcalls)} "
        f"probe_stack={max_probe_stack}B text_stack={max_text_stack}B",
        file=sys.stderr,
    )
    if bad_regs:
        print(f"  sample invalid regs: {bad_regs[:5]}", file=sys.stderr)
    if bad_subcalls:
        print(f"  disallowed subcalls: {bad_subcalls[:5]}", file=sys.stderr)
    sys.exit(1)

print(
    f"    Verified BPF bytecode: 0 invalid regs, 0 user subcalls, "
    f"max stack <= {total_stack}B (probe={max_probe_stack}B + text={max_text_stack}B)"
)

# Verify kp_commit_creds & kp_calib_commit_creds read pt_regs arg0 at ARM64 offset 0
# (not x86_64 pt_regs.di offset 112).
bad_arg0 = []
checked_syms = {}
for i in range(e_shnum):
    h = shdr(i)
    if h[1] != 2:  # SHT_SYMTAB
        continue
    str_h = shdr(h[6])
    strtab = data[str_h[4]:str_h[4] + str_h[5]]
    for off in range(h[4], h[4] + h[5], 24):
        st_name, _, _, st_shndx, st_value, st_size = struct.unpack_from("<IBBHQQ", data, off)
        nm = sname(st_name, strtab)
        if nm not in {"kp_commit_creds", "kp_calib_commit_creds"}:
            continue
        sec_base = shdr(st_shndx)[4] + st_value
        ctx_regs = {1}
        ctx_slots = set()
        reads = []
        for j in range(st_size // 8):
            op, regs, ioff, _ = struct.unpack_from("<BBhi", data, sec_base + j * 8)
            dst = regs & 0xF
            src = (regs >> 4) & 0xF
            # Track entry ctx (r1) across MOV64, stack spill, stack reload, and overwrites.
            if op == 0xBF:  # MOV64_REG
                if src in ctx_regs:
                    ctx_regs.add(dst)
                else:
                    ctx_regs.discard(dst)
            elif op == 0x7B:  # STX_MEM_DW *(u64 *)(dst + ioff) = src
                if dst == 10:
                    if src in ctx_regs:
                        ctx_slots.add(ioff)
                    else:
                        ctx_slots.discard(ioff)
            elif op == 0x79:  # LDX_MEM_DW dst = *(u64 *)(src + ioff)
                if src in ctx_regs:
                    reads.append(ioff)
                    ctx_regs.discard(dst)
                elif src == 10 and ioff in ctx_slots:
                    ctx_regs.add(dst)
                else:
                    ctx_regs.discard(dst)
            elif op in {0x85, 0x8D}:  # CALL clears caller-saved regs r0..r5
                ctx_regs.difference_update({0, 1, 2, 3, 4, 5})
            elif op in {0x05, 0x15, 0x25, 0x35, 0x45, 0x55, 0x65, 0x75, 0xA5, 0xB5, 0xC5, 0xD5,
                        0x1D, 0x2D, 0x3D, 0x4D, 0x5D, 0x6D, 0x7D, 0xAD, 0xBD, 0xCD, 0xDD,
                        0x16, 0x26, 0x36, 0x46, 0x56, 0x66, 0x76, 0xA6, 0xB6, 0xC6, 0xD6,
                        0x1E, 0x2E, 0x3E, 0x4E, 0x5E, 0x6E, 0x7E, 0xAE, 0xBE, 0xCE, 0xDE,
                        0x62, 0x63, 0x6A, 0x6B, 0x72, 0x73, 0x7A, 0x95}:
                if op == 0x7A and dst == 10:  # ST_MEM_DW overwrites stack slot
                    ctx_slots.discard(ioff)
            else:
                ctx_regs.discard(dst)
        unique_reads = sorted(set(reads))
        checked_syms[nm] = unique_reads
        if 0 not in unique_reads or 112 in unique_reads:
            bad_arg0.append((nm, unique_reads))

if bad_arg0 or len(checked_syms) != 2:
    print(
        f"ERROR: kprobe pt_regs arch check failed (expected ARM64 regs[0] @ +0, no +112): "
        f"checked={checked_syms} bad={bad_arg0}",
        file=sys.stderr,
    )
    sys.exit(1)

print(f"    Verified ARM64 pt_regs read offsets: {checked_syms}")
PY
  fi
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
    "$STAGE_DIR/action.sh" \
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
