#!/usr/bin/env python3
import math
import struct
import json
import sys
import zipfile
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PROFILE_PROJECT = ROOT / "test-corpus" / "orca" / "ender3pro_profile.3mf"
BED = 220.0
PLATE_GAP = 1.2

BOX_QUADS = [(0, 2, 3, 1), (4, 5, 7, 6), (0, 1, 5, 4), (2, 6, 7, 3), (0, 4, 6, 2), (1, 3, 7, 5)]

def box_corners(sx, sy, sz):
    return [(x * sx, y * sy, z * sz) for z in (0, 1) for y in (0, 1) for x in (0, 1)]

def box(sx, sy, sz):
    v = box_corners(sx, sy, sz)
    quads = BOX_QUADS
    tris = []
    for a, b, c, d in quads:
        tris += [(v[a], v[b], v[c]), (v[a], v[c], v[d])]
    return tris

def cylinder(r, h, n=64):
    tris = []
    for i in range(n):
        a0, a1 = 2 * math.pi * i / n, 2 * math.pi * (i + 1) / n
        p0, p1 = (r * math.cos(a0), r * math.sin(a0)), (r * math.cos(a1), r * math.sin(a1))
        tris.append(((0, 0, 0), (p1[0], p1[1], 0), (p0[0], p0[1], 0)))
        tris.append(((0, 0, h), (p0[0], p0[1], h), (p1[0], p1[1], h)))
        tris.append(((p0[0], p0[1], 0), (p1[0], p1[1], 0), (p1[0], p1[1], h)))
        tris.append(((p0[0], p0[1], 0), (p1[0], p1[1], h), (p0[0], p0[1], h)))
    return tris

def rotate_x(tris, deg):
    c, s = math.cos(math.radians(deg)), math.sin(math.radians(deg))
    return [tuple((x, y * c - z * s, y * s + z * c) for x, y, z in t) for t in tris]

def normal(t):
    (ax, ay, az), (bx, by, bz), (cx, cy, cz) = t
    ux, uy, uz, vx, vy, vz = bx - ax, by - ay, bz - az, cx - ax, cy - ay, cz - az
    n = (uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx)
    length = math.sqrt(sum(k * k for k in n)) or 1.0
    return tuple(k / length for k in n)

def write_stl(path, tris):
    with open(path, "wb") as f:
        f.write(b"PocketSlicer test corpus".ljust(80, b" "))
        f.write(struct.pack("<I", len(tris)))
        for t in tris:
            f.write(struct.pack("<3f", *normal(t)))
            for p in t:
                f.write(struct.pack("<3f", *p))
            f.write(b"\0\0")

MODELS = {

    "cube_20mm.stl": lambda: box(20, 20, 20),

    "cube_20mm_in_inches.stl": lambda: box(20 / 25.4, 20 / 25.4, 20 / 25.4),

    "cube_20mm_in_cm.stl": lambda: box(2, 2, 2),

    "oversized_300mm.stl": lambda: box(300, 40, 20),

    "tilted_cylinder.stl": lambda: rotate_x(cylinder(15, 40), 30),

    "open_cube.stl": lambda: box(20, 20, 20)[:-1],
}

OPEN_MODELS = {"open_cube.stl"}

def obj_number(value):
    return repr(float(value))

def obj_triangles(name, tris):
    """An OBJ of triangles that share vertices, numbered in the order the triangles first use them."""
    index, faces = {}, []
    for t in tris:
        faces.append([index.setdefault(p, len(index) + 1) for p in t])
    lines = ["# PocketSlicer test corpus", "o " + name]
    lines += ["v " + " ".join(obj_number(k) for k in p) for p in index]
    lines += ["f " + " ".join(str(i) for i in face) for face in faces]
    return "\n".join(lines) + "\n"

def obj_quad_box(name, sx, sy, sz):
    """A box as a modelling program exports it: a material file, normals, texture coordinates and
    four-cornered faces. The material file is not part of the corpus; a phone never gets it either."""
    corners = box_corners(sx, sy, sz)
    lines = ["# PocketSlicer test corpus", "mtllib " + name + ".mtl", "o " + name]
    lines += ["v " + " ".join(obj_number(k) for k in p) for p in corners]
    lines += ["vt 0.0 0.0", "vt 1.0 0.0", "vt 1.0 1.0", "vt 0.0 1.0"]
    for quad in BOX_QUADS:
        a, b, c = (corners[i] for i in quad[:3])
        lines.append("vn " + " ".join(obj_number(round(k, 6) + 0.0) for k in normal((a, b, c))))
    lines += ["usemtl Material", "s 0"]
    for n, quad in enumerate(BOX_QUADS, start=1):
        lines.append("f " + " ".join(f"{corner + 1}/{t}/{n}" for t, corner in enumerate(quad, start=1)))
    return "\n".join(lines) + "\n"

OBJ_MODELS = {

    "cube_20mm.obj": lambda: obj_triangles("cube_20mm", box(20, 20, 20)),

    "cube_20mm_quads.obj": lambda: obj_quad_box("cube_20mm_quads", 20, 20, 20),
}

def write_obj(path, text):
    Path(path).write_text(text, encoding="ascii", newline="\n")

def translate(tris, dx, dy, dz):
    return [tuple((x + dx, y + dy, z + dz) for x, y, z in t) for t in tris]

def centered_box(sx, sy, sz):
    return translate(box(sx, sy, sz), -sx / 2, -sy / 2, 0)

def png(width, height, rgb):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    rows = b"".join(b"\0" + bytes(rgb) * width for _ in range(height))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))

def mesh_xml(object_id, tris, paint=None):
    paint = paint or {}
    index, vertices, faces = {}, [], []
    for t in tris:
        ids = []
        for p in t:
            key = tuple(round(k, 6) for k in p)
            if key not in index:
                index[key] = len(vertices)
                vertices.append(key)
            ids.append(index[key])
        faces.append(ids)
    v = "".join(f'     <vertex x="{x:g}" y="{y:g}" z="{z:g}"/>\n' for x, y, z in vertices)
    f = "".join(f'     <triangle v1="{a}" v2="{b}" v3="{c}"'
                + "".join(f' {k}="{val}"' for k, val in sorted(paint.get(i, {}).items())) + '/>\n'
                for i, (a, b, c) in enumerate(faces))
    return (f'  <object id="{object_id}" type="model">\n   <mesh>\n    <vertices>\n{v}    </vertices>\n'
            f'    <triangles>\n{f}    </triangles>\n   </mesh>\n  </object>\n')

MODEL_NS = ('xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02" '
            'xmlns:BambuStudio="http://schemas.bambulab.com/package/2021" '
            'xmlns:p="http://schemas.microsoft.com/3dmanufacturing/production/2015/06" requiredextensions="p"')

def layer_ranges_xml(objects):
    """Height ranges as OrcaSlicer saves them: per object (counted from 1), a span in mm with its own settings."""
    out = ['<?xml version="1.0" encoding="utf-8"?>\n<objects>\n']
    for number, obj in enumerate(objects, start=1):
        if not obj.get("ranges"):
            continue
        out.append(f' <object id="{number}">\n')
        for low, high, settings in obj["ranges"]:
            out.append(f'  <range min_z="{low:g}" max_z="{high:g}">\n')
            out.extend(f'   <option opt_key="{k}">{v}</option>\n' for k, v in settings.items())
            out.append('  </range>\n')
        out.append(' </object>\n')
    out.append('</objects>\n')
    return "".join(out)

def write_project(path, objects, plates, filaments=1):
    sub_objects, components, build, config_objects = [], [], [], []
    next_id = 1
    for i, obj in enumerate(objects):
        parent = 100 + i
        parts_xml, comps = [], []
        for name, subtype, tris, settings, *paint in obj["parts"]:
            sub_objects.append(mesh_xml(next_id, tris, paint[0] if paint else None))
            comps.append(f'    <component p:path="/3D/Objects/object_1.model" objectid="{next_id}" '
                         'transform="1 0 0 0 1 0 0 0 1 0 0 0"/>\n')
            meta = "".join(f'      <metadata key="{k}" value="{v}"/>\n' for k, v in settings.items())
            # A part's own place in its object, row by row; OrcaSlicer saves the mesh where it shows.
            dx, dy, dz = obj.get("moved", {}).get(name, (0, 0, 0))
            parts_xml.append(f'    <part id="{next_id}" subtype="{subtype}">\n      <metadata key="name" value="{name}"/>\n'
                             f'      <metadata key="matrix" value="1 0 0 {dx:g} 0 1 0 {dy:g} 0 0 1 {dz:g} 0 0 0 1"/>\n'
                             f'{meta}    </part>\n')
            next_id += 1
        components.append(f'  <object id="{parent}" type="model">\n   <components>\n{"".join(comps)}   </components>\n  </object>\n')
        for x, y in [(obj["x"], obj["y"]), *obj.get("copies", [])]:
            build.append(f'  <item objectid="{parent}" transform="1 0 0 0 1 0 0 0 1 {x:g} {y:g} 0" printable="1"/>\n')
        meta = "".join(f'    <metadata key="{k}" value="{v}"/>\n' for k, v in obj.get("settings", {}).items())
        config_objects.append(f'  <object id="{parent}">\n    <metadata key="name" value="{obj["name"]}"/>\n{meta}'
                              f'{"".join(parts_xml)}  </object>\n')
    plates_xml = []
    for n, (plate_name, members) in enumerate(plates, start=1):
        members = [m if isinstance(m, tuple) else (m, 0) for m in members]
        inst = "".join(f'    <model_instance>\n      <metadata key="object_id" value="{100 + m}"/>\n'
                       f'      <metadata key="instance_id" value="{k}"/>\n      <metadata key="identify_id" value="{500 + 10 * m + k}"/>\n'
                       '    </model_instance>\n' for m, k in members)
        plates_xml.append(f'  <plate>\n    <metadata key="plater_id" value="{n}"/>\n    <metadata key="plater_name" value="{plate_name}"/>\n'
                          f'    <metadata key="locked" value="false"/>\n    <metadata key="thumbnail_file" value="Metadata/plate_{n}.png"/>\n'
                          f'{inst}  </plate>\n')

    main = ('<?xml version="1.0" encoding="UTF-8"?>\n'
            f'<model unit="millimeter" xml:lang="en-US" {MODEL_NS}>\n'
            ' <metadata name="Application">BambuStudio-02.08.01.55</metadata>\n'
            ' <metadata name="OrcaSlicer">2.5.3</metadata>\n'
            ' <metadata name="BambuStudio:3mfVersion">1</metadata>\n'
            f' <resources>\n{"".join(components)} </resources>\n <build>\n{"".join(build)} </build>\n</model>\n')
    sub = ('<?xml version="1.0" encoding="UTF-8"?>\n'
           f'<model unit="millimeter" xml:lang="en-US" {MODEL_NS}>\n'
           ' <metadata name="BambuStudio:3mfVersion">1</metadata>\n'
           f' <resources>\n{"".join(sub_objects)} </resources>\n <build/>\n</model>\n')
    model_settings = ('<?xml version="1.0" encoding="UTF-8"?>\n<config>\n'
                      f'{"".join(config_objects)}{"".join(plates_xml)}</config>\n')
    with zipfile.ZipFile(PROFILE_PROJECT) as src:
        project_settings = src.read("Metadata/project_settings.config")
        content_types = src.read("[Content_Types].xml")
        rels = src.read("_rels/.rels")
    if filaments > 1:
        settings = json.loads(project_settings)
        for key in ("filament_settings_id", "filament_colour"):
            settings[key] = settings[key] * filaments

        settings["flush_volumes_matrix"] = ["0" if a == b else "280" for a in range(filaments) for b in range(filaments)]
        project_settings = json.dumps(settings, indent=4, sort_keys=True).encode()
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:

        def add(name, data):
            z.writestr(zipfile.ZipInfo(name, date_time=(2026, 12, 18, 0, 0, 0)), data)
        add("[Content_Types].xml", content_types)
        add("_rels/.rels", rels)
        add("3D/3dmodel.model", main)
        add("3D/_rels/3dmodel.model.rels",
            '<?xml version="1.0" encoding="UTF-8"?>\n<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">\n'
            ' <Relationship Target="/3D/Objects/object_1.model" Id="rel-1" '
            'Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/>\n</Relationships>\n')
        add("3D/Objects/object_1.model", sub)
        add("Metadata/project_settings.config", project_settings)
        add("Metadata/model_settings.config", model_settings)
        if any(obj.get("ranges") for obj in objects):
            add("Metadata/layer_config_ranges.xml", layer_ranges_xml(objects))
        for n, _ in enumerate(plates, start=1):
            add(f"Metadata/plate_{n}.png", png(32, 32, (40 * n, 120, 200)))

def two_plates(path):
    plate2 = BED * PLATE_GAP
    write_project(path, [
        {"name": "cube A", "x": 40, "y": 110, "parts": [("cube A", "normal_part", centered_box(20, 20, 20), {})]},
        {"name": "cube B", "x": 160, "y": 110, "parts": [("cube B", "normal_part", centered_box(20, 20, 10), {})]},
        {"name": "cylinder", "x": plate2 + 110, "y": 110, "parts": [("cylinder", "normal_part", cylinder(15, 30), {})]},
    ], [("Cubes", [0, 1]), ("Cylinder", [2])])

def parts_and_modifiers(path):
    write_project(path, [{
        "name": "block", "x": 110, "y": 110, "settings": {"extruder": "1", "wall_loops": "5"},
        "parts": [
            ("body", "normal_part", centered_box(30, 30, 20), {"extruder": "1"},
             {0: {"paint_seam": "4", "paint_fuzzy_skin": "4"}}),
            ("tab", "normal_part", translate(centered_box(10, 10, 5), 20, 0, 0), {"extruder": "2", "sparse_infill_density": "50%"}),
            ("hole", "negative_part", translate(cylinder(4, 30), 0, 0, -5), {}),
            ("denser top", "modifier_part", translate(centered_box(30, 30, 5), 0, 0, 15), {"sparse_infill_density": "80%"}),
            ("support here", "support_enforcer", translate(centered_box(5, 5, 5), 0, 0, 0), {}),
        ],
    }], [("", [0])], filaments=2)

def object_settings(path):
    """Two objects that carry settings of their own, as OrcaSlicer saves them: on the object, on a
    part, in a modifier and in a height range. Each setting shows in the G-code's comments."""
    write_project(path, [
        {"name": "wide walls", "x": 50, "y": 110, "settings": {"extruder": "1", "outer_wall_line_width": "0.8"},
         "parts": [("wide walls", "normal_part", centered_box(20, 20, 10), {"extruder": "1"})]},
        {"name": "tower", "x": 160, "y": 110, "settings": {"extruder": "1"},
         "parts": [
             ("tower", "normal_part", centered_box(20, 20, 30), {"extruder": "1", "inner_wall_line_width": "0.7"}),
             ("wide infill", "modifier_part", translate(centered_box(20, 20, 6), 0, 0, 8),
              {"extruder": "0", "sparse_infill_line_width": "0.9"}),
         ],
         "ranges": [(20, 30, {"extruder": "0", "layer_height": "0.16"})]},
    ], [("", [0, 1])])

def odd_object_settings(path):
    """Object settings a careful reader must drop or refuse. Plate 1: a modifier that only chooses a
    filament, height ranges without a layer height or a span, a printer setting and an empty list on
    an object. Plate 2: layer heights of its own that the profile's nozzle cannot print, and a speed
    without a number, which OrcaSlicer reads as 0 (a list of switches without a value is read as
    an empty list, a list of numbers as one 0)."""
    plate2 = BED * PLATE_GAP
    write_project(path, [
        {"name": "odd", "x": 110, "y": 110,
         "settings": {"extruder": "1", "skirt_loops": "7", "enable_overhang_speed": "", "wall_loops": "2"},
         "parts": [
             ("odd", "normal_part", centered_box(20, 20, 20), {"extruder": "1"}),
             ("other filament", "modifier_part", translate(centered_box(20, 20, 4), 0, 0, 4), {"extruder": "2"}),
         ],
         "ranges": [(2, 6, {"extruder": "0"}), (12, 8, {"extruder": "0", "layer_height": "0.16"}),
                    (14, 18, {"extruder": "0", "layer_height": "0"})]},
        {"name": "too thick", "x": plate2 + 50, "y": 110, "settings": {"extruder": "1", "layer_height": "0.9"},
         "parts": [("too thick", "normal_part", centered_box(20, 20, 20), {"extruder": "1"})],
         "ranges": [(2, 6, {"extruder": "0", "layer_height": "0.01"})]},
        {"name": "no speed", "x": plate2 + 160, "y": 110, "settings": {"extruder": "1", "outer_wall_speed": ""},
         "parts": [("no speed", "normal_part", centered_box(20, 20, 20), {"extruder": "1"})]},
    ], [("Dropped", [0]), ("Refused", [1, 2])], filaments=2)

def object_setting_places(path):
    """Settings in places where OrcaSlicer does not apply them, a part with a place of its own in its
    object, and two objects of one name. Plate 1: a part and a modifier carry object settings (layer
    height, supports, brim) beside ones they may carry, a modifier carries nothing else, and a height
    range carries a brim. Plate 2: of two objects called "twin" only the second has a setting."""
    plate2 = BED * PLATE_GAP
    write_project(path, [
        {"name": "shifted", "x": 110, "y": 110, "settings": {"extruder": "1"}, "moved": {"shifted": (15, 0, 0)},
         "parts": [
             ("shifted", "normal_part", centered_box(20, 20, 10),
              {"extruder": "1", "layer_height": "0.9", "enable_support": "1", "wall_loops": "4"}),
             ("band", "modifier_part", translate(centered_box(20, 20, 4), 0, 0, 2),
              {"extruder": "0", "sparse_infill_density": "60%", "brim_width": "5"}),
             ("supports only", "modifier_part", translate(centered_box(10, 10, 4), 0, 0, 2), {"extruder": "0", "enable_support": "1"}),
         ],
         "ranges": [(6, 10, {"extruder": "0", "layer_height": "0.12", "brim_width": "5", "wall_loops": "2"})]},
        {"name": "twin", "x": plate2 + 80, "y": 110, "settings": {"extruder": "1"},
         "parts": [("twin", "normal_part", centered_box(20, 20, 20), {"extruder": "1"})]},
        {"name": "twin", "x": plate2 + 140, "y": 110, "settings": {"extruder": "1", "wall_loops": "5"},
         "parts": [("twin", "normal_part", centered_box(20, 20, 20), {"extruder": "1"})]},
    ], [("Moved part", [0]), ("Twins", [1, 2])])

def at_bed_edge(path):
    write_project(path, [{"name": "edge cube", "x": 12, "y": 110,
                          "parts": [("edge cube", "normal_part", centered_box(20, 20, 20), {})]}], [("", [0])])

def copies_on_two_plates(path):
    plate2 = BED * PLATE_GAP
    write_project(path, [{"name": "cube", "x": 60, "y": 60, "copies": [(plate2 + 110, 110)],
                          "parts": [("cube", "normal_part", centered_box(20, 20, 20), {})]}],
                  [("First", [(0, 0)]), ("Second", [(0, 1)]), ("Empty", [])])

# Calibration prints, as the app describes one to the engine in place of a model file. The ranges
# are the ones OrcaSlicer's dialogs start with for the test profile: a direct drive extruder and PLA.
CALIBRATIONS = {
    "calibration_pressure_advance.pscal": {"test": "pressure-advance", "start": 0, "end": 0.1, "step": 0.002},
    "calibration_temperature.pscal": {"test": "temperature", "start": 230, "end": 190, "step": 5},
    "calibration_retraction.pscal": {"test": "retraction", "start": 0, "end": 2, "step": 0.1},
    "calibration_flow_rate_1.pscal": {"test": "flow-rate-1"},
    "calibration_flow_rate_2.pscal": {"test": "flow-rate-2"},
}

def write_calibration(path, calibration):
    Path(path).write_text(json.dumps(calibration, separators=(",", ":")) + "\n", encoding="ascii", newline="\n")

PROJECTS = {
    "project_two_plates.3mf": two_plates,
    "project_parts_and_modifiers.3mf": parts_and_modifiers,
    "project_at_bed_edge.3mf": at_bed_edge,
    "project_copies.3mf": copies_on_two_plates,
    "project_object_settings.3mf": object_settings,
    "project_odd_object_settings.3mf": odd_object_settings,
    "project_object_setting_places.3mf": object_setting_places,
}

def main():
    out = Path(sys.argv[1] if len(sys.argv) > 1 else "test-corpus/generated")
    out.mkdir(parents=True, exist_ok=True)
    for name, make in MODELS.items():
        write_stl(out / name, make())
        print(out / name)
    for name, make in OBJ_MODELS.items():
        write_obj(out / name, make())
        print(out / name)
    for name, make in PROJECTS.items():
        make(out / name)
        print(out / name)
    for name, calibration in CALIBRATIONS.items():
        write_calibration(out / name, calibration)
        print(out / name)

if __name__ == "__main__":
    main()
