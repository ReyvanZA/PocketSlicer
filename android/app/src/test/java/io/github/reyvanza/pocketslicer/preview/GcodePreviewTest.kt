package io.github.reyvanza.pocketslicer.preview

import io.github.reyvanza.pocketslicer.preview.GcodePreview.Role
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteOrder

class GcodePreviewTest {
    private fun parse(text: String, max: Int = GcodePreview.MAX_SEGMENTS, maxTravel: Int = GcodePreview.MAX_TRAVEL_SEGMENTS) =
        GcodePreview.parse(text.trimIndent().byteInputStream(), max, maxTravel)

    private fun GcodePreview.segment(i: Int): FloatArray {
        val b = vertices.duplicate().order(ByteOrder.nativeOrder())
        val base = i * 2 * GcodePreview.VERTEX_BYTES
        return floatArrayOf(
            b.getFloat(base), b.getFloat(base + 4), b.getFloat(base + 8),
            b.getFloat(base + 16), b.getFloat(base + 20), b.getFloat(base + 24),
        )
    }

    private fun GcodePreview.color(i: Int): Int {
        val b = vertices.duplicate()
        val base = i * 2 * GcodePreview.VERTEX_BYTES + 12
        return ((b.get(base).toInt() and 0xff) shl 16) or ((b.get(base + 1).toInt() and 0xff) shl 8) or (b.get(base + 2).toInt() and 0xff)
    }

    @Test
    fun keepsExtrusionsAndDropsTravelsAndRetractions() {
        val g = parse(
            """
            G90
            M83
            G1 Z0.2 F600
            G1 X10 Y10 F3000        ; travel
            ;TYPE:Outer wall
            G1 X20 Y10 E0.5
            G1 E-0.8                ; retract
            G1 X30 Y30              ; travel
            G1 E0.8                 ; unretract
            ;TYPE:Sparse infill
            G1 X40 Y30 E.3
            """,
        )
        assertEquals(2, g.segmentCount)
        assertArrayEquals(floatArrayOf(10f, 10f, 0.2f, 20f, 10f, 0.2f), g.segment(0), 1e-5f)
        assertArrayEquals(floatArrayOf(30f, 30f, 0.2f, 40f, 30f, 0.2f), g.segment(1), 1e-5f)
        assertEquals(Role.OUTER_WALL.rgb, g.color(0))
        assertEquals(Role.SPARSE_INFILL.rgb, g.color(1))
        assertEquals(listOf(Role.OUTER_WALL, Role.SPARSE_INFILL), g.roles)
        assertArrayEquals(floatArrayOf(10f, 10f, 0.2f, 40f, 30f, 0.2f), g.bounds, 1e-5f)
    }

    @Test
    fun absoluteExtrusionCountsTheIncreaseAndG92Resets() {
        val g = parse(
            """
            M82
            G1 X0 Y0 Z0.3
            G1 X10 E1.0
            G1 X20 E0.9   ; E went down: a retracting move, not printed
            G92 E0
            G1 X30 E0.5
            """,
        )
        assertEquals(2, g.segmentCount)
        assertArrayEquals(floatArrayOf(0f, 0f, 0.3f, 10f, 0f, 0.3f), g.segment(0), 1e-5f)
        assertArrayEquals(floatArrayOf(20f, 0f, 0.3f, 30f, 0f, 0.3f), g.segment(1), 1e-5f)
    }

    @Test
    fun relativePositionsAddUp() {
        val g = parse(
            """
            M83
            G1 X5 Y5 Z0.2
            G91
            G1 X10 E1
            G1 Y10 E1
            G90
            G1 X0 Y0 E1
            """,
        )
        assertEquals(3, g.segmentCount)
        assertArrayEquals(floatArrayOf(5f, 5f, 0.2f, 15f, 5f, 0.2f), g.segment(0), 1e-5f)
        assertArrayEquals(floatArrayOf(15f, 5f, 0.2f, 15f, 15f, 0.2f), g.segment(1), 1e-5f)
        assertArrayEquals(floatArrayOf(15f, 15f, 0.2f, 0f, 0f, 0.2f), g.segment(2), 1e-5f)
    }

    @Test
    fun splitsLayersAtLayerChangesAndKeepsTheStartInTheFirst() {
        val g = parse(
            """
            M83
            ;TYPE:Custom
            G1 X0 Y0 Z0.3
            G1 X50 E2          ; purge line, before the first layer change
            ;LAYER_CHANGE
            ;Z:0.2
            G1 X10 Y10 Z0.2
            ;TYPE:Outer wall
            G1 X20 E1
            ;LAYER_CHANGE
            ;Z:0.4
            G1 Z0.4
            G1 X10 E1
            G1 Y20 E1
            """,
        )
        assertEquals(2, g.layerCount)
        assertArrayEquals(floatArrayOf(0.2f, 0.4f), g.layerZ, 1e-6f)
        assertEquals(0, g.layerStart(0))
        assertArrayEquals(intArrayOf(2, 4), g.layerEnd)
        assertEquals(2, g.layerStart(1))
        assertEquals(listOf(Role.OUTER_WALL, Role.CUSTOM), g.roles)
    }

    @Test
    fun anObjectByObjectFileRestartsTheLayersForEachObject() {
        val g = parse(
            """
            G90
            M83
            ;LAYER_CHANGE
            ;Z:0.2
            G1 X10 Y10 Z0.2
            G1 X20 Y10 E0.5
            ;LAYER_CHANGE
            ;Z:0.4
            G1 X20 Y20 Z0.4
            G1 X10 Y20 E0.5
            ;LAYER_CHANGE
            ;Z:0.2
            G1 X60 Y10 Z0.2
            G1 X70 Y10 E0.5
            """,
        )
        assertEquals(3, g.layerCount)
        assertArrayEquals(floatArrayOf(0.2f, 0.4f, 0.2f), g.layerZ, 1e-5f)
        assertEquals(listOf(0, 1, 2), (0 until 3).map { g.layerStart(it) })
        assertEquals(1, g.layerEnd[0])
        assertEquals(3, g.segmentCount)
    }

    @Test
    fun travelMovesAreKeptApartFromTheExtrusionsLayerByLayer() {
        val g = parse(
            """
            G90
            M83
            ;LAYER_CHANGE
            ;Z:0.2
            G92 X0 Y0 Z0 E0
            G1 X10 Y10 Z0.2 F3000    ; travel
            G1 X20 Y10 E0.5
            G1 E-0.8                 ; retract: not a move
            G1 X30 Y30               ; travel
            G1 X30 Y30               ; no movement
            ;LAYER_CHANGE
            ;Z:0.4
            G1 Z0.4                  ; lift
            G1 X30 Y40 E0.5
            G1 X10 Y10               ; travel
            """,
        )
        assertEquals(2, g.segmentCount)
        assertEquals(4, g.travelCount)
        assertEquals(listOf(2, 4), g.travelEnd.toList())
        assertEquals(0, g.travelStart(0))
        assertEquals(2, g.travelStart(1))
        assertEquals(2 * 4 * GcodePreview.VERTEX_BYTES, g.travel.limit())
        assertEquals(false, g.travelTruncated)
        val b = g.travel.duplicate().order(ByteOrder.nativeOrder())
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 10f, 10f, 0.2f), floatArrayOf(b.getFloat(0), b.getFloat(4), b.getFloat(8), b.getFloat(16), b.getFloat(20), b.getFloat(24)), 1e-5f)
        assertEquals(GcodePreview.TRAVEL_RGB, ((b.get(12).toInt() and 0xff) shl 16) or ((b.get(13).toInt() and 0xff) shl 8) or (b.get(14).toInt() and 0xff))
    }

    @Test
    fun travelMovesDoNotCountAgainstTheLimitOfThePicture() {
        val moves = (1..50).joinToString("\n") { "G1 X$it Y0" }
        val g = parse(";LAYER_CHANGE\n;Z:0.2\nG92 X0 Y0 Z0\nG1 X1 Y1 Z0.2\nG1 X5 Y1 E0.1\n$moves", maxSegments = 2)
        assertEquals(1, g.segmentCount)
        assertEquals(51, g.travelCount)
    }

    @Test
    fun theFirstMoveOfAFileWithoutAKnownPositionDrawsNoLineFromTheOrigin() {
        val g = parse(";LAYER_CHANGE\n;Z:0.2\nG1 X10 Y10 Z0.2\nG1 X20 Y10\nG1 X20 Y20 E0.5\n")
        assertEquals(1, g.travelCount)
    }

    @Test
    fun travelBeyondTheLimitIsLeftOutAndSaidSo() {
        val g = parse(";LAYER_CHANGE\n;Z:0.2\nG92 X0 Y0 Z0\nG1 X1\nG1 X2\nG1 X3\nG1 X4 E0.1\n;LAYER_CHANGE\n;Z:0.4\nG1 X5\nG1 X6\n", maxTravel = 2)
        assertEquals(2, g.travelCount)
        assertEquals(true, g.travelTruncated)
        assertEquals(listOf(2), g.travelEnd.toList())
    }

    @Test
    fun travelInALastLayerWithoutExtrusionJoinsTheLayerBefore() {
        val g = parse(";LAYER_CHANGE\n;Z:0.2\nG92 X0 Y0 Z0\nG1 X5 E0.1\nG1 X9\n;LAYER_CHANGE\n;Z:0.4\nG1 X20\nG1 X30\n")
        assertEquals(1, g.layerCount)
        assertEquals(3, g.travelCount)
        assertEquals(listOf(3), g.travelEnd.toList())
    }

    @Test
    fun aFileWithoutTravelMovesHasNone() {
        val g = parse(";LAYER_CHANGE\n;Z:0.2\nG1 X1 Y1 Z0.2 E0.1\n")
        assertEquals(0, g.travelCount)
        assertEquals(0, g.travel.limit())
        assertEquals(listOf(0), g.travelEnd.toList())
    }

    @Test
    fun readsTheBedAndHeightFromTheConfigBlock() {
        val g = parse(
            """
            ; CONFIG_BLOCK_START
            ; printable_area = 0x0,220x0,220x220,0x220
            ; printable_height = 250
            ; CONFIG_BLOCK_END
            """,
        )
        assertArrayEquals(floatArrayOf(0f, 0f, 220f, 0f, 220f, 220f, 0f, 220f), g.bed, 0f)
        assertEquals(250f, g.height, 0f)
        assertEquals(0, g.segmentCount)
        assertEquals(0, g.layerCount)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 220f, 220f, 0f), g.frameBox, 0f)
    }

    @Test
    fun aMalformedBedIsLeftOut() {
        val g = parse("; printable_area = 0x0,220x0,abc\n; printable_height = -3")
        assertEquals(0, g.bed.size)
        assertEquals(0f, g.height, 0f)
    }

    @Test
    fun arcsBecomeShortSegmentsOnTheCircle() {
        val g = parse(
            """
            M83
            G1 X0 Y0 Z0.2
            G3 X20 Y0 I10 J0 E1
            """,
        )
        assertTrue(g.segmentCount > 4)
        for (i in 0 until g.segmentCount) {
            val s = g.segment(i)
            for (k in 0..1) {
                val dx = s[k * 3] - 10f
                val dy = s[k * 3 + 1]
                assertEquals(10f, kotlin.math.sqrt(dx * dx + dy * dy), 1e-3f)
                assertTrue(dy <= 1e-4f)
            }
        }
        val last = g.segment(g.segmentCount - 1)
        assertEquals(20f, last[3], 1e-5f)
        assertEquals(0f, last[4], 1e-5f)
    }

    @Test
    fun wordsWithoutSpacesAndLowerCaseStillParse() {
        val g = parse("M83\nG1X1Y2Z0.2\ng1 x5 y2 e0.1\nG1 X9 Y2 E.1 ; comment X99")
        assertEquals(2, g.segmentCount)
        assertArrayEquals(floatArrayOf(5f, 2f, 0.2f, 9f, 2f, 0.2f), g.segment(1), 1e-5f)
    }

    @Test
    fun homingResetsOnlyTheAxesNamed() {
        val g = parse(
            """
            M83
            G1 X10 Y20 Z5
            G28 X Y          ; homes X and Y, Z stays at 5
            G1 X1 E1
            G28              ; homes everything
            G1 X2 E1
            """,
        )
        assertEquals(2, g.segmentCount)
        assertArrayEquals(floatArrayOf(0f, 0f, 5f, 1f, 0f, 5f), g.segment(0), 1e-5f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 2f, 0f, 0f), g.segment(1), 1e-5f)
    }

    @Test
    fun otherCommandsAreIgnored() {
        val g = parse("M83\nG1 X1 Y1 Z0.2\nM104 S200\nT0\nG4 P100\nG29\nG1.1 X50 E5\nG1 X2 E1")
        assertEquals(1, g.segmentCount)
        assertArrayEquals(floatArrayOf(1f, 1f, 0.2f, 2f, 1f, 0.2f), g.segment(0), 1e-5f)
    }

    @Test
    fun tooManySegmentsIsRefused() {
        val text = buildString {
            append("M83\nG1 X0 Y0 Z0.2\n")
            for (i in 1..11) append("G1 X$i E0.1\n")
        }
        val e = assertThrows(GcodePreview.TooLargeException::class.java) { parse(text, max = 10) }
        assertEquals(11L, e.segments)
        assertEquals(10, parse(text.lines().dropLast(2).joinToString("\n"), max = 10).segmentCount)
    }

    @Test
    fun tooManyLayersIsRefused() {
        val text = buildString { for (i in 1..GcodePreview.MAX_LAYERS + 2) append(";LAYER_CHANGE\n;Z:${i * 0.01}\n") }
        assertThrows(GcodePreview.TooLargeException::class.java) { parse(text) }
    }

    @Test
    fun aBedOutlineWithTooManyPointsIsIgnored() {
        val points = (0..GcodePreview.MAX_BED_POINTS + 5).joinToString(",") { "${it}x${it}" }
        assertEquals(0, parse("; printable_area = $points\n").bed.size)
        assertEquals(8, parse("; printable_area = 0x0,220x0,220x220,0x220\n").bed.size)
    }

    @Test
    fun unknownTypesAreOther() {
        assertEquals(Role.OTHER, Role.of("Something new"))
        assertEquals(Role.INTERNAL_BRIDGE, Role.of("Internal Bridge"))
        assertEquals(Role.INTERNAL_SOLID_INFILL, Role.of("internal solid infill "))
    }

    @Test
    fun readsADesktopSlicedFileLayerForLayer() {
        val file = File("../../tests/corpus/golden/m_test_supports.gcode")
        val g = GcodePreview.read(file)
        val text = file.readLines()
        assertEquals(text.count { it == ";LAYER_CHANGE" }, g.layerCount)
        assertArrayEquals(floatArrayOf(0f, 0f, 220f, 0f, 220f, 220f, 0f, 220f), g.bed, 0f)
        assertEquals(250f, g.height, 0f)
        for (k in 1 until g.layerCount) {
            assertTrue("layer $k", g.layerZ[k] > g.layerZ[k - 1])
            assertTrue("layer $k", g.layerEnd[k] > g.layerEnd[k - 1])
        }
        assertEquals(text.last { it.startsWith(";Z:") }.removePrefix(";Z:").toFloat(), g.layerZ.last(), 1e-4f)
        val types = text.filter { it.startsWith(";TYPE:") }.map { it.removePrefix(";TYPE:") }.toSet()
        assertTrue(g.roles.toString(), g.roles.all { it.orcaName in types })
        assertTrue(g.roles.containsAll(listOf(Role.OUTER_WALL, Role.INNER_WALL, Role.SPARSE_INFILL, Role.BRIM, Role.OVERHANG_WALL)))
        val b = g.bounds
        assertTrue(b[0] >= 0f && b[1] >= 0f && b[3] <= 220f && b[4] <= 220f)
        assertEquals(g.layerZ.last(), b[5], 1e-3f)
        assertEquals(g.segmentCount, g.layerEnd.last())
        assertEquals(g.segmentCount * 2 * GcodePreview.VERTEX_BYTES, g.vertices.limit())
    }

    @Test
    fun showsTheSupportsOfADesktopSlicedFile() {
        val g = GcodePreview.read(File("../../tests/corpus/golden/tilted_cylinder.gcode"))
        assertTrue(g.roles.toString(), g.roles.containsAll(listOf(Role.SUPPORT, Role.OUTER_WALL)))
        assertEquals(318, g.layerCount)
    }
}
