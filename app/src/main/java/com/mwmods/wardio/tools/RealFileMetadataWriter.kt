package com.mwmods.wardio.tools

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.images.ArtworkFactory
import java.io.File

/**
 * Writes song metadata (title/artist/album/genre/cover art) directly into the audio file
 * on disk, using jaudiotagger. This is distinct from MetadataManager, which only stores an
 * override row in the app's own Room database -- the on-disk tags are what every other app
 * (file managers, other players, sync tools) actually sees.
 *
 * Android's scoped storage (API 29+) requires explicit user consent before an app can modify
 * a media file it did not create itself. Two outcomes are possible on a save attempt:
 *  - NeedsUserConsent: caller must launch the returned IntentSender via
 *    ActivityResultContracts.StartIntentSenderForResult, then retry the write.
 *  - Success / Failure: no further action needed.
 */
class RealFileMetadataWriter(private val context: Context) {

    sealed class WriteResult {
        object Success : WriteResult()
        data class NeedsUserConsent(val intentSender: IntentSender) : WriteResult()
        data class Failure(val message: String) : WriteResult()
    }

    /**
     * Writes tags to [song]'s file. Android 10+ checks the system's permission first and returns
     * NeedsUserConsent (prompt via [IntentSender]) immediately if it is missing; call again after
     * the user approves. Android 9 and below write the file in place.
     */
    suspend fun writeTags(
        song: Song,
        title: String,
        artist: String,
        album: String,
        genre: String?,
        embeddedCoverPath: String?
    ): WriteResult = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                writeViaUri(song, title, artist, album, genre, embeddedCoverPath)
            } else {
                writeViaFile(song, title, artist, album, genre, embeddedCoverPath)
            }
        } catch (e: RecoverableSecurityException) {
            WriteResult.NeedsUserConsent(e.userAction.actionIntent.intentSender)
        } catch (e: SecurityException) {
            Log.w("RealFileMetadataWriter", "Write denied without recoverable action", e)
            WriteResult.Failure("no_write_access")
        } catch (e: Exception) {
            Log.e("RealFileMetadataWriter", "Failed to write tags to ${song.path}", e)
            WriteResult.Failure(e.message ?: "Unknown error")
        }
    }

    /** Android 9 and below: WRITE_EXTERNAL_STORAGE gives plain file access, so write in place. */
    private fun writeViaFile(
        song: Song,
        title: String,
        artist: String,
        album: String,
        genre: String?,
        embeddedCoverPath: String?
    ): WriteResult {
        val file = File(song.path)
        if (!file.exists() || !file.canRead()) {
            return WriteResult.Failure("File not accessible: ${song.path}")
        }
        applyTags(file, title, artist, album, genre, embeddedCoverPath)
        // Let MediaStore know the file changed on disk so its cached tag columns
        // (and every other app reading via MediaStore) reflect the new values.
        triggerRescan(song.path)
        return WriteResult.Success
    }

    /**
     * Android 10+: the system's permission is checked FIRST (a few milliseconds), so the
     * confirmation prompt appears immediately instead of after the slow tag work. Once the
     * app is allowed, the tags are written on a private temp copy and streamed back through
     * the file's own URI -- direct file paths and jaudiotagger's rename-over-original don't
     * work on files this app doesn't own, even after the user approves.
     */
    private fun writeViaUri(
        song: Song,
        title: String,
        artist: String,
        album: String,
        genre: String?,
        embeddedCoverPath: String?
    ): WriteResult {
        consentSenderIfNeeded(song)?.let { return WriteResult.NeedsUserConsent(it) }

        val resolver = context.contentResolver
        val ext = song.path.substringAfterLast('.', "").ifBlank { "mp3" }
        val temp = File.createTempFile("tagedit_", ".$ext", context.cacheDir)
        try {
            val input = resolver.openInputStream(song.uri)
                ?: return WriteResult.Failure("File not accessible: ${song.path}")
            input.use { src -> temp.outputStream().use { dst -> src.copyTo(dst) } }

            applyTags(temp, title, artist, album, genre, embeddedCoverPath)

            // The temp copy is fully written by now; only this last copy touches the original.
            val output = resolver.openOutputStream(song.uri, "wt")
                ?: return WriteResult.Failure("Cannot write ${song.path}")
            output.use { dst -> temp.inputStream().use { src -> src.copyTo(dst) } }
        } finally {
            temp.delete()
        }
        triggerRescan(song.path)
        return WriteResult.Success
    }

    /**
     * Opens the file for writing without changing it, just to learn whether the system will
     * allow it. Returns the sender for the consent prompt when it won't, or null when the app
     * may write (it owns the file, or the user already approved).
     */
    private fun consentSenderIfNeeded(song: Song): IntentSender? {
        return try {
            context.contentResolver.openFileDescriptor(song.uri, "rw")?.close()
            null
        } catch (e: RecoverableSecurityException) {
            e.userAction.actionIntent.intentSender
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                MediaStore.createWriteRequest(context.contentResolver, listOf(song.uri)).intentSender
            } else {
                null
            }
        } catch (e: Exception) {
            // Anything else (e.g. file missing) is reported by the real write attempt.
            null
        }
    }

    private fun applyTags(
        file: File,
        title: String,
        artist: String,
        album: String,
        genre: String?,
        embeddedCoverPath: String?
    ) {
        val audioFile = AudioFileIO.read(file)
        val tag = audioFile.tagOrCreateAndSetDefault

        tag.setField(FieldKey.TITLE, title)
        tag.setField(FieldKey.ARTIST, artist)
        tag.setField(FieldKey.ALBUM, album)
        if (!genre.isNullOrBlank()) {
            tag.setField(FieldKey.GENRE, genre)
        }

        if (embeddedCoverPath != null) {
            val coverFile = File(embeddedCoverPath)
            if (coverFile.exists()) {
                tag.deleteArtworkField()
                val artwork = ArtworkFactory.createArtworkFromFile(coverFile)
                tag.setField(artwork)
            }
        }

        audioFile.commit()
    }

    /**
     * True if this app can currently modify [song]'s file without prompting the user again
     * (e.g. it created the file, or the user already granted access this session on API<30,
     * or the app holds legacy broad storage access). Does not itself request anything.
     */
    fun hasWriteAccess(song: Song): Boolean {
        val file = File(song.path)
        return file.exists() && file.canWrite()
    }

    /**
     * On API 30+, builds the system consent request needed before writeTags() can succeed
     * for a file this app doesn't own. Returns null on API <30 (writeTags' own
     * RecoverableSecurityException handling covers API 29; below that, canWrite() above is
     * authoritative and no prompt is needed/available).
     * The caller launches the returned IntentSender with
     * ActivityResultContracts.StartIntentSenderForResult and retries writeTags() on a
     * RESULT_OK callback.
     */
    fun requestWriteAccess(songs: List<Song>): IntentSender? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val uris = songs.map { it.uri }
        val pendingIntent = MediaStore.createWriteRequest(context.contentResolver, uris)
        return pendingIntent.intentSender
    }

    private fun triggerRescan(path: String) {
        try {
            android.media.MediaScannerConnection.scanFile(
                context, arrayOf(path), null, null
            )
        } catch (e: Exception) {
            Log.w("RealFileMetadataWriter", "Rescan trigger failed for $path", e)
        }
    }
}
