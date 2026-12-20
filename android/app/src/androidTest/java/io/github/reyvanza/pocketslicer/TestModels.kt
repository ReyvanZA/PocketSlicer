package io.github.reyvanza.pocketslicer

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

object TestModels {
    val target: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val testAssets get() = InstrumentationRegistry.getInstrumentation().context.assets

    fun contentUri(name: String): Uri {
        val dir = File(target.cacheDir, "gcode").apply { mkdirs() }
        val file = File(dir, name)
        testAssets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
        return FileProvider.getUriForFile(target, "${target.packageName}.files", file)
    }

    fun copyAsset(name: String, target: File): File {
        target.parentFile?.mkdirs()
        testAssets.open(name).use { input -> target.outputStream().use { input.copyTo(it) } }
        return target
    }

    fun residentKib(pid: Int): Long =
        File("/proc/$pid/status").readLines().first { it.startsWith("VmRSS:") }
            .removePrefix("VmRSS:").trim().removeSuffix("kB").trim().toLong()
}
