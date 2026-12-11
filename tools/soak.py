#!/usr/bin/env python3
"""Soak test: slice a model many times in one process and check memory stays flat.

Usage:
    python3 tools/soak.py --pslice build/engine/pslice [--runs 50] [--warmup 5]
                          [--max-growth-kib 8192] MODEL [--profile FILE]

pslice --repeat prints "run N rss_kib K" after each slice. After the warm-up
runs, resident memory may not grow by more than --max-growth-kib between the
first measured run and the last. Exit status: 0 pass, 1 fail, 2 usage error.
"""
import argparse
import re
import subprocess
import sys
import tempfile
from pathlib import Path

RUN_LINE = re.compile(r"^run (\d+) rss_kib (-?\d+)$")


def parse_rss(stdout):
    """Return the RSS readings (KiB) in run order from pslice --repeat output."""
    readings = {}
    for line in stdout.splitlines():
        match = RUN_LINE.match(line.strip())
        if match:
            readings[int(match.group(1))] = int(match.group(2))
    return [readings[k] for k in sorted(readings)]


def evaluate(readings, runs, warmup, max_growth_kib):
    """Return (ok, message) for a list of RSS readings."""
    if len(readings) != runs:
        return False, f"expected {runs} readings, got {len(readings)}"
    if any(r < 0 for r in readings):
        return False, "resident memory could not be read"
    if warmup >= runs:
        return False, "warm-up must be shorter than the run count"
    steady = readings[warmup:]
    growth = steady[-1] - steady[0]
    peak = max(readings)
    summary = (f"rss after run {warmup + 1}: {steady[0]} KiB, after run {runs}: {steady[-1]} KiB, "
               f"growth {growth} KiB (limit {max_growth_kib}), peak {peak} KiB")
    return growth <= max_growth_kib, summary


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--pslice", type=Path, required=True)
    parser.add_argument("--profile", type=Path)
    parser.add_argument("--runs", type=int, default=50)
    parser.add_argument("--warmup", type=int, default=5)
    parser.add_argument("--max-growth-kib", type=int, default=8192)
    parser.add_argument("model", type=Path)
    args = parser.parse_args(argv)
    if args.runs < 2 or args.warmup < 0:
        print("error: need --runs >= 2 and --warmup >= 0", file=sys.stderr)
        return 2

    with tempfile.TemporaryDirectory() as tmp:
        cmd = [str(args.pslice), "--quiet", "--repeat", str(args.runs)]
        if args.profile:
            cmd += ["--profile", str(args.profile)]
        cmd += [str(args.model), "-o", str(Path(tmp, "soak.gcode"))]
        try:
            proc = subprocess.run(cmd, capture_output=True, text=True)
        except OSError as exc:
            print(f"error: {exc}", file=sys.stderr)
            return 2
    if proc.returncode != 0:
        print(f"FAIL: pslice exited {proc.returncode}\n{proc.stderr}", file=sys.stderr)
        return 1
    ok, message = evaluate(parse_rss(proc.stdout), args.runs, args.warmup, args.max_growth_kib)
    print(f"{'PASS' if ok else 'FAIL'} soak {args.model.name} x{args.runs}: {message}")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
