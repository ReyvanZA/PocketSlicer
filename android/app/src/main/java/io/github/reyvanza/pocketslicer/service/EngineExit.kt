package io.github.reyvanza.pocketslicer.service

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts

object EngineExit {
    val CRASHED get() = Texts.of(R.string.engine_crashed)
    val OUT_OF_MEMORY get() = Texts.of(R.string.engine_out_of_memory)

    val CRASHED_LOADING get() = Texts.of(R.string.engine_crashed_loading)
    val OUT_OF_MEMORY_LOADING get() = Texts.of(R.string.engine_out_of_memory_loading)

    fun loadMessage(reason: Int?): String =
        if (reason == ApplicationExitInfo.REASON_LOW_MEMORY) OUT_OF_MEMORY_LOADING else CRASHED_LOADING

    fun message(reason: Int?): String = when (reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> OUT_OF_MEMORY
        else -> CRASHED
    }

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
