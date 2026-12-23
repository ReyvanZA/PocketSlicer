#pragma once

#include <atomic>
#include <cstddef>
#include <functional>
#include <iosfwd>
#include <string>

namespace Slic3r {
class Model;
}

namespace pocketslicer::detail {

// The detail OrcaSlicer's STEP dialog starts with: how far, in mm, a triangle may lie from the
// surface it stands for, and by how much, in radians, two neighbouring triangles may turn.
constexpr double STEP_LINEAR_DEFLECTION = 0.003;
constexpr double STEP_ANGLE_DEFLECTION  = 0.5;

// A part of fewer triangles than a closed shape can have is left out.
constexpr size_t STEP_FEWEST_TRIANGLES = 4;

// A STEP file is text that starts with this, after spaces, line ends or a byte order mark.
constexpr const char *STEP_SIGNATURE = "ISO-10303-21;";

// True when the text starts as a STEP file does. Reads no more than the first bytes.
bool starts_as_step(std::istream &in);

// Reads a STEP file and makes its mesh, as OrcaSlicer's desktop program does with the settings
// its dialog starts with: one object, with a part for each solid, named as the file names them.
//
// `progress` gets 0 to 100 on the calling thread, a few times a second: 0 when the reading
// starts and 100 when it has ended well, whatever lies between. `cancel` is looked at then too:
// reading stops at the end of the stage it is in (the file is parsed, the shapes are made, each
// solid is meshed), which can be a while for one large solid.
//
// A solid of which the kernel makes fewer than STEP_FEWEST_TRIANGLES triangles is left out, and
// `left_out` counts them: it is what remains of a solid in a damaged file.
//
// Returns false, and leaves `model` and `left_out` as they were, when it was stopped. Throws
// std::runtime_error with the reason when the file cannot be read or holds no solid.
bool read_step(const std::string &path, const std::function<void(int percent)> &progress, const std::atomic<bool> &cancel,
               Slic3r::Model &model, int &left_out);

}
