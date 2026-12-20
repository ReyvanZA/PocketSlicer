"""Checks a release APK can never be signed with the public debug key.

The debug keystore and its password are in the repository, so anyone could build an APK that
installs as an update of a release. The Gradle file must not fall back to it, and CI must build
the release APK only when the private key is present (a version tag).
"""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
GRADLE = (ROOT / "android/app/build.gradle.kts").read_text()
CI = (ROOT / ".github/workflows/ci.yml").read_text()


def release_block(text):
    start = text.index("buildTypes {")
    return text[start:text.index("buildFeatures", start)]


class ReleaseSigningPolicyTests(unittest.TestCase):
    def test_release_build_type_does_not_use_the_debug_key(self):
        block = release_block(GRADLE)
        self.assertNotIn('getByName("debug")', block)
        self.assertNotIn('"debug"', block)
        self.assertIn('signingConfigs.getByName("release")', block)

    def test_packaging_a_release_fails_without_the_key(self):
        self.assertRegex(GRADLE, r'it\.name == "packageRelease"')
        self.assertRegex(GRADLE, r"check\(hasReleaseKey\)")

    def test_ci_assembles_release_only_in_the_tag_step_that_has_the_key(self):
        steps = re.split(r"\n      - name: ", CI)
        holders = [step for step in steps if "secrets.RELEASE_" in step]
        self.assertEqual(1, len(holders))
        self.assertIn("if: startsWith(github.ref, 'refs/tags/v')", holders[0])
        self.assertIn(":app:assembleRelease", holders[0])
        for step in steps:
            if step is not holders[0]:
                self.assertNotIn(":app:assembleRelease", step)


if __name__ == "__main__":
    unittest.main()
