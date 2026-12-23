import contextlib
import importlib.util
import io
import shlex
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
_spec = importlib.util.spec_from_file_location("android_gate", ROOT / "tools" / "android_gate.py")
ag = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(ag)

GOLDEN = "; HEADER_BLOCK_START\n; HEADER_BLOCK_END\nG28\nG1 X1 E1\n"

class FakeAdb:

    def __init__(self, pslice=None, fail_on=None, pulled=GOLDEN):
        self.calls = []
        self.pulled = pulled
        self.tests_rc = 0
        self.pslice = pslice or (lambda argv: (0, "time load_s 1.5\ntime slice_s 4.25\n"))
        self.fail_on = fail_on

    def __call__(self, cmd, capture_output, text):
        self.calls.append(cmd)
        args = cmd[1:]
        if args[0] == "-s":
            args = args[2:]
        if self.fail_on and self.fail_on in " ".join(args):
            return subprocess.CompletedProcess(cmd, 1, "", "device offline")
        if args[0] == "shell" and args[1].endswith(" " + ag.REMOTE + "/engine_tests") \
                and "PS_CORPUS_DIR" in args[1]:
            return subprocess.CompletedProcess(cmd, self.tests_rc, "All tests passed (10 assertions)\n", "")
        if args[0] == "shell" and ag.REMOTE + "/pslice " in args[1]:
            code, out = self.pslice(shlex.split(args[1]))
            return subprocess.CompletedProcess(cmd, code, out, "" if code == 0 else "boom")
        if args[0] == "shell" and args[1].startswith("getprop"):
            values = {"ro.product.model": "SM-S921B", "ro.build.version.release": "15",
                      "ro.soc.model": "s5e9945"}
            return subprocess.CompletedProcess(cmd, 0, values[args[1].split()[1]] + "\n", "")
        if args[0] == "pull":
            Path(args[2]).write_text(self.pulled, encoding="utf-8")
        return subprocess.CompletedProcess(cmd, 0, "", "")

    def shell_commands(self):
        return [c[-1] for c in self.calls if "shell" in c]

class ParseAndEvaluateTests(unittest.TestCase):
    def test_parse_times(self):
        out = "wrote x\ntime load_s 0.75\ntime slice_s 3.5\ntime slice_s 2\n"
        self.assertEqual(ag.parse_times(out), (0.75, [3.5, 2.0]))
        self.assertEqual(ag.parse_times("nothing"), (None, []))

    def test_speed_passes_when_every_run_is_within_limit(self):
        ok, summary = ag.evaluate_speed([(1.0, 5.0), (1.0, 6.0), (1.0, 18.9)], 20)
        self.assertTrue(ok)
        self.assertIn("worst 19.90 s", summary)
        self.assertIn("median 7.00 s", summary)

    def test_speed_fails_when_any_run_is_over(self):
        ok, _ = ag.evaluate_speed([(1.0, 5.0), (2.0, 18.5)], 20)
        self.assertFalse(ok)
        self.assertFalse(ag.evaluate_speed([], 20)[0])

class DeviceRunnerTests(unittest.TestCase):
    def test_maps_paths_and_pulls_output(self):
        fake = FakeAdb()
        runner = ag.DeviceRunner(ag.Adb("adb", run=fake), ag.CORPUS)
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp, "cube.gcode")
            cmd = ["pslice", "--quiet", "--profile", str(ag.CORPUS / "golden/cube.gcode"),
                   str(ag.CORPUS / "generated/cube_20mm.stl"), "-o", str(out)]
            proc = runner(cmd, capture_output=True, text=True)
            self.assertEqual(proc.returncode, 0)
            self.assertEqual(out.read_text(encoding="utf-8"), GOLDEN)
        argv = shlex.split(fake.shell_commands()[0])
        self.assertEqual(argv[:6], [f"TMPDIR={ag.REMOTE}/tmp", ag.REMOTE + "/pslice", "--resources",
                                    ag.REMOTE + "/resources", "--calibration-models", ag.REMOTE + "/calib"])
        self.assertIn(ag.REMOTE + "/corpus/golden/cube.gcode", argv)
        self.assertIn(ag.REMOTE + "/corpus/generated/cube_20mm.stl", argv)
        self.assertEqual(argv[argv.index("-o") + 1], ag.REMOTE + "/out/cube.gcode")
        self.assertIn(["adb", "pull", ag.REMOTE + "/out/cube.gcode", str(out)], fake.calls)

    def test_failed_slice_is_not_pulled(self):
        fake = FakeAdb(pslice=lambda argv: (1, ""))
        runner = ag.DeviceRunner(ag.Adb("adb", run=fake), ag.CORPUS)
        proc = runner(["pslice", str(ag.CORPUS / "generated/cube_20mm.stl"), "-o", "/tmp/x.gcode"])
        self.assertEqual(proc.returncode, 1)
        self.assertFalse(any("pull" in c for c in fake.calls))

    def test_serial_is_passed_to_adb(self):
        fake = FakeAdb()
        ag.Adb("adb", "R5CX123", run=fake).shell("true")
        self.assertEqual(fake.calls[0][:3], ["adb", "-s", "R5CX123"])

class MainTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.pslice = Path(self.tmp.name, "pslice")
        self.pslice.write_bytes(b"\x7fELF")
        self.resources = Path(self.tmp.name, "resources")
        for sub in ag.RESOURCE_SUBDIRS:
            (self.resources / sub).mkdir(parents=True)
        self.manifest = Path(self.tmp.name, "manifest.tsv")
        golden = Path(ag.CORPUS, "golden", "cube_20mm.gcode")
        self.manifest.write_text("cube\tgenerated/cube_20mm.stl\t-\tgolden/cube_20mm.gcode\n")
        self.golden_text = golden.read_text(encoding="utf-8")

    def main(self, fake, *extra):
        args = ["--pslice", str(self.pslice), "--resources", str(self.resources),
                "--manifest", str(self.manifest), *extra]
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            return ag.main(args, run=fake)

    def test_pass_pushes_runs_and_cleans_up(self):
        fake = FakeAdb(pulled=self.golden_text)
        self.assertEqual(self.main(fake, "--runs", "2"), 0)
        timed = [c for c in fake.shell_commands() if "--time" in c]
        self.assertEqual(len(timed), 2)
        pushes = [c for c in fake.calls if "push" in c]
        self.assertIn(str(self.pslice), pushes[0])
        self.assertIn(["adb", "push", str(ag.CORPUS), ag.REMOTE + "/corpus"], pushes)
        # The calibration models go into a folder of their own, which the push makes.
        self.assertIn(["adb", "push", str(ag.CALIBRATION), ag.REMOTE + "/calib"], pushes)
        self.assertTrue((ag.CALIBRATION / "temperature_tower.mesh").is_file())
        self.assertEqual(fake.shell_commands()[-1], f"rm -rf {ag.REMOTE}")

    def test_slow_phone_fails(self):
        fake = FakeAdb(pslice=lambda argv: (0, "time load_s 2\ntime slice_s 19\n"))
        self.assertEqual(self.main(fake, "--skip-golden"), 1)

    def test_golden_mismatch_fails(self):
        self.assertEqual(self.main(FakeAdb()), 1)

    def test_adb_error_exits_2_and_still_cleans_up(self):
        fake = FakeAdb(fail_on="push")
        self.assertEqual(self.main(fake), 2)
        self.assertEqual(fake.shell_commands()[-1], f"rm -rf {ag.REMOTE}")

    def test_keep_on_device(self):
        fake = FakeAdb()
        self.main(fake, "--skip-golden", "--keep-on-device")
        self.assertNotIn(f"rm -rf {ag.REMOTE}", fake.shell_commands())

    def test_hwasan_run_pushes_runtime_and_sets_library_path(self):
        cxx = Path(self.tmp.name, "libc++_shared.so")
        cxx.write_bytes(b"\x7fELF")
        fake = FakeAdb(pulled=self.golden_text)
        self.assertEqual(self.main(fake, "--skip-speed", "--cxx-shared", str(cxx)), 0)
        self.assertIn(["adb", "push", str(cxx), ag.REMOTE + "/libc++_shared.so"], fake.calls)
        slices = [c for c in fake.shell_commands() if "/pslice " in c]
        self.assertEqual(len(slices), 1)
        self.assertTrue(slices[0].startswith(
            f"TMPDIR={ag.REMOTE}/tmp LD_LIBRARY_PATH={ag.REMOTE} LD_HWASAN=1 {ag.REMOTE}/pslice"))

    def test_soak_on_the_phone(self):
        def pslice(argv):
            runs = int(argv[argv.index("--repeat") + 1])
            return 0, "".join(f"run {i} rss_kib {100000 + i}\n" for i in range(1, runs + 1))
        fake = FakeAdb(pslice=pslice)
        self.assertEqual(self.main(fake, "--skip-speed", "--skip-golden", "--soak-runs", "10"), 0)
        leaky = FakeAdb(pslice=lambda argv: (0, "".join(
            f"run {i} rss_kib {100000 + i * 4096}\n" for i in range(1, 11))))
        self.assertEqual(self.main(leaky, "--skip-speed", "--skip-golden", "--soak-runs", "10"), 1)
        crashed = FakeAdb(pslice=lambda argv: (134, ""))
        self.assertEqual(self.main(crashed, "--skip-speed", "--skip-golden", "--soak-runs", "10"), 1)

    def test_engine_tests_on_the_phone(self):
        tests = Path(self.tmp.name, "engine_tests")
        tests.write_bytes(b"\x7fELF")
        fake = FakeAdb()
        self.assertEqual(self.main(fake, "--skip-speed", "--skip-golden", "--engine-tests", str(tests)), 0)
        self.assertIn(["adb", "push", str(tests), ag.REMOTE + "/engine_tests"], fake.calls)
        run = [c for c in fake.shell_commands() if "PS_CORPUS_DIR" in c][0]
        self.assertTrue(run.endswith(ag.REMOTE + "/engine_tests"))
        self.assertIn(f"PS_CORPUS_DIR={ag.REMOTE}/corpus", run)
        self.assertIn(f"PS_RESOURCES_DIR={ag.REMOTE}/resources", run)
        self.assertIn(f"PS_CALIBRATION_DIR={ag.REMOTE}/calib", run)
        fake = FakeAdb()
        fake.tests_rc = 1
        self.assertEqual(self.main(fake, "--skip-speed", "--skip-golden", "--engine-tests", str(tests)), 1)

    def test_crash_during_speed_runs_fails_the_check_and_keeps_going(self):
        fake = FakeAdb(pslice=lambda argv: (139, "") if "--time" in argv else (0, ""),
                       pulled=self.golden_text)
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = ag.main(["--pslice", str(self.pslice), "--resources", str(self.resources),
                            "--manifest", str(self.manifest)], run=fake)
        self.assertEqual(code, 1)
        self.assertIn("FAIL speed: pslice exited 139", out.getvalue())
        self.assertIn("PASS golden cube", out.getvalue())

    def test_missing_adb_exits_2(self):
        def no_adb(cmd, capture_output, text):
            raise FileNotFoundError(2, "No such file or directory", cmd[0])
        self.assertEqual(self.main(no_adb, "--adb", "/no/adb"), 2)

    def test_usage_errors(self):
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(ag.main(["--pslice", "/no/such/pslice"], run=FakeAdb()), 2)
        self.assertEqual(self.main(FakeAdb(), "--runs", "0"), 2)
        self.assertEqual(self.main(FakeAdb(), "--cxx-shared", "/no/such.so"), 2)
        self.assertEqual(self.main(FakeAdb(), "--soak-runs", "5", "--soak-warmup", "5"), 2)

if __name__ == "__main__":
    unittest.main()
