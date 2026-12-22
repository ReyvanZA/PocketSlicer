package io.github.reyvanza.pocketslicer.printer

import java.net.InetAddress
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IpLiteralTest {
    @Test fun validLiteralsGiveTheSameBytesAsThePlatformParser() {
        val v4 = listOf("0.0.0.0", "127.0.0.1", "192.168.1.50", "10.0.0.2", "255.255.255.255", "100.64.0.1")
        for (text in v4) assertArrayEquals(text, InetAddress.getByName(text).address, IpLiteral.parse(text))
        val v6 = listOf(
            "::", "::1", "fe80::1", "fd12:3456:789a:1::1", "2606:4700::1111", "1:2:3:4:5:6:7:8", "1::", "1:2:3:4:5:6::",
            "::2:3:4:5:6:7", "FD12::ABCD", "2001:db8::8:800:200c:417a", "1:2:3:4:5:6:1.2.3.4", "64:ff9b::8.8.8.8",
        )
        for (text in v6) assertArrayEquals(text, InetAddress.getByName("[$text]").address, IpLiteral.parse(text))
    }

    @Test fun anIpv4MappedLiteralKeepsItsSixteenBytes() {
        val bytes = IpLiteral.parse("::ffff:192.168.1.5")!!
        assertArrayEquals(byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 192.toByte(), 168.toByte(), 1, 5), bytes)
    }

    @Test fun aZoneNameIsLeftOut() {
        assertArrayEquals(IpLiteral.parse("fe80::1"), IpLiteral.parse("fe80::1%wlan0"))
        assertNull(IpLiteral.parse("fe80::1%"))
    }

    @Test fun whatIsNotALiteralIsRefused() {
        val bad = listOf(
            "", "192.168.1.256", "999.1.1.1", "192.168.1", "192.168.1.1.1", "192.168.01.5", "192.168..5", "1.2.3.a", "1.2.3.4444",
            "1.2.3.-4", " 1.2.3.4", "zz::1", "printer:7125", ":", ":::", "1::2::3", ":1::2", "1::2:", "1:2:3:4:5:6:7", "1:2:3:4:5:6:7:8:9",
            "1:2:3:4:5:6:7::8", "12345::1", "::1.2.3.4:5", "1.2.3.4::1", "::1.2.3", "::1.2.3.256", "1:2:3:4:5:6:7:1.2.3.4", "g::1", "%wlan0",
        )
        for (text in bad) assertNull(text, IpLiteral.parse(text))
    }
}
