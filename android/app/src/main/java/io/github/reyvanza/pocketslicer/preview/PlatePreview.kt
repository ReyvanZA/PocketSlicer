package io.github.reyvanza.pocketslicer.preview

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.channels.FileChannel

/**
 * The plate as the engine will slice it, read from the file
 * SlicingEngine.writePreview writes (format: Engine::write_preview in
 * engine/include/pocketslicer/engine.h). Coordinates are the printer's, in mm,
 * Z up. The buffers are direct, ready for OpenGL.
 */
class PlatePreview(
    /** The bed's outline, x and y in turn; empty when no profile was loaded. */
    val bed: FloatArray,
    /** The printable height; 0 when unknown. */
    val height: Float,
    /** Every mesh's vertices (x, y, z), one after another. */
    val vertices: FloatBuffer,
    /** Every mesh's triangles, as indices into [vertices] (already offset per mesh). */
    val indices: IntBuffer,
    val meshes: List<Mesh>,
) {
    /**
     * One part or negative volume of one copy: [count] indices from [first] in [indices].
     * [objectIndex] and [copy] (0-based, among the object's copies on the plate) name the
     * copy as the engine counts them, for edits (ModelEdit).
     */
    data class Mesh(val kind: Kind, val fits: Boolean, val objectIndex: Int, val first: Int, val count: Int, val copy: Int = 0)

    enum class Kind { PART, NEGATIVE_VOLUME }

    val triangleCount: Int get() = indices.limit() / 3

    /** The box around the meshes, or the bed when there are none: min x, y, z, max x, y, z. */
    val bounds: FloatArray by lazy {
        val b = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (i in 0 until vertices.limit()) {
            val v = vertices.get(i)
            val axis = i % 3
            if (v < b[axis]) b[axis] = v
            if (v > b[axis + 3]) b[axis + 3] = v
        }
        if (vertices.limit() == 0) {
            if (bed.isEmpty()) return@lazy FloatArray(6)
            for (i in bed.indices) {
                val axis = i % 2
                b[axis] = minOf(b[axis], bed[i])
                b[axis + 3] = maxOf(b[axis + 3], bed[i])
            }
            b[2] = 0f
            b[5] = 0f
        }
        b
    }

    /** What a fresh view frames: the meshes and the bed under them (min x, y, z, max x, y, z). */
    val frameBox: FloatArray by lazy {
        val box = bounds.copyOf()
        for (i in bed.indices step 2) {
            box[0] = minOf(box[0], bed[i]); box[3] = maxOf(box[3], bed[i])
            box[1] = minOf(box[1], bed[i + 1]); box[4] = maxOf(box[4], bed[i + 1])
        }
        if (bed.isNotEmpty()) box[2] = minOf(box[2], 0f)
        box
    }

    companion object {
        const val VERSION = 1

        /**
         * The most triangles the viewer draws (about 110 MB of buffers); a larger
         * plate is refused with [TooLargeException]. A 3 million triangle model shows.
         */
        const val MAX_TRIANGLES = 6_000_000

        /** Reads [file]. Throws [IOException] for a file that is not a preview, or is cut short. */
        fun read(file: File, maxTriangles: Int = MAX_TRIANGLES): PlatePreview = RandomAccessFile(file, "r").use { raf ->
            val channel = raf.channel
            val size = channel.size()
            val buf = channel.map(FileChannel.MapMode.READ_ONLY, 0, size).order(ByteOrder.LITTLE_ENDIAN)
            parse(buf, maxTriangles)
        }

        /** Reads a preview from [buf] (little-endian); more than [maxTriangles] throws [TooLargeException]. */
        fun parse(buf: ByteBuffer, maxTriangles: Int = MAX_TRIANGLES): PlatePreview {
            buf.order(ByteOrder.LITTLE_ENDIAN)
            try {
                val magic = ByteArray(4).also { buf.get(it) }
                if (String(magic, Charsets.US_ASCII) != "PSPV") throw IOException("Not a plate preview")
                val version = buf.int
                if (version != VERSION) throw IOException("Unsupported plate preview version $version")
                val height = buf.float
                val bedPoints = count(buf, 8)
                val bed = FloatArray(bedPoints * 2) { buf.float }
                val meshCount = count(buf, 16)

                // First pass: sizes, so each buffer is allocated once.
                val start = buf.position()
                var totalVertices = 0L
                var totalIndices = 0L
                repeat(meshCount) {
                    buf.position(buf.position() + 8)
                    val v = count(buf, 12)
                    buf.position(buf.position() + v * 12)
                    val t = count(buf, 12)
                    buf.position(buf.position() + t * 12)
                    totalVertices += v
                    totalIndices += t * 3L
                }
                if (buf.hasRemaining()) throw IOException("Unexpected data after the plate preview")
                if (totalIndices / 3 > maxTriangles) throw TooLargeException(totalIndices / 3)

                val vertices = ByteBuffer.allocateDirect((totalVertices * 4 * 3).toInt()).order(ByteOrder.nativeOrder()).asFloatBuffer()
                val indices = ByteBuffer.allocateDirect((totalIndices * 4).toInt()).order(ByteOrder.nativeOrder()).asIntBuffer()
                val meshes = ArrayList<Mesh>(meshCount)
                buf.position(start)
                repeat(meshCount) {
                    val kind = when (val k = buf.get().toInt()) {
                        0 -> Kind.PART
                        1 -> Kind.NEGATIVE_VOLUME
                        else -> throw IOException("Unknown mesh kind $k")
                    }
                    val fits = buf.get().toInt() != 0
                    // 1-based copy number; 0 (older files) counts as the first copy.
                    val copy = ((buf.short.toInt() and 0xffff) - 1).coerceAtLeast(0)
                    val objectIndex = buf.int
                    val base = vertices.position() / 3
                    val v = buf.int
                    val floats = buf.slice().order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    floats.limit(v * 3)
                    vertices.put(floats)
                    buf.position(buf.position() + v * 12)
                    val t = buf.int
                    val first = indices.position()
                    for (i in 0 until t * 3) {
                        val index = buf.int
                        if (index < 0 || index >= v) throw IOException("Triangle refers to a missing vertex")
                        indices.put(base + index)
                    }
                    meshes += Mesh(kind, fits, objectIndex, first, t * 3, copy)
                }
                vertices.flip()
                indices.flip()
                return PlatePreview(bed, height, vertices, indices, meshes)
            } catch (e: java.nio.BufferUnderflowException) {
                throw IOException("The plate preview is cut short", e)
            } catch (e: IllegalArgumentException) {
                // A position past the end: the file is cut short.
                throw IOException("The plate preview is cut short", e)
            }
        }

        /** A count read from [buf], checked against what is left at [bytesEach] bytes per item. */
        private fun count(buf: ByteBuffer, bytesEach: Int): Int {
            val n = buf.int.toLong() and 0xffffffffL
            if (n * bytesEach > buf.remaining()) throw IOException("The plate preview is cut short")
            return n.toInt()
        }
    }

    /** The plate has more triangles than the viewer draws ([MAX_TRIANGLES]). */
    class TooLargeException(val triangles: Long) : IOException("Too many triangles to show: $triangles")
}
