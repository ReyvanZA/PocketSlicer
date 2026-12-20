#!/usr/bin/env python3
"""Generate the app's list of which settings belong to a material or a process.

OrcaSlicer splits a full configuration into a printer, a filament and a process
preset with the key lists in src/libslic3r/Preset.cpp. The app keeps the three
parts apart in the same way, so it needs those lists. Every key not in the
filament or process list belongs to the printer.

    tools/gen_preset_keys.py engine/third_party/OrcaSlicer/src/libslic3r/Preset.cpp
    tools/gen_preset_keys.py --check engine/third_party/OrcaSlicer/src/libslic3r/Preset.cpp
"""
import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "android/app/src/main/java/io/github/reyvanza/pocketslicer/profile/PresetKeys.kt"

LISTS = {"PROCESS": "s_Preset_print_options", "MATERIAL": "s_Preset_filament_options"}
SHARED = {"inherits", "compatible_printers", "compatible_printers_condition", "compatible_prints",
          "compatible_prints_condition"}


def strip_comments(text):
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    return re.sub(r"//[^\n]*", "", text)


def keys_of(source, name):
    match = re.search(r"static\s+std::vector<std::string>\s+" + re.escape(name) + r"\s*\{(.*?)\};", source, flags=re.S)
    if match is None:
        raise ValueError(f"{name} not found")
    keys = []
    for key in re.findall(r'"([^"\\]*)"', match.group(1)):
        if key not in keys and key not in SHARED:
            keys.append(key)
    if not keys:
        raise ValueError(f"{name} is empty")
    return keys


def lists_of(text):
    source = strip_comments(text)
    found = {kind: keys_of(source, name) for kind, name in LISTS.items()}
    both = set(found["PROCESS"]) & set(found["MATERIAL"])
    if both:
        raise ValueError("keys in both lists: " + ", ".join(sorted(both)))
    return found


def render(found):
    lines = ["package io.github.reyvanza.pocketslicer.profile", "", "internal object PresetKeys {"]
    for kind in ("PROCESS", "MATERIAL"):
        lines.append(f"    val {kind}: Set<String> = setOf(")
        lines.extend(f'        "{key}",' for key in found[kind])
        lines.append("    )")
    lines.append("}")
    return "\n".join(lines) + "\n"


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("preset_cpp", type=Path)
    parser.add_argument("--check", action="store_true", help="fail if the Kotlin file is out of date")
    parser.add_argument("--output", type=Path, default=OUTPUT)
    args = parser.parse_args(argv)
    wanted = render(lists_of(args.preset_cpp.read_text(encoding="utf-8")))
    if args.check:
        have = args.output.read_text(encoding="utf-8") if args.output.exists() else ""
        if have != wanted:
            print(f"{args.output} is out of date; run tools/gen_preset_keys.py {args.preset_cpp}", file=sys.stderr)
            return 1
        print(f"{args.output.name} matches {args.preset_cpp}")
        return 0
    args.output.write_text(wanted, encoding="utf-8")
    print(f"wrote {args.output}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
