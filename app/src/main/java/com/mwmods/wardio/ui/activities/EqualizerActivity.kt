package com.mwmods.wardio.ui.activities

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import com.mwmods.wardio.ui.components.BouncySwitch
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mwmods.wardio.R
import com.mwmods.wardio.audio.ReverbAudioProcessor
import com.mwmods.wardio.tools.PlaybackManager
import com.mwmods.wardio.tools.SettingsManager
import com.mwmods.wardio.ui.theme.WardioTheme
import kotlinx.coroutines.delay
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
            val useCustomColors = settingsManager.useCustomColors
            val customColorPalette = settingsManager.customColorPalette

            WardioTheme(
                darkTheme = targetDarkTheme,
                useCustomColors = useCustomColors,
                customColorPalette = customColorPalette
            ) {
                EqualizerScreen(onBack = { finish() })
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
            title = { Text(stringResource(R.string.eq_title)) },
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
                    onClick = {
                        if (saveDialogName.isNotBlank()) {
                            playbackManager.saveCustomEqPreset(saveDialogName.trim())
                            showSaveDialog = false
                        }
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
                        "EQ",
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
                                        tint = if (isEnabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(24.dp)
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
                                    tint = if (isEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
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
                                    tint = if (isEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    IconButton(onClick = { playbackManager.toggleEq() }) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.PowerSettingsNew,
                                    contentDescription = stringResource(R.string.cd_activate_eq),
                                    tint = if (playbackManager.isEqEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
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
                .padding(horizontal = 24.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))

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

            if (numBands > 0 && bandRange != null) {
                val minLevel = bandRange[0]
                val maxLevel = bandRange[1]

                // Force LTR for the band row and each vertical fader: this is a
                // frequency-ordered (low -> high) control, not text, so band order
                // (sub-bass -> brilliance, left to right) and each slider's up/down
                // drag direction must stay fixed regardless of app language. Left as
                // RTL-mirrored, the whole row reverses (brilliance first) and the
                // rotated sliders' drag direction flips with it.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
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
                                    color = if (isEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                Box(modifier = Modifier.height(170.dp).width(60.dp), contentAlignment = Alignment.Center) {
                                    Slider(
                                        value = value,
                                        onValueChange = { newVal ->
                                            val newLevel = (minLevel + newVal * (maxLevel - minLevel)).toInt().toShort()
                                            playbackManager.setEqBandLevel(i.toShort(), newLevel)
                                        },
                                        enabled = isEnabled,
                                        modifier = Modifier
                                            .requiredWidth(170.dp)
                                            .rotate(-90f)
                                    )
                                }
                                Spacer(modifier = Modifier.height(16.dp))
                                val dbLabel = if (level > 0) "+${level / 100}" else "${level / 100}"
                                Text(
                                    dbLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                val systemPresets = playbackManager.getEqPresets()
                val curatedPresets = playbackManager.getBuiltInPresetNames()
                val savedPresets = playbackManager.getSavedCustomPresets()
                val presetRowState = rememberLazyListState()
                // The "Custom" chip is inserted at the very start of this row (see below).
                // If the row is scrolled further along (e.g. the user just tapped a preset
                // chip that isn't the first one) and a manual band edit then clears the
                // active preset, the newly-appeared "Custom" chip lands off-screen to the
                // right of the visible viewport and never scrolls into view on its own —
                // it looks like nothing was selected at all, even though the state changed
                // correctly. Scroll the row back to the start whenever that happens so the
                // chip is actually visible.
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
                        // Shown whenever no named preset matches the current band levels —
                        // e.g. right after the user drags a single band away from whatever
                        // preset was active. Without this, activePreset just goes blank and
                        // every chip appears unselected, making it look like the edit had no
                        // effect even though the equalizer itself did change.
                        if (activePreset.isEmpty()) {
                            item {
                                FilterChip(
                                    selected = true,
                                    onClick = { /* no-op: this reflects current state, it isn't a pickable preset */ },
                                    label = { Text(stringResource(R.string.eq_custom_state), fontWeight = FontWeight.Bold) },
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
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                        }
                        items(systemPresets.size) { index ->
                            val name = systemPresets[index]
                            val isActive = name == activePreset
                            FilterChip(
                                selected = isActive,
                                onClick = { playbackManager.applyEqPreset(index.toShort()) },
                                label = { Text(name) },
                                enabled = isEnabled,
                                border = null
                            )
                        }
                        if (curatedPresets.isNotEmpty()) {
                            item {
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                        }
                        items(curatedPresets.size) { index ->
                            val name = curatedPresets[index]
                            val isActive = name == activePreset
                            FilterChip(
                                selected = isActive,
                                onClick = { playbackManager.applyBuiltInPreset(name) },
                                label = {
                                    // The stored name stays the identifier; only the label is localized.
                                    val labelRes = com.mwmods.wardio.tools.BuiltInEqPresets.displayNameRes(name)
                                    Text(if (labelRes != null) stringResource(labelRes) else name)
                                },
                                enabled = isEnabled,
                                border = null
                            )
                        }
                        if (savedPresets.isNotEmpty()) {
                            item {
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                        }
                        items(savedPresets.size) { index ->
                            val name = savedPresets[index].first
                            val levels = savedPresets[index].second
                            val isActive = name == activePreset
                            FilterChip(
                                selected = isActive,
                                onClick = { playbackManager.applyCustomPreset(name, levels) },
                                label = { Text(name) },
                                enabled = isEnabled,
                                border = null
                            )
                        }
                    }
                }
            } else {
                Box(modifier = Modifier.height(170.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.eq_empty_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(32.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.bass_label), style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${playbackManager.bassBoostStrength}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.width(48.dp)
                    )
                    BouncySwitch(
                        checked = playbackManager.isBassBoostEnabled,
                        onCheckedChange = { playbackManager.toggleBassBoost() },
                        thumbContent = {
                            Icon(
                                imageVector = if (playbackManager.isBassBoostEnabled) Icons.Default.Check else Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(SwitchDefaults.IconSize)
                            )
                        }
                    )
                }
            }
            if (playbackManager.isBassBoostEnabled) {
                Slider(
                    value = playbackManager.bassBoostStrength.toFloat(),
                    onValueChange = { playbackManager.updateBassBoostStrength(it.roundToInt()) },
                    valueRange = 0f..100f
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.spatial_audio_label), style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${playbackManager.spatialAudioStrength}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.width(48.dp)
                    )
                    BouncySwitch(
                        checked = playbackManager.isSpatialAudioEnabled,
                        onCheckedChange = { playbackManager.toggleSpatialAudio() },
                        thumbContent = {
                            Icon(
                                imageVector = if (playbackManager.isSpatialAudioEnabled) Icons.Default.Check else Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(SwitchDefaults.IconSize)
                            )
                        }
                    )
                }
            }
            if (playbackManager.isSpatialAudioEnabled) {
                Slider(
                    value = playbackManager.spatialAudioStrength.toFloat(),
                    onValueChange = { playbackManager.updateSpatialAudioStrength(it.roundToInt()) },
                    valueRange = 0f..100f
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            val loudnessGainValue = playbackManager.loudnessGain

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.loudness_label),
                    style = MaterialTheme.typography.titleMedium
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${loudnessGainValue / 100}dB",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.width(48.dp)
                    )
                    BouncySwitch(
                        checked = playbackManager.isLoudnessEnabled,
                        onCheckedChange = { playbackManager.toggleLoudness() },
                        thumbContent = {
                            Icon(
                                imageVector = if (playbackManager.isLoudnessEnabled) Icons.Default.Check else Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(SwitchDefaults.IconSize)
                            )
                        }
                    )
                }
            }
            if (playbackManager.isLoudnessEnabled) {
                Slider(
                    value = loudnessGainValue.toFloat().coerceIn(0f, 3000f),
                    onValueChange = {
                        playbackManager.updateLoudnessGain(it.toInt())
                    },
                    valueRange = 0f..3000f,
                    steps = 29
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            val reverbPresets = listOf(
                0 to stringResource(R.string.reverb_preset_none),
                1 to stringResource(R.string.reverb_preset_small_room),
                2 to stringResource(R.string.reverb_preset_medium_room),
                3 to stringResource(R.string.reverb_preset_large_room),
                4 to stringResource(R.string.reverb_preset_medium_hall),
                5 to stringResource(R.string.reverb_preset_large_hall),
                6 to stringResource(R.string.reverb_preset_plate),
                7 to stringResource(R.string.reverb_preset_cathedral),
                8 to stringResource(R.string.reverb_preset_electronic_echo)
            )
            var currentReverb by remember { mutableStateOf(playbackManager.reverbPreset) }

            LaunchedEffect(playbackManager.reverbPreset) {
                currentReverb = playbackManager.reverbPreset
            }

            Text(
                stringResource(R.string.reverb_label),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                stringResource(R.string.reverb_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(reverbPresets.size) { index ->
                    val (presetId, presetLabel) = reverbPresets[index]
                    val isActive = currentReverb == presetId
                    FilterChip(
                        selected = isActive,
                        onClick = {
                            currentReverb = presetId
                            playbackManager.updateReverbPreset(presetId)
                        },
                        label = { Text(presetLabel) },
                        border = null
                    )
                }
            }

            if (currentReverb != 0) {
                Spacer(modifier = Modifier.height(12.dp))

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
                        .padding(top = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            stringResource(R.string.reverb_wet_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "${(wetValue * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = wetValue.coerceIn(0f, 1f),
                        onValueChange = { playbackManager.updateReverbWetLevel(it) },
                        valueRange = 0f..1f
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            stringResource(R.string.reverb_decay_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "${decayValue}ms",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = decayValue.toFloat().coerceIn(200f, 6000f),
                        onValueChange = { playbackManager.updateReverbDecayMs(it.roundToInt()) },
                        valueRange = 200f..6000f
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            stringResource(R.string.reverb_predelay_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "${preDelayValue.roundToInt()}ms",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = preDelayValue.coerceIn(0f, ReverbAudioProcessor.MAX_PRE_DELAY_MS),
                        onValueChange = { playbackManager.updateReverbPreDelay(it) },
                        valueRange = 0f..ReverbAudioProcessor.MAX_PRE_DELAY_MS
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            stringResource(R.string.reverb_width_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "${(widthValue * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = widthValue.coerceIn(0f, 2.0f),
                        onValueChange = { playbackManager.updateReverbStereoWidth(it) },
                        valueRange = 0f..2.0f
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            stringResource(R.string.reverb_high_damping_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "${(highDampingValue * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = highDampingValue.coerceIn(0f, 1f),
                        onValueChange = { playbackManager.updateReverbHighDamping(it) },
                        valueRange = 0f..1f
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            stringResource(R.string.reverb_low_damping_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "${(lowDampingValue * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = lowDampingValue.coerceIn(0f, 1f),
                        onValueChange = { playbackManager.updateReverbLowDamping(it) },
                        valueRange = 0f..1f
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = {
                            playbackManager.updateReverbPreset(currentReverb)
                        },
                        modifier = Modifier.align(Alignment.End),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(stringResource(R.string.reverb_reset_defaults))
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // --- Real-IR reverb (recorded spaces, played back as actual WAV impulse responses) ---
            // This is a mode of ReverbAudioProcessor itself now (see setIrSpace there), not a
            // separate engine: selecting a space here turns the algorithmic preset off and vice
            // versa, so exactly one of the two is ever audible.
            val convolutionSpaceNames = listOf(
                stringResource(R.string.convolution_space_off),
                stringResource(R.string.convolution_space_drum_room),
                stringResource(R.string.convolution_space_five_columns),
                stringResource(R.string.convolution_space_musikvereinsaal),
                stringResource(R.string.convolution_space_going_home),
                stringResource(R.string.convolution_space_derlon_sanctuary),
                stringResource(R.string.convolution_space_large_echo_hall),
            )
            // Index 0 in the UI list ("Off") maps to -1 in the engine; index N maps to
            // AVAILABLE_IR_SPACES[N-1] — keeps the chip list's "Off" entry consistent with how
            // the algorithmic reverb list above already puts "None" first.
            var currentConvolutionSpace by remember { mutableStateOf(playbackManager.convolutionSpace) }

            LaunchedEffect(playbackManager.convolutionSpace) {
                currentConvolutionSpace = playbackManager.convolutionSpace
            }

            Text(
                stringResource(R.string.convolution_reverb_label),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                stringResource(R.string.convolution_reverb_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(convolutionSpaceNames.size) { uiIndex ->
                    val engineIndex = uiIndex - 1 // -1 = off, 0..5 = AVAILABLE_IR_SPACES
                    val isActive = currentConvolutionSpace == engineIndex
                    FilterChip(
                        selected = isActive,
                        onClick = {
                            currentConvolutionSpace = engineIndex
                            playbackManager.updateIrSpace(engineIndex)
                        },
                        label = { Text(convolutionSpaceNames[uiIndex]) },
                        border = null
                    )
                }
            }

            if (currentConvolutionSpace >= 0) {
                Spacer(modifier = Modifier.height(12.dp))

                val wetValue = playbackManager.convolutionWetLevel

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        stringResource(R.string.convolution_wet_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "${(wetValue * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = wetValue.coerceIn(0f, 1f),
                    onValueChange = { playbackManager.updateIrWetLevel(it) },
                    valueRange = 0f..1f
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Fixed quality switch only: High (fuller IR length) or Low (shorter/cheaper).
                // No adaptive/live-monitored tier system — the choice is made once here (or at
                // startup from device specs) and never changes itself mid-playback, which is
                // exactly what keeps this engine's behavior as predictable as the algorithmic
                // reverb above.
                var highQuality by remember { mutableStateOf(playbackManager.convolutionHighQuality) }
                LaunchedEffect(playbackManager.convolutionHighQuality) {
                    highQuality = playbackManager.convolutionHighQuality
                }

                Text(
                    stringResource(R.string.convolution_quality_label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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

            Spacer(modifier = Modifier.height(16.dp))

            val balanceValue = playbackManager.balance

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.balance_label),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            balanceValue < 0.45f -> "L"
                            balanceValue > 0.55f -> "R"
                            else -> "C"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.width(24.dp)
                    )
                    if (kotlin.math.abs(balanceValue - 0.5f) > 0.01f) {
                        Spacer(modifier = Modifier.width(8.dp))
                        IconButton(
                            onClick = {
                                playbackManager.updateBalance(0.5f)
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.balance_reset),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
            // Force LTR for this slider regardless of app language: it's a stereo L/R
            // balance control, not text, so "drag right = more right channel" must stay
            // true even when the surrounding UI is RTL (Compose's Slider otherwise
            // auto-mirrors in RTL layouts, which silently swaps which channel the user
            // is actually adjusting).
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Slider(
                    value = balanceValue.coerceIn(0f, 1f),
                    onValueChange = {
                        // Detents at the center and at both ends so the slider can be dropped
                        // exactly on 0.5/0f/1f by finger. These snap widths must be wide enough
                        // that any raw value they catch maps to a "distance from center" (see
                        // BalanceAudioProcessor.volumesForBalance) at or past HARD_MUTE_THRESHOLD
                        // (0.97). A snap of 0.98f/0.02f is NOT wide enough for that -- e.g. 0.97f
                        // has distance 0.94, which is short of the threshold -- so a hard drag to
                        // the edge could land in a gap where the far channel wasn't snapped to the
                        // exact end value but also wasn't past the mute threshold, leaving it at a
                        // faint but audible volume instead of silent. 0.06f/0.94f leaves comfortable
                        // margin past the threshold on both sides.
                        val snapped = when {
                            kotlin.math.abs(it - 0.5f) < 0.02f -> 0.5f
                            it < 0.06f -> 0f
                            it > 0.94f -> 1f
                            else -> it
                        }
                        playbackManager.updateBalance(snapped)
                    }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            val dynamicsNames = listOf("None", "Light", "Medium", "Strong", "Night")
            val dynamicsValues = listOf(0, 1, 2, 3, 4)
            var currentDynamics by remember { mutableStateOf(playbackManager.dynamicsPreset) }

            LaunchedEffect(playbackManager.dynamicsPreset) {
                currentDynamics = playbackManager.dynamicsPreset
            }

            Text(
                stringResource(R.string.dynamics_label),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(dynamicsNames.size) { index ->
                    val isActive = currentDynamics == dynamicsValues[index]
                    FilterChip(
                        selected = isActive,
                        onClick = {
                            currentDynamics = dynamicsValues[index]
                            playbackManager.updateDynamicsPreset(dynamicsValues[index])
                        },
                        label = { Text(dynamicsNames[index]) },
                        border = null
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Local, immediately-updating copy of the slider position, separate from
            // playbackManager.playbackPitch. The thumb/label track this on every drag tick
            // (so the UI never looks stuck), but the actual pitch is only committed to
            // ExoPlayer via updatePitch() once the user lifts their finger
            // (onValueChangeFinished below). Applying PlaybackParameters on every tick — as
            // before — rebuilds the AudioTrack/Sonic pipeline dozens of times per second
            // while dragging, which is what caused the audible clicking/popping while
            // scrubbing the slider.
            var pitchSliderPosition by remember { mutableStateOf(playbackManager.playbackPitch) }
            LaunchedEffect(playbackManager.playbackPitch) {
                pitchSliderPosition = playbackManager.playbackPitch
            }
            val pitchValue = pitchSliderPosition

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.pitch_label),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "%.2fx".format(pitchValue),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.width(52.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    SuggestionChip(
                        onClick = {
                            playbackManager.toggleTuning432()
                        },
                        label = { Text("432Hz") },
                        shape = RoundedCornerShape(16.dp),
                        border = if (playbackManager.isTuning432) null else
                            androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        colors = if (playbackManager.isTuning432)
                            SuggestionChipDefaults.suggestionChipColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                labelColor = MaterialTheme.colorScheme.onPrimary
                            ) else SuggestionChipDefaults.suggestionChipColors()
                    )
                    if (pitchValue != 1.0f) {
                        Spacer(modifier = Modifier.width(8.dp))
                        IconButton(
                            onClick = {
                                playbackManager.updatePitch(1.0f)
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.pitch_reset),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
            Slider(
                value = pitchValue.coerceIn(0.5f, 2.0f),
                onValueChange = {
                    // Update the local display only while dragging — cheap, no player
                    // rebuild — so the thumb and "x.xx" label move smoothly with the finger.
                    pitchSliderPosition = it
                },
                onValueChangeFinished = {
                    // Commit to the audio engine once, on release. This is also where the
                    // crackle/stall was coming from: firing this on every onValueChange tick
                    // meant dozens of PlaybackParameters rebuilds per second while scrubbing.
                    playbackManager.updatePitch(pitchSliderPosition)
                },
                valueRange = 0.5f..2.0f
            )

            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}
