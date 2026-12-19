package io.github.reyvanza.pocketslicer.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactorTest {
    private val secrets = listOf("s3cretKEY99", "http://192.168.1.50", "192.168.1.50")
    private val r = Redactor(secrets)

    @Test
    fun hidesTheSavedKeyAndAddressWherever() {
        val out = r.redact("Upload to http://192.168.1.50/server/files failed (key s3cretKEY99), host 192.168.1.50")
        assertFalse(out.contains("192.168.1.50"))
        assertFalse(out.contains("s3cretKEY99"))
        assertTrue(out.contains("/server/files"))
    }

    @Test
    fun matchingIgnoresCase() {
        assertFalse(Redactor(listOf("Ender3.Local")).redact("connect ENDER3.local failed").contains("ender3", ignoreCase = true))
    }

    @Test
    fun hidesHeadersAndKeyValuesEvenWhenNotSaved() {
        val none = Redactor()
        assertEquals("X-Api-Key: [hidden]", none.redact("X-Api-Key: abc123"))
        assertEquals("apikey=[hidden]&x=1", none.redact("apikey=abc123&x=1"))
        assertEquals("""{"token":"[hidden]"}""", none.redact("""{"token":"abc123"}"""))
        assertEquals("Authorization: [hidden]", none.redact("Authorization: Bearer abc123"))
        assertEquals("password: [hidden]", none.redact("password: hunter2"))
    }

    @Test
    fun hidesAddressesNotSavedAnyMore() {
        val none = Redactor()
        assertEquals("GET http://[address hidden]/printer/info", none.redact("GET http://10.0.0.7:7125/printer/info"))
        assertEquals("to https://[address hidden]/x", none.redact("to https://user:pw@mainsail.example.com:8443/x"))
        assertEquals("host [address hidden] down", none.redact("host 10.0.0.7:80 down"))
        assertEquals("host [address hidden] down", none.redact("host ender3.local down"))
        assertEquals("host [address hidden] down", none.redact("host my-printer.lan.local:7125 down"))
    }

    @Test
    fun leavesOrdinaryLogTextAlone() {
        val line = "07-01 12:00:00.000  123  456 I SliceService: Slice job 7 DONE, engine 2.5.3, layer 0.2, 3.5.1"
        assertEquals(line, Redactor(secrets).redact(line))
        assertEquals("tokens used: 5", Redactor().redact("tokens used: 5"))
    }

    @Test
    fun ignoresBlankAndTooShortSecrets() {
        // A "key" of one letter would otherwise wipe every such letter from the log.
        val out = Redactor(listOf("", " ", "a", "ab")).redact("banana and abacus")
        assertEquals("banana and abacus", out)
    }

    @Test
    fun longerSecretsGoFirst() {
        val out = Redactor(listOf("192.168.1.50", "http://192.168.1.50:7125")).redact("at http://192.168.1.50:7125/x")
        assertEquals("at [hidden]/x", out)
    }

    @Test
    fun hidesTheWholeAuthorizationValue() {
        val none = Redactor()
        assertEquals("Authorization: [hidden]", none.redact("Authorization: Basic dXNlcjpwdw=="))
        assertEquals("Authorization: [hidden]", none.redact("Authorization: Token abc123"))
    }

    @Test
    fun hidesIpv6ButNotClockTimes() {
        val none = Redactor()
        assertEquals("connect to /[address hidden] refused", none.redact("connect to /fd00::5 refused"))
        assertEquals("on [address hidden] now", none.redact("on fe80::1c2:3ff:fe4:5678%wlan0 now"))
        assertEquals("[address hidden]", none.redact("2001:db8:0:0:0:0:0:1"))
        assertEquals("[address hidden]", none.redact("::1"))
        val line = "12-19 12:00:00.123 I Tag: at 12:00:00 done"
        assertEquals(line, none.redact(line))
    }
}
