#!/usr/bin/env bash
# Enforce strict EN/ZH Android string resource key parity and scan production sources for host path leaks.
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

python3 - "$PROJECT_DIR" <<'PY'
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

root = Path(sys.argv[1])
en_path = root / "app/src/main/res/values/strings.xml"
zh_path = root / "app/src/main/res/values-zh/strings.xml"


def parse_strings(path: Path) -> tuple[dict[str, tuple[bool, str]], list[str]]:
    tree = ET.parse(path)
    entries: dict[str, tuple[bool, str]] = {}
    duplicates: list[str] = []
    for elem in tree.getroot().findall("string"):
        name = elem.attrib["name"]
        if name in entries:
            duplicates.append(name)
        translatable = elem.attrib.get("translatable", "true").lower() != "false"
        text = "".join(elem.itertext()).strip()
        entries[name] = (translatable, text)
    return entries, duplicates


en, en_dups = parse_strings(en_path)
zh, zh_dups = parse_strings(zh_path)

assert not en_dups, f"Duplicate keys in {en_path}: {en_dups}"
assert not zh_dups, f"Duplicate keys in {zh_path}: {zh_dups}"

en_translatable = {k for k, (t, _) in en.items() if t}
zh_keys = set(zh)

missing_in_zh = sorted(en_translatable - zh_keys)
extra_in_zh = sorted(zh_keys - set(en))
assert not missing_in_zh, f"Missing ZH translations: {missing_in_zh}"
assert not extra_in_zh, f"Orphan ZH keys absent from EN: {extra_in_zh}"

empty_en = sorted(k for k, (t, v) in en.items() if t and not v)
empty_zh = sorted(k for k, (_, v) in zh.items() if not v)
assert not empty_en, f"Empty EN string resources: {empty_en}"
assert not empty_zh, f"Empty ZH string resources: {empty_zh}"

# Scan production source files for accidental developer home-directory path leaks.
scan_roots = [
    root / "app/src/main/java",
    root / "binderbridge/src",
    root / "rust/wifi7core/src",
    root / "app/src/main/assets",
]
leaks: list[str] = []
for scan_root in scan_roots:
    if not scan_root.exists():
        continue
    for file_path in sorted(scan_root.rglob("*")):
        if not file_path.is_file():
            continue
        if file_path.suffix not in {".java", ".kt", ".rs", ".sh"}:
            continue
        text = file_path.read_text(encoding="utf-8", errors="ignore")
        if "/home/" in text:
            leaks.append(str(file_path.relative_to(root)))

assert not leaks, f"Developer /home/ path leak detected in: {leaks}"
print(f"PASS: EN={len(en)} / ZH={len(zh)} string keys match 1:1 with zero duplicates or path leaks")
PY
