package io.github.reyvanza.pocketslicer.fuzz

import io.github.reyvanza.pocketslicer.engine.EngineJson
import io.github.reyvanza.pocketslicer.model.ModelFiles
import io.github.reyvanza.pocketslicer.preview.GcodePreview
import io.github.reyvanza.pocketslicer.preview.PlatePreview
import io.github.reyvanza.pocketslicer.printer.PrinterAddress
import io.github.reyvanza.pocketslicer.printer.PrinterConfig
import io.github.reyvanza.pocketslicer.printer.PrinterException
import io.github.reyvanza.pocketslicer.printer.MoonrakerClient
import io.github.reyvanza.pocketslicer.printer.OctoPrintClient
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FuzzTest {
    @get:Rule val tmp = TemporaryFolder()

    private val gcodeSeed = """
        ; printable_area = 0x0,220x0,220x220,0x220
        ; printable_height = 250
        G90
        M83
        G28 X
        G1 Z0.2 F600
        ;Z:0.2
        ;LAYER_CHANGE
        ;TYPE:Outer wall
        G1 X10 Y10 F3000
        G1 X20 Y10 E.5
        G2 X30 Y20 I10 J0 E1.2
        G1 E-0.8
        ;TYPE:Sparse infill
        G92 E0
        G1 X40 Y30 E.3
        ;Z:0.4
        ;LAYER_CHANGE
        G1 Z0.4
        G3 X10 Y10 I-5 J-5 E2
    """.trimIndent() + "\n"

    private val gcodeWords = listOf(
        "G0", "G1", "G2", "G3", "G28", "G90", "G91", "G92", "M82", "M83", "X", "Y", "Z", "E", "F", "I", "J", ";TYPE:", ";Z:",
        ";LAYER_CHANGE", "; printable_area = ", "; printable_height = ", "Outer wall", "1e9", "-1e9", "99999999999999999999", "nan",
        "inf", ".", "-", "+", "0x", ",", " ", "\n", "\r\n", ";", "\t",
    )

    private fun checkPreview(g: GcodePreview, max: Int) {
        assertTrue("segments over the limit", g.segmentCount in 0..max)
        assertEquals(g.layerZ.size, g.layerEnd.size)
        var previous = 0
        for (end in g.layerEnd) {
            assertTrue("layer ends out of order", end >= previous && end <= g.segmentCount)
            previous = end
        }
        assertTrue("vertex buffer too small", g.vertices.limit() >= g.segmentCount * 2 * GcodePreview.VERTEX_BYTES)
        assertEquals(6, g.bounds.size)
        if (g.segmentCount > 0) for (v in g.bounds) assertTrue("bounds not finite", v.isFinite())
        assertTrue(g.frameBox.size == 6)
        assertTrue(g.bed.size % 2 == 0)
    }

    private fun parseGcode(bytes: ByteArray, max: Int): GcodePreview? = try {
        GcodePreview.parse(bytes.inputStream(), max).also { checkPreview(it, max) }
    } catch (e: GcodePreview.TooLargeException) {
        null
    }

    @Test
    fun gcodePreviewSurvivesRandomBytes() =
        Fuzz.repeat("gcode-random", { Fuzz.bytes(it, 4000) }, Fuzz::hex) { parseGcode(it, 500) }

    @Test
    fun gcodePreviewSurvivesMutatedGcode() =
        Fuzz.repeat("gcode-mutated", { Fuzz.mutate(it, gcodeSeed.toByteArray()) }, { String(it, Charsets.ISO_8859_1) }) { parseGcode(it, 500) }

    @Test
    fun gcodePreviewSurvivesShuffledGcodeWords() = Fuzz.repeat(
        "gcode-words",
        { rnd -> (0 until rnd.nextInt(200)).joinToString(if (rnd.nextBoolean()) " " else "") { gcodeWords[rnd.nextInt(gcodeWords.size)] + if (rnd.nextInt(3) == 0) rnd.nextInt(1000) else "" }.toByteArray() },
        { String(it) },
    ) { parseGcode(it, 500) }

    @Test
    fun gcodePreviewHandlesVeryLongLinesAndNoNewlines() {
        parseGcode(ByteArray(300_000) { 'X'.code.toByte() }, 500)
        parseGcode(("G1 X1 Y1 E1 ;" + "a".repeat(100_000) + "\nG1 X2 Y2 E2\n").toByteArray(), 500)
        parseGcode(("G1 X" + "9".repeat(5000) + " Y1 E1\n").toByteArray(), 500)
    }

    @Test
    fun gcodePreviewStopsAtTheSegmentLimit() {
        val arcs = "G90\nG1 X0 Y0\n" + "G2 X10 Y0 I5 J0 E1\n".repeat(200) + "G2 X1e9 Y0 I5e8 J0 E1\n"
        parseGcode(arcs.toByteArray(), 100)
    }

    private fun plateSeed(): ByteArray {
        val bed = floatArrayOf(0f, 0f, 220f, 0f, 220f, 220f, 0f, 220f)
        val vertices = floatArrayOf(100f, 100f, 0f, 120f, 100f, 0f, 110f, 120f, 20f, 110f, 110f, 30f)
        val triangles = intArrayOf(0, 1, 2, 0, 1, 3)
        val size = 16 + bed.size * 4 + 4 + 8 + 4 + vertices.size * 4 + 4 + triangles.size * 4
        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("PSPV".toByteArray()).putInt(1).putFloat(250f).putInt(bed.size / 2)
        bed.forEach { b.putFloat(it) }
        b.putInt(1)
        b.put(0).put(1).putShort(0).putInt(0)
        b.putInt(vertices.size / 3)
        vertices.forEach { b.putFloat(it) }
        b.putInt(triangles.size / 3)
        triangles.forEach { b.putInt(it) }
        return b.array()
    }

    private fun parsePlate(bytes: ByteArray) {
        try {
            val p = PlatePreview.parse(ByteBuffer.wrap(bytes), 1000)
            assertTrue(p.triangleCount <= 1000)
            val vertexCount = p.vertices.limit() / 3
            for (i in 0 until p.indices.limit()) assertTrue("index out of range", p.indices.get(i) in 0 until vertexCount)
            for (m in p.meshes) assertTrue("mesh outside the index buffer", m.first >= 0 && m.count >= 0 && m.first + m.count <= p.indices.limit())
            assertEquals(6, p.bounds.size)
        } catch (e: IOException) {
        }
    }

    @Test
    fun theSeedPlatePreviewIsValid() {
        assertNotNull(PlatePreview.parse(ByteBuffer.wrap(plateSeed()), 1000))
    }

    @Test
    fun platePreviewSurvivesMutatedFiles() =
        Fuzz.repeat("plate-mutated", { Fuzz.mutate(it, plateSeed()) }, Fuzz::hex) { parsePlate(it) }

    @Test
    fun platePreviewSurvivesRandomBytes() =
        Fuzz.repeat("plate-random", { Fuzz.bytes(it, 400) }, Fuzz::hex) { parsePlate(it) }

    @Test
    fun platePreviewSurvivesEveryTruncation() {
        val seed = plateSeed()
        for (n in seed.indices) parsePlate(seed.copyOf(n))
    }

    @Test
    fun printerAddressIsNullOrUsable() = Fuzz.repeat(
        "printer-address",
        { rnd ->
            when (rnd.nextInt(3)) {
                0 -> Fuzz.text(rnd, "abcXYZ019.-_:/@?#%[]\\ \t\u00e9\u202e", 40)
                1 -> Fuzz.mutate(rnd, listOf("http://192.168.1.50", "ender3.local:7125", "https://printer/mainsail/#/", "[::1]:80")[rnd.nextInt(4)])
                else -> listOf("http", "https", "ftp", "").let { it[rnd.nextInt(it.size)] } + "://" + Fuzz.text(rnd, "ab.1:@/-_", 20)
            }
        },
    ) { text ->
        val a = PrinterAddress.parse(text) ?: return@repeat
        assertTrue(a.base.startsWith("http://") || a.base.startsWith("https://"))
        assertTrue(a.host.isNotEmpty())
        assertTrue("userinfo kept", '@' !in a.base)
        assertTrue("whitespace kept", a.base.none { it.isWhitespace() })
        assertEquals("not stable when parsed again", a.base, PrinterAddress.parse(a.base)?.base)
        java.net.URI(a.viewerUrl("dir/we ird name+#?.gcode"))
        java.net.URI(a.api("/server/info"))
    }

    private val moonrakerSeeds = listOf(
        """{"result":{"klippy_state":"ready","moonraker_version":"v0.9.3"}}""",
        """{"result":{"item":{"path":"a.gcode"},"print_started":true,"print_queued":false}}""",
        """{"error":{"code":403,"message":"File is loaded"}}""",
        """{"item":{"path":"x/y.gcode"},"print_started":false}""",
    )

    @Test
    fun moonrakerRepliesAreParsedOrRefusedWithPrinterException() = Fuzz.repeat(
        "moonraker-replies",
        { rnd -> if (rnd.nextInt(5) == 0) Fuzz.text(rnd, "{}[]\":,01nul tre", 60) else Fuzz.mutate(rnd, moonrakerSeeds[rnd.nextInt(moonrakerSeeds.size)]) },
    ) { body ->
        MoonrakerClient.errorMessage(body)
        try { MoonrakerClient.parseStatus(body) } catch (_: PrinterException) { }
        try { MoonrakerClient.parseUpload(body, "sent.gcode").also { assertTrue(it.remoteName.isNotEmpty()) } } catch (_: PrinterException) { }
        MoonrakerClient.httpError(listOf(200, 400, 401, 403, 404, 413, 500, 0, -1)[body.length % 9], MoonrakerClient.errorMessage(body), PrinterConfig(PrinterAddress.parse("printer")!!, body))
    }

    private val octoPrintSeeds = listOf(
        """{"api":"0.1","server":"2.0.3","text":"OctoPrint 2.0.3"}""",
        """{"current":{"baudrate":null,"port":null,"printerProfile":null,"state":"Operational"},"options":{"ports":["VIRTUAL"]}}""",
        """{"error":null,"job":{"file":{"name":"a.gcode","path":"a.gcode"}},"progress":{"completion":42.5,"printTime":125},"state":"Printing"}""",
        """{"state":{"text":"Printing"},"temperature":{"tool0":{"actual":214.8,"target":220.0},"bed":{"actual":50.2,"target":null}}}""",
        """{"done":true,"effectivePrint":true,"effectiveSelect":true,"files":{"local":{"name":"a.gcode","path":"a.gcode"}}}""",
        """{"webcam":{"webcamEnabled":true,"streamUrl":"/webcam/?action=stream","webcams":[{"name":"c","displayName":"C","compat":{"stream":"/webcam/?action=stream"}}]}}""",
        """{"error":"Printer is not operational"}""",
    )

    @Test
    fun octoPrintRepliesAreParsedOrRefusedWithPrinterException() = Fuzz.repeat(
        "octoprint-replies",
        { rnd -> if (rnd.nextInt(5) == 0) Fuzz.text(rnd, "{}[]\":,01nul tre", 60) else Fuzz.mutate(rnd, octoPrintSeeds[rnd.nextInt(octoPrintSeeds.size)]) },
    ) { body ->
        OctoPrintClient.errorMessage(body)
        try { OctoPrintClient.parseVersion(body) } catch (_: PrinterException) { }
        try { OctoPrintClient.parseConnection(body).also { assertTrue(it.isNotEmpty()) } } catch (_: PrinterException) { }
        try {
            OctoPrintClient.parseSnapshot(body, body).also {
                assertTrue(it.progress in 0f..1f)
                assertTrue(it.elapsedSeconds >= 0)
            }
        } catch (_: PrinterException) { }
        try { OctoPrintClient.parseJob(body) } catch (_: PrinterException) { }
        try { OctoPrintClient.parseUpload(body, "sent.gcode").also { assertTrue(it.remoteName.isNotEmpty()) } } catch (_: PrinterException) { }
        OctoPrintClient.parseWebcams(body).forEach { assertTrue(it.url.isNotBlank()) }
        OctoPrintClient.httpError(listOf(200, 301, 400, 401, 403, 404, 409, 413, 415, 500, 0, -1)[body.length % 12], OctoPrintClient.errorMessage(body), PrinterConfig(PrinterAddress.parse("printer")!!, body))
    }

    private val engineSeeds = listOf(
        """{"ok":true,"error":"","hasEmbeddedProfile":true,"notices":[{"severity":"warning","text":"Modifier ignored","optionKey":"brim_width"}]}""",
        """{"ok":true,"canceled":false,"error":"","warnings":[{"severity":"info","text":"y","optionKey":""}],"printTimeS":1234.5,"filamentMm":0.1,"filamentG":null,"layerCount":100,"cost":0.5,"filamentType":"PLA","layerHeight":0.2}""",
        """{"ok":true,"plates":[{"index":0,"name":"Plate 1","objectCount":2}],"selected":0,"fitScale":1.5,"objects":[{"name":"a","sizeX":1,"sizeY":2,"sizeZ":3,"instances":1,"parts":1,"negativeVolumes":0,"fits":true,"triangles":12}]}""",
        """{"ok":true,"settings":[{"key":"layer_height","label":"Layer height","type":"float","min":0.01,"max":null,"enumValues":["a"],"enumLabels":["A"]}]}""",
        """{"ok":true,"values":{"layer_height":"0.2","wall_loops":"2"}}""",
        """{"ok":true,"info":{"printerName":"p","printerKeys":3},"substitutedKeys":["a"],"unknownKeys":[],"problems":[]}""",
        """{"percent":42,"stage":"Infill"}""",
    )

    @Test
    fun engineJsonIsParsedOrRefusedWithTheDocumentedExceptions() = Fuzz.repeat(
        "engine-json",
        { rnd -> Fuzz.mutate(rnd, engineSeeds[rnd.nextInt(engineSeeds.size)]) },
    ) { json ->
        val calls: List<(String) -> Any?> = listOf(
            EngineJson::loadOutcome, EngineJson::modelInfo, EngineJson::placeOutcome, EngineJson::previewOutcome,
            EngineJson::profileOutcome, EngineJson::saveOutcome, EngineJson::validation, EngineJson::sliceOutcome,
            EngineJson::settingDefs, EngineJson::optionsOutcome, EngineJson::optionValues, EngineJson::progress,
        )
        for (call in calls) {
            try {
                call(json)
            } catch (_: JSONException) {
            } catch (_: IllegalStateException) {
            }
        }
    }

    @Test
    fun engineOptionEncodingRefusesLineBreaksAndNeverProducesAmbiguousLines() = Fuzz.repeat(
        "engine-options",
        { rnd -> Fuzz.text(rnd, "ab=\n\r x\u00e9", 12) to Fuzz.text(rnd, "ab=\n\r x\u00e9", 12) },
    ) { (key, value) ->
        val encoded = try {
            EngineJson.encodeOptions(mapOf(key to value))
        } catch (_: IllegalArgumentException) {
            return@repeat
        }
        val line = encoded.removeSuffix("\n")
        assertTrue('\n' !in line && '\r' !in line)
        assertEquals(key, line.substringBefore('='))
        assertEquals(value, line.substringAfter('='))
    }

    @Test
    fun modelDetectionNeverThrowsAndNamesAreSafe() = Fuzz.repeat(
        "model-files",
        { rnd ->
            val name = Fuzz.text(rnd, "abc.STLstl3mfOBJobj/\\:*?\"<>|\u0000\n \u00e9", 30).takeIf { rnd.nextInt(8) != 0 }
            // Half of the headers are text made of the pieces an OBJ is told by, so that the line check is reached.
            val header = if (rnd.nextBoolean()) Fuzz.bytes(rnd, ModelFiles.HEADER_BYTES)
            else Fuzz.text(rnd, "vfnotgslpmuiber# \t\r\n\n0123456789./-\u0000\u00ef\u00bb\u00bf", ModelFiles.HEADER_BYTES).toByteArray(Charsets.ISO_8859_1)
            Triple(name, header, rnd.nextLong() % 1_000_000_000_000L)
        },
        { (name, header, size) -> "name=$name header=${Fuzz.hex(header)} size=$size" },
    ) { (name, header, size) ->
        val type = ModelFiles.detect(name, header, size)
        if (type == io.github.reyvanza.pocketslicer.model.ModelType.OBJ) {
            assertTrue("an OBJ is text", header.none { it in 0..8 || it in 14..31 || it == 127.toByte() })
            assertTrue("an OBJ has a comment or a keyword line", header.any { it > 32 })
        }
        val base = ModelFiles.baseName(name)
        assertTrue(base.isNotEmpty() && base.length <= 100)
        assertTrue("unsafe base name: $base", base.none { it.code < 0x20 || it in "<>:\"/\\|?*" })
        assertTrue(!base.startsWith("."))
        val result = ModelFiles.resultName(name, base, (header.size - 40) / 20.0, size.toDouble())
        assertTrue(result.endsWith(".gcode"))
        assertTrue("unsafe result name: $result", result.none { it.code < 0x20 || it in "<>:\"/\\|?*" })
        assertTrue(ModelFiles.gcodeName(name).endsWith(".gcode"))
    }

    @Test
    fun resultNameCopesWithOddNumbers() {
        for (t in doubleArrayOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0, 0.0, 1e300, Double.MIN_VALUE)) {
            for (h in doubleArrayOf(Double.NaN, Double.NEGATIVE_INFINITY, 0.0, 1e-300, 1e300)) {
                assertTrue(ModelFiles.resultName("m.stl", "PLA", h, t).endsWith(".gcode"))
            }
        }
    }

    private fun zipSeed(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("3D/3dmodel.model")); z.write("<model/>".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("Metadata/plate_1.png")); z.write(ByteArray(300) { it.toByte() }); z.closeEntry()
        }
        return out.toByteArray()
    }

    @Test
    fun plateThumbnailNeverThrowsOnBrokenZips() {
        val file = tmp.newFile("fuzz.3mf")
        Fuzz.repeat("zip-mutated", { Fuzz.mutate(it, zipSeed(), 12) }, Fuzz::hex) { bytes ->
            file.writeBytes(bytes)
            ModelFiles.plateThumbnail(file, 0)?.let { assertTrue(it.size <= ModelFiles.MAX_THUMBNAIL_BYTES) }
            ModelFiles.plateThumbnail(file, 99)
        }
    }

    @Test
    fun copyingStopsAtTheLimit() = Fuzz.repeat(
        "copy-limit",
        { rnd -> Fuzz.bytes(rnd, 3000) to rnd.nextInt(3000).toLong() },
        { (b, max) -> "${b.size} bytes, max $max" },
    ) { (bytes, max) ->
        val target = tmp.newFile()
        target.delete()
        try {
            val n = ModelFiles.copyAtomically(bytes.inputStream(), target, max)
            assertEquals(bytes.size.toLong(), n)
            assertTrue(target.readBytes().contentEquals(bytes))
        } catch (e: IOException) {
            assertTrue("a refused copy left a file behind", !target.exists())
        }
        assertTrue("a temporary file was left in ${target.parent}", target.parentFile!!.listFiles()!!.none { it != target && it.name.startsWith(target.name) })
    }
}
