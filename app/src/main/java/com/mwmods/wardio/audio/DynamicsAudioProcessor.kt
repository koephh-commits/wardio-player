package com.mwmods.wardio.audio

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * A real single-band feedforward compressor + brickwall limiter implemented directly on
 * PCM samples, replacing the old DynamicsEffect.kt.
 *
 * The previous implementation drove the platform's android.media.audiofx.DynamicsProcessing
 * effect entirely through Java reflection (getMethod/invoke for every parameter, including the
 * MbcBand constructor) because large parts of that class's API were hidden/unstable across
 * Android versions. That made the whole feature fragile: a single reflection call failing (a
 * missing method, a changed signature, a device that never implements DynamicsProcessing's real
 * DSP at all) silently produced a no-op, and there was a documented history of the band
 * parameters being passed in the wrong constructor slots.
 *
 * This processor computes gain reduction directly from the decoded samples using a standard
 * envelope-follower compressor design, so its behavior is identical on every device and isn't
 * dependent on any OEM's implementation of a platform effect.
 *
 * Presets mirror DynamicsEffect's tuning (attack/release in ms, ratio, threshold in dBFS,
 * plus a limiter stage for presets 2-4).
 */
@UnstableApi
class DynamicsAudioProcessor : BaseAudioProcessor() {

    private data class Params(
        val attackMs: Float,
        val releaseMs: Float,
        val ratio: Float,
        val thresholdDb: Float,
        val makeUpGainDb: Float,
        val limiterEnabled: Boolean,
        val limiterCeilingDb: Float,
        val limiterReleaseMs: Float,
    )

    companion object {
        // Same tuning as the old DynamicsEffect presets: attackMs, releaseMs, ratio,
        // thresholdDb, makeUpGainDb.
        private val PRESETS = mapOf(
            0 to null, // Off
            1 to Params(5f, 80f, 1.5f, -18f, 1f, false, 0f, 100f),   // Light
            2 to Params(8f, 120f, 2f, -22f, 2f, true, -2f, 100f),    // Medium
            3 to Params(10f, 150f, 3f, -26f, 3f, true, -3f, 100f),   // Strong
            4 to Params(12f, 200f, 4f, -30f, 4f, true, -5f, 150f),   // Night
        )
        private const val LIMITER_ATTACK_MS = 1f

        val presetNames = listOf("None", "Light", "Medium", "Strong", "Night")
        val presetValues = listOf(0, 1, 2, 3, 4)
    }

    @Volatile
    private var preset: Int = 0
    @Volatile
    private var activeParams: Params? = null

    private var sampleRate: Int = 44100
    private var channelCount: Int = 2

    // Envelope followers (linear amplitude domain), one compressor stage + one limiter stage.
    private var compEnvelope: Float = 0f
    private var limiterEnvelope: Float = 1f

    fun setPreset(newPreset: Int) {
        preset = newPreset
        activeParams = PRESETS[newPreset]
    }

    @Throws(AudioProcessor.UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        compEnvelope = 0f
        limiterEnvelope = 1f
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        compEnvelope = 0f
        limiterEnvelope = 1f
    }

    private fun coeff(timeMs: Float): Float {
        if (timeMs <= 0f) return 0f
        // Standard one-pole envelope coefficient for a given time constant.
        return exp(-1f / (sampleRate * (timeMs / 1000f)))
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val params = activeParams
        if (params == null) {
            // Preset "Off": pass through untouched.
            val outputBuffer = replaceOutputBuffer(remaining)
            outputBuffer.put(inputBuffer)
            outputBuffer.flip()
            return
        }

        val outputBuffer = replaceOutputBuffer(remaining)
        val input = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val output = outputBuffer.order(ByteOrder.LITTLE_ENDIAN)

        val attackCoeff = coeff(params.attackMs)
        val releaseCoeff = coeff(params.releaseMs)
        val limiterAttackCoeff = coeff(LIMITER_ATTACK_MS)
        val limiterReleaseCoeff = coeff(params.limiterReleaseMs)

        val thresholdLinear = dbToLinear(params.thresholdDb)
        val makeUpLinear = dbToLinear(params.makeUpGainDb)
        val ceilingLinear = if (params.limiterEnabled) dbToLinear(params.limiterCeilingDb) else 1f

        val frameSize = 2 * channelCount // 16-bit samples per frame across all channels
        while (input.remaining() >= frameSize) {
            // Compute a single detected level across all channels in this frame (linked
            // stereo detection) so the compressor doesn't shift the stereo image.
            var peak = 0f
            val frameStart = input.position()
            for (c in 0 until channelCount) {
                val sample = input.short.toInt()
                peak = max(peak, abs(sample) / 32768f)
            }
            input.position(frameStart)

            // --- Compressor stage ---
            compEnvelope = if (peak > compEnvelope) {
                attackCoeff * compEnvelope + (1 - attackCoeff) * peak
            } else {
                releaseCoeff * compEnvelope + (1 - releaseCoeff) * peak
            }

            var gain = 1f
            if (compEnvelope > thresholdLinear && compEnvelope > 0f) {
                val envelopeDb = linearToDb(compEnvelope)
                val excessDb = envelopeDb - params.thresholdDb
                val compressedDb = params.thresholdDb + excessDb / params.ratio
                val gainDb = compressedDb - envelopeDb
                gain = dbToLinear(gainDb)
            }
            gain *= makeUpLinear

            // --- Limiter stage (brickwall via fast envelope on the post-gain peak) ---
            if (params.limiterEnabled) {
                val postGainPeak = peak * gain
                limiterEnvelope = if (postGainPeak > limiterEnvelope) {
                    limiterAttackCoeff * limiterEnvelope + (1 - limiterAttackCoeff) * postGainPeak
                } else {
                    limiterReleaseCoeff * limiterEnvelope + (1 - limiterReleaseCoeff) * postGainPeak
                }
                if (limiterEnvelope > ceilingLinear) {
                    gain *= ceilingLinear / limiterEnvelope
                }
            }

            for (c in 0 until channelCount) {
                val sample = input.short.toInt()
                val scaled = (sample * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                output.putShort(scaled.toShort())
            }
        }
        // Drop any trailing partial frame to avoid desync.
        inputBuffer.position(inputBuffer.limit())

        outputBuffer.flip()
    }

    private fun dbToLinear(db: Float): Float = 10f.pow(db / 20f)
    private fun linearToDb(linear: Float): Float = 20f * ln(max(linear, 1e-9f)) / ln(10f)
}
