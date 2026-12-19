package io.github.reyvanza.pocketslicer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelUrlTest {
    private fun download(text: String) = ModelUrl.resolve(text) as ModelLink.Download
    private fun refused(text: String) = (ModelUrl.resolve(text) as ModelLink.Unsupported).reason

    @Test fun extractsTheLinkFromShareText() {
        assertEquals("https://example.com/a.stl", ModelUrl.extract("Cool vase https://example.com/a.stl"))
        assertEquals("https://example.com/a.stl", ModelUrl.extract("(see https://example.com/a.stl)."))
        assertEquals("https://e.com/part_(1).stl", ModelUrl.extract("see https://e.com/part_(1).stl"))
        assertEquals("https://e.com/a.stl", ModelUrl.extract("(https://e.com/a.stl)"))
        assertNull(ModelUrl.extract("no link here"))
        assertNull(ModelUrl.extract(null))
    }

    @Test fun directLinkKeepsItsFileName() {
        val d = download("https://files.example.org/models/bracket%20v2.stl")
        assertEquals("https://files.example.org/models/bracket%20v2.stl", d.url)
        assertEquals("bracket v2.stl", d.nameHint)
    }

    @Test fun githubBlobBecomesRaw() {
        val d = download("https://github.com/acme/parts/blob/main/stl/gear.stl")
        assertEquals("https://raw.githubusercontent.com/acme/parts/main/stl/gear.stl", d.url)
        assertEquals("gear.stl", d.nameHint)
    }

    @Test fun githubRawAndReleaseLinksAreKept() {
        assertEquals("https://github.com/a/b/raw/main/x.3mf", download("https://github.com/a/b/raw/main/x.3mf").url)
        assertEquals(
            "https://github.com/a/b/releases/download/v1/x.3mf",
            download("https://github.com/a/b/releases/download/v1/x.3mf").url,
        )
        assertEquals("https://raw.githubusercontent.com/a/b/main/x.stl", download("https://raw.githubusercontent.com/a/b/main/x.stl").url)
    }

    @Test fun githubPageThatIsNotAFileIsRefused() {
        assertTrue(refused("https://github.com/acme/parts").contains("not a file"))
        assertTrue(refused("https://github.com/acme/parts/tree/main/stl").contains("not a file"))
    }

    @Test fun dropboxGetsDirectDownload() {
        assertEquals(
            "https://www.dropbox.com/s/abc/part.stl?rlkey=k&dl=1",
            download("https://www.dropbox.com/s/abc/part.stl?rlkey=k&dl=0").url,
        )
        assertEquals("https://www.dropbox.com/s/abc/part.stl?dl=1", download("https://www.dropbox.com/s/abc/part.stl").url)
    }

    @Test fun loginSitesAreNamedAndRefused() {
        for (url in listOf(
            "https://www.printables.com/model/123-vase",
            "https://www.thingiverse.com/thing:456",
            "https://makerworld.com/en/models/789",
            "https://cdn.thingiverse.com/x.stl",
        )) {
            assertTrue(url, refused(url).contains("signed in"))
        }
    }

    @Test fun onlyHttpsAndPlainLinksAreAccepted() {
        assertTrue(refused("http://example.com/a.stl").contains("https"))
        assertTrue(refused("nothing").contains("no web link"))
        assertTrue(refused("https://user:pw@example.com/a.stl").contains("user name"))
    }
}
