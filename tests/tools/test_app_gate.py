import contextlib
import importlib.util
import io
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
_spec = importlib.util.spec_from_file_location("app_gate", ROOT / "tools" / "app_gate.py")
gate = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(gate)

def status_block(cls, test, code, stack=None):
    lines = [f"INSTRUMENTATION_STATUS: class={cls}", f"INSTRUMENTATION_STATUS: test={test}",
             "INSTRUMENTATION_STATUS_CODE: 1"]
    end = [f"INSTRUMENTATION_STATUS: class={cls}", f"INSTRUMENTATION_STATUS: test={test}"]
    if stack:
        end.append(f"INSTRUMENTATION_STATUS: stack={stack}")
    end.append(f"INSTRUMENTATION_STATUS_CODE: {code}")
    return lines + end

FINISHED = ["INSTRUMENTATION_RESULT: stream=", "OK (2 tests)", "INSTRUMENTATION_CODE: -1"]
CLS = "io.github.reyvanza.pocketslicer.RepeatedSliceTest"

class ParseTests(unittest.TestCase):
    def test_all_pass(self):
        out = "\n".join(status_block(CLS, "a", 0) + status_block(CLS, "b", 0) + FINISHED)
        results, ok, summary = gate.parse_instrumentation(out)
        self.assertTrue(ok)
        self.assertEqual([r[1] for r in results], ["pass", "pass"])
        self.assertEqual(summary, "2 of 2 tests passed")

    def test_failure_keeps_multiline_stack(self):
        stack = "java.lang.AssertionError: engine memory grew 40000 KiB\n\tat RepeatedSliceTest.kt:70"
        out = "\n".join(status_block(CLS, "a", 0) + status_block(CLS, "b", -2, stack) + FINISHED)
        results, ok, _ = gate.parse_instrumentation(out)
        self.assertFalse(ok)
        self.assertEqual(results[1][0], f"{CLS}#b")
        self.assertEqual(results[1][1], "fail")
        self.assertIn("RepeatedSliceTest.kt:70", results[1][2])

    def test_ignored_test_is_not_a_failure(self):
        out = "\n".join(status_block(CLS, "a", 0) + status_block(CLS, "b", -3) + FINISHED)
        results, ok, _ = gate.parse_instrumentation(out)
        self.assertTrue(ok)
        self.assertEqual(len(results), 1)

    def test_crash_or_unfinished_run_fails(self):
        crashed = status_block(CLS, "a", 0) + ["INSTRUMENTATION_RESULT: shortMsg=Process crashed.",
                                               "INSTRUMENTATION_CODE: 0"]
        self.assertFalse(gate.parse_instrumentation("\n".join(crashed))[1])
        unfinished = status_block(CLS, "a", 0)
        _, ok, summary = gate.parse_instrumentation("\n".join(unfinished))
        self.assertFalse(ok)
        self.assertIn("did not finish", summary)

    def test_no_tests_is_a_failure(self):
        self.assertFalse(gate.parse_instrumentation("\n".join(FINISHED))[1])

    def test_windows_line_endings(self):
        out = "\r\n".join(status_block(CLS, "a", 0) + FINISHED)
        self.assertTrue(gate.parse_instrumentation(out)[1])

    def test_memory_lines(self):
        logcat = ("12-18 16:00:00.000  123  456 I RepeatedSliceTest: cycle 1: engine pid 9 rss 100 KiB\n"
                  "12-18 16:00:01.000  123  456 I OtherTag: noise\n")
        self.assertEqual(gate.memory_lines(logcat), ["cycle 1: engine pid 9 rss 100 KiB"])

class FakeAdb:
    def __init__(self, installed=False, instrument=None, app_locales="", system=None):
        self.calls = []
        self.installed = installed
        self.app_locales = app_locales
        self.system = system or {}
        self.instrument = instrument or "\n".join(status_block(CLS, "a", 0) + FINISHED)

    def __call__(self, cmd, capture_output, text):
        self.calls.append(cmd)
        args = cmd[1:]
        if args[0] == "-s":
            args = args[2:]
        out = ""
        if args[0] == "shell" and args[1].startswith("pm list packages"):
            out = f"package:{gate.PACKAGE}\npackage:{gate.PACKAGE}.other\n" if self.installed else ""
        elif args[0] == "shell" and args[1].startswith("am instrument"):
            out = self.instrument
        elif args[0] == "shell" and args[1].startswith("cmd locale get-app-locales"):
            out = self.app_locales
        elif args[0] == "shell" and args[1].startswith("settings get system "):
            out = self.system.get(args[1].split()[-1], "null") + "\n"
        return subprocess.CompletedProcess(cmd, 0, out, "")

class MainTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.apk = Path(tmp.name, "app.apk")
        self.test_apk = Path(tmp.name, "test.apk")
        self.apk.write_bytes(b"PK")
        self.test_apk.write_bytes(b"PK")

    def main(self, fake, *extra):
        args = ["--apk", str(self.apk), "--test-apk", str(self.test_apk), *extra]
        with contextlib.redirect_stdout(io.StringIO()) as out:
            rc = gate.main(args, adb_factory=lambda adb, serial: gate.Adb(adb, serial, run=fake))
        return rc, out.getvalue()

    def test_pass_installs_runs_and_removes_what_it_installed(self):
        fake = FakeAdb(installed=False)
        rc, out = self.main(fake)
        self.assertEqual(rc, 0, out)
        self.assertIn(["adb", "install", "-r", "-t", str(self.apk)], fake.calls)
        self.assertIn(["adb", "shell", f"am instrument -w -r {gate.RUNNER}"], fake.calls)
        self.assertIn(["adb", "uninstall", gate.TEST_PACKAGE], fake.calls)
        self.assertIn(["adb", "uninstall", gate.PACKAGE], fake.calls)

    def test_an_app_that_was_installed_is_kept(self):
        fake = FakeAdb(installed=True)
        self.main(fake)
        self.assertNotIn(["adb", "uninstall", gate.PACKAGE], fake.calls)
        self.assertIn(["adb", "uninstall", gate.TEST_PACKAGE], fake.calls)

    def test_one_class_and_serial(self):
        fake = FakeAdb()
        self.main(fake, "--class", "RepeatedSliceTest", "--serial", "R5CX")
        self.assertIn(["adb", "-s", "R5CX", "shell",
                       f"am instrument -w -r -e class {gate.PACKAGE}.RepeatedSliceTest {gate.RUNNER}"], fake.calls)

    def test_screen_is_kept_awake_and_setting_restored(self):
        fake = FakeAdb()
        self.main(fake)
        self.assertIn(["adb", "shell", "svc power stayon true"], fake.calls)
        self.assertIn(["adb", "shell", "input keyevent KEYCODE_WAKEUP"], fake.calls)
        self.assertIn(["adb", "shell", "wm dismiss-keyguard"], fake.calls)
        self.assertIn(["adb", "shell", "settings put global stay_on_while_plugged_in 0"], fake.calls)
        self.assertLess(fake.calls.index(["adb", "shell", "svc power stayon true"]),
                        fake.calls.index(["adb", "shell", f"am instrument -w -r {gate.RUNNER}"]))

    HOLD = ["settings put system user_rotation 0", "settings put system accelerometer_rotation 0",
            "settings put system screen_off_timeout 2147483647"]

    def shell_calls(self, fake):
        return [c[2] for c in fake.calls if c[1] == "shell"]

    def test_the_phone_does_not_turn_or_go_dark_during_the_run(self):
        for said, after in (({"user_rotation": "1", "accelerometer_rotation": "1", "screen_off_timeout": "-1"},
                             ["settings put system screen_off_timeout -1", "settings put system accelerometer_rotation 1",
                              "settings put system user_rotation 1"]),
                            ({}, ["settings delete system screen_off_timeout", "settings delete system accelerometer_rotation",
                                  "settings delete system user_rotation"])):
            with self.subTest(said):
                fake = FakeAdb(installed=True, system=said)
                self.main(fake)
                calls = self.shell_calls(fake)
                run = calls.index(f"am instrument -w -r {gate.RUNNER}")
                changes = [(k, c) for k, c in enumerate(calls) if c.startswith(("settings put system", "settings delete system"))]
                self.assertEqual([c for k, c in changes if k < run], self.HOLD)
                self.assertEqual([c for k, c in changes if k > run], after)

    def test_a_setting_that_cannot_be_read_is_not_touched(self):
        for said in ("", "error: closed"):
            with self.subTest(said):
                fake = FakeAdb(installed=True, system={"user_rotation": "0", "accelerometer_rotation": "1", "screen_off_timeout": said})
                with contextlib.redirect_stderr(io.StringIO()) as err:
                    self.main(fake)
                self.assertFalse([c for c in self.shell_calls(fake) if "screen_off_timeout" in c and "get" not in c])
                self.assertIn("screen_off_timeout", err.getvalue())

    def test_a_phone_that_an_earlier_run_left_held_is_reported(self):
        for timeout, warned in (("2147483647", True), ("30000", False)):
            with self.subTest(timeout), contextlib.redirect_stderr(io.StringIO()) as err:
                gate.hold_still(gate.Adb("adb", None, run=FakeAdb(system={"screen_off_timeout": timeout})), {})
                self.assertEqual("earlier run" in err.getvalue(), warned)

    def test_stopped_while_holding_the_phone_still_puts_back_what_it_changed(self):
        previous = {}
        fake = FakeAdb(system={"user_rotation": "0", "accelerometer_rotation": "1"})

        def cut_short(cmd, **kwargs):
            if cmd[-1] == "settings get system screen_off_timeout":
                raise SystemExit(143)
            return fake(cmd, **kwargs)

        with self.assertRaises(SystemExit):
            gate.hold_still(gate.Adb("adb", None, run=cut_short), previous)
        self.assertEqual(previous, {"user_rotation": "0", "accelerometer_rotation": "1"})

    def test_what_could_not_be_put_back_is_said(self):
        lost = lambda cmd, **_: subprocess.CompletedProcess(cmd, 1, "", "error: device offline")
        with contextlib.redirect_stderr(io.StringIO()) as err:
            gate.release(gate.Adb("adb", None, run=lost), {"accelerometer_rotation": "1"})
        self.assertIn("adb shell settings put system accelerometer_rotation 1", err.getvalue())

    def test_the_app_speaks_english_for_the_run_and_then_its_own_language_again(self):
        run = ["adb", "shell", f"am instrument -w -r {gate.RUNNER}"]
        english = ["adb", "shell", f"cmd locale set-app-locales {gate.PACKAGE} --locales en"]
        for said, after in ((f"Locales for {gate.PACKAGE} for user 0 are [de-DE]", " --locales de-DE"),
                            (f"Locales for {gate.PACKAGE} for user 0 are []", ""),
                            ("cmd: Can't find service: locale", "")):
            with self.subTest(said):
                fake = FakeAdb(installed=True, app_locales=said)
                self.main(fake)
                back = ["adb", "shell", f"cmd locale set-app-locales {gate.PACKAGE}{after}"]
                self.assertLess(fake.calls.index(english), fake.calls.index(run))
                self.assertLess(fake.calls.index(run), fake.calls.index(back))

    def test_a_run_that_is_cut_short_puts_the_phone_back(self):
        # A stand-in for adb that answers at once, but hangs in the tests.
        log = Path(self.apk.parent, "calls")
        adb = Path(self.apk.parent, "adb")
        adb.write_text(f"""#!/bin/sh
echo "$*" >> '{log}'
case "$*" in
  *get-app-locales*) echo 'are [de-DE]' ;;
  *"get system accelerometer_rotation"*) echo 1 ;;
  *"am instrument"*) exec sleep 60 ;;
  *"put global stay_on"*) sleep 1 ;;
esac
""")
        adb.chmod(0o755)
        run = subprocess.Popen([sys.executable, gate.__file__, "--apk", str(self.apk), "--test-apk", str(self.test_apk), "--adb", str(adb)],
                               stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.addCleanup(run.kill)
        deadline = time.monotonic() + 30
        while not (log.is_file() and "am instrument" in log.read_text()):
            self.assertLess(time.monotonic(), deadline, "the tests never started")
            time.sleep(0.05)
        run.terminate()
        while "put global stay_on" not in log.read_text():
            self.assertLess(time.monotonic(), deadline, "nothing was put back")
            time.sleep(0.05)
        run.terminate()  # `timeout` can signal twice
        self.assertEqual(run.wait(30), 128 + 15)
        after = log.read_text().split("am instrument", 1)[1]
        self.assertIn(f"set-app-locales {gate.PACKAGE} --locales de-DE", after)
        self.assertIn("stay_on_while_plugged_in", after)
        self.assertIn("settings put system accelerometer_rotation 1", after)

    def test_failing_test_fails_the_gate(self):
        fake = FakeAdb(instrument="\n".join(status_block(CLS, "a", -2, "boom") + FINISHED))
        rc, out = self.main(fake)
        self.assertEqual(rc, 1)
        self.assertIn("FAIL", out)

    def test_missing_apk(self):
        self.apk.unlink()
        with contextlib.redirect_stderr(io.StringIO()):
            rc, _ = self.main(FakeAdb())
        self.assertEqual(rc, 2)

if __name__ == "__main__":
    unittest.main()
