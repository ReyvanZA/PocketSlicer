import importlib.util
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
_spec = importlib.util.spec_from_file_location("gen_preset_keys", ROOT / "tools" / "gen_preset_keys.py")
gen = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(gen)

SAMPLE = '''
static std::vector<std::string> s_Preset_print_options{
    "layer_height",
    // "commented_out",
    "wall_loops", "inherits",
    "compatible_printers"
    };

static std::vector<std::string> s_Preset_filament_options {/*"filament_colour", */ "filament_type",
    "nozzle_temperature", "filament_type"};

static std::vector<std::string> s_Preset_printer_options { "printable_area" };
'''


class GenPresetKeysTest(unittest.TestCase):
    def test_reads_both_lists_without_comments_shared_keys_or_repeats(self):
        found = gen.lists_of(SAMPLE)
        self.assertEqual(found["PROCESS"], ["layer_height", "wall_loops"])
        self.assertEqual(found["MATERIAL"], ["filament_type", "nozzle_temperature"])

    def test_a_key_in_both_lists_is_an_error(self):
        with self.assertRaises(ValueError):
            gen.lists_of(SAMPLE.replace('"wall_loops"', '"filament_type"'))

    def test_a_missing_list_is_an_error(self):
        with self.assertRaises(ValueError):
            gen.lists_of(SAMPLE.replace("s_Preset_filament_options", "s_other"))

    def test_render_is_kotlin_sets(self):
        text = gen.render({"PROCESS": ["a"], "MATERIAL": ["b"]})
        self.assertIn('val PROCESS: Set<String> = setOf(\n        "a",\n    )', text)
        self.assertIn('val MATERIAL: Set<String> = setOf(\n        "b",\n    )', text)
        self.assertNotIn("//", text)

    def test_check_passes_when_current_and_fails_when_stale(self):
        with tempfile.TemporaryDirectory() as tmp:
            cpp = Path(tmp) / "Preset.cpp"
            out = Path(tmp) / "PresetKeys.kt"
            cpp.write_text(SAMPLE)
            self.assertEqual(gen.main([str(cpp), "--output", str(out)]), 0)
            self.assertEqual(gen.main([str(cpp), "--check", "--output", str(out)]), 0)
            out.write_text(out.read_text() + "\n")
            self.assertEqual(gen.main([str(cpp), "--check", "--output", str(out)]), 1)

    def test_the_committed_file_has_the_main_keys(self):
        text = gen.OUTPUT.read_text()
        for key in ("layer_height", "wall_loops", "nozzle_temperature", "filament_type", "hot_plate_temp"):
            self.assertIn(f'"{key}",', text)
        self.assertNotIn('"printable_area",', text)


if __name__ == "__main__":
    unittest.main()
