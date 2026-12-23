import io
import os
import random
import stat
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock

from tools import fuzz_inputs

ROOT = Path(__file__).resolve().parents[2]
CORPUS = ROOT / "tests/corpus"

def fake_pslice(directory, body):
    path = Path(directory, "pslice")
    path.write_text(f"#!{sys.executable}\nimport sys, os, signal\n{body}\n")
    path.chmod(path.stat().st_mode | stat.S_IEXEC)
    return path

class MutatorTests(unittest.TestCase):
    def test_bytes_mutation_is_deterministic_and_changes_the_data(self):
        data = bytes(range(256)) * 4
        a = fuzz_inputs.mutate_bytes(random.Random("x:1"), data)
        b = fuzz_inputs.mutate_bytes(random.Random("x:1"), data)
        self.assertEqual(a, b)
        changed = [fuzz_inputs.mutate_bytes(random.Random(f"x:{i}"), data) != data for i in range(50)]
        self.assertGreater(sum(changed), 40)

    def test_bytes_mutation_copes_with_empty_input(self):
        for i in range(20):
            self.assertIsInstance(fuzz_inputs.mutate_bytes(random.Random(i), b""), bytes)

    def test_text_mutation_keeps_it_bytes_and_can_alter_numbers(self):
        text = b"G1 X10 Y20 E1.5\nG1 X11 Y21 E1.6\n" * 20
        results = {fuzz_inputs.mutate_text(random.Random(i), text) for i in range(60)}
        self.assertGreater(len(results), 30)
        self.assertTrue(any(b"nan" in r or b"inf" in r for r in results))

    def test_zip_mutation_produces_zips_with_damaged_entries_or_damaged_bytes(self):
        out = io.BytesIO()
        with zipfile.ZipFile(out, "w") as z:
            z.writestr("3D/3dmodel.model", "<model><resources/></model>")
            z.writestr("Metadata/project_settings.config", '{"layer_height": "0.2"}')
        data = out.getvalue()
        still_zip = 0
        for i in range(60):
            mutated = fuzz_inputs.mutate_zip(random.Random(i), data)
            self.assertNotEqual(mutated, data)
            if zipfile.is_zipfile(io.BytesIO(mutated)):
                still_zip += 1

        self.assertGreater(still_zip, 30)

    def test_zip_mutation_of_a_non_zip_falls_back_to_bytes(self):
        self.assertIsInstance(fuzz_inputs.mutate_zip(random.Random(1), b"not a zip at all"), bytes)

    def test_the_corpus_has_seeds_of_every_kind(self):
        suffixes = {p.suffix for p in fuzz_inputs.find_seeds(CORPUS)}
        self.assertEqual(suffixes, {".stl", ".obj", ".step", ".stp", ".3mf", ".gcode", ".pscal"})

    def test_a_damaged_calibration_file_is_text_and_is_sliced_or_measured_with_a_profile(self):
        seed = CORPUS / "generated" / "calibration_retraction.pscal"
        data = seed.read_bytes()
        self.assertGreater(sum(fuzz_inputs.mutate(random.Random(i), ".pscal", data) != data for i in range(50)), 40)
        seen = set()
        with tempfile.TemporaryDirectory() as d:
            for i in range(30):
                def fake(argv, **kwargs):
                    return subprocess.CompletedProcess(argv, 2, "", "")
                with mock.patch.object(fuzz_inputs.subprocess, "run", fake):
                    finding, mutated, argv, _ = fuzz_inputs.run_one(
                        "pslice", seed, i, "s", CORPUS / "orca" / "ender3pro_profile.3mf", 5, Path(d))
                self.assertIsNone(finding)
                self.assertEqual(mutated.suffix, ".pscal")
                self.assertIn("--profile", argv)
                self.assertEqual(argv[argv.index("--profile") + 1], str(CORPUS / "orca" / "ender3pro_profile.3mf"))
                seen.add("objects" if "--objects" in argv else "slice")
        self.assertEqual(seen, {"slice", "objects"})

    def test_an_obj_is_damaged_as_text(self):
        data = (CORPUS / "generated" / "cube_20mm_quads.obj").read_bytes()
        changed = 0
        for i in range(50):
            mutated = fuzz_inputs.mutate(random.Random(i), ".obj", data)
            self.assertIsInstance(mutated, bytes)
            changed += mutated != data
        self.assertGreater(changed, 40)

    def test_a_step_file_is_damaged_as_text_under_both_endings(self):
        for name in ("assembly.step", "cylinder.stp"):
            data = (CORPUS / "generated" / name).read_bytes()
            changed = 0
            for i in range(50):
                mutated = fuzz_inputs.mutate(random.Random(i), name, data)
                self.assertIsInstance(mutated, bytes)
                changed += mutated != data
            self.assertGreater(changed, 40, name)

    def test_a_damaged_step_file_is_sliced_listed_or_measured_like_an_stl(self):
        seen = set()
        with tempfile.TemporaryDirectory() as d:
            for i in range(40):
                def fake(argv, **kwargs):
                    return subprocess.CompletedProcess(argv, 2, "", "")
                with mock.patch.object(fuzz_inputs.subprocess, "run", fake):
                    finding, mutated, argv, _ = fuzz_inputs.run_one(
                        "pslice", CORPUS / "generated" / "cylinder.stp", i, "s", CORPUS / "orca" / "ender3pro_profile.3mf", 5, Path(d))
                self.assertIsNone(finding)
                self.assertEqual(mutated.suffix, ".stp")
                self.assertNotIn("--profile-info", argv)
                self.assertIn(str(mutated), argv)
                seen.add("plates" if "--list-plates" in argv else "objects" if "--objects" in argv else "slice")
        self.assertEqual(seen, {"slice", "plates", "objects"})

    def test_a_damaged_obj_is_sliced_listed_or_measured_like_an_stl(self):
        seen = set()
        with tempfile.TemporaryDirectory() as d:
            for i in range(40):
                runs = []
                def fake(argv, **kwargs):
                    runs.append(argv)
                    return subprocess.CompletedProcess(argv, 1, "", "")
                with mock.patch.object(fuzz_inputs.subprocess, "run", fake):
                    finding, mutated, argv, _ = fuzz_inputs.run_one(
                        "pslice", CORPUS / "generated" / "cube_20mm.obj", i, "s", CORPUS / "orca" / "ender3pro_profile.3mf", 5, Path(d))
                self.assertIsNone(finding)
                self.assertEqual(mutated.suffix, ".obj")
                self.assertNotIn("--profile-info", argv)
                self.assertIn(str(mutated), argv)
                seen.add("plates" if "--list-plates" in argv else "objects" if "--objects" in argv else "slice")
        self.assertEqual(seen, {"slice", "plates", "objects"})

class AsciiStlTests(unittest.TestCase):
    def test_ascii_binary_and_binary_with_a_solid_header(self):
        self.assertTrue(fuzz_inputs.is_ascii_stl(b"solid cube\nfacet normal 0 0 1\n"))
        self.assertTrue(fuzz_inputs.is_ascii_stl(b"SOLID x"))
        binary = bytes(80) + (2).to_bytes(4, "little") + bytes(100)
        self.assertFalse(fuzz_inputs.is_ascii_stl(binary))
        self.assertFalse(fuzz_inputs.is_ascii_stl(b"solid exported by cad".ljust(80, b" ") + (2).to_bytes(4, "little") + bytes(100)))

        self.assertTrue(fuzz_inputs.is_ascii_stl(b"solid x".ljust(80, b" ") + (3).to_bytes(4, "little") + bytes(100)))

    def test_every_corpus_stl_is_classified_consistently(self):
        for path in CORPUS.glob("generated/*.stl"):
            data = path.read_bytes()
            self.assertEqual(fuzz_inputs.is_ascii_stl(data), data[:5].lower() == b"solid" and len(data) != 84 + 50 * int.from_bytes(data[80:84], "little"), path.name)

class JudgeTests(unittest.TestCase):
    def test_clean_refusals_and_successes_pass(self):
        for code in (0, 1, 2):
            self.assertIsNone(fuzz_inputs.judge(code, "error: bad file"))

    def test_signals_unknown_statuses_and_sanitizer_reports_are_findings(self):
        self.assertIn("signal 11", fuzz_inputs.judge(-11, ""))
        self.assertIn("exit status 134", fuzz_inputs.judge(134, ""))
        self.assertIn("sanitizer", fuzz_inputs.judge(1, "==1==ERROR: AddressSanitizer: heap-buffer-overflow"))
        self.assertIn("sanitizer", fuzz_inputs.judge(0, "SUMMARY: LeakSanitizer: 12 byte(s) leaked"))
        self.assertIn("sanitizer", fuzz_inputs.judge(0, "x.cpp:1:2: runtime error: signed integer overflow"))

class DriverTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name)

    def run_driver(self, pslice, *extra):
        out = self.dir / "findings"
        code = fuzz_inputs.main(["--pslice", str(pslice), "--out", str(out), "--seed", "7", *extra])
        return code, out

    def test_a_well_behaved_binary_gives_no_findings(self):
        pslice = fake_pslice(self.dir, "sys.stderr.write('error: refused'); sys.exit(1)")
        code, out = self.run_driver(pslice, "--iterations", "12")
        self.assertEqual(code, 0)
        self.assertFalse(out.exists())

    def test_a_crash_is_reported_and_the_input_kept(self):
        pslice = fake_pslice(self.dir, "os.kill(os.getpid(), signal.SIGSEGV)")
        code, out = self.run_driver(pslice, "--iterations", "3")
        self.assertEqual(code, 1)
        kept = sorted(p for p in out.iterdir() if not p.name.endswith(".txt"))
        self.assertEqual(len(kept), 3)
        note = Path(str(kept[0]) + ".txt").read_text()
        self.assertIn("signal 11", note)
        self.assertIn("--seed 7", note)

    def test_the_note_keeps_the_sanitizer_output(self):
        pslice = fake_pslice(self.dir, "sys.stderr.write('ERROR: LeakSanitizer: detected memory leaks\\n  #0 0x1 in operator new\\n')")
        code, out = self.run_driver(pslice, "--iterations", "1")
        self.assertEqual(code, 1)
        self.assertIn("#0 0x1 in operator new", next(out.glob("*.txt")).read_text())

    def test_a_hang_is_a_finding(self):
        pslice = fake_pslice(self.dir, "import time; time.sleep(30)")
        code, out = self.run_driver(pslice, "--iterations", "1", "--timeout", "0.5")
        self.assertEqual(code, 1)
        self.assertIn("timed out", next(out.glob("*.txt")).read_text())

    def test_sanitizer_output_on_a_clean_exit_is_a_finding(self):
        pslice = fake_pslice(self.dir, "sys.stderr.write('ERROR: AddressSanitizer: use-after-free')")
        code, _ = self.run_driver(pslice, "--iterations", "1")
        self.assertEqual(code, 1)

    def test_runs_are_reproducible(self):
        record = self.dir / "args.txt"
        pslice = fake_pslice(self.dir, f"open({str(record)!r}, 'ab').write(open(sys.argv[-1] if os.path.isfile(sys.argv[-1]) else sys.argv[-2], 'rb').read() + b'\\n--\\n')")
        fuzz_inputs.main(["--pslice", str(pslice), "--out", str(self.dir / "o1"), "--seed", "s", "--iterations", "6"])
        first = record.read_bytes()
        record.unlink()
        fuzz_inputs.main(["--pslice", str(pslice), "--out", str(self.dir / "o2"), "--seed", "s", "--iterations", "6"])
        self.assertEqual(first, record.read_bytes())

    def test_start_replays_one_iteration_with_the_same_file(self):
        record = self.dir / "seen.txt"
        pslice = fake_pslice(self.dir, f"open({str(record)!r}, 'ab').write(repr(sys.argv[1:-1]).encode() + b'\\n')")

        for start in (0, 3):
            fuzz_inputs.main(["--pslice", str(pslice), "--out", str(self.dir / "o"), "--seed", "z", "--iterations", "1", "--start", str(start)])
        self.assertEqual(len(record.read_text().splitlines()), 2)

    def test_slice_with_profile_uses_the_mutated_file_as_the_profile_and_a_clean_cube(self):
        profile = CORPUS / "orca" / "ender3pro_profile.3mf"
        argv = fuzz_inputs.command_line("pslice", "slice-with-profile", Path("/tmp/bad.3mf"), profile, Path("/tmp/o.gcode"))
        self.assertEqual(argv[argv.index("--profile") + 1], "/tmp/bad.3mf")
        self.assertTrue(Path(argv[-3]).is_file(), argv)

    def test_usage_errors_exit_2(self):
        with self.assertRaises(SystemExit) as cm:
            fuzz_inputs.main(["--pslice", str(self.dir / "missing")])
        self.assertEqual(cm.exception.code, 2)
        with self.assertRaises(SystemExit) as cm:
            fuzz_inputs.main(["--pslice", sys.executable, "--iterations", "0"])
        self.assertEqual(cm.exception.code, 2)

if __name__ == "__main__":
    unittest.main()
