#!/usr/bin/env bash
# Smoke test for a natively built aapt2: compile, link (binary + proto), dump, daemon mode.
set -euo pipefail
AAPT2="${1:-$(dirname "$0")/../build/aapt2}"
JAR="${ANDROID_JAR:-$HOME/android-sdk/platforms/android-37.0/android.jar}"
cd "$(dirname "$0")"
OUT=out; rm -rf "$OUT"; mkdir -p "$OUT/compiled" "$OUT/gen"
set -x
"$AAPT2" version
"$AAPT2" compile --dir res -o "$OUT/compiled"
ls "$OUT/compiled"
"$AAPT2" link -o "$OUT/app.apk" -I "$JAR" --manifest AndroidManifest.xml \
  --java "$OUT/gen" -R "$OUT"/compiled/*.flat --auto-add-overlay
"$AAPT2" link --proto-format -o "$OUT/app-proto.apk" -I "$JAR" --manifest AndroidManifest.xml \
  -R "$OUT"/compiled/*.flat --auto-add-overlay
unzip -l "$OUT/app.apk"
unzip -l "$OUT/app-proto.apk"
"$AAPT2" dump badging "$OUT/app.apk"
"$AAPT2" dump resources "$OUT/app-proto.apk" | head -20
"$AAPT2" dump xmltree --file res/layout/main.xml "$OUT/app.apk"
grep -c 'public static final int' "$OUT"/gen/dev/edgedeck/aapt2smoke/R.java
# Daemon mode as used by AGP: one argument per line, a blank line ends a command, 'quit' exits.
mkdir -p "$OUT/daemon"
printf 'c\n-o\n%s\n%s\n\nquit\n\n' "$OUT/daemon" "res/values/strings.xml" | "$AAPT2" m
ls -la "$OUT/daemon"
