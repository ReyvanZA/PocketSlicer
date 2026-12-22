#pragma once

#include <functional>
#include <memory>
#include <string>
#include <vector>

namespace pocketslicer {

const char *engine_version();

extern const char *const OUT_OF_MEMORY_ERROR;

void set_resources_dir(const std::string &path);

void set_temporary_dir(const std::string &path);

enum class Severity { Info, Warning, Error };

struct Message
{
    Severity    severity = Severity::Info;
    std::string text;
    std::string option_key;
};

struct Plate
{
    int         index = 0;
    std::string name;
    int         object_count = 0;
};

struct ObjectInfo
{
    std::string name;
    double      size_x = 0., size_y = 0., size_z = 0.;
    int         instances = 1;
    int         parts = 0;
    int         negative_volumes = 0;
    size_t      triangles = 0;
    bool        fits = false;
    int         index = 0; // the object's place in the model, from 0, whatever plate is chosen
};

// One setting that an object of a project carries itself, instead of taking it from the profile.
struct ObjectSetting
{
    std::string object; // the object's name
    std::string scope;  // "object", "part", "modifier" or "height range"
    std::string name;   // the part's or modifier's name, or the range as "2 to 10 mm"; empty for the object
    std::string key;
    std::string value;
    int         object_index = 0; // ObjectInfo::index of the object: names are not unique
};

struct LoadResult
{
    bool                       ok = false;
    std::string                error;
    bool                       has_embedded_profile = false;
    std::vector<Message>       notices;
    // The notices of a slice with the objects' own settings switched off (set_use_object_settings).
    // The same as `notices` for a model that has none.
    std::vector<Message>       notices_without_object_settings;
    std::vector<ObjectSetting> object_settings;
};

struct ProfileInfo
{
    std::string printer_name;
    std::string filament_name;
    std::string process_name;
    std::string source;
    int         printer_keys  = 0;
    int         filament_keys = 0;
    int         process_keys  = 0;
};

struct ProfileResult
{
    bool                     ok = false;
    std::string              error;
    std::vector<std::string> substituted_keys;
    std::vector<std::string> unknown_keys;
    ProfileInfo              info;
    std::vector<Message>     problems;
};

struct SliceResult
{
    bool                 ok = false;
    bool                 canceled = false;
    std::string          error;
    std::vector<Message> warnings;
    double               print_time_s = 0.;
    double               filament_mm = 0.;
    double               filament_g = 0.;
    double               cost = 0.;
    int                  layer_count = 0;
    std::string          filament_type;
    double               layer_height = 0.;
};

struct SettingDef
{
    std::string              key;
    std::string              label;
    std::string              category;
    std::string              tooltip;
    std::string              type;
    std::string              unit;
    std::string              part;
    std::string              mode;
    std::vector<std::string> enum_values;
    std::vector<std::string> enum_labels;
    double                   min = -1e300, max = 1e300;
};

using ProgressFn = std::function<void(int percent, const std::string &stage)>;

class Engine
{
public:
    Engine();
    ~Engine();
    Engine(const Engine &) = delete;
    Engine &operator=(const Engine &) = delete;

    LoadResult load_model(const std::string &path);
    bool       has_model() const;

    // A project's objects, parts, modifiers and height ranges can carry settings of their own. They
    // are used in a slice unless switched off; a newly loaded model starts with them switched on.
    // Without them the slice is the one made with the profile alone.
    bool                       has_object_settings() const;
    std::vector<ObjectSetting> object_settings() const;
    void                       set_use_object_settings(bool use);
    bool                       use_object_settings() const;
    std::vector<Plate> plates() const;
    std::vector<ObjectInfo> objects() const;
    bool center_on_bed();
    int lay_flat();
    bool lay_on_face(size_t object, size_t copy, double nx, double ny, double nz);
    bool rotate_z(size_t object, size_t copy, double degrees);
    bool move_copy(size_t object, size_t copy, double dx, double dy);
    bool scale(double factor);
    static constexpr double MIN_SCALE = 0.001;
    static constexpr double MAX_SCALE = 1000.;
    double fit_scale() const;
    bool select_plate(int index);
    int  selected_plate() const;

    bool write_preview(const std::string &path, std::string *error = nullptr) const;
    static constexpr unsigned PREVIEW_VERSION = 1;

    ProfileResult load_profile(const std::string &path);
    bool          has_profile() const;
    bool save_profile(const std::string &path, std::string *error = nullptr) const;
    ProfileInfo profile_info() const;

    std::string get_option(const std::string &key) const;
    bool        set_option(const std::string &key, const std::string &value, std::string *error = nullptr);
    void        clear_options();
    std::string get_profile_option(const std::string &key) const;

    static std::vector<SettingDef> setting_defs();

    std::vector<Message> validate();

    SliceResult slice_to_file(const std::string &gcode_path, ProgressFn progress = nullptr);

    void cancel();

private:
    struct Impl;
    std::unique_ptr<Impl> m_impl;
};

}
