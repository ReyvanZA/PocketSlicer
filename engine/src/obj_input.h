#pragma once

#include <cstddef>
#include <iosfwd>

namespace pocketslicer::detail {

struct ObjCopyResult
{
    bool   ok                      = false;
    size_t material_lines          = 0;
    bool   added_newline           = false;
    bool   removed_byte_order_mark = false;
};

// Copies an OBJ model without the lines that name a material file (`mtllib`).
//
// OrcaSlicer's OBJ reader opens every file such a line names: any path on the device, as text,
// and from there the texture images that file names in turn. PocketSlicer prints in one filament
// and never uses colours, so the lines are left out and the reader only ever opens the model.
//
// Lines are split and the keyword is matched the way ObjParser::objparse() does: a line ends at
// CR or LF, leading spaces and tabs are skipped, and "mtllib" needs no separator after it.
// A dropped line keeps its line ending, so line numbers stay the same.
//
// The reader also ignores a last line that has no line ending, which would lose the model's last
// face. The copy ends such a file with a line feed.
//
// A UTF-8 byte order mark at the start of the file (text editors on Windows write one) would make
// the reader skip the first line as an unknown command, and a first line that holds a corner
// shifts every corner number after it. The copy leaves the mark out.
ObjCopyResult copy_obj_without_materials(std::istream &in, std::ostream &out);

}
