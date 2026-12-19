package io.github.reyvanza.pocketslicer.service

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.LoadOutcome
import io.github.reyvanza.pocketslicer.engine.ModelInfo
import io.github.reyvanza.pocketslicer.engine.ObjectSummary
import io.github.reyvanza.pocketslicer.engine.PlaceOutcome
import io.github.reyvanza.pocketslicer.engine.PreviewOutcome
import io.github.reyvanza.pocketslicer.engine.Placement
import io.github.reyvanza.pocketslicer.engine.PlateInfo
import io.github.reyvanza.pocketslicer.engine.OptionsOutcome
import io.github.reyvanza.pocketslicer.engine.ProfileOutcome
import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.engine.SaveOutcome
import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.engine.SliceOutcome
import io.github.reyvanza.pocketslicer.engine.SliceStats
import io.github.reyvanza.pocketslicer.engine.SlicingEngine
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Scriptable engine for SliceJobRunner tests. */
class FakeEngine : SlicingEngine {
    var profile = ProfileOutcome(true, "")
    var load = LoadOutcome(true, "")
    var validation = emptyList<EngineMessage>()
    /** Progress steps the slice walks through, one per [stepMs]. */
    var steps = listOf(10, 50, 99)
    var stepMs = 30L
    /** When set, slice() waits for cancel() (ignoring a cancel before it started, like the real engine). */
    var waitForCancel = false
    var sliceThrows: RuntimeException? = null
    /** Runs at the start of slice(), before the engine's cancel flag is cleared. */
    var beforeSlice: () -> Unit = {}

    val profilesLoaded = mutableListOf<String>()
    var closed = false
    @Volatile var cancelCalls = 0
    @Volatile private var progress = Progress(-1, "")
    @Volatile private var cancelLatch = CountDownLatch(1)
    val sliceStarted = CountDownLatch(1)

    var save = SaveOutcome(true, "")
    val profilesSaved = mutableListOf<String>()

    override fun loadProfile(path: String): ProfileOutcome { profilesLoaded += path; return profile }
    override fun saveProfile(path: String): SaveOutcome {
        profilesSaved += path
        if (save.ok) File(path).writeText("layer_height = 0.2\n")
        return save
    }
    override fun loadModel(path: String) = load

    /** What modelInfo() reports; placeModel() calls are recorded. */
    var info = ModelInfo(listOf(PlateInfo(0, "", 1)), 0, listOf(ObjectSummary("cube", 20.0, 20.0, 20.0)))
    val placements = mutableListOf<Placement>()
    /** Plate and centring of each placeModel() call. */
    val placeCalls get() = placements.map { it.plate to it.centerOnBed }
    override fun modelInfo() = info
    /** The order of setOptions() and placeModel() calls: "options", "place". */
    val order = mutableListOf<String>()
    override fun placeModel(placement: Placement): PlaceOutcome {
        order += "place"
        placements += placement
        if (placement.plate !in info.plates.indices) return PlaceOutcome(false, "The model has no plate ${placement.plate + 1}")
        info = info.copy(selected = placement.plate)
        return PlaceOutcome(true, "")
    }
    override fun validate() = validation

    /** What writePreview() answers; when ok it writes a stand-in file. Paths are recorded. */
    var preview = PreviewOutcome(true, "")
    val previews = mutableListOf<String>()
    override fun writePreview(path: String): PreviewOutcome {
        order += "preview"
        previews += path
        if (preview.ok) File(path).writeText("PSPV")
        return preview
    }

    /** What getProfileOptions() reports. */
    var profileValues = mapOf("layer_height" to "0.2", "wall_loops" to "3")
    /** When set, setOptions() refuses this key, keeping no change. */
    var refuseKey: String? = null
    /** Every setOptions() call, in order. */
    val optionCalls = mutableListOf<Map<String, String>>()
    var options = emptyMap<String, String>()

    override fun setOptions(overrides: Map<String, String>): OptionsOutcome {
        optionCalls += overrides
        order += "options"
        val refused = refuseKey?.takeIf { it in overrides }
        if (refused != null) {
            options = emptyMap()
            return OptionsOutcome(false, "Invalid value for $refused", refused)
        }
        options = overrides
        return OptionsOutcome(true)
    }

    override fun getProfileOptions(keys: List<String>) = keys.associateWith { profileValues[it].orEmpty() }

    var defs = listOf(SettingDef("sparse_infill_density", "Sparse infill density", "Strength", type = "percent"))
    override fun settingDefs() = defs

    override fun slice(gcodePath: String): SliceOutcome {
        beforeSlice()
        progress = Progress(-1, "")
        cancelLatch = CountDownLatch(1) // the real engine clears its cancel flag here
        sliceStarted.countDown()
        sliceThrows?.let { throw it }
        if (waitForCancel) {
            cancelLatch.await(5, TimeUnit.SECONDS)
            return SliceOutcome(false, true, "Canceled")
        }
        for (p in steps) {
            progress = Progress(p, "step $p")
            Thread.sleep(stepMs)
        }
        File(gcodePath).writeText("G28\n")
        return SliceOutcome(true, false, "", stats = SliceStats(60.0, 1000.0, 3.0, 10, 0.06, "PLA", 0.2))
    }

    var progressThrows = false
    override fun progress(): Progress {
        if (progressThrows) throw IllegalStateException("bad progress JSON")
        return progress
    }
    override fun cancel() { cancelCalls++; cancelLatch.countDown() }
    override fun close() { closed = true }
}
