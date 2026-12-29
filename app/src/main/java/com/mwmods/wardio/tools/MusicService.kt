package com.mwmods.wardio.tools

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.support.v4.media.session.MediaSessionCompat
import android.net.Uri
import android.content.ContentUris
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import androidx.media.MediaBrowserServiceCompat
import com.mwmods.wardio.data.MusicDatabase
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import coil.ImageLoader
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.mwmods.wardio.BuildConfig
import com.mwmods.wardio.R
import com.mwmods.wardio.audio.WardioPlayerSlot
import com.mwmods.wardio.audio.ReverbAudioProcessor
import com.mwmods.wardio.audio.LoudnessEffect
import com.mwmods.wardio.ui.activities.ExternalPlayerActivity
import com.mwmods.wardio.ui.activities.WardioMainActivity
import kotlinx.coroutines.*
import android.media.audiofx.Equalizer
import android.media.AudioManager
import android.media.AudioFocusRequest
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import java.io.File
import java.util.regex.Pattern
import android.util.Log
import android.os.SystemClock
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.widget.RemoteViews
import android.media.AudioDeviceInfo

@UnstableApi
class MusicService : MediaBrowserServiceCompat() {
    // Two ExoPlayer-backed "slots" replace the old pair of android.media.MediaPlayer
    // instances. Each slot owns its own ExoPlayer plus its own balance/reverb/dynamics
    // AudioProcessor chain (see WardioPlayerSlot), so the two songs during a crossfade
    // each get correctly-processed audio right up until the handover.
    private var primarySlot: WardioPlayerSlot? = null
    private var secondarySlot: WardioPlayerSlot? = null
    private var isCrossfading = false

    // Sleep timer fade-out (see fadeOutAndPause).
    private var sleepFadeJob: Job? = null
    @Volatile
    private var sleepFading = false
    // The fade leaves the volume at zero; it is put back to normal when playback resumes.
    private var sleepVolumeNeedsRestore = false

    private var mediaSession: MediaSessionCompat? = null
    private val binder = MusicBinder()
    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())

    // Set the instant the service starts tearing itself down (ACTION_CLOSE, quitApp()).
    // Guards showNotification()/startForeground()
    // against a late-arriving async coroutine (e.g. pause()'s album-art fetch)
    // resurrecting the notification and foreground state
    // right after they were deliberately removed — stopSelf()/stopForeground() don't
    // cancel already-in-flight serviceScope work, only onDestroy() does, and that can
    // run after such a coroutine resumes.
    @Volatile
    private var isShuttingDown = false

    internal var equalizer: Equalizer? = null

    internal var loudnessEffect: LoudnessEffect? = null

    private var secondaryEqualizer: Equalizer? = null

    private lateinit var settingsManager: SettingsManager
    private lateinit var audioManager: AudioManager
    private var audioFocusRequest: AudioFocusRequest? = null
    private var wasPlayingBeforeLoss = false
    private var widgetUpdateJob: Job? = null
    private var lastSongForBlur: Song? = null
    private var lastBlurredBitmap: Bitmap? = null
    private var becomingNoisyReceiver: BroadcastReceiver? = null

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                // Permanent focus loss (another app claimed audio): pause
                wasPlayingBeforeLoss = false
                pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                // Transient loss (incoming call, etc): pause, try to resume later
                wasPlayingBeforeLoss = isPlaying()
                pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // Notification/brief sound: lower volume (balance is applied separately
                // inside each slot's BalanceAudioProcessor, so this only needs the overall level)
                primarySlot?.setVolume(0.2f)
                secondarySlot?.setVolume(0.2f)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                // Regained focus: restore volume and resume if we were playing
                primarySlot?.setVolume(1f)
                secondarySlot?.setVolume(1f)
                if (wasPlayingBeforeLoss) {
                    resume()
                    wasPlayingBeforeLoss = false
                }
            }
        }
    }

    companion object {
        const val ACTION_PLAY = "com.mwmods.wardio.ACTION_PLAY"
        const val ACTION_PAUSE = "com.mwmods.wardio.ACTION_PAUSE"
        const val ACTION_PREVIOUS = "com.mwmods.wardio.ACTION_PREVIOUS"
        const val ACTION_NEXT = "com.mwmods.wardio.ACTION_NEXT"
        const val ACTION_SHUFFLE = "com.mwmods.wardio.ACTION_SHUFFLE"
        const val ACTION_FAVORITE = "com.mwmods.wardio.ACTION_FAVORITE"
        const val ACTION_CLOSE = "com.mwmods.wardio.ACTION_CLOSE"

        /** The X button: closes the whole app for good (see [quitApp]). */
        const val ACTION_QUIT = "com.mwmods.wardio.ACTION_QUIT"

        /** Longest side (px) of the cover used for the notification / media session (see fetchAlbumArt). */
        private const val NOTIFICATION_ART_MAX_PX = 640
    }

    inner class MusicBinder : Binder() {
        fun getService(): MusicService = this@MusicService
    }

    // Tracks whether onPrimaryReady/onSecondaryReady has already fired for the current
    // media item, since ExoPlayer's STATE_READY can be (re)reported (e.g. after a seek)
    // — unlike MediaPlayer's setOnPreparedListener, which only ever fires once per prepare.
    private var primaryReadyFired = false
    private var secondaryReadyFired = false

    // Set by restorePlayback() just before the new slot's media is set; consumed once by
    // onPrimaryReady() when STATE_READY fires, since ExoPlayer has no synchronous
    // "prepared" callback to seek inside the way MediaPlayer's setOnPreparedListener did.
    private var pendingRestorePositionMs: Long? = null
    private var pendingRestoreAndPlay: Boolean = true

    private val primaryPlayerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val p = primarySlot?.player
            PlaybackLog.log("isPlaying=$isPlaying state=${p?.playbackState} playWhenReady=${p?.playWhenReady} pos=${p?.currentPosition}")
            // Re-sync the MediaSession with the real player state. Without this, a seek (which
            // briefly flips isPlaying to false while ExoPlayer buffers) could leave the session
            // reporting PAUSED for good, so the notification showed a "play" button and a frozen
            // progress bar while the audio was actually playing.
            if (!isShuttingDown) updatePlaybackState()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                PlaybackLog.log("seek ${oldPosition.positionMs} -> ${newPosition.positionMs}")
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            PlaybackLog.log("state=$playbackState playWhenReady=${primarySlot?.player?.playWhenReady} pos=${primarySlot?.player?.currentPosition}")
            // Seek finished (BUFFERING -> READY) or any other state change: refresh the session's
            // state/position. STATE_ENDED is skipped on purpose — the end-of-track handlers below
            // publish the next state themselves, and writing PAUSED here would just flicker.
            if (playbackState != Player.STATE_ENDED && !isShuttingDown) updatePlaybackState()
            when (playbackState) {
                Player.STATE_READY -> {
                    if (!primaryReadyFired) {
                        primaryReadyFired = true
                        currentSong()?.let { onPrimaryReady(it) }
                    }
                }
                Player.STATE_ENDED -> {
                    if (!isCrossfading) {
                        PlaybackManager.getInstance(applicationContext).playNextFromService(true)
                    }
                }
            }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            Log.e("MusicService", "Primary player error", error)
            PlaybackLog.log("PLAYER ERROR ${error.errorCodeName}: ${error.message}")
            // Mirrors the old setOnErrorListener returning true: swallow the error
            // instead of letting a broken track silently stall playback, but don't
            // treat it as a natural end-of-track (STATE_ENDED handles that separately).
            if (!isCrossfading) {
                val pm = PlaybackManager.getInstance(applicationContext)
                val song = pm.currentSong
                val now = SystemClock.elapsedRealtime()
                // An error from the audio pipeline itself (AudioTrack hiccup, an effect throwing, a
                // transient runtime check) says nothing about the file being unplayable. Skipping
                // the song for it was what made music "jump to the next track" after a glitch, so
                // rebuild the player at the same position first — at most once every 15 s; a
                // second error right after (or any file/decoder error) still skips as before.
                val pipelineError = when (error.errorCode) {
                    androidx.media3.common.PlaybackException.ERROR_CODE_UNSPECIFIED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK,
                    androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED -> true
                    else -> false
                }
                if (pipelineError && song != null && now - lastErrorRetryAtMs > ERROR_RETRY_COOLDOWN_MS) {
                    lastErrorRetryAtMs = now
                    val pos = try { primarySlot?.player?.currentPosition ?: 0L } catch (e: Exception) { 0L }
                    PlaybackLog.log("PLAYER ERROR on audio pipeline -> rebuilding player at ${pos}ms instead of skipping")
                    serviceScope.launch { restorePlayback(song, pos.coerceAtLeast(0L), true) }
                } else {
                    pm.playNextFromService(true, songFailed = true)
                }
            }
        }
    }

    // One retry per 15 s for audio-pipeline errors (see onPlayerError above).
    private val ERROR_RETRY_COOLDOWN_MS = 15_000L
    @Volatile private var lastErrorRetryAtMs = 0L

    private val secondaryPlayerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY && !secondaryReadyFired) {
                secondaryReadyFired = true
                onSecondaryReady()
            }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            Log.e("MusicService", "Secondary player error", error)
        }
    }

    override fun onCreate() {
        super.onCreate()
        PlaybackLog.init(applicationContext)
        // Marks which build wrote the lines that follow (read from BuildConfig, so it always
        // matches the app version), so a shared log shows at a glance
        // whether it came from this watchdog/underrun-storm version or an older one.
        PlaybackLog.log("=== MusicService created, build=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ===")
        startStallWatchdog()
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager

        becomingNoisyReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && isPlaying()) {
                    pause()
                }
            }
        }
        registerReceiver(becomingNoisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))

        mediaSession = MediaSessionCompat(this, "MusicService").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() { resume() }
                override fun onPause() { pause() }
                override fun onSkipToNext() {
                    PlaybackManager.getInstance(applicationContext).playNextFromService()
                }
                override fun onSkipToPrevious() {
                    PlaybackManager.getInstance(applicationContext).playPreviousFromService()
                }
                override fun onSeekTo(pos: Long) { seekTo(pos.toInt()) }
                override fun onCustomAction(action: String?, extras: Bundle?) {
                    val pm = PlaybackManager.getInstance(applicationContext)
                    when (action) {
                        "shuffle" -> {
                            pm.toggleShuffle()
                            // Fetch art before rebuilding the notification, same fix as the
                            // favorite button: calling showNotification without it clears the
                            // large icon (album art) until the next play/pause/skip.
                            pm.currentSong?.let { song ->
                                serviceScope.launch {
                                    val art = fetchAlbumArt(song)
                                    showNotification(song, isPlaying(), art)
                                }
                            }
                            updatePlaybackState()
                        }
                        "favorite" -> {
                            pm.toggleFavorite(onFavoriteToggled = { updatedSong ->
                                val provider = MusicProvider(applicationContext)
                                provider.updateSongInCache(updatedSong)
                                // Notification refresh happens centrally via the
                                // refreshNotification flow collector — see ACTION_FAVORITE.
                                updatePlaybackState()
                            })
                        }
                        // The X of the media controls (Android 13+ draws them from the session).
                        "close" -> quitApp()
                    }
                }

                override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
                    if (mediaId == null) return
                    serviceScope.launch {
                        val playbackManager = PlaybackManager.getInstance(applicationContext)
                        val provider = MusicProvider(applicationContext)
                        val db = MusicDatabase.getDatabase(applicationContext)

                        val hiddenFolders = settingsManager.hiddenFolders
                        when {
                            mediaId.startsWith("song_allsongs_") -> {
                                val songId = mediaId.substringAfter("song_allsongs_").toLongOrNull() ?: return@launch
                                val songs = provider.getCachedSongs().filter { !hiddenFolders.contains(it.folderName) }
                                val targetSong = songs.find { it.id == songId } ?: return@launch
                                playbackManager.play(targetSong, songs, -100L, category = "ALL", shuffleMode = playbackManager.isShuffle)
                            }
                            mediaId.startsWith("song_favs_") -> {
                                val songId = mediaId.substringAfter("song_favs_").toLongOrNull() ?: return@launch
                                val songs = provider.getCachedSongs().filter { it.isFavorite && !hiddenFolders.contains(it.folderName) }
                                val targetSong = songs.find { it.id == songId } ?: return@launch
                                playbackManager.play(targetSong, songs, -200L, category = "FAVORITES")
                            }
                            mediaId.startsWith("song_playlist_") -> {
                                val parts = mediaId.removePrefix("song_playlist_").split("_")
                                if (parts.size < 2) return@launch
                                val playlistId = parts[0].toLongOrNull() ?: return@launch
                                val songId = parts[1].toLongOrNull() ?: return@launch

                                val songIds = db.playlistDao().getSongIdsForPlaylist(playlistId)
                                val allCached = provider.getCachedSongs()
                                val playlistSongs = songIds.mapNotNull { id -> allCached.find { it.id == id } }
                                val targetSong = playlistSongs.find { it.id == songId } ?: return@launch
                                playbackManager.play(targetSong, playlistSongs, playlistId, category = "PLAYLISTS")
                            }
                        }
                    }
                }
            })
            isActive = true
        }
        sessionToken = mediaSession?.sessionToken
        settingsManager = SettingsManager.getInstance(this)

        serviceScope.launch {
            PlaybackManager.getInstance(this@MusicService).refreshNotification.collect {
                val pm = PlaybackManager.getInstance(this@MusicService)
                val song = pm.currentSong
                if (song != null) {
                    // Fetch album art before rebuilding the notification — calling
                    // showNotification() without it (the old behavior here) passes art=null,
                    // which clears the notification's large icon. That's exactly why the art
                    // used to blink away right after tapping favorite, until the next
                    // pause/next/previous action rebuilt the notification correctly with art.
                    val art = fetchAlbumArt(song)
                    showNotification(song, isPlaying(), art)
                }
                updatePlaybackState()
            }
        }
    }

    private fun requestAudioFocus(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .setWillPauseWhenDucked(false)
                .build()
            audioFocusRequest = request
            audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusListener)
        }
    }

    /**
     * Creates/attaches the platform android.media.audiofx effects (Equalizer, LoudnessEnhancer)
     * for a session. These constructors and their release()/enabled/setBandLevel calls are
     * Binder IPC round-trips into the audio HAL, which can take a perceptible amount of time on
     * some devices/ROMs. Unlike the DSP AudioProcessors (bass boost, spatial audio, reverb,
     * dynamics, balance, mono), which only flip lightweight
     * @Volatile fields, these calls previously ran directly on the main thread inside
     * onPrimaryReady()/onSecondaryReady() and could stall the whole UI — including the
     * player's cover-spin/glow animations that gate on isPlaying — for the duration of
     * every track change. Running them on Dispatchers.IO keeps that IPC work off the UI
     * thread; the resulting effect objects are only ever read/written from the main thread
     * after this suspends back onto it, so there's no risk of the two coroutines racing on
     * the same field.
     */
    private suspend fun setupAudioFx(sessionId: Int, isSecondary: Boolean = false) {
        if (sessionId == 0) return // ExoPlayer hasn't produced a valid session id yet

        // New effects are built FIRST (off the main thread) into locals, and only then swapped
        // into the fields on the main thread. The old instances are released after the swap.
        // Previously the old Equalizer was released before the new one existed while the
        // field still pointed at it, so the UI (Compose) could call getNumberOfPresets()/etc.
        // on a released effect and crash with "called on uninitialized AudioEffect".
        val built = withContext(Dispatchers.IO) {
            if (isSecondary) {
                loudnessEffect?.release(true)
            } else {
                loudnessEffect?.release(false)
            }

            var eq: Equalizer? = null
            try {
                // Written disabled first, then enabled only after every band is in place.
                // A freshly-constructed Equalizer starts enabled=false with all bands at 0dB;
                // flipping enabled=true before writing the stored levels makes the HAL render
                // the flat curve briefly and then jump to the stored one (audible glitch on
                // some devices). Writing bands while disabled avoids that transition.
                val e = Equalizer(0, sessionId)
                eq = e
                e.enabled = false
                val storedBands = settingsManager.eqBandLevels.split(",").filter { it.isNotEmpty() }
                if (storedBands.size == e.numberOfBands.toInt()) {
                    for (i in 0 until e.numberOfBands) {
                        try {
                            e.setBandLevel(i.toShort(), storedBands[i].toShort())
                        } catch (ex: Exception) { ex.printStackTrace() }
                    }
                }
                e.enabled = settingsManager.isEqEnabled
            } catch (e: Exception) {
                e.printStackTrace()
                safeRelease(eq)
                eq = null
            }

            try {
                if (isSecondary) {
                    // Created here if the primary one doesn't exist (its setup may have failed),
                    // so the incoming song never plays without loudness while the outgoing one has it.
                    val loud = loudnessEffect ?: LoudnessEffect().also { loudnessEffect = it }
                    loud.setup(sessionId, true, settingsManager.isLoudnessEnabled, settingsManager.loudnessGain)
                } else {
                    val loud = LoudnessEffect().apply {
                        setup(sessionId, false, settingsManager.isLoudnessEnabled, settingsManager.loudnessGain)
                    }
                    loudnessEffect = loud
                }
            } catch (e: Exception) { e.printStackTrace() }

            eq
        }

        // Swap on the main thread, then release the previous instances.
        val old = withContext(Dispatchers.Main) {
            if (isSecondary) {
                val prev = secondaryEqualizer
                secondaryEqualizer = built
                prev
            } else {
                val prev = equalizer
                equalizer = built
                prev
            }
        }
        withContext(Dispatchers.IO) {
            safeRelease(old)
        }
    }

    private fun safeRelease(effect: android.media.audiofx.AudioEffect?) {
        try { effect?.release() } catch (e: Exception) { e.printStackTrace() }
    }

    /** Releases the platform effects attached to the incoming (secondary) slot, if any. */
    private fun releaseSecondaryFx() {
        val eq = secondaryEqualizer
        secondaryEqualizer = null
        safeRelease(eq)
        try { loudnessEffect?.release(true) } catch (e: Exception) { e.printStackTrace() }
    }

    /**
     * Applies bass boost/spatial audio/balance/reverb/dynamics/mono to a player slot's own AudioProcessor chain. Unlike
     * setupAudioFx (which hosts platform android.media.audiofx effects keyed by session id),
     * these run inside ExoPlayer's own audio pipeline and don't depend on a session id or any
     * OEM effects implementation, so they can be (re)applied at any time, including before the
     * slot has started playback.
     */
    private fun applyDspSettings(slot: WardioPlayerSlot) {
        if (PlaybackLog.isActive()) {
            val pm = PlaybackManager.getInstance(applicationContext)
            PlaybackLog.log(
                "effects build=${BuildConfig.VERSION_NAME} eq=${settingsManager.isEqEnabled} " +
                    "bass=${settingsManager.isBassBoostEnabled} spatial=${settingsManager.isSpatialAudioEnabled} " +
                    "reverb=${settingsManager.reverbPreset}/${settingsManager.convolutionSpace} " +
                    "dynamics=${settingsManager.dynamicsPreset} visualizer(mini/full/glow)=" +
                    "${pm.isMiniPlayerVisualizerEnabled}/${pm.isFullPlayerVisualizerEnabled}/${pm.isCoverGlowEnabled}"
            )
        }
        slot.setBalance(PlaybackManager.getInstance(applicationContext).balance)
        slot.setBassBoost(settingsManager.isBassBoostEnabled, settingsManager.bassBoostStrength)
        slot.setSpatialAudio(settingsManager.isSpatialAudioEnabled, settingsManager.spatialAudioStrength)
        slot.setReverbPreset(settingsManager.reverbPreset)
        slot.setDynamicsPreset(settingsManager.dynamicsPreset)
        slot.setMonoEnabled(settingsManager.isMonoAudioEnabled)

        // Re-apply any manual reverb overrides on top of the preset's defaults. A value of
        // -1f means "no override saved" (see SettingsManager), so the preset's own value
        // from setReverbPreset above is left as-is in that case.
        settingsManager.reverbWetLevelOverride.let { if (it >= 0f) slot.setReverbWetLevel(it) }
        settingsManager.reverbPreDelayOverride.let { if (it >= 0f) slot.setReverbPreDelayMs(it) }
        settingsManager.reverbHighDampingOverride.let { if (it >= 0f) slot.setReverbHighDamping(it) }
        settingsManager.reverbLowDampingOverride.let { if (it >= 0f) slot.setReverbLowDamping(it) }
        settingsManager.reverbDecayMsOverride.let { if (it > 0) slot.setReverbDecayMs(it) }
        settingsManager.reverbStereoWidthOverride.let { if (it >= 0f) slot.setReverbStereoWidth(it) }

        // Real-IR reverb restores after the algorithmic preset above, since setIrSpace(index >=
        // 0) turns the algorithmic preset back off — applying them in this order means
        // whichever the user had active last (persisted as convolutionSpace >= 0 vs
        // reverbPreset != 0, never both) wins on a freshly created slot, matching what was
        // actually audible when the app was last closed. These setters only record the wanted
        // state: the processor builds (or fetches from its cache) the IR kernel off the audio
        // thread and swaps it in silently, so re-applying settings never stalls or clicks.
        val savedSpace = settingsManager.convolutionSpace
        if (savedSpace >= 0) {
            slot.setIrHighQuality(settingsManager.convolutionHighQuality)
            slot.setIrSpace(savedSpace)
            slot.setIrWetLevel(settingsManager.convolutionWetLevel)
        }
    }

    // Guards the cold-start restore below against a second widget tap arriving while the first
    // one is still loading the library cache.
    private var coldStartJob: Job? = null

    /**
     * The widget / notification buttons can reach a service that was just created: the app was
     * closed and its process killed. There is then no player and PlaybackManager is empty, because
     * the saved session is normally restored by WardioMainActivity — which is not running. Without
     * this, [resume] / next / previous find nothing to act on and the buttons silently do nothing.
     *
     * Brings the saved session back (queue, song, position) without any UI, then performs [action].
     * The library comes from its on-disk cache; reading it is done off the main thread.
     */
    private fun handleColdStart(pm: PlaybackManager, action: String) {
        if (coldStartJob?.isActive == true) return
        coldStartJob = serviceScope.launch {
            val wantsPlay = action == ACTION_PLAY
            // Play / pause bring the saved song into the player (paused for pause). Next / previous
            // only need the queue: they start a different song right after.
            val loadPlayer = action == ACTION_PLAY || action == ACTION_PAUSE

            val songs = if (pm.currentSong == null) {
                withContext(Dispatchers.IO) { MusicProvider(applicationContext).getCachedSongs() }
            } else emptyList()

            val restored = pm.restoreSessionForService(this@MusicService, songs, wantsPlay, loadPlayer)
            if (!restored) {
                // Nothing saved to play. Do not leave an idle started service behind.
                updateWidget()
                stopSelf()
                return@launch
            }

            when (action) {
                ACTION_NEXT -> pm.playNextFromService()
                ACTION_PREVIOUS -> pm.playPreviousFromService()
                ACTION_PLAY -> {
                    // restorePlayback() already set playWhenReady; resume() is not used here
                    // because it needs a live player and would also re-run the notification.
                    startWidgetUpdateTimer()
                    startCrossfadeMonitor()
                }
            }
            // Shows the saved song with the right play / pause icon (a widget drawn before the
            // process was killed still shows its old state).
            updateWidget()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val pm = PlaybackManager.getInstance(this)

        // START_STICKY makes the system restart this service with a null intent after it killed the
        // process (e.g. low memory while playing). The widget still shows the song and the
        // play/pause icon of the dead session, and nothing can redraw it: there is no callback when
        // a process dies. This restart is the first moment our code runs again, so redraw the
        // widget from the fresh, empty state ("no song playing" + a play button that restores the
        // last session, see handleColdStart) and stop; nothing is playing.
        if (intent == null && primarySlot == null) {
            updateWidget()
            stopSelf()
            return START_NOT_STICKY
        }

        if (primarySlot == null && action != null &&
            (action == ACTION_PLAY || action == ACTION_PAUSE || action == ACTION_NEXT || action == ACTION_PREVIOUS)
        ) {
            handleColdStart(pm, action)
            return START_STICKY
        }

        when (action) {
            ACTION_PLAY -> resume()
            ACTION_PAUSE -> pause()
            ACTION_PREVIOUS -> pm.playPreviousFromService()
            ACTION_NEXT -> pm.playNextFromService()
            ACTION_SHUFFLE -> {
                pm.toggleShuffle()
                // Same art-preserving fix as onCustomAction("shuffle") above.
                currentSong()?.let { song ->
                    serviceScope.launch {
                        val art = fetchAlbumArt(song)
                        showNotification(song, isPlaying(), art)
                    }
                }
                updatePlaybackState()
            }
            ACTION_FAVORITE -> {
                pm.toggleFavorite(onFavoriteToggled = { updatedSong ->
                    val provider = MusicProvider(this)
                    provider.updateSongInCache(updatedSong)
                    // Notification refresh (with album art) now happens once, centrally,
                    // via the refreshNotification flow collector in onCreate() — toggleFavorite
                    // already emits into it. Calling showNotification directly here too used to
                    // race that collector and, since this call omitted the art parameter, could
                    // win the race and briefly clear the notification's album art.
                })
            }
            ACTION_CLOSE -> closePlayback()
            ACTION_QUIT -> quitApp()
        }
        return START_STICKY
    }

    /**
     * Pauses everything, removes the notification and stops the service. Used by the
     * notification's close button and by the popup player opened from "Open with".
     */
    fun closePlayback() {
        isShuttingDown = true
        primarySlot?.player?.pause()
        secondarySlot?.player?.pause()
        PlaybackManager.getInstance(applicationContext).updatePlayingState(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * Closes the whole app for good: pauses, saves the session, takes the media controls and the
     * notification down, stops the service, and lets [AppExit] finish every screen and end the
     * process. Used by the X button (notification and media controls), by the app being swiped
     * away from Recents while nothing plays, and by the 3-minute idle timer.
     */
    fun quitApp() {
        isShuttingDown = true
        cancelSleepFade()
        primarySlot?.player?.pause()
        secondarySlot?.player?.pause()
        val pm = PlaybackManager.getInstance(applicationContext)
        pm.updatePlayingState(false)
        try {
            pm.savePlaybackState(wasPlaying = false)
        } catch (e: Exception) {
            Log.w("MusicService", "Could not save the session before exiting", e)
        }
        // So the home-screen widget does not stay on "playing" once the process is gone; its play
        // button brings the saved session back (see handleColdStart).
        updateWidget()
        abandonAudioFocus()
        stopForeground(STOP_FOREGROUND_REMOVE)
        mediaSession?.isActive = false
        mediaSession?.release()
        stopSelf()
        AppExit.exitNow()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // The "Open with" popup lives in its own task and never uses this service, so that task
        // going away says nothing about the app: leave everything as it is.
        if (rootIntent?.component?.className == ExternalPlayerActivity::class.java.name) return
        val pm = PlaybackManager.getInstance(this)
        val song = pm.currentSong
        // Reads pm.isPlaying (a synchronously-updated mutableStateOf flipped the instant
        // pause()/resume() run) instead of this.isPlaying() (which reads ExoPlayer's own
        // player.isPlaying). ExoPlayer's isPlaying can lag a beat behind pause() actually
        // being called — if the user pauses and then swipes the app away fast enough,
        // this used to sometimes read the stale "still playing" value and wrongly keep
        // the notification alive instead of tearing it down, which is why the notification
        // disappearing after "pause then exit" felt inconsistent from one time to the next.
        if (song != null && pm.isPlaying) {
            // Music is actively playing: keep the real notification with full playback controls
            // alive so the user can still control playback from the notification shade after
            // swiping the app away from recent tasks, instead of replacing it with an empty one.
            // Fetch art before rebuilding the notification, same fix as the shuffle/favorite
            // buttons: calling showNotification without it clears the large icon (album art)
            // until the next play/pause/skip action is pressed.
            serviceScope.launch {
                val art = fetchAlbumArt(song)
                showNotification(song, true, art)
            }
        } else {
            // Nothing is playing and the app was swiped away: close it for good (service,
            // notification and process), not just the service.
            quitApp()
        }
    }


    override fun onBind(intent: Intent?): IBinder? {
        return if (intent?.action == "android.media.browse.MediaBrowserService") {
            super.onBind(intent)
        } else {
            binder
        }
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot? {
        return BrowserRoot("root", null)
    }

    override fun onLoadChildren(parentId: String, result: androidx.media.MediaBrowserServiceCompat.Result<MutableList<MediaBrowserCompat.MediaItem>>) {
        result.detach()
        serviceScope.launch {
            val mediaItems = mutableListOf<MediaBrowserCompat.MediaItem>()
            val provider = MusicProvider(applicationContext)
            val db = MusicDatabase.getDatabase(applicationContext)

            try {
                when (parentId) {
                    "root" -> {
                        val songsItem = MediaDescriptionCompat.Builder()
                            .setMediaId("all_songs")
                            .setTitle(getString(R.string.tab_songs))
                            .build()
                        mediaItems.add(MediaBrowserCompat.MediaItem(songsItem, MediaBrowserCompat.MediaItem.FLAG_BROWSABLE))

                        val favoritesItem = MediaDescriptionCompat.Builder()
                            .setMediaId("favorites")
                            .setTitle(getString(R.string.tab_favorites))
                            .build()
                        mediaItems.add(MediaBrowserCompat.MediaItem(favoritesItem, MediaBrowserCompat.MediaItem.FLAG_BROWSABLE))

                        val playlistsItem = MediaDescriptionCompat.Builder()
                            .setMediaId("playlists")
                            .setTitle(getString(R.string.playlists))
                            .build()
                        mediaItems.add(MediaBrowserCompat.MediaItem(playlistsItem, MediaBrowserCompat.MediaItem.FLAG_BROWSABLE))
                    }
                    "all_songs" -> {
                        val hidden = settingsManager.hiddenFolders
                        val songs = provider.getCachedSongs().filter { !hidden.contains(it.folderName) }
                        for (song in songs) {
                            val desc = MediaDescriptionCompat.Builder()
                                .setMediaId("song_allsongs_${song.id}")
                                .setTitle(song.title)
                                .setSubtitle(song.artist)
                                .setIconUri(
                                    if (song.coverUrl != null) {
                                        Uri.parse(song.coverUrl)
                                    } else {
                                        ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), song.albumId)
                                    }
                                )
                                .build()
                            mediaItems.add(MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE))
                        }
                    }
                    "favorites" -> {
                        val hidden = settingsManager.hiddenFolders
                        val songs = provider.getCachedSongs().filter { it.isFavorite && !hidden.contains(it.folderName) }
                        for (song in songs) {
                            val desc = MediaDescriptionCompat.Builder()
                                .setMediaId("song_favs_${song.id}")
                                .setTitle(song.title)
                                .setSubtitle(song.artist)
                                .setIconUri(
                                    if (song.coverUrl != null) {
                                        Uri.parse(song.coverUrl)
                                    } else {
                                        ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), song.albumId)
                                    }
                                )
                                .build()
                            mediaItems.add(MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE))
                        }
                    }
                    "playlists" -> {
                        val playlists = db.playlistDao().getAllPlaylists()
                        for (playlist in playlists) {
                            val desc = MediaDescriptionCompat.Builder()
                                .setMediaId("playlist_${playlist.id}")
                                .setTitle(playlist.name)
                                .build()
                            mediaItems.add(MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_BROWSABLE))
                        }
                    }
                    else -> {
                        if (parentId.startsWith("playlist_")) {
                            val playlistId = parentId.removePrefix("playlist_").toLongOrNull()
                            if (playlistId != null) {
                                val songIds = db.playlistDao().getSongIdsForPlaylist(playlistId)
                                val allCached = provider.getCachedSongs()
                                val playlistSongs = songIds.mapNotNull { id -> allCached.find { it.id == id } }
                                for (song in playlistSongs) {
                                    val desc = MediaDescriptionCompat.Builder()
                                        .setMediaId("song_playlist_${playlistId}_${song.id}")
                                        .setTitle(song.title)
                                        .setSubtitle(song.artist)
                                        .setIconUri(
                                            if (song.coverUrl != null) {
                                                Uri.parse(song.coverUrl)
                                            } else {
                                                ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), song.albumId)
                                            }
                                        )
                                        .build()
                                    mediaItems.add(MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE))
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
            result.sendResult(mediaItems)
        }
    }

    /**
     * Loads [song] into a fresh primary slot. [startPlaying] controls whether ExoPlayer is told
     * to actually start audio ([Player.playWhenReady]) once it becomes ready, or just to load the
     * track and sit paused on it — used when navigating next/previous while playback was already
     * paused, so switching tracks doesn't unexpectedly resume playback (see
     * [PlaybackManager.play]'s startPlayback parameter). [pendingRestoreAndPlay] is the existing
     * mechanism [onPrimaryReady] reads once STATE_READY fires, since ExoPlayer has no synchronous
     * "prepared" callback to branch on here directly.
     */
    fun playSong(song: Song, startPlaying: Boolean = true) {
        isShuttingDown = false
        isCrossfading = false
        cancelSleepFade()
        sleepVolumeNeedsRestore = false
        PlaybackManager.getInstance(applicationContext).isTransitioning = false
        monitorJob?.cancel()
        if (startPlaying) requestAudioFocus()
        updateWidget()

        primarySlot?.player?.removeListener(primaryPlayerListener)
        primarySlot?.release()
        secondarySlot?.player?.removeListener(secondaryPlayerListener)
        secondarySlot?.release()
        secondarySlot = null
        releaseSecondaryFx()
        primaryReadyFired = false
        secondaryReadyFired = false

        val slot = try {
            WardioPlayerSlot(applicationContext)
        } catch (e: Exception) {
            // Same rationale as restorePlayback: a missing/unreadable file must
            // not crash the app — skip to the next track instead.
            Log.e("MusicService", "Failed to create player for ${song.path}", e)
            PlaybackManager.getInstance(applicationContext).playNextFromService(true, songFailed = true)
            return
        }
        primarySlot = slot
        // Attach the Visualizer (if a switch needs it) before the new song starts sounding, so its
        // effect chain is not rebuilt under audio that is already playing. A no-op while the
        // session id is not ready yet; onPrimaryReady covers that case.
        PlaybackManager.getInstance(applicationContext).startVisualizer()

        pendingRestoreAndPlay = startPlaying
        try {
            slot.player.addListener(primaryPlayerListener)
            slot.setMedia(song.uri)
            slot.player.playWhenReady = startPlaying
        } catch (e: Exception) {
            Log.e("MusicService", "Failed to play ${song.path}", e)
            try { slot.release() } catch (_: Exception) {}
            primarySlot = null
            PlaybackManager.getInstance(applicationContext).playNextFromService(true, songFailed = true)
            return
        }

        // Start monitor regardless of metadata
        startCrossfadeMonitor()
    }

    /** Called once ExoPlayer reports STATE_READY for the current primary song — the ExoPlayer
     * equivalent of MediaPlayer's onPrepared. Applies effects/balance/speed and fires the
     * notification/metadata updates that used to happen inside setOnPreparedListener. */
    private fun onPrimaryReady(song: Song) {
        val slot = primarySlot ?: return

        // Consume any pending restore request: seek to the saved position, and if the
        // saved state was paused, pause right away (playWhenReady was already set to
        // `andPlay` in restorePlayback(), so this just covers the seek + notification text).
        val restorePos = pendingRestorePositionMs
        val restoreAndPlay = pendingRestoreAndPlay
        pendingRestorePositionMs = null

        val sessionId = slot.audioSessionId()
        applyDspSettings(slot)
        slot.setVolume(1f)
        val pm = PlaybackManager.getInstance(applicationContext)
        val speed = pm.playbackSpeed
        val pitch = pm.playbackPitch
        if (speed != 1.0f || pitch != 1.0f) {
            slot.setSpeedAndPitch(speed, pitch)
        }
        // Seek AFTER playbackParameters and DSP are configured so DefaultAudioSink isn't forced to
        // flush and reconfigure right after a seek begins.
        if (restorePos != null && restorePos > 0L) {
            slot.noteSeek()
            lastSeekAtMs = SystemClock.elapsedRealtime()
            val dur = slot.player.duration
            val safePos = if (dur != androidx.media3.common.C.TIME_UNSET && dur > 0L) {
                restorePos.coerceIn(0L, (dur - 150L).coerceAtLeast(0L))
            } else {
                restorePos.coerceAtLeast(0L)
            }
            slot.player.seekTo(safePos)
        }
        updatePlaybackState()

        // The visualizer needs a real (non-zero) ExoPlayer audio session id to attach to.
        // PlaybackManager.play() used to call startVisualizer() immediately after
        // playSong(), but ExoPlayer's session id isn't assigned yet at that point (unlike
        // MediaPlayer, which had one synchronously) — that early call silently no-ops and
        // the visualizer bars freeze on their last values until something else happens to
        // reattach it. Calling it here, once STATE_READY confirms the session id is valid,
        // is the actual right time to (re)attach it for every track change, not just the
        // crossfade-completion path that already did this correctly.
        if (sessionId != 0) {
            pm.startVisualizer()
        }

        // setupAudioFx does Binder IPC calls into the audio HAL (creating/releasing
        // Equalizer/LoudnessEnhancer) which can take a perceptible amount of time on
        // some devices. Running it in its own launch keeps it off whatever thread called
        // onPrimaryReady (the ExoPlayer listener thread, normally main) so it can never
        // stall the UI — audio playback itself already started above via playWhenReady,
        // this only attaches the platform effects on top of it.
        serviceScope.launch {
            setupAudioFx(sessionId, false)
        }

        // Load metadata/notifications AFTER starting for instant audio response.
        // restoreAndPlay doubles as "should this newly-loaded song actually be playing" for
        // both the position-restore path (restorePos != null) and the plain paused-navigation
        // path from playSong(startPlaying = false) (restorePos == null but restoreAndPlay is
        // still meaningful there) — so it's read unconditionally rather than only when
        // restorePos is set.
        val isPlayingForNotification = restoreAndPlay
        serviceScope.launch {
            val art = fetchAlbumArt(song)
            updateMetadata(song, art)
            showNotification(song, isPlayingForNotification, art)
            updateWidget()
            PlaybackManager.getInstance(applicationContext).clearLyrics()
            extractLyrics(song)
        }
    }


    fun crossfadeToSong(song: Song) {
        if (!isCrossfading) {
            val slot = primarySlot
            val fadeMs = if (settingsManager.isCrossfadeCustomDuration)
                settingsManager.crossfadeDurationSeconds * 1000L else 12000L
            val remaining = if (slot != null) (slot.player.duration - slot.player.currentPosition) else fadeMs
            performCrossfade(song, if (remaining in 1..fadeMs) remaining else fadeMs)
        }
    }

    // ---------------------------------------------------------------------------------
    // Stall watchdog. A stuck ExoPlayer (BUFFERING/READY with a frozen position) never throws,
    // so nothing else notices it: the UI keeps showing "playing" while audio is silent.
    // After ~2.5s of a frozen position the player is rebuilt at the same position.
    // ---------------------------------------------------------------------------------
    private val PARAMS_DEBOUNCE_MS = 250L
    private val WATCHDOG_POLL_MS = 400L
    private val STALL_FROZEN_MS = 2500L          // frozen position alone
    private val STALL_FROZEN_STORM_MS = 600L     // frozen position + sustained audio-underrun storm
    private val STORM_FRESH_MS = 1500L           // how recent the storm must be to count
    private val REBUILD_COOLDOWN_MS = 3000L      // no fast-path rebuild right after a rebuild
    @Volatile private var lastRebuildAtMs = 0L
    @Volatile private var lastSeekAtMs = 0L
    private var wdLastPos = -1L
    private var wdLastChangeAt = 0L
    private var wdStage = 0

    private fun startStallWatchdog() {
        serviceScope.launch {
            while (isActive) {
                delay(WATCHDOG_POLL_MS)
                try { checkForStall() } catch (e: Exception) { Log.w("MusicService", "watchdog", e) }
            }
        }
    }

    private fun resetWatchdog() { wdLastPos = -1L; wdStage = 0 }

    private fun checkForStall() {
        val slot = primarySlot
        val pm = PlaybackManager.getInstance(applicationContext)
        if (slot == null || isShuttingDown || isCrossfading || sleepFading || !pm.isPlaying) { resetWatchdog(); return }
        val p = slot.player
        val st = p.playbackState
        if (!p.playWhenReady || st == Player.STATE_ENDED || p.mediaItemCount == 0) { resetWatchdog(); return }

        val now = SystemClock.elapsedRealtime()
        val pos = p.currentPosition
        if (pos != wdLastPos) { wdLastPos = pos; wdLastChangeAt = now; if (p.isPlaying) wdStage = 0; return }

        val dur = p.duration
        if (dur != androidx.media3.common.C.TIME_UNSET && dur - pos < 1500) return   // about to end naturally
        if (now - lastSeekAtMs < 2000) { wdLastChangeAt = now; return }               // a seek is still settling

        val stalledMs = now - wdLastChangeAt
        // A frozen position together with a sustained underrun storm is the signature of the
        // wedged AudioTrack that follows a pitch/speed change, so it gets the short threshold.
        // The cooldown stops a freshly rebuilt player from being rebuilt again off stale signals.
        val storm = now - slot.lastStormAtMs < STORM_FRESH_MS && now - lastRebuildAtMs > REBUILD_COOLDOWN_MS
        val limitMs = if (storm) STALL_FROZEN_STORM_MS else STALL_FROZEN_MS
        if (stalledMs >= limitMs) {
            // A same-position seekTo was tried first and failed in every logged case (the player
            // stayed in BUFFERING), while rebuilding the player recovered immediately — so go
            // straight to the rebuild.
            val song = pm.currentSong ?: return
            PlaybackLog.log("STALL detected state=$st pos=$pos stalled=${stalledMs}ms storm=$storm params=${p.playbackParameters.speed}/${p.playbackParameters.pitch} -> rebuilding player")
            lastRebuildAtMs = now
            resetWatchdog()
            restorePlayback(song, pos, true)
            wdLastChangeAt = now
        }
    }

    private var monitorJob: Job? = null
    private fun startCrossfadeMonitor() {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            while (isActive) {
                val playbackManager = PlaybackManager.getInstance(applicationContext)
                val slot = primarySlot
                // Listening for the silent end of a song costs a little work per audio buffer,
                // so it only runs while Automix is on.
                slot?.setTailSilenceDetection(playbackManager.isAutomix)
                if (slot != null && slot.player.isPlaying && (playbackManager.isCrossfade || playbackManager.isAutomix) && !isCrossfading
                    && !sleepFading && !playbackManager.sleepBlocksCrossfade()) {
                    val duration = slot.player.duration
                    val position = slot.player.currentPosition
                    if (duration != androidx.media3.common.C.TIME_UNSET && duration > 0) {
                        val remaining = duration - position
                        // Crossfade: one fixed-length overlap. Automix: adaptive (see automixFadeMs).
                        // The two options switch each other off, so only one of them is ever on.
                        val fadeMs: Long? = if (playbackManager.isAutomix) {
                            automixFadeMs(slot, duration, position, remaining)
                        } else {
                            val maxTriggerMs = if (settingsManager.isCrossfadeCustomDuration)
                                settingsManager.crossfadeDurationSeconds * 1000L else 12000L

                            // Only fire if we have enough time left and are nearing the end
                            if (duration > maxTriggerMs && remaining in 1..maxTriggerMs && position > (duration / 2)) {
                                // We pass the remaining real time as the transition duration
                                remaining
                            } else null
                        }

                        if (fadeMs != null) {
                            val nextSong = playbackManager.getNextSong()
                            if (nextSong != null) {
                                Log.d("MusicService", "Transition triggered (automix=${playbackManager.isAutomix}) with duration: $fadeMs ms, remaining: $remaining ms")
                                performCrossfade(nextSong, fadeMs)
                            }
                        }
                    }
                }
                delay(200)
            }
        }
    }

    // Automix tuning. Unlike Crossfade (one fixed overlap that starts at a fixed time before the
    // end), Automix looks at how the song really ends.
    private val AUTOMIX_MIN_TRACK_MS = 20_000L     // shorter tracks just play to their end
    private val AUTOMIX_WINDOW_MS = 10_000L        // only look for a silent tail this close to the end
    private val AUTOMIX_SILENCE_MS = 500L          // how long the song must stay silent to count as its end
    private val AUTOMIX_SILENCE_FADE_MS = 2_000L   // overlap used when a silent tail was found
    private val AUTOMIX_FALLBACK_MS = 3_000L       // no silent tail: start a short overlap this long before the end

    /**
     * Automix decision: returns the overlap length (ms) when the hand-over to the next song
     * should start now, or null to keep playing.
     * 1) The song went silent near its end -> start the next song right away (skips the dead air).
     * 2) It never went silent -> a short overlap right before the real end, so the hand-over is
     *    still seamless, instead of Crossfade's 12-second fade.
     */
    private fun automixFadeMs(slot: WardioPlayerSlot, duration: Long, position: Long, remaining: Long): Long? {
        if (duration <= AUTOMIX_MIN_TRACK_MS || position <= duration / 2 || remaining <= 0) return null
        if (remaining <= AUTOMIX_WINDOW_MS && slot.tailSilenceMs() >= AUTOMIX_SILENCE_MS) {
            return AUTOMIX_SILENCE_FADE_MS.coerceAtMost(remaining).coerceAtLeast(1000L)
        }
        if (remaining <= AUTOMIX_FALLBACK_MS) return remaining.coerceAtLeast(1000L)
        return null
    }

    // Resolved once the secondary slot reports STATE_READY, so performCrossfade's coroutine
    // can suspend until ExoPlayer has actually finished preparing (ExoPlayer's prepare() is
    // asynchronous/event-driven, unlike MediaPlayer.prepare() which blocked synchronously).
    private var secondaryReadySignal: CompletableDeferred<Boolean>? = null

    private fun onSecondaryReady() {
        secondaryReadySignal?.complete(true)
    }

    private fun performCrossfade(nextSong: Song, fadeDurationMs: Long) {
        cancelSleepFade()
        sleepVolumeNeedsRestore = false
        isCrossfading = true
        val playbackManager = PlaybackManager.getInstance(applicationContext)
        playbackManager.isTransitioning = true

        secondarySlot?.player?.removeListener(secondaryPlayerListener)
        secondarySlot?.release()
        releaseSecondaryFx()
        secondaryReadyFired = false

        val newSlot = try {
            WardioPlayerSlot(applicationContext)
        } catch (e: Exception) {
            Log.e("MusicService", "Failed to create secondary player", e)
            isCrossfading = false
            playbackManager.isTransitioning = false
            playSong(nextSong)
            return
        }
        secondarySlot = newSlot

        playbackManager.clearLyrics()
        serviceScope.launch {
            extractLyrics(nextSong)
        }

        val readySignal = CompletableDeferred<Boolean>()
        secondaryReadySignal = readySignal

        serviceScope.launch {
            try {
                newSlot.player.addListener(secondaryPlayerListener)
                newSlot.setVolume(0f)
                applyDspSettings(newSlot)
                // Incoming reverb starts faded out and grows in with the volume (see the ramp below).
                newSlot.setReverbFadeScale(0f)
                newSlot.setMedia(nextSong.uri)

                // Wait for STATE_READY (with a generous timeout so a broken/unreadable file
                // can't hang the crossfade forever) instead of MediaPlayer's blocking prepare().
                val prepared = withTimeoutOrNull(15_000L) { readySignal.await() } ?: false

                if (!prepared || !isCrossfading) {
                    isCrossfading = false
                    playbackManager.isTransitioning = false
                    playSong(nextSong)
                    return@launch
                }

                val pm = PlaybackManager.getInstance(applicationContext)
                val speed = pm.playbackSpeed
                val pitch = pm.playbackPitch
                if (speed != 1.0f || pitch != 1.0f) {
                    newSlot.setSpeedAndPitch(speed, pitch)
                }

                // The platform effects (equalizer, loudness) belong to
                // an audio *session*, and every slot has its own session. They used to be attached
                // only to the outgoing song's session, so during the whole transition the incoming
                // song played "dry" — at a different loudness than the song it replaced — and the
                // effects only reached it after the hand-over (hence the volume jump up and back
                // down). Attach them to the incoming session BEFORE it starts making sound, and
                // promote them at the hand-over below instead of rebuilding them.
                val incomingSessionId = newSlot.audioSessionId()
                var incomingFxAttached = false
                if (incomingSessionId != 0) {
                    setupAudioFx(incomingSessionId, true)
                    incomingFxAttached = true
                }
                if (!isCrossfading || secondarySlot !== newSlot) {
                    // Cancelled (e.g. the user picked another song) while the effects were being built.
                    if (secondarySlot == null) releaseSecondaryFx()
                    return@launch
                }

                newSlot.player.playWhenReady = true

                // Recalculate exact remaining time on current player after preparation completed
                val currentSlot = primarySlot
                val actualFadeMs = if (currentSlot != null && currentSlot.player.isPlaying) {
                    (currentSlot.player.duration - currentSlot.player.currentPosition).coerceIn(minOf(1000L, fadeDurationMs), fadeDurationMs)
                } else {
                    fadeDurationMs
                }

                val targetInterval = 30L
                val steps = (actualFadeMs / targetInterval).toInt().coerceIn(15, 150)
                val interval = actualFadeMs / steps

                // The reverb tail fades in/out together with the volume envelope below, instead of
                // sitting at full strength the instant each slot is configured (otherwise the
                // incoming song's reverb reads as suddenly "switching on", and the outgoing song's
                // as a sudden cut). This is done through a separate fade multiplier on the reverb
                // (setReverbFadeScale) — NOT by overwriting the wet-level settings. The old code
                // wrote 0 into the real-IR wet level of both slots whenever IR reverb was off, so
                // after any crossfade the new slot kept wet = 0 and a real-IR space selected later
                // stayed silent until the user nudged the level slider.

                for (i in 1..steps) {
                    if (!isCrossfading) break

                    while (!PlaybackManager.getInstance(applicationContext).isPlaying && isCrossfading) {
                        delay(100)
                    }
                    if (!isCrossfading) break

                    val progress = i.toFloat() / steps

                    // True equal-power curves: fading out cos, fading in sin. The squares of the two
                    // gains always add up to 1, so the combined loudness stays constant through the
                    // whole transition. (The previous (1-p)^2 / p^2 curves were only 25% each at the
                    // midpoint, which made the middle of every transition about 6-9 dB quieter.)
                    val angle = progress.toDouble() * Math.PI / 2.0
                    val volCurrent = Math.cos(angle).toFloat().coerceIn(0f, 1f)
                    val volNext = Math.sin(angle).toFloat().coerceIn(0f, 1f)

                    // Balance is applied per-slot via BalanceAudioProcessor already (see
                    // applyDspSettings), so only the overall fade envelope needs setting here.
                    primarySlot?.setVolume(volCurrent)
                    secondarySlot?.setVolume(volNext)

                    // Linear (not equal-power) ramp: each slot's reverb only has to track its own
                    // single target smoothly, it isn't blended against another audible signal.
                    primarySlot?.setReverbFadeScale(1f - progress)
                    secondarySlot?.setReverbFadeScale(progress)
                    delay(interval)
                }

                if (!isCrossfading) {
                    // Cancelled part-way: never leave whatever slot is now playing with a
                    // half-faded reverb.
                    primarySlot?.setReverbFadeScale(1f)
                    return@launch
                }

                val oldSlot = primarySlot
                primarySlot = newSlot
                secondarySlot = null

                val oldEq = equalizer
                if (incomingFxAttached) {
                    // The incoming song has been running through its own effects for the whole
                    // transition: promote them to primary (no gap, no rebuild, no level change) and
                    // release only the outgoing song's. Fields are swapped before anything is
                    // released, so nothing (UI included) can touch an effect that is being released.
                    equalizer = secondaryEqualizer
                    secondaryEqualizer = null
                    try { loudnessEffect?.handover() } catch (e: Exception) { e.printStackTrace() }
                    safeRelease(oldEq)
                } else {
                    // No valid session id for the incoming song: attach after the hand-over, as before.
                    equalizer = null
                    safeRelease(oldEq)
                    try { loudnessEffect?.release(false) } catch (e: Exception) { e.printStackTrace() }

                    val newSessionId = newSlot.audioSessionId()
                    if (newSessionId != 0) {
                        serviceScope.launch {
                            setupAudioFx(newSessionId, false)
                        }
                    }
                }

                newSlot.setVolume(1f)
                // Everything in applyDspSettings was already applied to this slot before it started
                // (and every later setting change is pushed to both slots), so it is not applied
                // again here: re-applying mid-song only risked resetting live effect state. Just
                // make sure the reverb is back at full strength.
                newSlot.setReverbFadeScale(1f)

                // Reconfigure the listener for the promoted player: it's already registered
                // as primaryPlayerListener's target via primarySlot, but primaryReadyFired
                // must be marked so a later STATE_READY (e.g. after a seek) doesn't re-fire
                // onPrimaryReady and redundantly reset effects.
                newSlot.player.removeListener(secondaryPlayerListener)
                newSlot.player.addListener(primaryPlayerListener)
                primaryReadyFired = true

                // ExoPlayer instances must only be accessed from the thread that created
                // them (the main thread here, via serviceScope's Dispatchers.Main) — unlike
                // MediaPlayer, calling release() from a background dispatcher throws
                // IllegalStateException ("Player is accessed on the wrong thread"), so this
                // stays on the same dispatcher as the rest of this coroutine.
                oldSlot?.player?.removeListener(primaryPlayerListener)
                oldSlot?.release()

                isCrossfading = false
                playbackManager.isTransitioning = false
                PlaybackManager.getInstance(applicationContext).updateCurrentSongState(nextSong)
                // Sleep timer: the song that just faded out has finished. Normally this only
                // counts it (the "stop" cases are kept from crossfading in the monitor above);
                // it stops here only if the time ran out in the middle of the crossfade itself.
                PlaybackManager.getInstance(applicationContext).onSleepTrackFinished(fromCrossfade = true)

                val art = fetchAlbumArt(nextSong)
                updateMetadata(nextSong, art)
                updatePlaybackState()
                showNotification(nextSong, true, art)
            } catch (e: Exception) {
                Log.e("MusicService", "Crossfade failed: ${nextSong.title}", e)
                secondarySlot?.player?.removeListener(secondaryPlayerListener)
                secondarySlot?.release()
                secondarySlot = null
                releaseSecondaryFx()
                playSong(nextSong)
            } finally {
                secondaryReadySignal = null
                isCrossfading = false
                playbackManager.isTransitioning = false
                startCrossfadeMonitor()
            }
        }
    }

    private suspend fun fetchAlbumArt(song: Song): android.graphics.Bitmap? {
        val loader = this.imageLoader
        // Bounded size: this runs on every pause / resume / skip / favorite / shuffle and the result is
        // kept by the notification and the media session. Without a size the ORIGINAL cover was
        // decoded and then copied once more (a 3000x3000 cover = 2 x 36 MB per call).
        val request = ImageRequest.Builder(this)
            .data(song.coverUrl ?: song.uri)
            .size(NOTIFICATION_ART_MAX_PX)
            .allowHardware(false)
            .build()

        val result = loader.execute(request)
        return (result as? SuccessResult)?.drawable?.let {
            val bitmap = android.graphics.Bitmap.createBitmap(
                it.intrinsicWidth.coerceAtLeast(1),
                it.intrinsicHeight.coerceAtLeast(1),
                android.graphics.Bitmap.Config.ARGB_8888
            )
            val canvas = android.graphics.Canvas(bitmap)
            it.setBounds(0, 0, canvas.width, canvas.height)
            it.draw(canvas)
            bitmap
        }
    }

    fun pause() {
        // No timer here: AppExit closes the whole app after 3 idle minutes (nothing playing,
        // nobody touching the app), which also takes this service down.
        cancelSleepFade()

        primarySlot?.player?.pause()
        secondarySlot?.player?.pause()
        PlaybackManager.getInstance(applicationContext).updatePlayingState(false)
        updatePlaybackState()
        stopWidgetUpdateTimer()
        updateWidget()
        serviceScope.launch {
            val song = currentSong() ?: return@launch
            val art = fetchAlbumArt(song)
            showNotification(song, false, art)
        }
    }

    fun resume() {
        isShuttingDown = false
        requestAudioFocus()
        if (sleepVolumeNeedsRestore) {
            // A sleep-timer fade-out left the volume at zero.
            primarySlot?.setVolume(1f)
            secondarySlot?.setVolume(1f)
            sleepVolumeNeedsRestore = false
        }
        primarySlot?.player?.play()
        secondarySlot?.player?.play()
        PlaybackManager.getInstance(applicationContext).updatePlayingState(true)
        updatePlaybackState()
        startWidgetUpdateTimer()
        updateWidget()
        serviceScope.launch {
            val song = currentSong() ?: return@launch
            val art = fetchAlbumArt(song)
            showNotification(song, true, art)
        }
    }

    /**
     * Sleep timer: lowers the volume smoothly to silence over [durationMs], then pauses through
     * PlaybackManager so the UI, stats, saved state and notification all update together.
     * The volume goes back to normal the next time playback resumes (see [resume]).
     */
    fun fadeOutAndPause(durationMs: Long) {
        val pm = PlaybackManager.getInstance(applicationContext)
        if (primarySlot == null) {
            pm.pause()
            return
        }
        cancelSleepFade()
        sleepFading = true
        sleepVolumeNeedsRestore = true
        sleepFadeJob = serviceScope.launch {
            // A crossfade is already driving both volumes — let it finish before fading.
            while (isCrossfading) delay(100)
            val steps = (durationMs / 50L).toInt().coerceAtLeast(1)
            val stepDelay = durationMs / steps
            for (i in 1..steps) {
                val t = i.toFloat() / steps
                // Quadratic fade to silence: it drops quickly at first, then trails off gently.
                primarySlot?.setVolume((1f - t) * (1f - t))
                delay(stepDelay)
            }
            // pause() also calls cancelSleepFade(), which cancels this very job — nothing is left
            // to run after it, so that is harmless.
            pm.pause()
        }
    }

    private fun cancelSleepFade() {
        sleepFadeJob?.cancel()
        sleepFadeJob = null
        sleepFading = false
    }

    fun isSleepFading(): Boolean = sleepFading

    fun isPlaying(): Boolean = primarySlot?.player?.isPlaying == true || secondarySlot?.player?.isPlaying == true
    fun currentPosition(): Int = primarySlot?.player?.currentPosition?.toInt() ?: 0
    fun duration(): Int {
        val d = primarySlot?.player?.duration ?: return 0
        return if (d == androidx.media3.common.C.TIME_UNSET) 0 else d.toInt()
    }
    fun getAudioSessionId(): Int = primarySlot?.audioSessionId() ?: 0

    private var paramsJob: Job? = null

    /**
     * Pitch/speed changes are coalesced: each change makes the audio sink drain and reconfigure
     * the processor chain on a live stream, and several in a row (repeated slider drags, the 432Hz
     * chip, reset) were what left the player frozen. Only the last value within the window is applied.
     */
    fun setPlaybackParams(speed: Float, pitch: Float) {
        paramsJob?.cancel()
        paramsJob = serviceScope.launch {
            delay(PARAMS_DEBOUNCE_MS)
            try {
                PlaybackLog.log("setPlaybackParams speed=$speed pitch=$pitch state=${primarySlot?.player?.playbackState} pos=${primarySlot?.player?.currentPosition}")
                primarySlot?.setSpeedAndPitch(speed, pitch)
                secondarySlot?.setSpeedAndPitch(speed, pitch)
            } catch (e: Exception) {
                Log.w("MusicService", "setPlaybackParams failed", e)
            }
        }
    }

    private var seekJob: Job? = null
    private val SEEK_COALESCE_MS = 65L

    fun seekTo(pos: Int) {
        val slot = primarySlot ?: return
        val now = SystemClock.elapsedRealtime()
        val isRapidRepeat = (now - lastSeekAtMs) < 300L
        lastSeekAtMs = now
        slot.noteSeek()

        val dur = slot.player.duration
        val safeTarget = if (dur != androidx.media3.common.C.TIME_UNSET && dur > 0L) {
            pos.toLong().coerceIn(0L, dur)
        } else {
            pos.toLong().coerceAtLeast(0L)
        }

        seekJob?.cancel()
        if (!isRapidRepeat) {
            try {
                if (slot.player.playbackState != Player.STATE_IDLE) {
                    slot.player.seekTo(safeTarget)
                }
            } catch (e: Exception) {
                Log.w("MusicService", "seekTo failed", e)
            }
            updatePlaybackState()
        } else {
            // Rapid repeated seeks (e.g. scrubbing or tapping lyrics repeatedly) are coalesced
            // briefly so DefaultAudioSink isn't flushed back-to-back mid-drain, which can stall
            // the audio renderer while the UI still shows playing.
            seekJob = serviceScope.launch {
                delay(SEEK_COALESCE_MS)
                val currentSlot = primarySlot
                if (currentSlot !== slot) return@launch
                try {
                    if (currentSlot.player.playbackState != Player.STATE_IDLE) {
                        currentSlot.noteSeek()
                        lastSeekAtMs = SystemClock.elapsedRealtime()
                        currentSlot.player.seekTo(safeTarget)
                    }
                } catch (e: Exception) {
                    Log.w("MusicService", "deferred seekTo failed", e)
                }
                updatePlaybackState()
            }
        }
    }

    /** Seeks to position 0 without resuming playback. Called when queue ends naturally. */
    fun resetPlayerProgress() {
        try {
            primarySlot?.noteSeek()
            primarySlot?.player?.pause()
            primarySlot?.player?.seekTo(0)
        } catch (e: Exception) { /* ignore invalid state */ }
        updatePlaybackState()
        serviceScope.launch {
            val song = currentSong() ?: return@launch
            val art = fetchAlbumArt(song)
            showNotification(song, false, art)
        }
    }

    fun restorePlayback(song: Song, positionMs: Long, andPlay: Boolean) {
        isShuttingDown = false
        isCrossfading = false
        seekJob?.cancel()
        cancelSleepFade()
        sleepVolumeNeedsRestore = false
        PlaybackManager.getInstance(applicationContext).isTransitioning = false
        monitorJob?.cancel()
        requestAudioFocus()

        primarySlot?.player?.removeListener(primaryPlayerListener)
        primarySlot?.release()
        secondarySlot?.player?.removeListener(secondaryPlayerListener)
        secondarySlot?.release()
        secondarySlot = null
        releaseSecondaryFx()
        primaryReadyFired = false
        secondaryReadyFired = false

        val slot = try {
            WardioPlayerSlot(applicationContext)
        } catch (e: Exception) {
            Log.e("MusicService", "Failed to restore playback for ${song.path}", e)
            PlaybackManager.getInstance(applicationContext).playNextFromService(true, startPlayback = andPlay, songFailed = true)
            return
        }
        primarySlot = slot
        // Attach the Visualizer (if a switch needs it) before the new song starts sounding, so its
        // effect chain is not rebuilt under audio that is already playing. A no-op while the
        // session id is not ready yet; onPrimaryReady covers that case.
        PlaybackManager.getInstance(applicationContext).startVisualizer()
        pendingRestorePositionMs = positionMs
        pendingRestoreAndPlay = andPlay

        try {
            slot.player.addListener(primaryPlayerListener)
            slot.setMedia(song.uri)
            slot.player.playWhenReady = andPlay
        } catch (e: Exception) {
            // The song file may have been deleted, moved, or become otherwise
            // unreadable (permission revoked, SD card unmounted, etc.) since it
            // was last played. Without this catch, setMedia throwing here
            // crashes the whole app on startup/resume instead of just skipping
            // the one broken track.
            Log.e("MusicService", "Failed to restore playback for ${song.path}", e)
            try { slot.release() } catch (_: Exception) {}
            primarySlot = null
            PlaybackManager.getInstance(applicationContext).playNextFromService(true, startPlayback = andPlay, songFailed = true)
            return
        }

        // Restart crossfade/automix monitor (it was cancelled above and previously never restarted
        // after a stall rebuild or session restore).
        startCrossfadeMonitor()
    }


    private fun extractLyrics(song: Song) {
        Log.d("MusicService", "Extracting lyrics for: ${song.title}")
        serviceScope.launch(Dispatchers.IO) {
            val playbackManager = PlaybackManager.getInstance(applicationContext)

            withContext(Dispatchers.Main) {
                playbackManager.updateLyrics(null)
            }

            // 1. Try to find a .lrc file in the same directory
            val songFile = File(song.path)
            val lrcFile = File(songFile.parent, songFile.nameWithoutExtension + ".lrc")

            if (lrcFile.exists()) {
                try {
                    Log.d("MusicService", "Found .lrc file: ${lrcFile.absolutePath}")
                    val lrcContent = lrcFile.readText()
                    withContext(Dispatchers.Main) {
                        playbackManager.updateLyrics(lrcContent)
                    }
                    return@launch
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            // 1b. Try to find a .srt file in the same directory (subtitle-style timed lyrics)
            val srtFile = File(songFile.parent, songFile.nameWithoutExtension + ".srt")
            if (srtFile.exists()) {
                try {
                    Log.d("MusicService", "Found .srt file: ${srtFile.absolutePath}")
                    val srtContent = srtFile.readText()
                    withContext(Dispatchers.Main) {
                        playbackManager.updateLyrics(srtContent)
                    }
                    return@launch
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            // 2. Try to extract embedded lyrics via Jaudiotagger (Best for FLAC/Vorbis)
            try {
                val f = File(song.path)
                val audioFile = org.jaudiotagger.audio.AudioFileIO.read(f)
                val tag = audioFile.tag
                if (tag != null) {
                    val embedded = tag.getFirst(org.jaudiotagger.tag.FieldKey.LYRICS)

                    if (!embedded.isNullOrBlank()) {
                        Log.i("MusicService", "Jaudiotagger extraction success. Length: ${embedded.length}")
                        withContext(Dispatchers.Main) {
                            playbackManager.updateLyrics(embedded)
                        }
                        return@launch
                    }
                }
            } catch (e: Exception) {
                Log.e("MusicService", "Jaudiotagger failed: ${e.message}")
            }

            // 3. Fallback to MediaMetadataRetriever (Native)
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(applicationContext, song.uri)
                var embeddedLyrics = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    retriever.extractMetadata(13 /* MediaMetadataRetriever.METADATA_KEY_LYRIC */)
                } else null

                // FLAC/Vorbis Fallback: If still null, try reading the file header for "LYRICS=" or "UNSYNCEDLYRICS="
                Log.i("MusicService", "Extracted lyrics length from retriever: ${embeddedLyrics?.length ?: 0}")

                if (embeddedLyrics.isNullOrBlank()) {
                    Log.i("MusicService", "No lyrics in retriever, trying manual scan on ${song.path}")
                    embeddedLyrics = tryExtractManual(song.path)
                }

                Log.i("MusicService", "Final extracted lyrics length: ${embeddedLyrics?.length ?: 0}")
                if (embeddedLyrics != null) {
                    Log.i("MusicService", "Final lyrics snippet: ${embeddedLyrics.take(50)}...")
                }

                withContext(Dispatchers.Main) {
                    playbackManager.updateLyrics(embeddedLyrics)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                retriever.release()
            }
        }
    }

    private fun tryExtractManual(path: String): String? {
        try {
            val file = File(path)
            if (!file.exists()) return null

            // Read first 1MB. FLAC/MP3 metadata blocks are usually within this range.
            val bufferSize = 1024 * 1024
            val buffer = ByteArray(bufferSize.coerceAtMost(file.length().toInt()))
            file.inputStream().use { it.read(buffer) }

            val tags = listOf("UNSYNCEDLYRICS=", "LYRICS=", "USLT=", "unsyncedlyrics=", "lyrics=")
            for (tag in tags) {
                val tagBytes = tag.toByteArray(Charsets.UTF_8)
                val index = findBytes(buffer, tagBytes)
                if (index != -1) {
                    // Vorbis Comment Check: The 4 bytes before the tag name often store the length (Little Endian)
                    // Format: [Length (4 bytes)] [NAME=VALUE]
                    // Since 'index' points to 'NAME', the length field is at index-4
                    if (index >= 4) {
                        val len = (buffer[index - 4].toInt() and 0xFF) or
                                 ((buffer[index - 3].toInt() and 0xFF) shl 8) or
                                 ((buffer[index - 2].toInt() and 0xFF) shl 16) or
                                 ((buffer[index - 1].toInt() and 0xFF) shl 24)

                        // If length is plausible (e.g. 100 bytes to 128KB), use it
                        if (len in tagBytes.size..131072) {
                            val totalLength = len - tagBytes.size
                            if (index + tagBytes.size + totalLength <= buffer.size) {
                                val result = String(buffer, index + tagBytes.size, totalLength, Charsets.UTF_8).trim()
                                Log.i("MusicService", "SUCCESS: Extracted via Vorbis length: ${result.length} chars")
                                return result
                            }
                        }
                    }

                    // Fallback to previous regex if Vorbis check fails
                    val start = index + tagBytes.size
                    val length = (65536).coerceAtMost(buffer.size - start)
                    val raw = String(buffer, start, length, Charsets.UTF_8)
                    val nextTagPattern = Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]|\\r?\\n[A-Z0-9_]{3,}=")
                    val matcher = nextTagPattern.matcher(raw)
                    val end = if (matcher.find()) matcher.start() else raw.length

                    val result = raw.substring(0, end).trim()
                    if (result.length > 5) return result
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    private fun findBytes(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty()) return -1
        for (i in 0..haystack.size - needle.size) {
            var found = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    found = false
                    break
                }
            }
            if (found) return i
        }
        return -1
    }

    private fun updateMetadata(song: Song, art: android.graphics.Bitmap? = null) {
        val metadataBuilder = android.support.v4.media.MediaMetadataCompat.Builder()
            .putString(android.support.v4.media.MediaMetadataCompat.METADATA_KEY_TITLE, song.title)
            .putString(android.support.v4.media.MediaMetadataCompat.METADATA_KEY_ARTIST, song.artist)
            .putLong(android.support.v4.media.MediaMetadataCompat.METADATA_KEY_DURATION, song.duration.toLong())
            .putLong("is_favorite", if (song.isFavorite) 1L else 0L)

        art?.let {
            metadataBuilder.putBitmap(android.support.v4.media.MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it)
        }

        mediaSession?.setMetadata(metadataBuilder.build())
    }

    /**
     * True when the slot is meant to be playing, even if it is momentarily not producing sound
     * (buffering after a seek). Unlike ExoPlayer's isPlaying — which turns false while buffering —
     * this follows playWhenReady, so a seek never makes the session look paused.
     */
    private fun wantsToPlay(slot: WardioPlayerSlot?): Boolean {
        val p = slot?.player ?: return false
        return p.playWhenReady &&
            p.playbackState != Player.STATE_IDLE &&
            p.playbackState != Player.STATE_ENDED
    }

    private fun updatePlaybackState() {
        // Built from "is playback intended" (playWhenReady) rather than the instantaneous
        // isPlaying(): a seek puts ExoPlayer in BUFFERING for a moment, and reporting PAUSED
        // then made the notification's play/pause button and progress bar look stopped.
        val state = if (isPlaying() || wantsToPlay(primarySlot) || wantsToPlay(secondarySlot))
                        android.support.v4.media.session.PlaybackStateCompat.STATE_PLAYING
                    else android.support.v4.media.session.PlaybackStateCompat.STATE_PAUSED

        val pm = PlaybackManager.getInstance(this)
        val currentSong = pm.currentSong
        val extras = Bundle().apply {
            putBoolean("shuffle_mode", pm.isShuffle)
            putInt("repeat_mode", pm.repeatMode)
        }

        val stateBuilder = android.support.v4.media.session.PlaybackStateCompat.Builder()
            .setActions(
                android.support.v4.media.session.PlaybackStateCompat.ACTION_PLAY or
                android.support.v4.media.session.PlaybackStateCompat.ACTION_PAUSE or
                android.support.v4.media.session.PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                android.support.v4.media.session.PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                android.support.v4.media.session.PlaybackStateCompat.ACTION_SEEK_TO or
                android.support.v4.media.session.PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE
            )
            .setState(state, currentPosition().toLong(), 1.0f)
            .setExtras(extras)

        val shuffleAction = android.support.v4.media.session.PlaybackStateCompat.CustomAction.Builder(
            "shuffle", "Shuffle",
            if (pm.isShuffle) R.drawable.ic_shuffle_on else R.drawable.ic_shuffle
        ).build()
        stateBuilder.addCustomAction(shuffleAction)

        // The X replaces the old heart: closes the whole app (see quitApp). Android 13+ draws the
        // media notification from these session actions, not from the notification's own buttons.
        val closeSessionAction = android.support.v4.media.session.PlaybackStateCompat.CustomAction.Builder(
            "close", getString(R.string.notification_close), R.drawable.ic_close
        ).build()
        stateBuilder.addCustomAction(closeSessionAction)

        mediaSession?.setPlaybackState(stateBuilder.build())
    }

    private fun currentSong(): Song? {
        return PlaybackManager.getInstance(this).currentSong
    }

    private fun showNotification(song: Song, isPlaying: Boolean, art: android.graphics.Bitmap? = null) {
        // The service is already tearing down (closed from the notification, or the
        // task was removed while nothing was playing) — never re-post/resurrect the
        // notification from a coroutine that was already in flight when that started.
        if (isShuttingDown) return
        val channelId = "music_playback_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId, getString(R.string.notification_channel_playback), NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val intent = Intent(this, WardioMainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent, PendingIntent.FLAG_IMMUTABLE
        )

        val playPauseAction = if (isPlaying) {
            NotificationCompat.Action(
                android.R.drawable.ic_media_pause, getString(R.string.notification_pause),
                getServicePendingIntent(ACTION_PAUSE)
            )
        } else {
            NotificationCompat.Action(
                android.R.drawable.ic_media_play, getString(R.string.notification_play),
                getServicePendingIntent(ACTION_PLAY)
            )
        }

        val pm = PlaybackManager.getInstance(this)
        val isShuffleOn = pm.isShuffle

        val shuffleAction = NotificationCompat.Action(
            if (isShuffleOn) R.drawable.ic_shuffle_on else R.drawable.ic_shuffle,
            getString(R.string.option_shuffle),
            getServicePendingIntent(ACTION_SHUFFLE)
        )

        // The X (replaces the old heart): closes the whole app for good, see quitApp().
        val quitAction = NotificationCompat.Action(
            R.drawable.ic_close,
            getString(R.string.notification_close),
            getServicePendingIntent(ACTION_QUIT)
        )

        val previousAction = NotificationCompat.Action(
            android.R.drawable.ic_media_previous, getString(R.string.notification_previous),
            getServicePendingIntent(ACTION_PREVIOUS)
        )
        val nextAction = NotificationCompat.Action(
            android.R.drawable.ic_media_next, getString(R.string.notification_next),
            getServicePendingIntent(ACTION_NEXT)
        )

        // NOTE: Unlike a Compose Row (which mirrors child order under RTL via
        // LocalLayoutDirection), a NotificationCompat.MediaStyle notification is rendered
        // by SystemUI as a plain View-based layout and always lays out actions in the
        // exact order they were added, regardless of the app's or system's RTL locale.
        // So the add order below must stay fixed (previous, play/pause, next) for every
        // locale -- do NOT swap it for RTL, that reintroduces the reversed-buttons bug.
        val notificationBuilder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setLargeIcon(art)
            .setContentTitle(song.title)
            .setContentText(song.artist)
            .setOngoing(isPlaying)
            .setContentIntent(pendingIntent)
            .setDeleteIntent(getServicePendingIntent(ACTION_CLOSE))
            .setSilent(true)
            .setShowWhen(false)
            .addAction(previousAction)
            .addAction(playPauseAction)
            .addAction(nextAction)

        val notification = notificationBuilder
            .addAction(shuffleAction)
            .addAction(quitAction)
            .setStyle(androidx.media.app.NotificationCompat.MediaStyle()
                .setShowActionsInCompactView(0, 1, 2)
                .setMediaSession(mediaSession?.sessionToken))
            .build()

        try {
            startForeground(1, notification)
        } catch (e: IllegalStateException) {
            // Android 12+ refuses to enter the foreground from the background when the start was
            // not triggered by a user action (ForegroundServiceStartNotAllowedException extends
            // IllegalStateException). Playback itself is unaffected, so show the notification the
            // plain way instead of crashing the service.
            Log.w("MusicService", "startForeground refused", e)
            try {
                getSystemService(NotificationManager::class.java).notify(1, notification)
            } catch (_: Exception) { }
        }
    }

    private fun getServicePendingIntent(action: String): PendingIntent {
        val intent = Intent(this, MusicService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    override fun onDestroy() {
        becomingNoisyReceiver?.let { unregisterReceiver(it) }
        PlaybackManager.peekInstance()?.releaseVisualizer()
        safeRelease(equalizer)
        try { loudnessEffect?.releaseAll() } catch (e: Exception) { e.printStackTrace() }
        safeRelease(secondaryEqualizer)
        equalizer = null
        secondaryEqualizer = null
        primarySlot?.player?.removeListener(primaryPlayerListener)
        primarySlot?.release()
        secondarySlot?.player?.removeListener(secondaryPlayerListener)
        secondarySlot?.release()
        mediaSession?.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    // The EQ setters below also drive the incoming slot's effects (non-null only
    // during a crossfade/Automix transition), each in its own try so one failing never skips the other.
    fun setEqEnabled(enabled: Boolean) {
        try {
            equalizer?.enabled = enabled
        } catch (e: Exception) { e.printStackTrace() }
        try {
            secondaryEqualizer?.enabled = enabled
        } catch (e: Exception) { e.printStackTrace() }
    }

    fun setEqBandLevel(band: Short, level: Short) {
        try {
            equalizer?.setBandLevel(band, level)
        } catch (e: Exception) { e.printStackTrace() }
        try {
            secondaryEqualizer?.setBandLevel(band, level)
        } catch (e: Exception) { e.printStackTrace() }
    }

    /**
     * Software bass boost (see BassBoostAudioProcessor). Reads the saved on/off + strength and
     * pushes them to both slots, so the incoming song of a crossfade sounds exactly like the outgoing one.
     */
    fun applyBassBoost() {
        val enabled = settingsManager.isBassBoostEnabled
        val strength = settingsManager.bassBoostStrength
        primarySlot?.setBassBoost(enabled, strength)
        secondarySlot?.setBassBoost(enabled, strength)
    }

    fun setReverbPreset(preset: Int) {
        primarySlot?.setReverbPreset(preset)
        secondarySlot?.setReverbPreset(preset)
    }

    fun setReverbWetLevel(wet: Float) {
        primarySlot?.setReverbWetLevel(wet)
        secondarySlot?.setReverbWetLevel(wet)
    }

    fun setReverbPreDelayMs(preDelayMs: Float) {
        primarySlot?.setReverbPreDelayMs(preDelayMs)
        secondarySlot?.setReverbPreDelayMs(preDelayMs)
    }

    fun setReverbHighDamping(damping: Float) {
        primarySlot?.setReverbHighDamping(damping)
        secondarySlot?.setReverbHighDamping(damping)
    }

    fun setReverbLowDamping(damping: Float) {
        primarySlot?.setReverbLowDamping(damping)
        secondarySlot?.setReverbLowDamping(damping)
    }

    fun setReverbDecayMs(decayMs: Int) {
        primarySlot?.setReverbDecayMs(decayMs)
        secondarySlot?.setReverbDecayMs(decayMs)
    }

    fun setReverbStereoWidth(width: Float) {
        primarySlot?.setReverbStereoWidth(width)
        secondarySlot?.setReverbStereoWidth(width)
    }

    /** index into ReverbAudioProcessor.AVAILABLE_IR_SPACES, or -1 to turn real-IR reverb off. */
    fun setIrSpace(index: Int) {
        // Push the saved level and quality together with the space. A slot's wet level could
        // previously be anything (it was only ever set by the level slider), which made a freshly
        // chosen space sometimes inaudible until the slider was moved.
        val wet = settingsManager.convolutionWetLevel
        val highQuality = settingsManager.convolutionHighQuality
        for (slot in listOfNotNull(primarySlot, secondarySlot)) {
            slot.setIrHighQuality(highQuality)
            slot.setIrWetLevel(wet)
            slot.setIrSpace(index)
        }
    }

    fun setIrWetLevel(wet: Float) {
        primarySlot?.setIrWetLevel(wet)
        secondarySlot?.setIrWetLevel(wet)
    }

    /** true = High quality (fuller IR length), false = Low. Fixed at set time; no auto up/downgrade. */
    fun setIrHighQuality(highQuality: Boolean) {
        primarySlot?.setIrHighQuality(highQuality)
        secondarySlot?.setIrHighQuality(highQuality)
    }

    fun isIrReverbActive(): Boolean = primarySlot?.reverbProcessor?.isUsingIr() ?: false

    /** Returns the current live reverb parameters (to seed a settings UI), or null if reverb is off. */
    fun getReverbParams(): ReverbAudioProcessor.RoomParams? = primarySlot?.reverbProcessor?.getParams()

    fun setMonoAudioEnabled(enabled: Boolean) {
        primarySlot?.setMonoEnabled(enabled)
        secondarySlot?.setMonoEnabled(enabled)
    }

    fun setDynamicsPreset(preset: Int) {
        primarySlot?.setDynamicsPreset(preset)
        secondarySlot?.setDynamicsPreset(preset)
    }

    fun applyBalance(balance: Float) {
        primarySlot?.setBalance(balance)
        secondarySlot?.setBalance(balance)
    }

    fun setLoudnessEnabled(enabled: Boolean) {
        loudnessEffect?.setEnabled(enabled)
    }

    fun setLoudnessGain(gain: Int) {
        loudnessEffect?.setTargetGain(gain)
    }

    /** Software spatial audio (see SpatialAudioProcessor). Same idea as [applyBassBoost]. */
    fun applySpatialAudio() {
        val enabled = settingsManager.isSpatialAudioEnabled
        val strength = settingsManager.spatialAudioStrength
        primarySlot?.setSpatialAudio(enabled, strength)
        secondarySlot?.setSpatialAudio(enabled, strength)
    }

    private fun startWidgetUpdateTimer() {
        widgetUpdateJob?.cancel()
        val powerManager = getSystemService(POWER_SERVICE) as android.os.PowerManager
        widgetUpdateJob = serviceScope.launch {
            while (isActive) {
                if (isPlaying() && powerManager.isInteractive) {
                    updateWidget(fromTick = true)
                }
                delay(1000)
            }
        }
    }

    private fun stopWidgetUpdateTimer() {
        widgetUpdateJob?.cancel()
    }

    // The 1 s timer used to rebuild the RemoteViews (cover bitmaps included) and push them to the
    // launcher through Binder every second, although nothing on the widget changes between ticks.
    // On the Home screen that work lands exactly while the launcher is drawing, next to the audio
    // thread. Event-driven calls (play/pause/track change/...) still always push; the timer only
    // pushes when the visible state changed, or as a slow safety refresh.
    private var lastWidgetSignature: String? = null
    private var lastWidgetPushAtMs = 0L
    private val WIDGET_IDLE_REFRESH_MS = 30_000L

    private fun updateWidget(fromTick: Boolean = false) {
        val song = currentSong()
        val isPlaying = isPlaying()
        val nowMs = SystemClock.elapsedRealtime()
        val signature = "${song?.id}|$isPlaying|${getOutputName()}"
        if (fromTick && signature == lastWidgetSignature && nowMs - lastWidgetPushAtMs < WIDGET_IDLE_REFRESH_MS) return
        lastWidgetSignature = signature
        lastWidgetPushAtMs = nowMs

        serviceScope.launch {
            val appWidgetManager = AppWidgetManager.getInstance(applicationContext)
            val regularIds = appWidgetManager.getAppWidgetIds(ComponentName(applicationContext, WardioWidgetProvider::class.java))
            val squareIds = appWidgetManager.getAppWidgetIds(ComponentName(applicationContext, WardioSquareWidgetProvider::class.java))

            if (regularIds.isEmpty() && squareIds.isEmpty()) return@launch

            // Load and publish the cover once per song. WidgetStyle remembers songs that have no
            // cover, so they are no longer looked up again on every 1s tick.
            if (song != null) {
                WidgetStyle.ensureCover(applicationContext, song)
            } else {
                WidgetStyle.clear()
            }
            val coverArt = if (song != null && WidgetStyle.cachedSongId == song.id) WidgetStyle.cachedArt else null

            val targets = regularIds.map { it to false } + squareIds.map { it to true }
            for ((appWidgetId, isSquare) in targets) {
                // Which layout this widget uses (full / tall / one row) depends on the size the user
                // gave it, unless it is the dedicated 2x2 square widget.
                val size = WidgetStyle.sizeOf(
                    appWidgetManager.getAppWidgetOptions(appWidgetId),
                    forceMode = if (isSquare) com.mwmods.wardio.tools.WidgetMode.TALL else null
                )
                val views = RemoteViews(packageName, size.mode.layoutRes)

                if (song != null) {
                    views.setTextViewText(R.id.widget_title, song.title)
                    views.setTextViewText(R.id.widget_artist, song.artist)

                    views.setImageViewResource(R.id.widget_play_pause,
                        if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)

                    // The cover (or placeholder) bitmap is built and sent by WidgetStyle.apply below.
                } else {
                    views.setTextViewText(R.id.widget_title, getString(R.string.no_song_playing))
                    views.setTextViewText(R.id.widget_artist, "")
                }

                // Audio output badge: every layout has it, and it is right with or without a song.
                views.setImageViewResource(R.id.widget_output_icon, getOutputIconRes())
                views.setTextViewText(R.id.widget_output_text, getOutputName())

                // Button Intents
                views.setOnClickPendingIntent(R.id.widget_play_pause, getWidgetServicePendingIntent(if (isPlaying) ACTION_PAUSE else ACTION_PLAY))
                views.setOnClickPendingIntent(R.id.widget_prev, getWidgetServicePendingIntent(ACTION_PREVIOUS))
                views.setOnClickPendingIntent(R.id.widget_next, getWidgetServicePendingIntent(ACTION_NEXT))

                // Open App
                val intent = Intent(applicationContext, WardioMainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                }
                val pendingIntent = PendingIntent.getActivity(applicationContext, 0, intent, PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)

                val hasCover = coverArt != null
                WidgetStyle.apply(
                    applicationContext,
                    views,
                    size,
                    if (hasCover) WidgetStyle.cachedCoverColor else null,
                    if (hasCover) WidgetStyle.cachedBackgroundSource else null
                )

                appWidgetManager.updateAppWidget(appWidgetId, views)
            }
        }
    }

    private fun getWidgetServicePendingIntent(action: String): PendingIntent {
        val intent = Intent(this, MusicService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(this, action.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE)
    }

    private fun getOutputIconRes(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            for (device in devices) {
                when (device.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> return R.drawable.ic_bluetooth
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET -> return R.drawable.ic_headphones
                }
            }
        }
        return R.drawable.ic_speaker
    }

    private fun getOutputName(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            for (device in devices) {
                when (device.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> return getString(R.string.output_bluetooth)
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET -> return getString(R.string.output_headphones)
                }
            }
        }
        return getString(R.string.output_speaker)
    }
}