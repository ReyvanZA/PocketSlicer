#include "bridge.h"

#include <catch2/catch_test_macros.hpp>

#include <limits>
#include <new>
#include <stdexcept>
#include <thread>
#include <vector>

using namespace pocketslicer;
using namespace pocketslicer::bridge;

TEST_CASE("UTF-8 converts to UTF-16 and back", "[bridge]")
{
    const std::string text = "cube \xC3\xA9 \xE2\x82\xAC \xF0\x9F\x99\x82.stl";
    const std::u16string utf16 = utf8_to_utf16(text);
    CHECK(utf16 == u"cube \u00E9 \u20AC \U0001F642.stl");
    CHECK(utf16_to_utf8(utf16) == text);
}

TEST_CASE("Invalid UTF-8 becomes U+FFFD instead of failing", "[bridge]")
{
    CHECK(utf8_to_utf16("a\xFF" "b") == u"a\uFFFDb");
    CHECK(utf8_to_utf16("a\xC3") == u"a\uFFFD");
    CHECK(utf8_to_utf16("\xC3(") == u"\uFFFD(");
    CHECK(utf8_to_utf16("\xC0\xAF") == u"\uFFFD\uFFFD");
    CHECK(utf8_to_utf16("\xED\xA0\x80") == u"\uFFFD\uFFFD\uFFFD");
    CHECK(utf8_to_utf16("\xF4\x90\x80\x80") == u"\uFFFD\uFFFD\uFFFD\uFFFD");
    CHECK(utf8_to_utf16("\xE2\x82" "x") == u"\uFFFDx");
    CHECK(utf8_to_utf16(std::string("a\0b", 3)) == std::u16string(u"a\0b", 3));
}

TEST_CASE("Unpaired surrogates in UTF-16 become U+FFFD", "[bridge]")
{
    CHECK(utf16_to_utf8(std::u16string(1, char16_t(0xD800))) == "\xEF\xBF\xBD");
    CHECK(utf16_to_utf8(std::u16string{char16_t(0xDC00), u'a'}) == "\xEF\xBF\xBD" "a");
}

TEST_CASE("JSON strings escape quotes, backslashes and control characters", "[bridge]")
{
    CHECK(json_string("") == "\"\"");
    CHECK(json_string("say \"hi\"\\") == "\"say \\\"hi\\\"\\\\\"");
    CHECK(json_string("a\nb\tc\r") == "\"a\\nb\\tc\\r\"");
    CHECK(json_string(std::string("\x01\x1f\x7f", 3)) == "\"\\u0001\\u001f\\u007f\"");
    CHECK(json_string("\xC3\xA9") == "\"\xC3\xA9\"");
}

TEST_CASE("LoadResult and ProfileResult as JSON", "[bridge]")
{
    LoadResult load;
    load.ok                   = true;
    load.has_embedded_profile = true;
    load.notices.push_back({Severity::Warning, "Modifier ignored", "brim_width"});
    CHECK(to_json(load) == "{\"ok\":true,\"canceled\":false,\"error\":\"\",\"hasEmbeddedProfile\":true,\"notices\":"
                           "[{\"severity\":\"warning\",\"text\":\"Modifier ignored\",\"optionKey\":\"brim_width\"}],"
                           "\"noticesWithoutObjectSettings\":[],\"objectSettings\":[]}");
    load.notices_without_object_settings.push_back({Severity::Info, "Own settings ignored", ""});
    CHECK(to_json(load).find(",\"noticesWithoutObjectSettings\":[{\"severity\":\"info\",\"text\":\"Own settings ignored\"") !=
          std::string::npos);
    load.object_settings.push_back({"cube \"A\"", "height range", "2 to 10 mm", "layer_height", "0.16", 0});
    load.object_settings.push_back({"tower", "object", "", "sparse_infill_density", "40%", 3});
    CHECK(to_json(load.object_settings) ==
          "[{\"object\":\"cube \\\"A\\\"\",\"scope\":\"height range\",\"name\":\"2 to 10 mm\",\"key\":\"layer_height\",\"value\":\"0.16\","
          "\"objectIndex\":0},"
          "{\"object\":\"tower\",\"scope\":\"object\",\"name\":\"\",\"key\":\"sparse_infill_density\",\"value\":\"40%\",\"objectIndex\":3}]");
    CHECK(to_json(load).find(",\"objectSettings\":[{\"object\":") != std::string::npos);

    ProfileResult profile;
    profile.error            = "bad";
    profile.substituted_keys = {"a", "b\"c"};
    profile.unknown_keys     = {"future_key"};
    profile.info.printer_name  = "Ender-3 Pro 0.6 nozzle";
    profile.info.filament_name = "PLA";
    profile.info.process_name  = "PLA 0.20mm 0.6";
    profile.info.source        = "OrcaSlicer 2.5.3";
    profile.info.printer_keys  = 1;
    profile.info.filament_keys = 2;
    profile.info.process_keys  = 3;
    profile.problems.push_back({Severity::Error, "too thin", "wall_loops"});
    CHECK(to_json(profile) ==
          "{\"ok\":false,\"error\":\"bad\",\"substitutedKeys\":[\"a\",\"b\\\"c\"],\"unknownKeys\":[\"future_key\"],"
          "\"info\":{\"printerName\":\"Ender-3 Pro 0.6 nozzle\",\"filamentName\":\"PLA\",\"processName\":\"PLA 0.20mm 0.6\","
          "\"source\":\"OrcaSlicer 2.5.3\",\"printerKeys\":1,\"filamentKeys\":2,\"processKeys\":3},"
          "\"problems\":[{\"severity\":\"error\",\"text\":\"too thin\",\"optionKey\":\"wall_loops\"}]}");
    CHECK(to_json(std::vector<std::string>{}) == "[]");
}

TEST_CASE("SliceResult as JSON, with non-finite numbers as null", "[bridge]")
{
    SliceResult r;
    r.ok           = true;
    r.print_time_s = 1234.5;
    r.filament_mm  = 0.1;
    r.filament_g   = std::numeric_limits<double>::quiet_NaN();
    r.layer_count  = 100;
    r.warnings     = {{Severity::Error, "x", ""}, {Severity::Info, "y", ""}};
    CHECK(to_json(r) == "{\"ok\":true,\"canceled\":false,\"error\":\"\",\"warnings\":"
                        "[{\"severity\":\"error\",\"text\":\"x\",\"optionKey\":\"\"},"
                        "{\"severity\":\"info\",\"text\":\"y\",\"optionKey\":\"\"}],"
                        "\"printTimeS\":1234.5,\"filamentMm\":0.1,\"filamentG\":null,\"layerCount\":100,"
                        "\"cost\":0,\"filamentType\":\"\",\"layerHeight\":0}");

    r.filament_g = std::numeric_limits<double>::infinity();
    CHECK(to_json(r).find("\"filamentG\":null") != std::string::npos);
    CHECK(to_json(std::vector<Message>{}) == "[]");
}

TEST_CASE("setting definitions as JSON, without unbounded ends", "[bridge]")
{
    SettingDef d;
    d.key         = "support_type";
    d.label       = "Type";
    d.category    = "Support";
    d.tooltip     = "Say \"hi\"";
    d.type        = "enum";
    d.part        = "process";
    d.mode        = "simple";
    d.enum_values = {"normal(auto)", "tree(auto)"};
    d.enum_labels = {"Normal (auto)", "Tree (auto)"};
    SettingDef n;
    n.key  = "wall_loops";
    n.type = "int";
    n.min  = 0;
    CHECK(to_json(std::vector<SettingDef>{d, n}) ==
          "{\"ok\":true,\"settings\":[{\"key\":\"support_type\",\"label\":\"Type\",\"category\":\"Support\","
          "\"tooltip\":\"Say \\\"hi\\\"\",\"type\":\"enum\",\"unit\":\"\",\"part\":\"process\",\"mode\":\"simple\","
          "\"enumValues\":[\"normal(auto)\",\"tree(auto)\"],\"enumLabels\":[\"Normal (auto)\",\"Tree (auto)\"]},"
          "{\"key\":\"wall_loops\",\"label\":\"\",\"category\":\"\",\"tooltip\":\"\",\"type\":\"int\",\"unit\":\"\","
          "\"part\":\"\",\"mode\":\"\",\"enumValues\":[],\"enumLabels\":[],\"min\":0}]}");
}

TEST_CASE("guarded() turns exceptions into an error result", "[bridge]")
{
    CHECK(guarded([] { return std::string("{\"ok\":true}"); }) == "{\"ok\":true}");
    CHECK(guarded([]() -> std::string { throw std::runtime_error("mesh \"broken\""); }) ==
          "{\"ok\":false,\"error\":\"Engine error: mesh \\\"broken\\\"\"}");
    CHECK(guarded([]() -> std::string { throw 42; }) == "{\"ok\":false,\"error\":\"Engine error: unknown exception\"}");
    CHECK(guarded([]() -> std::string { throw std::bad_alloc(); }) ==
          "{\"ok\":false,\"error\":" + json_string(pocketslicer::OUT_OF_MEMORY_ERROR) + "}");
}

TEST_CASE("ProgressBox keeps the latest, highest progress", "[bridge]")
{
    ProgressBox box;
    CHECK(box.json() == "{\"percent\":-1,\"stage\":\"\"}");
    ProgressFn fn = box.callback();
    fn(10, "Slicing");
    fn(5, "older report");
    CHECK(box.json() == "{\"percent\":10,\"stage\":\"Slicing\"}");
    fn(10, "Generating \"skirt\"");
    CHECK(box.json() == "{\"percent\":10,\"stage\":\"Generating \\\"skirt\\\"\"}");
    box.reset();
    CHECK(box.json() == "{\"percent\":-1,\"stage\":\"\"}");
}

TEST_CASE("ProgressBox can be written and read from several threads", "[bridge]")
{
    ProgressBox box;
    std::vector<std::thread> writers;
    for (int t = 0; t < 4; ++t)
        writers.emplace_back([&box, t] {
            for (int i = 0; i <= 100; ++i)
                box.set(i, "thread " + std::to_string(t));
        });
    for (int i = 0; i < 200; ++i)
        CHECK(box.json().rfind("{\"percent\":", 0) == 0);
    for (auto &w : writers)
        w.join();
    CHECK(box.json().rfind("{\"percent\":100,", 0) == 0);
}

TEST_CASE("Setting changes parse from key=value lines", "[bridge]")
{
    CHECK(parse_options("").empty());
    const OptionList options = parse_options("layer_height=0.28\nwall_loops=2\r\n\nno equals sign\n=no key\n"
                                             "filename_format={input_filename_base}=x.gcode\nempty=");
    REQUIRE(options.size() == 4);
    CHECK(options[0] == std::make_pair(std::string("layer_height"), std::string("0.28")));
    CHECK(options[1] == std::make_pair(std::string("wall_loops"), std::string("2")));
    CHECK(options[2] == std::make_pair(std::string("filename_format"), std::string("{input_filename_base}=x.gcode")));
    CHECK(options[3] == std::make_pair(std::string("empty"), std::string()));
    CHECK(parse_options("last=1").size() == 1);
}
