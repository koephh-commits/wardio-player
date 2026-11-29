package com.mwmods.wardio.tools

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small persistent diagnostic log for playback problems that are NOT crashes (a stalled
 * player never throws, so CrashHandler never sees it). Written to filesDir/playback_log.txt,
 * trimmed to the last ~200 KB, and shareable from the About screen.
 *
 * Off by default: while disabled, [log] returns immediately (no file I/O, no lock).
 * The user switches it on from the About screen only while chasing a problem.
 */
object PlaybackLog {
    private const val TAG = "PlaybackLog"
    private const val FILE_NAME = "playback_log.txt"
    private const val MAX_BYTES = 200_000L
    private const val PREFS = "playback_log_prefs"
    private const val KEY_ENABLED = "enabled"

    private var file: File? = null

    @Volatile
    private var enabled = false
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        if (file == null) file = File(context.applicationContext.filesDir, FILE_NAME)
        enabled = isEnabled(context)
    }

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, value: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, value).apply()
        enabled = value
        if (value) init(context)
    }

    /** True while the log is switched on; lets hot paths skip building diagnostic strings. */
    fun isActive(): Boolean = enabled

    fun log(message: String) {
        if (!enabled) return
        write(message)
    }

    @Synchronized
    private fun write(message: String) {
        Log.d(TAG, message)
        val f = file ?: return
        try {
            if (f.exists() && f.length() > MAX_BYTES) {
                val tail = f.readText().takeLast((MAX_BYTES / 2).toInt())
                f.writeText(tail)
            }
            f.appendText("${fmt.format(Date())}  $message\n")
        } catch (e: Exception) {
            Log.w(TAG, "Could not write playback log", e)
        }
    }

    /** Deletes the saved log file. Returns true if there was a file to delete. */
    @Synchronized
    fun clear(context: Context): Boolean {
        val f = file ?: File(context.applicationContext.filesDir, FILE_NAME)
        return f.exists() && f.delete()
    }

    fun shareIntent(context: Context): Intent? {
        val f = file ?: File(context.applicationContext.filesDir, FILE_NAME)
        if (!f.exists() || f.length() == 0L) return null
        val uri = FileProvider.getUriForFile(context, "com.mwmods.wardio.fileprovider", f)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
            "Playback log"
        )
    }
}
