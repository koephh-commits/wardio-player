package com.mwmods.wardio.audio

import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Software spatial audio (a stereo-to-binaural "virtual speakers" processor). Pure DSP on 16-bit
 * little-endian stereo PCM — it never touches the device's audio effects, so it behaves the same
 * on every phone and with every output.
 *
 * Three open, well-known building blocks, each doing one job:
 *
 * 1. **Mid/Side widening** (the "Stereo Widen" found in JamesDSP / EasyEffects): the side signal
 *    (what differs between left and right) is raised by up to [WIDTH] — but only above ~250 Hz.
 *    Widening the bass would make it loose and phasey; the highs are where width is heard. A delayed,
 *    high-passed copy of the mid signal is added to the side too (pseudo-stereo), so even near-mono
 *    recordings open up; it cancels in a mono downmix.
 * 2. **Head-model crossfeed** (the Bauer / libbs2b topology): each ear also hears the *other*
 *    channel, low-passed at 700 Hz (the head shadows highs), reduced by [CROSSFEED] and delayed by
 *    the inter-aural time difference of speakers at +-30 degrees (~0.26 ms). The direct path gets
 *    the matching high-shelf boost, so a centred (mono) signal keeps a perfectly flat response.
 *    This is what moves the sound from "inside the head" to "speakers in front of you".
 * 3. **Early reflections**: four faint, decorrelated, high-cut echoes between 9 and 34 ms that
 *    give the virtual room a sense of depth and size.
 *
 * One amount `wet` (0..1) mixes the processed signal in parallel with the dry one. No coefficient
 * ever changes during playback — `wet` is slewed per sample — so moving the slider or toggling the
 * effect cannot click. A soft limiter guards the 16-bit ceiling.
 *
 * Stereo only: the processor passes mono / multichannel streams through untouched.
 */
internal class SpatialEngine(sampleRate: Int) {

    companion object {
        /** Side-signal gain above [SIDE_CORNER_HZ] at full strength (1.0 = no widening). */
        const val WIDTH = 3.2
        const val SIDE_CORNER_HZ = 250.0

        /**
         * Pseudo-stereo: a copy of the mid signal, delayed [PSEUDO_MS] and high-passed, is added to the
         * side channel. It opens up near-mono material that has no side content to widen, and it adds
         * to left and subtracts from right, so a mono downmix cancels it again (mono-compatible).
         */
        const val PSEUDO_MS = 13.7
        const val PSEUDO_GAIN = 0.4
        const val PSEUDO_CORNER_HZ = 800.0

        /** Crossfeed: cut-off of the head-shadow filter, level of the opposite channel, time difference. */
        const val CROSSFEED_HZ = 700.0
        const val CROSSFEED = 0.5
        const val ITD_SECONDS = 0.00008

        /** Early reflections: air-absorption low-pass, then (delay in ms, gain) for each tap. */
        const val REFLECTION_LOWPASS_HZ = 4500.0
        val REFLECTION_MS_SAME = doubleArrayOf(15.3, 31.7)
        val REFLECTION_MS_CROSS = doubleArrayOf(9.1, 22.9)
        val REFLECTION_GAIN_SAME = doubleArrayOf(0.15, 0.10)
        val REFLECTION_GAIN_CROSS = doubleArrayOf(0.22, 0.14)

        /** Output trim at full strength (0.3 = -3.1 dB, cancels the loudness the widening adds) and soft-limiter knee. */
        const val HEADROOM_TRIM = 0.3
        const val LIMITER_KNEE = 0.85

        const val SLEW_SECONDS = 0.03
        private const val INV_PCM = 1.0 / 32768.0
    }

    private val fs = sampleRate.toDouble()

    private fun onePole(hz: Double): Double = 1.0 - exp(-2.0 * PI * hz.coerceAtMost(fs * 0.45) / fs)

    private val sideLowCoef = onePole(SIDE_CORNER_HZ)
    private val crossLowCoef = onePole(CROSSFEED_HZ)
    private val pseudoLowCoef = onePole(PSEUDO_CORNER_HZ)
    private val airCoef = onePole(REFLECTION_LOWPASS_HZ)
    private val slew = 1.0 - exp(-1.0 / (fs * SLEW_SECONDS))

    // Delay line for the pseudo-stereo copy of the mid signal.
    private val pseudoDelay = (PSEUDO_MS * 0.001 * fs).roundToInt().coerceAtLeast(1)
    private val pseudoSize = nextPow2(pseudoDelay + 2)
    private val pseudoMask = pseudoSize - 1
    private val pseudoRing = DoubleArray(pseudoSize)

    // Inter-aural delay line for the low-passed cross signals (power-of-two ring, masked indexing).
    private val itdSamples = (ITD_SECONDS * fs).roundToInt().coerceAtLeast(1)
    private val itdSize = nextPow2(itdSamples + 1)
    private val itdMask = itdSize - 1
    private val itdL = DoubleArray(itdSize)
    private val itdR = DoubleArray(itdSize)

    // Early-reflection delay line (one ring per ear, holding the air-filtered ear signal).
    private val tapCount = REFLECTION_MS_SAME.size
    private val tapSame = IntArray(tapCount) { (REFLECTION_MS_SAME[it] * 0.001 * fs).roundToInt().coerceAtLeast(1) }
    private val tapCross = IntArray(tapCount) { (REFLECTION_MS_CROSS[it] * 0.001 * fs).roundToInt().coerceAtLeast(1) }
    private val erSize = nextPow2((maxOf(tapSame.max(), tapCross.max())) + 2)
    private val erMask = erSize - 1
    private val erL = DoubleArray(erSize)
    private val erR = DoubleArray(erSize)

    private var sideLow = 0.0
    private var pseudoLow = 0.0
    private var pseudoPos = 0
    private var crossLowL = 0.0
    private var crossLowR = 0.0
    private var airL = 0.0
    private var airR = 0.0
    private var itdPos = 0
    private var erPos = 0

    /** Where the effect amount is heading (0 = off, 1 = full). Set by the processor before each buffer. */
    @Volatile
    var target = 0.0

    private var wet = 0.0
    private var wasIdle = true

    private fun nextPow2(n: Int): Int {
        var p = 1
        while (p < n) p = p shl 1
        return p
    }

    private fun resetState() {
        sideLow = 0.0; pseudoLow = 0.0; pseudoPos = 0; pseudoRing.fill(0.0); crossLowL = 0.0; crossLowR = 0.0; airL = 0.0; airR = 0.0
        itdL.fill(0.0); itdR.fill(0.0); erL.fill(0.0); erR.fill(0.0)
        itdPos = 0; erPos = 0
    }

    /**
     * New stream (seek, track change): clears the filter memory but jumps straight to the current
     * amount instead of fading in — a seek must not make the effect swell back in every time.
     */
    fun flush() {
        resetState()
        wet = target
        wasIdle = wet == 0.0
    }

    /** Reads [frames] stereo frames from [input] and writes the same number to [output] (both little-endian). */
    fun process(input: ByteBuffer, output: ByteBuffer, frames: Int) {
        val t = target

        if (t == 0.0 && wet == 0.0) {
            if (!wasIdle) {
                resetState()
                wasIdle = true
            }
            val oldLimit = input.limit()
            input.limit(input.position() + frames * 4)
            output.put(input)
            input.limit(oldLimit)
            return
        }
        wasIdle = false

        var w = wet
        val g = CROSSFEED
        val directNorm = 1.0 / (1.0 + g)
        for (n in 0 until frames) {
            w += (t - w) * slew
            if (abs(t - w) < 1e-4) w = t

            val xl = input.short * INV_PCM
            val xr = input.short * INV_PCM

            // 1. Mid/Side widening, highs only.
            val mid = 0.5 * (xl + xr)
            val side = 0.5 * (xl - xr)
            sideLow += sideLowCoef * (side - sideLow)
            pseudoRing[pseudoPos] = mid
            val delayedMid = pseudoRing[(pseudoPos - pseudoDelay) and pseudoMask]
            pseudoPos = (pseudoPos + 1) and pseudoMask
            pseudoLow += pseudoLowCoef * (delayedMid - pseudoLow)
            val pseudoSide = PSEUDO_GAIN * (delayedMid - pseudoLow)
            val wideSide = side + (WIDTH - 1.0) * (side - sideLow) + pseudoSide
            val wl = mid + wideSide
            val wr = mid - wideSide

            // 2. Crossfeed. direct = (x + g * highpassed x) / (1 + g); cross = g * delayed lowpassed other / (1 + g).
            crossLowL += crossLowCoef * (wl - crossLowL)
            crossLowR += crossLowCoef * (wr - crossLowR)
            val delayedL = itdL[(itdPos - itdSamples) and itdMask]
            val delayedR = itdR[(itdPos - itdSamples) and itdMask]
            itdL[itdPos] = crossLowL
            itdR[itdPos] = crossLowR
            itdPos = (itdPos + 1) and itdMask
            val earL = (wl + g * (wl - crossLowL) + g * delayedR) * directNorm
            val earR = (wr + g * (wr - crossLowR) + g * delayedL) * directNorm

            // 3. Early reflections, taken from the air-filtered ear signals (so they never smear the transients).
            airL += airCoef * (earL - airL)
            airR += airCoef * (earR - airR)
            erL[erPos] = airL
            erR[erPos] = airR
            var reflL = 0.0
            var reflR = 0.0
            for (k in 0 until tapCount) {
                reflL += REFLECTION_GAIN_SAME[k] * erL[(erPos - tapSame[k]) and erMask] +
                    REFLECTION_GAIN_CROSS[k] * erR[(erPos - tapCross[k]) and erMask]
                reflR += REFLECTION_GAIN_SAME[k] * erR[(erPos - tapSame[k]) and erMask] +
                    REFLECTION_GAIN_CROSS[k] * erL[(erPos - tapCross[k]) and erMask]
            }
            erPos = (erPos + 1) and erMask

            val trim = 1.0 - HEADROOM_TRIM * w
            val yl = (xl + w * (earL + reflL - xl)) * trim
            val yr = (xr + w * (earR + reflR - xr)) * trim
            output.putShort(toPcm16(softLimit(yl, LIMITER_KNEE)))
            output.putShort(toPcm16(softLimit(yr, LIMITER_KNEE)))
        }
        wet = w
    }
}
