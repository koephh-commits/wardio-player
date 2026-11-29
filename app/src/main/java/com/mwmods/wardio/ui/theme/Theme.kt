package com.mwmods.wardio.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

private val DarkColorScheme = darkColorScheme(
    primary = Purple80,
    secondary = PurpleGrey80,
    tertiary = Pink80
)

private val LightColorScheme = lightColorScheme(
    primary = Purple40,
    secondary = PurpleGrey40,
    tertiary = Pink40
)

// Soft Predefined Color Palettes
// 1. Sunset Peach
private val SunsetPeachLight = lightColorScheme(
    primary = Color(0xFFB04B38),
    secondary = Color(0xFF775651),
    tertiary = Color(0xFF705C2E)
)
private val SunsetPeachDark = darkColorScheme(
    primary = Color(0xFFFFB4AA),
    secondary = Color(0xFFE7BDB7),
    tertiary = Color(0xFFDEC48C)
)

// 2. Sage Green
private val SageGreenLight = lightColorScheme(
    primary = Color(0xFF386B52),
    secondary = Color(0xFF4F6354),
    tertiary = Color(0xFF3C6472)
)
private val SageGreenDark = darkColorScheme(
    primary = Color(0xFF9FD3B1),
    secondary = Color(0xFFB7CCBA),
    tertiary = Color(0xFFA3CDDC)
)

// 3. Ocean Breeze
private val OceanBreezeLight = lightColorScheme(
    primary = Color(0xFF2E6580),
    secondary = Color(0xFF4F626E),
    tertiary = Color(0xFF64597C)
)
private val OceanBreezeDark = darkColorScheme(
    primary = Color(0xFF99CCEA),
    secondary = Color(0xFFB7CAD6),
    tertiary = Color(0xFFCEC2EC)
)

// 4. Lavender Mist
private val LavenderMistLight = lightColorScheme(
    primary = Color(0xFF6E568F),
    secondary = Color(0xFF625B71),
    tertiary = Color(0xFF7D5262)
)
private val LavenderMistDark = darkColorScheme(
    primary = Color(0xFFD6BAFF),
    secondary = Color(0xFFCCC2DC),
    tertiary = Color(0xFFEFB8C9)
)

// 5. Warm Amber
private val WarmAmberLight = lightColorScheme(
    primary = Color(0xFF7F5700),
    secondary = Color(0xFF6C5D47),
    tertiary = Color(0xFF4F6548)
)
private val WarmAmberDark = darkColorScheme(
    primary = Color(0xFFFCBC43),
    secondary = Color(0xFFD7C4A7),
    tertiary = Color(0xFFB7CDA6)
)

/** أدنى سطوع (luminance) للون الأزرار فوق خلفية الغلاف المموّهة الداكنة، حتى تبقى الأيقونة واضحة. */
private const val MIN_CONTROLS_LUMINANCE_ON_BLUR = 0.35f

/** يفتّح اللون تدريجيًا نحو الأبيض إن كان أغمق من الحد الأدنى؛ الألوان الفاتحة أصلًا تمرّ كما هي. */
private fun liftForBlurBackdrop(color: Color): Color {
    if (color.luminance() >= MIN_CONTROLS_LUMINANCE_ON_BLUR) return color
    var amount = 0f
    var lifted = color
    while (lifted.luminance() < MIN_CONTROLS_LUMINANCE_ON_BLUR && amount < 1f) {
        amount += 0.05f
        lifted = lerp(color, Color.White, amount)
    }
    return lifted
}

/**
 * المصدر الوحيد للون زرّي التالي/السابق في كل مشغلات البرنامج (المصغّر، الأساسي، كلمات الأغاني، ومعاينة الإعدادات).
 *
 * - [useCustomControlsColor] = false: يعيد لون النص العادي للثيم (وكل مشغل يطبّق مظهره الافتراضي).
 * - اللوحات 1..5 تستعمل نسختها الفاتحة فوق الأسطح الداكنة (الثيم الداكن أو الغلاف المموّه).
 * - [ThemeColorState.CONTROLS_PALETTE_MANUAL] يعيد اللون الذي أنشأه المستخدم بنفسه.
 * - [onBlurBackdrop]: المشغل يعرض خلفية الغلاف المموّهة (داكنة دائمًا)، فيُفتَّح اللون الغامق تلقائيًا ليبقى واضحًا.
 *   لا علاقة لهذا بخيار "تكييف الأزرار": اللون المخصّص يعمل سواء كان التكييف مفعّلًا أم لا.
 *
 * [darkTheme] يُستنتج افتراضيًا من سطح الثيم الفعلي لا من إعداد النظام، فيطابق وضع التطبيق (فاتح/داكن/AMOLED).
 */
@Composable
fun getControlsPrimaryColor(
    useCustomControlsColor: Boolean,
    controlsColorPalette: Int,
    darkTheme: Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f,
    onBlurBackdrop: Boolean = false
): Color {
    if (!useCustomControlsColor) return MaterialTheme.colorScheme.onSurface
    val useLightVariant = darkTheme || onBlurBackdrop
    val base = when (controlsColorPalette) {
        1 -> if (useLightVariant) Color(0xFFFFB4AA) else Color(0xFFB04B38)
        2 -> if (useLightVariant) Color(0xFF9FD3B1) else Color(0xFF386B52)
        3 -> if (useLightVariant) Color(0xFF99CCEA) else Color(0xFF2E6580)
        4 -> if (useLightVariant) Color(0xFFD6BAFF) else Color(0xFF6E568F)
        5 -> if (useLightVariant) Color(0xFFFCBC43) else Color(0xFF7F5700)
        ThemeColorState.CONTROLS_PALETTE_MANUAL -> Color(ThemeColorState.controlsManualColor)
        else -> MaterialTheme.colorScheme.primary
    }
    return if (onBlurBackdrop) liftForBlurBackdrop(base) else base
}

/**
 * حاوية دائرة زرّي التالي/السابق عند تفعيل اللون المخصّص — نفس الحساب في كل المشغلات.
 * بدون [glass]: لون الزر بشفافية 20%. ومع تكييف الأزرار (حاوية زجاجية فوق الخلفية المموّهة) يُوضَع اللون
 * فوق الزجاج، فيجتمع مظهر التكييف مع اللون المخصّص بدل أن يلغي أحدهما الآخر.
 */
fun skipButtonContainerColor(accent: Color, glass: Color? = null): Color =
    if (glass == null) accent.copy(alpha = 0.2f) else accent.copy(alpha = 0.22f).compositeOver(glass)

@Composable
fun WardioTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    useCustomColors: Boolean = false,
    customColorPalette: Int = 0,
    useAmoledPitchBlack: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    // App's normal look: Material You on Android 12+, default purple below.
    val systemScheme = {
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            darkTheme -> DarkColorScheme
            else -> LightColorScheme
        }
    }

    val baseColorScheme = when {
        useCustomColors && customColorPalette == ThemeColorState.PALETTE_COVER -> {
            // Follow the current song's cover; songs without a cover fall back to the normal look.
            val seed = ThemeColorState.coverSeed
            if (seed != null) remember(seed, darkTheme) { schemeFromSeed(seed, darkTheme) } else systemScheme()
        }
        useCustomColors && customColorPalette == ThemeColorState.PALETTE_MANUAL -> {
            val manual = ThemeColorState.manualColor
            remember(manual, darkTheme) { schemeFromSeed(Color(manual), darkTheme) }
        }
        useCustomColors -> {
            if (darkTheme) {
                when (customColorPalette) {
                    1 -> SunsetPeachDark
                    2 -> SageGreenDark
                    3 -> OceanBreezeDark
                    4 -> LavenderMistDark
                    5 -> WarmAmberDark
                    else -> DarkColorScheme
                }
            } else {
                when (customColorPalette) {
                    1 -> SunsetPeachLight
                    2 -> SageGreenLight
                    3 -> OceanBreezeLight
                    4 -> LavenderMistLight
                    5 -> WarmAmberLight
                    else -> LightColorScheme
                }
            }
        }
        else -> systemScheme()
    }

    val colorScheme = if (darkTheme && useAmoledPitchBlack) {
        baseColorScheme.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceVariant = Color(0xFF121212),
            secondaryContainer = Color(0xFF121212)
        )
    } else {
        baseColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !darkTheme
        }
    }
}