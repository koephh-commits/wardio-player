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
 * 1. **Frequency-shaped Mid/Side widening**: the side signal is raised by up to [WIDTH] only
 *    above ~220 Hz so bass stays tight and centered. A gentle, band-limited dual-tap decorrelated
 *    copy of the mid signal adds subtle stereo air even to narrow recordings without metallic comb
 *    filtering, and cancels completely in a mono downmix.
 * 2. **Head-model crossfeed** (Bauer / libbs2b topology): each ear hears the opposite channel
 *    low-passed at 700 Hz (head shadow), attenuated by [CROSSFEED], and delayed by the real
 *    inter-aural time difference of speakers at +-30 degrees (~0.26 ms). The direct path gets the
 *    matching high-frequency compensation so centered vocals remain crisp and natural.
 * 3. **Band-limited early reflections**: four faint, decorrelated, high-cut & high-passed room
 *    reflections (11.7 to 38.9 ms) that add depth and air without boxy/hollow coloration.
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
        const val WIDTH = 2.05
        const val SIDE_CORNER_HZ = 220.0

        /**
         * Dual-tap decorrelated pseudo-stereo: two mutually-prime delayed copies of the mid signal,
         * band-limited to [PSEUDO_HIGHPASS_HZ]..[PSEUDO_LOWPASS_HZ], added in opposite polarity to
         * the side channel. Opens up narrow/mono tracks without single-tap comb-filter ringing.
         */
        const val PSEUDO_MS_A = 11.3
        const val PSEUDO_MS_B = 19.7
        const val PSEUDO_GAIN = 0.18
        const val PSEUDO_HIGHPASS_HZ = 700.0
        const val PSEUDO_LOWPASS_HZ = 6000.0

        /** Crossfeed: head-shadow cut-off, opposite-channel level, and real +-30 deg speaker ITD (~0.26 ms). */
        const val CROSSFEED_HZ = 700.0
        const val CROSSFEED = 0.36
        const val ITD_SECONDS = 0.00026

        /** Early reflections: band-limited air-absorption filters, then (delay in ms, gain) per tap. */
        const val REFLECTION_HIGHPASS_HZ = 280.0
        const val REFLECTION_LOWPASS_HZ = 5200.0
        val REFLECTION_MS_SAME = doubleArrayOf(11.7, 27.1)
        val REFLECTION_MS_CROSS = doubleArrayOf(19.3, 38.9)
        val REFLECTION_GAIN_SAME = doubleArrayOf(0.06, 0.04)
        val REFLECTION_GAIN_CROSS = doubleArrayOf(0.08, 0.06)

        /** Light output trim at full strength (0.14 = ~-1.3 dB) and soft-limiter knee. */
        const val HEADROOM_TRIM = 0.14
        const val LIMITER_KNEE = 0.88

        const val SLEW_SECONDS = 0.03
        private const val INV_PCM = 1.0 / 32768.0
    }

    private val fs = sampleRate.toDouble()

    private fun onePole(hz: Double): Double = 1.0 - exp(-2.0 * PI * hz.coerceAtMost(fs * 0.45) / fs)

    private val sideLowCoef = onePole(SIDE_CORNER_HZ)
    private val crossLowCoef = onePole(CROSSFEED_HZ)
    private val pseudoHpCoef = onePole(PSEUDO_HIGHPASS_HZ)
    private val pseudoLpCoef = onePole(PSEUDO_LOWPASS_HZ)
    private val reflHpCoef = onePole(REFLECTION_HIGHPASS_HZ)
    private val airCoef = onePole(REFLECTION_LOWPASS_HZ)
    private val slew = 1.0 - exp(-1.0 / (fs * SLEW_SECONDS))

    // Dual-tap delay line for the decorrelated pseudo-stereo copy of the mid signal.
    private val pseudoDelayA = (PSEUDO_MS_A * 0.001 * fs).roundToInt().coerceAtLeast(1)
    private val pseudoDelayB = (PSEUDO_MS_B * 0.001 * fs).roundToInt().coerceAtLeast(1)
    private val pseudoSize = nextPow2(maxOf(pseudoDelayA, pseudoDelayB) + 2)
    private val pseudoMask = pseudoSize - 1
    private val pseudoRing = DoubleArray(pseudoSize)

    // Inter-aural delay line for the low-passed cross signals (power-of-two ring, masked indexing).
    private val itdSamples = (ITD_SECONDS * fs).roundToInt().coerceAtLeast(1)
    private val itdSize = nextPow2(itdSamples + 1)
    private val itdMask = itdSize - 1
    private val itdL = DoubleArray(itdSize)
    private val itdR = DoubleArray(itdSize)

    // Early-reflection delay line (one ring per ear, holding the band-limited ear signal).
    private val tapCount = REFLECTION_MS_SAME.size
    private val tapSame = IntArray(tapCount) { (REFLECTION_MS_SAME[it] * 0.001 * fs).roundToInt().coerceAtLeast(1) }
    private val tapCross = IntArray(tapCount) { (REFLECTION_MS_CROSS[it] * 0.001 * fs).roundToInt().coerceAtLeast(1) }
    private val erSize = nextPow2((maxOf(tapSame.max(), tapCross.max())) + 2)
    private val erMask = erSize - 1
    private val erL = DoubleArray(erSize)
    private val erR = DoubleArray(erSize)

    private var sideLow = 0.0
    private var pseudoHpState = 0.0
    private var pseudoLpState = 0.0
    private var pseudoPos = 0
    private var crossLowL = 0.0
    private var crossLowR = 0.0
    private var reflHpL = 0.0
    private var reflHpR = 0.0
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
        sideLow = 0.0; pseudoHpState = 0.0; pseudoLpState = 0.0; pseudoPos = 0; pseudoRing.fill(0.0)
        crossLowL = 0.0; crossLowR = 0.0
        reflHpL = 0.0; reflHpR = 0.0; airL = 0.0; airR = 0.0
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

            // 1. Mid/Side widening above 220 Hz + dual-tap decorrelated pseudo-stereo air.
            val mid = 0.5 * (xl + xr)
            val side = 0.5 * (xl - xr)
            sideLow += sideLowCoef * (side - sideLow)

            pseudoRing[pseudoPos] = mid
            val tapA = pseudoRing[(pseudoPos - pseudoDelayA) and pseudoMask]
            val tapB = pseudoRing[(pseudoPos - pseudoDelayB) and pseudoMask]
            pseudoPos = (pseudoPos + 1) and pseudoMask
            val pseudoRaw = 0.65 * tapA - 0.35 * tapB
            pseudoHpState += pseudoHpCoef * (pseudoRaw - pseudoHpState)
            val pseudoHp = pseudoRaw - pseudoHpState
            pseudoLpState += pseudoLpCoef * (pseudoHp - pseudoLpState)
            val pseudoSide = PSEUDO_GAIN * pseudoLpState

            val wideSide = side + (WIDTH - 1.0) * (side - sideLow) + pseudoSide
            val wl = mid + wideSide
            val wr = mid - wideSide

            // 2. Bauer / bs2b head-model crossfeed with real ~0.26 ms speaker ITD.
            crossLowL += crossLowCoef * (wl - crossLowL)
            crossLowR += crossLowCoef * (wr - crossLowR)
            val delayedL = itdL[(itdPos - itdSamples) and itdMask]
            val delayedR = itdR[(itdPos - itdSamples) and itdMask]
            itdL[itdPos] = crossLowL
            itdR[itdPos] = crossLowR
            itdPos = (itdPos + 1) and itdMask
            val earL = (wl + g * (wl - crossLowL) + g * delayedR) * directNorm
            val earR = (wr + g * (wr - crossLowR) + g * delayedL) * directNorm

            // 3. Band-limited early reflections (280 Hz – 5.2 kHz) for crisp, non-boxy depth.
            reflHpL += reflHpCoef * (earL - reflHpL)
            reflHpR += reflHpCoef * (earR - reflHpR)
            airL += airCoef * ((earL - reflHpL) - airL)
            airR += airCoef * ((earR - reflHpR) - airR)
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
