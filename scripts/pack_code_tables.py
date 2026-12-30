#!/usr/bin/env python3
"""Pack Cangjie 5 and Stroke (五筆畫) Rime YAML dictionaries into compact CTBL v1 binaries."""

from __future__ import annotations

import argparse
import pathlib
import struct
from collections import defaultdict

CTBL_MAGIC = b"CTBL"
CTBL_VERSION = 2
V2_HEADER_SIZE = 16

STROKE_MAP = {
    "h": "1",  # 橫 一
    "s": "2",  # 豎 丨
    "p": "3",  # 撇 丿
    "n": "4",  # 捺 丶
    "z": "5",  # 折 乙
}


def is_bmp_cjk(ch: str) -> bool:
    if len(ch) != 1:
        return False
    cp = ord(ch)
    return (
        0x4E00 <= cp <= 0x9FFF
        or 0x3400 <= cp <= 0x4DBF
        or 0xF900 <= cp <= 0xFAFF
    )


def parse_rime_dict(path: pathlib.Path) -> list[tuple[str, str]]:
    rows: list[tuple[str, str]] = []
    in_body = False
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not in_body:
            if line == "...":
                in_body = True
            continue
        if not line or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) < 2:
            continue
        text, code = parts[0].strip(), parts[1].strip()
        if text and code:
            rows.append((text, code))
    return rows


def write_ctbl(entries: dict[str, list[str]], out_path: pathlib.Path) -> tuple[int, int]:
    sorted_items = sorted((code, vals) for code, vals in entries.items() if vals)
    index = bytearray()
    pool = bytearray()
    total_chars = 0
    for code, vals in sorted_items:
        code_bytes = code.encode("utf-8")
        val_bytes = "\0".join(vals).encode("utf-8")
        code_off = len(pool)
        pool.extend(code_bytes)
        val_off = len(pool)
        pool.extend(val_bytes)
        index.extend(struct.pack(">IIII", code_off, len(code_bytes), val_off, len(val_bytes)))
        total_chars += len(vals)
    pool_offset = V2_HEADER_SIZE + len(index)
    buf = bytearray()
    buf.extend(CTBL_MAGIC)
    buf.extend(struct.pack(">III", CTBL_VERSION, len(sorted_items), pool_offset))
    buf.extend(index)
    buf.extend(pool)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_bytes(buf)
    return len(sorted_items), total_chars


def pack_cangjie5(src: pathlib.Path, dst: pathlib.Path) -> None:
    entries: dict[str, list[str]] = defaultdict(list)
    seen: dict[str, set[str]] = defaultdict(set)
    for text, raw_code in parse_rime_dict(src):
        code = raw_code.lower()
        if not code or len(code) > 5 or not all("a" <= c <= "z" for c in code):
            continue
        if not is_bmp_cjk(text):
            continue
        if text not in seen[code]:
            seen[code].add(text)
            entries[code].append(text)
    codes, chars = write_ctbl(entries, dst)
    print(f"Packed Cangjie 5 -> {dst} ({codes} codes, {chars} mappings, {dst.stat().st_size:,} bytes)")


def pack_stroke(src: pathlib.Path, dst: pathlib.Path) -> None:
    entries: dict[str, list[str]] = defaultdict(list)
    seen: dict[str, set[str]] = defaultdict(set)
    for text, raw_code in parse_rime_dict(src):
        if not is_bmp_cjk(text):
            continue
        mapped = "".join(STROKE_MAP.get(c, "") for c in raw_code.lower())
        if len(mapped) != len(raw_code) or not mapped or len(mapped) > 32:
            continue
        if text not in seen[mapped]:
            seen[mapped].add(text)
            entries[mapped].append(text)
    codes, chars = write_ctbl(entries, dst)
    print(f"Packed Stroke -> {dst} ({codes} codes, {chars} mappings, {dst.stat().st_size:,} bytes)")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--cangjie5-src",
        type=pathlib.Path,
        default=pathlib.Path("../.cache/cangjie5/cangjie5.base.dict.yaml"),
    )
    parser.add_argument(
        "--stroke-src",
        type=pathlib.Path,
        default=pathlib.Path("../.cache/stroke.dict.yaml"),
    )
    parser.add_argument(
        "--assets-dir",
        type=pathlib.Path,
        default=pathlib.Path("app/src/main/assets"),
    )
    args = parser.parse_args()
    pack_cangjie5(args.cangjie5_src, args.assets_dir / "cangjie" / "cangjie5.ctbl")
    pack_stroke(args.stroke_src, args.assets_dir / "stroke" / "stroke.ctbl")


if __name__ == "__main__":
    main()
