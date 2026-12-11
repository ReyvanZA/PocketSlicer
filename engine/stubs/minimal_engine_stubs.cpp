// Replacements for the libslic3r sources that SLIC3R_MINIMAL_ENGINE leaves out
// (they need OCCT, OpenCV, Assimp or Draco). PocketSlicer v1 reads STL and 3MF
// only, so every importer here reports failure and nothing else is reachable.
#include "libslic3r/Format/AssimpImport.hpp"
#include "libslic3r/Format/DRC.hpp"
#include "libslic3r/Format/STEP.hpp"
#include "libslic3r/Format/svg.hpp"
#include "libslic3r/TexturePainting.hpp"

#include <boost/log/trivial.hpp>

namespace Slic3r {

namespace {
bool unsupported(const char *what)
{
    BOOST_LOG_TRIVIAL(error) << what << " is not supported in this build";
    return false;
}
} // namespace

// STEP (OCCT). load_step() is declared upstream but never defined, so it has no stub.
bool StepPreProcessor::preprocess(const char *, std::string &) { return unsupported("STEP import"); }
bool StepPreProcessor::isUtf8File(const char *) { return false; }
bool StepPreProcessor::isUtf8(const std::string) { return false; }
bool StepPreProcessor::isGBK(const std::string) { return false; }
int  StepPreProcessor::preNum(const unsigned char) { return 0; }

Step::Step(boost::filesystem::path path, ImportStepProgressFn stepFn, StepIsUtf8Fn isUtf8Fn)
    : m_path(path.string()), m_stepFn(std::move(stepFn)), m_utf8Fn(std::move(isUtf8Fn))
{}
Step::Step(std::string path, ImportStepProgressFn stepFn, StepIsUtf8Fn isUtf8Fn)
    : m_path(std::move(path)), m_stepFn(std::move(stepFn)), m_utf8Fn(std::move(isUtf8Fn))
{}
Step::~Step() = default;
Step::Step_Status Step::load()
{
    unsupported("STEP import");
    return Step_Status::LOAD_ERROR;
}
unsigned int Step::get_triangle_num(double, double) { return 0; }
unsigned int Step::get_triangle_num_tbb(double, double) { return 0; }
void         Step::clean_mesh_data() {}
Step::Step_Status Step::mesh(Model *, bool &, bool, double, double) { return Step_Status::MESH_ERROR; }
void         Step::update_process(int, int, int, bool &) {}

// SVG (OCCT)
bool load_svg(const char *, Model *, std::string &message)
{
    message = "SVG import is not supported in this build";
    return unsupported("SVG import");
}

// Draco
bool load_drc(const char *, TriangleMesh *) { return unsupported("DRC import"); }
bool load_drc(const char *, Model *, const char *) { return unsupported("DRC import"); }
bool store_drc(const char *, TriangleMesh *, int, int) { return unsupported("DRC export"); }
bool store_drc(const char *, ModelObject *, int, int) { return unsupported("DRC export"); }
bool store_drc(const char *, Model *, int, int) { return unsupported("DRC export"); }

// Assimp
bool load_assimp_textured_model(const std::string &, TexturedMesh &, std::string *error_message)
{
    if (error_message)
        *error_message = "Textured model import is not supported in this build";
    return unsupported("Textured model import");
}

// Texture painting (OpenCV)
bool texture_to_painting(const TexturedMesh &, PaintedMesh &, const TexturePaintingSettings &,
                         PaintProgressCallback, PaintCancelCallback)
{
    return unsupported("Texture painting");
}
bool face_colors_to_painting(const TexturedMesh &, PaintedMesh &, const TexturePaintingSettings &,
                             PaintProgressCallback, PaintCancelCallback)
{
    return unsupported("Texture painting");
}
std::vector<FilamentMatch> match_clusters_to_filaments(const std::vector<std::array<std::size_t, 3>> &,
                                                       const std::vector<std::array<float, 4>> &,
                                                       const std::vector<std::string> &)
{
    return {};
}
double compute_delta_e(const std::array<std::size_t, 3> &, const std::array<float, 4> &) { return 0.0; }
bool apply_painted_mesh_to_volume(const PaintedMesh &, const std::vector<FilamentMatch> &, ModelVolume &)
{
    return unsupported("Texture painting");
}
bool decode_texture_to_pixels(const TextureImage &, std::vector<unsigned char> &, int &, int &)
{
    return unsupported("Texture decoding");
}
bool sample_original_face_colors(const TexturedMesh &, std::vector<std::array<std::size_t, 3>> &)
{
    return unsupported("Texture sampling");
}

} // namespace Slic3r
