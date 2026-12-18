package io.github.reyvanza.pocketslicer.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// The JSON strings here are what engine/tests/test_bridge.cpp checks the native side writes.
class EngineJsonTest {
    @Test
    fun loadOutcomeWithNotices() {
        val r = EngineJson.loadOutcome(
            """{"ok":true,"error":"","hasEmbeddedProfile":true,"notices":[{"severity":"warning","text":"Modifier ignored","optionKey":"brim_width"}]}""",
        )
        assertTrue(r.ok)
        assertEquals(listOf(EngineMessage(EngineMessage.Severity.WARNING, "Modifier ignored", "brim_width")), r.notices)
    }

    @Test
    fun guardedErrorParsesAsFailure() {
        // bridge::guarded() writes only ok and error.
        val json = """{"ok":false,"error":"Engine error: bad_alloc"}"""
        assertEquals(LoadOutcome(false, "Engine error: bad_alloc"), EngineJson.loadOutcome(json))
        assertEquals(ProfileOutcome(false, "Engine error: bad_alloc"), EngineJson.profileOutcome(json))
        val slice = EngineJson.sliceOutcome(json)
        assertFalse(slice.ok)
        assertFalse(slice.canceled)
        assertNull(slice.stats)
        assertEquals(listOf(EngineMessage(EngineMessage.Severity.ERROR, "Engine error: bad_alloc")), EngineJson.validation(json))
    }

    @Test
    fun sliceOutcomeWithNullNumber() {
        val r = EngineJson.sliceOutcome(
            """{"ok":true,"canceled":false,"error":"","warnings":[{"severity":"error","text":"x","optionKey":""},""" +
                """{"severity":"info","text":"y","optionKey":""}],"printTimeS":1234.5,"filamentMm":0.1,"filamentG":null,"layerCount":100}""",
        )
        assertTrue(r.ok)
        assertEquals(1234.5, r.stats!!.printTimeS, 0.0)
        assertEquals(0.1, r.stats!!.filamentMm, 0.0)
        assertTrue(r.stats!!.filamentG.isNaN())
        assertEquals(100, r.stats!!.layerCount)
        assertEquals(listOf(EngineMessage.Severity.ERROR, EngineMessage.Severity.INFO), r.warnings.map { it.severity })
    }

    @Test
    fun canceledSlice() {
        val r = EngineJson.sliceOutcome("""{"ok":false,"canceled":true,"error":"Canceled","warnings":[],"printTimeS":0,"filamentMm":0,"filamentG":0,"layerCount":0}""")
        assertTrue(r.canceled)
        assertNull(r.stats)
    }

    @Test
    fun validationMessagesAndProgress() {
        val v = EngineJson.validation("""{"ok":true,"messages":[{"severity":"error","text":"Too big","optionKey":"bed"}]}""")
        assertEquals(listOf(EngineMessage(EngineMessage.Severity.ERROR, "Too big", "bed")), v)
        assertEquals(Progress(10, "Generating \"skirt\""), EngineJson.progress("""{"percent":10,"stage":"Generating \"skirt\""}"""))
        assertEquals(Progress(-1, ""), EngineJson.progress("""{"percent":-1,"stage":""}"""))
    }

    @Test
    fun profileSubstitutedKeys() {
        val r = EngineJson.profileOutcome("""{"ok":false,"error":"bad","substitutedKeys":["a","b\"c"]}""")
        assertEquals(listOf("a", "b\"c"), r.substitutedKeys)
    }

    @Test
    fun profileInfoUnknownKeysAndProblems() {
        val r = EngineJson.profileOutcome(
            """{"ok":true,"error":"","substitutedKeys":[],"unknownKeys":["future_key"],
            "info":{"printerName":"Ender-3 Pro 0.6 nozzle","filamentName":"PLA","processName":"PLA 0.20mm 0.6",
            "source":"OrcaSlicer 2.5.3","printerKeys":120,"filamentKeys":90,"processKeys":300},
            "problems":[{"severity":"error","text":"too thin","optionKey":"wall_loops"}]}""",
        )
        assertEquals(listOf("future_key"), r.unknownKeys)
        assertEquals(ProfileInfo("Ender-3 Pro 0.6 nozzle", "PLA", "PLA 0.20mm 0.6", "OrcaSlicer 2.5.3", 120, 90, 300), r.info)
        assertEquals(listOf(EngineMessage(EngineMessage.Severity.ERROR, "too thin", "wall_loops")), r.problems)
        // A failure built from an exception has none of them.
        assertEquals(ProfileInfo(), EngineJson.profileOutcome("""{"ok":false,"error":"x"}""").info)
    }

    @Test
    fun saveOutcome() {
        assertEquals(SaveOutcome(true, ""), EngineJson.saveOutcome("""{"ok":true,"error":""}"""))
        assertEquals(SaveOutcome(false, "No profile loaded"), EngineJson.saveOutcome("""{"ok":false,"error":"No profile loaded"}"""))
    }

    @Test
    fun optionsOutcome() {
        assertTrue(EngineJson.optionsOutcome("""{"ok":true,"error":"","optionKey":""}""").ok)
        val bad = EngineJson.optionsOutcome("""{"ok":false,"error":"Invalid value for support_type: x","optionKey":"support_type"}""")
        assertFalse(bad.ok)
        assertEquals("support_type", bad.optionKey)
        // guarded() output has no optionKey.
        assertEquals(OptionsOutcome(false, "Engine error: boom", ""), EngineJson.optionsOutcome("""{"ok":false,"error":"Engine error: boom"}"""))
    }

    @Test
    fun optionValues() {
        val v = EngineJson.optionValues("""{"ok":true,"values":{"layer_height":"0.2","no_such_setting":""}}""")
        assertEquals(mapOf("layer_height" to "0.2", "no_such_setting" to ""), v)
        val e = assertThrows(IllegalStateException::class.java) { EngineJson.optionValues("""{"ok":false,"error":"Engine error: x"}""") }
        assertEquals("Engine error: x", e.message)
    }

    @Test
    fun optionsEncodeAsLines() {
        assertEquals("", EngineJson.encodeOptions(emptyMap()))
        assertEquals(
            "layer_height=0.28\nfilename_format={a}=b\n",
            EngineJson.encodeOptions(linkedMapOf("layer_height" to "0.28", "filename_format" to "{a}=b")),
        )
        assertEquals("layer_height\nwall_loops\n", EngineJson.encodeKeys(listOf("layer_height", "wall_loops")))
        // What the bridge could not split back is refused here, not sent.
        assertThrows(IllegalArgumentException::class.java) { EngineJson.encodeOptions(mapOf("a=b" to "1")) }
        assertThrows(IllegalArgumentException::class.java) { EngineJson.encodeOptions(mapOf("" to "1")) }
        assertThrows(IllegalArgumentException::class.java) { EngineJson.encodeOptions(mapOf("a" to "1\n2")) }
        assertThrows(IllegalArgumentException::class.java) { EngineJson.encodeKeys(listOf("a\nb")) }
    }
}
