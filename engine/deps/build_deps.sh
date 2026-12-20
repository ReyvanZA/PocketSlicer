#!/usr/bin/env bash
set -euo pipefail

ORCA_SRC=$(realpath "$1")
BUILD=$(realpath -m "$2")
JOBS=${3:-$(nproc)}
HERE=$(cd "$(dirname "$0")" && pwd)
PREFIX="$BUILD/install"

TARGETS=(dep_Boost dep_TBB dep_Cereal dep_NLopt dep_Eigen dep_CGAL dep_libnoise
         dep_Qhull dep_EXPAT dep_PNG)
read -r -a EXTRA_TARGETS <<<"${PS_DEPS_EXTRA_TARGETS:-}"
TARGETS+=("${EXTRA_TARGETS[@]}")
EXTRA_ARGS=()
if [[ -n "${PS_DEPS_CMAKE_ARGS:-}" ]]; then
    mapfile -t EXTRA_ARGS <<<"$PS_DEPS_CMAKE_ARGS"
fi

mkdir -p "$BUILD"
cmake -S "$ORCA_SRC/deps" -B "$BUILD" -G "Unix Makefiles" \
    -DCMAKE_BUILD_TYPE=Release -DSLIC3R_CAD=OFF -DDESTDIR="$PREFIX" "${EXTRA_ARGS[@]}" \
    >"$BUILD/configure.log"

stamp_dir() { echo "$BUILD/dep_$1-prefix/src/dep_$1-stamp"; }

prefetch() {
    local name=$1 url=$2 tag=$3 commit=$4
    local src="$BUILD/dep_$name-prefix/src/dep_$name"
    local stamp; stamp=$(stamp_dir "$name")
    [[ -f "$stamp/dep_$name-download" ]] && return 0
    mkdir -p "$stamp"
    touch "$stamp/dep_$name-mkdir"
    rm -rf "$src"
    git -c advice.detachedHead=false clone -q --depth 1 --branch "$tag" "$url" "$src"
    local got; got=$(git -C "$src" rev-parse HEAD)
    if [[ "$got" != "$commit" ]]; then
        echo "error: $name tag $tag is $got, expected $commit" >&2
        exit 1
    fi
    touch "$stamp/dep_$name-download"
}

use_system() {
    local name=$1 stamp; stamp=$(stamp_dir "$name")
    mkdir -p "$stamp" "$BUILD/dep_$name-prefix/src/dep_$name"
    for step in mkdir download update patch configure build install done; do
        touch "$stamp/dep_$name-$step"
    done
    touch "$BUILD/CMakeFiles/dep_$name-complete"
}

while read -r name url tag commit; do
    [[ -z "$name" || "$name" == \#* ]] && continue
    prefetch "$name" "$url" "$tag" "$commit"
done < <(cat "$HERE/sources.lock" ${PS_DEPS_EXTRA_LOCK:+"$PS_DEPS_EXTRA_LOCK"})

for dep in ${PS_DEPS_SYSTEM:-GMP MPFR}; do
    use_system "$dep"
done

cmake --build "$BUILD" -j "$JOBS" --target "${TARGETS[@]}"
echo "Dependencies installed in $PREFIX/usr/local"
