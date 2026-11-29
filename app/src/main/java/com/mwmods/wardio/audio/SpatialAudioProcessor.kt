package com.mwmods.wardio.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Software spatial audio inside ExoPlayer's audio pipeline (see [SpatialEngine] for the DSP).
 *
 * Replaces the platform `android.media.audiofx.Virtualizer` effect, which depends on each phone
 * maker's audio driver (often missing, often different). This works on the decoded PCM itself, so
 * it is identical on every device and output.
 *
 * - Stereo 16-bit PCM is processed; mono and multichannel streams pass through unchanged.
 * - Off = bulk copy (no per-sample work).
 * - Toggling or moving the strength is slewed inside the engine, so it never clicks.
 */
@UnstableApi
class SpatialAudioProcessor : BaseAudioProcessor() {

    /** 0 = off, otherwise the strength 0..1. One volatile double: the audio thread reads it once per buffer. */
    @Volatile
    private var amount = 0.0

    private var engine: SpatialEngine? = null

    /** Safe to call from any thread. [strength] is 0..1. */
    fun setSpatial(enabled: Boolean, strength: Float) {
        amount = if (enabled) strength.coerceIn(0f, 1f).toDouble() else 0.0
    }

    @Throws(AudioProcessor.UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        engine = if (inputAudioFormat.channelCount == 2) {
            SpatialEngine(inputAudioFormat.sampleRate).also { it.target = amount; it.flush() }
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

        val frames = remaining / 4
        if (frames == 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }

        val outputBuffer = replaceOutputBuffer(frames * 4)
        val input = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val output = outputBuffer.order(ByteOrder.LITTLE_ENDIAN)

        eng.target = amount
        eng.process(input, output, frames)

        // Drop any trailing partial frame (should not normally occur) to avoid desync.
        inputBuffer.position(inputBuffer.limit())
        outputBuffer.flip()
    }
}
