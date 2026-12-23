# Test corpus

`generated/` holds synthetic models made by `tools/make_corpus.py`. Regenerate them rather than editing.
`cube_20mm.obj` and `cube_20mm_quads.obj` are the 20 mm cube as an OBJ, with triangles and with
four-cornered faces (and the material, normal and texture lines a modelling program writes). They have
no desktop G-code of their own: the tests slice them and expect the STL cube's G-code, with only the
file name changed.

The STEP files are written by hand in `tools/make_corpus.py` (ISO 10303-21, schema AP214: flat and
round faces, products, an assembly), not exported from a CAD program: `box.step` (20 x 20 x 10 mm),
`cylinder.stp` (a round face, under the short ending), `assembly.step` (a plate with a peg, two
parts that the assembly puts in place), `cut_short.step` (a box whose file breaks off),
`no_solid.step` (a product with nothing to print), `names_another_file.step` (a box whose
product says its shape is in `secret.step`; the tests put a file of that name beside it and expect
that it is not read), `mixed_up_references.step` (the assembly with three references that name
a line of the wrong kind, which ends the program in the CAD kernel as it comes; with PocketSlicer's
patch the kernel leaves out what it cannot make, and both parts are read), `scrap.step` (a box and
a part of one three-cornered face, which the engine leaves out with a warning) and
`lines_lost.step` (the assembly without three of its lines: the peg's round face has lost its
seam and its mesh is nothing but triangles without area, for which the mesh library asked for
13 GB of memory before PocketSlicer's patch to it; the plate is read and the peg is left out with a
warning). A golden slice of a real STEP part from the desktop is owed by the owner
(`golden/manifest.tsv`).

`project_object_settings.3mf` has two objects with settings of their own (an object, a part, a
modifier and a height range), and `project_odd_object_settings.3mf` has what must be dropped or
refused (a setting that is not per object, an empty value, a modifier that only chooses a filament,
unusable height ranges, a layer height the nozzle cannot print, a speed without a number). `project_object_setting_places.3mf`
has settings where OrcaSlicer does not apply them (a layer height on a part, a brim in a modifier and
in a height range), a part with a place of its own in its object beside a modifier, and two objects
of one name of which one has a setting.

`orca/` holds real files from OrcaSlicer desktop 2.5.3, supplied by the owner:

| File | Purpose |
| --- | --- |
| `ender3pro_profile.3mf` | Project (a mounting bracket) with the Ender 3 Pro 0.6 mm printer, PLA and "PLA 0.20mm 0.6" presets. Main profile source |
| `orca_sliced.gcode` | That project sliced by desktop Orca. Profile import from G-code, and the bracket's golden file |
| `m_test_supports.3mf` | PrusaSlicer 2.9 3MF (no Orca project settings), the owner's more complex test model. Desktop centres it on the Ender bed; `golden/m_test_supports.gcode` is desktop's slice |
| `printables_or_prusa.3mf` | 3MF from PrusaSlicer/Printables (a vise) with no plates. Single-plate fallback |

The owner has no multi-plate project or project with modifiers, so those cases are not in the corpus.

`calibration_*.pscal` are the five calibration prints as the app asks the engine for them: one line
that names the test and, for the towers, the range the desktop's dialog starts with (pressure advance
0 to 0.1 in steps of 0.002, temperature 230 to 190, retraction 0 to 2 in steps of 0.1). The engine
makes the model from them; they need a profile (`pslice --profile ... calibration_temperature.pscal`).

`golden/` holds G-code exported by desktop Orca 2.5.3 for the generated models, sliced from the
bracket project with the model imported unmoved. `golden/manifest.tsv` pairs each golden file with
its model; `tools/golden_check.py` slices them all with `pslice` and compares. Numbers may differ by
one unit in the last printed digit (`--last-digit 1`), because desktop ran on a different compiler and CPU.

The bracket entry is disabled for now: its G-code was sliced from desktop's in-memory project, whose
placement and settings differ slightly from the saved 3MF, so seams and M73 lines move. It comes back
once a G-code sliced straight after reopening the 3MF is added.

A desktop slice of `generated/project_object_settings.3mf` is still owed (the owner makes it: open
the file in OrcaSlicer 2.5.3, slice the plate without changing anything, export the G-code as
`golden/project_object_settings.gcode`, and enable its line in the manifest). Until then the
engine tests check the per-object settings by their effect on the G-code (line widths and layer
heights per object), not against the desktop.

Desktop slices of the five calibration prints are owed too (the owner makes them: with the Ender
project's profiles active, Calibration menu, the test with the range above, slice, export as
`golden/calibration_<test>.gcode`; the manifest has the lines, commented out, with the steps).
Until then the engine tests check each print by what it must do: its size for the range, the value
on each layer, the tiles' flow ratios.

Complex models are marked `close` in the manifest's fifth column and checked by
`tools/gcode_close.py` instead: same settings, layers and bounds, filament and time within 0.1%,
and at least 90% of extrusion points identical. The owner chose this on 2026-12-11, because
an exact match is not reachable across compilers for curved models.
