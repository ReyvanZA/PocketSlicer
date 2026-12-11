# Test corpus

`generated/` holds synthetic STLs made by `tools/make_corpus.py`. Regenerate them rather than editing.

`orca/` holds real files from OrcaSlicer desktop (v2.5.x), supplied by the owner:

| File | Purpose |
| --- | --- |
| `ender3pro_profile.3mf` | Project saved with the Ender 3 Pro printer, filament and process presets. Main profile source |
| `multi_plate.3mf` | Orca project with 2+ plates and placed objects. Plate picker and kept placement |
| `parts_and_modifiers.3mf` | Object with a negative volume, a modifier and a support blocker. Kept vs ignored |
| `orca_sliced.gcode` | G-code sliced by Orca desktop. Profile import from G-code |
| `printables_or_prusa.3mf` | 3MF from another tool with no plates. Single-plate fallback |

Golden G-code for each model is produced by desktop Orca v2.5.3 in Phase 1.
