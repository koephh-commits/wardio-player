package com.mwmods.wardio.audio

/**
 * Uniform-partitioned, overlap-add FFT convolution of a live STEREO audio stream against a fixed
 * (mono) impulse response (IR) — the standard technique real convolution-reverb plugins use, and
 * the reason a multi-second IR can run in real time on a phone.
 *
 * Why partitioning: the IR is chopped into equal-length pieces ("partitions"), each small enough
 * to run its own FFT once per audio block with low latency; the input block is convolved against
 * every partition and the delayed results summed. Work per block is spread evenly over time —
 * exactly the shape of load a weak CPU can sustain without an audio underrun.
 *
 * ## Both channels in ONE transform
 * The IR is real and is the same for the left and the right channel. Convolution is linear, so
 * packing the two channels into one complex signal `x = L + i·R` and convolving it with the real IR
 * `h` gives `x*h = (L*h) + i·(R*h)`: the real part of the result is the left channel's reverb and
 * the imaginary part is the right channel's. One forward FFT, one spectrum multiply-accumulate and
 * one inverse FFT therefore serve both channels — half the CPU and memory traffic of running one
 * engine per channel, which is what lets the High quality IR run on low-end phones.
 *
 * ## Kernel vs. live state split
 *  - [Kernel]: the IR's precomputed frequency-domain partitions. Expensive to build (one FFT per
 *    partition), immutable, and shareable between any number of live engines.
 *  - [PartitionedConvolution] itself: the live per-stream state (input spectrum history + overlap
 *    tails). Cheap to construct — just zero-filled arrays.
 *
 * This class does the DSP only and is unaware of Android or asset loading. It is NOT thread-safe:
 * one instance must only ever be touched from a single thread (the audio thread).
 */
class PartitionedConvolution(
    private val kernel: Kernel,
) {
    val blockSize: Int get() = kernel.blockSize

    /**
     * Precomputed, immutable frequency-domain IR partitions for one (impulse response, quality
     * level) pair. Safe to share across any number of concurrent [PartitionedConvolution]
     * instances (e.g. the primary and secondary crossfade slots at once) since it is never
     * mutated after construction.
     */
    class Kernel(impulseResponse: FloatArray, val blockSize: Int) {
        init {
            require(blockSize > 0 && (blockSize and (blockSize - 1)) == 0) {
                "blockSize must be a power of two, was $blockSize"
            }
        }

        // FFT size must be >= 2 * blockSize (linear, not circular, convolution per partition —
        // standard overlap-add requirement) and a power of two.
        val fftSize = blockSize * 2

        // Each partition is blockSize samples of IR, zero-padded to fftSize before its FFT is
        // precomputed once here and reused for every audio block, for every stream.
        val partitionCount = ((impulseResponse.size + blockSize - 1) / blockSize).coerceAtLeast(1)

        // Precomputed frequency-domain IR partitions: [partitionIndex][fftSize].
        val irPartitionsRe: Array<FloatArray> = Array(partitionCount) { FloatArray(fftSize) }
        val irPartitionsIm: Array<FloatArray> = Array(partitionCount) { FloatArray(fftSize) }

        init {
            val fft = FastFourierTransform(fftSize)
            for (p in 0 until partitionCount) {
                val start = p * blockSize
                val re = irPartitionsRe[p]
                val im = irPartitionsIm[p]
                for (i in 0 until blockSize) {
                    val srcIndex = start + i
                    re[i] = if (srcIndex < impulseResponse.size) impulseResponse[srcIndex] else 0f
                }
                // Upper half already zero (zero-padding for linear convolution) and im already zero.
                fft.transform(re, im, inverse = false)
            }
        }
    }

    private val fft = FastFourierTransform(kernel.fftSize)
    private val fftSize = kernel.fftSize
    private val blockLen = kernel.blockSize
    private val partitionCount = kernel.partitionCount

    // Circular history of past input blocks' spectra, one slot per partition (frequency-domain
    // delay line). Live per-stream state: starts silent.
    private val inputHistoryRe: Array<FloatArray> = Array(partitionCount) { FloatArray(fftSize) }
    private val inputHistoryIm: Array<FloatArray> = Array(partitionCount) { FloatArray(fftSize) }
    private var historyWritePos = 0

    // Scratch buffers reused every block — no per-block allocation on the audio thread.
    private val scratchRe = FloatArray(fftSize)
    private val scratchIm = FloatArray(fftSize)
    private val accumRe = FloatArray(fftSize)
    private val accumIm = FloatArray(fftSize)

    // Overlap-add tails carried from the previous block into the next, one per channel
    // (real part = left channel, imaginary part = right channel).
    private val overlapTailL = FloatArray(blockLen)
    private val overlapTailR = FloatArray(blockLen)

    /**
     * Processes exactly [blockSize] stereo input frames and writes [blockSize] frames of the
     * convolved (wet-only) signal to [outL] / [outR]. The input arrays may be the same arrays as
     * the outputs. Must be called with successive, contiguous blocks of the stream.
     */
    fun processBlock(inL: FloatArray, inR: FloatArray, outL: FloatArray, outR: FloatArray) {
        // 1) Forward FFT of the new input block (L in the real part, R in the imaginary part,
        //    zero-padded into the upper half) into the history slot of the oldest block.
        val curRe = inputHistoryRe[historyWritePos]
        val curIm = inputHistoryIm[historyWritePos]
        for (i in 0 until blockLen) {
            curRe[i] = inL[i]
            curIm[i] = inR[i]
        }
        for (i in blockLen until fftSize) {
            curRe[i] = 0f
            curIm[i] = 0f
        }
        fft.transform(curRe, curIm, inverse = false)

        // 2) Multiply-accumulate every history spectrum against the matching IR partition
        //    (complex multiply = convolution in the time domain). Partition p of the IR pairs
        //    with the input block from p blocks ago.
        accumRe.fill(0f)
        accumIm.fill(0f)
        val irRe = kernel.irPartitionsRe
        val irIm = kernel.irPartitionsIm
        var histIndex = historyWritePos
        for (p in 0 until partitionCount) {
            val hRe = inputHistoryRe[histIndex]
            val hIm = inputHistoryIm[histIndex]
            val iRe = irRe[p]
            val iIm = irIm[p]
            for (k in 0 until fftSize) {
                val a = hRe[k]
                val b = hIm[k]
                val c = iRe[k]
                val d = iIm[k]
                accumRe[k] += a * c - b * d
                accumIm[k] += a * d + b * c
            }
            histIndex = if (histIndex == 0) partitionCount - 1 else histIndex - 1
        }
        historyWritePos = if (historyWritePos + 1 == partitionCount) 0 else historyWritePos + 1

        // 3) Inverse FFT of the accumulated spectrum back to the time domain.
        System.arraycopy(accumRe, 0, scratchRe, 0, fftSize)
        System.arraycopy(accumIm, 0, scratchIm, 0, fftSize)
        fft.transform(scratchRe, scratchIm, inverse = true)
        val scale = 1f / fftSize

        // 4) Overlap-add: this block's output is (this transform's first half + the previous
        //    transform's carried-over second half); then stash this transform's second half.
        for (i in 0 until blockLen) {
            outL[i] = scratchRe[i] * scale + overlapTailL[i]
            outR[i] = scratchIm[i] * scale + overlapTailR[i]
        }
        for (i in 0 until blockLen) {
            overlapTailL[i] = scratchRe[blockLen + i] * scale
            overlapTailR[i] = scratchIm[blockLen + i] * scale
        }
    }

    /** Resets all history/overlap state, e.g. on seek or stream flush, so a stale tail can't bleed into new audio. */
    fun reset() {
        for (p in 0 until partitionCount) {
            inputHistoryRe[p].fill(0f)
            inputHistoryIm[p].fill(0f)
        }
        overlapTailL.fill(0f)
        overlapTailR.fill(0f)
        historyWritePos = 0
    }
}
