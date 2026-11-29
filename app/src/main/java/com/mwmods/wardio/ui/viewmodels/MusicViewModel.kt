package com.mwmods.wardio.ui.viewmodels

import android.app.Application
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mwmods.wardio.tools.MusicProvider
import com.mwmods.wardio.tools.ScanProgress
import com.mwmods.wardio.tools.Song
import com.mwmods.wardio.tools.SettingsManager
import com.mwmods.wardio.tools.MetadataManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect

class MusicViewModel(application: Application) : AndroidViewModel(application) {
    private val musicProvider = MusicProvider(application)
    private val metadataManager = MetadataManager(application)

    var allSongs by mutableStateOf<List<Song>>(emptyList())
        private set

    val visuallyDeletedIds = androidx.compose.runtime.mutableStateListOf<Long>()

    val filteredSongs: List<Song>
        get() = allSongs.filter { it.id !in visuallyDeletedIds }

    var isLoading by mutableStateOf(false)
        private set

    // Progress of an in-flight scan/refresh, for screens that want to show a
    // determinate percentage or "X of Y songs" instead of a generic spinner.
    // Null when no scan is currently running.
    var scanProgress by mutableStateOf<ScanProgress?>(null)
        private set

    // Bookkeeping for reloadSongsIfStale(): when the last full library sync finished, which
    // library-affecting settings it used, and whether one is running right now.
    private var lastSyncFinishedAtMs = 0L
    private var lastSyncSignature: String? = null
    @Volatile private var loadSongsRunning = false

    /** Settings that change what a library sync produces. (Hidden folders are only a view-time filter.) */
    private fun librarySignature(): String {
        val settings = SettingsManager.getInstance(getApplication())
        return "${settings.musicFolderUri}|${settings.enableHiFi}"
    }

    fun loadSongs() {
        viewModelScope.launch {
            loadSongsRunning = true
            try {
                val cached = withContext(Dispatchers.IO) {
                    musicProvider.getCachedSongs()
                }
                if (cached.isNotEmpty() && allSongs.isEmpty()) {
                    allSongs = cached
                } else if (allSongs.isEmpty()) {
                    isLoading = true
                }

                syncSongsInternal()
                isLoading = false
                scanProgress = null
            } finally {
                loadSongsRunning = false
                lastSyncFinishedAtMs = android.os.SystemClock.elapsedRealtime()
                lastSyncSignature = librarySignature()
            }
        }
    }

    /**
     * For screen-resume events. A full sync walks the whole storage and opens every song file
     * (cover + tag checks on parallel workers), which on a low-end phone starves the audio
     * thread: the music clicked, froze, or even jumped to the next song every time the user came
     * back from Settings or the Equalizer. New files are already picked up by the MediaStore
     * observer below, so on resume the library is only re-synced if the last sync is old, or a
     * setting that changes the library result (music folder, Hi-Fi flag) was edited meanwhile.
     */
    fun reloadSongsIfStale() {
        if (loadSongsRunning) return
        val age = android.os.SystemClock.elapsedRealtime() - lastSyncFinishedAtMs
        val fresh = lastSyncFinishedAtMs != 0L &&
            age < RESUME_RELOAD_MIN_INTERVAL_MS &&
            lastSyncSignature == librarySignature()
        if (!fresh) loadSongs()
    }

    fun refreshLibrary() {
        viewModelScope.launch {
            isLoading = true
            val refreshed = musicProvider.refreshLibrary { progress ->
                scanProgress = progress
            }
            if (refreshed.isNotEmpty()) {
                allSongs = refreshed
            }
            isLoading = false
            scanProgress = null
        }
    }

    /** Turns a picked tree URI (e.g. "primary:Music/Rock" or "1A2B-3C4D:Songs") into a file path. */
    private fun chosenFolderPath(uriStr: String): String? {
        val segment = android.net.Uri.parse(uriStr).lastPathSegment ?: return null
        val volume = segment.substringBefore(':', "")
        val relative = segment.substringAfter(':', "").trim('/')
        val root = if (volume.isEmpty() || volume.equals("primary", ignoreCase = true)) {
            android.os.Environment.getExternalStorageDirectory().absolutePath
        } else {
            "/storage/$volume"
        }
        return if (relative.isEmpty()) root else "$root/$relative"
    }

    private suspend fun syncSongsInternal() {
        val synced = musicProvider.syncSongs { progress ->
            scanProgress = progress
        }
        
        if (synced.isNotEmpty()) {
            val settingsManager = SettingsManager.getInstance(getApplication())
            if (settingsManager.isInitialFolderScanPending) {
                if (!settingsManager.showAllFoldersOnStart) {
                    val uriStr = settingsManager.musicFolderUri
                    if (uriStr != null) {
                        // Match by real path: every song under the chosen folder is kept, no
                        // matter how deep its sub-folder is. (Matching the chosen folder's NAME
                        // against each song's own parent folder hid everything whenever the songs
                        // sat only in sub-folders.)
                        val chosenPath = chosenFolderPath(uriStr)
                        if (chosenPath != null) {
                            val prefix = chosenPath.trimEnd('/') + "/"
                            val (inside, outside) = synced.partition {
                                it.path.startsWith(prefix, ignoreCase = true)
                            }
                            // If nothing matched (unknown path layout), hide nothing rather than
                            // leave the library empty.
                            if (inside.isNotEmpty()) {
                                val insideNames = inside.map { it.folderName }.toSet()
                                settingsManager.hiddenFolders =
                                    outside.map { it.folderName }.toSet() - insideNames
                            }
                        }
                    }
                }
                settingsManager.isInitialFolderScanPending = false
            }
            
            if (synced != allSongs) {
                allSongs = synced
            }
        } else {
            // If sync returned empty but we already had songs, don't clear the list.
            // This prevents the "no songs" bug when permissions or MediaStore fail temporarily.
            if (allSongs.isEmpty()) {
                allSongs = emptyList()
            }
        }
    }

    // Holds the pending edit fields while we wait on the Android 10+ "grant access to
    // modify this file" system dialog, so onWriteAccessGranted() can resume the same save
    // once the user approves it. Null when no edit is waiting on that dialog.
    private data class PendingEdit(
        val song: Song,
        val title: String,
        val artist: String,
        val album: String,
        val genre: String?,
        val coverUri: android.net.Uri?,
        val onSuccess: (writtenToFile: Boolean) -> Unit
    )
    private var pendingEdit: PendingEdit? = null

    fun updateMetadata(
        song: Song,
        title: String,
        artist: String,
        album: String,
        genre: String?,
        coverUri: android.net.Uri?,
        onNeedsWriteAccess: (android.content.IntentSender) -> Unit,
        onSuccess: (writtenToFile: Boolean) -> Unit
    ) {
        viewModelScope.launch {
            when (val result = metadataManager.updateSongMetadata(
                song = song,
                title = title,
                artist = artist,
                album = album,
                genre = genre,
                coverUri = coverUri?.toString()
            )) {
                is com.mwmods.wardio.tools.MetadataSaveResult.NeedsUserConsent -> {
                    // Keep the edit around so we can finish writing to disk once the user
                    // approves the system dialog (see onWriteAccessGranted).
                    pendingEdit = PendingEdit(song, title, artist, album, genre, coverUri, onSuccess)
                    onNeedsWriteAccess(result.intentSender)
                }
                is com.mwmods.wardio.tools.MetadataSaveResult.WrittenToFile,
                is com.mwmods.wardio.tools.MetadataSaveResult.SavedAsOverrideOnly -> {
                    val writtenToFile = result is com.mwmods.wardio.tools.MetadataSaveResult.WrittenToFile
                    allSongs = allSongs.map {
                        if (it.id == song.id) it.copy(
                            title = title,
                            artist = artist,
                            album = album,
                            genre = genre ?: it.genre,
                            coverUrl = coverUri?.toString() ?: it.coverUrl
                        ) else it
                    }
                    onSuccess(writtenToFile)
                    syncSongsInternal()
                }
                is com.mwmods.wardio.tools.MetadataSaveResult.Failed -> {
                    // Nothing saved at all; leave allSongs and the UI untouched.
                }
            }
        }
    }

    /** Call after the system "allow Wardio to modify this file" dialog returns RESULT_OK,
     *  to finish the save that was waiting on it. */
    fun onWriteAccessGranted() {
        val edit = pendingEdit ?: return
        pendingEdit = null
        updateMetadata(
            song = edit.song,
            title = edit.title,
            artist = edit.artist,
            album = edit.album,
            genre = edit.genre,
            coverUri = edit.coverUri,
            onNeedsWriteAccess = { /* shouldn't recur; drop silently if it somehow does */ },
            onSuccess = edit.onSuccess
        )
    }

    /** Call if the user declines/cancels the system write-access dialog, so we don't leave
     *  a stale pending edit around (the Room override was already saved either way). */
    fun onWriteAccessDenied() {
        val edit = pendingEdit ?: return
        pendingEdit = null
        // The in-app override was saved before the prompt, so show it even though the file
        // itself was left untouched.
        allSongs = allSongs.map {
            if (it.id == edit.song.id) it.copy(
                title = edit.title,
                artist = edit.artist,
                album = edit.album,
                genre = edit.genre ?: it.genre,
                coverUrl = edit.coverUri?.toString() ?: it.coverUrl
            ) else it
        }
        edit.onSuccess(false)
        viewModelScope.launch { syncSongsInternal() }
    }

    fun restoreOriginalMetadata(song: Song, onSuccess: () -> Unit) {
        viewModelScope.launch {
            val success = metadataManager.clearMetadataOverride(song.id)
            if (success) {
                syncSongsInternal()
                onSuccess()
            }
        }
    }

    fun toggleFavorite(song: Song) {
        viewModelScope.launch {
            val success = metadataManager.updateFavoriteStatus(song.id, !song.isFavorite)
            if (success) {
                allSongs = allSongs.map {
                    if (it.id == song.id) it.copy(isFavorite = !song.isFavorite) else it
                }
            }
        }
    }

    fun syncFavoriteStatusInMemory(songId: Long, isFavorite: Boolean) {
        allSongs = allSongs.map {
            if (it.id == songId) it.copy(isFavorite = isFavorite) else it
        }
    }

    // PLAYLISTS
    var playlists by mutableStateOf<List<com.mwmods.wardio.data.Playlist>>(emptyList())
        private set

    var playlistMappings by mutableStateOf<List<com.mwmods.wardio.data.PlaylistSong>>(emptyList())
        private set

    var topSongStats by mutableStateOf<List<com.mwmods.wardio.data.PlaybackStats>>(emptyList())
        private set
    var topPlaylistStats by mutableStateOf<List<com.mwmods.wardio.data.PlaybackStats>>(emptyList())
        private set
    var topArtistStats by mutableStateOf<List<com.mwmods.wardio.data.PlaybackStats>>(emptyList())
        private set

    fun loadPlaylists() {
        viewModelScope.launch {
            val (newPlaylists, newMappings) = withContext(Dispatchers.IO) {
                val db = com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication())
                Pair(db.playlistDao().getAllPlaylists(), db.playlistDao().getAllPlaylistMappings())
            }
            playlists = newPlaylists
            playlistMappings = newMappings
        }
    }

    fun createPlaylist(name: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication()).playlistDao().insertPlaylist(
                    com.mwmods.wardio.data.Playlist(name = name)
                )
            }
            loadPlaylists()
        }
    }

    private suspend fun awaitLoadPlaylists() {
        val (newPlaylists, newMappings) = withContext(Dispatchers.IO) {
            val db = com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication())
            Pair(db.playlistDao().getAllPlaylists(), db.playlistDao().getAllPlaylistMappings())
        }
        playlists = newPlaylists
        playlistMappings = newMappings
    }

    fun addSongToPlaylist(playlistId: Long, songId: Long, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication()).playlistDao().addSongToPlaylist(
                    com.mwmods.wardio.data.PlaylistSong(playlistId, songId)
                )
            }
            awaitLoadPlaylists()
            onComplete?.invoke()
        }
    }

    fun addSongsToPlaylist(playlistId: Long, songIds: List<Long>, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val db = com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication())
                val playlistSongs = songIds.map { com.mwmods.wardio.data.PlaylistSong(playlistId, it) }
                db.playlistDao().addSongsToPlaylist(playlistSongs)
            }
            awaitLoadPlaylists()
            onComplete?.invoke()
        }
    }
    fun removeSongsFromPlaylist(playlistId: Long, songIds: List<Long>, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val db = com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication())
                db.playlistDao().removeSongsFromPlaylist(playlistId, songIds)
            }
            awaitLoadPlaylists()
            onComplete?.invoke()
        }
    }

    fun removeSongFromPlaylist(playlistId: Long, songId: Long, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication()).playlistDao().removeSongFromPlaylist(playlistId, songId)
            }
            awaitLoadPlaylists()
            onComplete?.invoke()
        }
    }

    fun getPlaylistsContainingSong(songId: Long, callback: (List<Long>) -> Unit) {
        viewModelScope.launch {
            // This is a bit inefficient but works for now: check all playlists
            val all = withContext(Dispatchers.IO) {
                com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication()).playlistDao().getAllPlaylists()
            }
            val containingIds = mutableListOf<Long>()
            withContext(Dispatchers.IO) {
                val dao = com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication()).playlistDao()
                for (playlist in all) {
                    val songIds = dao.getSongIdsForPlaylist(playlist.id)
                    if (songIds.contains(songId)) {
                        containingIds.add(playlist.id)
                    }
                }
            }
            callback(containingIds)
        }
    }

    fun getSongsForPlaylist(playlistId: Long, callback: (List<Song>) -> Unit) {
        viewModelScope.launch {
            val ids = withContext(Dispatchers.IO) {
                com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication()).playlistDao().getSongIdsForPlaylist(playlistId)
            }
            callback(allSongs.filter { it.id in ids })
        }
    }

    fun getSongsForPlaylistSync(playlistId: Long): List<Song> {
        val songIds = playlistMappings.filter { it.playlistId == playlistId }.sortedBy { it.addedAt }.map { it.songId }
        val songMap = allSongs.associateBy { it.id }
        return songIds.mapNotNull { songMap[it] }
    }

    fun deletePlaylist(playlist: com.mwmods.wardio.data.Playlist, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication()).playlistDao().deletePlaylist(playlist)
            }
            loadPlaylists()
            onComplete?.invoke()
        }
    }

    fun renamePlaylist(playlistId: Long, newName: String, onComplete: (() -> Unit)? = null) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val db = com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication())
                val playlist = db.playlistDao().getAllPlaylists().find { it.id == playlistId }
                if (playlist != null) {
                    db.playlistDao().updatePlaylist(playlist.copy(name = newName))
                }
            }
            loadPlaylists()
            onComplete?.invoke()
        }
    }

    fun getPlaylistPreviewCovers(playlistId: Long, callback: (List<String?>) -> Unit) {
        viewModelScope.launch {
            val ids = withContext(Dispatchers.IO) {
                com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication()).playlistDao().getSongIdsForPlaylist(playlistId)
            }
            val covers = allSongs.filter { it.id in ids.take(4) }.map { it.coverUrl ?: it.albumArtUri?.toString() }
            callback(covers)
        }
    }

    fun getPlaylistInfo(playlistId: Long, callback: (Int, Long) -> Unit) {
        viewModelScope.launch {
            val ids = withContext(Dispatchers.IO) {
                com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication()).playlistDao().getSongIdsForPlaylist(playlistId)
            }
            val playlistSongs = allSongs.filter { it.id in ids }
            val count = playlistSongs.size
            val totalDuration = playlistSongs.sumOf { it.duration }
            callback(count, totalDuration)
        }
    }

    private fun observeStats() {
        viewModelScope.launch {
            val db = com.mwmods.wardio.data.MusicDatabase.getDatabase(getApplication())
            val dao = db.playbackStatsDao()
            
            launch {
                dao.getTopByCountFlow("SONG", 3).collect { topSongStats = it }
            }
            launch {
                dao.getTopByTimeFlow("PLAYLIST", 1).collect { topPlaylistStats = it }
            }
            launch {
                dao.getTopByTimeFlow("ARTIST", 1).collect { topArtistStats = it }
            }
        }
    }

    fun prepareDeleteSong(song: Song) {
        if (!visuallyDeletedIds.contains(song.id)) {
            visuallyDeletedIds.add(song.id)
        }
    }

    fun undoDeleteSong(song: Song) {
        visuallyDeletedIds.remove(song.id)
    }

    /** Overload for call sites that only have the ID on hand (e.g. after a delete-permission
     * request is declined, where reconstructing a full Song is unnecessary). */
    fun undoDeleteSong(songId: Long) {
        visuallyDeletedIds.remove(songId)
    }

    /**
     * On Android 10+ (scoped storage), deleting a file this app doesn't own via
     * ContentResolver/File APIs is denied by the OS rather than throwing a plain
     * SecurityException: it throws RecoverableSecurityException (API 29+), which carries an
     * IntentSender the user can confirm to grant one-time delete access. That confirmation has
     * to come from an Activity (IntentSenderRequest), so when this fires, the ViewModel exposes
     * it here instead of swallowing it; WardioMainActivity observes this, shows the system
     * prompt, and calls deleteSongPermanently again on success.
     *
     * Held as a single pending request (not a list) because only one delete confirmation can be
     * on screen at a time.
     */
    var pendingDeleteRequest by mutableStateOf<PendingDelete?>(null)
        private set

    data class PendingDelete(
        val songId: Long,
        val songData: String,
        val songUri: android.net.Uri,
        val intentSender: android.content.IntentSender,
        /** True on Android 11+: the system itself deletes the file once the user confirms. */
        val systemDeletes: Boolean = false
    )

    fun clearPendingDeleteRequest() {
        pendingDeleteRequest = null
    }

    /**
     * Android 11+: called after the user approved MediaStore.createDeleteRequest. The system has
     * already removed the file and its MediaStore row, so only Wardio's own bookkeeping is left.
     */
    fun onSystemDeleteConfirmed(songId: Long) {
        val context = getApplication<Application>()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                try {
                    val db = com.mwmods.wardio.data.MusicDatabase.getDatabase(context)
                    val override = db.songOverrideDao().getOverrideForSong(songId)
                    if (override != null) {
                        db.songOverrideDao().deleteOverride(override)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            loadSongs()
            visuallyDeletedIds.remove(songId)
        }
    }

    fun deleteSongPermanently(songId: Long, songData: String, songUri: android.net.Uri) {
        val context = getApplication<Application>()

        // Android 11+: ask the system straight away. One confirmation, and the system deletes
        // the file itself even if Wardio doesn't own it -- no folder scan, no failed attempts
        // first, so the prompt appears immediately.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val sender = try {
                MediaStore.createDeleteRequest(context.contentResolver, listOf(songUri)).intentSender
            } catch (e: Exception) {
                null
            }
            if (sender != null) {
                pendingDeleteRequest = PendingDelete(songId, songData, songUri, sender, systemDeletes = true)
                return
            }
        }

        viewModelScope.launch {
            var needsUserConfirmation: PendingDelete? = null

            val deleted = withContext(Dispatchers.IO) {
                try {
                    val file = java.io.File(songData)

                    // 1. Delete the MediaStore row. On scoped storage this can succeed (rows > 0)
                    // while leaving the actual file on disk untouched if the app doesn't own it -
                    // that mismatch is exactly what let a "deleted" song silently reappear on the
                    // next library scan. So a MediaStore row deletion is no longer treated as
                    // success by itself; only file.exists() below decides that.
                    try {
                        context.contentResolver.delete(songUri, null, null)
                    } catch (e: SecurityException) {
                        // RecoverableSecurityException (API 29+) extends SecurityException and
                        // carries the IntentSender needed to ask the user for delete access.
                        // Guarded by SDK_INT so the class itself is never touched below API 29,
                        // where it doesn't exist.
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
                            e is android.app.RecoverableSecurityException
                        ) {
                            needsUserConfirmation = PendingDelete(
                                songId, songData, songUri,
                                e.userAction.actionIntent.intentSender
                            )
                        }
                        // If it's not recoverable (e.g. pre-29), fall through to the direct
                        // file delete attempt below, which will also fail harmlessly if the
                        // app has no access.
                    }

                    // 2. Fallback: direct file delete (works pre-scoped-storage, or if the app
                    // already has raw write access to this path).
                    if (file.exists()) {
                        file.delete()
                    }

                    // Ground truth: only count this as deleted if the file is actually gone.
                    val success = !file.exists()

                    if (success) {
                        val db = com.mwmods.wardio.data.MusicDatabase.getDatabase(context)
                        val override = db.songOverrideDao().getOverrideForSong(songId)
                        if (override != null) {
                            db.songOverrideDao().deleteOverride(override)
                        }
                    }

                    success
                } catch (e: Exception) {
                    e.printStackTrace()
                    false
                }
            }

            if (needsUserConfirmation != null) {
                // Keep the song hidden (visuallyDeletedIds stays as-is) until the user responds
                // to the system prompt, so it doesn't flash back into the list first.
                pendingDeleteRequest = needsUserConfirmation
                return@launch
            }

            if (deleted) {
                loadSongs()
                visuallyDeletedIds.remove(songId)
            } else {
                // Couldn't actually remove the file (no SAF access, no recoverable permission
                // grant available, e.g. below API 29). Un-hide it rather than leaving it stuck
                // in limbo, since the next library scan would bring it back anyway.
                visuallyDeletedIds.remove(songId)
            }
        }
    }

    private var mediaStoreObserver: ContentObserver? = null
    private var debounceJob: Job? = null

    private fun registerMediaStoreObserver() {
        val context = getApplication<Application>()
        val handler = Handler(Looper.getMainLooper())
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                onChange(selfChange, null)
            }
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                debounceJob?.cancel()
                debounceJob = viewModelScope.launch {
                    delay(2000)
                    syncSongsInternal()
                }
            }
        }
        context.contentResolver.registerContentObserver(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            true,
            observer
        )
        mediaStoreObserver = observer
    }

    init {
        registerMediaStoreObserver()
        loadSongs()
        loadPlaylists()
        observeStats()
    }

    private companion object {
        const val RESUME_RELOAD_MIN_INTERVAL_MS = 10 * 60 * 1000L
    }

    override fun onCleared() {
        super.onCleared()
        mediaStoreObserver?.let {
            getApplication<Application>().contentResolver.unregisterContentObserver(it)
        }
    }
}


