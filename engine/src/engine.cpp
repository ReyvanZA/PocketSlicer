// PocketSlicer engine wrapper around OrcaSlicer's libslic3r.
//
// The slicing path follows OrcaSlicer's own command-line slicer
// (src/OrcaSlicer.cpp, CLI::run) and the desktop plate code
// (src/slic3r/GUI/PartPlate.cpp), so that output matches the desktop app:
//   config  = full defaults <- profile <- plate overrides, normalised the same way
//   plate   = origin from PartPlateList::compute_origin(), objects inside its bed
//   slicing = Print::apply, validate, process, export_gcode
#include "pocketslicer/engine.h"

#include "libslic3r/BuildVolume.hpp"
#include "libslic3r/Config.hpp"
#include "libslic3r/Format/bbs_3mf.hpp"
#include "libslic3r/GCode/GCodeProcessor.hpp"
#include "libslic3r/Layer.hpp"
#include "libslic3r/Model.hpp"
#include "libslic3r/Print.hpp"
#include "libslic3r/PrintConfig.hpp"
#include "libslic3r/Preset.hpp"
#include "libslic3r/libslic3r.h"
#include "libslic3r/miniz_extension.hpp"
#include "libslic3r/Utils.hpp"

#include <boost/algorithm/string/predicate.hpp>
#include <boost/algorithm/string/trim.hpp>
#include <boost/filesystem.hpp>
#include <boost/nowide/fstream.hpp>
#include <nlohmann/json.hpp>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <exception>
#include <mutex>
#include <optional>
#include <regex>
#include <set>
#include <type_traits>
#include <unordered_set>

namespace pocketslicer {

using namespace Slic3r;

const char *const OUT_OF_MEMORY_ERROR =
    "Not enough memory for this model. Close other apps and try again, or try a smaller model or "
    "lighter settings (for example normal instead of tree supports).";

const char *engine_version() { return PS_ORCA_VERSION; }

void set_resources_dir(const std::string &path) { Slic3r::set_resources_dir(path); }
void set_temporary_dir(const std::string &path) { Slic3r::set_temporary_dir(path); }

namespace {

// Removes the scratch folders that reading a 3MF leaves behind. libslic3r names
// them <temporary_dir>/orcaslicer_model/<date>/<time>#<pid>#<model id>; this
// deletes the ones of this process that appeared during the read, whether it
// succeeded or threw. The Model that owned a folder may also have queued a
// removal on libslic3r's backup thread, which recreates 3D/Objects inside it,
// so each folder is first renamed (atomic) and then deleted: the thread then
// works on a path that no longer exists and fails harmlessly.
// (The importer's backup code does not support loads on several threads.)
class ScratchGuard
{
public:
    ScratchGuard() : m_root(boost::filesystem::path(Slic3r::temporary_dir()) / "orcaslicer_model"), m_before(list()) {}
    ~ScratchGuard()
    {
        boost::system::error_code ec;
        for (const auto &dir : list()) {
            if (m_before.count(dir))
                continue;
            boost::filesystem::path doomed = dir;
            doomed += ".deleting";
            boost::filesystem::rename(dir, doomed, ec);
            boost::filesystem::remove_all(ec ? dir : doomed, ec);
        }
        // Drop date folders and the root when they are left empty.
        for (boost::filesystem::directory_iterator it(m_root, ec), end; !ec && it != end; it.increment(ec))
            if (boost::filesystem::is_empty(it->path(), ec))
                boost::filesystem::remove(it->path(), ec);
        if (boost::filesystem::is_empty(m_root, ec))
            boost::filesystem::remove(m_root, ec);
    }

private:
    std::set<boost::filesystem::path> list() const
    {
        std::set<boost::filesystem::path> dirs;
        const std::string tag = "#" + std::to_string(Slic3r::get_current_pid()) + "#";
        boost::system::error_code ec;
        for (boost::filesystem::directory_iterator day(m_root, ec), end; !ec && day != end; day.increment(ec)) {
            boost::system::error_code inner;
            for (boost::filesystem::directory_iterator it(day->path(), inner); !inner && it != end; it.increment(inner))
                if (it->path().filename().string().find(tag) != std::string::npos)
                    dirs.insert(it->path());
        }
        return dirs;
    }

    boost::filesystem::path           m_root;
    std::set<boost::filesystem::path> m_before;
};

} // namespace

namespace {

// Same layout rules as PartPlateList in the desktop app.
constexpr double LOGICAL_PART_PLATE_GAP = 1. / 5.;

int plate_columns(int plate_count)
{
    // compute_colum_count() in slic3r/GUI/PartPlate.hpp.
    float value       = std::sqrt(float(plate_count));
    float round_value = std::round(value);
    return value > round_value ? int(round_value) + 1 : int(round_value);
}

bool ends_with(const std::string &path, const char *ext) { return boost::algorithm::iends_with(path, ext); }

struct PlateDataList
{
    PlateDataPtrs list;
    ~PlateDataList() { release_PlateData_list(list); }
};

Message make_message(Severity severity, std::string text, std::string key = {})
{
    Message m;
    m.severity   = severity;
    m.text       = std::move(text);
    m.option_key = std::move(key);
    return m;
}

// OrcaSlicer leaves nil-valued options out of the G-code config block
// (GCode::append_full_config). For the filament override keys, nil means "override
// off", so one missing from the block was off on the desktop: restore that
// instead of letting the default (which may be on) fill it in.
void restore_nil_options(DynamicPrintConfig &config)
{
    if (config.empty())
        return;
    for (const auto &[key, def] : print_config_def.options) {
        if (!def.nullable || config.has(key) || !is_filament_extruder_override_key(key))
            continue;
        ConfigSubstitutionContext ctx(ForwardCompatibilitySubstitutionRule::Disable);
        config.set_deserialize_nothrow(key, "nil", ctx);
    }
}

// ---- Profile files ----------------------------------------------------------
//
// libslic3r reads a profile and silently drops the settings it does not know
// (ConfigBase::load_from_json, load_from_gcode_file). To list them, the wrapper
// reads the file's own keys a second time and checks each against the engine's
// definitions, after OrcaSlicer's own renames of old keys (handle_legacy).

// Keys and the program that wrote a profile file, as they appear in the file.
struct RawProfile
{
    std::vector<std::pair<std::string, std::string>> entries; // key, value (arrays: first element)
    std::string                                       source;  // e.g. "OrcaSlicer 2.5.3"
};

// Entries of a JSON preset that describe the file, not settings (see load_from_json()).
bool is_json_metadata_key(const std::string &key)
{
    static const std::unordered_set<std::string> keys = {
        BBL_JSON_KEY_VERSION, BBL_JSON_KEY_IS_CUSTOM, BBL_JSON_KEY_NAME, BBL_JSON_KEY_URL, BBL_JSON_KEY_TYPE,
        BBL_JSON_KEY_SETTING_ID, BBL_JSON_KEY_FILAMENT_ID, BBL_JSON_KEY_FROM, BBL_JSON_KEY_DESCRIPTION,
        BBL_JSON_KEY_INSTANTIATION, BBL_JSON_KEY_INCLUDES, BBL_JSON_KEY_BASE_ID, BBL_JSON_KEY_USER_ID,
        ORCA_JSON_KEY_RENAMED_FROM};
    return keys.count(key) > 0;
}

// The first `limit` bytes of a zip entry, without unpacking the rest.
std::optional<std::string> read_zip_prefix(mz_zip_archive &zip, const char *name, size_t limit)
{
    const int index = mz_zip_reader_locate_file(&zip, name, nullptr, 0);
    if (index < 0)
        return std::nullopt;
    mz_zip_reader_extract_iter_state *iter = mz_zip_reader_extract_iter_new(&zip, mz_uint(index), 0);
    if (iter == nullptr)
        return std::nullopt;
    std::string text(limit, '\0');
    size_t      filled = 0;
    while (filled < limit) {
        const size_t n = mz_zip_reader_extract_iter_read(iter, text.data() + filled, limit - filled);
        if (n == 0)
            break;
        filled += n;
    }
    mz_zip_reader_extract_iter_free(iter);
    text.resize(filled);
    return text;
}

std::optional<std::string> read_zip_entry(mz_zip_archive &zip, const char *name)
{
    const int index = mz_zip_reader_locate_file(&zip, name, nullptr, 0);
    if (index < 0)
        return std::nullopt;
    size_t size = 0;
    void  *data = mz_zip_reader_extract_to_heap(&zip, mz_uint(index), &size, 0);
    if (data == nullptr)
        return std::nullopt;
    std::string text(static_cast<const char *>(data), size);
    mz_free(data);
    return text;
}

RawProfile read_raw_3mf_unguarded(const std::string &path)
{
    RawProfile     raw;
    mz_zip_archive zip;
    mz_zip_zero_struct(&zip);
    if (!open_zip_reader(&zip, path))
        return raw;
    struct Closer
    {
        mz_zip_archive &zip;
        ~Closer() { close_zip_reader(&zip); }
    } closer{zip};

    if (auto text = read_zip_entry(zip, "Metadata/project_settings.config")) {
        const nlohmann::json j = nlohmann::json::parse(*text, nullptr, /*allow_exceptions=*/false);
        if (j.is_object())
            for (auto it = j.begin(); it != j.end(); ++it) {
                if (is_json_metadata_key(it.key()))
                    continue;
                std::string value;
                if (it.value().is_string())
                    value = it.value().get<std::string>();
                else if (it.value().is_array() && !it.value().empty() && it.value().front().is_string())
                    value = it.value().front().get<std::string>();
                raw.entries.emplace_back(it.key(), value);
            }
    }
    // <metadata name="OrcaSlicer">2.5.3</metadata> in the model file names the writer.
    // The metadata is at the start; the meshes after it can be hundreds of MB,
    // so only the start is unpacked.
    if (auto head_text = read_zip_prefix(zip, "3D/3dmodel.model", 64 * 1024)) {
        static const std::regex orca(R"(<metadata\s+name="OrcaSlicer"\s*>([^<]*)</metadata>)");
        static const std::regex app(R"(<metadata\s+name="Application"\s*>([^<]*)</metadata>)");
        const std::string &head = *head_text;
        std::smatch        m;
        if (std::regex_search(head, m, orca))
            raw.source = "OrcaSlicer " + boost::algorithm::trim_copy(m[1].str());
        else if (std::regex_search(head, m, app))
            raw.source = boost::algorithm::trim_copy(m[1].str());
    }
    return raw;
}

// Only extra information is read here (skipped keys, the writer), so a file
// it cannot read gives an empty result instead of failing the load.
RawProfile read_raw_3mf(const std::string &path)
{
    try {
        return read_raw_3mf_unguarded(path);
    } catch (const std::exception &) {
        return {};
    }
}

// Lines OrcaSlicer adds to its own G-code config block for other tools
// (GCode.cpp, "write compatible info" after append_full_config()); they copy
// settings it has under other names, so they are not unknown.
bool is_gcode_compatibility_key(const std::string &key)
{
    static const std::unordered_set<std::string> keys = {"first_layer_bed_temperature", "bed_shape",
                                                         "first_layer_temperature", "first_layer_height"};
    return keys.count(key) > 0;
}

RawProfile read_raw_gcode_unguarded(const std::string &path)
{
    RawProfile              raw;
    boost::nowide::ifstream in(path);
    std::string             line;
    bool                    in_block = false;
    static const std::regex generated(R"(^;\s*generated by\s+(\S+)\s+(\S+))");
    for (int n = 0; std::getline(in, line); ++n) {
        if (!line.empty() && line.back() == '\r')
            line.pop_back();
        std::smatch m;
        if (raw.source.empty() && n < 50 && std::regex_search(line, m, generated))
            raw.source = m[1].str() + " " + m[2].str();
        if (line.rfind("; CONFIG_BLOCK_START", 0) == 0) {
            in_block = true;
            continue;
        }
        if (line.rfind("; CONFIG_BLOCK_END", 0) == 0)
            break;
        // The same "; key = value" form load_from_gcode_file() reads.
        const size_t eq = line.find('=');
        if (in_block && eq != std::string::npos && eq > 1 && line.front() == ';') {
            std::string key = boost::algorithm::trim_copy(line.substr(1, eq - 1));
            if (!is_gcode_compatibility_key(key))
                raw.entries.emplace_back(std::move(key), boost::algorithm::trim_copy(line.substr(eq + 1)));
        }
    }
    return raw;
}

RawProfile read_raw_gcode(const std::string &path)
{
    try {
        return read_raw_gcode_unguarded(path);
    } catch (const std::exception &) {
        return {};
    }
}

// Keys of `raw` that no setting of this engine stands for, in the order read
// (G-code: file order; a 3MF's JSON: sorted).
std::vector<std::string> unknown_keys(const RawProfile &raw)
{
    std::vector<std::string>        unknown;
    std::unordered_set<std::string> seen;
    for (const auto &[file_key, file_value] : raw.entries) {
        std::string key = file_key, value = file_value;
        PrintConfigDef::handle_legacy(key, value); // renames old keys; empties removed ones
        if (!key.empty() && print_config_def.get(key) != nullptr)
            continue;
        if (seen.insert(file_key).second)
            unknown.push_back(file_key);
    }
    return unknown;
}

ProfileInfo describe_profile(const DynamicPrintConfig &config, const std::string &source)
{
    ProfileInfo info;
    info.source = source;
    auto string_of = [&config](const char *key) -> std::string {
        if (const auto *opt = config.option<ConfigOptionString>(key))
            return opt->value;
        if (const auto *opts = config.option<ConfigOptionStrings>(key))
            return opts->values.empty() ? std::string() : opts->values.front();
        return {};
    };
    info.printer_name  = string_of("printer_settings_id");
    info.filament_name = string_of("filament_settings_id");
    info.process_name  = string_of("print_settings_id");
    auto count = [&config](const std::vector<std::string> &keys) {
        int n = 0;
        for (const std::string &key : keys)
            if (config.has(key))
                ++n;
        return n;
    };
    info.printer_keys  = count(Preset::printer_options());
    info.filament_keys = count(Preset::filament_options());
    info.process_keys  = count(Preset::print_options());
    return info;
}

// ---- v1 scope ---------------------------------------------------------------
//
// PocketSlicer slices every object with one profile and one filament
// (docs/PLAN.md, v1 scope). A loaded model is reduced to that, and each thing
// dropped is named in a notice, so nothing changes silently.

bool has_settings_besides_extruder(const ModelConfig &config)
{
    for (const std::string &key : config.keys())
        if (key != "extruder")
            return true;
    return false;
}

bool uses_another_filament(const ModelConfig &config) { return config.has("extruder") && config.opt_int("extruder") > 1; }

std::string join_names(const std::vector<std::string> &names)
{
    std::string out;
    for (size_t i = 0; i < names.size() && i < 3; ++i)
        out += (i ? ", \"" : "\"") + names[i] + "\"";
    if (names.size() > 3)
        out += " and " + std::to_string(names.size() - 3) + " more";
    return out;
}

std::string count_of(int n, const char *one, const char *many) { return std::to_string(n) + " " + (n == 1 ? one : many); }

void reduce_to_v1_scope(Model &model, std::vector<DynamicPrintConfig> &plate_configs, std::vector<Message> &notices)
{
    int                      modifiers = 0, support_volumes = 0, painted_supports = 0, other_paint = 0, repaired = 0;
    bool                     layer_changes = false, multi_colour = false;
    std::vector<std::string> with_settings;
    for (ModelObject *object : model.objects) {
        bool settings = has_settings_besides_extruder(object->config);
        multi_colour |= uses_another_filament(object->config);
        object->config.reset();
        if (!object->layer_config_ranges.empty() || !object->layer_height_profile.empty()) {
            layer_changes = true;
            object->layer_config_ranges.clear();
            object->layer_height_profile.clear();
        }
        for (size_t i = object->volumes.size(); i-- > 0;) {
            ModelVolume *volume = object->volumes[i];
            if (volume->is_modifier() || volume->is_precise_seam() || volume->is_support_modifier()) {
                ++(volume->is_support_modifier() ? support_volumes : modifiers);
                object->delete_volume(i);
                continue;
            }
            settings |= has_settings_besides_extruder(volume->config);
            multi_colour |= uses_another_filament(volume->config) || volume->is_mm_painted();
            volume->config.reset();
            if (volume->is_fdm_support_painted()) {
                ++painted_supports;
                volume->supported_facets.reset();
            }
            if (volume->is_mm_painted())
                volume->mmu_segmentation_facets.reset();
            // Painted seams, fuzzy skin and textures are per-object choices too.
            if (volume->is_seam_painted() || volume->is_fuzzy_skin_painted() || volume->is_texture_displacement_painted()) {
                ++other_paint;
                volume->seam_facets.reset();
                volume->fuzzy_skin_facets.reset();
                for (int slot = 0; slot < int(TEXTURE_DISPLACEMENT_MAX_LAYERS); ++slot)
                    volume->texture_displacement_facet(slot).reset();
            }
        }
        if (settings)
            with_settings.push_back(object->name);
        if (object->get_repaired_errors_count() > 0)
            ++repaired;
    }
    // A project's plates also record how filaments map to extruders; with one
    // filament and extruder that is no setting (full_config() maps everything to 1).
    static const std::unordered_set<std::string> filament_mapping = {
        "filament_map_mode", "filament_map", "filament_volume_map", "enable_filament_dynamic_map",
        "has_filament_switcher", "imex_head_filament_map", "imex_parallel_mode"};
    int plates_with_settings = 0;
    for (DynamicPrintConfig &config : plate_configs) {
        for (const std::string &key : config.keys())
            if (!filament_mapping.count(key)) {
                ++plates_with_settings;
                break;
            }
        config.clear();
    }

    const std::string one_profile = ": PocketSlicer slices everything with one profile";
    if (modifiers > 0)
        notices.push_back(make_message(Severity::Warning, count_of(modifiers, "modifier", "modifiers") + " ignored" + one_profile));
    if (support_volumes > 0)
        notices.push_back(make_message(Severity::Warning, count_of(support_volumes, "support enforcer or blocker", "support enforcers and blockers") +
                                                              " ignored: supports follow the profile's settings"));
    if (painted_supports > 0)
        notices.push_back(make_message(Severity::Warning, "Painted supports on " + count_of(painted_supports, "part", "parts") +
                                                              " ignored: supports follow the profile's settings"));
    if (other_paint > 0)
        notices.push_back(make_message(Severity::Warning, "Painted seams, fuzzy skin and textures on " + count_of(other_paint, "part", "parts") +
                                                              " ignored" + one_profile));
    if (!with_settings.empty())
        notices.push_back(make_message(Severity::Warning, "Own settings of " + join_names(with_settings) + " ignored" + one_profile));
    if (plates_with_settings > 0)
        notices.push_back(make_message(Severity::Warning, "Plate settings ignored" + one_profile));
    if (layer_changes)
        notices.push_back(make_message(Severity::Warning, "Variable layer height and height range changes ignored" + one_profile));
    if (multi_colour)
        notices.push_back(make_message(Severity::Warning, "This is a multi-colour model: it prints in one filament"));
    if (repaired > 0)
        notices.push_back(make_message(Severity::Info, "Mesh errors were repaired in " + count_of(repaired, "object", "objects")));
}

// Number of distinct layer heights printed, across all objects and supports.
int count_layers(const Print &print)
{
    std::vector<coordf_t> zs;
    for (const PrintObject *object : print.objects()) {
        for (const Layer *layer : object->layers())
            zs.push_back(layer->print_z);
        for (const SupportLayer *layer : object->support_layers())
            zs.push_back(layer->print_z);
    }
    std::sort(zs.begin(), zs.end());
    zs.erase(std::unique(zs.begin(), zs.end(), [](coordf_t a, coordf_t b) { return std::abs(a - b) < EPSILON; }), zs.end());
    return int(zs.size());
}

} // namespace

namespace {

// Settings that make OrcaSlicer run a program or load a plug-in. A shared project or
// profile can carry them, so they are cleared after every merge and cannot be set.
constexpr const char *kBlockedSettings[] = {"post_process", "slicing_pipeline_plugin", "print_plugin_config_overrides",
                                            "filament_plugin_config_overrides"};

bool is_blocked_setting(const std::string &key)
{
    for (const char *blocked : kBlockedSettings)
        if (key == blocked)
            return true;
    return false;
}

void clear_blocked_settings(DynamicPrintConfig &config)
{
    for (const char *key : kBlockedSettings) {
        const ConfigOptionDef *def = print_config_def.get(key);
        if (def != nullptr && def->default_value && config.has(key))
            config.set_key_value(key, def->default_value->clone());
    }
}

} // namespace

struct Engine::Impl
{
    Model                             model;
    bool                              model_loaded = false;
    bool                              center_on_bed = false; // STL or 3MF without project settings
    std::optional<DynamicPrintConfig> embedded_profile; // from a project 3MF
    std::optional<DynamicPrintConfig> profile;          // from load_profile()
    ProfileInfo                       profile_info;     // of `profile`
    ProfileInfo                       embedded_info;    // of `embedded_profile`
    DynamicPrintConfig                overrides;        // from set_option()
    std::vector<Plate>                plates;
    std::vector<DynamicPrintConfig>   plate_configs; // each plate's own settings
    int                                           selected = 0;

    std::mutex         print_mutex; // guards `print` against cancel() from another thread
    Print             *print = nullptr;
    std::atomic<bool>  cancel_requested{false};

    const DynamicPrintConfig *base_profile() const
    {
        if (profile)
            return &*profile;
        if (embedded_profile)
            return &*embedded_profile;
        return nullptr;
    }

    // Full config for slicing the selected plate, assembled like CLI::run().
    DynamicPrintConfig full_config() const
    {
        DynamicPrintConfig config = DynamicPrintConfig::full_print_config();
        if (const DynamicPrintConfig *base = base_profile())
            config.apply(*base, true);
        if (selected < int(plate_configs.size()))
            config.apply(plate_configs[selected], true);
        config.apply(overrides, true);
        clear_blocked_settings(config);
        config.normalize_fdm();

        const int filament_count = int(config.option<ConfigOptionStrings>("filament_settings_id", true)->values.size());
        if (filament_count > 0)
            resize_mixed_filament_metadata(config, size_t(filament_count), size_t(filament_count));
        config.option<ConfigOptionEnum<PrinterTechnology>>("printer_technology", true)->value = ptFFF;

        FullPrintConfig fff;
        fff.apply(config, true);
        config.apply(fff, true);
        normalize_filament_values_to_variants(config);

        // Single extruder: every filament maps to extruder 1 (CLI::run, per plate).
        auto &filament_map = config.option<ConfigOptionInts>("filament_map", true)->values;
        const size_t n_filaments = std::max<size_t>(1, config.option<ConfigOptionStrings>("filament_settings_id", true)->values.size());
        filament_map.assign(n_filaments, 1);
        if (!config.has("nozzle_volume_type"))
            config.option<ConfigOptionEnumsGeneric>("nozzle_volume_type", true)->values.resize(1, nvtStandard);
        return config;
    }

    Vec3d plate_origin(const DynamicPrintConfig &config, int index) const
    {
        BoundingBoxf bed(config.option<ConfigOptionPoints>("printable_area")->values);
        const int    cols = plate_columns(std::max<int>(1, int(plates.size())));
        const int    row = index / cols, col = index % cols;
        return Vec3d(col * bed.size().x() * (1. + LOGICAL_PART_PLATE_GAP),
                     -row * bed.size().y() * (1. + LOGICAL_PART_PLATE_GAP), 0.);
    }

    BuildVolume build_volume(const DynamicPrintConfig &config, const Vec3d &origin) const
    {
        auto shift = [&origin](std::vector<Vec2d> pts) {
            for (Vec2d &p : pts)
                p += origin.head<2>();
            return pts;
        };
        std::vector<std::vector<Vec2d>> extruder_areas;
        if (const auto *areas = config.option<ConfigOptionPointsGroups>("extruder_printable_area"))
            for (const auto &area : areas->values)
                extruder_areas.push_back(shift(area));
        std::vector<double> extruder_heights;
        if (const auto *heights = config.option<ConfigOptionFloatsNullable>("extruder_printable_height"))
            for (double h : heights->values)
                extruder_heights.push_back(h);
        return BuildVolume(shift(config.option<ConfigOptionPoints>("printable_area")->values),
                           config.opt_float("printable_height"), extruder_areas, extruder_heights);
    }

    // Plate of each copy (per object, per instance; -1: on none), decided from
    // the positions the file gave, so that model tools that move copies (scale,
    // centre) never move them to another plate. Empty until a bed size is known.
    std::vector<std::vector<int>> copy_plates;

    // Counts each plate's objects from positions, as the desktop does, and
    // decides each copy's plate. Needs a bed size, so without a profile the
    // 3MF's own lists are kept. Once decided, the copies' plates stay until the
    // next model load (a later profile with another bed only recounts).
    void refresh_plate_counts()
    {
        if (!model_loaded || !base_profile())
            return;
        if (copy_plates.size() != model.objects.size()) {
            const DynamicPrintConfig config = full_config();
            BoundingBoxf             bed(config.option<ConfigOptionPoints>("printable_area")->values);
            copy_plates.clear();
            for (const ModelObject *object : model.objects) {
                std::vector<int> of_object(object->instances.size(), -1);
                for (size_t i = 0; i < object->instances.size(); ++i) {
                    const Vec2d centre = object->instance_bounding_box(i).center().head<2>();
                    for (size_t p = 0; p < plates.size() && of_object[i] < 0; ++p) {
                        const Vec2d origin = plate_origin(config, int(p)).head<2>();
                        if (BoundingBoxf(bed.min + origin, bed.max + origin).contains(centre))
                            of_object[i] = int(p);
                    }
                }
                copy_plates.push_back(std::move(of_object));
            }
        }
        for (Plate &plate : plates)
            plate.object_count = 0;
        for (const std::vector<int> &of_object : copy_plates)
            for (size_t p = 0; p < plates.size(); ++p)
                if (std::find(of_object.begin(), of_object.end(), int(p)) != of_object.end())
                    ++plates[p].object_count;
    }

    // The copies of `object` on the selected plate (see copy_plates); all of
    // them when there is one plate or no profile to place the plates.
    std::vector<size_t> instances_on_selected_plate(const ModelObject &object) const
    {
        const auto index = std::find(model.objects.begin(), model.objects.end(), &object) - model.objects.begin();
        return instances_on_selected_plate(size_t(index), object.instances.size());
    }

    // The same by the object's index, for a copy of the model (the slice's).
    std::vector<size_t> instances_on_selected_plate(size_t index, size_t instance_count) const
    {
        std::vector<size_t> out;
        const bool all = plates.size() <= 1 || index >= copy_plates.size() || copy_plates[index].size() != instance_count;
        for (size_t i = 0; i < instance_count; ++i)
            if (all || copy_plates[index][i] == selected)
                out.push_back(i);
        return out;
    }

    bool on_selected_plate(const ModelObject &object) const { return !instances_on_selected_plate(object).empty(); }

    // Like the desktop app, an STL, or a 3MF that carries no project settings
    // (e.g. from PrusaSlicer), is centred on the bed; a project keeps its placement.
    void place_stl_on_bed()
    {
        if (!center_on_bed || !base_profile())
            return;
        const DynamicPrintConfig config = full_config();
        BoundingBoxf bed(config.option<ConfigOptionPoints>("printable_area")->values);
        model.center_instances_around_point(bed.center());
        for (ModelObject *object : model.objects)
            object->ensure_on_bed();
    }

    std::optional<std::string> prepare_print(Print &print, Model &model, std::vector<Message> &messages);

    void reset_model()
    {
        model.clear_objects();
        model.clear_materials();
        model_loaded = false;
        center_on_bed = false;
        embedded_profile.reset();
        embedded_info = ProfileInfo();
        plates.clear();
        copy_plates.clear();
        plate_configs.clear();
        selected = 0;
    }
};

Engine::Engine() : m_impl(std::make_unique<Impl>())
{
    // libslic3r puts 3MF scratch folders under temporary_dir(); unset, that is
    // "/". Default it once to <system temp>/pocketslicer when the system has a
    // temp folder; otherwise (e.g. Android) set_temporary_dir() is required and
    // load_model() refuses 3MF files until it is called.
    static std::once_flag default_temporary_dir;
    std::call_once(default_temporary_dir, [] {
        if (!Slic3r::temporary_dir().empty())
            return;
        boost::system::error_code ec;
        const boost::filesystem::path system_temp = boost::filesystem::temp_directory_path(ec);
        if (!ec && !system_temp.empty())
            Slic3r::set_temporary_dir((system_temp / "pocketslicer").string());
    });
}
Engine::~Engine() = default;

LoadResult Engine::load_model(const std::string &path)
{
    LoadResult result;
    Impl      &d = *m_impl;

    // Nothing changes in the engine unless the new file loads completely.
    if (!ends_with(path, ".stl") && !ends_with(path, ".3mf")) {
        result.error = "Only STL and 3MF files are supported";
        return result;
    }
    if (!boost::filesystem::exists(path)) {
        result.error = "File not found: " + path;
        return result;
    }

    const bool                is_3mf = ends_with(path, ".3mf");
    DynamicPrintConfig        embedded;
    ConfigSubstitutionContext substitutions(ForwardCompatibilitySubstitutionRule::EnableSilent);
    PlateDataList             plate_data;
    Model                     model;
    if (is_3mf && Slic3r::temporary_dir().empty()) {
        result.error = "No temporary folder: call set_temporary_dir() before loading a 3MF";
        return result;
    }
    try {
        ScratchGuard scratch;
        LoadStrategy strategy = LoadStrategy::LoadModel | LoadStrategy::AddDefaultInstances;
        if (is_3mf)
            strategy = strategy | LoadStrategy::LoadConfig;
        model = Model::read_from_file(path, &embedded, &substitutions, strategy, &plate_data.list);
        // Forget the scratch folder without touching it (ScratchGuard deletes it),
        // so the model never asks the backup thread about it again.
        model.set_backup_path("detach");
    } catch (const std::bad_alloc &) {
        result.error = OUT_OF_MEMORY_ERROR;
        return result;
    } catch (const std::exception &e) {
        result.error = e.what();
        return result;
    }
    if (model.objects.empty()) {
        result.error = "The file contains no objects";
        return result;
    }

    // Before anything changes: describing the embedded profile reads the file again.
    std::optional<ProfileInfo> embedded_info;
    if (!embedded.empty())
        embedded_info = describe_profile(embedded, read_raw_3mf(path).source);

    d.reset_model();
    d.model        = std::move(model);
    d.model_loaded = true;
    // A model-only 3MF that still has plates keeps its placement, so objects
    // stay on their plates.
    d.center_on_bed = !is_3mf || (embedded.empty() && plate_data.list.empty());
    if (!embedded.empty()) {
        d.embedded_info             = *embedded_info;
        d.embedded_profile          = std::move(embedded);
        result.has_embedded_profile = true;
        // set_option() changes belong to the active profile: a project that
        // brings its own settings starts clean unless a profile was loaded explicitly.
        if (!d.profile)
            d.overrides.clear();
    }
    for (const ConfigSubstitution &sub : substitutions.substitutions)
        result.notices.push_back(make_message(Severity::Warning,
                                              "Setting could not be read and was replaced by a default: " +
                                                  (sub.opt_def ? sub.opt_def->opt_key : std::string("?")) + " = " + sub.old_value,
                                              sub.opt_def ? sub.opt_def->opt_key : std::string()));

    if (plate_data.list.empty()) {
        // STL, or a 3MF from another program: one plate with everything on it.
        Plate plate;
        plate.object_count = int(d.model.objects.size());
        d.plates.push_back(plate);
        d.plate_configs.emplace_back();
    } else {
        for (size_t i = 0; i < plate_data.list.size(); ++i) {
            const PlateData *pd = plate_data.list[i];
            Plate            plate;
            plate.index        = int(i);
            plate.name         = pd->plate_name;
            std::set<int> objects;
            for (const auto &[object_id, instance_id] : pd->objects_and_instances)
                objects.insert(object_id);
            plate.object_count = int(objects.size());
            d.plates.push_back(plate);
            d.plate_configs.push_back(pd->config);
        }
    }
    reduce_to_v1_scope(d.model, d.plate_configs, result.notices);
    d.place_stl_on_bed();
    d.refresh_plate_counts();
    result.ok = true;
    return result;
}

bool Engine::has_model() const { return m_impl->model_loaded; }

std::vector<Plate> Engine::plates() const { return m_impl->plates; }

std::vector<ObjectInfo> Engine::objects() const
{
    Impl                   &d = *m_impl;
    std::vector<ObjectInfo> out;
    if (!d.model_loaded)
        return out;
    const bool         profile = d.base_profile() != nullptr;
    DynamicPrintConfig config;
    if (profile) {
        config = d.full_config();
        d.model.update_print_volume_state(d.build_volume(config, d.plate_origin(config, d.selected)));
    }
    for (const ModelObject *object : d.model.objects) {
        // Copies of an object can sit on other plates: only this plate's count.
        const std::vector<size_t> here = d.instances_on_selected_plate(*object);
        if (here.empty())
            continue;
        ObjectInfo info;
        info.name      = object->name;
        info.instances = int(here.size());
        BoundingBoxf3 box;
        bool          fits = profile;
        for (size_t i : here) {
            box.merge(object->instance_bounding_box(i));
            if (object->instances[i]->print_volume_state != ModelInstancePVS_Inside)
                fits = false;
        }
        const Vec3d size = box.defined ? box.size() : Vec3d::Zero();
        info.size_x = size.x();
        info.size_y = size.y();
        info.size_z = size.z();
        for (const ModelVolume *volume : object->volumes) {
            if (volume->is_model_part())
                ++info.parts;
            else if (volume->is_negative_volume())
                ++info.negative_volumes;
            info.triangles += volume->mesh().facets_count();
        }
        info.fits = fits;
        out.push_back(info);
    }
    return out;
}

namespace {

// Applies `linear` (rotation and/or scale, in bed coordinates) to an
// instance, keeping its place on the bed.
void transform_instance(ModelInstance &instance, const Transform3d &linear)
{
    const Transform3d m      = instance.get_matrix();
    const Vec3d       offset = m.translation();
    Transform3d       local  = m;
    local.translation()      = Vec3d::Zero();
    Transform3d next         = Transform3d::Identity();
    next.translate(offset);
    next = next * linear * local;
    instance.set_transformation(Geometry::Transformation(next));
}

// Applies `linear` to copy `i` of `object`, then moves the copy so the middle
// of its box is at `middle` (XY) and its bottom on the bed. Only that copy
// moves: the object's copies on other plates keep their places and heights.
void transform_copy(ModelObject &object, size_t i, const Transform3d &linear, const Vec2d &middle)
{
    ModelInstance &instance = *object.instances[i];
    transform_instance(instance, linear);
    object.invalidate_bounding_box();
    const BoundingBoxf3 box = object.instance_bounding_box(i);
    instance.set_offset(instance.get_offset() + Vec3d(middle.x() - box.center().x(), middle.y() - box.center().y(), -box.min.z()));
    object.invalidate_bounding_box();
}

// The outward normal of the largest flat face of `mesh`'s convex hull: the
// face the object rests on best. Hull triangles whose normals agree within
// about 0.8 degrees count as one face. Zero when the mesh is empty or flat.
Vec3d largest_hull_face_normal(const TriangleMesh &mesh)
{
    if (mesh.its.indices.empty())
        return Vec3d::Zero();
    const TriangleMesh hull = mesh.convex_hull_3d();
    struct Face { Vec3d normal; double area; };
    std::vector<Face> faces;
    for (const auto &tri : hull.its.indices) {
        const Vec3d a = hull.its.vertices[tri(0)].cast<double>(), b = hull.its.vertices[tri(1)].cast<double>(),
                    c = hull.its.vertices[tri(2)].cast<double>();
        const Vec3d  cross = (b - a).cross(c - a);
        const double area  = 0.5 * cross.norm();
        if (area < 1e-9)
            continue;
        const Vec3d n = cross.normalized();
        auto        same = std::find_if(faces.begin(), faces.end(), [&n](const Face &f) { return f.normal.dot(n) > 0.9999; });
        if (same != faces.end())
            same->area += area;
        else
            faces.push_back({n, area});
    }
    if (faces.empty())
        return Vec3d::Zero();
    // Ties (a cube's six faces) go to the face that already points down most,
    // so a model that already lies flat is left alone.
    const auto best = std::max_element(faces.begin(), faces.end(), [](const Face &x, const Face &y) {
        if (std::abs(x.area - y.area) > 1e-6 * std::max(x.area, y.area))
            return x.area < y.area;
        return x.normal.z() > y.normal.z();
    });
    return best->normal;
}

} // namespace

bool Engine::center_on_bed()
{
    Impl &d = *m_impl;
    if (!d.model_loaded || !d.base_profile())
        return false;
    const DynamicPrintConfig config = d.full_config();
    BoundingBoxf             bed(config.option<ConfigOptionPoints>("printable_area")->values);
    const Vec2d              target = bed.center() + d.plate_origin(config, d.selected).head<2>();
    BoundingBoxf3            box;
    // Only this plate's copies move: an object can have copies on other plates.
    std::vector<std::pair<ModelObject *, std::vector<size_t>>> on_plate;
    for (ModelObject *object : d.model.objects) {
        std::vector<size_t> here = d.instances_on_selected_plate(*object);
        if (here.empty())
            continue;
        for (size_t i : here)
            box.merge(object->instance_bounding_box(i));
        on_plate.emplace_back(object, std::move(here));
    }
    if (on_plate.empty() || !box.defined)
        return false;
    const Vec2d shift = target - box.center().head<2>();
    for (auto &[object, here] : on_plate)
        for (size_t i : here)
            transform_copy(*object, i, Transform3d::Identity(), object->instance_bounding_box(i).center().head<2>() + shift);
    return true;
}

int Engine::lay_flat()
{
    Impl &d = *m_impl;
    if (!d.model_loaded)
        return 0;
    int turned = 0;
    for (ModelObject *object : d.model.objects) {
        const std::vector<size_t> here = d.instances_on_selected_plate(*object);
        if (here.empty())
            continue;
        const TriangleMesh mesh = object->raw_mesh();
        const Vec3d        face = largest_hull_face_normal(mesh);
        if (face == Vec3d::Zero())
            continue;
        for (size_t i : here) {
            const Vec3d down = (object->instances[i]->get_matrix().linear() * face).normalized();
            if (down.z() < -0.99999)
                continue; // already resting on that face
            // Turned in place: the copy's middle stays where it was.
            const Vec2d       middle = object->instance_bounding_box(i).center().head<2>();
            const Transform3d rotation(Eigen::Quaterniond::FromTwoVectors(down, -Vec3d::UnitZ()));
            transform_copy(*object, i, rotation, middle);
            ++turned;
        }
    }
    return turned;
}

// Finds copy number `copy` (among the selected plate's copies of that object,
// in the order write_preview() numbers them) of the `object`th object on the
// selected plate (as objects() lists them). False when there is none.
template <class State> // Engine::Impl, which is private
static bool find_plate_copy(const State &d, size_t object, size_t copy, ModelObject *&found, size_t &instance)
{
    size_t index = 0;
    for (ModelObject *o : d.model.objects) {
        const std::vector<size_t> here = d.instances_on_selected_plate(*o);
        if (here.empty())
            continue;
        if (index++ != object)
            continue;
        if (copy >= here.size())
            return false;
        found    = o;
        instance = here[copy];
        return true;
    }
    return false;
}

bool Engine::lay_on_face(size_t object, size_t copy, double nx, double ny, double nz)
{
    Impl &d = *m_impl;
    Vec3d normal(nx, ny, nz);
    if (!d.model_loaded || !normal.allFinite() || normal.norm() < 1e-9)
        return false;
    ModelObject *found = nullptr;
    size_t       i     = 0;
    if (!find_plate_copy(d, object, copy, found, i))
        return false;
    normal.normalize();
    // Turned in place: the copy's middle stays where it was.
    const Vec2d       middle = found->instance_bounding_box(i).center().head<2>();
    const Transform3d rotation(Eigen::Quaterniond::FromTwoVectors(normal, -Vec3d::UnitZ()));
    transform_copy(*found, i, rotation, middle);
    return true;
}

bool Engine::rotate_z(size_t object, size_t copy, double degrees)
{
    Impl &d = *m_impl;
    if (!d.model_loaded || !std::isfinite(degrees))
        return false;
    ModelObject *found = nullptr;
    size_t       i     = 0;
    if (!find_plate_copy(d, object, copy, found, i))
        return false;
    const Vec2d       middle = found->instance_bounding_box(i).center().head<2>();
    const Transform3d rotation(Eigen::AngleAxisd(degrees * M_PI / 180., Vec3d::UnitZ()));
    transform_copy(*found, i, rotation, middle);
    return true;
}

bool Engine::move_copy(size_t object, size_t copy, double dx, double dy)
{
    Impl &d = *m_impl;
    if (!d.model_loaded || !std::isfinite(dx) || !std::isfinite(dy))
        return false;
    ModelObject *found = nullptr;
    size_t       i     = 0;
    if (!find_plate_copy(d, object, copy, found, i))
        return false;
    const Vec2d middle = found->instance_bounding_box(i).center().head<2>() + Vec2d(dx, dy);
    transform_copy(*found, i, Transform3d::Identity(), middle);
    return true;
}

bool Engine::scale(double factor)
{
    Impl &d = *m_impl;
    if (!d.model_loaded || !std::isfinite(factor) || factor < MIN_SCALE || factor > MAX_SCALE)
        return false;
    // The plate scales as one group about its middle, like a desktop selection:
    // the gaps between objects scale too, so fit_scale() of the whole plate holds.
    std::vector<std::pair<ModelObject *, std::vector<size_t>>> on_plate;
    BoundingBoxf3                                              plate_box;
    for (ModelObject *object : d.model.objects) {
        std::vector<size_t> here = d.instances_on_selected_plate(*object);
        for (size_t i : here)
            plate_box.merge(object->instance_bounding_box(i));
        if (!here.empty())
            on_plate.emplace_back(object, std::move(here));
    }
    if (on_plate.empty())
        return false;
    const Vec2d plate_middle = plate_box.center().head<2>();
    Transform3d scaling      = Transform3d::Identity();
    scaling.scale(factor);
    for (auto &[object, here] : on_plate)
        for (size_t i : here) {
            const Vec2d middle = object->instance_bounding_box(i).center().head<2>();
            transform_copy(*object, i, scaling, plate_middle + factor * (middle - plate_middle));
        }
    return true;
}

double Engine::fit_scale() const
{
    const Impl &d = *m_impl;
    if (!d.model_loaded || !d.base_profile())
        return 0.;
    BoundingBoxf3 box;
    for (const ModelObject *object : d.model.objects)
        for (size_t i : d.instances_on_selected_plate(*object))
            box.merge(object->instance_bounding_box(i));
    if (!box.defined)
        return 0.;
    const DynamicPrintConfig config = d.full_config();
    const BoundingBoxf       bed(config.option<ConfigOptionPoints>("printable_area")->values);
    // Room for what is printed around the objects: skirt, brim, and a little more.
    double margin = 1.;
    if (config.opt_int("skirt_loops") > 0)
        margin += config.opt_float("skirt_distance") + config.opt_int("skirt_loops") * 1.;
    if (config.opt_enum<BrimType>("brim_type") != btNoBrim)
        margin += config.opt_float("brim_width");
    const Vec3d  size   = box.size();
    const double height = config.opt_float("printable_height");
    double       factor = std::numeric_limits<double>::max();
    if (size.x() > 0)
        factor = std::min(factor, (bed.size().x() - 2 * margin) / size.x());
    if (size.y() > 0)
        factor = std::min(factor, (bed.size().y() - 2 * margin) / size.y());
    if (size.z() > 0 && height > 0)
        factor = std::min(factor, height / size.z());
    if (!std::isfinite(factor) || factor <= 0 || factor == std::numeric_limits<double>::max())
        return 0.;
    return std::clamp(factor, MIN_SCALE, MAX_SCALE);
}

bool Engine::select_plate(int index)
{
    if (index < 0 || index >= int(m_impl->plates.size()))
        return false;
    m_impl->selected = index;
    return true;
}

int Engine::selected_plate() const { return m_impl->selected; }

namespace {

static_assert(__BYTE_ORDER__ == __ORDER_LITTLE_ENDIAN__, "write_preview() writes the host's byte order");

// Appends `value`'s bytes (little-endian on every target, see above).
template<typename T> void put(std::string &out, T value)
{
    static_assert(std::is_trivially_copyable_v<T>);
    char bytes[sizeof(T)];
    std::memcpy(bytes, &value, sizeof(T));
    out.append(bytes, sizeof(T));
}

} // namespace

bool Engine::write_preview(const std::string &path, std::string *error) const
{
    Impl &d = *m_impl;
    if (!d.model_loaded) {
        if (error)
            *error = "No model loaded";
        return false;
    }
    // The plate's own coordinates, which are the printer's: the G-code's.
    Vec3d                origin = Vec3d::Zero();
    std::vector<Vec2d>   bed;
    double               height = 0.;
    if (d.base_profile()) {
        const DynamicPrintConfig config = d.full_config();
        origin = d.plate_origin(config, d.selected);
        bed    = config.option<ConfigOptionPoints>("printable_area")->values;
        height = config.opt_float("printable_height");
        d.model.update_print_volume_state(d.build_volume(config, origin));
    }

    std::string head;
    head.append("PSPV", 4);
    put<uint32_t>(head, PREVIEW_VERSION);
    put<float>(head, float(height));
    put<uint32_t>(head, uint32_t(bed.size()));
    for (const Vec2d &p : bed) {
        put<float>(head, float(p.x()));
        put<float>(head, float(p.y()));
    }
    uint32_t mesh_count = 0;
    for (const ModelObject *object : d.model.objects) {
        const size_t copies = d.instances_on_selected_plate(*object).size();
        for (const ModelVolume *volume : object->volumes)
            if (volume->is_model_part() || volume->is_negative_volume())
                mesh_count += uint32_t(copies);
    }
    put<uint32_t>(head, mesh_count);

    // Written next to the target and renamed, so a failed write leaves no half file.
    const std::string tmp = path + ".part";
    try {
        boost::nowide::ofstream out(tmp, std::ios::out | std::ios::trunc | std::ios::binary);
        out.write(head.data(), std::streamsize(head.size()));
        uint32_t    index = 0; // of the object among the plate's, as objects() lists them
        std::string chunk;
        for (const ModelObject *object : d.model.objects) {
            const std::vector<size_t> here = d.instances_on_selected_plate(*object);
            if (here.empty())
                continue;
            size_t copy_number = 0;
            for (size_t i : here) {
                ++copy_number;
                const ModelInstance &instance = *object->instances[i];
                const bool           fits     = !bed.empty() && instance.print_volume_state == ModelInstancePVS_Inside;
                for (const ModelVolume *volume : object->volumes) {
                    if (!volume->is_model_part() && !volume->is_negative_volume())
                        continue;
                    const indexed_triangle_set &its = volume->mesh().its;
                    Transform3d matrix              = instance.get_matrix() * volume->get_matrix();
                    matrix.pretranslate(-origin);
                    // One mesh at a time: a large model is written without a second copy in memory.
                    chunk.clear();
                    chunk.reserve(16 + its.vertices.size() * 12 + its.indices.size() * 12);
                    put<uint8_t>(chunk, volume->is_negative_volume() ? 1 : 0);
                    put<uint8_t>(chunk, fits ? 1 : 0);
                    put<uint16_t>(chunk, uint16_t(std::min<size_t>(copy_number, 65535)));
                    put<uint32_t>(chunk, index);
                    put<uint32_t>(chunk, uint32_t(its.vertices.size()));
                    for (const stl_vertex &v : its.vertices) {
                        const Vec3d p = matrix * v.cast<double>();
                        put<float>(chunk, float(p.x()));
                        put<float>(chunk, float(p.y()));
                        put<float>(chunk, float(p.z()));
                    }
                    put<uint32_t>(chunk, uint32_t(its.indices.size()));
                    for (const stl_triangle_vertex_indices &t : its.indices)
                        for (int k = 0; k < 3; ++k)
                            put<uint32_t>(chunk, uint32_t(t(k)));
                    out.write(chunk.data(), std::streamsize(chunk.size()));
                }
            }
            ++index;
        }
        out.flush();
        out.close();
        if (out.fail())
            throw std::runtime_error("Could not write " + path);
        boost::filesystem::rename(tmp, path);
    } catch (const std::bad_alloc &) {
        boost::system::error_code ec;
        boost::filesystem::remove(tmp, ec);
        if (error)
            *error = OUT_OF_MEMORY_ERROR;
        return false;
    } catch (const std::exception &e) {
        boost::system::error_code ec;
        boost::filesystem::remove(tmp, ec);
        if (error)
            *error = e.what();
        return false;
    }
    return true;
}

ProfileResult Engine::load_profile(const std::string &path)
{
    ProfileResult result;
    if (!boost::filesystem::exists(path)) {
        result.error = "File not found: " + path;
        return result;
    }
    DynamicPrintConfig        config;
    ConfigSubstitutionContext substitutions(ForwardCompatibilitySubstitutionRule::EnableSilent);
    RawProfile                raw;
    try {
        if (ends_with(path, ".3mf")) {
            if (Slic3r::temporary_dir().empty()) {
                result.error = "No temporary folder: call set_temporary_dir() before loading a 3MF";
                return result;
            }
            ScratchGuard  scratch;
            PlateDataList plate_data;
            // The importer needs LoadModel to read a project; the model itself is discarded.
            Model discarded = Model::read_from_file(path, &config, &substitutions,
                                                    LoadStrategy::LoadModel | LoadStrategy::LoadConfig, &plate_data.list);
            discarded.set_backup_path("detach");
            raw = read_raw_3mf(path);
        } else if (ends_with(path, ".gcode")) {
            ConfigSubstitutions subs = config.load_from_gcode_file(path, ForwardCompatibilitySubstitutionRule::EnableSilent);
            substitutions.substitutions = std::move(subs);
            restore_nil_options(config);
            raw = read_raw_gcode(path);
        } else if (ends_with(path, ".ini")) {
            // Written by save_profile(): every key is one this engine knows.
            ConfigSubstitutions subs = config.load_from_ini(path, ForwardCompatibilitySubstitutionRule::EnableSilent);
            substitutions.substitutions = std::move(subs);
        } else {
            result.error = "A profile must come from an OrcaSlicer project (.3mf) or G-code (.gcode)";
            return result;
        }
    } catch (const std::bad_alloc &) {
        result.error = OUT_OF_MEMORY_ERROR;
        return result;
    } catch (const std::exception &e) {
        result.error = e.what();
        return result;
    }
    if (config.empty()) {
        result.error = "No OrcaSlicer settings found in " + path;
        return result;
    }
    for (const ConfigSubstitution &s : substitutions.substitutions)
        result.substituted_keys.push_back(s.opt_def ? s.opt_def->opt_key : std::string());
    result.unknown_keys = unknown_keys(raw);
    result.info         = describe_profile(config, raw.source);

    m_impl->profile      = std::move(config);
    m_impl->profile_info = result.info;
    m_impl->overrides.clear();
    m_impl->place_stl_on_bed();
    m_impl->refresh_plate_counts();

    // OrcaSlicer's checks of the settings alone (the model is checked by validate()).
    for (const auto &[key, problem] : m_impl->full_config().validate(true))
        result.problems.push_back(make_message(Severity::Error, problem, key));
    result.ok = true;
    return result;
}

namespace {

// Settings the advanced list leaves out: preset bookkeeping, scripts and
// G-code templates (multi-line, and run or pasted as they are), and what only
// matters with several extruders or filaments, which v1 does not print.
bool hidden_setting(const std::string &key)
{
    static const std::unordered_set<std::string> keys = {
        "inherits", "compatible_printers", "compatible_printers_condition", "compatible_prints",
        "compatible_prints_condition", "print_extruder_id", "print_extruder_variant", "filament_extruder_variant",
        "filename_format", "post_process", "slicing_pipeline_plugin", "print_plugin_config_overrides",
        "filament_plugin_config_overrides", "notes", "filament_notes", "default_filament_colour", "imex_parallel_mode",
        "filament_ramming_parameters", "volumetric_speed_coefficients", "adaptive_pressure_advance_model",
        "small_area_infill_flow_compensation_model", "ooze_prevention", "standby_temperature_delta", "preheat_time",
        "timelapse_type", "filament_soluble", "filament_is_support", "toolchange_cyclic_order"};
    static const char *const parts[] = {"gcode", "wipe_tower", "prime_tower", "prime_volume", "flush", "tower_interface",
                                        "wiping_volumes", "toolchange", "single_extruder_multi_material", "ramming",
                                        "purge"};
    if (keys.count(key))
        return true;
    for (const char *part : parts)
        if (key.find(part) != std::string::npos)
            return true;
    return false;
}

} // namespace

std::vector<SettingDef> Engine::setting_defs()
{
    std::vector<SettingDef> out;
    auto add = [&out](const std::vector<std::string> &keys, const char *part) {
        for (const std::string &key : keys) {
            const ConfigOptionDef *def = print_config_def.get(key);
            if (def == nullptr || def->mode >= comDevelop || def->readonly || def->label.empty() || hidden_setting(key))
                continue;
            SettingDef s;
            switch (def->type) {
            case coBool: case coBools: s.type = "bool"; break;
            case coInt: case coInts: s.type = "int"; break;
            case coFloat: case coFloats: s.type = "float"; break;
            case coPercent: case coPercents: s.type = "percent"; break;
            case coFloatOrPercent: case coFloatsOrPercents: s.type = "float_or_percent"; break;
            case coString: case coStrings: s.type = "string"; break;
            case coEnum: s.type = "enum"; break;
            default: continue; // points, lists of enums and the like: not editable here
            }
            s.key      = key;
            s.label    = def->full_label.empty() ? def->label : def->full_label;
            s.category = !def->category.empty() ? def->category : std::string(part) == "filament" ? "Filament" : "Others";
            s.tooltip  = def->tooltip;
            s.unit     = def->sidetext;
            s.part     = part;
            s.mode     = def->mode == comSimple ? "simple" : def->mode == comAdvanced ? "advanced" : "expert";
            if (s.type == "enum") {
                s.enum_values = def->enum_values;
                s.enum_labels = def->enum_labels;
                s.enum_labels.resize(s.enum_values.size());
                for (size_t i = 0; i < s.enum_values.size(); ++i)
                    if (s.enum_labels[i].empty())
                        s.enum_labels[i] = s.enum_values[i];
            }
            if (def->min > -FLT_MAX)
                s.min = def->min;
            if (def->max < FLT_MAX)
                s.max = def->max;
            out.push_back(std::move(s));
        }
    };
    add(Preset::print_options(), "process");
    add(Preset::filament_options(), "filament");
    return out;
}

bool Engine::save_profile(const std::string &path, std::string *error) const
{
    const DynamicPrintConfig *base = m_impl->base_profile();
    if (base == nullptr) {
        if (error)
            *error = "No profile loaded";
        return false;
    }
    // Write next to the target and rename, so a failed write leaves no half file.
    const std::string tmp = path + ".part";
    try {
        // The format of ConfigBase::save(), which does not report write errors
        // (a full disk would leave a short file that loads with defaults).
        boost::nowide::ofstream out(tmp, std::ios::out | std::ios::trunc | std::ios::binary);
        out << "# " << Slic3r::header_slic3r_generated() << "\n";
        for (const std::string &key : base->keys())
            out << key << " = " << base->opt_serialize(key) << "\n";
        out.flush();
        out.close();
        if (out.fail())
            throw std::runtime_error("Could not write " + path);
        boost::filesystem::rename(tmp, path);
    } catch (const std::exception &e) {
        boost::system::error_code ec;
        boost::filesystem::remove(tmp, ec);
        if (error)
            *error = e.what();
        return false;
    }
    return true;
}

ProfileInfo Engine::profile_info() const
{
    if (m_impl->profile)
        return m_impl->profile_info;
    if (m_impl->embedded_profile)
        return m_impl->embedded_info;
    return {};
}

bool Engine::has_profile() const { return m_impl->base_profile() != nullptr; }

std::string Engine::get_option(const std::string &key) const
{
    if (const ConfigOption *opt = m_impl->overrides.option(key))
        return opt->serialize();
    if (m_impl->selected < int(m_impl->plate_configs.size()))
        if (const ConfigOption *opt = m_impl->plate_configs[m_impl->selected].option(key))
            return opt->serialize();
    if (const DynamicPrintConfig *base = m_impl->base_profile())
        if (const ConfigOption *opt = base->option(key))
            return opt->serialize();
    const DynamicPrintConfig defaults = DynamicPrintConfig::full_print_config();
    if (const ConfigOption *opt = defaults.option(key))
        return opt->serialize();
    return {};
}

bool Engine::set_option(const std::string &key, const std::string &value, std::string *error)
{
    const ConfigOptionDef *def = print_config_def.get(key);
    if (def == nullptr) {
        if (error)
            *error = "Unknown setting: " + key;
        return false;
    }
    if (is_blocked_setting(key)) {
        if (error)
            *error = "This setting can run programs and is not allowed: " + key;
        return false;
    }
    try {
        ConfigSubstitutionContext ctx(ForwardCompatibilitySubstitutionRule::Disable);
        if (!m_impl->overrides.set_deserialize_nothrow(key, value, ctx)) {
            if (error)
                *error = "Invalid value for " + key + ": " + value;
            return false;
        }
        // One value for a per-filament list counts for every filament.
        if (auto *changed = dynamic_cast<ConfigOptionVectorBase *>(m_impl->overrides.option(key)); changed && changed->size() == 1)
            if (const DynamicPrintConfig *base = m_impl->base_profile())
                if (const auto *own = dynamic_cast<const ConfigOptionVectorBase *>(base->option(key)); own && own->size() > 1)
                    changed->resize(own->size());
        // A new bed size moves an STL to the new centre and can change plate contents.
        m_impl->place_stl_on_bed();
        m_impl->refresh_plate_counts();
    } catch (const std::exception &e) {
        if (error)
            *error = e.what();
        return false;
    }
    return true;
}

std::string Engine::get_profile_option(const std::string &key) const
{
    if (const DynamicPrintConfig *base = m_impl->base_profile())
        if (const ConfigOption *opt = base->option(key))
            return opt->serialize();
    const DynamicPrintConfig defaults = DynamicPrintConfig::full_print_config();
    if (const ConfigOption *opt = defaults.option(key))
        return opt->serialize();
    return {};
}

void Engine::clear_options()
{
    m_impl->overrides.clear();
    // The bed size may have been one of the changes.
    m_impl->place_stl_on_bed();
    m_impl->refresh_plate_counts();
}

// Applies the model and config of the selected plate to `print`, like CLI::run().
// Returns an error message, or nothing when the plate can be sliced.
std::optional<std::string> Engine::Impl::prepare_print(Print &print, Model &model, std::vector<Message> &messages)
{
    Impl &d = *this;
    if (!d.model_loaded)
        return std::string("No model loaded");
    if (!d.base_profile())
        return std::string("No profile loaded");

    DynamicPrintConfig config = d.full_config();
    for (const auto &[key, problem] : config.validate(true))
        messages.push_back(make_message(Severity::Error, problem, key));
    if (!messages.empty())
        return messages.front().text;

    const Vec3d origin = d.plate_origin(config, d.selected);
    const BuildVolume volume = d.build_volume(config, origin);
    model.curr_plate_index = d.selected;

    // As in the desktop app, an instance belongs to the plate whose bed it sits on
    // (PartPlateList rebuilds membership from positions, not from the 3MF lists).
    model.update_print_volume_state(volume);

    int inside = 0;
    for (size_t o = 0; o < model.objects.size(); ++o) {
        const ModelObject *object = model.objects[o];
        // A copy of this plate that the model tools pushed off the bed must not
        // be left out without a word. `model` may be a copy of d.model: by index.
        const std::vector<size_t> mine = d.instances_on_selected_plate(o, object->instances.size());
        for (size_t i = 0; i < object->instances.size(); ++i) {
            const ModelInstance *instance = object->instances[i];
            if (!instance->printable)
                continue;
            const bool here = std::find(mine.begin(), mine.end(), i) != mine.end();
            if (instance->print_volume_state == ModelInstancePVS_Partly_Outside ||
                (here && d.copy_plates.size() == model.objects.size() && instance->print_volume_state != ModelInstancePVS_Inside)) {
                messages.push_back(make_message(Severity::Error, "\"" + object->name + "\" is partly outside the printable area"));
                return messages.back().text;
            }
            if (instance->print_volume_state == ModelInstancePVS_Inside)
                ++inside;
        }
    }
    if (inside == 0) {
        messages.push_back(make_message(Severity::Error, "No object on this plate fits inside the printable area"));
        return messages.back().text;
    }

    print.set_plate_index(d.selected);
    print.set_plate_origin(origin);
    if (d.selected < int(d.plates.size()))
        print.set_plate_name(d.plates[d.selected].name);
    print.apply(model, config);
    print.is_BBL_printer() = boost::algorithm::starts_with(config.opt_string("printer_model"), "Bambu Lab");
    print.set_check_multi_filaments_compatibility(true);

    std::vector<StringObjectException> warnings;
    StringObjectException err = print.validate(&warnings);
    for (const StringObjectException &w : warnings)
        messages.push_back(make_message(Severity::Warning, w.string, w.opt_key));
    if (!err.string.empty()) {
        messages.push_back(make_message(Severity::Error, err.string, err.opt_key));
        return err.string;
    }
    return std::nullopt;
}

std::vector<Message> Engine::validate()
{
    std::vector<Message> messages;
    Print                print;
    Model                model = m_impl->model;
    if (auto error = m_impl->prepare_print(print, model, messages); error && messages.empty())
        messages.push_back(make_message(Severity::Error, *error));
    return messages;
}

SliceResult Engine::slice_to_file(const std::string &gcode_path, ProgressFn progress)
{
    SliceResult result;
    Impl       &d = *m_impl;
    d.cancel_requested = false;

    // No file at gcode_path unless this slice succeeds, so a stale or partial
    // file is never mistaken for the result.
    struct RemoveOnFailure
    {
        const std::string &path;
        const SliceResult &result;
        ~RemoveOnFailure()
        {
            if (!result.ok) {
                boost::system::error_code ec;
                boost::filesystem::remove(path, ec);
            }
        }
    } remove_on_failure{gcode_path, result};

    Print print;
    Model model = d.model;
    if (auto error = d.prepare_print(print, model, result.warnings)) {
        result.error = *error;
        return result;
    }
    if (print.empty()) {
        result.error = "Nothing to slice on this plate";
        return result;
    }

    // OrcaSlicer's percentages restart for the G-code export, and 100 can arrive
    // before the file is written. Report them as one rising sequence that ends
    // with 100 only when the file is complete.
    int reported = -1;
    auto report  = [&progress, &reported](int percent, const std::string &stage) {
        percent = std::min(percent, 99);
        if (progress && percent > reported) {
            reported = percent;
            progress(percent, stage);
        }
    };
    print.set_status_callback([&report](const PrintBase::SlicingStatus &status) {
        if (status.percent >= 0)
            report(status.percent, status.text);
    });

    {
        std::lock_guard<std::mutex> lock(d.print_mutex);
        d.print = &print;
        if (d.cancel_requested)
            print.cancel();
    }
    struct ClearPrint
    {
        Impl &d;
        ~ClearPrint()
        {
            std::lock_guard<std::mutex> lock(d.print_mutex);
            d.print = nullptr;
        }
    } clear_print{d};

    try {
        print.process();
        GCodeProcessorResult gcode_result;
        print.export_gcode(gcode_path, &gcode_result, nullptr);
        if (print.canceled()) {
            result.canceled = true;
            result.error    = "Canceled";
            return result;
        }
        // Desktop refuses G-code whose paths leave the bed (GCodeViewer's
        // "toolpath outside"), which catches a skirt, brim or support that does
        // not fit although the objects do. The processor's moves keep the
        // plate's place in the project (the G-code file itself does not).
        const DynamicPrintConfig config = d.full_config();
        if (!d.build_volume(config, d.plate_origin(config, d.selected)).all_paths_inside(gcode_result, BoundingBoxf3())) {
            result.error = "The print goes outside the printable area (check the skirt, brim and supports)";
            result.warnings.push_back(make_message(Severity::Error, result.error));
            return result;
        }
        const PrintStatistics &stats = print.print_statistics();
        result.filament_mm = stats.total_used_filament;
        result.filament_g  = stats.total_weight;
        result.print_time_s =
            gcode_result.print_statistics.modes[static_cast<size_t>(PrintEstimatedStatistics::ETimeMode::Normal)].time;
        // Orca's total adds the printer's hourly cost (time_cost); the result
        // shows the filament's own cost, so that part is taken off again.
        result.cost = std::max(0., stats.total_cost - config.opt_float("time_cost") * result.print_time_s / 3600.);
        result.layer_count = count_layers(print);
        if (const auto *types = config.option<ConfigOptionStrings>("filament_type"); types && !types->values.empty())
            result.filament_type = types->values.front();
        result.layer_height = config.opt_float("layer_height");
        if (progress)
            progress(100, "Done");
        result.ok = true; // only once nothing after it can throw
    } catch (const CanceledException &) {
        result.canceled = true;
        result.error    = "Canceled";
    } catch (const std::bad_alloc &) {
        result.error = OUT_OF_MEMORY_ERROR;
    } catch (const std::exception &e) {
        result.error = e.what();
    }
    return result;
}

void Engine::cancel()
{
    std::lock_guard<std::mutex> lock(m_impl->print_mutex);
    m_impl->cancel_requested = true;
    if (m_impl->print)
        m_impl->print->cancel();
}

} // namespace pocketslicer
