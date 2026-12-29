package com.mwmods.wardio.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * One second-order IIR section (transposed direct form II) computed in double precision.
 *
 * Double precision matters here: the bass filters sit at ~100 Hz on a 44.1/48 kHz stream, which
 * puts their poles very close to the unit circle. In single precision that gives audible noise
 * and, with long-running streams, drift; in double it is rock solid.
 *
 * The coefficient formulas are the ones from Robert Bristow-Johnson's public "Audio EQ Cookbook"
 * (the de-facto reference used by almost every open-source equalizer).
 *
 * No Android or Media3 classes are used on purpose, so the DSP can be unit-tested on a plain JVM.
 */
internal class Biquad {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var z1 = 0.0
    private var z2 = 0.0

    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    private fun set(nb0: Double, nb1: Double, nb2: Double, a0: Double, na1: Double, na2: Double) {
        val inv = 1.0 / a0
        b0 = nb0 * inv
        b1 = nb1 * inv
        b2 = nb2 * inv
        a1 = na1 * inv
        a2 = na2 * inv
    }

    /** Low-shelf: [gainDb] below [freq], flat above. [slope] 1.0 is the steepest shelf without overshoot. */
    fun setLowShelf(sampleRate: Double, freq: Double, gainDb: Double, slope: Double = 1.0) {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * clampFreq(sampleRate, freq) / sampleRate
        val cw = cos(w0)
        val sw = sin(w0)
        val alpha = sw / 2.0 * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
        val tsa = 2.0 * sqrt(a) * alpha
        set(
            a * ((a + 1.0) - (a - 1.0) * cw + tsa),
            2.0 * a * ((a - 1.0) - (a + 1.0) * cw),
            a * ((a + 1.0) - (a - 1.0) * cw - tsa),
            (a + 1.0) + (a - 1.0) * cw + tsa,
            -2.0 * ((a - 1.0) + (a + 1.0) * cw),
            (a + 1.0) + (a - 1.0) * cw - tsa,
        )
    }

    fun setLowPass(sampleRate: Double, freq: Double, q: Double = BUTTERWORTH_Q) {
        val w0 = 2.0 * PI * clampFreq(sampleRate, freq) / sampleRate
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        set((1.0 - cw) / 2.0, 1.0 - cw, (1.0 - cw) / 2.0, 1.0 + alpha, -2.0 * cw, 1.0 - alpha)
    }

    fun setHighPass(sampleRate: Double, freq: Double, q: Double = BUTTERWORTH_Q) {
        val w0 = 2.0 * PI * clampFreq(sampleRate, freq) / sampleRate
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        set((1.0 + cw) / 2.0, -(1.0 + cw), (1.0 + cw) / 2.0, 1.0 + alpha, -2.0 * cw, 1.0 - alpha)
    }

    /** Peaking EQ (bell): boosts or cuts [gainDb] centred at [freq] with width controlled by [q]. */
    fun setPeakingEq(sampleRate: Double, freq: Double, gainDb: Double, q: Double = 1.0) {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * clampFreq(sampleRate, freq) / sampleRate
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        set(
            1.0 + alpha * a,
            -2.0 * cw,
            1.0 - alpha * a,
            1.0 + alpha / a,
            -2.0 * cw,
            1.0 - alpha / a,
        )
    }

    private fun clampFreq(sampleRate: Double, freq: Double): Double =
        freq.coerceIn(1.0, sampleRate * 0.45)

    companion object {
        const val BUTTERWORTH_Q = 0.7071067811865476
    }
}

/**
 * Smooth saturation that only touches the part of the signal above [knee] (0..1 of full scale):
 * identical to the input below the knee, then bends toward — and never reaches — full scale.
 * The slope is continuous at the knee, so there is no audible "edge" where it starts to act.
 * It replaces the hard clip a boosted signal would otherwise hit at the 16-bit limit.
 */
internal fun softLimit(x: Double, knee: Double): Double {
    val ax = abs(x)
    if (ax <= knee) return x
    val room = 1.0 - knee
    val y = knee + room * tanh((ax - knee) / room)
    return if (x < 0.0) -y else y
}

/** Rounds a -1..1 sample to 16-bit, clamped (the limiter keeps it inside anyway; this is a guard). */
internal fun toPcm16(x: Double): Short {
    val v = Math.round(x * 32768.0)
    return (if (v > 32767L) 32767L else if (v < -32768L) -32768L else v).toInt().toShort()
}
