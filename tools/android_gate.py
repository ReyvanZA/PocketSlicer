#!/usr/bin/env python3
"""Phase 2 gate: run the Android build of pslice on a phone over adb.

Usage:
    python3 tools/android_gate.py --pslice build/android-engine/pslice
        [--adb adb] [--serial ID] [--runs 3] [--limit-s 20] [--last-digit 1]
        [--skip-speed] [--skip-golden] [--soak-runs N] [--cxx-shared libc++_shared.so]
        [--engine-tests build/android-engine/tests/engine_tests] [--keep-on-device]

Pushes pslice, the engine resources it reads at runtime and the test corpus to
/data/local/tmp/pocketslicer on the phone, then:

1. Speed: slices the 20 mm cube with the Ender 3 Pro profile --runs times, each
   in a new process, and passes when every run (loading plus slicing, wall
   clock on the phone) finishes within --limit-s seconds.
2. Output: slices every golden manifest entry on the phone, pulls the G-code
   back and compares it with the desktop G-code exactly as golden_check.py does.
3. Engine unit tests (with --engine-tests): runs the Catch2 engine tests on the
   phone against the pushed corpus and resources.
4. Soak (with --soak-runs N): slices the cube N times in one process on the
   phone and checks resident memory stays flat, as tools/soak.py does on Linux.

For the HWASan build pass --cxx-shared with the NDK's libc++_shared.so (HWASan
needs the shared C++ runtime) and --skip-speed: a sanitizer build is slower and
does not count for the gate. HWASan aborts the process on a memory error, so
any error shows up as a failed slice.

Everything is removed from the phone afterwards unless --keep-on-device.
Exit status: 0 both checks pass, 1 a check fails, 2 usage or adb error.
"""
import argparse
import posixpath
import re
import shlex
import statistics
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CORPUS = ROOT / "test-corpus"
RESOURCES = ROOT / "engine" / "third_party" / "OrcaSlicer" / "resources"
# The resource folders libslic3r reads while slicing (printer model info and
# filament flush tables); the rest is GUI artwork and the desktop profile library.
RESOURCE_SUBDIRS = ("info", "flush")
REMOTE = "/data/local/tmp/pocketslicer"
GATE_MODEL = "generated/cube_20mm.stl"
GATE_PROFILE = "orca/ender3pro_profile.3mf"

sys.path.insert(0, str(Path(__file__).resolve().parent))
import golden_check  # noqa: E402
import soak  # noqa: E402

TIME_LINE = re.compile(r"^time (load_s|slice_s) ([0-9.eE+-]+)$")


class AdbError(RuntimeError):
    pass


class Adb:
    """Thin wrapper over the adb command line for one device."""

    def __init__(self, adb="adb", serial=None, run=subprocess.run):
        self.base = [adb] + (["-s", serial] if serial else [])
        self._run = run

    def run(self, *args, check=True):
        proc = self._run(self.base + list(args), capture_output=True, text=True)
        if check and proc.returncode != 0:
            raise AdbError(f"adb {' '.join(args)} failed: {(proc.stderr or proc.stdout).strip()}")
        return proc

    def shell(self, command, check=True):
        return self.run("shell", command, check=check)

    def push(self, local, remote):
        self.run("push", str(local), remote)

    def pull(self, remote, local):
        self.run("pull", remote, str(local))


def parse_times(stdout):
    """Return (load seconds or None, [slice seconds]) from pslice --time output."""
    load, slices = None, []
    for line in stdout.splitlines():
        match = TIME_LINE.match(line.strip())
        if not match:
            continue
        value = float(match.group(2))
        if match.group(1) == "load_s":
            load = value
        else:
            slices.append(value)
    return load, slices


def evaluate_speed(runs, limit_s):
    """runs: list of (load_s, slice_s). Pass when every run's total is within limit_s."""
    if not runs:
        return False, "no timed runs"
    totals = [load + sl for load, sl in runs]
    worst = max(totals)
    summary = (f"{len(runs)} run(s): load {', '.join(f'{l:.2f}' for l, _ in runs)} s; "
               f"slice {', '.join(f'{s:.2f}' for _, s in runs)} s; "
               f"total median {statistics.median(totals):.2f} s, worst {worst:.2f} s "
               f"(limit {limit_s:g} s)")
    return worst <= limit_s, summary


def remote_path(local, corpus):
    """Where a corpus file lives on the phone."""
    rel = Path(local).resolve().relative_to(Path(corpus).resolve())
    return posixpath.join(REMOTE, "corpus", rel.as_posix())


def device_env(cxx_shared):
    """Environment for programs run on the phone. The engine's scratch folders go
    under TMPDIR. For the HWASan build the shared C++ runtime sits next to pslice,
    and LD_HWASAN=1 has the loader start the process in HWASan mode, which a
    normal (non-HWASan) Android 14+ image needs (the NDK's wrap.sh does the same)."""
    env = [f"TMPDIR={REMOTE}/tmp"]
    if cxx_shared:
        env += [f"LD_LIBRARY_PATH={REMOTE}", "LD_HWASAN=1"]
    return env


def pslice_prefix(cxx_shared):
    """Start of every pslice command on the phone."""
    return device_env(cxx_shared) + [posixpath.join(REMOTE, "pslice"), "--resources",
                                     posixpath.join(REMOTE, "resources")]


def quote_command(args):
    """One shell command line for the phone (VAR=value words stay unquoted: '=' is safe)."""
    return shlex.join(str(a) for a in args)


class DeviceRunner:
    """Runs golden_check's pslice commands on the phone (subprocess.run's interface).

    Corpus paths are mapped to their copies on the phone and the output G-code
    is written there, then pulled back to the local path golden_check reads.
    """

    def __init__(self, adb, corpus, cxx_shared=False):
        self.adb, self.corpus, self.cxx_shared = adb, Path(corpus), cxx_shared

    def device_command(self, cmd):
        """Return (shell command for the phone, local output path, remote output path)."""
        args = pslice_prefix(self.cxx_shared)
        local_out = remote_out = None
        i = 1
        while i < len(cmd):
            arg = str(cmd[i])
            if arg in ("-o", "--output"):
                local_out = Path(cmd[i + 1])
                remote_out = posixpath.join(REMOTE, "out", local_out.name)
                args += [arg, remote_out]
                i += 2
                continue
            if arg in ("--profile",):
                args += [arg, remote_path(cmd[i + 1], self.corpus)]
                i += 2
                continue
            if not arg.startswith("-") and Path(arg).is_absolute():
                arg = remote_path(arg, self.corpus)
            args.append(arg)
            i += 1
        return quote_command(args), local_out, remote_out

    def __call__(self, cmd, capture_output=True, text=True):
        command, local_out, remote_out = self.device_command(cmd)
        proc = self.adb.shell(command, check=False)
        if proc.returncode == 0 and local_out is not None:
            self.adb.pull(remote_out, local_out)
        return subprocess.CompletedProcess(cmd, proc.returncode, proc.stdout, proc.stderr)


def push_bundle(adb, pslice, resources, corpus, cxx_shared=None, engine_tests=None):
    """Copy the binaries, the runtime resources and the whole test corpus (17 MB) to the phone."""
    adb.shell(f"rm -rf {REMOTE} && mkdir -p {REMOTE}/out {REMOTE}/tmp {REMOTE}/resources")
    adb.push(pslice, posixpath.join(REMOTE, "pslice"))
    if engine_tests:
        adb.push(engine_tests, posixpath.join(REMOTE, "engine_tests"))
    if cxx_shared:
        adb.push(cxx_shared, posixpath.join(REMOTE, "libc++_shared.so"))
    adb.shell(f"chmod 755 {REMOTE}/pslice" + (f" {REMOTE}/engine_tests" if engine_tests else ""))
    for sub in RESOURCE_SUBDIRS:
        adb.push(Path(resources) / sub, posixpath.join(REMOTE, "resources"))
    # adb push of a folder to a path that does not exist yet copies it under that name.
    adb.push(corpus, posixpath.join(REMOTE, "corpus"))


def engine_tests_run(adb, cxx_shared=False):
    """Run the engine unit tests on the phone. Returns (ok, last line of the report)."""
    cmd = quote_command(device_env(cxx_shared) + [
        f"PS_CORPUS_DIR={REMOTE}/corpus", f"PS_RESOURCES_DIR={REMOTE}/resources",
        posixpath.join(REMOTE, "engine_tests")])
    proc = adb.shell(cmd, check=False)
    lines = [l for l in (proc.stdout + proc.stderr).strip().splitlines() if l.strip()]
    return proc.returncode == 0, (lines[-1] if lines else f"no output (exit {proc.returncode})")


def device_summary(adb):
    props = {}
    for key in ("ro.product.model", "ro.build.version.release", "ro.soc.model"):
        props[key] = adb.shell(f"getprop {key}", check=False).stdout.strip()
    return (f"{props['ro.product.model'] or 'unknown phone'}, Android "
            f"{props['ro.build.version.release'] or '?'}, SoC {props['ro.soc.model'] or '?'}")


def gate_command(corpus, cxx_shared, *options):
    """pslice command on the phone that slices the gate model with the gate profile."""
    return quote_command(pslice_prefix(cxx_shared) + ["--quiet", *options,
        "--profile", remote_path(Path(corpus) / GATE_PROFILE, corpus),
        remote_path(Path(corpus) / GATE_MODEL, corpus),
        "-o", posixpath.join(REMOTE, "out", "gate.gcode")])


def speed_runs(adb, corpus, runs, cxx_shared=False):
    """Slice the gate model `runs` times, each in a new process. Returns [(load, slice)]."""
    cmd = gate_command(corpus, cxx_shared, "--time")
    results = []
    for _ in range(runs):
        proc = adb.shell(cmd, check=False)
        if proc.returncode != 0:
            detail = (proc.stderr or proc.stdout).strip().splitlines()[-1:] or ["no output"]
            return results, f"pslice exited {proc.returncode} on the phone: {detail[0]}"
        load, slices = parse_times(proc.stdout)
        if load is None or len(slices) != 1:
            return results, f"no timing in pslice output: {proc.stdout.strip()[:200]}"
        results.append((load, slices[0]))
    return results, None


def soak_run(adb, corpus, runs, warmup, max_growth_kib, cxx_shared=False):
    """Slice the gate model `runs` times in one process on the phone. Returns (ok, summary)."""
    proc = adb.shell(gate_command(corpus, cxx_shared, "--repeat", str(runs)), check=False)
    if proc.returncode != 0:
        detail = (proc.stderr or proc.stdout).strip().splitlines()[-1:] or ["no output"]
        return False, f"pslice exited {proc.returncode}: {detail[0]}"
    return soak.evaluate(soak.parse_rss(proc.stdout), runs, warmup, max_growth_kib)


def main(argv=None, run=subprocess.run):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--pslice", type=Path, required=True, help="pslice built for Android arm64")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", help="adb device serial, when more than one is connected")
    parser.add_argument("--resources", type=Path, default=RESOURCES)
    parser.add_argument("--manifest", type=Path, default=CORPUS / "golden" / "manifest.tsv")
    parser.add_argument("--runs", type=int, default=3)
    parser.add_argument("--limit-s", type=float, default=20.0)
    parser.add_argument("--last-digit", type=int, default=1)
    parser.add_argument("--skip-speed", action="store_true")
    parser.add_argument("--skip-golden", action="store_true")
    parser.add_argument("--soak-runs", type=int, default=0,
                        help="also slice the cube this many times in one process (0: no soak)")
    parser.add_argument("--soak-warmup", type=int, default=5)
    parser.add_argument("--soak-max-growth-kib", type=int, default=8192)
    parser.add_argument("--engine-tests", type=Path, help="engine_tests built for Android arm64")
    parser.add_argument("--cxx-shared", type=Path,
                        help="libc++_shared.so to push next to pslice (HWASan build)")
    parser.add_argument("--keep-on-device", action="store_true")
    args = parser.parse_args(argv)

    if not args.pslice.is_file():
        print(f"error: {args.pslice} not found", file=sys.stderr)
        return 2
    if args.runs < 1:
        print("error: --runs must be 1 or more", file=sys.stderr)
        return 2
    for path in (args.cxx_shared, args.engine_tests, args.resources):
        if path and not path.exists():
            print(f"error: {path} not found", file=sys.stderr)
            return 2
    if args.soak_runs and args.soak_warmup >= args.soak_runs:
        print("error: --soak-warmup must be less than --soak-runs", file=sys.stderr)
        return 2
    shared = bool(args.cxx_shared)
    try:
        entries = [] if args.skip_golden else golden_check.read_manifest(args.manifest)
    except (OSError, ValueError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2

    adb = Adb(args.adb, args.serial, run=run)
    try:
        print(f"device: {device_summary(adb)}")
        push_bundle(adb, args.pslice, args.resources, CORPUS, args.cxx_shared, args.engine_tests)
        failed = 0
        if not args.skip_speed:
            runs, error = speed_runs(adb, CORPUS, args.runs, shared)
            speed_ok, speed = (False, error) if error else evaluate_speed(runs, args.limit_s)
            print(f"{'PASS' if speed_ok else 'FAIL'} speed: {speed}")
            failed += 0 if speed_ok else 1
        if entries:
            with tempfile.TemporaryDirectory() as tmp:
                results = golden_check.check(Path("pslice"), CORPUS, entries, Path(tmp),
                                             run=DeviceRunner(adb, CORPUS, shared),
                                             last_digit=args.last_digit)
            for name, ok, detail in results:
                print(f"{'PASS' if ok else 'FAIL'} golden {name}: {detail}")
            bad = sum(1 for _, ok, _ in results if not ok)
            print(f"{len(results) - bad}/{len(results)} golden files match on the phone")
            failed += bad
        if args.engine_tests:
            tests_ok, summary = engine_tests_run(adb, shared)
            print(f"{'PASS' if tests_ok else 'FAIL'} engine tests: {summary}")
            failed += 0 if tests_ok else 1
        if args.soak_runs:
            soak_ok, summary = soak_run(adb, CORPUS, args.soak_runs, args.soak_warmup,
                                        args.soak_max_growth_kib, shared)
            print(f"{'PASS' if soak_ok else 'FAIL'} soak: {summary}")
            failed += 0 if soak_ok else 1
    except (AdbError, OSError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    finally:
        if not args.keep_on_device:
            try:
                adb.shell(f"rm -rf {REMOTE}", check=False)
            except OSError:
                pass  # adb itself could not start; the error above says why
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
