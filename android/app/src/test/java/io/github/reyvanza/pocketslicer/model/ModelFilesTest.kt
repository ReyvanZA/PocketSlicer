package io.github.reyvanza.pocketslicer.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

class ModelFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun binaryStlHeader(triangles: Int) = ByteArray(84).also {
        it[80] = (triangles and 0xFF).toByte()
        it[81] = ((triangles shr 8) and 0xFF).toByte()
        it[82] = ((triangles shr 16) and 0xFF).toByte()
        it[83] = ((triangles shr 24) and 0xFF).toByte()
    }

    private val corpus = File("../../test-corpus/generated")

    @Test
    fun detectsTheCorpusStls() {
        for (f in corpus.listFiles { _, n -> n.endsWith(".stl") }!!) {
            val header = f.readBytes().copyOf(ModelFiles.HEADER_BYTES)
            assertEquals(f.name, ModelType.STL, ModelFiles.detect(f.name, header, f.length()))
        }
    }

    @Test
    fun detectsTheCorpus3mf() {
        val f = File("../../test-corpus/orca/ender3pro_profile.3mf")
        val header = f.readBytes().copyOf(ModelFiles.HEADER_BYTES)
        assertEquals(ModelType.THREE_MF, ModelFiles.detect(f.name, header, f.length()))
        // A 3MF shared without a name (or with an unknown extension) is still a zip.
        assertEquals(ModelType.THREE_MF, ModelFiles.detect(null, header, f.length()))
        // A zip that says it is something else is refused.
        assertNull(ModelFiles.detect("photos.zip", header, f.length()))
    }

    @Test
    fun binaryStlSizeMustMatchTriangleCount() {
        val header = binaryStlHeader(12)
        assertEquals(ModelType.STL, ModelFiles.detect("x.bin", header, 84L + 50 * 12))
        // Padding after the triangles is fine; a file too short for them is not.
        assertEquals(ModelType.STL, ModelFiles.detect("x.bin", header, 84L + 50 * 12 + 2))
        assertNull(ModelFiles.detect("x.bin", header, 84L + 50 * 12 - 1))
        // Size unknown or not adding up: the name decides.
        assertEquals(ModelType.STL, ModelFiles.detect("x.STL", header, -1))
        assertEquals(ModelType.STL, ModelFiles.detect("x.stl", header, 84L + 50 * 12 - 1))
        assertNull(ModelFiles.detect("x.bin", header, -1))
    }

    @Test
    fun asciiStlAndJunk() {
        val ascii = "solid cube\n  facet normal 0 0 1\n".toByteArray()
        assertEquals(ModelType.STL, ModelFiles.detect(null, ascii, ascii.size.toLong()))
        assertNull(ModelFiles.detect("notes.txt", "hello world".toByteArray(), 11))
        // A long solid name pushes the first "facet" past the header bytes.
        val longName = ("solid " + "Part1_assembly_bracket_v3_final_export".repeat(3) + "\r\n   facet").toByteArray()
        assertEquals(ModelType.STL, ModelFiles.detect(null, longName.copyOf(ModelFiles.HEADER_BYTES), longName.size.toLong()))
        assertNull(ModelFiles.detect("empty.stl", ByteArray(0), 0))
    }

    @Test
    fun baseAndGcodeNames() {
        assertEquals("bracket", ModelFiles.baseName("bracket.stl"))
        assertEquals("my.part.v2", ModelFiles.baseName("my.part.v2.3mf"))
        assertEquals("evil", ModelFiles.baseName("../../evil.stl"))
        assertEquals("a_b_c", ModelFiles.baseName("a:b*c.stl"))
        assertEquals("model", ModelFiles.baseName(null))
        assertEquals("stl", ModelFiles.baseName(".stl"))
        assertEquals("model", ModelFiles.baseName("..."))
        assertEquals("hidden", ModelFiles.baseName(".hidden"))
        assertEquals("tab_", ModelFiles.baseName("tab\t.stl"))
        assertEquals(100, ModelFiles.baseName("x".repeat(300) + ".stl").length)
        assertEquals("Würfel 20 mm.gcode", ModelFiles.gcodeName("Würfel 20 mm.STL"))
    }

    @Test
    fun copyAtomicallyWritesWholeFile() {
        val data = ByteArray(200_000) { it.toByte() }
        val target = File(tmp.root, "import/model.stl")
        assertEquals(data.size.toLong(), ModelFiles.copyAtomically(ByteArrayInputStream(data), target))
        assertArrayEquals(data, target.readBytes())
        assertFalse(File(target.path + ".part").exists())
    }

    @Test
    fun failedCopyKeepsTheEarlierFile() {
        val target = File(tmp.root, "model.stl").apply { writeText("earlier model") }
        assertThrows(IOException::class.java) {
            ModelFiles.copyAtomically(ByteArrayInputStream(ByteArray(1000)), target, maxBytes = 999)
        }
        assertEquals("earlier model", target.readText())
    }

    @Test
    fun copyAtomicallyStopsAtLimitAndLeavesNoFile() {
        val target = File(tmp.root, "model.stl")
        assertThrows(IOException::class.java) {
            ModelFiles.copyAtomically(ByteArrayInputStream(ByteArray(1000)), target, maxBytes = 999)
        }
        assertFalse(target.exists())
        assertFalse(File(target.path + ".part").exists())
    }

    @Test
    fun readHeaderCollectsShortReads() {
        // A stream that returns one byte per read, as some content providers do.
        val data = ByteArray(200) { it.toByte() }
        val trickle = object : java.io.InputStream() {
            var pos = 0
            override fun read() = if (pos < data.size) data[pos++].toInt() and 0xFF else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                val c = read()
                if (c < 0) return -1
                b[off] = c.toByte()
                return 1
            }
        }
        assertArrayEquals(data.copyOf(ModelFiles.HEADER_BYTES), ModelFiles.readHeader(trickle))
        assertArrayEquals(byteArrayOf(1, 2), ModelFiles.readHeader(ByteArrayInputStream(byteArrayOf(1, 2))))
    }

    @Test
    fun pickerTypesMatchTheManifest() {
        // "Open with" and the share sheet (manifest) take the same types the picker shows.
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val allFilters = Regex("<intent-filter>(.*?)</intent-filter>", RegexOption.DOT_MATCHES_ALL).findAll(manifest)
            .map { it.groupValues[1] }.filter { "android:mimeType" in it }.toList()
        // A third filter takes shared links (text/plain, see ModelUrl); it is not a model type.
        val link = allFilters.filter { "android:mimeType=\"text/plain\"" in it }
        assertEquals(1, link.size)
        assertEquals(1, Regex("android:mimeType").findAll(link[0]).count())
        val filters = allFilters - link.toSet()
        assertEquals(2, filters.size)
        for (filter in filters) {
            val types = Regex("android:mimeType=\"([^\"]+)\"").findAll(filter).map { it.groupValues[1] }.toSet()
            assertEquals(ModelFiles.PICKER_MIME_TYPES.toSet(), types)
        }
        // Images, documents and the like are not offered.
        assertFalse("*/*" in ModelFiles.PICKER_MIME_TYPES)
        assertFalse(ModelFiles.PICKER_MIME_TYPES.any { it.startsWith("image/") || it.startsWith("text/") })
    }

    @Test
    fun plateThumbnailsComeFromTheProject() {
        val project = File("../../test-corpus/generated/project_two_plates.3mf")
        val second = ModelFiles.plateThumbnail(project, 1)!!
        // A PNG signature.
        assertArrayEquals(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()), second.copyOf(4))
        assertNull(ModelFiles.plateThumbnail(project, 2)) // no third plate
        assertNull(ModelFiles.plateThumbnail(project, 0, maxBytes = 10)) // too large
    }

    @Test
    fun filesWithoutThumbnailsGiveNone() {
        assertNull(ModelFiles.plateThumbnail(File("../../test-corpus/generated/cube_20mm.stl"), 0))
        assertNull(ModelFiles.plateThumbnail(File(tmp.root, "missing.3mf"), 0))
        val zip = tmp.newFile("empty.3mf")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { it.putNextEntry(java.util.zip.ZipEntry("3D/3dmodel.model")); it.write(1) }
        assertNull(ModelFiles.plateThumbnail(zip, 0))
    }

    @Test
    fun resultNamesSayFilamentLayerHeightAndTime() {
        assertEquals("bracket_PLA_0.2mm_1h23m.gcode", ModelFiles.resultName("bracket.3mf", "PLA", 0.2, 83 * 60.0))
        assertEquals("cube_PETG_0.28mm_5m.gcode", ModelFiles.resultName("cube.stl", "PETG", 0.28000001, 299.0))
        assertEquals("cube_1m.gcode", ModelFiles.resultName("cube.stl", "", Double.NaN, 10.0))
        assertEquals("a_b_PLA-CF_0.1mm_2h0m.gcode", ModelFiles.resultName("a/b.stl".substringAfter('/').let { "a_b.stl" }, "PLA-CF", 0.1, 7200.0))
        assertEquals("cube_P_L_A.gcode", ModelFiles.resultName("cube.stl", "P/L A", -1.0, Double.NaN))
    }

    @Test
    fun clearingOldModelsLeavesADownloadInProgressAlone() {
        val dir = java.nio.file.Files.createTempDirectory("imports").toFile()
        try {
            val keep = java.io.File(dir, "model.stl").apply { writeText("a") }
            val old = java.io.File(dir, "model.3mf").apply { writeText("b") }
            val download = java.io.File(dir, "download.tmp").apply { writeText("c") }
            val part = java.io.File(dir, "download.tmp.part").apply { writeText("d") }
            ModelFiles.clearOldModels(dir, keep)
            assertTrue(keep.exists())
            assertFalse(old.exists())
            assertTrue(download.exists())
            assertTrue(part.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
