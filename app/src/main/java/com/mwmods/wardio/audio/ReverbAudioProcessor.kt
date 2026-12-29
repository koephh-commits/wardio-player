package com.mwmods.wardio.audio

import android.content.Context
import android.util.Log
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A single reverb engine with two interchangeable sound sources, controlled the exact same way:
 *
 *  - **Algorithmic** (the room presets, "Electronic Echo", ...): a self-contained Schroeder/Moorer
 *    style reverb (parallel comb filters feeding serial all-pass filters) that generates its tail
 *    purely from coefficients — no assets, no IR files.
 *  - **Real IR** (recorded halls played back as WAV impulse responses): convolves the signal with
 *    a real recorded impulse response using [PartitionedConvolution].
 *
 * Exactly one of the two is selected at a time: [setPreset] turns the IR off and [setIrSpace]
 * turns the algorithmic preset off.
 *
 * ## Threading rules (why this class was rewritten)
 * ExoPlayer calls [queueInput] / [onConfigure] / [onFlush] on its playback thread, while the
 * setters below are called from the UI thread at any moment (slider drags, preset chips, the
 * crossfade loop, "apply settings" after a track change...). The previous version rebuilt its
 * filter banks and convolution engines directly inside those setters, so the audio thread could
 * be in the middle of a buffer while the arrays it was using were replaced, resized or zeroed:
 * that produced clicks, stale-tail bursts, an IR that stayed silent after it was selected, and in
 * the worst case an exception inside the audio pipeline (which the player reports as a playback
 * error and skips the song).
 *
 * Now the rules are simple:
 *  - Setters only write `@Volatile` parameters (or hand over a ready, immutable engine). They never
 *    touch any state the audio thread is using.
 *  - All DSP state is created, cleared and mutated **only** on the playback thread.
 *  - Expensive work (decoding a WAV and building the IR's FFT kernel) runs on a background
 *    thread and is cached ([kernelCache]), so a track change reuses the kernel instantly and
 *    never stalls the audio thread.
 *  - Every parameter change that could click (wet level, engine on/off, damping, width, pre-delay)
 *    is slewed/smoothed on the audio thread.
 *  - The stream length never changes: exactly as many frames leave this processor as enter it,
 *    in both modes. The IR path delays only the *wet* signal (by one block); the dry signal is
 *    passed straight through, so switching modes can never drop or repeat samples.
 *  - The final mix goes through a continuous soft limiter instead of a hard clip, and a failure
 *    inside the effect falls back to a dry pass-through instead of killing playback.
 */
@UnstableApi
class ReverbAudioProcessor(
    private val context: Context? = null,
) : BaseAudioProcessor() {

    /** Everything a preset seeds; every field here is also a live, independently adjustable parameter. */
    data class RoomParams(
        val decayMs: Int,
        // Comb filter feedback gains (0..1) — higher = longer, denser decay.
        val combFeedback: Float,
        // Wet/dry mix (0 = dry only, 1 = wet only).
        val wetLevel: Float,
        // Legacy single-coefficient damping, kept only as the seed value manual mode
        // splits into highDamping/lowDamping below.
        val damping: Float,
        val preDelayMs: Float = 0f,
        // High-frequency absorption in the feedback path (0 = none, 1 = heavy — warm acoustic damping).
        val highDamping: Float = damping,
        // Low-frequency absorption in the feedback path (0 = full bass sustain, 1 = tight clean bass).
        val lowDamping: Float = 0f,
        // 3D stereo width multiplier (0 = mono, 1.0 = standard stereo, >1.0 = wide spatial immersion).
        val stereoWidth: Float = 1.0f,
        // Early reflections level (simulates wall reflections before the diffuse tail sets in).
        val earlyReflectionsLevel: Float = 0.25f,
    )

    /**
     * One of the six bundled real-IR spaces the user can pick via [setIrSpace].
     *
     * [levelGain] is a fixed loudness calibration for the raw recording. The WAVs are stored at a
     * high level, so convolving against them as-is makes the wet signal 14-25 dB LOUDER than the
     * dry music (worst: "Going Home"), which drowned the song and hit the soft limiter even at the
     * default 30% wet. Each value is 1 / (RMS gain of that IR measured on pink noise, i.e. music-like
     * spectrum, at 44.1 kHz), so the wet-only signal ends up at the same level as the dry one and
     * the wet slider is a true dry/wet balance with the same loudness for every space.
     */
    data class IrSpace(val assetPath: String, val displayName: String, val levelGain: Float)

    companion object {
        private const val TAG = "ReverbAudioProcessor"

        const val ELECTRONIC_ECHO_PRESET = 8
        const val MIN_ECHO_DELAY_MS = 110f
        const val MAX_ECHO_DELAY_MS = 430f

        /** Maps the 0..100ms pre-delay slider into a musical stereo echo delay time when Electronic Echo is active. */
        fun echoDelayMsForPreDelay(preDelayMs: Float): Float {
            val t = (preDelayMs / MAX_PRE_DELAY_MS).coerceIn(0f, 1f)
            return MIN_ECHO_DELAY_MS + t * (MAX_ECHO_DELAY_MS - MIN_ECHO_DELAY_MS)
        }

        private val PRESETS = mapOf(
            0 to null, // None / Off
            1 to RoomParams(decayMs = 550, combFeedback = 0.68f, wetLevel = 0.22f, damping = 0.36f, preDelayMs = 8f, lowDamping = 0.14f, stereoWidth = 1.0f, earlyReflectionsLevel = 0.24f),    // Small Room
            2 to RoomParams(decayMs = 1050, combFeedback = 0.76f, wetLevel = 0.25f, damping = 0.30f, preDelayMs = 14f, lowDamping = 0.16f, stereoWidth = 1.08f, earlyReflectionsLevel = 0.26f),  // Medium Room
            3 to RoomParams(decayMs = 1650, combFeedback = 0.82f, wetLevel = 0.28f, damping = 0.24f, preDelayMs = 22f, lowDamping = 0.18f, stereoWidth = 1.14f, earlyReflectionsLevel = 0.28f),   // Large Room
            4 to RoomParams(decayMs = 2400, combFeedback = 0.86f, wetLevel = 0.30f, damping = 0.20f, preDelayMs = 30f, lowDamping = 0.20f, stereoWidth = 1.20f, earlyReflectionsLevel = 0.30f),  // Medium Hall
            5 to RoomParams(decayMs = 3600, combFeedback = 0.90f, wetLevel = 0.32f, damping = 0.18f, preDelayMs = 42f, lowDamping = 0.22f, stereoWidth = 1.25f, earlyReflectionsLevel = 0.32f),   // Large Hall
            6 to RoomParams(decayMs = 1800, combFeedback = 0.84f, wetLevel = 0.28f, damping = 0.12f, preDelayMs = 6f, lowDamping = 0.12f, stereoWidth = 1.32f, earlyReflectionsLevel = 0.18f),   // Plate
            7 to RoomParams(decayMs = 5200, combFeedback = 0.93f, wetLevel = 0.34f, damping = 0.16f, preDelayMs = 55f, lowDamping = 0.24f, stereoWidth = 1.36f, earlyReflectionsLevel = 0.34f),   // Cathedral
            8 to RoomParams(decayMs = 2400, combFeedback = 0.82f, wetLevel = 0.36f, damping = 0.28f, preDelayMs = 68f, lowDamping = 0.24f, stereoWidth = 1.35f, earlyReflectionsLevel = 0.30f),   // Electronic Echo (Stereo Ping-Pong + Shimmer Wash)
        )

        val presetNames = listOf(
            "None", "Small Room", "Medium Room", "Large Room",
            "Medium Hall", "Large Hall", "Plate", "Cathedral", "Electronic Echo"
        )
        val presetValues = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8)

        const val MAX_PRE_DELAY_MS = 100f

        /** Returns a preset's raw default parameters (not the live/possibly-overridden ones), or null for preset 0 ("None"). */
        fun getDefaultParams(preset: Int): RoomParams? = PRESETS[preset]

        // Real-IR spaces bundled as assets
        val AVAILABLE_IR_SPACES = listOf(
            IrSpace("reverb_ir/small_drum_room.wav", "Drum Room", 0.1327f),
            IrSpace("reverb_ir/five_columns.wav", "Five Columns", 0.1218f),
            IrSpace("reverb_ir/musikvereinsaal.wav", "Musikvereinsaal", 0.0986f),
            IrSpace("reverb_ir/going_home.wav", "Going Home", 0.0560f),
            IrSpace("reverb_ir/derlon_sanctuary.wav", "Derlon Sanctuary", 0.2009f),
            IrSpace("reverb_ir/large_long_echo_hall.wav", "Large Echo Hall", 0.0710f),
        )

        // High: the full recorded IR. The block size is 1024 (was 512): the stereo-packed engine
        // below does one transform for both channels, and the bigger block halves the number of
        // spectrum passes per second, which is what makes the full-length IR affordable on a
        // low-end CPU. It only delays the wet signal by ~23 ms (like a small pre-delay).
        // Low: a 1 s tail with big blocks, the lightest option.
        private const val HIGH_QUALITY_IR_CAP_SECONDS = Float.MAX_VALUE
        private const val HIGH_QUALITY_BLOCK_SIZE = 1024
        private const val LOW_QUALITY_IR_CAP_SECONDS = 1.0f
        private const val LOW_QUALITY_BLOCK_SIZE = 2048

        // Builds IR kernels (WAV decode + one FFT per partition) off every audio/UI thread, one
        // at a time, and keeps the last couple of them so a new track / crossfade slot reuses a
        // kernel instantly instead of rebuilding it on every track change.
        private const val MAX_CACHED_KERNELS = 2
        private val irExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "wardio-ir-build").apply { isDaemon = true }
        }
        private val kernelCache = object : LinkedHashMap<Long, PartitionedConvolution.Kernel>(4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, PartitionedConvolution.Kernel>?): Boolean =
                size > MAX_CACHED_KERNELS
        }

        // rate is < 2,000,000 Hz, so the three fields never overlap.
        private fun kernelKey(space: Int, highQuality: Boolean, rate: Int): Long =
            (space + 1).toLong() * 4_000_000L + (if (highQuality) 2_000_000L else 0L) + rate.toLong()

        @Synchronized
        private fun cachedKernel(key: Long): PartitionedConvolution.Kernel? = kernelCache[key]

        @Synchronized
        private fun storeKernel(key: Long, kernel: PartitionedConvolution.Kernel) {
            kernelCache[key] = kernel
        }

        /** Decodes + builds one kernel (slow). Only ever called from [irExecutor]. */
        private fun buildKernel(context: Context, space: Int, highQuality: Boolean, rate: Int): PartitionedConvolution.Kernel? {
            val key = kernelKey(space, highQuality, rate)
            cachedKernel(key)?.let { return it }

            val ir = AVAILABLE_IR_SPACES[space]
            val decoded = ImpulseResponseLoader.loadFromAsset(context, ir.assetPath)
            val atSessionRate = ImpulseResponseLoader.resample(decoded.samples, decoded.sourceSampleRate, rate)
            val resampled = ImpulseResponseLoader.DecodedIr(atSessionRate, rate)
            val capSeconds = if (highQuality) HIGH_QUALITY_IR_CAP_SECONDS else LOW_QUALITY_IR_CAP_SECONDS
            val blockSize = if (highQuality) HIGH_QUALITY_BLOCK_SIZE else LOW_QUALITY_BLOCK_SIZE
            val capped = ImpulseResponseLoader.applyLengthCap(resampled, capSeconds)
            if (capped.isEmpty()) return null
            // Level calibration (see IrSpace.levelGain). A denser IR (higher session rate than the
            // 44.1 kHz source) sums more samples, so the gain is scaled by sourceRate / sessionRate
            // to keep the wet loudness identical at every output sample rate.
            val gain = ir.levelGain * (decoded.sourceSampleRate.toFloat() / rate.toFloat())
            val calibrated = FloatArray(capped.size) { capped[it] * gain }
            val kernel = PartitionedConvolution.Kernel(calibrated, blockSize)
            storeKernel(key, kernel)
            Log.i(TAG, "IR kernel ready: ${ir.displayName} (${if (highQuality) "High" else "Low"}) at ${rate}Hz (source ${decoded.sourceSampleRate}Hz)")
            return kernel
        }
    }

    // ---------------------------------------------------------------------------------------
    // DSP building blocks. Everything below is touched ONLY by the playback thread.
    // ---------------------------------------------------------------------------------------

    private class Comb(size: Int) {
        val buffer = FloatArray(size)
        var index = 0
        var lowPassState = 0f
        var highPassState = 0f
        var highPassPrevIn = 0f

        fun clear() {
            buffer.fill(0f)
            index = 0
            lowPassState = 0f
            highPassState = 0f
            highPassPrevIn = 0f
        }
    }

    private class AllPass(
        private val nominalSize: Int,
        private val modDepthSamples: Float,
        private val modStepRad: Float,
        initialPhaseRad: Float,
    ) {
        private val maxOffset = modDepthSamples.toInt() + 2
        val buffer = FloatArray(nominalSize + maxOffset * 2 + 4)
        var index = 0
        private var phase = initialPhaseRad

        fun process(input: Float): Float {
            phase += modStepRad
            if (phase >= TWO_PI) phase -= TWO_PI
            val delay = (nominalSize + sin(phase) * modDepthSamples).coerceIn(2f, (buffer.size - 3).toFloat())
            val whole = delay.toInt()
            val frac = delay - whole
            var r0 = index - whole
            if (r0 < 0) r0 += buffer.size
            var r1 = r0 - 1
            if (r1 < 0) r1 += buffer.size
            val bufOut = buffer[r0] * (1f - frac) + buffer[r1] * frac

            val apOut = -ALLPASS_GAIN * input + bufOut
            buffer[index] = sane(input + bufOut * ALLPASS_GAIN)
            index = if (index + 1 == buffer.size) 0 else index + 1
            return apOut
        }

        fun clear() {
            buffer.fill(0f)
            index = 0
        }
    }

    /** Multi-tap early reflection delay line simulating discrete room boundary scattering scaled by room size. */
    private class EarlyReflections(private val sampleRate: Int) {
        private val bufferSize = ((0.180f) * sampleRate).toInt().coerceAtLeast(128)
        private val bufferL = FloatArray(bufferSize)
        private val bufferR = FloatArray(bufferSize)
        private var writeIndex = 0

        private val baseTapSecondsL = floatArrayOf(0.0093f, 0.0215f, 0.0347f, 0.0489f, 0.0632f, 0.0814f)
        private val baseTapSecondsR = floatArrayOf(0.0124f, 0.0258f, 0.0392f, 0.0536f, 0.0691f, 0.0872f)
        private val tapGainsL = floatArrayOf(0.65f, -0.45f, 0.35f, -0.25f, 0.20f, -0.15f)
        private val tapGainsR = floatArrayOf(0.60f, 0.45f, -0.35f, 0.30f, -0.22f, 0.16f)
        private val maxTap = bufferSize - 2

        // Results of the last process() call (plain fields avoid per-frame Pair boxing on audio thread).
        var outL = 0f
            private set
        var outR = 0f
            private set

        fun process(inL: Float, inR: Float, roomScale: Float) {
            bufferL[writeIndex] = inL
            bufferR[writeIndex] = inR

            var oL = 0f
            var oR = 0f
            val scale = roomScale.coerceIn(0.55f, 1.45f) * sampleRate
            for (i in baseTapSecondsL.indices) {
                val tapL = (baseTapSecondsL[i] * scale).toInt().coerceIn(1, maxTap)
                val tapR = (baseTapSecondsR[i] * scale).toInt().coerceIn(1, maxTap)
                var readL = writeIndex - tapL
                if (readL < 0) readL += bufferSize
                var readR = writeIndex - tapR
                if (readR < 0) readR += bufferSize

                val l = bufferL[readL]
                val r = bufferR[readR]
                oL += l * tapGainsL[i] + r * (tapGainsL[i] * 0.3f)
                oR += r * tapGainsR[i] + l * (tapGainsR[i] * 0.3f)
            }

            writeIndex++
            if (writeIndex == bufferSize) writeIndex = 0
            outL = oL
            outR = oR
        }

        fun clear() {
            bufferL.fill(0f)
            bufferR.fill(0f)
            writeIndex = 0
            outL = 0f
            outR = 0f
        }
    }

    /**
     * Warm stereo ping-pong echo delay line for the Electronic Echo preset (8).
     * Includes interpolated delay slewing (click-free slider drags), subtle analog drift LFO,
     * low/high feedback damping, and soft tape-style saturation so repeats stay musical.
     */
    private class StereoEchoLine(private val sampleRate: Int) {
        private val maxSamples = ((MAX_ECHO_DELAY_MS / 1000f) * sampleRate).toInt() + 16
        private val bufL = FloatArray(maxSamples)
        private val bufR = FloatArray(maxSamples)
        private var writeIndex = 0
        private var currentDelay = ((echoDelayMsForPreDelay(68f) / 1000f) * sampleRate)
        private var lpL = 0f
        private var lpR = 0f
        private var hpStateL = 0f
        private var hpPrevL = 0f
        private var hpStateR = 0f
        private var hpPrevR = 0f
        private var driftPhase = 0f
        private val driftStep = (TWO_PI * 0.27f) / sampleRate
        private val driftDepth = 0.00022f * sampleRate // subtle ±0.22ms tape warmth

        var outL = 0f
            private set
        var outR = 0f
            private set

        fun process(
            inL: Float,
            inR: Float,
            targetDelaySamples: Float,
            feedback: Float,
            dampLp: Float,
            hpCoeff: Float,
            pingPong: Float,
        ) {
            val target = targetDelaySamples.coerceIn(16f, (maxSamples - 8).toFloat())
            currentDelay += (target - currentDelay) * 0.0012f

            driftPhase += driftStep
            if (driftPhase >= TWO_PI) driftPhase -= TWO_PI
            val mod = sin(driftPhase) * driftDepth

            val delayL = (currentDelay + mod).coerceIn(8f, (maxSamples - 4).toFloat())
            val delayR = (currentDelay - mod).coerceIn(8f, (maxSamples - 4).toFloat())

            val rawL = readInterp(bufL, delayL)
            val rawR = readInterp(bufR, delayR)

            // Damping + high-pass inside the feedback loop gives clean, warm fading repeats.
            lpL = sane(rawL * (1f - dampLp) + lpL * dampLp)
            lpR = sane(rawR * (1f - dampLp) + lpR * dampLp)
            val hpL = sane(hpCoeff * (hpStateL + lpL - hpPrevL))
            hpPrevL = lpL
            hpStateL = hpL
            val hpR = sane(hpCoeff * (hpStateR + lpR - hpPrevR))
            hpPrevR = lpR
            hpStateR = hpR

            val satL = softFbClip(hpL * feedback)
            val satR = softFbClip(hpR * feedback)

            val pp = pingPong.coerceIn(0f, 1f)
            val monoIn = (inL + inR) * 0.5f
            val seedL = inL * (1f - pp) + monoIn * pp
            val seedR = inR * (1f - pp)

            bufL[writeIndex] = sane(seedL + satL * (1f - pp) + satR * pp)
            bufR[writeIndex] = sane(seedR + satR * (1f - pp) + satL * pp)

            writeIndex++
            if (writeIndex == maxSamples) writeIndex = 0
            outL = rawL
            outR = rawR
        }

        private fun readInterp(buf: FloatArray, delay: Float): Float {
            val whole = delay.toInt()
            val frac = delay - whole
            var i0 = writeIndex - whole
            if (i0 < 0) i0 += buf.size
            var i1 = i0 - 1
            if (i1 < 0) i1 += buf.size
            return buf[i0] * (1f - frac) + buf[i1] * frac
        }

        fun clear(delaySamples: Float) {
            bufL.fill(0f)
            bufR.fill(0f)
            writeIndex = 0
            currentDelay = delaySamples.coerceIn(16f, (maxSamples - 8).toFloat())
            lpL = 0f
            lpR = 0f
            hpStateL = 0f
            hpPrevL = 0f
            hpStateR = 0f
            hpPrevR = 0f
            outL = 0f
            outR = 0f
        }
    }

    /**
     * Pre-delay line with a fixed-size buffer (the maximum pre-delay), so moving the pre-delay
     * never reallocates or zeroes anything. The delay itself glides to its target a fraction of a
     * sample at a time with linear interpolation, so a slider drag can't create a step in the
     * signal feeding the reverb tank.
     */
    private class PreDelayLine(maxDelaySamples: Int) {
        private val buffer = FloatArray(maxDelaySamples + 4)
        private var writeIndex = 0
        private var current = 1f

        fun process(input: Float, target: Float): Float {
            buffer[writeIndex] = input

            if (current < target) {
                current += PRE_DELAY_SLEW
                if (current > target) current = target
            } else if (current > target) {
                current -= PRE_DELAY_SLEW
                if (current < target) current = target
            }

            val whole = current.toInt()
            val frac = current - whole
            var i0 = writeIndex - whole
            if (i0 < 0) i0 += buffer.size
            var i1 = i0 - 1
            if (i1 < 0) i1 += buffer.size
            val out = buffer[i0] * (1f - frac) + buffer[i1] * frac

            writeIndex++
            if (writeIndex == buffer.size) writeIndex = 0
            return out
        }

        fun clear(target: Float) {
            buffer.fill(0f)
            writeIndex = 0
            current = target
        }
    }

    /** The complete algorithmic reverb & stereo echo engine for one sample rate / channel count. */
    private class AlgoState(val sampleRate: Int, val channelCount: Int) {
        val combs: Array<Array<Comb>> = Array(channelCount) { channelIndex ->
            Array(COMB_DELAYS_MS.size) { i ->
                val detune = if (channelIndex == 0) 1.0f else 1.035f
                val targetSamples = ((COMB_DELAYS_MS[i] * detune / 1000f) * sampleRate).roundToInt()
                Comb(nearestPrime(targetSamples))
            }
        }
        // Per-comb delay times in seconds (used to compute true uniform RT60 feedback per comb).
        private val combDelaySeconds: Array<FloatArray> = Array(channelCount) { ch ->
            FloatArray(COMB_DELAYS_MS.size) { i -> combs[ch][i].buffer.size.toFloat() / sampleRate }
        }
        // Live per-comb RT60 feedback gains, updated whenever decayMs changes (no per-sample pow()).
        private val combGains: Array<FloatArray> = Array(channelCount) {
            FloatArray(COMB_DELAYS_MS.size) { 0.7f }
        }
        private var cachedDecayMs = -1
        private var cachedPresetBias = -1f

        val allPass: Array<Array<AllPass>> = Array(channelCount) { channelIndex ->
            Array(ALLPASS_DELAYS_MS.size) { i ->
                val detune = if (channelIndex == 0) 1.0f else 1.041f
                val targetSamples = ((ALLPASS_DELAYS_MS[i] * detune / 1000f) * sampleRate).roundToInt()
                val modDepth = ALLPASS_MOD_MS[i] * 0.001f * sampleRate
                val modRateHz = ALLPASS_MOD_HZ[i] * (if (channelIndex == 0) 1.0f else 1.13f)
                val initialPhase = (channelIndex * 1.7f + i * 1.1f)
                AllPass(nearestPrime(targetSamples), modDepth, (TWO_PI * modRateHz) / sampleRate, initialPhase)
            }
        }
        val preDelay: Array<PreDelayLine> = Array(channelCount) {
            PreDelayLine(((MAX_PRE_DELAY_MS / 1000f) * sampleRate).toInt() + 2)
        }
        val early = EarlyReflections(sampleRate)
        val echo = StereoEchoLine(sampleRate)
        private val invCombCount = 1f / COMB_DELAYS_MS.size

        /** Recomputes per-comb RT60 feedback gains: g_i = 10^(-3 * T_i / RT60) so all combs decay evenly. */
        fun updateDecayGains(decayMs: Int, presetBias: Float) {
            if (decayMs == cachedDecayMs && presetBias == cachedPresetBias) return
            cachedDecayMs = decayMs
            cachedPresetBias = presetBias
            val rt60Sec = (decayMs / 1000f).coerceIn(0.18f, 6.5f)
            for (ch in 0 until channelCount) {
                val delays = combDelaySeconds[ch]
                val gains = combGains[ch]
                for (i in delays.indices) {
                    val base = 10.0.pow((-3.0 * delays[i]) / rt60Sec).toFloat()
                    gains[i] = (base * presetBias).coerceIn(0f, 0.96f)
                }
            }
        }

        /** Silences every buffer, so a reverb that was off never replays an old tail when it is switched on. */
        fun clear(preDelaySamples: Float, echoDelaySamples: Float) {
            for (channel in combs) for (comb in channel) comb.clear()
            for (channel in allPass) for (ap in channel) ap.clear()
            for (line in preDelay) line.clear(preDelaySamples)
            early.clear()
            echo.clear(echoDelaySamples)
            cachedDecayMs = -1
        }

        /** One sample through one channel's comb bank + modulated all-pass diffusers. Returns the wet signal. */
        fun tank(channel: Int, input: Float, fbScale: Float, dampLp: Float, hpCoeff: Float): Float {
            val bank = combs[channel]
            val gains = combGains[channel]
            var wet = 0f
            for (i in bank.indices) {
                val comb = bank[i]
                val delayed = comb.buffer[comb.index]
                val lp = sane(delayed * (1f - dampLp) + comb.lowPassState * dampLp)
                comb.lowPassState = lp

                val hp = sane(hpCoeff * (comb.highPassState + lp - comb.highPassPrevIn))
                comb.highPassPrevIn = lp
                comb.highPassState = hp

                val g = (gains[i] * fbScale).coerceIn(0f, 0.965f)
                val softFb = softFbClip(hp * g)

                comb.buffer[comb.index] = sane(input + softFb)
                comb.index = if (comb.index + 1 == comb.buffer.size) 0 else comb.index + 1
                wet += delayed
            }
            wet *= invCombCount

            for (ap in allPass[channel]) {
                wet = ap.process(wet)
            }
            return wet
        }
    }

    /**
     * A live convolution engine plus the small FIFOs that connect it to the sample stream.
     * Created ready-to-run on whatever thread finished the kernel, then owned by the playback
     * thread. [wetL]/[wetR] always hold the previous block's convolved output, which is played out
     * while the current block is being collected — that is the one block of wet latency.
     */
    private class IrEngine(
        val spaceIndex: Int,
        val highQuality: Boolean,
        val rate: Int,
        kernel: PartitionedConvolution.Kernel,
    ) {
        val conv = PartitionedConvolution(kernel)
        val blockSize = kernel.blockSize
        val inL = FloatArray(blockSize)
        val inR = FloatArray(blockSize)
        val wetL = FloatArray(blockSize)
        val wetR = FloatArray(blockSize)
        var fill = 0

        fun matches(space: Int, hq: Boolean, sampleRate: Int): Boolean =
            spaceIndex == space && highQuality == hq && rate == sampleRate

        fun reset() {
            conv.reset()
            inL.fill(0f)
            inR.fill(0f)
            wetL.fill(0f)
            wetR.fill(0f)
            fill = 0
        }
    }

    // ---------------------------------------------------------------------------------------
    // Parameters. Written by any thread, read by the playback thread.
    // ---------------------------------------------------------------------------------------

    @Volatile private var preset: Int = 0
    @Volatile private var activeParams: RoomParams? = null
    @Volatile private var irSpaceIndex: Int = -1 // -1 = off
    @Volatile private var irHighQuality: Boolean = true
    @Volatile private var irWetLevel: Float = 0.3f

    /** 0..1 multiplier on whichever wet level is active; the crossfade uses it to fade the reverb in/out. */
    @Volatile private var fadeScale: Float = 1f

    @Volatile private var sampleRate: Int = 44100
    private var channelCount: Int = 2

    // IR engine hand-over: the builder publishes a ready engine into pendingIr, the playback
    // thread adopts it (only while the previous engine is silent) into activeIr.
    private val pendingIr = AtomicReference<IrEngine?>(null)
    @Volatile private var activeIr: IrEngine? = null
    @Volatile private var inFlightKey = -1L
    @Volatile private var failedKey = -1L

    // Playback-thread-only state.
    private var algo: AlgoState? = null
    private var lastParams: RoomParams? = null
    private var algoWasIdle = true
    private var irWasIdle = true
    private var failed = false

    // Smoothed values (slewed per frame so no setter can ever create a step in the audio).
    private var sAlgoWet = 0f
    private var sIrWet = 0f
    private var sFeedback = 1f
    private var sDamp = 0f
    private var sHp = 0.995f
    private var sWidth = 1f
    private var sEarly = 0f
    private var sEchoMix = 0f
    private var sEchoFb = 0.45f
    private var sRoomScale = 1f
    private var lastEchoMode = false

    // ---------------------------------------------------------------------------------------
    // Public controls (any thread).
    // ---------------------------------------------------------------------------------------

    fun setPreset(newPreset: Int) {
        preset = newPreset
        activeParams = PRESETS[newPreset]
        if (newPreset != 0) irSpaceIndex = -1
    }

    /** Returns the current live parameters (e.g. to initialize a settings UI), or null if reverb is off. */
    fun getParams(): RoomParams? = activeParams

    // --- Manual overrides ---

    fun setWetLevel(wet: Float) {
        activeParams = activeParams?.copy(wetLevel = wet.coerceIn(0f, 1f))
    }

    fun setDecayMs(decayMs: Int) {
        activeParams = activeParams?.copy(decayMs = decayMs.coerceIn(200, 6000))
    }

    fun setPreDelayMs(preDelayMs: Float) {
        activeParams = activeParams?.copy(preDelayMs = preDelayMs.coerceIn(0f, MAX_PRE_DELAY_MS))
    }

    fun setStereoWidth(width: Float) {
        activeParams = activeParams?.copy(stereoWidth = width.coerceIn(0f, 2.0f))
    }

    fun setHighDamping(damping: Float) {
        activeParams = activeParams?.copy(highDamping = damping.coerceIn(0f, 1f))
    }

    fun setLowDamping(damping: Float) {
        activeParams = activeParams?.copy(lowDamping = damping.coerceIn(0f, 1f))
    }

    /**
     * Scales whichever wet level is active (algorithmic or IR) without touching the user's own
     * wet-level setting. The crossfade ramps this instead of overwriting the wet levels, so the
     * user's settings can never be left clobbered after a transition.
     */
    fun setFadeScale(scale: Float) {
        fadeScale = scale.coerceIn(0f, 1f)
    }

    // --- Real-IR engine controls ---

    fun setIrSpace(index: Int) {
        irSpaceIndex = index
        if (index >= 0) {
            preset = 0
            activeParams = null
            // Allow retrying a space that previously hit a transient load error.
            failedKey = -1L
            // Start building (or fetch from the cache) right now so it is ready by the time the
            // audio thread asks for it.
            requestIrEngine(index, irHighQuality, sampleRate)
        }
    }

    fun setIrWetLevel(wet: Float) {
        irWetLevel = wet.coerceIn(0f, 1f)
    }

    fun setIrHighQuality(highQuality: Boolean) {
        irHighQuality = highQuality
        failedKey = -1L
        val index = irSpaceIndex
        if (index >= 0) requestIrEngine(index, highQuality, sampleRate)
    }

    fun isUsingIr(): Boolean {
        val engine = activeIr
        val index = irSpaceIndex
        return engine != null && index >= 0 && engine.spaceIndex == index
    }

    /**
     * Makes sure an engine for (space, quality, rate) is on its way. Cheap and safe from any
     * thread: a cached kernel is wrapped into an engine immediately, otherwise one background
     * build is started (at most one per key at a time).
     */
    private fun requestIrEngine(space: Int, highQuality: Boolean, rate: Int) {
        val appContext = context ?: return
        if (space < 0 || space >= AVAILABLE_IR_SPACES.size || rate <= 0) return

        val key = kernelKey(space, highQuality, rate)
        if (inFlightKey == key || failedKey == key) return
        val pending = pendingIr.get()
        if (pending != null && pending.matches(space, highQuality, rate)) return

        val cached = cachedKernel(key)
        if (cached != null) {
            pendingIr.set(IrEngine(space, highQuality, rate, cached))
            return
        }

        inFlightKey = key
        try {
            irExecutor.execute {
                try {
                    val kernel = buildKernel(appContext, space, highQuality, rate)
                    if (kernel != null) {
                        pendingIr.set(IrEngine(space, highQuality, rate, kernel))
                    } else {
                        failedKey = key
                    }
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed to build IR ${AVAILABLE_IR_SPACES[space].assetPath}", t)
                    failedKey = key
                } finally {
                    if (inFlightKey == key) inFlightKey = -1L
                }
            }
        } catch (t: Throwable) {
            inFlightKey = -1L
            failedKey = key
        }
    }

    // ---------------------------------------------------------------------------------------
    // AudioProcessor callbacks (playback thread).
    // ---------------------------------------------------------------------------------------

    @Throws(AudioProcessor.UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        algo = null
        algoWasIdle = true
        irWasIdle = true
        failed = false
        // Nothing heavy happens here any more: the IR kernel comes from the cache (or a
        // background build); the algorithmic banks are created on first use in queueInput.
        val index = irSpaceIndex
        if (index >= 0 && (channelCount == 2 || channelCount == 1)) {
            requestIrEngine(index, irHighQuality, sampleRate)
        }
        return inputAudioFormat
    }

    @Throws(AudioProcessor.UnhandledAudioFormatException::class)
    fun configureFor(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        onConfigure(inputAudioFormat)

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        // After a seek / reconfigure the old tail must not bleed into the new audio: both engines
        // are cleared the next time they run.
        algoWasIdle = true
        irWasIdle = true
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        if (!failed) {
            val startPosition = inputBuffer.position()
            try {
                if (processFrames(inputBuffer, remaining)) return
            } catch (t: Throwable) {
                // An effect must never be able to stop playback: stay dry until the next configure.
                failed = true
                Log.e(TAG, "Reverb failed, falling back to dry audio", t)
                inputBuffer.position(startPosition)
            }
        }

        // Dry pass-through (nothing selected, or the effect failed).
        val outputBuffer = replaceOutputBuffer(remaining)
        outputBuffer.put(inputBuffer)
        outputBuffer.flip()
    }

    /** @return true if the input was consumed and the output buffer filled; false if nothing is active (caller passes the audio through). */
    private fun processFrames(inputBuffer: ByteBuffer, remaining: Int): Boolean {
        val rate = sampleRate
        val chans = channelCount
        val fade = fadeScale

        // ---- which engines run this call ----
        val curPreset = preset
        val params = activeParams
        if (params != null) {
            lastParams = params
            lastEchoMode = curPreset == ELECTRONIC_ECHO_PRESET
        }
        val algoParams = params ?: lastParams          // keep using the last params while fading out
        val isEchoMode = if (params != null) curPreset == ELECTRONIC_ECHO_PRESET else lastEchoMode
        val algoTarget = if (params != null) params.wetLevel * fade else 0f
        val algoRunning = algoParams != null && (algoTarget > 0f || sAlgoWet > EPS)

        val wantSpace = irSpaceIndex
        val wantHq = irHighQuality
        val irChannelOk = chans == 2 || chans == 1
        adoptPendingIr(wantSpace, wantHq, rate)
        var ir = activeIr
        val irUsable = ir != null && irChannelOk && wantSpace >= 0 && ir.matches(wantSpace, wantHq, rate)
        if (wantSpace >= 0 && irChannelOk && !irUsable) requestIrEngine(wantSpace, wantHq, rate)
        if (wantSpace < 0 && ir != null && sIrWet <= EPS) {
            activeIr = null
            ir = null
        }
        val irTarget = if (irUsable) irWetLevel * fade else 0f
        val irRunning = ir != null && irChannelOk && (irTarget > 0f || sIrWet > EPS)

        if (!algoRunning && !irRunning) {
            sAlgoWet = 0f
            sIrWet = 0f
            sEchoMix = 0f
            algoWasIdle = true
            irWasIdle = true
            return false
        }

        // ---- algorithmic engine set-up ----
        var st: AlgoState? = null
        var fbScaleT = 1f
        var dampT = 0f
        var hpT = 0.995f
        var widthT = 1f
        var earlyT = 0f
        var preDelayT = 1f
        var echoDelayT = ((echoDelayMsForPreDelay(68f) / 1000f) * rate)
        var echoFbT = 0.45f
        var echoMixT = 0f
        var roomScaleT = 1f
        if (algoRunning && algoParams != null) {
            val existing = algo
            val state: AlgoState =
                if (existing != null && existing.sampleRate == rate && existing.channelCount == chans) {
                    existing
                } else {
                    AlgoState(rate, chans).also {
                        algo = it
                        algoWasIdle = true
                    }
                }
            // Per-comb true RT60 decay gains so all combs decay at the exact same rate across 200..6000ms.
            val presetBias = (0.94f + algoParams.combFeedback * 0.08f).coerceIn(0.95f, 1.03f)
            state.updateDecayGains(algoParams.decayMs, presetBias)
            fbScaleT = 1.0f
            // Sample-rate-invariant high & low absorption filters.
            dampT = highDampLpCoeff(algoParams.highDamping, rate)
            hpT = lowDampHpCoeff(algoParams.lowDamping, rate)
            widthT = algoParams.stereoWidth.coerceIn(0f, 2.0f)
            earlyT = algoParams.earlyReflectionsLevel
            // Scale early reflection distances with room size/decay so Small Room vs Cathedral feel distinct.
            roomScaleT = (0.58f + ((algoParams.decayMs - 200f) / 5800f) * 0.84f).coerceIn(0.55f, 1.45f)
            // When Electronic Echo is active, the tank gets a short clean pre-delay while the
            // slider drives the stereo ping-pong echo timing (110ms..430ms).
            preDelayT = if (isEchoMode) {
                (0.018f * rate).coerceIn(1f, (MAX_PRE_DELAY_MS / 1000f) * rate)
            } else {
                ((algoParams.preDelayMs / 1000f) * rate).coerceIn(1f, (MAX_PRE_DELAY_MS / 1000f) * rate)
            }
            echoDelayT = (echoDelayMsForPreDelay(algoParams.preDelayMs) / 1000f) * rate
            val decayNorm = ((algoParams.decayMs - 200f) / 5800f).coerceIn(0f, 1f)
            echoFbT = (0.26f + decayNorm * 0.56f).coerceIn(0.20f, 0.82f)
            echoMixT = if (isEchoMode) 1f else 0f

            if (algoWasIdle) {
                state.clear(preDelayT, echoDelayT)
                sFeedback = fbScaleT
                sDamp = dampT
                sHp = hpT
                sWidth = widthT
                sEarly = earlyT
                sEchoMix = echoMixT
                sEchoFb = echoFbT
                sRoomScale = roomScaleT
                algoWasIdle = false
            }
            st = state
        }

        // ---- IR engine set-up ----
        val engine: IrEngine? = if (irRunning) ir else null
        if (engine != null && irWasIdle) {
            engine.reset()
            irWasIdle = false
        }

        val outputBuffer = replaceOutputBuffer(remaining)
        val input = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val output = outputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val frames = remaining / (2 * chans)
        val rampStep = 1f / (RAMP_SECONDS * rate)

        var wetA = sAlgoWet
        var wetI = sIrWet
        var fb = sFeedback
        var damp = sDamp
        var hp = sHp
        var width = sWidth
        var early = sEarly
        var echoMix = sEchoMix
        var echoFb = sEchoFb
        var roomScale = sRoomScale

        if (chans == 2) {
            for (f in 0 until frames) {
                val dryL = input.short.toInt() / 32768f
                val dryR = input.short.toInt() / 32768f

                wetA = slew(wetA, algoTarget, rampStep)
                wetI = slew(wetI, irTarget, rampStep)

                var mixL = 0f
                var mixR = 0f

                if (st != null) {
                    fb += (fbScaleT - fb) * PARAM_SMOOTH
                    damp += (dampT - damp) * PARAM_SMOOTH
                    hp += (hpT - hp) * PARAM_SMOOTH
                    width += (widthT - width) * PARAM_SMOOTH
                    early += (earlyT - early) * PARAM_SMOOTH
                    echoFb += (echoFbT - echoFb) * PARAM_SMOOTH
                    roomScale += (roomScaleT - roomScale) * PARAM_SMOOTH
                    echoMix = slew(echoMix, echoMixT, rampStep)

                    st.early.process(dryL, dryR, roomScale)
                    val erL = st.early.outL
                    val erR = st.early.outR

                    val preL = st.preDelay[0].process(dryL, preDelayT)
                    val preR = st.preDelay[1].process(dryR, preDelayT)

                    // Early reflections feed the tank subtly for a richer initial diffusion.
                    val tankWetL = st.tank(0, preL + erL * 0.14f, fb, damp, hp)
                    val tankWetR = st.tank(1, preR + erR * 0.14f, fb, damp, hp)

                    // Cross-feed & stereo width.
                    val crossL = tankWetL * 0.84f + tankWetR * 0.16f
                    val crossR = tankWetR * 0.84f + tankWetL * 0.16f
                    val mid = (crossL + crossR) * 0.5f
                    val side = (crossL - crossR) * 0.5f

                    val reverbL = mid + side * width + erL * early
                    val reverbR = mid - side * width + erR * early

                    if (echoMix > EPS) {
                        val pingPong = (width * 0.72f).coerceIn(0f, 1f)
                        st.echo.process(dryL, dryR, echoDelayT, echoFb, damp * 0.90f, hp, pingPong)
                        // Blend crisp stereo ping-pong echo (dominant) with lush modulated tail wash.
                        val echoOutL = st.echo.outL * 0.66f + reverbL * 0.44f
                        val echoOutR = st.echo.outR * 0.66f + reverbR * 0.44f
                        mixL += (reverbL * (1f - echoMix) + echoOutL * echoMix) * wetA
                        mixR += (reverbR * (1f - echoMix) + echoOutR * echoMix) * wetA
                    } else {
                        mixL += reverbL * wetA
                        mixR += reverbR * wetA
                    }
                }

                if (engine != null) {
                    // Play out the previous block's convolved wet signal while the current block
                    // is being collected (the one block of wet latency; the dry signal is never delayed).
                    val k = engine.fill
                    mixL += engine.wetL[k] * wetI
                    mixR += engine.wetR[k] * wetI
                    engine.inL[k] = dryL
                    engine.inR[k] = dryR
                    engine.fill = k + 1
                    if (engine.fill == engine.blockSize) {
                        engine.conv.processBlock(engine.inL, engine.inR, engine.wetL, engine.wetR)
                        engine.fill = 0
                    }
                }

                // Equal-power dry curve keeps algorithmic reverb punchy at 20-50% wet; IR stays
                // calibrated linear so recorded hall wet/dry levels remain unchanged.
                val dryGain = if (wetI > EPS) {
                    (1f - wetA - wetI).coerceAtLeast(0f)
                } else {
                    cos(wetA.coerceIn(0f, 1f) * HALF_PI)
                }
                output.putShort(toPcm(dryL * dryGain + mixL))
                output.putShort(toPcm(dryR * dryGain + mixR))
            }
        } else {
            // Mono / multichannel sources.
            for (f in 0 until frames) {
                wetA = slew(wetA, algoTarget, rampStep)
                wetI = slew(wetI, irTarget, rampStep)
                fb += (fbScaleT - fb) * PARAM_SMOOTH
                damp += (dampT - damp) * PARAM_SMOOTH
                hp += (hpT - hp) * PARAM_SMOOTH
                echoFb += (echoFbT - echoFb) * PARAM_SMOOTH
                echoMix = slew(echoMix, echoMixT, rampStep)
                for (c in 0 until chans) {
                    val dry = input.short.toInt() / 32768f
                    var mix = 0f
                    if (st != null) {
                        val pre = st.preDelay[c].process(dry, preDelayT)
                        val tankWet = st.tank(c, pre, fb, damp, hp)
                        if (chans == 1 && echoMix > EPS) {
                            st.echo.process(dry, dry, echoDelayT, echoFb, damp * 0.90f, hp, 0f)
                            val echoOut = st.echo.outL * 0.66f + tankWet * 0.44f
                            mix += (tankWet * (1f - echoMix) + echoOut * echoMix) * wetA
                        } else {
                            mix += tankWet * wetA
                        }
                    }
                    if (engine != null && chans == 1) {
                        val k = engine.fill
                        mix += engine.wetL[k] * wetI
                        engine.inL[k] = dry
                        engine.inR[k] = 0f
                        engine.fill = k + 1
                        if (engine.fill == engine.blockSize) {
                            engine.conv.processBlock(engine.inL, engine.inR, engine.wetL, engine.wetR)
                            engine.fill = 0
                        }
                    }
                    val dryGain = if (wetI > EPS) {
                        (1f - wetA - wetI).coerceAtLeast(0f)
                    } else {
                        cos(wetA.coerceIn(0f, 1f) * HALF_PI)
                    }
                    output.putShort(toPcm(dry * dryGain + mix))
                }
            }
        }

        sAlgoWet = wetA
        sIrWet = wetI
        sFeedback = fb
        sDamp = damp
        sHp = hp
        sWidth = width
        sEarly = early
        sEchoMix = echoMix
        sEchoFb = echoFb
        sRoomScale = roomScale

        inputBuffer.position(inputBuffer.limit())
        outputBuffer.flip()
        return true
    }

    /**
     * Takes the engine the builder thread finished, but only while the current one is silent, so
     * swapping engines (new space, new quality, new sample rate) never cuts a audible tail.
     */
    private fun adoptPendingIr(wantSpace: Int, wantHq: Boolean, rate: Int) {
        val pending = pendingIr.get() ?: return
        if (!pending.matches(wantSpace, wantHq, rate)) {
            // Stale: the user changed their mind while it was being built.
            pendingIr.compareAndSet(pending, null)
            return
        }
        if (activeIr == null || sIrWet <= EPS) {
            if (pendingIr.compareAndSet(pending, null)) {
                activeIr = pending
                sIrWet = 0f
                irWasIdle = true
            }
        }
    }
}

// -------------------------------------------------------------------------------------------
// File-private DSP helpers and constants.
// -------------------------------------------------------------------------------------------

private const val TWO_PI = (2.0 * PI).toFloat()
private const val HALF_PI = (PI * 0.5).toFloat()

// Tuned 8-comb array with prime-distributed delay lengths to eliminate metallic resonance
private val COMB_DELAYS_MS = floatArrayOf(25.3f, 26.9f, 29.0f, 30.7f, 32.2f, 33.8f, 35.3f, 36.7f)

// 4-stage serial modulated allpass diffusers per channel for silky-smooth, non-metallic diffusion
private val ALLPASS_DELAYS_MS = floatArrayOf(12.6f, 10.0f, 7.7f, 5.1f)
private val ALLPASS_MOD_MS = floatArrayOf(0.42f, 0.34f, 0.28f, 0.22f)
private val ALLPASS_MOD_HZ = floatArrayOf(0.23f, 0.31f, 0.39f, 0.47f)
private const val ALLPASS_GAIN = 0.5f

/** Wet level / engine on-off ramps take this long, so switching anything on or off never clicks. */
private const val RAMP_SECONDS = 0.020f
private const val EPS = 1e-4f

/** One-pole smoothing coefficient (per frame) for feedback / damping / width / early reflections. */
private const val PARAM_SMOOTH = 0.002f

/** How far (in samples) the pre-delay may move per frame. */
private const val PRE_DELAY_SLEW = 0.25f

/** Output stays untouched below this level and is smoothly squeezed towards 1.0 above it. */
private const val LIMIT_KNEE = 0.89f

/** Flushes denormals (slow on ARM) and NaN to zero. Used inside the feedback loops. */
private fun sane(v: Float): Float = if (v > 1e-20f || v < -1e-20f) v else 0f

/** Soft cubic saturation inside feedback loops so high decay or hot transients never clip harshly. */
private fun softFbClip(x: Float): Float {
    val c = if (x > 1.5f) 1.5f else if (x < -1.5f) -1.5f else x
    return c - (c * c * c) / 27f
}

/** Sample-rate-invariant one-pole low-pass damping coefficient (0 = airy ~16kHz, 1 = warm ~1.4kHz). */
private fun highDampLpCoeff(highDamping: Float, sampleRate: Int): Float {
    val d = highDamping.coerceIn(0f, 1f)
    // Exponential sweep from 16000 Hz down to 1400 Hz for natural perceived warmth across the slider.
    val fc = 16000.0 * (1400.0 / 16000.0).pow(d.toDouble())
    return exp((-2.0 * PI * fc) / sampleRate.coerceAtLeast(8000)).toFloat().coerceIn(0.02f, 0.88f)
}

/** Sample-rate-invariant one-pole high-pass coefficient (0 = full bass ~18Hz, 1 = tight ~520Hz). */
private fun lowDampHpCoeff(lowDamping: Float, sampleRate: Int): Float {
    val d = lowDamping.coerceIn(0f, 1f)
    val fc = 18.0 * (520.0 / 18.0).pow(d.toDouble())
    // Capped below 1.0 so the DC blocker always leaks rounding error out of the feedback loop.
    return exp((-2.0 * PI * fc) / sampleRate.coerceAtLeast(8000)).toFloat().coerceIn(0.85f, 0.999f)
}

private fun slew(current: Float, target: Float, step: Float): Float {
    return if (current < target) {
        val next = current + step
        if (next > target) target else next
    } else if (current > target) {
        val next = current - step
        if (next < target) target else next
    } else current
}

/**
 * Continuous soft limiter: identity up to [LIMIT_KNEE], then a smooth curve (same slope at the
 * knee, so no kink) that approaches but never exceeds full scale. This replaces the old softClip,
 * which jumped from 1.0 down to ~0.0 the instant the wet signal crossed 1.0 — a loud step that was
 * heard as crackle on every loud passage with the reverb on.
 */
private fun softLimit(x: Float): Float {
    val a = if (x < 0f) -x else x
    if (a <= LIMIT_KNEE) return x
    val t = (a - LIMIT_KNEE) / (1f - LIMIT_KNEE)
    val y = LIMIT_KNEE + (1f - LIMIT_KNEE) * (t / (1f + t))
    return if (x < 0f) -y else y
}

private fun toPcm(x: Float): Short {
    val s = softLimit(x) * 32767f
    // Float.toInt() maps NaN to 0 instead of throwing (roundToInt() would throw on NaN).
    val i = if (s >= 0f) (s + 0.5f).toInt() else (s - 0.5f).toInt()
    return i.coerceIn(-32768, 32767).toShort()
}

private fun nearestPrime(n: Int): Int {
    var p = n.coerceAtLeast(3)
    if (p % 2 == 0) p++
    while (!isPrime(p)) {
        p += 2
    }
    return p
}

private fun isPrime(n: Int): Boolean {
    if (n < 2) return false
    if (n == 2 || n == 3) return true
    if (n % 2 == 0 || n % 3 == 0) return false
    var i = 5
    while (i * i <= n) {
        if (n % i == 0 || n % (i + 2) == 0) return false
        i += 6
    }
    return true
}
