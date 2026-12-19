package io.github.reyvanza.pocketslicer.preview

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PlatePreviewTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A mesh as Engine::write_preview writes it. */
    class M(val kind: Int, val fits: Boolean, val obj: Int, val vertices: FloatArray, val triangles: IntArray, val copy: Int = 0)

    /** Bytes in the engine's format (engine/include/pocketslicer/engine.h, write_preview). */
    private fun bytes(bed: FloatArray, height: Float, meshes: List<M>, version: Int = 1, magic: String = "PSPV"): ByteArray {
        val size = 4 + 4 + 4 + 4 + bed.size * 4 + 4 + meshes.sumOf { 8 + 4 + it.vertices.size * 4 + 4 + it.triangles.size * 4 }
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.put(magic.toByteArray(Charsets.US_ASCII)).putInt(version).putFloat(height).putInt(bed.size / 2)
        bed.forEach { b.putFloat(it) }
        b.putInt(meshes.size)
        for (m in meshes) {
            b.put(m.kind.toByte()).put(if (m.fits) 1 else 0).putShort(m.copy.toShort()).putInt(m.obj)
            b.putInt(m.vertices.size / 3)
            m.vertices.forEach { b.putFloat(it) }
            b.putInt(m.triangles.size / 3)
            m.triangles.forEach { b.putInt(it) }
        }
        return b.array()
    }

    private val bed = floatArrayOf(0f, 0f, 220f, 0f, 220f, 220f, 0f, 220f)
    private val triangle = M(0, true, 0, floatArrayOf(100f, 100f, 0f, 120f, 100f, 0f, 110f, 120f, 20f), intArrayOf(0, 1, 2))
    private val cutOut = M(1, false, 1, floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f, 11f, 12f), intArrayOf(0, 1, 2, 2, 3, 0))

    private fun parse(b: ByteArray, max: Int = PlatePreview.MAX_TRIANGLES) = PlatePreview.parse(ByteBuffer.wrap(b), max)

    @Test
    fun readsTheBedAndJoinsTheMeshesIntoOneBuffer() {
        val file = tmp.newFile("plate.preview")
        file.writeBytes(bytes(bed, 250f, listOf(triangle, cutOut)))
        val p = PlatePreview.read(file)
        assertArrayEquals(bed, p.bed, 0f)
        assertEquals(250f, p.height, 0f)
        assertEquals(7 * 3, p.vertices.limit())
        assertEquals(3, p.triangleCount)
        assertEquals(
            listOf(
                PlatePreview.Mesh(PlatePreview.Kind.PART, true, 0, 0, 3),
                PlatePreview.Mesh(PlatePreview.Kind.NEGATIVE_VOLUME, false, 1, 3, 6),
            ),
            p.meshes,
        )
        // The second mesh's indices point past the first mesh's three vertices.
        val indices = IntArray(p.indices.limit()) { p.indices.get(it) }
        assertArrayEquals(intArrayOf(0, 1, 2, 5, 6, 3, 3, 4, 5).sortedArray(), indices.sortedArray())
        assertArrayEquals(intArrayOf(0, 1, 2, 3, 4, 5, 5, 6, 3), indices)
        assertEquals(10f, p.vertices.get(9 + 9), 0f)
    }

    @Test
    fun readsTheCopyNumberAsZeroBased() {
        val second = M(0, true, 2, triangle.vertices, triangle.triangles, copy = 2)
        val none = M(0, true, 0, triangle.vertices, triangle.triangles, copy = 0) // an older file: the first copy
        val p = parse(bytes(bed, 250f, listOf(triangle, second, none)))
        assertEquals(listOf(0, 1, 0), p.meshes.map { it.copy })
        assertEquals(listOf(0, 2, 0), p.meshes.map { it.objectIndex })
    }

    @Test
    fun theBoxCoversTheMeshesAndTheFrameAddsTheBed() {
        val p = parse(bytes(bed, 250f, listOf(triangle)))
        assertArrayEquals(floatArrayOf(100f, 100f, 0f, 120f, 120f, 20f), p.bounds, 0f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 220f, 220f, 20f), p.frameBox, 0f)

        val empty = parse(bytes(bed, 250f, emptyList()))
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 220f, 220f, 0f), empty.bounds, 0f)
        val noBed = parse(bytes(FloatArray(0), 0f, listOf(triangle)))
        assertArrayEquals(noBed.bounds, noBed.frameBox, 0f)
    }

    @Test
    fun refusesOtherFilesAndShortOnes() {
        assertThrows(IOException::class.java) { parse(bytes(bed, 1f, listOf(triangle), magic = "PK\u0003\u0004")) }
        assertThrows(IOException::class.java) { parse(bytes(bed, 1f, listOf(triangle), version = 2)) }
        val whole = bytes(bed, 1f, listOf(triangle, cutOut))
        for (cut in listOf(3, 10, 20, whole.size - 50, whole.size - 1)) {
            assertThrows("cut at $cut", IOException::class.java) { parse(whole.copyOf(cut)) }
        }
        assertThrows(IOException::class.java) { parse(whole + byteArrayOf(0)) }
        // A triangle naming a vertex the mesh does not have.
        val bad = M(0, true, 0, floatArrayOf(0f, 0f, 0f), intArrayOf(0, 0, 1))
        assertThrows(IOException::class.java) { parse(bytes(bed, 1f, listOf(bad))) }
        assertThrows(IOException::class.java) { parse(bytes(bed, 1f, listOf(M(7, true, 0, FloatArray(0), IntArray(0))))) }
    }

    @Test
    fun aPlateWithTooManyTrianglesIsRefusedBeforeItsBuffersAreMade() {
        val e = assertThrows(PlatePreview.TooLargeException::class.java) { parse(bytes(bed, 1f, listOf(triangle, cutOut)), max = 2) }
        assertEquals(3L, e.triangles)
        assertEquals(3, parse(bytes(bed, 1f, listOf(triangle, cutOut)), max = 3).triangleCount)
    }

    @Test
    fun bedLinesDrawA10mmGridAndThePrintableVolume() {
        val lines = BedLines.of(bed, 250f)
        // 21 lines each way inside 220 mm (10 ... 210), two points each.
        assertEquals(42 * 2, lines.gridPoints)
        // Then 4 edges at the bottom, 4 at the top and 4 upright: 12 lines.
        assertEquals(lines.gridPoints + 12 * 2, lines.points.size / 3)
        assertTrue((0 until lines.points.size / 3).all { lines.points[it * 3 + 2] in listOf(0f, 250f) })
        // Without a height only the outline at the bottom.
        assertEquals(42 * 2 + 4 * 2, BedLines.of(bed, 0f).points.size / 3)
        assertFalse(BedLines.of(FloatArray(0), 250f).points.isNotEmpty())
    }
}
