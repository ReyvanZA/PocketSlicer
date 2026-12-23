import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LANGS = ["de", "fr", "es", "nl", "zh-CN"]
FILES = {"en": ROOT / "README.md", **{l: ROOT / "docs" / "readme" / f"README.{l}.md" for l in LANGS}}
LINK = re.compile(r"\]\(([^)\s]+)\)|src=\"([^\"]+)\"")


def targets(path):
    text = path.read_text(encoding="utf-8")
    out = []
    for m in LINK.finditer(text):
        t = m.group(1) or m.group(2)
        if t.startswith(("http://", "https://", "#")):
            continue
        out.append(t.split("#")[0])
    return out


class ReadmeTests(unittest.TestCase):
    def test_all_files_exist(self):
        for lang, path in FILES.items():
            self.assertTrue(path.is_file(), lang)

    def test_every_relative_link_and_image_resolves(self):
        for lang, path in FILES.items():
            for t in targets(path):
                self.assertTrue((path.parent / t).exists(), f"{lang}: {t}")

    def test_switcher_links_every_language_from_every_file(self):
        for lang, path in FILES.items():
            links = {(path.parent / t).resolve() for t in targets(path)}
            for other, other_path in FILES.items():
                if other != lang:
                    self.assertIn(other_path.resolve(), links, f"{lang} -> {other}")

    def test_translations_keep_the_structure_of_the_short_readme(self):
        counts = {}
        for lang in LANGS:
            text = FILES[lang].read_text(encoding="utf-8")
            counts[lang] = (
                len(re.findall(r"^## ", text, re.M)),
                len(re.findall(r"^\d\. \*\*", text, re.M)),
                len(re.findall(r"^- (?:\S+) \*\*", text, re.M)),
                text.count("<img "),
                text.count("https://github.com/ReyvanZA/PocketSlicer/"),
            )
        self.assertEqual(len(set(counts.values())), 1, counts)

    def test_credit_and_engine_notice_in_every_file(self):
        for lang, path in FILES.items():
            text = path.read_text(encoding="utf-8")
            self.assertIn("Powered by the OrcaSlicer engine", text, lang)
            self.assertIn("AGPL", text, lang)

    def test_no_orca_in_the_app_name(self):
        for lang, path in FILES.items():
            self.assertNotRegex(path.read_text(encoding="utf-8"), r"Orca\s*Pocket|PocketOrca", lang)


if __name__ == "__main__":
    unittest.main()
