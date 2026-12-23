package io.github.reyvanza.pocketslicer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

class ModelDownloaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun reply(
        status: Int = 200,
        body: ByteArray = ByteArray(0),
        location: String? = null,
        type: String? = "application/octet-stream",
        disposition: String? = null,
        length: Long = body.size.toLong(),
        closed: MutableList<Int>? = null,
    ) = HttpReply(status, location, type, disposition, length, ByteArrayInputStream(body)) { closed?.add(status) }

    private fun downloader(maxBytes: Long = 1000, vararg replies: Pair<String, HttpReply>, seen: MutableList<String> = mutableListOf()): ModelDownloader {
        val map = replies.toMap()
        return ModelDownloader({ url -> seen += url; map[url] ?: reply(404) }, maxBytes)
    }

    private fun expectError(block: () -> Unit): String {
        try {
            block()
        } catch (e: IOException) {
            return e.message.orEmpty()
        }
        fail("expected an IOException")
        return ""
    }

    @Test fun savesTheBodyAndTakesTheServersFileName() {
        val target = File(tmp.root, "dl.tmp")
        val d = downloader(1000, "https://a.example/x" to reply(body = "hello".toByteArray(), disposition = "attachment; filename=\"vase.stl\""))
        val r = d.download("https://a.example/x", "x", target)
        assertEquals("vase.stl", r.displayName)
        assertEquals(5, r.sizeBytes)
        assertEquals("hello", target.readText())
        assertFalse(File(target.path + ".part").exists())
    }

    @Test fun usesTheHintWithoutAHeader() {
        val d = downloader(1000, "https://a.example/x" to reply(body = ByteArray(3)))
        assertEquals("hint.3mf", d.download("https://a.example/x", "hint.3mf", File(tmp.root, "t")).displayName)
    }

    @Test fun followsHttpsRedirectsAndClosesEachReply() {
        val closed = mutableListOf<Int>()
        val seen = mutableListOf<String>()
        val d = downloader(
            1000,
            "https://a.example/x" to reply(302, location = "/y", closed = closed),
            "https://a.example/y" to reply(301, location = "https://cdn.example/z", closed = closed),
            "https://cdn.example/z" to reply(body = ByteArray(2), closed = closed),
            seen = seen,
        )
        d.download("https://a.example/x", null, File(tmp.root, "t"))
        assertEquals(listOf("https://a.example/x", "https://a.example/y", "https://cdn.example/z"), seen)
        assertEquals(listOf(302, 301, 200), closed)
    }

    @Test fun refusesRedirectToHttpOrOtherSchemes() {
        for (loc in listOf("http://evil.example/x", "file:///etc/passwd", "ftp://h/x")) {
            val d = downloader(1000, "https://a.example/x" to reply(302, location = loc))
            val msg = expectError { d.download("https://a.example/x", null, File(tmp.root, "t")) }
            assertTrue(msg, msg.contains("not https"))
        }
    }

    @Test fun stopsRedirectLoops() {
        val d = downloader(1000, "https://a.example/x" to reply(302, location = "https://a.example/x"))
        assertTrue(expectError { d.download("https://a.example/x", null, File(tmp.root, "t")) }.contains("too many"))
    }

    @Test fun refusesWebPages() {
        val d = downloader(1000, "https://a.example/x" to reply(body = "<html>".toByteArray(), type = "text/html; charset=utf-8"))
        assertTrue(expectError { d.download("https://a.example/x", null, File(tmp.root, "t")) }.contains("web page"))
    }

    @Test fun capsTheSizeFromTheHeaderAndWhileReading() {
        val big = reply(body = ByteArray(10), length = 5000)
        assertTrue(expectError { downloader(100, "https://a.example/x" to big).download("https://a.example/x", null, File(tmp.root, "t")) }.contains("larger"))
        val liar = reply(body = ByteArray(500), length = -1)
        val target = File(tmp.root, "t2")
        assertTrue(expectError { downloader(100, "https://a.example/x" to liar).download("https://a.example/x", null, target) }.contains("larger"))
        assertFalse(target.exists())
        assertFalse(File(target.path + ".part").exists())
    }

    @Test fun explainsHttpErrors() {
        fun msg(status: Int) = expectError {
            downloader(1000, "https://a.example/x" to reply(status)).download("https://a.example/x", null, File(tmp.root, "t"))
        }
        assertTrue(msg(403).contains("login"))
        assertTrue(msg(404).contains("not found"))
        assertTrue(msg(500).contains("500"))
    }

    @Test fun networkFailureNamesTheHost() {
        val d = ModelDownloader({ throw java.net.UnknownHostException("nope") })
        assertTrue(expectError { d.download("https://a.example/x", null, File(tmp.root, "t")) }.contains("a.example"))
    }

    @Test fun cancelStopsTheDownload() {
        val target = File(tmp.root, "t")
        val d = downloader(1000, "https://a.example/x" to reply(body = ByteArray(10)))
        assertTrue(expectError { d.download("https://a.example/x", null, target) { true } }.contains("Canceled"))
        assertFalse(target.exists())
    }

    @Test fun namesThatAreNotModelsAreDropped() {
        val d = downloader(1000, "https://a.example/x" to reply(body = ByteArray(3)))
        assertNull(d.download("https://a.example/x", "get.php", File(tmp.root, "t")).displayName)
        assertTrue(ModelDownloader.isModelName("A.STL"))
        assertTrue(ModelDownloader.isModelName("a.obj"))
        assertTrue(ModelDownloader.isModelName("bracket.step"))
        assertTrue(ModelDownloader.isModelName("Bracket.STP"))
        assertFalse(ModelDownloader.isModelName("a.pscal"))
        assertFalse(ModelDownloader.isModelName("a.mtl"))
        assertFalse(ModelDownloader.isModelName("a.zip"))
    }

    @Test fun refusesPlainHttpAtTheStart() {
        val d = downloader(1000, "http://a.example/x" to reply(body = ByteArray(3)))
        assertTrue(expectError { d.download("http://a.example/x", null, File(tmp.root, "t")) }.contains("https"))
    }

    @Test fun refusesDataTypesThatAreNotModels() {
        for (t in listOf("text/plain", "application/json", "text/html", "application/xhtml+xml", "text/csv")) {
            val d = downloader(1000, "https://a.example/x" to reply(body = ByteArray(3), type = t))
            assertTrue(expectError { d.download("https://a.example/x", null, File(tmp.root, "t")) }.contains("web page"))
        }
    }

    @Test fun aModelServedAsPlainTextIsTakenByWhatItHolds() {
        val ascii = "solid cube\n facet normal 0 0 1\n".toByteArray() + ByteArray(300) { ' '.code.toByte() }
        val project = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4) + ByteArray(200)
        for ((body, hint) in listOf(ascii to "cube.stl", ascii to null, project to "plate.3mf")) {
            for (length in listOf(body.size.toLong(), -1L)) {
                val target = File(tmp.root, "t-${hint ?: "none"}-${body.size}-$length")
                val d = downloader(1000, "https://a.example/x" to reply(body = body, type = "text/plain; charset=utf-8", length = length))
                val r = d.download("https://a.example/x", hint, target)
                assertEquals(body.size.toLong(), r.sizeBytes)
                assertTrue(body.contentEquals(target.readBytes()))
            }
        }
    }

    @Test fun anObjServedAsPlainTextIsTakenByItsLinesOrItsName() {
        val obj = "# cube\nv 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n".repeat(6).toByteArray()
        val commentsFirst = ("# " + "-".repeat(100) + "\nv 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n").toByteArray()
        for ((body, hint) in listOf(obj to "cube.obj", obj to null, obj to "download", commentsFirst to "cube.OBJ")) {
            for (length in listOf(body.size.toLong(), -1L)) {
                val target = File(tmp.root, "obj-${hint ?: "none"}-${body.size}-$length")
                val d = downloader(1000, "https://a.example/x" to reply(body = body, type = "text/plain; charset=utf-8", length = length))
                val r = d.download("https://a.example/x", hint, target)
                assertEquals(body.size.toLong(), r.sizeBytes)
                assertEquals(hint?.takeIf { it.endsWith("obj", ignoreCase = true) }, r.displayName)
                assertTrue(body.contentEquals(target.readBytes()))
            }
        }
        // Comments alone are a model only under an OBJ name, and a name does not make other text a model.
        // Nor is OBJ text a model under the name of another kind of model: the importer would read it as that kind.
        val notModels = listOf(
            commentsFirst to null, commentsFirst to "notes.txt", commentsFirst to "cube.stl", obj to "cube.stl", obj to "plate.3mf",
            "hello world, this is not a model\n".repeat(4).toByteArray() to "cube.obj",
        )
        for ((body, hint) in notModels) {
            val d = downloader(1000, "https://a.example/x" to reply(body = body, type = "text/plain"))
            assertTrue(expectError { d.download("https://a.example/x", hint, File(tmp.root, "refused-obj")) }.contains("web page"))
            assertFalse(File(tmp.root, "refused-obj").exists())
        }
    }

    @Test fun aStepFileServedAsPlainTextIsTakenByItsFirstLine() {
        val step = File("../../tests/corpus/generated/box.step").readBytes()
        for (hint in listOf("bracket.step", "Bracket.STP", null, "download", "part.stl")) {
            for (length in listOf(step.size.toLong(), -1L)) {
                val target = File(tmp.root, "step-${hint ?: "none"}-$length")
                val d = downloader(100_000, "https://a.example/x" to reply(body = step, type = "text/plain; charset=utf-8", length = length))
                val r = d.download("https://a.example/x", hint, target)
                assertEquals(step.size.toLong(), r.sizeBytes)
                assertEquals(hint?.takeIf { it != "download" }, r.displayName)
                assertTrue(step.contentEquals(target.readBytes()))
            }
        }
    }

    @Test fun textThatIsNotAModelIsRefusedWhateverItsNameOrLength() {
        val readme = "# Bracket\n\nPrint with 3 walls and 20% infill. ".repeat(8).toByteArray()
        val gcode = "; made by a slicer\nG28\nG1 X10 Y10 F3000\n".repeat(8).toByteArray()
        val marked = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "<html><body>Not found</body></html>".toByteArray() + ByteArray(100) { ' '.code.toByte() }
        for (body in listOf(readme, gcode, marked)) {
            assertTrue(body.size >= 84)
            for (hint in listOf(null, "README.md", "part.stl", "part.obj")) {
                for (length in listOf(body.size.toLong(), -1L)) {
                    val target = File(tmp.root, "refused")
                    val d = downloader(1000, "https://a.example/x" to reply(body = body, type = "text/plain", length = length))
                    assertTrue(expectError { d.download("https://a.example/x", hint, target) }.contains("web page"))
                    assertFalse(target.exists())
                }
            }
        }
    }

    @Test fun aPageServedAsPlainTextIsStillRefused() {
        val page = "<!DOCTYPE html><html><body>Not found</body></html>".toByteArray() + ByteArray(100) { ' '.code.toByte() }
        for (hint in listOf(null, "notes.txt", "plate.3mf", "cube.stl")) {
            val d = downloader(1000, "https://a.example/x" to reply(body = page, type = "text/plain"))
            assertTrue(expectError { d.download("https://a.example/x", hint, File(tmp.root, "p")) }.contains("web page"))
            assertFalse(File(tmp.root, "p").exists())
        }
        val tooBig = downloader(100, "https://a.example/x" to reply(body = "solid x\n".toByteArray() + ByteArray(200), type = "text/plain", length = -1))
        assertTrue(expectError { tooBig.download("https://a.example/x", "x.stl", File(tmp.root, "big")) }.contains("larger"))
    }

    @Test fun givesUpAfterTheDeadline() {
        var now = 0L
        val d = ModelDownloader({ now += 1000; reply(302, location = "https://a.example/x") }, 1000, 50, 2500, { now })
        assertTrue(expectError { d.download("https://a.example/x", null, File(tmp.root, "t")) }.contains("too long"))
    }

    @Test fun parsesContentDisposition() {
        assertEquals("a b.stl", ModelDownloader.fileNameFrom("attachment; filename=\"a b.stl\""))
        assertEquals("a.stl", ModelDownloader.fileNameFrom("attachment; filename=a.stl; size=3"))
        assertEquals("é.stl", ModelDownloader.fileNameFrom("attachment; filename*=UTF-8''%C3%A9.stl"))
        assertEquals("b.stl", ModelDownloader.fileNameFrom("attachment; filename=\"a.stl\"; filename*=UTF-8''b.stl"))
        assertNull(ModelDownloader.fileNameFrom("inline"))
        assertNull(ModelDownloader.fileNameFrom(null))
    }
}
