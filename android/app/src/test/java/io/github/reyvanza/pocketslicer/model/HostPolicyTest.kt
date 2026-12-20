package io.github.reyvanza.pocketslicer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.InetAddress

class HostPolicyTest {
    @get:org.junit.Rule val tmp = org.junit.rules.TemporaryFolder()

    private fun ip(text: String) = InetAddress.getByName(text)

    @Test fun privateAndLocalAddressesAreRefused() {
        for (text in listOf(
            "127.0.0.1", "10.1.2.3", "172.16.0.9", "172.31.255.1", "192.168.1.50", "169.254.169.254", "0.0.0.0", "100.64.0.1",
            "100.127.255.254", "224.0.0.1", "255.255.255.255", "::1", "::", "fe80::1", "fc00::1", "fd12:3456::1", "ff02::1",
            "::ffff:192.168.0.1", "64:ff9b::c0a8:1", "2002:c0a8:1::1", "::c0a8:1", "192.0.2.1", "198.18.0.1", "2001::1",
        )) {
            assertFalse(text, HostPolicy.isPublic(ip(text)))
        }
    }

    @Test fun publicAddressesAreAllowed() {
        for (text in listOf("8.8.8.8", "140.82.112.3", "100.63.255.255", "100.128.0.1", "172.15.0.1", "172.32.0.1", "2606:4700::1111", "64:ff9b::808:808", "2002:808:808::1")) {
            assertTrue(text, HostPolicy.isPublic(ip(text)))
        }
    }

    @Test fun oneBadAddressRefusesTheHost() {
        val mixed = { _: String -> listOf(ip("8.8.8.8"), ip("192.168.0.2")) }
        assertNotNull(HostPolicy.refusal("rebind.example", mixed))
        assertNull(HostPolicy.refusal("ok.example") { listOf(ip("8.8.8.8"), ip("2606:4700::1111")) })
    }

    @Test fun anUnknownHostIsAnErrorNotAnAllowance() {
        try {
            HostPolicy.refusal("nowhere.example") { emptyList() }
            fail("expected an IOException")
        } catch (e: IOException) {
            assertEquals("Could not find nowhere.example", e.message)
        }
    }

    @Test fun theRealFetchRefusesLocalHostsBeforeConnecting() {
        val fetch = UrlConnectionFetch()
        for (url in listOf("https://127.0.0.1/a.stl", "https://192.168.1.5:8080/a.stl", "https://[::1]/a.stl", "https://169.254.169.254/latest")) {
            try {
                fetch.get(url)
                fail("expected a refusal for $url")
            } catch (e: IOException) {
                assertTrue(e.message.orEmpty(), "private network" in e.message.orEmpty())
            }
        }
    }

    @Test fun aNameThatResolvesToAPrivateAddressIsRefused() {
        val fetch = UrlConnectionFetch(resolve = { listOf(ip("10.0.0.7")) })
        try {
            fetch.get("https://printables-cdn.example/a.stl")
            fail("expected a refusal")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty(), "private network" in e.message.orEmpty())
        }
    }

    @Test fun plainHttpAndEmptyAnswersAreIoErrors() {
        for ((fetch, url) in listOf(
            UrlConnectionFetch(resolve = { listOf(ip("8.8.8.8")) }) to "http://rebind.example/a.stl",
            UrlConnectionFetch(resolve = { emptyList() }) to "https://rebind.example/a.stl",
        )) {
            try {
                fetch.get(url)
                fail("expected an IOException for $url")
            } catch (e: IOException) {
                assertTrue(e.message.orEmpty(), true)
            }
        }
    }

    @Test fun aMalformedOrTrickyLinkIsAnIoErrorNotACrash() {
        val fetch = UrlConnectionFetch(resolve = { listOf(ip("8.8.8.8")) })
        for (url in listOf("https://user@192.168.0.1/a.stl", "https:///a.stl", "nonsense")) {
            try {
                fetch.get(url)
                fail("expected an IOException for $url")
            } catch (e: IOException) {
                assertTrue(e.message.orEmpty(), "not a valid address" in e.message.orEmpty())
            }
        }
    }

    @Test fun theDownloaderStopsAtARedirectToAPrivateHost() {
        val seen = mutableListOf<String>()
        val fetch = UrlConnectionFetch(resolve = { host -> listOf(ip(if (host == "evil.example") "8.8.8.8" else "192.168.0.1")) })
        val downloader = ModelDownloader({ url ->
            seen += url
            if (url.startsWith("https://evil.example")) {
                HttpReply(302, "https://192.168.0.1/admin", null, null, 0, java.io.ByteArrayInputStream(ByteArray(0)))
            } else {
                fetch.get(url)
            }
        })
        try {
            downloader.download("https://evil.example/x.stl", null, java.io.File(tmp.root, "dl.tmp"))
            fail("expected an IOException")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty(), "private network" in e.message.orEmpty())
        }
        assertEquals(listOf("https://evil.example/x.stl", "https://192.168.0.1/admin"), seen)
    }
}
