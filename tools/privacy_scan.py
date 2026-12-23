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
import io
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
        rb"[\"']?[ \t]*[:=][ \t]*[\"'](?![\$\{<(%@])[^\s\"',;]{12,}[\"']")),
    ("e-mail address", re.compile(rb"\b[A-Za-z0-9._%+-]{3,}@[A-Za-z0-9-]{3,}(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}\b")),
    ("home-directory path", re.compile(rb"(?:(?<![A-Za-z0-9._-])/home/|(?<![A-Za-z0-9._-])/Users/|[A-Za-z]:\\Users\\)([A-Za-z0-9._-]{2,})")),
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
    # octopi.local is the name every OctoPi image has out of the box; the printer setup shows it as an example.
    "local hostname": re.compile(rb"(?i)^(?:ender3|printer|mainsail|klipper|raspberrypi|mypi|example|octopi)\.local$"),
}
# Whole files that are public on purpose.
ALLOWED_PATHS = {"android/app/debug.keystore"}
# This script's own tests are full of fake secrets, paths and addresses.
SELF_TEST = "tests/tools/test_privacy_scan.py"
# Old blobs that were reviewed by hand: a .pyc committed in the first commit (ad03952) whose only
# private-looking content is the sandbox user name "claude" in its build path.
ALLOWED_BLOBS = {"f1fafbcd48"}
# Config files hold values without quotes: storePassword=abc, API_KEY: abc.
UNQUOTED_SECRET = re.compile(
    rb"(?im)^[ \t]*(?:export[ \t]+)?[\w.-]*(?:password|passwd|secret|api[_-]?key|token)\w*[ \t]*[:=][ \t]*"
    rb"(?![\$\{<(%@\"'#\r\n])[^\s,;]{8,}[ \t]*$")
CONFIG_FILE = re.compile(r"(?i)(?:\.(?:properties|env|ya?ml|ini|cfg|conf|toml|sh)|(?:^|/)\.env[\w.]*)$")
# Tests and test sources use made-up addresses and keys on purpose (they test the log redaction).
# The corpus holds real projects and G-code, so every rule applies there.
TEST_SOURCE = re.compile(r"(?:^|/)(?:src/(?:test|androidTest)|tests(?!/corpus/))/")
TEST_OK_RULES = {"secret assignment", "private key", "e-mail address", "private network address", "local hostname", "credentials in a URL"}
KEYSTORE_NAMES = re.compile(r"(?i)\.(?:jks|p12|pfx|pem|keystore|key|ppk)$|(?:^|/)(?:\.env|id_rsa|id_ed25519|google-services\.json|local\.properties)$")


def extra_terms():
    raw = os.environ.get("PRIVACY_TERMS", "")
    terms = [t.strip() for t in raw.split(",") if len(t.strip()) >= 3]
    return [(re.compile(re.escape(t.encode()), re.I)) for t in terms]


def scan_bytes(name, data, terms=None):
    """Findings for one file: a list of (rule, shown) with the value cut short."""
    found = []
    for i, rx in enumerate(terms or []):
        if rx.search(name.encode()):
            found.append(("PRIVACY_TERMS term in a file name", f"term #{i + 1}"))
    if data[:4] == b"PK\x03\x04":
        found += scan_archive(name, data, terms)
    if b"\0" in data[:4096] or data[:2] in (b"\xff\xfe", b"\xfe\xff"):
        # UTF-16 text (compiled Android resources) has a zero byte between letters.
        wide = data.decode("utf-16le", "ignore").encode("utf-8", "ignore")
        if wide:
            found += scan_text(name, wide, terms)
    found += scan_text(name, data, terms)
    seen, out = set(), []
    for f in found:
        if f not in seen:
            seen.add(f)
            out.append(f)
    return out


def scan_archive(name, data, terms, depth=0):
    """A zip inside a file (a 3MF, a jar): its members are compressed, so look inside."""
    found = []
    if depth > 3:
        return found
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            for info in z.infolist():
                if info.is_dir() or info.file_size > 200_000_000:
                    continue
                inner = z.read(info)
                member = f"{name}!{info.filename}"
                found += scan_text(member, inner, terms)
                if inner[:4] == b"PK\x03\x04":
                    found += scan_archive(member, inner, terms, depth + 1)
    except (zipfile.BadZipFile, NotImplementedError, RuntimeError, OSError):
        pass  # a damaged archive (the corpus has one on purpose) has nothing to read
    return found


def scan_text(name, data, terms=None):
    found = []
    if name == SELF_TEST:
        return found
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
    if CONFIG_FILE.search(name.split("!")[-1]) and not TEST_SOURCE.search(name):
        for m in UNQUOTED_SECRET.finditer(data):
            found.append(("secret assignment", redact(m.group(0).strip(), "secret assignment")))
    for i, rx in enumerate(terms or []):
        if rx.search(data):
            found.append(("PRIVACY_TERMS term", f"term #{i + 1}"))
    return found


def redact(value, rule):
    """CI logs of a public repo are public: show only the first character and the length.
    Re-run the scan on your own machine, or look at the file, to see the value."""
    text = value.decode("utf-8", "replace")
    return f"{text[:1]}… ({len(text)} chars)"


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
            paths.setdefault(sha, []).append(name)
    batch = subprocess.Popen(["git", "cat-file", "--batch"], cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    for sha, names in paths.items():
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
        for name in names:  # a blob can have had several names; path exemptions apply per name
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
