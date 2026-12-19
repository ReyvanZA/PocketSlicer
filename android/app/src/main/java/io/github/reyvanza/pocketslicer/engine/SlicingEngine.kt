package io.github.reyvanza.pocketslicer.engine

/**
 * What the slicing service needs from the engine. [NativeEngine] is the real
 * one; tests use a fake. Calls other than [cancel] and [progress] come from one
 * thread at a time.
 */
interface SlicingEngine : AutoCloseable {
    fun loadProfile(path: String): ProfileOutcome

    /** Writes the loaded profile, without changes, as an .ini that [loadProfile] reads back. */
    fun saveProfile(path: String): SaveOutcome
    fun loadModel(path: String): LoadOutcome
    fun validate(): List<EngineMessage>

    /** The loaded model's plates and the selected plate's objects. Fit needs a profile. */
    fun modelInfo(): ModelInfo

    /** Chooses the plate to slice and applies the model tools of [placement]. */
    fun placeModel(placement: Placement): PlaceOutcome

    /**
     * Writes the selected plate, as [placeModel] left it, for the 3D viewer
     * (format: Engine::write_preview in engine/include/pocketslicer/engine.h).
     */
    fun writePreview(path: String): PreviewOutcome

    /**
     * Replaces every earlier setting change with [overrides] (OrcaSlicer keys and
     * text values) on top of the profile. All or nothing: when one is refused,
     * none applies. An empty map brings back the profile's own values.
     */
    fun setOptions(overrides: Map<String, String>): OptionsOutcome

    /**
     * The profile's own values of [keys]: without [setOptions] changes or the
     * loaded model's plate settings. An unknown key gives "".
     */
    fun getProfileOptions(keys: List<String>): Map<String, String>

    /** The settings the advanced list offers; the same for every call. */
    fun settingDefs(): List<SettingDef>

    /** Blocks until the slice ends. Writes [gcodePath] only on success. */
    fun slice(gcodePath: String): SliceOutcome

    /** Latest progress of a running [slice]. Any thread. */
    fun progress(): Progress

    /** Asks a running [slice] to stop. Any thread; no effect when idle. */
    fun cancel()
}
