package io.github.reyvanza.pocketslicer.preview

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class OrbitCamera(
    val targetX: Float = 0f,
    val targetY: Float = 0f,
    val targetZ: Float = 0f,
    val yaw: Float = DEFAULT_YAW,
    val pitch: Float = DEFAULT_PITCH,
    val distance: Float = 300f,
) {
    fun eye(): FloatArray = floatArrayOf(
        targetX + distance * cos(pitch) * cos(yaw),
        targetY + distance * cos(pitch) * sin(yaw),
        targetZ + distance * sin(pitch),
    )

    fun rotate(dx: Float, dy: Float, viewWidth: Float): OrbitCamera {
        val perPixel = (PI / max(viewWidth, 1f)).toFloat()
        return copy(
            yaw = wrap(yaw - dx * perPixel),
            pitch = (pitch + dy * perPixel).coerceIn(MIN_PITCH, MAX_PITCH),
        )
    }

    fun zoom(factor: Float, minDistance: Float, maxDistance: Float): OrbitCamera {
        if (!(factor > 0f) || !factor.isFinite()) return this
        return copy(distance = (distance / factor).coerceIn(minDistance, maxDistance))
    }

    fun pan(dx: Float, dy: Float, viewHeight: Float): OrbitCamera {
        val perPixel = 2f * distance * tan(FOV_Y / 2) / max(viewHeight, 1f)
        val rightX = -sin(yaw)
        val rightY = cos(yaw)
        val upX = -sin(pitch) * cos(yaw)
        val upY = -sin(pitch) * sin(yaw)
        val upZ = cos(pitch)
        val mx = -dx * perPixel
        val my = dy * perPixel
        return copy(
            targetX = targetX + rightX * mx + upX * my,
            targetY = targetY + rightY * mx + upY * my,
            targetZ = targetZ + upZ * my,
        )
    }

    fun ray(px: Float, py: Float, width: Float, height: Float): FloatArray {
        val e = eye()
        var fx = targetX - e[0]; var fy = targetY - e[1]; var fz = targetZ - e[2]
        val fl = sqrt(fx * fx + fy * fy + fz * fz)
        fx /= fl; fy /= fl; fz /= fl
        var rx = fy; var ry = -fx; val rz = 0f
        val rl = sqrt(rx * rx + ry * ry)
        rx /= rl; ry /= rl
        val ux = ry * fz - rz * fy
        val uy = rz * fx - rx * fz
        val uz = rx * fy - ry * fx
        val halfY = tan(FOV_Y / 2)
        val aspect = width / max(height, 1f)
        val nx = (2f * px / max(width, 1f) - 1f) * halfY * aspect
        val ny = (1f - 2f * py / max(height, 1f)) * halfY
        var dx = fx + rx * nx + ux * ny
        var dy = fy + ry * nx + uy * ny
        var dz = fz + rz * nx + uz * ny
        val dl = sqrt(dx * dx + dy * dy + dz * dz)
        dx /= dl; dy /= dl; dz /= dl
        return floatArrayOf(e[0], e[1], e[2], dx, dy, dz)
    }

    fun viewMatrix(): FloatArray {
        val e = eye()
        return Mat4.lookAt(e[0], e[1], e[2], targetX, targetY, targetZ, 0f, 0f, 1f)
    }

    fun projectionMatrix(aspect: Float, sceneRadius: Float): FloatArray {
        val near = max(distance - sceneRadius * 2f, distance / 100f).coerceAtLeast(0.1f)
        val far = distance + sceneRadius * 2f + 1f
        return Mat4.perspective(FOV_Y, aspect, near, far)
    }

    companion object {
        val FOV_Y = (35.0 * PI / 180.0).toFloat()
        val DEFAULT_YAW = (-PI / 2 - PI / 6).toFloat()
        val DEFAULT_PITCH = (PI / 6).toFloat()
        val MIN_PITCH = (-PI / 2 + 0.01).toFloat()
        val MAX_PITCH = (PI / 2 - 0.01).toFloat()

        fun framing(box: FloatArray, aspect: Float): OrbitCamera {
            val cx = (box[0] + box[3]) / 2
            val cy = (box[1] + box[4]) / 2
            val cz = (box[2] + box[5]) / 2
            val radius = max(radius(box), 1f)
            val halfY = FOV_Y / 2
            val halfX = kotlin.math.atan(tan(halfY) * aspect.coerceAtLeast(0.01f))
            val half = minOf(halfX, halfY)
            val distance = radius / sin(half) * 1.05f
            return OrbitCamera(cx, cy, cz, distance = distance)
        }

        fun radius(box: FloatArray): Float {
            val dx = box[3] - box[0]
            val dy = box[4] - box[1]
            val dz = box[5] - box[2]
            return sqrt(dx * dx + dy * dy + dz * dz) / 2
        }

        private fun wrap(angle: Float): Float {
            val full = (2 * PI).toFloat()
            var a = angle % full
            if (a > PI) a -= full
            if (a < -PI) a += full
            return a
        }
    }
}

object Mat4 {
    fun identity() = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }

    fun translation(x: Float, y: Float, z: Float) = identity().also { it[12] = x; it[13] = y; it[14] = z }

    fun perspective(fovY: Float, aspect: Float, near: Float, far: Float): FloatArray {
        val f = 1f / tan(fovY / 2)
        return FloatArray(16).also {
            it[0] = f / aspect
            it[5] = f
            it[10] = (far + near) / (near - far)
            it[11] = -1f
            it[14] = 2f * far * near / (near - far)
        }
    }

    fun lookAt(ex: Float, ey: Float, ez: Float, cx: Float, cy: Float, cz: Float, ux: Float, uy: Float, uz: Float): FloatArray {
        var fx = cx - ex
        var fy = cy - ey
        var fz = cz - ez
        val fl = sqrt(fx * fx + fy * fy + fz * fz)
        fx /= fl; fy /= fl; fz /= fl
        var sx = fy * uz - fz * uy
        var sy = fz * ux - fx * uz
        var sz = fx * uy - fy * ux
        val sl = sqrt(sx * sx + sy * sy + sz * sz)
        sx /= sl; sy /= sl; sz /= sl
        val vx = sy * fz - sz * fy
        val vy = sz * fx - sx * fz
        val vz = sx * fy - sy * fx
        return floatArrayOf(
            sx, vx, -fx, 0f,
            sy, vy, -fy, 0f,
            sz, vz, -fz, 0f,
            -(sx * ex + sy * ey + sz * ez), -(vx * ex + vy * ey + vz * ez), fx * ex + fy * ey + fz * ez, 1f,
        )
    }

    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (col in 0 until 4) for (row in 0 until 4) {
            var sum = 0f
            for (k in 0 until 4) sum += a[k * 4 + row] * b[col * 4 + k]
            out[col * 4 + row] = sum
        }
        return out
    }

    fun transform(m: FloatArray, x: Float, y: Float, z: Float): FloatArray = FloatArray(4) { row ->
        m[row] * x + m[4 + row] * y + m[8 + row] * z + m[12 + row]
    }
}
