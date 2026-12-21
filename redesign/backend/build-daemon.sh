#!/usr/bin/env bash
# Build the redesign daemon (redesign/backend/credguard) as a static aarch64 binary.
# Mirrors the musl path of the root build.sh; the eBPF object is unchanged, so reuse
# module/bin/credguard.bpf.o (or the one produced by the root ./build.sh).
set -euo pipefail
[[ -f "$HOME/.cargo/env" ]] && source "$HOME/.cargo/env"

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT_DIR="$HERE/../dist"
TARGET_DIR="${CARGO_TARGET_DIR:-/tmp/credguard-redesign-target}"
RUST_TARGET="aarch64-unknown-linux-musl"

if ! rustup target list --installed | grep -qx "$RUST_TARGET"; then
  echo "ERROR: rustup target $RUST_TARGET is not installed (rustup target add $RUST_TARGET)" >&2
  exit 1
fi

HOST_TRIPLE="$(rustc -vV | awk '/^host:/{print $2}')"
RUST_LLD="$(rustc --print sysroot)/lib/rustlib/$HOST_TRIPLE/bin/rust-lld"
if [[ ! -x "$RUST_LLD" ]]; then
  echo "ERROR: rust-lld not found at $RUST_LLD" >&2
  exit 1
fi

echo "==> cargo test (host)"
CARGO_TARGET_DIR="$TARGET_DIR" cargo test --manifest-path "$HERE/Cargo.toml" -q

echo "==> Building static credguard ($RUST_TARGET)"
CARGO_TARGET_DIR="$TARGET_DIR" \
CARGO_TARGET_AARCH64_UNKNOWN_LINUX_MUSL_LINKER="$RUST_LLD" \
RUSTFLAGS="${RUSTFLAGS:-} -Z unstable-options -C linker-flavor=gnu-lld -C link-self-contained=yes -C target-feature=+crt-static" \
  cargo build --manifest-path "$HERE/Cargo.toml" -p credguard --release --target "$RUST_TARGET"

mkdir -p "$OUT_DIR"
cp "$TARGET_DIR/$RUST_TARGET/release/credguard" "$OUT_DIR/credguard"
echo "==> Wrote $OUT_DIR/credguard"
