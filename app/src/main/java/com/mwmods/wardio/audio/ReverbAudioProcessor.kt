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
import kotlin.math.roundToInt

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

        private val PRESETS = mapOf(
            0 to null, // None / Off
            1 to RoomParams(decayMs = 600, combFeedback = 0.65f, wetLevel = 0.20f, damping = 0.35f, preDelayMs = 8f, lowDamping = 0.05f, stereoWidth = 1.0f, earlyReflectionsLevel = 0.22f),    // Small Room
            2 to RoomParams(decayMs = 1100, combFeedback = 0.74f, wetLevel = 0.24f, damping = 0.30f, preDelayMs = 14f, lowDamping = 0.06f, stereoWidth = 1.05f, earlyReflectionsLevel = 0.25f),  // Medium Room
            3 to RoomParams(decayMs = 1700, combFeedback = 0.81f, wetLevel = 0.28f, damping = 0.24f, preDelayMs = 22f, lowDamping = 0.08f, stereoWidth = 1.10f, earlyReflectionsLevel = 0.28f),   // Large Room
            4 to RoomParams(decayMs = 2500, combFeedback = 0.85f, wetLevel = 0.30f, damping = 0.20f, preDelayMs = 30f, lowDamping = 0.10f, stereoWidth = 1.15f, earlyReflectionsLevel = 0.30f),  // Medium Hall
            5 to RoomParams(decayMs = 3800, combFeedback = 0.89f, wetLevel = 0.32f, damping = 0.16f, preDelayMs = 42f, lowDamping = 0.12f, stereoWidth = 1.20f, earlyReflectionsLevel = 0.32f),   // Large Hall
            6 to RoomParams(decayMs = 1600, combFeedback = 0.79f, wetLevel = 0.28f, damping = 0.12f, preDelayMs = 5f, lowDamping = 0.02f, stereoWidth = 1.25f, earlyReflectionsLevel = 0.18f),   // Plate
            7 to RoomParams(decayMs = 5000, combFeedback = 0.92f, wetLevel = 0.34f, damping = 0.14f, preDelayMs = 55f, lowDamping = 0.14f, stereoWidth = 1.30f, earlyReflectionsLevel = 0.35f),   // Cathedral
            8 to RoomParams(decayMs = 2200, combFeedback = 0.76f, wetLevel = 0.35f, damping = 0.10f, preDelayMs = 90f, lowDamping = 0.04f, stereoWidth = 1.40f, earlyReflectionsLevel = 0.40f),   // Electronic Echo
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

    private class AllPass(size: Int) {
        val buffer = FloatArray(size)
        var index = 0

        fun clear() {
            buffer.fill(0f)
            index = 0
        }
    }

    /** Multi-tap early reflection delay line simulating discrete room boundary scattering. */
    private class EarlyReflections(sampleRate: Int) {
        private val bufferSize = ((0.120f) * sampleRate).toInt().coerceAtLeast(64)
        private val bufferL = FloatArray(bufferSize)
        private val bufferR = FloatArray(bufferSize)
        private var writeIndex = 0

        private val tapSamplesL = intArrayOf(
            ((0.0093f) * sampleRate).toInt().coerceAtLeast(1),
            ((0.0215f) * sampleRate).toInt().coerceAtLeast(1),
            ((0.0347f) * sampleRate).toInt().coerceAtLeast(1),
            ((0.0489f) * sampleRate).toInt().coerceAtLeast(1),
            ((0.0632f) * sampleRate).toInt().coerceAtLeast(1),
            ((0.0814f) * sampleRate).toInt().coerceAtLeast(1)
        )
        private val tapSamplesR = intArrayOf(
            ((0.0124f) * sampleRate).toInt().coerceAtLeast(1),
            ((0.0258f) * sampleRate).toInt().coerceAtLeast(1),
            ((0.0392f) * sampleRate).toInt().coerceAtLeast(1),
            ((0.0536f) * sampleRate).toInt().coerceAtLeast(1),
            ((0.0691f) * sampleRate).toInt().coerceAtLeast(1),
            ((0.0872f) * sampleRate).toInt().coerceAtLeast(1)
        )

        private val tapGainsL = floatArrayOf(0.65f, -0.45f, 0.35f, -0.25f, 0.20f, -0.15f)
        private val tapGainsR = floatArrayOf(0.60f, 0.45f, -0.35f, 0.30f, -0.22f, 0.16f)

        // Results of the last process() call. Plain fields instead of a returned Pair: a Pair of
        // boxed Floats per frame was ~130k short-lived objects per second on the audio thread.
        var outL = 0f
            private set
        var outR = 0f
            private set

        fun process(inL: Float, inR: Float) {
            bufferL[writeIndex] = inL
            bufferR[writeIndex] = inR

            var oL = 0f
            var oR = 0f
            for (i in tapSamplesL.indices) {
                var readL = writeIndex - tapSamplesL[i]
                if (readL < 0) readL += bufferSize
                var readR = writeIndex - tapSamplesR[i]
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

    /** The complete algorithmic reverb for one sample rate / channel count. */
    private class AlgoState(val sampleRate: Int, val channelCount: Int) {
        val combs: Array<Array<Comb>> = Array(channelCount) { channelIndex ->
            Array(COMB_DELAYS_MS.size) { i ->
                val detune = if (channelIndex == 0) 1.0f else 1.035f
                val targetSamples = ((COMB_DELAYS_MS[i] * detune / 1000f) * sampleRate).roundToInt()
                Comb(nearestPrime(targetSamples))
            }
        }
        val allPass: Array<Array<AllPass>> = Array(channelCount) { channelIndex ->
            Array(ALLPASS_DELAYS_MS.size) { i ->
                val detune = if (channelIndex == 0) 1.0f else 1.041f
                val targetSamples = ((ALLPASS_DELAYS_MS[i] * detune / 1000f) * sampleRate).roundToInt()
                AllPass(nearestPrime(targetSamples))
            }
        }
        val preDelay: Array<PreDelayLine> = Array(channelCount) {
            PreDelayLine(((MAX_PRE_DELAY_MS / 1000f) * sampleRate).toInt() + 2)
        }
        val early = EarlyReflections(sampleRate)
        private val invCombCount = 1f / COMB_DELAYS_MS.size

        /** Silences every buffer, so a reverb that was off never replays an old tail when it is switched on. */
        fun clear(preDelaySamples: Float) {
            for (channel in combs) for (comb in channel) comb.clear()
            for (channel in allPass) for (ap in channel) ap.clear()
            for (line in preDelay) line.clear(preDelaySamples)
            early.clear()
        }

        /** One sample through one channel's comb bank + all-pass diffusers. Returns the wet signal. */
        fun tank(channel: Int, input: Float, feedback: Float, dampLp: Float, hpCoeff: Float): Float {
            val bank = combs[channel]
            var wet = 0f
            for (comb in bank) {
                val delayed = comb.buffer[comb.index]
                val lp = sane(delayed * (1f - dampLp) + comb.lowPassState * dampLp)
                comb.lowPassState = lp

                val hp = sane(hpCoeff * (comb.highPassState + lp - comb.highPassPrevIn))
                comb.highPassPrevIn = lp
                comb.highPassState = hp

                var fbSample = hp * feedback
                if (fbSample > 1.5f) fbSample = 1.5f else if (fbSample < -1.5f) fbSample = -1.5f
                val softFb = fbSample - (fbSample * fbSample * fbSample) / 27f

                comb.buffer[comb.index] = sane(input + softFb)
                comb.index = if (comb.index + 1 == comb.buffer.size) 0 else comb.index + 1
                wet += delayed
            }
            wet *= invCombCount

            for (ap in allPass[channel]) {
                val bufOut = ap.buffer[ap.index]
                val apOut = -ALLPASS_GAIN * wet + bufOut
                ap.buffer[ap.index] = sane(wet + bufOut * ALLPASS_GAIN)
                ap.index = if (ap.index + 1 == ap.buffer.size) 0 else ap.index + 1
                wet = apOut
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
    private var sFeedback = 0f
    private var sDamp = 0f
    private var sHp = 1f
    private var sWidth = 1f
    private var sEarly = 0f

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
        if (index >= 0 && channelCount == 2) requestIrEngine(index, irHighQuality, sampleRate)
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
        val params = activeParams
        if (params != null) lastParams = params
        val algoParams = params ?: lastParams          // keep using the last params while fading out
        val algoTarget = if (params != null) params.wetLevel * fade else 0f
        val algoRunning = algoParams != null && (algoTarget > 0f || sAlgoWet > EPS)

        val wantSpace = irSpaceIndex
        val wantHq = irHighQuality
        adoptPendingIr(wantSpace, wantHq, rate)
        var ir = activeIr
        val irUsable = ir != null && chans == 2 && wantSpace >= 0 && ir.matches(wantSpace, wantHq, rate)
        if (wantSpace >= 0 && chans == 2 && !irUsable) requestIrEngine(wantSpace, wantHq, rate)
        if (wantSpace < 0 && ir != null && sIrWet <= EPS) {
            activeIr = null
            ir = null
        }
        val irTarget = if (irUsable) irWetLevel * fade else 0f
        val irRunning = ir != null && chans == 2 && (irTarget > 0f || sIrWet > EPS)

        if (!algoRunning && !irRunning) {
            sAlgoWet = 0f
            sIrWet = 0f
            algoWasIdle = true
            irWasIdle = true
            return false
        }

        // ---- algorithmic engine set-up ----
        var st: AlgoState? = null
        var feedbackT = 0f
        var dampT = 0f
        var hpT = 1f
        var widthT = 1f
        var earlyT = 0f
        var preDelayT = 1f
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
            val decayFactor = (algoParams.decayMs / 1600f).coerceIn(0.5f, 2.5f)
            feedbackT = (algoParams.combFeedback * (0.82f + 0.18f * decayFactor)).coerceIn(0f, 0.96f)
            dampT = (algoParams.highDamping.coerceIn(0f, 1f) * 0.60f).coerceIn(0f, 0.95f)
            // Capped below 1.0: at exactly 1.0 this one-pole high-pass has no leak at all and any
            // rounding error would accumulate as a DC offset inside the feedback loop.
            hpT = (1f - algoParams.lowDamping.coerceIn(0f, 1f) * 0.35f).coerceIn(0.6f, 0.999f)
            widthT = algoParams.stereoWidth.coerceIn(0f, 2.0f)
            earlyT = algoParams.earlyReflectionsLevel
            preDelayT = ((algoParams.preDelayMs / 1000f) * rate).coerceIn(1f, (MAX_PRE_DELAY_MS / 1000f) * rate)
            if (algoWasIdle) {
                state.clear(preDelayT)
                sFeedback = feedbackT
                sDamp = dampT
                sHp = hpT
                sWidth = widthT
                sEarly = earlyT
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

        if (chans == 2) {
            for (f in 0 until frames) {
                val dryL = input.short.toInt() / 32768f
                val dryR = input.short.toInt() / 32768f

                wetA = slew(wetA, algoTarget, rampStep)
                wetI = slew(wetI, irTarget, rampStep)

                var mixL = 0f
                var mixR = 0f

                if (st != null) {
                    fb += (feedbackT - fb) * PARAM_SMOOTH
                    damp += (dampT - damp) * PARAM_SMOOTH
                    hp += (hpT - hp) * PARAM_SMOOTH
                    width += (widthT - width) * PARAM_SMOOTH
                    early += (earlyT - early) * PARAM_SMOOTH

                    st.early.process(dryL, dryR)
                    val erL = st.early.outL
                    val erR = st.early.outR

                    val preL = st.preDelay[0].process(dryL, preDelayT)
                    val preR = st.preDelay[1].process(dryR, preDelayT)

                    // Early reflections feed the tank subtly for a richer initial diffusion.
                    val wetL = st.tank(0, preL + erL * 0.12f, fb, damp, hp)
                    val wetR = st.tank(1, preR + erR * 0.12f, fb, damp, hp)

                    // Cross-feed & stereo width.
                    val crossL = wetL * 0.85f + wetR * 0.15f
                    val crossR = wetR * 0.85f + wetL * 0.15f
                    val mid = (crossL + crossR) * 0.5f
                    val side = (crossL - crossR) * 0.5f

                    mixL += (mid + side * width + erL * early) * wetA
                    mixR += (mid - side * width + erR * early) * wetA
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

                var dryGain = 1f - wetA - wetI
                if (dryGain < 0f) dryGain = 0f
                output.putShort(toPcm(dryL * dryGain + mixL))
                output.putShort(toPcm(dryR * dryGain + mixR))
            }
        } else if (st != null) {
            // Mono / multichannel sources: algorithmic reverb, each channel on its own tank.
            for (f in 0 until frames) {
                wetA = slew(wetA, algoTarget, rampStep)
                fb += (feedbackT - fb) * PARAM_SMOOTH
                damp += (dampT - damp) * PARAM_SMOOTH
                hp += (hpT - hp) * PARAM_SMOOTH
                for (c in 0 until chans) {
                    val dry = input.short.toInt() / 32768f
                    val pre = st.preDelay[c].process(dry, preDelayT)
                    val wet = st.tank(c, pre, fb, damp, hp)
                    output.putShort(toPcm(dry * (1f - wetA) + wet * wetA))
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

// Tuned 8-comb array with prime-distributed delay lengths to eliminate metallic resonance
private val COMB_DELAYS_MS = floatArrayOf(25.3f, 26.9f, 29.0f, 30.7f, 32.2f, 33.8f, 35.3f, 36.7f)

// 4-stage serial allpass diffusers per channel for silky-smooth diffusion
private val ALLPASS_DELAYS_MS = floatArrayOf(12.6f, 10.0f, 7.7f, 5.1f)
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
