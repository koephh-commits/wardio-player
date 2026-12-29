package com.mwmods.wardio.audio

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.mwmods.wardio.tools.PlaybackLog

/**
 * Wraps a single ExoPlayer "slot" (primary or secondary, used for crossfade) plus the custom
 * AudioProcessor chain (bass boost, spatial audio, balance, reverb, dynamics) that is attached
 * directly to that player's audio sink.
 *
 * Replaces MediaPlayer as the actual playback engine. ExoPlayer's audio pipeline runs the
 * whole processor chain in one continuous PCM stream inside DefaultAudioSink, so — unlike the
 * old MediaPlayer + android.media.audiofx.* setup — none of bass boost/spatial audio/balance/
 * reverb/dynamics depend on a per-device OEM effects implementation. They're the same on every
 * device (and, because every slot has its own copy of the chain, identical on both players
 * during a crossfade).
 */
@UnstableApi
class WardioPlayerSlot(context: Context) {

    val bassBoostProcessor = BassBoostAudioProcessor()
    val spatialProcessor = SpatialAudioProcessor()
    val balanceProcessor = BalanceAudioProcessor()
    val reverbProcessor = ReverbAudioProcessor(context)
    val dynamicsProcessor = DynamicsAudioProcessor()
    val monoProcessor = MonoAudioProcessor()
    val tailSilenceProcessor = TailSilenceProcessor()

    val player: ExoPlayer = run {
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    // Force pitch/speed changes through ExoPlayer's built-in Sonic audio
                    // processor instead of the platform AudioTrack's native playback-params
                    // path. The native path is applied directly on the OEM AudioTrack and is
                    // (a) unstable when playbackParameters is set rapidly/repeatedly, as
                    // every drag tick of the pitch slider does — producing clicks/pops — and
                    // (b) prone to silently failing on many devices specifically for
                    // pitch < 1.0 (slowed/deepened pitch), which stalls the audio renderer
                    // while ExoPlayer's own isPlaying/state still read as playing. Sonic runs
                    // in software, so behavior is identical across devices and immune to both
                    // issues. Ignore the incoming enableAudioTrackPlaybackParams (always
                    // false here) rather than passing it through.
                    .setEnableAudioTrackPlaybackParams(false)
                    // Bigger AudioTrack buffer. The default (~250 ms) is the only cushion between
                    // the DSP chain (running on ExoPlayer's playback thread) and the hardware. When
                    // the app leaves the foreground (Home button) Android moves the process to a
                    // lower scheduling group and the playback thread can be starved for a few
                    // hundred ms, which is heard as crackling / stutter. A 500 ms floor rides that
                    // out. Trade-off: sliders that act inside the processor chain (bass, spatial,
                    // reverb, balance) are heard ~250 ms later than before.
                    .setAudioTrackBufferSizeProvider(
                        DefaultAudioTrackBufferSizeProvider.Builder()
                            .setMinPcmBufferDurationUs(PCM_MIN_BUFFER_US)
                            .setMaxPcmBufferDurationUs(PCM_MAX_BUFFER_US)
                            .build()
                    )
                    // Order matters: dynamics and reverb run on the full stereo signal (the
                    // reverb's per-channel detuning needs real left/right content to sound
                    // right), mono downmix then folds the fully-processed signal down to one
                    // channel, and balance runs last. Balance must come after mono: if it ran
                    // first, the downmix would average the two balanced channels back together
                    // and the slider would stop acting as a left/right ear-level control
                    // whenever mono audio is enabled. Balance also upmixes true mono sources
                    // to stereo so they can be panned.
                    //
                    // reverbProcessor now hosts both the algorithmic room presets and the
                    // real-IR (recorded hall) engine as two modes of the same processor — see
                    // ReverbAudioProcessor's class doc — so there is only one reverb slot in
                    // this chain rather than two back-to-back processors.
                    // tailSilenceProcessor goes first: it only measures the untouched song (for
                    // Automix) and passes the audio through unchanged.
                    //
                    // bassBoostProcessor comes right after it, ahead of dynamics, so the
                    // compressor/limiter also sees (and tames) the boosted low end.
                    // spatialProcessor works on the finished stereo picture (after reverb, so the
                    // reverb tail is spatialised too) and before mono/balance: mono-downmix
                    // simply folds it away, and balance still has the last word per ear.
                    .setAudioProcessors(arrayOf(tailSilenceProcessor, bassBoostProcessor, dynamicsProcessor, reverbProcessor, spatialProcessor, monoProcessor, balanceProcessor))
                    .build()
            }
        }

        ExoPlayer.Builder(context, renderersFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus= */ false // MusicService already manages focus via AudioManager directly
            )
            // Partial wake lock while this player is playing, so the CPU is not parked or
            // aggressively throttled in the background while the DSP chain is running.
            .setWakeMode(C.WAKE_MODE_LOCAL)
            // Media3 1.11 turned "dynamic scheduling" on by default: the playback thread sleeps
            // longer between buffer refills, based on how much audio it thinks is still queued.
            // A late wake-up (app opened / left, screen off / on) then empties the AudioTrack and
            // is heard as a stutter. Back to the fixed short interval used before 1.11: a few
            // more CPU wake-ups, but the buffer stays full.
            .experimentalSetDynamicSchedulingEnabled(false)
            .build()
    }

    fun setMedia(uri: android.net.Uri) {
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
    }

    fun setBalance(balance: Float) {
        balanceProcessor.setBalance(balance)
    }

    /** Software bass boost. [strengthPercent] is 0..100. */
    fun setBassBoost(enabled: Boolean, strengthPercent: Int) {
        bassBoostProcessor.setBassBoost(enabled, strengthPercent / 100f)
    }

    /** Software spatial audio. [strengthPercent] is 0..100. */
    fun setSpatialAudio(enabled: Boolean, strengthPercent: Int) {
        spatialProcessor.setSpatial(enabled, strengthPercent / 100f)
    }

    fun setReverbPreset(preset: Int) {
        // setPreset itself turns off the real-IR engine when preset != 0 (see
        // ReverbAudioProcessor.setPreset), so the two modes are never both wet at once.
        reverbProcessor.setPreset(preset)
    }

    /** index into ReverbAudioProcessor.AVAILABLE_IR_SPACES, or -1 to turn real-IR reverb off. */
    fun setIrSpace(index: Int) {
        // setIrSpace itself turns off the algorithmic preset when index >= 0 (see
        // ReverbAudioProcessor.setIrSpace), so the two modes are never both wet at once.
        reverbProcessor.setIrSpace(index)
    }

    fun setIrWetLevel(wet: Float) {
        reverbProcessor.setIrWetLevel(wet)
    }

    /** true = High quality (full IR length), false = Low (shorter/cheaper). Fixed choice — no adaptive tier system. */
    fun setIrHighQuality(highQuality: Boolean) {
        reverbProcessor.setIrHighQuality(highQuality)
    }

    fun setReverbWetLevel(wet: Float) {
        reverbProcessor.setWetLevel(wet)
    }

    /**
     * 0..1 multiplier on whichever reverb (algorithmic or real-IR) is active. The crossfade
     * ramps this instead of overwriting the user's wet-level settings, so nothing is left
     * clobbered after (or if) a transition is interrupted.
     */
    fun setReverbFadeScale(scale: Float) {
        reverbProcessor.setFadeScale(scale)
    }

    fun setReverbPreDelayMs(preDelayMs: Float) {
        reverbProcessor.setPreDelayMs(preDelayMs)
    }

    fun setReverbHighDamping(damping: Float) {
        reverbProcessor.setHighDamping(damping)
    }

    fun setReverbLowDamping(damping: Float) {
        reverbProcessor.setLowDamping(damping)
    }

    fun setReverbDecayMs(decayMs: Int) {
        reverbProcessor.setDecayMs(decayMs)
    }

    fun setReverbStereoWidth(width: Float) {
        reverbProcessor.setStereoWidth(width)
    }

    fun setDynamicsPreset(preset: Int) {
        dynamicsProcessor.setPreset(preset)
    }

    fun setMonoEnabled(enabled: Boolean) {
        monoProcessor.setMonoEnabled(enabled)
    }

    fun setVolume(volume: Float) {
        player.volume = volume.coerceIn(0f, 1f)
    }

    /** Automix only: turns the trailing-silence measurement on/off (see [TailSilenceProcessor]). */
    fun setTailSilenceDetection(enabled: Boolean) {
        tailSilenceProcessor.setEnabled(enabled)
    }

    /** How long the song has been continuously silent, in ms (0 unless detection is on). */
    fun tailSilenceMs(): Long = tailSilenceProcessor.silentMs

    fun setSpeedAndPitch(speed: Float, pitch: Float) {
        val safeSpeed = if (speed.isFinite()) speed.coerceIn(0.5f, 2.0f) else 1.0f
        val safePitch = if (pitch.isFinite()) pitch.coerceIn(0.5f, 2.0f) else 1.0f
        // Every change of PlaybackParameters makes DefaultAudioSink drain and reconfigure the
        // whole processor chain on a live stream, so never re-apply identical (or jittery) values.
        val current = player.playbackParameters
        if (kotlin.math.abs(current.speed - safeSpeed) < 0.0005f &&
            kotlin.math.abs(current.pitch - safePitch) < 0.0005f
        ) return
        player.playbackParameters = PlaybackParameters(safeSpeed, safePitch)
    }

    // ---- Underrun tracking -------------------------------------------------------------
    // A wedged AudioTrack (seen right after a pitch/speed change) doesn't throw and doesn't
    // advance its position; it reports an "underrun" roughly every 40 ms instead. A handful of
    // underruns is normal (track start, seek), so only a *sustained* burst counts as a storm.
    // MusicService's watchdog uses [lastStormAtMs] to rebuild the player in ~0.6 s instead of
    // waiting 2.5-3 s for the frozen position alone. Only touched from ExoPlayer's playback
    // thread; [lastStormAtMs] is @Volatile because the watchdog reads it from the main thread.
    private var underrunWindowStartMs = 0L
    private var underrunWindowCount = 0
    private var underrunLoggedAtMs = 0L
    private var underrunSinceLog = 0

    @Volatile
    private var seekGraceUntilMs = 0L

    @Volatile
    var lastStormAtMs = 0L
        private set

    /** Call whenever a seek starts so the normal AudioTrack flush underruns aren't misread as a storm. */
    fun noteSeek() {
        val now = SystemClock.elapsedRealtime()
        seekGraceUntilMs = now + SEEK_UNDERRUN_GRACE_MS
        underrunWindowStartMs = now
        underrunWindowCount = 0
        lastStormAtMs = 0L
    }

    private fun noteUnderrun(bufferMs: Long, sinceFeedMs: Long) {
        val now = SystemClock.elapsedRealtime()
        // Repeated seeks naturally flush the 500 ms AudioTrack buffer and trigger underrun
        // callbacks; ignore them during the grace window so the watchdog doesn't needlessly
        // tear down and rebuild the player mid-scrub.
        if (now < seekGraceUntilMs) {
            underrunWindowStartMs = now
            underrunWindowCount = 0
            return
        }
        if (now - underrunWindowStartMs > UNDERRUN_WINDOW_MS) {
            underrunWindowStartMs = now
            underrunWindowCount = 0
        }
        underrunWindowCount++
        if (underrunWindowCount >= STORM_MIN_EVENTS && now - underrunWindowStartMs >= STORM_MIN_SPAN_MS) {
            if (now - lastStormAtMs > STORM_LOG_GAP_MS) {
                PlaybackLog.log("UNDERRUN STORM events=$underrunWindowCount over=${now - underrunWindowStartMs}ms")
            }
            lastStormAtMs = now
        }
        // The raw callback fires every ~40 ms during a storm; log a summary at most twice a
        // second so the playback log stays readable (and the playback thread isn't doing a
        // file write per underrun).
        underrunSinceLog++
        if (now - underrunLoggedAtMs >= UNDERRUN_LOG_GAP_MS) {
            PlaybackLog.log("AUDIO UNDERRUN x$underrunSinceLog bufferMs=$bufferMs sinceLastFeedMs=$sinceFeedMs")
            underrunLoggedAtMs = now
            underrunSinceLog = 0
        }
    }

    private companion object {
        // AudioTrack buffer bounds (microseconds); see buildAudioSink above.
        const val PCM_MIN_BUFFER_US = 500_000
        const val PCM_MAX_BUFFER_US = 1_000_000
        const val UNDERRUN_WINDOW_MS = 600L
        const val STORM_MIN_EVENTS = 10
        const val STORM_MIN_SPAN_MS = 350L
        const val STORM_LOG_GAP_MS = 1500L
        const val UNDERRUN_LOG_GAP_MS = 500L
        const val SEEK_UNDERRUN_GRACE_MS = 1200L
    }

    init {
        // Playback stalls don't throw, so surface the audio-pipeline events that precede them.
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioUnderrun(
                eventTime: AnalyticsListener.EventTime,
                bufferSize: Int,
                bufferSizeMs: Long,
                elapsedSinceLastFeedMs: Long
            ) {
                noteUnderrun(bufferSizeMs, elapsedSinceLastFeedMs)
            }

            override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
                PlaybackLog.log("AUDIO SINK ERROR $audioSinkError")
            }

            override fun onPlaybackParametersChanged(
                eventTime: AnalyticsListener.EventTime,
                playbackParameters: PlaybackParameters
            ) {
                PlaybackLog.log("params applied speed=${playbackParameters.speed} pitch=${playbackParameters.pitch}")
            }
        })
    }

    /** ExoPlayer's audio session id is only valid once a track has been selected. */
    fun audioSessionId(): Int = player.audioSessionId

    fun release() {
        player.release()
    }
}
