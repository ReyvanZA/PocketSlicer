package io.github.reyvanza.pocketslicer.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun aLoadThatWasStoppedSaysSo() {
        val r = EngineJson.loadOutcome("""{"ok":false,"canceled":true,"error":"Canceled","notices":[]}""")
        assertFalse(r.ok)
        assertTrue(r.canceled)
        assertFalse(EngineJson.loadOutcome("""{"ok":false,"error":"Not a 3MF"}""").canceled)
    }

    @Test
    fun loadOutcomeWithTheObjectsOwnSettings() {
        val r = EngineJson.loadOutcome(
            """{"ok":true,"error":"","hasEmbeddedProfile":false,
               "notices":[{"severity":"info","text":"Own settings of \"tower\" are used: 2 settings","optionKey":""}],
               "noticesWithoutObjectSettings":[{"severity":"warning","text":"Own settings of \"tower\" ignored","optionKey":""}],
               "objectSettings":[{"object":"tower","scope":"height range","name":"20 to 30 mm","key":"layer_height","value":"0.16","objectIndex":3},
                                 {"object":"tower","scope":"object","name":"","key":"sparse_infill_density","value":"40%","objectIndex":3}]}""",
        )
        assertEquals(
            listOf(
                ObjectSetting("tower", ObjectSetting.HEIGHT_RANGE, "20 to 30 mm", "layer_height", "0.16", 3),
                ObjectSetting("tower", ObjectSetting.OBJECT, "", "sparse_infill_density", "40%", 3),
            ),
            r.objectSettings,
        )
        assertEquals(EngineMessage.Severity.INFO, r.notices(true).single().severity)
        assertEquals("Own settings of \"tower\" ignored", r.notices(false).single().text)
        assertEquals(r.objectSettings, EngineJson.objectSettings(EngineJson.encodeObjectSettings(r.objectSettings)))
    }

    @Test
    fun aLoadOutcomeWithoutObjectSettingsSaysTheSameWithTheSwitchOff() {
        val r = EngineJson.loadOutcome(
            """{"ok":true,"error":"","notices":[{"severity":"warning","text":"Modifier ignored","optionKey":""}]}""",
        )
        assertEquals(emptyList<ObjectSetting>(), r.objectSettings)
        assertEquals(r.notices, r.notices(false))
        assertEquals(r.notices, r.notices(true))
        assertEquals(emptyList<ObjectSetting>(), EngineJson.objectSettings(null))
        // A list entry that is not what the engine writes gives empty fields, not a crash.
        assertEquals(listOf(ObjectSetting("", "", "", "", "")), EngineJson.loadOutcome("""{"ok":true,"objectSettings":[{}]}""").objectSettings)
    }

    @Test
    fun guardedErrorParsesAsFailure() {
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
        assertThrows(IllegalArgumentException::class.java) { EngineJson.encodeOptions(mapOf("a=b" to "1")) }
        assertThrows(IllegalArgumentException::class.java) { EngineJson.encodeOptions(mapOf("" to "1")) }
        assertThrows(IllegalArgumentException::class.java) { EngineJson.encodeOptions(mapOf("a" to "1\n2")) }
        assertThrows(IllegalArgumentException::class.java) { EngineJson.encodeKeys(listOf("a\nb")) }
    }

    @Test
    fun modelInfoReadsPlatesAndObjects() {
        val json = """{"ok":true,"selected":1,"plates":[{"index":0,"name":"Cubes","objectCount":2},""" +
            """{"index":1,"name":"","objectCount":1}],"objects":[{"name":"cylinder","sizeX":30,"sizeY":30.25,""" +
            """"sizeZ":null,"instances":2,"parts":1,"negativeVolumes":1,"triangles":1234,"fits":true}],"fitScale":0.75}"""
        val info = EngineJson.modelInfo(json)
        assertEquals(listOf(PlateInfo(0, "Cubes", 2), PlateInfo(1, "", 1)), info.plates)
        assertEquals(1, info.selected)
        assertEquals(0.75, info.fitScale, 0.0)
        assertEquals(0.0, EngineJson.modelInfo("""{"ok":true,"fitScale":null}""").fitScale, 0.0)
        val o = info.objects.single()
        assertEquals("cylinder", o.name)
        assertEquals(30.25, o.sizeY, 0.0)
        assertTrue(o.sizeZ.isNaN())
        assertEquals(2, o.instances)
        assertEquals(1, o.negativeVolumes)
        // An object's place in the model comes from the engine; without it, its place in the list stands in.
        assertEquals(0, o.index)
        val indexed = EngineJson.modelInfo("""{"ok":true,"objects":[{"name":"a","index":4},{"name":"b"}]}""")
        assertEquals(listOf(4, 1), indexed.objects.map { it.index })
        assertEquals(1234L, o.triangles)
        assertTrue(o.fits)
    }

    @Test
    fun aFailedModelInfoThrows() {
        val e = assertThrows(IllegalStateException::class.java) { EngineJson.modelInfo("""{"ok":false,"error":"boom"}""") }
        assertEquals("boom", e.message)
    }

    @Test
    fun placeAndLoadOutcomes() {
        assertEquals(PlaceOutcome(false, "The model has no plate 3"), EngineJson.placeOutcome("""{"ok":false,"error":"The model has no plate 3"}"""))
        assertEquals(PlaceOutcome(true, ""), EngineJson.placeOutcome("""{"ok":true,"error":""}"""))
        assertTrue(EngineJson.loadOutcome("""{"ok":true,"error":"","hasEmbeddedProfile":true,"notices":[]}""").hasEmbeddedProfile)
        assertFalse(EngineJson.loadOutcome("""{"ok":false,"error":"x"}""").hasEmbeddedProfile)
    }

    @Test
    fun settingDefsAndTheNewResultFields() {
        val json = """{"ok":true,"settings":[{"key":"wall_loops","label":"Wall loops","category":"Strength","tooltip":"t",""" +
            """"type":"int","unit":"","part":"process","mode":"simple","enumValues":[],"enumLabels":[],"min":0},""" +
            """{"key":"support_type","label":"Type","category":"Support","type":"enum","enumValues":["normal(auto)"],""" +
            """"enumLabels":["Normal (auto)"]}]}"""
        val defs = EngineJson.settingDefs(json)
        assertEquals(2, defs.size)
        assertEquals(0.0, defs[0].min!!, 0.0)
        assertNull(defs[0].max)
        assertEquals(listOf("Normal (auto)"), defs[1].enumLabels)
        assertEquals("process", defs[1].part)
        assertThrows(IllegalStateException::class.java) { EngineJson.settingDefs("""{"ok":false,"error":"x"}""") }

        val s = EngineJson.sliceOutcome(
            """{"ok":true,"printTimeS":60,"filamentMm":1,"filamentG":2,"layerCount":3,"cost":0.5,"filamentType":"PETG","layerHeight":0.28}""",
        ).stats!!
        assertEquals(0.5, s.cost, 0.0)
        assertEquals("PETG", s.filamentType)
        assertEquals(0.28, s.layerHeight, 0.0)
        assertTrue(EngineJson.sliceOutcome("""{"ok":true}""").stats!!.cost.isNaN())
    }
}
