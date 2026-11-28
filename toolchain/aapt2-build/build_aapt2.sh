#!/usr/bin/env bash
# Configure, build, strip and install a native aapt2 from AOSP source.
# Usage: ./build_aapt2.sh [jobs]   (default 3; ~1 GB RAM per job for protobuf/aapt2 TUs)
set -euo pipefail
cd "$(dirname "$0")"
JOBS="${1:-3}"
CMAKE="${CMAKE:-$HOME/edgedeck/toolchain/cmake-4.5.1-linux-aarch64/bin/cmake}"
PREFIX="${PREFIX:-$HOME/edgedeck/toolchain/bin}"
[ -d src/base/tools/aapt2 ] || ./fetch_sources.sh
# gcc/libstdc++ fix for incfs map_ptr (see docs/AAPT2_ARM64.md); idempotent
P="$PWD/patches/0001-map_ptr-operator-decrement-for-libstdcxx.patch"
if git -C src/incremental_delivery apply --check "$P" 2>/dev/null; then git -C src/incremental_delivery apply "$P"; fi
[ -f build/build.ninja ] || "$CMAKE" -G Ninja -B build -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_C_COMPILER=gcc -DCMAKE_CXX_COMPILER=g++
ninja -C build -j"$JOBS" aapt2
mkdir -p "$PREFIX"
install -m 0755 build/aapt2 "$PREFIX/aapt2"
strip "$PREFIX/aapt2"
"$PREFIX/aapt2" version
sha256sum "$PREFIX/aapt2"
