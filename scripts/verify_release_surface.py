#!/usr/bin/env python3
"""Release surface gate (F3 #10). The allowlists live in docs/RELEASE_SURFACE.md.

Fails when the release AAB declares a permission or references a network host
that is not allowlisted there, or when it (or the main sources) mention lrc.red.
With --self-test it then injects a fake permission and fake hosts into copies of
the same inputs and fails unless the gate rejects them. Prints only public data.
"""
import argparse
import re
import shutil
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
HOST_KINDS = {"contattato", "link", "testo"}
# Never allowed, even if someone adds it to the allowlist: online lyrics are out of scope (SPEC v1).
FORBIDDEN = ["lrc.red"]
URL = re.compile(rb"(?:https?|wss?|ftp)://([A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?)")
SOURCE_SUFFIXES = {".kt", ".java", ".xml", ".kts", ".pro", ".json", ".properties", ".txt"}
FAKE_PERMISSION = "android.permission.READ_CONTACTS"
FAKE_HOSTS = ["https://lrc.red/api/search", "https://tracker.example.invalid/collect"]


def allowlist(surface: Path, name: str) -> dict:
    text = surface.read_text(encoding="utf-8")
    block = re.search(rf"<!-- allowlist:{name} -->(.*?)<!-- /allowlist:{name} -->", text, re.S)
    if not block:
        raise SystemExit(f"{surface}: missing allowlist block '{name}'")
    entries = {}
    for line in block.group(1).splitlines():
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        if not line.strip().startswith("|") or not cells[0].startswith("`"):
            continue
        key = cells[0].strip("`").strip().lower() if name == "hosts" else cells[0].strip("`").strip()
        kind, reason = (cells[1], cells[-1]) if len(cells) >= 3 else ("", "")
        if not reason:
            raise SystemExit(f"{surface}: '{key}' has no motivation")
        if name == "hosts" and kind not in HOST_KINDS:
            raise SystemExit(f"{surface}: host '{key}' has kind '{kind}', expected {sorted(HOST_KINDS)}")
        entries[key] = kind
    if not entries:
        raise SystemExit(f"{surface}: allowlist '{name}' is empty")
    return entries


def manifest_permissions(manifest: Path) -> set:
    root = ET.parse(manifest).getroot()
    tags = ("uses-permission", "uses-permission-sdk-23")
    return {e.get(ANDROID_NS + "name") for e in root.iter() if e.tag in tags}


def scan(blobs) -> tuple:
    """blobs: iterable of (label, bytes). Returns ({host: {labels}}, {forbidden: {labels}})."""
    hosts, forbidden = {}, {}
    for label, data in blobs:
        for match in URL.finditer(data):
            hosts.setdefault(match.group(1).decode("ascii").lower(), set()).add(label)
        for token in FORBIDDEN:
            if token.encode() in data:
                forbidden.setdefault(token, set()).add(label)
    return hosts, forbidden


def bundle_blobs(bundle: Path):
    # Only the base module ships to devices; BUNDLE-METADATA and META-INF never do.
    with zipfile.ZipFile(bundle) as z:
        names = [n for n in z.namelist() if n.startswith("base/") and not n.endswith("/")]
        if not any(n.startswith("base/dex/") for n in names):
            raise SystemExit(f"{bundle}: no base/dex entries, not a built app bundle")
        for name in names:
            yield name, z.read(name)


def source_blobs(roots):
    for root in roots:
        for path in sorted(Path(root).rglob("*")):
            if path.is_file() and path.suffix in SOURCE_SUFFIXES:
                yield path.as_posix(), path.read_bytes()


def check(surface: Path, manifest: Path, bundle: Path, sources, verbose: bool = True) -> list:
    say = print if verbose else (lambda *_: None)
    allowed_perms = allowlist(surface, "permissions")
    allowed_hosts = allowlist(surface, "hosts")
    errors = []
    for token in FORBIDDEN:
        if token in allowed_hosts:
            errors.append(f"forbidden host {token} is in the allowlist")

    perms = manifest_permissions(manifest)
    for perm in sorted(perms):
        say(f"PERMISSION {perm} {'ok' if perm in allowed_perms else 'NOT ALLOWED'}")
        if perm not in allowed_perms:
            errors.append(f"permission not in allowlist: {perm}")
    for perm in sorted(set(allowed_perms) - perms):
        say(f"::notice::allowlisted permission not in the release manifest: {perm}")

    for scope, blobs in (("bundle", bundle_blobs(bundle)), ("sources", source_blobs(sources))):
        hosts, forbidden = scan(blobs)
        for host, labels in sorted(hosts.items()):
            kind = allowed_hosts.get(host, "NOT ALLOWED")
            say(f"HOST {scope} {host} {kind} ({len(labels)} file)")
            if host not in allowed_hosts:
                errors.append(f"{scope}: host not in allowlist: {host} in {sorted(labels)[:3]}")
        for token, labels in sorted(forbidden.items()):
            errors.append(f"{scope}: forbidden reference {token} in {sorted(labels)[:3]}")
    return errors


def self_test(surface: Path, manifest: Path, bundle: Path, sources) -> None:
    with tempfile.TemporaryDirectory() as tmp:
        fake_manifest = Path(tmp) / "manifest.xml"
        text = manifest.read_text(encoding="utf-8")
        injected = (f'<uses-permission xmlns:android="http://schemas.android.com/apk/res/android" '
                    f'android:name="{FAKE_PERMISSION}"/></manifest>')
        fake_manifest.write_text(text.replace("</manifest>", injected), encoding="utf-8")
        fake_bundle = Path(tmp) / "bundle.aab"
        shutil.copyfile(bundle, fake_bundle)
        with zipfile.ZipFile(fake_bundle, "a") as z:
            z.writestr("base/root/fake-hosts.txt", "\n".join(FAKE_HOSTS))

        print("== self-test: fake permission must be rejected")
        errors = check(surface, fake_manifest, bundle, sources, verbose=False)
        if not any(FAKE_PERMISSION in e for e in errors):
            raise SystemExit("SELF-TEST FAILED: fake permission was accepted")
        print("== self-test: fake hosts must be rejected")
        errors = check(surface, manifest, fake_bundle, sources, verbose=False)
        for needle in ("forbidden reference lrc.red", "host not in allowlist: lrc.red",
                       "host not in allowlist: tracker.example.invalid"):
            if not any(needle in e for e in errors):
                raise SystemExit(f"SELF-TEST FAILED: expected '{needle}'")
    print("SELF-TEST ok: fake permission and fake hosts rejected")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--surface", type=Path, required=True)
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--bundle", type=Path, required=True)
    parser.add_argument("--sources", nargs="*", default=[])
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    errors = check(args.surface, args.manifest, args.bundle, args.sources)
    for error in errors:
        print(f"::error::{error}")
    if errors:
        sys.exit(1)
    print("RELEASE SURFACE ok: permissions and hosts match docs/RELEASE_SURFACE.md")
    if args.self_test:
        self_test(args.surface, args.manifest, args.bundle, args.sources)


if __name__ == "__main__":
    main()
