#!/usr/bin/env python3
"""Verify 100% i18n translation parity and placeholder consistency between the Turkish source and each language."""
from pathlib import Path
import json
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
MAIN_DIR = ROOT / "android/app/src/main"
SRC_DIR = MAIN_DIR / "java/com/modelstudio/mobile"
I18N_DIR = MAIN_DIR / "assets/i18n"

UITEXT_RE = re.compile(r'uiText\(\s*"((?:[^"\\]|\\.)*)"')
SLOT_RE = re.compile(r"\{(\d+)\}")


def unescape_kotlin_string(raw: str) -> str:
    out = []
    i = 0
    while i < len(raw):
        ch = raw[i]
        if ch == "\\" and i + 1 < len(raw):
            nxt = raw[i + 1]
            if nxt == "n":
                out.append("\n")
            elif nxt == "r":
                out.append("\r")
            elif nxt == "t":
                out.append("\t")
            elif nxt in ('"', "'", "\\", "$"):
                out.append(nxt)
            else:
                out.append("\\" + nxt)
            i += 2
        else:
            out.append(ch)
            i += 1
    return "".join(out)


def collect_source_keys() -> set[str]:
    keys: set[str] = set()
    for path in sorted(SRC_DIR.rglob("*.kt")):
        text = path.read_text(encoding="utf-8")
        for match in UITEXT_RE.finditer(text):
            raw = match.group(1)
            # Skip interpolated Kotlin string templates (rare)
            if "${" in raw:
                continue
            keys.add(unescape_kotlin_string(raw))
    return keys


def main() -> int:
    source_keys = collect_source_keys()
    catalogs = {
        lang: json.loads((I18N_DIR / f"{lang}.json").read_text(encoding="utf-8"))
        for lang in ("en", "zh", "de", "es")
    }
    errors: list[str] = []
    for lang, catalog in catalogs.items():
        missing = sorted(k for k in source_keys if k not in catalog)
        for key in missing:
            errors.append(f"[missing-{lang}] {key!r}")
        for key, value in catalog.items():
            if not isinstance(value, str) or not value.strip() or "\ufffd" in value:
                errors.append(f"[empty-{lang}] {key!r}")
                continue
            src_slots = sorted(SLOT_RE.findall(key))
            dst_slots = sorted(SLOT_RE.findall(value))
            if src_slots != dst_slots:
                errors.append(f"[slot-mismatch-{lang}] {key!r} -> {value!r} (expected {sorted(src_slots)}, got {sorted(dst_slots)})")
    if errors:
        print(f"i18n check found {len(errors)} issue(s) across {len(source_keys)} source keys:")
        for err in errors[:80]:
            print(" ", err)
        if len(errors) > 80:
            print(f"  ... and {len(errors) - 80} more")
        return 1
    details = ", ".join(f"{key}.json ({len(data)})" for key, data in catalogs.items())
    print(f"i18n checks passed: {len(source_keys)} source keys verified across {details}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
