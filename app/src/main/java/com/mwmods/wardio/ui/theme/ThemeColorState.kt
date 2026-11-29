package com.mwmods.wardio.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.mwmods.wardio.tools.SettingsManager

/**
 * Process-wide color state shared by every activity's [WardioTheme].
 *
 * Palette indices 1..5 are the fixed palettes; the two below are special modes that
 * are generated from a single "seed" color instead of a hard-coded scheme.
 */
object ThemeColorState {
    /** Theme follows the dominant color of the current song's cover. */
    const val PALETTE_COVER = 6

    /** Theme follows a color the user picked by hand. */
    const val PALETTE_MANUAL = 7

    /**
     * Index in `controlsColorPalette` (prev/next buttons) that means "the color the user made by hand".
     * 0..5 are the app color and the fixed palettes; this is a separate setting from the theme palettes above.
     */
    const val CONTROLS_PALETTE_MANUAL = 6

    /** Seed picked by the user (ARGB). Changing it recomposes every WardioTheme. */
    var manualColor by mutableIntStateOf(0xFF6650A4.toInt())

    /**
     * User-made color of the prev/next buttons (ARGB). Process-wide snapshot state, so every player
     * (mini, full, lyrics) that reads it through [getControlsPrimaryColor] recomposes the moment it changes.
     */
    var controlsManualColor by mutableIntStateOf(0xFF6650A4.toInt())

    /**
     * Dominant color of the current song's cover, or null when the song has no cover
     * (or nothing is playing). In that case the theme falls back to the app's normal
     * look (Material You on Android 12+, default purple below).
     */
    var coverSeed by mutableStateOf<Color?>(null)

    fun init(context: Context) {
        val settings = SettingsManager.getInstance(context)
        manualColor = settings.manualColorArgb
        controlsManualColor = settings.controlsManualColorArgb
    }
}
