package com.mwmods.wardio.ui.activities

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import android.content.Intent
import androidx.compose.material3.*
import com.mwmods.wardio.ui.components.BouncySwitch
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mwmods.wardio.R
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.AutoAwesome
import com.mwmods.wardio.tools.SettingsManager
import com.mwmods.wardio.ui.theme.WardioTheme
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.mwmods.wardio.ui.theme.ThemeColorState
import com.mwmods.wardio.tools.CoverColorExtractor
import com.mwmods.wardio.tools.PlaybackManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.material.icons.filled.Gesture

class CustomizationActivity : AppCompatActivity() {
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
            var isHapticVibrationEnabled by remember { mutableStateOf(settingsManager.isHapticVibrationEnabled) }
            var isSongInfoEnabled by remember { mutableStateOf(settingsManager.isSongInfoEnabled) }
            var isCinematicEnabled by remember { mutableStateOf(settingsManager.isCinematicPlayerEnabled) }
            WardioTheme(
                darkTheme = targetDarkTheme,
                useCustomColors = useCustomColors,
                customColorPalette = customColorPalette,
                useAmoledPitchBlack = useAmoledPitchBlack
            ) {
                CustomizationScreen(
                    onBack = { finish() },
                    settingsManager = settingsManager,
                    useCustomColors = useCustomColors,
                    customColorPalette = customColorPalette,
                    useAmoledPitchBlack = useAmoledPitchBlack,
                    isHapticVibrationEnabled = isHapticVibrationEnabled,
                    isSongInfoEnabled = isSongInfoEnabled,
                    isCinematicEnabled = isCinematicEnabled,
                    onCustomColorsChanged = {
                        useCustomColors = it
                        settingsManager.useCustomColors = it
                    },
                    onPaletteChanged = {
                        customColorPalette = it
                        settingsManager.customColorPalette = it
                        if (it == ThemeColorState.PALETTE_COVER) {
                            // Apply immediately for the song that is playing right now.
                            lifecycleScope.launch {
                                ThemeColorState.coverSeed = CoverColorExtractor.extract(
                                    applicationContext,
                                    PlaybackManager.getInstance(applicationContext).currentSong
                                )
                            }
                        }
                    },
                    onAmoledChanged = {
                        useAmoledPitchBlack = it
                        settingsManager.useAmoledPitchBlack = it
                    },
                    onHapticChanged = {
                        isHapticVibrationEnabled = it
                        settingsManager.isHapticVibrationEnabled = it
                    },
                    onSongInfoChanged = {
                        isSongInfoEnabled = it
                        settingsManager.isSongInfoEnabled = it
                    },
                    onCinematicChanged = {
                        isCinematicEnabled = it
                        settingsManager.isCinematicPlayerEnabled = it
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomizationScreen(
    onBack: () -> Unit,
    settingsManager: SettingsManager,
    useCustomColors: Boolean,
    customColorPalette: Int,
    useAmoledPitchBlack: Boolean,
    isHapticVibrationEnabled: Boolean,
    isSongInfoEnabled: Boolean,
    isCinematicEnabled: Boolean,
    onCustomColorsChanged: (Boolean) -> Unit,
    onPaletteChanged: (Int) -> Unit,
    onAmoledChanged: (Boolean) -> Unit,
    onHapticChanged: (Boolean) -> Unit,
    onSongInfoChanged: (Boolean) -> Unit,
    onCinematicChanged: (Boolean) -> Unit
) {
    var showCustomTitleDialog by remember { mutableStateOf(false) }
    var customTitle by remember { mutableStateOf(settingsManager.customTitle) }
    var showBitrateSheet by remember { mutableStateOf(false) }
    var isSectionCustomizationEnabled by remember { mutableStateOf(settingsManager.isSectionCustomizationEnabled) }
    var hiddenSectionTabs by remember { mutableStateOf(settingsManager.hiddenSectionTabs) }
    var isCrossfadeCustomDuration by remember { mutableStateOf(settingsManager.isCrossfadeCustomDuration) }
    var crossfadeDurationSeconds by remember { mutableStateOf(settingsManager.crossfadeDurationSeconds) }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    if (showCustomTitleDialog) {
        var tempTitle by remember { mutableStateOf(customTitle) }
        AlertDialog(
            onDismissRequest = { showCustomTitleDialog = false },
            title = { Text(stringResource(R.string.custom_title)) },
            text = {
                OutlinedTextField(
                    value = tempTitle,
                    onValueChange = { tempTitle = it },
                    label = { Text(stringResource(R.string.edit_title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        IconButton(onClick = { tempTitle = "" }) {
                            Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.restore_default_title))
                        }
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    customTitle = tempTitle
                    settingsManager.customTitle = tempTitle
                    showCustomTitleDialog = false
                }) {
                    Text(stringResource(R.string.ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomTitleDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
            shape = RoundedCornerShape(28.dp)
        )
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        stringResource(R.string.customization),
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
            SettingsSection(title = stringResource(R.string.general)) {
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.custom_title),
                    supportingText = if (customTitle.isEmpty()) "Wardio" else customTitle,
                    icon = Icons.Default.Edit,
                    position = SectionPosition.FIRST,
                    onClick = { showCustomTitleDialog = true }
                )

                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.section_customization),
                    supportingText = stringResource(R.string.section_customization_desc),
                    icon = Icons.Default.ViewAgenda,
                    position = SectionPosition.MIDDLE,
                    trailingContent = {
                        BouncySwitch(
                            checked = isSectionCustomizationEnabled,
                            onCheckedChange = { enabled ->
                                isSectionCustomizationEnabled = enabled
                                settingsManager.isSectionCustomizationEnabled = enabled
                                if (!enabled) {
                                    hiddenSectionTabs = emptySet()
                                    settingsManager.hiddenSectionTabs = emptySet()
                                }
                            },
                            thumbContent = {
                                Icon(
                                    imageVector = if (isSectionCustomizationEnabled) Icons.Default.Check else Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    }
                )

                if (isSectionCustomizationEnabled) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 1.dp),
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        tonalElevation = 1.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            val sectionItems = listOf(
                                "ALL" to Icons.Default.LibraryMusic,
                                "FAVORITES" to Icons.Default.Favorite,
                                "PLAYLISTS" to Icons.AutoMirrored.Filled.QueueMusic,
                                "ALBUMS" to Icons.Default.Album,
                                "ARTISTS" to Icons.Default.Person,
                                "GENRES" to Icons.Default.Category,
                                "FOLDERS" to Icons.Default.Folder
                            )

                            sectionItems.forEach { (key, icon) ->
                                val isActive = key !in hiddenSectionTabs
                                Surface(
                                    onClick = {
                                        val newHidden = hiddenSectionTabs.toMutableSet()
                                        if (isActive) newHidden.add(key) else newHidden.remove(key)
                                        hiddenSectionTabs = newHidden
                                        settingsManager.hiddenSectionTabs = newHidden
                                    },
                                    shape = CircleShape,
                                    color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            icon,
                                            contentDescription = null,
                                            tint = if (isActive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.use_custom_colors),
                    supportingText = stringResource(R.string.use_custom_colors_desc),
                    icon = Icons.Default.Palette,
                    position = SectionPosition.MIDDLE,
                    trailingContent = {
                        BouncySwitch(
                            checked = useCustomColors,
                            onCheckedChange = onCustomColorsChanged,
                            thumbContent = {
                                Icon(
                                    imageVector = if (useCustomColors) Icons.Default.Check else Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    }
                )

                if (useCustomColors) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 1.dp),
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        tonalElevation = 1.dp
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = stringResource(R.string.color_palette),
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(12.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                val palettes = listOf(
                                    0 to Color(0xFF6650a4),
                                    1 to Color(0xFFB04B38),
                                    2 to Color(0xFF386B52),
                                    3 to Color(0xFF2E6580),
                                    4 to Color(0xFF6E568F),
                                    5 to Color(0xFF7F5700)
                                )
                                palettes.forEach { (index, color) ->
                                    val isSelected = customColorPalette == index
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .clickable { onPaletteChanged(index) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = color,
                                            modifier = Modifier.fillMaxSize(),
                                            border = if (isSelected) androidx.compose.foundation.BorderStroke(
                                                3.dp,
                                                MaterialTheme.colorScheme.onSurface
                                            ) else null
                                        ) {
                                            if (isSelected) {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier.fillMaxSize()
                                                ) {
                                                    Icon(
                                                        Icons.Default.Brush,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            var showManualPicker by remember { mutableStateOf(false) }
                            SpecialPaletteOption(
                                icon = Icons.Default.Album,
                                title = stringResource(R.string.palette_from_cover),
                                subtitle = stringResource(R.string.palette_from_cover_desc),
                                selected = customColorPalette == ThemeColorState.PALETTE_COVER,
                                swatch = null,
                                onClick = { onPaletteChanged(ThemeColorState.PALETTE_COVER) }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            SpecialPaletteOption(
                                icon = Icons.Default.Colorize,
                                title = stringResource(R.string.palette_manual),
                                subtitle = stringResource(R.string.palette_manual_desc),
                                selected = customColorPalette == ThemeColorState.PALETTE_MANUAL,
                                swatch = Color(ThemeColorState.manualColor),
                                onClick = {
                                    onPaletteChanged(ThemeColorState.PALETTE_MANUAL)
                                    showManualPicker = true
                                }
                            )
                            if (showManualPicker) {
                                ManualColorPickerDialog(
                                    initial = ThemeColorState.manualColor,
                                    onDismiss = { showManualPicker = false },
                                    onConfirm = { argb ->
                                        ThemeColorState.manualColor = argb
                                        settingsManager.manualColorArgb = argb
                                        onPaletteChanged(ThemeColorState.PALETTE_MANUAL)
                                        showManualPicker = false
                                    }
                                )
                            }
                        }
                    }
                }

                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.amoled_pitch_black),
                    supportingText = stringResource(R.string.amoled_pitch_black_desc),
                    icon = Icons.Default.PhoneAndroid,
                    position = SectionPosition.MIDDLE,
                    trailingContent = {
                        BouncySwitch(
                            checked = useAmoledPitchBlack,
                            onCheckedChange = onAmoledChanged,
                            thumbContent = {
                                Icon(
                                    imageVector = if (useAmoledPitchBlack) Icons.Default.Check else Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    }
                )

                var isCoverAppBackgroundEnabled by remember { mutableStateOf(settingsManager.isCoverAppBackgroundEnabled) }
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.cover_as_app_background),
                    supportingText = stringResource(R.string.cover_as_app_background_desc),
                    icon = Icons.Default.Wallpaper,
                    position = SectionPosition.MIDDLE,
                    trailingContent = {
                        BouncySwitch(
                            checked = isCoverAppBackgroundEnabled,
                            onCheckedChange = { enabled ->
                                isCoverAppBackgroundEnabled = enabled
                                settingsManager.isCoverAppBackgroundEnabled = enabled
                            },
                            thumbContent = {
                                Icon(
                                    imageVector = if (isCoverAppBackgroundEnabled) Icons.Default.Check else Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    }
                )

                AnimatedVisibility(
                    visible = isCoverAppBackgroundEnabled,
                    enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
                    exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut()
                ) {
                    // The two sliders are grouped cards in the same style as the settings around them
                    // (same shape/colour as SettingsPreferenceItem), not bare controls on the page background.
                    Column(modifier = Modifier.fillMaxWidth()) {
                        var blurLevel by remember { mutableFloatStateOf(settingsManager.coverAppBackgroundBlur.toFloat()) }
                        var dimLevel by remember { mutableFloatStateOf(settingsManager.coverAppBackgroundDim.toFloat()) }

                        CoverBackgroundSliderCard(
                            title = stringResource(R.string.cover_app_background_blur),
                            value = blurLevel,
                            valueRange = 0f..100f,
                            steps = 19,
                            onValueChange = {
                                blurLevel = it
                                settingsManager.coverAppBackgroundBlur = it.toInt()
                            }
                        )
                        CoverBackgroundSliderCard(
                            title = stringResource(R.string.cover_app_background_dim),
                            value = dimLevel,
                            valueRange = 10f..95f,
                            steps = 16,
                            onValueChange = {
                                dimLevel = it
                                settingsManager.coverAppBackgroundDim = it.toInt()
                            }
                        )
                    }
                }

                var showHeroSection by remember { mutableStateOf(settingsManager.showHeroSection) }
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.show_hero_section),
                    supportingText = stringResource(R.string.show_hero_section_desc),
                    icon = Icons.Default.WbSunny,
                    position = SectionPosition.LAST,
                    trailingContent = {
                        BouncySwitch(
                            checked = showHeroSection,
                            onCheckedChange = { enabled ->
                                showHeroSection = enabled
                                settingsManager.showHeroSection = enabled
                            },
                            thumbContent = {
                                Icon(
                                    imageVector = if (showHeroSection) Icons.Default.Check else Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            val context = LocalContext.current
            SettingsSection(title = stringResource(R.string.media_player)) {
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.haptic_vibration),
                    supportingText = stringResource(R.string.haptic_vibration_desc),
                    icon = androidx.compose.material.icons.Icons.Default.PhoneAndroid,
                    position = SectionPosition.FIRST,
                    trailingContent = {
                        BouncySwitch(
                            checked = isHapticVibrationEnabled,
                            onCheckedChange = onHapticChanged,
                            thumbContent = {
                                Icon(
                                    imageVector = if (isHapticVibrationEnabled) Icons.Default.Check else Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    }
                )

                // Song Info: tap to open bitrate location dialog
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 1.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { showBitrateSheet = true },
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    tonalElevation = 1.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.song_info),
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Text(
                                stringResource(R.string.song_info_desc),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.cinematic_player),
                    supportingText = stringResource(R.string.cinematic_player_desc),
                    icon = androidx.compose.material.icons.Icons.Default.AutoAwesome,
                    position = SectionPosition.MIDDLE,
                    trailingContent = {
                        BouncySwitch(
                            checked = isCinematicEnabled,
                            onCheckedChange = onCinematicChanged,
                            thumbContent = {
                                Icon(
                                    imageVector = if (isCinematicEnabled) Icons.Default.Check else Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    }
                )

                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.cover_player),
                    supportingText = stringResource(R.string.cover_player_desc),
                    icon = Icons.Default.Album,
                    position = SectionPosition.MIDDLE,
                    onClick = {
                        context.startActivity(Intent(context, CoverCustomizationActivity::class.java))
                    }
                )
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.controls_player),
                    supportingText = stringResource(R.string.controls_player_desc),
                    icon = Icons.Default.PlayArrow,
                    position = SectionPosition.MIDDLE,
                    onClick = {
                        context.startActivity(Intent(context, ControlsCustomizationActivity::class.java))
                    }
                )
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.widget_customization),
                    supportingText = stringResource(R.string.widget_customization_desc),
                    icon = Icons.Default.Widgets,
                    position = SectionPosition.LAST,
                    onClick = {
                        context.startActivity(Intent(context, WidgetCustomizationActivity::class.java))
                    }
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            SettingsSection(title = stringResource(R.string.other)) {
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.gesture),
                    supportingText = stringResource(R.string.gesture_desc),
                    icon = Icons.Default.Gesture,
                    position = SectionPosition.FIRST,
                    onClick = {
                        context.startActivity(Intent(context, GestureCustomizationActivity::class.java))
                    }
                )
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.blur),
                    supportingText = stringResource(R.string.blur_desc),
                    icon = Icons.Default.BlurOn,
                    position = SectionPosition.MIDDLE,
                    onClick = {
                        context.startActivity(Intent(context, BlurCustomizationActivity::class.java))
                    }
                )
                val crossfadeSwitchPosition = if (isCrossfadeCustomDuration) SectionPosition.MIDDLE else SectionPosition.LAST
                SettingsPreferenceItem(
                    headlineText = stringResource(R.string.crossfade_time),
                    supportingText = stringResource(R.string.crossfade_time_desc),
                    icon = Icons.Default.Tune,
                    position = crossfadeSwitchPosition,
                    trailingContent = {
                        BouncySwitch(
                            checked = isCrossfadeCustomDuration,
                            onCheckedChange = {
                                isCrossfadeCustomDuration = it
                                settingsManager.isCrossfadeCustomDuration = it
                            },
                            thumbContent = {
                                Icon(
                                    imageVector = if (isCrossfadeCustomDuration) Icons.Default.Check else Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    }
                )
                AnimatedVisibility(
                    visible = isCrossfadeCustomDuration,
                    enter = expandVertically(),
                    exit = shrinkVertically()
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 1.dp),
                        shape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 28.dp, bottomEnd = 28.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        tonalElevation = 1.dp
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = "${crossfadeDurationSeconds}s",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Slider(
                                value = crossfadeDurationSeconds.toFloat(),
                                onValueChange = {
                                    crossfadeDurationSeconds = it.toInt()
                                    settingsManager.crossfadeDurationSeconds = it.toInt()
                                },
                                valueRange = 1f..12f,
                                steps = 10,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(stringResource(R.string.stats_seconds_unit, 1), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(stringResource(R.string.stats_seconds_unit, 12), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBitrateSheet) {
        var tempOnList by remember { mutableStateOf(settingsManager.isBitrateOnList) }
        var tempOnPlayer by remember { mutableStateOf(settingsManager.isBitrateOnPlayer) }
        AlertDialog(
            onDismissRequest = { showBitrateSheet = false },
            title = { Text(stringResource(R.string.song_info), fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { tempOnList = !tempOnList }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = tempOnList, onCheckedChange = { tempOnList = it })
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(stringResource(R.string.show_in_song_list))
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { tempOnPlayer = !tempOnPlayer }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = tempOnPlayer, onCheckedChange = { tempOnPlayer = it })
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(stringResource(R.string.show_in_full_player))
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        settingsManager.isBitrateOnList = tempOnList
                        settingsManager.isBitrateOnPlayer = tempOnPlayer
                        showBitrateSheet = false
                    },
                    shape = RoundedCornerShape(percent = 50)
                ) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                Button(
                    onClick = { showBitrateSheet = false },
                    shape = RoundedCornerShape(percent = 50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Text(stringResource(R.string.cancel))
                }
            },
            shape = RoundedCornerShape(28.dp)
        )
    }
}

@Composable
internal fun SpecialPaletteOption(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    selected: Boolean,
    swatch: Color?,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
        border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(swatch ?: MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = when {
                        swatch == null -> MaterialTheme.colorScheme.onSecondaryContainer
                        swatch.luminance() > 0.6f -> Color.Black
                        else -> Color.White
                    },
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
internal fun ManualColorPickerDialog(
    initial: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val initialHsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) } }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var sat by remember { mutableFloatStateOf(initialHsv[1]) }
    var bright by remember { mutableFloatStateOf(initialHsv[2]) }
    val argb = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, bright))
    var hexText by remember { mutableStateOf(String.format("%06X", argb and 0xFFFFFF)) }

    fun refreshHex() {
        val c = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, bright))
        hexText = String.format("%06X", c and 0xFFFFFF)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manual_color_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(argb))
                )
                val hueBrush = Brush.horizontalGradient(
                    (0..6).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f))) }
                )
                GradientSlider(
                    label = stringResource(R.string.color_hue),
                    value = hue,
                    valueRange = 0f..360f,
                    brush = hueBrush,
                    onValueChange = { hue = it; refreshHex() }
                )
                GradientSlider(
                    label = stringResource(R.string.color_saturation),
                    value = sat,
                    valueRange = 0f..1f,
                    brush = Brush.horizontalGradient(
                        listOf(
                            Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0f, bright))),
                            Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, bright)))
                        )
                    ),
                    onValueChange = { sat = it; refreshHex() }
                )
                GradientSlider(
                    label = stringResource(R.string.color_brightness),
                    value = bright,
                    valueRange = 0f..1f,
                    brush = Brush.horizontalGradient(
                        listOf(
                            Color.Black,
                            Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, 1f)))
                        )
                    ),
                    onValueChange = { bright = it; refreshHex() }
                )
                OutlinedTextField(
                    value = hexText,
                    onValueChange = { input ->
                        val clean = input.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                        hexText = clean
                        if (clean.length == 6) {
                            val parsed = clean.toInt(16) or (0xFF shl 24)
                            val hsv = FloatArray(3)
                            android.graphics.Color.colorToHSV(parsed, hsv)
                            hue = hsv[0]; sat = hsv[1]; bright = hsv[2]
                        }
                    },
                    label = { Text(stringResource(R.string.color_hex)) },
                    prefix = { Text("#") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(argb) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}

/**
 * One slider of the "song cover as app background" group: a settings-style card (title and value on one line,
 * the slider underneath), the same look as the crossfade slider card and the widget slider cards.
 */
@Composable
private fun CoverBackgroundSliderCard(
    title: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        tonalElevation = 1.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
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
                    text = "${value.toInt()}%",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = value,
                onValueChange = onValueChange,
                valueRange = valueRange,
                steps = steps,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun GradientSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    brush: Brush,
    onValueChange: (Float) -> Unit
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // Sliders + gradient tracks are forced LTR so the gradient always matches the thumb
        // position, even in Arabic/RTL layouts.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                        .clip(CircleShape)
                        .background(brush)
                )
                Slider(
                    value = value,
                    onValueChange = onValueChange,
                    valueRange = valueRange,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.Transparent,
                        inactiveTrackColor = Color.Transparent,
                        activeTickColor = Color.Transparent,
                        inactiveTickColor = Color.Transparent
                    )
                )
            }
        }
    }
}
