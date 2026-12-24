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

// The folder with the calibration models (engine/resources/calib).
void set_calibration_dir(const std::string &path);
std::string calibration_dir();

// The calibration prints of OrcaSlicer's Calibration menu that PocketSlicer makes.
enum class CalibrationKind { PressureAdvance, Temperature, Retraction, FlowRatePass1, FlowRatePass2 };

struct Calibration
{
    CalibrationKind kind = CalibrationKind::Temperature;
    // The values the print steps through from its bottom to its top, as in OrcaSlicer's dialogs:
    // pressure advance, °C (in steps of 5, the hottest first) or mm of retraction. The flow rate
    // tests have none: their steps are in the model.
    double start = 0.;
    double end   = 0.;
    double step  = 0.;
};

// A test's name on the command line, in the app and in a calibration file: "pressure-advance",
// "temperature", "retraction", "flow-rate-1", "flow-rate-2".
std::string calibration_id(CalibrationKind kind);
bool        calibration_kind(const std::string &id, CalibrationKind &kind);

// A calibration print can stand where a model file does: Engine::load_model() reads a file with this
// ending and this text, {"test":"temperature","start":230,"end":190,"step":5}, as load_calibration().
constexpr const char *CALIBRATION_FILE_SUFFIX = ".pscal";
std::string           calibration_file_text(const Calibration &calibration);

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
    // Stopped by cancel() while a STEP file was read; `error` then says "Canceled".
    bool                       canceled = false;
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

    // Loads an STL, OBJ, 3MF or STEP file (or a calibration file, see load_calibration).
    //
    // A STEP file (.step, .stp) is read and meshed by the CAD kernel with the detail OrcaSlicer's
    // dialog starts with, which can take from a second to minutes. `progress` reports it, and
    // cancel() from another thread stops it at the end of the stage it is in; the model that was
    // loaded before then stays. The mesh of the last STEP file is kept, so loading the same
    // unchanged file again costs no second reading. Other files load without progress.
    LoadResult load_model(const std::string &path, ProgressFn progress = nullptr);
    bool       has_model() const;

    // Loads a calibration print in place of a model: the test model, cut to the range, and the
    // settings OrcaSlicer's desktop program gives it. Needs a loaded profile, because the model and
    // the settings are made from the printer's nozzle and the filament's limits; when the profile or
    // an option changes those, the model is made again and loses how it was moved or turned. The
    // test's settings go over the profile's and the options' for as long as it is loaded.
    LoadResult  load_calibration(const Calibration &calibration);
    bool        has_calibration() const;
    Calibration calibration() const;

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

    // More copies of what is on the selected plate. duplicate_copy() adds a copy of copy `copy` of
    // object `object` (numbered as in move_copy) in the nearest free place, and it becomes the last
    // copy of that object on the plate. remove_copy() takes one away; the last copy of an object
    // cannot be removed. arrange() places every copy on the plate as OrcaSlicer's Arrange does,
    // with the gaps its checks need, and without turning any. All three say in `error` why not,
    // for instance that there is no room, and leave the plate as it was.
    bool duplicate_copy(size_t object, size_t copy, std::string *error = nullptr);
    bool remove_copy(size_t object, size_t copy, std::string *error = nullptr);
    bool arrange(std::string *error = nullptr);
    static constexpr size_t MAX_COPIES = 64;

    // Settings that the person gives one object (numbered as in move_copy, all of its copies), over
    // the profile and over what the project's object carries. They are used in every slice until the
    // model is loaded again, also when the project's own settings are switched off.
    enum ObjectSettingId { OBJECT_LAYER_HEIGHT = 1, OBJECT_WALLS = 2, OBJECT_INFILL = 3, OBJECT_SUPPORTS = 4 };
    // Layer height in mm, number of walls, sparse infill in percent, supports 0 = off, 1 = normal
    // (automatic), 2 = tree (automatic).
    bool set_object_setting(size_t object, int setting, double value, std::string *error = nullptr);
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

    // Stops a running slice, or the reading of a STEP file. Safe from any thread.
    void cancel();

private:
    struct Impl;
    std::unique_ptr<Impl> m_impl;
};

}
