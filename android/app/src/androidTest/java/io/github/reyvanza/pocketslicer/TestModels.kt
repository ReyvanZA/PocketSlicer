package io.github.reyvanza.pocketslicer

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/** Test files from test-corpus/generated and test-corpus/orca (the test APK's assets) as files and URIs. */
object TestModels {
    val target: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val testAssets get() = InstrumentationRegistry.getInstrumentation().context.assets

    /** Copies [name] to the app's shared cache folder and returns a content URI for it, as another app would send. */
    fun contentUri(name: String): Uri {
        val dir = File(target.cacheDir, "gcode").apply { mkdirs() } // the FileProvider's shared folder
        val file = File(dir, name)
        testAssets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
        return FileProvider.getUriForFile(target, "${target.packageName}.files", file)
    }

    /** Copies the test asset [name] (test-corpus/generated or test-corpus/orca) to [target]. */
    fun copyAsset(name: String, target: File): File {
        target.parentFile?.mkdirs()
        testAssets.open(name).use { input -> target.outputStream().use { input.copyTo(it) } }
        return target
    }

    /** Resident memory of process [pid] in KiB (same app, so /proc is readable). */
    fun residentKib(pid: Int): Long =
        File("/proc/$pid/status").readLines().first { it.startsWith("VmRSS:") }
            .removePrefix("VmRSS:").trim().removeSuffix("kB").trim().toLong()
}
