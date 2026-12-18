"""Checks the app's on-phone tests are methods JUnit will run.

JUnit 4 rejects a @Test, @Before or @After method that does not return void.
A Kotlin expression body such as `fun t() = runBlocking { ... }` returns the
block's last value, so the class fails on the phone before any test runs.
That only shows on the S24; this catches it on every pull request.
"""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
# JVM unit tests use `= runTest { }`, whose TestResult JUnit accepts on the JVM.
TEST_DIR = ROOT / "android/app/src/androidTest"
ANNOTATED_EXPRESSION_BODY = re.compile(
    r"@(Test|Before|After|BeforeClass|AfterClass)\b[^\n]*\n?\s*(?://[^\n]*\n\s*)*fun\s+(\w+)\(\)\s*=")


def offenders(source):
    return [m.group(2) for m in ANNOTATED_EXPRESSION_BODY.finditer(source)]


class AndroidTestSourceTests(unittest.TestCase):
    def test_no_test_method_has_an_untyped_expression_body(self):
        found = []
        for f in TEST_DIR.rglob("*.kt"):
            found += [f"{f.relative_to(ROOT)}: {name}" for name in offenders(f.read_text(encoding="utf-8"))]
        self.assertEqual(found, [], "give these `: Unit` or a block body")

    def test_checker_sees_the_mistake(self):
        self.assertEqual(offenders("@Test\n    fun cycles() = runBlocking { 1 }"), ["cycles"])
        self.assertEqual(offenders("@Before fun setUp() = runBlocking { }"), ["setUp"])
        self.assertEqual(offenders("@Test\n    // comment\n    fun t() = runBlocking { }"), ["t"])
        self.assertEqual(offenders("@Test\n    fun t(): Unit = runBlocking { }"), [])
        self.assertEqual(offenders("@Test\n    fun t() {\n    }"), [])


if __name__ == "__main__":
    unittest.main()
