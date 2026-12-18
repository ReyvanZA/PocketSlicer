// Unit tests for the PocketSlicer engine API (engine/include/pocketslicer/engine.h).
#include "pocketslicer/engine.h"

#include "bridge.h"

#include <catch2/catch_test_macros.hpp>
#include <catch2/reporters/catch_reporter_event_listener.hpp>
#include <catch2/reporters/catch_reporter_registrars.hpp>

#include <unistd.h>

#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <sstream>
#include <string>

namespace fs = std::filesystem;
using pocketslicer::Engine;
using pocketslicer::Severity;

namespace {

// The build machine's paths, unless the environment names others: on the phone
// the corpus and resources are pushed elsewhere (tools/android_gate.py).
std::string dir_from_env(const char *name, const char *fallback)
{
    const char *value = std::getenv(name);
    return value && *value ? value : fallback;
}

const std::string CORPUS    = dir_from_env("PS_CORPUS_DIR", PS_CORPUS_DIR);
const std::string CUBE      = CORPUS + "/generated/cube_20mm.stl";
const std::string OVERSIZED = CORPUS + "/generated/oversized_300mm.stl";
const std::string PROJECT   = CORPUS + "/orca/ender3pro_profile.3mf";
const std::string GCODE     = CORPUS + "/orca/orca_sliced.gcode";
const std::string PRUSA_3MF = CORPUS + "/orca/printables_or_prusa.3mf";
const std::string CORRUPT_3MF = CORPUS + "/broken/corrupt_model.3mf";

// Every test slices with the engine's data files from the pinned source tree.
// Set when the run starts, not during static initialisation, whose order
// relative to libslic3r's own statics is unspecified.
class ResourcesListener : public Catch::EventListenerBase
{
public:
    using Catch::EventListenerBase::EventListenerBase;
    void testRunStarting(const Catch::TestRunInfo &) override { pocketslicer::set_resources_dir(dir_from_env("PS_RESOURCES_DIR", PS_RESOURCES_DIR)); }
};

// A temporary output path removed when the test ends.
struct TempFile
{
    fs::path path;
    explicit TempFile(const std::string &name)
        : path(fs::temp_directory_path() / ("pocketslicer_test_" + std::to_string(::getpid()) + "_" + name))
    {}
    ~TempFile()
    {
        std::error_code ec;
        fs::remove(path, ec);
    }
    std::string str() const { return path.string(); }
};

std::string read_file(const std::string &path)
{
    std::ifstream     in(path, std::ios::binary);
    std::stringstream ss;
    ss << in.rdbuf();
    return ss.str();
}

bool has_error(const std::vector<pocketslicer::Message> &messages)
{
    for (const auto &m : messages)
        if (m.severity == Severity::Error)
            return true;
    return false;
}

} // namespace

CATCH_REGISTER_LISTENER(ResourcesListener)

TEST_CASE("engine reports the pinned OrcaSlicer version")
{
    CHECK(std::string(pocketslicer::engine_version()) == "2.5.3");
}

TEST_CASE("load_model rejects unsupported and missing files")
{
    Engine engine;
    auto   r = engine.load_model(CORPUS + "/README.md");
    CHECK_FALSE(r.ok);
    CHECK(r.error.find("STL and 3MF") != std::string::npos);
    CHECK_FALSE(engine.has_model());

    r = engine.load_model(CORPUS + "/generated/does_not_exist.stl");
    CHECK_FALSE(r.ok);
    CHECK(r.error.find("not found") != std::string::npos);
}

TEST_CASE("an STL loads as one plate without a profile")
{
    Engine engine;
    auto   r = engine.load_model(CUBE);
    REQUIRE(r.ok);
    CHECK_FALSE(r.has_embedded_profile);
    CHECK(engine.has_model());
    CHECK_FALSE(engine.has_profile());
    REQUIRE(engine.plates().size() == 1);
    CHECK(engine.plates()[0].object_count == 1);
    CHECK(engine.selected_plate() == 0);
    CHECK_FALSE(engine.select_plate(1));
    CHECK_FALSE(engine.select_plate(-1));
    CHECK(engine.select_plate(0));
}

TEST_CASE("a failed load keeps the previous model")
{
    Engine engine;
    REQUIRE(engine.load_model(CUBE).ok);
    CHECK_FALSE(engine.load_model(CORPUS + "/does_not_exist.stl").ok);
    CHECK(engine.has_model());
    REQUIRE(engine.plates().size() == 1);
    CHECK(engine.plates()[0].object_count == 1);
}

TEST_CASE("a failed slice leaves no stale output file")
{
    TempFile out("stale.gcode");
    { std::ofstream(out.path) << "old"; }
    Engine engine;
    REQUIRE(engine.load_model(CUBE).ok);
    auto r = engine.slice_to_file(out.str()); // no profile: fails
    CHECK_FALSE(r.ok);
    CHECK_FALSE(fs::exists(out.path));
}

TEST_CASE("reading a 3MF leaves no scratch files behind")
{
    const fs::path tmp = fs::temp_directory_path() / ("ps_scratch_" + std::to_string(getpid()));
    fs::create_directories(tmp);
    struct Restore
    {
        fs::path tmp;
        ~Restore()
        {
            pocketslicer::set_temporary_dir((fs::temp_directory_path() / "pocketslicer").string());
            std::error_code ec;
            fs::remove_all(tmp, ec);
        }
    } restore{tmp};
    pocketslicer::set_temporary_dir(tmp.string());
    {
        Engine engine;
        REQUIRE(engine.load_profile(PROJECT).ok);
        REQUIRE(engine.load_model(PROJECT).ok);
        REQUIRE(engine.load_model(PRUSA_3MF).ok);
        // A 3MF that fails half-way through still cleans up after itself.
        CHECK_FALSE(engine.load_model(CORRUPT_3MF).ok);
        CHECK_FALSE(engine.load_profile(CORRUPT_3MF).ok);
    }
    std::string left;
    for (const auto &entry : fs::recursive_directory_iterator(tmp))
        left += entry.path().string() + "\n";
    INFO("left behind:\n" << left);
    CHECK(left.empty());
}

TEST_CASE("slicing needs a model and a profile")
{
    TempFile out("needs.gcode");
    Engine   engine;
    auto     r = engine.slice_to_file(out.str());
    CHECK_FALSE(r.ok);
    CHECK(r.error == "No model loaded");

    REQUIRE(engine.load_model(CUBE).ok);
    r = engine.slice_to_file(out.str());
    CHECK_FALSE(r.ok);
    CHECK(r.error == "No profile loaded");
    CHECK(has_error(engine.validate()));
    CHECK_FALSE(fs::exists(out.path));
}

TEST_CASE("a profile loads from an OrcaSlicer project 3MF")
{
    Engine engine;
    auto   p = engine.load_profile(PROJECT);
    REQUIRE(p.ok);
    CHECK(engine.has_profile());
    CHECK(engine.get_option("printer_settings_id") == "Ender-3 Pro 0.6 nozzle");
    CHECK(engine.get_option("nozzle_diameter") == "0.6");
    CHECK(engine.get_option("layer_height") == "0.2");
}

TEST_CASE("a profile loads from OrcaSlicer G-code")
{
    Engine engine;
    auto   p = engine.load_profile(GCODE);
    REQUIRE(p.ok);
    CHECK(engine.get_option("printer_settings_id") == "Ender-3 Pro 0.6 nozzle");
    CHECK(engine.get_option("print_settings_id") == "PLA 0.20mm 0.6");
}

TEST_CASE("load_profile rejects other files")
{
    Engine engine;
    auto   p = engine.load_profile(CUBE);
    CHECK_FALSE(p.ok);
    CHECK_FALSE(engine.has_profile());
    p = engine.load_profile(CORPUS + "/orca/missing.3mf");
    CHECK_FALSE(p.ok);
    CHECK(p.error.find("not found") != std::string::npos);
}

TEST_CASE("set_option validates keys and values")
{
    Engine engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    std::string error;
    CHECK_FALSE(engine.set_option("no_such_setting", "1", &error));
    CHECK(error.find("Unknown setting") != std::string::npos);
    CHECK_FALSE(engine.set_option("wall_loops", "lots", &error));
    CHECK(engine.get_option("wall_loops") != "lots");
    CHECK(engine.set_option("wall_loops", "4", &error));
    CHECK(engine.get_option("wall_loops") == "4");
    // A new profile drops earlier changes.
    REQUIRE(engine.load_profile(PROJECT).ok);
    CHECK(engine.get_option("wall_loops") != "4");
}

TEST_CASE("profile values leave out changes and the model's plate settings")
{
    Engine engine;
    CHECK(engine.get_profile_option("wall_loops") == "2"); // no profile: OrcaSlicer's default
    REQUIRE(engine.load_profile(PROJECT).ok);
    REQUIRE(engine.set_option("wall_loops", "7"));
    CHECK(engine.get_option("wall_loops") == "7");
    CHECK(engine.get_profile_option("wall_loops") == "3");
    CHECK(engine.get_profile_option("no_such_setting").empty());
}

TEST_CASE("clear_options brings back the profile's values")
{
    Engine engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    const std::string walls = engine.get_option("wall_loops");
    const std::string layer = engine.get_option("layer_height");
    REQUIRE(engine.set_option("wall_loops", "7"));
    REQUIRE(engine.set_option("layer_height", "0.28"));
    engine.clear_options();
    CHECK(engine.get_option("wall_loops") == walls);
    CHECK(engine.get_option("layer_height") == layer);
    engine.clear_options(); // nothing to clear is harmless
    CHECK(engine.get_option("wall_loops") == walls);
}

TEST_CASE("the app's setting changes replace each other, all or nothing")
{
    namespace bridge = pocketslicer::bridge;
    Engine engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    const std::string layer = engine.get_option("layer_height");

    CHECK(bridge::set_options(engine, "layer_height=0.28\nwall_loops=5\n") ==
          "{\"ok\":true,\"error\":\"\",\"optionKey\":\"\"}");
    CHECK(engine.get_option("wall_loops") == "5");
    // The next call replaces the earlier changes instead of adding to them.
    REQUIRE(bridge::set_options(engine, "wall_loops=2").find("\"ok\":true") != std::string::npos);
    CHECK(engine.get_option("wall_loops") == "2");
    CHECK(engine.get_option("layer_height") == layer);

    // A bad value drops every change, also the good ones before it.
    const std::string bad = bridge::set_options(engine, "wall_loops=4\nsupport_type=sideways\n");
    CHECK(bad.find("\"ok\":false") != std::string::npos);
    CHECK(bad.find("\"optionKey\":\"support_type\"") != std::string::npos);
    CHECK(engine.get_option("wall_loops") == "3");
    const std::string unknown = bridge::set_options(engine, "no_such_setting=1");
    CHECK(unknown.find("Unknown setting") != std::string::npos);

    // Profile values leave out the changes.
    REQUIRE(bridge::set_options(engine, "wall_loops=6").find("\"ok\":true") != std::string::npos);
    CHECK(bridge::get_profile_options(engine, "layer_height\nwall_loops\nsupport_type\nno_such_setting\n") ==
          "{\"ok\":true,\"values\":{\"layer_height\":\"0.2\",\"wall_loops\":\"3\","
          "\"support_type\":\"normal(auto)\",\"no_such_setting\":\"\"}}");
    CHECK(bridge::get_profile_options(engine, "") == "{\"ok\":true,\"values\":{}}");
}

TEST_CASE("a 20 mm cube slices with the desktop profile")
{
    TempFile out("cube.gcode");
    Engine   engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    REQUIRE(engine.load_model(CUBE).ok);
    CHECK_FALSE(has_error(engine.validate()));

    int  last = -1;
    bool monotonic = true;
    auto r = engine.slice_to_file(out.str(), [&](int percent, const std::string &) {
        if (percent < last)
            monotonic = false;
        last = percent;
    });
    INFO(r.error);
    REQUIRE(r.ok);
    CHECK_FALSE(r.canceled);
    CHECK(r.layer_count == 100); // 20 mm at 0.2 mm
    CHECK(r.print_time_s > 60.);
    CHECK(r.filament_mm > 100.);
    CHECK(last == 100);
    CHECK(monotonic);

    const std::string gcode = read_file(out.str());
    CHECK(gcode.find("; HEADER_BLOCK_START") == 0);
    CHECK(gcode.find("; CONFIG_BLOCK_START") != std::string::npos);
    CHECK(gcode.find("; printer_settings_id = Ender-3 Pro 0.6 nozzle") != std::string::npos);
}

TEST_CASE("the profile can be loaded after the model")
{
    TempFile out("late_profile.gcode");
    Engine   engine;
    REQUIRE(engine.load_model(CUBE).ok);
    REQUIRE(engine.load_profile(PROJECT).ok);
    auto r = engine.slice_to_file(out.str());
    INFO(r.error);
    CHECK(r.ok);
}

TEST_CASE("a model larger than the bed is rejected")
{
    TempFile out("oversized.gcode");
    Engine   engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    REQUIRE(engine.load_model(OVERSIZED).ok);
    CHECK(has_error(engine.validate()));
    auto r = engine.slice_to_file(out.str());
    CHECK_FALSE(r.ok);
    CHECK(r.error.find("outside") != std::string::npos);
}

TEST_CASE("a changed setting reaches the G-code")
{
    TempFile out("override.gcode");
    Engine   engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    REQUIRE(engine.load_model(CUBE).ok);
    REQUIRE(engine.set_option("layer_height", "0.25"));
    auto r = engine.slice_to_file(out.str());
    REQUIRE(r.ok);
    CHECK(read_file(out.str()).find("; layer_height = 0.25") != std::string::npos);
}

TEST_CASE("the app's quick settings reach the G-code")
{
    TempFile out("quick.gcode");
    Engine   engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    REQUIRE(engine.load_model(CUBE).ok);
    REQUIRE(engine.set_option("layer_height", "0.28"));
    REQUIRE(engine.set_option("wall_loops", "2"));
    REQUIRE(engine.set_option("enable_support", "1"));
    REQUIRE(engine.set_option("support_type", "tree(auto)"));
    REQUIRE(engine.set_option("support_on_build_plate_only", "1"));
    auto r = engine.slice_to_file(out.str());
    REQUIRE(r.ok);
    const std::string gcode = read_file(out.str());
    CHECK(gcode.find("; layer_height = 0.28") != std::string::npos);
    CHECK(gcode.find("; wall_loops = 2") != std::string::npos);
    CHECK(gcode.find("; support_type = tree(auto)") != std::string::npos);
    CHECK(gcode.find("; support_on_build_plate_only = 1") != std::string::npos);

    // Cleared, the next slice uses the profile again.
    engine.clear_options();
    r = engine.slice_to_file(out.str());
    REQUIRE(r.ok);
    const std::string again = read_file(out.str());
    CHECK(again.find("; layer_height = 0.2\n") != std::string::npos);
    CHECK(again.find("; wall_loops = 3") != std::string::npos);
}

TEST_CASE("cancel stops a running slice and leaves no file")
{
    TempFile out("cancel.gcode");
    Engine   engine;
    REQUIRE(engine.load_profile(PROJECT).ok);
    REQUIRE(engine.load_model(CUBE).ok);
    auto r = engine.slice_to_file(out.str(), [&](int percent, const std::string &) {
        if (percent >= 10)
            engine.cancel();
    });
    CHECK_FALSE(r.ok);
    CHECK(r.canceled);
    CHECK_FALSE(fs::exists(out.path));

    // The engine is usable again afterwards.
    r = engine.slice_to_file(out.str());
    INFO(r.error);
    CHECK(r.ok);
}

TEST_CASE("cancel with nothing running is harmless")
{
    Engine engine;
    engine.cancel();
    CHECK_FALSE(engine.has_model());
}

TEST_CASE("an OrcaSlicer project slices with its own settings")
{
    TempFile out("project.gcode");
    Engine   engine;
    auto     r = engine.load_model(PROJECT);
    REQUIRE(r.ok);
    CHECK(r.has_embedded_profile);
    CHECK(engine.has_profile());
    REQUIRE(engine.plates().size() == 1);
    CHECK(engine.plates()[0].object_count == 1);
    auto s = engine.slice_to_file(out.str());
    INFO(s.error);
    CHECK(s.ok);
    CHECK(s.layer_count == 52); // as in the desktop G-code
}

TEST_CASE("a 3MF from another program loads as one plate")
{
    Engine engine;
    auto   r = engine.load_model(PRUSA_3MF);
    INFO(r.error);
    REQUIRE(r.ok);
    REQUIRE(engine.plates().size() == 1);
    CHECK(engine.plates()[0].object_count >= 1);
    CHECK_FALSE(r.has_embedded_profile);
}

TEST_CASE("a 3MF from another program is centred on the bed and matches desktop")
{
    // PrusaSlicer placed this model for a 250x210 bed; desktop centres it on the
    // Ender's 220x220 bed. The golden G-code is desktop's slice of it.
    const std::string golden = CORPUS + "/golden/m_test_supports.gcode";
    TempFile out("m_test.gcode");
    Engine   engine;
    REQUIRE(engine.load_profile(golden).ok);
    REQUIRE(engine.load_model(CORPUS + "/orca/m_test_supports.3mf").ok);
    REQUIRE(engine.slice_to_file(out.str()).ok);
    // Desktop's first move is to the brim start of the centred model at
    // X46.26 Y94.132; allow last-digit rounding between compilers.
    std::ifstream in(out.path);
    std::string   line;
    double        x = 0, y = 0;
    while (std::getline(in, line))
        if (line.find(" F12000") != std::string::npos && std::sscanf(line.c_str(), "G1 X%lf Y%lf", &x, &y) == 2)
            break;
    CHECK(std::abs(x - 46.26) < 0.0015);
    CHECK(std::abs(y - 94.132) < 0.0015);
}
