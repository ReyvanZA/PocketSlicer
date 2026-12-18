# PocketSlicer Android toolchain: the NDK's own toolchain file plus the settings
# every Android build of the engine and its dependencies must share.
#
#   -DCMAKE_TOOLCHAIN_FILE=engine/android/toolchain.cmake -DANDROID_NDK=<ndk>
#
# The deps superbuild forwards CMAKE_TOOLCHAIN_FILE to every sub-build, so the
# values below travel through the cache and the environment, not the command line.
if (NOT ANDROID_NDK)
    set(ANDROID_NDK "$ENV{ANDROID_NDK_HOME}")
endif ()
if (NOT ANDROID_NDK OR NOT EXISTS "${ANDROID_NDK}/build/cmake/android.toolchain.cmake")
    message(FATAL_ERROR "Set ANDROID_NDK_HOME (or -DANDROID_NDK) to an Android NDK r27 or later")
endif ()
set(ENV{ANDROID_NDK_HOME} "${ANDROID_NDK}")

# The S24 and every phone the app targets is arm64. API 29 (Android 10) is the
# first level whose libc has iconv, which Boost.Locale needs.
set(ANDROID_ABI arm64-v8a CACHE STRING "")
set(ANDROID_PLATFORM android-29 CACHE STRING "")
# HWASan needs the shared C++ runtime: the static one's operator new and delete
# are built without frame pointers (developer.android.com/ndk/guides/hwasan).
# The dependencies stay as they are; uninstrumented code runs fine under HWASan.
if (PS_HWASAN)
    set(ANDROID_STL c++_shared CACHE STRING "")
else ()
    set(ANDROID_STL c++_static CACHE STRING "")
endif ()

include("${ANDROID_NDK}/build/cmake/android.toolchain.cmake")

# Same G-code as the desktop: clang fuses a*b+c into one FMA instruction on
# arm64 by default, which rounds differently from the x86-64 desktop build.
string(APPEND CMAKE_C_FLAGS_INIT " -ffp-contract=off")
string(APPEND CMAKE_CXX_FLAGS_INIT " -ffp-contract=off")

# The NDK limits find_*() to its sysroot. Let them also see the deps prefix.
foreach (_p ${CMAKE_PREFIX_PATH})
    list(APPEND CMAKE_FIND_ROOT_PATH "${_p}")
endforeach ()
