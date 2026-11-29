package com.mwmods.wardio.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils

/**
 * Builds a full Material 3 color scheme from a single seed color (album cover or
 * user-picked). Uses plain HSL math — cheap enough to run on every song change
 * even on low-end devices, and needs no extra library.
 */
fun schemeFromSeed(seed: Color, dark: Boolean): ColorScheme {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(seed.toArgb(), hsl)
    val hue = hsl[0]
    // Keep vivid seeds vivid but tame; leave near-grey seeds (grayscale covers) neutral.
    val sat = if (hsl[1] < 0.10f) hsl[1] else hsl[1].coerceIn(0.35f, 0.75f)
    val hue2 = (hue + 60f) % 360f

    fun t(h: Float, s: Float, l: Float): Color =
        Color(ColorUtils.HSLToColor(floatArrayOf(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))))

    return if (!dark) {
        val primary = t(hue, sat, 0.40f)
        lightColorScheme(
            primary = primary,
            onPrimary = Color.White,
            primaryContainer = t(hue, sat * 0.9f, 0.90f),
            onPrimaryContainer = t(hue, sat, 0.12f),
            inversePrimary = t(hue, sat, 0.80f),
            secondary = t(hue, sat * 0.35f, 0.40f),
            onSecondary = Color.White,
            secondaryContainer = t(hue, sat * 0.40f, 0.90f),
            onSecondaryContainer = t(hue, sat * 0.40f, 0.12f),
            tertiary = t(hue2, sat * 0.60f, 0.40f),
            onTertiary = Color.White,
            tertiaryContainer = t(hue2, sat * 0.60f, 0.90f),
            onTertiaryContainer = t(hue2, sat * 0.60f, 0.12f),
            background = t(hue, sat * 0.30f, 0.98f),
            onBackground = t(hue, 0.10f, 0.10f),
            surface = t(hue, sat * 0.30f, 0.98f),
            onSurface = t(hue, 0.10f, 0.10f),
            surfaceVariant = t(hue, sat * 0.25f, 0.90f),
            onSurfaceVariant = t(hue, 0.12f, 0.30f),
            surfaceTint = primary,
            inverseSurface = t(hue, 0.10f, 0.20f),
            inverseOnSurface = t(hue, sat * 0.25f, 0.95f),
            outline = t(hue, 0.08f, 0.50f),
            outlineVariant = t(hue, 0.15f, 0.80f),
            surfaceDim = t(hue, sat * 0.25f, 0.87f),
            surfaceBright = t(hue, sat * 0.30f, 0.98f),
            surfaceContainerLowest = t(hue, sat * 0.20f, 0.995f),
            surfaceContainerLow = t(hue, sat * 0.25f, 0.96f),
            surfaceContainer = t(hue, sat * 0.25f, 0.94f),
            surfaceContainerHigh = t(hue, sat * 0.25f, 0.92f),
            surfaceContainerHighest = t(hue, sat * 0.25f, 0.90f)
        )
    } else {
        val primary = t(hue, sat, 0.80f)
        darkColorScheme(
            primary = primary,
            onPrimary = t(hue, sat, 0.20f),
            primaryContainer = t(hue, sat * 0.70f, 0.30f),
            onPrimaryContainer = t(hue, sat, 0.90f),
            inversePrimary = t(hue, sat, 0.40f),
            secondary = t(hue, sat * 0.35f, 0.80f),
            onSecondary = t(hue, sat * 0.35f, 0.20f),
            secondaryContainer = t(hue, sat * 0.30f, 0.30f),
            onSecondaryContainer = t(hue, sat * 0.35f, 0.90f),
            tertiary = t(hue2, sat * 0.60f, 0.80f),
            onTertiary = t(hue2, sat * 0.60f, 0.20f),
            tertiaryContainer = t(hue2, sat * 0.50f, 0.30f),
            onTertiaryContainer = t(hue2, sat * 0.60f, 0.90f),
            background = t(hue, sat * 0.25f, 0.08f),
            onBackground = t(hue, 0.10f, 0.90f),
            surface = t(hue, sat * 0.25f, 0.08f),
            onSurface = t(hue, 0.10f, 0.90f),
            surfaceVariant = t(hue, sat * 0.20f, 0.30f),
            onSurfaceVariant = t(hue, 0.12f, 0.80f),
            surfaceTint = primary,
            inverseSurface = t(hue, 0.10f, 0.90f),
            inverseOnSurface = t(hue, sat * 0.25f, 0.20f),
            outline = t(hue, 0.08f, 0.60f),
            outlineVariant = t(hue, 0.12f, 0.30f),
            surfaceDim = t(hue, sat * 0.25f, 0.06f),
            surfaceBright = t(hue, sat * 0.22f, 0.24f),
            surfaceContainerLowest = t(hue, sat * 0.22f, 0.05f),
            surfaceContainerLow = t(hue, sat * 0.22f, 0.10f),
            surfaceContainer = t(hue, sat * 0.22f, 0.12f),
            surfaceContainerHigh = t(hue, sat * 0.22f, 0.16f),
            surfaceContainerHighest = t(hue, sat * 0.22f, 0.20f)
        )
    }
}
