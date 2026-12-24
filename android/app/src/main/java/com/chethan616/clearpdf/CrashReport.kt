package com.chethan616.clearpdf

import android.content.Context
import android.os.Build
import java.io.File

/**
 * When Artefact closes on an error, what happened is written to a file in its own storage (nothing
 * leaves the phone), and the next launch offers to share it (#210: "the app closes after ten
 * minutes", with no log to go on).
 */
object CrashReport {
    private const val FILE = "last_crash.txt"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()
                val text = buildString {
                    appendLine("Artefact $version")
                    appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
                    val am = app.getSystemService(android.app.ActivityManager::class.java)
                    if (am != null) {
                        val mem = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
                        appendLine("Memory: ${mem.availMem / 1048576} of ${mem.totalMem / 1048576} MB free, heap ${am.memoryClass}/${am.largeMemoryClass} MB, low RAM ${am.isLowRamDevice}")
                    }
                    appendLine("Thread: ${thread.name}")
                    appendLine()
                    appendLine(error.stackTraceToString().take(12000))
                }
                File(app.filesDir, FILE).writeText(text)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** The report from the last time Artefact closed on an error, taken (it is offered once). */
    fun take(context: Context): String? {
        val f = File(context.filesDir, FILE)
        if (!f.exists()) return null
        val text = runCatching { f.readText() }.getOrNull()
        f.delete()
        return text?.takeIf { it.isNotBlank() }
    }
}
