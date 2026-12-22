package io.github.reyvanza.pocketslicer.printer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrinterAddressTest {
    private fun parsed(text: String) = PrinterAddress.parse(text)?.toString()

    @Test fun bareHostOrIpGetsHttp() {
        assertEquals("http://192.168.1.50", parsed("192.168.1.50"))
        assertEquals("http://ender3.local", parsed(" Ender3.local "))
    }

    @Test fun keepsSchemeAndPort() {
        assertEquals("https://printer.example:8443", parsed("https://printer.example:8443"))
        assertEquals("http://192.168.1.50:7125", parsed("192.168.1.50:7125"))
    }

    @Test fun pastedMainsailPageKeepsOnlyTheServer() {
        assertEquals("http://192.168.1.50", parsed("http://192.168.1.50/files?x=1#top"))
        assertEquals("http://192.168.1.50", parsed("http://192.168.1.50/"))
    }

    @Test fun rejectsWhatIsNotAnAddress() {
        assertNull(parsed(""))
        assertNull(parsed("   "))
        assertNull(parsed("my printer"))
        assertNull(parsed("ftp://192.168.1.50"))
        assertNull(parsed("http://"))
        assertNull(parsed("http://user:pw@host"))
    }

    @Test fun portsOutsideTheValidRangeAreRefused() {
        for (bad in listOf("192.168.1.50:0", "192.168.1.50:99999", "http://ender3.local:65536", "host:-5")) {
            assertNull(bad, parsed(bad))
        }
        assertEquals("http://host:65535", parsed("host:65535"))
        assertEquals("http://host:1", parsed("host:1"))
        assertEquals("The port must be a number from 1 to 65535", PrinterAddress.portProblem("192.168.1.50:0"))
        assertEquals("The port must be a number from 1 to 65535", PrinterAddress.portProblem("192.168.1.50:99999"))
        assertNull(PrinterAddress.portProblem("192.168.1.50:7125"))
        assertNull(PrinterAddress.portProblem("192.168.1.50"))
        assertNull(PrinterAddress.portProblem("my printer"))
        val message = "The port must be a number from 1 to 65535"
        for (bad in listOf("host:-5", "host:abc", "host:99999999999", "http://host:0/#/", "https://host:65536", "[::1]:70000")) {
            assertEquals(bad, message, PrinterAddress.portProblem(bad))
            assertNull(bad, parsed(bad))
        }
        for (other in listOf("ftp://host:0", "user:pw@host:0", ":0", "http://:80x")) assertNull(other, PrinterAddress.portProblem(other))
        assertNull(PrinterAddress.portProblem("[::1]:7125"))
    }

    @Test fun viewerLinkLoadsTheFile() {
        val a = PrinterAddress.parse("192.168.1.50")!!
        assertEquals(
            "http://192.168.1.50/viewer?filename=gcodes%2Fcube%20v2_PLA%2B_0.2mm.gcode",
            a.viewerUrl("cube v2_PLA+_0.2mm.gcode"),
        )
        assertEquals("http://192.168.1.50/", a.dashboardUrl)
        assertEquals("http://192.168.1.50/server/info", a.api("/server/info"))
        assertEquals("192.168.1.50", a.host)
    }

    @Test fun plainHttpIsOnlyForTheHomeNetwork() {
        for (ok in listOf("http://192.168.1.50", "http://10.0.0.2:7125", "http://172.16.5.1", "http://169.254.1.1", "http://127.0.0.1",
            "http://100.101.102.103", "http://ender3", "http://ender3.local:80", "http://[fd12::1]", "http://[::1]")) {
            assertNotNull(ok, parsed(ok))
        }
        for (bad in listOf("http://printer.example", "http://8.8.8.8", "http://1.2.3.4:7125", "http://[2606:4700::1111]", "http://192.168.1.50.example.com")) {
            assertNull(bad, parsed(bad))
        }
        assertEquals("https://printer.example", parsed("https://printer.example"))
    }

    @Test fun anAddressTypedWithoutASchemeGetsHttpsUnlessItIsLocal() {
        assertEquals("https://printer.example", parsed("printer.example"))
        assertEquals("https://printer.example:8443", parsed("printer.example:8443"))
        assertEquals("http://192.168.1.50", parsed("192.168.1.50"))
        assertEquals("http://ender3", parsed("ender3"))
        assertEquals("http://ender3.local:7125", parsed("ender3.local:7125"))
    }

    @Test fun refusedHttpToAPublicHostSaysWhy() {
        assertNotNull(PrinterAddress.cleartextProblem("http://printer.example"))
        assertTrue(PrinterAddress.cleartextProblem("http://printer.example")!!.contains("https://"))
        assertNull(PrinterAddress.cleartextProblem("http://192.168.1.50"))
        assertNull(PrinterAddress.cleartextProblem("https://printer.example"))
        assertNull(PrinterAddress.cleartextProblem("printer.example"))
    }

    @Test fun homeNetworkNamesAndEdgeAddresses() {
        for (ok in listOf("http://ender3.lan", "http://printer.home.arpa", "http://fritz.box", "http://ender3.localdomain", "http://[::ffff:192.168.1.5]", "http://172.31.0.1", "http://ENDER3.LOCAL")) {
            assertNotNull(ok, parsed(ok))
        }
        for (bad in listOf("http://[::ffff:8.8.8.8]", "http://999.1.1.1", "http://172.32.0.1", "HTTP://Printer.Example", "http://100.128.0.1")) {
            assertNull(bad, parsed(bad))
        }
        assertEquals("http://ender3.lan", parsed("ender3.lan"))
    }

    @Test fun anAddressSavedByAnEarlierVersionStillLoads() {
        assertNull(PrinterAddress.parse("http://printer.mydomain.net"))
        assertEquals("http://printer.mydomain.net", PrinterAddress.parseStored("http://printer.mydomain.net")?.toString())
        assertNull(PrinterAddress.parseStored("ftp://printer.mydomain.net"))
    }

    @Test fun aMistypedIpAddressIsRefusedWithoutANameLookup() {
        for (bad in listOf("192.168.1.256", "192.168.01.5", "999.1.1.1", "192.168.1.256:7125", "[zz::1]", "[1::2::3]", "[fe80::1%]")) {
            assertEquals(bad, false, PrinterAddress.isLocalHost(bad.substringBefore(":7125")))
            assertEquals(bad, "https", PrinterAddress.defaultScheme(bad))
            assertNull(bad, parsed(bad))
        }
        assertTrue(PrinterAddress.isLocalHost("192.168.1.255"))
        assertTrue(PrinterAddress.isLocalHost("[fe80::1%wlan0]"))
        assertTrue(PrinterAddress.isLocalHost("[fec0::1]"))
        assertEquals(false, PrinterAddress.isLocalHost("[2606:4700::1111]"))
    }
}
