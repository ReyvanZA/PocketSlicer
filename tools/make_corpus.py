#!/usr/bin/env python3
"""Generate the synthetic part of the PocketSlicer test corpus.

Each model targets one behaviour in the plan. Run:
    python3 tools/make_corpus.py test-corpus/generated

The STLs are plain meshes. The project 3MFs are written in OrcaSlicer's own
project format (3MF with the production extension, Metadata/model_settings.config
for parts and plates) with the settings of test-corpus/orca/ender3pro_profile.3mf,
because the owner has no multi-plate project or one with modifiers.
"""
import math
import struct
import json
import sys
import zipfile
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PROFILE_PROJECT = ROOT / "test-corpus" / "orca" / "ender3pro_profile.3mf"
BED = 220.0          # Ender 3 Pro printable area in the profile (mm)
PLATE_GAP = 1.2      # desktop's plate spacing: bed size x (1 + 1/5)


def box(sx, sy, sz):
    """Closed axis-aligned box from (0,0,0) to (sx,sy,sz), outward normals."""
    v = [(x * sx, y * sy, z * sz) for z in (0, 1) for y in (0, 1) for x in (0, 1)]
    quads = [(0, 2, 3, 1), (4, 5, 7, 6), (0, 1, 5, 4), (2, 6, 7, 3), (0, 4, 6, 2), (1, 3, 7, 5)]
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
    # Baseline and Phase 2 speed gate.
    "cube_20mm.stl": lambda: box(20, 20, 20),
    # Unit fix: a 20 mm cube exported in inches (needs x25.4).
    "cube_20mm_in_inches.stl": lambda: box(20 / 25.4, 20 / 25.4, 20 / 25.4),
    # Unit fix: a 20 mm cube exported in cm (needs x10).
    "cube_20mm_in_cm.stl": lambda: box(2, 2, 2),
    # Fit check and "Scale to fit": larger than the Ender 3 Pro bed (220 x 220 x 250 mm).
    "oversized_300mm.stl": lambda: box(300, 40, 20),
    # Lay flat: a cylinder tipped 30 degrees.
    "tilted_cylinder.stl": lambda: rotate_x(cylinder(15, 40), 30),
    # Mesh repair: a cube with one triangle missing (open mesh).
    "open_cube.stl": lambda: box(20, 20, 20)[:-1],
}

# Models that are deliberately not watertight (for mesh-repair tests).
OPEN_MODELS = {"open_cube.stl"}


def translate(tris, dx, dy, dz):
    return [tuple((x + dx, y + dy, z + dz) for x, y, z in t) for t in tris]


def centered_box(sx, sy, sz):
    """Box centred on the origin in x and y, from z=0 to sz."""
    return translate(box(sx, sy, sz), -sx / 2, -sy / 2, 0)


def png(width, height, rgb):
    """A plain one-colour PNG (the plate thumbnails the app shows)."""
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    rows = b"".join(b"\0" + bytes(rgb) * width for _ in range(height))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


def mesh_xml(object_id, tris, paint=None):
    """paint: {triangle index: {attribute: value}}, e.g. {0: {"paint_seam": "4"}}
    (an unsplit triangle painted with state 1: an enforced seam)."""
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


def write_project(path, objects, plates, filaments=1):
    """An OrcaSlicer project 3MF.

    filaments: how many filaments the project lists (the desktop resets a part's
      extruder above that count to 1, so a two-colour part needs filaments=2).

    objects: list of dicts with name, x, y (bed position of the object's origin),
      copies (more (x, y) positions: further instances), settings (per-object
      settings), and parts: list of (name, subtype, tris, settings[, paint])
      with subtype normal_part, modifier_part, negative_part, support_enforcer
      or support_blocker, and paint as for mesh_xml.
    plates: list of (name, [object index, or (object index, instance index), ...]).
    """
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
            parts_xml.append(f'    <part id="{next_id}" subtype="{subtype}">\n      <metadata key="name" value="{name}"/>\n'
                             '      <metadata key="matrix" value="1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1"/>\n'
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
        # One flush volume per pair of filaments, as the desktop writes it.
        settings["flush_volumes_matrix"] = ["0" if a == b else "280" for a in range(filaments) for b in range(filaments)]
        project_settings = json.dumps(settings, indent=4, sort_keys=True).encode()
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        # Fixed timestamps, so the files are the same on every run.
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
        for n, _ in enumerate(plates, start=1):
            add(f"Metadata/plate_{n}.png", png(32, 32, (40 * n, 120, 200)))


def two_plates(path):
    """Plate picker: "Cubes" holds two cubes, "Cylinder" one cylinder."""
    plate2 = BED * PLATE_GAP
    write_project(path, [
        {"name": "cube A", "x": 40, "y": 110, "parts": [("cube A", "normal_part", centered_box(20, 20, 20), {})]},
        {"name": "cube B", "x": 160, "y": 110, "parts": [("cube B", "normal_part", centered_box(20, 20, 10), {})]},
        {"name": "cylinder", "x": plate2 + 110, "y": 110, "parts": [("cylinder", "normal_part", cylinder(15, 30), {})]},
    ], [("Cubes", [0, 1]), ("Cylinder", [2])])


def parts_and_modifiers(path):
    """v1 scope: parts and negative volumes kept; modifiers, support volumes,
    per-object and per-part settings and other filaments dropped with notices."""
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


def at_bed_edge(path):
    """A cube 2 mm from the bed's left edge: it fits, but a brim would not."""
    write_project(path, [{"name": "edge cube", "x": 12, "y": 110,
                          "parts": [("edge cube", "normal_part", centered_box(20, 20, 20), {})]}], [("", [0])])


def copies_on_two_plates(path):
    """One cube with a copy on each of two plates (the first off-centre, the
    second centred), and a third, empty plate."""
    plate2 = BED * PLATE_GAP
    write_project(path, [{"name": "cube", "x": 60, "y": 60, "copies": [(plate2 + 110, 110)],
                          "parts": [("cube", "normal_part", centered_box(20, 20, 20), {})]}],
                  [("First", [(0, 0)]), ("Second", [(0, 1)]), ("Empty", [])])


PROJECTS = {
    "project_two_plates.3mf": two_plates,
    "project_parts_and_modifiers.3mf": parts_and_modifiers,
    "project_at_bed_edge.3mf": at_bed_edge,
    "project_copies.3mf": copies_on_two_plates,
}


def main():
    out = Path(sys.argv[1] if len(sys.argv) > 1 else "test-corpus/generated")
    out.mkdir(parents=True, exist_ok=True)
    for name, make in MODELS.items():
        write_stl(out / name, make())
        print(out / name)
    for name, make in PROJECTS.items():
        make(out / name)
        print(out / name)


if __name__ == "__main__":
    main()
