package com.mwmods.wardio.ui.sheets

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.LastPage
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.window.DialogProperties
import com.mwmods.wardio.ui.components.BouncySwitch
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.mwmods.wardio.R
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import com.mwmods.wardio.ui.components.SongCoverImage
import com.mwmods.wardio.ui.components.OptionButton
import com.mwmods.wardio.ui.components.SongItem
import com.mwmods.wardio.ui.viewmodels.MusicViewModel
import com.mwmods.wardio.tools.MAX_SLEEP_TRACKS
import com.mwmods.wardio.tools.PlaybackManager
import com.mwmods.wardio.tools.SettingsManager
import com.mwmods.wardio.tools.SleepState
import com.mwmods.wardio.tools.formatSleepMinutes
import com.mwmods.wardio.tools.formatSleepRemaining
import com.mwmods.wardio.tools.Song
import com.mwmods.wardio.ui.activities.EqualizerActivity
import kotlin.math.abs
import kotlin.math.roundToInt

private sealed interface QueueItem {
    data class Header(val title: String) : QueueItem
    data class Song(val song: com.mwmods.wardio.tools.Song, val indexInSection: Int, val isFirstInSection: Boolean, val isLastInSection: Boolean) : QueueItem
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongOptionsBottomSheet(
    song: Song,
    onDismiss: () -> Unit,
    onAddToPlaylistClick: () -> Unit,
    onEditMetadataClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val context = LocalContext.current
    val playbackManager = remember { PlaybackManager.getInstance(context) }
    val isPlayingOrLoaded = playbackManager.currentSong != null
    // Position of this song in the "Play next" queue (-1 = not queued)
    val queuePos = playbackManager.queuePositionOf(song.id)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 0.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SongCoverImage(
                    coverUrl = song.coverUrl ?: song.albumArtUri,
                    contentDescription = null,
                    modifier = Modifier.size(56.dp),
                    shape = RoundedCornerShape(8.dp)
                )
                Spacer(modifier = Modifier.width(16.dp))
                Column {
                    Text(song.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${song.artist} • ${song.album}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            
            if (isPlayingOrLoaded && queuePos == -1) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 1.dp),
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 4.dp, bottomEnd = 4.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
                ) {
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        headlineContent = { Text(stringResource(R.string.play_next)) },
                        leadingContent = {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.QueueMusic,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        },
                        modifier = Modifier.clickable {
                            onDismiss()
                            if (playbackManager.playNext(song)) {
                                Toast.makeText(context, context.getString(R.string.play_next) + ": ${song.title}", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, context.getString(R.string.queue_current_song_hint), Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
            }

            // Song already waiting in the "Play next" queue: move it to the front / take it out
            // (same two actions the web version offers in its context menu).
            if (isPlayingOrLoaded && queuePos != -1) {
                if (queuePos > 0) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 1.dp),
                        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 4.dp, bottomEnd = 4.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
                    ) {
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text(stringResource(R.string.queue_move_to_front)) },
                            leadingContent = {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Default.VerticalAlignTop,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.clickable {
                                onDismiss()
                                playbackManager.moveToNextInQueue(song.id)
                            }
                        )
                    }
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 1.dp),
                    shape = if (queuePos > 0) RoundedCornerShape(4.dp)
                    else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 4.dp, bottomEnd = 4.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
                ) {
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        headlineContent = { Text(stringResource(R.string.queue_remove_from_queue, queuePos + 1)) },
                        leadingContent = {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.RemoveCircleOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        },
                        modifier = Modifier.clickable {
                            onDismiss()
                            playbackManager.removeFromQueue(song.id)
                        }
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 1.dp),
                shape = if (isPlayingOrLoaded) RoundedCornerShape(4.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 4.dp, bottomEnd = 4.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
            ) {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(stringResource(R.string.add_to_playlist)) },
                    leadingContent = {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.AutoMirrored.Filled.PlaylistAdd,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    },
                    modifier = Modifier.clickable {
                        onDismiss()
                        onAddToPlaylistClick()
                    }
                )
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 1.dp),
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
            ) {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(stringResource(R.string.edit_information)) },
                    leadingContent = {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    },
                    modifier = Modifier.clickable {
                        onDismiss()
                        onEditMetadataClick()
                    }
                )
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 1.dp),
                shape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 28.dp, bottomEnd = 28.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
            ) {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(stringResource(R.string.delete_song), color = MaterialTheme.colorScheme.error) },
                    leadingContent = {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    },
                    modifier = Modifier.clickable {
                        onDismiss()
                        onDeleteClick()
                    }
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SortBottomSheet(
    sortOption: String,
    isSortAscending: Boolean,
    isCaseSensitive: Boolean,
    onSortSettingsChange: (String, Boolean, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 32.dp)
        ) {
            Text(
                text = stringResource(R.string.sort_options_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 16.dp)
            )
            
            // Top row with Pill switch and Restore button (Restore + Switch side by side on the left)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Restore defaults circular button
                IconButton(
                    onClick = {
                        onSortSettingsChange("ALPHABETICAL", true, false)
                    },
                    modifier = Modifier
                        .size(40.dp)
                        .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.restore_defaults),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                
                Spacer(modifier = Modifier.width(12.dp))
                
                // Pill Ascending/Descending Toggle
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                    onClick = {
                        onSortSettingsChange(sortOption, !isSortAscending, isCaseSensitive)
                    }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (isSortAscending) stringResource(R.string.sort_ascending) else stringResource(R.string.sort_descending),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        BouncySwitch(
                            checked = isSortAscending,
                            onCheckedChange = {
                                onSortSettingsChange(sortOption, it, isCaseSensitive)
                            },
                            thumbContent = {
                                Icon(
                                    imageVector = if (isSortAscending) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Pill Case-Sensitive Toggle
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                    onClick = {
                        onSortSettingsChange(sortOption, isSortAscending, !isCaseSensitive)
                    }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Aa",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isCaseSensitive) FontWeight.Bold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        BouncySwitch(
                            checked = isCaseSensitive,
                            onCheckedChange = {
                                onSortSettingsChange(sortOption, isSortAscending, it)
                            },
                            thumbContent = {
                                Icon(
                                    imageVector = if (isCaseSensitive) Icons.Default.TextFields else Icons.Default.TextFormat,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    }
                }
            }

            // Options cards
            val options = listOf(
                "TRACK_NUMBER" to R.string.sort_track_number,
                "ALPHABETICAL" to R.string.sort_alphabetical,
                "ARTIST" to R.string.sort_artist,
                "DURATION" to R.string.sort_duration,
                "DATE_ADDED" to R.string.sort_date_added
            )
            
            options.forEachIndexed { index, (option, stringResId) ->
                val isSelected = sortOption == option
                val shape = when (index) {
                    0 -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
                    options.lastIndex -> RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 16.dp, bottomEnd = 16.dp)
                    else -> RoundedCornerShape(4.dp)
                }
                
                Surface(
                    onClick = {
                        onSortSettingsChange(option, isSortAscending, isCaseSensitive)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 2.dp),
                    shape = shape,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
                ) {
                    ListItem(
                        headlineContent = { 
                            Text(
                                text = stringResource(stringResId),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            ) 
                        },
                        trailingContent = {
                            Surface(
                                shape = CircleShape,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                                border = BorderStroke(1.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                                modifier = Modifier.size(24.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isSelected) Icons.Default.Check else Icons.Default.Close,
                                        contentDescription = null,
                                        tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqBottomSheet(
    playbackManager: PlaybackManager,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.9f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.eq_title), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = { playbackManager.toggleEq() }) {
                    Icon(
                        Icons.Default.PowerSettingsNew,
                        contentDescription = stringResource(R.string.cd_activate_eq),
                        tint = if (playbackManager.isEqEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(24.dp))
            
            // Populate eqBandsCount/eqBandsRange/eqCenterFreqs when the sheet appears:
            // unlike the old live getEqNumberOfBands()/getEqCenterFreq() reads this sheet
            // used to call directly, these are now cached fields only written by
            // refreshEqState(), so they must be explicitly refreshed here rather than
            // relying on EqualizerActivity having already done it.
            LaunchedEffect(Unit) {
                playbackManager.refreshEqState()
            }

            val isEnabled = playbackManager.isEqEnabled
            val numBands = playbackManager.eqBandsCount
            val bandRange = playbackManager.eqBandsRange
            val friendlyNames = listOf(
                stringResource(R.string.band_sub_bass),
                stringResource(R.string.band_bass),
                stringResource(R.string.band_mid),
                stringResource(R.string.band_presence),
                stringResource(R.string.band_brilliance)
            )
            
            if (numBands > 0 && bandRange != null) {
                val minLevel = bandRange[0]
                val maxLevel = bandRange[1]
                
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
                            Text(displayLabel, style = MaterialTheme.typography.labelSmall, color = if(isEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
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
                            val dbLabel = if (level > 0) "+${level/100}" else "${level/100}"
                            Text(dbLabel, style = MaterialTheme.typography.labelSmall, color = if(isEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                
                Spacer(modifier = Modifier.height(24.dp))
                
                val presets = playbackManager.getEqPresets()
                if (presets.isNotEmpty()) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(presets.size) { index ->
                            val isFirst = index == 0
                            val isLast = index == presets.lastIndex
                            val isActive = presets[index] == playbackManager.activeEqPresetName
                            FilterChip(
                                selected = isActive,
                                onClick = { playbackManager.applyEqPreset(index.toShort()) },
                                label = { Text(presets[index]) },
                                enabled = isEnabled,
                                border = null
                            )
                        }
                    }
                }
            } else {
                Box(modifier = Modifier.height(170.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.eq_empty_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            
            Spacer(modifier = Modifier.height(24.dp))
            
            Button(
                onClick = { playbackManager.resetEq() },
                modifier = Modifier.fillMaxWidth(),
                enabled = isEnabled,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.restore_defaults))
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueBottomSheet(
    playbackManager: PlaybackManager,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val musicViewModel: MusicViewModel = viewModel()
    var optionsSong by remember { mutableStateOf<Song?>(null) }
    var showOptionsSheet by remember { mutableStateOf(false) }
    var showAddToPlaylist by remember { mutableStateOf(false) }
    var showEditSheet by remember { mutableStateOf(false) }

    // Same purpose as the launcher in WardioMainActivity: launches the system "allow Wardio
    // to modify this file" dialog (Android 10+ scoped storage) when a save from this sheet's
    // own EditSongBottomSheet needs it. This composable has no access to that other launcher,
    // so it keeps its own.
    val writeAccessLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            musicViewModel.onWriteAccessGranted()
        } else {
            musicViewModel.onWriteAccessDenied()
        }
    }

    if (showOptionsSheet && optionsSong != null) {
        SongOptionsBottomSheet(
            song = optionsSong!!,
            onDismiss = { showOptionsSheet = false },
            onAddToPlaylistClick = { 
                showOptionsSheet = false
                showAddToPlaylist = true 
            },
            onEditMetadataClick = {
                showOptionsSheet = false
                showEditSheet = true
            },
            onDeleteClick = {
                showOptionsSheet = false
                Toast.makeText(context, context.getString(R.string.delete_in_main_list), Toast.LENGTH_SHORT).show()
            },
        )
    }

    if (showAddToPlaylist && optionsSong != null) {
        AddToPlaylistDialog(
            song = optionsSong!!,
            viewModel = musicViewModel,
            playbackManager = playbackManager,
            onDismiss = { showAddToPlaylist = false }
        )
    }

    if (showEditSheet && optionsSong != null) {
        EditSongBottomSheet(
            song = optionsSong!!,
            onDismiss = { showEditSheet = false },
            onRestore = {
                musicViewModel.restoreOriginalMetadata(
                    song = optionsSong!!,
                    onSuccess = {
                        val updatedSong = musicViewModel.allSongs.find { it.id == optionsSong!!.id }
                        if (updatedSong != null) {
                            playbackManager.updateSongMetadata(updatedSong)
                        }
                        showEditSheet = false
                        Toast.makeText(context, context.getString(R.string.info_restored), Toast.LENGTH_SHORT).show()
                    }
                )
            },
            onSave = { updatedTitle, updatedArtist, updatedAlbum, updatedGenre, updatedCoverUri ->
                musicViewModel.updateMetadata(
                    song = optionsSong!!,
                    title = updatedTitle,
                    artist = updatedArtist,
                    album = updatedAlbum,
                    genre = updatedGenre,
                    coverUri = updatedCoverUri,
                    onNeedsWriteAccess = { intentSender ->
                        writeAccessLauncher.launch(
                            androidx.activity.result.IntentSenderRequest.Builder(intentSender).build()
                        )
                    },
                    onSuccess = { writtenToFile ->
                        val updatedSong = optionsSong!!.copy(
                            title = updatedTitle,
                            artist = updatedArtist,
                            album = updatedAlbum,
                            genre = updatedGenre,
                            coverUrl = updatedCoverUri?.toString() ?: optionsSong!!.coverUrl
                        )
                        playbackManager.updateSongMetadata(updatedSong)
                        val message = if (writtenToFile) {
                            context.getString(R.string.info_updated)
                        } else {
                            context.getString(R.string.info_updated_app_only)
                        }
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        showEditSheet = false
                    }
                )
            }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        val currentSong = playbackManager.currentSong
        val activePlaylist = playbackManager.activePlaylist
        
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.7f)
        ) {
            Text(
                stringResource(R.string.player_queue),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(vertical = 16.dp, horizontal = 16.dp)
            )
            
            val fullQueue = playbackManager.getCurrentQueue()
            val currentIdx = fullQueue.indexOfFirst { it.id == currentSong?.id }
            val queueSections = playbackManager.queueSections
            val displayItems = remember(queueSections, fullQueue, currentIdx) {
                if (queueSections.isNotEmpty() && currentIdx != -1) {
                    buildList<QueueItem> {
                        for (section in queueSections) {
                            val sectionStart = maxOf(section.startIndex, currentIdx + 1).coerceAtMost(fullQueue.size)
                            val sectionEnd = minOf(section.startIndex + section.count, fullQueue.size)
                            if (sectionStart >= sectionEnd) continue
                            val songsInSection = fullQueue.subList(sectionStart, sectionEnd)
                            add(QueueItem.Header(section.title))
                            songsInSection.forEachIndexed { idx, song ->
                                add(QueueItem.Song(song, idx, idx == 0, idx == songsInSection.lastIndex))
                            }
                        }
                    }
                } else {
                    val nextSongs = if (currentIdx != -1 && currentIdx < fullQueue.size - 1) {
                        fullQueue.subList(currentIdx + 1, fullQueue.size)
                    } else {
                        emptyList()
                    }
                    nextSongs.mapIndexed { idx, song ->
                        QueueItem.Song(song, idx, idx == 0, idx == nextSongs.lastIndex)
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxWidth()
            ) {
                if (currentSong != null) {
                    item {
                        Text(
                            stringResource(R.string.queue_now_playing),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(bottom = 8.dp, start = 16.dp, end = 16.dp)
                        )
                        SongItem(
                            isFirst = true,
                            isLast = true,
                            song = currentSong,
                            currentlyPlaying = true,
                            isPlaying = playbackManager.isPlaying,
                            onClick = { onDismiss() },
                            onOptionsClick = {
                                optionsSong = currentSong
                                showOptionsSheet = true
                            },
                            onFavoriteClick = { song ->
                                playbackManager.toggleFavorite(song)?.let { updated ->
                                    musicViewModel.syncFavoriteStatusInMemory(updated.id, updated.isFavorite)
                                }
                            }
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
                
                item {
                    Text(
                        stringResource(R.string.queue_up_next),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 16.dp)
                    )
                }


                items(displayItems, key = { item ->
                    when (item) {
                        is QueueItem.Header -> "header_${item.title}"
                        is QueueItem.Song -> "song_${item.song.id}"
                    }
                }) { item ->
                    when (item) {
                        is QueueItem.Header -> {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 16.dp)
                            )
                        }
                        is QueueItem.Song -> {
                            val song = item.song
                            val isFirst = item.isFirstInSection
                            val isLast = item.isLastInSection
                            var rawOffset by remember { mutableFloatStateOf(0f) }
                            var isDragging by remember { mutableStateOf(false) }
                            val displayOffset by animateFloatAsState(
                                targetValue = if (isDragging) rawOffset else 0f,
                                animationSpec = if (isDragging) snap() else tween(durationMillis = 250),
                                label = "swipe"
                            )
                            val threshold = with(LocalDensity.current) { 80.dp.toPx() }
                            val maxOffset = with(LocalDensity.current) { 150.dp.toPx() }
                            Box {
                                val swipeProgress = (abs(displayOffset) / threshold).coerceAtMost(1f)
                                if (displayOffset > 0f) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.CenterStart)
                                            .padding(start = 24.dp)
                                            .size(40.dp)
                                            .graphicsLayer {
                                                alpha = swipeProgress
                                                scaleX = swipeProgress
                                                scaleY = swipeProgress
                                            }
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.errorContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                if (displayOffset < 0f) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .padding(end = 24.dp)
                                            .size(40.dp)
                                            .graphicsLayer {
                                                alpha = swipeProgress
                                                scaleX = swipeProgress
                                                scaleY = swipeProgress
                                            }
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.tertiaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.SkipNext,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                Box(modifier = Modifier.offset { IntOffset(displayOffset.roundToInt(), 0) }) {
                                    SongItem(
                                        isFirst = isFirst,
                                        isLast = isLast,
                                        song = song,
                                        currentlyPlaying = false,
                                        isPlaying = false,
                                        onClick = {
                                            playbackManager.play(song, activePlaylist, playbackManager.activePlaylistId, playbackManager.activeCategory, fromQueue = true)
                                        },
                                        onOptionsClick = {
                                            optionsSong = song
                                            showOptionsSheet = true
                                        },
                                        onFavoriteClick = { s ->
                                            playbackManager.toggleFavorite(s)?.let { updated ->
                                                musicViewModel.syncFavoriteStatusInMemory(updated.id, updated.isFavorite)
                                            }
                                        },
                                        modifier = Modifier.pointerInput(song.id) {
                                            detectHorizontalDragGestures(
                                                onDragStart = {
                                                    rawOffset = 0f
                                                    isDragging = true
                                                },
                                                onDragEnd = {
                                                    isDragging = false
                                                    if (rawOffset < -threshold) {
                                                        playbackManager.moveToNextInQueue(song.id)
                                                    } else if (rawOffset > threshold) {
                                                        // The delete gesture of the full queue: removes the song for good.
                                                        playbackManager.removeFromQueue(song.id, deleteFromList = true)
                                                    }
                                                    rawOffset = 0f
                                                },
                                                onDragCancel = {
                                                    isDragging = false
                                                    rawOffset = 0f
                                                },
                                                onHorizontalDrag = { _, dragAmount ->
                                                    // إشارة dragAmount هنا معكوسة فعليًا عن اتجاه السحب
                                                    // الحقيقي بالإصبع، فنعكسها لتتحرك البطاقة والأيقونة
                                                    // في نفس اتجاه السحب الفعلي.
                                                    rawOffset = (rawOffset - dragAmount).coerceIn(-maxOffset, maxOffset)
                                                }
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerOptionsBottomSheet(
    playbackManager: PlaybackManager,
    showWaveform: Boolean,
    onToggleWaveform: () -> Unit,
    onRefreshSongs: (() -> Unit)? = null,
    onSyncFavorite: ((Long, Boolean) -> Unit)? = null,
    onDismiss: () -> Unit,
    onAddToPlaylistClick: () -> Unit,
    onShowVisualizerSettings: () -> Unit,
    onShowLyrics: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        val isFavorite = playbackManager.currentSong?.isFavorite == true
        var showSleepTimerDialog by remember { mutableStateOf(false) }

        if (showSleepTimerDialog) {
            SleepTimerDialog(
                playbackManager = playbackManager,
                onDismiss = { showSleepTimerDialog = false }
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 32.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                val context = LocalContext.current
                val song = playbackManager.currentSong
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    OptionButton(
                        icon = Icons.Default.Share,
                        label = stringResource(R.string.option_share),
                        active = false,
                        onClick = {
                            song?.let {
                                try {
                                    val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                        type = "audio/*"
                                        putExtra(android.content.Intent.EXTRA_STREAM, it.uri)
                                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(android.content.Intent.createChooser(shareIntent, context.getString(R.string.option_share)))
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                }
                            }
                        }
                    )
                }

                // Repeat
                val repeatIcon = when (playbackManager.repeatMode) {
                    1 -> Icons.Default.RepeatOne
                    else -> Icons.Default.Repeat
                }
                val repeatLabel = when (playbackManager.repeatMode) {
                    1 -> stringResource(R.string.option_repeat_one)
                    2 -> stringResource(R.string.option_repeat_all)
                    else -> stringResource(R.string.option_repeat_off)
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    OptionButton(
                        icon = repeatIcon,
                        label = repeatLabel,
                        active = playbackManager.repeatMode > 0,
                        onClick = { playbackManager.toggleRepeatMode() }
                    )
                }

                // Crossfade
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    OptionButton(
                        icon = Icons.Default.Tune,
                        label = stringResource(R.string.option_crossfade),
                        active = playbackManager.isCrossfade,
                        onClick = { playbackManager.toggleCrossfade() }
                    )
                }

                // Automix
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    OptionButton(
                        icon = Icons.Default.AutoAwesome,
                        label = stringResource(R.string.option_automix),
                        active = playbackManager.isAutomix,
                        onClick = { playbackManager.toggleAutomix() }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                val context = LocalContext.current
                // Timer
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val sleepState = playbackManager.sleepState
                    OptionButton(
                        icon = Icons.Default.Timer,
                        label = when (sleepState) {
                            SleepState.OFF -> stringResource(R.string.option_timer)
                            SleepState.COUNTDOWN -> formatSleepRemaining(playbackManager.sleepRemainingMs)
                            SleepState.TRACKS -> stringResource(R.string.sleep_badge_songs, playbackManager.sleepTracksRemaining)
                            SleepState.WAITING_FOR_TRACK_END -> stringResource(R.string.sleep_badge_waiting)
                        },
                        active = sleepState != SleepState.OFF,
                        onClick = { showSleepTimerDialog = true }
                    )
                }

                // EQ
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    OptionButton(
                        icon = Icons.Default.GraphicEq,
                        label = stringResource(R.string.eq_title),
                        active = playbackManager.isEqEnabled,
                        onClick = {
                            onDismiss()
                            val intent = android.content.Intent(context, EqualizerActivity::class.java)
                            context.startActivity(intent)
                        }
                    )
                }

                // Playlist
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    OptionButton(
                        icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                        label = stringResource(R.string.add_to_playlist),
                        active = false,
                        onClick = {
                            onDismiss()
                            onAddToPlaylistClick()
                        }
                    )
                }

                // Waveform Visualizer settings (tap opens settings directly; toggling the
                // waveform on/off moved into VisualizerSettingsBottomSheet itself).
                // Uses a distinct icon from the EQ button above so the two aren't confused.
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    OptionButton(
                        icon = Icons.Default.Audiotrack,
                        label = stringResource(R.string.option_visualizer),
                        active = showWaveform,
                        onClick = onShowVisualizerSettings
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VisualizerSettingsBottomSheet(
    playbackManager: PlaybackManager,
    onClose: () -> Unit,
    onRequestPermission: () -> Unit
) {
    val context = LocalContext.current
    // Style / auto-cycle live in PlaybackManager (shared Compose state), so the players react at once.
    val visualizerStyle = playbackManager.visualizerStyle
    val isAutoCycle = playbackManager.isVisualizerAutoCycle
    val isRandomCycle = playbackManager.isVisualizerRandomCycle
    val isMirror = playbackManager.isVisualizerMirror
    val isReflection = playbackManager.isVisualizerReflection
    // The glow is fed by the same audio capture as the visualizer bars but no longer depends on
    // them: it has its own switch, and asks for the audio permission itself when it needs it.
    val isCoverGlowEnabled = playbackManager.isCoverGlowEnabled
    fun setCoverGlow(enabled: Boolean) {
        playbackManager.setCoverGlowEnabled(enabled)
        if (enabled && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onRequestPermission()
        }
    }
    fun toggleVisualizer(isFull: Boolean) {
        val hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            onRequestPermission()
        } else {
            if (isFull) playbackManager.toggleFullPlayerVisualizer()
            else playbackManager.toggleMiniPlayerVisualizer()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp)
                .padding(bottom = 32.dp)
        ) {
            Text(
                stringResource(R.string.option_visualizer),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 24.dp)
            )

            ListItem(
                headlineContent = { Text(stringResource(R.string.visualizer_full_player)) },
                trailingContent = {
                    BouncySwitch(
                        checked = playbackManager.isFullPlayerVisualizerEnabled,
                        onCheckedChange = { toggleVisualizer(true) },
                        thumbContent = {
                            Icon(
                                imageVector = if (playbackManager.isFullPlayerVisualizerEnabled) Icons.Default.Check else Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(SwitchDefaults.IconSize)
                            )
                        }
                    )
                },
                modifier = Modifier.clickable { toggleVisualizer(true) }
            )

            ListItem(
                headlineContent = { Text(stringResource(R.string.visualizer_mini_player)) },
                trailingContent = {
                    BouncySwitch(
                        checked = playbackManager.isMiniPlayerVisualizerEnabled,
                        onCheckedChange = { toggleVisualizer(false) },
                        thumbContent = {
                            Icon(
                                imageVector = if (playbackManager.isMiniPlayerVisualizerEnabled) Icons.Default.Check else Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(SwitchDefaults.IconSize)
                            )
                        }
                    )
                },
                modifier = Modifier.clickable { toggleVisualizer(false) }
            )

            ListItem(
                headlineContent = { Text(stringResource(R.string.visualizer_cover_glow)) },
                trailingContent = {
                    BouncySwitch(
                        checked = isCoverGlowEnabled,
                        onCheckedChange = { enabled -> setCoverGlow(enabled) },
                        thumbContent = {
                            Icon(
                                imageVector = if (isCoverGlowEnabled) Icons.Default.Check else Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(SwitchDefaults.IconSize)
                            )
                        }
                    )
                },
                modifier = Modifier.clickable { setCoverGlow(!isCoverGlowEnabled) }
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                stringResource(R.string.visualizer_style),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            val styleOptions = listOf(
                Triple(0, Icons.Default.BarChart, stringResource(R.string.visualizer_style_bars)),
                Triple(1, Icons.Default.Equalizer, stringResource(R.string.visualizer_style_mirrored)),
                Triple(2, Icons.AutoMirrored.Filled.ShowChart, stringResource(R.string.visualizer_style_wave)),
                Triple(3, Icons.Default.MoreHoriz, stringResource(R.string.visualizer_style_dots)),
                Triple(4, Icons.Default.RadioButtonUnchecked, stringResource(R.string.visualizer_style_circle_bars)),
                Triple(5, Icons.Default.Circle, stringResource(R.string.visualizer_style_circle_wave)),
                Triple(6, Icons.Default.Gradient, stringResource(R.string.visualizer_style_rgb_wave)),
                Triple(7, Icons.Default.ChangeHistory, stringResource(R.string.visualizer_style_polygon)),
                Triple(8, Icons.Default.ViewColumn, stringResource(R.string.visualizer_style_flat_segments)),
                Triple(9, Icons.Default.Timeline, stringResource(R.string.visualizer_style_analog)),
                Triple(10, Icons.Default.Waves, stringResource(R.string.visualizer_style_ripple)),
                Triple(11, Icons.Default.BubbleChart, stringResource(R.string.visualizer_style_bubbles)),
                Triple(12, Icons.Default.AutoAwesome, stringResource(R.string.visualizer_style_starfield)),
                Triple(13, Icons.Default.Sync, stringResource(R.string.visualizer_style_vortex)),
                Triple(14, Icons.Default.GridView, stringResource(R.string.visualizer_style_neon_grid)),
                Triple(15, Icons.Default.ViewCarousel, stringResource(R.string.visualizer_style_sync_squares)),
                Triple(16, Icons.Default.WbSunny, stringResource(R.string.visualizer_style_pulsar)),
                Triple(17, Icons.Default.Category, stringResource(R.string.visualizer_style_confetti)),
                Triple(18, Icons.Default.History, stringResource(R.string.visualizer_style_freq_spiral)),
                Triple(19, Icons.Default.BlurOn, stringResource(R.string.visualizer_style_smoke_waves)),
                Triple(20, Icons.Default.Palette, stringResource(R.string.visualizer_style_rainbow)),
                Triple(21, Icons.Default.SignalCellularAlt, stringResource(R.string.visualizer_style_led_meter)),
                Triple(22, Icons.Default.NightsStay, stringResource(R.string.visualizer_style_aurora)),
                Triple(23, Icons.Default.Favorite, stringResource(R.string.visualizer_style_heartbeat)),
                Triple(24, Icons.Default.LocationCity, stringResource(R.string.visualizer_style_skyline)),
                Triple(25, Icons.Default.Grain, stringResource(R.string.visualizer_style_rain)),
                Triple(26, Icons.Default.Layers, stringResource(R.string.visualizer_style_waterfall)),
                Triple(27, Icons.Default.Keyboard, stringResource(R.string.visualizer_style_piano)),
                Triple(28, Icons.Default.GraphicEq, stringResource(R.string.visualizer_style_flow)),
                Triple(29, Icons.Default.Flare, stringResource(R.string.visualizer_style_spotlights))
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                styleOptions.chunked(4).forEach { rowItems ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        rowItems.forEach { (styleId, icon, label) ->
                            val isSelected = visualizerStyle == styleId
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { playbackManager.updateVisualizerStyle(styleId) }
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = label,
                                        tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                        val remainder = 4 - rowItems.size
                        if (remainder > 0) {
                            repeat(remainder) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            ListItem(
                headlineContent = { Text(stringResource(R.string.visualizer_mirror)) },
                supportingContent = { Text(stringResource(R.string.visualizer_mirror_desc)) },
                trailingContent = {
                    BouncySwitch(
                        checked = isMirror,
                        onCheckedChange = { enabled -> playbackManager.updateVisualizerMirror(enabled) },
                        thumbContent = {
                            Icon(
                                imageVector = if (isMirror) Icons.Default.Check else Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(SwitchDefaults.IconSize)
                            )
                        }
                    )
                },
                modifier = Modifier.clickable { playbackManager.updateVisualizerMirror(!isMirror) }
            )

            ListItem(
                headlineContent = { Text(stringResource(R.string.visualizer_reflection)) },
                supportingContent = { Text(stringResource(R.string.visualizer_reflection_desc)) },
                trailingContent = {
                    BouncySwitch(
                        checked = isReflection,
                        onCheckedChange = { enabled -> playbackManager.updateVisualizerReflection(enabled) },
                        thumbContent = {
                            Icon(
                                imageVector = if (isReflection) Icons.Default.Check else Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(SwitchDefaults.IconSize)
                            )
                        }
                    )
                },
                modifier = Modifier.clickable { playbackManager.updateVisualizerReflection(!isReflection) }
            )

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            ListItem(
                headlineContent = { Text(stringResource(R.string.visualizer_auto_cycle)) },
                supportingContent = { Text(stringResource(R.string.visualizer_auto_cycle_desc)) },
                trailingContent = {
                    BouncySwitch(
                        checked = isAutoCycle,
                        onCheckedChange = { enabled -> playbackManager.updateVisualizerAutoCycle(enabled) },
                        thumbContent = {
                            Icon(
                                imageVector = if (isAutoCycle) Icons.Default.Check else Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(SwitchDefaults.IconSize)
                            )
                        }
                    )
                },
                modifier = Modifier.clickable { playbackManager.updateVisualizerAutoCycle(!isAutoCycle) }
            )

            AnimatedVisibility(visible = isAutoCycle) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.visualizer_random_cycle)) },
                    supportingContent = { Text(stringResource(R.string.visualizer_random_cycle_desc)) },
                    trailingContent = {
                        BouncySwitch(
                            checked = isRandomCycle,
                            onCheckedChange = { enabled -> playbackManager.updateVisualizerRandomCycle(enabled) },
                            thumbContent = {
                                Icon(
                                    imageVector = if (isRandomCycle) Icons.Default.Check else Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    },
                    modifier = Modifier.clickable { playbackManager.updateVisualizerRandomCycle(!isRandomCycle) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditSongBottomSheet(
    song: Song,
    onDismiss: () -> Unit,
    onRestore: () -> Unit,
    onSave: (title: String, artist: String, album: String, genre: String, coverUri: Uri?) -> Unit
) {
    var title by remember { mutableStateOf(song.title) }
    var artist by remember { mutableStateOf(song.artist) }
    var album by remember { mutableStateOf(song.album) }
    var genre by remember { mutableStateOf(song.genre ?: "") }
    var selectedCoverUri by remember { mutableStateOf<Uri?>(null) }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> selectedCoverUri = uri }
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() },
        modifier = Modifier.imePadding() // Fix keyboard compression
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp)
                .verticalScroll(rememberScrollState()), // Fix keyboard compression
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.edit_information),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                
                IconButton(onClick = {
                    onRestore()
                }) {
                    Icon(
                        Icons.Default.Refresh, 
                        contentDescription = stringResource(R.string.cd_restore),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // Cover with Circular Edit Button
            Box(
                modifier = Modifier
                    .size(160.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = selectedCoverUri ?: song.coverUrl ?: song.albumArtUri,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                
                Surface(
                    onClick = { 
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(48.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f),
                    tonalElevation = 4.dp
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = stringResource(R.string.cd_change_cover),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.edit_title)) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                singleLine = true
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = artist,
                onValueChange = { artist = it },
                label = { Text(stringResource(R.string.edit_artist)) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                singleLine = true
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = album,
                onValueChange = { album = it },
                label = { Text(stringResource(R.string.edit_album)) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                singleLine = true
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = genre,
                onValueChange = { genre = it },
                label = { Text(stringResource(R.string.edit_genre)) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                singleLine = true
            )

            Spacer(modifier = Modifier.height(32.dp))

            Button(
                onClick = { onSave(title, artist, album, genre, selectedCoverUri) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Save, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.save_changes))
            }
        }
    }
}

/**
 * Sleep timer: stop after a set time or after a number of songs, optionally letting the current
 * song finish and fading the volume out. While a timer is running the dialog shows its status
 * and lets the person cancel it.
 */
@Composable
fun SleepTimerDialog(
    playbackManager: PlaybackManager,
    onDismiss: () -> Unit
) {
    val sleepState = playbackManager.sleepState
    val isActive = sleepState != SleepState.OFF

    // Setup form (only shown while no timer is running)
    var byTracks by remember { mutableStateOf(false) }
    var selectedMinutes by remember { mutableStateOf(30) }
    var selectedTracks by remember { mutableStateOf(2) }

    val minUnit = stringResource(R.string.timer_minutes_unit)

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .widthIn(max = 380.dp),
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        icon = {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(52.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Bedtime,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        },
        title = {
            Text(
                text = stringResource(R.string.option_timer),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (isActive) {
                    SleepTimerStatus(playbackManager)
                } else {
                    // Mode: after a set time / after a number of songs
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 16.dp)
                    ) {
                        FilterChip(
                            selected = !byTracks,
                            onClick = { byTracks = false },
                            label = { Text(stringResource(R.string.sleep_mode_time)) },
                            shape = RoundedCornerShape(12.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                containerColor = MaterialTheme.colorScheme.surfaceContainer
                            )
                        )
                        FilterChip(
                            selected = byTracks,
                            onClick = { byTracks = true },
                            label = { Text(stringResource(R.string.sleep_mode_songs)) },
                            shape = RoundedCornerShape(12.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                containerColor = MaterialTheme.colorScheme.surfaceContainer
                            )
                        )
                    }

                    if (byTracks) {
                        SleepAmountPicker(
                            value = selectedTracks,
                            onValueChange = { selectedTracks = it },
                            min = 1,
                            max = MAX_SLEEP_TRACKS,
                            step = 1,
                            presets = listOf(1, 2, 3, 5, 10, 15, 20),
                            badgeText = if (selectedTracks == 1) stringResource(R.string.sleep_end_of_song)
                            else stringResource(R.string.sleep_songs_value, selectedTracks),
                            presetLabel = { it.toString() },
                            decreaseDescription = stringResource(R.string.cd_sleep_songs_decrease),
                            increaseDescription = stringResource(R.string.cd_sleep_songs_increase)
                        )
                    } else {
                        SleepAmountPicker(
                            value = selectedMinutes,
                            onValueChange = { selectedMinutes = it },
                            min = 5,
                            max = 180,
                            step = 5,
                            presets = listOf(15, 30, 45, 60, 90, 120),
                            badgeText = formatSleepMinutes(selectedMinutes, minUnit),
                            presetLabel = { "${it}m" },
                            decreaseDescription = stringResource(R.string.cd_timer_decrease),
                            increaseDescription = stringResource(R.string.cd_timer_increase)
                        )
                    }
                }

                // These two only matter for the time-based timer (a song-count timer always
                // stops at the end of a song, so there is nothing to wait for or to fade).
                val showTimeOptions = if (isActive) sleepState == SleepState.COUNTDOWN else !byTracks
                if (showTimeOptions) {
                    Spacer(modifier = Modifier.height(16.dp))
                    SleepOptionRow(
                        title = stringResource(R.string.sleep_wait_for_song_end),
                        description = stringResource(R.string.sleep_wait_for_song_end_desc),
                        checked = playbackManager.sleepWaitForTrackEnd,
                        onCheckedChange = { playbackManager.updateSleepWaitForTrackEnd(it) }
                    )
                    SleepOptionRow(
                        title = stringResource(R.string.sleep_fade_out),
                        description = stringResource(R.string.sleep_fade_out_desc),
                        checked = playbackManager.sleepFadeOut,
                        onCheckedChange = { playbackManager.updateSleepFadeOut(it) }
                    )
                }
            }
        },
        confirmButton = {
            if (isActive) {
                Button(
                    onClick = {
                        playbackManager.cancelSleepTimer()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                ) {
                    Text(
                        text = stringResource(R.string.sleep_cancel_timer),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            } else {
                Button(
                    onClick = {
                        if (byTracks) playbackManager.startSleepAfterTracks(selectedTracks)
                        else playbackManager.startSleepTimer(selectedMinutes)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text(
                        text = stringResource(R.string.timer_set),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(stringResource(if (isActive) R.string.cd_close else R.string.cancel))
            }
        }
    )
}

/** What the running timer is doing right now: time left, songs left, or waiting for the song. */
@Composable
private fun SleepTimerStatus(playbackManager: PlaybackManager) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when (playbackManager.sleepState) {
                SleepState.COUNTDOWN -> {
                    Text(
                        text = stringResource(R.string.sleep_time_left),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = formatSleepRemaining(playbackManager.sleepRemainingMs),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    val total = playbackManager.sleepTotalMs
                    val progress = if (total > 0L) {
                        (playbackManager.sleepRemainingMs.toFloat() / total).coerceIn(0f, 1f)
                    } else 0f
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp)
                            .clip(RoundedCornerShape(50))
                    )
                }
                SleepState.TRACKS -> {
                    if (playbackManager.sleepTracksRemaining <= 1) {
                        Text(
                            text = stringResource(R.string.sleep_end_of_song),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.sleep_songs_left),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = playbackManager.sleepTracksRemaining.toString(),
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                SleepState.WAITING_FOR_TRACK_END -> {
                    Icon(
                        imageVector = Icons.Default.HourglassTop,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.sleep_waiting_for_song_end),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                }
                SleepState.OFF -> Unit
            }
        }
    }
}

/** Value badge + quick presets + stepper/slider, shared by the "minutes" and "songs" pickers. */
@Composable
private fun SleepAmountPicker(
    value: Int,
    onValueChange: (Int) -> Unit,
    min: Int,
    max: Int,
    step: Int,
    presets: List<Int>,
    badgeText: String,
    presetLabel: (Int) -> String,
    decreaseDescription: String,
    increaseDescription: String
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
            modifier = Modifier.padding(bottom = 16.dp)
        ) {
            Text(
                text = badgeText,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
            )
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(presets) { preset ->
                val isSelected = value == preset
                FilterChip(
                    selected = isSelected,
                    onClick = { onValueChange(preset) },
                    label = {
                        Text(
                            text = presetLabel(preset),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            FilledTonalIconButton(
                onClick = { onValueChange((value - step).coerceAtLeast(min)) },
                enabled = value > min,
                modifier = Modifier.size(44.dp),
                shape = CircleShape
            ) {
                Icon(Icons.Default.Remove, contentDescription = decreaseDescription)
            }

            Slider(
                value = value.toFloat(),
                onValueChange = { raw ->
                    onValueChange((((raw - min) / step).roundToInt() * step + min).coerceIn(min, max))
                },
                valueRange = min.toFloat()..max.toFloat(),
                steps = ((max - min) / step - 1).coerceAtLeast(0),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            )

            FilledTonalIconButton(
                onClick = { onValueChange((value + step).coerceAtMost(max)) },
                enabled = value < max,
                modifier = Modifier.size(44.dp),
                shape = CircleShape
            ) {
                Icon(Icons.Default.Add, contentDescription = increaseDescription)
            }
        }
    }
}

/** A titled description with a switch on the end; the whole row is tappable. */
@Composable
private fun SleepOptionRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        BouncySwitch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled
        )
    }
}
