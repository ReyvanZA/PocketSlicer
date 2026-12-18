"""Checks engine/android/toolchain.cmake puts the parity flags on every compile.

The NDK's legacy toolchain file ignores CMAKE_<LANG>_FLAGS_INIT, which once let
-ffp-contract=off silently drop out of the Android build. These tests configure
a tiny project with both NDK toolchain paths and read the real compile lines.
They need an NDK (ANDROID_NDK_HOME), CMake and Ninja; without them they skip.
"""
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TOOLCHAIN = ROOT / "engine" / "android" / "toolchain.cmake"
NDK = os.environ.get("ANDROID_NDK_HOME", "")

PARITY_C = ["-ffp-contract=off"]
PARITY_CXX = ["-ffp-contract=off", "-DEIGEN_DONT_VECTORIZE"]
# Flags only the NDK adds: if these vanish, the toolchain hid the NDK's own flags.
NDK_FLAGS = ["-DANDROID", "-fstack-protector-strong"]

PROJECT = """cmake_minimum_required(VERSION 3.20)
project(parity C CXX)
add_library(parity STATIC a.c b.cpp)
"""


def have_tools():
    return (NDK and Path(NDK, "build", "cmake", "android.toolchain.cmake").exists()
            and shutil.which("cmake") and shutil.which("ninja"))


@unittest.skipUnless(have_tools(), "needs ANDROID_NDK_HOME, cmake and ninja")
class ToolchainFlagsTest(unittest.TestCase):
    def compile_lines(self, legacy, extra=()):
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp, "src")
            src.mkdir()
            (src / "CMakeLists.txt").write_text(PROJECT)
            (src / "a.c").write_text("int a(void) { return 0; }\n")
            (src / "b.cpp").write_text("int b() { return 0; }\n")
            build = Path(tmp, "build")
            subprocess.run(["cmake", "-S", str(src), "-B", str(build), "-G", "Ninja",
                            f"-DCMAKE_TOOLCHAIN_FILE={TOOLCHAIN}", f"-DANDROID_NDK={NDK}",
                            f"-DANDROID_USE_LEGACY_TOOLCHAIN_FILE={'ON' if legacy else 'OFF'}", *extra],
                           check=True, capture_output=True, text=True)
            out = subprocess.run(["ninja", "-C", str(build), "-t", "commands"],
                                 check=True, capture_output=True, text=True).stdout
        lines = [l for l in out.splitlines() if " -c " in l]
        c_line = next(l for l in lines if l.rstrip().endswith("a.c"))
        cxx_line = next(l for l in lines if l.rstrip().endswith("b.cpp"))
        return c_line.split(), cxx_line.split()

    def check(self, legacy):
        c_args, cxx_args = self.compile_lines(legacy)
        for flag in PARITY_C + NDK_FLAGS:
            self.assertIn(flag, c_args)
        for flag in PARITY_CXX + NDK_FLAGS:
            self.assertIn(flag, cxx_args)
        # Eigen is C++ only; the C files need not see it.
        self.assertNotIn("-DEIGEN_DONT_VECTORIZE", c_args)

    def test_legacy_ndk_toolchain(self):
        self.check(legacy=True)

    def test_cmake_builtin_android_support(self):
        self.check(legacy=False)

    def test_cxx_flags_from_the_command_line(self):
        # The user's C++ flags replace the NDK's C++ ones (CMake's rule), but
        # must leave the C flags alone and keep the parity flags on both.
        c_args, cxx_args = self.compile_lines(legacy=False, extra=["-DCMAKE_CXX_FLAGS=-g"])
        for flag in PARITY_C + NDK_FLAGS:
            self.assertIn(flag, c_args)
        for flag in PARITY_CXX + ["-g"]:
            self.assertIn(flag, cxx_args)


if __name__ == "__main__":
    unittest.main()
