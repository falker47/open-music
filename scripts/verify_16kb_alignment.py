#!/usr/bin/env python3
"""16 KB page-size gate (F10 #17).

Every native library the release AAB ships for the 64-bit ABIs (arm64-v8a, x86_64)
must load on devices with 16 KB memory pages:
- ELF: each PT_LOAD segment is aligned to at least 16 KB (p_align >= 0x4000);
- zip: in the APKs that bundletool generates from the AAB (the same split APKs Play
  serves), each uncompressed lib/<abi>/*.so starts at a 16 KB-aligned offset, and
  `zipalign -c -P 16 4` from the Android SDK build-tools accepts every APK.
With --self-test it then builds unaligned samples (a 4 KB LOAD segment, an
uncompressed .so at an unaligned offset) and fails unless the gate rejects them.
Prints only public data.
"""
import argparse
import io
import struct
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

PAGE = 16 * 1024
ABIS = ("arm64-v8a", "x86_64")


def elf_errors(data: bytes) -> list:
    """Errors for a 64-bit ABI library: not ELF64 LE, or a PT_LOAD below 16 KB alignment."""
    if len(data) < 64 or data[:4] != b"\x7fELF":
        return ["not an ELF file"]
    if data[4] != 2 or data[5] != 1:
        return ["not a little-endian ELF64 file"]
    phoff, = struct.unpack_from("<Q", data, 0x20)
    phentsize, phnum = struct.unpack_from("<HH", data, 0x36)
    if phentsize < 56 or phnum in (0, 0xFFFF) or phoff + phentsize * phnum > len(data):
        return ["unreadable ELF program headers"]
    errors, loads = [], 0
    for i in range(phnum):
        p_type, = struct.unpack_from("<I", data, phoff + i * phentsize)
        p_align, = struct.unpack_from("<Q", data, phoff + i * phentsize + 48)
        if p_type != 1:  # PT_LOAD
            continue
        loads += 1
        if p_align < PAGE or p_align & (p_align - 1):
            errors.append(f"LOAD segment aligned to {p_align}, needs a power of two >= {PAGE}")
    return errors if loads else ["no LOAD segment"]


def stored_offset_errors(apk: bytes) -> list:
    """Uncompressed lib/<64-bit abi>/*.so entries must start at a 16 KB-aligned offset."""
    errors = []
    with zipfile.ZipFile(io.BytesIO(apk)) as z:
        for info in z.infolist():
            if not is_64bit_lib(info.filename, "lib/") or info.compress_type != zipfile.ZIP_STORED:
                continue
            name_len, extra_len = struct.unpack_from("<HH", apk, info.header_offset + 26)
            offset = info.header_offset + 30 + name_len + extra_len
            if offset % PAGE:
                errors.append(f"{info.filename}: not 16 KB aligned (data offset {offset})")
    return errors


def is_64bit_lib(name: str, prefix: str) -> bool:
    return name.endswith(".so") and any(name.startswith(f"{prefix}{abi}/") for abi in ABIS)


def check(bundle: Path, apks: Path, zipalign, verbose: bool = True) -> list:
    say = print if verbose else (lambda *_: None)
    errors, bundle_libs, apk_libs = [], set(), set()
    with zipfile.ZipFile(bundle) as z:
        for name in z.namelist():
            module, _, rest = name.partition("/")
            if not is_64bit_lib(rest, "lib/"):
                continue
            lib = rest[len("lib/"):]
            bundle_libs.add(lib)
            problems = elf_errors(z.read(name))
            say(f"ELF {module}/{rest} {'ok' if not problems else 'NOT 16 KB'}")
            errors += [f"{module}/{lib}: {p}" for p in problems]
    with zipfile.ZipFile(apks) as z, tempfile.TemporaryDirectory() as tmp:
        for name in sorted(n for n in z.namelist() if n.endswith(".apk")):
            apk = z.read(name)
            with zipfile.ZipFile(io.BytesIO(apk)) as inner:
                libs = {i.filename[len("lib/"):]: i for i in inner.infolist() if is_64bit_lib(i.filename, "lib/")}
            if not libs:
                continue
            apk_libs.update(libs)
            problems = stored_offset_errors(apk)
            for lib, info in sorted(libs.items()):
                packing = "stored" if info.compress_type == zipfile.ZIP_STORED else "compressed"
                say(f"ZIP {name} lib/{lib} {packing}")
            errors += [f"{name}: {p}" for p in problems]
            if zipalign:
                path = Path(tmp) / Path(name).name
                path.write_bytes(apk)
                run = subprocess.run([str(zipalign), "-c", "-P", "16", "4", str(path)],
                                     capture_output=True, text=True)
                say(f"ZIPALIGN {name} {'ok' if run.returncode == 0 else 'FAILED'}")
                if run.returncode:
                    errors.append(f"{name}: zipalign -c -P 16 rejected the APK")
    for lib in sorted(bundle_libs ^ apk_libs):
        errors.append(f"lib/{lib}: in {'the bundle' if lib in bundle_libs else 'an APK'} only")
    say(f"CHECKED {len(bundle_libs)} 64-bit native libraries in the bundle")
    return errors


# --- self-test samples -------------------------------------------------------

def sample_elf(load_align: int) -> bytes:
    """Minimal little-endian ELF64 shared object with two PT_LOAD segments."""
    phoff, phentsize, phnum = 64, 56, 2
    header = b"\x7fELF" + bytes([2, 1, 1, 0]) + bytes(8)
    header += struct.pack("<HHIQQQIHHHHHH", 3, 183, 1, 0, phoff, 0, 0, 64, phentsize, phnum, 64, 0, 0)
    phdrs = b"".join(
        struct.pack("<IIQQQQQQ", 1, flags, offset, offset, offset, 0x100, 0x100, load_align)
        for flags, offset in ((5, 0), (6, load_align))
    )
    return (header + phdrs).ljust(load_align + 0x100, b"\0")


def sample_apk(entries) -> bytes:
    """entries: (name, data, stored, aligned). aligned=None leaves the offset as zipfile puts it."""
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as z:
        for name, data, stored, aligned in entries:
            info = zipfile.ZipInfo(name)
            info.compress_type = zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED
            if aligned is not None:
                start = buffer.tell() + 30 + len(name.encode())
                if aligned:
                    pad = (-start) % PAGE
                    pad += PAGE if pad < 6 else 0
                else:
                    pad = 6 if (start + 6) % PAGE else 8
                # Same padding record zipalign writes (header id 0xD935).
                info.extra = struct.pack("<HHH", 0xD935, pad - 4, PAGE) + bytes(pad - 6)
            z.writestr(info, data)
    return buffer.getvalue()


def sample_set(tmp: Path, name: str, elf: bytes, aligned_offset: bool) -> tuple:
    bundle = tmp / f"{name}.aab"
    with zipfile.ZipFile(bundle, "w") as z:
        z.writestr("base/dex/classes.dex", b"dex\n035\0")
        for abi in ABIS:
            z.writestr(f"base/lib/{abi}/libsample.so", elf)
    apks = tmp / f"{name}.apks"
    with zipfile.ZipFile(apks, "w") as z:
        z.writestr("splits/base-master.apk", sample_apk([("classes.dex", b"dex\n035\0", False, None)]))
        for abi in ABIS:
            split = sample_apk([(f"lib/{abi}/libsample.so", elf, True, aligned_offset)])
            z.writestr(f"splits/base-{abi.replace('-', '_')}.apk", split)
    return bundle, apks


def self_test(zipalign) -> None:
    good_elf, bad_elf = sample_elf(PAGE), sample_elf(4096)

    def expect(label: str, errors: list, needle) -> None:
        print(f"== self-test: {label}")
        if needle is None and errors:
            raise SystemExit(f"SELF-TEST FAILED: {label}: unexpected errors {errors}")
        if needle is not None and not any(needle in e for e in errors):
            raise SystemExit(f"SELF-TEST FAILED: {label}: expected '{needle}', got {errors}")

    expect("16 KB ELF must pass", elf_errors(good_elf), None)
    expect("4 KB LOAD segment must be rejected", elf_errors(bad_elf), "LOAD segment aligned to 4096")
    expect("non-ELF data must be rejected", elf_errors(b"not an elf"), "not an ELF")
    aligned = sample_apk([("lib/arm64-v8a/libsample.so", good_elf, True, True)])
    unaligned = sample_apk([("lib/arm64-v8a/libsample.so", good_elf, True, False)])
    deflated = sample_apk([("lib/arm64-v8a/libsample.so", good_elf, False, False)])
    expect("stored .so at a 16 KB offset must pass", stored_offset_errors(aligned), None)
    expect("stored .so at an unaligned offset must be rejected",
           stored_offset_errors(unaligned), "not 16 KB aligned")
    expect("compressed .so has no offset rule", stored_offset_errors(deflated), None)

    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        expect("aligned bundle and APKs must pass", check(*sample_set(tmp, "good", good_elf, True),
                                                           zipalign, verbose=False), None)
        expect("bundle with a 4 KB ELF must be rejected",
               check(*sample_set(tmp, "elf", bad_elf, True), zipalign, verbose=False),
               "x86_64/libsample.so: LOAD segment aligned to 4096")
        expect("APK with an unaligned stored .so must be rejected",
               check(*sample_set(tmp, "zip", good_elf, False), zipalign, verbose=False),
               "lib/arm64-v8a/libsample.so: not 16 KB aligned")
        if zipalign:
            expect("zipalign must reject the unaligned APK",
                   check(*sample_set(tmp, "zipalign", good_elf, False), zipalign, verbose=False),
                   "zipalign -c -P 16 rejected")
    print("SELF-TEST ok: 4 KB ELF and unaligned uncompressed .so rejected")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle", type=Path, required=True)
    parser.add_argument("--apks", type=Path, required=True, help="bundletool build-apks output")
    parser.add_argument("--zipalign", type=Path, required=True, help="SDK build-tools zipalign")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if not args.zipalign.is_file():
        raise SystemExit(f"zipalign not found: {args.zipalign}")
    errors = check(args.bundle, args.apks, args.zipalign)
    for error in errors:
        print(f"::error::{error}")
    if errors:
        sys.exit(1)
    print("16 KB PAGES ok: 64-bit native libraries are ELF- and zip-aligned to 16 KB")
    if args.self_test:
        self_test(args.zipalign)


if __name__ == "__main__":
    main()
