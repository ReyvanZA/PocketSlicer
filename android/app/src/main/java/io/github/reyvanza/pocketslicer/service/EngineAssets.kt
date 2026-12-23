package io.github.reyvanza.pocketslicer.service

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import java.io.File
import java.io.InputStream

class EngineAssets(
    private val baseDir: File,
    private val stamp: String,
    private val list: (String) -> Array<String>?,
    private val open: (String) -> InputStream,
) {
    val dir: File get() = File(baseDir, "engine-$stamp")
    val resourcesDir: File get() = File(dir, "resources")
    val profile: File get() = File(dir, "builtin_profile.3mf")

    fun ensure(): File {
        if (File(dir, COMPLETE).isFile) return dir
        baseDir.mkdirs()
        val tmp = File(baseDir, "engine-$stamp.partial")
        tmp.deleteRecursively()
        copyTree(ASSET_ROOT, tmp)
        check(File(tmp, "builtin_profile.3mf").isFile && File(tmp, "resources/info").isDirectory) {
            Texts.of(R.string.engine_files_missing)
        }
        File(tmp, COMPLETE).writeText(stamp)
        dir.deleteRecursively()
        check(tmp.renameTo(dir)) { Texts.of(R.string.engine_files_not_installed, dir) }
        baseDir.listFiles()?.forEach { if (it.name.startsWith("engine-") && it != dir) it.deleteRecursively() }
        return dir
    }

    /**
     * The engine's scratch folder, emptied. A model can leave a full copy of itself in there when
     * the engine process is stopped in the middle of reading it, and nothing else would remove it.
     * Only for the start of the engine process, before anything is read.
     */
    fun freshScratch(dir: File): File {
        dir.listFiles()?.forEach { it.deleteRecursively() }
        dir.mkdirs()
        return dir
    }

    private fun copyTree(assetPath: String, target: File) {
        val children = list(assetPath).orEmpty()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            open(assetPath).use { input -> target.outputStream().use { input.copyTo(it) } }
            return
        }
        target.mkdirs()
        for (child in children) copyTree("$assetPath/$child", File(target, child))
    }

    companion object {
        const val ASSET_ROOT = "engine"
        private const val COMPLETE = ".complete"
    }
}
