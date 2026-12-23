#include "pocketslicer/engine.h"

#include "calibration.h"
#include "step_input.h"
#include "obj_input.h"

#include "libslic3r/BuildVolume.hpp"
#include "libslic3r/Config.hpp"
#include "libslic3r/Format/bbs_3mf.hpp"
#include "libslic3r/GCode/GCodeProcessor.hpp"
#include "libslic3r/Arrange.hpp"
#include "libslic3r/Layer.hpp"
#include "libslic3r/ModelArrange.hpp"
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
#include <cstdio>
#include <cstring>
#include <exception>
#include <filesystem>
#include <istream>
#include <map>
#include <mutex>
#include <optional>
#include <set>
#include <stdexcept>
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
std::mutex  g_calibration_dir_mutex;
std::string g_calibration_dir;
}

void set_calibration_dir(const std::string &path)
{
    std::lock_guard<std::mutex> lock(g_calibration_dir_mutex);
    g_calibration_dir = path;
}

std::string calibration_dir()
{
    std::lock_guard<std::mutex> lock(g_calibration_dir_mutex);
    return g_calibration_dir;
}

std::string calibration_id(CalibrationKind kind) { return detail::test_id(kind); }

bool calibration_kind(const std::string &id, CalibrationKind &kind)
{
    const std::optional<CalibrationKind> found = detail::test_kind(id);
    if (found)
        kind = *found;
    return found.has_value();
}

std::string calibration_file_text(const Calibration &calibration) { return detail::write_calibration(calibration); }

namespace {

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

// A copy of an OBJ model without its material lines (obj_input.h), in a folder of its own under
// the temporary folder. The copy keeps the model's file name, which names the object.
// The folder that holds the copies of every load stays: another process that uses the same
// temporary folder may be making its own copy in it at this moment.
class ObjScratchCopy
{
public:
    explicit ObjScratchCopy(const std::string &source)
    {
        static std::atomic<unsigned> counter{0};
        const boost::filesystem::path root = boost::filesystem::path(Slic3r::temporary_dir()) / "pocketslicer_obj";
        m_dir = root / (std::to_string(Slic3r::get_current_pid()) + "_" + std::to_string(counter++));
        try {
            boost::system::error_code ec;
            boost::filesystem::remove_all(m_dir, ec);
            boost::filesystem::create_directories(m_dir);
            m_path = (m_dir / boost::filesystem::path(source).filename()).string();
            boost::nowide::ifstream in(source, std::ios::binary);
            if (!in)
                throw std::runtime_error("Could not open the OBJ file");
            boost::nowide::ofstream out(m_path, std::ios::binary | std::ios::trunc);
            if (!out || !detail::copy_obj_without_materials(in, out).ok)
                throw std::runtime_error("Could not prepare the OBJ file: the temporary folder cannot be written");
        } catch (...) {
            remove();
            throw;
        }
    }
    ~ObjScratchCopy() { remove(); }
    ObjScratchCopy(const ObjScratchCopy &)            = delete;
    ObjScratchCopy &operator=(const ObjScratchCopy &) = delete;

    const std::string &path() const { return m_path; }

private:
    void remove()
    {
        boost::system::error_code ec;
        boost::filesystem::remove_all(m_dir, ec);
    }

    boost::filesystem::path m_dir;
    std::string             m_path;
};

}

namespace {

constexpr double LOGICAL_PART_PLATE_GAP = 1. / 5.;

int plate_columns(int plate_count)
{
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

constexpr size_t  MAX_SETTINGS_BYTES = size_t(16) << 20;
constexpr size_t  MAX_GCODE_LINE     = size_t(1) << 20;
constexpr int     SOURCE_LINES       = 50;
constexpr size_t  MAX_SOURCE_TEXT    = 64;
const char *const SETTINGS_ENTRY     = "Metadata/project_settings.config";
const char *const SETTINGS_TOO_LARGE = "The settings in this 3MF are too large to read";
const char *const STEP_NOT_ONE       = "This is not a STEP file: it does not start with ISO-10303-21";
const char *const OBJ_MANY_CORNERS   = "This OBJ has faces with more than four corners, which cannot be read. "
                                       "Export it with triangulated faces and try again.";
const char *const XML_SPACE          = " \t\r\n";
const char *const LINE_SPACE         = " \t\r\n\v\f";

struct RawProfile
{
    std::vector<std::pair<std::string, std::string>> entries;
    std::string                                       source;
};

bool is_json_metadata_key(const std::string &key)
{
    static const std::unordered_set<std::string> keys = {
        BBL_JSON_KEY_VERSION, BBL_JSON_KEY_IS_CUSTOM, BBL_JSON_KEY_NAME, BBL_JSON_KEY_URL, BBL_JSON_KEY_TYPE,
        BBL_JSON_KEY_SETTING_ID, BBL_JSON_KEY_FILAMENT_ID, BBL_JSON_KEY_FROM, BBL_JSON_KEY_DESCRIPTION,
        BBL_JSON_KEY_INSTANTIATION, BBL_JSON_KEY_INCLUDES, BBL_JSON_KEY_BASE_ID, BBL_JSON_KEY_USER_ID,
        ORCA_JSON_KEY_RENAMED_FROM};
    return keys.count(key) > 0;
}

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

std::optional<std::string> read_zip_entry(mz_zip_archive &zip, const char *name, size_t limit)
{
    const int index = mz_zip_reader_locate_file(&zip, name, nullptr, 0);
    if (index < 0)
        return std::nullopt;
    mz_zip_archive_file_stat stat;
    if (!mz_zip_reader_file_stat(&zip, mz_uint(index), &stat) || stat.m_uncomp_size > limit)
        return std::nullopt;
    size_t size = 0;
    void  *data = mz_zip_reader_extract_to_heap(&zip, mz_uint(index), &size, 0);
    if (data == nullptr)
        return std::nullopt;
    std::string text(static_cast<const char *>(data), size);
    mz_free(data);
    return text;
}

bool settings_entry_too_large(const std::string &path)
{
    mz_zip_archive zip;
    mz_zip_zero_struct(&zip);
    if (!open_zip_reader(&zip, path))
        return false;
    bool                     too_large = false;
    mz_zip_archive_file_stat stat;
    for (mz_uint i = 0, n = mz_zip_reader_get_num_files(&zip); i < n && !too_large; ++i) {
        if (!mz_zip_reader_file_stat(&zip, i, &stat))
            continue;
        std::string name(stat.m_filename);
        std::replace(name.begin(), name.end(), '\\', '/');
        too_large = boost::algorithm::iequals(name, SETTINGS_ENTRY) && stat.m_uncomp_size > MAX_SETTINGS_BYTES;
    }
    close_zip_reader(&zip);
    return too_large;
}

std::string metadata_value(const std::string &head, const std::string &name)
{
    const std::string open = "<metadata", close = "</metadata>", attribute = "name=\"" + name + "\"";
    for (size_t at = head.find(open); at != std::string::npos; at = head.find(open, at + 1)) {
        size_t i = at + open.size();
        const size_t after_space = head.find_first_not_of(XML_SPACE, i);
        if (after_space == i || after_space == std::string::npos || head.compare(after_space, attribute.size(), attribute) != 0)
            continue;
        i = head.find_first_not_of(XML_SPACE, after_space + attribute.size());
        if (i == std::string::npos || head[i] != '>')
            continue;
        const size_t end = head.find('<', i + 1);
        if (end == std::string::npos || head.compare(end, close.size(), close) != 0)
            continue;
        return head.substr(i + 1, std::min(end - i - 1, MAX_SOURCE_TEXT));
    }
    return {};
}

std::string generated_by(const std::string &line)
{
    const std::string words = "generated by";
    if (line.empty() || line.front() != ';')
        return {};
    size_t i = line.find_first_not_of(LINE_SPACE, 1);
    if (i == std::string::npos || line.compare(i, words.size(), words) != 0)
        return {};
    i += words.size();
    const size_t name = line.find_first_not_of(LINE_SPACE, i);
    if (name == i || name == std::string::npos)
        return {};
    const size_t name_end = line.find_first_of(LINE_SPACE, name);
    if (name_end == std::string::npos)
        return {};
    const size_t version = line.find_first_not_of(LINE_SPACE, name_end);
    if (version == std::string::npos)
        return {};
    const size_t version_end = std::min(line.find_first_of(LINE_SPACE, version), line.size());
    if (name_end - name > MAX_SOURCE_TEXT || version_end - version > MAX_SOURCE_TEXT)
        return {};
    return line.substr(name, name_end - name) + " " + line.substr(version, version_end - version);
}

bool read_capped_line(std::istream &in, std::string &line, bool &cut)
{
    line.clear();
    cut = false;
    std::streambuf *buffer = in.rdbuf();
    bool            any    = false;
    for (;;) {
        const int c = buffer->sbumpc();
        if (c == std::char_traits<char>::eof())
            return any;
        any = true;
        if (c == '\n')
            return true;
        if (line.size() < MAX_GCODE_LINE)
            line.push_back(char(c));
        else
            cut = true;
    }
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

    if (auto text = read_zip_entry(zip, SETTINGS_ENTRY, MAX_SETTINGS_BYTES)) {
        const nlohmann::json j = nlohmann::json::parse(*text, nullptr, false);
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
    if (auto head_text = read_zip_prefix(zip, "3D/3dmodel.model", 64 * 1024)) {
        const std::string orca = metadata_value(*head_text, "OrcaSlicer");
        if (!orca.empty())
            raw.source = "OrcaSlicer " + boost::algorithm::trim_copy(orca);
        else
            raw.source = boost::algorithm::trim_copy(metadata_value(*head_text, "Application"));
    }
    return raw;
}

RawProfile read_raw_3mf(const std::string &path)
{
    try {
        return read_raw_3mf_unguarded(path);
    } catch (const std::exception &) {
        return {};
    }
}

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
    bool                    in_block = false, cut = false;
    for (int n = 0; read_capped_line(in, line, cut); n = std::min(n + 1, SOURCE_LINES)) {
        if (cut)
            continue;
        if (!line.empty() && line.back() == '\r')
            line.pop_back();
        if (raw.source.empty() && n < SOURCE_LINES)
            raw.source = generated_by(line);
        if (line.rfind("; CONFIG_BLOCK_START", 0) == 0) {
            in_block = true;
            continue;
        }
        if (line.rfind("; CONFIG_BLOCK_END", 0) == 0)
            break;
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

std::vector<std::string> unknown_keys(const RawProfile &raw)
{
    std::vector<std::string>        unknown;
    std::unordered_set<std::string> seen;
    for (const auto &[file_key, file_value] : raw.entries) {
        std::string key = file_key, value = file_value;
        PrintConfigDef::handle_legacy(key, value);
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

bool chooses_a_filament(const std::string &key)
{
    return key == "extruder" || boost::algorithm::ends_with(key, "_filament") || boost::algorithm::ends_with(key, "_filament_id");
}

// Where in an object a setting is carried. OrcaSlicer applies object settings (layer height, supports,
// brim, ...) only from the object itself, region settings (walls, infill, speeds, ...) from the object,
// its parts, its modifiers and its height ranges, and from a height range also its layer height.
enum class SettingsOf { Object, Volume, HeightRange };

// OrcaSlicer's own list of object or of region settings, without those that choose a filament. Printer
// settings such as post_process are in neither list.
const std::unordered_set<std::string> &setting_keys(bool of_regions)
{
    auto without_filaments = [](const t_config_option_keys &list) {
        std::unordered_set<std::string> out;
        for (const std::string &key : list)
            if (!chooses_a_filament(key))
                out.insert(key);
        return out;
    };
    static const std::unordered_set<std::string> object_keys = without_filaments(PrintObjectConfig::defaults().keys());
    static const std::unordered_set<std::string> region_keys = without_filaments(PrintRegionConfig::defaults().keys());
    return of_regions ? region_keys : object_keys;
}

bool is_kept_setting(const std::string &key, SettingsOf where)
{
    if (setting_keys(true).count(key))
        return true;
    switch (where) {
    case SettingsOf::Object: return setting_keys(false).count(key) > 0;
    case SettingsOf::HeightRange: return key == "layer_height";
    case SettingsOf::Volume: break;
    }
    return false;
}

// What OrcaSlicer would apply of the settings carried there. The rest would only be listed, not used.
DynamicPrintConfig kept_settings(const DynamicPrintConfig &own, SettingsOf where)
{
    DynamicPrintConfig out;
    for (const std::string &key : own.keys()) {
        if (!is_kept_setting(key, where))
            continue;
        const ConfigOption *option = own.option(key);
        if (option == nullptr)
            continue;
        // OrcaSlicer takes the first value of a list without looking whether there is one.
        if (const auto *list = dynamic_cast<const ConfigOptionVectorBase *>(option); list != nullptr && list->empty())
            continue;
        out.set_key_value(key, option->clone());
    }
    return out;
}

// A height range OrcaSlicer can slice: a real span above the bed with a layer height of its own. It reads
// the layer height of every range without looking whether there is one, and steps by it without a lower limit.
bool usable_height_range(const t_layer_height_range &range, const DynamicPrintConfig &settings)
{
    if (!std::isfinite(range.first) || !std::isfinite(range.second) || range.first < 0. || range.second <= range.first)
        return false;
    const ConfigOption *height = settings.option("layer_height");
    return height != nullptr && height->type() == coFloat && std::isfinite(height->getFloat()) && height->getFloat() > 0.;
}

struct OutOfScope
{
    int                      modifiers = 0, empty_modifiers = 0, seam_markers = 0, support_volumes = 0, painted_supports = 0,
                             other_paint = 0, repaired = 0, bad_ranges = 0;
    bool                     layer_changes = false, variable_layer_height = false, multi_colour = false;
    std::vector<std::string> with_settings;
};

// Takes out of a loaded model what PocketSlicer does not slice. With keep_object_settings an object's,
// a part's, a modifier's and a height range's own settings stay, as far as OrcaSlicer applies them there (kept_settings);
// without, everything is sliced with the one profile.
OutOfScope reduce_to_scope(Model &model, bool keep_object_settings)
{
    OutOfScope out;
    for (ModelObject *object : model.objects) {
        bool settings = has_settings_besides_extruder(object->config);
        out.multi_colour |= uses_another_filament(object->config);
        if (keep_object_settings)
            object->config.assign_config(kept_settings(object->config.get(), SettingsOf::Object));
        else
            object->config.reset();
        if (!object->layer_height_profile.empty()) {
            out.variable_layer_height = true;
            object->layer_height_profile.clear();
        }
        if (!object->layer_config_ranges.empty()) {
            if (keep_object_settings) {
                t_layer_config_ranges kept;
                for (const auto &[range, config] : object->layer_config_ranges) {
                    out.multi_colour |= uses_another_filament(config);
                    DynamicPrintConfig own = kept_settings(config.get(), SettingsOf::HeightRange);
                    if (usable_height_range(range, own))
                        kept[range].assign_config(std::move(own));
                    else
                        ++out.bad_ranges;
                }
                object->layer_config_ranges = std::move(kept);
            } else {
                out.layer_changes = true;
                object->layer_config_ranges.clear();
            }
        }
        for (size_t i = object->volumes.size(); i-- > 0;) {
            ModelVolume *volume = object->volumes[i];
            const bool   modifier = volume->is_modifier();
            if (volume->is_precise_seam() || volume->is_support_modifier() || (modifier && !keep_object_settings)) {
                if (volume->is_support_modifier())
                    ++out.support_volumes;
                else if (keep_object_settings)
                    ++out.seam_markers;
                else
                    ++out.modifiers;
                object->delete_volume(i);
                continue;
            }
            if (modifier) {
                out.multi_colour |= uses_another_filament(volume->config);
                DynamicPrintConfig own = kept_settings(volume->config.get(), SettingsOf::Volume);
                if (own.empty()) {
                    // Nothing is left of a modifier that only chose a filament or carried settings of the whole object.
                    ++out.empty_modifiers;
                    object->delete_volume(i);
                    continue;
                }
                volume->config.assign_config(std::move(own));
            } else {
                settings |= has_settings_besides_extruder(volume->config);
                out.multi_colour |= uses_another_filament(volume->config) || volume->is_mm_painted();
                if (keep_object_settings)
                    volume->config.assign_config(kept_settings(volume->config.get(), SettingsOf::Volume));
                else
                    volume->config.reset();
            }
            if (volume->is_fdm_support_painted()) {
                ++out.painted_supports;
                volume->supported_facets.reset();
            }
            if (volume->is_mm_painted())
                volume->mmu_segmentation_facets.reset();
            if (volume->is_seam_painted() || volume->is_fuzzy_skin_painted() || volume->is_texture_displacement_painted()) {
                ++out.other_paint;
                volume->seam_facets.reset();
                volume->fuzzy_skin_facets.reset();
                for (int slot = 0; slot < int(TEXTURE_DISPLACEMENT_MAX_LAYERS); ++slot)
                    volume->texture_displacement_facet(slot).reset();
            }
        }
        if (settings)
            out.with_settings.push_back(object->name);
        if (object->get_repaired_errors_count() > 0)
            ++out.repaired;
    }
    return out;
}

// Plate settings are not used. Returns how many plates had any besides the filament mapping.
int clear_plate_settings(std::vector<DynamicPrintConfig> &plate_configs)
{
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
    return plates_with_settings;
}

std::string millimetres(double value)
{
    char text[32];
    std::snprintf(text, sizeof(text), "%.6g", value);
    return text;
}

std::string range_name(const t_layer_height_range &range) { return millimetres(range.first) + " to " + millimetres(range.second) + " mm"; }

const char *const SCOPE_OBJECT   = "object";
const char *const SCOPE_PART     = "part";
const char *const SCOPE_MODIFIER = "modifier";
const char *const SCOPE_RANGE    = "height range";

// Every setting the objects of a model reduced with keep_object_settings carry, in the order of the file.
std::vector<ObjectSetting> list_object_settings(const Model &model)
{
    std::vector<ObjectSetting> out;
    for (size_t index = 0; index < model.objects.size(); ++index) {
        const ModelObject &object = *model.objects[index];
        auto add = [&out, &object, index](const char *scope, const std::string &name, const DynamicPrintConfig &config) {
            for (const std::string &key : config.keys())
                out.push_back({object.name, scope, name, key, config.opt_serialize(key), int(index)});
        };
        add(SCOPE_OBJECT, std::string(), object.config.get());
        for (const ModelVolume *volume : object.volumes)
            add(volume->is_modifier() ? SCOPE_MODIFIER : SCOPE_PART, volume->name, volume->config.get());
        for (const auto &[range, config] : object.layer_config_ranges)
            add(SCOPE_RANGE, range_name(range), config.get());
    }
    return out;
}

// For each object, the matrix that makes a copy's place in `project` out of its place in `reduced`, the
// same model with more of its volumes taken out; nothing where the two places are the same. Every copy
// of an object differs by the same matrix: the place in the object of the one part that was left.
std::vector<std::optional<Transform3d>> unfold_of(const Model &reduced, const Model &project)
{
    std::vector<std::optional<Transform3d>> out(reduced.objects.size());
    for (size_t o = 0; o < reduced.objects.size() && o < project.objects.size(); ++o) {
        const ModelObject &a = *reduced.objects[o];
        const ModelObject &b = *project.objects[o];
        if (a.instances.empty() || b.instances.empty())
            continue;
        const Transform3d &in_reduced = a.instances.front()->get_transformation().get_matrix();
        const Transform3d &in_project = b.instances.front()->get_transformation().get_matrix();
        if (!in_reduced.isApprox(in_project))
            out[o] = in_reduced.inverse() * in_project;
    }
    return out;
}

void add_scope_notices(const OutOfScope &gone, int plates_with_settings, bool object_settings_kept, std::vector<Message> &notices)
{
    const std::string one_profile = ": PocketSlicer slices everything with one profile";
    auto warn = [&notices](const std::string &text) { notices.push_back(make_message(Severity::Warning, text)); };
    if (gone.modifiers > 0)
        warn(count_of(gone.modifiers, "modifier", "modifiers") + " ignored" + one_profile);
    if (gone.empty_modifiers > 0)
        warn(count_of(gone.empty_modifiers, "modifier", "modifiers") + " ignored: " + (gone.empty_modifiers == 1 ? "it has" : "they have") +
             " no setting that a modifier can change");
    if (gone.seam_markers > 0)
        warn(count_of(gone.seam_markers, "seam marker", "seam markers") + " ignored: seams follow the profile's settings");
    if (gone.support_volumes > 0)
        warn(count_of(gone.support_volumes, "support enforcer or blocker", "support enforcers and blockers") +
             " ignored: supports follow the profile's settings");
    if (gone.painted_supports > 0)
        warn("Painted supports on " + count_of(gone.painted_supports, "part", "parts") + " ignored: supports follow the profile's settings");
    if (gone.other_paint > 0)
        warn("Painted seams, fuzzy skin and textures on " + count_of(gone.other_paint, "part", "parts") + " ignored" +
             (object_settings_kept ? std::string(": only settings are taken from the project's objects") : one_profile));
    if (!object_settings_kept && !gone.with_settings.empty())
        warn("Own settings of " + join_names(gone.with_settings) + " ignored" + one_profile);
    if (plates_with_settings > 0)
        warn("Plate settings ignored" + (object_settings_kept ? std::string(": only settings of objects are taken from the project") : one_profile));
    if (object_settings_kept) {
        if (gone.variable_layer_height)
            warn("Variable layer height ignored: layers follow the profile, the objects' own settings and their height ranges");
        if (gone.bad_ranges > 0)
            warn(count_of(gone.bad_ranges, "height range", "height ranges") + " ignored: no usable span or layer height");
    } else if (gone.layer_changes || gone.variable_layer_height) {
        warn("Variable layer height and height range changes ignored" + one_profile);
    }
    if (gone.multi_colour)
        warn("This is a multi-colour model: it prints in one filament");
    if (gone.repaired > 0)
        notices.push_back(make_message(Severity::Info, "Mesh errors were repaired in " + count_of(gone.repaired, "object", "objects")));
}

std::string object_name_of(const ObjectBase *object)
{
    if (const auto *print_object = dynamic_cast<const PrintObject *>(object))
        return print_object->model_object() != nullptr ? print_object->model_object()->name : std::string();
    if (const auto *model_object = dynamic_cast<const ModelObject *>(object))
        return model_object->name;
    return {};
}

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

}

namespace {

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

}

struct Engine::Impl
{
    Model                             model;
    bool                              model_loaded = false;
    bool                              center_on_bed = false;
    std::optional<DynamicPrintConfig> embedded_profile;
    std::optional<DynamicPrintConfig> profile;
    ProfileInfo                       profile_info;
    ProfileInfo                       embedded_info;
    DynamicPrintConfig                overrides;
    std::vector<Plate>                plates;
    std::vector<DynamicPrintConfig>   plate_configs;
    int                                           selected = 0;

    // The model with the own settings of its objects, parts, modifiers and height ranges, when the
    // file has any. `model` never has them. Both hold the same objects and copies in the same order;
    // every change after loading is made to the copies of `model`.
    std::optional<Model>       project;
    std::vector<ObjectSetting> object_settings;
    bool                       use_object_settings = true;
    // Per object, what turns a copy's place in `model` into its place in `project`; empty where the two
    // are the same. When a modifier is taken out and one part is left, OrcaSlicer moves that part's own
    // place in the object into the object's copies (ModelObject::delete_volume). `model` loses every
    // modifier and `project` keeps those with settings, so only `model` may have been changed that way.
    std::vector<std::optional<Transform3d>> project_unfold;

    std::mutex         print_mutex;
    Print             *print = nullptr;
    std::atomic<bool>  cancel_requested{false};
    // The same for the reading of a STEP file, which is no print yet.
    std::atomic<bool>  load_cancel_requested{false};

    // The mesh of the STEP file that was read last. The app loads a model again for every check
    // and every slice, and a STEP file takes the CAD kernel seconds to minutes to mesh.
    struct StepMesh
    {
        std::string                     path;
        std::uintmax_t                  size = 0;
        std::filesystem::file_time_type changed;
        Model                           model;
        int                             left_out = 0;   // solids of which too little was left to be a part
    };
    std::optional<StepMesh> step_mesh;

    const DynamicPrintConfig *base_profile() const
    {
        if (profile)
            return &*profile;
        if (embedded_profile)
            return &*embedded_profile;
        return nullptr;
    }

    // The profile with the user's changes, before a calibration print's own and before it is made
    // ready for a slice.
    DynamicPrintConfig profile_with_changes() const
    {
        DynamicPrintConfig config = DynamicPrintConfig::full_print_config();
        if (const DynamicPrintConfig *base = base_profile())
            config.apply(*base, true);
        if (selected < int(plate_configs.size()))
            config.apply(plate_configs[selected], true);
        config.apply(overrides, true);
        return config;
    }

    DynamicPrintConfig full_config() const
    {
        DynamicPrintConfig config = profile_with_changes();
        // A calibration print's settings go over the user's, as the desktop writes them over the
        // profile that is being edited.
        if (calibration)
            detail::apply_calibration_settings(*calibration, config);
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

        auto &filament_map = config.option<ConfigOptionInts>("filament_map", true)->values;
        const size_t n_filaments = std::max<size_t>(1, config.option<ConfigOptionStrings>("filament_settings_id", true)->values.size());
        filament_map.assign(n_filaments, 1);
        if (!config.has("nozzle_volume_type"))
            config.option<ConfigOptionEnumsGeneric>("nozzle_volume_type", true)->values.resize(1, nvtStandard);
        return config;
    }

    Vec3d plate_origin(const Vec2d &bed_size, int index) const
    {
        const int cols = plate_columns(std::max<int>(1, int(plates.size())));
        const int row = index / cols, col = index % cols;
        return Vec3d(col * bed_size.x() * (1. + LOGICAL_PART_PLATE_GAP), -row * bed_size.y() * (1. + LOGICAL_PART_PLATE_GAP), 0.);
    }

    Vec3d plate_origin(const DynamicPrintConfig &config, int index) const
    {
        return plate_origin(BoundingBoxf(config.option<ConfigOptionPoints>("printable_area")->values).size(), index);
    }

    BoundingBoxf saved_bed(const BoundingBoxf &active) const
    {
        if (embedded_profile)
            if (const auto *area = embedded_profile->option<ConfigOptionPoints>("printable_area"); area != nullptr && area->values.size() >= 3) {
                const BoundingBoxf saved(area->values);
                if (saved.defined && saved.size().x() > 0 && saved.size().y() > 0)
                    return saved;
            }
        return active;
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

    std::vector<std::vector<int>> copy_plates;
    std::optional<Vec2d>          layout_bed;

    void refresh_plate_counts()
    {
        if (!model_loaded || !base_profile())
            return;
        const DynamicPrintConfig config = full_config();
        const BoundingBoxf       active(config.option<ConfigOptionPoints>("printable_area")->values);
        if (copy_plates.size() != model.objects.size()) {
            const BoundingBoxf saved = saved_bed(active);
            copy_plates.clear();
            for (const ModelObject *object : model.objects) {
                std::vector<int> of_object(object->instances.size(), -1);
                for (size_t i = 0; i < object->instances.size(); ++i) {
                    const Vec2d centre = object->instance_bounding_box(i).center().head<2>();
                    for (size_t p = 0; p < plates.size() && of_object[i] < 0; ++p) {
                        const Vec2d origin = plate_origin(saved.size(), int(p)).head<2>();
                        if (BoundingBoxf(saved.min + origin, saved.max + origin).contains(centre))
                            of_object[i] = int(p);
                    }
                }
                copy_plates.push_back(std::move(of_object));
            }
            layout_bed = saved.size();
        }
        move_copies_with_their_plates(active.size());
        for (Plate &plate : plates)
            plate.object_count = 0;
        for (const std::vector<int> &of_object : copy_plates)
            for (size_t p = 0; p < plates.size(); ++p)
                if (std::find(of_object.begin(), of_object.end(), int(p)) != of_object.end())
                    ++plates[p].object_count;
    }

    void move_copies_with_their_plates(const Vec2d &bed_size)
    {
        const Vec2d from = layout_bed.value_or(bed_size);
        layout_bed       = bed_size;
        if (plates.size() <= 1 || from.isApprox(bed_size))
            return;
        for (size_t o = 0; o < model.objects.size() && o < copy_plates.size(); ++o) {
            ModelObject *object = model.objects[o];
            if (copy_plates[o].size() != object->instances.size())
                continue;
            for (size_t i = 0; i < object->instances.size(); ++i) {
                const int plate = copy_plates[o][i];
                if (plate <= 0)
                    continue;
                ModelInstance &instance = *object->instances[i];
                instance.set_offset(instance.get_offset() + plate_origin(bed_size, plate) - plate_origin(from, plate));
            }
            object->invalidate_bounding_box();
        }
    }

    std::vector<size_t> instances_on_selected_plate(const ModelObject &object) const
    {
        const auto index = std::find(model.objects.begin(), model.objects.end(), &object) - model.objects.begin();
        return instances_on_selected_plate(size_t(index), object.instances.size());
    }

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

    void place_stl_on_bed()
    {
        if (calibration) {
            sync_calibration();
            return;
        }
        if (!center_on_bed || !base_profile())
            return;
        const DynamicPrintConfig config = full_config();
        BoundingBoxf bed(config.option<ConfigOptionPoints>("printable_area")->values);
        model.center_instances_around_point(bed.center());
        for (ModelObject *object : model.objects)
            object->ensure_on_bed();
    }

    // A calibration print is its objects' settings: they cannot be switched off.
    bool slices_object_settings() const { return project.has_value() && (use_object_settings || calibration.has_value()); }

    // The calibration print that is loaded instead of a model file, and what its model was made from.
    std::optional<Calibration>              calibration;
    std::optional<detail::CalibrationShape> calibration_built;

    // Makes the calibration model, again when the profile changed what it is made from: the nozzle,
    // the first layer and the middle of the bed. Says what went wrong; the model then stays as it was.
    std::string sync_calibration();
    void        show_calibration(Model built, const detail::CalibrationShape &shape);

    // What the person set for an object by hand (Engine::set_object_setting), by the object's place in
    // the model. It goes over the profile and over the project's own.
    std::map<size_t, DynamicPrintConfig> object_edits;

    Model model_for_print() const
    {
        Model out = model_for_print_without_edits();
        for (const auto &[index, edited] : object_edits) {
            if (index >= out.objects.size())
                continue;
            DynamicPrintConfig merged = out.objects[index]->config.get();
            merged.apply(edited, true);
            out.objects[index]->config.assign_config(std::move(merged));
        }
        return out;
    }

    // The model to slice: `model`, or the project's own with the copies placed as in `model`.
    Model model_for_print_without_edits() const
    {
        if (!slices_object_settings() || project->objects.size() != model.objects.size())
            return model;
        if (project_unfold.size() != model.objects.size())
            return model;
        Model out = *project;
        for (size_t o = 0; o < out.objects.size(); ++o) {
            ModelObject       &to   = *out.objects[o];
            const ModelObject &from = *model.objects[o];
            // Copies added or removed since the project was read: the project's own settings belong to the
            // object, so its instances only follow the number of the model's.
            while (to.instances.size() > from.instances.size() && to.instances.size() > 1)
                to.delete_last_instance();
            while (to.instances.size() < from.instances.size() && !to.instances.empty())
                to.add_instance(*to.instances.front());
            if (to.instances.size() != from.instances.size())
                return model;
            for (size_t i = 0; i < to.instances.size(); ++i) {
                if (project_unfold[o])
                    to.instances[i]->set_transformation(
                        Geometry::Transformation(from.instances[i]->get_transformation().get_matrix() * *project_unfold[o]));
                else
                    to.instances[i]->set_transformation(from.instances[i]->get_transformation());
                to.instances[i]->printable = from.instances[i]->printable;
            }
            to.invalidate_bounding_box();
        }
        return out;
    }

    std::string arrange_plate(const std::vector<const ModelInstance *> &movable);

    void check_object_settings(const Model &model, const DynamicPrintConfig &config, std::vector<Message> &messages) const;

    std::optional<std::string> prepare_print(Print &print, Model &model, std::vector<Message> &messages);

    void reset_model()
    {
        object_edits.clear();
        model.clear_objects();
        model.clear_materials();
        model_loaded = false;
        center_on_bed = false;
        embedded_profile.reset();
        embedded_info = ProfileInfo();
        plates.clear();
        copy_plates.clear();
        layout_bed.reset();
        plate_configs.clear();
        selected = 0;
        project.reset();
        object_settings.clear();
        project_unfold.clear();
        use_object_settings = true;
        calibration.reset();
        calibration_built.reset();
    }
};

namespace {

// A 3MF that holds objects only, read as load_model reads one.
Model read_plain_3mf(const std::string &path)
{
    if (Slic3r::temporary_dir().empty())
        throw std::runtime_error("No temporary folder: call set_temporary_dir() before loading a 3MF");
    DynamicPrintConfig        embedded;
    ConfigSubstitutionContext substitutions(ForwardCompatibilitySubstitutionRule::EnableSilent);
    PlateDataList             plate_data;
    ScratchGuard              scratch;
    Model model = Model::read_from_file(path, &embedded, &substitutions,
                                        LoadStrategy::LoadModel | LoadStrategy::AddDefaultInstances | LoadStrategy::LoadConfig, &plate_data.list);
    model.set_backup_path("detach");
    reduce_to_scope(model, false);
    return model;
}

// A calibration file is a line of text; anything longer is not one.
constexpr std::uintmax_t MAX_CALIBRATION_FILE = 4096;

}

std::string Engine::Impl::sync_calibration()
{
    if (!calibration || !base_profile())
        return {};
    try {
        const DynamicPrintConfig       with_changes = profile_with_changes();
        const detail::CalibrationShape shape        = detail::calibration_shape(*calibration, with_changes);
        if (calibration_built && *calibration_built == shape)
            return {};
        Model built = detail::build_calibration_model(*calibration, with_changes, calibration_dir(), read_plain_3mf);
        show_calibration(std::move(built), shape);
        return {};
    } catch (const std::bad_alloc &) {
        return OUT_OF_MEMORY_ERROR;
    } catch (const std::exception &e) {
        return e.what();
    }
}

void Engine::Impl::show_calibration(Model built, const detail::CalibrationShape &shape)
{
    built.set_backup_path("detach");
    // As with a project: `project` has the objects' settings, `model` is the same without them.
    project = built;
    model   = std::move(built);
    reduce_to_scope(model, false);
    project_unfold.assign(model.objects.size(), std::nullopt);
    object_settings.clear();
    model_loaded  = true;
    center_on_bed = false;
    plates.clear();
    Plate plate;
    plate.object_count = int(model.objects.size());
    plates.push_back(plate);
    plate_configs.assign(1, DynamicPrintConfig());
    copy_plates.clear();
    layout_bed.reset();
    selected          = 0;
    calibration       = shape.calibration;
    calibration_built = shape;
}

Engine::Engine() : m_impl(std::make_unique<Impl>())
{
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

LoadResult Engine::load_model(const std::string &path, ProgressFn progress)
{
    LoadResult result;
    Impl      &d = *m_impl;
    d.load_cancel_requested = false;
    // The mesh of a STEP file is kept only while that file is the model: anything else lets it go.
    const bool is_step = ends_with(path, ".step") || ends_with(path, ".stp");
    if (!is_step)
        d.step_mesh.reset();

    if (ends_with(path, CALIBRATION_FILE_SUFFIX)) {
        // A calibration print stands where a model file would: the file says which one.
        try {
            boost::system::error_code ec;
            const std::uintmax_t      size = boost::filesystem::file_size(path, ec);
            if (ec) {
                result.error = "File not found: " + path;
                return result;
            }
            if (size > MAX_CALIBRATION_FILE) {
                result.error = "Not a calibration file";
                return result;
            }
            boost::nowide::ifstream in(path, std::ios::binary);
            const std::string       text((std::istreambuf_iterator<char>(in)), std::istreambuf_iterator<char>());
            return load_calibration(detail::parse_calibration(text));
        } catch (const std::exception &e) {
            result.error = e.what();
            return result;
        }
    }
    const bool is_3mf  = ends_with(path, ".3mf");
    const bool is_obj  = ends_with(path, ".obj");
    if (!ends_with(path, ".stl") && !is_3mf && !is_obj && !is_step) {
        result.error = "Only STL, OBJ, STEP and 3MF files are supported";
        return result;
    }
    if (!boost::filesystem::exists(path)) {
        result.error = "File not found: " + path;
        return result;
    }

    DynamicPrintConfig        embedded;
    ConfigSubstitutionContext substitutions(ForwardCompatibilitySubstitutionRule::EnableSilent);
    PlateDataList             plate_data;
    Model                     model;
    if ((is_3mf || is_obj) && Slic3r::temporary_dir().empty()) {
        result.error = std::string("No temporary folder: call set_temporary_dir() before loading ") + (is_3mf ? "a 3MF" : "an OBJ");
        return result;
    }
    int step_left_out = 0;
    try {
        if (is_3mf && settings_entry_too_large(path)) {
            result.error = SETTINGS_TOO_LARGE;
            return result;
        }
        ScratchGuard scratch;
        LoadStrategy strategy = LoadStrategy::LoadModel | LoadStrategy::AddDefaultInstances;
        if (is_3mf)
            strategy = strategy | LoadStrategy::LoadConfig;
        if (is_obj) {
            const ObjScratchCopy copy(path);
            model = Model::read_from_file(copy.path(), &embedded, &substitutions, strategy, &plate_data.list);
            for (ModelObject *object : model.objects) {
                object->input_file = path;
                for (ModelVolume *volume : object->volumes)
                    volume->source.input_file = path;
            }
            model.texture_mesh.reset();
        } else if (is_step) {
            // The file's size and the time it was written, to a fraction of a second, tell a changed file.
            std::error_code      ec;
            const std::uintmax_t size    = std::filesystem::file_size(std::filesystem::path(path), ec);
            const auto           changed = ec ? std::filesystem::file_time_type{} : std::filesystem::last_write_time(std::filesystem::path(path), ec);
            if (ec) {
                result.error = "File not found: " + path;
                return result;
            }
            if (d.step_mesh && d.step_mesh->path == path && d.step_mesh->size == size && d.step_mesh->changed == changed) {
                model         = d.step_mesh->model;
                step_left_out = d.step_mesh->left_out;
            } else {
                // The mesh that is kept stays until this file is read: the model that is loaded
                // stays too when this one cannot be read or is stopped.
                {
                    boost::nowide::ifstream in(path, std::ios::binary);
                    if (!detail::starts_as_step(in)) {
                        result.error = STEP_NOT_ONE;
                        return result;
                    }
                }
                const bool read = detail::read_step(
                    path, [&progress](int percent) { if (progress) progress(percent, "Reading the STEP file"); }, d.load_cancel_requested,
                    model, step_left_out);
                if (!read) {
                    result.canceled = true;
                    result.error    = "Canceled";
                    return result;
                }
                Impl::StepMesh kept;
                kept.path    = path;
                kept.size    = size;
                kept.changed = changed;
                kept.model    = model;
                kept.left_out = step_left_out;
                d.step_mesh   = std::move(kept);
            }
        } else {
            model = Model::read_from_file(path, &embedded, &substitutions, strategy, &plate_data.list);
        }
        model.set_backup_path("detach");
    } catch (const std::bad_alloc &) {
        result.error = OUT_OF_MEMORY_ERROR;
        return result;
    } catch (const std::exception &e) {
        result.error = e.what();
        if (is_obj && result.error.find("more than 4 vertices") != std::string::npos)
            result.error = OBJ_MANY_CORNERS;
        return result;
    }
    if (model.objects.empty()) {
        result.error = "The file contains no objects";
        return result;
    }

    std::optional<ProfileInfo> embedded_info;
    if (!embedded.empty())
        embedded_info = describe_profile(embedded, read_raw_3mf(path).source);

    d.reset_model();
    d.model        = std::move(model);
    d.model_loaded = true;
    d.center_on_bed = !is_3mf || (embedded.empty() && plate_data.list.empty());
    if (!embedded.empty()) {
        d.embedded_info             = *embedded_info;
        d.embedded_profile          = std::move(embedded);
        result.has_embedded_profile = true;
        if (!d.profile)
            d.overrides.clear();
    }
    for (const ConfigSubstitution &sub : substitutions.substitutions)
        result.notices.push_back(make_message(Severity::Warning,
                                              "Setting could not be read and was replaced by a default: " +
                                                  (sub.opt_def ? sub.opt_def->opt_key : std::string("?")) + " = " + sub.old_value,
                                              sub.opt_def ? sub.opt_def->opt_key : std::string()));

    if (plate_data.list.empty()) {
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
    // Object settings come from OrcaSlicer's own project files only.
    std::optional<Model> project;
    if (is_3mf)
        project = d.model;
    const OutOfScope one_profile = reduce_to_scope(d.model, false);
    const int        plates_with_settings = clear_plate_settings(d.plate_configs);
    // What a slice without the objects' own settings leaves out, for when the switch is off.
    std::vector<Message> one_profile_notices = result.notices;
    add_scope_notices(one_profile, plates_with_settings, false, one_profile_notices);
    if (project) {
        const OutOfScope kept = reduce_to_scope(*project, true);
        d.object_settings     = list_object_settings(*project);
        if (!d.object_settings.empty()) {
            std::vector<std::string> names;
            for (const ObjectSetting &setting : d.object_settings)
                if (std::find(names.begin(), names.end(), setting.object) == names.end())
                    names.push_back(setting.object);
            result.notices.push_back(make_message(Severity::Info, "Own settings of " + join_names(names) + " are used: " +
                                                                      count_of(int(d.object_settings.size()), "setting", "settings")));
            add_scope_notices(kept, plates_with_settings, true, result.notices);
            d.project_unfold = unfold_of(d.model, *project);
            d.project = std::move(project);
        }
    }
    if (!d.project)
        result.notices = one_profile_notices;
    result.notices_without_object_settings = std::move(one_profile_notices);
    if (step_left_out > 0) {
        const auto note = make_message(Severity::Warning, "This STEP file is damaged: " +
                                                              count_of(step_left_out, "part of it was", "parts of it were") + " left out");
        result.notices.push_back(note);
        result.notices_without_object_settings.push_back(note);
    }
    result.object_settings = d.object_settings;
    d.place_stl_on_bed();
    d.refresh_plate_counts();
    result.ok = true;
    return result;
}

LoadResult Engine::load_calibration(const Calibration &calibration)
{
    LoadResult result;
    Impl      &d = *m_impl;
    // The test is made from the printer's and the filament's values, so those come first. A profile
    // that came with a model goes with that model.
    if (!d.profile) {
        result.error = "Load a profile before a calibration print";
        return result;
    }
    if (std::string problem = detail::check_calibration(calibration); !problem.empty()) {
        result.error = std::move(problem);
        return result;
    }
    // Made before anything is let go of, so that a test that cannot be made leaves what was loaded.
    try {
        // The model that is loaded may have brought plate settings; the test has one plate without any.
        DynamicPrintConfig with_changes = DynamicPrintConfig::full_print_config();
        with_changes.apply(*d.profile, true);
        with_changes.apply(d.overrides, true);
        const detail::CalibrationShape shape = detail::calibration_shape(calibration, with_changes);
        Model built = detail::build_calibration_model(calibration, with_changes, calibration_dir(), read_plain_3mf);
        d.reset_model();
        d.step_mesh.reset();
        d.show_calibration(std::move(built), shape);
    } catch (const std::bad_alloc &) {
        result.error = OUT_OF_MEMORY_ERROR;
        return result;
    } catch (const std::exception &e) {
        result.error = e.what();
        return result;
    }
    d.refresh_plate_counts();
    result.ok = true;
    return result;
}

bool Engine::has_calibration() const { return m_impl->calibration.has_value(); }

Calibration Engine::calibration() const { return m_impl->calibration.value_or(Calibration()); }

bool Engine::has_model() const { return m_impl->model_loaded; }

// A calibration print's objects have settings too, but those are the test, not a project's own.
bool Engine::has_object_settings() const { return m_impl->project.has_value() && !m_impl->calibration; }

std::vector<ObjectSetting> Engine::object_settings() const { return m_impl->object_settings; }

void Engine::set_use_object_settings(bool use) { m_impl->use_object_settings = use; }

bool Engine::use_object_settings() const { return m_impl->use_object_settings; }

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
    for (size_t index = 0; index < d.model.objects.size(); ++index) {
        const ModelObject        *object = d.model.objects[index];
        const std::vector<size_t> here   = d.instances_on_selected_plate(*object);
        if (here.empty())
            continue;
        ObjectInfo info;
        info.index     = int(index);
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

void transform_copy(ModelObject &object, size_t i, const Transform3d &linear, const Vec2d &middle)
{
    ModelInstance &instance = *object.instances[i];
    transform_instance(instance, linear);
    object.invalidate_bounding_box();
    const BoundingBoxf3 box = object.instance_bounding_box(i);
    instance.set_offset(instance.get_offset() + Vec3d(middle.x() - box.center().x(), middle.y() - box.center().y(), -box.min.z()));
    object.invalidate_bounding_box();
}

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
    const auto best = std::max_element(faces.begin(), faces.end(), [](const Face &x, const Face &y) {
        if (std::abs(x.area - y.area) > 1e-6 * std::max(x.area, y.area))
            return x.area < y.area;
        return x.normal.z() > y.normal.z();
    });
    return best->normal;
}

}

bool Engine::center_on_bed()
{
    Impl &d = *m_impl;
    if (!d.model_loaded || !d.base_profile())
        return false;
    const DynamicPrintConfig config = d.full_config();
    BoundingBoxf             bed(config.option<ConfigOptionPoints>("printable_area")->values);
    const Vec2d              target = bed.center() + d.plate_origin(config, d.selected).head<2>();
    BoundingBoxf3            box;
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
                continue;
            const Vec2d       middle = object->instance_bounding_box(i).center().head<2>();
            const Transform3d rotation(Eigen::Quaterniond::FromTwoVectors(down, -Vec3d::UnitZ()));
            transform_copy(*object, i, rotation, middle);
            ++turned;
        }
    }
    return turned;
}

template <class State>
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

std::string Engine::Impl::arrange_plate(const std::vector<const ModelInstance *> &movable)
{
    const DynamicPrintConfig config = full_config();
    const Vec3d              origin = plate_origin(config, selected);

    arrangement::ArrangePolygons chosen, fixed;
    for (size_t o = 0; o < model.objects.size(); ++o) {
        ModelObject *object = model.objects[o];
        for (size_t i : instances_on_selected_plate(o, object->instances.size())) {
            ModelInstance *instance = object->instances[i];
            if (!instance->printable)
                continue;
            arrangement::ArrangePolygon ap = get_instance_arrange_poly(instance, config);
            const bool move = movable.empty() || std::find(movable.begin(), movable.end(), instance) != movable.end();
            if (move) {
                ap.itemid = int(chosen.size());
                chosen.push_back(std::move(ap));
            } else {
                fixed.push_back(std::move(ap));
            }
        }
    }
    if (chosen.empty())
        return "";

    arrangement::ArrangeParams params;
    params.clearance_height_to_rod = float(config.opt_float("extruder_clearance_height_to_rod"));
    params.clearance_height_to_lid = float(config.opt_float("extruder_clearance_height_to_lid"));
    params.clearance_dist_to_rod   = float(config.opt_float("extruder_clearance_dist_to_rod"));
    params.clearance_radius        = float(config.opt_float("extruder_clearance_radius"));
    params.printable_height        = float(config.opt_float("printable_height"));
    if (const auto *nozzle_height = config.option<ConfigOptionFloat>("nozzle_height"))
        params.nozzle_height = float(nozzle_height->value);
    if (const auto *best = config.option<ConfigOptionPoint>("best_object_pos"))
        params.align_center = best->value;
    params.is_seq_print     = config.opt_enum<PrintSequence>("print_sequence") == PrintSequence::ByObject;
    params.min_obj_distance = 0;
    params.parallel         = false;
    params.allow_rotations  = false;
    params.do_final_align   = movable.empty();
    params.progressind      = [](unsigned, std::string) {};
    params.stopcondition    = []() { return false; };
    if (params.is_seq_print) {
        params.bed_shrink_x = BED_SHRINK_SEQ_PRINT;
        params.bed_shrink_y = BED_SHRINK_SEQ_PRINT;
    }
    arrangement::update_arrange_items(chosen, fixed, &config, params);

    Points bed = arrangement::get_shrink_bedpts(&config, params);
    const Point shift(scaled(origin.x()), scaled(origin.y()));
    for (Point &point : bed)
        point += shift;
    arrangement::arrange(chosen, fixed, bed, params);
    for (const arrangement::ArrangePolygon &ap : chosen)
        if (ap.bed_idx != 0)
            return "There is no room on the plate for this";
    for (arrangement::ArrangePolygon &ap : chosen)
        ap.apply();
    for (ModelObject *object : model.objects)
        object->invalidate_bounding_box();
    return "";
}

namespace {

bool report(std::string *error, const std::string &text)
{
    if (error)
        *error = text;
    return false;
}

}

bool Engine::duplicate_copy(size_t object, size_t copy, std::string *error)
{
    Impl &d = *m_impl;
    if (error)
        error->clear();
    if (!d.model_loaded || !d.base_profile() || d.calibration)
        return report(error, "There is no model to copy");
    ModelObject *found = nullptr;
    size_t       i     = 0;
    if (!find_plate_copy(d, object, copy, found, i))
        return report(error, "There is no such copy");
    size_t total = 0;
    for (const ModelObject *o : d.model.objects)
        total += d.instances_on_selected_plate(*o).size();
    if (total >= MAX_COPIES)
        return report(error, "A plate holds at most " + std::to_string(MAX_COPIES) + " copies");
    const size_t index = size_t(std::find(d.model.objects.begin(), d.model.objects.end(), found) - d.model.objects.begin());
    const bool   tracked = d.copy_plates.size() == d.model.objects.size() && d.copy_plates[index].size() == found->instances.size();
    ModelInstance *added = found->add_instance(*found->instances[i]);
    if (tracked)
        d.copy_plates[index].push_back(d.selected);
    std::string problem = d.arrange_plate({added});
    if (problem.empty() && !added->printable)
        problem = "This copy is not printable and cannot be placed";
    if (!problem.empty()) {
        found->delete_last_instance();
        if (tracked)
            d.copy_plates[index].pop_back();
        return report(error, problem);
    }
    return true;
}

bool Engine::remove_copy(size_t object, size_t copy, std::string *error)
{
    Impl &d = *m_impl;
    if (error)
        error->clear();
    if (!d.model_loaded || d.calibration)
        return report(error, "There is no model to change");
    ModelObject *found = nullptr;
    size_t       i     = 0;
    if (!find_plate_copy(d, object, copy, found, i))
        return report(error, "There is no such copy");
    if (found->instances.size() < 2)
        return report(error, "The last copy of an object cannot be removed");
    const size_t index = size_t(std::find(d.model.objects.begin(), d.model.objects.end(), found) - d.model.objects.begin());
    if (d.copy_plates.size() == d.model.objects.size() && d.copy_plates[index].size() == found->instances.size())
        d.copy_plates[index].erase(d.copy_plates[index].begin() + std::ptrdiff_t(i));
    found->delete_instance(i);
    return true;
}

bool Engine::arrange(std::string *error)
{
    Impl &d = *m_impl;
    if (error)
        error->clear();
    if (!d.model_loaded || !d.base_profile() || d.calibration)
        return report(error, "There is nothing to arrange");
    const std::string problem = d.arrange_plate({});
    if (!problem.empty())
        return report(error, problem);
    return true;
}

bool Engine::set_object_setting(size_t object, int setting, double value, std::string *error)
{
    Impl &d = *m_impl;
    if (error)
        error->clear();
    if (!d.model_loaded || d.calibration)
        return report(error, "There is no model to change");
    if (!std::isfinite(value))
        return report(error, "That is not a number");
    ModelObject *found = nullptr;
    size_t       i     = 0;
    if (!find_plate_copy(d, object, 0, found, i))
        return report(error, "There is no such object");
    const size_t index = size_t(std::find(d.model.objects.begin(), d.model.objects.end(), found) - d.model.objects.begin());
    std::vector<std::pair<std::string, std::string>> set;
    auto number = [](double v, int digits) {
        char text[64];
        std::snprintf(text, sizeof text, "%.*f", digits, v);
        return std::string(text);
    };
    switch (setting) {
    case OBJECT_LAYER_HEIGHT:
        if (value < 0.01 || value > 10.)
            return report(error, "The layer height must be between 0.01 and 10 mm");
        set.emplace_back("layer_height", number(value, 4));
        break;
    case OBJECT_WALLS:
        if (value < 0. || value > 50. || value != std::floor(value))
            return report(error, "The number of walls must be a whole number from 0 to 50");
        set.emplace_back("wall_loops", number(value, 0));
        break;
    case OBJECT_INFILL:
        if (value < 0. || value > 100.)
            return report(error, "The infill must be between 0 and 100 percent");
        set.emplace_back("sparse_infill_density", number(value, 2) + "%");
        break;
    case OBJECT_SUPPORTS:
        if (value != 0. && value != 1. && value != 2.)
            return report(error, "Supports are 0 (off), 1 (normal) or 2 (tree)");
        set.emplace_back("enable_support", value == 0. ? "0" : "1");
        if (value != 0.)
        {
            set.emplace_back("support_type", value == 1. ? "normal(auto)" : "tree(auto)");
            set.emplace_back("support_style", "default");
        }
        break;
    default: return report(error, "Unknown setting");
    }
    DynamicPrintConfig edited = d.object_edits.count(index) ? d.object_edits[index] : DynamicPrintConfig();
    ConfigSubstitutionContext ctx(ForwardCompatibilitySubstitutionRule::Disable);
    for (const auto &[key, text] : set)
        if (!is_kept_setting(key, SettingsOf::Object) || !edited.set_deserialize_nothrow(key, text, ctx))
            return report(error, "Invalid value for " + key + ": " + text);
    d.object_edits[index] = std::move(edited);
    return true;
}

bool Engine::scale(double factor)
{
    Impl &d = *m_impl;
    if (!d.model_loaded || !std::isfinite(factor) || factor < MIN_SCALE || factor > MAX_SCALE)
        return false;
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

template<typename T> void put(std::string &out, T value)
{
    static_assert(std::is_trivially_copyable_v<T>);
    char bytes[sizeof(T)];
    std::memcpy(bytes, &value, sizeof(T));
    out.append(bytes, sizeof(T));
}

}

bool Engine::write_preview(const std::string &path, std::string *error) const
{
    Impl &d = *m_impl;
    if (!d.model_loaded) {
        if (error)
            *error = "No model loaded";
        return false;
    }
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

    const std::string tmp = path + ".part";
    try {
        boost::nowide::ofstream out(tmp, std::ios::out | std::ios::trunc | std::ios::binary);
        out.write(head.data(), std::streamsize(head.size()));
        uint32_t    index = 0;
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
            if (settings_entry_too_large(path)) {
                result.error = SETTINGS_TOO_LARGE;
                return result;
            }
            ScratchGuard  scratch;
            PlateDataList plate_data;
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

    for (const auto &[key, problem] : m_impl->full_config().validate(true))
        result.problems.push_back(make_message(Severity::Error, problem, key));
    result.ok = true;
    return result;
}

namespace {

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

}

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
            default: continue;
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
    const std::string tmp = path + ".part";
    try {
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
        if (auto *changed = dynamic_cast<ConfigOptionVectorBase *>(m_impl->overrides.option(key)); changed && changed->size() == 1)
            if (const DynamicPrintConfig *base = m_impl->base_profile())
                if (const auto *own = dynamic_cast<const ConfigOptionVectorBase *>(base->option(key)); own && own->size() > 1)
                    changed->resize(own->size());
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
    m_impl->place_stl_on_bed();
    m_impl->refresh_plate_counts();
}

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

    model.update_print_volume_state(volume);

    int inside = 0;
    for (size_t o = 0; o < model.objects.size(); ++o) {
        const ModelObject *object = model.objects[o];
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

    const bool own_settings = d.slices_object_settings();
    // A project's settings were made for another profile and are checked against this one. A
    // calibration print's are made from this one.
    if ((own_settings || !d.object_edits.empty()) && !d.calibration) {
        d.check_object_settings(model, config, messages);
        if (!messages.empty())
            return messages.front().text;
    }

    print.set_plate_index(d.selected);
    print.set_plate_origin(origin);
    if (d.selected < int(d.plates.size()))
        print.set_plate_name(d.plates[d.selected].name);
    print.apply(model, config);
    if (d.calibration) {
        print.set_calib_params(detail::calibration_params(*d.calibration));
        // The desktop leaves supports as the profile has them, and so does this. It shows them in
        // its preview; here the reader is told.
        if (d.calibration->kind == CalibrationKind::Temperature && config.opt_bool("enable_support"))
            messages.push_back(make_message(Severity::Warning,
                                            "Supports are on. The temperature tower's overhangs and bridges are part of the test: "
                                            "print it without supports.",
                                            "enable_support"));
    }
    print.is_BBL_printer() = boost::algorithm::starts_with(config.opt_string("printer_model"), "Bambu Lab");
    print.set_check_multi_filaments_compatibility(true);

    std::vector<StringObjectException> warnings;
    StringObjectException err = print.validate(&warnings);
    for (const StringObjectException &w : warnings)
        messages.push_back(make_message(Severity::Warning, w.string, w.opt_key));
    if (!err.string.empty()) {
        // With settings of their own the objects differ, so say which one the engine refuses.
        const std::string name = (own_settings || !d.object_edits.empty()) ? object_name_of(err.object) : std::string();
        messages.push_back(make_message(Severity::Error, name.empty() ? err.string : "\"" + name + "\": " + err.string, err.opt_key));
        return messages.back().text;
    }
    return std::nullopt;
}

// A project's object settings were made for the project's own profile. Together with another profile
// they can be values OrcaSlicer refuses, or cannot slice: each group is checked with the profile, and
// a problem names the object and the setting.
void Engine::Impl::check_object_settings(const Model &model, const DynamicPrintConfig &config, std::vector<Message> &messages) const
{
    double nozzle = 0.;
    if (const auto *diameters = config.option<ConfigOptionFloats>("nozzle_diameter"); diameters != nullptr && !diameters->values.empty())
        nozzle = diameters->values.front();
    double lowest = 0.01;
    if (const auto *heights = config.option<ConfigOptionFloats>("min_layer_height"); heights != nullptr && !heights->values.empty())
        lowest = std::max(lowest, heights->values.front());

    auto check = [&](const DynamicPrintConfig &own, const std::string &who) {
        if (own.empty())
            return;
        if (const ConfigOption *height = own.option("layer_height"); height != nullptr && height->type() == coFloat) {
            const double h = height->getFloat();
            if (!std::isfinite(h) || h < lowest - EPSILON || (nozzle > 0. && h > nozzle + EPSILON)) {
                messages.push_back(make_message(Severity::Error,
                                                who + ": its own layer height of " + millimetres(h) + " mm cannot be printed with this profile (" +
                                                    millimetres(lowest) + " to " + millimetres(nozzle) + " mm)",
                                                "layer_height"));
                return;
            }
        }
        DynamicPrintConfig together = config;
        together.apply(own, true);
        for (const auto &[key, problem] : together.validate(true))
            if (own.has(key))
                messages.push_back(make_message(Severity::Error, who + ": its own " + key + " is refused: " + problem, key));
    };

    for (size_t o = 0; o < model.objects.size(); ++o) {
        const ModelObject &object = *model.objects[o];
        if (instances_on_selected_plate(o, object.instances.size()).empty())
            continue;
        const std::string name = "\"" + object.name + "\"";
        check(object.config.get(), name);
        for (const ModelVolume *volume : object.volumes)
            check(volume->config.get(), name + ", " + (volume->is_modifier() ? SCOPE_MODIFIER : SCOPE_PART) + " \"" + volume->name + "\"");
        for (const auto &[range, own] : object.layer_config_ranges)
            check(own.get(), name + ", " + range_name(range));
    }
}

std::vector<Message> Engine::validate()
{
    std::vector<Message> messages;
    Print                print;
    Model                model = m_impl->model_for_print();
    if (auto error = m_impl->prepare_print(print, model, messages); error && messages.empty())
        messages.push_back(make_message(Severity::Error, *error));
    return messages;
}

SliceResult Engine::slice_to_file(const std::string &gcode_path, ProgressFn progress)
try {
    SliceResult result;
    Impl       &d = *m_impl;
    d.cancel_requested = false;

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
    Model model = d.model_for_print();
    if (auto error = d.prepare_print(print, model, result.warnings)) {
        result.error = *error;
        return result;
    }
    if (print.empty()) {
        result.error = "Nothing to slice on this plate";
        return result;
    }

    std::mutex report_mutex;
    int        reported = -1;
    auto       report   = [&progress, &reported, &report_mutex](int percent, const std::string &stage) {
        percent = std::min(percent, 99);
        std::lock_guard<std::mutex> lock(report_mutex);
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
        result.cost = std::max(0., stats.total_cost - config.opt_float("time_cost") * result.print_time_s / 3600.);
        result.layer_count = count_layers(print);
        if (const auto *types = config.option<ConfigOptionStrings>("filament_type"); types && !types->values.empty())
            result.filament_type = types->values.front();
        result.layer_height = config.opt_float("layer_height");
        if (progress)
            progress(100, "Done");
        result.ok = true;
    } catch (const CanceledException &) {
        result.canceled = true;
        result.error    = "Canceled";
    } catch (const std::bad_alloc &) {
        result.error = OUT_OF_MEMORY_ERROR;
    } catch (const std::exception &e) {
        result.error = e.what();
    }
    return result;
} catch (const std::bad_alloc &) {
    SliceResult failed;
    failed.error = OUT_OF_MEMORY_ERROR;
    return failed;
} catch (const std::exception &e) {
    SliceResult failed;
    failed.error = e.what();
    return failed;
}

void Engine::cancel()
{
    m_impl->load_cancel_requested = true;
    std::lock_guard<std::mutex> lock(m_impl->print_mutex);
    m_impl->cancel_requested = true;
    if (m_impl->print)
        m_impl->print->cancel();
}

}
