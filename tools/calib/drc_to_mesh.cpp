// Decodes a Draco file the way OrcaSlicer's load_drc does (vertices in attribute value order, faces
// through the point-to-value map) and writes the raw mesh: "PSMESH1\n", vertex count, face count
// (uint32 LE), the vertices (3 float32 LE each) and the faces (3 uint32 LE each).
#include <draco/compression/decode.h>
#include <draco/mesh/mesh.h>
#include <cstdint>
#include <cstdio>
#include <fstream>
#include <iterator>
#include <vector>

int main(int argc, char **argv)
{
    if (argc != 3) { std::fprintf(stderr, "usage: drc_to_mesh IN.drc OUT.mesh\n"); return 2; }
    std::ifstream in(argv[1], std::ios::binary);
    std::vector<char> data((std::istreambuf_iterator<char>(in)), std::istreambuf_iterator<char>());
    draco::DecoderBuffer buffer;
    buffer.Init(data.data(), data.size());
    auto type = draco::Decoder::GetEncodedGeometryType(&buffer);
    if (!type.ok() || type.value() != draco::TRIANGULAR_MESH) { std::fprintf(stderr, "not a triangle mesh\n"); return 1; }
    draco::Decoder decoder;
    draco::Mesh mesh;
    if (!decoder.DecodeBufferToGeometry(&buffer, &mesh).ok()) { std::fprintf(stderr, "decode failed\n"); return 1; }
    const draco::PointAttribute *positions = mesh.GetNamedAttribute(draco::GeometryAttribute::POSITION);
    if (positions == nullptr) { std::fprintf(stderr, "no positions\n"); return 1; }
    const uint32_t vertices = uint32_t(positions->size());
    const uint32_t faces = uint32_t(mesh.num_faces());
    std::ofstream out(argv[2], std::ios::binary);
    out.write("PSMESH1\n", 8);
    out.write(reinterpret_cast<const char *>(&vertices), 4);
    out.write(reinterpret_cast<const char *>(&faces), 4);
    for (draco::AttributeValueIndex i(0); i < vertices; ++i) {
        float pos[3];
        if (!positions->ConvertValue<float>(i, 3, pos)) { std::fprintf(stderr, "bad vertex\n"); return 1; }
        out.write(reinterpret_cast<const char *>(pos), 12);
    }
    bool identity = vertices == mesh.num_points();
    for (draco::FaceIndex f(0); f < faces; ++f) {
        const draco::Mesh::Face &face = mesh.face(f);
        for (int k = 0; k < 3; ++k) {
            if (face[k].value() >= mesh.num_points()) { std::fprintf(stderr, "bad face\n"); return 1; }
            const uint32_t v = positions->mapped_index(face[k]).value();
            if (v >= vertices) { std::fprintf(stderr, "bad index\n"); return 1; }
            if (v != face[k].value()) identity = false;
            out.write(reinterpret_cast<const char *>(&v), 4);
        }
    }
    std::fprintf(stderr, "%s: %u vertices (%u points), %u faces, point order %s value order\n", argv[1], vertices,
                 unsigned(mesh.num_points()), faces, identity ? "==" : "!=");
    return out.good() ? 0 : 1;
}
