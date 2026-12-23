import io
import json
import subprocess
import sys
import tempfile
import threading
import unittest
from contextlib import redirect_stderr
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools"))
import octoprint_test_server as ots


class FakeOctoPrint:
    """Answers like an OctoPrint whose virtual printer becomes operational some polls after a connect."""

    def __init__(self, polls_until_operational=2, connect_code=204, key="KEY"):
        self.requests = []
        self.connected = False
        self.polls = 0
        fake = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def answer(self, code, body=None):
                data = json.dumps(body).encode() if body is not None else b""
                self.send_response(code)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def handle_any(self):
                length = int(self.headers.get("Content-Length") or 0)
                body = self.rfile.read(length).decode() if length else ""
                fake.requests.append((self.command, self.path, self.headers.get("X-Api-Key"), body))
                if self.headers.get("X-Api-Key") != key:
                    return self.answer(403, {"error": "no"})
                if self.path == "/api/version":
                    return self.answer(200, {"server": "2.0.3", "text": "OctoPrint 2.0.3"})
                if self.path == "/api/connection" and self.command == "GET":
                    state = "Offline"
                    if fake.connected:
                        fake.polls += 1
                        state = "Operational" if fake.polls > polls_until_operational else "Connecting"
                    return self.answer(200, {"current": {"state": state}, "options": {"ports": ["/dev/ttyS0", "VIRTUAL"]}})
                if self.path == "/api/connection" and self.command == "POST":
                    fake.connected = connect_code == 204
                    return self.answer(connect_code)
                return self.answer(404, {"error": "Not found"})

            do_GET = handle_any
            do_POST = handle_any

        self.server = HTTPServer(("127.0.0.1", 0), Handler)
        self.base = f"http://127.0.0.1:{self.server.server_port}"
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def close(self):
        self.server.shutdown()
        self.server.server_close()


class OctoPrintTestServerTest(unittest.TestCase):
    def test_the_server_listens_on_this_machine_only(self):
        cmd = ots.serve_command("py", Path("/b"), 5055, as_root=False)
        self.assertEqual(cmd, ["py", "-m", "octoprint", "--basedir", "/b", "serve", "--host", "127.0.0.1", "--port", "5055"])
        self.assertEqual(ots.serve_command("py", Path("/b"), 1, as_root=True)[-1], "--iknowwhatimdoing")

    def test_the_configuration_turns_the_virtual_printer_on_and_the_wizard_off(self):
        self.assertIn("virtual_printer:\n    enabled: true", ots.CONFIG)
        self.assertIn("firstRun: false", ots.CONFIG)
        self.assertNotIn("\t", ots.CONFIG)

    def test_prepare_writes_the_configuration_and_makes_a_user_with_the_key(self):
        calls = []

        def run(cmd, **kwargs):
            calls.append(cmd)
            return subprocess.CompletedProcess(cmd, 0, stdout="")

        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp) / "base"
            ots.prepare("py", base, "THEKEY", run=run)
            self.assertEqual((base / "config.yaml").read_text(), ots.CONFIG)
        add, set_key = calls
        self.assertEqual(add[:7], ["py", "-m", "octoprint", "--basedir", str(base), "user", "add"])
        self.assertIn("--admin", add)
        self.assertEqual(set_key[:3], ["py", "-c", ots.SET_KEY])
        self.assertEqual(set_key[3:], [str(base / "users.yaml"), ots.USER, "THEKEY"])

    def test_prepare_reports_a_failed_step_with_its_output(self):
        def failing(step):
            def run(cmd, **kwargs):
                is_add = "user" in cmd
                return subprocess.CompletedProcess(cmd, 1 if is_add == (step == "add") else 0, stdout="boom")
            return run

        with tempfile.TemporaryDirectory() as tmp:
            for step, text in (("add", "Could not add the OctoPrint user"), ("key", "Could not set the API key")):
                with self.assertRaises(ots.NotReady) as raised:
                    ots.prepare("py", Path(tmp) / step, "K", run=failing(step))
                self.assertIn(text, str(raised.exception))
                self.assertIn("boom", str(raised.exception))

    def test_the_key_script_sets_only_that_users_key(self):
        try:
            import yaml
        except ImportError:
            self.skipTest("needs PyYAML, which OctoPrint's own environment has")
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "users.yaml"
            path.write_text(yaml.safe_dump({"_version": 2, "a": {"apikey": None, "active": True}, "b": {"apikey": "keep"}}))
            subprocess.run([sys.executable, "-c", ots.SET_KEY, str(path), "a", "NEW"], check=True)
            self.assertEqual(
                yaml.safe_load(path.read_text()),
                {"_version": 2, "a": {"apikey": "NEW", "active": True}, "b": {"apikey": "keep"}},
            )

    def test_wait_until_returns_the_value_and_gives_up_in_time(self):
        now = [0.0]
        values = iter([None, 0, "ready"])
        slept = []

        def sleep(seconds):
            slept.append(seconds)
            now[0] += seconds

        self.assertEqual(ots.wait_until("x", lambda: next(values), 10, sleep=sleep, clock=lambda: now[0]), "ready")
        self.assertEqual(len(slept), 2)
        with self.assertRaises(ots.NotReady) as raised:
            ots.wait_until("the thing", lambda: False, 3, sleep=sleep, clock=lambda: now[0])
        self.assertIn("Timed out after 3 s waiting for the thing", str(raised.exception))

    def test_wait_until_treats_a_server_that_is_not_up_yet_as_not_ready(self):
        import http.client
        errors = iter([ConnectionRefusedError(), http.client.BadStatusLine("Not found")])

        def check():
            error = next(errors, None)
            if error:
                raise error
            return True

        self.assertTrue(ots.wait_until("x", check, 10, sleep=lambda s: None))

    def test_wait_until_stops_when_the_server_died(self):
        with self.assertRaises(ots.NotReady) as raised:
            ots.wait_until("the server", lambda: False, 10, sleep=lambda s: None, alive=lambda: False)
        self.assertIn("OctoPrint stopped while waiting for the server", str(raised.exception))

    def test_call_sends_the_key_and_reads_json_and_errors(self):
        fake = FakeOctoPrint()
        try:
            self.assertEqual(ots.call(fake.base, "KEY", "GET", "/api/version"), (200, {"server": "2.0.3", "text": "OctoPrint 2.0.3"}))
            self.assertEqual(ots.call(fake.base, "wrong", "GET", "/api/version"), (403, {"error": "no"}))
            self.assertEqual(ots.call(fake.base, "KEY", "POST", "/api/connection", {"command": "connect"}), (204, None))
            self.assertEqual(fake.requests[-1], ("POST", "/api/connection", "KEY", '{"command": "connect"}'))
        finally:
            fake.close()

    def test_connect_printer_connects_the_virtual_port_and_waits_for_it(self):
        fake = FakeOctoPrint(polls_until_operational=2)
        try:
            ots.connect_printer(fake.base, "KEY", alive=lambda: True, timeout=20)
        finally:
            fake.close()
        posts = [r for r in fake.requests if r[0] == "POST"]
        self.assertEqual(len(posts), 1)
        self.assertEqual(json.loads(posts[0][3]), {"command": "connect", "port": "VIRTUAL"})
        self.assertGreaterEqual(fake.polls, 3)

    def test_connect_printer_fails_when_the_connect_is_refused(self):
        fake = FakeOctoPrint(connect_code=400)
        try:
            with self.assertRaises(ots.NotReady) as raised:
                ots.connect_printer(fake.base, "KEY", alive=lambda: True, timeout=20)
            self.assertIn("answered 400", str(raised.exception))
        finally:
            fake.close()

    def test_main_needs_a_command_and_a_python(self):
        for argv in (["--python", "py"], ["--", "true"], ["--check-results", "d", "--python", "py"], ["--check-results", "d", "--", "true"]):
            with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as raised:
                ots.main(argv)
            self.assertEqual(raised.exception.code, 2, argv)

    def suite(self, tests, skipped=0, failures=0, errors=0):
        return f'<testsuite name="x" tests="{tests}" skipped="{skipped}" failures="{failures}" errors="{errors}"></testsuite>'

    def test_check_results_wants_a_full_passed_run_of_the_live_test(self):
        with tempfile.TemporaryDirectory() as tmp:
            d = Path(tmp)
            self.assertIn("did not run", ots.check_results(d))
            (d / "TEST-some.other.Test.xml").write_text(self.suite(5))
            self.assertIn("did not run", ots.check_results(d))
            result = d / "TEST-io.github.reyvanza.pocketslicer.printer.OctoPrintLiveTest.xml"
            result.write_text(self.suite(6))
            self.assertIsNone(ots.check_results(d))
            result.write_text(self.suite(6, skipped=6))
            self.assertIn("6 of 6 tests of OctoPrintLiveTest were skipped", ots.check_results(d))
            result.write_text(self.suite(6, failures=1))
            self.assertIn("1 of 6 tests of OctoPrintLiveTest failed", ots.check_results(d))
            result.write_text(self.suite(6, errors=2))
            self.assertIn("2 of 6", ots.check_results(d))
            result.write_text(self.suite(0))
            self.assertIn("ran no test", ots.check_results(d))
            result.write_text("<testsuite")
            self.assertIn("Could not read", ots.check_results(d))

    def test_check_results_sets_the_exit_status(self):
        with tempfile.TemporaryDirectory() as tmp:
            out, err = io.StringIO(), io.StringIO()
            with redirect_stderr(err):
                self.assertEqual(ots.main(["--check-results", tmp]), 1)
            self.assertIn("did not run", err.getvalue())
            (Path(tmp) / "TEST-a.OctoPrintLiveTest.xml").write_text(self.suite(6))
            from contextlib import redirect_stdout
            with redirect_stdout(out):
                self.assertEqual(ots.main(["--check-results", tmp]), 0)
            self.assertIn("ran and passed", out.getvalue())

    def test_main_ends_with_2_and_runs_nothing_when_octoprint_cannot_be_set_up(self):
        with tempfile.TemporaryDirectory() as tmp:
            marker = Path(tmp) / "ran"
            err = io.StringIO()
            with redirect_stderr(err):
                # `false` stands in for a Python without OctoPrint: every step it is asked for fails.
                code = ots.main(["--python", "false", "--", sys.executable, "-c", f"open({str(marker)!r}, 'w')"])
            self.assertEqual(code, 2)
            self.assertFalse(marker.exists())
            self.assertIn("Could not add the OctoPrint user", err.getvalue())


if __name__ == "__main__":
    unittest.main()
