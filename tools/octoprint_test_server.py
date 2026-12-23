#!/usr/bin/env python3
"""Run a command against a real OctoPrint with its virtual printer.

Usage:
    python3 tools/octoprint_test_server.py --python VENV/bin/python [--port N] -- COMMAND [ARG...]
    python3 tools/octoprint_test_server.py --check-results DIR

VENV is a Python environment with OctoPrint installed (`pip install octoprint`). The tool makes a
fresh OctoPrint folder in a temporary place, with one user who has an API key made for this run, starts
the server on this machine only (127.0.0.1), connects OctoPrint's virtual printer, and then runs
COMMAND with OCTOPRINT_URL and OCTOPRINT_KEY in its environment. The server is stopped and its
folder removed when the command ends.

CI uses it for the app's OctoPrintLiveTest: the app's OctoPrint client uploads, prints, pauses,
resumes and cancels on a real OctoPrint, which a fake server in a unit test cannot prove.

The live test is skipped where no server is named, and a skipped test passes. So after the run,
--check-results reads the JUnit result files in DIR and fails unless OctoPrintLiveTest ran there
with no test skipped or failed.

Exit status: that of COMMAND; 2 when the server could not be made ready (its log is printed).
With --check-results: 0 when the live test ran and passed, 1 otherwise.
"""
import argparse
import http.client
import json
import os
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

USER = "pocketslicer-ci"
LIVE_TEST = "OctoPrintLiveTest"

# First-run wizard off, nothing fetched from the internet, the virtual printer on.
CONFIG = """\
server:
  firstRun: false
  onlineCheck:
    enabled: false
  pluginBlacklist:
    enabled: false
plugins:
  virtual_printer:
    enabled: true
  tracking:
    enabled: false
"""

# Run by the environment's own Python, which has the YAML library OctoPrint uses.
SET_KEY = """\
import sys, yaml
path, user, key = sys.argv[1:4]
with open(path) as f:
    users = yaml.safe_load(f)
users[user]["apikey"] = key
with open(path, "w") as f:
    yaml.safe_dump(users, f)
"""


class NotReady(Exception):
    pass


def serve_command(python, basedir, port, as_root):
    """The command that starts the server. OctoPrint refuses to run as root unless told to."""
    cmd = [python, "-m", "octoprint", "--basedir", str(basedir), "serve", "--host", "127.0.0.1", "--port", str(port)]
    if as_root:
        cmd.append("--iknowwhatimdoing")
    return cmd


def call(base, key, method, path, body=None, timeout=10):
    """One API call. Returns (status code, parsed JSON or None). No proxy: the server is local."""
    data = json.dumps(body).encode() if body is not None else None
    headers = {"X-Api-Key": key}
    if body is not None:
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(base + path, data=data, method=method, headers=headers)
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    try:
        with opener.open(req, timeout=timeout) as r:
            code, text = r.status, r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        code, text = e.code, e.read().decode("utf-8", "replace")
    try:
        return code, json.loads(text) if text.strip() else None
    except ValueError:
        return code, None


def wait_until(what, check, timeout, sleep=time.sleep, clock=time.monotonic, alive=lambda: True):
    """Calls check() until it returns a true value. NotReady after timeout or when alive() turns false."""
    end = clock() + timeout
    while True:
        if not alive():
            raise NotReady(f"OctoPrint stopped while waiting for {what}")
        try:
            value = check()
        except (OSError, http.client.HTTPException):
            # Nothing listens yet, or OctoPrint's start-up placeholder answers with a line that is not HTTP.
            value = None
        if value:
            return value
        if clock() >= end:
            raise NotReady(f"Timed out after {timeout} s waiting for {what}")
        sleep(0.5)


def prepare(python, basedir, key, run=subprocess.run):
    """Writes the configuration and makes the user with the API key."""
    basedir.mkdir(parents=True, exist_ok=True)
    (basedir / "config.yaml").write_text(CONFIG)
    password = secrets.token_urlsafe(24)
    made = run(
        [python, "-m", "octoprint", "--basedir", str(basedir), "user", "add", USER, "--password", password, "--admin"],
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
    )
    if made.returncode != 0:
        raise NotReady("Could not add the OctoPrint user:\n" + (made.stdout or ""))
    keyed = run([python, "-c", SET_KEY, str(basedir / "users.yaml"), USER, key], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    if keyed.returncode != 0:
        raise NotReady("Could not set the API key:\n" + (keyed.stdout or ""))


def connect_printer(base, key, alive, timeout=60):
    """Waits for the server, connects the virtual printer and waits until it is operational."""
    wait_until("the server to answer", lambda: call(base, key, "GET", "/api/version")[0] == 200, timeout, alive=alive)

    def has_virtual_port():
        code, body = call(base, key, "GET", "/api/connection")
        return code == 200 and "VIRTUAL" in (body or {}).get("options", {}).get("ports", [])

    wait_until("the virtual printer's port", has_virtual_port, timeout, alive=alive)
    code, _ = call(base, key, "POST", "/api/connection", {"command": "connect", "port": "VIRTUAL"})
    if code != 204:
        raise NotReady(f"OctoPrint answered {code} to the request to connect the virtual printer")

    def operational():
        code, body = call(base, key, "GET", "/api/connection")
        return code == 200 and (body or {}).get("current", {}).get("state") == "Operational"

    wait_until("the virtual printer to be operational", operational, timeout, alive=alive)


def check_results(directory):
    """Why the live test's results in the directory do not show a full, passed run, or None when they do."""
    files = sorted(Path(directory).glob(f"TEST-*{LIVE_TEST}.xml"))
    if not files:
        return f"No result of {LIVE_TEST} in {directory}: the test did not run"
    tests = skipped = failed = 0
    for path in files:
        try:
            suite = ET.parse(path).getroot()
            tests += int(suite.get("tests", "0"))
            skipped += int(suite.get("skipped", "0"))
            failed += int(suite.get("failures", "0")) + int(suite.get("errors", "0"))
        except (ET.ParseError, ValueError) as e:
            return f"Could not read {path.name}: {e}"
    if tests == 0:
        return f"{LIVE_TEST} ran no test"
    if skipped:
        return f"{skipped} of {tests} tests of {LIVE_TEST} were skipped: it had no OctoPrint to talk to"
    if failed:
        return f"{failed} of {tests} tests of {LIVE_TEST} failed"
    return None


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--python", help="the Python of an environment with OctoPrint installed")
    parser.add_argument("--port", type=int, default=5055)
    parser.add_argument("--check-results", metavar="DIR", help="check the live test's JUnit results instead of running anything")
    parser.add_argument("command", nargs=argparse.REMAINDER, help="-- COMMAND [ARG...]")
    args = parser.parse_args(argv)
    command = args.command[1:] if args.command[:1] == ["--"] else args.command
    if args.check_results:
        if command or args.python:
            parser.error("--check-results goes alone")
        problem = check_results(args.check_results)
        print(f"octoprint_test_server: {problem or LIVE_TEST + ' ran and passed'}", file=sys.stderr if problem else sys.stdout)
        return 1 if problem else 0
    if not args.python:
        parser.error("--python is needed")
    if not command:
        parser.error("give the command to run after --")

    base = f"http://127.0.0.1:{args.port}"
    key = secrets.token_hex(16).upper()
    work = Path(tempfile.mkdtemp(prefix="octoprint-test-"))
    log_path = work / "server.log"
    server = None
    try:
        try:
            prepare(args.python, work / "base", key)
            with open(log_path, "w") as log:
                server = subprocess.Popen(
                    serve_command(args.python, work / "base", args.port, os.geteuid() == 0),
                    stdout=log, stderr=subprocess.STDOUT, cwd=work,
                )
            connect_printer(base, key, alive=lambda: server.poll() is None)
        except NotReady as e:
            print(f"octoprint_test_server: {e}", file=sys.stderr)
            if log_path.is_file():
                print(log_path.read_text(errors="replace")[-6000:], file=sys.stderr)
            return 2
        print(f"octoprint_test_server: OctoPrint is ready at {base}", flush=True)
        env = dict(os.environ, OCTOPRINT_URL=base, OCTOPRINT_KEY=key)
        return subprocess.call(command, env=env)
    finally:
        if server is not None and server.poll() is None:
            server.terminate()
            try:
                server.wait(timeout=20)
            except subprocess.TimeoutExpired:
                server.kill()
                server.wait()
        shutil.rmtree(work, ignore_errors=True)


if __name__ == "__main__":
    sys.exit(main())
