package io.github.reyvanza.pocketslicer.thumbnail

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.preview.GcodePreview
import io.github.reyvanza.pocketslicer.text.Texts
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

object GcodeThumbnail {
    val SIZES = listOf(48, 300)

    private const val AZIMUTH_DEG = 45.0
    private const val ELEVATION_DEG = 35.0

    fun render(preview: GcodePreview, size: Int): IntArray {
        require(size in 8..2048) { "Thumbnail size out of range: $size" }
        val pixels = IntArray(size * size)
        if (preview.segmentCount == 0) return pixels

        val az = Math.toRadians(AZIMUTH_DEG)
        val el = Math.toRadians(ELEVATION_DEG)
        val ca = cos(az); val sa = sin(az)
        val ce = cos(el); val se = sin(el)
        fun u(x: Float, y: Float) = x * ca + y * sa
        fun v(x: Float, y: Float, z: Float) = z * ce + (-x * sa + y * ca) * se

        val b = preview.bounds
        var minU = Double.MAX_VALUE; var maxU = -Double.MAX_VALUE
        var minV = Double.MAX_VALUE; var maxV = -Double.MAX_VALUE
        for (cx in 0..1) for (cy in 0..1) for (cz in 0..1) {
            val x = b[if (cx == 0) 0 else 3]; val y = b[if (cy == 0) 1 else 4]; val z = b[if (cz == 0) 2 else 5]
            minU = minOf(minU, u(x, y)); maxU = max(maxU, u(x, y))
            minV = minOf(minV, v(x, y, z)); maxV = max(maxV, v(x, y, z))
        }
        val margin = size * 0.06
        val span = max(max(maxU - minU, maxV - minV), 1e-3)
        val scale = (size - 2 * margin) / span
        val offU = (size - (maxU - minU) * scale) / 2
        val offV = (size - (maxV - minV) * scale) / 2
        val radius = if (size >= 200) 1 else 0
        val zMin = b[2]
        val zSpan = max(b[5] - b[2], 1e-3f)

        val buf = preview.vertices.duplicate().order(ByteOrder.nativeOrder())
        for (i in 0 until preview.segmentCount) {
            val o = i * 2 * GcodePreview.VERTEX_BYTES
            val x0 = buf.getFloat(o); val y0 = buf.getFloat(o + 4); val z0 = buf.getFloat(o + 8)
            val x1 = buf.getFloat(o + 16); val y1 = buf.getFloat(o + 20); val z1 = buf.getFloat(o + 24)
            val rgb = buf.getInt(o + 12)
            val shade = 0.62 + 0.38 * ((z0 + z1) / 2 - zMin) / zSpan
            val color = shaded(rgb, buf.order(), shade)
            line(
                pixels, size,
                (offU + (u(x0, y0) - minU) * scale).toFloat(), (size - (offV + (v(x0, y0, z0) - minV) * scale)).toFloat(),
                (offU + (u(x1, y1) - minU) * scale).toFloat(), (size - (offV + (v(x1, y1, z1) - minV) * scale)).toFloat(),
                color, radius,
            )
        }
        return pixels
    }

    private fun shaded(word: Int, order: ByteOrder, shade: Double): Int {
        val r: Int; val g: Int; val bl: Int
        if (order == ByteOrder.LITTLE_ENDIAN) {
            r = word and 0xff; g = (word shr 8) and 0xff; bl = (word shr 16) and 0xff
        } else {
            r = (word shr 24) and 0xff; g = (word shr 16) and 0xff; bl = (word shr 8) and 0xff
        }
        fun c(v: Int) = (v * shade).roundToInt().coerceIn(0, 255)
        return (0xff shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(bl)
    }

    private fun line(p: IntArray, size: Int, x0: Float, y0: Float, x1: Float, y1: Float, color: Int, radius: Int) {
        val steps = max(abs(x1 - x0), abs(y1 - y0)).toInt() + 1
        for (s in 0..steps) {
            val t = if (steps == 0) 0f else s.toFloat() / steps
            val cx = (x0 + (x1 - x0) * t).roundToInt()
            val cy = (y0 + (y1 - y0) * t).roundToInt()
            for (dy in -radius..radius) {
                val py = cy + dy
                if (py < 0 || py >= size) continue
                for (dx in -radius..radius) {
                    val px = cx + dx
                    if (px in 0 until size) p[py * size + px] = color
                }
            }
        }
    }

    fun png(pixels: IntArray, size: Int): ByteArray {
        require(pixels.size == size * size) { "Pixel count does not match the size" }
        val raw = ByteArrayOutputStream(size * (size * 4 + 1))
        for (y in 0 until size) {
            raw.write(0)
            for (x in 0 until size) {
                val a = pixels[y * size + x]
                raw.write(a shr 16); raw.write(a shr 8); raw.write(a); raw.write(a ushr 24)
            }
        }
        val compressed = ByteArrayOutputStream()
        DeflaterOutputStream(compressed).use { it.write(raw.toByteArray()) }
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0d, 0x0a, 0x1a, 0x0a))
        val header = ByteBuffer.allocate(13).putInt(size).putInt(size).put(8).put(6).put(0).put(0).put(0).array()
        chunk(out, "IHDR", header)
        chunk(out, "IDAT", compressed.toByteArray())
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val name = type.toByteArray(Charsets.US_ASCII)
        out.write(ByteBuffer.allocate(4).putInt(data.size).array())
        out.write(name)
        out.write(data)
        val crc = CRC32().apply { update(name); update(data) }
        out.write(ByteBuffer.allocate(4).putInt(crc.value.toInt()).array())
    }

    fun block(pngs: List<Pair<Int, ByteArray>>): String {
        val sb = StringBuilder("; THUMBNAIL_BLOCK_START\n")
        for ((size, png) in pngs) {
            val text = Base64.getEncoder().encodeToString(png)
            sb.append(";\n; thumbnail begin ${size}x$size ${text.length}\n")
            text.chunked(LINE).forEach { sb.append("; ").append(it).append('\n') }
            sb.append("; thumbnail end\n")
        }
        sb.append(";\n; THUMBNAIL_BLOCK_END\n")
        return sb.toString()
    }

    private const val LINE = 78

    private const val HEAD = 64 * 1024

    fun embed(gcode: File, sizes: List<Int> = SIZES): Boolean {
        val head = ByteArray(HEAD)
        val headLength = gcode.inputStream().use { input ->
            var n = 0
            while (n < HEAD) {
                val r = input.read(head, n, HEAD - n)
                if (r < 0) break
                n += r
            }
            n
        }
        val headText = String(head, 0, headLength, Charsets.ISO_8859_1)
        if (Regex("; ?thumbnail(_\\w+)? begin|; THUMBNAIL_").containsMatchIn(headText)) return false

        val preview = GcodePreview.read(gcode)
        if (preview.segmentCount == 0) return false
        val text = block(sizes.map { it to png(render(preview, it), it) })

        var insertAt = 0
        val marker = headText.indexOf("; HEADER_BLOCK_END")
        if (marker >= 0) {
            val eol = headText.indexOf('\n', marker)
            if (eol >= 0) insertAt = eol + 1
        }
        val temp = File(gcode.path + ".thumb")
        try {
            temp.outputStream().buffered(1 shl 16).use { out ->
                out.write(head, 0, insertAt)
                out.write(text.toByteArray(Charsets.US_ASCII))
                out.write(head, insertAt, headLength - insertAt)
                if (headLength == HEAD) {
                    gcode.inputStream().use { input ->
                        var left = HEAD.toLong()
                        while (left > 0) {
                            val n = input.skip(left)
                            if (n <= 0) throw IOException(Texts.of(R.string.gcode_not_read))
                            left -= n
                        }
                        input.copyTo(out, 1 shl 16)
                    }
                }
            }
            if (!temp.renameTo(gcode)) throw IOException(Texts.of(R.string.gcode_not_replaced))
        } finally {
            temp.delete()
        }
        return true
    }
}
