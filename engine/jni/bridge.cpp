#include "bridge.h"

#include <charconv>
#include <cmath>
#include <exception>
#include <locale>
#include <sstream>
#include <vector>

namespace pocketslicer::bridge {

namespace {

constexpr char16_t REPLACEMENT = 0xFFFD;

int continuation_count(unsigned char lead)
{
    if (lead < 0x80) return 0;
    if (lead >= 0xC2 && lead <= 0xDF) return 1;
    if (lead >= 0xE0 && lead <= 0xEF) return 2;
    if (lead >= 0xF0 && lead <= 0xF4) return 3;
    return -1;
}

void append_utf8(std::string &out, char32_t cp)
{
    if (cp < 0x80) {
        out += char(cp);
    } else if (cp < 0x800) {
        out += char(0xC0 | (cp >> 6));
        out += char(0x80 | (cp & 0x3F));
    } else if (cp < 0x10000) {
        out += char(0xE0 | (cp >> 12));
        out += char(0x80 | ((cp >> 6) & 0x3F));
        out += char(0x80 | (cp & 0x3F));
    } else {
        out += char(0xF0 | (cp >> 18));
        out += char(0x80 | ((cp >> 12) & 0x3F));
        out += char(0x80 | ((cp >> 6) & 0x3F));
        out += char(0x80 | (cp & 0x3F));
    }
}

std::string json_number(double value)
{
    if (!std::isfinite(value))
        return "null";
    char buf[64];
    auto [end, ec] = std::to_chars(buf, buf + sizeof(buf), value);
    if (ec != std::errc())
        return "null";
    return std::string(buf, end);
}

const char *severity_name(Severity s)
{
    switch (s) {
    case Severity::Info: return "info";
    case Severity::Warning: return "warning";
    case Severity::Error: return "error";
    }
    return "info";
}

std::string message_json(const Message &m)
{
    return std::string("{\"severity\":\"") + severity_name(m.severity) + "\",\"text\":" + json_string(m.text) +
           ",\"optionKey\":" + json_string(m.option_key) + "}";
}

std::string bool_json(bool b) { return b ? "true" : "false"; }

}

std::u16string utf8_to_utf16(const std::string &utf8)
{
    std::u16string out;
    out.reserve(utf8.size());
    const size_t n = utf8.size();
    size_t       i = 0;
    while (i < n) {
        const unsigned char lead  = static_cast<unsigned char>(utf8[i]);
        const int           extra = continuation_count(lead);
        if (extra == 0) {
            out += char16_t(lead);
            ++i;
            continue;
        }
        if (extra < 0) {
            out += REPLACEMENT;
            ++i;
            continue;
        }
        char32_t cp = lead & (0x3F >> extra);
        size_t   j  = 1;
        bool     ok = true;
        for (; j <= size_t(extra); ++j) {
            if (i + j >= n) { ok = false; break; }
            const unsigned char c = static_cast<unsigned char>(utf8[i + j]);
            if ((c & 0xC0) != 0x80) { ok = false; break; }
            if (j == 1) {
                if ((lead == 0xE0 && c < 0xA0) || (lead == 0xED && c > 0x9F) || (lead == 0xF0 && c < 0x90) ||
                    (lead == 0xF4 && c > 0x8F)) {
                    ok = false;
                    break;
                }
            }
            cp = (cp << 6) | (c & 0x3F);
        }
        if (!ok) {
            out += REPLACEMENT;
            i += j;
            continue;
        }
        if (cp >= 0x10000) {
            cp -= 0x10000;
            out += char16_t(0xD800 + (cp >> 10));
            out += char16_t(0xDC00 + (cp & 0x3FF));
        } else {
            out += char16_t(cp);
        }
        i += size_t(extra) + 1;
    }
    return out;
}

std::string utf16_to_utf8(const std::u16string &utf16)
{
    std::string out;
    out.reserve(utf16.size());
    for (size_t i = 0; i < utf16.size(); ++i) {
        const char16_t u = utf16[i];
        if (u >= 0xD800 && u <= 0xDBFF && i + 1 < utf16.size() && utf16[i + 1] >= 0xDC00 && utf16[i + 1] <= 0xDFFF) {
            append_utf8(out, 0x10000 + ((char32_t(u) - 0xD800) << 10) + (char32_t(utf16[i + 1]) - 0xDC00));
            ++i;
        } else if (u >= 0xD800 && u <= 0xDFFF) {
            append_utf8(out, REPLACEMENT);
        } else {
            append_utf8(out, u);
        }
    }
    return out;
}

std::string json_string(const std::string &text)
{
    static const char hex[] = "0123456789abcdef";
    std::string       out;
    out.reserve(text.size() + 2);
    out += '"';
    for (const char ch : text) {
        const unsigned char c = static_cast<unsigned char>(ch);
        switch (c) {
        case '"': out += "\\\""; break;
        case '\\': out += "\\\\"; break;
        case '\n': out += "\\n"; break;
        case '\r': out += "\\r"; break;
        case '\t': out += "\\t"; break;
        default:
            if (c < 0x20 || c == 0x7F) {
                out += "\\u00";
                out += hex[c >> 4];
                out += hex[c & 0xF];
            } else {
                out += ch;
            }
        }
    }
    out += '"';
    return out;
}

std::string to_json(const std::vector<Message> &messages)
{
    std::string out = "[";
    for (size_t i = 0; i < messages.size(); ++i) {
        if (i) out += ',';
        out += message_json(messages[i]);
    }
    return out + "]";
}

std::string to_json(const std::vector<ObjectSetting> &settings)
{
    std::string out = "[";
    for (size_t i = 0; i < settings.size(); ++i) {
        const ObjectSetting &s = settings[i];
        if (i) out += ',';
        out += "{\"object\":" + json_string(s.object) + ",\"scope\":" + json_string(s.scope) + ",\"name\":" + json_string(s.name) +
               ",\"key\":" + json_string(s.key) + ",\"value\":" + json_string(s.value) +
               ",\"objectIndex\":" + std::to_string(s.object_index) + "}";
    }
    return out + "]";
}

std::string to_json(const LoadResult &r)
{
    return "{\"ok\":" + bool_json(r.ok) + ",\"canceled\":" + bool_json(r.canceled) + ",\"error\":" + json_string(r.error) +
           ",\"hasEmbeddedProfile\":" + bool_json(r.has_embedded_profile) + ",\"notices\":" + to_json(r.notices) +
           ",\"noticesWithoutObjectSettings\":" + to_json(r.notices_without_object_settings) +
           ",\"objectSettings\":" + to_json(r.object_settings) + "}";
}

std::string to_json(const std::vector<std::string> &strings)
{
    std::string out = "[";
    for (size_t i = 0; i < strings.size(); ++i) {
        if (i) out += ',';
        out += json_string(strings[i]);
    }
    return out + "]";
}

std::string to_json(const ProfileInfo &i)
{
    return "{\"printerName\":" + json_string(i.printer_name) + ",\"filamentName\":" + json_string(i.filament_name) +
           ",\"processName\":" + json_string(i.process_name) + ",\"source\":" + json_string(i.source) +
           ",\"printerKeys\":" + std::to_string(i.printer_keys) + ",\"filamentKeys\":" + std::to_string(i.filament_keys) +
           ",\"processKeys\":" + std::to_string(i.process_keys) + "}";
}

std::string to_json(const ProfileResult &r)
{
    return "{\"ok\":" + bool_json(r.ok) + ",\"error\":" + json_string(r.error) +
           ",\"substitutedKeys\":" + to_json(r.substituted_keys) + ",\"unknownKeys\":" + to_json(r.unknown_keys) +
           ",\"info\":" + to_json(r.info) + ",\"problems\":" + to_json(r.problems) + "}";
}

std::string to_json(const SliceResult &r)
{
    return "{\"ok\":" + bool_json(r.ok) + ",\"canceled\":" + bool_json(r.canceled) +
           ",\"error\":" + json_string(r.error) + ",\"warnings\":" + to_json(r.warnings) +
           ",\"printTimeS\":" + json_number(r.print_time_s) + ",\"filamentMm\":" + json_number(r.filament_mm) +
           ",\"filamentG\":" + json_number(r.filament_g) + ",\"layerCount\":" + std::to_string(r.layer_count) +
           ",\"cost\":" + json_number(r.cost) + ",\"filamentType\":" + json_string(r.filament_type) +
           ",\"layerHeight\":" + json_number(r.layer_height) + "}";
}

std::string to_json(const std::vector<SettingDef> &defs)
{
    std::string out = "{\"ok\":true,\"settings\":[";
    for (size_t i = 0; i < defs.size(); ++i) {
        const SettingDef &d = defs[i];
        if (i) out += ',';
        out += "{\"key\":" + json_string(d.key) + ",\"label\":" + json_string(d.label) + ",\"category\":" +
               json_string(d.category) + ",\"tooltip\":" + json_string(d.tooltip) + ",\"type\":" + json_string(d.type) +
               ",\"unit\":" + json_string(d.unit) + ",\"part\":" + json_string(d.part) + ",\"mode\":" + json_string(d.mode) +
               ",\"enumValues\":" + to_json(d.enum_values) + ",\"enumLabels\":" + to_json(d.enum_labels);
        if (d.min > -1e299) out += ",\"min\":" + json_number(d.min);
        if (d.max < 1e299) out += ",\"max\":" + json_number(d.max);
        out += '}';
    }
    return out + "]}";
}

OptionList parse_options(const std::string &text)
{
    OptionList options;
    size_t     start = 0;
    while (start < text.size()) {
        size_t end = text.find('\n', start);
        if (end == std::string::npos)
            end = text.size();
        std::string line = text.substr(start, end - start);
        if (!line.empty() && line.back() == '\r')
            line.pop_back();
        const size_t eq = line.find('=');
        if (eq != std::string::npos && eq > 0)
            options.emplace_back(line.substr(0, eq), line.substr(eq + 1));
        start = end + 1;
    }
    return options;
}

std::string set_options(Engine &engine, const std::string &text)
{
    engine.clear_options();
    for (const auto &[key, value] : parse_options(text)) {
        std::string error;
        if (!engine.set_option(key, value, &error)) {
            engine.clear_options();
            if (error.empty())
                error = "Invalid value for " + key + ": " + value;
            return "{\"ok\":false,\"error\":" + json_string(error) + ",\"optionKey\":" + json_string(key) + "}";
        }
    }
    return "{\"ok\":true,\"error\":\"\",\"optionKey\":\"\"}";
}

std::string get_profile_options(const Engine &engine, const std::string &keys)
{
    std::string values;
    size_t      start = 0;
    while (start < keys.size()) {
        size_t end = keys.find('\n', start);
        if (end == std::string::npos)
            end = keys.size();
        const std::string key = keys.substr(start, end - start);
        if (!key.empty()) {
            if (!values.empty())
                values += ',';
            values += json_string(key) + ":" + json_string(engine.get_profile_option(key));
        }
        start = end + 1;
    }
    return "{\"ok\":true,\"values\":{" + values + "}}";
}

std::string model_info(const Engine &engine)
{
    std::string plates;
    for (const Plate &p : engine.plates()) {
        if (!plates.empty())
            plates += ',';
        plates += "{\"index\":" + std::to_string(p.index) + ",\"name\":" + json_string(p.name) +
                  ",\"objectCount\":" + std::to_string(p.object_count) + "}";
    }
    auto mm = [](double v) { return json_number(std::round(v * 1000.) / 1000.); };
    std::string objects;
    for (const ObjectInfo &o : engine.objects()) {
        if (!objects.empty())
            objects += ',';
        objects += "{\"name\":" + json_string(o.name) + ",\"sizeX\":" + mm(o.size_x) +
                   ",\"sizeY\":" + mm(o.size_y) + ",\"sizeZ\":" + mm(o.size_z) +
                   ",\"instances\":" + std::to_string(o.instances) + ",\"parts\":" + std::to_string(o.parts) +
                   ",\"negativeVolumes\":" + std::to_string(o.negative_volumes) +
                   ",\"triangles\":" + std::to_string(o.triangles) + ",\"fits\":" + bool_json(o.fits) +
                   ",\"index\":" + std::to_string(o.index) + "}";
    }
    return "{\"ok\":true,\"selected\":" + std::to_string(engine.selected_plate()) + ",\"plates\":[" + plates +
           "],\"objects\":[" + objects + "],\"fitScale\":" + json_number(engine.fit_scale()) + "}";
}

namespace {

std::vector<std::string> split(const std::string &text, char separator)
{
    std::vector<std::string> out;
    size_t                   start = 0;
    while (true) {
        const size_t end = text.find(separator, start);
        out.push_back(text.substr(start, end == std::string::npos ? std::string::npos : end - start));
        if (end == std::string::npos)
            return out;
        start = end + 1;
    }
}

bool parse_number(const std::string &text, double &value)
{
    if (text.empty())
        return false;
    std::istringstream in(text);
    in.imbue(std::locale::classic());
    in >> value;
    return !in.fail() && in.peek() == std::char_traits<char>::eof() && std::isfinite(value);
}

bool apply_edit(Engine &engine, const std::string &edit, std::string &why)
{
    const std::vector<std::string> f = split(edit, ',');
    if (f.size() < 3 || f[0].size() != 1)
        return false;
    double object = 0, copy = 0;
    if (!parse_number(f[1], object) || !parse_number(f[2], copy) || object < 0 || copy < 0 || object != std::floor(object) ||
        copy != std::floor(copy) || object > 1e6 || copy > 1e6)
        return false;
    std::vector<double> v;
    for (size_t i = 3; i < f.size(); ++i) {
        double x = 0;
        if (!parse_number(f[i], x))
            return false;
        v.push_back(x);
    }
    const size_t o = size_t(object), c = size_t(copy);
    switch (f[0][0]) {
    case 'f': return v.size() == 3 && engine.lay_on_face(o, c, v[0], v[1], v[2]);
    case 'r': return v.size() == 1 && engine.rotate_z(o, c, v[0]);
    case 'm': return v.size() == 2 && engine.move_copy(o, c, v[0], v[1]);
    case 'd': return v.empty() && engine.duplicate_copy(o, c, &why);
    case 'x': return v.empty() && engine.remove_copy(o, c, &why);
    case 'a': return v.empty() && engine.arrange(&why);
    case 's': return v.size() == 2 && c == 0 && v[0] >= 1. && v[0] <= 99. && v[0] == std::floor(v[0]) && engine.set_object_setting(o, int(v[0]), v[1], &why);
    default: return false;
    }
}

}

std::string place_model(Engine &engine, int plate, bool lay_flat, double scale, bool center, const std::string &edits,
                        bool object_settings)
{
    auto result = [](const std::string &error) {
        return "{\"ok\":" + bool_json(error.empty()) + ",\"error\":" + json_string(error) + "}";
    };
    if (!engine.has_model())
        return result("No model loaded");
    engine.set_use_object_settings(object_settings);
    if (!engine.select_plate(plate))
        return result("The model has no plate " + std::to_string(plate + 1));
    if (engine.objects().empty())
        return result("");
    if (lay_flat)
        engine.lay_flat();
    if (scale != 1. && !engine.scale(scale))
        return result("Cannot scale by " + json_number(scale * 100.) + "%");
    if (center && !engine.center_on_bed())
        return result("Could not centre the model on the bed");
    if (!edits.empty()) {
        int n = 0;
        for (const std::string &edit : split(edits, ';')) {
            ++n;
            std::string why;
            if (!apply_edit(engine, edit, why))
                return result(why.empty() ? "Could not apply edit " + std::to_string(n) + " (" + edit.substr(0, 60) + ")" : why);
        }
    }
    return result("");
}

std::string write_preview(const Engine &engine, const std::string &path)
{
    std::string error;
    const bool  ok = engine.write_preview(path, &error);
    return "{\"ok\":" + bool_json(ok) + ",\"error\":" + json_string(ok ? std::string() : error) + "}";
}

void ProgressBox::reset()
{
    std::lock_guard<std::mutex> lock(m_mutex);
    m_percent = -1;
    m_stage.clear();
}

void ProgressBox::set(int percent, const std::string &stage)
{
    std::lock_guard<std::mutex> lock(m_mutex);
    if (percent < m_percent)
        return;
    m_percent = percent;
    m_stage   = stage;
}

std::string ProgressBox::json() const
{
    std::lock_guard<std::mutex> lock(m_mutex);
    return "{\"percent\":" + std::to_string(m_percent) + ",\"stage\":" + json_string(m_stage) + "}";
}

ProgressFn ProgressBox::callback()
{
    return [this](int percent, const std::string &stage) { set(percent, stage); };
}

std::string guarded(const std::function<std::string()> &call)
{
    std::string error;
    try {
        return call();
    } catch (const std::bad_alloc &) {
        error = OUT_OF_MEMORY_ERROR;
    } catch (const std::exception &e) {
        error = std::string("Engine error: ") + e.what();
    } catch (...) {
        error = "Engine error: unknown exception";
    }
    try {
        return "{\"ok\":false,\"error\":" + json_string(error) + "}";
    } catch (...) {
        return "{\"ok\":false,\"error\":\"Engine error\"}";
    }
}

}
