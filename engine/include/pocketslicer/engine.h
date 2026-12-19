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

// The error a load or slice reports when memory runs out (std::bad_alloc).
// The app also shows it when Android ends the engine for lack of memory.
extern const char *const OUT_OF_MEMORY_ERROR;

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

// One object of the selected plate, after any model tools.
struct ObjectInfo
{
    std::string name;
    double      size_x = 0., size_y = 0., size_z = 0.; // mm, of the placed object (all its instances)
    int         instances = 1;
    int         parts = 0;            // model parts
    int         negative_volumes = 0; // kept: they cut the parts
    size_t      triangles = 0;        // mesh triangles of one copy, for the large-model warning
    bool        fits = false;         // inside the printable area (object only; skirt and brim are checked when slicing)
};

struct LoadResult
{
    bool                 ok = false;
    std::string          error;
    bool                 has_embedded_profile = false; // the 3MF carried its own settings
    std::vector<Message> notices;
};

// What a profile file holds, split the way OrcaSlicer splits presets.
struct ProfileInfo
{
    std::string printer_name;  // the printer, filament and process preset names
    std::string filament_name; // the file recorded (first filament only)
    std::string process_name;
    std::string source;        // program and version that wrote the file, e.g. "OrcaSlicer 2.5.3"; may be empty
    int         printer_keys  = 0; // settings of each part in the profile
    int         filament_keys = 0;
    int         process_keys  = 0;
};

struct ProfileResult
{
    bool                     ok = false;
    std::string              error;
    std::vector<std::string> substituted_keys; // values the engine could not read and replaced
    std::vector<std::string> unknown_keys;     // settings this engine version does not have: skipped
    ProfileInfo              info;
    std::vector<Message>     problems;         // OrcaSlicer's config validation of the loaded settings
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
    double               cost = 0.;           // filament cost only (not the printer's time_cost), in the profile's currency; 0 without a price
    int                  layer_count = 0;
    std::string          filament_type;       // e.g. "PLA", for the file name
    double               layer_height = 0.;   // mm, with setting changes
};

// One setting the app can show and change in its advanced list, from
// OrcaSlicer's own definitions (labels and help in English).
struct SettingDef
{
    std::string              key;
    std::string              label;
    std::string              category;   // e.g. "Quality", "Strength", "Support"
    std::string              tooltip;
    std::string              type;       // bool, int, float, percent, float_or_percent, string, enum
    std::string              unit;       // e.g. "mm", "mm/s"; may be empty
    std::string              part;       // process or filament
    std::string              mode;       // simple, advanced or expert
    std::vector<std::string> enum_values; // the values set_option() takes, for enum
    std::vector<std::string> enum_labels; // what to show for each
    double                   min = -1e300, max = 1e300;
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
    //
    // v1 slices every object with one profile and one filament, so the load
    // drops, each with a notice: modifiers, support enforcers and blockers
    // (also painted), per-object, per-part and per-plate settings, height
    // range and variable layer height changes, and colour, seam, fuzzy skin and
    // texture painting. Model parts and negative volumes are kept. Repaired
    // mesh errors are noticed too.
    LoadResult load_model(const std::string &path);
    bool       has_model() const;
    std::vector<Plate> plates() const;
    // Objects on the selected plate, with their size and fit; copies on other
    // plates are left out. Needs a profile for the fit (without one, fits is false).
    std::vector<ObjectInfo> objects() const;
    // Moves the selected plate's objects (only their copies on this plate)
    // together so their middle is the middle of its bed, and drops them onto
    // it. Relative placement is kept.
    // Returns false when there is no model, profile or object on the plate.
    bool center_on_bed();
    // Turns each object of the selected plate so that the largest flat face of
    // its convex hull lies on the bed, as the desktop's "Lay on face" does for
    // the face it suggests. Each copy turns in place (its middle stays) and is
    // dropped onto the bed; copies on other plates do not change.
    // Returns how many copies were turned (0: all already lay flat).
    int lay_flat();
    // Single-copy edits for the 3D view. `object` counts the selected plate's
    // objects as objects() lists them; `copy` counts that object's copies on
    // the plate from 0, as write_preview() numbers them minus 1. Each returns
    // false (nothing changed) for no such copy or a non-finite number.
    // Turns the copy so the face with outward `normal` (x, y, z in the bed's
    // coordinates, as write_preview() writes them) lies on the bed, in place.
    bool lay_on_face(size_t object, size_t copy, double nx, double ny, double nz);
    // Turns the copy by `degrees` about the vertical through its middle
    // (counter-clockwise seen from above).
    bool rotate_z(size_t object, size_t copy, double degrees);
    // Moves the copy by (dx, dy) mm and drops it onto the bed. It may leave the
    // bed's outline; fits in objects() and the preview tell.
    bool move_copy(size_t object, size_t copy, double dx, double dy);
    // Scales the selected plate's objects by `factor` (1 = unchanged) as one
    // group about the plate's middle (the gaps between them scale too), and
    // drops them onto the bed. Copies on other plates do not change. False for a factor
    // outside [MIN_SCALE, MAX_SCALE] or when there is nothing to scale.
    bool scale(double factor);
    static constexpr double MIN_SCALE = 0.001;
    static constexpr double MAX_SCALE = 1000.;
    // The largest factor for scale() at which the selected plate's objects,
    // together, fit the printer's bed and height with room for a skirt or
    // brim. 0 without a model, profile or object.
    double fit_scale() const;
    // Chooses the plate slice_to_file() slices. Returns false for a bad index.
    bool select_plate(int index);
    int  selected_plate() const;

    // Writes the selected plate as it will be sliced (after any model tools)
    // for the app's 3D viewer: every copy's model parts and negative volumes,
    // in the bed coordinates the G-code uses, and the bed's outline and
    // height. Without a profile the bed is empty and the file's own
    // coordinates are kept. Returns false with `error` filled when there is no
    // model or the file cannot be written; a failed write leaves no file.
    //
    // Format (all little-endian, PREVIEW_VERSION 1):
    //   char[4] "PSPV", u32 version
    //   f32 bed height (0: unknown), u32 n, n x (f32 x, f32 y)   bed outline
    //   u32 meshes, then per mesh:
    //     u8 kind (0 model part, 1 negative volume), u8 fits (1: inside the
    //     printable volume), u16 copy (1-based among the object's copies on this plate), u32 object (0-based, in objects() order),
    //     u32 v, v x (f32 x, f32 y, f32 z), u32 t, t x (u32 a, u32 b, u32 c)
    bool write_preview(const std::string &path, std::string *error = nullptr) const;
    static constexpr unsigned PREVIEW_VERSION = 1;

    // Loads printer, filament and process settings from an OrcaSlicer project
    // 3MF (Metadata/project_settings.config), from OrcaSlicer G-code (its
    // config block) or from a profile written by save_profile() (.ini).
    // Replaces the previous profile and drops set_option() changes. Settings
    // this engine does not know are skipped and listed in unknown_keys.
    ProfileResult load_profile(const std::string &path);
    bool          has_profile() const;
    // Writes the active profile (loaded, or the model's embedded one), without
    // set_option() changes, as an OrcaSlicer .ini config that load_profile()
    // reads back to the same settings. Returns false with `error` filled when
    // there is no profile or the file cannot be written.
    bool save_profile(const std::string &path, std::string *error = nullptr) const;
    // The active profile's names and parts, as load_profile() reported them.
    ProfileInfo profile_info() const;

    // Reads or changes one setting of the active profile (the loaded profile, or
    // the model's embedded one). Values use OrcaSlicer's text format.
    // set_option() returns false with `error` filled for an unknown key or a bad value.
    // A single value for a per-filament list is repeated for every filament.
    std::string get_option(const std::string &key) const;
    bool        set_option(const std::string &key, const std::string &value, std::string *error = nullptr);
    // Drops every set_option() change, so the active profile's own values apply again.
    void        clear_options();
    // The active profile's own value of a setting: no set_option() change and no
    // plate's settings, so it does not depend on the model loaded. "" for an unknown key.
    std::string get_profile_option(const std::string &key) const;

    // The process and filament settings, in OrcaSlicer's order, that set_option()
    // can change and a person may want to: no developer-only settings, and only
    // types the app can edit (a per-filament list counts as one value, which
    // set_option() repeats for every filament). The same on every call.
    static std::vector<SettingDef> setting_defs();

    // Runs OrcaSlicer's config and print validation for the selected plate.
    // Any Error-level message means slice_to_file() will fail.
    std::vector<Message> validate();

    // Slices the selected plate and writes G-code to `gcode_path`. When the result
    // is not ok (error or cancel), no file is left at `gcode_path`, not even an older one.
    // Like desktop, a print whose paths (skirt and brim included) leave the
    // printable area fails.
    SliceResult slice_to_file(const std::string &gcode_path, ProgressFn progress = nullptr);

    // Asks a running slice_to_file() to stop. Safe from any thread; no effect
    // when nothing is running.
    void cancel();

private:
    struct Impl;
    std::unique_ptr<Impl> m_impl;
};

} // namespace pocketslicer
