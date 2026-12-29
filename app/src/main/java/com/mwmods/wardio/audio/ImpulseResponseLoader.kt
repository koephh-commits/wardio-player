package com.mwmods.wardio.audio

import android.content.Context
import java.io.BufferedInputStream
import java.io.InputStream
import kotlin.math.min

/**
 * Decodes a 16-bit PCM WAV impulse response bundled as an Android asset into normalized
 * (-1f..1f) mono float samples ready for [PartitionedConvolution], and can [resample] them to
 * match whatever sample rate the current playback session actually uses.
 *
 * Impulse responses are decoded to mono (channels averaged) rather than kept stereo: the IRs
 * bundled with Wardio (large_long_echo_hall, musikvereinsaal, etc.) are room recordings, and
 * this engine reuses [ReverbAudioProcessor]'s existing approach of applying independent
 * per-channel processing rather than a true stereo IR — that keeps CPU cost identical to a
 * mono convolution run twice (once per channel) instead of the ~4x cost a true stereo
 * (4-path: LL/LR/RL/RR) convolution would need.
 */
object ImpulseResponseLoader {

    data class DecodedIr(
        val samples: FloatArray,
        val sourceSampleRate: Int,
    )

    /**
     * Reads and fully decodes a WAV asset. Throws on malformed/unsupported WAV data — callers
     * should catch and fall back to the algorithmic reverb rather than let a bad asset crash
     * playback.
     */
    fun loadFromAsset(context: Context, assetPath: String): DecodedIr {
        context.assets.open(assetPath).use { raw ->
            BufferedInputStream(raw).use { input ->
                return decodeWav(input)
            }
        }
    }

    /**
     * Truncates (does not resample) decoded IR samples to at most [capSeconds] (pass
     * [Float.MAX_VALUE] for no cap — the full recorded tail), applying a short linear fade-out
     * over the last few milliseconds so the cut doesn't leave an audible click where the tail
     * was chopped off.
     */
    fun applyLengthCap(ir: DecodedIr, capSeconds: Float): FloatArray {
        if (capSeconds == Float.MAX_VALUE) return ir.samples

        val capSamples = min((capSeconds * ir.sourceSampleRate).toInt(), ir.samples.size)
        if (capSamples <= 0) return FloatArray(0)
        if (capSamples >= ir.samples.size) return ir.samples

        val result = ir.samples.copyOf(capSamples)
        // Fade the last ~15ms to zero to avoid a truncation click; shorter than 15ms if the
        // capped IR itself is very short.
        val fadeSamples = min((0.015f * ir.sourceSampleRate).toInt(), capSamples)
        val fadeStart = capSamples - fadeSamples
        for (i in fadeStart until capSamples) {
            val fadeGain = 1f - (i - fadeStart).toFloat() / fadeSamples
            result[i] *= fadeGain
        }
        return result
    }

    /**
     * Resamples [samples] from [fromRate] to [toRate] using Catmull-Rom cubic Hermite
     * interpolation. The bundled IRs are all authored at 44.1kHz, but the actual playback
     * session's sample rate depends on the source audio file being played (ExoPlayer/MediaCodec
     * report whatever the decoded track's native rate is — commonly 44100 or 48000, occasionally
     * others for lower-bitrate files) and is not something this engine controls. Rejecting
     * convolution outright on a mismatch — the previous behavior — meant the real-IR reverb
     * silently fell back to dry audio for any song whose decoded rate happened not to be exactly
     * 44100Hz, which in practice was most songs rather than a rare edge case.
     *
     * Cubic (4-point) rather than linear (2-point) interpolation: linear interpolation is the
     * lowest-quality resampling method in common use — its frequency response rolls off slowly
     * enough to let aliasing/imaging artifacts through, which is exactly why Android's own audio
     * stack resamples with windowed-sinc FIR filters rather than linear, and why DSP references
     * consistently rank linear below cubic below sinc for resampling quality. A full sinc
     * resampler is unwarranted here — it needs a precomputed multi-tap filter bank and is built
     * for continuous, arbitrary-ratio streaming resampling — but cubic Hermite is a well-known,
     * cheap step up that meaningfully tightens the passband/stopband transition over linear
     * using only the four samples already at hand, with no FFT, no filter design, and no extra
     * memory beyond the input itself. This matters more here than the "it's just a kernel"
     * reasoning alone would suggest: the resampled result becomes every partition of the
     * convolution kernel (see [PartitionedConvolution.Kernel]), so any resampling artifact is
     * baked into the reverb's tonal character for as long as that (space, quality) kernel is in
     * use — worth the extra few multiply-adds per sample considering this runs once per
     * (space, quality) build rather than per audio block, so it costs nothing at playback time.
     */
    fun resample(samples: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        if (fromRate == toRate || samples.isEmpty()) return samples
        val ratio = toRate.toDouble() / fromRate.toDouble()
        val outLength = (samples.size * ratio).toInt().coerceAtLeast(1)
        val result = FloatArray(outLength)
        val lastIndex = samples.size - 1
        for (i in 0 until outLength) {
            val srcPos = i / ratio
            val i1 = srcPos.toInt().coerceIn(0, lastIndex)
            val frac = (srcPos - i1).toFloat()
            // Catmull-Rom needs one sample on either side of the [i1, i2] segment being
            // interpolated; clamping at the array edges repeats the boundary sample, which is
            // the standard "clamped" treatment for a finite-length signal (no wraparound, no
            // out-of-bounds access).
            val i0 = (i1 - 1).coerceAtLeast(0)
            val i2 = (i1 + 1).coerceAtMost(lastIndex)
            val i3 = (i1 + 2).coerceAtMost(lastIndex)
            result[i] = catmullRom(samples[i0], samples[i1], samples[i2], samples[i3], frac)
        }
        return result
    }

    /**
     * Catmull-Rom cubic Hermite interpolation between [p1] and [p2] at fractional position [t]
     * (0..1), using [p0] and [p3] as the neighboring points that shape the curve's tangents.
     * Standard uniform Catmull-Rom formulation (tension = 0.5).
     */
    private fun catmullRom(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5f * (
            2f * p1 +
                (-p0 + p2) * t +
                (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
                (-p0 + 3f * p1 - 3f * p2 + p3) * t3
            )
    }

    private fun decodeWav(input: InputStream): DecodedIr {
        val header = ByteArray(12)
        readFully(input, header)
        require(header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte()) { "Not a RIFF file" }
        require(header[8] == 'W'.code.toByte() && header[9] == 'A'.code.toByte() &&
            header[10] == 'V'.code.toByte() && header[11] == 'E'.code.toByte()) { "Not a WAVE file" }

        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var pcmData: ByteArray? = null

        val chunkHeader = ByteArray(8)
        while (true) {
            val read = input.read(chunkHeader)
            if (read < 8) break // end of stream, no more chunks
            val chunkId = String(chunkHeader, 0, 4, Charsets.US_ASCII)
            val chunkSize = readLeInt(chunkHeader, 4)

            when (chunkId) {
                "fmt " -> {
                    val fmt = ByteArray(chunkSize)
                    readFully(input, fmt)
                    if ((chunkSize and 1) != 0) input.read()
                    // audioFormat at offset 0 (1 = PCM); we accept PCM only.
                    val audioFormat = readLeShort(fmt, 0)
                    require(audioFormat.toInt() == 1) { "Only uncompressed PCM WAV is supported, got format $audioFormat" }
                    channels = readLeShort(fmt, 2).toInt()
                    sampleRate = readLeInt(fmt, 4)
                    bitsPerSample = readLeShort(fmt, 14).toInt()
                }
                "data" -> {
                    val data = ByteArray(chunkSize)
                    readFully(input, data)
                    if ((chunkSize and 1) != 0) input.read()
                    pcmData = data
                }
                else -> {
                    // Skip unknown/irrelevant chunks (LIST, fact, etc.), padding to even size
                    // per the RIFF spec.
                    val skipSize = chunkSize + (chunkSize and 1)
                    var toSkip = skipSize.toLong()
                    val skipBuf = ByteArray(4096)
                    while (toSkip > 0) {
                        val n = input.read(skipBuf, 0, min(skipBuf.size.toLong(), toSkip).toInt())
                        if (n < 0) break
                        toSkip -= n
                    }
                }
            }
        }

        require(channels > 0 && sampleRate > 0) { "Missing or invalid fmt chunk" }
        require(bitsPerSample == 16) { "Only 16-bit PCM WAV is supported, got ${bitsPerSample}-bit" }
        val data = pcmData ?: throw IllegalArgumentException("Missing data chunk")

        val bytesPerFrame = 2 * channels
        val frameCount = data.size / bytesPerFrame
        val mono = FloatArray(frameCount)
        var pos = 0
        for (f in 0 until frameCount) {
            var sum = 0
            for (c in 0 until channels) {
                val lo = data[pos].toInt() and 0xFF
                val hi = data[pos + 1].toInt()
                sum += (hi shl 8) or lo
                pos += 2
            }
            mono[f] = (sum.toFloat() / channels) / 32768f
        }
        return DecodedIr(mono, sampleRate)
    }

    private fun readFully(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val n = input.read(buffer, offset, buffer.size - offset)
            if (n < 0) throw IllegalArgumentException("Unexpected end of WAV stream")
            offset += n
        }
    }

    private fun readLeShort(b: ByteArray, offset: Int): Short {
        return ((b[offset].toInt() and 0xFF) or ((b[offset + 1].toInt() and 0xFF) shl 8)).toShort()
    }

    private fun readLeInt(b: ByteArray, offset: Int): Int {
        return (b[offset].toInt() and 0xFF) or
            ((b[offset + 1].toInt() and 0xFF) shl 8) or
            ((b[offset + 2].toInt() and 0xFF) shl 16) or
            ((b[offset + 3].toInt() and 0xFF) shl 24)
    }
}
