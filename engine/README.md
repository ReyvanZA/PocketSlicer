# PocketSlicer engine

The slicing engine is OrcaSlicer's `libslic3r` at the pinned release (`v2.5.3`, commit `40c0512`),
built without the GUI, plus a small wrapper API that the Android app will call.

| Path | What it is |
| --- | --- |
| `fetch_orca.sh` | Clones the pinned OrcaSlicer source into `third_party/OrcaSlicer` and applies `patches/` (an existing checkout is reset to the tag first) |
| `patches/` | Every change to upstream source. Nothing upstream is edited in place |
| `deps/build_deps.sh` | Builds the third-party libraries with upstream's own recipes (`deps/*.cmake`) |
| `stubs/` | Replacements for the importers the minimal build leaves out (STEP, SVG, DRC, textured models) |
| `include/pocketslicer/engine.h` | The wrapper API: load model, plates, profile, settings, validate, slice with progress and cancel |
| `src/engine.cpp` | The wrapper. Follows upstream's CLI (`src/OrcaSlicer.cpp`) and plate code so output matches desktop |
| `cli/pslice.cpp` | Command-line slicer on top of the wrapper, used by the golden, soak and leak checks |
| `tests/` | Engine unit tests (Catch2, vendored by upstream) |
| `leak_check.sh`, `lsan.supp` | Slices the corpus under AddressSanitizer; upstream leaks are listed, with a reason, in `lsan.supp` |

## What the minimal build leaves out

`patches/0001-minimal-headless-engine.patch` adds `SLIC3R_MINIMAL_ENGINE` to libslic3r. With it on,
the engine does not need OCCT, OpenCV, Assimp, Draco or OpenVDB. Lost: STEP, SVG, DRC, OBJ/GLB
texture colours and SLA hollowing. None is in v1 scope (STL and 3MF, FFF printers only). FFF slicing
code is unchanged.

## Building on Linux

```sh
sudo apt-get install ninja-build m4 autoconf automake libtool pkg-config \
    libssl-dev zlib1g-dev libjpeg-dev libgmp-dev libmpfr-dev
engine/fetch_orca.sh
engine/deps/build_deps.sh engine/third_party/OrcaSlicer build/deps        # about 30 min
cmake -S engine -B build/engine -G Ninja -DCMAKE_PREFIX_PATH=$PWD/build/deps/install/usr/local
cmake --build build/engine                                                # about 45 min on 4 cores
```

Add `-DPS_ASAN=ON` (and a separate build directory) for the AddressSanitizer build.

## Checks

```sh
build/engine/tests/engine_tests                                       # unit tests
python3 tools/golden_check.py --pslice build/engine/pslice --last-digit 1   # matches desktop G-code
PSLICE=build/engine/pslice python3 -m unittest tests.engine.test_pslice_cli  # pslice CLI tests
python3 tools/soak.py --pslice build/engine/pslice \
    --profile test-corpus/orca/ender3pro_profile.3mf test-corpus/generated/cube_20mm.stl
engine/leak_check.sh build-asan/engine/pslice                         # LeakSanitizer on the corpus
```

## Using pslice

```sh
pslice --profile ender3pro_profile.3mf model.stl -o model.gcode   # STL with a desktop profile
pslice project.3mf -o project.gcode                                # 3MF with its own settings
pslice --list-plates project.3mf
pslice --profile p.3mf --set layer_height=0.28 model.stl -o out.gcode
```
