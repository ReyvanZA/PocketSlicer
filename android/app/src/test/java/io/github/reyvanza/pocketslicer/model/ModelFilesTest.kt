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

    private val corpus = File("../../tests/corpus/generated")

    @Test
    fun detectsTheCorpusStls() {
        for (f in corpus.listFiles { _, n -> n.endsWith(".stl") }!!) {
            val header = f.readBytes().copyOf(ModelFiles.HEADER_BYTES)
            assertEquals(f.name, ModelType.STL, ModelFiles.detect(f.name, header, f.length()))
        }
    }

    @Test
    fun detectsTheCorpus3mf() {
        val f = File("../../tests/corpus/orca/ender3pro_profile.3mf")
        val header = f.readBytes().copyOf(ModelFiles.HEADER_BYTES)
        assertEquals(ModelType.THREE_MF, ModelFiles.detect(f.name, header, f.length()))
        assertEquals(ModelType.THREE_MF, ModelFiles.detect(null, header, f.length()))
        assertNull(ModelFiles.detect("photos.zip", header, f.length()))
    }

    @Test
    fun binaryStlSizeMustMatchTriangleCount() {
        val header = binaryStlHeader(12)
        assertEquals(ModelType.STL, ModelFiles.detect("x.bin", header, 84L + 50 * 12))
        assertEquals(ModelType.STL, ModelFiles.detect("x.bin", header, 84L + 50 * 12 + 2))
        assertNull(ModelFiles.detect("x.bin", header, 84L + 50 * 12 - 1))
        assertEquals(ModelType.STL, ModelFiles.detect("x.STL", header, -1))
        assertEquals(ModelType.STL, ModelFiles.detect("x.stl", header, 84L + 50 * 12 - 1))
        assertNull(ModelFiles.detect("x.bin", header, -1))
    }

    @Test
    fun asciiStlAndJunk() {
        val ascii = "solid cube\n  facet normal 0 0 1\n".toByteArray()
        assertEquals(ModelType.STL, ModelFiles.detect(null, ascii, ascii.size.toLong()))
        assertNull(ModelFiles.detect("notes.txt", "hello world".toByteArray(), 11))
        val longName = ("solid " + "Part1_assembly_bracket_v3_final_export".repeat(3) + "\r\n   facet").toByteArray()
        assertEquals(ModelType.STL, ModelFiles.detect(null, longName.copyOf(ModelFiles.HEADER_BYTES), longName.size.toLong()))
        assertNull(ModelFiles.detect("empty.stl", ByteArray(0), 0))
    }

    private fun header(text: String) = text.toByteArray(Charsets.UTF_8).let { it.copyOf(minOf(it.size, ModelFiles.HEADER_BYTES)) }

    @Test
    fun detectsTheCorpusObjs() {
        val files = corpus.listFiles { _, n -> n.endsWith(".obj") }!!
        assertEquals(2, files.size)
        for (f in files) {
            val header = f.readBytes().copyOf(ModelFiles.HEADER_BYTES)
            assertEquals(f.name, ModelType.OBJ, ModelFiles.detect(f.name, header, f.length()))
            assertEquals(f.name, ModelType.OBJ, ModelFiles.detect(f.name.uppercase(), header, f.length()))
            assertEquals(f.name, ModelType.OBJ, ModelFiles.detect(null, header, f.length()))
            assertEquals(f.name, ModelType.OBJ, ModelFiles.detect("download", header, -1))
            assertNull(f.name, ModelFiles.detect("notes.txt", header, f.length()))
        }
    }

    @Test
    fun anObjIsToldByItsLines() {
        val models = listOf(
            "v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n",
            "# Blender 4.2\r\n# www.blender.org\r\nmtllib cube.mtl\r\no Cube\r\nv 1.000000 1.000000 -1.000000\r\nv 1.0 -1.0 -1.0\r\n",
            "\n\n  \tv 0 0 0\rv 1 0 0\rvn 0 0 1\rvt 0 0\rvp 0\rg\rs off\rusemtl red\rl 1 2\rp 1\rf 1//1 2//1 1//1\r",
            "\uFEFF# made on Windows\nv 0 0 0\n",
            "# caf\u00e9 \u6a21\u578b\ng part\nv 0 0 0\n",
            "# export\nmaplib tex.lib\nusemap wood\ncstype bezier\ndeg 3\nv 0 0 0\n",
            "mg 1 0.5\nshadow_obj s.obj\nlod 1\nbevel off\nv 0 0 0\nend\n",
        )
        for (text in models) {
            for (name in listOf("part.obj", "PART.OBJ", null, "", "part")) {
                assertEquals("$name: $text", ModelType.OBJ, ModelFiles.detect(name, header(text), text.length.toLong()))
            }
            for (name in listOf("part.txt", "part.obj.bak", "part.3mf")) assertNull("$name: $text", ModelFiles.detect(name, header(text), text.length.toLong()))
        }
    }

    @Test
    fun aLastLineCutShortByTheHeaderStillCounts() {
        for (tail in listOf("usemtl", "usem", "mtllib a.mtl", "mtl", "v", "vn 0 0 1", "f 1/1/1 2/2/2 3/3/3", "o", "#", "")) {
            val text = "# " + "x".repeat(ModelFiles.HEADER_BYTES - 11 - tail.length) + "\nv 0 0 0\n" + tail
            assertEquals(ModelFiles.HEADER_BYTES, text.length)
            assertEquals(tail, ModelType.OBJ, ModelFiles.detect(null, header(text), 500))
        }
        // The same cut word in a file that ends there is not a keyword, and neither is other text.
        assertNull(ModelFiles.detect("a.obj", header("v 0 0 0\nusem"), 12))
        assertNull(ModelFiles.detect("a.obj", header("v 0 0 0\nxyz"), 11))
        val other = "v 0 0 0\n" + "x".repeat(200)
        assertNull(ModelFiles.detect("a.obj", header(other), other.length.toLong()))
    }

    @Test
    fun anObjNameAloneIsNotEnough() {
        val comments = "# exported model\n# " + "-".repeat(120) + "\n"
        assertEquals(ModelType.OBJ, ModelFiles.detect("part.obj", header(comments), comments.length.toLong()))
        assertNull(ModelFiles.detect(null, header(comments), comments.length.toLong()))
        assertNull(ModelFiles.detect("README", header("# Bracket\n\n## Printing\n"), 24))

        val notModels = listOf(
            "",
            "\n\n   \n",
            "hello world",
            "Print with 3 walls\nv 0 0 0\n",
            "; made by a slicer\nG28\nG1 X10 Y10 F3000\n",
            "<!DOCTYPE html><html><body>Sign in</body></html>",
            "{\"v\": 1}",
            "v 0 0 0\u0000\nf 1 1 1\n",
            "v 0 0 0\u001b[0m\n",
            "vertex 0 0 0\n",
            "V 0 0 0\n",
            "\u007fELF\u0001\u0001\u0001",
        )
        for (text in notModels) {
            for (name in listOf("part.obj", null, "", "part")) assertNull("$name: $text", ModelFiles.detect(name, header(text), text.length.toLong()))
        }
    }

    @Test
    fun whatAFileHoldsWinsOverAnObjName() {
        val ascii = "solid cube\n  facet normal 0 0 1\n".toByteArray()
        assertEquals(ModelType.STL, ModelFiles.detect("cube.obj", ascii, ascii.size.toLong()))
        assertEquals(ModelType.STL, ModelFiles.detect("cube.obj", binaryStlHeader(12), 84L + 50 * 12))
        val zip = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4) + ByteArray(80)
        assertNull(ModelFiles.detect("cube.obj", zip, 5000))
        val obj = File(corpus, "cube_20mm.obj")
        assertEquals(ModelType.STL, ModelFiles.detect("cube.stl", obj.readBytes().copyOf(ModelFiles.HEADER_BYTES), obj.length()))
    }

    @Test
    fun everyModelTypeHasItsOwnFileEnding() {
        assertEquals(listOf("stl", "3mf", "obj", "step", "pscal"), ModelType.entries.map { it.extension })
        // The last one is the app's own note of a calibration print, never a file that is opened.
        assertEquals(listOf("stl", "3mf", "obj", "step"), ModelType.entries.filter { it.opened }.map { it.extension })
        assertTrue(ModelFiles.NOT_A_MODEL.contains("STL, OBJ, STEP or 3MF"))
        for (type in ModelType.entries) {
            for (ending in type.extensions) assertEquals(type.opened, ModelDownloader.isModelName("Part.${ending.uppercase()}"))
        }
        // A STEP file goes by two endings; every ending belongs to one kind of model.
        assertEquals(listOf("step", "stp"), ModelType.STEP.extensions)
        val all = ModelType.entries.flatMap { it.extensions }
        assertEquals(all.distinct(), all)
    }

    @Test
    fun detectsTheCorpusStepFiles() {
        val files = corpus.listFiles { _, n -> n.endsWith(".step") || n.endsWith(".stp") }!!
        assertEquals(9, files.size)
        for (f in files) {
            val header = f.readBytes().copyOf(ModelFiles.HEADER_BYTES)
            // By its first line alone: under its own name, another model's name, any name or none.
            for (name in listOf(f.name, f.name.uppercase(), "part.stl", "part.obj", "part.3mf", "download", "notes.txt", null)) {
                assertEquals("${f.name} as $name", ModelType.STEP, ModelFiles.detect(name, header, f.length()))
                assertEquals("${f.name} as $name", ModelType.STEP, ModelFiles.detect(name, header, -1))
            }
        }
    }

    @Test
    fun aStepFileIsToldByItsFirstLine() {
        fun detect(name: String?, text: String) = header(text).let { ModelFiles.detect(name, it, it.size.toLong()) }
        assertEquals(ModelType.STEP, detect("a.step", "ISO-10303-21;\nHEADER;\n"))
        assertEquals(ModelType.STEP, detect("a.stp", "\uFEFFISO-10303-21;\r\nHEADER;"))
        assertEquals(ModelType.STEP, detect(null, "\r\n \tISO-10303-21;HEADER;"))
        assertEquals(ModelType.STEP, detect("a.step", "ISO-10303-21;"))
        // The name alone does not make one, nor does the line anywhere else.
        assertNull(detect("a.step", "HEADER;\nFILE_DESCRIPTION(('x'),'2;1');\n"))
        assertNull(detect("a.stp", "/* ISO-10303-21; */\nHEADER;\n"))
        assertNull(detect("a.step", "ISO-10303-21\nHEADER;\n"))
        assertNull(detect("a.step", "iso-10303-21;\nHEADER;\n"))
        assertNull(detect("a.step", ""))
        // A zip under a STEP name stays what it is: not a model.
        val zip = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4) + ByteArray(80)
        assertNull(ModelFiles.detect("part.step", zip, 5000))
        // Other models under a STEP name are still themselves.
        val ascii = "solid cube\n  facet normal 0 0 1\n".toByteArray()
        assertEquals(ModelType.STL, ModelFiles.detect("cube.step", ascii, ascii.size.toLong()))
        assertEquals(ModelType.STL, ModelFiles.detect("cube.stp", binaryStlHeader(12), 84L + 50 * 12))
    }

    @Test
    fun baseAndGcodeNames() {
        assertEquals("bracket", ModelFiles.baseName("bracket.stl"))
        assertEquals("my.part.v2", ModelFiles.baseName("my.part.v2.3mf"))
        assertEquals("benchy", ModelFiles.baseName("benchy.obj"))
        assertEquals("benchy.gcode", ModelFiles.gcodeName("benchy.OBJ"))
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
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val allFilters = Regex("<intent-filter>(.*?)</intent-filter>", RegexOption.DOT_MATCHES_ALL).findAll(manifest)
            .map { it.groupValues[1] }.filter { "android:mimeType" in it }.toList()
        val link = allFilters.filter { "android:mimeType=\"text/plain\"" in it }
        assertEquals(1, link.size)
        assertEquals(1, Regex("android:mimeType").findAll(link[0]).count())
        val filters = allFilters - link.toSet()
        assertEquals(2, filters.size)
        for (filter in filters) {
            val types = Regex("android:mimeType=\"([^\"]+)\"").findAll(filter).map { it.groupValues[1] }.toSet()
            assertEquals(ModelFiles.PICKER_MIME_TYPES.toSet(), types)
        }
        assertFalse("*/*" in ModelFiles.PICKER_MIME_TYPES)
        assertFalse(ModelFiles.PICKER_MIME_TYPES.any { it.startsWith("image/") || it.startsWith("text/") })
    }

    @Test
    fun plateThumbnailsComeFromTheProject() {
        val project = File("../../tests/corpus/generated/project_two_plates.3mf")
        val second = ModelFiles.plateThumbnail(project, 1)!!
        assertArrayEquals(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()), second.copyOf(4))
        assertNull(ModelFiles.plateThumbnail(project, 2))
        assertNull(ModelFiles.plateThumbnail(project, 0, maxBytes = 10))
    }

    @Test
    fun filesWithoutThumbnailsGiveNone() {
        assertNull(ModelFiles.plateThumbnail(File("../../tests/corpus/generated/cube_20mm.stl"), 0))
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
