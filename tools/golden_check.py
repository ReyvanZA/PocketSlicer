#!/usr/bin/env python3
"""Slice every model in the golden manifest with pslice and compare with desktop G-code.

Usage:
    python3 tools/golden_check.py --pslice build/engine/pslice [--only NAME] [--keep DIR]

The manifest is test-corpus/golden/manifest.tsv. Each row names a model, an
optional profile ("-" means the model's own project settings) and the golden
G-code exported by OrcaSlicer desktop. Exit status: 0 when every model matches,
1 when any differs or fails to slice, 2 on a usage error.
"""
import argparse
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CORPUS = ROOT / "test-corpus"
sys.path.insert(0, str(Path(__file__).resolve().parent))
import gcode_close  # noqa: E402
import gcode_diff  # noqa: E402

MODES = ("exact", "close")


def read_manifest(path):
    """Return (name, model, profile or None, golden, mode) tuples from a manifest file.

    The optional fifth column is the comparison mode: "exact" (the default,
    gcode_diff) or "close" (gcode_close, for complex models).
    """
    entries = []
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), start=1):
        if not line.strip() or line.startswith("#"):
            continue
        fields = line.split("\t")
        if len(fields) not in (4, 5) or not all(f.strip() for f in fields):
            raise ValueError(f"{path}:{number}: expected 4 or 5 tab-separated fields")
        name, model, profile, golden, *rest = (f.strip() for f in fields)
        mode = rest[0] if rest else "exact"
        if mode not in MODES:
            raise ValueError(f"{path}:{number}: mode must be one of {', '.join(MODES)}")
        entries.append((name, model, None if profile == "-" else profile, golden, mode))
    names = [e[0] for e in entries]
    duplicates = sorted({n for n in names if names.count(n) > 1})
    if duplicates:
        raise ValueError(f"{path}: duplicate names: {', '.join(duplicates)}")
    return entries


def slice_command(pslice, corpus, model, profile, out):
    cmd = [str(pslice), "--quiet"]
    if profile:
        cmd += ["--profile", str(corpus / profile)]
    cmd += [str(corpus / model), "-o", str(out)]
    return cmd


def check(pslice, corpus, entries, out_dir, max_diffs=10, run=subprocess.run, last_digit=0):
    """Slice and compare each entry. Returns a list of (name, ok, detail)."""
    results = []
    for name, model, profile, golden, mode in entries:
        out = out_dir / f"{name}.gcode"
        proc = run(slice_command(pslice, corpus, model, profile, out),
                   capture_output=True, text=True)
        if proc.returncode != 0:
            detail = (proc.stderr or proc.stdout).strip().splitlines()[-1:] or ["no output"]
            results.append((name, False, f"pslice exited {proc.returncode}: {detail[0]}"))
            continue
        try:
            golden_lines = (corpus / golden).read_text(encoding="utf-8").splitlines()
            candidate_lines = out.read_text(encoding="utf-8").splitlines()
        except (OSError, UnicodeDecodeError) as exc:
            results.append((name, False, f"cannot read G-code: {exc}"))
            continue
        if mode == "close":
            ok, report = gcode_close.compare(golden_lines, candidate_lines)
            results.append((name, ok, "close match: " + "; ".join(report) if ok else "; ".join(report)))
            continue
        report, total, blocks = gcode_diff.diff(golden_lines, candidate_lines, max_diffs, last_digit)
        if total == 0:
            results.append((name, True, "match"))
        else:
            results.append((name, False, f"{total} differing line(s) in {blocks} block(s)\n"
                            + "".join(report)))
    return results


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--pslice", type=Path, required=True)
    parser.add_argument("--manifest", type=Path, default=CORPUS / "golden" / "manifest.tsv")
    parser.add_argument("--only", help="check one manifest entry by name")
    parser.add_argument("--keep", type=Path, help="keep the sliced G-code in this directory")
    parser.add_argument("--max-diffs", type=int, default=10)
    parser.add_argument("--last-digit", type=int, default=0,
                        help="allow numbers to differ by this many units in the last decimal")
    args = parser.parse_args(argv)

    if not args.pslice.exists():
        print(f"error: {args.pslice} not found", file=sys.stderr)
        return 2
    try:
        entries = read_manifest(args.manifest)
    except (OSError, ValueError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    if args.only:
        entries = [e for e in entries if e[0] == args.only]
        if not entries:
            print(f"error: no manifest entry named {args.only}", file=sys.stderr)
            return 2

    with tempfile.TemporaryDirectory() as tmp:
        out_dir = args.keep or Path(tmp)
        out_dir.mkdir(parents=True, exist_ok=True)
        results = check(args.pslice, CORPUS, entries, out_dir, args.max_diffs, last_digit=args.last_digit)

    for name, ok, detail in results:
        print(f"{'PASS' if ok else 'FAIL'} {name}: {detail}")
    failed = sum(1 for _, ok, _ in results if not ok)
    print(f"{len(results) - failed}/{len(results)} golden files match")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
