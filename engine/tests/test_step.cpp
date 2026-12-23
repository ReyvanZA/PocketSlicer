#include "pocketslicer/engine.h"
#include "bridge.h"
#include "step_input.h"

#include <catch2/catch_test_macros.hpp>

#include <cmath>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <sstream>
#include <string>
#include <sys/resource.h>
#include <unistd.h>
#include <vector>

namespace fs = std::filesystem;
using pocketslicer::Engine;
using pocketslicer::detail::starts_as_step;

namespace {

std::string corpus_dir()
{
    const char *value = std::getenv("PS_CORPUS_DIR");
    return value && *value ? value : PS_CORPUS_DIR;
}

const std::string CORPUS   = corpus_dir();
const std::string PROJECT  = CORPUS + "/orca/ender3pro_profile.3mf";
const std::string CUBE     = CORPUS + "/generated/cube_20mm.stl";
const std::string BOX      = CORPUS + "/generated/box.step";
const std::string CYLINDER = CORPUS + "/generated/cylinder.stp";
const std::string ASSEMBLY = CORPUS + "/generated/assembly.step";
const std::string CUT      = CORPUS + "/generated/cut_short.step";
const std::string NO_SOLID = CORPUS + "/generated/no_solid.step";
const std::string NAMES_ANOTHER = CORPUS + "/generated/names_another_file.step";
const std::string MIXED_UP = CORPUS + "/generated/mixed_up_references.step";
const std::string LINES_LOST = CORPUS + "/generated/lines_lost.step";
const std::string SCRAP = CORPUS + "/generated/scrap.step";

// A folder of its own for a test's files, removed with everything in it.
struct TempDir
{
    fs::path path;
    explicit TempDir(const std::string &name) : path(fs::temp_directory_path() / ("pocketslicer_step_" + std::to_string(::getpid()) + "_" + name))
    {
        fs::remove_all(path);
        fs::create_directories(path);
    }
    ~TempDir()
    {
        std::error_code ec;
        fs::remove_all(path, ec);
    }
    std::string file(const std::string &name) const { return (path / name).string(); }
};

std::string read_file(const std::string &path)
{
    std::ifstream      in(path, std::ios::binary);
    std::ostringstream out;
    out << in.rdbuf();
    return out.str();
}

void write_file(const std::string &path, const std::string &text)
{
    std::ofstream out(path, std::ios::binary | std::ios::trunc);
    out << text;
}

// The most memory this program has held at one time, in megabytes.
long peak_memory_mb()
{
    struct rusage usage {};
    getrusage(RUSAGE_SELF, &usage);
    return usage.ru_maxrss / 1024;
}

bool left_out_one(const std::vector<pocketslicer::Message> &notices)
{
    for (const auto &notice : notices)
        if (notice.severity == pocketslicer::Severity::Warning && notice.text == "This STEP file is damaged: 1 part of it was left out")
            return true;
    return false;
}

bool starts(const std::string &text)
{
    std::istringstream in(text);
    return starts_as_step(in);
}

// What a reading reports, in the order it reports it.
struct Seen
{
    std::vector<int>         percents;
    std::vector<std::string> stages;
    pocketslicer::ProgressFn fn()
    {
        return [this](int percent, const std::string &stage) {
            percents.push_back(percent);
            stages.push_back(stage);
        };
    }
};

bool near(double a, double b, double tolerance) { return std::abs(a - b) <= tolerance; }

// Where a sliced file extrudes, between two heights.
struct Extent
{
    double min_x = 1e9, max_x = -1e9, min_y = 1e9, max_y = -1e9;
    int    moves = 0;
};
Extent extruded_between(const std::string &gcode, double from_z, double to_z)
{
    Extent             e;
    std::istringstream in(gcode);
    std::string        line;
    double             z = 0, x = 0, y = 0;
    bool               in_object = false;
    while (std::getline(in, line)) {
        if (line.rfind(";Z:", 0) == 0)
            z = std::atof(line.c_str() + 3);
        else if (line.rfind("; printing object ", 0) == 0)
            in_object = true;
        else if (line.rfind("; stop printing object ", 0) == 0)
            in_object = false;
        if (line.rfind("G1 ", 0) != 0)
            continue;
        const size_t px = line.find(" X"), py = line.find(" Y");
        if (px != std::string::npos)
            x = std::atof(line.c_str() + px + 2);
        if (py != std::string::npos)
            y = std::atof(line.c_str() + py + 2);
        if (!in_object || line.find(" E") == std::string::npos || line.find(" E-") != std::string::npos || (px == std::string::npos && py == std::string::npos))
            continue;
        if (z < from_z || z > to_z)
            continue;
        e.min_x = std::min(e.min_x, x);
        e.max_x = std::max(e.max_x, x);
        e.min_y = std::min(e.min_y, y);
        e.max_y = std::max(e.max_y, y);
        ++e.moves;
    }
    return e;
}

}

TEST_CASE("a STEP file is told by its first line", "[step]")
{
    CHECK(starts("ISO-10303-21;\nHEADER;\n"));
    CHECK(starts("ISO-10303-21;"));
    CHECK(starts("\xEF\xBB\xBFISO-10303-21;\r\nHEADER;"));
    CHECK(starts("\r\n \tISO-10303-21;HEADER;"));
    CHECK(starts(read_file(BOX)));
    CHECK(starts(read_file(CUT)));

    CHECK_FALSE(starts(""));
    CHECK_FALSE(starts("ISO-10303-21"));
    CHECK_FALSE(starts("iso-10303-21;\n"));
    CHECK_FALSE(starts("HEADER;\nISO-10303-21;\n"));
    CHECK_FALSE(starts("/* ISO-10303-21; */"));
    CHECK_FALSE(starts("solid cube\n"));
    CHECK_FALSE(starts(std::string(100, ' ') + "ISO-10303-21;"));
    CHECK_FALSE(starts(read_file(CUBE)));
}

TEST_CASE("a STEP box loads as one object, named after its file, and says how far the reading is", "[step]")
{
    Engine engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    Seen seen;
    auto r = engine.load_model(BOX, seen.fn());
    INFO(r.error);
    REQUIRE(r.ok);
    CHECK_FALSE(r.canceled);
    CHECK_FALSE(r.has_embedded_profile);
    CHECK(r.notices.empty());
    CHECK(r.object_settings.empty());
    REQUIRE(engine.plates().size() == 1);
    const auto objects = engine.objects();
    REQUIRE(objects.size() == 1);
    CHECK(objects[0].name == "box.step");
    CHECK(near(objects[0].size_x, 20., 1e-6));
    CHECK(near(objects[0].size_y, 20., 1e-6));
    CHECK(near(objects[0].size_z, 10., 1e-6));
    CHECK(objects[0].triangles == 12);
    CHECK(objects[0].parts == 1);
    CHECK(objects[0].instances == 1);
    CHECK(objects[0].fits);

    // From 0 to 100, never backwards, in words that say what takes the time.
    REQUIRE(seen.percents.size() >= 2);
    CHECK(seen.percents.front() == 0);
    CHECK(seen.percents.back() == 100);
    for (size_t i = 1; i < seen.percents.size(); ++i)
        CHECK(seen.percents[i] > seen.percents[i - 1]);
    for (const std::string &stage : seen.stages)
        CHECK(stage == "Reading the STEP file");

    TempDir tmp("box");
    auto    sliced = engine.slice_to_file(tmp.file("box.gcode"));
    INFO(sliced.error);
    REQUIRE(sliced.ok);
    CHECK(sliced.layer_count == 50);
    CHECK(read_file(tmp.file("box.gcode")).find("box.step") != std::string::npos);
}

TEST_CASE("a STEP file's round faces become a mesh as fine as OrcaSlicer's own", "[step]")
{
    Engine engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    auto r = engine.load_model(CYLINDER);
    INFO(r.error);
    REQUIRE(r.ok);
    const auto objects = engine.objects();
    REQUIRE(objects.size() == 1);
    CHECK(objects[0].name == "cylinder.stp");
    // No point of the mesh lies further than 0.003 mm from the cylinder.
    CHECK(near(objects[0].size_x, 20., 0.007));
    CHECK(near(objects[0].size_y, 20., 0.007));
    CHECK(near(objects[0].size_z, 15., 1e-6));
    // A chord that stays within 0.003 mm of a 10 mm circle spans at most 2.8 degrees: at least 128 sides.
    CHECK(objects[0].triangles >= 4 * 128);
    CHECK(objects[0].triangles < 20000);
    CHECK(objects[0].parts == 1);
}

TEST_CASE("a STEP assembly becomes one object with a part for each solid, each where the assembly puts it", "[step]")
{
    Engine engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    auto r = engine.load_model(ASSEMBLY);
    INFO(r.error);
    REQUIRE(r.ok);
    const auto objects = engine.objects();
    REQUIRE(objects.size() == 1);
    CHECK(objects[0].name == "assembly.step");
    CHECK(objects[0].parts == 2);
    CHECK(objects[0].negative_volumes == 0);
    // A 30 x 20 x 4 plate with a 12 mm peg on it.
    CHECK(near(objects[0].size_x, 30., 0.007));
    CHECK(near(objects[0].size_y, 20., 0.007));
    CHECK(near(objects[0].size_z, 16., 1e-6));

    TempDir tmp("assembly");
    REQUIRE(engine.set_option("print_sequence", "by layer"));
    auto sliced = engine.slice_to_file(tmp.file("assembly.gcode"));
    INFO(sliced.error);
    REQUIRE(sliced.ok);
    CHECK(sliced.layer_count == 80);
    const std::string gcode = read_file(tmp.file("assembly.gcode"));
    // The object is centred on the 220 mm bed. The plate is printed up to 4 mm, 30 mm wide.
    const Extent plate = extruded_between(gcode, 1., 3.9);
    REQUIRE(plate.moves > 100);
    CHECK(near(plate.min_x, 95.3, 0.2));
    CHECK(near(plate.max_x, 124.7, 0.2));
    CHECK(near(plate.min_y, 100.3, 0.2));
    CHECK(near(plate.max_y, 119.7, 0.2));
    // Above it only the peg, 8 mm across, in the middle of the plate: where the assembly puts it,
    // not at the corner where its own file has it.
    const Extent peg = extruded_between(gcode, 5., 15.9);
    REQUIRE(peg.moves > 100);
    CHECK(near(peg.min_x, 106.3, 0.2));
    CHECK(near(peg.max_x, 113.7, 0.2));
    CHECK(near(peg.min_y, 106.3, 0.2));
    CHECK(near(peg.max_y, 113.7, 0.2));
}

TEST_CASE("STEP files that cannot be read are refused with the reason, and the model before them stays", "[step]")
{
    TempDir tmp("refused");
    Engine  engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    REQUIRE(engine.load_model(CUBE).ok);

    auto cut = engine.load_model(CUT);
    CHECK_FALSE(cut.ok);
    CHECK_FALSE(cut.canceled);
    CHECK(cut.error == "The STEP file could not be read. It may be damaged or not a STEP file");

    auto empty = engine.load_model(NO_SOLID);
    CHECK_FALSE(empty.ok);
    CHECK(empty.error == "The STEP file holds no solid that can be made into a mesh");

    // Under a STEP name, but not STEP: told before the CAD kernel sees it.
    write_file(tmp.file("notes.step"), "These are my notes about the bracket.\n");
    auto notes = engine.load_model(tmp.file("notes.step"));
    CHECK_FALSE(notes.ok);
    CHECK(notes.error.find("not a STEP file") != std::string::npos);
    fs::copy_file(CUBE, tmp.file("cube.stp"));
    CHECK(engine.load_model(tmp.file("cube.stp")).error.find("not a STEP file") != std::string::npos);
    write_file(tmp.file("empty.step"), "");
    CHECK_FALSE(engine.load_model(tmp.file("empty.step")).ok);

    // The first line alone is not enough for the kernel.
    write_file(tmp.file("start_only.step"), "ISO-10303-21;\n");
    CHECK(engine.load_model(tmp.file("start_only.step")).error.find("could not be read") != std::string::npos);
    write_file(tmp.file("junk.step"), "ISO-10303-21;\nHEADER;\nENDSEC;\nDATA;\n#1 = NO_SUCH_THING('x',#2,(#1,#1));\n#2=;;;\nENDSEC;\nEND-ISO-10303-21;\n");
    CHECK_FALSE(engine.load_model(tmp.file("junk.step")).ok);

    auto missing = engine.load_model(tmp.file("nowhere.step"));
    CHECK_FALSE(missing.ok);
    CHECK(missing.error.find("File not found") != std::string::npos);

    // The cube is still the model, and it slices.
    REQUIRE(engine.has_model());
    const auto objects = engine.objects();
    REQUIRE(objects.size() == 1);
    CHECK(objects[0].name == "cube_20mm.stl");
    auto sliced = engine.slice_to_file(tmp.file("cube.gcode"));
    INFO(sliced.error);
    CHECK(sliced.ok);
    CHECK(sliced.layer_count == 100);
}

TEST_CASE("the mesh of a STEP file is kept while that file is the model and has not changed", "[step]")
{
    TempDir           tmp("kept");
    const std::string path = tmp.file("model.step");
    fs::copy_file(BOX, path);
    Engine engine;
    REQUIRE(engine.load_profile(PROJECT).ok);

    Seen first;
    REQUIRE(engine.load_model(path, first.fn()).ok);
    CHECK_FALSE(first.percents.empty());

    // The app loads the model again for every check and every slice: no second reading.
    for (int i = 0; i < 3; ++i) {
        Seen again;
        auto r = engine.load_model(path, again.fn());
        REQUIRE(r.ok);
        CHECK(again.percents.empty());
        REQUIRE(engine.objects().size() == 1);
        CHECK(engine.objects()[0].name == "model.step");
        CHECK(engine.objects()[0].triangles == 12);
        CHECK(near(engine.objects()[0].size_z, 10., 1e-6));
    }
    // What was done to the model the last time does not come back with the kept mesh.
    REQUIRE(engine.scale(2.));
    CHECK(near(engine.objects()[0].size_z, 20., 1e-6));
    REQUIRE(engine.load_model(path).ok);
    CHECK(near(engine.objects()[0].size_z, 10., 1e-6));

    // Another file under the same name is read.
    fs::remove(path);
    fs::copy_file(CYLINDER, path);
    Seen changed;
    REQUIRE(engine.load_model(path, changed.fn()).ok);
    CHECK_FALSE(changed.percents.empty());
    CHECK(near(engine.objects()[0].size_z, 15., 1e-6));

    // A file that cannot be read leaves the model and its kept mesh.
    CHECK_FALSE(engine.load_model(CUT).ok);
    Seen kept;
    REQUIRE(engine.load_model(path, kept.fn()).ok);
    CHECK(kept.percents.empty());

    // Another model lets the mesh go: the STEP file is read again after it.
    REQUIRE(engine.load_model(CUBE).ok);
    Seen after;
    REQUIRE(engine.load_model(path, after.fn()).ok);
    CHECK_FALSE(after.percents.empty());
    CHECK(near(engine.objects()[0].size_z, 15., 1e-6));
}

TEST_CASE("the reading of a STEP file can be stopped, and the model before it stays", "[step]")
{
    Engine engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    REQUIRE(engine.load_model(CUBE).ok);

    // Stopped as soon as the reading says that it started.
    int  calls = 0;
    auto r     = engine.load_model(ASSEMBLY, [&](int, const std::string &) {
        ++calls;
        engine.cancel();
    });
    CHECK(calls >= 1);
    CHECK_FALSE(r.ok);
    CHECK(r.canceled);
    CHECK(r.error == "Canceled");
    REQUIRE(engine.has_model());
    CHECK(engine.objects()[0].name == "cube_20mm.stl");

    // A stop that was asked for earlier does not stop the next reading, nor the next slice.
    engine.cancel();
    Seen seen;
    auto again = engine.load_model(ASSEMBLY, seen.fn());
    INFO(again.error);
    REQUIRE(again.ok);
    CHECK_FALSE(again.canceled);
    CHECK(seen.percents.back() == 100);
    CHECK(engine.objects()[0].parts == 2);
    TempDir tmp("stopped");
    REQUIRE(engine.set_option("print_sequence", "by layer"));
    CHECK(engine.slice_to_file(tmp.file("out.gcode")).ok);
}

TEST_CASE("a STEP file that names another file is read alone", "[step]")
{
    // The box says that its shape is in "secret.step". OrcaSlicer's reader would open that file
    // and add what it holds; a file from the internet must not make the app read other files.
    TempDir tmp("alone");
    TempDir elsewhere("elsewhere");
    fs::copy_file(NAMES_ANOTHER, tmp.file("model.step"));
    fs::copy_file(CYLINDER, tmp.file("secret.step"));
    Engine engine;
    auto   r = engine.load_model(tmp.file("model.step"));
    INFO(r.error);
    REQUIRE(r.ok);
    auto objects = engine.objects();
    REQUIRE(objects.size() == 1);
    CHECK(objects[0].parts == 1);
    CHECK(objects[0].triangles == 12);
    CHECK(near(objects[0].size_z, 10., 1e-6));

    // The same with a full path, to a file in another folder.
    fs::copy_file(CYLINDER, elsewhere.file("secret.step"));
    std::string       text = read_file(NAMES_ANOTHER);
    const std::string name = "secret.step";
    size_t            count = 0;
    for (size_t at = text.find(name); at != std::string::npos; at = text.find(name, at + elsewhere.file(name).size())) {
        text.replace(at, name.size(), elsewhere.file(name));
        ++count;
    }
    REQUIRE(count == 2);
    write_file(tmp.file("full_path.step"), text);
    r = engine.load_model(tmp.file("full_path.step"));
    INFO(r.error);
    REQUIRE(r.ok);
    objects = engine.objects();
    REQUIRE(objects.size() == 1);
    CHECK(objects[0].parts == 1);
    CHECK(objects[0].triangles == 12);
    CHECK(near(objects[0].size_z, 10., 1e-6));
}

TEST_CASE("a STEP file whose references are mixed up is read as far as it goes and does not end the program", "[step]")
{
    // The assembly with a line whose direction is a point, a vector whose direction is a point and
    // a part put at a direction. The CAD kernel as it comes follows each of these to nothing and
    // the program ends there; with PocketSlicer's patch it leaves out what cannot be made and
    // makes the rest: both parts, the plate without the edge that had the line.
    Engine engine;
    REQUIRE(engine.load_model(CUBE).ok);
    const auto r = engine.load_model(MIXED_UP);
    INFO(r.error);
    CHECK_FALSE(r.canceled);
    REQUIRE(r.ok);
    REQUIRE(engine.objects().size() == 1);
    CHECK(engine.objects()[0].name == "mixed_up_references.step");
    CHECK(engine.objects()[0].parts == 2);
    CHECK(engine.objects()[0].triangles > 12);
    // The engine goes on as before.
    REQUIRE(engine.load_model(BOX).ok);
    CHECK(engine.objects()[0].triangles == 12);
}

TEST_CASE("a scrap of a damaged STEP solid is left out, and the user is told", "[step]")
{
    // A box and a "solid" of one three-cornered face, whose mesh is one triangle. libslic3r takes
    // a part of one triangle to have a hull that it has not, which ended the program when the
    // object was measured.
    TempDir tmp("scrap");
    Engine  engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    auto r = engine.load_model(SCRAP);
    INFO(r.error);
    REQUIRE(r.ok);
    auto objects = engine.objects();
    REQUIRE(objects.size() == 1);
    CHECK(objects[0].parts == 1);
    CHECK(objects[0].triangles == 12);
    CHECK(near(objects[0].size_x, 20., 1e-6));
    CHECK(near(objects[0].size_z, 10., 1e-6));
    // With and without the objects' own settings, and again when the kept mesh is used.
    CHECK(left_out_one(r.notices));
    CHECK(left_out_one(r.notices_without_object_settings));
    r = engine.load_model(SCRAP);
    REQUIRE(r.ok);
    CHECK(left_out_one(r.notices));
    CHECK(engine.objects()[0].parts == 1);
    auto sliced = engine.slice_to_file(tmp.file("scrap.gcode"));
    INFO(sliced.error);
    CHECK(sliced.ok);
    CHECK(sliced.layer_count == 50);

    // A whole file says nothing of the kind.
    r = engine.load_model(BOX);
    REQUIRE(r.ok);
    CHECK_FALSE(left_out_one(r.notices));
}

TEST_CASE("a STEP solid whose mesh is nothing but flat triangles is left out and takes no memory to speak of", "[step]")
{
    // The assembly without three of its lines. The peg's round face has lost its seam, and every
    // triangle the kernel makes of the peg has two corners in one place. The mesh library drops
    // such triangles, and for the mesh without faces that was left it then made its largest
    // table: 13 GB, which ends the program on a phone and on most computers.
    TempDir    tmp("flat");
    Engine     engine;
    const long before = peak_memory_mb();
    auto       r      = engine.load_model(LINES_LOST);
    CHECK(peak_memory_mb() - before < 1024);
    INFO(r.error);
    REQUIRE(r.ok);
    REQUIRE(engine.objects().size() == 1);
    CHECK(engine.objects()[0].parts == 1);
    CHECK(near(engine.objects()[0].size_x, 30., 1e-6));
    CHECK(left_out_one(r.notices));

    // Without the line that puts the peg on the plate, the peg is all the file holds: nothing is left.
    std::string text;
    std::istringstream lines(read_file(LINES_LOST));
    for (std::string line; std::getline(lines, line);)
        if (line.rfind("#259 = ", 0) != 0)
            text += line + "\n";
    REQUIRE(text.size() < read_file(LINES_LOST).size());
    write_file(tmp.file("peg.step"), text);
    r = engine.load_model(tmp.file("peg.step"));
    CHECK(peak_memory_mb() - before < 1024);
    CHECK_FALSE(r.ok);
    CHECK_FALSE(r.canceled);
    CHECK(r.error == "The STEP file holds no solid that can be made into a mesh");
    // The model before it stays.
    REQUIRE(engine.objects().size() == 1);
    CHECK(engine.objects()[0].name == "lines_lost.step");
}

TEST_CASE("a STEP solid far larger than any printer is meshed to its size, not to 0.003 mm", "[step]")
{
    // The cylinder with its lengths in other units. At 0.003 mm the one of 20 m has 22,940
    // triangles and takes five times as long; a ball of that size works out at some 16 million
    // triangles and one of a kilometre at more than any memory holds. Above 3 m a solid is
    // meshed to a millionth of its size: made to fit a bed, that is still finer than 0.003 mm.
    TempDir           tmp("large");
    const std::string text = read_file(CYLINDER);
    const std::string unit = "SI_UNIT(.MILLI.,.METRE.)";
    REQUIRE(text.find(unit) != std::string::npos);
    const auto triangles_in = [&](const std::string &name, const std::string &other_unit, double size_mm) {
        std::string changed = text;
        changed.replace(changed.find(unit), unit.size(), other_unit);
        write_file(tmp.file(name), changed);
        Engine engine;
        auto   r = engine.load_model(tmp.file(name));
        INFO(name << ": " << r.error);
        REQUIRE(r.ok);
        REQUIRE(engine.objects().size() == 1);
        CHECK(near(engine.objects()[0].size_x, size_mm, size_mm * 1e-6));
        return engine.objects()[0].triangles;
    };
    Engine engine;
    REQUIRE(engine.load_model(CYLINDER).ok);
    const auto millimetres = engine.objects()[0].triangles;
    const auto centimetres = triangles_in("centimetres.stp", "SI_UNIT(.CENTI.,.METRE.)", 200.);
    const auto metres      = triangles_in("metres.stp", "SI_UNIT($,.METRE.)", 20000.);
    const auto kilometres  = triangles_in("kilometres.stp", "SI_UNIT(.KILO.,.METRE.)", 2e7);
    // Up to 3 m nothing changes: a larger solid has more triangles.
    CHECK(centimetres > millimetres);
    // Above it the mesh no longer grows with the size.
    CHECK(metres > centimetres);
    CHECK(metres < 12000);
    CHECK(kilometres == metres);
}

TEST_CASE("the bridge says when a load was stopped", "[step][bridge]")
{
    pocketslicer::LoadResult r;
    r.error = "Canceled";
    CHECK(pocketslicer::bridge::to_json(r).find("\"canceled\":false") != std::string::npos);
    r.canceled = true;
    CHECK(pocketslicer::bridge::to_json(r).find("\"ok\":false,\"canceled\":true,\"error\":\"Canceled\"") != std::string::npos);
}
