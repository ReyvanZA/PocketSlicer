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
        assertFalse(ModelDownloader.isModelName("a.zip"))
    }

    @Test fun refusesPlainHttpAtTheStart() {
        val d = downloader(1000, "http://a.example/x" to reply(body = ByteArray(3)))
        assertTrue(expectError { d.download("http://a.example/x", null, File(tmp.root, "t")) }.contains("https"))
    }

    @Test fun refusesDataTypesThatAreNotModels() {
        for (t in listOf("text/plain", "application/json")) {
            val d = downloader(1000, "https://a.example/x" to reply(body = ByteArray(3), type = t))
            assertTrue(expectError { d.download("https://a.example/x", null, File(tmp.root, "t")) }.contains("web page"))
        }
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
