#!/usr/bin/env python3
"""Looks for secrets and private data in the repository, its whole history or an APK.

    python3 tools/privacy_scan.py --history          # every blob on every branch and tag
    python3 tools/privacy_scan.py --tree             # the files in the working tree
    python3 tools/privacy_scan.py --zip app.apk      # every entry of an APK/zip

The repository is public, so anything committed or released is public for good.
It reports private keys, tokens, key/password assignments, keystore files, e-mail
addresses, home-directory paths, private network addresses and any extra terms
named in the PRIVACY_TERMS environment variable (comma-separated, e.g. the
hostnames of your own machines; kept in a repository secret, never in the repo).

Exits 1 when it finds something, 0 when it is clean. Example values that the docs
and tests use on purpose are listed in ALLOWED below. Findings never print the
matched secret in full, so the CI log does not repeat it.
"""
import argparse
import os
import re
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

# (name, pattern). Matched against bytes, so binaries and native libraries are covered.
RULES = [
    ("private key", re.compile(rb"-----BEGIN (?:[A-Z]+ )*PRIVATE KEY-----")),
    ("GitHub token", re.compile(rb"\b(?:gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{40,})")),
    ("AWS access key", re.compile(rb"\b(?:AKIA|ASIA)[0-9A-Z]{16}\b")),
    ("Google API key", re.compile(rb"\bAIza[0-9A-Za-z_-]{35}\b")),
    ("Slack token", re.compile(rb"\bxox[abprs]-[0-9A-Za-z-]{10,}")),
    ("credentials in a URL", re.compile(rb"\b[a-z][a-z0-9+.-]*://[^/\s:@\"']{1,40}:[^/\s:@\"']{3,}@[\w.-]+")),
    ("secret assignment", re.compile(
        rb"(?i)(?:password|passwd|secret|api[_-]?key|auth[_-]?token|access[_-]?token|private[_-]?key)\w*"
        rb"[\"']?\s*[:=]\s*[\"'](?!\$)[A-Za-z0-9+/=_.!@#$%^&*-]{12,}[\"']")),
    ("e-mail address", re.compile(rb"\b[A-Za-z0-9._%+-]{3,}@[A-Za-z0-9-]{3,}(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}\b")),
    ("home-directory path", re.compile(rb"(?:/home/|/Users/|[A-Za-z]:\\Users\\)([A-Za-z0-9._-]{2,})")),
    ("private network address", re.compile(
        rb"(?<![\d.])(?:192\.168\.\d{1,3}\.\d{1,3}|10\.\d{1,3}\.\d{1,3}\.\d{1,3}|172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3})(?![\d.])")),
    ("local hostname", re.compile(rb"(?i)\b[a-z0-9-]+\.local\b")),
]

# Values that are fine: placeholders in the docs, tests and screenshots, the public
# debug key's passwords, GitHub's no-reply addresses and CI's build directory.
ALLOWED = {
    "e-mail address": re.compile(
        rb"(?i)(?:@users\.noreply\.github\.com|^noreply@(?:anthropic|github)\.com|@example\.(?:com|org|net)|"
        rb"^[^@]*@(?:\w+\.)*(?:qhull|androidx?|kotlin|jetbrains|google|apache|eclipse|w3|xmlsoap)\.[a-z]+$|"
        rb"^(?:git@github\.com|support@|info@|contact@))"),
    "credentials in a URL": re.compile(rb"://username:password@"),
    "home-directory path": re.compile(rb"^(?:runner|user|you|name|username|me|\.\.\.|<[a-z]+>|\$\{?\w+\}?)$"),
    "private network address": re.compile(rb"^(?:192\.168\.1\.(?:50|60)|192\.168\.77\.5|10\.0\.2\.2|10\.0\.0\.\d+|192\.168\.0\.1)$"),
    "local hostname": re.compile(rb"(?i)^(?:ender3|printer|mainsail|klipper|raspberrypi|mypi|example)\.local$"),
}
# Whole files that are public on purpose.
ALLOWED_PATHS = {"android/app/debug.keystore"}
# Old blobs that were reviewed by hand: a .pyc committed in the first commit (ad03952) whose only
# private-looking content is the sandbox user name "claude" in its build path.
ALLOWED_BLOBS = {"f1fafbcd48"}
# Test sources use made-up printer addresses on purpose (they test the log redaction).
TEST_SOURCE = re.compile(r"(?:^|/)src/(?:test|androidTest)/")
TEST_OK_RULES = {"e-mail address", "private network address", "local hostname", "credentials in a URL"}
KEYSTORE_NAMES = re.compile(r"(?i)\.(?:jks|p12|pfx|pem|keystore|key|ppk)$|(?:^|/)(?:\.env|id_rsa|id_ed25519|google-services\.json|local\.properties)$")


def extra_terms():
    raw = os.environ.get("PRIVACY_TERMS", "")
    terms = [t.strip() for t in raw.split(",") if len(t.strip()) >= 3]
    return [(re.compile(re.escape(t.encode()), re.I)) for t in terms]


def scan_bytes(name, data, terms=None):
    """Findings for one file: a list of (rule, shown) with the value cut short."""
    found = []
    if KEYSTORE_NAMES.search(name) and name not in ALLOWED_PATHS:
        found.append(("keystore or key file", name))
    for rule, rx in RULES:
        for m in rx.finditer(data):
            value = m.group(1) if rule == "home-directory path" else m.group(0)
            if rule in TEST_OK_RULES and TEST_SOURCE.search(name):
                continue
            ok = ALLOWED.get(rule)
            if ok and ok.search(value):
                continue
            found.append((rule, redact(value, rule)))
    for i, rx in enumerate(terms or []):
        if rx.search(data):
            found.append(("PRIVACY_TERMS term", f"term #{i + 1}"))
    seen, out = set(), []
    for f in found:
        if f not in seen:
            seen.add(f)
            out.append(f)
    return out


SHOWN_IN_FULL = {"e-mail address", "home-directory path", "private network address", "local hostname"}


def redact(value, rule):
    """Secrets are cut short so the CI log does not repeat them; addresses are shown to be fixed."""
    text = value.decode("utf-8", "replace")
    if rule in SHOWN_IN_FULL:
        return text
    return text[:3] + "…" + f"({len(text)} chars)" if len(text) > 6 else "…"


def scan_tree(terms):
    out = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, capture_output=True, check=True).stdout
    for rel in out.decode().split("\0"):
        p = ROOT / rel
        if rel and p.is_file():
            for f in scan_bytes(rel, p.read_bytes(), terms):
                yield (rel, *f)


def scan_zip(path, terms):
    with zipfile.ZipFile(path) as z:
        for info in z.infolist():
            if not info.is_dir():
                for f in scan_bytes(info.filename, z.read(info), terms):
                    yield (info.filename, *f)


def scan_history(terms):
    """Every distinct blob reachable from any ref, reported with one path it had."""
    objs = subprocess.run(["git", "rev-list", "--objects", "--all"], cwd=ROOT,
                          capture_output=True, text=True, check=True).stdout
    paths = {}
    for line in objs.splitlines():
        sha, _, name = line.partition(" ")
        if name:
            paths.setdefault(sha, name)
    batch = subprocess.Popen(["git", "cat-file", "--batch"], cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    for sha, name in paths.items():
        batch.stdin.write(sha.encode() + b"\n")
        batch.stdin.flush()
        header = batch.stdout.readline().split()
        if len(header) < 3:
            continue
        kind, size = header[1], int(header[2])
        data = batch.stdout.read(size)
        batch.stdout.read(1)
        if kind != b"blob":
            continue
        if sha[:10] in ALLOWED_BLOBS:
            continue
        for f in scan_bytes(name, data, terms):
            yield (f"{name} @blob {sha[:10]}", *f)
    batch.stdin.close()
    batch.wait()
    # Commit messages and tag messages too.
    msgs = subprocess.run(["git", "log", "--all", "--format=%an <%ae>%n%cn <%ce>%n%B"], cwd=ROOT,
                          capture_output=True, check=True).stdout
    for f in scan_bytes("(commit messages and authors)", msgs, terms):
        yield ("(commit messages and authors)", *f)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--history", action="store_true", help="every blob on every branch and tag")
    ap.add_argument("--tree", action="store_true", help="tracked files in the working tree")
    ap.add_argument("--zip", action="append", default=[], metavar="APK", help="an APK or zip (repeatable)")
    args = ap.parse_args(argv)
    if not (args.history or args.tree or args.zip):
        ap.error("choose --history, --tree or --zip")
    terms = extra_terms()
    findings = []
    if args.tree:
        findings += list(scan_tree(terms))
    if args.history:
        findings += list(scan_history(terms))
    for z in args.zip:
        findings += [(f"{z}:{n}", r, v) for n, r, v in scan_zip(z, terms)]
    for where, rule, value in sorted(set(findings)):
        print(f"{where}: {rule}: {value}")
    if findings:
        print(f"\n{len(set(findings))} possible private value(s). Remove them, or if one is a harmless example "
              f"add it to ALLOWED in tools/privacy_scan.py with a reason.", file=sys.stderr)
        return 1
    print("privacy scan: clean")
    return 0


if __name__ == "__main__":
    sys.exit(main())
