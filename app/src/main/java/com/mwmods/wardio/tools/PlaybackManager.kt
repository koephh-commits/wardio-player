package com.mwmods.wardio.tools

import android.content.*
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import android.os.IBinder
import androidx.annotation.OptIn
import com.mwmods.wardio.R
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.annotation.StringRes
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.ui.graphics.vector.ImageVector
import android.media.audiofx.Visualizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.*
import java.util.Calendar
import com.mwmods.wardio.tools.playlist.QueueManager

class PlaybackManager private constructor(private val context: Context) {
    private val settings = SettingsManager.getInstance(context)
    private var musicService: MusicService? = null
    private var isBound = false
    private var pendingPlaySong: Song? = null
    private var pendingPlaySongStartPlayback: Boolean = true
    private var pendingRestoreSong: Song? = null
    private var pendingRestorePosition: Long = 0L
    private var pendingRestorePlay: Boolean = false
    var currentSong by mutableStateOf<Song?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var currentLyrics by mutableStateOf<String?>(null)
        private set
    var activePlaylist by mutableStateOf<List<Song>>(emptyList())
        private set
    var activePlaylistId by mutableStateOf<Long?>(null)
        private set
    var queueSections: List<QueuedSection> = emptyList()
    var activeCategory by mutableStateOf<String?>(settings.activeCategory)
        private set
    var activePlaylistName by mutableStateOf<String?>(null)
        private set
    private var shuffledIndices: List<Int> = emptyList()
    private var currentShufflePosition: Int = -1
    
    var sortOption by mutableStateOf(settings.sortOption)
        private set
    var isSortAscending by mutableStateOf(settings.isSortAscending)
        private set

    var isShuffle by mutableStateOf(settings.isShuffle)
    var isCrossfade by mutableStateOf(settings.isCrossfade)
    var isAutomix by mutableStateOf(settings.isAutomix && !settings.isCrossfade)
    init {
        // Crossfade and Automix are mutually exclusive. If both were saved as on (older versions
        // allowed it), Crossfade is kept and Automix is switched off.
        if (settings.isAutomix && settings.isCrossfade) settings.isAutomix = false
    }
    var repeatMode by mutableStateOf(settings.repeatMode) // 0: Off, 1: One, 2: All
    var isQueueFinished by mutableStateOf(false) // true when last song ended naturally
    var isTransitioning by mutableStateOf(false)

    var isEqEnabled by mutableStateOf(settings.isEqEnabled)
        private set
    var eqBandsCount: Short by mutableStateOf(0)
        private set
    var eqBandsRange: ShortArray? by mutableStateOf(null)
        private set
    var isBassBoostEnabled by mutableStateOf(settings.isBassBoostEnabled)
        private set
    var isSpatialAudioEnabled by mutableStateOf(settings.isSpatialAudioEnabled)
        private set

    /** Software bass boost / spatial audio strength, 0..100 (percent). */
    var bassBoostStrength by mutableStateOf(settings.bassBoostStrength)
        private set
    var spatialAudioStrength by mutableStateOf(settings.spatialAudioStrength)
        private set

    private var frontQueueInsertCount = 0

    // ── "Play next" queue (drives the floating queue bubble) ─────────────────────────────
    // Ids of the songs the user queued with "Play next" that have not played yet. The real play
    // order still lives in activePlaylist / shuffledIndices; this only remembers WHICH songs
    // the user asked for, so the bubble can list them (in real play order) even after the user
    // jumps around the playlist.
    private val queuedAheadIds = mutableStateListOf<Long>()
    // Bumped whenever the order changes in a way Compose cannot see (shuffledIndices is a plain list).
    private var queueRevision by mutableIntStateOf(0)
    // Where the queued songs came from, so taking one out of the queue puts it back in its own
    // place (like the web version) instead of deleting it from the playlist:
    //  - queueHomeOrder: ids of activePlaylist as they were before the first "Play next" of this queue.
    //  - queueHomeShuffle: same for the shuffled order (null while shuffle is off).
    //  - queueDisplacedIds: songs "Play next" moved away from their place; they are no longer
    //    where the snapshots say, so they are never used as a reference point.
    // All three are dropped as soon as the queue is empty. A song that is not in queueHomeOrder
    // was added from outside the list: it has no place to go back to and is removed for good.
    private var queueHomeOrder: List<Long>? = null
    private var queueHomeShuffle: List<Long>? = null
    private val queueDisplacedIds = HashSet<Long>()

    val playbackStateSaver = PlaybackStateSaver(
        context.getSharedPreferences("wardio_state", Context.MODE_PRIVATE)
    )
    var stateRestored by mutableStateOf(false)
        private set

    fun resetQueueCounts() {
        frontQueueInsertCount = 0
        queuedAheadIds.clear()
        clearQueueHome()
        queueRevision++
    }

    fun refreshActivePlaylist(newSongs: List<Song>) {
        if (activePlaylistId == null) return
        activePlaylist = newSongs
        if (isShuffle) {
            updateShuffledQueue(keepCurrentFirst = true)
        }
        // The list was rebuilt from the database, so every song is back in its natural place:
        // that is the new "home" for the songs still waiting in the queue.
        if (queuedAheadIds.isNotEmpty()) snapshotQueueHome()
    }

    fun savePlaybackState(wasPlaying: Boolean = isPlaying) {
        // Before the saved session is restored (cold start) there is no current song: saving now
        // would overwrite the saved session and its "Play next" queue with an empty one.
        if (currentSong == null) return
        val pos = musicService?.currentPosition()?.toLong() ?: 0L
        playbackStateSaver.save(
            SavedPlaybackState(
                currentSongId = currentSong?.id ?: -1L,
                playbackPositionMs = pos,
                queueIds = activePlaylist.map { it.id },
                playlistId = activePlaylistId,
                playlistName = activePlaylistName,
                playlistCategory = activeCategory,
                shuffledIndices = if (isShuffle) shuffledIndices else emptyList(),
                shufflePosition = if (isShuffle) currentShufflePosition else -1,
                frontQueueInsertCount = frontQueueInsertCount,
                wasPlaying = wasPlaying,
                queueSections = queueSections,
                queueHomeOrder = if (queuedAheadIds.isEmpty()) emptyList() else queueHomeOrder.orEmpty(),
                queueHomeShuffle = if (queuedAheadIds.isEmpty()) emptyList() else queueHomeShuffle.orEmpty(),
                queueDisplacedIds = if (queuedAheadIds.isEmpty()) emptyList() else queueDisplacedIds.toList(),
                queuedAheadIds = queuedAheadIds.toList()
            )
        )
    }

    /**
     * Restores the saved session when MusicService was started WITHOUT the app UI: a widget button
     * was pressed after the app was closed and its process killed. Nothing has run
     * [restorePlaybackState] in that case (WardioMainActivity does it once the library is loaded),
     * so the service would have no song, no queue and no player — and every widget button would
     * silently do nothing.
     *
     * [songs] is the library read from its on-disk cache (the service has no ViewModel). With
     * [loadPlayer] the saved song is also loaded into the player, optionally started ([andPlay]).
     * Returns false when there is no saved session to bring back.
     */
    fun restoreSessionForService(
        service: MusicService,
        songs: List<Song>,
        andPlay: Boolean,
        loadPlayer: Boolean
    ): Boolean {
        // The bind callback (onServiceConnected) may not have arrived yet for a service that was
        // just created; set it now so the restore below reaches the player directly.
        if (musicService == null) musicService = service

        val song = currentSong
        if (song == null) {
            restorePlaybackState(songs, andPlay = andPlay, loadPlayer = loadPlayer)
            if (currentSong == null) return false
        } else if (loadPlayer) {
            // The session is known (process still alive) but the player is gone.
            val saved = playbackStateSaver.restore()
            val position = if (saved != null && saved.currentSongId == song.id) saved.playbackPositionMs else 0L
            // A restore queued for onServiceConnected would load the same song again, paused.
            pendingRestoreSong = null
            service.restorePlayback(song, position, andPlay)
        }

        if (loadPlayer && andPlay) {
            isPlaying = true
            startStatsTracking()
        }
        return true
    }

    fun restorePlaybackState(songs: List<Song>, andPlay: Boolean = false, loadPlayer: Boolean = true) {
        val saved = playbackStateSaver.restore() ?: run {
            stateRestored = true
            return
        }
        if (saved.currentSongId == -1L || saved.queueIds.isEmpty()) {
            stateRestored = true
            return
        }
        val restoredSongs = saved.queueIds.mapNotNull { id -> songs.find { it.id == id } }
        if (restoredSongs.isEmpty()) {
            stateRestored = true
            return
        }
        val restoredCurrent = restoredSongs.find { it.id == saved.currentSongId }
            ?: restoredSongs.first()

        // Read shuffle preference for this playlist
        val plId = saved.playlistId
        val shuffle = if (plId != null) settings.getPlaylistShuffle(plId) else settings.isShuffle

        currentSong = restoredCurrent
        activePlaylist = restoredSongs
        activePlaylistId = saved.playlistId
        activePlaylistName = saved.playlistName
        queueSections = saved.queueSections
        if (saved.playlistCategory != null) {
            activeCategory = saved.playlistCategory
            settings.activeCategory = saved.playlistCategory
        }

        isShuffle = shuffle

        if (shuffle && saved.shuffledIndices.isNotEmpty()) {
            // Validate and restore shuffled indices
            val validIndices = saved.shuffledIndices.filter { it < restoredSongs.size }
            if (validIndices.isNotEmpty()) {
                shuffledIndices = validIndices
                currentShufflePosition = saved.shufflePosition.coerceIn(0, validIndices.size - 1)
            } else {
                updateShuffledQueue(keepCurrentFirst = false)
            }
        } else {
            updateShuffledQueue(keepCurrentFirst = false)
        }

        frontQueueInsertCount = saved.frontQueueInsertCount
        rebuildQueuedAheadFromBlock()
        // Saved explicitly by this version: exactly the songs the user queued, in their order.
        if (saved.queuedAheadIds.isNotEmpty()) {
            val inList = restoredSongs.mapTo(HashSet()) { it.id }
            val explicit = saved.queuedAheadIds.filter { it in inList && it != restoredCurrent.id }
            if (explicit.isNotEmpty()) {
                queuedAheadIds.clear()
                explicit.forEach { queuedAheadIds.add(it) }
                recomputeFrontQueueBlock()
                queueRevision++
            }
        }
        restoreQueueHome(saved)
        isQueueFinished = false
        stateRestored = true

        // Restore playback position. From the app UI this is always paused (the user taps play to
        // resume); the widget path asks for andPlay = true, or loadPlayer = false when the caller
        // is about to start a different song right away (next / previous).
        if (!loadPlayer) return
        if (musicService != null) {
            musicService?.restorePlayback(restoredCurrent, saved.playbackPositionMs, andPlay = andPlay)
        } else {
            pendingRestoreSong = restoredCurrent
            pendingRestorePosition = saved.playbackPositionMs
            pendingRestorePlay = andPlay
        }
    }

    var playbackSpeed by mutableStateOf(settings.playbackSpeed)
        private set
    var playbackPitch by mutableStateOf(settings.playbackPitch)
        private set
    var isTuning432 by mutableStateOf(settings.isTuning432)
        private set
    var reverbPreset by mutableStateOf(settings.reverbPreset)
        private set
    var reverbWetLevelOverride by mutableStateOf(settings.reverbWetLevelOverride)
        private set
    var reverbPreDelayOverride by mutableStateOf(settings.reverbPreDelayOverride)
        private set
    var reverbHighDampingOverride by mutableStateOf(settings.reverbHighDampingOverride)
        private set
    var reverbLowDampingOverride by mutableStateOf(settings.reverbLowDampingOverride)
        private set
    var reverbDecayMsOverride by mutableStateOf(settings.reverbDecayMsOverride)
        private set
    var reverbStereoWidthOverride by mutableStateOf(settings.reverbStereoWidthOverride)
        private set
    var convolutionSpace by mutableStateOf(settings.convolutionSpace)
        private set
    var convolutionWetLevel by mutableStateOf(settings.convolutionWetLevel)
        private set
    var convolutionHighQuality by mutableStateOf(settings.convolutionHighQuality)
        private set
    var isMonoAudioEnabled by mutableStateOf(settings.isMonoAudioEnabled)
        private set
    var balance by mutableStateOf(settings.balance)
        private set
    var dynamicsPreset by mutableStateOf(settings.dynamicsPreset)
        private set
    var isLoudnessEnabled by mutableStateOf(settings.isLoudnessEnabled)
        private set
    var loudnessGain by mutableStateOf(settings.loudnessGain)
        private set
    var eqBandLevels by mutableStateOf(
        settings.eqBandLevels.split(",")
            .mapNotNull { it.toShortOrNull() }
    )
    var activeEqPresetName by mutableStateOf(settings.activeEqPresetName)
        private set

    var dailyListeningTime by mutableLongStateOf(settings.dailyListeningTime)
        private set

    private val managerScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var statsJob: Job? = null
    private var pendingStatsTimeMs: Long = 0
    
    // ── Sleep timer ──────────────────────────────────────────────────────────
    // Three ways to stop playback (mirrors the web version):
    //  • COUNTDOWN               – stop after a set time (optionally letting the current song finish)
    //  • TRACKS                  – stop after N songs have finished (1 = end of the current song)
    //  • WAITING_FOR_TRACK_END   – the time is up, the current song is allowed to play to its end
    var sleepState by mutableStateOf(SleepState.OFF)
        private set
    var sleepRemainingMs by mutableLongStateOf(0L)
        private set
    var sleepTotalMs by mutableLongStateOf(0L)
        private set
    var sleepTracksRemaining by mutableIntStateOf(0)
        private set
    var sleepWaitForTrackEnd by mutableStateOf(settings.sleepWaitForTrackEnd)
        private set
    var sleepFadeOut by mutableStateOf(settings.sleepFadeOut)
        private set
    private var sleepJob: Job? = null
    private var sleepEndAtElapsed = 0L

    // Visualizer
    var isFullPlayerVisualizerEnabled by mutableStateOf(settings.isFullPlayerVisualizerEnabled)
    var isMiniPlayerVisualizerEnabled by mutableStateOf(settings.isMiniPlayerVisualizerEnabled)
    // Cover glow reacts to the audio too, but it must work on its own: it used to be drawn only
    // while a visualizer was shown, and startVisualizer() bailed out when both visualizer
    // switches were off, so the glow never received any data.
    var isCoverGlowEnabled by mutableStateOf(settings.isCoverGlowEnabled)

    // Visualizer style + auto-cycle live here as Compose state (one source of truth) so the mini
    // player and the full player always show the same style. They used to be local to FullPlayer
    // and the mini player read SharedPreferences directly, so auto-cycle and style changes never
    // reached the mini player.
    var visualizerStyle by mutableStateOf(settings.visualizerStyle)
        private set
    var isVisualizerAutoCycle by mutableStateOf(settings.isVisualizerAutoCycle)
        private set
    var isVisualizerRandomCycle by mutableStateOf(settings.isVisualizerRandomCycle)
        private set
    var isVisualizerMirror by mutableStateOf(settings.isVisualizerMirror)
        private set
    var isVisualizerReflection by mutableStateOf(settings.isVisualizerReflection)
        private set

    fun updateVisualizerStyle(style: Int) {
        visualizerStyle = style
        settings.visualizerStyle = style
    }

    fun updateVisualizerAutoCycle(enabled: Boolean) {
        isVisualizerAutoCycle = enabled
        settings.isVisualizerAutoCycle = enabled
    }

    fun updateVisualizerRandomCycle(enabled: Boolean) {
        isVisualizerRandomCycle = enabled
        settings.isVisualizerRandomCycle = enabled
    }

    fun updateVisualizerMirror(enabled: Boolean) {
        isVisualizerMirror = enabled
        settings.isVisualizerMirror = enabled
    }

    fun updateVisualizerReflection(enabled: Boolean) {
        isVisualizerReflection = enabled
        settings.isVisualizerReflection = enabled
    }

    /** Moves to the next visualizer style (sequential or random, per the auto-cycle settings). */
    fun advanceVisualizerStyle() {
        val next = if (isVisualizerRandomCycle) {
            (0 until VISUALIZER_STYLE_COUNT).filter { it != visualizerStyle }.random()
        } else {
            (visualizerStyle + 1) % VISUALIZER_STYLE_COUNT
        }
        updateVisualizerStyle(next)
    }

    private val _visualizerData = MutableStateFlow(FloatArray(48) { 0.1f })
    val visualizerData = _visualizerData.asStateFlow()
    private var visualizer: Visualizer? = null
    /** Audio session [visualizer] is attached to (0 while it is null). */
    private var visualizerSessionId = 0
    /** True while the captured data is actually drawn; the effect itself stays attached. */
    private var isVisualizerFeeding = false

    // Cover-glow energy, 0..1, computed in the Visualizer callback straight from the raw FFT.
    // The glow used to average the 48 display bars, which are dominated by quiet mid/high bins and
    // clipped at 1.2 — so it hardly moved with the beat. This value is built from the bass/low-mids
    // of the raw FFT and mixes two things: how loud the frame is relative to the track's own
    // loudness (auto-gain), and how far it jumps ABOVE the recent average (an onset detector).
    // The second part is what makes it pulse on each kick/snare instead of just hovering high
    // on loud tracks. All smoothing is time-based, so it behaves the same at any capture rate.
    private val _coverGlowEnergy = MutableStateFlow(0f)
    val coverGlowEnergy = _coverGlowEnergy.asStateFlow()
    private var glowPeak = GLOW_MIN_REFERENCE      // loudness reference (decaying peak)
    private var glowAvg = 0f                        // slow average of the raw level
    private var glowLiftPeak = GLOW_MIN_LIFT        // reference for the onset part (decaying peak)
    private var glowEnergy = 0f
    private var glowLastNs = 0L
    private var barsLastPublishNs = 0L

    // Diagnostics, only written while the playback log is switched on in the About screen.
    private var glowDiagStartNs = 0L
    private var glowDiagFrames = 0
    private var glowDiagRawMax = 0f
    private var glowDiagEnergyMin = 1f
    private var glowDiagEnergyMax = 0f

    private fun resetCoverGlowState() {
        glowPeak = GLOW_MIN_REFERENCE
        glowAvg = 0f
        glowLiftPeak = GLOW_MIN_LIFT
        glowEnergy = 0f
        glowLastNs = 0L
        barsLastPublishNs = 0L
        _coverGlowEnergy.value = 0f
        glowDiagStartNs = 0L
        glowDiagFrames = 0
        glowDiagRawMax = 0f
        glowDiagEnergyMin = 1f
        glowDiagEnergyMax = 0f
    }

    private fun updateCoverGlowEnergy(fft: ByteArray) {
        val nowNs = System.nanoTime()
        val dt = if (glowLastNs == 0L) 0.05f
            else ((nowNs - glowLastNs) / 1_000_000_000f).coerceIn(0.005f, 0.25f)
        glowLastNs = nowNs

        // Bin k lives at fft[2k] (real) / fft[2k+1] (imag); fft[0]/fft[1] are DC / Nyquist.
        // With a 1024-byte capture each bin is ~43 Hz wide at 44.1 kHz.
        val maxBin = (fft.size / 2) - 1
        fun meanMagnitude(from: Int, to: Int): Float {
            val last = minOf(to, maxBin)
            if (last < from) return 0f
            var sum = 0f
            for (k in from..last) {
                val re = fft[2 * k].toInt()
                val im = fft[2 * k + 1].toInt()
                sum += Math.sqrt((re * re + im * im).toDouble()).toFloat()
            }
            return sum / (last - from + 1)
        }
        val bass = meanMagnitude(1, 7)      // ~40–300 Hz: kick and bass
        val body = meanMagnitude(8, 40)     // ~300 Hz–1.7 kHz: snare, vocals, instruments
        val raw = bass * 0.75f + body * 0.25f

        // Both references rise instantly with a louder frame and fall ~25% per second.
        val refDecay = Math.pow(GLOW_REFERENCE_DECAY_PER_SEC, dt.toDouble()).toFloat()

        // (a) Level: loudness relative to this track. The floor keeps near-silence (and the noise
        // floor of the 8-bit FFT) from being blown up into a full glow.
        glowPeak = maxOf(raw, glowPeak * refDecay, GLOW_MIN_REFERENCE)
        val level = (raw / glowPeak).coerceIn(0f, 1f).let { Math.pow(it.toDouble(), 1.5).toFloat() }

        // (b) Onset: how far this frame is above the recent average (~0.45 s). It is big on the
        // frame a kick lands and fades as the average catches up, which gives the "pulse".
        glowAvg += (raw - glowAvg) * (1f - Math.exp(-dt / GLOW_AVG_TAU.toDouble()).toFloat())
        val lift = (raw - glowAvg).coerceAtLeast(0f)
        glowLiftPeak = maxOf(lift, glowLiftPeak * refDecay, GLOW_MIN_LIFT)
        val onset = (lift / glowLiftPeak).coerceIn(0f, 1f)

        val loudEnough = raw >= GLOW_MIN_REFERENCE * 0.3f
        val target = if (loudEnough) (0.35f * level + 0.65f * onset).coerceIn(0f, 1f) else 0f

        val tau = if (target > glowEnergy) GLOW_ATTACK_TAU else GLOW_RELEASE_TAU
        glowEnergy += (target - glowEnergy) * (1f - Math.exp(-dt / tau.toDouble()).toFloat())
        _coverGlowEnergy.value = glowEnergy

        if (PlaybackLog.isActive()) {
            if (glowDiagStartNs == 0L) glowDiagStartNs = nowNs
            glowDiagFrames++
            if (raw > glowDiagRawMax) glowDiagRawMax = raw
            if (glowEnergy < glowDiagEnergyMin) glowDiagEnergyMin = glowEnergy
            if (glowEnergy > glowDiagEnergyMax) glowDiagEnergyMax = glowEnergy
            val elapsed = (nowNs - glowDiagStartNs) / 1_000_000_000f
            if (elapsed >= 2f) {
                PlaybackLog.log(
                    "glow: %.1f frames/s, raw(max)=%.1f ref=%.1f lift-ref=%.1f, energy %.2f..%.2f".format(
                        java.util.Locale.US, glowDiagFrames / elapsed, glowDiagRawMax, glowPeak, glowLiftPeak,
                        glowDiagEnergyMin, glowDiagEnergyMax
                    )
                )
                glowDiagStartNs = nowNs
                glowDiagFrames = 0
                glowDiagRawMax = 0f
                glowDiagEnergyMin = 1f
                glowDiagEnergyMax = 0f
            }
        }
    }

    private var lastMagnitudes = FloatArray(48) { 0.1f }
    private val smoothingFactor = 1f // 0.7f for very fast and reactive movement

    private val _favoriteChanged = MutableSharedFlow<Pair<Long, Boolean>>(extraBufferCapacity = 1)
    val favoriteChanged: SharedFlow<Pair<Long, Boolean>> = _favoriteChanged.asSharedFlow()

    private val _refreshNotification = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val refreshNotification: SharedFlow<Unit> = _refreshNotification.asSharedFlow()




    // Audio Output Monitoring
    var currentOutputName by mutableStateOf(context.getString(R.string.output_speaker))
    var currentOutputIcon by mutableStateOf(Icons.Default.Speaker)
    var currentVolumePercent by mutableStateOf(0f)
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == "android.media.VOLUME_CHANGED_ACTION") {
                updateVolumeState()
            }
        }
    }

    private fun updateVolumeState() {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        currentVolumePercent = if (max > 0) current.toFloat() / max else 0f
    }

    private val audioDeviceCallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                updateAudioOutput()
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                updateAudioOutput()
            }
        }
    } else null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as MusicService.MusicBinder
            musicService = binder.getService()
            isBound = true
            pendingPlaySong?.let { 
                musicService?.playSong(it, startPlaying = pendingPlaySongStartPlayback)
                pendingPlaySong = null
            }
            pendingRestoreSong?.let { song ->
                musicService?.restorePlayback(song, pendingRestorePosition, pendingRestorePlay)
                pendingRestoreSong = null
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
            isBound = false
        }
    }

    companion object {
        /** Number of visualizer styles (ids 0..29, see WaveformVisualizer). */
        const val VISUALIZER_STYLE_COUNT = 30

        // Cover-glow energy tuning (see updateCoverGlowEnergy).
        private const val GLOW_MIN_REFERENCE = 14f           // FFT magnitude below this counts as near-silence
        private const val GLOW_MIN_LIFT = 6f                  // smallest jump above the average that counts as an onset
        private const val GLOW_REFERENCE_DECAY_PER_SEC = 0.75 // loudness / onset references fall ~25% per second
        private const val GLOW_AVG_TAU = 0.45f                // seconds: the "recent average" the onset is measured against
        private const val GLOW_ATTACK_TAU = 0.035f            // seconds: rise time constant
        private const val GLOW_RELEASE_TAU = 0.16f            // seconds: fall time constant
        // The visualizer bars are republished at most this often, so asking the Visualizer for its
        // full capture rate (for the glow) does not double the player's recomposition rate.
        private const val BARS_PUBLISH_INTERVAL_NS = 90_000_000L

        @Volatile
        private var INSTANCE: PlaybackManager? = null

        /**
         * The instance if one already exists, otherwise null. Unlike [getInstance] it never creates
         * one (creating it also starts and binds MusicService), so it is safe for code that only
         * wants to look, such as the idle timer in [AppExit].
         */
        fun peekInstance(): PlaybackManager? = INSTANCE

        fun getInstance(context: Context): PlaybackManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: PlaybackManager(context.applicationContext).also { 
                    INSTANCE = it
                    it.bindService()
                    it.initAudioOutputMonitoring()
                }
            }
        }
    }

    private fun initAudioOutputMonitoring() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && audioDeviceCallback != null) {
            audioManager.registerAudioDeviceCallback(audioDeviceCallback, null)
        }
        updateAudioOutput()
        updateVolumeState()
        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        context.registerReceiver(volumeReceiver, filter)
    }

    private fun updateAudioOutput() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            var bestDevice: AudioDeviceInfo? = null
            
            // Priority: Bluetooth > Wired > Speaker
            for (device in devices) {
                when (device.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> {
                        bestDevice = device
                        break 
                    }
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET -> {
                        if (bestDevice == null || (bestDevice.type != AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && bestDevice.type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO)) {
                            bestDevice = device
                        }
                    }
                }
            }
            
            if (bestDevice != null) {
                currentOutputName = if (bestDevice.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || bestDevice.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                    context.getString(R.string.output_bluetooth)
                } else {
                    context.getString(R.string.output_headphones)
                }
                currentOutputIcon = if (bestDevice.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || bestDevice.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                    Icons.Default.Bluetooth
                } else {
                    Icons.Default.Headphones
                }
            } else {
                currentOutputName = context.getString(R.string.output_speaker)
                currentOutputIcon = Icons.Default.Speaker
            }
        } else {
            // Simplified for older APIs
            currentOutputName = context.getString(R.string.output_speaker)
            currentOutputIcon = Icons.Default.Speaker
        }
    }

    private fun bindService() {
        Intent(context, MusicService::class.java).also { intent ->
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }
    }

    fun play(song: Song, playlist: List<Song> = emptyList(), playlistId: Long? = null, playlistName: String? = null, category: String? = null, fromQueue: Boolean = false, shuffleMode: Boolean? = null, sections: List<QueuedSection> = emptyList(), startPlayback: Boolean = true) {
        // Sleep timer: "waiting for the song to end" was tied to the song that was playing.
        // Starting a different one by hand (skip, pick from a list...) makes the wait meaningless,
        // so drop it instead of silently stopping at the end of some other song. (A natural end
        // never gets here while waiting: onSleepTrackFinished() has already stopped playback.)
        if (sleepState == SleepState.WAITING_FOR_TRACK_END) cancelSleepTimer(showToast = false)
        flushPendingStats()
        // A song picked by hand from a list (library, search, playlist...) replaces the play order
        // below, which used to wipe the "Play next" queue. The songs waiting in it are read HERE,
        // before currentSong changes, and put back right behind the picked song further down.
        // (Skip / natural end / repeat pass no list, and the queue list passes fromQueue: neither
        // needs this, the queued songs are already ahead of the playing song there.)
        val carriedQueue: List<Song> =
            if (playlist.isNotEmpty() && !fromQueue) getQueuedAhead().filter { it.id != song.id }
            else emptyList()
        currentSong = song
        isPlaying = startPlayback
        if (playlist.isNotEmpty() && (playlist != activePlaylist || activePlaylist.isEmpty() || playlistId != activePlaylistId)) {
            queueSections = sections
            activePlaylist = playlist
            activePlaylistId = playlistId
            activePlaylistName = playlistName
            resetQueueCounts()
            
            if (category != null) {
                activeCategory = category
                settings.activeCategory = category
            }

            // Sync shuffle state for this playlist/context
            if (playlistId != null) {
                isShuffle = shuffleMode ?: settings.getPlaylistShuffle(playlistId)
                if (shuffleMode != null && settings.getPlaylistShuffle(playlistId) != shuffleMode) {
                    settings.setPlaylistShuffle(playlistId, shuffleMode)
                }
            } else {
                isShuffle = shuffleMode ?: settings.isShuffle
                if (shuffleMode != null) settings.isShuffle = shuffleMode
            }
            
            if (isShuffle) {
                if (shuffleMode != null) {
                    updateShuffledQueue(keepCurrentFirst = false)
                } else {
                    updateShuffledQueue()
                }
            }
        } else if (!fromQueue && playlist.isNotEmpty() && isShuffle) {
            // Clicked from a playlist that is already active
            updateShuffledQueue()
        }
        
        isQueueFinished = false
        settings.lastPlayedSongId = song.id
        
        startStatsTracking()
        // Ensure currentShufflePosition is updated
        if (isShuffle && (shuffledIndices.size != activePlaylist.size)) {
            updateShuffledQueue()
        } else if (isShuffle && shuffledIndices.isNotEmpty()) {
            val idx = activePlaylist.indexOfFirst { it.id == song.id }
            if (idx != -1) {
                if (fromQueue) {
                    val posInShuffle = shuffledIndices.indexOf(idx)
                    if (posInShuffle != -1 && posInShuffle > currentShufflePosition) {
                        val mutableShuffle = shuffledIndices.toMutableList()
                        mutableShuffle.removeAt(posInShuffle)
                        currentShufflePosition++
                        mutableShuffle.add(currentShufflePosition, idx)
                        shuffledIndices = mutableShuffle
                    } else {
                        currentShufflePosition = posInShuffle
                    }
                } else {
                    currentShufflePosition = shuffledIndices.indexOf(idx)
                }
            }
        }

        // The user's "Play next" songs survive the pick: they play right after the picked song.
        if (carriedQueue.isNotEmpty()) carryQueueBehind(song, carriedQueue)

        // The song that just started is no longer waiting in the "Play next" queue.
        onSongBecameCurrent(song.id)

        // Start service as foreground when playing begins
        Intent(context, MusicService::class.java).also { intent ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
        
        if (musicService != null) {
            musicService?.playSong(song, startPlaying = startPlayback)
        } else {
            pendingPlaySong = song
            pendingPlaySongStartPlayback = startPlayback
        }
        
        // Record stat: New Play
        updatePlaybackStats("SONG", "SONG_${song.id}", incrementCount = true)

        savePlaybackState(wasPlaying = startPlayback)
    }

    /** True when at least one switch that needs live audio data is on. */
    private fun visualizerConfigured(): Boolean =
        isMiniPlayerVisualizerEnabled || isFullPlayerVisualizerEnabled || isCoverGlowEnabled

    /**
     * True while something on screen is drawing the audio data right now. This only decides
     * whether the captured data is used. It must NOT decide whether the Visualizer effect
     * exists: creating or releasing an effect on a playing session makes the audio server
     * rebuild the track's effect chain, which was heard as a stutter on every app open / exit /
     * screen off / screen on (AUDIO UNDERRUN right after each "UI visible=" line in the log).
     */
    private fun visualizerWanted(): Boolean =
        isUiVisible && (
            isMiniPlayerVisualizerEnabled ||
                (isFullPlayerOpen && (isFullPlayerVisualizerEnabled || isCoverGlowEnabled))
            )

    /**
     * True only while WardioMainActivity is started (on screen). The visualizer bars and the cover
     * glow are drawn nowhere else, so while false the captured data is ignored. The effect stays
     * attached to the session (see [visualizerWanted]).
     */
    @Volatile
    private var isUiVisible = false

    fun setUiVisible(visible: Boolean) {
        if (isUiVisible == visible) return
        isUiVisible = visible
        PlaybackLog.log("UI visible=$visible")
        if (visible) {
            if (isPlaying) startVisualizer()
        } else {
            stopVisualizer()
        }
    }

    /** True while the full-player screen is expanded (set by WardioMainActivity). */
    @Volatile
    private var isFullPlayerOpen = false

    /**
     * The full-player strip and the cover glow need the Visualizer only while the full player is
     * open (see [visualizerWanted]). With the mini-player strip on, the effect already follows the
     * UI visibility alone, and with both full-player consumers off nothing depends on this screen,
     * so in those cases opening / closing the player must not touch the effect.
     */
    fun setFullPlayerOpen(open: Boolean) {
        if (isFullPlayerOpen == open) return
        isFullPlayerOpen = open
        PlaybackLog.log("Full player open=$open")
        if (isMiniPlayerVisualizerEnabled) return
        if (!isFullPlayerVisualizerEnabled && !isCoverGlowEnabled) return
        if (open) {
            if (isPlaying) startVisualizer()
        } else {
            stopVisualizer()
        }
    }

    /**
     * Makes sure the Visualizer is attached to the current session, and starts or stops using its
     * data. Safe to call often: an effect already attached to this session is left untouched.
     * It is attached as soon as the song is ready (even with the UI hidden), so that opening the
     * app or turning the screen on later never has to create it in the middle of a song.
     */
    fun startVisualizer() {
        if (!visualizerConfigured()) {
            releaseVisualizer()
            return
        }

        // Check permission before starting
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return
        }

        val sessionId = musicService?.getAudioSessionId() ?: 0
        if (sessionId == 0) return

        val alive = try { visualizer?.enabled == true } catch (_: Exception) { false }
        if (!alive || visualizerSessionId != sessionId) attachVisualizer(sessionId)

        isVisualizerFeeding = visualizerWanted()
        if (!isVisualizerFeeding) clearVisualizerData()
    }

    private fun attachVisualizer(sessionId: Int) {
        releaseVisualizer()

        // The new effect is kept in a local until it is fully set up. It used to be created inside
        // `visualizer = Visualizer(...).apply { ... }`, so when captureSize / the listener /
        // `enabled` threw, the freshly created native effect was never assigned anywhere and never
        // released (it holds an audio-effect slot until the finalizer runs), while `visualizer`
        // kept pointing at the old, already-released instance.
        var created: Visualizer? = null
        try {
            val fresh = Visualizer(sessionId)
            created = fresh
            fresh.apply {
                captureSize = Visualizer.getCaptureSizeRange()[1]
                setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, data: ByteArray?, samplingRate: Int) {}
                    override fun onFftDataCapture(v: Visualizer?, data: ByteArray?, samplingRate: Int) {
                        if (data == null || !isVisualizerFeeding) return
                        updateCoverGlowEnergy(data)
                        val nowNs = System.nanoTime()
                        if (nowNs - barsLastPublishNs < BARS_PUBLISH_INTERVAL_NS) return
                        barsLastPublishNs = nowNs
                        val barCount = 48
                        val newMagnitudes = FloatArray(barCount)
                        
                        // Spreading frequency capture across a wider range
                        for (i in 0 until barCount) {
                            val index = 2 + (i * 4) // Skip DC/Nyquist and sample every 2nd frequency
                            if (index + 1 >= data.size) break
                            
                            val real = data[index].toInt()
                            val imag = data[index + 1].toInt()
                            val magnitude = Math.sqrt((real * real + imag * imag).toDouble()).toFloat()
                            
                            // Normalize with a much lower divisor (32f) for maximum "growth"
                            val normalized = (magnitude / 32f).coerceIn(0.1f, 1.2f)
                            
                            // Exponential Moving Average (EMA) smoothing
                            newMagnitudes[i] = lastMagnitudes[i] + smoothingFactor * (normalized - lastMagnitudes[i])
                        }
                        
                        lastMagnitudes = newMagnitudes
                        _visualizerData.value = newMagnitudes
                    }
                }, Visualizer.getMaxCaptureRate(), false, true)
                enabled = true
                PlaybackLog.log(
                    "visualizer started: session=$sessionId captureSize=$captureSize " +
                        "maxRate=${Visualizer.getMaxCaptureRate()}mHz"
                )
            }
            visualizer = fresh
            visualizerSessionId = sessionId
        } catch (e: Exception) {
            e.printStackTrace()
            try { created?.release() } catch (_: Exception) {}
            PlaybackLog.log("visualizer start FAILED: session=$sessionId ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** Stops drawing the audio data (pause, UI hidden). The effect stays attached. */
    fun stopVisualizer() {
        isVisualizerFeeding = false
        clearVisualizerData()
    }

    /** Removes the effect: all consumers switched off, the session changed, or the service ends. */
    fun releaseVisualizer() {
        // Cleared first, and each call guarded: `enabled = false` throws IllegalStateException on an
        // instance that was already released, which used to skip release() / the reset below and
        // propagate to the caller.
        val v = visualizer
        visualizer = null
        visualizerSessionId = 0
        if (v != null) {
            try { v.enabled = false } catch (_: Exception) {}
            try { v.release() } catch (_: Exception) {}
            PlaybackLog.log("visualizer released")
        }
        stopVisualizer()
    }

    private fun clearVisualizerData() {
        val resetData = FloatArray(48) { 0.1f }
        lastMagnitudes = resetData
        _visualizerData.value = resetData
        // The glow falls back to its resting level when capture is not being used.
        resetCoverGlowState()
    }

    fun toggleFullPlayerVisualizer() {
        isFullPlayerVisualizerEnabled = !isFullPlayerVisualizerEnabled
        settings.isFullPlayerVisualizerEnabled = isFullPlayerVisualizerEnabled
        startVisualizer()
    }

    fun toggleMiniPlayerVisualizer() {
        isMiniPlayerVisualizerEnabled = !isMiniPlayerVisualizerEnabled
        settings.isMiniPlayerVisualizerEnabled = isMiniPlayerVisualizerEnabled
        startVisualizer()
    }

    @JvmName("applyCoverGlowEnabled")
    fun setCoverGlowEnabled(enabled: Boolean) {
        isCoverGlowEnabled = enabled
        settings.isCoverGlowEnabled = enabled
        startVisualizer()
    }

    /**
     * Shuffles [indices] into a randomized order that also spreads out
     * consecutive songs by the same artist/album, so shuffle doesn't feel
     * like it's repeating the same artist back-to-back. Falls back to a
     * plain random shuffle if there aren't enough distinct artists to
     * meaningfully declump (e.g. a single-artist playlist).
     */
    private fun smartShuffle(indices: List<Int>): List<Int> {
        if (indices.size <= 2) return indices.shuffled()

        // Group indices by artist (album as a secondary key) and shuffle each group.
        val groups = indices
            .groupBy { activePlaylist[it].artist to activePlaylist[it].album }
            .values
            .map { it.shuffled().toMutableList() }
            .shuffled()
            .toMutableList()

        val result = mutableListOf<Int>()
        val minGap = 2 // minimum number of other songs between two picks from the same group

        while (result.isNotEmpty() || groups.isNotEmpty()) {
            if (groups.isEmpty()) break

            // Prefer a group whose last-placed item is far enough back; otherwise
            // just take the largest remaining group to avoid getting stuck.
            var pickIdx = groups.indexOfFirst { group ->
                val idx = group.first()
                val lastPos = result.indexOfLast { placed ->
                    activePlaylist[placed].artist == activePlaylist[idx].artist &&
                        activePlaylist[placed].album == activePlaylist[idx].album
                }
                lastPos == -1 || (result.size - lastPos) > minGap
            }
            if (pickIdx == -1) {
                pickIdx = groups.indices.maxByOrNull { groups[it].size } ?: 0
            }

            val group = groups[pickIdx]
            result.add(group.removeAt(0))
            if (group.isEmpty()) groups.removeAt(pickIdx)
        }

        return result
    }

    private fun updateShuffledQueue(keepCurrentFirst: Boolean = true) {
        if (activePlaylist.isEmpty()) return

        if (queueSections.isNotEmpty()) {
            val allIndices = mutableListOf<Int>()
            val currentIdx = activePlaylist.indexOfFirst { it.id == currentSong?.id }

            for (section in queueSections) {
                val sectionEnd = minOf(section.startIndex + section.count, activePlaylist.size)
                if (section.startIndex >= activePlaylist.size) continue
                val indices = (section.startIndex until sectionEnd).toList()
                allIndices.addAll(smartShuffle(indices))
            }

            if (keepCurrentFirst && currentIdx != -1) {
                val pos = allIndices.indexOf(currentIdx)
                if (pos > 0) {
                    allIndices.removeAt(pos)
                    allIndices.add(0, currentIdx)
                }
            }
            currentShufflePosition = 0
            shuffledIndices = allIndices
            queueRevision++
        } else {
            val currentIdx = activePlaylist.indexOfFirst { it.id == currentSong?.id }

            val allIndices = if (keepCurrentFirst && currentIdx != -1) {
                val rest = activePlaylist.indices.filter { it != currentIdx }
                val shuffledRest = smartShuffle(rest).toMutableList()
                shuffledRest.add(0, currentIdx)
                shuffledRest
            } else {
                smartShuffle(activePlaylist.indices.toList()).toMutableList()
            }

            currentShufflePosition = 0
            shuffledIndices = allIndices
            queueRevision++
        }
    }

    /**
     * Re-aligns [currentShufflePosition] with where the playing song really sits in
     * [shuffledIndices].
     *
     * [currentShufflePosition] is a plain position inside the shuffled order, so every edit of
     * that order that adds/removes an entry *before* the playing song silently shifts the song
     * one slot while the stored position stays put. The pointer then lands one entry too far
     * and "next" jumps over the song that was just queued (and plays a random one instead).
     * Call this after any edit of [shuffledIndices] that does not rebuild it from scratch.
     */
    private fun resyncShufflePosition() {
        if (!isShuffle || shuffledIndices.isEmpty()) return
        val curId = currentSong?.id ?: return
        val curIdx = activePlaylist.indexOfFirst { it.id == curId }
        if (curIdx == -1) return
        val pos = shuffledIndices.indexOf(curIdx)
        if (pos != -1) currentShufflePosition = pos
    }

    /**
     * Puts [songId] right after the playing song in the shuffled order.
     *
     * [shuffleIdsBefore] is the shuffled order captured as song ids *before* [activePlaylist]
     * was rearranged. Working on ids (not raw indices) keeps this correct however the playlist
     * array was just moved around, and it also covers the case where the song was already at
     * its target slot in the array (nothing moved, but the shuffled order still has to change).
     */
    private fun placeSongNextInShuffle(shuffleIdsBefore: List<Long>, songId: Long, currentId: Long, skip: Int = 0) {
        val ids = shuffleIdsBefore.toMutableList()
        ids.remove(songId)
        val curPos = ids.indexOf(currentId)
        val insertAt = if (curPos != -1) (curPos + 1 + skip).coerceAtMost(ids.size) else (currentShufflePosition + 1).coerceIn(0, ids.size)
        ids.add(insertAt, songId)

        val indexById = HashMap<Long, Int>(activePlaylist.size * 2)
        activePlaylist.forEachIndexed { i, s -> indexById[s.id] = i }
        val rebuilt = ids.mapNotNull { indexById[it] }

        if (rebuilt.size == activePlaylist.size && rebuilt.toSet().size == rebuilt.size) {
            shuffledIndices = rebuilt
            resyncShufflePosition()
        } else {
            // Duplicate/missing ids: fall back to a fresh shuffled order rather than a corrupt one.
            updateShuffledQueue()
        }
    }


    fun playNextFromService(isNaturalEnd: Boolean = false, startPlayback: Boolean = true, songFailed: Boolean = false) {
        if (activePlaylist.isEmpty()) return
        // Sleep timer: a song just finished on its own — it may be the one we were waiting for.
        if (isNaturalEnd && onSleepTrackFinished(countAsPlayed = !songFailed)) return
        if (frontQueueInsertCount > 0) {
            frontQueueInsertCount--
        }
        
        if (repeatMode == 1) { // Repeat One
            if (startPlayback) {
                currentSong?.let { play(it) }
            }
            return
        }

        val advance = if (isTransitioning) 2 else 1

        val nextSong = if (isShuffle) {
            if (shuffledIndices.size != activePlaylist.size) {
                updateShuffledQueue()
            }
            val nextPos = (currentShufflePosition + advance)
            if (nextPos >= shuffledIndices.size) {
                if (repeatMode == 2) { // Repeat All
                    // End of the shuffled cycle: generate a fresh shuffled order
                    // for the next lap instead of replaying the same sequence.
                    val lastPlayedIdx = shuffledIndices.getOrNull(shuffledIndices.size - 1)
                    updateShuffledQueue(keepCurrentFirst = false)
                    // Avoid picking the same song that just finished as the very next one.
                    if (shuffledIndices.size > 1 && shuffledIndices.first() == lastPlayedIdx) {
                        val mutable = shuffledIndices.toMutableList()
                        val swapWith = (1 until mutable.size).random()
                        val tmp = mutable[0]
                        mutable[0] = mutable[swapWith]
                        mutable[swapWith] = tmp
                        shuffledIndices = mutable
                    }
                    currentShufflePosition = 0
                    activePlaylist[shuffledIndices[0]]
                } else {
                    if (!isNaturalEnd) return
                    // Natural end of queue: show Play icon and reset progress
                    isPlaying = false
                    isQueueFinished = true
                    playbackStateSaver.clear()
                    musicService?.resetPlayerProgress()
                    return
                }
            } else {
                currentShufflePosition = nextPos
                activePlaylist[shuffledIndices[currentShufflePosition]]
            }
        } else {
            val currentIndex = activePlaylist.indexOfFirst { it.id == currentSong?.id }
            val targetIndex = if (currentIndex != -1) currentIndex + advance else -1
            if (targetIndex != -1 && targetIndex < activePlaylist.size) {
                activePlaylist[targetIndex]
            } else if (repeatMode == 2) { // Repeat All
                activePlaylist[0]
            } else {
                if (!isNaturalEnd) return
                // Natural end of queue: show Play icon and reset progress
                isPlaying = false
                isQueueFinished = true
                playbackStateSaver.clear()
                musicService?.resetPlayerProgress()
                return
            }
        }

        play(nextSong, startPlayback = startPlayback)
    }

    fun playPreviousFromService(startPlayback: Boolean = true) {
        if (activePlaylist.isEmpty()) return
        
        // Spotify-style: if > 3s into song, restart it; otherwise go to previous
        val currentPos = musicService?.currentPosition() ?: 0
        if (currentPos > 3000) {
            musicService?.seekTo(0)
            return
        }
        
        val prevSong = if (isShuffle) {
            if (shuffledIndices.size != activePlaylist.size) {
                updateShuffledQueue()
            }
            currentShufflePosition = if (currentShufflePosition > 0) currentShufflePosition - 1 else shuffledIndices.size - 1
            activePlaylist[shuffledIndices[currentShufflePosition]]
        } else {
            val currentIndex = activePlaylist.indexOfFirst { it.id == currentSong?.id }
            if (currentIndex > 0) {
                activePlaylist[currentIndex - 1]
            } else {
                return
            }
        }
        play(prevSong, startPlayback = startPlayback)
    }

    fun getNextSong(): Song? {
        if (activePlaylist.isEmpty() || currentSong == null) return null
        if (repeatMode == 1) return currentSong

        return if (isShuffle) {
            if (shuffledIndices.size != activePlaylist.size) {
                updateShuffledQueue()
            }
            val nextPos = (currentShufflePosition + 1)
            if (nextPos >= shuffledIndices.size) {
                if (repeatMode == 2) activePlaylist[shuffledIndices[0]] else null
            } else {
                activePlaylist[shuffledIndices[nextPos]]
            }
        } else {
            val currentIndex = activePlaylist.indexOfFirst { it.id == currentSong?.id }
            if (currentIndex != -1 && currentIndex < activePlaylist.size - 1) {
                activePlaylist[currentIndex + 1]
            } else if (repeatMode == 2) {
                activePlaylist[0]
            } else {
                null
            }
        }
    }

    /** Called after a metadata edit — updates currentSong and queue without changing isPlaying */
    fun updateSongMetadata(song: Song) {
        if (currentSong?.id == song.id) {
            currentSong = song
        }
        
        // Update the song in the active playlist (queue)
        val newList = activePlaylist.map { 
            if (it.id == song.id) song else it 
        }
        if (newList != activePlaylist) {
            activePlaylist = newList
        }
    }

    fun updateLyrics(lyrics: String?) {
        Log.i("PlaybackManager", "Updating lyrics. Length: ${lyrics?.length ?: 0}")
        currentLyrics = lyrics
    }

    fun clearLyrics() {
        Log.i("PlaybackManager", "Clearing lyrics")
        currentLyrics = null
    }

    /** Called by MusicService after a crossfade completes — updates state without re-triggering playSong */
    fun updateCurrentSongState(song: Song) {
        currentSong = song
        isPlaying = true
        startVisualizer()
        // Sync shuffle position if needed
        if (isShuffle && shuffledIndices.isNotEmpty()) {
            val idx = activePlaylist.indexOfFirst { it.id == song.id }
            if (idx != -1) {
                currentShufflePosition = shuffledIndices.indexOf(idx)
            }
        }
        
        onSongBecameCurrent(song.id)

        // Record stat: New Play (Automatic/Crossfade)
        updatePlaybackStats("SONG", "SONG_${song.id}", incrementCount = true)
    }

    fun pause() {
        savePlaybackState(wasPlaying = false)
        flushPendingStats()
        isPlaying = false
        musicService?.pause()
        stopStatsTracking()
    }

    fun resume() {
        if (isQueueFinished && activePlaylist.isNotEmpty()) {
            isQueueFinished = false
            val firstSong = if (isShuffle) {
                updateShuffledQueue(keepCurrentFirst = false)
                activePlaylist[shuffledIndices[0]]
            } else {
                activePlaylist[0]
            }
            play(firstSong)
            return
        }
        isPlaying = true
        musicService?.resume()
        startStatsTracking()
    }

    fun stop() {
        resetSleepState()
        flushPendingStats()
        isPlaying = false
        musicService?.stopSelf()
        stopStatsTracking()
    }

    fun stopAndClearQueue() {
        stop()
        activePlaylist = emptyList()
        activePlaylistId = null
        activePlaylistName = null
        activeCategory = null
        currentSong = null
        resetQueueCounts()
        playbackStateSaver.clear()
        settings.activeCategory = ""
    }

    private fun startStatsTracking() {
        if (statsJob != null) return
        statsJob = managerScope.launch {
            while (isActive) {
                delay(1000)
                val now = System.currentTimeMillis()
                if (!isSameDay(now, settings.lastStatsResetTimestamp)) {
                    pendingStatsTimeMs = 0
                    dailyListeningTime = 0
                    settings.dailyListeningTime = 0
                    settings.lastStatsResetTimestamp = now
                } else {
                    pendingStatsTimeMs += 1000
                    dailyListeningTime += 1000
                    settings.dailyListeningTime = dailyListeningTime
                }
            }
        }
    }

    private fun flushPendingStats() {
        if (pendingStatsTimeMs == 0L) return
        val song = currentSong
        if (song != null) {
            updatePlaybackStats("SONG", "SONG_${song.id}", timeMs = pendingStatsTimeMs)
            if (song.artist.isNotBlank() && song.artist != "<unknown>") {
                updatePlaybackStats("ARTIST", "ARTIST_${song.artist}", timeMs = pendingStatsTimeMs)
            }
        }
        val pId = activePlaylistId
        if (pId != null && pId != -1L) {
            updatePlaybackStats("PLAYLIST", "PLAYLIST_$pId", timeMs = pendingStatsTimeMs)
        }
        pendingStatsTimeMs = 0
    }

    private fun stopStatsTracking() {
        statsJob?.cancel()
        statsJob = null
    }

    private fun updatePlaybackStats(type: String, id: String, timeMs: Long = 0, incrementCount: Boolean = false) {
        managerScope.launch(Dispatchers.IO) {
            try {
                val db = com.mwmods.wardio.data.MusicDatabase.getDatabase(context)
                val dao = db.playbackStatsDao()
                val existing = dao.getStatsById(id)
                if (existing != null) {
                    dao.insertStats(existing.copy(
                        playCount = if (incrementCount) existing.playCount + 1 else existing.playCount,
                        totalTimeMs = existing.totalTimeMs + timeMs,
                        lastPlayed = System.currentTimeMillis()
                    ))
                } else {
                    dao.insertStats(com.mwmods.wardio.data.PlaybackStats(
                        id = id,
                        type = type,
                        playCount = if (incrementCount) 1 else 0,
                        totalTimeMs = timeMs
                    ))
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun isSameDay(t1: Long, t2: Long): Boolean {
        if (t2 == 0L) return false
        val cal1 = Calendar.getInstance().apply { timeInMillis = t1 }
        val cal2 = Calendar.getInstance().apply { timeInMillis = t2 }
        return cal1.get(Calendar.YEAR) == cal2.get(Calendar.YEAR) &&
               cal1.get(Calendar.DAY_OF_YEAR) == cal2.get(Calendar.DAY_OF_YEAR)
    }

    fun setSortSettings(option: String, ascending: Boolean) {
        sortOption = option
        isSortAscending = ascending
        settings.sortOption = option
        settings.isSortAscending = ascending
        
        resortActivePlaylist()
    }

    fun resortActivePlaylist() {
        if (activePlaylist.isNotEmpty()) {
            activePlaylist = getSortedList(activePlaylist)
            if (isShuffle) {
                updateShuffledQueue()
            }
        }
    }

    fun getSortedList(list: List<Song>, option: String = sortOption, ascending: Boolean = isSortAscending, caseSensitive: Boolean = false): List<Song> {
        val comparator = when (option) {
            "ALPHABETICAL" -> if (caseSensitive) compareBy<Song> { it.title } else compareBy<Song> { it.title.lowercase(java.util.Locale.getDefault()) }
            "ARTIST" -> if (caseSensitive) compareBy<Song> { it.artist } else compareBy<Song> { it.artist.lowercase(java.util.Locale.getDefault()) }
            "DURATION" -> compareBy<Song> { it.duration }
            "DATE_ADDED" -> compareBy<Song> { it.dateAdded }
            "TRACK_NUMBER" -> compareBy<Song> { it.trackNumber }
            else -> if (caseSensitive) compareBy<Song> { it.title } else compareBy<Song> { it.title.lowercase(java.util.Locale.getDefault()) }
        }
        
        return if (ascending) {
            list.sortedWith(comparator)
        } else {
            list.sortedWith(comparator.reversed())
        }
    }

    fun toggleShuffle() {
        // The "Play next" queue survives the switch. The songs in it, in the order they will
        // really play, are read before the mode changes and put right behind the playing song
        // again once the new play order exists.
        val queued = getQueuedAhead()
        isShuffle = !isShuffle

        val pId = activePlaylistId
        if (pId != null) {
            settings.setPlaylistShuffle(pId, isShuffle)
        }
        settings.isShuffle = isShuffle

        if (queued.isNotEmpty()) {
            val keep = queued.mapTo(HashSet()) { it.id }
            queuedAheadIds.removeAll { it !in keep }
        }

        if (isShuffle) {
            updateShuffledQueue()
            if (queuedAheadIds.isNotEmpty()) {
                // The freshly shuffled order is where the queued songs would be without the queue.
                queueHomeShuffle = idsInShuffledOrder()
                queueDisplacedIds.addAll(queuedAheadIds)
                placeQueuedRightAfterCurrentInShuffle(queued)
            }
        } else {
            queueHomeShuffle = null
            placeQueuedRightAfterCurrentInList(queued)
        }
        recomputeFrontQueueBlock()
        queueRevision++

        _refreshNotification.tryEmit(Unit)
    }

    fun toggleCrossfade() {
        isCrossfade = !isCrossfade
        settings.isCrossfade = isCrossfade
        // Turning Crossfade on turns Automix off: only one transition style at a time.
        if (isCrossfade && isAutomix) {
            isAutomix = false
            settings.isAutomix = false
        }
    }

    fun toggleAutomix() {
        isAutomix = !isAutomix
        settings.isAutomix = isAutomix
        // Turning Automix on turns Crossfade off: only one transition style at a time.
        if (isAutomix && isCrossfade) {
            isCrossfade = false
            settings.isCrossfade = false
        }
    }

    fun toggleRepeatMode() {
        repeatMode = (repeatMode + 1) % 3
        settings.repeatMode = repeatMode
    }

    fun getEqNumberOfBands(): Short =
        try { musicService?.equalizer?.numberOfBands ?: 0 } catch (e: IllegalStateException) { 0 }
    fun getEqBandLevelRange(): ShortArray? =
        try { musicService?.equalizer?.bandLevelRange } catch (e: IllegalStateException) { null }
    // Defensive try/catch kept as a second line of defense: setupAudioFx() releases and
    // rebuilds this Equalizer instance on Dispatchers.IO on every track change, so the
    // object can briefly be mid-release/mid-construction (an "uninitialized AudioEffect")
    // even between this null-check and the getCenterFreq() call. The primary fix is that
    // Compose reads center freqs from the cached eqCenterFreqs list below instead of
    // calling this live on every recomposition.
    fun getEqCenterFreq(band: Short): Int =
        try { musicService?.equalizer?.getCenterFreq(band) ?: 0 } catch (e: IllegalStateException) { 0 }
    fun getEqBandLevel(band: Short): Short =
        try { musicService?.equalizer?.getBandLevel(band) ?: 0 } catch (e: IllegalStateException) { 0 }

    // Cached center frequencies, refreshed only in refreshEqState() rather than read live
    // from the Equalizer on every Compose recomposition (see getEqCenterFreq's doc above
    // for why a live read is unsafe during a track change).
    var eqCenterFreqs: List<Int> by mutableStateOf(emptyList())

    fun refreshEqState() {
        // numberOfBands/bandLevelRange hit the same underlying AudioEffect.getParameter()
        // as getCenterFreq/getBandLevel, so they're just as vulnerable to the Equalizer
        // instance being mid-release/mid-construction during a concurrent track change
        // (see getEqCenterFreq's doc above). Guard them the same way instead of leaving
        // this one call unprotected while everything downstream of it is.
        eqBandsCount = try { musicService?.equalizer?.numberOfBands ?: 0 } catch (e: IllegalStateException) { 0 }
        eqBandsRange = try { musicService?.equalizer?.bandLevelRange } catch (e: IllegalStateException) { null }
        // Re-read actual band levels from the device's equalizer rather than trusting
        // whatever was last computed locally — on some devices/OS builds a value
        // written via setBandLevel/usePreset isn't reflected by getBandLevel() until
        // a brief moment later, which otherwise leaves the sliders visually stuck
        // (usually at 0) right after tapping a preset even though playback audibly
        // changed.
        if (eqBandsCount > 0) {
            eqBandLevels = (0 until eqBandsCount).map { getEqBandLevel(it.toShort()) }
            // Center frequencies are fixed for a given numberOfBands, so it's safe (and
            // cheaper) to compute them once here rather than on every recomposition.
            eqCenterFreqs = (0 until eqBandsCount).map { getEqCenterFreq(it.toShort()) }
        } else {
            eqCenterFreqs = emptyList()
        }
    }

    fun toggleEq() {
        isEqEnabled = !isEqEnabled
        settings.isEqEnabled = isEqEnabled
        musicService?.setEqEnabled(isEqEnabled)
        if (!isEqEnabled) {
            settings.lastEqPresetName = activeEqPresetName
            settings.lastEqBandLevels = eqBandLevels.joinToString(",")
            activeEqPresetName = ""
            settings.activeEqPresetName = ""
        } else {
            val lastName = settings.lastEqPresetName
            val lastLevels = settings.lastEqBandLevels
            if (lastLevels.isNotBlank()) {
                val levelList = lastLevels.split(",").mapNotNull { it.toShortOrNull() }
                if (levelList.size == getEqNumberOfBands().toInt()) {
                    for (i in levelList.indices) {
                        musicService?.setEqBandLevel(i.toShort(), levelList[i])
                    }
                    eqBandLevels = levelList.toList()
                    settings.eqBandLevels = eqBandLevels.joinToString(",")
                }
                activeEqPresetName = lastName
                settings.activeEqPresetName = lastName
            } else {
                applyEqPreset(0)
            }
        }
    }

    fun setEqBandLevel(band: Short, level: Short) {
        musicService?.setEqBandLevel(band, level)
        val numBands = getEqNumberOfBands().toInt()
        val currentBands = eqBandLevels.toMutableList()
        if (currentBands.size != numBands) {
            currentBands.clear()
            for (i in 0 until numBands) {
                currentBands.add(getEqBandLevel(i.toShort()))
            }
        }
        if (band < currentBands.size) {
            currentBands[band.toInt()] = level
        }
        eqBandLevels = currentBands.toList()
        settings.eqBandLevels = eqBandLevels.joinToString(",")
        // A manual slider edit means we're no longer following a named preset's factory values.
        // Clear the active preset name so it stops showing as selected, and so Reset flattens
        // to zero instead of silently re-snapping back to the preset's original values.
        if (activeEqPresetName.isNotEmpty() && !isCustomPreset(activeEqPresetName)) {
            activeEqPresetName = ""
            settings.activeEqPresetName = ""
        }
    }

    fun resetEq() {
        // "Reset" should always land on a clearly-labeled state, not leave the UI on
        // "Custom" with silently-zeroed bands. Android's built-in "Normal" equalizer
        // preset is the natural reset target (flat response, same as this used to
        // hand-zero), so prefer it when the device exposes one; only fall back to
        // manually zeroing bands (with no preset selected) if it doesn't.
        val presets = getEqPresets()
        val normalIndex = presets.indexOfFirst { it.equals("Normal", ignoreCase = true) }
        if (normalIndex >= 0) {
            applyEqPreset(normalIndex.toShort())
            return
        }
        val numBands = getEqNumberOfBands()
        for (i in 0 until numBands) {
            setEqBandLevel(i.toShort(), 0)
        }
        activeEqPresetName = ""
        settings.activeEqPresetName = ""
    }

    // System presets (android.media.audiofx.Equalizer.usePreset) come first, exactly
    // as before. The built-in curated presets (Western genres + the Arabic ones ported
    // from the web version: طرب/شعبي/خليجي/عود/ناي/سماع ليلي) are appended after them —
    // they aren't device presets, so they're applied via applyBuiltInPreset() below
    // rather than Equalizer.usePreset(), but they share the same chip row and the same
    // activeEqPresetName bookkeeping as system presets and saved custom presets.
    // Last good result, returned if the Equalizer is mid-release/rebuild (setupAudioFx()
    // recreates it on every track change), so the UI never crashes on an uninitialized effect.
    @Volatile private var cachedEqPresets: List<String> = emptyList()

    fun getEqPresets(): List<String> {
        val eq = musicService?.equalizer ?: return cachedEqPresets
        return try {
            val count = eq.numberOfPresets.toInt()
            val presets = ArrayList<String>(count)
            for (i in 0 until count) {
                presets.add(eq.getPresetName(i.toShort()) ?: "Preset $i")
            }
            cachedEqPresets = presets
            presets
        } catch (e: IllegalStateException) {
            cachedEqPresets
        } catch (e: RuntimeException) {
            cachedEqPresets
        }
    }

    /** Curated built-in presets (not device/system presets) — see BuiltInEqPresets. */
    fun getBuiltInPresetNames(): List<String> = BuiltInEqPresets.names

    fun isBuiltInPreset(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        return BuiltInEqPresets.names.contains(name)
    }

    fun applyEqPreset(presetIndex: Short) {
        if (!isEqEnabled) return
        try {
            musicService?.equalizer?.usePreset(presetIndex)
            val numBands = getEqNumberOfBands().toInt()
            val currentBands = mutableListOf<Short>()
            for (i in 0 until numBands) {
                currentBands.add(getEqBandLevel(i.toShort()))
            }
            eqBandLevels = currentBands.toList()
            settings.eqBandLevels = eqBandLevels.joinToString(",")
            // Track active preset name
            val name = musicService?.equalizer?.getPresetName(presetIndex) ?: ""
            activeEqPresetName = name
            settings.activeEqPresetName = name
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * Applies one of the curated built-in presets (BuiltInEqPresets), resampled to this
     * device's actual band count/center frequencies/level range. Unlike applyEqPreset()
     * this never calls Equalizer.usePreset() (these aren't device presets), so band
     * levels are written one by one via setBandLevel, same as applyCustomPreset().
     */
    fun applyBuiltInPreset(name: String) {
        if (!isEqEnabled) return
        val numBands = getEqNumberOfBands().toInt()
        if (numBands <= 0) return
        val centerFreqs = (0 until numBands).map { getEqCenterFreq(it.toShort()) }
        val range = getEqBandLevelRange()
        val levels = BuiltInEqPresets.levelsFor(name, centerFreqs, range) ?: return
        try {
            for (i in levels.indices) {
                musicService?.setEqBandLevel(i.toShort(), levels[i])
            }
            eqBandLevels = levels
            settings.eqBandLevels = eqBandLevels.joinToString(",")
            activeEqPresetName = name
            settings.activeEqPresetName = name
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun getSavedCustomPresets(): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        try {
            val json = org.json.JSONArray(settings.customEqPresetsJson)
            for (i in 0 until json.length()) {
                val obj = json.getJSONObject(i)
                result.add(obj.getString("name") to obj.getString("levels"))
            }
        } catch (_: Exception) {}
        return result
    }

    fun saveCustomEqPreset(name: String) {
        val levels = eqBandLevels.joinToString(",")
        val presets = try {
            org.json.JSONArray(settings.customEqPresetsJson)
        } catch (_: Exception) {
            org.json.JSONArray()
        }
        // Replace existing with same name or add new
        var found = false
        for (i in 0 until presets.length()) {
            val obj = presets.getJSONObject(i)
            if (obj.getString("name") == name) {
                obj.put("levels", levels)
                found = true
                break
            }
        }
        if (!found) {
            val entry = org.json.JSONObject()
            entry.put("name", name)
            entry.put("levels", levels)
            presets.put(entry)
        }
        settings.customEqPresetsJson = presets.toString()
        activeEqPresetName = name
        settings.activeEqPresetName = name
    }

    fun deleteCustomEqPreset(name: String) {
        val presets = try {
            org.json.JSONArray(settings.customEqPresetsJson)
        } catch (_: Exception) {
            org.json.JSONArray()
        }
        val updated = org.json.JSONArray()
        for (i in 0 until presets.length()) {
            val obj = presets.getJSONObject(i)
            if (obj.getString("name") != name) {
                updated.put(obj)
            }
        }
        settings.customEqPresetsJson = updated.toString()
        if (activeEqPresetName == name) {
            applyEqPreset(0)
        }
    }

    fun isCustomPreset(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        if (name == "Custom") return true
        return getSavedCustomPresets().any { it.first == name }
    }

    fun applyCustomPreset(name: String, levels: String) {
        val levelList = levels.split(",").mapNotNull { it.toShortOrNull() }
        if (levelList.size == getEqNumberOfBands().toInt()) {
            for (i in levelList.indices) {
                musicService?.setEqBandLevel(i.toShort(), levelList[i])
            }
            eqBandLevels = levelList.toList()
            settings.eqBandLevels = eqBandLevels.joinToString(",")
            activeEqPresetName = name
            settings.activeEqPresetName = name
        }
    }

    // Bass boost and spatial audio are software effects that run inside the player's own audio
    // pipeline (BassBoostAudioProcessor / SpatialAudioProcessor), so they sound the same on every
    // device. They no longer touch the equalizer bands or any platform audio effect.
    fun toggleBassBoost() {
        isBassBoostEnabled = !isBassBoostEnabled
        settings.isBassBoostEnabled = isBassBoostEnabled
        musicService?.applyBassBoost()
    }

    fun updateBassBoostStrength(percent: Int) {
        bassBoostStrength = percent.coerceIn(0, 100)
        settings.bassBoostStrength = bassBoostStrength
        musicService?.applyBassBoost()
    }

    fun toggleSpatialAudio() {
        isSpatialAudioEnabled = !isSpatialAudioEnabled
        settings.isSpatialAudioEnabled = isSpatialAudioEnabled
        musicService?.applySpatialAudio()
    }

    fun updateSpatialAudioStrength(percent: Int) {
        spatialAudioStrength = percent.coerceIn(0, 100)
        settings.spatialAudioStrength = spatialAudioStrength
        musicService?.applySpatialAudio()
    }

    fun updateReverbPreset(preset: Int) {
        reverbPreset = preset
        settings.reverbPreset = preset
        // Mirrors updateIrSpace below: selecting an algorithmic preset is a mode switch away
        // from the real-IR reverb, so reflect that in the observable convolutionSpace state too
        // (WardioPlayerSlot.setReverbPreset already turns the IR reverb off on the audio side —
        // this just keeps the Compose UI's chip selection in sync with it, the same asymmetry
        // fix updateIrSpace already had in the other direction).
        if (preset != 0 && convolutionSpace >= 0) {
            convolutionSpace = -1
            settings.convolutionSpace = -1
        }
        // A newly selected preset is a fresh starting point: clear any manual overrides
        // from the previous preset so the sliders reflect this preset's own defaults
        // until the user adjusts them again.
        reverbWetLevelOverride = -1f
        reverbPreDelayOverride = -1f
        reverbHighDampingOverride = -1f
        reverbLowDampingOverride = -1f
        reverbDecayMsOverride = -1
        reverbStereoWidthOverride = -1f
        settings.reverbWetLevelOverride = -1f
        settings.reverbPreDelayOverride = -1f
        settings.reverbHighDampingOverride = -1f
        settings.reverbLowDampingOverride = -1f
        settings.reverbDecayMsOverride = -1
        settings.reverbStereoWidthOverride = -1f
        musicService?.setReverbPreset(preset)
    }

    fun updateReverbWetLevel(wet: Float) {
        reverbWetLevelOverride = wet
        settings.reverbWetLevelOverride = wet
        musicService?.setReverbWetLevel(wet)
    }

    fun updateReverbDecayMs(decayMs: Int) {
        reverbDecayMsOverride = decayMs
        settings.reverbDecayMsOverride = decayMs
        musicService?.setReverbDecayMs(decayMs)
    }

    fun updateReverbPreDelay(preDelayMs: Float) {
        reverbPreDelayOverride = preDelayMs
        settings.reverbPreDelayOverride = preDelayMs
        musicService?.setReverbPreDelayMs(preDelayMs)
    }

    fun updateReverbStereoWidth(width: Float) {
        reverbStereoWidthOverride = width
        settings.reverbStereoWidthOverride = width
        musicService?.setReverbStereoWidth(width)
    }

    fun updateReverbHighDamping(damping: Float) {
        reverbHighDampingOverride = damping
        settings.reverbHighDampingOverride = damping
        musicService?.setReverbHighDamping(damping)
    }

    fun updateReverbLowDamping(damping: Float) {
        reverbLowDampingOverride = damping
        settings.reverbLowDampingOverride = damping
        musicService?.setReverbLowDamping(damping)
    }

    /** index into ReverbAudioProcessor.AVAILABLE_IR_SPACES, or -1 to turn real-IR reverb off. */
    fun updateIrSpace(index: Int) {
        convolutionSpace = index
        settings.convolutionSpace = index
        // Mirrors updateReverbPreset: selecting a real IR space is a mode switch away from the
        // algorithmic preset, so reflect that in the observable reverbPreset state too
        // (WardioPlayerSlot.setIrSpace already turns the algorithmic engine off on the audio
        // side — this just keeps the Compose UI's chip selection in sync with it).
        if (index >= 0 && reverbPreset != 0) {
            reverbPreset = 0
            settings.reverbPreset = 0
        }
        musicService?.setIrSpace(index)
    }

    fun updateIrWetLevel(wet: Float) {
        convolutionWetLevel = wet
        settings.convolutionWetLevel = wet
        musicService?.setIrWetLevel(wet)
    }

    /** true = High quality (fuller IR length), false = Low. Fixed choice — no adaptive tier system. */
    fun updateIrHighQuality(highQuality: Boolean) {
        convolutionHighQuality = highQuality
        settings.convolutionHighQuality = highQuality
        musicService?.setIrHighQuality(highQuality)
    }

    fun toggleMonoAudio() {
        isMonoAudioEnabled = !isMonoAudioEnabled
        settings.isMonoAudioEnabled = isMonoAudioEnabled
        musicService?.setMonoAudioEnabled(isMonoAudioEnabled)
    }

    fun updateBalance(balance: Float) {
        this.balance = balance
        settings.balance = balance
        musicService?.applyBalance(balance)
    }

    fun updateDynamicsPreset(preset: Int) {
        dynamicsPreset = preset
        settings.dynamicsPreset = preset
        musicService?.setDynamicsPreset(preset)
    }

    fun toggleLoudness() {
        isLoudnessEnabled = !isLoudnessEnabled
        settings.isLoudnessEnabled = isLoudnessEnabled
        if (!isLoudnessEnabled) {
            loudnessGain = 0
            settings.loudnessGain = 0
        }
        musicService?.setLoudnessEnabled(isLoudnessEnabled)
        musicService?.setLoudnessGain(loudnessGain)
    }

    fun updateLoudnessGain(gain: Int) {
        loudnessGain = gain
        settings.loudnessGain = gain
        musicService?.setLoudnessGain(gain)
    }

    // ═════════════════════════════════════════════════════════════════════
    // Sleep timer
    // ═════════════════════════════════════════════════════════════════════

    /** Starts a time-based sleep timer. Replaces any timer that is already active. */
    fun startSleepTimer(minutes: Int) {
        if (minutes <= 0) {
            cancelSleepTimer()
            return
        }
        resetSleepState()
        val totalMs = minutes * 60_000L
        sleepTotalMs = totalMs
        sleepRemainingMs = totalMs
        sleepEndAtElapsed = SystemClock.elapsedRealtime() + totalMs
        sleepState = SleepState.COUNTDOWN

        sleepJob = managerScope.launch {
            while (isActive) {
                val remaining = sleepEndAtElapsed - SystemClock.elapsedRealtime()
                if (remaining <= 0L) {
                    sleepRemainingMs = 0L
                    onSleepTimeElapsed()
                    break
                }
                sleepRemainingMs = remaining
                // Wake up exactly when the displayed second changes.
                val untilNextSecond = remaining % 1000L
                delay(if (untilNextSecond == 0L) 1000L else untilNextSecond)
            }
        }
        showSleepToast(
            R.string.sleep_toast_time_set,
            formatSleepMinutes(minutes, context.getString(R.string.timer_minutes_unit))
        )
    }

    /** Stops playback once [count] songs have finished playing (1 = end of the current song). */
    fun startSleepAfterTracks(count: Int) {
        val n = count.coerceIn(1, MAX_SLEEP_TRACKS)
        resetSleepState()
        sleepTracksRemaining = n
        sleepState = SleepState.TRACKS
        if (n == 1) showSleepToast(R.string.sleep_toast_end_of_song)
        else showSleepToast(R.string.sleep_toast_songs_set, n)
    }

    fun cancelSleepTimer(showToast: Boolean = true) {
        val wasActive = sleepState != SleepState.OFF
        resetSleepState()
        if (wasActive && showToast) showSleepToast(R.string.sleep_toast_cancelled)
    }

    fun updateSleepWaitForTrackEnd(enabled: Boolean) {
        sleepWaitForTrackEnd = enabled
        settings.sleepWaitForTrackEnd = enabled
    }

    fun updateSleepFadeOut(enabled: Boolean) {
        sleepFadeOut = enabled
        settings.sleepFadeOut = enabled
    }

    private fun resetSleepState() {
        sleepJob?.cancel()
        sleepJob = null
        sleepState = SleepState.OFF
        sleepRemainingMs = 0L
        sleepTotalMs = 0L
        sleepTracksRemaining = 0
    }

    /** The countdown reached zero. */
    private fun onSleepTimeElapsed() {
        if (sleepWaitForTrackEnd && isPlaying) {
            // Don't cut the song in the middle: keep playing and stop when it ends
            // (see onSleepTrackFinished).
            sleepJob?.cancel()
            sleepJob = null
            sleepRemainingMs = 0L
            sleepState = SleepState.WAITING_FOR_TRACK_END
            showSleepToast(R.string.sleep_waiting_for_song_end)
        } else {
            stopForSleep(songAlreadyEnded = false)
        }
    }

    /**
     * Crossfade must not start while the sleep timer wants playback to stop at the end of the
     * song that is playing right now — the song has to reach its real end for that to work.
     */
    fun sleepBlocksCrossfade(): Boolean =
        sleepState == SleepState.WAITING_FOR_TRACK_END ||
            (sleepState == SleepState.TRACKS && sleepTracksRemaining <= 1)

    /**
     * Called whenever a song has finished on its own: from [playNextFromService] on a natural end,
     * and by MusicService when a crossfade has handed over to the next song.
     *
     * [countAsPlayed] is false when the song was skipped because of an error: it does not use up
     * one of the songs of a song-count timer (a timer that is waiting for the song to end still stops).
     *
     * @return true if the sleep timer stopped playback — the caller must NOT start the next song.
     */
    fun onSleepTrackFinished(fromCrossfade: Boolean = false, countAsPlayed: Boolean = true): Boolean {
        when (sleepState) {
            SleepState.WAITING_FOR_TRACK_END -> {
                stopForSleep(songAlreadyEnded = !fromCrossfade)
                return true
            }
            SleepState.TRACKS -> {
                // A song that failed to load/play (skipped on error) was not actually listened to.
                if (!countAsPlayed) return false
                sleepTracksRemaining = (sleepTracksRemaining - 1).coerceAtLeast(0)
                if (sleepTracksRemaining <= 0) {
                    stopForSleep(songAlreadyEnded = !fromCrossfade)
                    return true
                }
                // Only a heads-up when it's about to stop; the button label already shows the count.
                if (sleepTracksRemaining <= 3) {
                    showSleepToast(R.string.sleep_toast_songs_left, sleepTracksRemaining)
                }
                return false
            }
            else -> {
                // The countdown already ran out and the volume is fading right now, but the song
                // ended before the fade did: stop here instead of starting the next song.
                if (!fromCrossfade && musicService?.isSleepFading() == true) {
                    stopForSleep(songAlreadyEnded = true)
                    return true
                }
                return false
            }
        }
    }

    private fun stopForSleep(songAlreadyEnded: Boolean) {
        resetSleepState()
        val wasPlaying = songAlreadyEnded || isPlaying
        when {
            songAlreadyEnded -> {
                // The song reached its natural end, so nothing is audible any more and there is
                // nothing to fade. Rewind it and pause: pressing Play later starts it again.
                musicService?.seekTo(0)
                pause()
            }
            !isPlaying -> Unit // already paused — nothing to stop
            sleepFadeOut && musicService != null -> musicService?.fadeOutAndPause(SLEEP_FADE_OUT_MS)
            else -> pause()
        }
        if (wasPlaying) showSleepToast(R.string.sleep_toast_stopped)
    }

    private fun showSleepToast(@StringRes resId: Int, vararg args: Any) {
        try {
            Toast.makeText(context, context.getString(resId, *args), Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Log.w("PlaybackManager", "Could not show sleep timer toast", e)
        }
    }

    fun seekTo(progress: Float) {
        musicService?.let {
            val position = (progress * it.duration()).toInt()
            it.seekTo(position)
        }
    }

    fun seekToTimeMs(timeMs: Long) {
        musicService?.let {
            val duration = it.duration()
            if (duration > 0) {
                val position = timeMs.coerceIn(0L, duration.toLong()).toInt()
                it.seekTo(position)
            }
        }
    }

    fun updatePlaybackSpeed(speed: Float) {
        val safe = if (speed.isFinite()) speed.coerceIn(0.5f, 2.0f) else 1.0f
        playbackSpeed = safe
        settings.playbackSpeed = safe
        musicService?.setPlaybackParams(safe, playbackPitch)
    }

    fun updatePitch(pitch: Float) {
        val raw = if (pitch.isFinite()) pitch.coerceIn(0.5f, 2.0f) else 1.0f
        val safe = if (kotlin.math.abs(raw - 1.0f) < 0.002f) 1.0f else raw
        playbackPitch = safe
        settings.playbackPitch = safe
        val tuning432 = kotlin.math.abs(safe - (432f / 440f)) < 0.002f
        if (isTuning432 != tuning432) {
            isTuning432 = tuning432
            settings.isTuning432 = tuning432
        }
        musicService?.setPlaybackParams(playbackSpeed, safe)
    }

    fun toggleTuning432() {
        val target = if (!isTuning432) 432f / 440f else 1.0f
        updatePitch(target)
    }

    fun getProgress(): Float {
        musicService?.let {
            val duration = it.duration()
            if (duration > 0) {
                return it.currentPosition().toFloat() / duration
            }
        }
        return 0f
    }

    fun toggleFavorite(song: Song? = null, onFavoriteToggled: ((Song) -> Unit)? = null): Song? {
        val targetSong = song ?: currentSong ?: return null
        val newFavoriteStatus = !targetSong.isFavorite
        val updatedSong = targetSong.copy(isFavorite = newFavoriteStatus)
        
        if (song == null || currentSong?.id == targetSong.id) {
            currentSong = updatedSong
        }
        
        // Update the song in the active playlist too
        val newList = activePlaylist.map { 
            if (it.id == targetSong.id) updatedSong else it 
        }
        if (newList != activePlaylist) {
            activePlaylist = newList
        }
        
        // Persist to DB
        val metadataManager = MetadataManager(context)
        kotlinx.coroutines.MainScope().launch {
            metadataManager.updateFavoriteStatus(targetSong.id, newFavoriteStatus)
            _favoriteChanged.emit(targetSong.id to newFavoriteStatus)
            _refreshNotification.tryEmit(Unit)
            onFavoriteToggled?.invoke(updatedSong)
        }
        
        return updatedSong
    }

    fun updatePlayingState(playing: Boolean) {
        isPlaying = playing
    }

    /**
     * Asks the bound MusicService to close the whole app (see [MusicService.quitApp]).
     * Returns false when the service is not bound, so the caller can finish the exit itself.
     */
    fun quitService(): Boolean {
        val service = musicService ?: return false
        service.quitApp()
        return true
    }

    var isInAnyPlaylist by mutableStateOf(false)
        private set

    fun checkPlaylistStatus() {
        val songId = currentSong?.id ?: return
        kotlinx.coroutines.MainScope().launch {
            val count = com.mwmods.wardio.data.MusicDatabase.getDatabase(context).playlistDao().getPlaylistCountForSong(songId)
            isInAnyPlaylist = count > 0
        }
    }

    fun getCurrentQueue(): List<Song> {
        if (activePlaylist.isEmpty()) return emptyList()
        return if (isShuffle && shuffledIndices.size == activePlaylist.size) {
            shuffledIndices.map { activePlaylist[it] }
        } else {
            activePlaylist
        }
    }

    /**
     * Queues [song] to play right after the song playing now, behind any songs already queued
     * with "Play next" (so the queue keeps the order the songs were added in).
     * @return false when nothing was queued because [song] is the one playing right now.
     */
    fun playNext(song: Song): Boolean {
        val current = currentSong
        if (current == null || activePlaylist.isEmpty()) {
            play(song)
            return true
        }
        if (song.id == current.id) return false
        beginQueueEdit()
        // Songs already waiting in the queue: in shuffle mode the new one goes in behind them.
        val waitingBefore = getQueuedAhead().count { it.id != song.id }
        val exists = activePlaylist.any { it.id == song.id }
        if (exists) {
            reorderQueueForSong(song, moveToFront = true)
        } else {
            val currentIdx = activePlaylist.indexOfFirst { it.id == current.id }
            val insertAt = if (currentIdx != -1) (currentIdx + 1 + frontQueueInsertCount).coerceAtMost(activePlaylist.size) else activePlaylist.size
            val mutable = activePlaylist.toMutableList()
            mutable.add(insertAt, song)
            activePlaylist = mutable
            frontQueueInsertCount++

            if (isShuffle && shuffledIndices.isNotEmpty()) {
                val newIndex = activePlaylist.indexOfFirst { it.id == song.id }
                val currentPosInShuffle = shuffledIndices.indexOf(currentIdx)
                val insertPosInShuffle = if (currentPosInShuffle != -1) (currentPosInShuffle + 1 + waitingBefore).coerceAtMost(shuffledIndices.size) else shuffledIndices.size
                val mutableShuffle = shuffledIndices.toMutableList()
                for (i in mutableShuffle.indices) {
                    if (mutableShuffle[i] >= newIndex) {
                        mutableShuffle[i] = mutableShuffle[i] + 1
                    }
                }
                mutableShuffle.add(insertPosInShuffle, newIndex)
                shuffledIndices = mutableShuffle
                resyncShufflePosition()
            }
        }
        trackQueued(song.id)
        return true
    }

    fun reorderQueueForSong(song: Song, moveToFront: Boolean) {
        val current = currentSong ?: return
        if (moveToFront) {
            // Keep the shuffled order consistent with the playlist before we touch either.
            if (isShuffle && shuffledIndices.size != activePlaylist.size) updateShuffledQueue()
            // Snapshot the shuffled order as song ids: indices stop meaning the same thing
            // once the playlist array is rearranged below.
            val shuffleIdsBefore: List<Long>? =
                if (isShuffle && shuffledIndices.isNotEmpty()) shuffledIndices.map { activePlaylist[it].id } else null

            val waitingBefore = getQueuedAhead().count { it.id != song.id }
            val oldIdx = activePlaylist.indexOfFirst { it.id == song.id }
            val curIdx = activePlaylist.indexOfFirst { it.id == current.id }
            // Already sitting in the block of songs queued with "play next"? Then the array
            // is already right; moving it again would push it one slot too far.
            val alreadyQueuedAhead = curIdx != -1 && frontQueueInsertCount > 0 &&
                oldIdx in (curIdx + 1)..(curIdx + frontQueueInsertCount)

            if (!alreadyQueuedAhead) {
                activePlaylist = QueueManager.moveToFront(activePlaylist, current, song, frontQueueInsertCount)
                frontQueueInsertCount++
            }

            if (shuffleIdsBefore != null) {
                // Always, even when the array did not change: the shuffled order decides
                // what plays next, so the chosen song must be placed there explicitly.
                placeSongNextInShuffle(shuffleIdsBefore, song.id, current.id, waitingBefore)
            }
        } else {
            val oldIdx = activePlaylist.indexOfFirst { it.id == song.id }
            activePlaylist = QueueManager.moveToEnd(activePlaylist, current, song)
            val newIdx = activePlaylist.indexOfFirst { it.id == song.id }

            if (oldIdx != newIdx && isShuffle && shuffledIndices.isNotEmpty()) {
                val mutable = shuffledIndices.toMutableList()
                mutable.remove(oldIdx)
                for (i in mutable.indices) {
                    val v = mutable[i]
                    if (oldIdx < newIdx && v in (oldIdx + 1)..newIdx) {
                        mutable[i] = v - 1
                    } else if (oldIdx > newIdx && v in newIdx until oldIdx) {
                        mutable[i] = v + 1
                    }
                }
                mutable.remove(newIdx)
                mutable.add(newIdx)
                shuffledIndices = mutable
                resyncShufflePosition()
            }
        }
    }

    fun setVolume(percent: Float) {
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val volume = (percent * maxVolume).toInt()
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
    }

    /**
     * Takes [songId] out of the play queue.
     *
     * A song waiting in the "Play next" queue only leaves the queue: it goes back to the place it
     * had in the list, as in the web version. It is deleted from the list for good only when it
     * was added from outside the list, or when [deleteFromList] is set (the delete gesture of
     * the full queue list). Any other song is deleted from the list.
     */
    fun removeFromQueue(songId: Long, deleteFromList: Boolean = false) {
        val idx = activePlaylist.indexOfFirst { it.id == songId }
        if (idx == -1) return

        if (!deleteFromList && songId in queuedAheadIds && returnQueuedSongToItsPlace(songId)) return

        // A song leaving the block of "Play next" songs shrinks that block, otherwise the next
        // "Play next" would be inserted one slot too far.
        val curIdxForBlock = activePlaylist.indexOfFirst { it.id == currentSong?.id }
        if (frontQueueInsertCount > 0 && curIdxForBlock != -1 &&
            idx in (curIdxForBlock + 1)..(curIdxForBlock + frontQueueInsertCount)) {
            frontQueueInsertCount--
        }
        queuedAheadIds.remove(songId)
        queueDisplacedIds.remove(songId)
        queueRevision++

        val mutable = activePlaylist.toMutableList()
        mutable.removeAt(idx)
        activePlaylist = mutable

        if (queueSections.isNotEmpty()) {
            queueSections = queueSections.map { section ->
                val sectionEnd = section.startIndex + section.count
                var newStart = section.startIndex
                var newCount = section.count
                if (idx < section.startIndex) newStart--
                if (idx in section.startIndex until sectionEnd) newCount--
                QueuedSection(section.title, newStart, newCount)
            }
        }

        if (isShuffle && shuffledIndices.isNotEmpty()) {
            val shufMutable = shuffledIndices.toMutableList()
            val removedPos = shufMutable.indexOf(idx)
            shufMutable.remove(idx)
            for (i in shufMutable.indices) {
                if (shufMutable[i] > idx) shufMutable[i]--
            }
            shuffledIndices = shufMutable
            // An entry at or before the pointer vanished: everything after it moved up one slot.
            if (removedPos != -1 && removedPos <= currentShufflePosition) currentShufflePosition--
        }
    }

    fun moveToNextInQueue(songId: Long) {
        val song = activePlaylist.find { it.id == songId } ?: return
        val current = currentSong ?: return
        if (song.id == current.id) return
        beginQueueEdit()

        val mutable = activePlaylist.toMutableList()
        val oldIdx = mutable.indexOfFirst { it.id == songId }

        val songSection = if (queueSections.isNotEmpty()) {
            queueSections.firstOrNull { oldIdx in it.startIndex until (it.startIndex + it.count) }
        } else null

        mutable.removeAt(oldIdx)
        val currentIdx = mutable.indexOfFirst { it.id == current.id }

        var insertPos = currentIdx + 1
        if (songSection != null) {
            insertPos = insertPos.coerceIn(songSection.startIndex, songSection.startIndex + songSection.count - 1)
        }

        insertPos = insertPos.coerceIn(0, mutable.size)
        mutable.add(insertPos, song)
        activePlaylist = mutable
        val newIdx = insertPos

        // Update queueSections to reflect the new activePlaylist layout
        if (queueSections.isNotEmpty()) {
            val songSectionIdx = queueSections.indexOfFirst { oldIdx in it.startIndex until (it.startIndex + it.count) }
            queueSections = queueSections.mapIndexed { idx, section ->
                val sectionEnd = section.startIndex + section.count
                var newStart = section.startIndex
                var newCount = section.count

                if (oldIdx < section.startIndex) newStart--
                if (oldIdx in section.startIndex until sectionEnd) newCount--

                if (idx == songSectionIdx) {
                    newCount++
                    if (insertPos < newStart) newStart++
                } else {
                    if (insertPos <= newStart) newStart++
                }

                QueuedSection(section.title, newStart, newCount)
            }
        }

        if (isShuffle && shuffledIndices.isNotEmpty()) {
            val shufMutable = shuffledIndices.toMutableList()
            shufMutable.remove(oldIdx)
            for (i in shufMutable.indices) {
                val v = shufMutable[i]
                if (oldIdx < newIdx && v in (oldIdx + 1)..newIdx) {
                    shufMutable[i] = v - 1
                } else if (oldIdx > newIdx && v in newIdx until oldIdx) {
                    shufMutable[i] = v + 1
                }
            }
            val currentSongIdx = activePlaylist.indexOfFirst { it.id == current.id }
            val currentPosInShuffle = shufMutable.indexOf(currentSongIdx)
            var insertPosShuffle = (currentPosInShuffle + 1).coerceAtMost(shufMutable.size)

            if (songSection != null) {
                insertPosShuffle = insertPosShuffle.coerceIn(
                    songSection.startIndex,
                    songSection.startIndex + songSection.count
                )
            }

            insertPosShuffle = insertPosShuffle.coerceAtMost(shufMutable.size)
            shufMutable.add(insertPosShuffle, newIdx)
            shuffledIndices = shufMutable
            resyncShufflePosition()
        }
        trackQueued(songId)
    }

    // ───────────────────────────────────────────────────────────────────────────────────
    //  "Play next" queue API — used by the floating queue bubble and its sheet
    // ───────────────────────────────────────────────────────────────────────────────────

    /**
     * Songs queued with "Play next" that are still waiting, in the order they will really play
     * (shuffle included). Reads Compose state, so callers inside a composable recompose when
     * the queue changes.
     */
    fun getQueuedAhead(): List<Song> {
        @Suppress("UNUSED_VARIABLE")
        val subscribe = queueRevision
        if (queuedAheadIds.isEmpty()) return emptyList()
        val cur = currentSong ?: return emptyList()
        val curIdx = activePlaylist.indexOfFirst { it.id == cur.id }
        if (curIdx == -1) return emptyList()
        // Walk forward from the playing song only, and stop as soon as every queued song was
        // found: this runs on every progress tick while the bubble is on screen.
        val waiting = queuedAheadIds.toHashSet()
        val found = ArrayList<Song>(waiting.size)
        if (isShuffle && shuffledIndices.size == activePlaylist.size) {
            val pos = shuffledIndices.indexOf(curIdx)
            if (pos == -1) return emptyList()
            for (i in pos + 1 until shuffledIndices.size) {
                val s = activePlaylist[shuffledIndices[i]]
                if (s.id in waiting) {
                    found.add(s)
                    if (found.size == waiting.size) break
                }
            }
        } else {
            for (i in curIdx + 1 until activePlaylist.size) {
                val s = activePlaylist[i]
                if (s.id in waiting) {
                    found.add(s)
                    if (found.size == waiting.size) break
                }
            }
        }
        return found
    }

    /** Position (0-based) of [songId] in the "Play next" queue, or -1 when it is not queued. */
    fun queuePositionOf(songId: Long): Int = getQueuedAhead().indexOfFirst { it.id == songId }

    /** Songs after the current one, in play order (no wrap-around for repeat-all). */
    private fun upcomingSongs(): List<Song> {
        val cur = currentSong ?: return emptyList()
        val order = getCurrentQueue()
        val i = order.indexOfFirst { it.id == cur.id }
        return if (i == -1) emptyList() else order.subList(i + 1, order.size)
    }

    private fun trackQueued(songId: Long) {
        queuedAheadIds.remove(songId)
        queuedAheadIds.add(songId)
        queueDisplacedIds.add(songId)
        queueRevision++
    }

    /**
     * Puts the "Play next" songs in [queued] (already in the order they will play) right behind
     * [current], in the list and in the shuffled order, and makes them the queue again.
     *
     * Used when a song is picked by hand: the pick replaces the play order (another list, or the
     * same list in its original order / freshly shuffled) but must not throw away what the user
     * lined up. A queued song that is not part of the new list is added to it, exactly like
     * "Play next" does for a song coming from outside the list.
     */
    private fun carryQueueBehind(current: Song, queued: List<Song>) {
        if (queued.isEmpty() || activePlaylist.isEmpty() || queueSections.isNotEmpty()) return
        val queuedIds = queued.map { it.id }
        val queuedSet = queuedIds.toHashSet()
        val rest = activePlaylist.filter { it.id !in queuedSet }.toMutableList()
        val curPos = rest.indexOfFirst { it.id == current.id }
        if (curPos == -1) return

        if (isShuffle && shuffledIndices.size != activePlaylist.size) updateShuffledQueue()
        // The list as it is now is the "home" the queued songs go back to when they leave the queue.
        beginQueueEdit()
        // Shuffled order as song ids, read while its indices still match the list.
        val shuffleIds: List<Long>? =
            if (isShuffle && shuffledIndices.size == activePlaylist.size) idsInShuffledOrder() else null

        val byId = activePlaylist.associateBy { it.id }
        rest.addAll(curPos + 1, queued.map { byId[it.id] ?: it })
        activePlaylist = rest

        if (isShuffle) {
            val ids = shuffleIds?.filter { it !in queuedSet }?.toMutableList()
            val curAt = ids?.indexOf(current.id) ?: -1
            if (ids != null && curAt != -1) {
                ids.addAll(curAt + 1, queuedIds)
                applyShuffleIds(ids)
            } else {
                updateShuffledQueue()
            }
        }

        queuedAheadIds.clear()
        queuedIds.forEach { queuedAheadIds.add(it) }
        queueDisplacedIds.addAll(queuedSet)
        queueRevision++
    }

    /** [songId] just started playing: it stops being "queued", and entries the playlist moved past are forgotten. */
    private fun onSongBecameCurrent(songId: Long) {
        if (queuedAheadIds.isNotEmpty()) {
            queuedAheadIds.remove(songId)
            val ahead = upcomingSongs().mapTo(HashSet()) { it.id }
            queuedAheadIds.removeAll { it !in ahead }
        }
        if (queuedAheadIds.isEmpty()) clearQueueHome()
        recomputeFrontQueueBlock()
        queueRevision++
    }

    /**
     * Re-counts the block of queued songs sitting right behind the playing song. The counter used
     * to drift (jumping to another song in the list, crossfade transitions...), which made the
     * next "Play next" land several songs too far; recounting after every song change fixes that.
     */
    private fun recomputeFrontQueueBlock() {
        val curIdx = activePlaylist.indexOfFirst { it.id == currentSong?.id }
        if (queuedAheadIds.isEmpty() || curIdx == -1) {
            frontQueueInsertCount = 0
            return
        }
        val waiting = queuedAheadIds.toHashSet()
        var n = 0
        var i = curIdx + 1
        while (i < activePlaylist.size && activePlaylist[i].id in waiting) {
            n++
            i++
        }
        frontQueueInsertCount = n
    }

    /** After a restore the queued songs are exactly the block of songs right behind the current one. */
    private fun rebuildQueuedAheadFromBlock() {
        queuedAheadIds.clear()
        val curIdx = activePlaylist.indexOfFirst { it.id == currentSong?.id }
        if (curIdx != -1 && frontQueueInsertCount > 0) {
            val end = minOf(activePlaylist.size, curIdx + 1 + frontQueueInsertCount)
            for (i in curIdx + 1 until end) queuedAheadIds.add(activePlaylist[i].id)
        }
        queueRevision++
    }

    // ── Where queued songs go back to ────────────────────────────────────────────────────

    private fun clearQueueHome() {
        queueHomeOrder = null
        queueHomeShuffle = null
        queueDisplacedIds.clear()
    }

    /** The shuffled order as song ids (indices stop meaning the same thing once the list is rearranged). */
    private fun idsInShuffledOrder(): List<Long> =
        shuffledIndices.mapNotNull { activePlaylist.getOrNull(it)?.id }

    /** Remembers the order the playlist (and the shuffled order) have right now as "home". */
    private fun snapshotQueueHome() {
        queueHomeOrder = activePlaylist.map { it.id }
        queueHomeShuffle =
            if (isShuffle && shuffledIndices.size == activePlaylist.size) idsInShuffledOrder() else null
        queueDisplacedIds.clear()
    }

    /**
     * Call before a song is moved into the "Play next" queue. While the queue is empty nothing
     * is displaced, so the list as it is now is exactly what songs go back to.
     */
    private fun beginQueueEdit() {
        if (queuedAheadIds.isNotEmpty() && queueHomeOrder != null) return
        if (isShuffle && activePlaylist.isNotEmpty() && shuffledIndices.size != activePlaylist.size) {
            updateShuffledQueue()
        }
        snapshotQueueHome()
        // A queue restored from a state saved by an older version has no record of its songs' places.
        queueDisplacedIds.addAll(queuedAheadIds)
    }

    /** Rebuilds the shuffled indices from song ids; falls back to a fresh shuffle if they do not match the list. */
    private fun applyShuffleIds(ids: List<Long>) {
        val indexById = HashMap<Long, Int>(activePlaylist.size * 2)
        activePlaylist.forEachIndexed { i, s -> indexById[s.id] = i }
        val rebuilt = ids.mapNotNull { indexById[it] }
        if (rebuilt.size == activePlaylist.size && rebuilt.toSet().size == rebuilt.size) {
            shuffledIndices = rebuilt
            resyncShufflePosition()
        } else {
            updateShuffledQueue()
        }
    }

    /**
     * Takes [songId] out of the "Play next" queue and puts it back where it was in the list
     * (and in the shuffled order).
     * @return false when the song has no place to go back to (it was added from outside the
     * list): the caller then removes it for good.
     */
    private fun returnQueuedSongToItsPlace(songId: Long): Boolean {
        val home = queueHomeOrder
        if (home == null) {
            // Queue restored from an older version's state: nothing says where the song came
            // from, so it only stops being "queued" and stays where it is.
            queuedAheadIds.remove(songId)
            recomputeFrontQueueBlock()
            queueRevision++
            return true
        }
        if (songId !in home) return false

        val currentId = currentSong?.id
        // Out of the queue first: it must not count as waiting or displaced any more.
        queuedAheadIds.remove(songId)
        queueDisplacedIds.remove(songId)
        val waiting = queuedAheadIds.toHashSet()

        // Shuffled order as ids, captured before the list is rearranged.
        val shuffleBefore = if (isShuffle && shuffledIndices.size == activePlaylist.size) idsInShuffledOrder() else null

        val newIds = QueueManager.returnToHome(
            activePlaylist.map { it.id }, currentId, songId, home, queueDisplacedIds, waiting
        )
        val byId = activePlaylist.associateBy { it.id }
        val newList = newIds.mapNotNull { byId[it] }
        if (newList.size == activePlaylist.size) activePlaylist = newList

        if (shuffleBefore != null) {
            val homeShuffle = queueHomeShuffle
            val shuffleAfter = if (homeShuffle != null && songId in homeShuffle) {
                QueueManager.returnToHome(shuffleBefore, currentId, songId, homeShuffle, queueDisplacedIds, waiting)
            } else {
                shuffleBefore
            }
            // Even when the shuffled order did not change, its indices must follow the rearranged list.
            applyShuffleIds(shuffleAfter)
        }

        if (queuedAheadIds.isEmpty()) clearQueueHome()
        recomputeFrontQueueBlock()
        queueRevision++
        return true
    }

    /** Puts [queued] (already in play order) right behind the playing song in the shuffled order. */
    private fun placeQueuedRightAfterCurrentInShuffle(queued: List<Song>) {
        val curId = currentSong?.id ?: return
        if (queued.isEmpty() || activePlaylist.isEmpty() || shuffledIndices.size != activePlaylist.size) return
        val queuedIds = queued.map { it.id }
        val queuedSet = queuedIds.toHashSet()
        val ids = idsInShuffledOrder().filter { it !in queuedSet }.toMutableList()
        val curPos = ids.indexOf(curId)
        if (curPos == -1) return
        ids.addAll(curPos + 1, queuedIds)
        applyShuffleIds(ids)
    }

    /** Puts [queued] (already in play order) right behind the playing song in the playlist itself. */
    private fun placeQueuedRightAfterCurrentInList(queued: List<Song>) {
        val curId = currentSong?.id ?: return
        if (queued.isEmpty()) return
        val queuedSet = queued.mapTo(HashSet()) { it.id }
        val rest = activePlaylist.filter { it.id !in queuedSet }.toMutableList()
        val curPos = rest.indexOfFirst { it.id == curId }
        if (curPos == -1) return
        rest.addAll(curPos + 1, queued)
        if (rest.size == activePlaylist.size) activePlaylist = rest
    }

    /** After a restore: brings back the saved places of the queued songs (none for a queue saved by an older version). */
    private fun restoreQueueHome(saved: SavedPlaybackState) {
        clearQueueHome()
        if (queuedAheadIds.isEmpty() || saved.queueHomeOrder.isEmpty()) return
        queueHomeOrder = saved.queueHomeOrder
        queueHomeShuffle = if (isShuffle && saved.queueHomeShuffle.isNotEmpty()) saved.queueHomeShuffle else null
        queueDisplacedIds.addAll(saved.queueDisplacedIds)
        queueDisplacedIds.addAll(queuedAheadIds)
    }

    /** Takes every song out of the "Play next" queue. */
    fun clearQueuedAhead() {
        // Every song goes back to its own place (songs added from outside the list are removed).
        getQueuedAhead().map { it.id }.forEach { removeFromQueue(it) }
        queuedAheadIds.clear()
        clearQueueHome()
        recomputeFrontQueueBlock()
        queueRevision++
    }

    /**
     * Moves the queued song at [fromPos] to [toPos] (positions inside the "Play next" queue).
     * Only the queued songs trade places; every other song keeps its slot.
     */
    fun moveQueuedSong(fromPos: Int, toPos: Int) {
        val queued = getQueuedAhead()
        if (fromPos !in queued.indices || toPos !in queued.indices || fromPos == toPos) return
        val newOrder = queued.toMutableList().also { it.add(toPos, it.removeAt(fromPos)) }

        if (isShuffle && shuffledIndices.size == activePlaylist.size) {
            val indexById = HashMap<Long, Int>(activePlaylist.size * 2)
            activePlaylist.forEachIndexed { i, s -> indexById[s.id] = i }
            val slots = queued.map { q -> shuffledIndices.indexOf(indexById[q.id] ?: return) }
            if (slots.any { it == -1 }) return
            val mutable = shuffledIndices.toMutableList()
            newOrder.forEachIndexed { i, q -> mutable[slots[i]] = indexById[q.id] ?: return }
            shuffledIndices = mutable
            resyncShufflePosition()
        } else {
            val slots = queued.map { q -> activePlaylist.indexOfFirst { it.id == q.id } }.sorted()
            if (slots.any { it == -1 }) return
            val mutable = activePlaylist.toMutableList()
            newOrder.forEachIndexed { i, q -> mutable[slots[i]] = q }
            activePlaylist = mutable
        }
        queueRevision++
    }

    /**
     * Plays a queued song right now while the others stay queued: it is first moved to the
     * front of the queue, so the songs that were ahead of it keep waiting behind it.
     */
    fun playQueuedSong(song: Song) {
        if (queuePositionOf(song.id) == -1) return
        moveToNextInQueue(song.id)
        play(song, activePlaylist, playlistId = activePlaylistId, fromQueue = true)
    }
}

data class QueuedSection(val title: String, val startIndex: Int, val count: Int)

/** Maximum number of songs for the "stop after N songs" sleep timer. */
const val MAX_SLEEP_TRACKS = 20

/** Length of the volume fade-out before the sleep timer pauses playback. */
const val SLEEP_FADE_OUT_MS = 3000L

enum class SleepState {
    OFF,
    COUNTDOWN,
    TRACKS,
    WAITING_FOR_TRACK_END
}

/** "45 min", "1h", "1h 30min" — [minUnit] is the localized minutes suffix. */
fun formatSleepMinutes(minutes: Int, minUnit: String): String = when {
    minutes >= 60 -> {
        val h = minutes / 60
        val m = minutes % 60
        if (m == 0) "${h}h" else "${h}h ${m}${minUnit}"
    }
    else -> "$minutes $minUnit"
}

/** Remaining time as "MM:SS" or "H:MM:SS", rounded up to the next second. */
fun formatSleepRemaining(remainingMs: Long): String {
    val totalSecs = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
    val h = totalSecs / 3600
    val m = (totalSecs % 3600) / 60
    val sec = totalSecs % 60
    val mm = m.toString().padStart(2, '0')
    val ss = sec.toString().padStart(2, '0')
    return if (h > 0) "$h:$mm:$ss" else "$mm:$ss"
}
