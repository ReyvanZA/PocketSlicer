#!/usr/bin/env python3
"""Fuzz the engine's file readers: mutate corpus files and run pslice on them.

Usage:
    python3 tools/fuzz_inputs.py --pslice build/engine/pslice [--iterations 200]
                                 [--seed 20261219] [--start 0] [--timeout 120]
                                 [--out fuzz-findings] [--seeds-dir test-corpus]

Each iteration picks a seed file from the corpus (STL, 3MF project, Orca G-code),
damages it (bit flips, cuts, inserts, truncation; for a 3MF also inside one of its
zip entries, so the XML and config parsers see the damage rather than the unzip
step alone), and runs one pslice command on it. A bad file must be refused
cleanly: exit status 0 (it still slices), 1 (refused) or 2 (bad input). Anything
else is a finding: a crash or signal, an unknown exit status, a timeout, or a
sanitizer report in the output (run it against the ASan build in CI).
Findings are copied to --out with a note, so each one can be turned into a
regression test. The run is deterministic: iteration N of seed S always makes the
same file, so a CI failure reproduces locally with the same --seed (the note saved with each finding
has the exact command; --start N replays one iteration).

Exit status: 0 no findings, 1 findings, 2 usage error.
"""
import argparse
import io
import os
import random
import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

OK_STATUSES = {0, 1, 2}
SANITIZER = re.compile(r"AddressSanitizer|LeakSanitizer|UndefinedBehaviorSanitizer|runtime error:|ThreadSanitizer")
# Names of the pslice commands run on a mutated file.
COMMANDS = ("slice", "plates", "objects", "profile-info", "slice-with-profile")
CLEAN_MODEL = "generated/cube_20mm.stl"
EXTENSIONS = (".stl", ".3mf", ".gcode")


def mutate_bytes(rnd, data, max_edits=8):
    """Returns [data] with a few random byte-level edits."""
    b = bytearray(data)
    for _ in range(rnd.randint(1, max_edits)):
        if not b:
            b = bytearray(rnd.randbytes(rnd.randint(1, 16)))
            continue
        at = rnd.randrange(len(b))
        kind = rnd.randrange(8)
        if kind == 0:
            b[at] ^= 1 << rnd.randrange(8)
        elif kind == 1:
            b[at] = rnd.randrange(256)
        elif kind == 2:
            del b[at:]
        elif kind == 3:
            del b[at:at + rnd.randint(1, 32)]
        elif kind == 4:
            b[at:at] = rnd.randbytes(rnd.randint(1, 16))
        elif kind == 5:
            end = min(len(b), at + rnd.randint(1, 64))
            b[at:at] = b[at:end]
        elif kind == 6:
            # A 4-byte slot with a value parsers tend to mishandle: counts, sizes, NaN, infinity.
            value = rnd.choice([0, 0xFFFFFFFF, 0x7FFFFFFF, 0x80000000, 0x7F800000, 0x7FC00000, 0x00800000])
            b[at:at + 4] = value.to_bytes(4, "little")[:len(b[at:at + 4])]
        else:
            del b[at:at + 1]
    return bytes(b)


def mutate_text(rnd, data):
    """Mutates a text file by lines and by bytes: swaps numbers for odd ones, drops or repeats lines."""
    odd = [b"0", b"-1", b"nan", b"inf", b"1e308", b"-1e308", b"99999999999", b"0.0000001", b"", b"abc", b"%", b"%s%n"]
    lines = data.split(b"\n")
    for _ in range(rnd.randint(1, 4)):
        if not lines:
            break
        i = rnd.randrange(len(lines))
        kind = rnd.randrange(4)
        if kind == 0:
            del lines[i]
        elif kind == 1:
            lines.insert(i, lines[i])
        elif kind == 2:
            lines[i] = re.sub(rb"-?\d+(\.\d+)?", lambda m: rnd.choice(odd), lines[i], count=rnd.randint(1, 3))
        else:
            lines[i] = mutate_bytes(rnd, lines[i], 3)
    return mutate_bytes(rnd, b"\n".join(lines), 2) if rnd.random() < 0.3 else b"\n".join(lines)


def mutate_zip(rnd, data):
    """Damages one entry of a zip (an XML or config part of a 3MF), or the zip as a whole."""
    if rnd.random() < 0.2:
        return mutate_bytes(rnd, data)
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as zin:
            entries = [(info.filename, zin.read(info.filename)) for info in zin.infolist() if not info.is_dir()]
    except (zipfile.BadZipFile, OSError):
        return mutate_bytes(rnd, data)
    if not entries:
        return data
    i = rnd.randrange(len(entries))
    name, content = entries[i]
    if rnd.random() < 0.15:
        del entries[i]
    elif name.endswith((".png", ".jpg")):
        entries[i] = (name, mutate_bytes(rnd, content, 4))
    else:
        entries[i] = (name, mutate_text(rnd, content))
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zout:
        for n, c in entries:
            # A fixed timestamp, so the same seed makes byte-identical files on every run.
            info = zipfile.ZipInfo(n, date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            zout.writestr(info, c)
    return out.getvalue()


def mutate(rnd, name, data):
    """Mutates [data], a file called [name], the way its format calls for."""
    if name.endswith(".3mf"):
        return mutate_zip(rnd, data)
    if name.endswith(".gcode"):
        return mutate_text(rnd, data)
    return mutate_text(rnd, data) if is_ascii_stl(data) else mutate_bytes(rnd, data)


def is_ascii_stl(data):
    """True for an ASCII STL. Many exporters start a binary STL's 80-byte header with "solid" too, so
    a file whose size is exactly 84 + 50 x its triangle count is binary whatever it starts with."""
    if data[:5].lower() != b"solid":
        return False
    if len(data) >= 84 and len(data) == 84 + 50 * int.from_bytes(data[80:84], "little"):
        return False
    return True


def find_seeds(root):
    """Seed files: every STL, 3MF and G-code under [root], in a stable order, skipping files over 2 MB (slow to slice)."""
    seeds = sorted(p for p in Path(root).rglob("*") if p.suffix.lower() in EXTENSIONS and p.stat().st_size <= 2_000_000)
    return seeds


def command_line(pslice, command, model, profile, out_gcode):
    """The pslice arguments for [command] on the mutated [model]; [profile] is an unmutated profile 3MF."""
    profile = Path(profile)
    if command == "plates":
        return [pslice, "--list-plates", str(model)]
    if command == "objects":
        return [pslice, "--profile", str(profile), "--objects", str(model)]
    if command == "profile-info":
        return [pslice, "--profile", str(model), "--profile-info"]
    if command == "slice-with-profile":
        # The mutated file is the profile (a project 3MF or Orca G-code); the model is a clean cube.
        return [pslice, "--quiet", "--profile", str(model), str(profile.parents[1] / CLEAN_MODEL), "-o", str(out_gcode)]
    return [pslice, "--quiet", "--profile", str(profile), str(model), "-o", str(out_gcode)]


def excerpt(output, lines=60):
    """The first [lines] lines of a run's output, for the log and the finding's note."""
    return "\n".join(output.splitlines()[:lines])


def judge(returncode, output):
    """None when the run was fine, otherwise a one-line reason it is a finding."""
    if SANITIZER.search(output):
        line = next((ln for ln in output.splitlines() if SANITIZER.search(ln)), "")
        return "sanitizer report: " + line.strip()[:200]
    if returncode < 0:
        return f"killed by signal {-returncode}"
    if returncode not in OK_STATUSES:
        return f"unexpected exit status {returncode}"
    return None


def run_one(pslice, seed_file, iteration, seed, profile, timeout, workdir):
    """Makes the mutated file for iteration [iteration] and runs pslice on it.

    Returns (finding or None, path of the mutated file, the command run, the output).
    """
    rnd = random.Random(f"{seed}:{iteration}")
    data = seed_file.read_bytes()
    suffix = seed_file.suffix.lower()
    mutated = workdir / f"fuzz_{iteration}{suffix}"
    mutated.write_bytes(mutate(rnd, suffix, data))
    if suffix == ".gcode":
        command = rnd.choice(("profile-info", "slice-with-profile"))
    elif suffix == ".3mf":
        command = rnd.choice(("slice", "plates", "objects", "profile-info", "slice-with-profile"))
    else:
        command = rnd.choice(("slice", "plates", "objects"))
    argv = command_line(pslice, command, mutated, profile, workdir / f"out_{iteration}.gcode")
    env = dict(os.environ)
    env.setdefault("ASAN_OPTIONS", "detect_leaks=1")
    try:
        proc = subprocess.run(argv, capture_output=True, text=True, errors="replace", timeout=timeout, env=env)
    except subprocess.TimeoutExpired:
        return f"timed out after {timeout} s", mutated, argv, ""
    output = proc.stdout + proc.stderr
    return judge(proc.returncode, output), mutated, argv, output


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--pslice", required=True, help="the built pslice binary")
    ap.add_argument("--iterations", type=int, default=200)
    ap.add_argument("--seed", default="20261219")
    ap.add_argument("--start", type=int, default=0, help="first iteration to run (to replay one finding)")
    ap.add_argument("--timeout", type=float, default=120.0, help="seconds per run before it counts as a hang")
    ap.add_argument("--out", default="fuzz-findings", help="where files that broke pslice are copied")
    ap.add_argument("--seeds-dir", default=str(Path(__file__).resolve().parents[1] / "test-corpus"))
    ap.add_argument("--profile", default=str(Path(__file__).resolve().parents[1] / "test-corpus/orca/ender3pro_profile.3mf"))
    args = ap.parse_args(argv)
    if args.iterations < 1 or args.timeout <= 0:
        ap.error("--iterations and --timeout must be positive")
    if not Path(args.pslice).is_file():
        ap.error(f"no such file: {args.pslice}")
    seeds = find_seeds(args.seeds_dir)
    if not seeds:
        ap.error(f"no seed files under {args.seeds_dir}")

    findings = []
    with tempfile.TemporaryDirectory() as tmp:
        workdir = Path(tmp)
        for i in range(args.start, args.start + args.iterations):
            seed_file = seeds[random.Random(f"{args.seed}:pick:{i}").randrange(len(seeds))]
            finding, mutated, cmd, output = run_one(args.pslice, seed_file, i, args.seed, args.profile, args.timeout, workdir)
            if finding:
                out = Path(args.out)
                out.mkdir(parents=True, exist_ok=True)
                kept = out / f"seed{args.seed}_iter{i}_{seed_file.stem}{mutated.suffix}"
                kept.write_bytes(mutated.read_bytes())
                kept.with_suffix(kept.suffix + ".txt").write_text(
                    f"{finding}\nseed file: {seed_file}\ncommand: {' '.join(cmd[:1] + cmd[1:])}\n"
                    f"reproduce: python3 tools/fuzz_inputs.py --pslice {args.pslice} --seed {args.seed} --start {i} --iterations 1"
                    f" --timeout {args.timeout:g} --seeds-dir {args.seeds_dir}\n"
                    "(the seed file is picked by position in the sorted corpus: reproduce with the same corpus)\n\n" + excerpt(output, 200) + "\n")
                findings.append((i, seed_file.name, finding))
                print(f"FINDING iteration {i} ({seed_file.name}): {finding} -> {kept}\n{excerpt(output)}", file=sys.stderr)
            for leftover in workdir.iterdir():
                leftover.unlink()
    print(f"{args.iterations} mutated files run, {len(findings)} findings (seed {args.seed})")
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main())
