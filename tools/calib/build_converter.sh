#!/usr/bin/env bash
# Builds tools/calib/drc_to_mesh, which decodes OrcaSlicer's Draco tower models the way OrcaSlicer
# does, with the Draco release that OrcaSlicer builds (deps/Draco/Draco.cmake at the pinned tag).
# usage: build_converter.sh WORK_DIR     (prints the path of the built program)
set -euo pipefail

WORK=$(realpath -m "$1")
HERE=$(cd "$(dirname "$0")" && pwd)
DRACO_URL=https://github.com/google/draco
DRACO_TAG=1.5.7
DRACO_COMMIT=8786740086a9f4d83f44aa83badfbea4dce7a1b5

mkdir -p "$WORK"
if [[ ! -d "$WORK/draco/.git" ]]; then
    git -c advice.detachedHead=false clone -q --depth 1 --branch "$DRACO_TAG" "$DRACO_URL" "$WORK/draco"
fi
got=$(git -C "$WORK/draco" rev-parse HEAD)
if [[ "$got" != "$DRACO_COMMIT" ]]; then
    echo "error: Draco tag $DRACO_TAG is $got, expected $DRACO_COMMIT" >&2
    exit 1
fi
# The logs are kept out of the way: Draco's build warns at length, and the last line printed is the program's path.
if ! cmake -S "$WORK/draco" -B "$WORK/build" -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF >"$WORK/configure.log" 2>&1; then
    tail -n 30 "$WORK/configure.log" >&2
    exit 1
fi
if ! cmake --build "$WORK/build" --target draco_static -j "$(nproc)" >"$WORK/build.log" 2>&1; then
    tail -n 30 "$WORK/build.log" >&2
    exit 1
fi
lib=$(find "$WORK/build" -name 'libdraco.a' | head -n 1)
if [[ -z "$lib" ]]; then
    echo "error: Draco did not build; see $WORK/build.log" >&2
    exit 1
fi
"${CXX:-c++}" -std=c++17 -O2 -I "$WORK/draco/src" -I "$WORK/build" "$HERE/drc_to_mesh.cpp" "$lib" -o "$WORK/drc_to_mesh"
echo "$WORK/drc_to_mesh"
