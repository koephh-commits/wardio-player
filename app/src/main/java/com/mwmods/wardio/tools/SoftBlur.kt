package com.mwmods.wardio.tools

import android.graphics.Bitmap
import android.os.Build
import coil.size.Size
import coil.transform.Transformation

/**
 * Blur that works on every Android version. Modifier.blur / RenderEffect only exist on Android 12+
 * (below that the picture simply stays sharp) and RemoteViews can't use them at all. Instead the
 * cover is shrunk to a tiny square, blurred with a few box-blur passes there (cheap, a few
 * thousand pixels) and scaled back up smoothly. The result is a soft cover picture that looks the
 * same on every device, used by the home-screen widget and the mini players.
 */
object SoftBlur {
    const val WORK_SIZE = 48
    const val OUTPUT_SIZE = 96

    /** [الخلفيات الكبيرة] حجم أكبر قليلاً حتى يبقى التكبير ناعماً على الشاشة الكاملة. */
    const val FULLSCREEN_OUTPUT_SIZE = 128

    /** [توحيد] درجة التمويه الافتراضية = نفس المشغل المصغر في كل البرنامج. */
    const val DEFAULT_LEVEL = 60

    /** [توحيد] الدرجة الافتراضية لخلفية المشغل الأساسي (قابلة للتغيير من الإعدادات). */
    const val BACKGROUND_LEVEL = 80

    /** Blur strength (box radius on the 48px working bitmap) for a 0..100 slider value. */
    fun radiusForLevel(level: Int): Int =
        if (level <= 0) 0 else 1 + level.coerceIn(0, 100) * 9 / 100

    /**
     * كلما قلّت النسبة زادت دقة الصورة الناتجة حتى لا تظهر مكعّبة (pixelated) عند تمويه خفيف.
     * base = الحجم المعتاد (96 للمصغّر، 128 للشاشة الكاملة).
     */
    fun outputSizeForLevel(level: Int, base: Int): Int = when {
        level <= 30 -> base * 3
        level <= 55 -> base * 2
        else -> base
    }

    /**
     * Returns a blurred, square copy of [source] (its centered square, cropped). [source] itself
     * is never modified or recycled, so this is safe to call on bitmaps owned by an image loader.
     */
    fun blur(
        source: Bitmap,
        radius: Int,
        workSize: Int = WORK_SIZE,
        outputSize: Int = OUTPUT_SIZE
    ): Bitmap {
        // Hardware bitmaps can't be read pixel by pixel.
        val readable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && source.config == Bitmap.Config.HARDWARE) {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: return source
        } else source

        val side = minOf(readable.width, readable.height).coerceAtLeast(1)
        val square = if (readable.width == readable.height) {
            readable
        } else {
            Bitmap.createBitmap(readable, (readable.width - side) / 2, (readable.height - side) / 2, side, side)
        }
        // 0% = بدون تمويه: الغلاف نفسه بحجم الإخراج.
        if (radius <= 0) {
            return Bitmap.createScaledBitmap(square, outputSize, outputSize, true)
        }
        // تمويه خفيف: نعمل بدقة أعلى ونضاعف نصف القطر بالتناسب لنفس الإحساس البصري.
        val ws = if (radius <= 3) maxOf(workSize, outputSize) else workSize
        val scaledRadius = if (ws == workSize) radius else radius * ws / workSize
        val work = Bitmap.createScaledBitmap(square, ws, ws, true)
        val pixels = IntArray(ws * ws)
        work.getPixels(pixels, 0, ws, 0, 0, ws, ws)

        val r = scaledRadius.coerceIn(1, ws / 2)
        val scratch = IntArray(pixels.size)
        blurPass(pixels, scratch, ws, r, horizontal = true)
        blurPass(scratch, pixels, ws, r, horizontal = false)
        blurPass(pixels, scratch, ws, r, horizontal = true)
        blurPass(scratch, pixels, ws, r, horizontal = false)

        val small = Bitmap.createBitmap(ws, ws, Bitmap.Config.ARGB_8888)
        small.setPixels(pixels, 0, ws, 0, 0, ws, ws)
        return if (ws == outputSize) small else Bitmap.createScaledBitmap(small, outputSize, outputSize, true)
    }

    /** One running-average box blur pass over a square ARGB image, edges clamped. */
    private fun blurPass(src: IntArray, dst: IntArray, size: Int, radius: Int, horizontal: Boolean) {
        val window = radius * 2 + 1
        for (line in 0 until size) {
            fun at(pos: Int): Int {
                val p = pos.coerceIn(0, size - 1)
                return if (horizontal) line * size + p else p * size + line
            }
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            for (k in -radius..radius) {
                val c = src[at(k)]
                a += c ushr 24
                r += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
            }
            for (pos in 0 until size) {
                dst[at(pos)] = ((a / window) shl 24) or ((r / window) shl 16) or ((g / window) shl 8) or (b / window)
                val incoming = src[at(pos + radius + 1)]
                val outgoing = src[at(pos - radius)]
                a += (incoming ushr 24) - (outgoing ushr 24)
                r += ((incoming shr 16) and 0xFF) - ((outgoing shr 16) and 0xFF)
                g += ((incoming shr 8) and 0xFF) - ((outgoing shr 8) and 0xFF)
                b += (incoming and 0xFF) - (outgoing and 0xFF)
            }
        }
    }
}

/**
 * Coil transformation that applies [SoftBlur] while an image loads. Use it together with a small
 * request size (e.g. 96x96) so only a tiny bitmap is ever decoded and kept in the cache.
 */
class SoftBlurTransformation(
    private val radius: Int,
    private val outputSize: Int = SoftBlur.OUTPUT_SIZE
) : Transformation {
    override val cacheKey: String = "SoftBlur-$radius-$outputSize"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap =
        SoftBlur.blur(input, radius, outputSize = outputSize)
}
