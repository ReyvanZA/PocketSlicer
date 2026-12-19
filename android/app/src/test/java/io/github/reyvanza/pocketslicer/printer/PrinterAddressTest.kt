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
