package com.mwmods.wardio.tools

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.util.Log
import com.mwmods.wardio.data.MusicDatabase
import com.mwmods.wardio.data.SongOverride
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.core.net.toUri
import java.io.File

/** Outcome of a metadata save attempt, distinguishing a true on-disk write from the
 *  Room-only fallback so the UI can tell the user which one actually happened, and so it
 *  can re-launch the consent dialog and retry when the OS asks for it. */
sealed class MetadataSaveResult {
    object WrittenToFile : MetadataSaveResult()
    object SavedAsOverrideOnly : MetadataSaveResult()
    data class NeedsUserConsent(val intentSender: IntentSender) : MetadataSaveResult()
    object Failed : MetadataSaveResult()
}

class MetadataManager(private val context: Context) {
    private val database = MusicDatabase.getDatabase(context)
    private val coversDir = File(context.filesDir, "covers")
    private val fileWriter = RealFileMetadataWriter(context)

    /**
     * Saves edited metadata for [song]. Tries to write the real tags (and embedded cover)
     * to the file on disk first -- that's what makes the change visible outside this app.
     * If the OS requires user consent to modify the file (Android 10+ scoped storage), this
     * returns NeedsUserConsent with an IntentSender the caller must launch; after the user
     * approves, call this again to complete the write. The Room "override" row is always
     * kept in sync too, so the song looks correct inside Wardio immediately and even if the
     * on-disk write is ultimately not possible (e.g. read-only volume, user declines).
     */
    suspend fun updateSongMetadata(
        song: Song,
        title: String,
        artist: String,
        album: String,
        genre: String?,
        coverUri: String?
    ): MetadataSaveResult = withContext(Dispatchers.IO) {
        try {
            val existing = database.songOverrideDao().getOverrideForSong(song.id)

            val finalCoverUri = if (coverUri != null) {
                if (!coverUri.startsWith("file://${context.filesDir}")) {
                    saveCustomCover(song.id, coverUri.toUri())?.toString() ?: coverUri
                } else {
                    coverUri
                }
            } else {
                existing?.coverUri
            }

            val override = SongOverride(
                songId = song.id,
                title = title,
                artist = artist,
                album = album,
                genre = genre,
                coverUri = finalCoverUri,
                isFavorite = existing?.isFavorite ?: false
            )
            database.songOverrideDao().insertOverride(override)

            // Now attempt the real write. Room override above stays either way, so the app
            // itself is never left showing stale info even if this part fails.
            val coverPathForTagging = finalCoverUri?.let { uriToLocalPath(it) }
            when (val result = fileWriter.writeTags(
                song = song,
                title = title,
                artist = artist,
                album = album,
                genre = genre,
                embeddedCoverPath = coverPathForTagging
            )) {
                is RealFileMetadataWriter.WriteResult.Success ->
                    MetadataSaveResult.WrittenToFile
                is RealFileMetadataWriter.WriteResult.NeedsUserConsent ->
                    MetadataSaveResult.NeedsUserConsent(result.intentSender)
                is RealFileMetadataWriter.WriteResult.Failure ->
                    MetadataSaveResult.SavedAsOverrideOnly
            }
        } catch (e: Exception) {
            Log.e("MetadataManager", "Error saving metadata", e)
            MetadataSaveResult.Failed
        }
    }

    /** Builds the system consent prompt for editing [song]'s file on API 30+ (returns null
     *  below that, where RecoverableSecurityException handling in RealFileMetadataWriter
     *  covers API 29, and plain File access covers API <29). */
    fun requestWriteAccess(song: Song): IntentSender? =
        fileWriter.requestWriteAccess(listOf(song))

    private fun uriToLocalPath(uriString: String): String? = try {
        val uri = uriString.toUri()
        if (uri.scheme == "file") uri.path else null
    } catch (e: Exception) {
        null
    }

    suspend fun updateFavoriteStatus(songId: Long, isFavorite: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            val existing = database.songOverrideDao().getOverrideForSong(songId)
            val override = existing?.copy(isFavorite = isFavorite)
                ?: SongOverride(songId = songId, isFavorite = isFavorite)

            database.songOverrideDao().insertOverride(override)
            true
        } catch (e: Exception) {
            Log.e("MetadataManager", "Error updating favorite status", e)
            false
        }
    }

    suspend fun clearMetadataOverride(songId: Long): Boolean = withContext(Dispatchers.IO) {
        try {
            val existing = database.songOverrideDao().getOverrideForSong(songId)
            if (existing != null) {
                // Delete custom cover if it exists
                File(coversDir, "cover_$songId.jpg").takeIf { it.exists() }?.delete()

                // Keep only the songId and isFavorite status, clear other metadata
                val clearedOverride = SongOverride(
                    songId = songId,
                    isFavorite = existing.isFavorite
                )
                database.songOverrideDao().insertOverride(clearedOverride)
            }
            true
        } catch (e: Exception) {
            Log.e("MetadataManager", "Error clearing metadata override", e)
            false
        }
    }

    private fun saveCustomCover(songId: Long, imageUri: Uri): Uri? {
        return try {
            if (!coversDir.exists()) {
                coversDir.mkdirs()
            }
            val coverFile = File(coversDir, "cover_$songId.jpg")
            context.contentResolver.openInputStream(imageUri)?.use { input ->
                coverFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            Uri.fromFile(coverFile)
        } catch (e: Exception) {
            Log.e("MetadataManager", "Error saving custom cover", e)
            null
        }
    }
}