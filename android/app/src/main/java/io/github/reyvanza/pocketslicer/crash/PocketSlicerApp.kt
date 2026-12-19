package io.github.reyvanza.pocketslicer.crash

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.os.Build
import androidx.annotation.RequiresApi
import io.github.reyvanza.pocketslicer.BuildConfig
import io.github.reyvanza.pocketslicer.service.EngineExit
import java.io.File

/** Installs the opt-in crash reports (CrashReports) in the app and engine processes. */
class PocketSlicerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val reports = reports(this)
        val process = processName()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { reports.recordCrash(process, thread.name, error) }
            previous?.uncaughtException(thread, error)
        }
        // The app process reads what Android recorded about earlier process ends,
        // which covers native engine crashes that no Java handler sees.
        if (!process.contains(':') && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && reports.enabled) {
            runCatching { recordExits(reports) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun recordExits(reports: CrashReports) {
        val am = getSystemService(ActivityManager::class.java) ?: return
        for (exit in am.getHistoricalProcessExitReasons(packageName, 0, 10).sortedBy { it.timestamp }) {
            val reason = reasonName(exit.reason, exit.processName.endsWith(EngineExit.ENGINE_PROCESS_SUFFIX)) ?: continue
            reports.recordExit(exit.processName, reason, exit.description.orEmpty(), exit.timestamp)
        }
    }

    private fun processName(): String = Application.getProcessName()

    companion object {
        fun about(): String = "PocketSlicer ${BuildConfig.VERSION_NAME} (${BuildConfig.SOURCE_REVISION.take(12)}), " +
            "engine ${BuildConfig.ENGINE_VERSION}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}"

        fun reports(app: Application): CrashReports = CrashReports(File(app.filesDir, "crash-reports"), about = about())

        /**
         * The process ends worth a report; null for the rest. Java crashes are
         * left out (the handler above already kept them), and so are low-memory
         * kills of the app process, which are Android tidying up in the background;
         * the engine only runs while slicing, so its low-memory end is a failed slice.
         */
        fun reasonName(reason: Int, engine: Boolean): String? = when (reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
            ApplicationExitInfo.REASON_ANR -> "not responding"
            ApplicationExitInfo.REASON_LOW_MEMORY -> if (engine) "out of memory" else null
            else -> null
        }
    }
}
