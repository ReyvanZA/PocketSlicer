package io.github.reyvanza.pocketslicer.service

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build

/**
 * Why the engine process ended, as far as Android tells (Android 11+): a slice
 * that ran out of memory reads differently from a crash.
 */
object EngineExit {
    const val CRASHED = "The slicing engine stopped unexpectedly. Nothing was saved; you can slice again."
    const val OUT_OF_MEMORY =
        "The phone ran out of memory while slicing, so Android stopped the engine. Nothing was saved. " +
            "Close other apps and try again, or try a smaller model or lighter settings (for example normal instead of tree supports)."

    const val CRASHED_LOADING = "The slicing engine stopped unexpectedly while reading the file. Please try again."
    const val OUT_OF_MEMORY_LOADING =
        "The phone ran out of memory while reading the file, so Android stopped the engine. " +
            "Close other apps and try again, or try a smaller file."

    /** The message for an engine that died while reading a model or profile. */
    fun loadMessage(reason: Int?): String =
        if (reason == ApplicationExitInfo.REASON_LOW_MEMORY) OUT_OF_MEMORY_LOADING else CRASHED_LOADING

    /** The message for an engine that died with [reason] (an ApplicationExitInfo reason, or null when unknown). */
    fun message(reason: Int?): String = when (reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> OUT_OF_MEMORY
        else -> CRASHED
    }

    /** The newest exit reason of this app's engine process at or after [sinceMs], or null. */
    fun lastReason(context: Context, sinceMs: Long): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val am = context.getSystemService(ActivityManager::class.java) ?: return null
        val engine = context.packageName + ENGINE_PROCESS_SUFFIX
        return runCatching {
            am.getHistoricalProcessExitReasons(context.packageName, 0, 5)
                .firstOrNull { it.processName == engine && it.timestamp >= sinceMs }
                ?.reason
        }.getOrNull()
    }

    const val ENGINE_PROCESS_SUFFIX = ":engine"
}
