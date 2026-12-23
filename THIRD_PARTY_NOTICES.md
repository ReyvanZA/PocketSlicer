# Third-party software in PocketSlicer

PocketSlicer is free software under the GNU Affero General Public License,
version 3 (see LICENSE). Its source code, including the exact version of every
component below, is at https://github.com/ReyvanZA/PocketSlicer.

PocketSlicer is powered by the OrcaSlicer engine. It is not made or endorsed
by the OrcaSlicer project.

## Slicing engine

| Component | Licence |
| --- | --- |
| OrcaSlicer 2.5.3 `libslic3r` (with code from Bambu Studio, PrusaSlicer and Slic3r) | AGPL-3.0 |
| OrcaSlicer 2.5.3 calibration models (`resources/calib`): the pressure advance, temperature and retraction towers, stored decoded from Draco, and the two flow rate test projects | AGPL-3.0 |
| OrcaSlicer 2.5.3 translations (`localization/i18n`: German, Spanish, French, Dutch and Simplified Chinese), from which the app's names and help texts of the settings are taken | AGPL-3.0 |
| Code bundled in OrcaSlicer's `deps_src`: admesh | GPL-2.0-or-later |
| agg (Anti-Grain Geometry 2.4) | AGG licence (BSD-style) |
| ankerl::unordered_dense, nlohmann/json, miniz, md4c, qoi, semver | MIT |
| Clipper2 | BSL-1.0 |
| earcut.hpp | ISC |
| fast_float | Apache-2.0 or MIT |
| glu-libtess | SGI Free Software License B 2.0 |
| libigl | MPL-2.0 |
| libnest2d | LGPL-3.0 |
| mcut | GPL-3.0 |
| minilzo | GPL-2.0-or-later |
| nanosvg | zlib |
| qhull 8.0.2 | Qhull licence |
| stb_dxt | MIT or public domain |

## Libraries the engine is built with

| Component | Licence |
| --- | --- |
| Boost | BSL-1.0 |
| CGAL | GPL-3.0-or-later and LGPL-3.0-or-later |
| GMP 6.3.0 | LGPL-3.0-or-later or GPL-2.0-or-later |
| MPFR 4.2.2 | LGPL-3.0-or-later |
| oneTBB 2021.5 | Apache-2.0 |
| Eigen | MPL-2.0 |
| OpenSSL 1.1.1w | OpenSSL and SSLeay licences |
| zlib | zlib |
| libpng 1.6 | PNG Reference Library License v2 |
| libjpeg-turbo 3.2 | IJG, BSD-3-Clause and zlib |
| Expat | MIT |
| cereal 1.3.0 | BSD-3-Clause |
| NLopt 2.5.0 | LGPL-2.1-or-later and MIT |
| libnoise | LGPL-2.1-or-later |
| Open CASCADE Technology (OCCT) 8.0.1, the CAD kernel that reads STEP files, with OrcaSlicer's two patches and PocketSlicer's three (`engine/deps/patches/OCCT`: the STEP reader opens no other files; built without X11; the STEP translator checks for the empty references of a damaged file) | LGPL-2.1 with the Open CASCADE exception 1.0 |

## The app

| Component | Licence |
| --- | --- |
| Kotlin, kotlinx.coroutines | Apache-2.0 |
| AndroidX and Jetpack Compose | Apache-2.0 |
| LeakCanary (test builds only) | Apache-2.0 |

The full licence texts are in each project's source, linked from the
repository's `engine/deps/sources.lock`, `engine/android/sources.lock` and
`android/gradle/libs.versions.toml`.
