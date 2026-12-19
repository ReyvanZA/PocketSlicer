package io.github.reyvanza.pocketslicer.preview

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Finds what a touch lands on in a [PlatePreview]: the nearest triangle of a
 * model part under a ray (negative volumes are not touched), and where a ray
 * meets a horizontal plane. Plain maths, no Android types.
 */
object FacePicker {
    /**
     * The triangle a ray hit. [normal] is the face's outward normal in the
     * bed's coordinates, turned to face the ray (a mesh with flipped
     * triangles still gives the side that is seen); [point] is where it hit.
     */
    class Hit(
        val mesh: PlatePreview.Mesh,
        val normal: FloatArray,
        val point: FloatArray,
        val distance: Float,
    )

    /**
     * The nearest model part triangle on [ray] (eye x, y, z then unit direction, as
     * OrbitCamera.ray gives), or null.
     */
    fun pick(plate: PlatePreview, ray: FloatArray): Hit? {
        val ox = ray[0].toDouble(); val oy = ray[1].toDouble(); val oz = ray[2].toDouble()
        val dx = ray[3].toDouble(); val dy = ray[4].toDouble(); val dz = ray[5].toDouble()
        val v = plate.vertices
        val idx = plate.indices
        var bestT = Double.MAX_VALUE
        var bestMesh: PlatePreview.Mesh? = null
        var bestNormal = DoubleArray(3)
        for (mesh in plate.meshes) {
            if (mesh.kind != PlatePreview.Kind.PART) continue
            var i = mesh.first
            val end = mesh.first + mesh.count
            while (i + 2 < end) {
                val a = idx.get(i) * 3
                val b = idx.get(i + 1) * 3
                val c = idx.get(i + 2) * 3
                i += 3
                val ax = v.get(a).toDouble(); val ay = v.get(a + 1).toDouble(); val az = v.get(a + 2).toDouble()
                val e1x = v.get(b) - ax; val e1y = v.get(b + 1) - ay; val e1z = v.get(b + 2) - az
                val e2x = v.get(c) - ax; val e2y = v.get(c + 1) - ay; val e2z = v.get(c + 2) - az
                // Moller-Trumbore.
                val px = dy * e2z - dz * e2y
                val py = dz * e2x - dx * e2z
                val pz = dx * e2y - dy * e2x
                val det = e1x * px + e1y * py + e1z * pz
                if (abs(det) < 1e-12) continue // edge-on or a sliver
                val inv = 1.0 / det
                val tx = ox - ax; val ty = oy - ay; val tz = oz - az
                val u = (tx * px + ty * py + tz * pz) * inv
                if (u < 0.0 || u > 1.0) continue
                val qx = ty * e1z - tz * e1y
                val qy = tz * e1x - tx * e1z
                val qz = tx * e1y - ty * e1x
                val w = (dx * qx + dy * qy + dz * qz) * inv
                if (w < 0.0 || u + w > 1.0) continue
                val t = (e2x * qx + e2y * qy + e2z * qz) * inv
                if (t <= 1e-6 || t >= bestT) continue
                bestT = t
                bestMesh = mesh
                bestNormal = doubleArrayOf(e1y * e2z - e1z * e2y, e1z * e2x - e1x * e2z, e1x * e2y - e1y * e2x)
            }
        }
        val mesh = bestMesh ?: return null
        val len = sqrt(bestNormal[0] * bestNormal[0] + bestNormal[1] * bestNormal[1] + bestNormal[2] * bestNormal[2])
        if (len < 1e-12) return null
        // Facing the viewer: against the ray.
        val flip = if (bestNormal[0] * dx + bestNormal[1] * dy + bestNormal[2] * dz > 0) -1.0 else 1.0
        val n = floatArrayOf((flip * bestNormal[0] / len).toFloat(), (flip * bestNormal[1] / len).toFloat(), (flip * bestNormal[2] / len).toFloat())
        val point = floatArrayOf((ox + dx * bestT).toFloat(), (oy + dy * bestT).toFloat(), (oz + dz * bestT).toFloat())
        return Hit(mesh, n, point, bestT.toFloat())
    }

    /** Where [ray] meets the plane at height [z]: x, y; null when it is level with it or points away. */
    fun onPlane(ray: FloatArray, z: Float): FloatArray? {
        val dz = ray[5]
        if (abs(dz) < 1e-6f) return null
        val t = (z - ray[2]) / dz
        if (t <= 0f) return null
        return floatArrayOf(ray[0] + ray[3] * t, ray[1] + ray[4] * t)
    }
}

/** What a touch on the model turns into, as engine edits. */
object ViewEdits {
    /** Lays the touched face on the bed. */
    fun layOnFace(hit: FacePicker.Hit): io.github.reyvanza.pocketslicer.engine.ModelEdit =
        io.github.reyvanza.pocketslicer.engine.ModelEdit.LayOnFace(
            hit.mesh.objectIndex, hit.mesh.copy, hit.normal[0].toDouble(), hit.normal[1].toDouble(), hit.normal[2].toDouble(),
        )

    /**
     * Moves the copy of [mesh] from [from] to [to] (x, y on the bed), or null
     * when that is under [MIN_MOVE_MM] (a touch that only wobbled).
     */
    fun move(mesh: PlatePreview.Mesh, from: FloatArray, to: FloatArray): io.github.reyvanza.pocketslicer.engine.ModelEdit? {
        val dx = (to[0] - from[0]).toDouble()
        val dy = (to[1] - from[1]).toDouble()
        if (!dx.isFinite() || !dy.isFinite() || kotlin.math.hypot(dx, dy) < MIN_MOVE_MM) return null
        return io.github.reyvanza.pocketslicer.engine.ModelEdit.Move(mesh.objectIndex, mesh.copy, dx, dy)
    }

    const val MIN_MOVE_MM = 0.05
}
