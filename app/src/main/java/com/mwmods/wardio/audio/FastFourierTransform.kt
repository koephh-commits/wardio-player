package com.mwmods.wardio.audio

import kotlin.math.cos
import kotlin.math.sin

/**
 * A minimal, dependency-free, in-place radix-2 FFT operating on interleaved
 * real/imaginary float arrays. Used by [PartitionedConvolutionProcessor] to turn each
 * convolution partition from an O(blockSize * irLength) direct sum into an
 * O(n log n) transform — the difference between a long impulse response being
 * playable in real time on a weak device and not.
 *
 * All working buffers are pre-allocated once (in the constructor) and reused on every
 * call, so steady-state playback never triggers garbage collection from this class —
 * GC pauses are one of the most common causes of audible dropouts in a real-time audio
 * path on lower-end devices.
 */
class FastFourierTransform(val size: Int) {

    init {
        require(size > 0 && (size and (size - 1)) == 0) { "FFT size must be a power of two, was $size" }
    }

    private val cosTable = FloatArray(size / 2)
    private val sinTable = FloatArray(size / 2)
    private val bitReverseTable = IntArray(size)

    init {
        for (i in 0 until size / 2) {
            val angle = -2.0 * Math.PI * i / size
            cosTable[i] = cos(angle).toFloat()
            sinTable[i] = sin(angle).toFloat()
        }
        val bits = Integer.numberOfTrailingZeros(size)
        for (i in 0 until size) {
            bitReverseTable[i] = Integer.reverse(i) ushr (32 - bits)
        }
    }

    /**
     * In-place forward or inverse FFT. [re]/[im] must both have length [size].
     * For the inverse transform, the caller is responsible for the final 1/size scaling
     * (this lets convolution callers fold that scale into the same pass that also
     * applies makeup gain, avoiding an extra array traversal).
     */
    fun transform(re: FloatArray, im: FloatArray, inverse: Boolean) {
        // Bit-reversal permutation.
        for (i in 0 until size) {
            val j = bitReverseTable[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }

        val sign = if (inverse) 1f else -1f
        var halfLen = 1
        while (halfLen < size) {
            val step = size / (halfLen * 2)
            var i = 0
            while (i < size) {
                var k = 0
                for (j in i until i + halfLen) {
                    val tableIndex = k * step
                    val cosVal = cosTable[tableIndex]
                    val sinVal = sinTable[tableIndex] * sign * -1f // table built for forward; flip for inverse
                    val evenRe = re[j]
                    val evenIm = im[j]
                    val oddRe = re[j + halfLen]
                    val oddIm = im[j + halfLen]

                    val twiddleRe = oddRe * cosVal - oddIm * sinVal
                    val twiddleIm = oddRe * sinVal + oddIm * cosVal

                    re[j] = evenRe + twiddleRe
                    im[j] = evenIm + twiddleIm
                    re[j + halfLen] = evenRe - twiddleRe
                    im[j + halfLen] = evenIm - twiddleIm
                    k++
                }
                i += halfLen * 2
            }
            halfLen *= 2
        }
    }
}
