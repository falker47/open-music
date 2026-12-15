#!/usr/bin/env python3
"""Synthetic audio and a portable playlist for the device QA of relink (F6, #13).

  python3 scripts/qa_relink_fixtures.py OUT_DIR

Writes to OUT_DIR, outside the repository:
- six FLAC test tones (20 s, 22.05 kHz mono) with Vorbis tags, to copy to the phone;
- omqa-f6-import.json, a portable playlist v1 to import;
- fixtures.json, with the SHA-256 of each file.

Output is deterministic: same script, same bytes, same SHA-256, so the values in
the QA register can be checked again. The FLAC files use VERBATIM subframes
(uncompressed PCM in a valid FLAC stream). Python stdlib only, no private audio.

The playlist keeps a non-alphabetical order with duplicates and two entries whose
files are never copied to the phone:
- "Relink 6 mancante" must stay MISSING, in its position;
- "OMQA 04 copia C" has the same tags as copies A and B on the phone but different
  bytes, so it must never be linked automatically.
"""
from __future__ import annotations

import hashlib
import json
import math
import struct
import sys
from pathlib import Path

RATE = 22050
BLOCK = 4096
SECONDS = 20
# Tags and vendor string predate the rename (#30): changing them would change the
# bytes, and so the SHA-256 values recorded in the F6 QA register.
ARTIST = "Open Music QA"
ALBUM = "Open Music QA F6"


def crc8(data: bytes) -> int:
    crc = 0
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = ((crc << 1) ^ 0x07) & 0xFF if crc & 0x80 else (crc << 1) & 0xFF
    return crc


def crc16(data: bytes) -> int:
    crc = 0
    for b in data:
        crc ^= b << 8
        for _ in range(8):
            crc = ((crc << 1) ^ 0x8005) & 0xFFFF if crc & 0x8000 else (crc << 1) & 0xFFFF
    return crc


def utf8_number(n: int) -> bytes:
    """FLAC frame number, coded like UTF-8."""
    if n < 0x80:
        return bytes([n])
    out = []
    limit, first = 0x3F, 0xC0
    while True:
        out.insert(0, 0x80 | (n & 0x3F))
        n >>= 6
        if n <= (limit >> 1):
            out.insert(0, first | n)
            return bytes(out)
        limit >>= 1
        first = (first >> 1) | 0x80


def tones(freqs: list[int]) -> list[int]:
    """Beeps of 0.4 s every 0.5 s, cycling through freqs."""
    pcm = []
    for i in range(RATE * SECONDS):
        t = i / RATE
        f = freqs[int(t / 0.5) % len(freqs)]
        pcm.append(int(9000 * math.sin(2 * math.pi * f * t)) if (t % 0.5) < 0.4 else 0)
    return pcm


def block(kind: int, payload: bytes, last: bool) -> bytes:
    return bytes([(0x80 if last else 0) | kind]) + len(payload).to_bytes(3, "big") + payload


def flac(pcm: list[int], tags: dict[str, str]) -> bytes:
    total = len(pcm)
    md5 = hashlib.md5(b"".join(struct.pack("<h", s) for s in pcm)).digest()
    info = BLOCK.to_bytes(2, "big") * 2 + bytes(6)
    info += ((RATE << 44) | (15 << 36) | total).to_bytes(8, "big") + md5  # mono, 16 bit
    vendor = b"open-music-f6-fixtures"
    comments = struct.pack("<I", len(vendor)) + vendor + struct.pack("<I", len(tags))
    for key, value in tags.items():
        c = f"{key}={value}".encode()
        comments += struct.pack("<I", len(c)) + c
    out = bytearray(b"fLaC") + block(0, info, False) + block(4, comments, True)
    for number, start in enumerate(range(0, total, BLOCK)):
        samples = pcm[start:start + BLOCK]
        full = len(samples) == BLOCK
        header = bytearray([0xFF, 0xF8, ((0b1100 if full else 0b0111) << 4) | 0b0110, 0b100 << 1])
        header += utf8_number(number)
        if not full:
            header += (len(samples) - 1).to_bytes(2, "big")
        header.append(crc8(bytes(header)))
        frame = header + b"\x02" + b"".join(struct.pack(">h", s) for s in samples)
        out += frame + crc16(bytes(frame)).to_bytes(2, "big")
    return bytes(out)


def tags(title: str, track: int) -> dict[str, str]:
    return {"TITLE": title, "ARTIST": ARTIST, "ALBUM": ALBUM, "TRACKNUMBER": str(track)}


# (file name, title, track number, tone frequencies, copied to the phone)
FIXTURES = [
    ("OMQA 01 rinomina.flac", "Relink 1 rinomina", 1, [440], True),
    ("OMQA 02 sposta.flac", "Relink 2 sposta", 2, [523], True),
    ("OMQA 03 elimina.flac", "Relink 3 elimina", 3, [659], True),
    ("OMQA 04 copia A.flac", "Relink 4 stessi metadati", 4, [784], True),
    ("OMQA 04 copia B.flac", "Relink 4 stessi metadati", 4, [880], True),
    ("OMQA 05 ordine.flac", "Relink 5 ordine", 5, [440, 659], True),
    ("OMQA 04 copia C.flac", "Relink 4 stessi metadati", 4, [988], False),
    ("OMQA 06 mai copiato.flac", "Relink 6 mancante", 6, [1047], False),
]
PLAYLIST_ORDER = [
    "OMQA 05 ordine.flac", "OMQA 01 rinomina.flac", "OMQA 05 ordine.flac",
    "OMQA 02 sposta.flac", "OMQA 06 mai copiato.flac", "OMQA 04 copia C.flac",
    "OMQA 01 rinomina.flac",
]


def main(out_dir: str) -> None:
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    manifest = {}
    for name, title, track, freqs, copied in FIXTURES:
        data = flac(tones(freqs), tags(title, track))
        if copied:
            (out / name).write_bytes(data)
        manifest[name] = {"title": title, "sha256": hashlib.sha256(data).hexdigest(),
                          "bytes": len(data), "copy_to_phone": copied}
    entries = [{
        "entry_id": f"omqa-f6-e{i}",
        "identity": {
            "sha256": manifest[name]["sha256"],
            "filename_hint": name,
            "metadata": {"artist": ARTIST, "title": manifest[name]["title"], "album": ALBUM,
                         "duration_ms": SECONDS * 1000, "source": "tags"},
        },
    } for i, name in enumerate(PLAYLIST_ORDER, start=1)]
    playlist = {
        "kind": "portable_playlist", "schema_version": 1,
        "playlist_id": "omqa-f6-import-0001", "name": "OMQA F6 import",
        "created_at": "2026-12-02T19:00:00Z", "updated_at": "2026-12-02T19:00:00Z",
        "tracks": entries,
    }
    (out / "omqa-f6-import.json").write_text(json.dumps(playlist, indent=2) + "\n", encoding="utf-8")
    (out / "fixtures.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    for name, item in manifest.items():
        print(item["sha256"], "phone" if item["copy_to_phone"] else "never", name)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
