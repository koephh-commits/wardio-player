package com.mwmods.wardio.audio

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.pow

/**
 * Applies per-channel gain (stereo balance) directly to PCM samples inside ExoPlayer's
 * audio pipeline, replacing the old MediaPlayer.setVolume(left, right) approach.
 *
 * Why this exists instead of reusing MediaPlayer-style stream volume:
 * - MediaPlayer.setVolume operates at the track/stream level on some OEM audio HALs rather
 *   than purely on the PCM data. This processor multiplies the actual interleaved PCM samples,
 *   so behavior is identical on every device regardless of the OEM's stream-volume implementation.
 *
 * What it does:
 * - 16-bit PCM only (the pipeline converts everything else before it reaches this chain).
 * - Stereo: scales left/right independently.
 * - Mono: upmixes to stereo (same sample on both sides) and then applies the gains, so balance
 *   also works on mono files (voice recordings, old recordings, WhatsApp/Telegram voice notes),
 *   which previously ignored the balance setting completely.
 * - More than two channels: passes through unchanged ("left/right" isn't defined there).
 *
 * Behavior details:
 * - The slider maps to attenuation in dB (see [volumesForBalance]) rather than linear amplitude,
 *   because loudness is perceived logarithmically; a linear map made the first half of the
 *   slider almost inaudible and pushed all the audible change into the last few percent.
 * - Hard left / hard right silence the opposite channel completely.
 * - Gain changes are ramped over [RAMP_MS] instead of jumping. An instant gain jump in the
 *   middle of a waveform is a click, and dragging a slider produces dozens of jumps per second.
 * - At unity gain (centered balance) stereo audio is copied in bulk with no per-sample math.
 */
@UnstableApi
class BalanceAudioProcessor : BaseAudioProcessor() {

    companion object {
        /**
         * Attenuation of the far channel at the slider's end stops (just before the hard mute).
         * Lower this (e.g. 30f) for a gentler slider, raise it for a stronger one.
         */
        private const val MAX_ATTENUATION_DB = 40f

        /**
         * Slider distance from center (0 = center, 1 = hard pan) at which the far side is fully
         * muted. Comfortably below 1f so hard-left/hard-right (balance 0f/1f) always lands past
         * the threshold even if the value arrives with float error or an imprecise UI snap
         * (e.g. from persisted settings, or a slider detent that doesn't land exactly on 0f/1f).
         */
        private const val HARD_MUTE_THRESHOLD = 0.9f

        /** Time over which a gain change is smoothed. Short enough to feel instant, long enough to avoid clicks. */
        private const val RAMP_MS = 15

        /**
         * Maps balance (0f = full left, 0.5f = center, 1f = full right) to (leftGain, rightGain).
         * Only the far channel is attenuated (the near channel stays at unity), on a dB taper,
         * and the far channel is exactly silent at the very ends of the slider.
         */
        fun volumesForBalance(balance: Float): Pair<Float, Float> {
            val b = if (balance.isNaN()) 0.5f else balance.coerceIn(0f, 1f)
            val distance = abs(b - 0.5f) * 2f // 0 = center .. 1 = hard pan
            val farGain = if (distance >= HARD_MUTE_THRESHOLD) {
                0f
            } else {
                10.0.pow((-MAX_ATTENUATION_DB * distance / 20f).toDouble()).toFloat()
            }
            return if (b <= 0.5f) 1f to farGain else farGain to 1f
        }
    }

    /** Immutable so the audio thread always sees a consistent left/right pair. */
    private class Gains(val left: Float, val right: Float)

    @Volatile
    private var target = Gains(1f, 1f)

    // Everything below is only touched from the playback thread (configure/queueInput).
    private var inputChannels = 2
    private var rampFrames = 1
    private var currentLeft = 1f
    private var currentRight = 1f
    private var rampTargetLeft = 1f
    private var rampTargetRight = 1f
    private var rampFramesLeft = 0
    private var stepLeft = 0f
    private var stepRight = 0f

    /** Update the balance (0f = full left, 0.5f = center, 1f = full right). Safe to call from any thread. */
    fun setBalance(balance: Float) {
        val (left, right) = volumesForBalance(balance)
        target = Gains(left, right)
    }

    @Throws(AudioProcessor.UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        inputChannels = inputAudioFormat.channelCount
        rampFrames = (inputAudioFormat.sampleRate.toLong() * RAMP_MS / 1000L).toInt().coerceAtLeast(1)

        // A new stream starts directly at the current setting; it must not fade in from unity.
        val t = target
        currentLeft = t.left
        currentRight = t.right
        rampTargetLeft = t.left
        rampTargetRight = t.right
        rampFramesLeft = 0

        // Mono is widened to stereo so it can be panned; everything else keeps its format.
        return if (inputChannels == 1) {
            AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, C.ENCODING_PCM_16BIT)
        } else {
            inputAudioFormat
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        // Multichannel: "left/right balance" isn't well-defined, copy through unchanged.
        if (inputChannels != 1 && inputChannels != 2) {
            val passthrough = replaceOutputBuffer(remaining)
            passthrough.put(inputBuffer)
            passthrough.flip()
            return
        }

        // One volatile read per buffer (not two per sample). A new target starts a short ramp
        // from wherever the gain currently is, so rapid slider movement stays smooth.
        val t = target
        if (t.left != rampTargetLeft || t.right != rampTargetRight) {
            rampTargetLeft = t.left
            rampTargetRight = t.right
            rampFramesLeft = rampFrames
            stepLeft = (t.left - currentLeft) / rampFrames
            stepRight = (t.right - currentRight) / rampFrames
        }

        val mono = inputChannels == 1
        val frames = remaining / (2 * inputChannels)
        if (frames == 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }

        // Output is always stereo 16-bit: 4 bytes per frame.
        val outputBuffer = replaceOutputBuffer(frames * 4)
        val input = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val output = outputBuffer.order(ByteOrder.LITTLE_ENDIAN)

        var gl = currentLeft
        var gr = currentRight
        var done = 0

        // Phase 1: frames that are part of an in-progress gain ramp.
        val rampCount = minOf(rampFramesLeft, frames)
        while (done < rampCount) {
            gl = (gl + stepLeft).coerceIn(0f, 1f)
            gr = (gr + stepRight).coerceIn(0f, 1f)
            val l = input.short.toInt()
            val r = if (mono) l else input.short.toInt()
            output.putShort(scaled(l, gl))
            output.putShort(scaled(r, gr))
            done++
        }
        if (rampCount > 0) {
            rampFramesLeft -= rampCount
            if (rampFramesLeft == 0) {
                // Land exactly on the target so float drift never leaves gain a hair off unity.
                gl = rampTargetLeft
                gr = rampTargetRight
            }
        }

        // Phase 2: steady gain for the rest of the buffer.
        val steady = frames - done
        if (steady > 0) {
            if (gl == 1f && gr == 1f) {
                if (mono) {
                    var k = 0
                    while (k < steady) {
                        val s = input.short
                        output.putShort(s)
                        output.putShort(s)
                        k++
                    }
                } else {
                    // Centered stereo: nothing to compute, bulk copy.
                    val oldLimit = input.limit()
                    input.limit(input.position() + steady * 4)
                    output.put(input)
                    input.limit(oldLimit)
                }
            } else {
                var k = 0
                if (mono) {
                    while (k < steady) {
                        val s = input.short.toInt()
                        output.putShort(scaled(s, gl))
                        output.putShort(scaled(s, gr))
                        k++
                    }
                } else {
                    while (k < steady) {
                        val l = input.short.toInt()
                        val r = input.short.toInt()
                        output.putShort(scaled(l, gl))
                        output.putShort(scaled(r, gr))
                        k++
                    }
                }
            }
        }

        currentLeft = gl
        currentRight = gr

        // Drop any trailing partial frame (should not normally occur) to avoid desync.
        inputBuffer.position(inputBuffer.limit())
        outputBuffer.flip()
    }

    /**
     * sample * gain with round-half-up and no clamping needed: gain is always within [0, 1],
     * so the result can never leave the 16-bit range. Adding 32768.5 first keeps the value
     * positive, which lets a plain truncating toInt() act as floor() without a branch.
     */
    private fun scaled(sample: Int, gain: Float): Short =
        ((sample * gain + 32768.5f).toInt() - 32768).toShort()
}
