#!/usr/bin/env bash
# Release surface gate (F3 #10). The release AAB may declare only the permissions
# and reference only the network hosts allowlisted in docs/RELEASE_SURFACE.md;
# lrc.red is never allowed. Then a self-test injects a fake permission and fake
# hosts, which must be rejected. Needs JDK 17 and the Android SDK.
#   scripts/check-release-surface.sh [bundle.aab]   (default: builds :app:bundleRelease)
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
MANIFEST="$(mktemp)"
trap 'rm -f "$MANIFEST"' EXIT
# Java and Windows Python need native paths when run from Git Bash.
native() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }

gradle -q :app:bundletool --no-daemon -PbundletoolOut="$(native "$MANIFEST")" \
  --args="dump manifest --bundle=$(native "$BUNDLE")"

python3 scripts/verify_release_surface.py --surface docs/RELEASE_SURFACE.md \
  --manifest "$(native "$MANIFEST")" --bundle "$(native "$BUNDLE")" \
  --sources app/src/main core/src/main --self-test
