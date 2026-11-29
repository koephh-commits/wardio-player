package com.mwmods.wardio.audio

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Downmixes stereo audio to mono by averaging the left and right channels, then writes the
 * same averaged sample back to both channels. Unlike simply routing one channel to both
 * speakers, averaging preserves content that only exists on one side of a stereo mix (a vocal
 * panned left, a guitar panned right, etc.) instead of silently dropping it — the exact
 * scenario a listener using a single earbud or a single working ear would otherwise miss.
 *
 * Placed before BalanceAudioProcessor in the chain (see WardioPlayerSlot) so the balance
 * setting still works as a left/right ear-level control when mono is enabled: the mono signal
 * is created first and balance then scales it per ear. (With the opposite order the downmix
 * would average the balanced channels back together and cancel the balance.)
 */
@UnstableApi
class MonoAudioProcessor : BaseAudioProcessor() {

    @Volatile
    private var isMonoEnabled: Boolean = false

    private var isStereo16Bit = false

    fun setMonoEnabled(enabled: Boolean) {
        isMonoEnabled = enabled
    }

    @Throws(AudioProcessor.UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        isStereo16Bit = inputAudioFormat.channelCount == 2
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        if (!isMonoEnabled || !isStereo16Bit) {
            val outputBuffer = replaceOutputBuffer(remaining)
            outputBuffer.put(inputBuffer)
            outputBuffer.flip()
            return
        }

        val outputBuffer = replaceOutputBuffer(remaining)
        val input = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val output = outputBuffer.order(ByteOrder.LITTLE_ENDIAN)

        while (input.remaining() >= 4) {
            val left = input.short.toInt()
            val right = input.short.toInt()
            // Average rather than sum-then-clip: sum can exceed the 16-bit range for
            // near-full-scale stereo content and clipping there would distort the mix.
            val mixed = ((left + right) / 2).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            output.putShort(mixed.toShort())
            output.putShort(mixed.toShort())
        }
        inputBuffer.position(inputBuffer.limit())

        outputBuffer.flip()
    }
}
