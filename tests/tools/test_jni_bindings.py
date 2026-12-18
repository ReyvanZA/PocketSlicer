"""Checks the app's JNI declarations match the native library's entry points.

A mismatch only shows on the phone, as an UnsatisfiedLinkError when the method
is first called; this catches it on every pull request without a phone.
"""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
KOTLIN = ROOT / "android/app/src/main/java/io/github/reyvanza/pocketslicer/engine/NativeEngine.kt"
CPP = ROOT / "engine/jni/pocketslicer_jni.cpp"
EXPORTS = ROOT / "engine/jni/exports.map"
PREFIX = "Java_io_github_reyvanza_pocketslicer_engine_NativeEngine_"

KOTLIN_TO_JNI = {"String": "jstring", "Long": "jlong", "Int": "jint", "Boolean": "jboolean", "Double": "jdouble", "Unit": "void"}


def kotlin_natives(source):
    """name -> (return type, [parameter types]) in JNI terms."""
    out = {}
    for m in re.finditer(r"@JvmStatic\s+external\s+fun\s+(\w+)\(([^)]*)\)\s*(?::\s*(\w+))?", source):
        name, params, ret = m.group(1), m.group(2), m.group(3) or "Unit"
        types = [KOTLIN_TO_JNI[p.split(":")[1].strip()] for p in params.split(",") if p.strip()]
        out[name] = (KOTLIN_TO_JNI[ret], types)
    return out


def cpp_natives(source):
    out = {}
    pattern = r"JNIEXPORT\s+(\w+)\s+JNICALL\s+" + PREFIX + r"(\w+)\(([^)]*)\)"
    for m in re.finditer(pattern, source):
        ret, name, params = m.group(1), m.group(2), m.group(3)
        types = [p.split()[0] for p in params.split(",")]
        if types[:2] != ["JNIEnv", "jclass"]:
            raise AssertionError(f"{name}: a static native method takes (JNIEnv *, jclass, ...), got {types}")
        out[name] = (ret, types[2:])
    return out


class JniBindingTests(unittest.TestCase):
    def test_every_native_method_has_a_matching_entry_point(self):
        kotlin = kotlin_natives(KOTLIN.read_text(encoding="utf-8"))
        cpp = cpp_natives(CPP.read_text(encoding="utf-8"))
        self.assertGreaterEqual(len(kotlin), 10)
        self.assertEqual(sorted(kotlin), sorted(cpp))
        for name, signature in kotlin.items():
            self.assertEqual(signature, cpp[name], name)

    def test_entry_points_are_exported(self):
        # The version script keeps every symbol with this prefix.
        self.assertIn("Java_io_github_reyvanza_pocketslicer_*;", EXPORTS.read_text(encoding="utf-8"))

    def test_parsers_see_a_mismatch(self):
        kotlin = kotlin_natives("@JvmStatic external fun nativeX(handle: Long, path: String): String")
        cpp = cpp_natives(f"JNIEXPORT jstring JNICALL {PREFIX}nativeX(JNIEnv *env, jclass, jlong handle)")
        self.assertEqual(kotlin["nativeX"], ("jstring", ["jlong", "jstring"]))
        self.assertNotEqual(kotlin["nativeX"], cpp["nativeX"])


if __name__ == "__main__":
    unittest.main()
