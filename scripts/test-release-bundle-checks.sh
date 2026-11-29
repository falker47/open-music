#!/usr/bin/env bash
# Self-test of the release AAB gate with a DISPOSABLE upload key that lives
# only in a temp dir for this run. The bundle it signs is never published.
# The gate must accept the correct bundle and reject: unsigned bundle, other
# certificate, other package. Run locally or in CI (needs JDK 17 + Android SDK).
set -euo pipefail
cd "$(dirname "$0")/.."
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

export OPEN_MUSIC_UPLOAD_KEYSTORE_PATH="$WORK/disposable-upload.p12"
OPEN_MUSIC_UPLOAD_KEY_PASSWORD="$(python3 -c 'import secrets; print(secrets.token_hex(24))')"
export OPEN_MUSIC_UPLOAD_KEY_PASSWORD
keytool -genkeypair -noprompt -storetype PKCS12 -keystore "$OPEN_MUSIC_UPLOAD_KEYSTORE_PATH" \
  -storepass:env OPEN_MUSIC_UPLOAD_KEY_PASSWORD -keypass:env OPEN_MUSIC_UPLOAD_KEY_PASSWORD \
  -alias openmusic-upload -keyalg RSA -keysize 3072 -validity 1 \
  -dname "CN=CI disposable upload" 2>/dev/null
CERT="$(keytool -list -v -storetype PKCS12 -keystore "$OPEN_MUSIC_UPLOAD_KEYSTORE_PATH" \
  -storepass:env OPEN_MUSIC_UPLOAD_KEY_PASSWORD -alias openmusic-upload 2>/dev/null \
  | sed -n 's/^[[:space:]]*SHA256: //p')"
test -n "$CERT"

gradle :app:bundleRelease --no-daemon --stacktrace
unset OPEN_MUSIC_UPLOAD_KEYSTORE_PATH OPEN_MUSIC_UPLOAD_KEY_PASSWORD
AAB="app/build/outputs/bundle/release/app-release.aab"
cp "$AAB" "$WORK/signed.aab"

expect_pass() { echo "== expect PASS: $1"; shift; "$@"; }
expect_fail() {
  echo "== expect FAIL: $1"; shift
  if "$@"; then echo "::error::release bundle gate accepted a bad bundle"; exit 1; fi
}

expect_pass "disposable-signed bundle" scripts/check-release-bundle.sh "$WORK/signed.aab" "$CERT"

cp "$WORK/signed.aab" "$WORK/unsigned.aab"
zip -q -d "$WORK/unsigned.aab" 'META-INF/*'
expect_fail "signature removed" scripts/check-release-bundle.sh "$WORK/unsigned.aab" "$CERT"

OTHER="$(printf '00:%.0s' {1..31})00"
expect_fail "other certificate" scripts/check-release-bundle.sh "$WORK/signed.aab" "$OTHER"

expect_fail "other package" scripts/check-release-bundle.sh "$WORK/signed.aab" "$CERT" app.openmusic

# Nothing signed with the disposable key may survive this script.
rm -f "$AAB"
echo "PASS release bundle gate self-test (disposable key, nothing published)"
