package com.mwmods.wardio.tools

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Turns an audio file opened from outside the app ("Open with" in a file manager) into a [Song]
 * that the popup player can play. Nothing here touches the library or the database: the result is
 * a one-off song with a negative id (it never collides with a MediaStore id).
 */
object ExternalAudio {
    private const val TAG = "ExternalAudio"
    private const val COVER_DIR = "external_audio"

    /** The audio the intent points at: ACTION_VIEW data, or the first clip / EXTRA_STREAM as a fallback. */
    fun uriFrom(intent: Intent?): Uri? {
        if (intent == null) return null
        intent.data?.let { return it }
        val clip = intent.clipData
        if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).uri?.let { return it }
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        }
    }

    /** Reads the file's tags and embedded cover and builds the [Song]. Never throws. */
    suspend fun load(context: Context, uri: Uri): Song = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext

        // File name, as the sending app reports it.
        var displayName: String? = null
        if (uri.scheme == "content") {
            runCatching {
                appContext.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null, null, null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) displayName = cursor.getString(nameIdx)
                    }
                }
            }
        }
        val fileName = (displayName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "")
            .trim()
        val baseName = fileName.substringBeforeLast('.', fileName)
        val extension = if (fileName.contains('.')) fileName.substringAfterLast('.').lowercase() else ""

        // Tags and embedded cover.
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var durationMs = 0L
        var picture: ByteArray? = null
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(appContext, uri)
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            picture = retriever.embeddedPicture
        } catch (e: Exception) {
            Log.w(TAG, "Could not read tags of $uri", e)
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }

        val path = resolveFilePath(appContext, uri)
        val coverPath = picture?.let { saveCover(appContext, uri, it) }
        val folderName = if (path.isNotEmpty()) File(path).parentFile?.name.orEmpty() else ""

        Song(
            id = syntheticId(uri),
            albumId = 0L,
            title = title?.takeIf { it.isNotBlank() } ?: baseName.ifBlank { fileName },
            artist = artist?.takeIf { it.isNotBlank() } ?: MediaStore.UNKNOWN_STRING,
            album = album?.takeIf { it.isNotBlank() } ?: "",
            duration = durationMs,
            uri = uri,
            path = path,
            coverUrl = coverPath,
            folderName = folderName,
            format = extension.uppercase()
        )
    }

    /** Negative so it can never collide with a MediaStore id; stable for the same file. */
    private fun syntheticId(uri: Uri): Long =
        -1_000_000_000L - (uri.toString().hashCode().toLong() and 0x7fffffffL)

    /**
     * Best effort: the real path of the file, so a ".lrc" lyrics file next to it can be found.
     * Returns "" when it cannot be worked out (the song still plays from its URI).
     */
    private fun resolveFilePath(context: Context, uri: Uri): String {
        fun readable(path: String?): String? =
            path?.takeIf { it.isNotBlank() && File(it).let { f -> f.isFile && f.canRead() } }

        if (uri.scheme == "file") return readable(uri.path).orEmpty()

        // A MediaStore URI knows its own path.
        if (uri.authority == MediaStore.AUTHORITY) {
            val fromStore = runCatching {
                context.contentResolver.query(
                    uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null
                )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()
            readable(fromStore)?.let { return it }
        }

        // Storage-access documents: "primary:Music/song.mp3" or "1234-ABCD:Music/song.mp3".
        if (uri.authority == "com.android.externalstorage.documents") {
            val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            val parts = docId?.split(":", limit = 2)
            if (parts != null && parts.size == 2) {
                val root = if (parts[0].equals("primary", ignoreCase = true)) {
                    Environment.getExternalStorageDirectory().path
                } else {
                    "/storage/${parts[0]}"
                }
                readable("$root/${parts[1]}")?.let { return it }
            }
        }

        // File managers' own providers usually keep the real path inside the URI.
        val decoded = Uri.decode(uri.path.orEmpty())
        val idx = decoded.indexOf("/storage/")
        if (idx >= 0) readable(decoded.substring(idx))?.let { return it }

        return ""
    }

    /** Saves the embedded cover in the app's cache and returns its path. Keeps only the latest one. */
    private fun saveCover(context: Context, uri: Uri, picture: ByteArray): String? {
        if (picture.isEmpty()) return null
        return try {
            val dir = File(context.cacheDir, COVER_DIR)
            if (!dir.exists()) dir.mkdirs()
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, "cover_${uri.toString().hashCode().toLong() and 0xffffffffL}.img")
            file.writeBytes(picture)
            file.absolutePath
        } catch (e: Exception) {
            Log.w(TAG, "Could not cache the cover of $uri", e)
            null
        }
    }
}
