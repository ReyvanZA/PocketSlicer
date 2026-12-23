# PocketSlicer engine

The slicing engine is OrcaSlicer's `libslic3r` at the pinned release (`v2.5.3`, commit `40c0512`),
built without the GUI, plus a small wrapper API that the Android app will call.

| Path | What it is |
| --- | --- |
| `fetch_orca.sh` | Clones the pinned OrcaSlicer source into `third_party/OrcaSlicer` and applies `patches/` (an existing checkout is reset to the tag first) |
| `patches/` | Every change to upstream source. Nothing upstream is edited in place |
| `deps/build_deps.sh` | Builds the third-party libraries with upstream's own recipes (`deps/*.cmake`) |
| `stubs/` | Replacements for the importers the minimal build leaves out (SVG, DRC, textured models) |
| `include/pocketslicer/engine.h` | The wrapper API: load model, plates, profile, settings, validate, slice with progress and cancel |
| `src/engine.cpp` | The wrapper. Follows upstream's CLI (`src/OrcaSlicer.cpp`) and plate code so output matches desktop |
| `cli/pslice.cpp` | Command-line slicer on top of the wrapper, used by the golden, soak and leak checks |
| `tests/` | Engine unit tests (Catch2, vendored by upstream) |
| `leak_check.sh`, `lsan.supp` | Slices the corpus under AddressSanitizer; upstream leaks are listed, with a reason, in `lsan.supp` |

## What the minimal build leaves out

`patches/0001-minimal-headless-engine.patch` adds `SLIC3R_MINIMAL_ENGINE` to libslic3r. With it on,
the engine does not need OpenCV, Assimp, Draco or OpenVDB. Lost: SVG, DRC, OBJ/GLB texture colours
and SLA hollowing. None is in v1 scope (STL, OBJ, STEP and 3MF as one-filament models, FFF printers
only). FFF slicing code is unchanged.

## STEP files

`patches/0003-step-import-in-the-minimal-engine.patch` adds `SLIC3R_MINIMAL_ENGINE_STEP`, which
keeps upstream's STEP reader (`Format/STEP.cpp`) and its CAD kernel in the minimal build; the
engine always sets it. The kernel is OCCT 8.0.1, built static by upstream's own recipe
(`deps/OCCT/OCCT.cmake`) with the patches the recipe names, and three of PocketSlicer's on top
(`deps/patches/OCCT/`):

- `0001` makes the reader open no other file than the one it was given (a STEP file can name
  further files by any path, and the kernel would read them).
- `0002` builds without X11, as on Android. It changes a define every file sees: after a change
  to it the whole kernel is built again.
- `0003` makes the STEP translator check for empty references (in `StepToGeom`, `StepToTopoDS`
  and `STEPControl_ActorRead`). A damaged file leaves them behind, and the kernel then read
  through a null pointer. Each check carries the same comment, so `grep "PocketSlicer:"` finds
  them. A new place found by the fuzz test gets the same check; make the patch again with
  `git diff` in the kernel's source folder (`<deps>/dep_OCCT-prefix/src/dep_OCCT`).

`deps/build_deps.sh` applies them, because upstream's patch step only reaches a build folder
inside its own checkout; it starts from the fetched source each time, so a run that stopped
half-way can be run again. The kernel adds about an hour to a first build of the dependencies on
Linux and about half an hour on Android, where `android/build_deps_android.sh` also strips the
debug data the NDK adds to it (1.6 GB of libraries become 240 MB). After a change to one of the
kernel's files, `make TKDESTEP` in `<deps>/dep_OCCT-prefix/src/dep_OCCT-build` and a copy of the
library to `<deps>/install/usr/local/lib/occt` is enough.

`src/step_input.cpp` reads a `.step` or `.stp` file as the desktop does with the settings its
dialog starts with (0.003 mm, 0.5 rad, one object with a part per solid). The engine's patch
changes the reader in these ways:

- A failure inside the kernel's reading or meshing threads is a file that cannot be read, and a
  reading that runs out of memory is an out-of-memory error; upstream lets the exception leave
  the thread, which ends the program.
- Only solids and names are read (no colours, layers, properties, dimensions, materials, views),
  and neither the reader nor the kernel prints anything.
- A stop is looked for before each solid is meshed, not only once before all of them.
- A solid larger than 3 m is meshed to a millionth of its size (`deflection_for`), not to
  0.003 mm, which for a model of tens of metres takes minutes and for a larger one all the
  memory. Made to fit a bed, the mesh is still finer than 0.003 mm.
- `find_package(OpenCASCADE)` looks under each prefix path; upstream's line breaks when
  `CMAKE_PREFIX_PATH` is a list, as it is on Android.

The wrapper leaves out a part with fewer than four triangles (the engine library cannot place a
part without a body) and adds a warning to the model's notices that says how many were left out.
`Engine::load_model` takes a progress function for a STEP file, `Engine::cancel()` stops it (at
the end of the stage it is in: parsing, making the shapes, meshing a solid), and the mesh of the
last STEP file is kept for as long as that file is the model and unchanged, so that loading it
again costs nothing. Every reading waits about half a second in upstream's progress loops,
however small the file.

`patches/0004-no-13-GB-table-for-a-mesh-without-faces.patch` is for every mesh, not only a STEP
file's. The mesh library (admesh) drops triangles with two corners in one place and then makes a
table sized by the faces that are left; for none left, the size wrapped around and it took its
largest table, 13 GB. A damaged STEP solid meshes to such triangles, and an STL of nothing else
is a few hundred bytes long.

On Android the kernel writes its messages to the system log, which the static command-line tool
(`pslice_static`, for CI's run under qemu) cannot link: `android/static_log.c` stands in for it
there and writes to standard error. The app's library uses the real one.

Without Draco the engine cannot read the desktop's calibration towers (`resources/calib/*/*.drc`).
`resources/calib` in this folder holds the three that are used, decoded once to a plain list of
corners and triangles (`PSMESH1`, read by `read_tower_mesh` in `src/calibration.cpp`), and the two
flow rate projects as they are upstream. `resources/calib/SOURCES.tsv` names each file's upstream
file and both checksums. `python3 tools/check_calib_models.py --orca engine/third_party/OrcaSlicer`
checks the files against it and the pinned source; with `--converter "$(tools/calib/build_converter.sh DIR)"`
it also builds `tools/calib/drc_to_mesh.cpp` against Draco 1.5.7, decodes the towers again and
expects the same bytes (CI does both). After a change of the pin, run the converter and update the table.

An OBJ is read from a scratch copy without its `mtllib` lines (`src/obj_input.cpp`), because
upstream's reader opens any path such a line names, and the texture files named in there. The copy
also ends the last line, which the reader would otherwise skip, and drops a byte order mark, which
would make it skip the first line. Faces need three or four corners, as on the desktop.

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

## Building for Android (arm64)

Needs the Android NDK r27c (`https://dl.google.com/android/repository/android-ndk-r27c-linux.zip`).
`engine/android/toolchain.cmake` wraps the NDK's toolchain file: arm64-v8a, API 29, static C++
runtime, `-ffp-contract=off` so arm64 rounds like the x86-64 desktop build, and
`-DEIGEN_DONT_VECTORIZE` because Eigen's NEON code uses fused multiply-adds on its own.
`engine/CMakeLists.txt` stops with an error if either flag is missing.

```sh
export ANDROID_NDK_HOME=$HOME/android-ndk-r27c
engine/fetch_orca.sh
engine/android/build_deps_android.sh engine/third_party/OrcaSlicer build/android-deps   # about 10 min
cmake -S engine -B build/android-engine -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE=$PWD/engine/android/toolchain.cmake -DANDROID_NDK=$ANDROID_NDK_HOME \
    -DCMAKE_PREFIX_PATH=$PWD/build/android-deps/install/usr/local
cmake --build build/android-engine
```

Add `-DPS_HWASAN=ON` (and a separate build directory) for the HWAddress Sanitizer build. It
switches to the shared C++ runtime, which has to be pushed next to the binary
(`$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so`).
HWASan runs plain executables on Android 14 and later without a special system image.

### Checking the arm64 G-code without a phone

`-DPS_ANDROID_STATIC_CLI=ON` (release builds only) also builds `pslice_static`, a fully static
copy that qemu runs on an x86 Linux machine (`apt install qemu-user-static`). CI does this on
every pull request; its G-code is the same as the phone's. Without `TMPDIR` the Android build
looks for `/data/local/tmp`, which only exists on a phone.

```sh
printf '#!/bin/sh\nexec qemu-aarch64-static %s "$@"\n' "$PWD/build/android-engine/pslice_static" > /tmp/pslice-arm64
chmod +x /tmp/pslice-arm64
TMPDIR=/tmp python3 tools/golden_check.py --pslice /tmp/pslice-arm64 --last-digit 1   # about 5 min
```

### Running on the phone

With USB debugging on and the phone connected (`adb devices` lists it):

```sh
python3 tools/android_gate.py --pslice build/android-engine/pslice            # speed gate + golden files
python3 tools/android_gate.py --pslice build/android-hwasan/pslice \
    --cxx-shared <ndk>/.../libc++_shared.so --skip-speed --soak-runs 20           # HWASan + soak
```

Everything goes to `/data/local/tmp/pocketslicer` and is removed afterwards. Only the
`info/` and `flush/` resource folders are pushed; the engine reads nothing else at runtime.

## Checks

```sh
build/engine/tests/engine_tests                                       # unit tests
python3 tools/golden_check.py --pslice build/engine/pslice --last-digit 1   # matches desktop G-code
PSLICE=build/engine/pslice python3 -m unittest tests.engine.test_pslice_cli  # pslice CLI tests
python3 tools/soak.py --pslice build/engine/pslice \
    --profile tests/corpus/orca/ender3pro_profile.3mf tests/corpus/generated/cube_20mm.stl
engine/leak_check.sh build-asan/engine/pslice                         # LeakSanitizer on the corpus
```

## Using pslice

A slice uses one profile and one filament, plus the settings that an OrcaSlicer project's objects,
parts, modifiers and height ranges carry themselves. Of those a setting is kept only where OrcaSlicer
applies it (object settings on the object; region settings also on parts, modifiers and height ranges;
a height range's layer height), and none that chooses another filament. Loading a project drops
support enforcers and blockers, per-plate settings, variable layer height and painting, and prints
a warning for each. Model parts and negative volumes (cut-outs) are kept. `--no-object-settings`
slices with the one profile only, as before; it then also drops modifiers and height ranges.
An object setting the profile cannot print fails the slice (exit 1) with the object's name.
A slice whose skirt, brim or supports leave the bed fails, as the desktop's "toolpath outside" does.

```sh
pslice --profile ender3pro_profile.3mf model.stl -o model.gcode   # STL with a desktop profile
pslice --profile ender3pro_profile.3mf model.obj -o model.gcode   # OBJ, read without its materials
pslice --profile ender3pro_profile.3mf part.step -o part.gcode    # STEP (.step, .stp), meshed by the CAD kernel
pslice project.3mf -o project.gcode                                # 3MF with its own settings
pslice --list-plates project.3mf
pslice --profile p.3mf --plate 2 --objects project.3mf             # objects of plate 2: size, parts, fit
pslice --list-object-settings project.3mf                          # object, where, name, key, value (tab-separated)
pslice --no-object-settings project.3mf -o out.gcode               # one profile for everything
pslice --profile p.3mf --center project.3mf -o out.gcode           # centre the plate's objects first
pslice --profile p.3mf --lay-flat --scale 2540 inch_model.stl -o out.gcode  # lay flat, inches to mm
pslice --profile p.3mf --fit too_big.stl -o out.gcode              # scale to fit the bed, centred
pslice --profile project.3mf --profile-info --save-profile mine.ini  # what a profile holds; store it
pslice --profile p.3mf --set layer_height=0.28 model.stl -o out.gcode
pslice --profile p.3mf --calibration temperature:230:190:5 -o tower.gcode   # a calibration print, no model
pslice --profile p.3mf --calibration flow-rate-1 -o tiles.gcode
pslice --list-setting-texts                                         # every setting's texts, each ended by a NUL
```

`--list-setting-texts` prints the names, groups, help texts, units and choices that the app can show.
`tools/setting_texts.py` looks them up in OrcaSlicer's translations and writes the app's tables.

`--calibration` makes one of OrcaSlicer's calibration prints in place of a model: `temperature`,
`pressure-advance` and `retraction` with `START:END:STEP` (the values from the bottom of the print to
its top), `flow-rate-1` and `flow-rate-2` without. It needs `--profile` (not a project's own
settings), and reads the models from `engine/resources/calib` or the folder given with
`--calibration-models`. The same print can be named by a file that stands where a model would, which
is how the app asks for one: a `.pscal` file with one line such as
`{"test":"temperature","start":230,"end":190,"step":5}`. The set-up follows the desktop's
(`src/calibration.cpp` names the function each step comes from). While the print is loaded its own
settings go before `--set` and the profile; a range the desktop's dialog refuses is an error.

## Fuzzing the file readers

`tools/fuzz_inputs.py` damages the corpus's STL, OBJ, STEP, 3MF and G-code files (bit flips, cuts, inserts; for a
3MF also inside one zip entry, so the XML and config parsers see it) and runs `pslice` on each. A bad
file must be refused with exit status 0, 1 or 2. A signal, any other status, a hang or a sanitizer
report is a finding, and the file is copied to `--out` with a note on how to reproduce it.

```sh
python3 tools/fuzz_inputs.py --pslice build/engine/pslice --iterations 300
# longer, with another seed, against the ASan build:
ASAN_OPTIONS=detect_leaks=1 python3 tools/fuzz_inputs.py --pslice build-asan/engine/pslice --seed 7 --iterations 2000 --timeout 300
```

Runs are deterministic: iteration N of a seed always makes the same file. CI runs 300 iterations on the
release build and 60 on the ASan build with a fixed seed. Turn each finding into a case in
`tests/engine/test_pslice_cli.py` once it is fixed.
