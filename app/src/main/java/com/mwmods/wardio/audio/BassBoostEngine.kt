package com.mwmods.wardio.audio

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp

/**
 * Software bass boost. Pure DSP on 16-bit little-endian PCM — nothing here talks to the device's
 * audio HAL, so it sounds the same on every phone, speaker or headphones.
 *
 * Two classic, well-documented techniques work together (both are standard in open-source audio
 * effect engines such as EasyEffects / JamesDSP / the LV2 and VST bass enhancers):
 *
 * 1. **Low shelf** (RBJ Audio-EQ-Cookbook biquad): lifts everything below ~170 Hz by up to
 *    [SHELF_GAIN_DB]. This is the "real" extra bass for headphones and good speakers.
 * 2. **Psychoacoustic harmonics** ("virtual bass", the MaxxBass idea): the sub-80 Hz content is
 *    isolated, pushed through a soft saturator to create its 3rd/5th harmonics (150–500 Hz), and
 *    those are mixed back in. Small phone speakers cannot reproduce 50 Hz, but the brain
 *    reconstructs the missing fundamental from its harmonics — so the bass is *heard* even where
 *    it cannot be *played*.
 *
 * A single amount `wet` (0..1) drives both, as a parallel mix with the dry signal. Because the
 * filters never change coefficients while playing, moving the strength slider or toggling the
 * effect can't click: `wet` is slewed per sample and everything else is fixed.
 * Headroom: a boost has to fit under 0 dBFS, so a limiter (fast attack, slow release) turns down
 * only the *added* bass when a hot peak would pass the ceiling — the rest of the music is never
 * ducked, so there is no pumping. A soft clipper catches whatever still pokes through.
 *
 * Supports mono and stereo streams (the processor passes anything else through untouched).
 */
internal class BassBoostEngine(sampleRate: Int, private val channels: Int) {

    companion object {
        const val SHELF_HZ = 170.0
        const val SHELF_GAIN_DB = 18.0
        const val SHELF_SLOPE = 0.8

        /**
         * Where the harmonic generator listens (4th-order low-pass) and the band its output is
         * confined to (4th-order high-pass + 2nd-order low-pass). The high-pass sits at about
         * twice the listening range so the original bass is not added a second time.
         */
        const val SOURCE_LOWPASS_HZ = 80.0
        const val HARMONICS_HIGHPASS_HZ = 150.0
        const val HARMONICS_LOWPASS_HZ = 500.0

        /** Saturator drive: high, so the harmonics stay at a steady ratio to the bass whatever its level. */
        const val DRIVE = 16.0

        /** Level of the generated harmonics at full strength: the 150-500 Hz "body" that phone speakers can actually play. */
        const val HARMONICS_MIX = 2.4

        /**
         * Output trim at full strength (0.55 = -6.9 dB). Loud modern masters already sit near 0 dBFS, so the
         * boost needs real headroom; the result is a clearly bass-heavier balance rather than a louder one.
         */
        const val HEADROOM_TRIM = 0.55

        /** Ceiling the added bass is limited to, then a soft clipper for what still pokes above the knee. */
        const val LIMITER_CEILING = 0.9
        const val LIMITER_ATTACK_SECONDS = 0.001
        const val LIMITER_RELEASE_SECONDS = 0.15
        const val CLIP_KNEE = 0.85

        const val SLEW_SECONDS = 0.03
        private const val INV_PCM = 1.0 / 32768.0
        private const val BUTTER4_Q1 = 0.5411961001461970
        private const val BUTTER4_Q2 = 1.3065629648763766
    }

    private val fs = sampleRate.toDouble()

    private val shelfL = Biquad().apply { setLowShelf(fs, SHELF_HZ, SHELF_GAIN_DB, SHELF_SLOPE) }
    private val shelfR = Biquad().apply { setLowShelf(fs, SHELF_HZ, SHELF_GAIN_DB, SHELF_SLOPE) }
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
        shelfL.reset(); shelfR.reset(); sourceLow1.reset(); sourceLow2.reset()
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

    /** Largest gain (0..1) for the added part [add] that keeps `x + gain * add` inside +-[ceiling]. */
    private fun neededGain(x: Double, add: Double, ceiling: Double): Double {
        val sum = x + add
        if (add == 0.0 || abs(sum) <= ceiling) return 1.0
        val g = ((if (sum > 0.0) ceiling else -ceiling) - x) / add
        return if (g < 0.0) 0.0 else if (g > 1.0) 1.0 else g
    }

    /** Reads [frames] frames from [input] and writes the same number to [output] (both little-endian). */
    fun process(input: ByteBuffer, output: ByteBuffer, frames: Int) {
        val t = target

        if (t == 0.0 && wet == 0.0) {
            // Effect is off and fully faded out: bulk copy, and start the next activation from clean state.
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

            // Harmonic generator: sub-bass -> soft saturator (odd harmonics) -> keep only 150-500 Hz.
            val low = sourceLow2.process(sourceLow1.process(mono))
            val driven = DRIVE * low
            var h = driven / (1.0 + abs(driven))
            h = harmonicsHigh1.process(h)
            h = harmonicsHigh2.process(h)
            h = harmonicsLow.process(h)
            val harmonics = w * HARMONICS_MIX * h

            val trim = 1.0 - HEADROOM_TRIM * w

            // What the effect adds on top of the untouched signal (shelf boost + harmonics).
            val addL = w * (shelfL.process(xl) - xl) + harmonics
            val addR = if (stereo) w * (shelfR.process(xr) - xr) + harmonics else addL

            // Linked limiter on the added part only: the gain it needs to keep each channel under the ceiling.
            val ceiling = LIMITER_CEILING / trim
            var needed = neededGain(xl, addL, ceiling)
            if (stereo) needed = minOf(needed, neededGain(xr, addR, ceiling))
            limiterGain += (needed - limiterGain) * (if (needed < limiterGain) limiterAttack else limiterRelease)

            output.putShort(toPcm16(softLimit((xl + limiterGain * addL) * trim, CLIP_KNEE)))
            if (stereo) output.putShort(toPcm16(softLimit((xr + limiterGain * addR) * trim, CLIP_KNEE)))
        }
        wet = w
    }
}
