import os
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock

from tools import privacy_scan as ps


def rules(name, data, terms=None):
    return {r for r, _ in ps.scan_bytes(name, data, terms)}


class ScanBytesTest(unittest.TestCase):
    def test_finds_private_key_and_tokens(self):
        self.assertIn("private key", rules("a.txt", b"-----BEGIN RSA PRIVATE KEY-----\nabc"))
        self.assertIn("GitHub token", rules("a.txt", b"x ghp_" + b"a" * 36))
        self.assertIn("AWS access key", rules("a.txt", b"AKIA" + b"A" * 16))

    def test_finds_secret_assignment_but_not_variable_reads(self):
        self.assertIn("secret assignment", rules("a.kt", b'val storePassword = "hunter2hunter2xx"'))
        self.assertEqual(set(), rules("a.kt", b'storePassword = providers.gradleProperty("x").get()'))
        self.assertEqual(set(), rules("a.kt", b'storePassword = "android"'))

    def test_finds_home_paths_but_not_ci_or_placeholders(self):
        self.assertIn("home-directory path", rules("a.md", b"see /home/alice/src"))
        self.assertIn("home-directory path", rules("a.md", b"C:\\Users\\Alice\\Downloads"))
        self.assertEqual(set(), rules("a.md", b"/home/runner/work/x"))
        self.assertEqual(set(), rules("a.md", b"/home/user/pocketslicer"))

    def test_finds_emails_but_not_noreply(self):
        self.assertIn("e-mail address", rules("a.md", b"mail bob.smith@gmail.com"))
        self.assertEqual(set(), rules("a.md", b"1+rey@users.noreply.github.com"))
        self.assertEqual(set(), rules("a.md", b"noreply@anthropic.com"))
        self.assertEqual(set(), rules("a.dex", b"p@8.Cer"))

    def test_finds_private_addresses_but_not_documented_examples(self):
        self.assertIn("private network address", rules("a.md", b"printer at 192.168.4.22"))
        self.assertIn("private network address", rules("a.md", b"10.20.30.40"))
        self.assertEqual(set(), rules("a.md", b"192.168.1.50 or ender3.local"))
        self.assertEqual(set(), rules("strings.xml", b"e.g. 192.168.1.50 or octopi.local"))
        self.assertEqual({"local hostname"}, rules("strings.xml", b"e.g. myoctopi.local"))
        self.assertIn("local hostname", rules("a.md", b"http://bobs-printer.local"))

    def test_test_sources_may_use_made_up_addresses(self):
        data = b"192.168.9.9 my-printer.lan.local a.b@corp.example.io"
        self.assertEqual(set(), rules("android/app/src/test/java/X.kt", data))
        self.assertTrue(rules("android/app/src/main/java/X.kt", data))

    def test_the_corpus_is_scanned_with_every_rule(self):
        data = b'; host = 192.168.7.23\n; apikey = "abcdef1234567890"\n; mail = joanna@somewhere.org\n'
        self.assertEqual(rules("orca/a.gcode", data), rules("tests/corpus/orca/a.gcode", data))
        self.assertIn("private network address", rules("tests/corpus/orca/a.gcode", data))
        self.assertIn("secret assignment", rules("tests/corpus/orca/a.gcode", data))
        self.assertIn("e-mail address", rules("tests/corpus/orca/a.gcode", data))

    def test_keystores_flagged_except_the_public_debug_key(self):
        self.assertIn("keystore or key file", rules("release.jks", b"x"))
        self.assertIn("keystore or key file", rules("local.properties", b"x"))
        self.assertEqual(set(), rules("android/app/debug.keystore", b"x"))

    def test_extra_terms_from_environment_are_case_insensitive(self):
        with mock.patch.dict(os.environ, {"PRIVACY_TERMS": "MyHost, ab"}):
            terms = ps.extra_terms()
        self.assertEqual(1, len(terms))  # "ab" is too short to be a useful term
        self.assertIn("PRIVACY_TERMS term", rules("a.md", b"ran on myhost", terms))

    def test_findings_do_not_repeat_long_secrets(self):
        shown = [v for _, v in ps.scan_bytes("a.txt", b"x ghp_" + b"s" * 36)]
        self.assertTrue(all("sssss" not in v for v in shown))


class ZipAndGitTest(unittest.TestCase):
    def test_scans_zip_entries(self):
        with tempfile.TemporaryDirectory() as d:
            apk = Path(d) / "a.apk"
            with zipfile.ZipFile(apk, "w") as z:
                z.writestr("assets/ok.txt", "fine")
                z.writestr("classes.dex", b"\0\0 /home/alice/build \0")
            found = list(ps.scan_zip(apk, []))
        self.assertEqual([("classes.dex", "home-directory path", "a… (5 chars)")], found)

    def test_history_finds_a_value_that_was_later_deleted(self):
        with tempfile.TemporaryDirectory() as d:
            def git(*a):
                subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@users.noreply.github.com", *a],
                               cwd=d, check=True, capture_output=True)
            git("init", "-q")
            Path(d, "n.txt").write_text("printer 192.168.7.7\n")
            git("add", "."); git("commit", "-qm", "add")
            Path(d, "n.txt").write_text("clean\n")
            git("commit", "-qam", "remove")
            with mock.patch.object(ps, "ROOT", Path(d)):
                found = list(ps.scan_history([]))
        self.assertEqual(["private network address"], [r for _, r, _ in found])

    def test_cli_exit_codes(self):
        with tempfile.TemporaryDirectory() as d:
            bad, good = Path(d) / "bad.zip", Path(d) / "good.zip"
            with zipfile.ZipFile(bad, "w") as z:
                z.writestr("a", "-----BEGIN PRIVATE KEY-----")
            with zipfile.ZipFile(good, "w") as z:
                z.writestr("a", "hello")
            self.assertEqual(1, ps.main(["--zip", str(bad)]))
            self.assertEqual(0, ps.main(["--zip", str(good)]))


if __name__ == "__main__":
    unittest.main()


class ReviewFixesTest(unittest.TestCase):
    def test_looks_inside_zip_members_and_nested_zips(self):
        import io
        inner = io.BytesIO()
        with zipfile.ZipFile(inner, "w", zipfile.ZIP_DEFLATED) as z:
            z.writestr("Metadata/a.config", "path /home/alice/models designer bob.smith@gmail.com")
        outer = io.BytesIO()
        with zipfile.ZipFile(outer, "w", zipfile.ZIP_DEFLATED) as z:
            z.writestr("x.3mf", inner.getvalue())
        got = rules("model.3mf", outer.getvalue())
        self.assertEqual({"home-directory path", "e-mail address"}, got)

    def test_damaged_archive_is_not_an_error(self):
        self.assertEqual(set(), rules("bad.3mf", b"PK\x03\x04garbage"))

    def test_unquoted_assignments(self):
        self.assertIn("secret assignment", rules("a.properties", b"storePassword=Sup3rSecretPass"))
        self.assertIn("secret assignment", rules("a.yml", b"API_KEY: abcdef123456"))
        self.assertEqual(set(), rules("a.yml", b"RELEASE_STORE_PASSWORD: ${{ secrets.X }}"))
        self.assertEqual(set(), rules("a.sh", b'-Ppocketslicer.releaseStorePassword="$RELEASE_STORE_PASSWORD"'))

    def test_utf16_strings_are_read(self):
        self.assertIn("e-mail address", rules("resources.arsc", "\0\0mail bob.smith@gmail.com".encode("utf-16le")))

    def test_terms_match_file_names(self):
        with mock.patch.dict(os.environ, {"PRIVACY_TERMS": "bobs-laptop"}):
            terms = ps.extra_terms()
        self.assertIn("PRIVACY_TERMS term in a file name", rules("notes/Bobs-Laptop.txt", b"x", terms))

    def test_url_paths_are_not_home_paths(self):
        self.assertEqual(set(), rules("a.md", b"https://example.org/home/about"))

    def test_log_output_masks_values(self):
        out = ps.scan_bytes("a.md", b"mail bob.smith@gmail.com")
        self.assertEqual([("e-mail address", "b… (19 chars)")], out)

    def test_history_checks_every_name_a_blob_had(self):
        with tempfile.TemporaryDirectory() as d:
            def git(*a):
                subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@users.noreply.github.com", *a],
                               cwd=d, check=True, capture_output=True)
            git("init", "-q")
            for sub in ("src/test", "src/main"):
                Path(d, sub).mkdir(parents=True)
                Path(d, sub, "A.kt").write_text("printer 192.168.7.7\n")
            git("add", "."); git("commit", "-qm", "x")
            with mock.patch.object(ps, "ROOT", Path(d)):
                found = list(ps.scan_history([]))
        self.assertEqual(1, len(found))
        self.assertIn("src/main/A.kt", found[0][0])
