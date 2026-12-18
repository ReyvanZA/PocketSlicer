package io.github.reyvanza.pocketslicer.engine

/**
 * The OrcaSlicer engine through JNI (engine/jni/pocketslicer_jni.cpp). Only the
 * engine process (SliceService) creates one: a native crash then ends that
 * process and not the app.
 */
class NativeEngine private constructor(handle: Long) : SlicingEngine {

    // Read by cancel() and progress() from other threads.
    @Volatile private var handle: Long = handle

    override fun loadProfile(path: String) = EngineJson.profileOutcome(nativeLoadProfile(live(), path))

    override fun loadModel(path: String) = EngineJson.loadOutcome(nativeLoadModel(live(), path))

    override fun validate() = EngineJson.validation(nativeValidate(live()))

    override fun slice(gcodePath: String) = EngineJson.sliceOutcome(nativeSlice(live(), gcodePath))

    override fun progress() = EngineJson.progress(nativeProgress(live()))

    override fun cancel() {
        val h = handle
        if (h != 0L) nativeCancel(h)
    }

    /** Frees the native engine. Must not run while another call is in progress. */
    override fun close() {
        val h = handle
        handle = 0L
        if (h != 0L) nativeDestroy(h)
    }

    private fun live(): Long {
        check(handle != 0L) { "NativeEngine is closed" }
        return handle
    }

    companion object {
        init {
            System.loadLibrary("pocketslicer_jni")
        }

        /** Engine version, e.g. "2.5.3". */
        val version: String get() = nativeEngineVersion()

        /**
         * Sets the engine's data folder (OrcaSlicer's info/ and flush/) and its
         * scratch folder for 3MF loading. Call once per process before [create].
         */
        fun setDirectories(resourcesDir: String, temporaryDir: String) = nativeSetDirs(resourcesDir, temporaryDir)

        fun create(): NativeEngine {
            val h = nativeCreate()
            if (h == 0L) throw OutOfMemoryError("Could not create the native engine")
            return NativeEngine(h)
        }

        // Only for this class; public because JNI binds them as static methods of NativeEngine.
        @JvmStatic external fun nativeEngineVersion(): String
        @JvmStatic external fun nativeSetDirs(resources: String, temporary: String)
        @JvmStatic external fun nativeCreate(): Long
        @JvmStatic external fun nativeDestroy(handle: Long)
        @JvmStatic external fun nativeLoadProfile(handle: Long, path: String): String
        @JvmStatic external fun nativeLoadModel(handle: Long, path: String): String
        @JvmStatic external fun nativeValidate(handle: Long): String
        @JvmStatic external fun nativeSlice(handle: Long, gcodePath: String): String
        @JvmStatic external fun nativeProgress(handle: Long): String
        @JvmStatic external fun nativeCancel(handle: Long)
    }
}
