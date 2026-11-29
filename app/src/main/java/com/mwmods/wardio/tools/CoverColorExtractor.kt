package com.mwmods.wardio.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * Extracts one representative color from a song's cover art.
 * No extra dependency (no androidx.palette) — keeps the APK small and F-Droid friendly.
 */
object CoverColorExtractor {

    /** Returns null when the song has no cover art (or it can't be decoded). */
    suspend fun extract(context: Context, song: Song?): Color? {
        if (song == null) return null
        return withContext(Dispatchers.Default) {
            runCatching {
                val request = ImageRequest.Builder(context)
                    .data(song.coverUrl ?: song.uri)
                    .size(64) // tiny — we only need colors, keeps it cheap on low-end devices
                    .allowHardware(false) // pixels must be readable
                    .build()
                val result = context.imageLoader.execute(request)
                val drawable = (result as? SuccessResult)?.drawable ?: return@runCatching null
                val bitmap = (drawable as? BitmapDrawable)?.bitmap ?: drawable.toBitmap(64, 64)
                fromBitmap(bitmap)
            }.getOrNull()
        }
    }

    /**
     * Same extraction for a bitmap the caller already has (e.g. the widget's album art).
     * Works on a tiny downscaled copy, so it is cheap even for large covers.
     */
    fun fromBitmap(source: Bitmap): Color? = runCatching {
        val safe = if (source.config == Bitmap.Config.HARDWARE) source.copy(Bitmap.Config.ARGB_8888, false) else source
        val scale = 64f / max(safe.width, safe.height).coerceAtLeast(1)
        val small = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                safe,
                (safe.width * scale).toInt().coerceAtLeast(1),
                (safe.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else safe
        val result = dominantColor(small)
        if (small !== safe) small.recycle()
        if (safe !== source) safe.recycle()
        result
    }.getOrNull()

    /**
     * Hue-bucket histogram weighted by saturation. Picks the most "colorful" bucket
     * rather than the plain average (which tends to turn muddy grey/brown).
     * Near-grayscale covers return a neutral (low-saturation) seed.
     */
    private fun dominantColor(bitmap: Bitmap): Color? {
        val w = bitmap.width
        val h = bitmap.height
        if (w == 0 || h == 0) return null
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val buckets = 24
        val weight = FloatArray(buckets)
        val sumR = FloatArray(buckets)
        val sumG = FloatArray(buckets)
        val sumB = FloatArray(buckets)
        var allR = 0f; var allG = 0f; var allB = 0f; var count = 0
        val hsv = FloatArray(3)

        for (p in pixels) {
            if ((p ushr 24) < 128) continue
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            allR += r; allG += g; allB += b; count++
            android.graphics.Color.RGBToHSV(r, g, b, hsv)
            val s = hsv[1]
            val v = hsv[2]
            if (s < 0.15f || v < 0.18f) continue // skip greys, near-black and washed-out pixels
            val idx = ((hsv[0] / 360f) * buckets).toInt().coerceIn(0, buckets - 1)
            val wgt = s * (0.4f + 0.6f * v)
            weight[idx] += wgt
            sumR[idx] += r * wgt; sumG[idx] += g * wgt; sumB[idx] += b * wgt
        }
        if (count == 0) return null

        var best = 0
        for (i in 1 until buckets) if (weight[i] > weight[best]) best = i

        // Not enough colorful pixels -> grayscale cover: use the (neutral) average.
        if (weight[best] < count * 0.02f) {
            return Color(
                (allR / count).toInt().coerceIn(0, 255),
                (allG / count).toInt().coerceIn(0, 255),
                (allB / count).toInt().coerceIn(0, 255)
            )
        }
        val wt = max(weight[best], 1e-6f)
        return Color(
            (sumR[best] / wt).toInt().coerceIn(0, 255),
            (sumG[best] / wt).toInt().coerceIn(0, 255),
            (sumB[best] / wt).toInt().coerceIn(0, 255)
        )
    }
}
