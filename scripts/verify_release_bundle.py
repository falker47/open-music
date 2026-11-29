#!/usr/bin/env python3
"""Refuse a release AAB that Play must not receive.

Checks, all on the built artifact itself:
- manifest package, versionCode and versionName (from `bundletool dump manifest`);
- the bundle is not debuggable;
- every entry is covered by a valid JAR signature (`jarsigner -verify`);
- exactly one signer, whose certificate SHA-256 equals the expected one.

Prints only PUBLIC data (package, versions, certificate fingerprints).
Exit code 0 = all checks pass; 1 = at least one check failed.
Standard library only, so it runs unchanged on any CI runner.
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
FINGERPRINT = re.compile(r"^(?:[0-9A-F]{2}:){31}[0-9A-F]{2}$")


def normalize_fingerprint(value: str) -> str:
    cleaned = value.strip().upper().replace(" ", "")
    if ":" not in cleaned and len(cleaned) == 64:
        cleaned = ":".join(cleaned[i:i + 2] for i in range(0, 64, 2))
    if not FINGERPRINT.match(cleaned):
        raise ValueError(f"Not a SHA-256 certificate fingerprint: {value!r}")
    return cleaned


def read_expected_fingerprint(path: Path) -> str:
    """First non-comment line of the committed, public fingerprint file."""
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and not line.startswith("#"):
            return normalize_fingerprint(line)
    raise ValueError(
        f"{path} holds no fingerprint yet: commit the upload certificate SHA-256 first"
    )


def manifest_facts(manifest_xml: str) -> dict[str, str | None]:
    start = manifest_xml.find("<manifest")
    if start < 0:
        raise ValueError("bundletool output contains no <manifest> element")
    root = ET.fromstring(manifest_xml[start:])
    application = root.find("application")
    debuggable = None
    if application is not None:
        debuggable = application.get(f"{ANDROID_NS}debuggable")
    return {
        "package": root.get("package"),
        "versionCode": root.get(f"{ANDROID_NS}versionCode"),
        "versionName": root.get(f"{ANDROID_NS}versionName"),
        "debuggable": debuggable,
    }


def signature_facts(bundle: Path) -> tuple[bool, str, list[tuple[str, str]]]:
    verify = subprocess.run(
        ["jarsigner", "-verify", str(bundle)],
        capture_output=True, text=True, check=False,
    )
    verify_output = "\n".join(
        line for line in (verify.stdout + verify.stderr).splitlines()
        if line.strip() and not line.startswith("Picked up ")
    )
    signed = (
        verify.returncode == 0
        and "jar verified." in verify_output
        and "unsigned" not in verify_output.lower()
    )
    printcert = subprocess.run(
        ["keytool", "-printcert", "-jarfile", str(bundle)],
        capture_output=True, text=True, check=False,
    )
    sha1 = re.findall(r"SHA1:\s*([0-9A-F:]{59})", printcert.stdout)
    sha256 = re.findall(r"SHA256:\s*([0-9A-F:]{95})", printcert.stdout)
    return signed, verify_output, list(zip(sha1, sha256))


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--bundle", required=True, type=Path)
    parser.add_argument("--manifest", required=True, type=Path,
                        help="output of `bundletool dump manifest --bundle=...`")
    parser.add_argument("--package", required=True)
    parser.add_argument("--version-code", required=True)
    parser.add_argument("--version-name", required=True)
    expected = parser.add_mutually_exclusive_group(required=True)
    expected.add_argument("--cert-sha256")
    expected.add_argument("--cert-sha256-file", type=Path)
    args = parser.parse_args(argv)

    failures: list[str] = []
    try:
        want_cert = (
            normalize_fingerprint(args.cert_sha256)
            if args.cert_sha256 is not None
            else read_expected_fingerprint(args.cert_sha256_file)
        )
    except (OSError, ValueError) as error:
        print(f"FAIL expected certificate: {error}")
        return 1

    if not args.bundle.is_file() or args.bundle.stat().st_size == 0:
        print(f"FAIL bundle missing or empty: {args.bundle}")
        return 1

    facts = manifest_facts(args.manifest.read_text(encoding="utf-8"))
    for key, want in (
        ("package", args.package),
        ("versionCode", args.version_code),
        ("versionName", args.version_name),
    ):
        if facts[key] != want:
            failures.append(f"{key} is {facts[key]!r}, expected {want!r}")
    if facts["debuggable"] not in (None, "false"):
        failures.append(f"application is debuggable ({facts['debuggable']!r})")

    signed, verify_output, signers = signature_facts(args.bundle)
    if not signed:
        last = verify_output.splitlines()[-1] if verify_output else "no jarsigner output"
        failures.append(f"JAR signature missing or invalid: {last}")
    if len(signers) != 1:
        failures.append(f"expected exactly one signer certificate, found {len(signers)}")
    elif signers[0][1] != want_cert:
        failures.append(f"signer SHA-256 {signers[0][1]} differs from expected {want_cert}")

    print(f"BUNDLE package={facts['package']} versionCode={facts['versionCode']} "
          f"versionName={facts['versionName']}")
    for sha1, sha256 in signers:
        print(f"BUNDLE signer SHA-1={sha1}")
        print(f"BUNDLE signer SHA-256={sha256}")
    for failure in failures:
        print(f"FAIL {failure}")
    if failures:
        return 1
    print("PASS release bundle identity, versions and upload signature")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
