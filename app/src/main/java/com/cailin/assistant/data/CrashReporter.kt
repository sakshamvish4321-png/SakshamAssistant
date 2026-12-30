package com.cailin.assistant.data

import android.content.Context
import com.cailin.assistant.update.VersionManager
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures uncaught JVM exceptions to internal storage before delegating to Android's
 * default handler so users can inspect or copy crash details right inside Control Center.
 */
object CrashReporter {

    private const val CRASH_FILE_NAME = "cailin_last_crash.txt"
    private val installed = AtomicBoolean(false)

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                recordCrash(appContext, thread.name, throwable)
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    fun recordCrash(context: Context, threadName: String, throwable: Throwable) {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val info = VersionManager.getInstalledInfo(context)
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val content = buildString {
            appendLine("Cailin Crash Report")
            appendLine("Version: v${info.versionName} (${info.versionCode})")
            appendLine("Time: $ts")
            appendLine("Thread: $threadName")
            appendLine("Error: ${throwable.javaClass.simpleName}: ${throwable.message}")
            appendLine("---")
            append(sw.toString().take(8000))
        }
        crashFile(context).writeText(content)
    }

    fun readLastCrash(context: Context): String {
        val file = crashFile(context)
        if (!file.exists()) return ""
        return runCatching { file.readText().take(8000) }.getOrDefault("")
    }

    fun clearLastCrash(context: Context) {
        runCatching { crashFile(context).delete() }
    }

    private fun crashFile(context: Context): File =
        File(context.applicationContext.filesDir, CRASH_FILE_NAME)
}
