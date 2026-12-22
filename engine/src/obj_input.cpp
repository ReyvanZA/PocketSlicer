#include "obj_input.h"

#include <cstring>
#include <istream>
#include <ostream>

namespace pocketslicer::detail {

namespace {

constexpr char   KEYWORD[]   = "mtllib";
constexpr size_t KEYWORD_LEN = sizeof(KEYWORD) - 1;
constexpr char   BOM[]       = "\xEF\xBB\xBF";  // UTF-8 byte order mark
constexpr size_t BOM_LEN     = sizeof(BOM) - 1;

bool is_line_end(char c) { return c == '\r' || c == '\n'; }

}

ObjCopyResult copy_obj_without_materials(std::istream &in, std::ostream &out)
{
    enum class State { LineStart, Keep, Drop };

    ObjCopyResult result;
    State         state   = State::LineStart;
    size_t        matched = 0;     // letters of the keyword seen at the start of this line
    char          last    = '\n';  // last byte written
    const auto    emit    = [&](const char *data, size_t size) {
        if (size == 0)
            return;
        out.write(data, std::streamsize(size));
        last = data[size - 1];
    };

    const auto feed = [&](const char *buffer, size_t count) {
        size_t i = 0;
        while (i < count) {
            if (state != State::LineStart) {
                size_t end = i;
                while (end < count && !is_line_end(buffer[end]))
                    ++end;
                if (state == State::Keep)
                    emit(buffer + i, end - i);
                i = end;
                if (i < count) {
                    emit(buffer + i, 1);
                    ++i;
                    state = State::LineStart;
                }
                continue;
            }
            const char c = buffer[i++];
            if (is_line_end(c)) {
                emit(KEYWORD, matched);
                emit(&c, 1);
                matched = 0;
            } else if (matched == 0 && (c == ' ' || c == '\t')) {
                emit(&c, 1);
            } else if (c == KEYWORD[matched]) {
                if (++matched == KEYWORD_LEN) {
                    state   = State::Drop;
                    matched = 0;
                    ++result.material_lines;
                }
            } else {
                emit(KEYWORD, matched);
                emit(&c, 1);
                matched = 0;
                state   = State::Keep;
            }
        }
    };

    char buffer[65536];
    in.read(buffer, BOM_LEN);
    if (size_t(in.gcount()) == BOM_LEN && std::memcmp(buffer, BOM, BOM_LEN) == 0)
        result.removed_byte_order_mark = true;
    else
        feed(buffer, size_t(in.gcount()));
    while (in) {
        in.read(buffer, sizeof(buffer));
        feed(buffer, size_t(in.gcount()));
    }
    if (state == State::LineStart)
        emit(KEYWORD, matched);
    if (!is_line_end(last)) {
        out.put('\n');
        result.added_newline = true;
    }
    out.flush();
    result.ok = !in.bad() && bool(out);
    return result;
}

}
