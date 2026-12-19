package io.github.reyvanza.pocketslicer.preview

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The extrusion moves of a G-code file, as OrcaSlicer writes it, ready to draw
 * as coloured lines (GL_LINES), layer by layer. Travel moves and retractions
 * are left out. Coordinates are the printer's, in mm, Z up.
 */
class GcodePreview(
    /** The bed's outline from the G-code's `printable_area`, x and y in turn; empty when it has none. */
    val bed: FloatArray,
    /** `printable_height`; 0 when the G-code has none. */
    val height: Float,
    /**
     * Two vertices per segment, [VERTEX_BYTES] each: x, y, z as floats, then
     * the feature's colour as R, G, B, A bytes. Native byte order, direct.
     */
    val vertices: ByteBuffer,
    val segmentCount: Int,
    /** Each layer's height (the G-code's `;Z:`), bottom first. */
    val layerZ: FloatArray,
    /** The segments of layer i are `layerStart(i) until layerEnd[i]`. */
    val layerEnd: IntArray,
    /** The features the G-code prints, in [Role] order. */
    val roles: List<Role>,
    /** The box around the extrusions: min x, y, z, max x, y, z (all 0 when there are none). */
    val bounds: FloatArray,
) {
    val layerCount: Int get() = layerZ.size

    fun layerStart(layer: Int): Int = if (layer <= 0) 0 else layerEnd[layer - 1]

    /** What a fresh view frames: the extrusions and the bed under them (min x, y, z, max x, y, z). */
    val frameBox: FloatArray by lazy {
        val box = if (segmentCount > 0) bounds.copyOf() else floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, 0f, -Float.MAX_VALUE, -Float.MAX_VALUE, 0f)
        for (i in bed.indices step 2) {
            box[0] = minOf(box[0], bed[i]); box[3] = maxOf(box[3], bed[i])
            box[1] = minOf(box[1], bed[i + 1]); box[4] = maxOf(box[4], bed[i + 1])
        }
        if (box[0] > box[3]) FloatArray(6) else box.also { it[2] = minOf(it[2], 0f) }
    }

    /**
     * OrcaSlicer's feature types (the G-code's `;TYPE:` comments), with colours
     * close to the desktop's preview.
     */
    enum class Role(val orcaName: String, val rgb: Int) {
        OUTER_WALL("Outer wall", 0xFF7D38),
        INNER_WALL("Inner wall", 0xE6C200),
        OVERHANG_WALL("Overhang wall", 0x2626FF),
        SPARSE_INFILL("Sparse infill", 0xB03029),
        INTERNAL_SOLID_INFILL("Internal solid infill", 0x9654CC),
        TOP_SURFACE("Top surface", 0xF04040),
        BOTTOM_SURFACE("Bottom surface", 0x6B5BC7),
        BRIDGE("Bridge", 0x4D80BA),
        INTERNAL_BRIDGE("Internal Bridge", 0x3D6A99),
        GAP_INFILL("Gap infill", 0x9E9E9E),
        IRONING("Ironing", 0xFF8C69),
        SKIRT("Skirt", 0x00876E),
        BRIM("Brim", 0x00876E),
        SUPPORT("Support", 0x2DB82D),
        SUPPORT_INTERFACE("Support interface", 0x1A7A1A),
        SUPPORT_TRANSITION("Support transition", 0x5C995C),
        PRIME_TOWER("Prime tower", 0x8FBF8A),
        CUSTOM("Custom", 0x5ED194),
        OTHER("", 0x808080);

        companion object {
            private val byName = entries.filter { it != OTHER }.associateBy { it.orcaName.lowercase() }

            /** The role for a `;TYPE:` name; [OTHER] for names it does not know. */
            fun of(name: String): Role = byName[name.trim().lowercase()] ?: OTHER
        }
    }

    /** The G-code has more extrusion segments than the viewer draws ([MAX_SEGMENTS]). */
    class TooLargeException(val segments: Long) : IOException("Too many moves to show: $segments")

    companion object {
        /** 12 bytes of position, 4 of colour. */
        const val VERTEX_BYTES = 16

        /** The most segments the viewer draws (128 MB of vertices); more throws [TooLargeException]. */
        const val MAX_SEGMENTS = 4_000_000

        /** Reads [file]. Throws [IOException] when it cannot be read, [TooLargeException] when it is too big. */
        fun read(file: File, maxSegments: Int = MAX_SEGMENTS): GcodePreview =
            file.inputStream().buffered(1 shl 16).use { parse(it, maxSegments) }

        /** Reads G-code from [input]; does not close it. */
        fun parse(input: InputStream, maxSegments: Int = MAX_SEGMENTS): GcodePreview {
            val parser = GcodeParser(maxSegments)
            val line = ByteArray(MAX_LINE)
            val chunk = ByteArray(1 shl 16)
            var length = 0
            var overflow = false
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                for (i in 0 until n) {
                    val b = chunk[i]
                    if (b == '\n'.code.toByte()) {
                        parser.line(line, length)
                        length = 0
                        overflow = false
                    } else if (!overflow) {
                        // A line longer than MAX_LINE keeps its start: only the start matters here.
                        if (length < MAX_LINE) line[length++] = b else overflow = true
                    }
                }
            }
            if (length > 0) parser.line(line, length)
            return parser.finish()
        }

        private const val MAX_LINE = 4096
    }
}

/** Reads G-code line by line; one per file. */
private class GcodeParser(private val maxSegments: Int) {
    private var x = 0f
    private var y = 0f
    private var z = 0f
    private var e = 0f
    private var absolutePositions = true
    private var absoluteE = true
    private var role = GcodePreview.Role.OTHER

    private var out: ByteBuffer = ByteBuffer.allocateDirect(64 * 1024 * 2 * GcodePreview.VERTEX_BYTES).order(ByteOrder.nativeOrder())
    private var segments = 0L
    private val layerZ = ArrayList<Float>()
    private val layerEnd = ArrayList<Int>()
    private var sawLayer = false
    private var currentLayerZ = Float.NaN
    private val rolesSeen = BooleanArray(GcodePreview.Role.entries.size)
    private val bounds = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)

    private var bed = FloatArray(0)
    private var bedSeen = false
    private var height = 0f
    private var heightSeen = false

    // The words of the current command; NaN = not given or without a number.
    private val words = FloatArray(26)
    // Which letters the command has, with or without a number (G28 X).
    private val given = BooleanArray(26)

    fun line(b: ByteArray, length: Int) {
        var i = 0
        while (i < length && (b[i] == ' '.code.toByte() || b[i] == '\t'.code.toByte())) i++
        if (i >= length) return
        val c = b[i].toInt().toChar()
        when {
            c == ';' -> comment(b, i + 1, length)
            c == 'G' || c == 'g' || c == 'M' || c == 'm' -> command(b, i, length)
        }
    }

    private fun comment(b: ByteArray, from: Int, length: Int) {
        if (startsWith(b, from, length, "TYPE:")) {
            role = GcodePreview.Role.of(String(b, from + 5, length - from - 5, Charsets.US_ASCII))
        } else if (startsWith(b, from, length, "LAYER_CHANGE")) {
            if (sawLayer) newLayer() else sawLayer = true
        } else if (startsWith(b, from, length, "Z:")) {
            val v = number(b, from + 2, end(b, from + 2, length))
            if (!v.isNaN()) currentLayerZ = v
        } else if (!bedSeen && startsWith(b, from, length, " printable_area =")) {
            bedSeen = true
            bed = points(String(b, from + 17, length - from - 17, Charsets.US_ASCII))
        } else if (!heightSeen && startsWith(b, from, length, " printable_height =")) {
            heightSeen = true
            val v = String(b, from + 19, length - from - 19, Charsets.US_ASCII).trim().toFloatOrNull()
            height = if (v != null && v.isFinite() && v > 0f) v else 0f
        }
    }

    private fun newLayer() {
        layerZ += currentLayerZ
        layerEnd += segments.toInt()
        currentLayerZ = Float.NaN
    }

    private fun command(b: ByteArray, from: Int, length: Int) {
        val stop = end(b, from, length)
        // The command number: G1, M83, ...
        var i = from + 1
        var number = 0
        var digits = 0
        while (i < stop && b[i] in '0'.code.toByte()..'9'.code.toByte()) {
            number = number * 10 + (b[i] - '0'.code.toByte())
            i++; digits++
        }
        if (digits == 0 || digits > 4) return
        // G1.1 and the like are not plain moves.
        if (i < stop && b[i] == '.'.code.toByte()) return
        val isG = b[from] == 'G'.code.toByte() || b[from] == 'g'.code.toByte()
        if (!isG) {
            when (number) {
                82 -> absoluteE = true
                83 -> absoluteE = false
            }
            return
        }
        when (number) {
            0, 1, 2, 3, 92, 28 -> Unit
            90 -> { absolutePositions = true; return }
            91 -> { absolutePositions = false; return }
            else -> return
        }
        words.fill(Float.NaN)
        given.fill(false)
        while (i < stop) {
            val ch = b[i].toInt().toChar().uppercaseChar()
            if (ch in 'A'..'Z') {
                // A word's number: digits, point and sign (G-code numbers have no exponent).
                var j = i + 1
                while (j < stop && isNumberChar(b[j])) j++
                words[ch - 'A'] = number(b, i + 1, j)
                given[ch - 'A'] = true
                i = j
            } else {
                i++
            }
        }
        when (number) {
            92 -> {
                val gx = words['X' - 'A']; val gy = words['Y' - 'A']; val gz = words['Z' - 'A']; val ge = words['E' - 'A']
                if (gx.isNaN() && gy.isNaN() && gz.isNaN() && ge.isNaN()) { x = 0f; y = 0f; z = 0f; e = 0f }
                if (!gx.isNaN()) x = gx
                if (!gy.isNaN()) y = gy
                if (!gz.isNaN()) z = gz
                if (!ge.isNaN()) e = ge
            }
            28 -> {
                // G28 homes the axes it names ("G28 X Y"), or all of them.
                val gx = given['X' - 'A']; val gy = given['Y' - 'A']; val gz = given['Z' - 'A']
                val all = !gx && !gy && !gz
                if (all || gx) x = 0f
                if (all || gy) y = 0f
                if (all || gz) z = 0f
            }
            else -> move(arc = number == 2 || number == 3, clockwise = number == 2)
        }
    }

    private fun axis(word: Float, current: Float): Float = when {
        word.isNaN() -> current
        absolutePositions -> word
        else -> current + word
    }

    private fun move(arc: Boolean, clockwise: Boolean) {
        val nx = axis(words['X' - 'A'], x)
        val ny = axis(words['Y' - 'A'], y)
        val nz = axis(words['Z' - 'A'], z)
        val we = words['E' - 'A']
        val de = when {
            we.isNaN() -> 0f
            absoluteE -> we - e
            else -> we
        }
        if (!we.isNaN()) e = if (absoluteE) we else e + we
        val extruding = de > 1e-6f
        if (extruding) {
            val i = words['I' - 'A']
            val j = words['J' - 'A']
            if (arc && !(i.isNaN() && j.isNaN())) {
                arcSegments(nx, ny, nz, if (i.isNaN()) 0f else i, if (j.isNaN()) 0f else j, clockwise)
            } else {
                segment(x, y, z, nx, ny, nz)
            }
        }
        x = nx; y = ny; z = nz
    }

    private fun arcSegments(ex: Float, ey: Float, ez: Float, i: Float, j: Float, clockwise: Boolean) {
        val cx = x + i
        val cy = y + j
        val r = sqrt(i * i + j * j)
        if (!(r > 1e-4f)) { segment(x, y, z, ex, ey, ez); return }
        val a0 = atan2(y - cy, x - cx)
        val a1 = atan2(ey - cy, ex - cx)
        var sweep = a1 - a0
        if (clockwise) { if (sweep >= -1e-6f) sweep -= (2 * PI).toFloat() } else { if (sweep <= 1e-6f) sweep += (2 * PI).toFloat() }
        val pieces = ceil(abs(sweep) / (PI.toFloat() / 24)).toInt().coerceIn(1, 96)
        var px = x; var py = y; var pz = z
        for (k in 1..pieces) {
            val t = k.toFloat() / pieces
            val qx = if (k == pieces) ex else cx + r * cos(a0 + sweep * t)
            val qy = if (k == pieces) ey else cy + r * sin(a0 + sweep * t)
            val qz = z + (ez - z) * t
            segment(px, py, pz, qx, qy, qz)
            px = qx; py = qy; pz = qz
        }
    }

    private fun segment(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float) {
        val dx = x1 - x0; val dy = y1 - y0; val dz = z1 - z0
        if (dx * dx + dy * dy + dz * dz < 1e-8f) return
        if (!(x0.isFinite() && y0.isFinite() && z0.isFinite() && x1.isFinite() && y1.isFinite() && z1.isFinite())) return
        if (segments >= maxSegments) {
            segments++
            return
        }
        if (currentLayerZ.isNaN()) currentLayerZ = z1
        ensure(2 * GcodePreview.VERTEX_BYTES)
        vertex(x0, y0, z0)
        vertex(x1, y1, z1)
        rolesSeen[role.ordinal] = true
        segments++
    }

    private fun vertex(px: Float, py: Float, pz: Float) {
        val rgb = role.rgb
        out.putFloat(px).putFloat(py).putFloat(pz)
        out.put((rgb shr 16).toByte()).put((rgb shr 8).toByte()).put(rgb.toByte()).put(0xff.toByte())
        if (px < bounds[0]) bounds[0] = px
        if (py < bounds[1]) bounds[1] = py
        if (pz < bounds[2]) bounds[2] = pz
        if (px > bounds[3]) bounds[3] = px
        if (py > bounds[4]) bounds[4] = py
        if (pz > bounds[5]) bounds[5] = pz
    }

    /** Room for [bytes] more: doubles the buffer, up to what [maxSegments] need. */
    private fun ensure(bytes: Int) {
        if (out.remaining() >= bytes) return
        val needed = out.position().toLong() + bytes
        val most = maxSegments.toLong() * 2 * GcodePreview.VERTEX_BYTES
        val size = maxOf(needed, minOf(out.capacity().toLong() * 2, most)).toInt()
        val bigger = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
        out.flip()
        bigger.put(out)
        out = bigger
    }

    fun finish(): GcodePreview {
        if (segments > maxSegments) throw GcodePreview.TooLargeException(segments)
        // The last layer ends with the file; one without any moves is dropped.
        if (sawLayer || segments > 0) newLayer()
        while (layerEnd.size > 1 && layerEnd[layerEnd.size - 1] == layerEnd[layerEnd.size - 2]) {
            layerEnd.removeAt(layerEnd.size - 1); layerZ.removeAt(layerZ.size - 1)
        }
        out.flip()
        val box = if (segments > 0) bounds else FloatArray(6)
        // A layer without a ;Z: and without moves takes the one below's height.
        val zs = FloatArray(layerZ.size)
        for (k in zs.indices) zs[k] = layerZ[k].takeUnless { it.isNaN() } ?: if (k > 0) zs[k - 1] else 0f
        return GcodePreview(
            bed = bed,
            height = height,
            vertices = out,
            segmentCount = segments.toInt(),
            layerZ = zs,
            layerEnd = layerEnd.toIntArray(),
            roles = GcodePreview.Role.entries.filter { rolesSeen[it.ordinal] },
            bounds = box,
        )
    }

    companion object {
        /** Where the command ends: at a `;` comment or the line's end. */
        fun end(b: ByteArray, from: Int, length: Int): Int {
            var i = from
            while (i < length && b[i] != ';'.code.toByte()) i++
            return i
        }

        fun isNumberChar(c: Byte): Boolean =
            c in '0'.code.toByte()..'9'.code.toByte() || c == '.'.code.toByte() || c == '-'.code.toByte() || c == '+'.code.toByte()

        fun startsWith(b: ByteArray, from: Int, length: Int, prefix: String): Boolean {
            if (length - from < prefix.length) return false
            for (k in prefix.indices) if (b[from + k] != prefix[k].code.toByte()) return false
            return true
        }

        /** A decimal number in [from, to) (sign, digits, point, digits); NaN when there is none. */
        fun number(b: ByteArray, from: Int, to: Int): Float {
            var i = from
            while (i < to && b[i] == ' '.code.toByte()) i++
            var negative = false
            if (i < to && (b[i] == '-'.code.toByte() || b[i] == '+'.code.toByte())) { negative = b[i] == '-'.code.toByte(); i++ }
            var mantissa = 0L
            var scale = 0
            var digits = 0
            var point = false
            while (i < to) {
                val c = b[i]
                if (c in '0'.code.toByte()..'9'.code.toByte()) {
                    if (mantissa < 100_000_000_000_000L) {
                        mantissa = mantissa * 10 + (c - '0'.code.toByte())
                        if (point) scale--
                    } else if (!point) {
                        scale++
                    }
                    digits++
                } else if (c == '.'.code.toByte() && !point) {
                    point = true
                } else {
                    break
                }
                i++
            }
            if (digits == 0) return Float.NaN
            val v = mantissa.toDouble() * Math.pow(10.0, scale.toDouble())
            return (if (negative) -v else v).toFloat()
        }

        /** "0x0,220x0,220x220,0x220" as x, y pairs; empty when any point is malformed. */
        fun points(text: String): FloatArray {
            val out = ArrayList<Float>()
            for (p in text.trim().split(',')) {
                val xy = p.trim().split('x', 'X')
                if (xy.size != 2) return FloatArray(0)
                val px = xy[0].trim().toFloatOrNull()
                val py = xy[1].trim().toFloatOrNull()
                if (px == null || py == null || !px.isFinite() || !py.isFinite()) return FloatArray(0)
                out += px; out += py
            }
            return if (out.size >= 6) out.toFloatArray() else FloatArray(0)
        }
    }
}
