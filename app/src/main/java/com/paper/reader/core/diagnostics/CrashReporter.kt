package com.paper.reader.core.diagnostics

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the error of the last crash, so it can be shown and copied on the next launch instead of
 * being lost when no computer is attached. One report is kept; a newer crash replaces it.
 */
object CrashReporter {
    private const val FILE_NAME = "last-crash.txt"

    private fun reportFile(context: Context) = File(File(context.filesDir, "crash"), FILE_NAME)

    /** Saves the error of any uncaught crash, then lets the system handle it as before. */
    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write(appContext, thread, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    /** The saved report, or null when the app didn't crash since it was last dismissed. */
    fun pending(context: Context): String? =
        runCatching { reportFile(context).takeIf { it.isFile }?.readText() }.getOrNull()?.takeIf { it.isNotBlank() }

    fun dismiss(context: Context) {
        runCatching { reportFile(context).delete() }
    }

    private fun write(context: Context, thread: Thread, error: Throwable) {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
        val report = buildString {
            appendLine("Paper crash report")
            appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())}")
            appendLine("App: ${context.packageName} ${version.orEmpty()}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Thread: ${thread.name}")
            appendLine()
            append(trace)
        }
        val file = reportFile(context)
        file.parentFile?.mkdirs()
        file.writeText(report)
    }
}
