#!/usr/bin/env python3
"""Checks the calibration models in engine/resources/calib against OrcaSlicer's own.

The two flow rate models are OrcaSlicer's files as they are. The three towers are OrcaSlicer's
Draco files (.drc) decoded once into a plain list of corners and triangles (.mesh), because the
engine is built without the Draco library. This tool shows that nothing else went in:

  tools/check_calib_models.py                      the files hold what engine/resources/calib/SOURCES.tsv lists
  tools/check_calib_models.py --orca DIR           and OrcaSlicer's files in DIR are the ones they were made from
  tools/check_calib_models.py --orca DIR --converter BIN
                                                   and decoding those again gives the same towers, byte for byte

BIN is tools/calib/drc_to_mesh.cpp, built by tools/calib/build_converter.sh.
Exit status: 0 all the same, 1 a difference, 2 the check could not be made.
"""
import argparse
import hashlib
import struct
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MODELS = ROOT / "engine" / "resources" / "calib"
SOURCES = MODELS / "SOURCES.tsv"
MAGIC = b"PSMESH1\n"


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def read_sources(path):
    """Lines of: file, its SHA-256, OrcaSlicer's file under resources/, that file's SHA-256."""
    rows = []
    for number, line in enumerate(Path(path).read_text().splitlines(), start=1):
        if not line.strip() or line.startswith("#"):
            continue
        fields = line.split("\t")
        if len(fields) != 4:
            raise ValueError(f"{path}:{number}: expected 4 tab-separated fields, got {len(fields)}")
        rows.append(tuple(fields))
    return rows


def mesh_problem(data):
    """What is wrong with a tower file, or None."""
    if len(data) < 16 or data[:8] != MAGIC:
        return "not a tower file"
    vertices, faces = struct.unpack_from("<II", data, 8)
    if vertices < 3 or faces < 1:
        return "no triangles"
    if len(data) != 16 + 12 * vertices + 12 * faces:
        return f"{len(data)} bytes do not hold {vertices} corners and {faces} triangles"
    corners = struct.unpack_from(f"<{3 * faces}I", data, 16 + 12 * vertices)
    if max(corners) >= vertices:
        return "a triangle names a corner that is not there"
    return None


def check(models, sources, orca=None, converter=None, out=sys.stdout):
    """Returns the differences found, as lines of text."""
    problems = []
    listed = set()
    for name, digest, upstream, upstream_digest in sources:
        listed.add(name)
        path = Path(models) / name
        if not path.is_file():
            problems.append(f"{name}: missing")
            continue
        if sha256(path) != digest:
            problems.append(f"{name}: is not the file SOURCES.tsv lists")
            continue
        is_mesh = name.endswith(".mesh")
        if is_mesh:
            wrong = mesh_problem(path.read_bytes())
            if wrong:
                problems.append(f"{name}: {wrong}")
                continue
        if orca is None:
            continue
        theirs = Path(orca) / "resources" / upstream
        if not theirs.is_file():
            problems.append(f"{name}: OrcaSlicer's {upstream} is missing")
            continue
        if sha256(theirs) != upstream_digest:
            problems.append(f"{name}: OrcaSlicer's {upstream} is not the file it was made from")
            continue
        if not is_mesh:
            if theirs.read_bytes() != path.read_bytes():
                problems.append(f"{name}: differs from OrcaSlicer's {upstream}")
            continue
        if converter is None:
            continue
        with tempfile.TemporaryDirectory() as tmp:
            again = Path(tmp) / name
            run = subprocess.run([str(converter), str(theirs), str(again)], capture_output=True, text=True)
            if run.returncode != 0 or not again.is_file():
                problems.append(f"{name}: could not decode OrcaSlicer's {upstream}: {run.stderr.strip()}")
            elif again.read_bytes() != path.read_bytes():
                problems.append(f"{name}: decoding OrcaSlicer's {upstream} gives another tower")
    for path in sorted(Path(models).iterdir()):
        if path.suffix in (".mesh", ".3mf") and path.name not in listed:
            problems.append(f"{path.name}: not listed in SOURCES.tsv")
    depth = "listed files only" if orca is None else ("decoded again" if converter else "OrcaSlicer's files compared, towers not decoded again")
    print(f"{len(sources)} calibration models checked ({depth}), {len(problems)} problem(s)", file=out)
    return problems


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--models", type=Path, default=MODELS)
    parser.add_argument("--orca", type=Path, help="the pinned OrcaSlicer source (engine/third_party/OrcaSlicer)")
    parser.add_argument("--converter", type=Path, help="the built tools/calib/drc_to_mesh")
    args = parser.parse_args(argv)
    if args.converter is not None and args.orca is None:
        parser.error("--converter needs --orca")
    try:
        sources = read_sources(args.models / "SOURCES.tsv")
    except (OSError, ValueError) as e:
        print(f"check_calib_models: {e}", file=sys.stderr)
        return 2
    for path in (args.orca, args.converter):
        if path is not None and not path.exists():
            print(f"check_calib_models: {path} does not exist", file=sys.stderr)
            return 2
    problems = check(args.models, sources, args.orca, args.converter)
    for problem in problems:
        print(problem, file=sys.stderr)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
