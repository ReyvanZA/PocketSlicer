"""Unit tests for tools/release_info.py."""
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

    def test_the_repository_version_is_a_beta(self):
        # The owner's rule: the app stays a beta until they call it ready.
        text = (ROOT / "android" / "app" / "build.gradle.kts").read_text(encoding="utf-8")
        version = ri.version_name(text)
        self.assertIn("-beta", version)
        self.assertFalse(version.startswith("1.0.0"), version)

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


if __name__ == "__main__":
    unittest.main()
