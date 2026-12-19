#!/usr/bin/env python3
"""Checks a release tag against the app's version and says whether it is a pre-release.

CI runs this when a tag starting with "v" is pushed, before it publishes the APK:

    python3 tools/release_info.py v0.9.0-beta.1

The tag must be "v" + versionName from android/app/build.gradle.kts, so the
version the About screen shows matches the release page. Until the owner calls
the app ready, every version must be a pre-release (for example "0.9.0-beta.1"):
a version without a "-suffix" is refused unless --allow-final is passed.

With --apk-certs, --debug-certs and --release-sha256 (the output of `apksigner
verify --print-certs` on the APK, `keytool -list -v` on android/app/debug.keystore
and the release certificate's fingerprint), it also refuses an APK signed with
the committed debug key, which is public so anyone could sign an "update" with
it, and an APK signed with any key other than the release key, to which
installed betas could not update.

Prints `version=...`, `prerelease=true|false` and `apk_name=...` lines, suitable
for $GITHUB_OUTPUT. Exits 1 with a message on any mismatch.
"""
import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
GRADLE = ROOT / "android" / "app" / "build.gradle.kts"

_VERSION_NAME = re.compile(r'^\s*versionName\s*=\s*"([^"]+)"', re.MULTILINE)
# Semantic version with an optional pre-release part: 0.9.0, 0.9.0-beta.1
_SEMVER = re.compile(r"^\d+\.\d+\.\d+(-[0-9A-Za-z.]+)?$")


class ReleaseError(Exception):
    pass


def version_name(gradle_text):
    """The app's versionName from the text of build.gradle.kts."""
    found = _VERSION_NAME.findall(gradle_text)
    if len(found) != 1:
        raise ReleaseError(f"expected one versionName in build.gradle.kts, found {len(found)}")
    return found[0]


def release_info(tag, gradle_text, allow_final=False):
    """Returns (version, prerelease) for a tag, or raises ReleaseError."""
    version = version_name(gradle_text)
    if not _SEMVER.match(version):
        raise ReleaseError(f"versionName {version!r} is not a version like 0.9.0-beta.1")
    if tag != "v" + version:
        raise ReleaseError(f"tag {tag!r} does not match the app's versionName {version!r} "
                           f"(expected tag 'v{version}')")
    prerelease = "-" in version
    if not prerelease and not allow_final:
        raise ReleaseError(f"version {version!r} is a final release; the app is still in beta. "
                           "Use a version such as 0.9.0-beta.1, or pass --allow-final once the "
                           "owner has called it ready")
    return version, prerelease


_HEX = re.compile(r"[0-9A-Fa-f]{2}(?::?[0-9A-Fa-f]{2}){31}")


def sha256_digests(text):
    """SHA-256 certificate digests in apksigner or keytool output, as lower-case hex."""
    found = set()
    for line in text.splitlines():
        if "SHA-256" in line or "SHA256" in line:
            for match in _HEX.findall(line):
                found.add(match.replace(":", "").lower())
    return found


def check_signer(apk_certs, debug_certs, release_sha256):
    """Raises ReleaseError unless the APK is signed with the release key only, not the debug key."""
    apk = sha256_digests(apk_certs)
    debug = sha256_digests(debug_certs)
    if not apk:
        raise ReleaseError("no SHA-256 certificate digest in the APK's signer output")
    if not debug:
        raise ReleaseError("no SHA-256 certificate digest in the debug keystore output")
    if apk & debug:
        raise ReleaseError("the APK is signed with the public debug key; set the release key "
                           "secrets (android/README.md) before publishing")
    expected = release_sha256.replace(":", "").strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", expected):
        raise ReleaseError(f"--release-sha256 {release_sha256!r} is not a SHA-256 fingerprint")
    if apk != {expected}:
        raise ReleaseError("the APK is not signed with the release key alone; installed betas "
                           "could not update to it")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("tag", help="the pushed tag, for example v0.9.0-beta.1")
    parser.add_argument("--gradle", type=Path, default=GRADLE, help="path to build.gradle.kts")
    parser.add_argument("--allow-final", action="store_true",
                        help="allow a version without a pre-release suffix")
    parser.add_argument("--apk-certs", type=Path,
                        help="file with `apksigner verify --print-certs` output for the APK")
    parser.add_argument("--debug-certs", type=Path,
                        help="file with `keytool -list -v` output for the debug keystore")
    parser.add_argument("--release-sha256",
                        help="the release key's certificate SHA-256 fingerprint")
    args = parser.parse_args(argv)
    signer_args = (args.apk_certs, args.debug_certs, args.release_sha256)
    if any(a is not None for a in signer_args) and any(a is None for a in signer_args):
        parser.error("--apk-certs, --debug-certs and --release-sha256 go together")
    try:
        version, prerelease = release_info(args.tag, args.gradle.read_text(encoding="utf-8"),
                                           args.allow_final)
        if args.apk_certs is not None:
            check_signer(args.apk_certs.read_text(encoding="utf-8"),
                         args.debug_certs.read_text(encoding="utf-8"), args.release_sha256)
    except (ReleaseError, OSError) as e:
        print(f"release_info: {e}", file=sys.stderr)
        return 1
    print(f"version={version}")
    print(f"prerelease={'true' if prerelease else 'false'}")
    print(f"apk_name=PocketSlicer-{version}.apk")
    return 0


if __name__ == "__main__":
    sys.exit(main())
