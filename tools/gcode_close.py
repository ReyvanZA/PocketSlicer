#!/usr/bin/env python3
"""Check that PocketSlicer G-code is a close match for desktop OrcaSlicer G-code.

For complex models an exact match is not reachable across compilers: tiny
floating-point differences move where walls start and how curves are split.
The owner chose (2026-12-11) to accept a close match for such models, defined as:

  * the same settings (config block, apart from the lines gcode_diff ignores),
  * the same layers (count and every ;Z: height),
  * the same extrusion bounding box, within BBOX_TOLERANCE_MM,
  * filament length and estimated print time within TOTALS_TOLERANCE,
  * at least MIN_POINT_MATCH of all extrusion end points lie within one unit
    of the last printed digit of a desktop point on the same layer.

Single layers are not held to the share: on the owner's test model a few
layers of curved walls match only ~60% while their totals agree.

Usage:
    python3 tools/gcode_close.py golden.gcode candidate.gcode
Exit status: 0 for a close match, 1 when not, 2 on a usage or read error.
"""
import argparse
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import gcode_diff  # noqa: E402

BBOX_TOLERANCE_MM = 0.01
TOTALS_TOLERANCE = 0.001  # 0.1 %
MIN_POINT_MATCH = 0.90
EXTRUSION = re.compile(r"^G[123] X(-?\d*\.?\d+) Y(-?\d*\.?\d+).* E\d*\.?\d+")
TOTALS = {
    "filament used [mm]": re.compile(r"^; filament used \[mm\] = ([\d.]+)"),
    "estimated printing time": re.compile(
        r"^; estimated printing time \(normal mode\) = (?:(\d+)d )?(?:(\d+)h )?(?:(\d+)m )?(\d+)s"),
}


class Summary:
    """What the close-match rules look at, read from one G-code file."""

    def __init__(self, lines):
        self.config = []
        self.z = []
        self.layers = [set()]  # extrusion end points per layer, in 0.001 mm units
        self.bbox = None
        self.totals = {}
        in_config = False
        for line in lines:
            line = line.rstrip("\n")
            if line.startswith("; CONFIG_BLOCK_START"):
                in_config = True
            elif line.startswith("; CONFIG_BLOCK_END"):
                in_config = False
            elif in_config:
                self.config.append(line)
            elif line.startswith(";LAYER_CHANGE"):
                self.layers.append(set())
            elif line.startswith(";Z:"):
                self.z.append(line[3:])
            elif line.startswith("G"):
                m = EXTRUSION.match(line)
                if m:
                    x, y = float(m.group(1)), float(m.group(2))
                    self.layers[-1].add((round(x * 1000), round(y * 1000)))
                    if self.bbox is None:
                        self.bbox = [x, y, x, y]
                    else:
                        b = self.bbox
                        b[0], b[1], b[2], b[3] = min(b[0], x), min(b[1], y), max(b[2], x), max(b[3], y)
            elif line.startswith("; "):
                for key, pattern in TOTALS.items():
                    m = pattern.match(line)
                    if m and key not in self.totals:
                        if key == "estimated printing time":
                            d, h, mi, s = (int(g or 0) for g in m.groups())
                            self.totals[key] = ((d * 24 + h) * 60 + mi) * 60 + s
                        else:
                            self.totals[key] = float(m.group(1))


def _matched_share(golden, candidate):
    if not candidate:
        return 1.0 if not golden else 0.0
    hits = 0
    for x, y in candidate:
        if any((x + dx, y + dy) in golden for dx in (-1, 0, 1) for dy in (-1, 0, 1)):
            hits += 1
    return hits / len(candidate)


def compare(golden_lines, candidate_lines):
    """Return (ok, report lines) for the close-match rules."""
    g, c = Summary(golden_lines), Summary(candidate_lines)
    problems = []

    keep = {text for _, text in gcode_diff.normalize(g.config)}
    g_config = [line for line in g.config if line in keep]
    keep = {text for _, text in gcode_diff.normalize(c.config)}
    c_config = [line for line in c.config if line in keep]
    if g_config != c_config:
        changed = sorted(set(g_config) ^ set(c_config))[:5]
        problems.append("settings differ: " + "; ".join(changed))
    if not g_config:
        problems.append("golden G-code has no config block")

    if len(g.layers) != len(c.layers):
        problems.append(f"layer count {len(c.layers) - 1} != desktop {len(g.layers) - 1}")
    elif g.z != c.z:
        first = next(i for i, (a, b) in enumerate(zip(g.z, c.z)) if a != b) if len(g.z) == len(c.z) else 0
        problems.append(f"layer heights differ from layer {first}")

    if g.bbox is None or c.bbox is None:
        problems.append("no extrusions found")
    elif max(abs(a - b) for a, b in zip(g.bbox, c.bbox)) > BBOX_TOLERANCE_MM:
        problems.append(f"extrusion bounds {c.bbox} != desktop {g.bbox}")

    for key in TOTALS:
        if key not in g.totals or key not in c.totals:
            problems.append(f"{key} missing")
            continue
        a, b = g.totals[key], c.totals[key]
        if abs(a - b) > TOTALS_TOLERANCE * max(abs(a), 1e-9):
            problems.append(f"{key} {b} differs from desktop {a} by more than {TOTALS_TOLERANCE:.1%}")

    share = worst = 1.0
    if len(g.layers) == len(c.layers):
        hits = total = 0
        for gl, cl in zip(g.layers, c.layers):
            layer_share = _matched_share(gl, cl)
            hits += layer_share * len(cl)
            total += len(cl)
            worst = min(worst, layer_share)
        share = hits / total if total else 1.0
        if share < MIN_POINT_MATCH:
            problems.append(f"only {share:.1%} of points match desktop (need {MIN_POINT_MATCH:.0%})")
    summary = f"{len(c.layers) - 1} layers, {share:.1%} of points identical (worst layer {worst:.1%})"
    return not problems, ([summary] + problems)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("golden", type=Path)
    parser.add_argument("candidate", type=Path)
    args = parser.parse_args(argv)
    try:
        golden = args.golden.read_text(encoding="utf-8").splitlines()
        candidate = args.candidate.read_text(encoding="utf-8").splitlines()
    except (OSError, UnicodeDecodeError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    ok, report = compare(golden, candidate)
    print(("close match: " if ok else "not a close match: ") + "\n  ".join(report))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
