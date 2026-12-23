#include "calibration.h"

#include "libslic3r/BoundingBox.hpp"
#include "libslic3r/CutUtils.hpp"
#include "libslic3r/Flow.hpp"
#include "libslic3r/Geometry.hpp"
#include "libslic3r/ParameterUtils.hpp"
#include "libslic3r/TriangleMesh.hpp"
#include "libslic3r/libslic3r.h"

#include <boost/nowide/fstream.hpp>
#include <nlohmann/json.hpp>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <iterator>
#include <stdexcept>
#include <utility>
#include <vector>

namespace pocketslicer::detail {

using namespace Slic3r;

namespace {

struct Test
{
    CalibrationKind kind;
    const char     *id;
    // The file in the models folder, and the name the desktop gives the object: that of the file it reads.
    const char     *file;
    const char     *object;
};

const Test TESTS[] = {
    {CalibrationKind::PressureAdvance, "pressure-advance", "tower_with_seam.mesh", "tower_with_seam.drc"},
    {CalibrationKind::Temperature, "temperature", "temperature_tower.mesh", "temperature_tower.drc"},
    {CalibrationKind::Retraction, "retraction", "retraction_tower.mesh", "retraction_tower.drc"},
    {CalibrationKind::FlowRatePass1, "flow-rate-1", "flowrate-test-pass1.3mf", ""},
    {CalibrationKind::FlowRatePass2, "flow-rate-2", "flowrate-test-pass2.3mf", ""},
};

const Test &test_of(CalibrationKind kind)
{
    for (const Test &test : TESTS)
        if (test.kind == kind)
            return test;
    throw std::runtime_error("Unknown calibration test");
}

// The largest pressure advance a range can end at.
constexpr double MAX_VALUE = 1000.;
// The pressure advance tower is 60 mm high and prints a millimetre for the start and for each step.
// With more steps the engine library squeezes them into thinner bands, and the value can no longer
// be read off the height.
constexpr double PRESSURE_ADVANCE_TOWER_STEPS = 59.;
// The retraction tower is 80.4 mm high: a base of 0.4 mm, then a millimetre for the start and for
// each step.
constexpr double RETRACTION_TOWER_STEPS = 79.;

bool is_flow_rate(CalibrationKind kind) { return kind == CalibrationKind::FlowRatePass1 || kind == CalibrationKind::FlowRatePass2; }

// The nozzle of the first extruder. PocketSlicer prints with one.
double nozzle_of(const DynamicPrintConfig &profile)
{
    const auto *diameters = profile.option<ConfigOptionFloats>("nozzle_diameter");
    return diameters != nullptr && !diameters->values.empty() ? diameters->values.front() : 0.4;
}

Vec2d bed_centre_of(const DynamicPrintConfig &profile)
{
    const auto *area = profile.option<ConfigOptionPoints>("printable_area");
    if (area == nullptr || area->values.empty())
        return Vec2d::Zero();
    return BoundingBoxf(area->values).center();
}

// Which of a setting's values belongs to an extruder: a profile can hold one per kind of extruder and
// nozzle. As update_speed_parameter and generate_max_speed_parameter_value find it (CalibUtils.cpp).
int value_index(const DynamicPrintConfig &profile, const std::string &key, size_t extruder)
{
    auto at = [extruder](const ConfigOptionEnumsGeneric *option) {
        if (option == nullptr || option->values.empty())
            return 0;
        return option->values[std::min(extruder, option->values.size() - 1)];
    };
    const int index = get_index_for_extruder_parameter(profile, key, int(extruder),
                                                       ExtruderType(at(profile.option<ConfigOptionEnumsGeneric>("extruder_type"))),
                                                       NozzleVolumeType(at(profile.option<ConfigOptionEnumsGeneric>("nozzle_volume_type"))));
    return std::max(index, 0);
}

size_t extruder_count(const DynamicPrintConfig &profile)
{
    const auto *diameters = profile.option<ConfigOptionFloats>("nozzle_diameter");
    return diameters != nullptr ? std::max<size_t>(1, diameters->values.size()) : 1;
}

double value_at(const DynamicPrintConfig &profile, const std::string &key, int index, double fallback)
{
    const auto *values = dynamic_cast<const ConfigOptionVector<double> *>(profile.option(key));
    if (values == nullptr || values->values.empty())
        return fallback;
    return values->get_at(size_t(index));
}

// The fastest a line of this size can be printed before the filament cannot be melted fast enough.
// Nothing when the profile has no usable size or limit.
std::optional<double> speed_limit(const DynamicPrintConfig &profile, float line_width, float layer_height, float nozzle, size_t extruder,
                                  double flow_factor)
{
    try {
        const Flow   flow(line_width, layer_height, nozzle);
        const double per_mm = flow.mm3_per_mm() * flow_factor;
        const double limit =
            value_at(profile, "filament_max_volumetric_speed", value_index(profile, "filament_max_volumetric_speed", extruder), 0.);
        if (!(per_mm > 0.) || !(limit > 0.))
            return std::nullopt;
        return limit / per_mm;
    } catch (const std::exception &) {
        return std::nullopt;
    }
}

// update_speed_parameter (CalibUtils.cpp): the wall speed becomes the fastest the filament allows.
void set_speed_to_limit(DynamicPrintConfig &profile, const std::string &key)
{
    auto *speeds = profile.option<ConfigOptionFloatsNullable>(key);
    if (speeds == nullptr)
        return;
    const float nozzle       = float(nozzle_of(profile));
    const float layer_height = float(profile.opt_float("layer_height"));
    float       line_width   = float(profile.get_abs_value("line_width", nozzle));
    if (line_width <= 0.)
        line_width = Flow::auto_extrusion_width(frPerimeter, nozzle);
    for (size_t extruder = 0; extruder < extruder_count(profile); ++extruder) {
        const std::optional<double> limit = speed_limit(profile, line_width, layer_height, nozzle, extruder, 1.);
        const int                   index = value_index(profile, key, extruder);
        if (limit && size_t(index) < speeds->values.size())
            speeds->values[size_t(index)] = *limit;
    }
}

// generate_max_speed_parameter_value (CalibUtils.cpp), for the tests that are not linear: the
// profile's speed, or the filament's limit where that is lower, in whole mm/s.
std::vector<double> flow_test_speeds(const DynamicPrintConfig &profile, const std::string &key, float line_width, float layer_height, int pass)
{
    const float  nozzle        = float(nozzle_of(profile));
    const auto  *volume_types  = profile.option<ConfigOptionEnumsGeneric>("nozzle_volume_type");
    const size_t per_extruder  = volume_types != nullptr ? std::max<size_t>(1, volume_types->values.size()) : 1;
    std::vector<double> out;
    for (size_t extruder = 0; extruder < extruder_count(profile); ++extruder) {
        const double own = value_at(profile, key, value_index(profile, key, extruder), 0.);
        const std::optional<double> limit = speed_limit(profile, line_width, layer_height, nozzle, extruder, pass == 1 ? 1.2 : 1.);
        const double speed = std::floor(limit ? std::min(own, *limit) : own);
        out.insert(out.end(), per_extruder, speed);
    }
    return out;
}

template <typename Option, typename Value> void set_every_value(DynamicPrintConfig &profile, const std::string &key, Value value)
{
    if (auto *option = profile.option<Option>(key))
        for (auto &held : option->values)
            held = value;
}

// The layer height of the retraction tower (Plater::calib_retraction).
float retraction_layer_height(const DynamicPrintConfig &profile)
{
    const float nozzle = float(nozzle_of(profile));
    if (nozzle <= 0.1f)
        return 0.05f;
    if (nozzle <= 0.2f)
        return 0.1f;
    return 0.2f;
}

// The layer heights of the flow rate test (adjust_settings_for_flowrate_calib).
struct FlowLayers
{
    float  nozzle;
    double layer;
    double first;
};

FlowLayers flow_layers(const DynamicPrintConfig &profile)
{
    FlowLayers out;
    out.nozzle = float(nozzle_of(profile));
    out.layer  = out.nozzle / 2.0;
    out.first  = std::max(profile.opt_float("initial_layer_print_height"), out.layer);
    return out;
}

// The speeds the flow rate tiles print their solid infill and their top with
// (adjust_settings_for_flowrate_calib): they are written into the tiles themselves.
struct FlowSpeeds
{
    std::vector<double> solid;
    std::vector<double> top;
};

FlowSpeeds flow_speeds(const DynamicPrintConfig &profile, int pass)
{
    const FlowLayers layers     = flow_layers(profile);
    const float      line_width = layers.nozzle * 1.2f;
    return {flow_test_speeds(profile, "internal_solid_infill_speed", line_width, float(layers.layer), pass),
            flow_test_speeds(profile, "top_surface_speed", line_width, float(layers.layer), pass)};
}

int flow_pass(CalibrationKind kind) { return kind == CalibrationKind::FlowRatePass1 ? 1 : 2; }

// Plater::cut_horizontal and Plater::apply_cut_object_to_model: the first object becomes the part
// of it under or over a level plane.
void cut_first_object(Model &model, double z, ModelObjectCutAttribute keep)
{
    const ModelObject *object          = model.objects.front();
    const Vec3d        instance_offset = object->instances.front()->get_offset();
    Cut                cut(object, 0, Geometry::translation_transform(z * Vec3d::UnitZ() - instance_offset), keep);
    const ModelObjectPtrs &pieces = cut.perform_with_plane();
    if (pieces.empty())
        throw std::runtime_error("The calibration model could not be cut to the range");
    model.delete_object(size_t(0));
    for (const ModelObject *piece : pieces) {
        ModelObject *added = model.add_object(*piece);
        added->sort_volumes(true);
        added->ensure_on_bed();
    }
}

// What the desktop does with a model file it adds to an empty plate: one copy, in the middle of the bed, on it.
void place_like_a_loaded_file(Model &model, const DynamicPrintConfig &profile)
{
    model.add_default_instances();
    model.center_instances_around_point(bed_centre_of(profile));
    for (ModelObject *object : model.objects)
        object->ensure_on_bed();
}

Model tower(const Calibration &calibration, const DynamicPrintConfig &profile, const std::string &dir)
{
    const Test             &test = test_of(calibration.kind);
    boost::nowide::ifstream in(dir + "/" + test.file, std::ios::binary);
    if (!in)
        throw std::runtime_error(std::string("The calibration model is missing: ") + test.file);
    Model        model;
    ModelObject *object = model.add_object(test.object, test.object, read_tower_mesh(in));
    // As a model file loaded by the engine: no settings of its own, not even the first filament.
    object->config.reset();
    place_like_a_loaded_file(model, profile);
    return model;
}

// Plater::_calib_pa_tower
Model pressure_advance_tower(const Calibration &c, const DynamicPrintConfig &profile, const std::string &dir)
{
    Model model = tower(c, profile, dir);
    auto &own   = model.objects.front()->config;
    own.set_key_value("alternate_extra_wall", new ConfigOptionBool(false));
    own.set_key_value("seam_position", new ConfigOptionEnum<SeamPosition>(spRear));
    own.set_key_value("wall_loops", new ConfigOptionInt(2));
    own.set_key_value("top_shell_layers", new ConfigOptionInt(0));
    own.set_key_value("bottom_shell_layers", new ConfigOptionInt(0));
    own.set_key_value("sparse_infill_density", new ConfigOptionPercent(0));
    own.set_key_value("brim_type", new ConfigOptionEnum<BrimType>(btEar));
    own.set_key_value("brim_object_gap", new ConfigOptionFloat(.0f));
    own.set_key_value("brim_ears_max_angle", new ConfigOptionFloat(135.f));
    own.set_key_value("brim_width", new ConfigOptionFloat(6.f));
    own.set_key_value("seam_slope_type", new ConfigOptionEnum<SeamScarfType>(SeamScarfType::None));

    // One millimetre of height for each step.
    const double new_height = std::ceil((c.end - c.start) / c.step) + 1;
    if (new_height < model.objects.front()->bounding_box_exact().size().z())
        cut_first_object(model, new_height, ModelObjectCutAttribute::KeepLower);
    return model;
}

// Plater::calib_temp. The tower has a block of 10 mm for every 5 °C from 500 °C down, the hottest at the bottom.
Model temperature_tower(const Calibration &c, const DynamicPrintConfig &profile, const std::string &dir)
{
    constexpr double base_nozzle  = 0.4;
    constexpr double block_height = 10.0;
    constexpr int    temp_step    = 5;

    Model  model  = tower(c, profile, dir);
    double nozzle = nozzle_of(profile);
    if (nozzle <= 0.0)
        nozzle = base_nozzle;
    const double nozzle_scale = nozzle / base_nozzle;

    auto block_count = std::lround((500 - c.end) / temp_step + 1);
    if (block_count > 0) {
        const double new_height = block_count * block_height - EPSILON;
        if (new_height < model.objects.front()->bounding_box_exact().size().z())
            cut_first_object(model, new_height, ModelObjectCutAttribute::KeepLower);
    }
    block_count = std::lround((500 - c.start) / temp_step);
    if (block_count > 0) {
        const double new_height = block_count * block_height + EPSILON;
        if (new_height < model.objects.front()->bounding_box_exact().size().z())
            cut_first_object(model, new_height, ModelObjectCutAttribute::KeepUpper);
    }

    // The tower is drawn for a 0.4 mm nozzle and is printed larger or smaller for another.
    ModelObject *object = model.objects.front();
    if (std::abs(nozzle_scale - 1.0) > EPSILON)
        object->scale(nozzle_scale, nozzle_scale, nozzle_scale);
    object->ensure_on_bed();

    auto &own = object->config;
    own.set_key_value("layer_height", new ConfigOptionFloat(nozzle / 2));
    own.set_key_value("brim_type", new ConfigOptionEnum<BrimType>(btOuterOnly));
    own.set_key_value("brim_width", new ConfigOptionFloat(5.0));
    own.set_key_value("brim_object_gap", new ConfigOptionFloat(0.0));
    own.set_key_value("alternate_extra_wall", new ConfigOptionBool(false));
    own.set_key_value("seam_slope_type", new ConfigOptionEnum<SeamScarfType>(SeamScarfType::None));
    own.set_key_value("overhang_reverse", new ConfigOptionBool(false));
    own.set_key_value("precise_z_height", new ConfigOptionBool(false));
    return model;
}

// Plater::calib_retraction. The length grows by one step for each millimetre above the base.
Model retraction_tower(const Calibration &c, const DynamicPrintConfig &profile, const std::string &dir)
{
    Model       model        = tower(c, profile, dir);
    const float layer_height = retraction_layer_height(profile);
    auto       &own          = model.objects.front()->config;
    own.set_key_value("wall_loops", new ConfigOptionInt(2));
    own.set_key_value("top_shell_layers", new ConfigOptionInt(0));
    own.set_key_value("bottom_shell_layers", new ConfigOptionInt(3));
    own.set_key_value("sparse_infill_density", new ConfigOptionPercent(0));
    own.set_key_value("layer_height", new ConfigOptionFloat(layer_height));
    own.set_key_value("alternate_extra_wall", new ConfigOptionBool(false));
    own.set_key_value("seam_position", new ConfigOptionEnum<SeamPosition>(spAligned));
    own.set_key_value("wall_sequence", new ConfigOptionEnum<WallSequence>(WallSequence::InnerOuter));
    own.set_key_value("overhang_reverse", new ConfigOptionBool(false));
    own.set_key_value("precise_z_height", new ConfigOptionBool(false));
    own.set_key_value("seam_slope_type", new ConfigOptionEnum<SeamScarfType>(SeamScarfType::None));

    const double height = 1.0 + 0.4 + ((c.end - c.start)) / c.step - EPSILON;
    if (height < model.objects.front()->bounding_box_exact().size().z())
        cut_first_object(model, height, ModelObjectCutAttribute::KeepLower);
    return model;
}

// Plater::calib_flowrate and adjust_settings_for_flowrate_calib, for the tests that are not linear.
// One tile for each flow ratio; the tile's name holds how far it is from the profile's, in percent.
Model flow_rate_tiles(const Calibration &c, const DynamicPrintConfig &profile, const std::string &dir,
                      const std::function<Model(const std::string &path)> &read_3mf)
{
    Model model = read_3mf(dir + "/" + test_of(c.kind).file);
    if (model.objects.empty())
        throw std::runtime_error("The calibration model holds no objects");
    place_like_a_loaded_file(model, profile);

    const FlowLayers layers   = flow_layers(profile);
    const float      xy_scale = layers.nozzle / 0.6;
    const float      z_scale  = (layers.first + 9 * layers.layer) / 2;

    // The desktop scales the tiles together, about the middle of the box around them all
    // (Selection::scale_and_translate), then sets each one down on the bed (GLCanvas3D::do_scale).
    const Vec3d   scale = xy_scale > 1.2 ? Vec3d(xy_scale, xy_scale, z_scale) : Vec3d(1, 1, z_scale);
    BoundingBoxf3 all;
    for (const ModelObject *object : model.objects)
        for (size_t i = 0; i < object->instances.size(); ++i)
            all.merge(object->instance_bounding_box(i));
    const Vec3d       pivot     = all.center();
    const Transform3d transform = Geometry::translation_transform(Vec3d::Zero()) * Geometry::scale_transform(scale);
    const Transform3d about     = Geometry::translation_transform(pivot) * transform * Geometry::translation_transform(-pivot);
    for (ModelObject *object : model.objects) {
        for (ModelInstance *instance : object->instances)
            instance->set_transformation(Geometry::Transformation(about * instance->get_transformation().get_matrix()));
        object->invalidate_bounding_box();
        for (size_t i = 0; i < object->instances.size(); ++i)
            if (const double shift_z = object->get_instance_min_z(i); shift_z != 0.)
                object->translate_instance(i, Vec3d(0.0, 0.0, -shift_z));
    }

    const float      infill_line_width = layers.nozzle * 1.2f;
    const FlowSpeeds speeds            = flow_speeds(profile, flow_pass(c.kind));

    for (ModelObject *object : model.objects) {
        object->ensure_on_bed();
        auto &own = object->config;
        own.set_key_value("wall_loops", new ConfigOptionInt(1));
        own.set_key_value("only_one_wall_top", new ConfigOptionBool(true));
        own.set_key_value("thick_internal_bridges", new ConfigOptionBool(false));
        own.set_key_value("enable_extra_bridge_layer", new ConfigOptionEnum<EnableExtraBridgeLayer>(eblDisabled));
        own.set_key_value("internal_bridge_density", new ConfigOptionPercent(100));
        own.set_key_value("sparse_infill_density", new ConfigOptionPercent(35));
        own.set_key_value("min_width_top_surface", new ConfigOptionFloatOrPercent(100, true));
        own.set_key_value("bottom_shell_layers", new ConfigOptionInt(2));
        own.set_key_value("top_shell_layers", new ConfigOptionInt(5));
        own.set_key_value("top_shell_thickness", new ConfigOptionFloat(0));
        own.set_key_value("bottom_shell_thickness", new ConfigOptionFloat(0));
        own.set_key_value("detect_thin_wall", new ConfigOptionBool(true));
        own.set_key_value("filter_out_gap_fill", new ConfigOptionFloat(0));
        own.set_key_value("sparse_infill_pattern", new ConfigOptionEnum<InfillPattern>(ipRectilinear));
        own.set_key_value("top_surface_line_width", new ConfigOptionFloatOrPercent(infill_line_width, false));
        own.set_key_value("internal_solid_infill_line_width", new ConfigOptionFloatOrPercent(infill_line_width, false));
        // The pattern the desktop's dialog starts with.
        own.set_key_value("top_surface_pattern", new ConfigOptionEnum<InfillPattern>(ipArchimedeanChords));
        own.set_key_value("top_solid_infill_flow_ratio", new ConfigOptionFloatsNullable(size_t(1), 1.0f));
        own.set_key_value("infill_direction", new ConfigOptionFloat(45));
        own.set_key_value("solid_infill_direction", new ConfigOptionFloat(135));
        own.set_key_value("center_of_surface_pattern", new ConfigOptionEnum<CenterOfSurfacePattern>(CenterOfSurfacePattern::Each_Surface));
        own.set_key_value("separated_infills", new ConfigOptionBool(false));
        own.set_key_value("align_infill_direction_to_model", new ConfigOptionBool(true));
        own.set_key_value("ironing_type", new ConfigOptionEnum<IroningType>(IroningType::NoIroning));
        own.set_key_value("internal_solid_infill_speed", new ConfigOptionFloatsNullable(speeds.solid));
        own.set_key_value("top_surface_speed", new ConfigOptionFloatsNullable(speeds.top));
        own.set_key_value("seam_slope_type", new ConfigOptionEnum<SeamScarfType>(SeamScarfType::None));
        own.set_key_value("gap_fill_target", new ConfigOptionEnum<GapFillTarget>(GapFillTarget::gftNowhere));
        own.set_key_value("calib_flowrate_topinfill_special_order", new ConfigOptionBool(true));
        own.set_key_value("top_surface_fill_order", new ConfigOptionEnum<SurfaceFillOrder>(SurfaceFillOrder::Default));

        // "flowrate_m5" is 5 % under the profile's flow ratio, "flowrate_10" 10 % over it.
        std::string text = object->name.size() > 9 ? object->name.substr(9) : std::string();
        if (!text.empty() && text[0] == 'm')
            text[0] = '-';
        float       modifier = 1.0f;
        char       *end      = nullptr;
        const float parsed   = std::strtof(text.c_str(), &end);
        if (!text.empty() && end != text.c_str())
            modifier = parsed;
        own.set_key_value("print_flow_ratio", new ConfigOptionFloat(1.0f + modifier / 100.f));
    }
    return model;
}

uint32_t read_u32(const unsigned char *at) { return uint32_t(at[0]) | uint32_t(at[1]) << 8 | uint32_t(at[2]) << 16 | uint32_t(at[3]) << 24; }

float read_f32(const unsigned char *at)
{
    const uint32_t bits = read_u32(at);
    float          out;
    std::memcpy(&out, &bits, sizeof(out));
    return out;
}

}

const char *test_id(CalibrationKind kind) { return test_of(kind).id; }

std::optional<CalibrationKind> test_kind(const std::string &id)
{
    for (const Test &test : TESTS)
        if (id == test.id)
            return test.kind;
    return std::nullopt;
}

std::string check_calibration(const Calibration &c)
{
    if (is_flow_rate(c.kind))
        return {};
    if (!std::isfinite(c.start) || !std::isfinite(c.end) || !std::isfinite(c.step))
        return "The range is not a number";
    switch (c.kind) {
    case CalibrationKind::PressureAdvance:
        // PA_Calibration_Dlg::on_start
        if (c.start < 0 || c.step < 10 * EPSILON || c.end < c.start + c.step)
            return "Pressure advance: the start must be 0 or more, the step 0.001 or more, and the end at least one step above the start";
        // Not from the desktop, whose dialog takes any size: the engine library counts the steps in
        // a whole number without looking whether they fit one, and prints more steps than the tower
        // has millimetres in bands of another height.
        if (c.end > MAX_VALUE)
            return "Pressure advance: the end can be 1000 at most";
        if ((c.end - c.start) / c.step > PRESSURE_ADVANCE_TOWER_STEPS + EPSILON)
            return "Pressure advance: the tower has room for 59 steps. Choose a larger step or a shorter range";
        break;
    case CalibrationKind::Temperature:
        // Temp_Calibration_Dlg::on_start; the dialog's fields round to 5 °C.
        if (c.start > 500 || c.end < 155 || c.end > c.start - 5)
            return "Temperature: the start can be 500 °C at most, the end 155 °C at least, and the start at least 5 °C above the end";
        if (std::fmod(c.start, 5.) != 0. || std::fmod(c.end, 5.) != 0.)
            return "Temperature: the tower has a block for every 5 °C, so the start and the end must be multiples of 5";
        break;
    case CalibrationKind::Retraction:
        // Retraction_Test_Dlg::on_start
        if (c.start < 0 || c.step <= 0 || c.end < c.start + c.step)
            return "Retraction: the start must be 0 or more, the step more than 0, and the end at least one step above the start";
        // Not from the desktop either, which prints the tower as far as it goes and leaves the rest
        // of the range out without a word.
        if ((c.end - c.start) / c.step > RETRACTION_TOWER_STEPS + EPSILON)
            return "Retraction: the tower has room for 79 steps. Choose a larger step or a shorter range";
        break;
    default: break;
    }
    return {};
}

Calibration parse_calibration(const std::string &text)
{
    const nlohmann::json json = nlohmann::json::parse(text, nullptr, false);
    if (!json.is_object() || !json.contains("test") || !json["test"].is_string())
        throw std::runtime_error("Not a calibration file");
    const std::optional<CalibrationKind> kind = test_kind(json["test"].get<std::string>());
    if (!kind)
        throw std::runtime_error("Unknown calibration test: " + json["test"].get<std::string>());
    Calibration out;
    out.kind = *kind;
    auto number = [&json](const char *key) {
        const auto found = json.find(key);
        if (found == json.end())
            return 0.;
        if (!found->is_number())
            throw std::runtime_error(std::string("The calibration file's ") + key + " is not a number");
        return found->get<double>();
    };
    out.start = number("start");
    out.end   = number("end");
    out.step  = number("step");
    return out;
}

std::string write_calibration(const Calibration &c)
{
    nlohmann::json json;
    json["test"] = test_id(c.kind);
    if (!is_flow_rate(c.kind)) {
        json["start"] = c.start;
        json["end"]   = c.end;
        json["step"]  = c.step;
    }
    return json.dump();
}

bool CalibrationShape::operator==(const CalibrationShape &other) const
{
    return calibration.kind == other.calibration.kind && calibration.start == other.calibration.start && calibration.end == other.calibration.end &&
           calibration.step == other.calibration.step && nozzle == other.nozzle && first_layer == other.first_layer && bed_x == other.bed_x &&
           bed_y == other.bed_y && speeds == other.speeds;
}

CalibrationShape calibration_shape(const Calibration &c, const DynamicPrintConfig &profile)
{
    CalibrationShape out;
    out.calibration = c;
    out.nozzle      = nozzle_of(profile);
    // Only the flow rate tiles are as high as a number of layers.
    out.first_layer = is_flow_rate(c.kind) ? profile.opt_float("initial_layer_print_height") : 0.;
    const Vec2d bed = bed_centre_of(profile);
    out.bed_x       = bed.x();
    out.bed_y       = bed.y();
    if (is_flow_rate(c.kind)) {
        // The tiles carry their speeds themselves, so a speed set after they were made must make them again.
        const FlowSpeeds speeds = flow_speeds(profile, flow_pass(c.kind));
        out.speeds              = speeds.solid;
        out.speeds.insert(out.speeds.end(), speeds.top.begin(), speeds.top.end());
    }
    return out;
}

void apply_calibration_settings(const Calibration &c, DynamicPrintConfig &profile)
{
    switch (c.kind) {
    case CalibrationKind::PressureAdvance:
        // Plater::calib_pa and Plater::_calib_pa_tower
        profile.set_key_value("overhang_reverse", new ConfigOptionBool(false));
        profile.set_key_value("precise_z_height", new ConfigOptionBool(false));
        profile.set_key_value("wipe_inward", new ConfigOptionBool(false));
        profile.set_key_value("resonance_avoidance", new ConfigOptionBool(false));
        profile.set_key_value("enable_wrapping_detection", new ConfigOptionBool(false));
        profile.set_key_value("slow_down_layer_time", new ConfigOptionFloats{1.0f});
        set_speed_to_limit(profile, "outer_wall_speed");
        set_speed_to_limit(profile, "inner_wall_speed");
        profile.set_key_value("max_volumetric_extrusion_rate_slope", new ConfigOptionFloat(0));
        break;
    case CalibrationKind::Temperature: {
        // Plater::calib_temp
        const double nozzle = nozzle_of(profile) > 0. ? nozzle_of(profile) : 0.4;
        profile.set_key_value("resonance_avoidance", new ConfigOptionBool(false));
        set_every_value<ConfigOptionInts>(profile, "nozzle_temperature_initial_layer", int(std::lround(c.start)));
        set_every_value<ConfigOptionInts>(profile, "nozzle_temperature", int(std::lround(c.start)));
        profile.set_key_value("enable_wrapping_detection", new ConfigOptionBool(false));
        profile.set_key_value("initial_layer_print_height", new ConfigOptionFloat(nozzle / 2));
        break;
    }
    case CalibrationKind::Retraction: {
        // Plater::calib_retraction
        const float layer_height = retraction_layer_height(profile);
        profile.set_key_value("enable_wrapping_detection", new ConfigOptionBool(false));
        profile.set_key_value("wipe_inward", new ConfigOptionBool(false));
        if (auto *highest = profile.option<ConfigOptionFloats>("max_layer_height"))
            for (double &value : highest->values)
                if (value < layer_height)
                    value = layer_height;
        profile.set_key_value("resonance_avoidance", new ConfigOptionBool(false));
        profile.set_key_value("use_firmware_retraction", new ConfigOptionBool(false));
        profile.set_key_value("initial_layer_print_height", new ConfigOptionFloat(layer_height));
        break;
    }
    case CalibrationKind::FlowRatePass1:
    case CalibrationKind::FlowRatePass2: {
        // adjust_settings_for_flowrate_calib and Plater::calib_flowrate
        const FlowLayers layers = flow_layers(profile);
        profile.set_key_value("max_volumetric_extrusion_rate_slope", new ConfigOptionFloat(0));
        profile.set_key_value("layer_height", new ConfigOptionFloat(layers.layer));
        profile.set_key_value("alternate_extra_wall", new ConfigOptionBool(false));
        profile.set_key_value("initial_layer_print_height", new ConfigOptionFloat(layers.first));
        profile.set_key_value("reduce_crossing_wall", new ConfigOptionBool(true));
        profile.set_key_value("enable_wrapping_detection", new ConfigOptionBool(false));
        profile.set_key_value("resonance_avoidance", new ConfigOptionBool(false));
        // Not from the desktop, which leaves the print sequence alone and then refuses to slice the
        // tiles one after the other: they stand closer together than any print head allows.
        profile.set_key_value("print_sequence", new ConfigOptionEnum<PrintSequence>(PrintSequence::ByLayer));
        break;
    }
    }
}

Model build_calibration_model(const Calibration &c, const DynamicPrintConfig &profile, const std::string &dir,
                              const std::function<Model(const std::string &path)> &read_3mf)
{
    switch (c.kind) {
    case CalibrationKind::PressureAdvance: return pressure_advance_tower(c, profile, dir);
    case CalibrationKind::Temperature: return temperature_tower(c, profile, dir);
    case CalibrationKind::Retraction: return retraction_tower(c, profile, dir);
    case CalibrationKind::FlowRatePass1:
    case CalibrationKind::FlowRatePass2: return flow_rate_tiles(c, profile, dir, read_3mf);
    }
    throw std::runtime_error("Unknown calibration test");
}

Calib_Params calibration_params(const Calibration &c)
{
    Calib_Params params;
    switch (c.kind) {
    case CalibrationKind::PressureAdvance:
        params.mode  = CalibMode::Calib_PA_Tower;
        params.start = c.start;
        params.end   = c.end;
        params.step  = c.step;
        break;
    case CalibrationKind::Temperature:
        // The step is the tower's own: 5 °C a block.
        params.mode  = CalibMode::Calib_Temp_Tower;
        params.start = c.start;
        params.end   = c.end;
        break;
    case CalibrationKind::Retraction:
        params.mode  = CalibMode::Calib_Retraction_tower;
        params.start = c.start;
        params.end   = c.end;
        params.step  = c.step;
        break;
    // The flow rate test is in the tiles' own settings; the slice is an ordinary one.
    case CalibrationKind::FlowRatePass1:
    case CalibrationKind::FlowRatePass2: break;
    }
    return params;
}

TriangleMesh read_tower_mesh(std::istream &in)
{
    static const char     MAGIC[]      = "PSMESH1\n";
    constexpr size_t      HEADER       = 16;
    constexpr uint32_t    MAX_VERTICES = 2'000'000;
    constexpr uint32_t    MAX_FACES    = 4'000'000;
    constexpr size_t      MAX_BYTES    = HEADER + size_t(MAX_VERTICES) * 12 + size_t(MAX_FACES) * 12;

    std::string data;
    {
        char   buffer[65536];
        while (in.read(buffer, sizeof(buffer)) || in.gcount() > 0) {
            data.append(buffer, size_t(in.gcount()));
            if (data.size() > MAX_BYTES)
                throw std::runtime_error("The calibration model is too large");
        }
    }
    const auto *bytes = reinterpret_cast<const unsigned char *>(data.data());
    if (data.size() < HEADER || std::memcmp(bytes, MAGIC, 8) != 0)
        throw std::runtime_error("Not a calibration model");
    const uint32_t vertices = read_u32(bytes + 8);
    const uint32_t faces    = read_u32(bytes + 12);
    if (vertices < 3 || faces < 1 || vertices > MAX_VERTICES || faces > MAX_FACES ||
        data.size() != HEADER + size_t(vertices) * 12 + size_t(faces) * 12)
        throw std::runtime_error("The calibration model is damaged");

    indexed_triangle_set its;
    its.vertices.reserve(vertices);
    const unsigned char *at = bytes + HEADER;
    for (uint32_t i = 0; i < vertices; ++i, at += 12) {
        const float x = read_f32(at), y = read_f32(at + 4), z = read_f32(at + 8);
        if (!std::isfinite(x) || !std::isfinite(y) || !std::isfinite(z))
            throw std::runtime_error("The calibration model is damaged");
        its.vertices.emplace_back(x, y, z);
    }
    its.indices.reserve(faces);
    for (uint32_t i = 0; i < faces; ++i, at += 12) {
        const uint32_t a = read_u32(at), b = read_u32(at + 4), c = read_u32(at + 8);
        if (a >= vertices || b >= vertices || c >= vertices)
            throw std::runtime_error("The calibration model is damaged");
        its.indices.emplace_back(int(a), int(b), int(c));
    }
    // From here on as OrcaSlicer's reader of the models' own format (load_drc).
    TriangleMesh mesh(std::move(its));
    if (mesh.volume() < 0)
        mesh.flip_triangles();
    return mesh;
}

}
