import contextlib
import importlib.util
import io
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
_spec = importlib.util.spec_from_file_location("release_info", ROOT / "tools" / "release_info.py")
ri = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(ri)

def gradle(version):
    return f'android {{\n    defaultConfig {{\n        versionCode = 3\n        versionName = "{version}"\n    }}\n}}\n'

class ReleaseInfoTest(unittest.TestCase):
    def test_beta_tag_is_a_prerelease(self):
        self.assertEqual(ri.release_info("v0.9.0-beta.1", gradle("0.9.0-beta.1")), ("0.9.0-beta.1", True))

    def test_tag_must_match_version(self):
        with self.assertRaisesRegex(ri.ReleaseError, "does not match"):
            ri.release_info("v0.9.0-beta.2", gradle("0.9.0-beta.1"))
        with self.assertRaisesRegex(ri.ReleaseError, "does not match"):
            ri.release_info("0.9.0-beta.1", gradle("0.9.0-beta.1"))

    def test_final_version_is_refused_while_in_beta(self):
        with self.assertRaisesRegex(ri.ReleaseError, "still in beta"):
            ri.release_info("v1.0.0", gradle("1.0.0"))
        self.assertEqual(ri.release_info("v1.0.0", gradle("1.0.0"), allow_final=True), ("1.0.0", False))

    def test_version_must_look_like_a_version(self):
        with self.assertRaisesRegex(ri.ReleaseError, "not a version"):
            ri.release_info("vbeta", gradle("beta"))

    def test_needs_exactly_one_version_name(self):
        with self.assertRaisesRegex(ri.ReleaseError, "found 0"):
            ri.version_name("android {}")
        with self.assertRaisesRegex(ri.ReleaseError, "found 2"):
            ri.version_name(gradle("0.9.0-beta.1") + gradle("0.9.0-beta.2"))

    def test_the_repository_version_is_accepted_for_its_tag(self):
        text = (ROOT / "android" / "app" / "build.gradle.kts").read_text(encoding="utf-8")
        version = ri.version_name(text)
        self.assertEqual(ri.release_info("v" + version, text, allow_final=True)[0], version)

    def test_final_release_is_not_a_prerelease(self):
        self.assertEqual(ri.release_info("v1.0.0", gradle("1.0.0"), allow_final=True), ("1.0.0", False))

    def test_main_prints_outputs(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "build.gradle.kts"
            path.write_text(gradle("0.9.0-beta.1"), encoding="utf-8")
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                self.assertEqual(ri.main(["v0.9.0-beta.1", "--gradle", str(path)]), 0)
            self.assertEqual(out.getvalue().splitlines(),
                             ["version=0.9.0-beta.1", "prerelease=true", "apk_name=PocketSlicer-0.9.0-beta.1.apk"])
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                self.assertEqual(ri.main(["v1.0.0", "--gradle", str(path)]), 1)
            self.assertIn("does not match", err.getvalue())
            with contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(ri.main(["v0.9.0-beta.1", "--gradle", str(Path(tmp) / "missing")]), 1)

DEBUG = "AB" * 32
OTHER = "cd" * 32
KEYTOOL = ("Alias name: androiddebugkey\nCertificate fingerprints:\n"
           "\t SHA1: " + ":".join(["11"] * 20) + "\n"
           "\t SHA256: " + ":".join([DEBUG[i:i + 2] for i in range(0, 64, 2)]) + "\n")

def apksigner(digest):
    return ("Signer #1 certificate DN: CN=Android Debug\n"
            f"Signer #1 certificate SHA-256 digest: {digest}\n"
            f"Signer #1 certificate SHA-1 digest: {'22' * 20}\n")

class SignerTest(unittest.TestCase):
    def test_reads_both_formats(self):
        self.assertEqual(ri.sha256_digests(KEYTOOL), {DEBUG.lower()})
        self.assertEqual(ri.sha256_digests(apksigner(OTHER)), {OTHER})

    def test_debug_signed_apk_is_refused(self):
        with self.assertRaisesRegex(ri.ReleaseError, "public debug key"):
            ri.check_signer(apksigner(DEBUG.lower()), KEYTOOL, OTHER)

    def test_release_signed_apk_passes(self):
        ri.check_signer(apksigner(OTHER), KEYTOOL, ":".join(OTHER.upper()[i:i + 2] for i in range(0, 64, 2)))

    def test_other_key_is_refused(self):
        with self.assertRaisesRegex(ri.ReleaseError, "release key alone"):
            ri.check_signer(apksigner("ef" * 32), KEYTOOL, OTHER)
        with self.assertRaisesRegex(ri.ReleaseError, "release key alone"):
            ri.check_signer(apksigner(OTHER) + "Signer #2 certificate SHA-256 digest: " + "ef" * 32 + "\n",
                            KEYTOOL, OTHER)
        with self.assertRaisesRegex(ri.ReleaseError, "not a SHA-256"):
            ri.check_signer(apksigner(OTHER), KEYTOOL, "71:B3")

    def test_missing_digests_are_refused(self):
        with self.assertRaisesRegex(ri.ReleaseError, "APK's signer"):
            ri.check_signer("DOES NOT VERIFY", KEYTOOL, OTHER)
        with self.assertRaisesRegex(ri.ReleaseError, "debug keystore"):
            ri.check_signer(apksigner(OTHER), "keytool error", OTHER)

    def test_main_checks_the_signer(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            (tmp / "build.gradle.kts").write_text(gradle("0.9.0-beta.1"), encoding="utf-8")
            (tmp / "debug.txt").write_text(KEYTOOL, encoding="utf-8")
            (tmp / "good.txt").write_text(apksigner(OTHER), encoding="utf-8")
            (tmp / "bad.txt").write_text(apksigner(DEBUG), encoding="utf-8")
            base = ["v0.9.0-beta.1", "--gradle", str(tmp / "build.gradle.kts"), "--debug-certs", str(tmp / "debug.txt"),
                    "--release-sha256", OTHER]
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(ri.main(base + ["--apk-certs", str(tmp / "good.txt")]), 0)
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                self.assertEqual(ri.main(base + ["--apk-certs", str(tmp / "bad.txt")]), 1)
            self.assertIn("public debug key", err.getvalue())
            with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                ri.main(base)
            with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                ri.main(["v0.9.0-beta.1", "--gradle", str(tmp / "build.gradle.kts"),
                         "--apk-certs", str(tmp / "good.txt"), "--debug-certs", str(tmp / "debug.txt")])

if __name__ == "__main__":
    unittest.main()
