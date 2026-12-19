package io.github.reyvanza.pocketslicer

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.model.ModelImporter
import io.github.reyvanza.pocketslicer.service.EngineClient
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.SliceJob
import io.github.reyvanza.pocketslicer.ui.ProfileBasics
import io.github.reyvanza.pocketslicer.ui.QuickSettings
import io.github.reyvanza.pocketslicer.ui.SupportChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Quick settings through the real engine process: the profile's values, and changes reaching the G-code. */
@RunWith(AndroidJUnit4::class)
class SliceSettingsTest {
    private val context get() = TestModels.target

    @Test
    fun quickSettingsReachTheGcodeAndDoNotCarryOver(): Unit = runBlocking(Dispatchers.Main) {
        val client = EngineClient(context)
        try {
            val profile = ProfileBasics.from(withTimeout(60_000) { client.profileValues(ProfileBasics.KEYS) })
            // The built-in profile: Rey's Ender 3 Pro project.
            // `checked` (the values for the check before slicing) is read too, but is not what this test is about.
            assertEquals(ProfileBasics(0.2, 0.12, 0.32, 3, 0.65, 0.65, SupportChoice.NORMAL, false, "default", 0.2), profile.copy(checked = emptyMap()))

            val importer = ModelImporter(context.contentResolver, File(context.cacheDir, "import"))
            val model = withContext(Dispatchers.IO) { importer.import(TestModels.contentUri("cube_20mm.stl")) }
            val out = File(context.cacheDir, "gcode-run/settings.gcode")

            val changed = QuickSettings(layerHeight = 0.28, walls = 2, support = SupportChoice.TREE, buildPlateOnly = true)
            val first = withTimeout(120_000) {
                client.slice(SliceJob(1, model.file.path, out.path, model.displayName, changed.overrides(profile))) {}
            }
            assertEquals(first.error, JobResult.Status.OK, first.status)
            val gcode = withContext(Dispatchers.IO) { out.readText() }
            for (line in listOf("; layer_height = 0.28", "; wall_loops = 2", "; support_type = tree(auto)", "; support_on_build_plate_only = 1")) {
                assertTrue(line, gcode.contains(line))
            }

            // The profile's values are unchanged for the screen, and the next job slices with the profile.
            assertEquals(profile, ProfileBasics.from(client.profileValues(ProfileBasics.KEYS)))
            val second = withTimeout(120_000) { client.slice(SliceJob(2, model.file.path, out.path, model.displayName)) {} }
            assertEquals(second.error, JobResult.Status.OK, second.status)
            val plain = withContext(Dispatchers.IO) { out.readText() }
            assertTrue(plain.contains("; layer_height = 0.2\n"))
            assertTrue(plain.contains("; wall_loops = 3\n"))
            assertTrue(plain.contains("; support_type = normal(auto)\n"))

            // A value the engine refuses fails the job with its name instead of slicing.
            val bad = withTimeout(60_000) {
                client.slice(SliceJob(3, model.file.path, out.path, model.displayName, mapOf("support_type" to "sideways"))) {}
            }
            assertEquals(JobResult.Status.FAILED, bad.status)
            assertTrue(bad.error, bad.error.contains("support_type"))
        } finally {
            client.close()
        }
    }
}
