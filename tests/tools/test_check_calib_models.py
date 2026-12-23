import hashlib
import io
import os
import stat
import struct
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
import check_calib_models as ccm  # noqa: E402


def mesh(vertices=((0, 0, 0), (1, 0, 0), (0, 1, 0), (0, 0, 1)), faces=((0, 2, 1), (0, 1, 3), (0, 3, 2), (1, 2, 3))):
    data = ccm.MAGIC + struct.pack("<II", len(vertices), len(faces))
    for v in vertices:
        data += struct.pack("<3f", *v)
    for f in faces:
        data += struct.pack("<3I", *f)
    return data


def digest(data):
    return hashlib.sha256(data).hexdigest()


class Folders:
    """A models folder and an OrcaSlicer tree with one tower and one flow rate model."""

    def __init__(self, tmp):
        self.models = Path(tmp) / "models"
        self.orca = Path(tmp) / "orca"
        self.tower = mesh()
        self.drc = b"DRACO tower"
        self.flow = b"PK\x03\x04 flow model"
        self.models.mkdir()
        (self.orca / "resources" / "calib" / "t").mkdir(parents=True)
        (self.models / "tower.mesh").write_bytes(self.tower)
        (self.models / "flow.3mf").write_bytes(self.flow)
        (self.orca / "resources" / "calib" / "t" / "tower.drc").write_bytes(self.drc)
        (self.orca / "resources" / "calib" / "flow.3mf").write_bytes(self.flow)
        self.write_sources()
        # Stands in for the Draco decoder: writes the bytes of the file named by DECODED.
        self.converter = Path(tmp) / "converter"
        self.converter.write_text(
            f"#!{sys.executable}\nimport os, sys\nopen(sys.argv[2], 'wb').write(open(os.environ['DECODED'], 'rb').read())\n")
        self.converter.chmod(self.converter.stat().st_mode | stat.S_IXUSR)
        self.decoded = Path(tmp) / "decoded"
        self.decoded.write_bytes(self.tower)
        os.environ["DECODED"] = str(self.decoded)

    def write_sources(self, tower=None, drc=None, flow=None):
        (self.models / "SOURCES.tsv").write_text(
            "# comment\n\n"
            f"tower.mesh\t{digest(tower or self.tower)}\tcalib/t/tower.drc\t{digest(drc or self.drc)}\n"
            f"flow.3mf\t{digest(flow or self.flow)}\tcalib/flow.3mf\t{digest(flow or self.flow)}\n")

    def check(self, orca=True, converter=True):
        out = io.StringIO()
        problems = ccm.check(self.models, ccm.read_sources(self.models / "SOURCES.tsv"), self.orca if orca else None,
                             self.converter if converter else None, out)
        return problems, out.getvalue()


class CheckCalibModelsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.addCleanup(os.environ.pop, "DECODED", None)
        self.f = Folders(self.tmp.name)

    def test_the_same_files_pass_at_every_depth(self):
        for orca, converter, depth in ((False, False, "listed files only"), (True, False, "towers not decoded again"), (True, True, "decoded again")):
            problems, out = self.f.check(orca, converter)
            self.assertEqual(problems, [])
            self.assertIn(depth, out)
            self.assertIn("2 calibration models checked", out)

    def test_a_changed_model_is_found_without_orca(self):
        (self.f.models / "flow.3mf").write_bytes(self.f.flow + b"!")
        problems, _ = self.f.check(orca=False, converter=False)
        self.assertEqual(problems, ["flow.3mf: is not the file SOURCES.tsv lists"])

    def test_a_missing_model_is_found(self):
        (self.f.models / "tower.mesh").unlink()
        self.assertEqual(self.f.check()[0], ["tower.mesh: missing"])

    def test_a_model_that_is_not_listed_is_found(self):
        (self.f.models / "extra.mesh").write_bytes(mesh())
        self.assertEqual(self.f.check()[0], ["extra.mesh: not listed in SOURCES.tsv"])

    def test_a_tower_changed_together_with_its_listed_hash_is_found_by_decoding_again(self):
        other = mesh(vertices=((0, 0, 0), (2, 0, 0), (0, 2, 0), (0, 0, 2)))
        (self.f.models / "tower.mesh").write_bytes(other)
        self.f.write_sources(tower=other)
        self.assertEqual(self.f.check(converter=False)[0], [])
        self.assertEqual(self.f.check()[0], ["tower.mesh: decoding OrcaSlicer's calib/t/tower.drc gives another tower"])

    def test_another_upstream_file_is_found(self):
        (self.f.orca / "resources" / "calib" / "t" / "tower.drc").write_bytes(b"another tower")
        self.assertEqual(self.f.check()[0], ["tower.mesh: OrcaSlicer's calib/t/tower.drc is not the file it was made from"])
        (self.f.orca / "resources" / "calib" / "flow.3mf").unlink()
        self.assertIn("flow.3mf: OrcaSlicer's calib/flow.3mf is missing", self.f.check()[0])

    def test_a_flow_model_must_be_upstreams_file_itself(self):
        changed = self.f.flow + b"!"
        (self.f.models / "flow.3mf").write_bytes(changed)
        (self.f.models / "SOURCES.tsv").write_text(
            f"flow.3mf\t{digest(changed)}\tcalib/flow.3mf\t{digest(self.f.flow)}\n"
            f"tower.mesh\t{digest(self.f.tower)}\tcalib/t/tower.drc\t{digest(self.f.drc)}\n")
        self.assertEqual(self.f.check()[0], ["flow.3mf: differs from OrcaSlicer's calib/flow.3mf"])

    def test_a_decoder_that_fails_is_a_problem(self):
        self.f.decoded.unlink()
        problems, _ = self.f.check()
        self.assertEqual(len(problems), 1)
        self.assertIn("tower.mesh: could not decode OrcaSlicer's calib/t/tower.drc", problems[0])

    def test_damaged_towers_are_named(self):
        good = mesh()
        cases = {
            "not a tower file": b"PSMESH2\n" + good[8:],
            "no triangles": ccm.MAGIC + struct.pack("<II", 3, 0) + b"\0" * 36,
            "bytes do not hold": good + b"\0",
            "a triangle names a corner that is not there": mesh(faces=((0, 1, 4),)),
        }
        for wanted, data in cases.items():
            self.assertIn(wanted, ccm.mesh_problem(data))
            (self.f.models / "tower.mesh").write_bytes(data)
            self.f.write_sources(tower=data)
            problems, _ = self.f.check(orca=False, converter=False)
            self.assertEqual(len(problems), 1, wanted)
            self.assertIn(wanted, problems[0])
        self.assertIsNone(ccm.mesh_problem(good))

    def test_the_list_must_have_four_fields(self):
        (self.f.models / "SOURCES.tsv").write_text("tower.mesh\tabc\n")
        with self.assertRaises(ValueError):
            ccm.read_sources(self.f.models / "SOURCES.tsv")
        self.assertEqual(ccm.main(["--models", str(self.f.models)]), 2)

    def test_main_returns_one_for_a_difference_and_two_for_a_missing_folder(self):
        self.assertEqual(ccm.main(["--models", str(self.f.models), "--orca", str(self.f.orca), "--converter", str(self.f.converter)]), 0)
        (self.f.models / "flow.3mf").write_bytes(b"other")
        self.assertEqual(ccm.main(["--models", str(self.f.models)]), 1)
        self.assertEqual(ccm.main(["--models", str(self.f.models), "--orca", str(Path(self.tmp.name) / "nowhere")]), 2)

    def test_the_repository_models_are_the_listed_ones(self):
        self.assertEqual(ccm.check(ccm.MODELS, ccm.read_sources(ccm.SOURCES), out=io.StringIO()), [])
        self.assertEqual(len(ccm.read_sources(ccm.SOURCES)), 5)

    def test_the_converter_script_pins_dracos_release(self):
        script = (ROOT / "tools" / "calib" / "build_converter.sh").read_text()
        self.assertIn("DRACO_TAG=1.5.7", script)
        self.assertRegex(script, r"DRACO_COMMIT=[0-9a-f]{40}\n")
        self.assertIn('"$got" != "$DRACO_COMMIT"', script)


if __name__ == "__main__":
    unittest.main()
