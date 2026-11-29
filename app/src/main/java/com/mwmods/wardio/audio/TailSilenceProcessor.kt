package com.mwmods.wardio.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pass-through processor that only *listens*: it measures how long the song has been silent
 * (continuously) so Automix can hand over to the next song as soon as the current one goes
 * quiet at its end, instead of playing seconds of dead air.
 *
 * - The audio is never modified: every buffer is copied to the output unchanged.
 * - It must sit FIRST in the chain (see WardioPlayerSlot), before dynamics/reverb/mono/balance,
 *   so it measures the song itself. A reverb tail or a dynamics make-up gain would otherwise
 *   hide the silence.
 * - It never throws on an unexpected format (unlike the other processors): any format is passed
 *   through, and only 16-bit PCM (which is what the chain receives) is analysed.
 * - Analysis only runs while [setEnabled] is true, so with Automix off the cost is one buffer copy.
 * - It reads the song itself, not the output volume, so the crossfade volume ramps cannot fool it.
 *
 * [silentMs] is written on ExoPlayer's playback thread and read from the main thread.
 */
@UnstableApi
class TailSilenceProcessor : BaseAudioProcessor() {

    companion object {
        /**
         * Highest sample magnitude (16-bit scale) still counted as silence: about -48 dBFS,
         * inaudible at normal listening volume. Raise it to treat a quiet fade-out as "silent"
         * sooner, lower it to be stricter.
         */
        private const val SILENCE_PEAK = 130
    }

    @Volatile
    private var enabled = false

    /** How long (ms of audio) the song has been continuously silent; 0 when not silent or disabled. */
    @Volatile
    var silentMs: Long = 0L
        private set

    private var sampleRate = 0
    private var bytesPerFrame = 0
    private var analyzable = false
    private var silentFrames = 0L

    fun setEnabled(on: Boolean) {
        enabled = on
    }

    @Throws(AudioProcessor.UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        sampleRate = inputAudioFormat.sampleRate
        bytesPerFrame = inputAudioFormat.channelCount * 2
        analyzable = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && sampleRate > 0 && bytesPerFrame > 0
        silentFrames = 0L
        silentMs = 0L
        return inputAudioFormat
    }

    // A seek or a new song restarts the measurement.
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        silentFrames = 0L
        silentMs = 0L
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        if (enabled && analyzable) {
            track(inputBuffer, remaining)
        } else if (silentFrames != 0L) {
            silentFrames = 0L
            silentMs = 0L
        }

        val outputBuffer = replaceOutputBuffer(remaining)
        outputBuffer.put(inputBuffer)
        outputBuffer.flip()
    }

    private fun track(inputBuffer: ByteBuffer, remaining: Int) {
        // duplicate(): read without consuming the real buffer, which is copied out afterwards.
        val samples = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        var silent = true
        while (samples.remaining() >= 2) {
            val s = samples.short.toInt()
            if (s > SILENCE_PEAK || s < -SILENCE_PEAK) {
                silent = false
                break
            }
        }
        if (silent) {
            silentFrames += remaining / bytesPerFrame
            silentMs = silentFrames * 1000L / sampleRate
        } else {
            silentFrames = 0L
            silentMs = 0L
        }
    }
}
