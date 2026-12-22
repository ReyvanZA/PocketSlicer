#include "obj_input.h"

#include <catch2/catch_test_macros.hpp>

#include <sstream>
#include <string>

using pocketslicer::detail::copy_obj_without_materials;
using pocketslicer::detail::ObjCopyResult;

namespace {

struct Copied
{
    std::string   text;
    ObjCopyResult result;
};

Copied copy(const std::string &obj)
{
    std::istringstream in(obj);
    std::ostringstream out;
    Copied             c;
    c.result = copy_obj_without_materials(in, out);
    c.text   = out.str();
    return c;
}

}

TEST_CASE("obj copy: a model without material lines is copied unchanged", "[obj]")
{
    const std::string obj = "# cube\no cube\nv 0 0 0\nv 1 0 0\nv 0 1 0\nusemtl red\nf 1 2 3\n";
    const Copied      c   = copy(obj);
    CHECK(c.result.ok);
    CHECK(c.result.material_lines == 0);
    CHECK_FALSE(c.result.added_newline);
    CHECK(c.text == obj);
}

TEST_CASE("obj copy: material lines are left out and keep their line ending", "[obj]")
{
    const Copied c = copy("mtllib cube.mtl\nv 0 0 0\n  \tmtllib /dev/urandom\r\nmtllibno_separator.mtl\nf 1 1 1\n");
    CHECK(c.result.ok);
    CHECK(c.result.material_lines == 3);
    CHECK(c.text == "\nv 0 0 0\n  \t\r\n\nf 1 1 1\n");
}

TEST_CASE("obj copy: only a line that starts with the keyword is a material line", "[obj]")
{
    const std::string obj = "# mtllib in a comment\nmtl lib a.mtl\nmtlli\nm\nvmtllib a.mtl\nMTLLIB a.mtl\no mtllib\nmt\n";
    const Copied      c   = copy(obj);
    CHECK(c.result.material_lines == 0);
    CHECK(c.text == obj);
}

TEST_CASE("obj copy: a carriage return ends a line as it does in the reader", "[obj]")
{
    const Copied c = copy("v 0 0 0\rmtllib a.mtl\rf 1 1 1\r");
    CHECK(c.result.material_lines == 1);
    CHECK(c.text == "v 0 0 0\r\rf 1 1 1\r");
}

TEST_CASE("obj copy: a last line without a line ending gets one", "[obj]")
{
    Copied c = copy("v 0 0 0\nf 1 1 1");
    CHECK(c.result.added_newline);
    CHECK(c.text == "v 0 0 0\nf 1 1 1\n");

    c = copy("v 0 0 0\nmtl");
    CHECK(c.result.added_newline);
    CHECK(c.result.material_lines == 0);
    CHECK(c.text == "v 0 0 0\nmtl\n");

    c = copy("v 0 0 0\nmtllib a.mtl");
    CHECK_FALSE(c.result.added_newline);
    CHECK(c.result.material_lines == 1);
    CHECK(c.text == "v 0 0 0\n");

    c = copy("");
    CHECK(c.result.ok);
    CHECK_FALSE(c.result.added_newline);
    CHECK(c.text.empty());
}

TEST_CASE("obj copy: the keyword is found across read blocks and in long lines", "[obj]")
{
    for (const size_t padding : {size_t(65530), size_t(65533), size_t(65536), size_t(131072), size_t(200000)}) {
        const std::string comment = "#" + std::string(padding, 'x') + "\n";
        const Copied      c       = copy(comment + "mtllib a.mtl\nv 0 0 0\n" + std::string(padding, ' ') + "mtllib b.mtl\nf 1 1 1\n");
        CHECK(c.result.material_lines == 2);
        CHECK(c.text == comment + "\nv 0 0 0\n" + std::string(padding, ' ') + "\nf 1 1 1\n");
    }
}

TEST_CASE("obj copy: bytes that are not text pass through", "[obj]")
{
    std::string obj = "v 0 0 0\n";
    obj += std::string("\0mtllib a.mtl\n", 14);
    obj += "\xff\xfe binary\n";
    const Copied c = copy(obj);
    CHECK(c.result.material_lines == 0);
    CHECK(c.text == obj);
}

TEST_CASE("obj copy: a byte order mark at the start is left out", "[obj]")
{
    const std::string bom = "\xEF\xBB\xBF";
    Copied            c   = copy(bom + "v 0 0 0\nf 1 1 1\n");
    CHECK(c.result.ok);
    CHECK(c.result.removed_byte_order_mark);
    CHECK(c.text == "v 0 0 0\nf 1 1 1\n");

    c = copy(bom + "mtllib a.mtl\nv 0 0 0\n");
    CHECK(c.result.material_lines == 1);
    CHECK(c.text == "\nv 0 0 0\n");

    c = copy(bom);
    CHECK(c.result.ok);
    CHECK(c.text.empty());

    // Only at the very start, and only the whole mark.
    for (const std::string &text : {std::string("v 0 0 0\n") + bom + "v 1 1 1\n", std::string("\xEF\xBBv 0 0 0\n"), std::string("\xEF"), std::string("mt"),
                                   std::string("ab")}) {
        c = copy(text);
        CHECK(c.result.ok);
        CHECK_FALSE(c.result.removed_byte_order_mark);
        CHECK(c.text == (text.back() == '\n' ? text : text + "\n"));
    }
}
