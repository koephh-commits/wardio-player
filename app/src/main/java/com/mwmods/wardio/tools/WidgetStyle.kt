package com.mwmods.wardio.tools

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.BitmapShader
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.LayoutRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.mwmods.wardio.R
import com.mwmods.wardio.ui.utils.CoverShapes
import com.mwmods.wardio.ui.theme.ThemeColorState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Which of the three widget layouts fits the size the user gave the widget. */
enum class WidgetMode(@LayoutRes val layoutRes: Int) {
    /** 4x2 and bigger: cover on one side, title / artist / buttons on the other (the original layout). */
    FULL(R.layout.wardio_widget_layout),

    /** Narrow but two rows or more tall (2x2, 3x2): cover on top, text and buttons below. */
    TALL(R.layout.wardio_widget_layout_tall),

    /** One row tall (4x1, 3x1, 2x1): cover, text and buttons in a single row. */
    ROW(R.layout.wardio_widget_layout_row)
}

/**
 * Size of a placed widget in dp, as the launcher reports it (OPTION_APPWIDGET_MIN_WIDTH / _MIN_HEIGHT,
 * the smaller of the portrait / landscape sizes, so nothing is ever clipped). 0 = the launcher did not
 * say; that falls back to the full layout, like before.
 *
 * It decides the layout ([mode]) and which parts of it fit ([showCover], [showTitle], [showArtist],
 * [showPrev], [showOutput], [showOutputName]).
 *
 * [portraitHeightDp] is OPTION_APPWIDGET_MAX_HEIGHT: the height the widget really has on a portrait
 * home screen. Only the output badge of the one-row layout uses it.
 */
class WidgetSize(
    val widthDp: Int,
    val heightDp: Int,
    private val portraitHeightDp: Int = heightDp,
    forceMode: WidgetMode? = null
) {
    val mode: WidgetMode = forceMode ?: when {
        heightDp in 1..ROW_MAX_HEIGHT_DP -> WidgetMode.ROW
        widthDp in 1 until FULL_MIN_WIDTH_DP -> WidgetMode.TALL
        else -> WidgetMode.FULL
    }

    // Unknown (0) counts as "plenty of room", so the full layout shows everything as it used to.
    private val w get() = if (widthDp > 0) widthDp else Int.MAX_VALUE
    private val h get() = if (heightDp > 0) heightDp else Int.MAX_VALUE

    /** The one-row layout drops the cover when it would leave no room for the buttons. */
    val showCover: Boolean get() = mode != WidgetMode.ROW || w >= ROW_COVER_MIN_WIDTH_DP
    val showTitle: Boolean get() = mode != WidgetMode.ROW || w >= ROW_TEXT_MIN_WIDTH_DP
    val showArtist: Boolean get() = when (mode) {
        WidgetMode.FULL -> true
        WidgetMode.ROW -> w >= ROW_TEXT_MIN_WIDTH_DP
        WidgetMode.TALL -> h >= TALL_ARTIST_MIN_HEIGHT_DP
    }
    val showPrev: Boolean get() = w >= PREV_MIN_WIDTH_DP
    /** The output badge. In the one-row layout it sits above the buttons, so it needs height for both. */
    val showOutput: Boolean get() =
        mode != WidgetMode.ROW || portraitHeightDp <= 0 || portraitHeightDp >= ROW_OUTPUT_MIN_HEIGHT_DP
    /** Device name next to the icon. The tall layout's corner badge is icon only, to keep off the cover. */
    val showOutputName: Boolean get() = when (mode) {
        WidgetMode.FULL -> true
        WidgetMode.ROW -> w >= ROW_OUTPUT_NAME_MIN_WIDTH_DP
        WidgetMode.TALL -> false
    }

    /** A long title may wrap to a second line only when the square layout is tall enough for it. */
    val titleMaxLines: Int get() = if (mode == WidgetMode.TALL && portraitHeightDp >= TALL_TWO_LINE_MIN_HEIGHT_DP) 2 else 1

    // Size used for the aspect ratio of the cover-image background (the widget's default 4x2 when unknown).
    val bgWidthDp: Int get() = if (widthDp > 0) widthDp else 250
    val bgHeightDp: Int get() = if (portraitHeightDp > 0) portraitHeightDp else 110

    private companion object {
        const val ROW_MAX_HEIGHT_DP = 125      // up to here: one row (title + artist + buttons no longer fit stacked)
        const val FULL_MIN_WIDTH_DP = 250      // the full layout needs a cover (136dp) plus the 3 buttons
        const val ROW_COVER_MIN_WIDTH_DP = 205 // cover (~54dp) + 3 buttons (~116dp) + padding
        const val ROW_TEXT_MIN_WIDTH_DP = 265  // ... plus ~60dp of text
        const val TALL_ARTIST_MIN_HEIGHT_DP = 150
        const val TALL_TWO_LINE_MIN_HEIGHT_DP = 200
        const val PREV_MIN_WIDTH_DP = 150      // below this only play / next fit (2 columns on a tight grid)
        const val ROW_OUTPUT_MIN_HEIGHT_DP = 62     // badge (~18dp) + play button (40dp)
        const val ROW_OUTPUT_NAME_MIN_WIDTH_DP = 140 // below this the badge shows its icon only
    }
}

/**
 * Applies the user's widget customization (Customization -> Widget) to the home-screen
 * widget's RemoteViews. Both update paths (WardioWidgetProvider and MusicService) call
 * [apply], so the widget looks the same no matter which one rendered it last.
 *
 * With the default settings nothing is changed at all: the layout's own dark gradient,
 * white text and all elements stay exactly as before.
 */
object WidgetStyle {
    const val BG_DEFAULT = 0
    const val BG_APP = 1
    const val BG_COVER = 2
    const val BG_CUSTOM = 3
    /** The (blurred) song cover picture itself fills the widget background. */
    const val BG_COVER_IMAGE = 4

    // Cover shape, same values as the main player's coverShape setting.
    const val COVER_SHAPE_DEFAULT = 0
    const val COVER_SHAPE_SQUARE = 1
    const val COVER_SHAPE_CIRCLE = 2
    private const val SHAPED_COVER_SIZE = 320
    private const val PLACEHOLDER_SIZE = 256

    private const val BG_SOURCE_SIZE = 96
    private const val BLUR_WORK_SIZE = 48
    private const val BLUR_OUTPUT_SIZE = 128
    private const val COVER_LOAD_SIZE = 640
    private const val DEFAULT_SEED = 0xFF6650A4.toInt()
    private const val DARK_TEXT = 0xFF1B1B1F.toInt()
    private const val DARK_TEXT_SECONDARY = 0xFF49454F.toInt()
    private const val LIGHT_TEXT_SECONDARY = 0xFFD0D0D0.toInt()

    // Cover published by MusicService so the provider path (resize, settings change, paused
    // state) can also draw the cover and the cover-based color, not only the 1s service tick.
    @Volatile var cachedSongId: Long = -1L
        private set
    @Volatile var cachedArt: Bitmap? = null
        private set
    @Volatile var cachedCoverColor: Int? = null
        private set
    // Small square copy of the raw cover: the source for the blurred cover-image background.
    @Volatile var cachedBackgroundSource: Bitmap? = null
        private set
    // Centered square copy of the cover (max 320px): the source for the square / circular shapes.
    @Volatile var cachedSquareArt: Bitmap? = null
        private set

    /**
     * Changes every time a cover is published or cleared. The customization screen reads it during
     * composition, so its preview redraws as soon as the cover it was waiting for is available.
     */
    var revision by mutableIntStateOf(0)
        private set

    private var blurKey: String? = null
    private var blurBitmap: Bitmap? = null

    // Key (song + cover source) of the last cover load that was started. One attempt per key, so a
    // song WITHOUT a cover is not looked up again on every 1s widget tick, while a changed cover
    // (tag editor) or a new song gets a fresh attempt.
    private var attemptedKey: String? = null

    fun publish(
        songId: Long,
        roundedArt: Bitmap?,
        coverColor: Int?,
        backgroundSource: Bitmap? = null,
        squareArt: Bitmap? = null
    ) {
        cachedArt = roundedArt
        cachedCoverColor = coverColor
        cachedBackgroundSource = backgroundSource
        cachedSquareArt = squareArt
        cachedSongId = songId
        revision++
    }

    private fun coverKey(song: Song): String = "${song.id}|${song.coverUrl ?: song.uri}"

    /** True when the cover of [song] was never looked up (so [ensureCover] would do real work). */
    @Synchronized
    fun needsCoverLoad(song: Song): Boolean = attemptedKey != coverKey(song)

    @Synchronized
    private fun claimCoverLoad(song: Song): Boolean {
        val key = coverKey(song)
        if (attemptedKey == key) return false
        attemptedKey = key
        return true
    }

    /** False when a newer song already started its own load, so this (older) result must be dropped. */
    @Synchronized
    private fun isLatestClaim(song: Song): Boolean = attemptedKey == coverKey(song)

    @Synchronized
    private fun releaseCoverClaim(song: Song) {
        if (attemptedKey == coverKey(song)) attemptedKey = null
    }

    /**
     * Loads the cover of [song] once and publishes it (rounded cover, cover color and the small
     * background source), or publishes "no cover" when the song has none. Safe to call from any
     * update path: the home-screen provider, the service tick and the customization screen all use
     * it, so the cover-based styles work no matter which of them runs first.
     *
     * @return true when this call published something new (widgets should be redrawn), false when
     *         the cover was already handled or another caller is loading it right now.
     */
    suspend fun ensureCover(context: Context, song: Song): Boolean {
        if (!claimCoverLoad(song)) return false
        try {
            val art = loadCoverBitmap(context.applicationContext, song)
            if (!isLatestClaim(song)) return false
            if (art == null) {
                publish(-1L, null, null, null)
            } else {
                withContext(Dispatchers.Default) {
                    // Plain (un-rounded) copy: the rounded, correctly cropped cover is built per
                    // widget size in defaultCover(); rounding here was cropped away at display time.
                    val rounded = scaleForWidget(art)
                    val color = CoverColorExtractor.fromBitmap(art)?.toArgb()
                    val source = makeBackgroundSource(art)
                    val square = makeSquareCover(art)
                    if (isLatestClaim(song)) publish(song.id, rounded, color, source, square)
                }
            }
            return true
        } catch (e: CancellationException) {
            releaseCoverClaim(song)
            throw e
        } catch (e: Exception) {
            if (isLatestClaim(song)) publish(-1L, null, null, null)
            return true
        }
    }

    private suspend fun loadCoverBitmap(context: Context, song: Song): Bitmap? {
        val request = ImageRequest.Builder(context)
            .data(song.coverUrl ?: song.uri)
            .allowHardware(false)
            .size(COVER_LOAD_SIZE)
            .build()
        val drawable = (context.imageLoader.execute(request) as? SuccessResult)?.drawable ?: return null
        return withContext(Dispatchers.Default) {
            val bitmap = Bitmap.createBitmap(
                drawable.intrinsicWidth.coerceAtLeast(1),
                drawable.intrinsicHeight.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888
            )
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            bitmap
        }
    }

    /** Crops the cover to a centered square and shrinks it; cheap to keep and to blur later. */
    fun makeBackgroundSource(art: Bitmap): Bitmap {
        val side = minOf(art.width, art.height).coerceAtLeast(1)
        val square = Bitmap.createBitmap(art, (art.width - side) / 2, (art.height - side) / 2, side, side)
        val small = Bitmap.createScaledBitmap(square, BG_SOURCE_SIZE, BG_SOURCE_SIZE, true)
        if (square !== art && square !== small) square.recycle()
        return small
    }

    /** Crops the cover to a centered square of at most [SHAPED_COVER_SIZE] px (square / circular widget cover). */
    fun makeSquareCover(art: Bitmap): Bitmap {
        val side = minOf(art.width, art.height).coerceAtLeast(1)
        val square = Bitmap.createBitmap(art, (art.width - side) / 2, (art.height - side) / 2, side, side)
        val target = minOf(side, SHAPED_COVER_SIZE)
        if (target == side) return square
        val scaled = Bitmap.createScaledBitmap(square, target, target, true)
        if (square !== art && square !== scaled) square.recycle()
        return scaled
    }

    /**
     * Square keeps its sharp corners (like the main player), circular is masked into a circle, and the
     * custom shapes (squircle, hexagon, heart, star...) are masked with the same Path the player uses.
     */
    private fun maskToShape(source: Bitmap, shape: Int): Bitmap {
        if (shape != COVER_SHAPE_CIRCLE) {
            val pathShape = CoverShapes.pathShapeOf(shape) ?: return source
            val pw = source.width
            val ph = source.height
            val shaped = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
            val shapedPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            val path = pathShape.buildPath(androidx.compose.ui.geometry.Size(pw.toFloat(), ph.toFloat())).asAndroidPath()
            Canvas(shaped).drawPath(path, shapedPaint)
            return shaped
        }
        val w = source.width
        val h = source.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        Canvas(out).drawCircle(w / 2f, h / 2f, minOf(w, h) / 2f, paint)
        return out
    }

    private var shapedKey: String? = null
    private var shapedBitmap: Bitmap? = null
    private var placeholderKey: String? = null
    private var placeholderBitmap: Bitmap? = null

    /** The current cover in the chosen shape, cached because the service redraws the widget every second. */
    @Synchronized
    private fun shapedCover(shape: Int): Bitmap? {
        val square = cachedSquareArt ?: return null
        if (shape == COVER_SHAPE_SQUARE) return square
        val key = "$cachedSongId:${System.identityHashCode(square)}:$shape"
        val cached = shapedBitmap
        if (key == shapedKey && cached != null && !cached.isRecycled) return cached
        return maskToShape(square, shape).also {
            shapedKey = key
            shapedBitmap = it
        }
    }

    /** Placeholder (song without a cover) in the chosen shape. */
    @Synchronized
    private fun shapedPlaceholder(context: Context, shape: Int): Bitmap {
        val night = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val key = "$shape:$night"
        val cached = placeholderBitmap
        if (key == placeholderKey && cached != null && !cached.isRecycled) return cached
        val base = Bitmap.createBitmap(PLACEHOLDER_SIZE, PLACEHOLDER_SIZE, Bitmap.Config.ARGB_8888)
        ContextCompat.getDrawable(context, R.drawable.ic_wardio_placeholder)?.let { d ->
            d.setBounds(0, 0, PLACEHOLDER_SIZE, PLACEHOLDER_SIZE)
            d.draw(Canvas(base))
        }
        val result = maskToShape(base, shape)
        if (result !== base) base.recycle()
        placeholderKey = key
        placeholderBitmap = result
        return result
    }

    /** Plain copy of the cover, at most [DEFAULT_COVER_SOURCE_MAX] px on its longer side. */
    private fun scaleForWidget(art: Bitmap): Bitmap {
        val longest = maxOf(art.width, art.height)
        if (longest <= DEFAULT_COVER_SOURCE_MAX) return art
        val scale = DEFAULT_COVER_SOURCE_MAX / longest.toFloat()
        return Bitmap.createScaledBitmap(
            art,
            (art.width * scale).toInt().coerceAtLeast(1),
            (art.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    // Geometry of the default-shape cover in the full layout. Must match cover_container in
    // wardio_widget_layout.xml: 136dp wide, as tall as the widget minus the 10dp padding above and
    // below; corners 20dp. The one-row and tall layouts (ROW / TALL) use a rounded SQUARE instead:
    // their cover view is as wide as it is tall (ROW) or fits inside the free area (TALL), so the
    // bitmap does not depend on the widget's exact size.
    private const val COVER_WIDTH_DP = 136f
    private const val WIDGET_PADDING_DP = 10f
    private const val COVER_CORNER_DP = 20f
    private const val DEFAULT_COVER_OUT_W = 400
    private const val DEFAULT_COVER_SOURCE_MAX = 320
    private const val COMPACT_COVER_PX = 256
    private const val COMPACT_COVER_CORNER_RATIO = 0.22f

    private class CoverGeometry(val w: Int, val h: Int, val radius: Float)

    private fun coverGeometry(size: WidgetSize): CoverGeometry {
        if (size.mode != WidgetMode.FULL) {
            return CoverGeometry(COMPACT_COVER_PX, COMPACT_COVER_PX, COMPACT_COVER_PX * COMPACT_COVER_CORNER_RATIO)
        }
        val containerHDp = (size.bgHeightDp - 2 * WIDGET_PADDING_DP).coerceAtLeast(40f)
        val outH = (DEFAULT_COVER_OUT_W * containerHDp / COVER_WIDTH_DP).toInt().coerceIn(120, 800)
        return CoverGeometry(DEFAULT_COVER_OUT_W, outH, COVER_CORNER_DP * DEFAULT_COVER_OUT_W / COVER_WIDTH_DP)
    }

    /**
     * Center-crops [src] to [outW] x [outH] (what centerCrop used to do on screen) and draws the
     * rounded corners into the result with anti-aliasing. Because the crop happens BEFORE the
     * corners are drawn, the corners can never be cut off afterwards.
     */
    private fun roundedCrop(src: Bitmap, outW: Int, outH: Int, radius: Float): Bitmap {
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val scale = maxOf(outW / src.width.toFloat(), outH / src.height.toFloat())
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate((outW - src.width * scale) / 2f, (outH - src.height * scale) / 2f)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                .also { it.setLocalMatrix(matrix) }
        }
        Canvas(out).drawRoundRect(RectF(0f, 0f, outW.toFloat(), outH.toFloat()), radius, radius, paint)
        return out
    }

    private var defaultCoverKey: String? = null
    private var defaultCoverBitmap: Bitmap? = null
    private var defaultPlaceholderKey: String? = null
    private var defaultPlaceholderBitmap: Bitmap? = null

    /** The current cover cropped to the widget's cover area with rounded corners; cached per song + cover geometry. */
    @Synchronized
    private fun defaultCover(art: Bitmap, size: WidgetSize): Bitmap {
        val g = coverGeometry(size)
        val key = "$cachedSongId:${System.identityHashCode(art)}:${g.w}x${g.h}"
        val cached = defaultCoverBitmap
        if (key == defaultCoverKey && cached != null && !cached.isRecycled) return cached
        return roundedCrop(art, g.w, g.h, g.radius).also {
            defaultCoverKey = key
            defaultCoverBitmap = it
        }
    }

    /** Placeholder (song without a cover) cropped and rounded the same way as [defaultCover]. */
    @Synchronized
    private fun defaultPlaceholder(context: Context, size: WidgetSize): Bitmap {
        val g = coverGeometry(size)
        val night = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val key = "$night:${g.w}x${g.h}"
        val cached = defaultPlaceholderBitmap
        if (key == defaultPlaceholderKey && cached != null && !cached.isRecycled) return cached
        val base = Bitmap.createBitmap(PLACEHOLDER_SIZE, PLACEHOLDER_SIZE, Bitmap.Config.ARGB_8888)
        ContextCompat.getDrawable(context, R.drawable.ic_wardio_placeholder)?.let { d ->
            d.setBounds(0, 0, PLACEHOLDER_SIZE, PLACEHOLDER_SIZE)
            d.draw(Canvas(base))
        }
        val result = roundedCrop(base, g.w, g.h, g.radius)
        base.recycle()
        defaultPlaceholderKey = key
        defaultPlaceholderBitmap = result
        return result
    }

    /** True when the cover uses the separate square / circular view instead of the default one. */
    fun usesShapedCover(context: Context): Boolean =
        SettingsManager.getInstance(context).widgetCoverShape != COVER_SHAPE_DEFAULT

    /**
     * Default shape: the wide rounded-rectangle cover, sent as a bitmap already cropped to the cover
     * area with its corners drawn in. Square / circular: a
     * separate, exactly square view fed with a pre-masked bitmap, so the shape does not depend on
     * the launcher honoring clipToOutline and stays undistorted at any widget height.
     */
    private fun applyCover(
        context: Context,
        views: RemoteViews,
        s: SettingsManager,
        hasCover: Boolean,
        size: WidgetSize
    ) {
        // The one-row layout drops the cover when the widget is too narrow for it (see WidgetSize).
        val show = s.widgetShowCover && size.showCover
        val shape = s.widgetCoverShape
        val shaped = shape != COVER_SHAPE_DEFAULT
        views.setViewVisibility(R.id.cover_container, if (show && !shaped) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_cover_shaped, if (show && shaped) View.VISIBLE else View.GONE)
        if (show && shaped) {
            val bitmap = (if (hasCover) shapedCover(shape) else null) ?: shapedPlaceholder(context, shape)
            views.setImageViewBitmap(R.id.widget_cover_shaped, bitmap)
        }
        if (show && !shaped) {
            // Rounded corners are drawn into the bitmap itself (see defaultCover), not left to the
            // launcher's clipToOutline, which ColorOS / MIUI launchers ignore.
            val art = cachedArt
            val bitmap = if (hasCover && art != null) defaultCover(art, size) else defaultPlaceholder(context, size)
            views.setImageViewBitmap(R.id.widget_cover, bitmap)
        }
    }

    /**
     * Soft version of [source] for the widget background. RenderScript / RenderEffect can't be
     * used in RemoteViews, so this uses [SoftBlur] (box blur on a tiny bitmap, cheap), cached
     * per cover + blur level because the service refreshes the widget every second.
     */
    // The cover background is drawn at the placed widget's aspect ratio (see [WidgetSize]) with its
    // corners already rounded, so it no longer depends on the launcher honoring clipToOutline (many
    // launchers, e.g. MIUI/HyperOS, ignore it).
    private const val CORNER_DP = 28f
    private const val BG_OUT_W = 480

    /** Size of the widget [options] belong to (the Bundle from AppWidgetManager.getAppWidgetOptions). */
    fun sizeOf(options: Bundle?, forceMode: WidgetMode? = null): WidgetSize {
        val minHeight = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) ?: 0
        val maxHeight = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0
        return WidgetSize(
            options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0,
            minHeight,
            maxOf(minHeight, maxHeight),
            forceMode = forceMode
        )
    }

    @Synchronized
    fun blurredBackground(source: Bitmap, blurLevel: Int, size: WidgetSize): Bitmap {
        val wDp = size.bgWidthDp
        val hDp = size.bgHeightDp
        val key = "$cachedSongId:${System.identityHashCode(source)}:$blurLevel:$wDp:$hDp"
        val cached = blurBitmap
        if (key == blurKey && cached != null && !cached.isRecycled) return cached

        val blurred = SoftBlur.blur(
            source,
            SoftBlur.radiusForLevel(blurLevel),
            BLUR_WORK_SIZE,
            BLUR_OUTPUT_SIZE
        )

        val outW = BG_OUT_W
        val outH = (BG_OUT_W * hDp.toFloat() / wDp).toInt().coerceIn(60, 960)
        val pxPerDp = outW / wDp.toFloat()
        val radius = CORNER_DP * pxPerDp
        val result = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val scale = maxOf(outW / blurred.width.toFloat(), outH / blurred.height.toFloat())
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate((outW - blurred.width * scale) / 2f, (outH - blurred.height * scale) / 2f)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(blurred, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { it.setLocalMatrix(matrix) }
        }
        Canvas(result).drawRoundRect(RectF(0f, 0f, outW.toFloat(), outH.toFloat()), radius, radius, paint)
        if (blurred !== source) blurred.recycle()

        blurKey = key
        blurBitmap = result
        return result
    }

    /** Nothing is playing: forget the cover and allow a fresh load for whatever plays next. */
    @Synchronized
    fun clear() {
        attemptedKey = null
        publish(-1L, null, null, null)
    }

    /** Asks both widget providers (standard and 2x2 square) to redraw every placed widget now. */
    fun requestRefresh(context: Context) {
        context.sendBroadcast(
            Intent(context, WardioWidgetProvider::class.java).setAction("com.mwmods.wardio.WIDGET_UPDATE")
        )
        context.sendBroadcast(
            Intent(context, WardioSquareWidgetProvider::class.java).setAction("com.mwmods.wardio.WIDGET_UPDATE")
        )
    }

    /**
     * Opaque ARGB seed for the widget background, or null when the default gradient applies
     * (default style, or "song cover" style on a song without a cover).
     */
    fun resolveSeed(context: Context, style: Int, customColor: Int, coverColor: Int?): Int? = when (style) {
        BG_APP -> darken(appSeed(context, coverColor))
        BG_COVER -> coverColor?.let { darken(it) }
        BG_CUSTOM -> customColor or (0xFF shl 24)
        else -> null
    }

    /**
     * Darkening (0..85 %) drawn over the cover-image background. Light covers get a little extra so
     * the white text stays readable. Shared by the real widget and the preview so both match.
     */
    fun effectiveCoverDim(baseDim: Int, coverColor: Int?): Int {
        val lightCoverBoost = if (coverColor != null && ColorUtils.calculateLuminance(coverColor) > 0.5) 15 else 0
        return (baseDim + lightCoverBoost).coerceAtMost(85)
    }

    /** Only a light custom color needs dark text; every other style is dark enough for white. */
    fun needsDarkContent(style: Int, seed: Int?): Boolean =
        style == BG_CUSTOM && seed != null && ColorUtils.calculateLuminance(seed) > 0.55

    /**
     * [views] must have been built from [WidgetSize.mode]'s layout (`RemoteViews(packageName,
     * size.mode.layoutRes)`); this also sets what that layout shows at [size] (title / artist,
     * previous button, cover), so the caller only sets the song's texts, icons and click intents.
     */
    fun apply(
        context: Context,
        views: RemoteViews,
        size: WidgetSize,
        coverColor: Int?,
        backgroundArt: Bitmap? = null
    ) {
        val s = SettingsManager.getInstance(context)
        val style = s.widgetBackgroundStyle
        val opacity = s.widgetOpacity
        val seed = resolveSeed(context, style, s.widgetCustomColor, coverColor)

        // IMPORTANT: the launcher does NOT re-inflate the widget on every update, it re-applies the
        // new RemoteViews onto the view hierarchy it already has. Any property this method set on
        // an earlier call (visibility, alpha, color filter, root background) therefore survives
        // until it is explicitly overwritten. Every branch below must set the complete state of all
        // background layers, otherwise a layer left over from another style (e.g. the un-rounded
        // blurred cover image) keeps showing at its old alpha - which is exactly what made the
        // opacity slider look dead and the corners look sharp after leaving the cover-image style.
        if (style == BG_COVER_IMAGE && backgroundArt != null) {
            applyCoverImageBackground(views, backgroundArt, s, opacity, coverColor, size)
        } else if (seed == null && opacity >= 100) {
            applyDefaultBackground(views)
        } else {
            applyTintBackground(views, seed, opacity)
        }

        // Text / icon colors are also written every time (white by default, dark only for a light
        // custom color) so switching away from a light custom color does not leave dark text behind.
        val dark = needsDarkContent(style, seed)
        val primary = if (dark) DARK_TEXT else Color.WHITE
        val secondary = if (dark) DARK_TEXT_SECONDARY else LIGHT_TEXT_SECONDARY
        views.setTextColor(R.id.widget_title, primary)
        views.setTextColor(R.id.widget_artist, secondary)
        for (id in intArrayOf(R.id.widget_prev, R.id.widget_play_pause, R.id.widget_next)) {
            views.setInt(id, "setColorFilter", primary)
        }

        views.setTextColor(R.id.widget_output_text, primary)
        views.setInt(R.id.widget_output_icon, "setColorFilter", primary)

        // What fits at this size. Set on EVERY update (both ways), because the launcher re-applies
        // these RemoteViews onto the hierarchy it already has: a part hidden at one size must be
        // shown again when the widget is enlarged within the same layout.
        views.setViewVisibility(R.id.widget_title, if (size.showTitle) View.VISIBLE else View.GONE)
        views.setInt(R.id.widget_title, "setMaxLines", size.titleMaxLines)
        views.setViewVisibility(R.id.widget_artist, if (size.showArtist) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_prev, if (size.showPrev) View.VISIBLE else View.GONE)
        views.setViewVisibility(
            R.id.widget_output_pill,
            if (s.widgetShowOutputBadge && size.showOutput) View.VISIBLE else View.GONE
        )
        views.setViewVisibility(R.id.widget_output_text, if (size.showOutputName) View.VISIBLE else View.GONE)
        val coverShown = s.widgetShowCover && size.showCover
        if (size.mode == WidgetMode.ROW) {
            // Without text this view is only a spacer that keeps the buttons at the end of the row next
            // to the cover; with neither cover nor text it goes away so the buttons are centered.
            views.setViewVisibility(
                R.id.widget_text_container,
                if (size.showTitle || coverShown) View.VISIBLE else View.GONE
            )
        }

        applyCover(context, views, s, backgroundArt != null, size)
    }

    /**
     * Default look: the layout's own opaque dark gradient (rounded 28dp). All optional layers off.
     * The root background is restored explicitly because an earlier style may have removed it.
     */
    private fun applyDefaultBackground(views: RemoteViews) {
        views.setInt(R.id.widget_root, "setBackgroundResource", R.drawable.widget_background)
        views.setViewVisibility(R.id.widget_bg_tint, View.GONE)
        views.setViewVisibility(R.id.widget_bg_cover, View.GONE)
        views.setViewVisibility(R.id.widget_bg_scrim, View.GONE)
    }

    /**
     * Solid / translucent background: default gradient (seed == null), or the app / song-cover /
     * custom color. Drawn through an ImageView because a plain view background cannot be made
     * translucent from a RemoteViews.
     *
     * The root keeps an invisible ROUNDED background (widget_bg_clip) instead of none: the root's
     * clipToOutline takes its outline from that background, so with no background the outline
     * became a plain rectangle and nothing inside the widget was clipped to rounded corners.
     */
    private fun applyTintBackground(views: RemoteViews, seed: Int?, opacity: Int) {
        views.setInt(R.id.widget_root, "setBackgroundResource", R.drawable.widget_bg_clip)
        views.setViewVisibility(R.id.widget_bg_cover, View.GONE)
        views.setViewVisibility(R.id.widget_bg_scrim, View.GONE)

        views.setViewVisibility(R.id.widget_bg_tint, View.VISIBLE)
        if (seed == null) {
            views.setImageViewResource(R.id.widget_bg_tint, R.drawable.widget_background)
            // Clear any color filter left over from a previous colored style (0 = transparent
            // SRC_ATOP filter = no change to the drawable).
            views.setInt(R.id.widget_bg_tint, "setColorFilter", 0)
        } else {
            views.setImageViewResource(R.id.widget_bg_tint, R.drawable.widget_bg_shape)
            views.setInt(R.id.widget_bg_tint, "setColorFilter", seed)
        }
        views.setInt(R.id.widget_bg_tint, "setImageAlpha", opacity * 255 / 100)
    }

    /**
     * Blurred cover picture behind everything, like the blurred cover in the mini / full player.
     * The picture and the darkening layer both follow the opacity slider, so a low opacity gives
     * a see-through widget with a faint cover tint.
     */
    private fun applyCoverImageBackground(
        views: RemoteViews,
        art: Bitmap,
        s: SettingsManager,
        opacity: Int,
        coverColor: Int?,
        size: WidgetSize
    ) {
        // Invisible rounded background: keeps root's clipToOutline rounding the picture's corners.
        views.setInt(R.id.widget_root, "setBackgroundResource", R.drawable.widget_bg_clip)
        views.setViewVisibility(R.id.widget_bg_tint, View.GONE)

        views.setViewVisibility(R.id.widget_bg_cover, View.VISIBLE)
        views.setImageViewBitmap(R.id.widget_bg_cover, blurredBackground(art, s.widgetCoverBlur, size))
        views.setInt(R.id.widget_bg_cover, "setImageAlpha", opacity * 255 / 100)

        // Light covers need a little more darkening to keep the white text readable.
        val dim = effectiveCoverDim(s.widgetCoverDim, coverColor)
        if (dim > 0) {
            views.setViewVisibility(R.id.widget_bg_scrim, View.VISIBLE)
            views.setInt(R.id.widget_bg_scrim, "setColorFilter", Color.BLACK)
            views.setInt(R.id.widget_bg_scrim, "setImageAlpha", dim * opacity * 255 / 10000)
        } else {
            views.setViewVisibility(R.id.widget_bg_scrim, View.GONE)
        }
    }

    private fun appSeed(context: Context, coverColor: Int?): Int {
        val s = SettingsManager.getInstance(context)
        if (!s.useCustomColors) return systemAccent(context)
        return when (s.customColorPalette) {
            1 -> 0xFFB04B38.toInt()
            2 -> 0xFF386B52.toInt()
            3 -> 0xFF2E6580.toInt()
            4 -> 0xFF6E568F.toInt()
            5 -> 0xFF7F5700.toInt()
            ThemeColorState.PALETTE_COVER ->
                coverColor ?: ThemeColorState.coverSeed?.toArgb() ?: systemAccent(context)
            ThemeColorState.PALETTE_MANUAL -> s.manualColorArgb
            else -> DEFAULT_SEED
        }
    }

    private fun systemAccent(context: Context): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { context.getColor(android.R.color.system_accent1_600) }.getOrDefault(DEFAULT_SEED)
        } else DEFAULT_SEED

    /** Keeps the hue but forces a dark, slightly muted tone so white text stays readable. */
    private fun darken(color: Int): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[1] = hsl[1].coerceAtMost(0.60f)
        hsl[2] = hsl[2].coerceIn(0.14f, 0.26f)
        return ColorUtils.HSLToColor(hsl) or (0xFF shl 24)
    }
}
