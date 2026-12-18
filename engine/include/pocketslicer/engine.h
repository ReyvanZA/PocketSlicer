// PocketSlicer engine API: the only interface the app (through JNI) uses to
// slice. No OrcaSlicer/libslic3r types appear here, so callers do not need its
// headers and the engine can change underneath without touching the app.
//
// Typical use:
//   pocketslicer::Engine engine;
//   engine.load_profile("ender3pro_profile.3mf");
//   engine.load_model("bracket.stl");
//   auto issues = engine.validate();
//   auto result = engine.slice_to_file("bracket.gcode", on_progress);
//
// An Engine is not thread-safe, except cancel(), which may be called from any
// thread while slice_to_file() runs.
#pragma once

#include <functional>
#include <memory>
#include <string>
#include <vector>

namespace pocketslicer {

// Version of the OrcaSlicer engine this library was built from, e.g. "2.5.3".
const char *engine_version();

// Folder holding the engine's data files: OrcaSlicer's resources/info/*.json
// and resources/flush/*. Call once before slicing; applies to every Engine.
void set_resources_dir(const std::string &path);

// Folder for scratch files libslic3r writes while reading a 3MF (on Android, the
// app's cache folder). The engine deletes them once the file is read, or fails.
// Defaults to <system temp>/pocketslicer where the system has a temp folder;
// on Android call it before loading a 3MF. Not safe to call while a load runs.
void set_temporary_dir(const std::string &path);

enum class Severity { Info, Warning, Error };

struct Message
{
    Severity    severity = Severity::Info;
    std::string text;
    std::string option_key; // the setting the message is about, if any
};

struct Plate
{
    int         index = 0;      // 0-based
    std::string name;           // as named in the 3MF, may be empty
    int         object_count = 0; // objects whose centre is on this plate's bed
};

struct LoadResult
{
    bool                 ok = false;
    std::string          error;
    bool                 has_embedded_profile = false; // the 3MF carried its own settings
    std::vector<Message> notices;
};

struct ProfileResult
{
    bool                     ok = false;
    std::string              error;
    std::vector<std::string> substituted_keys; // values the engine could not read and replaced
};

struct SliceResult
{
    bool                 ok = false;
    bool                 canceled = false;
    std::string          error;
    std::vector<Message> warnings;
    double               print_time_s = 0.;   // normal mode estimate
    double               filament_mm = 0.;
    double               filament_g = 0.;
    int                  layer_count = 0;
};

// percent rises from 0 to 100 and never goes back; stage is a short, untranslated
// description. 100 is reported once the G-code file is complete.
using ProgressFn = std::function<void(int percent, const std::string &stage)>;

class Engine
{
public:
    Engine();
    ~Engine();
    Engine(const Engine &) = delete;
    Engine &operator=(const Engine &) = delete;

    // Loads an STL or 3MF, replacing any model already loaded (a failed load keeps
    // the previous model). An STL, or a 3MF without project settings (e.g. from
    // PrusaSlicer), is centred on the bed of the current profile (or when the
    // profile arrives), as desktop does. A project 3MF keeps its placement.
    LoadResult load_model(const std::string &path);
    bool       has_model() const;
    std::vector<Plate> plates() const;
    // Chooses the plate slice_to_file() slices. Returns false for a bad index.
    bool select_plate(int index);
    int  selected_plate() const;

    // Loads printer, filament and process settings from an OrcaSlicer project
    // 3MF (Metadata/project_settings.config) or from OrcaSlicer G-code (its
    // config block). Replaces the previous profile.
    ProfileResult load_profile(const std::string &path);
    bool          has_profile() const;

    // Reads or changes one setting of the active profile (the loaded profile, or
    // the model's embedded one). Values use OrcaSlicer's text format.
    // set_option() returns false with `error` filled for an unknown key or a bad value.
    std::string get_option(const std::string &key) const;
    bool        set_option(const std::string &key, const std::string &value, std::string *error = nullptr);
    // Drops every set_option() change, so the active profile's own values apply again.
    void        clear_options();
    // The active profile's own value of a setting: no set_option() change and no
    // plate's settings, so it does not depend on the model loaded. "" for an unknown key.
    std::string get_profile_option(const std::string &key) const;

    // Runs OrcaSlicer's config and print validation for the selected plate.
    // Any Error-level message means slice_to_file() will fail.
    std::vector<Message> validate();

    // Slices the selected plate and writes G-code to `gcode_path`. When the result
    // is not ok (error or cancel), no file is left at `gcode_path`, not even an older one.
    SliceResult slice_to_file(const std::string &gcode_path, ProgressFn progress = nullptr);

    // Asks a running slice_to_file() to stop. Safe from any thread; no effect
    // when nothing is running.
    void cancel();

private:
    struct Impl;
    std::unique_ptr<Impl> m_impl;
};

} // namespace pocketslicer
