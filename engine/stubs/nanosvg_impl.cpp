// nanosvg is header-only. Upstream compiles its implementation in GUI code
// (slic3r/GUI/BitmapCache.cpp), which this build leaves out, so it is
// compiled here for libslic3r's NSVGUtils.
#include <cmath>
#include <cstdio>
#include <cstring>
#define NANOSVG_IMPLEMENTATION
#include "nanosvg/nanosvg.h"
