#!/usr/bin/env bash
# Fetch the AOSP sources needed to build aapt2 for linux-arm64.
# All repositories come from android.googlesource.com at one platform tag.
set -euo pipefail
TAG="${TAG:-android-17.0.0_r1}"
DEST="${1:-$(dirname "$0")/src}"
AOSP=https://android.googlesource.com/platform
mkdir -p "$DEST"
clone() { # name repo [sparse paths...]
  local name=$1 repo=$2; shift 2
  local d="$DEST/$name"
  if [ -d "$d/.git" ]; then echo "skip $name"; return; fi
  if [ $# -gt 0 ]; then
    git clone -q --depth 1 --filter=blob:none --sparse -c advice.detachedHead=false --branch "$TAG" "$AOSP/$repo" "$d"
    git -C "$d" sparse-checkout set "$@"
  else
    git clone -q --depth 1 -c advice.detachedHead=false --branch "$TAG" "$AOSP/$repo" "$d"
  fi
  echo "cloned $name ($(git -C "$d" rev-parse HEAD))"
}
clone base       frameworks/base tools/aapt2 libs/androidfw cmds/idmap2/libidmap2_policies include &
clone core       system/core libutils libcutils libsystem include &
clone libbase    system/libbase &
clone logging    system/logging liblog &
clone libziparchive system/libziparchive &
clone incremental_delivery system/incremental_delivery incfs &
clone native     frameworks/native include libs/binder/include &
clone soong      build/soong cc/libbuildversion &
clone protobuf   external/protobuf &
clone libpng     external/libpng &
clone fmtlib     external/fmtlib &
clone googletest external/googletest googletest/include &
clone abseil-cpp external/abseil-cpp &
wait
echo done
