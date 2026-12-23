#include "step_input.h"

#include "libslic3r/Format/STEP.hpp"
#include "libslic3r/Model.hpp"

#include <algorithm>
#include <cstring>
#include <istream>
#include <stdexcept>

namespace pocketslicer::detail {

bool starts_as_step(std::istream &in)
{
    // A byte order mark, then white space, then the signature: 64 bytes hold any sensible start.
    char         buffer[64];
    in.read(buffer, sizeof(buffer));
    const size_t got = size_t(in.gcount());
    size_t       at  = 0;
    if (got >= 3 && std::memcmp(buffer, "\xEF\xBB\xBF", 3) == 0)
        at = 3;
    while (at < got && (buffer[at] == ' ' || buffer[at] == '\t' || buffer[at] == '\r' || buffer[at] == '\n'))
        ++at;
    const size_t length = std::strlen(STEP_SIGNATURE);
    return got - at >= length && std::memcmp(buffer + at, STEP_SIGNATURE, length) == 0;
}

namespace {

// Where each of the reader's stages lies between 0 and 100: the split of the desktop's progress
// window (Plater::load_files), stretched to start at 0.
constexpr int STAGE_START[Slic3r::LOAD_STEP_STAGE_NUM + 1] = {0, 30, 60, 100};

}

bool read_step(const std::string &path, const std::function<void(int percent)> &progress, const std::atomic<bool> &cancel,
               Slic3r::Model &model, int &left_out)
{
    bool          stopped  = false;
    int           reported = -1;
    Slic3r::Model read;
    auto          step = [&](int stage, int current, int total, bool &stop) {
        if (cancel.load()) {
            stop    = true;
            stopped = true;
            return;
        }
        if (!progress || stage < 0 || stage >= Slic3r::LOAD_STEP_STAGE_NUM)
            return;
        const double done    = total > 0 ? std::clamp(double(current) / double(total), 0., 1.) : 0.;
        const int    percent = STAGE_START[stage] + int(done * (STAGE_START[stage + 1] - STAGE_START[stage]));
        // Never backwards: the reader counts each stage in its own way.
        if (percent > reported) {
            reported = percent;
            progress(percent);
        }
    };
    // A reading always says that it started and that it ended, however short it was.
    if (progress)
        progress(0);
    reported = 0;
    try {
        read = Slic3r::Model::read_from_step(path, Slic3r::LoadStrategy::LoadModel | Slic3r::LoadStrategy::AddDefaultInstances, step,
                                             nullptr, nullptr, STEP_LINEAR_DEFLECTION, STEP_ANGLE_DEFLECTION, false);
    } catch (const std::bad_alloc &) {
        throw;
    } catch (const std::exception &e) {
        if (stopped || cancel.load())
            return false;
        // The reader's own two reasons, in words that fit a phone.
        const std::string reason = e.what();
        if (reason.find("Meshing") != std::string::npos)
            throw std::runtime_error("The STEP file holds no solid that can be made into a mesh");
        throw std::runtime_error("The STEP file could not be read. It may be damaged or not a STEP file");
    } catch (...) {
        // The CAD kernel's own failures are not all std::exception.
        throw std::runtime_error("The STEP file could not be read. It may be damaged or not a STEP file");
    }
    // The reader looks for a stop only a few times a second: a small file is read before it looks.
    // It also hands back nothing, without a reason, when it was stopped.
    if (stopped || cancel.load())
        return false;
    // What is left of a damaged solid can be a triangle or two. That is no part: a closed shape has
    // at least four, and libslic3r takes a part of one triangle to have a hull that it has not.
    int scraps = 0;
    for (Slic3r::ModelObject *object : read.objects)
        for (size_t i = object->volumes.size(); i-- > 0;)
            if (object->volumes[i]->mesh().facets_count() < STEP_FEWEST_TRIANGLES) {
                object->delete_volume(i);
                ++scraps;
            }
    for (size_t i = read.objects.size(); i-- > 0;)
        if (read.objects[i]->volumes.empty())
            read.delete_object(i);
    if (read.objects.empty())
        throw std::runtime_error("The STEP file holds no solid that can be made into a mesh");
    if (progress && reported < 100)
        progress(100);
    model    = std::move(read);
    left_out = scraps;
    return true;
}

}
