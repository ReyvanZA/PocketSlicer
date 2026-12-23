#pragma once

#include "pocketslicer/engine.h"

#include "libslic3r/Model.hpp"
#include "libslic3r/PrintConfig.hpp"
#include "libslic3r/calib.hpp"

#include <functional>
#include <istream>
#include <optional>
#include <string>

// The calibration prints of OrcaSlicer's Calibration menu.
//
// The engine library only holds what happens while such a print is written (the value that changes
// with the height). Everything before that is in the desktop program's own window code
// (src/slic3r/GUI/Plater.cpp: calib_pa, calib_temp, calib_retraction, calib_flowrate): it loads the
// test model, cuts it to the range, and changes settings of the profile and of the model. This
// file does the same steps in the same order, with the same number types, so that the print is
// the one the desktop makes. Each function names the desktop function it follows.
namespace pocketslicer::detail {

// The name a test has on the command line, in the app and in a calibration file.
const char                    *test_id(CalibrationKind kind);
std::optional<CalibrationKind> test_kind(const std::string &id);

// What the desktop's dialog refuses, in words; empty when the values can be printed.
std::string check_calibration(const Calibration &calibration);

// Reads the text of a calibration file: {"test":"temperature","start":230,"end":190,"step":5}.
// Throws std::runtime_error with what is wrong.
Calibration parse_calibration(const std::string &text);
std::string write_calibration(const Calibration &calibration);

// What of the profile the test model is made from. The model is made again when this changes.
struct CalibrationShape
{
    Calibration calibration;
    double      nozzle      = 0.;
    double      first_layer = 0.;
    double      bed_x       = 0.;
    double      bed_y       = 0.;
    // The flow rate tiles' own speeds: solid infill, then top surface, for each extruder.
    std::vector<double> speeds;

    bool operator==(const CalibrationShape &other) const;
};

// `profile` is, here and below, the profile with the user's changes and without the test's own.
CalibrationShape calibration_shape(const Calibration &calibration, const Slic3r::DynamicPrintConfig &profile);

// The settings the test changes for the whole print, written over the profile's.
void apply_calibration_settings(const Calibration &calibration, Slic3r::DynamicPrintConfig &profile);

// The test model on the bed, cut to the range, with the settings the test gives its objects.
// `dir` holds the models (engine/resources/calib); `read_3mf` reads a 3MF as the engine does.
// Throws std::runtime_error when a model cannot be read.
Slic3r::Model build_calibration_model(const Calibration &calibration, const Slic3r::DynamicPrintConfig &profile, const std::string &dir,
                                      const std::function<Slic3r::Model(const std::string &path)> &read_3mf);

// What the engine library is told for the slice.
Slic3r::Calib_Params calibration_params(const Calibration &calibration);

// A tower model as engine/resources/calib holds it. Throws std::runtime_error.
Slic3r::TriangleMesh read_tower_mesh(std::istream &in);

}
