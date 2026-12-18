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

    /** Blocks until the slice ends. Writes [gcodePath] only on success. */
    fun slice(gcodePath: String): SliceOutcome

    /** Latest progress of a running [slice]. Any thread. */
    fun progress(): Progress

    /** Asks a running [slice] to stop. Any thread; no effect when idle. */
    fun cancel()
}
