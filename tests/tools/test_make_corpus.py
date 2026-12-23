import contextlib
import importlib.util
import io
import json
import math
import struct
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
_spec = importlib.util.spec_from_file_location("make_corpus", ROOT / "tools" / "make_corpus.py")
mc = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(mc)

ENDER3PRO_BED = (220.0, 220.0, 250.0)

def signed_volume(tris):
    total = 0.0
    for a, b, c in tris:
        total += (a[0] * (b[1] * c[2] - b[2] * c[1])
                  - a[1] * (b[0] * c[2] - b[2] * c[0])
                  + a[2] * (b[0] * c[1] - b[1] * c[0])) / 6.0
    return total

def size(tris):
    pts = [p for t in tris for p in t]
    return tuple(max(p[i] for p in pts) - min(p[i] for p in pts) for i in range(3))

def directed_edges(tris):
    key = lambda p: tuple(round(k, 6) for k in p)
    return Counter((key(t[i]), key(t[(i + 1) % 3])) for t in tris for i in range(3))

def is_closed_and_consistent(tris):
    edges = directed_edges(tris)
    return all(n == 1 and edges.get((b, a)) == 1 for (a, b), n in edges.items())

def read_stl(path):
    data = Path(path).read_bytes()
    (count,) = struct.unpack_from("<I", data, 80)
    tris = []
    for i in range(count):
        vals = struct.unpack_from("<12f", data, 84 + i * 50)
        tris.append((vals[3:6], vals[6:9], vals[9:12]))
    return data, count, tris

class GeometryTests(unittest.TestCase):
    def test_closed_models_are_watertight_with_positive_volume(self):
        for name, make in mc.MODELS.items():
            if name in mc.OPEN_MODELS:
                continue
            with self.subTest(name=name):
                tris = make()
                self.assertTrue(is_closed_and_consistent(tris))
                self.assertGreater(signed_volume(tris), 0)

    def test_open_models_are_open(self):
        self.assertTrue(mc.OPEN_MODELS <= set(mc.MODELS))
        for name in mc.OPEN_MODELS:
            with self.subTest(name=name):
                self.assertFalse(is_closed_and_consistent(mc.MODELS[name]()))

    def test_cube_is_20mm(self):
        tris = mc.MODELS["cube_20mm.stl"]()
        for got in size(tris):
            self.assertAlmostEqual(got, 20.0, places=6)
        self.assertAlmostEqual(signed_volume(tris), 8000.0, places=3)

    def test_unit_error_cubes_scale_back_to_20mm(self):
        for name, factor in (("cube_20mm_in_inches.stl", 25.4), ("cube_20mm_in_cm.stl", 10.0)):
            with self.subTest(name=name):
                for got in size(mc.MODELS[name]()):
                    self.assertAlmostEqual(got * factor, 20.0, places=4)

    def test_oversized_does_not_fit_ender3pro_bed(self):
        sx, sy, _ = size(mc.MODELS["oversized_300mm.stl"]())
        self.assertGreater(sx, ENDER3PRO_BED[0])
        self.assertLessEqual(sy, ENDER3PRO_BED[1])

    def test_tilted_cylinder_is_tilted(self):
        tris = mc.MODELS["tilted_cylinder.stl"]()
        _, sy, sz = size(tris)
        expected_volume = math.pi * 15 ** 2 * 40
        self.assertAlmostEqual(signed_volume(tris), expected_volume, delta=expected_volume * 0.01)

        tilt = math.radians(30)
        self.assertAlmostEqual(sz, 40 * math.cos(tilt) + 30 * math.sin(tilt), delta=0.1)
        self.assertAlmostEqual(sy, 40 * math.sin(tilt) + 30 * math.cos(tilt), delta=0.1)

class StlWriterTests(unittest.TestCase):
    def test_round_trip(self):
        tris = mc.MODELS["cube_20mm.stl"]()
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "cube.stl"
            mc.write_stl(path, tris)
            data, count, read_back = read_stl(path)
        self.assertEqual(len(data), 84 + 50 * len(tris))
        self.assertEqual(count, len(tris))
        for got, want in zip(read_back, tris):
            for p, q in zip(got, want):
                for a, b in zip(p, q):
                    self.assertAlmostEqual(a, b, places=4)

    def test_normals_are_unit_length(self):
        for t in mc.MODELS["tilted_cylinder.stl"]():
            n = mc.normal(t)
            self.assertAlmostEqual(math.sqrt(sum(k * k for k in n)), 1.0, places=6)

    def test_committed_corpus_matches_generator(self):

        with tempfile.TemporaryDirectory() as d:
            for name, make in mc.MODELS.items():
                with self.subTest(name=name):
                    mc.write_stl(Path(d) / name, make())
                    committed = ROOT / "tests/corpus" / "generated" / name
                    self.assertTrue(committed.exists(), f"{name} missing; run tools/make_corpus.py")
                    _, n_want, want = read_stl(Path(d) / name)
                    _, n_got, got = read_stl(committed)
                    self.assertEqual(n_got, n_want)
                    for t_got, t_want in zip(got, want):
                        for p, q in zip(t_got, t_want):
                            for a, b in zip(p, q):
                                self.assertAlmostEqual(a, b, places=4)

    def test_main_writes_every_model(self):
        with tempfile.TemporaryDirectory() as d:
            argv = sys.argv
            sys.argv = ["make_corpus.py", d]
            try:
                with contextlib.redirect_stdout(io.StringIO()):
                    mc.main()
            finally:
                sys.argv = argv
            self.assertEqual(sorted(p.name for p in Path(d).iterdir()),
                             sorted([*mc.MODELS, *mc.OBJ_MODELS, *mc.STEP_MODELS, *mc.PROJECTS, *mc.CALIBRATIONS]))
            # The calibration files are one line of JSON, as the app writes them.
            for name, calibration in mc.CALIBRATIONS.items():
                text = Path(d, name).read_text(encoding="ascii")
                self.assertEqual(json.loads(text), calibration)
                self.assertEqual(text.count("\n"), 1)
                self.assertEqual(text, (ROOT / "tests/corpus" / "generated" / name).read_text(encoding="ascii"))

    def test_the_calibration_files_hold_every_test_with_the_desktops_first_range(self):
        tests = {c["test"]: c for c in mc.CALIBRATIONS.values()}
        self.assertEqual(sorted(tests), ["flow-rate-1", "flow-rate-2", "pressure-advance", "retraction", "temperature"])
        self.assertEqual(tests["pressure-advance"], {"test": "pressure-advance", "start": 0, "end": 0.1, "step": 0.002})
        self.assertEqual(tests["temperature"], {"test": "temperature", "start": 230, "end": 190, "step": 5})
        self.assertEqual(tests["retraction"], {"test": "retraction", "start": 0, "end": 2, "step": 0.1})
        self.assertEqual(tests["flow-rate-1"], {"test": "flow-rate-1"})

def read_obj(text):
    """Vertices and faces (lists of 0-based vertex numbers) of an OBJ, and its other keywords."""
    vertices, faces, other = [], [], []
    for line in text.splitlines():
        word, _, rest = line.strip().partition(" ")
        if word == "v":
            vertices.append(tuple(float(k) for k in rest.split()))
        elif word == "f":
            faces.append([int(corner.split("/")[0]) - 1 for corner in rest.split()])
        elif word and word != "#":
            other.append(word)
    return vertices, faces, other

def obj_as_triangles(text):
    vertices, faces, _ = read_obj(text)
    tris = []
    for face in faces:
        for i in range(1, len(face) - 1):
            tris.append((vertices[face[0]], vertices[face[i]], vertices[face[i + 1]]))
    return tris

class ObjWriterTests(unittest.TestCase):
    def test_the_obj_cube_has_the_stl_cubes_triangles_in_the_same_order(self):
        self.assertEqual(obj_as_triangles(mc.OBJ_MODELS["cube_20mm.obj"]()), mc.MODELS["cube_20mm.stl"]())

    def test_the_obj_cube_shares_its_eight_corners(self):
        vertices, faces, other = read_obj(mc.OBJ_MODELS["cube_20mm.obj"]())
        self.assertEqual(len(vertices), 8)
        self.assertEqual(len(set(vertices)), 8)
        self.assertEqual([len(f) for f in faces], [3] * 12)
        self.assertEqual(other, ["o"])

    def test_the_quad_cube_is_a_closed_20mm_cube_of_six_four_cornered_faces(self):
        text = mc.OBJ_MODELS["cube_20mm_quads.obj"]()
        _, faces, other = read_obj(text)
        self.assertEqual([len(f) for f in faces], [4] * 6)
        tris = obj_as_triangles(text)
        self.assertTrue(is_closed_and_consistent(tris))
        self.assertAlmostEqual(signed_volume(tris), 8000.0)
        self.assertEqual(size(tris), (20.0, 20.0, 20.0))

    def test_the_quad_cube_has_what_a_modelling_program_writes(self):
        text = mc.OBJ_MODELS["cube_20mm_quads.obj"]()
        _, _, other = read_obj(text)
        self.assertEqual(Counter(other), Counter({"mtllib": 1, "o": 1, "vt": 4, "vn": 6, "usemtl": 1, "s": 1}))
        self.assertIn("f 1/1/1 3/2/1 4/3/1 2/4/1\n", text)
        self.assertNotIn("-0.0", text)

    def test_obj_files_are_ascii_with_unix_line_ends_and_a_last_line_end(self):
        with tempfile.TemporaryDirectory() as d:
            for name, make in mc.OBJ_MODELS.items():
                with self.subTest(name=name):
                    mc.write_obj(Path(d) / name, make())
                    data = (Path(d) / name).read_bytes()
                    data.decode("ascii")
                    self.assertNotIn(b"\r", data)
                    self.assertTrue(data.endswith(b"\n"))

    def test_committed_obj_files_match_generator(self):
        for name, make in mc.OBJ_MODELS.items():
            with self.subTest(name=name):
                committed = ROOT / "tests/corpus" / "generated" / name
                self.assertTrue(committed.exists(), f"{name} missing; run tools/make_corpus.py")
                self.assertEqual(committed.read_bytes(), make().encode("ascii"))

class StepWriterTests(unittest.TestCase):
    def test_committed_step_files_match_generator(self):
        for name, make in mc.STEP_MODELS.items():
            with self.subTest(name=name):
                committed = ROOT / "tests/corpus" / "generated" / name
                self.assertTrue(committed.exists(), f"{name} missing; run tools/make_corpus.py")
                self.assertEqual(committed.read_bytes(), make(name).encode("ascii"))

    def test_step_files_start_with_the_signature_and_have_unix_line_ends(self):
        for name, make in mc.STEP_MODELS.items():
            with self.subTest(name=name):
                text = make(name)
                self.assertTrue(text.startswith("ISO-10303-21;\nHEADER;\n"))
                self.assertNotIn("\r", text)
                self.assertIn(f"FILE_NAME('{name}'", text)

    def test_whole_files_end_properly_and_name_only_lines_they_hold(self):
        import re
        for name, make in mc.STEP_MODELS.items():
            if name in ("cut_short.step", "lines_lost.step"):
                continue
            with self.subTest(name=name):
                text = make(name)
                self.assertTrue(text.endswith("ENDSEC;\nEND-ISO-10303-21;\n"))
                data = text.split("DATA;\n", 1)[1]
                defined = [int(n) for n in re.findall(r"^#(\d+) = ", data, re.M)]
                self.assertEqual(defined, list(range(1, len(defined) + 1)))
                named = {int(n) for n in re.findall(r"(?<!^)#(\d+)", data, re.M)}
                self.assertLessEqual(named, set(defined))

    def test_the_box_is_one_solid_of_six_flat_faces_and_twelve_edges(self):
        text = mc.step_box("box.step")
        self.assertEqual(text.count("MANIFOLD_SOLID_BREP("), 1)
        self.assertEqual(text.count("ADVANCED_FACE("), 6)
        self.assertEqual(text.count(" = PLANE("), 6)
        self.assertEqual(text.count("EDGE_CURVE("), 12)
        self.assertEqual(text.count("VERTEX_POINT("), 8)
        self.assertIn("PRODUCT('box','box'", text)
        self.assertIn("SI_UNIT(.MILLI.,.METRE.)", text)

    def test_the_cylinder_has_a_round_wall_between_two_circles(self):
        text = mc.step_cylinder("cylinder.stp")
        self.assertEqual(text.count("CYLINDRICAL_SURFACE("), 1)
        self.assertEqual(text.count(" = CIRCLE("), 2)
        self.assertEqual(text.count("ADVANCED_FACE("), 3)

    def test_the_assembly_puts_two_parts_under_one_product(self):
        text = mc.step_assembly("assembly.step")
        self.assertEqual(text.count("MANIFOLD_SOLID_BREP("), 2)
        self.assertEqual(text.count("NEXT_ASSEMBLY_USAGE_OCCURRENCE("), 2)
        self.assertEqual(text.count("ITEM_DEFINED_TRANSFORMATION("), 2)
        for product in ("plate", "peg", "plate with peg"):
            self.assertIn(f"PRODUCT('{product}','{product}'", text)
        self.assertIn("CARTESIAN_POINT('',(15.,10.,4.))", text)

    def test_the_odd_files_are_odd_in_the_way_their_names_say(self):
        whole = mc.step_box("cut_short.step")
        cut = mc.step_cut_short("cut_short.step")
        self.assertTrue(whole.startswith(cut))
        self.assertLess(len(cut), len(whole))
        self.assertFalse(cut.endswith("\n"))
        self.assertNotIn("END-ISO-10303-21", cut)

        empty = mc.step_no_solid("no_solid.step")
        self.assertIn("PRODUCT('empty'", empty)
        self.assertNotIn("MANIFOLD_SOLID_BREP", empty)
        self.assertNotIn("ADVANCED_FACE", empty)

        whole = mc.step_assembly("mixed_up_references.step").split("\n")
        mixed = mc.step_mixed_up_references("mixed_up_references.step").split("\n")
        changed = [(a, b) for a, b in zip(whole, mixed, strict=True) if a != b]
        self.assertEqual([a.split("(")[0].split(" = ")[1] for a, _ in changed],
                         ["LINE", "VECTOR", "ITEM_DEFINED_TRANSFORMATION"])
        kind_of = {line.split(" = ")[0]: line.split(" = ")[1].split("(")[0] for line in whole if line.startswith("#")}
        import re
        new_references = [(set(re.findall(r"#\d+", b)) - set(re.findall(r"#\d+", a))).pop() for a, b in changed]
        self.assertEqual([kind_of[r] for r in new_references], ["CARTESIAN_POINT", "CARTESIAN_POINT", "DIRECTION"])

        whole = mc.step_assembly("lines_lost.step").splitlines()
        left = mc.step_lines_lost("lines_lost.step").splitlines()
        gone = [line.split("(")[0] for line in whole if line not in left]
        self.assertEqual(gone, ["#61 = DIRECTION", "#190 = LINE", "#245 = CARTESIAN_POINT"])
        self.assertEqual(len(left), len(whole) - 3)

        scrap = mc.step_scrap("scrap.step")
        self.assertEqual(scrap.count("MANIFOLD_SOLID_BREP("), 1)
        self.assertEqual(scrap.count("SHELL_BASED_SURFACE_MODEL("), 1)
        self.assertEqual(scrap.count("OPEN_SHELL("), 1)
        self.assertEqual(scrap.count("ADVANCED_FACE("), 7)
        self.assertEqual(scrap.count("EDGE_CURVE("), 15)
        self.assertEqual(scrap.count("NEXT_ASSEMBLY_USAGE_OCCURRENCE("), 2)
        for product in ("box", "scrap", "box with a scrap"):
            self.assertIn(f"PRODUCT('{product}','{product}'", scrap)

        other = mc.step_names_another_file("names_another_file.step")
        self.assertEqual(other.count("MANIFOLD_SOLID_BREP("), 1)
        self.assertIn("DOCUMENT_FILE(", other)
        self.assertIn("APPLIED_DOCUMENT_REFERENCE(", other)
        self.assertIn("APPLIED_EXTERNAL_IDENTIFICATION_ASSIGNMENT('secret.step'", other)

def read_project(path):
    import json
    import xml.etree.ElementTree as ET
    with zipfile.ZipFile(path) as z:
        names = set(z.namelist())
        settings = ET.fromstring(z.read("Metadata/model_settings.config"))
        project = json.loads(z.read("Metadata/project_settings.config"))
        main = z.read("3D/3dmodel.model").decode()
    return names, settings, project, main

class ProjectTests(unittest.TestCase):
    def test_committed_projects_match_generator(self):

        with tempfile.TemporaryDirectory() as d:
            for name, make in mc.PROJECTS.items():
                with self.subTest(name=name):
                    make(Path(d) / name)
                    committed = ROOT / "tests/corpus" / "generated" / name
                    self.assertTrue(committed.exists(), f"{name} missing; run tools/make_corpus.py")
                    self.assertEqual(committed.read_bytes(), (Path(d) / name).read_bytes())

    def test_two_plates_has_named_plates_with_thumbnails(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "p.3mf"
            mc.two_plates(path)
            names, settings, project, main = read_project(path)
        plates = settings.findall("plate")
        self.assertEqual([p.find("metadata[@key='plater_name']").get("value") for p in plates], ["Cubes", "Cylinder"])
        self.assertEqual([len(p.findall("model_instance")) for p in plates], [2, 1])
        self.assertLessEqual({"Metadata/plate_1.png", "Metadata/plate_2.png"}, names)
        self.assertIn('<metadata name="OrcaSlicer">2.5.3</metadata>', main)
        self.assertEqual(project["filament_settings_id"], ["PLA"])

    def test_parts_and_modifiers_has_every_part_type_and_two_filaments(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "p.3mf"
            mc.parts_and_modifiers(path)
            _, settings, project, _ = read_project(path)
        subtypes = [p.get("subtype") for p in settings.iter("part")]
        self.assertEqual(subtypes, ["normal_part", "normal_part", "negative_part", "modifier_part", "support_enforcer"])
        self.assertEqual(len(project["filament_settings_id"]), 2)
        self.assertEqual(len(project["filament_colour"]), 2)
        self.assertEqual(project["flush_volumes_matrix"], ["0", "280", "280", "0"])

    def test_object_settings_are_written_where_orcaslicer_reads_them(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "p.3mf"
            mc.object_settings(path)
            names, settings, project, _ = read_project(path)
            with zipfile.ZipFile(path) as z:
                ranges = ET.fromstring(z.read("Metadata/layer_config_ranges.xml"))
        objects = settings.findall("object")
        self.assertEqual([o.find("metadata[@key='name']").get("value") for o in objects], ["wide walls", "tower"])
        self.assertEqual(objects[0].find("metadata[@key='outer_wall_line_width']").get("value"), "0.8")
        parts = objects[1].findall("part")
        self.assertEqual([p.get("subtype") for p in parts], ["normal_part", "modifier_part"])
        self.assertEqual(parts[0].find("metadata[@key='inner_wall_line_width']").get("value"), "0.7")
        self.assertEqual(parts[1].find("metadata[@key='sparse_infill_line_width']").get("value"), "0.9")
        # Height ranges name their object by its place in the file, counted from 1.
        self.assertEqual([o.get("id") for o in ranges.findall("object")], ["2"])
        only = ranges.find("object/range")
        self.assertEqual((only.get("min_z"), only.get("max_z")), ("20", "30"))
        self.assertEqual({o.get("opt_key"): o.text for o in only.findall("option")}, {"extruder": "0", "layer_height": "0.16"})
        self.assertEqual(len(project["filament_settings_id"]), 1)

    def test_odd_object_settings_hold_every_case_the_engine_must_drop_or_refuse(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "p.3mf"
            mc.odd_object_settings(path)
            _, settings, project, _ = read_project(path)
            with zipfile.ZipFile(path) as z:
                ranges = ET.fromstring(z.read("Metadata/layer_config_ranges.xml"))
        odd, thick, no_speed = settings.findall("object")
        self.assertEqual(odd.find("metadata[@key='skirt_loops']").get("value"), "7")
        self.assertEqual(odd.find("metadata[@key='enable_overhang_speed']").get("value"), "")
        self.assertEqual(no_speed.find("metadata[@key='outer_wall_speed']").get("value"), "")
        modifier = odd.findall("part")[1]
        self.assertEqual(modifier.get("subtype"), "modifier_part")
        self.assertEqual([m.get("key") for m in modifier.findall("metadata")], ["name", "matrix", "extruder"])
        self.assertEqual(thick.find("metadata[@key='layer_height']").get("value"), "0.9")
        spans = {o.get("id"): [(r.get("min_z"), r.get("max_z"), r.find("option[@opt_key='layer_height']")) for r in o.findall("range")]
                 for o in ranges.findall("object")}
        self.assertEqual([(lo, hi, None if h is None else h.text) for lo, hi, h in spans["1"]],
                         [("2", "6", None), ("12", "8", "0.16"), ("14", "18", "0")])
        self.assertEqual([(lo, hi, h.text) for lo, hi, h in spans["2"]], [("2", "6", "0.01")])
        self.assertEqual([p.find("metadata[@key='plater_name']").get("value") for p in settings.findall("plate")], ["Dropped", "Refused"])
        self.assertEqual(len(project["filament_settings_id"]), 2)

    def test_object_setting_places_hold_a_moved_part_misplaced_settings_and_twins(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "p.3mf"
            mc.object_setting_places(path)
            _, settings, _, _ = read_project(path)
            with zipfile.ZipFile(path) as z:
                ranges = ET.fromstring(z.read("Metadata/layer_config_ranges.xml"))
        shifted, first_twin, second_twin = settings.findall("object")
        part, band, supports_only = shifted.findall("part")
        # Only the part has a place of its own in the object: 15 mm along X, written row by row.
        self.assertEqual(part.find("metadata[@key='matrix']").get("value"), "1 0 0 15 0 1 0 0 0 0 1 0 0 0 0 1")
        self.assertEqual(band.find("metadata[@key='matrix']").get("value"), "1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1")
        self.assertEqual({m.get("key") for m in part.findall("metadata")},
                         {"name", "matrix", "extruder", "layer_height", "enable_support", "wall_loops"})
        self.assertEqual({m.get("key") for m in band.findall("metadata")}, {"name", "matrix", "extruder", "sparse_infill_density", "brim_width"})
        self.assertEqual({m.get("key") for m in supports_only.findall("metadata")}, {"name", "matrix", "extruder", "enable_support"})
        only = ranges.find("object[@id='1']/range")
        self.assertEqual({o.get("opt_key"): o.text for o in only.findall("option")},
                         {"extruder": "0", "layer_height": "0.12", "brim_width": "5", "wall_loops": "2"})
        self.assertEqual([o.find("metadata[@key='name']").get("value") for o in (first_twin, second_twin)], ["twin", "twin"])
        self.assertIsNone(first_twin.find("metadata[@key='wall_loops']"))
        self.assertEqual(second_twin.find("metadata[@key='wall_loops']").get("value"), "5")
        self.assertEqual([p.find("metadata[@key='plater_name']").get("value") for p in settings.findall("plate")], ["Moved part", "Twins"])

    def test_projects_without_height_ranges_have_no_ranges_file(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "p.3mf"
            mc.two_plates(path)
            names, _, _, _ = read_project(path)
        self.assertNotIn("Metadata/layer_config_ranges.xml", names)

    def test_painting_and_copies_are_written(self):
        tri = (((0, 0, 0), (1, 0, 0), (0, 1, 0)),)
        self.assertIn('paint_seam="4"', mc.mesh_xml(1, tri, {0: {"paint_seam": "4"}}))
        self.assertNotIn("paint", mc.mesh_xml(1, tri))
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "c.3mf"
            mc.copies_on_two_plates(path)
            _, settings, _, main = read_project(path)
        self.assertEqual(main.count('<item objectid="100"'), 2)
        plates = settings.findall("plate")
        self.assertEqual([[i.find("metadata[@key='instance_id']").get("value") for i in p.findall("model_instance")]
                          for p in plates], [["0"], ["1"], []])

    def test_png_is_a_valid_image(self):
        data = mc.png(4, 3, (1, 2, 3))
        self.assertEqual(data[:8], b"\x89PNG\r\n\x1a\n")
        width, height = struct.unpack(">II", data[16:24])
        self.assertEqual((width, height), (4, 3))

if __name__ == "__main__":
    unittest.main()
