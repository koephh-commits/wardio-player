package com.mwmods.wardio.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.mwmods.wardio.R
import com.mwmods.wardio.tools.PlaybackManager
import com.mwmods.wardio.tools.SettingsManager
import com.mwmods.wardio.tools.Song
import com.mwmods.wardio.ui.utils.formatDuration
import com.mwmods.wardio.ui.utils.formatDurationCompact
import com.mwmods.wardio.ui.utils.formatLongDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.PI

@Composable
fun ResponsiveText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    targetTextSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    maxLines: Int = 1
) {
    var textSize by remember(text) { mutableStateOf(targetTextSize) }
    var readyToDraw by remember(text) { mutableStateOf(false) }

    Text(
        text = text,
        modifier = modifier.drawWithContent {
            if (readyToDraw) drawContent()
        },
        color = color,
        fontWeight = fontWeight,
        fontSize = textSize,
        maxLines = maxLines,
        overflow = TextOverflow.Clip,
        onTextLayout = { textLayoutResult ->
            if (textLayoutResult.hasVisualOverflow && textSize.value > 10f) {
                textSize = (textSize.value * 0.9f).sp
            } else {
                readyToDraw = true
            }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongItem(
    song: Song,
    currentlyPlaying: Boolean,
    isPlaying: Boolean = false,
    isFirst: Boolean = false,
    isLast: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onOptionsClick: (() -> Unit)? = null,
    onFavoriteClick: ((Song) -> Unit)? = null
) {
    val context = LocalContext.current
    val settingsManager = remember { SettingsManager.getInstance(context) }

    val infiniteTransition = rememberInfiniteTransition(label = "PlayingIndicatorRotation")
    val rotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(4000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "LogoRotation"
    )

    val shape = if (isFirst && isLast) {
        RoundedCornerShape(28.dp)
    } else if (isFirst) {
        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
    } else if (isLast) {
        RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 28.dp, bottomEnd = 28.dp)
    } else {
        RoundedCornerShape(4.dp)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 1.dp)
            .clip(shape)
            .clickable(onClick = onClick ?: {}),
        shape = shape,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (song.isHiFi) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                "HI-FI",
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        song.title,
                        maxLines = 1,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f, fill = false).basicMarquee(),
                        color = if (currentlyPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            supportingContent = {
                if (settingsManager.isBitrateOnList && (song.bitrate != null || song.format.isNotEmpty())) {
                    Column {
                    Text(
                        "${formatDuration(song.duration)} • ${song.artist}",
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (currentlyPlaying) MaterialTheme.colorScheme.primary.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val bitrateText = if (song.bitrate != null) "${song.format} | ${song.bitrate / 1000}kbps" else song.format
                    Text(
                        bitrateText,
                        maxLines = 1,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                    }
                } else {
                    Text(
                        "${formatDuration(song.duration)} • ${song.artist}",
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (currentlyPlaying) MaterialTheme.colorScheme.primary.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            leadingContent = {
                Box(contentAlignment = Alignment.Center) {
                    SongCoverImage(
                        coverUrl = song.coverUrl ?: song.uri,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        shape = MaterialTheme.shapes.medium
                    )
                    if (currentlyPlaying) {
                        Box(
                            modifier = Modifier.size(60.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_logo_diamonds),
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.8f),
                                modifier = Modifier
                                    .size(60.dp)
                                    .then(if (isPlaying) Modifier.rotate(rotation) else Modifier)
                            )
                            Icon(
                                imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onFavoriteClick?.invoke(song) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (song.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = stringResource(R.string.option_favorite),
                            tint = if (song.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onOptionsClick ?: {}) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                            modifier = Modifier.size(32.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.MoreVert,
                                    contentDescription = stringResource(R.string.player_options),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        )
    }
}

@Composable
fun AlbumsListHeader(
    albumCount: Int,
    viewStyle: Int,
    onToggleViewStyle: () -> Unit,
    isAlbumView: Boolean,
    onToggleAlbumView: (() -> Unit)? = null,
    title: String? = null,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    val displayTitle = title ?: if (isAlbumView) stringResource(R.string.tab_albums_real) else stringResource(R.string.tab_artists)
    val displayIcon = icon ?: if (isAlbumView) Icons.Default.Album else Icons.Default.Person

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                onClick = { onToggleAlbumView?.invoke() },
                enabled = onToggleAlbumView != null,
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        displayIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = albumCount.toString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onToggleAlbumView != null) {
                Surface(
                    onClick = onToggleAlbumView,
                    shape = CircleShape,
                    color = if (isAlbumView) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            if (isAlbumView) Icons.Default.Person else Icons.Default.Album,
                            contentDescription = null,
                            tint = if (isAlbumView) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Surface(
                onClick = onToggleViewStyle,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        if (viewStyle == 0) Icons.Default.ViewCarousel else Icons.Default.GridView,
                        contentDescription = stringResource(R.string.cd_toggle_view),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun SongsListHeader(
    songs: List<Song>,
    isShuffleActive: Boolean,
    isCurrentListPlaying: Boolean,
    isSortActive: Boolean,
    onSortClick: () -> Unit,
    onPlayClick: () -> Unit,
    onShuffleClick: () -> Unit,
    modifier: Modifier = Modifier,
    folderName: String = ""
) {
    val context = LocalContext.current
    val playbackManager = remember { PlaybackManager.getInstance(context) }
    val isPlaying = playbackManager.isPlaying

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (folderName == "FAVORITES") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Favorite,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = stringResource(R.string.tab_favorites),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val totalDuration = songs.sumOf { it.duration }
                    Text(
                        text = "${songs.size} · ${formatDurationCompact(totalDuration)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else if (folderName == "ALL") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = stringResource(R.string.tab_all),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val totalDuration = songs.sumOf { it.duration }
                    Text(
                        text = "${songs.size} · ${formatDurationCompact(totalDuration)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            Column(horizontalAlignment = Alignment.Start) {
                val totalDuration = songs.sumOf { it.duration }
                Text(
                    text = formatLongDuration(totalDuration),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.MusicNote,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    val songsLabel = if (songs.size == 1) stringResource(R.string.song_singular) else stringResource(R.string.song_plural)
                    Text(
                        text = "${songs.size} $songsLabel",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                onClick = onSortClick,
                shape = CircleShape,
                color = if (isSortActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isSortActive) Icons.Default.Schedule else Icons.Default.SortByAlpha,
                        contentDescription = null,
                        tint = if (isSortActive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onShuffleClick,
                    shape = RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp, topEnd = 4.dp, bottomEnd = 4.dp),
                    color = if (isShuffleActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = null,
                            tint = if (isShuffleActive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Surface(
                    onClick = onPlayClick,
                    shape = RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 22.dp, bottomEnd = 22.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isCurrentListPlaying && isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FolderFilterContent(
    allFolders: List<String>,
    hiddenFolders: MutableState<Set<String>>,
    selectedFolder: String,
    onSelectedFolderChange: (String) -> Unit
) {
    val context = LocalContext.current
    val settingsManager = SettingsManager.getInstance(context)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 32.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            stringResource(R.string.filter_folders),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 16.dp)
        )

        allFolders.forEachIndexed { index, folder ->
            val isHidden = hiddenFolders.value.contains(folder)
            val isFirst = index == 0
            val isLast = index == allFolders.lastIndex
            val shape = when {
                allFolders.size == 1 -> RoundedCornerShape(28.dp)
                isFirst -> RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
                isLast -> RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 28.dp, bottomEnd = 28.dp)
                else -> RoundedCornerShape(4.dp)
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 1.dp),
                shape = shape,
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
            ) {
                ListItem(
                    headlineContent = { Text(folder) },
                    trailingContent = {
                        BouncySwitch(
                            checked = !isHidden,
                            onCheckedChange = { isVisible ->
                                val newHidden = hiddenFolders.value.toMutableSet()
                                if (isVisible) newHidden.remove(folder) else newHidden.add(folder)
                                hiddenFolders.value = newHidden
                                settingsManager.hiddenFolders = newHidden

                                // If we hidden current selected folder, reset to "Todo"
                                if (!isVisible && selectedFolder == folder) {
                                    onSelectedFolderChange("ALL")
                                }
                            },
                            thumbContent = {
                                Icon(
                                    imageVector = if (!isHidden) Icons.Default.Check else Icons.Default.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            }
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                )
            }
        }
    }
}

@Composable
fun WaveformVisualizer(
    modifier: Modifier = Modifier,
    magnitudes: FloatArray,
    color: Color = MaterialTheme.colorScheme.primary,
    style: Int = 0,
    mirror: Boolean = false,
    reflection: Boolean = false
) {
    if (!reflection) {
        WaveformMirrorContent(modifier, magnitudes, color, style, mirror)
        return
    }
    // Vertical reflection (water-like): the effect fills the top share of the strip and a faded,
    // upside-down copy of it is drawn below its baseline. The same content is drawn twice from a
    // single composition, so effects with random positions (bubbles, stars, confetti) match
    // exactly. The caller's modifier must give the strip a fixed height.
    Box(
        modifier = modifier
            // Offscreen so the fade (DstIn) below only touches the reflection, not what's behind.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val baseline = size.height * REFLECTION_EFFECT_SHARE
                // Flip around the baseline AND squash by reflectH/effectH, so the WHOLE effect fits in
                // the reflection area. A plain 1:1 flip only showed the slice nearest the baseline, so
                // effects that rise high (or are centred) left the reflection empty.
                val squash = (size.height - baseline) / baseline
                clipRect(top = baseline) {
                    scale(scaleX = 1f, scaleY = -squash, pivot = Offset(0f, baseline)) {
                        this@drawWithContent.drawContent()
                    }
                }
                // Fade from 60% at the baseline to 25% at the bottom (not to 0): the tops of tall
                // effects land at the far end of the reflection and must stay visible.
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.6f),
                        1f to Color.Black.copy(alpha = 0.25f),
                        startY = baseline,
                        endY = size.height
                    ),
                    topLeft = Offset(0f, baseline),
                    size = androidx.compose.ui.geometry.Size(size.width, size.height - baseline),
                    blendMode = BlendMode.DstIn
                )
            }
    ) {
        WaveformMirrorContent(
            Modifier.fillMaxWidth().fillMaxHeight(REFLECTION_EFFECT_SHARE),
            magnitudes, color, style, mirror
        )
    }
}

/** Share of the strip height taken by the effect itself when the reflection is on (rest = reflection). */
const val REFLECTION_EFFECT_SHARE = 0.7f

@Composable
private fun WaveformMirrorContent(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color,
    style: Int,
    mirror: Boolean
) {
    if (!mirror) {
        WaveformStyleContent(modifier, magnitudes, color, style)
        return
    }
    // Mirror reflection: the strip is split in two halves that are mirror images of each other,
    // with the low frequencies meeting in the middle. The left half gets the spectrum reversed,
    // the right half the normal order, so the shape joins seamlessly at the centre.
    val reversed = remember(magnitudes) { magnitudes.reversedArray() }
    Row(modifier = modifier) {
        WaveformStyleContent(Modifier.weight(1f).fillMaxHeight(), reversed, color, style)
        WaveformStyleContent(Modifier.weight(1f).fillMaxHeight(), magnitudes, color, style)
    }
}

@Composable
private fun WaveformStyleContent(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color,
    style: Int
) {
    when (style) {
        1 -> MirroredBarsVisualizer(modifier, magnitudes, color)
        2 -> WaveLineVisualizer(modifier, magnitudes, color)
        3 -> DotsVisualizer(modifier, magnitudes, color)
        4 -> CircleBarsVisualizer(modifier, magnitudes, color)
        5 -> CircleWaveVisualizer(modifier, magnitudes, color)
        6 -> RgbWaveVisualizer(modifier, magnitudes)
        7 -> PolygonVisualizer(modifier, magnitudes, color)
        8 -> FlatSegmentsVisualizer(modifier, magnitudes, color)
        9 -> AnalogLineVisualizer(modifier, magnitudes, color)
        10 -> RippleVisualizer(modifier, magnitudes, color)
        11 -> BubblesVisualizer(modifier, magnitudes, color)
        12 -> StarfieldVisualizer(modifier, magnitudes, color)
        13 -> VortexVisualizer(modifier, magnitudes, color)
        14 -> NeonGridVisualizer(modifier, magnitudes, color)
        15 -> SyncSquaresVisualizer(modifier, magnitudes, color)
        16 -> PulsarVisualizer(modifier, magnitudes, color)
        17 -> ConfettiBurstVisualizer(modifier, magnitudes, color)
        18 -> FreqSpiralVisualizer(modifier, magnitudes, color)
        19 -> SmokeWavesVisualizer(modifier, magnitudes, color)
        20 -> RainbowVisualizer(modifier, magnitudes)
        21 -> LedMeterVisualizer(modifier, magnitudes, color)
        22 -> AuroraVisualizer(modifier, magnitudes, color)
        23 -> HeartbeatVisualizer(modifier, magnitudes, color)
        24 -> SkylineVisualizer(modifier, magnitudes, color)
        25 -> RainVisualizer(modifier, magnitudes, color)
        26 -> WaterfallVisualizer(modifier, magnitudes, color)
        27 -> PianoVisualizer(modifier, magnitudes, color)
        28 -> FlowWavesVisualizer(modifier, magnitudes, color)
        29 -> SpotlightsVisualizer(modifier, magnitudes, color)
        else -> BarsVisualizer(modifier, magnitudes, color)
    }
}

/** Average level (0..1) of one of [bands] equal slices of the frequency data. */
private fun bandAverage(magnitudes: FloatArray, band: Int, bands: Int): Float {
    if (magnitudes.isEmpty()) return 0f
    val start = (band * magnitudes.size / bands).coerceIn(0, magnitudes.size - 1)
    val end = ((band + 1) * magnitudes.size / bands).coerceIn(start + 1, magnitudes.size)
    var sum = 0f
    for (i in start until end) sum += magnitudes[i]
    return (sum / (end - start)).coerceIn(0f, 1f)
}

@Composable
private fun BarsVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        magnitudes.forEach { magnitude ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(magnitude.coerceIn(0f, 1f))
                    .background(color, RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
            )
        }
    }
}

@Composable
private fun MirroredBarsVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        magnitudes.forEach { magnitude ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight((magnitude.coerceIn(0f, 1f) * 0.9f).coerceAtLeast(0.06f))
                    .background(color, RoundedCornerShape(3.dp))
            )
        }
    }
}

@Composable
private fun WaveLineVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val stepX = size.width / (magnitudes.size - 1).coerceAtLeast(1)
        val midY = size.height / 2f
        val path = Path()
        magnitudes.forEachIndexed { index, magnitude ->
            val x = index * stepX
            val y = midY - (magnitude.coerceIn(0f, 1f) * midY)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(
                width = 5f,
                cap = StrokeCap.Round,
                pathEffect = PathEffect.cornerPathEffect(24f)
            )
        )
    }
}

@Composable
private fun DotsVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        magnitudes.forEach { magnitude ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.BottomCenter
            ) {
                val dotCount = 5
                Column(
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.Bottom),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    val litDots = (magnitude.coerceIn(0f, 1f) * dotCount).roundToInt().coerceIn(0, dotCount)
                    for (i in dotCount downTo 1) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(
                                    color = if (i <= litDots) color else color.copy(alpha = 0.15f),
                                    shape = CircleShape
                                )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CircleBarsVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // "Lollipop" bars: a thin stem from the baseline topped by a round head that rides up with
    // the level. The old radial version drew one small ring in the middle of the strip; this one
    // uses the whole width like the other styles.
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val count = magnitudes.size
        val slot = size.width / count
        val headRadius = (slot * 0.36f).coerceIn(2.dp.toPx(), 5.dp.toPx())
        val stemWidth = (headRadius * 0.55f).coerceAtLeast(1.5.dp.toPx())
        val travel = (size.height - headRadius * 2f).coerceAtLeast(1f)
        magnitudes.forEachIndexed { index, magnitude ->
            val level = magnitude.coerceIn(0f, 1f)
            val x = slot * index + slot / 2f
            val headY = size.height - headRadius - travel * level
            drawLine(
                color = color.copy(alpha = 0.55f),
                start = Offset(x, size.height),
                end = Offset(x, headY),
                strokeWidth = stemWidth,
                cap = StrokeCap.Round
            )
            drawCircle(
                color = color,
                radius = headRadius * (0.85f + 0.3f * level),
                center = Offset(x, headY)
            )
        }
    }
}

@Composable
private fun CircleWaveVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Symmetric waveform envelope: a smooth filled shape mirrored around the centre line and
    // stretched over the full width (replaces the old closed-loop circle).
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.size < 3) return@Canvas
        val count = magnitudes.size
        val stepX = size.width / (count - 1)
        val midY = size.height / 2f
        val amp = size.height * 0.46f
        fun level(i: Int): Float {
            val a = magnitudes[(i - 1).coerceAtLeast(0)]
            val b = magnitudes[i]
            val c = magnitudes[(i + 1).coerceAtMost(count - 1)]
            return ((a + 2f * b + c) / 4f).coerceIn(0f, 1f)
        }
        val path = Path()
        path.moveTo(0f, midY - amp * level(0))
        for (i in 1 until count) path.lineTo(i * stepX, midY - amp * level(i))
        for (i in count - 1 downTo 0) path.lineTo(i * stepX, midY + amp * level(i))
        path.close()
        drawPath(path = path, color = color.copy(alpha = 0.28f))
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.cornerPathEffect(14f))
        )
        drawLine(
            color = color.copy(alpha = 0.5f),
            start = Offset(0f, midY),
            end = Offset(size.width, midY),
            strokeWidth = 1.dp.toPx()
        )
    }
}

@Composable
private fun RgbWaveVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray
) {
    // Adapted from NextVisualizer's FftWaveRgb: three overlapping waves in additive colors.
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val colors = listOf(Color.Red, Color.Green, Color.Blue)
        val stepX = size.width / (magnitudes.size - 1).coerceAtLeast(1)
        val midY = size.height / 2f
        colors.forEachIndexed { colorIndex, waveColor ->
            val phaseShift = colorIndex * 4
            val path = Path()
            magnitudes.forEachIndexed { index, magnitude ->
                val shiftedIndex = (index + phaseShift).coerceAtMost(magnitudes.size - 1)
                val x = index * stepX
                val y = midY - (magnitudes[shiftedIndex].coerceIn(0f, 1f) * midY * 0.85f)
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = waveColor.copy(alpha = 0.7f),
                style = Stroke(width = 4f, cap = StrokeCap.Round)
            )
        }
    }
}

@Composable
private fun PolygonVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Adapted from NextVisualizer's FftPoly: a filled polygon outline driven by magnitudes.
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.size < 3) return@Canvas
        val stepX = size.width / (magnitudes.size - 1).coerceAtLeast(1)
        val baseY = size.height
        val path = Path()
        path.moveTo(0f, baseY)
        magnitudes.forEachIndexed { index, magnitude ->
            val x = index * stepX
            val y = baseY - (magnitude.coerceIn(0f, 1f) * baseY)
            path.lineTo(x, y)
        }
        path.lineTo(size.width, baseY)
        path.close()
        drawPath(path = path, color = color.copy(alpha = 0.25f))
        drawPath(path = path, color = color, style = Stroke(width = 3f))
    }
}

@Composable
private fun FlatSegmentsVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Adapted from NextVisualizer's FlatWave: chunky low-resolution segmented blocks.
    val segmentCount = 16
    val step = (magnitudes.size / segmentCount).coerceAtLeast(1)
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in 0 until segmentCount) {
            val start = (i * step).coerceAtMost(magnitudes.size - 1)
            val end = ((i + 1) * step).coerceAtMost(magnitudes.size)
            val avg = if (end > start) {
                magnitudes.slice(start until end).average().toFloat()
            } else 0f
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight((avg.coerceIn(0f, 1f) * 0.85f).coerceAtLeast(0.08f))
                    .background(color, RoundedCornerShape(4.dp))
            )
        }
    }
}

@Composable
private fun AnalogLineVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Adapted from NextVisualizer's FftAnalog: a smooth oscilloscope-style stroked curve.
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.size < 2) return@Canvas
        val stepX = size.width / (magnitudes.size - 1)
        val midY = size.height / 2f
        val path = Path()
        magnitudes.forEachIndexed { index, magnitude ->
            val x = index * stepX
            val signedMagnitude = if (index % 2 == 0) magnitude else -magnitude
            val y = midY + (signedMagnitude.coerceIn(-1f, 1f) * midY * 0.9f)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = 2.5f, cap = StrokeCap.Round, pathEffect = PathEffect.cornerPathEffect(16f))
        )
    }
}

@Composable
private fun RippleVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Concentric ripples stretched into ellipses so they spread across the full width instead of
    // staying a small circle in the centre of the strip.
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val center = Offset(size.width / 2f, size.height / 2f)
        val avgMagnitude = magnitudes.average().toFloat().coerceIn(0f, 1f)
        val ringCount = 5
        for (ring in 0 until ringCount) {
            val ringProgress = ring.toFloat() / ringCount
            val scale = (ringProgress + avgMagnitude * (1f - ringProgress) * 0.6f + 0.06f).coerceIn(0.05f, 1f)
            val rx = size.width / 2f * scale
            val ry = size.height / 2f * scale
            val alpha = ((1f - ringProgress) * (0.3f + avgMagnitude * 0.6f)).coerceIn(0.05f, 1f)
            drawOval(
                color = color.copy(alpha = alpha),
                topLeft = Offset(center.x - rx, center.y - ry),
                size = androidx.compose.ui.geometry.Size(rx * 2f, ry * 2f),
                style = Stroke(width = 2.dp.toPx())
            )
        }
    }
}

@Composable
private fun BubblesVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Translucent soap bubbles spread across the strip. Every bubble follows the frequency band
    // underneath it: it swells and floats up with the level, and a glossy highlight makes it read
    // as a bubble rather than a plain circle. Replaces the old elliptical shock ring.
    val bubbleCount = 22
    val seeds = remember {
        List(bubbleCount) {
            Triple(
                kotlin.random.Random.nextFloat(),
                kotlin.random.Random.nextFloat(),
                kotlin.random.Random.nextFloat()
            )
        }
    }
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val minRadius = 3.dp.toPx()
        val maxRadius = (size.height * 0.30f).coerceAtLeast(minRadius)
        val rim = 1.5.dp.toPx()
        seeds.forEachIndexed { index, (jitterSeed, sizeSeed, liftSeed) ->
            // Evenly spread slots with a little random jitter so the row does not look like a grid.
            val xNorm = ((index + 0.5f) / bubbleCount + (jitterSeed - 0.5f) / bubbleCount).coerceIn(0f, 1f)
            val band = (xNorm * (magnitudes.size - 1)).toInt().coerceIn(0, magnitudes.size - 1)
            val level = magnitudes[band].coerceIn(0f, 1f)

            val radius = minRadius +
                (maxRadius - minRadius) * (0.35f + 0.65f * sizeSeed) * (0.35f + 0.65f * level)
            val edge = radius + rim
            val x = edge + xNorm * (size.width - 2f * edge).coerceAtLeast(0f)
            val lift = (liftSeed * 0.25f + level * 0.75f).coerceIn(0f, 1f)
            val y = edge + (1f - lift) * (size.height - 2f * edge).coerceAtLeast(0f)
            val center = Offset(x, y)

            drawCircle(color = color.copy(alpha = 0.08f + 0.20f * level), radius = radius, center = center)
            drawCircle(
                color = color.copy(alpha = 0.30f + 0.65f * level),
                radius = radius,
                center = center,
                style = Stroke(width = rim)
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.25f + 0.45f * level),
                radius = radius * 0.16f,
                center = Offset(x - radius * 0.38f, y - radius * 0.38f)
            )
        }
    }
}

@Composable
private fun StarfieldVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Inspired by Wardio's "starfield" effect: a fixed field of dots whose brightness reacts to nearby frequency bands.
    val starCount = 60
    val stars = remember {
        List(starCount) { Pair(kotlin.random.Random.nextFloat(), kotlin.random.Random.nextFloat()) }
    }
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        stars.forEachIndexed { index, (nx, ny) ->
            val magnitude = magnitudes[index % magnitudes.size].coerceIn(0f, 1f)
            val radius = 1.5f + magnitude * 4f
            drawCircle(
                color = color.copy(alpha = (0.3f + magnitude * 0.7f).coerceIn(0f, 1f)),
                radius = radius,
                center = Offset(nx * size.width, ny * size.height)
            )
        }
    }
}

@Composable
private fun VortexVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Double helix: two intertwined strands of dots running across the strip, swelling with the
    // level of each band (replaces the small centred spiral).
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.size < 2) return@Canvas
        val count = magnitudes.size
        val midY = size.height / 2f
        val maxAmp = size.height * 0.42f
        val turns = 3.0
        for (i in 0 until count) {
            val t = i.toFloat() / (count - 1)
            val level = magnitudes[i].coerceIn(0f, 1f)
            val x = (t * size.width).coerceIn(4.dp.toPx(), size.width - 4.dp.toPx())
            val wave = sin(t * turns * 2 * PI).toFloat()
            val amp = maxAmp * (0.3f + 0.7f * level)
            val y1 = midY + amp * wave
            val y2 = midY - amp * wave
            if (i % 2 == 0) {
                drawLine(
                    color = color.copy(alpha = 0.12f + 0.12f * level),
                    start = Offset(x, y1),
                    end = Offset(x, y2),
                    strokeWidth = 1.dp.toPx()
                )
            }
            val radius = (1.5f + 2.5f * level).dp.toPx()
            drawCircle(color = color.copy(alpha = 0.35f + 0.65f * level), radius = radius, center = Offset(x, y1))
            drawCircle(color = color.copy(alpha = 0.25f + 0.55f * level), radius = radius * 0.85f, center = Offset(x, y2))
        }
    }
}

@Composable
private fun NeonGridVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Inspired by Wardio's "neon-grid" effect: a grid of cells that light up according to frequency intensity.
    val columns = 12
    val rows = 6
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val cellW = size.width / columns
        val cellH = size.height / rows
        for (col in 0 until columns) {
            val magnitude = magnitudes[(col * magnitudes.size / columns).coerceIn(0, magnitudes.size - 1)].coerceIn(0f, 1f)
            val litRows = (magnitude * rows).roundToInt().coerceIn(0, rows)
            for (row in 0 until rows) {
                val isLit = row >= rows - litRows
                val alpha = if (isLit) (0.3f + (litRows - (rows - row)).coerceAtLeast(0) * 0.15f).coerceAtMost(1f) else 0.06f
                drawRect(
                    color = color.copy(alpha = alpha),
                    topLeft = Offset(col * cellW + 2f, row * cellH + 2f),
                    size = androidx.compose.ui.geometry.Size(cellW - 4f, cellH - 4f)
                )
            }
        }
    }
}

@Composable
private fun SyncSquaresVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // A row of rounded squares that breathe together with their frequency band (replaces the
    // concentric squares that only used a small area in the centre).
    val cells = 12
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val slot = size.width / cells
        val maxSide = minOf(slot * 0.82f, size.height * 0.92f)
        for (cell in 0 until cells) {
            val level = bandAverage(magnitudes, cell, cells)
            val side = maxSide * (0.3f + 0.7f * level)
            val topLeft = Offset(slot * cell + (slot - side) / 2f, (size.height - side) / 2f)
            val squareSize = androidx.compose.ui.geometry.Size(side, side)
            val corner = androidx.compose.ui.geometry.CornerRadius(side * 0.22f, side * 0.22f)
            drawRoundRect(
                color = color.copy(alpha = 0.10f + 0.30f * level),
                topLeft = topLeft,
                size = squareSize,
                cornerRadius = corner
            )
            drawRoundRect(
                color = color.copy(alpha = 0.45f + 0.55f * level),
                topLeft = topLeft,
                size = squareSize,
                cornerRadius = corner,
                style = Stroke(width = 2.dp.toPx())
            )
        }
    }
}

@Composable
private fun PulsarVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // A bright core at the bottom centre with spokes fanning out over the whole strip (an upward
    // half-ellipse), so the effect spans the full width instead of a tiny star in the middle.
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val origin = Offset(size.width / 2f, size.height)
        val avgMagnitude = magnitudes.average().toFloat().coerceIn(0f, 1f)
        val spokeCount = 33
        val reachX = size.width / 2f - 4.dp.toPx()
        val reachY = size.height - 2.dp.toPx()
        val coreRadius = size.height * 0.10f * (1f + avgMagnitude)
        for (i in 0 until spokeCount) {
            val fraction = i.toFloat() / (spokeCount - 1)
            val level = magnitudes[(fraction * (magnitudes.size - 1)).toInt().coerceIn(0, magnitudes.size - 1)].coerceIn(0f, 1f)
            val angle = PI * (1.0 + fraction)
            val reach = 0.25f + 0.75f * level
            val end = Offset(
                origin.x + (reachX * reach * cos(angle)).toFloat(),
                origin.y + (reachY * reach * sin(angle)).toFloat()
            )
            drawLine(
                color = color.copy(alpha = 0.25f + 0.75f * level),
                start = origin,
                end = end,
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawCircle(color = color.copy(alpha = 0.4f + 0.6f * level), radius = 1.5.dp.toPx() + 1.5.dp.toPx() * level, center = end)
        }
        drawCircle(color = color.copy(alpha = 0.25f), radius = coreRadius * 1.9f, center = origin)
        drawCircle(color = color, radius = coreRadius, center = origin)
    }
}

@Composable
private fun ConfettiBurstVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Confetti scattered across the whole strip: each piece lifts off the baseline with the level
    // of the band above it (replaces the small burst around the centre).
    val particleCount = 64
    val seeds = remember {
        List(particleCount) {
            Triple(kotlin.random.Random.nextFloat(), kotlin.random.Random.nextFloat(), kotlin.random.Random.nextFloat())
        }
    }
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        seeds.forEachIndexed { index, (xSeed, heightSeed, sizeSeed) ->
            val band = (xSeed * (magnitudes.size - 1)).toInt().coerceIn(0, magnitudes.size - 1)
            val level = magnitudes[band].coerceIn(0f, 1f)
            val pieceSize = (2f + sizeSeed * 3.5f).dp.toPx()
            val lift = (heightSeed * 0.45f + level * 0.55f).coerceIn(0f, 1f)
            val x = xSeed * (size.width - pieceSize * 2f) + pieceSize
            val y = size.height - pieceSize - lift * (size.height - pieceSize * 2f)
            val pieceColor = color.copy(alpha = 0.35f + 0.65f * level)
            if (index % 3 == 0) {
                drawRoundRect(
                    color = pieceColor,
                    topLeft = Offset(x - pieceSize, y - pieceSize / 2f),
                    size = androidx.compose.ui.geometry.Size(pieceSize * 2f, pieceSize),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(pieceSize / 2f, pieceSize / 2f)
                )
            } else {
                drawCircle(color = pieceColor, radius = pieceSize * 0.6f, center = Offset(x, y))
            }
        }
    }
}

@Composable
private fun FreqSpiralVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // One continuous coil (a spring) travelling across the strip; the loops grow taller with the
    // level of the frequency band underneath them. Replaces the small centred spiral.
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.size < 2) return@Canvas
        val midY = size.height / 2f
        val loopWidth = size.height * 0.22f
        val turns = 10.0
        val steps = (magnitudes.size - 1) * 6
        val path = Path()
        for (step in 0..steps) {
            val t = step.toFloat() / steps
            val position = t * (magnitudes.size - 1)
            val lower = position.toInt().coerceIn(0, magnitudes.size - 2)
            val fraction = position - lower
            val level = (magnitudes[lower] * (1f - fraction) + magnitudes[lower + 1] * fraction).coerceIn(0f, 1f)
            val angle = t * turns * 2 * PI
            val x = loopWidth + t * (size.width - loopWidth * 2f) + (loopWidth * cos(angle)).toFloat()
            val y = midY + (size.height * (0.16f + 0.28f * level) * sin(angle)).toFloat()
            if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path = path, color = color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun SmokeWavesVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Inspired by Wardio's "smoke-waves" effect: several soft, semi-transparent overlapping wave layers.
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.size < 2) return@Canvas
        val layers = 3
        val stepX = size.width / (magnitudes.size - 1)
        for (layer in 0 until layers) {
            val layerOffset = layer * (magnitudes.size / (layers * 2))
            val baseY = size.height * (0.35f + layer * 0.2f)
            val path = Path()
            path.moveTo(0f, size.height)
            magnitudes.forEachIndexed { index, magnitude ->
                val shiftedIndex = (index + layerOffset) % magnitudes.size
                val x = index * stepX
                val y = baseY - (magnitudes[shiftedIndex].coerceIn(0f, 1f) * size.height * 0.3f)
                path.lineTo(x, y)
            }
            path.lineTo(size.width, size.height)
            path.close()
            drawPath(path = path, color = color.copy(alpha = 0.18f - layer * 0.04f))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Full-width styles (20..29). Every one of them runs edge to edge across the whole strip: the
// spectrum is stretched over the full width (levelAt / bandAverage) instead of drawing a small
// shape in the middle, and nothing is drawn outside the strip's bounds.
// ---------------------------------------------------------------------------------------------

// Size(w, h) and CornerRadius(x, y) are top-level functions, so they are wrapped in functions
// (a typealias would only expose the value class constructor, which takes a packed Long).
private fun VizSize(width: Float, height: Float) = androidx.compose.ui.geometry.Size(width, height)
private fun VizCorner(x: Float, y: Float) = androidx.compose.ui.geometry.CornerRadius(x, y)

/** Level (0..1) at normalised position [t] (0 = left edge, 1 = right edge), linearly interpolated. */
private fun levelAt(magnitudes: FloatArray, t: Float): Float {
    if (magnitudes.isEmpty()) return 0f
    if (magnitudes.size == 1) return magnitudes[0].coerceIn(0f, 1f)
    val position = t.coerceIn(0f, 1f) * (magnitudes.size - 1)
    val lower = position.toInt().coerceIn(0, magnitudes.size - 2)
    val fraction = position - lower
    return (magnitudes[lower] * (1f - fraction) + magnitudes[lower + 1] * fraction).coerceIn(0f, 1f)
}

/** HSV -> Color without depending on android.graphics (hue in degrees). */
private fun hueColor(hue: Float, saturation: Float = 0.85f, value: Float = 1f): Color {
    val h = (((hue % 360f) + 360f) % 360f) / 60f
    val c = value * saturation
    val x = c * (1f - kotlin.math.abs(h % 2f - 1f))
    val m = value - c
    return when (h.toInt()) {
        0 -> Color(c + m, x + m, m)
        1 -> Color(x + m, c + m, m)
        2 -> Color(m, c + m, x + m)
        3 -> Color(m, x + m, c + m)
        4 -> Color(x + m, m, c + m)
        else -> Color(c + m, m, x + m)
    }
}

/** Tells a style whether [frame] is a new spectrum frame (the capture hands out a fresh array each time). */
private class FrameMarker {
    private var last: FloatArray? = null
    fun isNew(frame: FloatArray): Boolean {
        if (frame === last) return false
        last = frame
        return true
    }
}

/** The last [rows] spectrum frames, newest first, for the waterfall style. */
private class SpectrogramHistory(val rows: Int, val cols: Int) {
    private val frames = Array(rows) { FloatArray(cols) }
    private var last: FloatArray? = null

    fun push(frame: FloatArray) {
        if (frame === last) return
        last = frame
        val recycled = frames[rows - 1]
        for (r in rows - 1 downTo 1) frames[r] = frames[r - 1]
        frames[0] = recycled
        for (c in 0 until cols) recycled[c] = if (c < frame.size) frame[c].coerceIn(0f, 1f) else 0f
    }

    fun level(row: Int, col: Int): Float = frames[row][col]
}

/** Phase of the flowing waves; it keeps advancing with the music, faster when it is louder. */
private class FlowState {
    var last: FloatArray? = null
    var phase = 0f
}

@Composable
private fun RainbowVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray
) {
    // Contiguous bars whose hue sweeps across the whole width (red -> violet). With the mirror
    // option the hue stays symmetric around the centre because it follows the band index.
    val count = magnitudes.size
    val hues = remember(count) {
        List(count) { i -> hueColor(290f * i / (count - 1).coerceAtLeast(1)) }
    }
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (count == 0) return@Canvas
        val slot = size.width / count
        val gap = (slot * 0.14f).coerceAtMost(2.dp.toPx())
        val corner = VizCorner(slot * 0.3f, slot * 0.3f)
        for (i in 0 until count) {
            val level = magnitudes[i].coerceIn(0f, 1f)
            val h = (level * size.height).coerceAtLeast(3.dp.toPx())
            drawRoundRect(
                color = hues[i].copy(alpha = 0.55f + 0.45f * level),
                topLeft = Offset(i * slot + gap / 2f, size.height - h),
                size = VizSize((slot - gap).coerceAtLeast(1f), h),
                cornerRadius = corner
            )
        }
    }
}

@Composable
private fun LedMeterVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Classic LED level meter: every band is a stack of small cells that light up from the bottom,
    // with a peak cap that stays at the highest level and then falls slowly.
    val peaks = remember(magnitudes.size) { FloatArray(magnitudes.size) }
    val marker = remember { FrameMarker() }
    if (marker.isNew(magnitudes)) {
        for (i in magnitudes.indices) {
            val level = magnitudes[i].coerceIn(0f, 1f)
            peaks[i] = if (level >= peaks[i]) level else maxOf(level, peaks[i] - 0.05f)
        }
    }
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val count = magnitudes.size
        val rows = 10
        val slot = size.width / count
        val gapX = (slot * 0.16f).coerceAtMost(2.dp.toPx())
        val rowH = size.height / rows
        val gapY = (rowH * 0.18f).coerceAtMost(2.dp.toPx())
        for (col in 0 until count) {
            val level = magnitudes[col].coerceIn(0f, 1f)
            val lit = (level * rows).roundToInt().coerceIn(0, rows)
            val peakRow = (peaks[col] * rows).roundToInt().coerceIn(0, rows)
            val x = col * slot + gapX / 2f
            for (row in 0 until rows) {
                val alpha = when {
                    row < lit -> 0.35f + 0.55f * (row + 1) / rows
                    row == peakRow - 1 -> 1f
                    else -> 0.07f
                }
                drawRect(
                    color = color.copy(alpha = alpha),
                    topLeft = Offset(x, size.height - (row + 1) * rowH + gapY / 2f),
                    size = VizSize((slot - gapX).coerceAtLeast(1f), (rowH - gapY).coerceAtLeast(1f))
                )
            }
        }
    }
}

@Composable
private fun AuroraVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Three overlapping curtains of light that glow at their crest and fade out towards the
    // bottom; each curtain reads a slightly different slice of the spectrum, like a northern light.
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.size < 2) return@Canvas
        val steps = 80
        val layers = 3
        for (layer in layers - 1 downTo 0) {
            val window = 1f - layer * 0.12f
            val offset = layer * 0.04f
            val reach = 0.95f - layer * 0.2f
            val fill = Path()
            val crest = Path()
            fill.moveTo(0f, size.height)
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                val level = levelAt(magnitudes, offset + t * window)
                val ripple = sin(t * (2.0 + layer) * 2.0 * PI + layer * 1.7).toFloat() * size.height * 0.035f
                val y = (size.height - level * size.height * reach + ripple).coerceIn(0f, size.height)
                fill.lineTo(t * size.width, y)
                if (s == 0) crest.moveTo(0f, y) else crest.lineTo(t * size.width, y)
            }
            fill.lineTo(size.width, size.height)
            fill.close()
            val a = 0.55f - layer * 0.14f
            drawPath(
                path = fill,
                brush = Brush.verticalGradient(
                    0f to color.copy(alpha = a),
                    1f to color.copy(alpha = 0.02f),
                    startY = 0f,
                    endY = size.height
                )
            )
            drawPath(
                path = crest,
                color = color.copy(alpha = (a + 0.3f).coerceAtMost(1f)),
                style = Stroke(
                    width = 1.5.dp.toPx(),
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.cornerPathEffect(18f)
                )
            )
        }
    }
}

@Composable
private fun HeartbeatVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Heart-monitor line running across the whole screen: one P-QRS-T beat per frequency group,
    // taller when that group is louder. The flat baseline stays visible when it is quiet.
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val beats = 14
        val slot = size.width / beats
        val midY = size.height / 2f
        val amp = size.height * 0.46f
        drawLine(
            color = color.copy(alpha = 0.25f),
            start = Offset(0f, midY),
            end = Offset(size.width, midY),
            strokeWidth = 1.dp.toPx()
        )
        val path = Path()
        path.moveTo(0f, midY)
        for (beat in 0 until beats) {
            val level = bandAverage(magnitudes, beat, beats)
            val a = ((level - 0.12f) / 0.88f).coerceIn(0f, 1f)
            val x0 = beat * slot
            path.lineTo(x0 + slot * 0.10f, midY)
            path.lineTo(x0 + slot * 0.18f, midY - amp * a * 0.16f)
            path.lineTo(x0 + slot * 0.26f, midY)
            path.lineTo(x0 + slot * 0.34f, midY + amp * a * 0.10f)
            path.lineTo(x0 + slot * 0.44f, midY - amp * a)
            path.lineTo(x0 + slot * 0.54f, midY + amp * a * 0.42f)
            path.lineTo(x0 + slot * 0.62f, midY)
            path.lineTo(x0 + slot * 0.76f, midY - amp * a * 0.24f)
            path.lineTo(x0 + slot * 0.88f, midY)
            path.lineTo(x0 + slot, midY)
        }
        drawPath(path = path, color = color.copy(alpha = 0.2f), style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round))
        drawPath(path = path, color = color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun SkylineVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // A city skyline filling the whole width: every tower grows with the band under it and its
    // windows switch on with the level.
    val towerCount = 18
    val towers = remember {
        List(towerCount) {
            Pair(0.6f + kotlin.random.Random.nextFloat() * 0.9f, kotlin.random.Random.nextFloat())
        }
    }
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        var totalUnits = 0f
        towers.forEach { totalUnits += it.first }
        val unit = size.width / totalUnits
        val gap = 1.dp.toPx()
        val winW = 2.5.dp.toPx()
        val winH = 3.5.dp.toPx()
        val pitchX = 6.dp.toPx()
        val pitchY = 8.dp.toPx()
        val pad = 3.dp.toPx()
        var x = 0f
        towers.forEachIndexed { index, (widthUnits, heightSeed) ->
            val w = widthUnits * unit
            val level = levelAt(magnitudes, (x + w / 2f) / size.width)
            val h = (size.height * (0.16f + 0.80f * level * (0.55f + 0.45f * heightSeed)))
                .coerceAtLeast(4.dp.toPx())
                .coerceAtMost(size.height)
            drawRect(
                color = color.copy(alpha = 0.22f + 0.28f * level),
                topLeft = Offset(x + gap / 2f, size.height - h),
                size = VizSize((w - gap).coerceAtLeast(1f), h)
            )
            val cols = ((w - gap - pad * 2f) / pitchX).toInt()
            val rows = ((h - pad * 2f) / pitchY).toInt()
            if (cols > 0 && rows > 0) {
                val gridW = cols * pitchX - (pitchX - winW)
                val startX = x + (w - gridW) / 2f
                for (r in 0 until rows) {
                    val cellTop = size.height - pad - (r + 1) * pitchY
                    for (c in 0 until cols) {
                        val noise = ((r * 37 + c * 17 + index * 29) % 11) / 11f
                        if (noise < level) {
                            drawRect(
                                color = color.copy(alpha = 0.55f + 0.40f * level),
                                topLeft = Offset(startX + c * pitchX, cellTop + (pitchY - winH) / 2f),
                                size = VizSize(winW, winH)
                            )
                        }
                    }
                }
            }
            x += w
        }
    }
}

@Composable
private fun RainVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Rain hanging from the top edge across the whole width: the streak under each band gets longer
    // with the level and ends in a drop. (Every other style grows from the bottom.)
    val dropCount = 44
    val seeds = remember {
        List(dropCount) { Pair(kotlin.random.Random.nextFloat(), kotlin.random.Random.nextFloat()) }
    }
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val tip = 2.dp.toPx()
        seeds.forEachIndexed { index, (jitter, lengthSeed) ->
            val xNorm = ((index + 0.5f + (jitter - 0.5f) * 0.7f) / dropCount).coerceIn(0f, 1f)
            val level = levelAt(magnitudes, xNorm)
            val x = tip + xNorm * (size.width - tip * 2f)
            val length = (size.height * (0.10f + 0.78f * level * (0.55f + 0.45f * lengthSeed)))
                .coerceAtMost(size.height - tip * 2f)
                .coerceAtLeast(tip)
            drawLine(
                brush = Brush.verticalGradient(
                    0f to color.copy(alpha = 0f),
                    1f to color.copy(alpha = 0.35f + 0.60f * level),
                    startY = 0f,
                    endY = length
                ),
                start = Offset(x, 0f),
                end = Offset(x, length),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawCircle(
                color = color.copy(alpha = 0.50f + 0.50f * level),
                radius = tip * (0.7f + 0.6f * level),
                center = Offset(x, length)
            )
        }
    }
}

@Composable
private fun WaterfallVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Spectrogram: the newest spectrum is the bottom row and the previous ones rise above it,
    // fading out, so the strip shows the last moments of the music as a glowing heat map.
    val rows = 10
    val cols = magnitudes.size.coerceAtLeast(1)
    val history = remember(cols) { SpectrogramHistory(rows, cols) }
    history.push(magnitudes)
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val cellW = size.width / cols
        val cellH = size.height / rows
        val gap = 1f
        for (row in 0 until rows) {
            val fade = 1f - row.toFloat() / rows * 0.75f
            val y = size.height - (row + 1) * cellH
            for (col in 0 until cols) {
                val level = history.level(row, col)
                drawRect(
                    color = color.copy(alpha = ((0.04f + 0.96f * level * level) * fade).coerceIn(0f, 1f)),
                    topLeft = Offset(col * cellW, y),
                    size = VizSize((cellW - gap).coerceAtLeast(1f), (cellH - gap).coerceAtLeast(1f))
                )
            }
        }
    }
}

@Composable
private fun PianoVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Three octaves of piano keys (21 white keys) spanning the whole width; each key lights up and
    // the black keys sink a little with the level of the band under them.
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val whiteKeys = 21
        val keyW = size.width / whiteKeys
        val line = 1.dp.toPx()
        val corner = VizCorner(2.dp.toPx(), 2.dp.toPx())
        for (key in 0 until whiteKeys) {
            val level = levelAt(magnitudes, (key + 0.5f) / whiteKeys)
            val topLeft = Offset(key * keyW + line / 2f, 0f)
            val keySize = VizSize((keyW - line).coerceAtLeast(1f), size.height)
            drawRoundRect(
                color = color.copy(alpha = 0.05f + 0.55f * level),
                topLeft = topLeft,
                size = keySize,
                cornerRadius = corner
            )
            drawRoundRect(
                color = color.copy(alpha = 0.45f),
                topLeft = topLeft,
                size = keySize,
                cornerRadius = corner,
                style = Stroke(width = line)
            )
        }
        // A black key sits after C, D, F, G and A of every octave (not after E and B).
        val blackAfter = booleanArrayOf(true, true, false, true, true, true, false)
        val blackW = keyW * 0.58f
        for (key in 0 until whiteKeys - 1) {
            if (!blackAfter[key % 7]) continue
            val level = levelAt(magnitudes, (key + 1f) / whiteKeys)
            val topLeft = Offset((key + 1) * keyW - blackW / 2f, 0f)
            val keySize = VizSize(blackW, size.height * 0.60f * (1f - 0.10f * level))
            drawRoundRect(color = Color.Black.copy(alpha = 0.55f), topLeft = topLeft, size = keySize, cornerRadius = corner)
            drawRoundRect(color = color.copy(alpha = 0.15f + 0.75f * level), topLeft = topLeft, size = keySize, cornerRadius = corner)
            drawRoundRect(
                color = color.copy(alpha = 0.60f),
                topLeft = topLeft,
                size = keySize,
                cornerRadius = corner,
                style = Stroke(width = line)
            )
        }
    }
}

@Composable
private fun FlowWavesVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Four sine strings across the whole width. Their height follows the spectrum under them and
    // their phase keeps moving with the music, so the strings flow instead of just bouncing.
    val flow = remember { FlowState() }
    if (flow.last !== magnitudes) {
        flow.last = magnitudes
        val average = if (magnitudes.isEmpty()) 0f else magnitudes.average().toFloat().coerceIn(0f, 1f)
        flow.phase += 0.25f + average * 0.9f
    }
    val phase = flow.phase
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.size < 2) return@Canvas
        val steps = 96
        val layers = 4
        val midY = size.height / 2f
        for (layer in layers - 1 downTo 0) {
            val cycles = 1.4 + layer * 0.8
            val layerPhase = phase * (1f + layer * 0.35f) + layer * 1.3f
            val path = Path()
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                val level = levelAt(magnitudes, t)
                val amp = midY * 0.92f * (0.12f + 0.88f * level) * (1f - layer * 0.17f)
                val y = midY + amp * sin(t * cycles * 2.0 * PI + layerPhase).toFloat()
                if (s == 0) path.moveTo(0f, y) else path.lineTo(t * size.width, y)
            }
            if (layer == 0) {
                drawPath(path = path, color = color.copy(alpha = 0.2f), style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round))
            }
            drawPath(
                path = path,
                color = color.copy(alpha = 1f - layer * 0.22f),
                style = Stroke(width = (2.6f - layer * 0.4f).dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
}

@Composable
private fun SpotlightsVisualizer(
    modifier: Modifier,
    magnitudes: FloatArray,
    color: Color
) {
    // Stage lights: twelve spotlights along the bottom edge. Each beam widens and reaches higher
    // with its band, neighbouring beams overlap, and a lamp glows at the base.
    Canvas(modifier = modifier.fillMaxWidth()) {
        if (magnitudes.isEmpty()) return@Canvas
        val beams = 12
        val slot = size.width / beams
        for (i in 0 until beams) {
            val level = bandAverage(magnitudes, i, beams)
            val cx = slot * (i + 0.5f)
            val spread = slot * (0.55f + 1.0f * level)
            val reach = size.height * (0.30f + 0.70f * level)
            val topY = size.height - reach
            val baseHalf = slot * 0.07f
            val beam = Path()
            beam.moveTo(cx - baseHalf, size.height)
            beam.lineTo(cx + baseHalf, size.height)
            beam.lineTo((cx + spread).coerceAtMost(size.width), topY)
            beam.lineTo((cx - spread).coerceAtLeast(0f), topY)
            beam.close()
            drawPath(
                path = beam,
                brush = Brush.verticalGradient(
                    0f to color.copy(alpha = 0f),
                    1f to color.copy(alpha = 0.30f + 0.50f * level),
                    startY = topY,
                    endY = size.height
                )
            )
            val lampRadius = 2.dp.toPx() + 1.5.dp.toPx() * level
            drawCircle(
                color = color.copy(alpha = 0.50f + 0.50f * level),
                radius = lampRadius,
                center = Offset(cx, size.height - lampRadius)
            )
        }
    }
}


@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OptionButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    sublabel: String? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null
) {
    val haptic = LocalHapticFeedback.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            shape = CircleShape,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier
                .size(56.dp)
                .alpha(if (enabled) 1f else 0.5f)
                .clip(CircleShape)
                .then(
                    if (onLongClick != null) {
                        Modifier.combinedClickable(
                            enabled = enabled,
                            onClick = onClick,
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongClick()
                            }
                        )
                    } else {
                        Modifier.clickable(enabled = enabled, onClick = onClick)
                    }
                )
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    icon,
                    contentDescription = label,
                    tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (sublabel != null) {
            Spacer(modifier = Modifier.height(2.dp))
            Surface(
                shape = MaterialTheme.shapes.extraSmall,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    sublabel,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1
                )
            }
        }
    }
}

/** How long the "jump to playing song" button stays fully opaque before it fades to see-through. */
private const val SCROLL_BUTTON_IDLE_MS = 3000L

/**
 * Jumps straight to [index] (no animation) and puts it in the middle of the visible part of the
 * list (clamped at the ends). Nothing between the old and new position is composed or drawn,
 * so it is instant even on low-end phones.
 */
private suspend fun LazyListState.jumpToItemCentered(index: Int) {
    val info = layoutInfo
    val visibleHeight = (info.viewportEndOffset - info.afterContentPadding) -
        (info.viewportStartOffset + info.beforeContentPadding)
    val itemSize = info.visibleItemsInfo.lastOrNull()?.size ?: 0
    val offset = -((visibleHeight - itemSize) / 2).coerceAtLeast(0)
    scrollToItem(index, offset)
}

/**
 * Floating "jump to the playing song" button for a song list.
 *
 * - Appears only when the playing song belongs to this list ([targetIndex] != -1) and is not
 *   (mostly) on screen, e.g. the user scrolled far away from it. The small arrow shows which way it is.
 * - Fully opaque while touched and for [SCROLL_BUTTON_IDLE_MS] after it appears, then it fades to a
 *   see-through look so it does not hide the covers underneath.
 * - Tap = instant jump that puts the playing song in the middle of the list.
 *
 * Must be called inside the same Box that holds the list; it aligns itself bottom-start
 * (opposite the fast scrollbar), just above the mini player ([bottomPadding]).
 */
@Composable
fun BoxScope.ScrollToCurrentButton(
    listState: LazyListState,
    targetIndex: Int,
    bottomPadding: Dp,
    modifier: Modifier = Modifier
) {
    val coroutineScope = rememberCoroutineScope()

    // 0 = hidden (song is on screen, or not in this list), -1 = song is above, 1 = song is below.
    val direction by remember(listState, targetIndex) {
        derivedStateOf {
            val info = listState.layoutInfo
            if (targetIndex < 0 || info.visibleItemsInfo.isEmpty()) {
                0
            } else {
                // The usable area excludes the content padding (the mini player sits in it).
                val top = info.viewportStartOffset + info.beforeContentPadding
                val bottom = info.viewportEndOffset - info.afterContentPadding
                val item = info.visibleItemsInfo.firstOrNull { it.index == targetIndex }
                if (item == null) {
                    if (listState.firstVisibleItemIndex > targetIndex) -1 else 1
                } else {
                    val shown = minOf(item.offset + item.size, bottom) - maxOf(item.offset, top)
                    when {
                        shown >= item.size / 2 -> 0
                        item.offset < top -> -1
                        else -> 1
                    }
                }
            }
        }
    }
    val isShown = direction != 0

    // Keep the last direction so the arrow does not vanish while the button fades out.
    val lastDirection = remember { intArrayOf(1) }
    if (direction != 0) lastDirection[0] = direction
    val arrowUp = lastDirection[0] < 0

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    var isIdle by remember { mutableStateOf(false) }

    LaunchedEffect(isShown, isPressed) {
        isIdle = false
        if (isShown && !isPressed) {
            delay(SCROLL_BUTTON_IDLE_MS)
            isIdle = true
        }
    }

    val buttonAlpha by animateFloatAsState(
        targetValue = if (isIdle) 0.4f else 1f,
        animationSpec = tween(450),
        label = "scrollToCurrentAlpha"
    )

    AnimatedVisibility(
        visible = isShown,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = modifier
            .align(Alignment.BottomStart)
            .padding(start = 16.dp, bottom = bottomPadding + 72.dp)
    ) {
        Surface(
            onClick = {
                coroutineScope.launch { listState.jumpToItemCentered(targetIndex) }
            },
            interactionSource = interactionSource,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            tonalElevation = 8.dp,
            shadowElevation = 6.dp,
            modifier = Modifier
                .size(48.dp)
                .alpha(buttonAlpha)
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    if (arrowUp) {
                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Icon(Icons.Default.MusicNote, contentDescription = null, modifier = Modifier.size(22.dp))
                    if (!arrowUp) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun VinylRecordAsyncCover(
    model: Any?,
    rotation: Float,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .rotate(rotation)
            .clip(CircleShape)
            .background(Color(0xFF101010)),
        contentAlignment = Alignment.Center
    ) {
        Box(modifier = Modifier.fillMaxSize(0.9f).border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape))
        Box(modifier = Modifier.fillMaxSize(0.8f).border(1.dp, Color.White.copy(alpha = 0.05f), CircleShape))
        Box(modifier = Modifier.fillMaxSize(0.7f).border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape))
        Box(modifier = Modifier.fillMaxSize(0.6f).border(1.dp, Color.White.copy(alpha = 0.05f), CircleShape))

        Surface(
            shape = CircleShape,
            modifier = Modifier.fillMaxSize(0.55f),
            border = BorderStroke(2.dp, Color(0xFF202020))
        ) {
            SongCoverImage(
                coverUrl = model,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                shape = CircleShape,
                iconScale = 0.65f
            )
        }

        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(CircleShape)
                .background(Color(0xFF101010))
                .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
        )
    }
}

@Composable
fun BouncySwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    thumbContent: @Composable (() -> Unit)? = null
) {
    val scale = remember { Animatable(initialValue = 1f) }

    LaunchedEffect(checked) {
        scale.snapTo(1f)
        scale.animateTo(
            targetValue = 1.12f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh)
        )
        scale.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
        )
    }

    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier.graphicsLayer(scaleX = scale.value, scaleY = scale.value),
        enabled = enabled,
        thumbContent = thumbContent
    )
}

@Composable
fun SongCoverImage(
    coverUrl: Any?,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = MaterialTheme.shapes.medium,
    contentScale: ContentScale = ContentScale.Crop,
    backgroundColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    iconColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    iconScale: Float = 0.68f,
    onError: (() -> Unit)? = null
) {
    var isError by remember(coverUrl) { mutableStateOf(coverUrl == null) }

    LaunchedEffect(coverUrl) {
        if (coverUrl == null) {
            onError?.invoke()
        }
    }

    Surface(
        shape = shape,
        color = backgroundColor,
        modifier = modifier
    ) {
        if (coverUrl != null && !isError) {
            AsyncImage(
                model = coverUrl,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                contentScale = contentScale,
                onError = {
                    isError = true
                    onError?.invoke()
                }
            )
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize()
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_launcher_monochrome_art),
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier.fillMaxSize(iconScale)
                )
            }
        }
    }
}
