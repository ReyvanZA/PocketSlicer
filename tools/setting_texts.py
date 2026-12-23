#!/usr/bin/env python3
"""Make or check the app's translations of the engine's texts.

Usage:
    python3 tools/setting_texts.py --pslice build/engine/pslice [--orca engine/third_party/OrcaSlicer] [--write]

The engine gives setting names, groups, help texts and choices in English, and the steps of a slice
too. OrcaSlicer's own translations (localization/i18n/*.po) hold most of them. This tool looks up
exactly the texts that the engine can send (pslice --list-setting-texts, and the progress messages
of libslic3r and of PocketSlicer's wrapper) and writes one small table for each language of the app:

    android/app/src/main/assets/setting-texts/<language>.json      {"Layer height": "Schichthöhe", ...}

tools/setting_texts_extra.json adds PocketSlicer's own translations, for engine texts that OrcaSlicer
has not translated. They are used only where OrcaSlicer has nothing. A text in neither place is not
in the table, and the app shows it in English.

Without --write the tables are compared with the ones in the repository. CI does that, so they
cannot fall behind the engine. Prints how much of each language is covered.
Exit status: 0 the tables are right (or written), 1 they differ, 2 usage or input error.
"""
import argparse
import ast
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TABLES = ROOT / "android/app/src/main/assets/setting-texts"
EXTRA = ROOT / "tools/setting_texts_extra.json"

# The app's name for a language (the end of its values folder) and OrcaSlicer's.
LANGUAGES = {"de": "de", "es": "es", "fr": "fr", "nl": "nl", "zh-rCN": "zh_CN"}

STATUS = re.compile(r'set_status\([^;"]*?\b_?(?:u8)?L\("((?:[^"\\]|\\.)*)"')
# set_status(80, message), and where that variable of the same file gets its text.
STATUS_VARIABLE = re.compile(r"set_status\([^;,\"]*,\s*([a-z_]\w*)\s*[,)]")
OWN_STATUS = re.compile(r'\bprogress\([^;"]*"([^"]+)"\)')
PLACEHOLDER = re.compile(r"%\d+%|%[-+0-9.]*[a-zA-Z%]")


def parse_po(text):
    """The translations of a .po file, without those that are unfinished, plural or have a context."""
    found = {}
    entry, field, fuzzy = {}, None, False

    def close():
        source, target = entry.get("msgid"), entry.get("msgstr")
        if source and target and not fuzzy and "msgctxt" not in entry and "msgid_plural" not in entry:
            found.setdefault(source, target)

    for line in text.splitlines() + [""]:
        line = line.strip()
        if not line or (line.startswith("#") and "msgstr" in entry):
            close()
            entry, field, fuzzy = {}, None, False
        if line.startswith("#,") and "fuzzy" in line:
            fuzzy = True
        if line.startswith("#") or not line:
            continue
        m = re.match(r'(msgctxt|msgid_plural|msgid|msgstr(?:\[\d+\])?)\s+(".*")$', line)
        if m:
            if m.group(1) in ("msgid", "msgctxt") and "msgstr" in entry:
                close()
                entry, fuzzy = {}, False
            field = m.group(1)
            entry[field] = ast.literal_eval(m.group(2))
        elif line.startswith('"') and field:
            entry[field] += ast.literal_eval(line)
    return found


def engine_texts(pslice):
    out = subprocess.run([str(pslice), "--list-setting-texts"], capture_output=True, check=True).stdout.decode("utf-8")
    return [t for t in out.split("\0") if t]


def status_texts(orca):
    texts = set()
    for source in sorted((orca / "src/libslic3r").rglob("*.cpp")):
        code = source.read_text(encoding="utf-8", errors="replace")
        texts.update(STATUS.findall(code))
        for name in set(STATUS_VARIABLE.findall(code)):
            texts.update(re.findall(rf'\b{name}\s*=\s*[^;"]*?\bL\("((?:[^"\\]|\\.)*)"', code))
    texts.update(OWN_STATUS.findall((ROOT / "engine/src/engine.cpp").read_text(encoding="utf-8")))
    return sorted(texts)


def table(texts, po, extra):
    out = {}
    for text in sorted(set(texts)):
        translated = po.get(text) or extra.get(text)
        # A translation that lost a value would hide it, so the English text stays.
        if translated and translated != text and sorted(PLACEHOLDER.findall(translated)) == sorted(PLACEHOLDER.findall(text)):
            out[text] = translated
    return out


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--pslice", required=True, type=Path)
    parser.add_argument("--orca", type=Path, default=ROOT / "engine/third_party/OrcaSlicer")
    parser.add_argument("--write", action="store_true")
    parser.add_argument("--missing", action="store_true", help="list the texts that have no translation")
    args = parser.parse_args(argv)

    try:
        texts = engine_texts(args.pslice) + status_texts(args.orca)
        extra = json.loads(EXTRA.read_text(encoding="utf-8"))
        files = {
            ours: (args.orca / f"localization/i18n/{theirs}/OrcaSlicer_{theirs}.po").read_text(encoding="utf-8")
            for ours, theirs in LANGUAGES.items()
        }
    except (OSError, ValueError, subprocess.SubprocessError) as e:
        print(f"error: {e}", file=sys.stderr)
        return 2

    wrong = []
    for language, text in files.items():
        po = parse_po(text)
        made = table(texts, po, extra.get(language, {}))
        content = json.dumps(made, ensure_ascii=False, indent=0, sort_keys=True) + "\n"
        path = TABLES / f"{language}.json"
        print(f"{language}: {len(made)} of {len(set(texts))} texts, {len(content.encode()) // 1024} KB")
        if args.missing:
            for t in sorted(set(texts) - set(made)):
                print(f"    {'same' if po.get(t) == t else 'none' if t not in po else 'unfit'}  {t[:150]!r}")
        if args.write:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding="utf-8")
        elif not path.is_file() or path.read_text(encoding="utf-8") != content:
            wrong.append(path.name)
    if wrong:
        print(f"FAIL: {', '.join(wrong)} not up to date. Run this tool with --write.")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
