package com.mwmods.wardio.audio

import android.media.audiofx.LoudnessEnhancer

class LoudnessEffect {
    private var enhancer: LoudnessEnhancer? = null
    private var secondaryEnhancer: LoudnessEnhancer? = null
    private var targetGain: Int = 0

    fun setup(sessionId: Int, isSecondary: Boolean, enabled: Boolean, gain: Int) {
        release(isSecondary)
        // Kept in a local until fully configured: when `enabled` / setTargetGain threw inside the old
        // `LoudnessEnhancer(...).apply { }`, the new native effect was never stored and never released.
        var created: LoudnessEnhancer? = null
        try {
            val e = LoudnessEnhancer(sessionId)
            created = e
            e.enabled = enabled
            e.setTargetGain(gain)
            targetGain = gain
            if (isSecondary) {
                secondaryEnhancer = e
            } else {
                enhancer = e
            }
        } catch (ex: Exception) {
            ex.printStackTrace()
            try { created?.release() } catch (_: Exception) {}
        }
    }

    fun setEnabled(enabled: Boolean) {
        try {
            enhancer?.enabled = enabled
            secondaryEnhancer?.enabled = enabled
        } catch (e: Exception) { e.printStackTrace() }
    }

    fun setTargetGain(gain: Int) {
        targetGain = gain
        try {
            enhancer?.setTargetGain(gain)
            secondaryEnhancer?.setTargetGain(gain)
        } catch (e: Exception) { e.printStackTrace() }
    }

    fun handover() {
        enhancer?.release()
        enhancer = secondaryEnhancer
        secondaryEnhancer = null
    }

    fun release(isSecondary: Boolean = false) {
        if (isSecondary) {
            secondaryEnhancer?.release()
            secondaryEnhancer = null
        } else {
            enhancer?.release()
            enhancer = null
        }
    }

    fun releaseAll() {
        enhancer?.release()
        enhancer = null
        secondaryEnhancer?.release()
        secondaryEnhancer = null
    }
}
