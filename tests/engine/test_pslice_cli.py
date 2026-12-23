import json
import os
import re
import resource
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path

from tools import gcode_diff
from tools import make_corpus

ROOT = Path(__file__).resolve().parents[2]
CORPUS = ROOT / "tests/corpus"
CUBE = CORPUS / "generated" / "cube_20mm.stl"
OVERSIZED = CORPUS / "generated" / "oversized_300mm.stl"
PROJECT = CORPUS / "orca" / "ender3pro_profile.3mf"
ORCA_GCODE = CORPUS / "orca" / "orca_sliced.gcode"
TWO_PLATES = CORPUS / "generated" / "project_two_plates.3mf"
PARTS = CORPUS / "generated" / "project_parts_and_modifiers.3mf"
EDGE = CORPUS / "generated" / "project_at_bed_edge.3mf"
OBJECT_SETTINGS = CORPUS / "generated" / "project_object_settings.3mf"
ODD_SETTINGS = CORPUS / "generated" / "project_odd_object_settings.3mf"
SETTING_PLACES = CORPUS / "generated" / "project_object_setting_places.3mf"
PSLICE = os.environ.get("PSLICE")

@unittest.skipUnless(PSLICE, "set PSLICE to the built pslice binary")
class PsliceCliTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.out = Path(self.tmp.name, "out.gcode")

    def run_pslice(self, *args):
        return subprocess.run([PSLICE, *map(str, args)], capture_output=True, text=True, timeout=300)

    def test_version_credits_the_engine(self):
        proc = self.run_pslice("--version")
        self.assertEqual(proc.returncode, 0)
        self.assertIn("powered by the OrcaSlicer engine 2.5.3", proc.stdout)

    def test_usage_errors_exit_2(self):
        cases = [
            (),
            (CUBE,),
            ("--bogus", CUBE, "-o", self.out),
            ("--plate", "0", CUBE, "-o", self.out),
            ("--repeat", "x", CUBE, "-o", self.out),
            ("--set", "=1", CUBE, "-o", self.out),
            (CUBE, CUBE, "-o", self.out),
            ("--profile",),
            (CORPUS / "missing.stl", "-o", self.out),
            ("--profile", CUBE, CUBE, "-o", self.out),
            ("--profile", PROJECT, "--plate", "9", CUBE, "-o", self.out),
            ("--profile", PROJECT, "--set", "no_such_key=1", CUBE, "-o", self.out),
            ("--profile-info",),
            ("--save-profile", self.out),
            ("--objects",),
            ("--profile", PROJECT, "--scale", "0", "--objects", CUBE),
            ("--profile", PROJECT, "--scale", "x", "--objects", CUBE),
            ("--profile", PROJECT, "--scale", "50", "--fit", "--objects", CUBE),
        ]
        for args in cases:
            with self.subTest(args=args):
                self.assertEqual(self.run_pslice(*args).returncode, 2)
        self.assertFalse(self.out.exists())

    def test_list_settings(self):
        proc = self.run_pslice("--list-settings")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        rows = [line.split("\t") for line in proc.stdout.splitlines()]
        self.assertGreater(len(rows), 200)
        self.assertTrue(all(len(r) == 6 for r in rows))
        keys = {r[4]: r for r in rows}
        self.assertEqual(keys["layer_height"][0], "process")
        self.assertEqual(keys["nozzle_temperature"][0], "filament")
        self.assertNotIn("inherits", keys)
        self.assertNotIn("machine_start_gcode", keys)

    def test_list_setting_texts(self):
        proc = subprocess.run([PSLICE, "--list-setting-texts"], capture_output=True, timeout=300)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertTrue(proc.stdout.endswith(b"\0"))
        texts = proc.stdout.decode().split("\0")[:-1]
        self.assertGreater(len(texts), 700)
        self.assertEqual(len(texts), len(set(texts)))
        self.assertTrue(all(texts))
        # A label, a group, a unit, a choice, and a help text of more than one line.
        for text in ("Layer height", "Quality", "mm/s", "Gyroid"):
            self.assertIn(text, texts)
        self.assertTrue(any("\n" in t for t in texts))

    def test_list_plates(self):
        proc = self.run_pslice("--list-plates", PROJECT)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertRegex(proc.stdout, r"^1\t1 object\(s\)\t")

    def test_list_plates_of_a_two_plate_project(self):
        proc = self.run_pslice("--list-plates", TWO_PLATES)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(proc.stdout.splitlines(), ["1\t2 object(s)\tCubes", "2\t1 object(s)\tCylinder"])

    def test_objects_of_each_plate(self):
        proc = self.run_pslice("--profile", PROJECT, "--plate", "2", "--objects", TWO_PLATES)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(proc.stdout.splitlines()[0], "cylinder\t30 x 30 x 30 mm\t1 part(s)\t0 negative\t1 instance(s)\t256 triangles\tfits")

    def test_scope_notices_are_printed(self):
        proc = self.run_pslice("--profile", PROJECT, "--objects", PARTS)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn('info: Own settings of "block" are used: 3 settings', proc.stderr)
        self.assertIn("warning: 1 support enforcer or blocker ignored", proc.stderr)
        self.assertNotIn("modifier ignored", proc.stderr)
        self.assertIn("multi-colour", proc.stderr)
        self.assertIn("block\t40 x 30 x 20 mm\t2 part(s)\t1 negative", proc.stdout)

    def test_object_settings_are_listed(self):
        proc = self.run_pslice("--list-object-settings", OBJECT_SETTINGS)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(proc.stdout.splitlines(), [
            "wide walls\tobject\t\touter_wall_line_width\t0.8",
            "tower\tpart\ttower\tinner_wall_line_width\t0.7",
            "tower\tmodifier\twide infill\tsparse_infill_line_width\t0.9",
            "tower\theight range\t20 to 30 mm\tlayer_height\t0.16",
        ])
        self.assertIn('info: Own settings of "wide walls", "tower" are used: 4 settings', proc.stderr)
        # A setting is listed only where OrcaSlicer applies it: no layer height of a part, no brim of a modifier.
        proc = self.run_pslice("--list-object-settings", SETTING_PLACES)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(proc.stdout.splitlines(), [
            "shifted\tpart\tshifted\twall_loops\t4",
            "shifted\tmodifier\tband\tsparse_infill_density\t60%",
            "shifted\theight range\t6 to 10 mm\tlayer_height\t0.12",
            "shifted\theight range\t6 to 10 mm\twall_loops\t2",
            "twin\tobject\t\twall_loops\t5",
        ])
        self.assertIn("1 modifier ignored: it has no setting that a modifier can change", proc.stderr)
        for model in (CUBE, TWO_PLATES):
            with self.subTest(model=model):
                proc = self.run_pslice("--list-object-settings", model)
                self.assertEqual(proc.returncode, 0, proc.stderr)
                self.assertEqual(proc.stdout, "")

    def test_without_its_object_settings_a_project_slices_like_one_that_has_none(self):
        box = make_corpus.centered_box
        plain = Path(self.tmp.name, "plain.3mf")
        make_corpus.write_project(plain, [
            {"name": "wide walls", "x": 50, "y": 110, "settings": {"extruder": "1"},
             "parts": [("wide walls", "normal_part", box(20, 20, 10), {"extruder": "1"})]},
            {"name": "tower", "x": 160, "y": 110, "settings": {"extruder": "1"},
             "parts": [("tower", "normal_part", box(20, 20, 30), {"extruder": "1"})]},
        ], [("", [0, 1])])
        off, same, on = (Path(self.tmp.name, name) for name in ("off.gcode", "plain.gcode", "on.gcode"))
        for args in (("--no-object-settings", OBJECT_SETTINGS, "-o", off), (plain, "-o", same), (OBJECT_SETTINGS, "-o", on)):
            proc = self.run_pslice("--quiet", "--profile", PROJECT, *args)
            self.assertEqual(proc.returncode, 0, proc.stderr)
        want = same.read_text(encoding="utf-8").splitlines()
        report, total, _ = gcode_diff.diff(want, off.read_text(encoding="utf-8").splitlines(), 10, 0)
        self.assertEqual(total, 0, "".join(report))
        _, total, _ = gcode_diff.diff(want, on.read_text(encoding="utf-8").splitlines(), 10, 0)
        self.assertGreater(total, 0)
        self.assertIn(";HEIGHT:0.16", on.read_text(encoding="utf-8"))
        self.assertNotIn(";HEIGHT:0.16", off.read_text(encoding="utf-8"))

    def test_an_object_setting_the_profile_cannot_print_fails_the_slice_by_name(self):
        proc = self.run_pslice("--quiet", "--profile", PROJECT, "--plate", "2", ODD_SETTINGS, "-o", self.out)
        self.assertEqual(proc.returncode, 1, proc.stderr)
        self.assertIn('"too thick": its own layer height of 0.9 mm cannot be printed with this profile', proc.stderr)
        self.assertFalse(self.out.exists())
        proc = self.run_pslice("--quiet", "--profile", PROJECT, "--plate", "2", "--no-object-settings", ODD_SETTINGS, "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("ignored: PocketSlicer slices everything with one profile", proc.stderr)
        self.assertNotIn("are used", proc.stderr)
        proc = self.run_pslice("--quiet", "--profile", PROJECT, ODD_SETTINGS, "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("1 modifier ignored: it has no setting that a modifier can change", proc.stderr)
        self.assertIn("3 height ranges ignored", proc.stderr)

    def test_center_fixes_a_skirt_off_the_bed(self):
        proc = self.run_pslice("--quiet", "--profile", PROJECT, EDGE, "-o", self.out)
        self.assertEqual(proc.returncode, 1)
        self.assertIn("outside the printable area", proc.stderr)
        self.assertFalse(self.out.exists())
        proc = self.run_pslice("--quiet", "--profile", PROJECT, "--center", EDGE, "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertTrue(self.out.exists())

    def test_model_tools(self):
        g = CORPUS / "generated"
        proc = self.run_pslice("--profile", PROJECT, "--lay-flat", "--objects", g / "tilted_cylinder.stl")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertRegex(proc.stdout, r"\t30(\.\d+)? x 30(\.\d+)? x 40(\.\d+)? mm\t")
        proc = self.run_pslice("--profile", PROJECT, "--scale", "2540", "--objects", g / "cube_20mm_in_inches.stl")
        self.assertIn("\t20 x 20 x 20 mm\t", proc.stdout)
        proc = self.run_pslice("--profile", PROJECT, "--objects", OVERSIZED)
        self.assertIn("does not fit", proc.stdout)
        self.assertRegex(proc.stdout, r"fit scale 7\d(\.\d+)?%")
        proc = self.run_pslice("--profile", PROJECT, "--fit", OVERSIZED, "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertRegex(proc.stderr, r"scaled to 7\d")

    def test_an_obj_cube_slices_to_the_desktop_g_code_of_the_stl_cube(self):
        golden = CORPUS / "golden" / "cube_20mm.gcode"
        want = golden.read_text(encoding="utf-8")
        self.assertIn("cube_20mm.stl", want)
        for name in ("cube_20mm.obj", "cube_20mm_quads.obj"):
            with self.subTest(name=name):
                proc = self.run_pslice("--quiet", "--profile", golden, CORPUS / "generated" / name, "-o", self.out)
                self.assertEqual(proc.returncode, 0, proc.stderr)
                got = self.out.read_text(encoding="utf-8")
                self.assertIn(name, got)
                report, total, _ = gcode_diff.diff(want.replace("cube_20mm.stl", name).splitlines(), got.splitlines(), 10, 1)
                self.assertEqual(total, 0, "".join(report))

    def test_an_stl_of_only_flat_triangles_is_refused_within_little_memory(self):
        # Every triangle has two corners in one place, and the mesh library drops them all. For the
        # mesh without faces that is left it then made its largest table, 13 GB. With 4 GB to its
        # name the engine still refuses the file for what it is, not for the memory.
        flat = Path(self.tmp.name, "flat.stl")
        facet = "facet normal 0 0 1\n outer loop\n  vertex 0 0 0\n  vertex 0 0 0\n  vertex {} 0 0\n endloop\nendfacet\n"
        flat.write_text("solid flat\n" + "".join(facet.format(n + 1) for n in range(4)) + "endsolid flat\n")
        limit = 4 << 30
        proc = subprocess.run([PSLICE, "--list-plates", str(flat)], capture_output=True, text=True, timeout=300,
                              preexec_fn=lambda: resource.setrlimit(resource.RLIMIT_AS, (limit, limit)))
        self.assertEqual(proc.returncode, 2, proc.stderr)
        self.assertIn("pslice: model:", proc.stderr)
        self.assertNotIn("memory", proc.stderr)

    def test_objects_of_an_obj(self):
        proc = self.run_pslice("--profile", PROJECT, "--objects", CORPUS / "generated" / "cube_20mm_quads.obj")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(proc.stdout.splitlines()[0], "cube_20mm_quads.obj\t20 x 20 x 20 mm\t1 part(s)\t0 negative\t1 instance(s)\t12 triangles\tfits")
        self.assertEqual(proc.stderr, "")

    def test_an_obj_with_many_cornered_faces_is_refused(self):
        bad = Path(self.tmp.name, "five.obj")
        bad.write_text("v 0 0 0\nv 1 0 0\nv 1 1 0\nv 0 1 0\nv 0 0 1\nf 1 2 3 4 5\n")
        proc = self.run_pslice("--profile", PROJECT, "--objects", bad)
        self.assertEqual(proc.returncode, 2)
        self.assertIn("more than four corners", proc.stderr)

    def test_objects_of_a_step_assembly(self):
        proc = self.run_pslice("--quiet", "--profile", PROJECT, "--objects", CORPUS / "generated" / "assembly.step")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertRegex(proc.stdout.splitlines()[0], r"^assembly\.step\t30 x 20 x 16 mm\t2 part\(s\)\t0 negative\t1 instance\(s\)\t\d+ triangles\tfits$")
        # The CAD kernel says nothing of its own. (Off a phone, Android's C library says that it has no time zones.)
        said = [line for line in proc.stderr.splitlines() if not line.startswith("__bionic_open_tzdata")]
        self.assertEqual(said, [])

    def test_a_step_box_slices_like_the_same_box_as_an_stl(self):
        # The CAD kernel makes the box's six flat faces into the twelve triangles an STL of it has.
        stl = Path(self.tmp.name, "box.stl")
        make_corpus.write_stl(stl, make_corpus.box(20, 20, 10))
        from_stl = Path(self.tmp.name, "from_stl.gcode")
        proc = self.run_pslice("--quiet", "--profile", PROJECT, stl, "-o", from_stl)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        proc = self.run_pslice("--quiet", "--profile", PROJECT, CORPUS / "generated" / "box.step", "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("50 layers", proc.stdout)
        got = self.out.read_text(encoding="utf-8")
        self.assertIn("box.step", got)
        want = from_stl.read_text(encoding="utf-8").replace("box.stl", "box.step")
        report, total, _ = gcode_diff.diff(want.splitlines(), got.splitlines(), 10, 1)
        self.assertEqual(total, 0, "".join(report))

    def test_the_reading_of_a_step_file_is_reported_unless_quiet(self):
        proc = self.run_pslice("--profile", PROJECT, "--objects", CORPUS / "generated" / "cylinder.stp")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("[0%] Reading the STEP file", proc.stderr)
        self.assertIn("[100%] Reading the STEP file", proc.stderr)
        self.assertRegex(proc.stdout.splitlines()[0], r"^cylinder\.stp\t(20|19\.99\d*) x (20|19\.99\d*) x 15 mm\t1 part")

    def test_damaged_step_files_are_read_as_far_as_they_go(self):
        # References of the wrong kind: the kernel as it comes ends the program on them.
        proc = self.run_pslice("--quiet", "--profile", PROJECT, "--objects", CORPUS / "generated" / "mixed_up_references.step")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertRegex(proc.stdout.splitlines()[0], r"^mixed_up_references\.step\t.*\t2 part\(s\)\t")
        # Lost lines: the peg's mesh is nothing but flat triangles, for which the mesh library
        # asked for 13 GB. With 4 GB to its name the engine reads the plate and says what it left out.
        limit = 4 << 30
        proc = subprocess.run([PSLICE, "--quiet", "--profile", str(PROJECT), "--objects", str(CORPUS / "generated" / "lines_lost.step")],
                              capture_output=True, text=True, timeout=300,
                              preexec_fn=lambda: resource.setrlimit(resource.RLIMIT_AS, (limit, limit)))
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertRegex(proc.stdout.splitlines()[0], r"^lines_lost\.step\t30 x 20 x 4 mm\t1 part\(s\)\t")
        self.assertIn("warning: This STEP file is damaged: 1 part of it was left out", proc.stderr)

    def test_step_files_that_cannot_be_read_are_refused(self):
        notes = Path(self.tmp.name, "notes.step")
        notes.write_text("Not a model at all.\n")
        cases = [
            (CORPUS / "generated" / "cut_short.step", "STEP file could not be read"),
            (CORPUS / "generated" / "no_solid.step", "holds no solid"),
            (notes, "not a STEP file"),
        ]
        for path, reason in cases:
            with self.subTest(path=path.name):
                proc = self.run_pslice("--quiet", "--profile", PROJECT, path, "-o", self.out)
                self.assertEqual(proc.returncode, 2, proc.stderr)
                self.assertIn(reason, proc.stderr)
                self.assertFalse(self.out.exists())

    def test_a_scrap_of_a_damaged_step_solid_is_left_out(self):
        proc = self.run_pslice("--quiet", "--profile", PROJECT, "--objects", CORPUS / "generated" / "scrap.step")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertRegex(proc.stdout.splitlines()[0], r"^scrap\.step\t20 x 20 x 10 mm\t1 part\(s\)\t.*\t12 triangles")
        self.assertIn("This STEP file is damaged: 1 part of it was left out", proc.stderr)

    def test_slices_cube_with_override(self):
        proc = self.run_pslice("--quiet", "--profile", PROJECT, "--set", "layer_height=0.25",
                               CUBE, "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("80 layers", proc.stdout)
        self.assertIn("; layer_height = 0.25", self.out.read_text(encoding="utf-8"))

    def test_progress_is_printed_unless_quiet(self):
        proc = self.run_pslice("--profile", PROJECT, CUBE, "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("[100%]", proc.stderr)

    def test_slice_failure_exits_1_without_output(self):
        self.out.write_text("old", encoding="utf-8")
        proc = self.run_pslice("--quiet", "--profile", PROJECT, OVERSIZED, "-o", self.out)
        self.assertEqual(proc.returncode, 1)
        self.assertIn("pslice:", proc.stderr)
        self.assertFalse(self.out.exists())

    def test_repeat_reports_rss(self):
        proc = self.run_pslice("--quiet", "--repeat", "2", "--profile", PROJECT, CUBE, "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertRegex(proc.stdout, r"run 1 rss_kib \d+\nrun 2 rss_kib \d+\n")

    def test_time_reports_load_and_each_slice(self):
        proc = self.run_pslice("--quiet", "--time", "--repeat", "2", "--profile", PROJECT, CUBE,
                               "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertRegex(proc.stdout, r"^time load_s [0-9.e+-]+\n")
        self.assertEqual(len(re.findall(r"^time slice_s [0-9.e+-]+$", proc.stdout, re.M)), 2)
        load, slices = (float(re.search(r"load_s (\S+)", proc.stdout).group(1)),
                        [float(v) for v in re.findall(r"slice_s (\S+)", proc.stdout)])
        self.assertTrue(load >= 0 and all(s > 0 for s in slices))

    def test_no_time_lines_without_flag(self):
        proc = self.run_pslice("--quiet", "--profile", PROJECT, CUBE, "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertNotIn("time ", proc.stdout)

    def test_profile_info_without_a_model(self):
        for source in (PROJECT, ORCA_GCODE):
            with self.subTest(source=source.name):
                proc = self.run_pslice("--profile", source, "--profile-info")
                self.assertEqual(proc.returncode, 0, proc.stderr)
                self.assertIn("printer\tEnder-3 Pro 0.6 nozzle\n", proc.stdout)
                self.assertIn("filament\tPLA\n", proc.stdout)
                self.assertIn("process\tPLA 0.20mm 0.6\n", proc.stdout)
                self.assertIn("source\tOrcaSlicer 2.5.3\n", proc.stdout)
                self.assertRegex(proc.stdout, r"parts\tprinter=\d+ filament=\d+ process=\d+")
                self.assertNotIn("unknown\t", proc.stdout)
                self.assertNotIn("problem\t", proc.stdout)

    def test_unknown_project_settings_are_listed(self):

        newer = Path(self.tmp.name, "newer.3mf")
        with zipfile.ZipFile(PROJECT) as src, zipfile.ZipFile(newer, "w", zipfile.ZIP_DEFLATED) as dst:
            for item in src.infolist():
                data = src.read(item.filename)
                if item.filename == "Metadata/project_settings.config":
                    settings = json.loads(data)
                    settings["future_setting"] = "1"
                    settings["future_list"] = ["a", "b"]
                    data = json.dumps(settings, indent=4).encode()
                dst.writestr(item, data)
        proc = self.run_pslice("--profile", newer, "--profile-info")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(re.findall(r"^unknown\t(.*)$", proc.stdout, re.M), ["future_list", "future_setting"])
        self.assertIn("future_setting is not known to this engine", proc.stderr)

    def test_saved_profile_slices_like_its_source(self):
        ini = Path(self.tmp.name, "profile.ini")
        proc = self.run_pslice("--profile", ORCA_GCODE, "--save-profile", ini)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertTrue(ini.is_file())
        from_ini = Path(self.tmp.name, "from_ini.gcode")
        for profile, out in ((ORCA_GCODE, self.out), (ini, from_ini)):
            proc = self.run_pslice("--quiet", "--profile", profile, CUBE, "-o", out)
            self.assertEqual(proc.returncode, 0, proc.stderr)

        def body(path):
            return [line for line in path.read_text(encoding="utf-8").splitlines()
                    if not line.startswith("; generated by ")]
        self.assertEqual(body(from_ini), body(self.out))

    def test_save_profile_failure_exits_1(self):
        proc = self.run_pslice("--profile", PROJECT, "--save-profile", Path(self.tmp.name, "no", "such", "dir.ini"))
        self.assertEqual(proc.returncode, 1)
        self.assertIn("--save-profile", proc.stderr)

    @staticmethod
    def body(path):
        return [line for line in Path(path).read_text(encoding="utf-8").splitlines() if not line.startswith("; generated by ")]

    def test_every_calibration_print_slices(self):
        # Short ranges: the value that changes with the height is in the G-code.
        cases = {
            "pressure-advance:0:0.5:0.125": ["SET_PRESSURE_ADVANCE ADVANCE=0.125;", "SET_PRESSURE_ADVANCE ADVANCE=0.5;"],
            "temperature:215:210:5": ["M104 S215 ; set nozzle temperature", "M104 S210 ; set nozzle temperature"],
            "retraction:0.5:1.5:0.5": ["; Calib_Retraction_tower: Z_HEIGHT: 1.6, length:1\n"],
            "flow-rate-1": ["; printing object flowrate_m20 id:", "; printing object flowrate_20 id:", "; layer_height = 0.3\n"],
            "flow-rate-2": ["; printing object flowrate_m9 id:", "; printing object flowrate_0 id:"],
        }
        for test, wanted in cases.items():
            with self.subTest(test=test):
                proc = self.run_pslice("--quiet", "--profile", PROJECT, "--set", "enable_support=0", "--calibration", test, "-o", self.out)
                self.assertEqual(proc.returncode, 0, proc.stderr)
                self.assertEqual(proc.stderr, "")
                gcode = self.out.read_text(encoding="utf-8")
                for text in wanted:
                    self.assertIn(text, gcode)

    def test_a_temperature_tower_with_supports_on_says_so(self):
        proc = self.run_pslice("--quiet", "--profile", PROJECT, "--calibration", "temperature:215:210:5", "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("warning: Supports are on. The temperature tower's overhangs and bridges are part of the test", proc.stderr)
        self.assertIn(";TYPE:Support", self.out.read_text(encoding="utf-8"))

    def test_a_calibration_file_slices_like_the_option(self):
        proc = self.run_pslice("--quiet", "--profile", PROJECT, "--calibration", "retraction:0.5:1.5:0.5", "-o", self.out)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        described = Path(self.tmp.name, "model.pscal")
        described.write_text('{"test":"retraction","start":0.5,"end":1.5,"step":0.5}', encoding="utf-8")
        from_file = Path(self.tmp.name, "from_file.gcode")
        proc = self.run_pslice("--quiet", "--profile", PROJECT, described, "-o", from_file)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(self.body(from_file), self.body(self.out))

    def test_calibration_usage_errors_exit_2(self):
        empty = Path(self.tmp.name, "no_models")
        empty.mkdir()
        cases = [
            (("--profile", PROJECT, "--calibration", "vfa", "-o", self.out), "--calibration needs TEST or TEST:START:END:STEP, got vfa"),
            (("--profile", PROJECT, "--calibration", "retraction:0:2", "-o", self.out), "--calibration needs TEST"),
            (("--profile", PROJECT, "--calibration", "retraction:0:2:x", "-o", self.out), "--calibration needs TEST"),
            (("--profile", PROJECT, "--calibration", "retraction::2:0.1", "-o", self.out), "--calibration needs TEST"),
            (("--profile", PROJECT, "--calibration"), "--calibration needs a test"),
            (("--profile", PROJECT, "--calibration", "temperature", "-o", self.out), "calibration: Temperature: the start can be 500"),
            (("--profile", PROJECT, "--calibration", "temperature:230:300:5", "-o", self.out), "calibration: Temperature: the start can be 500"),
            (("--profile", PROJECT, "--calibration", "pressure-advance:0:0.1:0", "-o", self.out), "calibration: Pressure advance:"),
            (("--calibration", "flow-rate-1", "-o", self.out), "calibration: Load a profile before a calibration print"),
            (("--profile", PROJECT, "--calibration", "flow-rate-1", CUBE, "-o", self.out), "--calibration takes the place of a model"),
            (("--profile", PROJECT, "--calibration", "flow-rate-1"), "usage:"),
            (("--profile", PROJECT, "--calibration-models", empty, "--calibration", "retraction:0:2:0.1", "-o", self.out),
             "calibration: The calibration model is missing: retraction_tower.mesh"),
            (("--profile", PROJECT, "--calibration-models"), "--calibration-models needs a folder"),
        ]
        for args, error in cases:
            with self.subTest(args=args):
                proc = self.run_pslice(*args)
                self.assertEqual(proc.returncode, 2, proc.stderr)
                self.assertIn(error, proc.stderr)
                self.assertFalse(self.out.exists())

if __name__ == "__main__":
    unittest.main()
