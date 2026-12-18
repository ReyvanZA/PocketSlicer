#!/usr/bin/env bash
# Cross-compile the engine's dependencies for Android arm64 with the NDK.
#
# Usage: engine/android/build_deps_android.sh <orca-source-dir> <build-dir> [jobs]
# Needs: ANDROID_NDK_HOME pointing at an NDK (r27c is what CI and the S24 build use).
# Result: <build-dir>/install/usr/local holds the arm64 libraries and CMake configs.
#
# GMP, MPFR and OpenSSL use autoconf or Perl builds that upstream's recipes only
# cross-compile for Apple, so they are built here with the same flags as those
# recipes. Everything else goes through engine/deps/build_deps.sh, that is
# upstream's CMake recipes, with this directory's toolchain file.
set -euo pipefail

ORCA_SRC=$(realpath "$1")
BUILD=$(realpath -m "$2")
JOBS=${3:-$(nproc)}
HERE=$(cd "$(dirname "$0")" && pwd)
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the Android NDK}"
NDK=$(realpath "$ANDROID_NDK_HOME")
API=29
HOST=aarch64-linux-android
TOOLBIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
PREFIX="$BUILD/install/usr/local"
DL="$BUILD/downloads"
SRC="$BUILD/src"
mkdir -p "$PREFIX" "$DL" "$SRC"

# Sources not on GitHub's git hosting: release tarballs pinned by SHA-256.
# GMP is upstream's mirror of gmp-6.3.0 (same hash as deps/GMP/GMP.cmake). MPFR is
# Ubuntu's copy of mpfr-4.2.2.tar.xz, byte for byte the upstream release
# (gnu.org and mpfr.org are not reachable from every build machine).
GMP_URL=https://github.com/SoftFever/OrcaSlicer_deps/releases/download/gmp-6.3.0/gmp-6.3.0.tar.xz
GMP_SHA=a3c2b80201b89e68616f4ad30bc66aee4927c3ce50e33929ca819d5c43538898
MPFR_URL=http://archive.ubuntu.com/ubuntu/pool/main/m/mpfr4/mpfr4_4.2.2.orig.tar.xz
MPFR_SHA=b67ba0383ef7e8a8563734e2e889ef5ec3c3b898a01d00fa0a6869ad81c6ce01
OPENSSL_URL=https://github.com/openssl/openssl
OPENSSL_TAG=OpenSSL_1_1_1w    # the version deps/OpenSSL/OpenSSL.cmake builds
OPENSSL_COMMIT=e04bd3433fd84e1861bf258ea37928d9845e6a86

export CC="$TOOLBIN/$HOST$API-clang" CXX="$TOOLBIN/$HOST$API-clang++"
export AR="$TOOLBIN/llvm-ar" RANLIB="$TOOLBIN/llvm-ranlib" STRIP="$TOOLBIN/llvm-strip"
# deps/GMP/GMP.cmake's flags, plus the toolchain file's -ffp-contract=off.
GMP_FLAGS="-O2 -DNDEBUG -fPIC -DPIC -Wall -Wmissing-prototypes -Wpointer-arith -pedantic \
-fomit-frame-pointer -fno-common -ffp-contract=off"

fetch() {  # fetch <url> <sha256> -> path of the verified tarball
    local out; out="$DL/$(basename "$1")"
    if [[ ! -f "$out" ]]; then
        curl -sSfL "$1" -o "$out.part"
        mv "$out.part" "$out"
    fi
    if ! echo "$2  $out" | sha256sum -c --quiet -; then
        rm -f "$out"
        echo "error: $1 does not match its pinned SHA-256" >&2
        exit 1
    fi
    echo "$out"
}

unpack() {  # unpack <tarball> <dir name>: fresh source tree in $SRC/<dir name>
    rm -rf "${SRC:?}/$2"
    mkdir -p "$SRC/$2"
    tar -xf "$1" -C "$SRC/$2" --strip-components=1
}

if [[ ! -f "$PREFIX/lib/libgmp.a" ]]; then
    echo "== GMP"
    unpack "$(fetch $GMP_URL $GMP_SHA)" gmp
    # patch, not git apply: inside this repository's build folder, git apply
    # resolves paths against the repository and can skip the files silently.
    patch -s -p1 -d "$SRC/gmp" <"$ORCA_SRC/deps/GMP/0001-GMP_GCC15.patch"
    grep -q 'void g(int a,t1 const' "$SRC/gmp/configure" || { echo "error: GMP patch not applied" >&2; exit 1; }
    (cd "$SRC/gmp" && CFLAGS="$GMP_FLAGS" CXXFLAGS="$GMP_FLAGS" ./configure --host=$HOST \
        --prefix="$PREFIX" --enable-shared=no --enable-static=yes --enable-cxx=yes >configure.log \
        && make -j"$JOBS" >build.log && make install >install.log)
fi

if [[ ! -f "$PREFIX/lib/libmpfr.a" ]]; then
    echo "== MPFR"
    unpack "$(fetch $MPFR_URL $MPFR_SHA)" mpfr
    (cd "$SRC/mpfr" && CFLAGS="$GMP_FLAGS" ./configure --host=$HOST --prefix="$PREFIX" \
        --enable-shared=no --enable-static=yes --with-gmp="$PREFIX" >configure.log \
        && make -j"$JOBS" >build.log && make install >install.log)
fi

if [[ ! -f "$PREFIX/lib/libcrypto.a" ]]; then
    echo "== OpenSSL"
    rm -rf "$SRC/openssl"
    git -c advice.detachedHead=false clone -q --depth 1 --branch $OPENSSL_TAG $OPENSSL_URL "$SRC/openssl"
    got=$(git -C "$SRC/openssl" rev-parse HEAD)
    if [[ "$got" != "$OPENSSL_COMMIT" ]]; then
        echo "error: OpenSSL tag $OPENSSL_TAG is $got, expected $OPENSSL_COMMIT" >&2
        exit 1
    fi
    # Options as in deps/OpenSSL/OpenSSL.cmake; android-arm64 is OpenSSL's own
    # NDK target and finds clang through PATH and ANDROID_NDK_HOME.
    (cd "$SRC/openssl" && PATH="$TOOLBIN:$PATH" CC=clang \
        ./Configure android-arm64 -D__ANDROID_API__=$API --prefix="$PREFIX" --openssldir="$PREFIX" \
        --libdir=lib -fvisibility=hidden -ffp-contract=off no-shared no-asm no-ssl3-method \
        no-dynamic-engine >configure.log \
        && PATH="$TOOLBIN:$PATH" make -j"$JOBS" build_libs >build.log \
        && PATH="$TOOLBIN:$PATH" make install_dev >install.log)
fi
unset CC CXX AR RANLIB STRIP

export PS_DEPS_CMAKE_ARGS="-DCMAKE_TOOLCHAIN_FILE=$HERE/toolchain.cmake
-DANDROID_NDK=$NDK
-DCMAKE_PREFIX_PATH=$PREFIX
-DTOOLCHAIN_PREFIX=$HOST"
export PS_DEPS_EXTRA_TARGETS="dep_JPEG"
export PS_DEPS_EXTRA_LOCK="$HERE/sources.lock"
export PS_DEPS_SYSTEM="GMP MPFR OpenSSL"
"$HERE/../deps/build_deps.sh" "$ORCA_SRC" "$BUILD" "$JOBS"
