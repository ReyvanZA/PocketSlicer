# PocketSlicer engine: libslic3r from the pinned OrcaSlicer source, built without
# the GUI and without OCCT, OpenCV, Assimp, Draco and OpenVDB, plus the
# PocketSlicer wrapper API, a command-line slicer and tests.
#
#   engine/fetch_orca.sh               # pinned source + patches -> engine/third_party/OrcaSlicer
#   engine/deps/build_deps.sh <orca> <deps-build-dir>
#   cmake -S engine -B build/engine -DCMAKE_PREFIX_PATH=<deps-build-dir>/install/usr/local
cmake_minimum_required(VERSION 3.16)
project(PocketSlicerEngine CXX C)

set(ORCA_SOURCE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/OrcaSlicer" CACHE PATH
    "Patched OrcaSlicer source tree (from fetch_orca.sh)")
option(PS_ASAN "Build with AddressSanitizer and LeakSanitizer" OFF)
option(PS_HWASAN "Build with HWAddress Sanitizer (Android arm64 only)" OFF)
option(PS_ANDROID_STATIC_CLI "Also build pslice_static, a fully static Android pslice that runs under qemu-aarch64 (CI)" OFF)
option(PS_BUILD_TESTS "Build the engine unit tests" ON)

if (NOT EXISTS "${ORCA_SOURCE_DIR}/src/libslic3r/CMakeLists.txt")
    message(FATAL_ERROR "OrcaSlicer source not found at ${ORCA_SOURCE_DIR}. Run engine/fetch_orca.sh first.")
endif ()
if (NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release CACHE STRING "Build type" FORCE)
endif ()

# --- Settings mirrored from upstream's top-level CMakeLists.txt -------------
# Anything that can change slicing output must match the desktop build.
include("${ORCA_SOURCE_DIR}/version.inc")
set(SLIC3R_RESOURCES_DIR "${ORCA_SOURCE_DIR}/resources")
list(APPEND CMAKE_MODULE_PATH "${ORCA_SOURCE_DIR}/cmake/modules")
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

set(SLIC3R_GUI OFF)
set(SLIC3R_CAD OFF)
set(SLIC3R_PCH OFF)
set(SLIC3R_STATIC ON)
set(SLIC3R_ENC_CHECK OFF CACHE BOOL "" FORCE)
set(SLIC3R_MINIMAL_ENGINE ON CACHE BOOL "" FORCE)
set(SLIC3R_MINIMAL_ENGINE_STUBS
    "${CMAKE_CURRENT_SOURCE_DIR}/stubs/minimal_engine_stubs.cpp"
    "${CMAKE_CURRENT_SOURCE_DIR}/stubs/nanosvg_impl.cpp")

add_compile_definitions("BBL_RELEASE_TO_PUBLIC=$<CONFIG:Release>")
add_compile_definitions("$<$<CONFIG:Release>:WXINSPECTOR_DISABLE>")
add_compile_definitions("$<IF:$<CONFIG:Debug>,DEBUG,NDEBUG>")
add_definitions(-DwxUSE_UNICODE -D_UNICODE -DUNICODE -DWXINTL_NO_GETTEXT_MACRO -DwxNO_UNSAFE_WXSTRING_CONV)
add_compile_options(-fsigned-char)
if (CMAKE_CXX_COMPILER_ID STREQUAL "GNU")
    set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -fext-numeric-literals")
endif ()
add_compile_options(-Wno-unused-parameter -Wno-ignored-qualifiers -Wno-missing-field-initializers)

if (PS_ASAN)
    add_compile_options(-fsanitize=address -fno-omit-frame-pointer -g)
    add_link_options(-fsanitize=address)
endif ()
if (ANDROID)
    # The desktop's G-code needs these on every file; engine/android/toolchain.cmake
    # adds them. Fail here rather than ship an engine whose output drifts.
    foreach (_check "C;-ffp-contract=off" "CXX;-ffp-contract=off" "CXX;-DEIGEN_DONT_VECTORIZE")
        list(GET _check 0 _lang)
        list(GET _check 1 _flag)
        string(FIND " ${CMAKE_${_lang}_FLAGS} " " ${_flag} " _pos)
        if (_pos EQUAL -1)
            message(FATAL_ERROR "Android builds need ${_flag} in CMAKE_${_lang}_FLAGS; configure with "
                                "-DCMAKE_TOOLCHAIN_FILE=engine/android/toolchain.cmake in a fresh build directory")
        endif ()
    endforeach ()
endif ()
if (PS_ANDROID_STATIC_CLI AND (NOT ANDROID OR PS_HWASAN))
    message(FATAL_ERROR "PS_ANDROID_STATIC_CLI needs an Android build without PS_HWASAN")
endif ()
if (PS_HWASAN)
    if (NOT ANDROID OR NOT ANDROID_ABI STREQUAL "arm64-v8a")
        message(FATAL_ERROR "PS_HWASAN needs an Android arm64 build (engine/android/toolchain.cmake)")
    endif ()
    if (NOT ANDROID_STL STREQUAL "c++_shared")
        message(FATAL_ERROR "PS_HWASAN needs ANDROID_STL=c++_shared; start from a fresh build directory")
    endif ()
    if (PS_ASAN)
        message(FATAL_ERROR "PS_ASAN and PS_HWASAN cannot be combined")
    endif ()
    add_compile_options(-fsanitize=hwaddress -fno-omit-frame-pointer -g)
    add_link_options(-fsanitize=hwaddress)
endif ()

set(LIBDIR "${ORCA_SOURCE_DIR}/src")
include_directories(SYSTEM "${LIBDIR}")
include_directories(SYSTEM "${LIBDIR}/libigl")
include_directories(SYSTEM "${CMAKE_CURRENT_BINARY_DIR}/src/dev-utils/platform")

# --- Third-party packages ---------------------------------------------------
if (POLICY CMP0167)
    cmake_policy(SET CMP0167 NEW)
endif ()
if (PS_ANDROID_STATIC_CLI)
    # A static executable cannot use the NDK's libz.so; its libz.a works for both.
    # Set before Boost, whose iostreams package config looks for ZLIB first.
    set(ZLIB_USE_STATIC_LIBS ON)
endif ()
set(Boost_USE_STATIC_LIBS ON)
set(Boost_NO_SYSTEM_PATHS TRUE)
find_package(Boost 1.83.0 REQUIRED COMPONENTS system filesystem thread log log_setup locale regex
             chrono atomic date_time iostreams program_options nowide)
find_package(Eigen3 5.0.1 REQUIRED)
add_library(boost_libs INTERFACE)
add_library(boost_headeronly INTERFACE)
target_include_directories(boost_headeronly SYSTEM INTERFACE ${Boost_INCLUDE_DIRS})
target_link_libraries(boost_libs INTERFACE boost_headeronly ${Boost_LIBRARIES})

set(TBB_STATIC 1)
find_package(TBB REQUIRED)
find_package(OpenSSL REQUIRED)
find_package(ZLIB REQUIRED)
find_package(EXPAT 2.10.0 REQUIRED)
find_package(PNG REQUIRED)
find_package(JPEG REQUIRED)
find_package(cereal REQUIRED)
if (NOT TARGET cereal::cereal)
    set_target_properties(cereal PROPERTIES IMPORTED_GLOBAL TRUE)
    add_library(cereal::cereal ALIAS cereal)
else ()
    set_target_properties(cereal::cereal PROPERTIES IMPORTED_GLOBAL TRUE)
endif ()
find_package(NLopt 1.4 REQUIRED)
find_package(Threads REQUIRED)
find_package(libnoise REQUIRED)

# Helpers upstream's top-level CMakeLists.txt defines. encoding_check() comes
# from dev-utils and is off here; slic3r_remap_configs() only matters on MSVC.
function(encoding_check TARGET)
endfunction()
function(slic3r_remap_configs targets from_Cfg to_Cfg)
endfunction()

# --- Bundled sources libslic3r needs (upstream deps_src minus GUI-only ones) -
foreach (_dep agg ankerl earcut fast_float nanosvg nlohmann stb_dxt admesh clipper2 glu-libtess
              libigl libnest2d mcut md4c miniz minilzo qhull qoi semver)
    add_subdirectory("${ORCA_SOURCE_DIR}/deps_src/${_dep}" "deps_src/${_dep}")
endforeach ()
# Upstream does not hold its bundled code to its own warning flags either.
foreach (_tgt admesh Clipper2 glu-libtess mcut miniz qhull qoi semver)
    if (TARGET ${_tgt})
        get_target_property(_type ${_tgt} TYPE)
        if (NOT _type STREQUAL "INTERFACE_LIBRARY")
            target_compile_options(${_tgt} PRIVATE -w)
        endif ()
    endif ()
endforeach ()

add_subdirectory("${ORCA_SOURCE_DIR}/src/libslic3r" "src/libslic3r")
target_compile_options(libslic3r PRIVATE -w)
# Standard-library behaviour the patches pin down (engine/patches/0002-*).
target_include_directories(libslic3r PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/compat")
target_compile_options(libslic3r_cgal PRIVATE -w)

# --- PocketSlicer ------------------------------------------------------------
add_library(pocketslicer_engine STATIC src/engine.cpp)
target_include_directories(pocketslicer_engine PUBLIC include)
target_link_libraries(pocketslicer_engine PRIVATE libslic3r boost_libs TBB::tbb Threads::Threads)
target_compile_definitions(pocketslicer_engine PRIVATE
    PS_ORCA_VERSION="${SoftFever_VERSION}")

# Helpers for the app's JNI layer; no JNI or libslic3r types, so engine_tests
# covers them on Linux too.
add_library(pocketslicer_bridge STATIC jni/bridge.cpp)
target_include_directories(pocketslicer_bridge PUBLIC include jni)

if (ANDROID)
    # The library the app loads (System.loadLibrary("pocketslicer_jni")). It
    # exports only the JNI entry points (jni/exports.map), so the linker drops
    # the rest of libslic3r it does not need.
    add_library(pocketslicer_jni SHARED jni/pocketslicer_jni.cpp)
    target_link_libraries(pocketslicer_jni PRIVATE pocketslicer_bridge pocketslicer_engine)
    target_link_options(pocketslicer_jni PRIVATE
        "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/jni/exports.map"
        -Wl,--gc-sections
        # 16 KB pages: required by Android 15+ devices that use them; works on 4 KB ones.
        -Wl,-z,max-page-size=16384
        -Wl,--no-undefined)
    set_target_properties(pocketslicer_jni PROPERTIES LINK_DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/jni/exports.map")
endif ()

add_executable(pslice cli/pslice.cpp)
target_link_libraries(pslice PRIVATE pocketslicer_engine)
# Development default for --resources; an installed app passes its own folder.
target_compile_definitions(pslice PRIVATE PS_DEFAULT_RESOURCES_DIR="${SLIC3R_RESOURCES_DIR}")

if (PS_ANDROID_STATIC_CLI)
    # Same program, linked with -static so qemu-aarch64 runs it on an x86 CI
    # machine without Android's dynamic linker: tools/golden_check.py then
    # checks the arm64 build's G-code on every pull request, not only on the phone.
    add_executable(pslice_static cli/pslice.cpp)
    target_link_libraries(pslice_static PRIVATE pocketslicer_engine)
    target_link_options(pslice_static PRIVATE -static)
    target_compile_definitions(pslice_static PRIVATE PS_DEFAULT_RESOURCES_DIR="${SLIC3R_RESOURCES_DIR}")
endif ()

if (PS_BUILD_TESTS)
    enable_testing()
    add_subdirectory(tests)
endif ()
