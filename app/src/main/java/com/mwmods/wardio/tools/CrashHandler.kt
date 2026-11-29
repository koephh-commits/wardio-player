package com.mwmods.wardio.tools

import android.content.Context
import android.content.Intent
import android.os.Build
import com.mwmods.wardio.ui.activities.CrashReportActivity
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

/**
 * Catches any otherwise-fatal, uncaught exception so the app can save a readable crash report
 * to internal storage and restart into CrashReportActivity instead of silently dying and
 * disappearing from the recent-apps list with no visible error at all.
 */
class CrashHandler(private val appContext: Context) : Thread.UncaughtExceptionHandler {

    private val defaultHandler: Thread.UncaughtExceptionHandler? =
        Thread.getDefaultUncaughtExceptionHandler()

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        try {
            saveCrashReport(throwable)
        } catch (e: Exception) {
            e.printStackTrace()
        }

        try {
            val intent = Intent(appContext, CrashReportActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            appContext.startActivity(intent)
        } catch (e: Exception) {
            // If we can't even launch the crash report screen, fall back to the system's
            // default crash handling instead of silently killing the process with no report.
            e.printStackTrace()
            defaultHandler?.uncaughtException(thread, throwable)
            return
        }

        android.os.Process.killProcess(android.os.Process.myPid())
        exitProcess(1)
    }

    private fun saveCrashReport(throwable: Throwable) {
        val stringWriter = StringWriter()
        val printWriter = PrintWriter(stringWriter)
        throwable.printStackTrace(printWriter)
        val stackTrace = stringWriter.toString()

        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val deviceInfo = """
            |Time: $timestamp
            |App version: ${getAppVersion()}
            |Android version: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})
            |Device: ${Build.MANUFACTURER} ${Build.MODEL}
            |
            |$stackTrace
        """.trimMargin()

        val crashFile = File(appContext.filesDir, "last_crash.txt")
        crashFile.writeText(deviceInfo)
    }

    private fun getAppVersion(): String {
        return try {
            val pInfo = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            "${pInfo.versionName} (${pInfo.longVersionCode})"
        } catch (e: Exception) {
            "unknown"
        }
    }

    companion object {
        fun install(context: Context) {
            Thread.setDefaultUncaughtExceptionHandler(CrashHandler(context.applicationContext))
        }

        fun getLastCrashReport(context: Context): String? {
            val crashFile = File(context.filesDir, "last_crash.txt")
            return if (crashFile.exists()) crashFile.readText() else null
        }

        fun clearLastCrashReport(context: Context) {
            val crashFile = File(context.filesDir, "last_crash.txt")
            if (crashFile.exists()) crashFile.delete()
        }
    }
}
