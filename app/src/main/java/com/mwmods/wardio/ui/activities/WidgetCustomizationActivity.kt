package com.mwmods.wardio.ui.activities

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mwmods.wardio.ui.utils.CoverShapes
import com.mwmods.wardio.R
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Scale
import com.mwmods.wardio.tools.PlaybackManager
import com.mwmods.wardio.tools.SettingsManager
import com.mwmods.wardio.tools.SoftBlur
import com.mwmods.wardio.tools.SoftBlurTransformation
import com.mwmods.wardio.tools.WidgetStyle
import com.mwmods.wardio.ui.components.BouncySwitch
import com.mwmods.wardio.ui.theme.WardioTheme

class WidgetCustomizationActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settingsManager = SettingsManager.getInstance(this)
        enableEdgeToEdge()
        setContent {
            val themeMode = settingsManager.themeMode
            val systemInDarkTheme = isSystemInDarkTheme()
            val targetDarkTheme = when (themeMode) {
                1 -> false
                2 -> true
                else -> systemInDarkTheme
            }

            var useCustomColors by remember { mutableStateOf(settingsManager.useCustomColors) }
            var customColorPalette by remember { mutableIntStateOf(settingsManager.customColorPalette) }
            var useAmoledPitchBlack by remember { mutableStateOf(settingsManager.useAmoledPitchBlack) }

            val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                        useCustomColors = settingsManager.useCustomColors
                        customColorPalette = settingsManager.customColorPalette
                        useAmoledPitchBlack = settingsManager.useAmoledPitchBlack
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            WardioTheme(
                darkTheme = targetDarkTheme,
                useCustomColors = useCustomColors,
                customColorPalette = customColorPalette,
                useAmoledPitchBlack = useAmoledPitchBlack
            ) {
                WidgetCustomizationScreen(
                    onBack = { finish() },
                    settingsManager = settingsManager
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetCustomizationScreen(
    onBack: () -> Unit,
    settingsManager: SettingsManager
) {
    val context = LocalContext.current
    var style by remember { mutableIntStateOf(settingsManager.widgetBackgroundStyle) }
    var customColor by remember { mutableIntStateOf(settingsManager.widgetCustomColor) }
    var opacity by remember { mutableIntStateOf(settingsManager.widgetOpacity) }
    var coverBlur by remember { mutableIntStateOf(settingsManager.widgetCoverBlur) }
    var coverDim by remember { mutableIntStateOf(settingsManager.widgetCoverDim) }
    var showCover by remember { mutableStateOf(settingsManager.widgetShowCover) }
    var showBadge by remember { mutableStateOf(settingsManager.widgetShowOutputBadge) }
    var coverShape by remember { mutableIntStateOf(settingsManager.widgetCoverShape) }
    var showPicker by remember { mutableStateOf(false) }

    // Every change is saved immediately and pushed to the widgets already on the home screen.
    fun chooseStyle(value: Int) {
        style = value
        settingsManager.widgetBackgroundStyle = value
        WidgetStyle.requestRefresh(context)
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        stringResource(R.string.widget_customization),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.cd_back),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            WidgetPreview(
                style = style,
                customColor = customColor,
                opacity = opacity,
                coverBlur = coverBlur,
                coverDim = coverDim,
                showCover = showCover,
                showBadge = showBadge,
                coverShape = coverShape
            )

            Spacer(modifier = Modifier.height(16.dp))

            SettingsSection(title = stringResource(R.string.widget_background)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpecialPaletteOption(
                        icon = Icons.Default.DarkMode,
                        title = stringResource(R.string.widget_bg_default),
                        subtitle = stringResource(R.string.widget_bg_default_desc),
                        selected = style == WidgetStyle.BG_DEFAULT,
                        swatch = null,
                        onClick = { chooseStyle(WidgetStyle.BG_DEFAULT) }
                    )
                    SpecialPaletteOption(
                        icon = Icons.Default.Palette,
                        title = stringResource(R.string.widget_bg_app),
                        subtitle = stringResource(R.string.widget_bg_app_desc),
                        selected = style == WidgetStyle.BG_APP,
                        swatch = null,
                        onClick = { chooseStyle(WidgetStyle.BG_APP) }
                    )
                    SpecialPaletteOption(
                        icon = Icons.Default.Album,
                        title = stringResource(R.string.widget_bg_cover),
                        subtitle = stringResource(R.string.widget_bg_cover_desc),
                        selected = style == WidgetStyle.BG_COVER,
                        swatch = null,
                        onClick = { chooseStyle(WidgetStyle.BG_COVER) }
                    )
                    SpecialPaletteOption(
                        icon = Icons.Default.BlurOn,
                        title = stringResource(R.string.widget_bg_cover_image),
                        subtitle = stringResource(R.string.widget_bg_cover_image_desc),
                        selected = style == WidgetStyle.BG_COVER_IMAGE,
                        swatch = null,
                        onClick = { chooseStyle(WidgetStyle.BG_COVER_IMAGE) }
                    )
                    SpecialPaletteOption(
                        icon = Icons.Default.Colorize,
                        title = stringResource(R.string.palette_manual),
                        subtitle = stringResource(R.string.palette_manual_desc),
                        selected = style == WidgetStyle.BG_CUSTOM,
                        swatch = Color(customColor),
                        onClick = {
                            chooseStyle(WidgetStyle.BG_CUSTOM)
                            showPicker = true
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                tonalElevation = 1.dp
            ) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.widget_opacity),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$opacity%",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = opacity.toFloat(),
                        onValueChange = { opacity = it.toInt() },
                        onValueChangeFinished = {
                            settingsManager.widgetOpacity = opacity
                            WidgetStyle.requestRefresh(context)
                        },
                        valueRange = 30f..100f,
                        steps = 13,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (style == WidgetStyle.BG_COVER_IMAGE) {
                Spacer(modifier = Modifier.height(16.dp))
                WidgetSliderCard(
                    title = stringResource(R.string.widget_cover_blur),
                    value = coverBlur,
                    range = 0..100,
                    onValueChange = { coverBlur = it },
                    onValueChangeFinished = {
                        settingsManager.widgetCoverBlur = coverBlur
                        WidgetStyle.requestRefresh(context)
                    }
                )
                Spacer(modifier = Modifier.height(16.dp))
                WidgetSliderCard(
                    title = stringResource(R.string.widget_cover_dim),
                    value = coverDim,
                    range = 0..80,
                    onValueChange = { coverDim = it },
                    onValueChangeFinished = {
                        settingsManager.widgetCoverDim = coverDim
                        WidgetStyle.requestRefresh(context)
                    }
                )
            }

            if (showCover) {
                Spacer(modifier = Modifier.height(16.dp))
                SettingsSection(title = stringResource(R.string.cover_shape_title)) {
                    WidgetCoverShapeSelector(
                        selected = coverShape,
                        onSelect = {
                            coverShape = it
                            settingsManager.widgetCoverShape = it
                            WidgetStyle.requestRefresh(context)
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            SettingsPreferenceItem(
                headlineText = stringResource(R.string.widget_show_cover),
                supportingText = stringResource(R.string.widget_show_cover_desc),
                icon = Icons.Default.Image,
                position = SectionPosition.FIRST,
                trailingContent = {
                    BouncySwitch(
                        checked = showCover,
                        onCheckedChange = {
                            showCover = it
                            settingsManager.widgetShowCover = it
                            WidgetStyle.requestRefresh(context)
                        },
                        thumbContent = {
                            Icon(
                                imageVector = if (showCover) Icons.Default.Check else Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(SwitchDefaults.IconSize)
                            )
                        }
                    )
                }
            )
            SettingsPreferenceItem(
                headlineText = stringResource(R.string.widget_show_output),
                supportingText = stringResource(R.string.widget_show_output_desc),
                icon = Icons.Default.Bluetooth,
                position = SectionPosition.LAST,
                trailingContent = {
                    BouncySwitch(
                        checked = showBadge,
                        onCheckedChange = {
                            showBadge = it
                            settingsManager.widgetShowOutputBadge = it
                            WidgetStyle.requestRefresh(context)
                        },
                        thumbContent = {
                            Icon(
                                imageVector = if (showBadge) Icons.Default.Check else Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(SwitchDefaults.IconSize)
                            )
                        }
                    )
                }
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showPicker) {
        ManualColorPickerDialog(
            initial = customColor,
            onDismiss = { showPicker = false },
            onConfirm = { argb ->
                customColor = argb
                settingsManager.widgetCustomColor = argb
                chooseStyle(WidgetStyle.BG_CUSTOM)
                showPicker = false
            }
        )
    }
}

/** Mock of the real widget. Uses the same color rules as WidgetStyle, so what you see is what you get. */
@Composable
private fun WidgetPreview(
    style: Int,
    customColor: Int,
    opacity: Int,
    coverBlur: Int,
    coverDim: Int,
    showCover: Boolean,
    showBadge: Boolean,
    coverShape: Int
) {
    val context = LocalContext.current
    val previewSong = PlaybackManager.getInstance(context).currentSong

    // Make sure the current song's cover is in the shared widget cache, so the cover-based styles
    // render on the home screen too (not only in this preview), then push it to the widgets.
    LaunchedEffect(previewSong) {
        if (previewSong != null && WidgetStyle.ensureCover(context.applicationContext, previewSong)) {
            WidgetStyle.requestRefresh(context)
        }
    }

    // Same rule as the real widget: the cached cover only counts when it belongs to the song that
    // is playing. WidgetStyle.revision changes when a cover is published, which recomputes this.
    val coverRevision = WidgetStyle.revision
    val coverReady = remember(previewSong?.id, coverRevision) {
        previewSong != null && WidgetStyle.cachedSongId == previewSong.id
    }
    val coverColor = if (coverReady) WidgetStyle.cachedCoverColor else null
    val hasBackgroundArt = coverReady && WidgetStyle.cachedBackgroundSource != null
    val seed = remember(style, customColor, coverColor) {
        WidgetStyle.resolveSeed(context, style, customColor, coverColor)
    }
    val darkContent = WidgetStyle.needsDarkContent(style, seed)
    val content = if (darkContent) Color(0xFF1B1B1F) else Color.White
    val secondary = if (darkContent) Color(0xFF49454F) else Color(0xFFD0D0D0)

    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.widget_preview),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .clip(RoundedCornerShape(28.dp))
            ) {
                // Stand-in wallpaper, so the opacity setting is visible in the preview.
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFFE57373), Color(0xFF64B5F6), Color(0xFF81C784))
                            )
                        )
                )
                if (style == WidgetStyle.BG_COVER_IMAGE && hasBackgroundArt && previewSong != null) {
                    // Same pipeline as the real widget (SoftBlur, same radius), so the preview
                    // matches it and also blurs on Android versions below 12.
                    val blurRequest = remember(previewSong.id, coverBlur) {
                        ImageRequest.Builder(context)
                            .data(previewSong.coverUrl ?: previewSong.uri)
                            .size(SoftBlur.OUTPUT_SIZE)
                            .scale(Scale.FILL)
                            .allowHardware(false)
                            .transformations(SoftBlurTransformation(SoftBlur.radiusForLevel(coverBlur)))
                            .build()
                    }
                    AsyncImage(
                        model = blurRequest,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .matchParentSize()
                            .alpha(opacity / 100f)
                    )
                    // Same darkening as the real widget, including the extra for light covers.
                    val dim = WidgetStyle.effectiveCoverDim(coverDim, coverColor)
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(Color.Black.copy(alpha = dim / 100f * opacity / 100f))
                    )
                } else Box(
                    modifier = Modifier
                        .matchParentSize()
                        .alpha(opacity / 100f)
                        .background(
                            if (seed == null) {
                                Brush.linearGradient(
                                    listOf(Color(0xFF2A292E), Color(0xFF1B1A1E), Color(0xFF111013))
                                )
                            } else {
                                Brush.linearGradient(listOf(Color(seed), Color(seed)))
                            }
                        )
                )
                Row(
                    modifier = Modifier.fillMaxSize().padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (showCover) {
                        // Same rule as the real widget: default is the wide rounded rectangle,
                        // square / circular are exactly as wide as they are tall.
                        val coverClip = CoverShapes.of(coverShape, 20.dp, 0.dp)
                        Box(
                            modifier = (if (coverShape == 0) Modifier.width(96.dp).fillMaxHeight()
                                else Modifier.fillMaxHeight().aspectRatio(1f))
                                .clip(coverClip)
                                .background(content.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Album,
                                contentDescription = null,
                                tint = content.copy(alpha = 0.6f),
                                modifier = Modifier.size(40.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        if (showBadge) {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(content.copy(alpha = 0.2f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Bluetooth,
                                    contentDescription = null,
                                    tint = content,
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.output_bluetooth),
                                    color = content,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = stringResource(R.string.widget_sample_title),
                                color = content,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(R.string.widget_sample_artist),
                                color = secondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            // Same as the real widget: Previous/Next stay on fixed sides even in RTL.
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.SkipPrevious, null, tint = content, modifier = Modifier.size(28.dp))
                                    Icon(Icons.Default.PlayArrow, null, tint = content, modifier = Modifier.size(36.dp))
                                    Icon(Icons.Default.SkipNext, null, tint = content, modifier = Modifier.size(28.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}


/** Cover shape picker; the same shared grid as the main player's cover shape screen. */
@Composable
private fun WidgetCoverShapeSelector(selected: Int, onSelect: (Int) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        CoverShapeGrid(selected = selected, onSelect = onSelect)
    }
}

/** Card with a title, the current value in percent and a slider; same look as the opacity card. */
@Composable
private fun WidgetSliderCard(
    title: String,
    value: Int,
    range: IntRange,
    onValueChange: (Int) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        tonalElevation = 1.dp
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "$value%",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = value.toFloat(),
                onValueChange = { onValueChange(it.toInt()) },
                onValueChangeFinished = onValueChangeFinished,
                valueRange = range.first.toFloat()..range.last.toFloat(),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
