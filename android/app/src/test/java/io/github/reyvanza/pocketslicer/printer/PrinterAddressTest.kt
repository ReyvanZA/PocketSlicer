package io.github.reyvanza.pocketslicer.printer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        // wrong in other ways too: the generic message applies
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
}
