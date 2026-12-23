#!/usr/bin/env python3
"""App gate: install the app on a phone over adb and run its on-phone tests.

Usage:
    python3 tools/app_gate.py --apk app-debug.apk --test-apk app-debug-androidTest.apk
        [--adb adb] [--serial ID] [--class NAME] [--keep-installed]

Installs both APKs (the debug app carries LeakCanary) and runs the
instrumentation tests in android/app/src/androidTest:

- RepeatedSliceTest: 20 import, slice and save cycles through the engine
  process; its memory must stay flat and LeakCanary must find no leaks;
- EngineCrashTest: a crash of the engine process is reported as an error and
  the next slice works;
- StraySliceTest: a slice whose screen is gone is followed to its result by
  the next screen, or stopped when it is not wanted or a new slice starts,
  and a second screen leaves the running slice of another screen alone;
- OpenWithTest: "Open with" and the share sheet hand a model to the app;
- ProfileImportTest: Rey's OrcaSlicer project and G-code import as profiles
  through the engine process and slice with them;
- SliceSettingsTest: the quick settings (layer height, walls, supports) reach
  the G-code, and the next slice goes back to the profile;
- PlatesTest: project plates are listed and sliced on their own, out-of-scope
  parts are dropped with notices (modifiers only with the object settings
  switched off), and centring fixes a skirt off the bed;
- AdvancedSettingsTest: the All settings list and every profile value cross
  from the engine process, a changed setting reaches the G-code, and the
  result reports the filament cost and its file name;
- AboutTest: the credit, version, licence and third-party texts, and the
  opt-in crash reports (off by default, deleted when turned off);
- PreviewTest: the engine process writes the plate as it will be sliced for
  the 3D view, and the 3D view tab draws it; a tapped face is laid on the bed
  and a move shifts the model through the engine.
- SendToPrinterTest: a sliced G-code goes to a fake Moonraker on the phone
  over plain http, as an upload only and then with print=true.
- PrintScreenTest: the Print screen against a fake Moonraker and camera on the
  phone: the camera shows only when switched on; pause, resume and cancel
  (with its confirmation) reach the printer.
- OctoPrintTest: the printer setup against a fake OctoPrint on the phone: the
  connection test finds that it is OctoPrint, the key is stored sealed, and a
  print is started, paused, resumed and cancelled through OctoPrint's API.
- TabletLayoutTest: the front screen in windows the size of a large tablet,
  a small tablet held upright and a phone on its side shows the rail and two
  panes on every destination, and a narrow window keeps the bar.
- RotationTest: turning the phone keeps a running slice, an open sheet, the
  viewing angle and the chosen layer.
- LanguagesTest: Android picks the texts of the phone's language, English when the app
  does not have it, and each language has its table of engine texts;
- ObjectSettingsTest: a project's own object settings are listed and used by
  the engine process, shown on the model card, and left out with its switch.

The screen is kept awake and unlocked for the run (the phone's stay-on setting is
restored afterwards), because a sleeping phone fails UI tests. The app speaks English
for the run, whatever the phone's language, because the tests look for its English texts;
a language chosen for the app before is set again afterwards.

Prints each test's result and the memory readings the cycle test logs. Both
APKs are uninstalled afterwards unless --keep-installed (the app itself is
kept when it was already installed, so Rey's copy survives a run).
Exit status: 0 all tests pass, 1 a test fails, 2 usage or adb error.
"""
import argparse
import re
import signal
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from android_gate import Adb, AdbError

PACKAGE = "io.github.reyvanza.pocketslicer"
TEST_PACKAGE = PACKAGE + ".test"
RUNNER = TEST_PACKAGE + "/androidx.test.runner.AndroidJUnitRunner"
LOG_TAG = "RepeatedSliceTest"

STATUS_CODE = re.compile(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)$")
STATUS_KEY = re.compile(r"^INSTRUMENTATION_STATUS: (\w+)=(.*)$")

def parse_instrumentation(output):
    results = []
    current = {}
    lines = output.splitlines()
    i = 0
    while i < len(lines):
        line = lines[i].rstrip("\r")
        key = STATUS_KEY.match(line)
        if key:
            name, value = key.groups()

            if name == "stack":
                trace = [value]
                while i + 1 < len(lines) and not lines[i + 1].startswith("INSTRUMENTATION_"):
                    i += 1
                    trace.append(lines[i].rstrip("\r"))
                value = "\n".join(trace).strip()
            current[name] = value
        code = STATUS_CODE.match(line)
        if code:
            status = int(code.group(1))
            test = f"{current.get('class', '?')}#{current.get('test', '?')}"
            if status == 0:
                results.append((test, "pass", ""))
            elif status == -2:
                results.append((test, "fail", current.get("stack", "")))
            elif status in (-1, -3, -4):

                if status == -1:
                    results.append((test, "error", current.get("stack", "")))
            current = {}
        i += 1
    finished = "INSTRUMENTATION_CODE: -1" in output
    crashed = "INSTRUMENTATION_RESULT: shortMsg=" in output or "Process crashed" in output
    failed = [r for r in results if r[1] != "pass"]
    ok = finished and not crashed and bool(results) and not failed
    summary = f"{len(results) - len(failed)} of {len(results)} tests passed"
    if crashed:
        summary += "; the test process crashed"
    elif not finished:
        summary += "; the run did not finish"
    return results, ok, summary

def memory_lines(logcat):
    return [line.split(f"{LOG_TAG}:", 1)[1].strip() for line in logcat.splitlines() if f"{LOG_TAG}:" in line]

def keep_awake(adb):
    previous = adb.shell("settings get global stay_on_while_plugged_in", check=False).stdout.strip()
    if not previous.isdigit():
        previous = "0"
    adb.shell("svc power stayon true", check=False)
    adb.shell("input keyevent KEYCODE_WAKEUP", check=False)
    adb.shell("wm dismiss-keyguard", check=False)
    return previous

def restore_awake(adb, previous):
    adb.shell(f"settings put global stay_on_while_plugged_in {previous}", check=False)

# For the run: a phone in someone's hand does not turn in the middle of a test (RotationTest turns the
# screen itself, which this allows), and one that is reached over Wi-Fi, so not plugged in, stays on.
# user_rotation is where the screen goes once it no longer follows the hand, so it comes first.
HELD = (("user_rotation", "0"), ("accelerometer_rotation", "0"), ("screen_off_timeout", "2147483647"))

def hold_still(adb, previous):
    """Sets HELD. What each setting was goes into `previous` before it is changed; None for one that was not set."""
    for name, value in HELD:
        said = adb.shell(f"settings get system {name}", check=False)
        was = said.stdout.strip()
        if said.returncode != 0 or not re.fullmatch(r"-?\d+|null", was):
            print(f"warning: {name} could not be read and is left as it is", file=sys.stderr)
            continue
        if name == "screen_off_timeout" and was == value:
            print("warning: an earlier run was cut off before it put this phone back. After this run, check its auto-rotate and "
                  "screen timeout settings by hand", file=sys.stderr)
        previous[name] = None if was == "null" else was
        adb.shell(f"settings put system {name} {value}", check=False)

def release(adb, previous):
    # The other way round: the screen follows the hand again before its resting place changes.
    for name, value in reversed(previous.items()):
        back = f"settings delete system {name}" if value is None else f"settings put system {name} {value}"
        if adb.shell(back, check=False).returncode != 0:
            print(f"warning: the phone's {name} was not put back. By hand: adb shell {back}", file=sys.stderr)

def speak_english(adb):
    """The languages set for the app itself, before English is set for the tests (Android 13 and newer)."""
    said = adb.shell(f"cmd locale get-app-locales {PACKAGE}", check=False).stdout
    found = re.search(r"\[([A-Za-z0-9,\-]*)\]", said)
    adb.shell(f"cmd locale set-app-locales {PACKAGE} --locales en", check=False)
    return found.group(1) if found else ""

def restore_language(adb, previous):
    chosen = f" --locales {previous}" if previous else ""
    adb.shell(f"cmd locale set-app-locales {PACKAGE}{chosen}", check=False)

def main(argv=None, adb_factory=Adb):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--test-apk", required=True, type=Path)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial")
    parser.add_argument("--class", dest="test_class", help="run one test class, e.g. RepeatedSliceTest")
    parser.add_argument("--keep-installed", action="store_true")
    args = parser.parse_args(argv)
    for apk in (args.apk, args.test_apk):
        if not apk.is_file():
            print(f"error: {apk} not found", file=sys.stderr)
            return 2

    adb = adb_factory(args.adb, args.serial)
    had_app = True
    awake = None
    held = {}
    language = None
    try:
        awake = keep_awake(adb)
        hold_still(adb, held)
        listed = adb.shell(f"pm list packages {PACKAGE}").stdout.splitlines()
        had_app = f"package:{PACKAGE}" in (line.strip() for line in listed)
        adb.run("install", "-r", "-t", str(args.apk))
        adb.run("install", "-r", "-t", str(args.test_apk))
        language = speak_english(adb)
        adb.run("logcat", "-c", check=False)
        target = ""
        if args.test_class:
            name = args.test_class if "." in args.test_class else f"{PACKAGE}.{args.test_class}"
            target = f"-e class {name} "
        proc = adb.shell(f"am instrument -w -r {target}{RUNNER}", check=False)
        logcat = adb.run("logcat", "-d", "-s", f"{LOG_TAG}:I", check=False).stdout
    except AdbError as e:
        print(f"error: {e}", file=sys.stderr)
        return 2
    finally:
        if awake is not None:
            restore_awake(adb, awake)
        release(adb, held)
        if language is not None:
            restore_language(adb, language)
        if not args.keep_installed:
            adb.run("uninstall", TEST_PACKAGE, check=False)
            if not had_app:
                adb.run("uninstall", PACKAGE, check=False)

    results, ok, summary = parse_instrumentation(proc.stdout)
    for test, status, detail in results:
        print(f"{status.upper():5} {test}")
        if detail:
            print("      " + detail.replace("\n", "\n      "))
    for line in memory_lines(logcat):
        print(f"      {line}")
    print(("PASS: " if ok else "FAIL: ") + summary)
    if not results:
        print(proc.stdout.strip())
    return 0 if ok else 1

STOPS = [getattr(signal, name) for name in ("SIGTERM", "SIGINT", "SIGHUP") if hasattr(signal, name)]  # Windows has no SIGHUP

def stop(signum, _frame):
    """A run cut short (by `timeout`, for one) still puts the phone's settings back: see main's finally."""
    # `timeout` can signal twice, and the second must not cut that short.
    for again in STOPS:
        signal.signal(again, signal.SIG_IGN)
    sys.exit(128 + signum)

if __name__ == "__main__":
    for asked in STOPS:
        signal.signal(asked, stop)
    sys.exit(main())
