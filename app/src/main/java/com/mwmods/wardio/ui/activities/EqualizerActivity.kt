package com.mwmods.wardio.ui.activities

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.SpatialAudio
import androidx.compose.material.icons.filled.SurroundSound
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mwmods.wardio.R
import com.mwmods.wardio.audio.ReverbAudioProcessor
import com.mwmods.wardio.tools.BuiltInEqPresets
import com.mwmods.wardio.tools.PlaybackManager
import com.mwmods.wardio.tools.SettingsManager
import com.mwmods.wardio.ui.components.BouncySwitch
import com.mwmods.wardio.ui.theme.WardioTheme
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

class EqualizerActivity : AppCompatActivity() {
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

            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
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
                EqualizerScreen(onBack = { finish() })
            }
        }
    }
}

@Composable
private fun EqSectionCard(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    badgeText: String? = null,
    isActive: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = 1.dp,
            color = if (isActive) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            }
        ),
        tonalElevation = if (isActive) 2.dp else 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (isActive) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!badgeText.isNullOrBlank()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
private fun EqValuePill(
    text: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
        modifier = modifier
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .widthIn(min = 48.dp)
                .padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun EqSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            EqValuePill(text = valueText)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange
        )
    }
}

@Composable
private fun EqToggleControlRow(
    icon: ImageVector,
    label: String,
    valueText: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    sliderContent: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                EqValuePill(text = valueText)
                Spacer(modifier = Modifier.width(10.dp))
                BouncySwitch(
                    checked = checked,
                    onCheckedChange = onCheckedChange,
                    thumbContent = {
                        Icon(
                            imageVector = if (checked) Icons.Default.Check else Icons.Default.Close,
                            contentDescription = null,
                            modifier = Modifier.size(SwitchDefaults.IconSize)
                        )
                    }
                )
            }
        }
        AnimatedVisibility(
            visible = checked,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(modifier = Modifier.padding(top = 4.dp)) {
                sliderContent()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqualizerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val playbackManager = remember { PlaybackManager.getInstance(context) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var showSaveDialog by remember { mutableStateOf(false) }
    var saveDialogName by remember { mutableStateOf("") }
    val isEnabled = playbackManager.isEqEnabled
    val activePreset = playbackManager.activeEqPresetName
    val isCustom = playbackManager.isCustomPreset(activePreset)

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text(stringResource(R.string.eq_save_preset_title)) },
            text = {
                OutlinedTextField(
                    value = saveDialogName,
                    onValueChange = { saveDialogName = it },
                    label = { Text(stringResource(R.string.preset_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = saveDialogName.isNotBlank(),
                    onClick = {
                        playbackManager.saveCustomEqPreset(saveDialogName.trim())
                        showSaveDialog = false
                    }
                ) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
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
                        stringResource(R.string.eq_title),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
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
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (isCustom) {
                        IconButton(
                            onClick = { playbackManager.deleteCustomEqPreset(activePreset) },
                            enabled = isEnabled
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.1f),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = stringResource(R.string.cd_delete_preset),
                                        tint = if (isEnabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                            }
                        }
                    }
                    IconButton(
                        onClick = {
                            val saved = playbackManager.getSavedCustomPresets()
                            var counter = 1
                            val existingNames = saved.map { it.first }.toSet()
                            while (existingNames.contains("Custom $counter")) {
                                counter++
                            }
                            saveDialogName = "Custom $counter"
                            showSaveDialog = true
                        },
                        enabled = isEnabled
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Add,
                                    contentDescription = stringResource(R.string.cd_save_preset),
                                    tint = if (isEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = { playbackManager.resetEq() },
                        enabled = isEnabled
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = stringResource(R.string.restore_defaults),
                                    tint = if (isEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                    }
                    IconButton(onClick = { playbackManager.toggleEq() }) {
                        Surface(
                            shape = CircleShape,
                            color = if (isEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.PowerSettingsNew,
                                    contentDescription = stringResource(R.string.cd_activate_eq),
                                    tint = if (isEnabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(21.dp)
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
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            val numBands = playbackManager.eqBandsCount
            val bandRange = playbackManager.eqBandsRange
            val friendlyNames = listOf(
                stringResource(R.string.band_sub_bass),
                stringResource(R.string.band_bass),
                stringResource(R.string.band_mid),
                stringResource(R.string.band_presence),
                stringResource(R.string.band_brilliance)
            )

            LaunchedEffect(playbackManager.currentSong, playbackManager.isPlaying) {
                playbackManager.refreshEqState()
                if (playbackManager.isPlaying) {
                    while (playbackManager.eqBandsCount <= 0 || playbackManager.eqBandsRange == null) {
                        delay(200)
                        playbackManager.refreshEqState()
                        if (playbackManager.eqBandsCount > 0 && playbackManager.eqBandsRange != null) break
                    }
                }
            }

            // 1. Graphic Equalizer Card
            EqSectionCard(
                title = stringResource(R.string.eq_section_graphic),
                icon = Icons.Default.Equalizer,
                badgeText = if (isEnabled) stringResource(R.string.reverb_active_badge) else stringResource(R.string.disabled),
                isActive = isEnabled
            ) {
                if (numBands > 0 && bandRange != null) {
                    val minLevel = bandRange[0]
                    val maxLevel = bandRange[1]

                    // Force LTR for the band row and each vertical fader: this is a
                    // frequency-ordered (low -> high) control, not text, so band order
                    // (sub-bass -> brilliance, left to right) and each slider's up/down
                    // drag direction must stay fixed regardless of app language.
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            // Subtle 0 dB center guide line behind the faders
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp)
                                    .align(Alignment.Center)
                                    .offset(y = (-2).dp)
                                    .height(1.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                for (i in 0 until numBands) {
                                    val freq = playbackManager.eqCenterFreqs.getOrElse(i) { 0 }
                                    val freqLabel = if (freq >= 1000000) "${freq / 1000000}k" else "${freq / 1000}"
                                    val displayLabel = friendlyNames.getOrElse(i) { freqLabel }
                                    val level = playbackManager.eqBandLevels.getOrElse(i) { 0.toShort() }
                                    val value = ((level - minLevel).toFloat() / (maxLevel - minLevel).toFloat()).coerceIn(0f, 1f)

                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            displayLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = if (isEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Box(
                                            modifier = Modifier
                                                .height(166.dp)
                                                .width(56.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Slider(
                                                value = value,
                                                onValueChange = { newVal ->
                                                    val newLevel = (minLevel + newVal * (maxLevel - minLevel)).toInt().toShort()
                                                    playbackManager.setEqBandLevel(i.toShort(), newLevel)
                                                },
                                                enabled = isEnabled,
                                                modifier = Modifier
                                                    .requiredWidth(166.dp)
                                                    .rotate(-90f)
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(10.dp))
                                        val dbLabel = if (level > 0) "+${level / 100}" else "${level / 100}"
                                        Text(
                                            dbLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    val systemPresets = playbackManager.getEqPresets()
                    val curatedPresets = playbackManager.getBuiltInPresetNames()
                    val savedPresets = playbackManager.getSavedCustomPresets()
                    val presetRowState = rememberLazyListState()

                    // Scroll back to the start whenever the "Custom" chip appears after manual edits.
                    LaunchedEffect(activePreset.isEmpty()) {
                        if (activePreset.isEmpty()) {
                            presetRowState.animateScrollToItem(0)
                        }
                    }

                    if (systemPresets.isNotEmpty() || curatedPresets.isNotEmpty() || savedPresets.isNotEmpty()) {
                        LazyRow(
                            state = presetRowState,
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (activePreset.isEmpty()) {
                                item {
                                    FilterChip(
                                        selected = true,
                                        onClick = { /* reflects current manual state */ },
                                        label = {
                                            Text(
                                                stringResource(R.string.eq_custom_state),
                                                fontWeight = FontWeight.Bold
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        enabled = isEnabled,
                                        border = null
                                    )
                                }
                            }
                            items(systemPresets.size) { index ->
                                val name = systemPresets[index]
                                FilterChip(
                                    selected = name == activePreset,
                                    onClick = { playbackManager.applyEqPreset(index.toShort()) },
                                    label = { Text(name) },
                                    enabled = isEnabled,
                                    border = null
                                )
                            }
                            items(curatedPresets.size) { index ->
                                val name = curatedPresets[index]
                                FilterChip(
                                    selected = name == activePreset,
                                    onClick = { playbackManager.applyBuiltInPreset(name) },
                                    label = {
                                        val labelRes = BuiltInEqPresets.displayNameRes(name)
                                        Text(if (labelRes != null) stringResource(labelRes) else name)
                                    },
                                    enabled = isEnabled,
                                    border = null
                                )
                            }
                            items(savedPresets.size) { index ->
                                val (name, levels) = savedPresets[index]
                                FilterChip(
                                    selected = name == activePreset,
                                    onClick = { playbackManager.applyCustomPreset(name, levels) },
                                    label = { Text(name) },
                                    enabled = isEnabled,
                                    border = null
                                )
                            }
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .height(140.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(30.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                stringResource(R.string.eq_empty_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 24.dp)
                            )
                        }
                    }
                }
            }

            // 2. Sound Enhancement Card (Bass, Spatial Audio, Loudness)
            val enhanceActive = playbackManager.isBassBoostEnabled ||
                playbackManager.isSpatialAudioEnabled ||
                playbackManager.isLoudnessEnabled
            EqSectionCard(
                title = stringResource(R.string.eq_section_enhance),
                icon = Icons.Rounded.AutoAwesome,
                isActive = enhanceActive
            ) {
                EqToggleControlRow(
                    icon = Icons.Default.Speaker,
                    label = stringResource(R.string.bass_label),
                    valueText = "${playbackManager.bassBoostStrength}%",
                    checked = playbackManager.isBassBoostEnabled,
                    onCheckedChange = { playbackManager.toggleBassBoost() }
                ) {
                    Slider(
                        value = playbackManager.bassBoostStrength.toFloat(),
                        onValueChange = { playbackManager.updateBassBoostStrength(it.roundToInt()) },
                        valueRange = 0f..100f
                    )
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                )

                EqToggleControlRow(
                    icon = Icons.Default.SpatialAudio,
                    label = stringResource(R.string.spatial_audio_label),
                    valueText = "${playbackManager.spatialAudioStrength}%",
                    checked = playbackManager.isSpatialAudioEnabled,
                    onCheckedChange = { playbackManager.toggleSpatialAudio() }
                ) {
                    Slider(
                        value = playbackManager.spatialAudioStrength.toFloat(),
                        onValueChange = { playbackManager.updateSpatialAudioStrength(it.roundToInt()) },
                        valueRange = 0f..100f
                    )
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                )

                val loudnessGainValue = playbackManager.loudnessGain
                EqToggleControlRow(
                    icon = Icons.Default.VolumeUp,
                    label = stringResource(R.string.loudness_label),
                    valueText = "${loudnessGainValue / 100}dB",
                    checked = playbackManager.isLoudnessEnabled,
                    onCheckedChange = { playbackManager.toggleLoudness() }
                ) {
                    Slider(
                        value = loudnessGainValue.toFloat().coerceIn(0f, 3000f),
                        onValueChange = { playbackManager.updateLoudnessGain(it.toInt()) },
                        valueRange = 0f..3000f,
                        steps = 29
                    )
                }
            }

            // 3. Electronic Reverb & Echo Card
            val reverbPresets = listOf(
                0 to stringResource(R.string.reverb_preset_none),
                1 to stringResource(R.string.reverb_preset_small_room),
                2 to stringResource(R.string.reverb_preset_medium_room),
                3 to stringResource(R.string.reverb_preset_large_room),
                4 to stringResource(R.string.reverb_preset_medium_hall),
                5 to stringResource(R.string.reverb_preset_large_hall),
                6 to stringResource(R.string.reverb_preset_plate),
                7 to stringResource(R.string.reverb_preset_cathedral),
                ReverbAudioProcessor.ELECTRONIC_ECHO_PRESET to stringResource(R.string.reverb_preset_electronic_echo)
            )
            var currentReverb by remember { mutableStateOf(playbackManager.reverbPreset) }
            LaunchedEffect(playbackManager.reverbPreset) {
                currentReverb = playbackManager.reverbPreset
            }
            val isEchoSelected = currentReverb == ReverbAudioProcessor.ELECTRONIC_ECHO_PRESET

            EqSectionCard(
                title = stringResource(R.string.reverb_label),
                subtitle = if (isEchoSelected) {
                    stringResource(R.string.reverb_echo_hint)
                } else {
                    stringResource(R.string.reverb_description)
                },
                icon = Icons.Rounded.Waves,
                badgeText = if (currentReverb != 0) stringResource(R.string.reverb_active_badge) else null,
                isActive = currentReverb != 0
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(reverbPresets.size) { index ->
                        val (presetId, presetLabel) = reverbPresets[index]
                        FilterChip(
                            selected = currentReverb == presetId,
                            onClick = {
                                currentReverb = presetId
                                playbackManager.updateReverbPreset(presetId)
                            },
                            label = { Text(presetLabel) },
                            border = null
                        )
                    }
                }

                AnimatedVisibility(
                    visible = currentReverb != 0,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    val presetDefaults = ReverbAudioProcessor.getDefaultParams(currentReverb)
                    val wetValue = if (playbackManager.reverbWetLevelOverride >= 0f)
                        playbackManager.reverbWetLevelOverride else (presetDefaults?.wetLevel ?: 0f)
                    val decayValue = if (playbackManager.reverbDecayMsOverride > 0)
                        playbackManager.reverbDecayMsOverride else (presetDefaults?.decayMs ?: 1500)
                    val preDelayValue = if (playbackManager.reverbPreDelayOverride >= 0f)
                        playbackManager.reverbPreDelayOverride else (presetDefaults?.preDelayMs ?: 0f)
                    val widthValue = if (playbackManager.reverbStereoWidthOverride >= 0f)
                        playbackManager.reverbStereoWidthOverride else (presetDefaults?.stereoWidth ?: 1.0f)
                    val highDampingValue = if (playbackManager.reverbHighDampingOverride >= 0f)
                        playbackManager.reverbHighDampingOverride else (presetDefaults?.highDamping ?: 0f)
                    val lowDampingValue = if (playbackManager.reverbLowDampingOverride >= 0f)
                        playbackManager.reverbLowDampingOverride else (presetDefaults?.lowDamping ?: 0f)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        EqSliderRow(
                            label = stringResource(R.string.reverb_wet_label),
                            valueText = "${(wetValue * 100).roundToInt()}%",
                            value = wetValue,
                            valueRange = 0f..1f,
                            onValueChange = { playbackManager.updateReverbWetLevel(it) }
                        )
                        EqSliderRow(
                            label = stringResource(
                                if (isEchoSelected) R.string.reverb_echo_repeats_label else R.string.reverb_decay_label
                            ),
                            valueText = "${decayValue}ms",
                            value = decayValue.toFloat(),
                            valueRange = 200f..6000f,
                            onValueChange = { playbackManager.updateReverbDecayMs(it.roundToInt()) }
                        )
                        EqSliderRow(
                            label = stringResource(
                                if (isEchoSelected) R.string.reverb_echo_delay_label else R.string.reverb_predelay_label
                            ),
                            valueText = if (isEchoSelected) {
                                "${ReverbAudioProcessor.echoDelayMsForPreDelay(preDelayValue).roundToInt()}ms"
                            } else {
                                "${preDelayValue.roundToInt()}ms"
                            },
                            value = preDelayValue,
                            valueRange = 0f..ReverbAudioProcessor.MAX_PRE_DELAY_MS,
                            onValueChange = { playbackManager.updateReverbPreDelay(it) }
                        )
                        EqSliderRow(
                            label = stringResource(R.string.reverb_width_label),
                            valueText = "${(widthValue * 100).roundToInt()}%",
                            value = widthValue,
                            valueRange = 0f..2.0f,
                            onValueChange = { playbackManager.updateReverbStereoWidth(it) }
                        )
                        EqSliderRow(
                            label = stringResource(R.string.reverb_high_damping_label),
                            valueText = "${(highDampingValue * 100).roundToInt()}%",
                            value = highDampingValue,
                            valueRange = 0f..1f,
                            onValueChange = { playbackManager.updateReverbHighDamping(it) }
                        )
                        EqSliderRow(
                            label = stringResource(R.string.reverb_low_damping_label),
                            valueText = "${(lowDampingValue * 100).roundToInt()}%",
                            value = lowDampingValue,
                            valueRange = 0f..1f,
                            onValueChange = { playbackManager.updateReverbLowDamping(it) }
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        OutlinedButton(
                            onClick = { playbackManager.updateReverbPreset(currentReverb) },
                            modifier = Modifier.align(Alignment.End),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.reverb_reset_defaults))
                        }
                    }
                }
            }

            // 4. Real-IR Convolution Reverb Card
            val convolutionSpaceNames = listOf(
                stringResource(R.string.convolution_space_off),
                stringResource(R.string.convolution_space_drum_room),
                stringResource(R.string.convolution_space_five_columns),
                stringResource(R.string.convolution_space_musikvereinsaal),
                stringResource(R.string.convolution_space_going_home),
                stringResource(R.string.convolution_space_derlon_sanctuary),
                stringResource(R.string.convolution_space_large_echo_hall),
            )
            var currentConvolutionSpace by remember { mutableStateOf(playbackManager.convolutionSpace) }
            LaunchedEffect(playbackManager.convolutionSpace) {
                currentConvolutionSpace = playbackManager.convolutionSpace
            }

            EqSectionCard(
                title = stringResource(R.string.convolution_reverb_label),
                subtitle = stringResource(R.string.convolution_reverb_description),
                icon = Icons.Default.SurroundSound,
                badgeText = if (currentConvolutionSpace >= 0) stringResource(R.string.reverb_active_badge) else null,
                isActive = currentConvolutionSpace >= 0
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(convolutionSpaceNames.size) { uiIndex ->
                        val engineIndex = uiIndex - 1 // -1 = off, 0..5 = AVAILABLE_IR_SPACES
                        FilterChip(
                            selected = currentConvolutionSpace == engineIndex,
                            onClick = {
                                currentConvolutionSpace = engineIndex
                                playbackManager.updateIrSpace(engineIndex)
                            },
                            label = { Text(convolutionSpaceNames[uiIndex]) },
                            border = null
                        )
                    }
                }

                AnimatedVisibility(
                    visible = currentConvolutionSpace >= 0,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    val wetValue = playbackManager.convolutionWetLevel
                    var highQuality by remember { mutableStateOf(playbackManager.convolutionHighQuality) }
                    LaunchedEffect(playbackManager.convolutionHighQuality) {
                        highQuality = playbackManager.convolutionHighQuality
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp)
                    ) {
                        EqSliderRow(
                            label = stringResource(R.string.convolution_wet_label),
                            valueText = "${(wetValue * 100).roundToInt()}%",
                            value = wetValue,
                            valueRange = 0f..1f,
                            onValueChange = { playbackManager.updateIrWetLevel(it) }
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.convolution_quality_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = highQuality,
                                onClick = {
                                    highQuality = true
                                    playbackManager.updateIrHighQuality(true)
                                },
                                label = { Text(stringResource(R.string.convolution_quality_high)) },
                                border = null
                            )
                            FilterChip(
                                selected = !highQuality,
                                onClick = {
                                    highQuality = false
                                    playbackManager.updateIrHighQuality(false)
                                },
                                label = { Text(stringResource(R.string.convolution_quality_low)) },
                                border = null
                            )
                        }
                    }
                }
            }

            // 5. Output & Tuning Card (Balance, Dynamics, Pitch)
            EqSectionCard(
                title = stringResource(R.string.eq_section_output),
                icon = Icons.Default.Tune
            ) {
                // Stereo Balance
                val balanceValue = playbackManager.balance
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.balance_label),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (abs(balanceValue - 0.5f) > 0.01f) {
                            IconButton(
                                onClick = { playbackManager.updateBalance(0.5f) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = stringResource(R.string.balance_reset),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        EqValuePill(
                            text = when {
                                balanceValue < 0.45f -> "L"
                                balanceValue > 0.55f -> "R"
                                else -> "C"
                            }
                        )
                    }
                }
                // Force LTR for this slider regardless of app language so drag right = more right ear.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Slider(
                        value = balanceValue.coerceIn(0f, 1f),
                        onValueChange = {
                            val snapped = when {
                                abs(it - 0.5f) < 0.02f -> 0.5f
                                it < 0.06f -> 0f
                                it > 0.94f -> 1f
                                else -> it
                            }
                            playbackManager.updateBalance(snapped)
                        }
                    )
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                )

                // Localized Dynamics Presets
                val dynamicsOptions = listOf(
                    0 to stringResource(R.string.dynamics_none),
                    1 to stringResource(R.string.dynamics_light),
                    2 to stringResource(R.string.dynamics_medium),
                    3 to stringResource(R.string.dynamics_strong),
                    4 to stringResource(R.string.dynamics_night)
                )
                var currentDynamics by remember { mutableStateOf(playbackManager.dynamicsPreset) }
                LaunchedEffect(playbackManager.dynamicsPreset) {
                    currentDynamics = playbackManager.dynamicsPreset
                }
                Text(
                    stringResource(R.string.dynamics_label),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(dynamicsOptions.size) { index ->
                        val (value, label) = dynamicsOptions[index]
                        FilterChip(
                            selected = currentDynamics == value,
                            onClick = {
                                currentDynamics = value
                                playbackManager.updateDynamicsPreset(value)
                            },
                            label = { Text(label) },
                            border = null
                        )
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                )

                // Pitch control (committed on release to avoid Sonic pipeline clicks during drag)
                var pitchSliderPosition by remember { mutableStateOf(playbackManager.playbackPitch) }
                LaunchedEffect(playbackManager.playbackPitch) {
                    pitchSliderPosition = playbackManager.playbackPitch
                }
                val pitchValue = pitchSliderPosition.coerceIn(0.5f, 2.0f)
                val semitones = (12.0 * log2(pitchValue.toDouble())).toFloat()
                val pitchPillText = if (abs(pitchValue - 1.0f) < 0.002f) {
                    "1.00x (0 st)"
                } else {
                    String.format(Locale.US, "%.2fx (%+.1f st)", pitchValue, semitones)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.pitch_label),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (abs(pitchValue - 1.0f) > 0.002f) {
                            IconButton(
                                onClick = {
                                    pitchSliderPosition = 1.0f
                                    playbackManager.updatePitch(1.0f)
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = stringResource(R.string.pitch_reset),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        SuggestionChip(
                            onClick = { playbackManager.toggleTuning432() },
                            label = { Text("432Hz") },
                            shape = RoundedCornerShape(16.dp),
                            border = if (playbackManager.isTuning432) null else BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
                            ),
                            colors = if (playbackManager.isTuning432) {
                                SuggestionChipDefaults.suggestionChipColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    labelColor = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                SuggestionChipDefaults.suggestionChipColors()
                            }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        EqValuePill(text = pitchPillText)
                    }
                }
                // Force LTR so dragging right always raises pitch regardless of app language.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Slider(
                        value = pitchValue,
                        onValueChange = { raw ->
                            val snapped = if (abs(raw - 1.0f) < 0.025f) 1.0f else raw
                            pitchSliderPosition = snapped
                        },
                        onValueChangeFinished = { playbackManager.updatePitch(pitchSliderPosition) },
                        valueRange = 0.5f..2.0f
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                val semitonePresets = listOf(-4, -2, -1, 0, 1, 2, 4)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(semitonePresets.size) { idx ->
                        val st = semitonePresets[idx]
                        val ratio = 2.0.pow(st / 12.0).toFloat()
                        val selected = !playbackManager.isTuning432 && abs(pitchValue - ratio) < 0.006f
                        FilterChip(
                            selected = selected,
                            onClick = {
                                pitchSliderPosition = ratio
                                playbackManager.updatePitch(ratio)
                            },
                            label = {
                                Text(if (st > 0) "+$st st" else "$st st")
                            },
                            border = null
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
