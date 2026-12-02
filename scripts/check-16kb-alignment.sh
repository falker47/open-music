#!/usr/bin/env bash
# 16 KB page-size gate (F10 #17). The 64-bit native libraries (arm64-v8a, x86_64)
# of the release AAB must have 16 KB-aligned ELF LOAD segments, and in the split
# APKs bundletool generates from it every uncompressed .so must be 16 KB-aligned
# (own offset check plus SDK `zipalign -c -P 16 4`). Then a self-test with unaligned
# samples must be rejected. Needs JDK 17 and the Android SDK build-tools 35.0.0.
#   scripts/check-16kb-alignment.sh [bundle.aab]   (default: builds :app:bundleRelease)
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ $# -ge 1 ]]; then
  BUNDLE="$1"
else
  gradle :app:bundleRelease --no-daemon --stacktrace
  BUNDLE="app/build/outputs/bundle/release/app-release.aab"
fi
test -s "$BUNDLE"
BUNDLE="$(realpath "$BUNDLE")"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?set ANDROID_HOME}}"
TOOLS="$SDK/build-tools/35.0.0"
EXE=""; [[ -f "$TOOLS/zipalign.exe" ]] && EXE=".exe"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
# Java and Windows Python need native paths when run from Git Bash.
native() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }

# Same split APKs Play generates from the bundle. Unsigned unless a local debug
# keystore exists; they only live in $WORK and are never published.
gradle -q :app:bundletool --no-daemon --args="build-apks --bundle=$(native "$BUNDLE") \
--output=$(native "$WORK/app.apks") --aapt2=$(native "$TOOLS/aapt2$EXE")"

python3 scripts/verify_16kb_alignment.py --bundle "$(native "$BUNDLE")" \
  --apks "$(native "$WORK/app.apks")" --zipalign "$(native "$TOOLS/zipalign$EXE")" --self-test
