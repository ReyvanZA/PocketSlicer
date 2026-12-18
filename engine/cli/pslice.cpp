// pslice: command-line front end to the PocketSlicer engine.
//
//   pslice [--profile FILE] [--plate N] [--set KEY=VALUE]... [--repeat N]
//          [--resources DIR] [--quiet] [--time] MODEL -o OUT.gcode
//   pslice --list-plates MODEL
//   pslice --profile FILE [--plate N] [--lay-flat] [--scale PERCENT | --fit]
//          [--center] --objects MODEL
//   pslice --profile FILE [--profile-info] [--save-profile OUT.ini]
//   pslice --list-settings
//   pslice --version
//
// MODEL is an STL or 3MF. Without --profile, a project 3MF's own settings are
// used. --plate is 1-based like OrcaSlicer's. --repeat slices N times in one
// process and prints resident memory after each run (the soak test). --time
// prints how long loading (resources, profile, model) and each slice took, in
// seconds of wall-clock time (the Phase 2 speed gate on the phone).
// --objects lists the plate's objects (size, parts, fit) instead of slicing;
// --center moves the plate's objects to the middle of the bed first.
// --lay-flat turns each object onto its largest flat face; --scale scales the
// plate's objects by PERCENT (100 = unchanged); --fit scales them to the
// largest size that fits the bed and centres them. Applied in that order,
// before slicing or listing; --objects also prints the factor that would fit.
// --profile-info prints the profile's names, its parts and the settings that
// were skipped or failed validation; --save-profile writes it as an .ini that
// --profile reads back. Neither needs a model.
//
// --list-settings prints the settings the app's advanced list offers, one per
// line: part, mode, type, category, key, label.
//
// Exit status: 0 ok, 1 slicing or validation failed, 2 bad arguments or input.
#include "pocketslicer/engine.h"

#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iostream>
#include <string>
#include <utility>
#include <vector>

namespace {

void usage(std::ostream &out)
{
    out << "usage: pslice [--profile FILE] [--plate N] [--set KEY=VALUE]... [--repeat N]\n"
           "              [--resources DIR] [--quiet] [--time]\n"
           "              MODEL -o OUT.gcode\n"
           "       pslice --list-plates MODEL\n"
           "       pslice --profile FILE [--plate N] [--lay-flat] [--scale PERCENT | --fit]\n"
           "              [--center] --objects MODEL\n"
           "       pslice --profile FILE [--profile-info] [--save-profile OUT.ini]\n"
           "       pslice --list-settings\n"
           "       pslice --version\n";
}

// Resident set size in KiB, from /proc/self/status (Linux and Android).
long resident_kib()
{
    std::ifstream status("/proc/self/status");
    std::string   line;
    while (std::getline(status, line))
        if (line.rfind("VmRSS:", 0) == 0)
            return std::strtol(line.c_str() + 6, nullptr, 10);
    return -1;
}

const char *severity_name(pocketslicer::Severity s)
{
    switch (s) {
    case pocketslicer::Severity::Info: return "info";
    case pocketslicer::Severity::Warning: return "warning";
    case pocketslicer::Severity::Error: return "error";
    }
    return "?";
}

bool parse_int(const char *text, int &out)
{
    char *end = nullptr;
    long  v   = std::strtol(text, &end, 10);
    if (end == text || *end != '\0' || v < 0 || v > 1000000)
        return false;
    out = int(v);
    return true;
}

} // namespace

int main(int argc, char **argv)
{
    std::string                                      model_path, out_path, profile_path, save_profile_path;
    std::string                                      resources = PS_DEFAULT_RESOURCES_DIR;
    std::vector<std::pair<std::string, std::string>> settings;
    int                                              plate = 1, repeat = 1;
    bool list_plates = false, quiet = false, timing = false, profile_info = false, list_objects = false, center = false,
         lay_flat = false, fit = false;
    double scale_percent = 0.;

    for (int i = 1; i < argc; ++i) {
        const std::string arg = argv[i];
        auto              next = [&](const char *what) -> const char * {
            if (i + 1 >= argc) {
                std::cerr << "pslice: " << arg << " needs " << what << "\n";
                std::exit(2);
            }
            return argv[++i];
        };
        if (arg == "--version") {
            std::cout << "pslice (PocketSlicer), powered by the OrcaSlicer engine " << pocketslicer::engine_version() << "\n";
            return 0;
        } else if (arg == "--list-settings") {
            for (const auto &d : pocketslicer::Engine::setting_defs())
                std::cout << d.part << "\t" << d.mode << "\t" << d.type << "\t" << d.category << "\t" << d.key << "\t" << d.label << "\n";
            return 0;
        } else if (arg == "-h" || arg == "--help") {
            usage(std::cout);
            return 0;
        } else if (arg == "--resources") {
            resources = next("a folder");
        } else if (arg == "--profile") {
            profile_path = next("a file");
        } else if (arg == "-o" || arg == "--output") {
            out_path = next("a file");
        } else if (arg == "--plate") {
            if (!parse_int(next("a number"), plate) || plate < 1) {
                std::cerr << "pslice: --plate must be 1 or more\n";
                return 2;
            }
        } else if (arg == "--repeat") {
            if (!parse_int(next("a number"), repeat) || repeat < 1) {
                std::cerr << "pslice: --repeat must be 1 or more\n";
                return 2;
            }
        } else if (arg == "--set") {
            const std::string kv = next("KEY=VALUE");
            const size_t      eq = kv.find('=');
            if (eq == std::string::npos || eq == 0) {
                std::cerr << "pslice: --set needs KEY=VALUE, got " << kv << "\n";
                return 2;
            }
            settings.emplace_back(kv.substr(0, eq), kv.substr(eq + 1));
        } else if (arg == "--save-profile") {
            save_profile_path = next("a file");
        } else if (arg == "--profile-info") {
            profile_info = true;
        } else if (arg == "--objects") {
            list_objects = true;
        } else if (arg == "--center") {
            center = true;
        } else if (arg == "--lay-flat") {
            lay_flat = true;
        } else if (arg == "--fit") {
            fit = true;
        } else if (arg == "--scale") {
            const char *text = next("a percentage");
            char       *end  = nullptr;
            scale_percent    = std::strtod(text, &end);
            if (end == text || *end != '\0' || !(scale_percent > 0.)) {
                std::cerr << "pslice: --scale needs a percentage above 0, got " << text << "\n";
                return 2;
            }
        } else if (arg == "--list-plates") {
            list_plates = true;
        } else if (arg == "--quiet") {
            quiet = true;
        } else if (arg == "--time") {
            timing = true;
        } else if (!arg.empty() && arg[0] == '-') {
            std::cerr << "pslice: unknown option " << arg << "\n";
            usage(std::cerr);
            return 2;
        } else if (model_path.empty()) {
            model_path = arg;
        } else {
            std::cerr << "pslice: more than one model given\n";
            return 2;
        }
    }
    const bool profile_only = (profile_info || !save_profile_path.empty()) && model_path.empty();
    if (profile_only ? profile_path.empty() : (model_path.empty() || (!list_plates && !list_objects && out_path.empty()))) {
        usage(std::cerr);
        return 2;
    }

    using Clock          = std::chrono::steady_clock;
    const auto load_start = Clock::now();
    auto       seconds    = [](Clock::time_point since) {
        return std::chrono::duration<double>(Clock::now() - since).count();
    };

    pocketslicer::set_resources_dir(resources);
    pocketslicer::Engine engine;
    if (!profile_path.empty()) {
        auto profile = engine.load_profile(profile_path);
        if (!profile.ok) {
            std::cerr << "pslice: profile: " << profile.error << "\n";
            return 2;
        }
        for (const std::string &key : profile.substituted_keys)
            std::cerr << "warning: profile value for " << key << " was replaced by a default\n";
        for (const std::string &key : profile.unknown_keys)
            std::cerr << "warning: profile setting " << key << " is not known to this engine and was skipped\n";
        if (profile_info) {
            const auto &i = profile.info;
            std::cout << "printer\t" << i.printer_name << "\nfilament\t" << i.filament_name << "\nprocess\t"
                      << i.process_name << "\nsource\t" << i.source << "\nparts\tprinter=" << i.printer_keys
                      << " filament=" << i.filament_keys << " process=" << i.process_keys << "\n";
            for (const std::string &key : profile.unknown_keys)
                std::cout << "unknown\t" << key << "\n";
            for (const auto &p : profile.problems)
                std::cout << "problem\t" << p.option_key << "\t" << p.text << "\n";
        }
        if (!save_profile_path.empty()) {
            std::string error;
            if (!engine.save_profile(save_profile_path, &error)) {
                std::cerr << "pslice: --save-profile: " << error << "\n";
                return 1;
            }
        }
        if (profile_only)
            return 0;
    }
    auto loaded = engine.load_model(model_path);
    if (!loaded.ok) {
        std::cerr << "pslice: model: " << loaded.error << "\n";
        return 2;
    }
    for (const auto &notice : loaded.notices)
        std::cerr << severity_name(notice.severity) << ": " << notice.text << "\n";

    if (list_plates) {
        for (const auto &p : engine.plates())
            std::cout << (p.index + 1) << "\t" << p.object_count << " object(s)\t" << p.name << "\n";
        return 0;
    }
    if (!engine.select_plate(plate - 1)) {
        std::cerr << "pslice: plate " << plate << " does not exist (" << engine.plates().size() << " plate(s))\n";
        return 2;
    }
    for (const auto &[key, value] : settings) {
        std::string error;
        if (!engine.set_option(key, value, &error)) {
            std::cerr << "pslice: " << error << "\n";
            return 2;
        }
    }
    if (fit && scale_percent > 0.) {
        std::cerr << "pslice: --scale and --fit cannot be combined\n";
        return 2;
    }
    if (lay_flat)
        engine.lay_flat();
    if (scale_percent > 0. && !engine.scale(scale_percent / 100.)) {
        std::cerr << "pslice: cannot scale by " << scale_percent << "%\n";
        return 2;
    }
    if (fit) {
        const double factor = engine.fit_scale();
        if (!(factor > 0.) || !engine.scale(factor)) {
            std::cerr << "pslice: --fit needs a profile and an object on the plate\n";
            return 2;
        }
        center = true;
        if (!quiet)
            std::cerr << "scaled to " << factor * 100. << "%\n";
    }
    if (center && !engine.center_on_bed()) {
        std::cerr << "pslice: --center needs a profile and an object on the plate\n";
        return 2;
    }
    if (list_objects) {
        for (const auto &o : engine.objects())
            std::cout << o.name << "\t" << o.size_x << " x " << o.size_y << " x " << o.size_z << " mm\t" << o.parts
                      << " part(s)\t" << o.negative_volumes << " negative\t" << o.instances << " instance(s)\t"
                      << o.triangles << " triangles\t" << (o.fits ? "fits" : "does not fit") << "\n";
        std::cout << "fit scale " << engine.fit_scale() * 100. << "%\n";
        return 0;
    }

    if (timing)
        std::cout << "time load_s " << seconds(load_start) << "\n";

    for (int run = 1; run <= repeat; ++run) {
        const auto slice_start  = Clock::now();
        int        last_percent = -1;
        auto progress     = [&](int percent, const std::string &stage) {
            if (!quiet && percent != last_percent) {
                std::cerr << "[" << percent << "%] " << stage << "\n";
                last_percent = percent;
            }
        };
        auto result = engine.slice_to_file(out_path, progress);
        if (timing)
            std::cout << "time slice_s " << seconds(slice_start) << "\n";
        for (const auto &w : result.warnings)
            std::cerr << severity_name(w.severity) << ": " << w.text << (w.option_key.empty() ? "" : " (" + w.option_key + ")") << "\n";
        if (!result.ok) {
            std::cerr << "pslice: " << result.error << "\n";
            return 1;
        }
        if (repeat > 1)
            std::cout << "run " << run << " rss_kib " << resident_kib() << "\n";
        else
            std::cout << "wrote " << out_path << ": " << result.layer_count << " layers, " << result.print_time_s
                      << " s, " << result.filament_mm << " mm filament\n";
    }
    return 0;
}
