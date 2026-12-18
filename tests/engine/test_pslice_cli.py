"""Tests for the pslice command line. They run the real binary named by the
PSLICE environment variable (CI sets it after building the engine) and are
skipped when it is not set."""
import os
import re
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CORPUS = ROOT / "test-corpus"
CUBE = CORPUS / "generated" / "cube_20mm.stl"
OVERSIZED = CORPUS / "generated" / "oversized_300mm.stl"
PROJECT = CORPUS / "orca" / "ender3pro_profile.3mf"
PSLICE = os.environ.get("PSLICE")


@unittest.skipUnless(PSLICE, "set PSLICE to the built pslice binary")
class PsliceCliTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.out = Path(self.tmp.name, "out.gcode")

    def run_pslice(self, *args):
        return subprocess.run([PSLICE, *map(str, args)], capture_output=True, text=True, timeout=300)

    def test_version_credits_the_engine(self):
        proc = self.run_pslice("--version")
        self.assertEqual(proc.returncode, 0)
        self.assertIn("powered by the OrcaSlicer engine 2.5.3", proc.stdout)

    def test_usage_errors_exit_2(self):
        cases = [
            (),                                               # no model
            (CUBE,),                                          # no -o
            ("--bogus", CUBE, "-o", self.out),
            ("--plate", "0", CUBE, "-o", self.out),
            ("--repeat", "x", CUBE, "-o", self.out),
            ("--set", "=1", CUBE, "-o", self.out),
            (CUBE, CUBE, "-o", self.out),                     # two models
            ("--profile",),                                   # missing value
            (CORPUS / "missing.stl", "-o", self.out),
            ("--profile", CUBE, CUBE, "-o", self.out),        # STL is not a profile
            ("--profile", PROJECT, "--plate", "9", CUBE, "-o", self.out),
            ("--profile", PROJECT, "--set", "no_such_key=1", CUBE, "-o", self.out),
        ]
        for args in cases:
            with self.subTest(args=args):
                self.assertEqual(self.run_pslice(*args).returncode, 2)
        self.assertFalse(self.out.exists())

    def test_list_plates(self):
        proc = self.run_pslice("--list-plates", PROJECT)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertRegex(proc.stdout, r"^1\t1 object\(s\)\t")

    def test_slices_cube_with_override(self):
        proc = self.run_pslice("--quiet", "--profile", PROJECT, "--set", "layer_height=0.25",
                               CUBE, "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("80 layers", proc.stdout)
        self.assertIn("; layer_height = 0.25", self.out.read_text(encoding="utf-8"))

    def test_progress_is_printed_unless_quiet(self):
        proc = self.run_pslice("--profile", PROJECT, CUBE, "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("[100%]", proc.stderr)

    def test_slice_failure_exits_1_without_output(self):
        self.out.write_text("old", encoding="utf-8")
        proc = self.run_pslice("--quiet", "--profile", PROJECT, OVERSIZED, "-o", self.out)
        self.assertEqual(proc.returncode, 1)
        self.assertIn("pslice:", proc.stderr)
        self.assertFalse(self.out.exists())

    def test_repeat_reports_rss(self):
        proc = self.run_pslice("--quiet", "--repeat", "2", "--profile", PROJECT, CUBE, "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertRegex(proc.stdout, r"run 1 rss_kib \d+\nrun 2 rss_kib \d+\n")

    def test_time_reports_load_and_each_slice(self):
        proc = self.run_pslice("--quiet", "--time", "--repeat", "2", "--profile", PROJECT, CUBE,
                               "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertRegex(proc.stdout, r"^time load_s [0-9.e+-]+\n")
        self.assertEqual(len(re.findall(r"^time slice_s [0-9.e+-]+$", proc.stdout, re.M)), 2)
        load, slices = (float(re.search(r"load_s (\S+)", proc.stdout).group(1)),
                        [float(v) for v in re.findall(r"slice_s (\S+)", proc.stdout)])
        self.assertTrue(load >= 0 and all(s > 0 for s in slices))

    def test_no_time_lines_without_flag(self):
        proc = self.run_pslice("--quiet", "--profile", PROJECT, CUBE, "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertNotIn("time ", proc.stdout)


if __name__ == "__main__":
    unittest.main()
