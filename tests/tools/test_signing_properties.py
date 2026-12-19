"""Unit tests for tools/signing_properties.py."""
import contextlib
import importlib.util
import io
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
_spec = importlib.util.spec_from_file_location("signing_properties", ROOT / "tools" / "signing_properties.py")
sp = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(sp)

TRICKY = [" leading space", "back\\slash", "pässwort", "emoji 🔑", "tab\tand\nnewline", "a=b:c#!", "plainPassword123"]

# Reads a .properties file with java.util.Properties and prints each value as hex UTF-8.
JAVA = """
import java.io.*; import java.util.*;
public class ReadProps { public static void main(String[] a) throws Exception {
  Properties p = new Properties(); try (InputStream in = new FileInputStream(a[0])) { p.load(in); }
  for (String k : new TreeSet<>(p.stringPropertyNames())) {
    StringBuilder sb = new StringBuilder(); for (byte b : p.getProperty(k).getBytes("UTF-8")) sb.append(String.format("%02x", b));
    System.out.println(k + " " + sb); } } }
"""


class EscapeTest(unittest.TestCase):
    def test_plain_ascii_unchanged(self):
        self.assertEqual(sp.escape("plainPassword123"), "plainPassword123")

    def test_escapes(self):
        self.assertEqual(sp.escape(" a b"), "\\ a b")
        self.assertEqual(sp.escape("a\\b"), "a\\\\b")
        self.assertEqual(sp.escape("ä"), "\\u00e4")
        self.assertEqual(sp.escape("🔑"), "\\ud83d\\udd11")
        self.assertEqual(sp.escape("a\nb"), "a\\nb")
        for value in TRICKY:
            self.assertTrue(sp.escape(value).isascii())

    @unittest.skipUnless(shutil.which("java"), "needs a JDK to read the file back")
    def test_java_reads_values_back_unchanged(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp = Path(tmp)
            (tmp / "ReadProps.java").write_text(JAVA, encoding="utf-8")
            props = tmp / "gradle.properties"
            props.write_text("org.gradle.caching=true\n", encoding="ascii")
            lines = [f"k{i}={sp.escape(v)}" for i, v in enumerate(TRICKY)]
            with props.open("a", encoding="ascii") as f:
                f.write("\n".join(lines) + "\n")
            out = subprocess.run(["java", str(tmp / "ReadProps.java"), str(props)],
                                 capture_output=True, text=True, check=True).stdout
            read = dict(line.split(" ", 1) for line in out.splitlines())
            for i, value in enumerate(TRICKY):
                self.assertEqual(bytes.fromhex(read[f"k{i}"]).decode("utf-8"), value)


class MainTest(unittest.TestCase):
    def test_appends_the_four_properties(self):
        env = {"RELEASE_STORE_PASSWORD": "pä ss", "RELEASE_KEY_ALIAS": "pocketslicer", "RELEASE_KEY_PASSWORD": "k\\p"}
        with tempfile.TemporaryDirectory() as tmp:
            props = Path(tmp) / "home" / "gradle.properties"
            with mock.patch.dict(os.environ, env):
                self.assertEqual(sp.main([str(props), "/tmp/release.jks"]), 0)
            props_text = props.read_text(encoding="ascii")
            self.assertEqual(props_text.strip().splitlines(), [
                "pocketslicer.releaseStoreFile=/tmp/release.jks",
                "pocketslicer.releaseStorePassword=p\\u00e4 ss",
                "pocketslicer.releaseKeyAlias=pocketslicer",
                "pocketslicer.releaseKeyPassword=k\\\\p",
            ])

    def test_missing_variable_and_usage(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch.dict(os.environ, {}, clear=True):
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                self.assertEqual(sp.main([str(Path(tmp) / "p"), "/k.jks"]), 1)
                self.assertEqual(sp.main([]), 2)
            self.assertIn("RELEASE_STORE_PASSWORD is not set", err.getvalue())
            self.assertFalse((Path(tmp) / "p").exists())


if __name__ == "__main__":
    unittest.main()
