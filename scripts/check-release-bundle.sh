#!/usr/bin/env bash
# Verify a built release AAB against the store identity, the version rule and
# an expected upload certificate. Prints only public data.
#   scripts/check-release-bundle.sh <bundle.aab> <expected-cert: SHA-256 or file> [package]
# Expected versionCode/versionName are recomputed here, independently of Gradle:
#   versionCode = HEAD committer time (s) - 1735689600 (2025-01-01T00:00:00Z)
#   versionName = openMusicVersionName in gradle.properties
set -euo pipefail
cd "$(dirname "$0")/.."
BUNDLE="$(realpath "$1")"
EXPECTED_CERT="$2"
PACKAGE="${3:-io.github.falker47.openmusic}"

VERSION_CODE=$(( $(git log -1 --format=%ct) - 1735689600 ))
VERSION_NAME="$(sed -n 's/^openMusicVersionName=//p' gradle.properties)"
test -n "$VERSION_NAME"

MANIFEST="$(mktemp)"
trap 'rm -f "$MANIFEST"' EXIT
gradle -q :app:bundletool --no-daemon -PbundletoolOut="$MANIFEST" \
  --args="dump manifest --bundle=$BUNDLE"

if [[ -f "$EXPECTED_CERT" ]]; then CERT_ARG=(--cert-sha256-file "$EXPECTED_CERT")
else CERT_ARG=(--cert-sha256 "$EXPECTED_CERT"); fi

python3 scripts/verify_release_bundle.py --bundle "$BUNDLE" --manifest "$MANIFEST" \
  --package "$PACKAGE" --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  "${CERT_ARG[@]}"
