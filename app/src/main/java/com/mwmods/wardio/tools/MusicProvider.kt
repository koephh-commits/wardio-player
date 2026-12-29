package com.mwmods.wardio.tools

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.mwmods.wardio.data.MusicDatabase
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.TypeAdapter
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.os.Environment
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * The stage a library scan is currently in, so the UI can show a meaningful
 * label instead of a generic spinner (e.g. "Finding files" vs "Reading tags").
 */
enum class ScanPhase {
    DISCOVERING_FILES,
    READING_METADATA,
    ENRICHING
}

/**
 * A snapshot of scan progress, delivered via the onProgress callback in
 * syncSongs/refreshLibrary. `current` and `total` are only meaningful once
 * `total` is > 0 (during DISCOVERING_FILES the total item count isn't known
 * yet, so total is 0 and the UI should show an indeterminate state for that
 * phase only).
 */
data class ScanProgress(
    val phase: ScanPhase,
    val current: Int,
    val total: Int
) {
    val fraction: Float
        get() = if (total > 0) (current.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
}

private val NO_OP_PROGRESS: (ScanProgress) -> Unit = {}

/**
 * Delivers a scan-progress update on the main thread. The callbacks write Compose state
 * (mutableStateOf); writing it straight from the IO threads — worse, from 8 enrichment
 * coroutines at once — crashes with "Reading a state that was created after the snapshot
 * was taken". Switching to Main also keeps updates strictly ordered.
 */
private suspend fun reportProgress(
    onProgress: (ScanProgress) -> Unit,
    progress: () -> ScanProgress
) {
    if (onProgress === NO_OP_PROGRESS) return
    withContext(Dispatchers.Main) { onProgress(progress()) }
}

class UriTypeAdapter : TypeAdapter<Uri>() {
    override fun write(out: JsonWriter, value: Uri?) {
        if (value == null) {
            out.nullValue()
        } else {
            out.value(value.toString())
        }
    }

    override fun read(reader: JsonReader): Uri? {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return null
        }
        return reader.nextString().toUri() // Modern KTX string-to-Uri converter
    }
}

class MusicProvider(private val context: Context) {
    private val settingsManager = SettingsManager.getInstance(context)
    private val database = MusicDatabase.getDatabase(context)

    private val cacheFile = File(context.filesDir, "songs_cache.json")
    private val gson: Gson = GsonBuilder()
        .registerTypeAdapter(Uri::class.java, UriTypeAdapter())
        .disableHtmlEscaping()
        .create()

    fun getCachedSongs(): List<Song> {
        if (!cacheFile.exists()) return emptyList()
        return try {
            val json = cacheFile.readText()
            val type = object : TypeToken<List<Song>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (e: Exception) {
            e.printStackTrace()
            emptyList()
        }
    }

    private fun saveToCache(songs: List<Song>) {
        try {
            val json = gson.toJson(songs)
            cacheFile.writeText(json)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun updateSongInCache(updatedSong: Song) {
        val songs = getCachedSongs().toMutableList()
        val idx = songs.indexOfFirst { it.id == updatedSong.id }
        if (idx >= 0) {
            songs[idx] = updatedSong
            saveToCache(songs)
        } else {
            songs.add(updatedSong)
            saveToCache(songs)
        }
    }

    private fun hasReadPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * The set of on-device folders Wardio looks for music in: known song locations
     * from cache, the standard public Music/Downloads/Documents directories, the
     * user's chosen custom folder if any, and — critically — the whole external
     * storage root plus any secondary storage volumes (SD cards). Opus/OGG files
     * commonly live outside Music/Download/Documents (e.g. WhatsApp/Telegram media
     * folders, app-specific download folders, an SD card), and those locations were
     * previously never scanned at all, so files there stayed permanently invisible
     * regardless of rescanCommonlyMissedFormats. Shared by syncSongs (targeted
     * rescan) and refreshLibrary (full rescan) so both always agree on where to look.
     */
    private fun getScanCandidateFolders(): Set<String> {
        val pathsToScan = mutableSetOf<String>()
        getCachedSongs().forEach { pathsToScan.add(it.path) }

        val musicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        if (musicDir.exists()) pathsToScan.add(musicDir.absolutePath)

        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (downloadsDir.exists()) pathsToScan.add(downloadsDir.absolutePath)

        val documentsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        if (documentsDir.exists()) pathsToScan.add(documentsDir.absolutePath)

        val audioFolderUriStr = settingsManager.musicFolderUri
        if (!audioFolderUriStr.isNullOrBlank()) {
            try {
                val uri = Uri.parse(audioFolderUriStr)
                val pathSegment = uri.lastPathSegment?.substringAfterLast(":")
                if (!pathSegment.isNullOrBlank()) {
                    val customFolder = File(Environment.getExternalStorageDirectory(), pathSegment)
                    if (customFolder.exists()) pathsToScan.add(customFolder.absolutePath)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // Whole primary storage root (covers WhatsApp/Telegram/other app folders,
        // and any custom folder the user made outside the standard three).
        val primaryRoot = Environment.getExternalStorageDirectory()
        if (primaryRoot.exists()) pathsToScan.add(primaryRoot.absolutePath)

        // Secondary storage volumes (SD cards, USB-OTG) via the app's own
        // getExternalFilesDirs, walked up to the volume root. This does not
        // require any extra permission beyond the read permission already checked.
        try {
            context.getExternalFilesDirs(null).forEach { dir ->
                if (dir == null) return@forEach
                var root: File = dir
                // getExternalFilesDirs returns .../Android/data/<pkg>/files — walk
                // up to the volume root (…/storage/XXXX-XXXX) so the whole card is scanned.
                val androidIndex = dir.path.indexOf("${File.separator}Android${File.separator}data")
                if (androidIndex > 0) {
                    root = File(dir.path.substring(0, androidIndex))
                }
                if (root.exists()) pathsToScan.add(root.absolutePath)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        return pathsToScan
    }

    /**
     * Finds .opus/.ogg files inside the given folders and hands them to the
     * MediaScanner directly by path. Android's own passive/background MediaStore
     * indexer frequently never picks these formats up at all (unlike mp3/flac/m4a),
     * so without this, a file that was simply copied onto the device — rather than
     * added through an app that explicitly triggers a scan — can stay permanently
     * absent from MediaStore, and therefore permanently invisible to this app's
     * MediaStore-backed queries, no matter how the query itself is written.
     * Scoped to just these two formats and run with a short timeout so it stays
     * fast: files MediaStore has already indexed are a near-instant no-op to rescan,
     * so the cost here is proportional only to files it's actually missing.
     */
    private fun rescanCommonlyMissedFormats(folderPaths: Set<String>) {
        if (folderPaths.isEmpty()) return
        val targetExtensions = setOf("opus", "ogg")
        // Skip heavy/irrelevant system folders when walking a storage root — these
        // hold no user music and can contain thousands of unrelated files on a
        // low-RAM device, which is what made a full-root walk too slow before.
        val skipDirNames = setOf(
            "Android", ".thumbnails", ".trashed", "cache", ".cache",
            "LOST.DIR", ".Trash-1000"
        )
        val filesToScan = mutableListOf<String>()

        for (folderPath in folderPaths) {
            try {
                val folder = File(folderPath)
                if (!folder.exists() || !folder.isDirectory) continue
                folder.walkTopDown()
                    .onEnter { dir -> dir.name !in skipDirNames }
                    .maxDepth(12)
                    .forEach { file ->
                        if (file.isFile && file.extension.lowercase() in targetExtensions) {
                            filesToScan.add(file.absolutePath)
                        }
                    }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        if (filesToScan.isEmpty()) return
        try {
            val latch = CountDownLatch(1)
            MediaScannerConnection.scanFile(
                context,
                filesToScan.toTypedArray(),
                null
            ) { _, _ -> latch.countDown() }
            // Longer timeout since a full-storage-root walk can turn up more files
            // than the previous narrow scan, especially on first run.
            latch.await(45, TimeUnit.SECONDS)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * Resolves a fallback cover image for songs with no embedded album art, in priority order:
     *  1. An image file next to the song sharing its exact base name (e.g. "Song.mp3" +
     *     "Song.jpg") — a common convention for tagging art on files with none embedded.
     *  2. A generic cover for the whole folder ("cover.*" or "folder.*", case-insensitive).
     *  3. Nothing, if neither exists — callers should keep using their existing
     *     coverUrl/albumArtUri fallback chain unchanged in that case.
     *
     * folderCache avoids re-listing the same folder's contents for every song in it (songs
     * from the same album/folder are scanned back-to-back), listing each folder only once.
     * Only called for songs with no embedded picture (see hasEmbeddedArt below), so a real
     * embedded cover always takes priority and is never overridden by either of these.
     */
    private fun resolveFallbackCoverPath(
        songFile: File,
        folderCache: ConcurrentHashMap<String, List<File>>
    ): String? {
        val folder = songFile.parentFile ?: return null
        // getOrPut on ConcurrentHashMap is thread-safe: concurrent callers for the
        // same folder may both list it once, but never see a partial/corrupt result.
        val siblingFiles = folderCache.getOrPut(folder.absolutePath) {
            try { folder.listFiles()?.toList() ?: emptyList() } catch (_: Exception) { emptyList() }
        }
        val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp")

        val baseName = songFile.nameWithoutExtension
        val sameNameMatch = siblingFiles.firstOrNull { f ->
            f.isFile && f.nameWithoutExtension.equals(baseName, ignoreCase = true) &&
                f.extension.lowercase() in imageExtensions
        }
        if (sameNameMatch != null) return sameNameMatch.absolutePath

        val folderCoverMatch = siblingFiles.firstOrNull { f ->
            f.isFile &&
                (f.nameWithoutExtension.equals("cover", ignoreCase = true) ||
                    f.nameWithoutExtension.equals("folder", ignoreCase = true)) &&
                f.extension.lowercase() in imageExtensions
        }
        return folderCoverMatch?.absolutePath
    }

    /**
     * Checks a song file for a real embedded picture tag. Deliberately only called when a
     * same-name/folder cover candidate was already found on disk (see the scan loop below) —
     * this MediaMetadataRetriever check is a real per-file decode, so paying that cost only for
     * songs that actually have a fallback image to weigh against keeps the common case (a song
     * with genuine embedded art and nothing else nearby) exactly as fast as before.
     */
    private fun hasEmbeddedArt(path: String): Boolean {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            retriever.embeddedPicture != null
        } catch (e: Exception) {
            false
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    /**
     * Raw per-song data read straight off the MediaStore cursor, before the
     * cover-fallback lookup and embedded-art check run. Cursor reads must stay
     * single-threaded (a Cursor isn't safe to share across threads), so this is
     * the boundary between the fast sequential pass and the parallel enrichment
     * pass below.
     */
    private data class RawSongRow(
        val id: Long,
        val albumId: Long,
        val title: String,
        val artist: String,
        val album: String,
        val duration: Long,
        val data: String,
        val dateAdded: Long,
        val genre: String?,
        val trackNumber: Int,
        val mediaStoreBitrate: Int?,
        val overrideCoverUrl: String?,
        val isFavorite: Boolean
    )

    suspend fun syncSongs(
        onProgress: (ScanProgress) -> Unit = NO_OP_PROGRESS
    ): List<Song> = withContext(Dispatchers.IO) { coroutineScope {
        if (!hasReadPermission()) return@coroutineScope emptyList()

        // Catch Opus/OGG files MediaStore's own passive scanner missed before querying it,
        // so they show up on this sync rather than only after a manual "refresh".
        // No known item count yet at this point, so this phase is reported as
        // indeterminate (total = 0) — the UI should show a generic "discovering
        // files" state rather than a percentage here.
        reportProgress(onProgress) { ScanProgress(ScanPhase.DISCOVERING_FILES, 0, 0) }
        atBackgroundPriority { rescanCommonlyMissedFormats(getScanCandidateFolders()) }

        val rawRows = mutableListOf<RawSongRow>()
        // Thread-safe: populated by many coroutines at once during the parallel
        // enrichment pass below (see resolveFallbackCoverPath's getOrPut).
        val coverFolderCache = ConcurrentHashMap<String, List<File>>()

        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val projectionList = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.TRACK,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                MediaStore.Audio.Media.GENRE
            } else {
                MediaStore.Audio.Media.ARTIST
            }
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            projectionList.add(MediaStore.Audio.Media.BITRATE)
        }
        val projection = projectionList.toTypedArray()

        // Android's own IS_MUSIC classification sometimes misses valid audio files — Opus
        // files in particular are frequently miscategorized as "not music" (e.g. treated as a
        // ringtone or voice recording) depending on bitrate or missing tags, and disappear from
        // the library entirely as a result. Also explicitly accept known audio file extensions
        // by MIME type / DISPLAY_NAME so those files are found regardless of that classification.
        val selection = "(${MediaStore.Audio.Media.IS_MUSIC} != 0" +
            " OR ${MediaStore.Audio.Media.MIME_TYPE} IN (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)" +
            " OR ${MediaStore.Audio.Media.DATA} LIKE ?" +
            " OR ${MediaStore.Audio.Media.DATA} LIKE ?)" +
            // WMA/ASF has no Media3 extractor, so such files can never be played.
            " AND ${MediaStore.Audio.Media.DATA} NOT LIKE ?"
        val selectionArgs = arrayOf(
            "audio/opus", "audio/ogg", "audio/x-opus+ogg", "audio/flac", "audio/x-flac",
            "audio/mpeg", "audio/mp4", "audio/aac", "audio/x-wav", "audio/wav",
            "%.opus", "%.ogg",
            "%.wma"
        )
        val sortOrder = "${MediaStore.Audio.Media.TITLE} ASC"

        val overrides = database.songOverrideDao().getAllOverrides().associateBy { it.songId }

        context.contentResolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            sortOrder
        )?.use { cursor ->
            val totalRows = cursor.count
            var rowsRead = 0
            // Report progress every ~50 rows (and once at the end) rather than every
            // single row — this loop is otherwise pure in-memory column reads and
            // very fast, so per-row callbacks would add overhead without the UI
            // being able to actually show every increment anyway.
            val progressReportInterval = 50

            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val albumIdColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val dataColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val dateAddedColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val trackColumn = cursor.getColumnIndex(MediaStore.Audio.Media.TRACK)
            val genreColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                cursor.getColumnIndex(MediaStore.Audio.Media.GENRE)
            } else -1
            val bitrateColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                cursor.getColumnIndex(MediaStore.Audio.Media.BITRATE)
            } else -1

            // Sequential pass: a Cursor can only be read from one thread, so this
            // stays a plain while-loop and does no filesystem/metadata work — just
            // copies values out of the cursor. This is what used to be slow to reach
            // the end of, since every row also did file I/O inline; now it's just
            // in-memory column reads and finishes almost instantly.
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                // MediaStore can return NULL for these text columns (recordings, voice notes,
                // files inserted by other apps without tags). RawSongRow requires non-null
                // values, so give each one a safe fallback instead of crashing the whole sync.
                val data: String = cursor.getString(dataColumn) ?: ""
                var title: String = cursor.getString(titleColumn)
                    ?: File(data).nameWithoutExtension
                var artist: String = cursor.getString(artistColumn) ?: "<unknown>"
                var album: String = cursor.getString(albumColumn) ?: "<unknown>"
                val duration = cursor.getLong(durationColumn)
                val albumId = cursor.getLong(albumIdColumn)
                val dateAdded = cursor.getLong(dateAddedColumn)
                val trackNumber = if (trackColumn != -1) cursor.getInt(trackColumn) else 0
                var genre = if (genreColumn != -1) cursor.getString(genreColumn) else null

                val override = overrides[id]
                var overrideCoverUrl: String? = null
                var isFavorite = false

                if (override != null) {
                    override.title?.let { if (it.isNotBlank()) title = it }
                    override.artist?.let { if (it.isNotBlank()) artist = it }
                    override.album?.let { if (it.isNotBlank()) album = it }
                    override.genre?.let { if (it.isNotBlank()) genre = it }
                    overrideCoverUrl = override.coverUri
                    isFavorite = override.isFavorite
                }

                val mediaStoreBitrate = if (bitrateColumn != -1) {
                    val value = cursor.getInt(bitrateColumn)
                    if (value > 0) value else null
                } else null

                rawRows.add(
                    RawSongRow(
                        id, albumId, title, artist, album, duration, data, dateAdded,
                        genre, trackNumber, mediaStoreBitrate, overrideCoverUrl, isFavorite
                    )
                )

                rowsRead++
                if (rowsRead % progressReportInterval == 0 || rowsRead == totalRows) {
                    val readNow = rowsRead
                    reportProgress(onProgress) {
                        ScanProgress(ScanPhase.READING_METADATA, readNow, totalRows)
                    }
                }
            }
        }

        // Parallel pass: everything that touches the filesystem (fallback cover
        // lookup, embedded-art decode, file size for bitrate) runs here, across
        // many songs at once instead of one after another. This is the part that
        // used to dominate first-load time. Capped at 8 concurrent songs so a
        // low-RAM device doesn't get overwhelmed opening dozens of files at once. (Now 3 workers
        // at background priority: 8 at normal priority starved the audio thread during playback.)
        val concurrencyLimit = Semaphore(3)
        val enrichedCount = AtomicInteger(0)
        val totalToEnrich = rawRows.size
        // Same 50-item reporting cadence as the read pass above, applied to the
        // shared atomic counter since many coroutines increment it concurrently.
        val songList = rawRows.map { row ->
            async {
                concurrencyLimit.withPermit {
                    val song = atBackgroundPriority { buildSong(row, collection, coverFolderCache) }
                    val done = enrichedCount.incrementAndGet()
                    if (done % 50 == 0 || done == totalToEnrich) {
                        // Read the counter on the main thread so the bar never goes backwards
                        // when several coroutines report at the same time.
                        reportProgress(onProgress) {
                            ScanProgress(ScanPhase.ENRICHING, enrichedCount.get(), totalToEnrich)
                        }
                    }
                    song
                }
            }
        }.awaitAll()

        saveToCache(songList)
        songList
    } }

    /**
     * Runs [block] on the current thread at background priority. A library sync reads every song
     * file; at normal priority those workers compete with the audio thread for the few weak cores
     * of a low-end phone, which is audible as clicks and dropouts while music plays. The thread's
     * previous priority is restored afterwards because Dispatchers.IO threads are shared.
     */
    private inline fun <T> atBackgroundPriority(block: () -> T): T {
        val previous = try {
            android.os.Process.getThreadPriority(android.os.Process.myTid())
        } catch (e: Exception) {
            android.os.Process.THREAD_PRIORITY_DEFAULT
        }
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        } catch (e: Exception) { /* keep going at normal priority */ }
        try {
            return block()
        } finally {
            try {
                android.os.Process.setThreadPriority(previous)
            } catch (e: Exception) { /* ignore */ }
        }
    }

    private fun buildSong(
        row: RawSongRow,
        collection: Uri,
        coverFolderCache: ConcurrentHashMap<String, List<File>>
    ): Song {
        val data = row.data
        val folderName = data.substringBeforeLast("/").substringAfterLast("/")
        val extension = data.substringAfterLast(".").lowercase()
        val isHiFiFile = extension == "flac" || extension == "wav" || extension == "alac"
        val isHiFi = settingsManager.enableHiFi && isHiFiFile
        val format = when (extension) {
            "mp3" -> "MP3"
            "flac" -> "FLAC"
            "wav" -> "WAV"
            "aac", "m4a" -> "AAC"
            "ogg" -> "OGG"
            "opus" -> "OPUS"
            "alac" -> "ALAC"
            else -> extension.uppercase()
        }
        val file = File(data)

        var coverUrl = row.overrideCoverUrl

        // Only look for a fallback cover when there's no user-set override cover
        // already (that always wins) and only pay the same-name/folder filesystem
        // lookup + embedded-art check for songs that don't already have coverUrl set.
        if (coverUrl == null && file.exists()) {
            val fallbackPath = resolveFallbackCoverPath(file, coverFolderCache)
            // Embedded art always wins over a same-name/folder image, so only use the
            // fallback once we've confirmed this specific file has no real embedded
            // picture — this check only runs for songs that had a fallback candidate,
            // keeping the common case (real embedded art, no nearby image files) cheap.
            if (fallbackPath != null && !hasEmbeddedArt(data)) {
                coverUrl = fallbackPath
            }
        }

        val calculatedBitrate = if (row.duration > 0 && file.exists()) {
            ((file.length() * 8) / (row.duration / 1000f)).toInt()
        } else null

        val bitrate = row.mediaStoreBitrate ?: calculatedBitrate

        val contentUri: Uri = ContentUris.withAppendedId(collection, row.id)

        val albumArtUri = try {
            ContentUris.withAppendedId(
                "content://media/external/audio/albumart".toUri(),
                row.albumId
            )
        } catch (_: Exception) { null }

        return Song(
            row.id, row.albumId, row.title, row.artist, row.album, row.duration, contentUri, data,
            row.dateAdded, albumArtUri, row.genre, folderName, isHiFi, coverUrl, row.isFavorite, null,
            format, bitrate, row.trackNumber
        )
    }

    suspend fun refreshLibrary(
        onProgress: (ScanProgress) -> Unit = NO_OP_PROGRESS
    ): List<Song> = withContext(Dispatchers.IO) {
        if (!hasReadPermission()) return@withContext emptyList()

        val audioExtensions = setOf("mp3", "flac", "wav", "aac", "m4a", "ogg", "opus", "alac")

        reportProgress(onProgress) { ScanProgress(ScanPhase.DISCOVERING_FILES, 0, 0) }
        val pathsToScan = getScanCandidateFolders()

        if (pathsToScan.isNotEmpty()) {
            val latch = CountDownLatch(1)
            MediaScannerConnection.scanFile(
                context,
                pathsToScan.toTypedArray(),
                null
            ) { _, _ -> latch.countDown() }
            latch.await(60, TimeUnit.SECONDS)
        }

        syncSongs(onProgress)
    }
}