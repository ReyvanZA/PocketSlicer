#!/usr/bin/env python3
"""Generate the synthetic STL part of the PocketSlicer test corpus.

Each model targets one behaviour in the plan. Run:
    python3 tools/make_corpus.py test-corpus/generated
"""
import math
import struct
import sys
from pathlib import Path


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


def main():
    out = Path(sys.argv[1] if len(sys.argv) > 1 else "test-corpus/generated")
    out.mkdir(parents=True, exist_ok=True)
    for name, make in MODELS.items():
        write_stl(out / name, make())
        print(out / name)


if __name__ == "__main__":
    main()
