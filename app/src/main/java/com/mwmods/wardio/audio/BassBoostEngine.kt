package com.mwmods.wardio.audio

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.tanh

/**
 * Software bass boost. Pure DSP on 16-bit little-endian PCM — nothing here talks to the device's
 * audio HAL, so it sounds the same on every phone, speaker or headphones.
 *
 * Three classic, musical building blocks work together:
 *
 * 1. **Tight low shelf** (105 Hz, up to +8.5 dB): lifts real bass energy without bleeding into
 *    the 200–400 Hz vocal/midrange area where excess boost sounds muddy.
 * 2. **Sub-bass punch bell** (62 Hz, Q=1.05, up to +4.0 dB): adds deep weight and kick impact for
 *    headphones, earbuds, and full-range speakers.
 * 3. **Warm psychoacoustic harmonics** ("virtual bass"): isolates sub-90 Hz content (4th-order
 *    Butterworth), drives it through a smooth `tanh` saturator (gentle warmth, never harsh
 *    square-wave clipping), and confines the generated harmonics to 120–320 Hz so small phone
 *    speakers reproduce convincing bass body without honkiness.
 *
 * A single amount `wet` (0..1) drives all stages in parallel with the dry signal. `wet` is slewed
 * per sample so toggling or dragging the slider never clicks. A smooth envelope-linked limiter
 * guards the output against clipping without half-cycle intermodulation distortion, followed by a
 * soft clipper as a safety net.
 *
 * Supports mono and stereo streams (the processor passes anything else through untouched).
 */
internal class BassBoostEngine(sampleRate: Int, private val channels: Int) {

    companion object {
        const val SHELF_HZ = 105.0
        const val SHELF_GAIN_DB = 8.5
        const val SHELF_SLOPE = 0.9

        const val PUNCH_HZ = 62.0
        const val PUNCH_GAIN_DB = 4.0
        const val PUNCH_Q = 1.05

        /**
         * Harmonic generator band: listen below 90 Hz (4th-order low-pass) and confine the
         * generated upper harmonics to 120–320 Hz (4th-order high-pass + 2nd-order low-pass) so
         * the bass feels full on phone speakers without muddying the midrange.
         */
        const val SOURCE_LOWPASS_HZ = 90.0
        const val HARMONICS_HIGHPASS_HZ = 120.0
        const val HARMONICS_LOWPASS_HZ = 320.0

        /** Smooth tanh drive: musical warmth that scales naturally with dynamics. */
        const val DRIVE = 4.5

        /** Level of the generated harmonics at full strength. */
        const val HARMONICS_MIX = 0.85

        /**
         * Gentle output trim at full strength (0.30 = ~-3.1 dB). Keeps plenty of headroom for
         * loud modern masters without making the song suddenly sound quiet when Bass Boost is on.
         */
        const val HEADROOM_TRIM = 0.30

        /** Ceiling for the smooth linked limiter and knee for the final safety soft clipper. */
        const val LIMITER_CEILING = 0.92
        const val LIMITER_ATTACK_SECONDS = 0.002
        const val LIMITER_RELEASE_SECONDS = 0.14
        const val CLIP_KNEE = 0.88

        const val SLEW_SECONDS = 0.03
        private const val INV_PCM = 1.0 / 32768.0
        private const val BUTTER4_Q1 = 0.5411961001461970
        private const val BUTTER4_Q2 = 1.3065629648763766
    }

    private val fs = sampleRate.toDouble()

    private val shelfL = Biquad().apply { setLowShelf(fs, SHELF_HZ, SHELF_GAIN_DB, SHELF_SLOPE) }
    private val shelfR = Biquad().apply { setLowShelf(fs, SHELF_HZ, SHELF_GAIN_DB, SHELF_SLOPE) }
    private val punchL = Biquad().apply { setPeakingEq(fs, PUNCH_HZ, PUNCH_GAIN_DB, PUNCH_Q) }
    private val punchR = Biquad().apply { setPeakingEq(fs, PUNCH_HZ, PUNCH_GAIN_DB, PUNCH_Q) }

    // A 4th-order Butterworth filter is two 2nd-order sections with these two Q values.
    private val sourceLow1 = Biquad().apply { setLowPass(fs, SOURCE_LOWPASS_HZ, BUTTER4_Q1) }
    private val sourceLow2 = Biquad().apply { setLowPass(fs, SOURCE_LOWPASS_HZ, BUTTER4_Q2) }
    private val harmonicsHigh1 = Biquad().apply { setHighPass(fs, HARMONICS_HIGHPASS_HZ, BUTTER4_Q1) }
    private val harmonicsHigh2 = Biquad().apply { setHighPass(fs, HARMONICS_HIGHPASS_HZ, BUTTER4_Q2) }
    private val harmonicsLow = Biquad().apply { setLowPass(fs, HARMONICS_LOWPASS_HZ) }

    private val slew = 1.0 - exp(-1.0 / (fs * SLEW_SECONDS))
    private val limiterAttack = 1.0 - exp(-1.0 / (fs * LIMITER_ATTACK_SECONDS))
    private val limiterRelease = 1.0 - exp(-1.0 / (fs * LIMITER_RELEASE_SECONDS))

    /** Where the effect amount is heading (0 = off, 1 = full). Set by the processor before each buffer. */
    @Volatile
    var target = 0.0

    private var wet = 0.0
    private var limiterGain = 1.0
    private var wasIdle = true

    private fun resetState() {
        shelfL.reset(); shelfR.reset()
        punchL.reset(); punchR.reset()
        sourceLow1.reset(); sourceLow2.reset()
        harmonicsHigh1.reset(); harmonicsHigh2.reset(); harmonicsLow.reset()
        limiterGain = 1.0
    }

    /**
     * New stream (seek, track change): clears the filter memory but jumps straight to the current
     * amount instead of fading in — a seek must not make the bass swell back in every time.
     */
    fun flush() {
        resetState()
        wet = target
        wasIdle = wet == 0.0
    }

    /** Reads [frames] frames from [input] and writes the same number to [output] (both little-endian). */
    fun process(input: ByteBuffer, output: ByteBuffer, frames: Int) {
        val t = target

        if (t == 0.0 && wet == 0.0) {
            if (!wasIdle) {
                resetState()
                wasIdle = true
            }
            val oldLimit = input.limit()
            input.limit(input.position() + frames * channels * 2)
            output.put(input)
            input.limit(oldLimit)
            return
        }
        wasIdle = false

        val stereo = channels == 2
        var w = wet
        for (n in 0 until frames) {
            w += (t - w) * slew
            if (abs(t - w) < 1e-4) w = t

            val xl = input.short * INV_PCM
            val xr = if (stereo) input.short * INV_PCM else xl
            val mono = if (stereo) 0.5 * (xl + xr) else xl

            // Psychoacoustic virtual bass: sub-90 Hz -> smooth tanh warmth -> 120–320 Hz band.
            val low = sourceLow2.process(sourceLow1.process(mono))
            var h = tanh(DRIVE * low)
            h = harmonicsHigh1.process(h)
            h = harmonicsHigh2.process(h)
            h = harmonicsLow.process(h)
            val harmonics = w * HARMONICS_MIX * h

            // Musical dual-stage EQ boost (tight low shelf + sub-bass punch bell).
            val eqL = punchL.process(shelfL.process(xl))
            val eqR = if (stereo) punchR.process(shelfR.process(xr)) else eqL

            val trim = 1.0 - HEADROOM_TRIM * w
            val yl = (xl + w * (eqL - xl) + harmonics) * trim
            val yr = if (stereo) (xr + w * (eqR - xr) + harmonics) * trim else yl

            // Smooth stereo-linked envelope limiter keeps bass punchy and distortion-free.
            val peak = if (stereo) maxOf(abs(yl), abs(yr)) else abs(yl)
            val targetGain = if (peak > LIMITER_CEILING) LIMITER_CEILING / peak else 1.0
            limiterGain += (targetGain - limiterGain) * (if (targetGain < limiterGain) limiterAttack else limiterRelease)

            output.putShort(toPcm16(softLimit(yl * limiterGain, CLIP_KNEE)))
            if (stereo) output.putShort(toPcm16(softLimit(yr * limiterGain, CLIP_KNEE)))
        }
        wet = w
    }
}
