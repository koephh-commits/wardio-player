package com.mwmods.wardio.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Software bass boost inside ExoPlayer's audio pipeline (see [BassBoostEngine] for the DSP).
 *
 * Replaces the platform `android.media.audiofx.BassBoost` effect: that one is implemented by each
 * phone maker's audio driver (on many devices it does nothing at all, and on others it sounds
 * different), while this runs on the decoded PCM itself and is identical everywhere.
 *
 * - Mono and stereo 16-bit PCM are processed; any other layout passes through unchanged.
 * - Off = bulk copy (no per-sample work).
 * - Toggling or moving the strength is slewed inside the engine, so it never clicks.
 */
@UnstableApi
class BassBoostAudioProcessor : BaseAudioProcessor() {

    /** 0 = off, otherwise the strength 0..1. One volatile double: the audio thread reads it once per buffer. */
    @Volatile
    private var amount = 0.0

    private var engine: BassBoostEngine? = null
    private var channelCount = 2

    /** Safe to call from any thread. [strength] is 0..1. */
    fun setBassBoost(enabled: Boolean, strength: Float) {
        amount = if (enabled) strength.coerceIn(0f, 1f).toDouble() else 0.0
    }

    @Throws(AudioProcessor.UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        channelCount = inputAudioFormat.channelCount
        engine = if (channelCount == 1 || channelCount == 2) {
            BassBoostEngine(inputAudioFormat.sampleRate, channelCount).also { it.target = amount; it.flush() }
        } else {
            null
        }
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        engine?.let {
            it.target = amount
            it.flush()
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val eng = engine
        if (eng == null) {
            val passthrough = replaceOutputBuffer(remaining)
            passthrough.put(inputBuffer)
            passthrough.flip()
            return
        }

        val frames = remaining / (2 * channelCount)
        if (frames == 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }

        val outputBuffer = replaceOutputBuffer(frames * 2 * channelCount)
        val input = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val output = outputBuffer.order(ByteOrder.LITTLE_ENDIAN)

        eng.target = amount
        eng.process(input, output, frames)

        // Drop any trailing partial frame (should not normally occur) to avoid desync.
        inputBuffer.position(inputBuffer.limit())
        outputBuffer.flip()
    }
}
