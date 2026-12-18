package io.github.reyvanza.pocketslicer.service

import java.io.File
import java.io.InputStream

/**
 * Copies the engine's data files and the built-in profile out of the APK
 * (assets/engine/, made by app/build.gradle.kts) into a folder the native code
 * can read. Each installed build gets its own folder, named by [stamp], and
 * older ones are removed. The copy is made under a temporary name and renamed
 * when complete, so a copy cut short by a crash is never used.
 */
class EngineAssets(
    private val baseDir: File,
    private val stamp: String,
    private val list: (String) -> Array<String>?,
    private val open: (String) -> InputStream,
) {
    val dir: File get() = File(baseDir, "engine-$stamp")
    val resourcesDir: File get() = File(dir, "resources")
    val profile: File get() = File(dir, "builtin_profile.3mf")

    /** Returns [dir], copying the files first if this build has not yet. */
    fun ensure(): File {
        if (File(dir, COMPLETE).isFile) return dir
        baseDir.mkdirs()
        val tmp = File(baseDir, "engine-$stamp.partial")
        tmp.deleteRecursively()
        copyTree(ASSET_ROOT, tmp)
        check(File(tmp, "builtin_profile.3mf").isFile && File(tmp, "resources/info").isDirectory) {
            "The app was built without its engine files"
        }
        File(tmp, COMPLETE).writeText(stamp)
        dir.deleteRecursively()
        check(tmp.renameTo(dir)) { "Could not install the engine files in $dir" }
        baseDir.listFiles()?.forEach { if (it.name.startsWith("engine-") && it != dir) it.deleteRecursively() }
        return dir
    }

    private fun copyTree(assetPath: String, target: File) {
        val children = list(assetPath).orEmpty()
        if (children.isEmpty()) {
            // AssetManager.list() gives an empty array for a file.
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
