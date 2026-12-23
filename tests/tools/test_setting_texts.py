import json
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
from pathlib import Path
from unittest import mock

from tools import setting_texts

PO = '''# A comment
msgid ""
msgstr ""
"Plural-Forms: nplurals=2; plural=(n != 1);\\n"

msgid "Layer height"
msgstr "Schichthöhe"

msgid ""
"First line.\\n"
"Second \\"line\\"."
msgstr ""
"Erste Zeile.\\n"
"Zweite \\"Zeile\\"."

#, fuzzy
msgid "Speed"
msgstr "Tempo?"

msgctxt "Seconds"
msgid "s"
msgstr "Sek"

msgid "%1% part"
msgid_plural "%1% parts"
msgstr[0] "%1% Teil"
msgstr[1] "%1% Teile"

msgid "Not translated"
msgstr ""

msgid "layer %1%"
msgstr "Schicht"
msgid "Last"
msgstr "Letzte"'''


class ParsePo(unittest.TestCase):
    def test_only_finished_plain_entries_are_read(self):
        self.assertEqual(setting_texts.parse_po(PO), {
            "Layer height": "Schichthöhe",
            'First line.\nSecond "line".': 'Erste Zeile.\nZweite "Zeile".',
            "layer %1%": "Schicht",
            "Last": "Letzte",
        })


class Table(unittest.TestCase):
    def test_own_translations_only_fill_gaps(self):
        made = setting_texts.table(["a", "b", "c"], {"a": "A"}, {"a": "own", "b": "B"})
        self.assertEqual(made, {"a": "A", "b": "B"})

    def test_a_translation_that_lost_its_value_is_left_out(self):
        self.assertEqual(setting_texts.table(["layer %1%", "at %d"], {"layer %1%": "Schicht", "at %d": "bei %d"}, {}), {"at %d": "bei %d"})


class StatusTexts(unittest.TestCase):
    def test_the_progress_calls_are_found(self):
        with tempfile.TemporaryDirectory() as d:
            source = Path(d) / "src/libslic3r/Support"
            source.mkdir(parents=True)
            (source / "a.cpp").write_text(
                'm_print->set_status(15, L("Generating walls"));\n'
                'print.set_status(80, Slic3r::format(_(L("G-code: layer %1%")), n));\n'
                'print.set_status(60, _u8L("Generating support"));\n'
                'set_status(80, message); other(L("Not a step"));\n')
            texts = setting_texts.status_texts(Path(d))
        for text in ("Generating walls", "G-code: layer %1%", "Generating support", "Reading the STEP file"):
            self.assertIn(text, texts)
        self.assertNotIn("Not a step", texts)

    def test_a_step_that_reaches_the_status_through_a_variable_is_found(self):
        with tempfile.TemporaryDirectory() as d:
            folder = Path(d, "src/libslic3r")
            folder.mkdir(parents=True)
            (folder / "Print.cpp").write_text(
                'if (a) { message = L("Exporting"); } else\n    message = L("Generating G-code");\n'
                'other = L("Not a step");\nthis->set_status(80, message);\n')
            texts = setting_texts.status_texts(Path(d))
        self.assertIn("Generating G-code", texts)
        self.assertIn("Exporting", texts)
        self.assertNotIn("Not a step", texts)


class Main(unittest.TestCase):
    def run_main(self, tables, *args):
        with tempfile.TemporaryDirectory() as d:
            orca = Path(d)
            (orca / "src/libslic3r").mkdir(parents=True)
            for name in setting_texts.LANGUAGES.values():
                folder = orca / "localization/i18n" / name
                folder.mkdir(parents=True)
                (folder / f"OrcaSlicer_{name}.po").write_text(PO, encoding="utf-8")
            out = StringIO()
            with mock.patch.object(setting_texts, "engine_texts", return_value=["Layer height", "Nothing"]), \
                    mock.patch.object(setting_texts, "TABLES", tables), redirect_stdout(out), redirect_stderr(out):
                return setting_texts.main(["--pslice", "x", "--orca", str(orca), *args]), out.getvalue()

    def test_write_then_check_and_a_changed_table_fails(self):
        with tempfile.TemporaryDirectory() as t:
            tables = Path(t) / "setting-texts"
            self.assertEqual(self.run_main(tables)[0], 1)
            self.assertEqual(self.run_main(tables, "--write")[0], 0)
            self.assertEqual(self.run_main(tables)[0], 0)
            self.assertEqual(json.loads((tables / "de.json").read_text(encoding="utf-8"))["Layer height"], "Schichthöhe")
            (tables / "nl.json").write_text("{}\n")
            code, out = self.run_main(tables)
            self.assertEqual(code, 1)
            self.assertIn("nl.json", out)

    def test_no_engine_is_an_input_error(self):
        with redirect_stderr(StringIO()):
            self.assertEqual(setting_texts.main(["--pslice", "/nonexistent/pslice"]), 2)


class Repository(unittest.TestCase):
    def test_every_language_has_a_table_and_a_values_folder(self):
        res = setting_texts.ROOT / "android/app/src/main/res"
        self.assertEqual({p.stem for p in setting_texts.TABLES.glob("*.json")}, set(setting_texts.LANGUAGES))
        self.assertEqual({p.parent.name.removeprefix("values-") for p in res.glob("values-*/strings.xml")}, set(setting_texts.LANGUAGES))


if __name__ == "__main__":
    unittest.main()
