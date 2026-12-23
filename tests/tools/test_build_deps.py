"""The patch step of engine/deps/build_deps.sh, run on a small stand-in for a dependency's source."""
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
SCRIPT = REPO / "engine" / "deps" / "build_deps.sh"

PATCH = """\
--- a/{name}
+++ b/{name}
@@ -1 +1 @@
-{old}
+{new}
"""


def git(folder, *args):
    subprocess.run(["git", "-C", str(folder), "-c", "user.name=t", "-c", "user.email=t@example.invalid",
                    "-c", "commit.gpgsign=false", *args], check=True, capture_output=True)


class ApplyRecipePatchesTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.src = self.root / "build" / "dep_Thing-prefix" / "src" / "dep_Thing"
        self.src.mkdir(parents=True)
        (self.src / "one.txt").write_text("one\n")
        (self.src / "two.txt").write_text("two\n")
        git(self.src, "init", "-q")
        git(self.src, "add", ".")
        git(self.src, "commit", "-q", "-m", "fetched")
        recipe = self.root / "orca" / "deps" / "Thing"
        recipe.mkdir(parents=True)
        (recipe / "Thing.cmake").write_text("PATCH_COMMAND git apply ${CMAKE_CURRENT_LIST_DIR}/0001-first.patch\n")
        (recipe / "0001-first.patch").write_text(PATCH.format(name="one.txt", old="one", new="one, by the recipe"))
        own = self.root / "here" / "patches" / "Thing"
        own.mkdir(parents=True)
        (own / "0001-own.patch").write_text(PATCH.format(name="two.txt", old="two", new="two, by PocketSlicer"))
        (self.root / "stamp").mkdir()

    def apply(self):
        text = SCRIPT.read_text()
        start = text.index("apply_recipe_patches() {")
        function = text[start:text.index("\n}\n", start) + 3]
        script = "\n".join([
            "set -euo pipefail",
            f'BUILD="{self.root}/build"; ORCA_SRC="{self.root}/orca"; HERE="{self.root}/here"',
            f'stamp_dir() {{ echo "{self.root}/stamp"; }}',
            function,
            "apply_recipe_patches Thing",
        ])
        return subprocess.run(["bash", "-c", script], capture_output=True, text=True)

    def patched(self):
        return (self.src / "one.txt").read_text(), (self.src / "two.txt").read_text()

    def test_the_recipes_patches_and_our_own_are_applied_once(self):
        proc = self.apply()
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(self.patched(), ("one, by the recipe\n", "two, by PocketSlicer\n"))
        self.assertTrue((self.root / "stamp" / "dep_Thing-patch").exists())
        # Done is done: a second run leaves the source alone.
        (self.src / "one.txt").write_text("edited by hand\n")
        proc = self.apply()
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual((self.src / "one.txt").read_text(), "edited by hand\n")

    def test_a_run_that_stopped_half_way_can_be_run_again(self):
        # The first patch went in and a file was left behind, then the run was stopped.
        (self.src / "one.txt").write_text("one, by the recipe\n")
        (self.src / "left_behind.txt").write_text("from a patch that adds a file\n")
        proc = self.apply()
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(self.patched(), ("one, by the recipe\n", "two, by PocketSlicer\n"))
        self.assertFalse((self.src / "left_behind.txt").exists())

    def test_a_patch_that_does_not_fit_stops_the_build_and_is_not_marked_done(self):
        (self.root / "here" / "patches" / "Thing" / "0001-own.patch").write_text(
            PATCH.format(name="two.txt", old="not what is there", new="x"))
        proc = self.apply()
        self.assertNotEqual(proc.returncode, 0)
        self.assertFalse((self.root / "stamp" / "dep_Thing-patch").exists())

    def test_a_recipe_that_names_no_patch_is_an_error(self):
        (self.root / "orca" / "deps" / "Thing" / "Thing.cmake").write_text("# nothing\n")
        proc = self.apply()
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("no patches named", proc.stderr)


if __name__ == "__main__":
    unittest.main()
