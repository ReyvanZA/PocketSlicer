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
        self.assertRegex(GRADLE, r"check\(releaseStore != null\)")

    def test_ci_assembles_release_only_with_the_key(self):
        runs = re.findall(r"\./gradlew[^\n]*", CI)
        for line in runs:
            self.assertNotIn(":app:assembleRelease", line)
        self.assertRegex(CI, r'if \[ -n "\$RELEASE_KEYSTORE_BASE64" \]; then tasks="\$tasks :app:assembleRelease"')


if __name__ == "__main__":
    unittest.main()
