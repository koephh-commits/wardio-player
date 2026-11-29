package com.mwmods.wardio.tools

import androidx.annotation.StringRes
import com.mwmods.wardio.R

/**
 * بريسيتات معادل جاهزة (منها البريسيتات العربية الموجودة في نسخة الويب:
 * خليجي/طرب/شعبي/عود/ناي/سماع ليلي)، مصمَّمة على أساس 9 نطاقات تردد ثابتة
 * (نفس ترددات نسخة الويب) ثم تُعاد مطابقتها ديناميكياً مع نطاقات معادل
 * الجهاز الفعلية.
 *
 * لماذا هذا ضروري: عدد نطاقات android.media.audiofx.Equalizer وترددات
 * مراكزها تختلف من جهاز لآخر (غالباً 5 أو 6 نطاقات، أحياناً أكثر) وهي غير
 * معروفة إلا بعد ربط جلسة صوت فعلية. لا يمكن استخدام مصفوفة الويب ثابتة
 * الطول (9 قيم) مباشرةً لأنها ستفترض عدد نطاقات غير موجود فعلياً على أغلب
 * الأجهزة. الحل: نخزّن البريست كمنحنى (تردد Hz -> ربح dB) ثم نأخذ عيّنة من
 * هذا المنحنى عند تردد مركز كل نطاق حقيقي في الجهاز (تضخيم خطي/interpolation
 * بين أقرب نقطتين معروفتين، بمقياس لوغاريتمي للتردد لأن الأذن والفلاتر
 * الصوتية تعمل لوغاريتمياً وليس خطياً).
 */
object BuiltInEqPresets {

    /**
     * Resource of the localized label for a built-in preset. The preset NAME used in
     * [presetCurves] stays the stable identifier (it is what gets saved and compared), so only the
     * label shown in the list is translated. Returns null for a name that is not a built-in preset.
     */
    @StringRes
    fun displayNameRes(name: String): Int? = when (name) {
        "Pop+" -> R.string.eq_preset_pop_plus
        "Rock+" -> R.string.eq_preset_rock_plus
        "Jazz+" -> R.string.eq_preset_jazz_plus
        "Classical+" -> R.string.eq_preset_classical_plus
        "Hip-Hop" -> R.string.eq_preset_hip_hop
        "Electronic" -> R.string.eq_preset_electronic
        "R&B / Soul" -> R.string.eq_preset_rnb_soul
        "Bass Boost" -> R.string.eq_preset_bass_boost
        "Live Concert" -> R.string.eq_preset_live_concert
        "Vocal" -> R.string.eq_preset_vocal
        "Treble Boost" -> R.string.eq_preset_treble_boost
        "V-Shape (Bass & Treble)" -> R.string.eq_preset_v_shape
        "Acoustic" -> R.string.eq_preset_acoustic
        "Late Night" -> R.string.eq_preset_late_night
        "طرب" -> R.string.eq_preset_tarab
        "شعبي" -> R.string.eq_preset_shaabi
        "خليجي" -> R.string.eq_preset_khaleeji
        "عود" -> R.string.eq_preset_oud
        "ناي" -> R.string.eq_preset_nay
        "سماع ليلي" -> R.string.eq_preset_night_listening
        else -> null
    }

    // نفس الترددات المرجعية المستخدمة في نسخة الويب (Hz)
    private val referenceFrequencies = intArrayOf(60, 170, 310, 600, 1000, 3000, 6000, 12000, 16000)

    // نفس قيم الربح بالديسيبل من نسخة الويب لكل بريست (بنفس ترتيب referenceFrequencies)
    // القيم هنا صحيحة بالكامل (dB)، تُحوَّل إلى millibel (x100) عند التطبيق الفعلي.
    private val presetCurves: List<Pair<String, IntArray>> = listOf(
        // ملاحظة: "Pop"/"Rock"/"Jazz"/"Classical" هي أيضاً أسماء بريستات نظام
        // شائعة على أغلب الأجهزة (android.media.audiofx.Equalizer الافتراضي).
        // إبقاء نفس الاسم هنا يجعل التطبيق يظهر شريطين بنفس الاسم "Rock" مثلاً —
        // أحدهما بريست النظام الفعلي والآخر منحنى الويب — وقد يبدو أن الاثنين
        // "مفعّلان معاً" رغم اختلاف القيم الفعلية المطبَّقة. لتفادي هذا التعارض
        // نُسمّي نسخنا بلاحقة مميزة بدل الاسم المطابق تماماً.
        "Pop+" to intArrayOf(-1, 2, 4, 5, 3, -1, -2, -2, -1),
        "Rock+" to intArrayOf(5, 4, 2, -2, -1, 1, 4, 5, 5),
        "Jazz+" to intArrayOf(3, 2, 1, 2, -1, -1, 0, 2, 3),
        "Classical+" to intArrayOf(4, 3, 2, 0, -2, -2, 0, 3, 4),
        "Hip-Hop" to intArrayOf(7, 6, 3, 2, -1, -1, 2, 3, 2),
        "Electronic" to intArrayOf(5, 4, 1, -2, -2, 2, 4, 5, 6),
        "R&B / Soul" to intArrayOf(6, 4, 2, 3, 2, -1, -1, 2, 3),
        "Bass Boost" to intArrayOf(8, 7, 5, 2, 0, 0, 0, 0, -2),
        "Live Concert" to intArrayOf(6, 8, 5, 2, -1, -1, 1, 2, 4),
        "Vocal" to intArrayOf(-2, -1, 0, 3, 5, 5, 3, 1, -1),
        "Treble Boost" to intArrayOf(-2, 0, 0, 0, 1, 3, 5, 7, 8),
        "V-Shape (Bass & Treble)" to intArrayOf(7, 5, 2, -2, -3, -1, 3, 6, 8),
        "Acoustic" to intArrayOf(4, 3, 2, 4, 2, 1, 2, 3, 3),
        "Late Night" to intArrayOf(3, 5, 4, 2, 0, 0, 1, 3, 4),
        // ── إعدادات الموسيقى العربية ──
        "طرب" to intArrayOf(2, 3, 2, 5, 7, 6, 3, 1, 0),
        "شعبي" to intArrayOf(6, 5, 3, 4, 3, 2, 1, 0, -1),
        "خليجي" to intArrayOf(4, 4, 2, 3, 2, 1, 2, 3, 3),
        "عود" to intArrayOf(1, 5, 6, 5, 2, -1, 1, 2, 2),
        "ناي" to intArrayOf(-1, 2, 4, 5, 5, 4, 5, 4, 2),
        "سماع ليلي" to intArrayOf(2, 3, 4, 3, 2, 1, 1, 2, 1)
    )

    /** أسماء البريستات بترتيب ثابت، لعرضها في الواجهة. */
    val names: List<String> = presetCurves.map { it.first }

    /**
     * يحسب مستويات dB (بوحدة millibel كما يتوقعها android.media.audiofx.Equalizer)
     * لبريست معيّن عند ترددات مراكز نطاقات الجهاز الفعلية [deviceCenterFreqsMilliHz]
     * (بوحدة milliHz كما تُرجعها Equalizer.getCenterFreq)، مع تقييدها ضمن
     * [levelRangeMillibel] المسموح به على هذا الجهاز.
     *
     * يُعيد null إذا لم يكن اسم البريست معروفاً.
     */
    fun levelsFor(
        presetName: String,
        deviceCenterFreqsMilliHz: List<Int>,
        levelRangeMillibel: ShortArray?
    ): List<Short>? {
        val curve = presetCurves.firstOrNull { it.first == presetName }?.second ?: return null
        val minLevel = levelRangeMillibel?.getOrNull(0)?.toInt() ?: -1500
        val maxLevel = levelRangeMillibel?.getOrNull(1)?.toInt() ?: 1500

        return deviceCenterFreqsMilliHz.map { centerFreqMilliHz ->
            val freqHz = centerFreqMilliHz / 1000.0
            val gainDb = sampleCurveAtFrequency(freqHz, curve)
            val gainMillibel = (gainDb * 100.0).toInt()
            gainMillibel.coerceIn(minLevel, maxLevel).toShort()
        }
    }

    /**
     * يأخذ عيّنة من منحنى البريست (المعرَّف عند referenceFrequencies) عند تردد
     * [freqHz] عشوائي، باستخدام تضخيم خطي بمقياس لوغاريتمي للتردد. الترددات
     * خارج مدى المنحنى المرجعي تُثبَّت على أقرب طرف بدل الاستقراء (extrapolation)
     * لتفادي قيم مبالغ فيها عند الأطراف.
     */
    private fun sampleCurveAtFrequency(freqHz: Double, curve: IntArray): Double {
        val logFreq = kotlin.math.ln(freqHz.coerceAtLeast(1.0))
        val refLog = referenceFrequencies.map { kotlin.math.ln(it.toDouble()) }

        if (logFreq <= refLog.first()) return curve.first().toDouble()
        if (logFreq >= refLog.last()) return curve.last().toDouble()

        for (i in 0 until refLog.size - 1) {
            val lo = refLog[i]
            val hi = refLog[i + 1]
            if (logFreq in lo..hi) {
                val t = if (hi > lo) (logFreq - lo) / (hi - lo) else 0.0
                val gLo = curve[i]
                val gHi = curve[i + 1]
                return gLo + t * (gHi - gLo)
            }
        }
        return 0.0
    }
}
