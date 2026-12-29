package com.mwmods.wardio.ui.activities

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.MediaStore
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.mwmods.wardio.R
import com.mwmods.wardio.tools.CoverColorExtractor
import com.mwmods.wardio.tools.ExternalAudio
import com.mwmods.wardio.tools.SettingsManager
import com.mwmods.wardio.tools.Song
import com.mwmods.wardio.ui.components.SongCoverImage
import com.mwmods.wardio.ui.theme.WardioTheme
import com.mwmods.wardio.ui.utils.bounceClick
import com.mwmods.wardio.ui.utils.formatDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The small floating popup player shown when an audio file is opened from another app (a file
 * manager's "Open with" list). It floats over the app that opened the file.
 *
 * It is completely separate from the app's own player: it owns a plain ExoPlayer, and never
 * touches PlaybackManager, MusicService, the notification, the media session or the widget. So
 * nothing of it is left behind when the app is killed, and the app's notification and widget
 * never show the file.
 *
 * It closes through the back button or the X button, never by tapping outside it, and closing it
 * stops the file. It also closes when the user leaves it (Home, another app), so a song can
 * never keep playing with no controls on screen. Turning the screen off does not close it.
 */
class ExternalPlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null

    private val song = mutableStateOf<Song?>(null)
    private val preparing = mutableStateOf(true)
    private val isPlaying = mutableStateOf(false)
    private val failed = mutableStateOf(false)
    private val closing = mutableStateOf(false)
    private val repeatOne = mutableStateOf(false)
    private val playbackSpeed = mutableFloatStateOf(1.0f)

    private var loadedUri: Uri? = null
    private var resumePositionMs = 0L
    private var resumePlaying = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setFinishOnTouchOutside(false)

        val settings = SettingsManager.getInstance(applicationContext)
        if (savedInstanceState != null) {
            resumePositionMs = savedInstanceState.getLong(KEY_POSITION, 0L)
            resumePlaying = savedInstanceState.getBoolean(KEY_PLAYING, true)
            repeatOne.value = savedInstanceState.getBoolean(KEY_REPEAT_ONE, settings.repeatMode == 1)
            playbackSpeed.floatValue = savedInstanceState.getFloat(KEY_SPEED, 1.0f)
        } else {
            repeatOne.value = settings.repeatMode == 1
        }

        player = createPlayer(repeatOne.value, playbackSpeed.floatValue)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                closePlayer()
            }
        })

        startPlayback(intent)

        setContent {
            val darkTheme = when (settings.themeMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            WardioTheme(
                darkTheme = darkTheme,
                useCustomColors = settings.useCustomColors,
                customColorPalette = settings.customColorPalette,
                useAmoledPitchBlack = settings.useAmoledPitchBlack
            ) {
                if (!closing.value) {
                    ExternalPlayerPopup(
                        song = song.value,
                        preparing = preparing.value,
                        isPlaying = isPlaying.value,
                        failed = failed.value,
                        repeatOne = repeatOne.value,
                        playbackSpeed = playbackSpeed.floatValue,
                        position = { player?.currentPosition ?: 0L },
                        duration = { player?.duration?.takeIf { it > 0L } ?: 0L },
                        onPlayPause = { togglePlayPause() },
                        onSeek = { fraction -> seekTo(fraction) },
                        onSeekDelta = { deltaMs -> seekBy(deltaMs) },
                        onToggleRepeat = { toggleRepeatOne() },
                        onCycleSpeed = { cyclePlaybackSpeed() },
                        onClose = { closePlayer() }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        resumePositionMs = 0L
        resumePlaying = true
        startPlayback(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        player?.let {
            outState.putLong(KEY_POSITION, it.currentPosition)
            outState.putBoolean(KEY_PLAYING, isPlaying.value)
        }
        outState.putBoolean(KEY_REPEAT_ONE, repeatOne.value)
        outState.putFloat(KEY_SPEED, playbackSpeed.floatValue)
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing && !isChangingConfigurations && isScreenOn()) closePlayer()
    }

    override fun onDestroy() {
        releasePlayer()
        super.onDestroy()
    }

    private fun isScreenOn(): Boolean =
        (getSystemService(POWER_SERVICE) as PowerManager).isInteractive

    private fun createPlayer(repeat: Boolean, speed: Float): ExoPlayer {
        val p = ExoPlayer.Builder(applicationContext)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus= */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        p.repeatMode = if (repeat) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        p.setPlaybackSpeed(speed)
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    p.pause()
                    p.seekTo(0L)
                }
                syncPlayingState()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                syncPlayingState()
            }

            override fun onPlayerError(error: PlaybackException) {
                failed.value = true
                syncPlayingState()
            }
        })
        return p
    }

    private fun syncPlayingState() {
        val p = player
        isPlaying.value = p != null && p.playWhenReady &&
            (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING)
    }

    private fun startPlayback(source: Intent?) {
        val uri = ExternalAudio.uriFrom(source)
        if (uri == null) {
            if (song.value == null) finish()
            return
        }
        if (uri == loadedUri) return
        loadedUri = uri
        preparing.value = true
        failed.value = false
        lifecycleScope.launch {
            try {
                val loaded = ExternalAudio.load(applicationContext, uri)
                if (loadedUri != uri) return@launch
                song.value = loaded
                loadInPlayer(loaded, resumePositionMs, resumePlaying)
                resumePositionMs = 0L
                resumePlaying = true
            } finally {
                if (loadedUri == uri) preparing.value = false
            }
        }
    }

    private fun loadInPlayer(loaded: Song, positionMs: Long, play: Boolean) {
        val p = player ?: return
        p.setMediaItem(MediaItem.fromUri(loaded.uri))
        p.prepare()
        if (positionMs > 0L) p.seekTo(positionMs)
        p.playWhenReady = play
    }

    private fun togglePlayPause() {
        val p = player ?: return
        val current = song.value ?: return
        when {
            failed.value -> {
                failed.value = false
                loadInPlayer(current, 0L, true)
            }
            isPlaying.value -> p.pause()
            else -> p.play()
        }
    }

    private fun seekTo(fraction: Float) {
        val p = player ?: return
        val d = p.duration
        if (d > 0L) p.seekTo((fraction.coerceIn(0f, 1f) * d).toLong())
    }

    private fun seekBy(deltaMs: Long) {
        val p = player ?: return
        val d = p.duration.takeIf { it > 0L } ?: return
        val target = (p.currentPosition + deltaMs).coerceIn(0L, d)
        p.seekTo(target)
    }

    private fun toggleRepeatOne() {
        val next = !repeatOne.value
        repeatOne.value = next
        player?.repeatMode = if (next) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    private fun cyclePlaybackSpeed() {
        val current = playbackSpeed.floatValue
        val idx = SPEED_STEPS.indexOfFirst { kotlin.math.abs(it - current) < 0.01f }
        val next = SPEED_STEPS[(idx + 1) % SPEED_STEPS.size]
        playbackSpeed.floatValue = next
        player?.setPlaybackSpeed(next)
    }

    private fun releasePlayer() {
        player?.release()
        player = null
        isPlaying.value = false
    }

    private fun closePlayer() {
        if (closing.value) return
        closing.value = true
        releasePlayer()
        finish()
    }

    private companion object {
        const val KEY_POSITION = "position_ms"
        const val KEY_PLAYING = "playing"
        const val KEY_REPEAT_ONE = "repeat_one"
        const val KEY_SPEED = "playback_speed"
        val SPEED_STEPS = listOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
    }
}

@Composable
private fun ExternalEqualizerBars(
    isPlaying: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "ext_eq")
    val bar1 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(460, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "b1"
    )
    val bar2 by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 0.22f,
        animationSpec = infiniteRepeatable(tween(380, easing = LinearEasing), RepeatMode.Reverse),
        label = "b2"
    )
    val bar3 by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(520, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "b3"
    )
    val heights = if (isPlaying) listOf(bar1, bar2, bar3) else listOf(0.28f, 0.42f, 0.28f)
    Row(
        modifier = modifier.height(14.dp),
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        heights.forEach { frac ->
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height((14f * frac).dp)
                    .clip(RoundedCornerShape(50))
                    .background(color)
            )
        }
    }
}

@Composable
private fun ExternalPlayerPopup(
    song: Song?,
    preparing: Boolean,
    isPlaying: Boolean,
    failed: Boolean,
    repeatOne: Boolean,
    playbackSpeed: Float,
    position: () -> Long,
    duration: () -> Long,
    onPlayPause: () -> Unit,
    onSeek: (Float) -> Unit,
    onSeekDelta: (Long) -> Unit,
    onToggleRepeat: () -> Unit,
    onCycleSpeed: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var positionMs by remember(song?.id) { mutableLongStateOf(0L) }
    var durationMs by remember(song?.id) { mutableLongStateOf(song?.duration ?: 0L) }
    var seekingTo by remember { mutableStateOf<Float?>(null) }

    // Smooth entry animation so the popup lands softly over the file manager.
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entrance.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)
        )
    }

    // Extract dominant album-art color for a tailored ambient gradient inside the card.
    var coverAccent by remember(song?.id) { mutableStateOf<Color?>(null) }
    LaunchedEffect(song?.id, song?.coverUrl) {
        coverAccent = if (song?.coverUrl != null) {
            CoverColorExtractor.extract(context, song)
        } else null
    }

    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val targetTint = coverAccent ?: MaterialTheme.colorScheme.primary
    val ambientTint by animateColorAsState(
        targetValue = targetTint,
        animationSpec = tween(420),
        label = "ambient_tint"
    )
    val baseCardColor = MaterialTheme.colorScheme.surfaceContainerHigh

    // Poll fast (~100ms) while playing for smooth progress; sync once when paused to save battery.
    LaunchedEffect(song?.id, isPlaying) {
        positionMs = position()
        val initialDur = duration()
        if (initialDur > 0L) durationMs = initialDur
        while (isPlaying) {
            if (seekingTo == null) positionMs = position()
            val d = duration()
            if (d > 0L) durationMs = d
            delay(100)
        }
    }

    val artworkScale by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.94f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow),
        label = "art_scale"
    )
    val playCorner by animateDpAsState(
        targetValue = if (isPlaying) 18.dp else 30.dp,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "play_corner"
    )

    // Covers the whole screen so tapping outside does nothing — only Back or X closes it.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    val p = entrance.value
                    alpha = p.coerceIn(0f, 1f)
                    val s = 0.92f + 0.08f * p
                    scaleX = s
                    scaleY = s
                },
            shape = RoundedCornerShape(32.dp),
            color = baseCardColor,
            border = BorderStroke(
                width = 1.dp,
                color = ambientTint.copy(alpha = if (isDark) 0.28f else 0.20f)
            ),
            tonalElevation = 8.dp,
            shadowElevation = 20.dp
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                ambientTint.copy(alpha = if (isDark) 0.22f else 0.14f),
                                baseCardColor.copy(alpha = 0f),
                                baseCardColor.copy(alpha = 0f)
                            )
                        )
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 20.dp)
                ) {
                    // Header row: Brand pill + live indicator + format badge + Close button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_launcher_monochrome_art),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (song != null && !failed) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    ExternalEqualizerBars(
                                        isPlaying = isPlaying,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        if (!song?.format.isNullOrBlank()) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = song!!.format,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        Surface(
                            onClick = onClose,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.75f),
                            modifier = Modifier
                                .size(36.dp)
                                .bounceClick()
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.notification_close),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    if (preparing || song == null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(152.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                            )
                        }
                    } else {
                        // Track info row: elevated cover art + title/artist/album
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(80.dp)
                                    .graphicsLayer {
                                        scaleX = artworkScale
                                        scaleY = artworkScale
                                    }
                                    .shadow(
                                        elevation = if (isPlaying) 12.dp else 4.dp,
                                        shape = RoundedCornerShape(20.dp),
                                        ambientColor = ambientTint,
                                        spotColor = ambientTint
                                    )
                            ) {
                                SongCoverImage(
                                    coverUrl = song.coverUrl,
                                    modifier = Modifier.fillMaxSize(),
                                    shape = RoundedCornerShape(20.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(16.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = song.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                val artist = song.artist
                                    .takeIf { it.isNotBlank() && it != MediaStore.UNKNOWN_STRING }
                                    ?: stringResource(R.string.unknown_artist)
                                val subtitle = when {
                                    failed -> stringResource(R.string.external_play_failed)
                                    song.album.isNotBlank() -> "$artist • ${song.album}"
                                    else -> artist
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (failed) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (failed) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = stringResource(R.string.external_retry_hint),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(18.dp))

                        // Full-width seek bar (LTR in all languages so progress runs left to right)
                        val progress = seekingTo
                            ?: if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                        val shownPositionMs =
                            seekingTo?.let { (it * durationMs).toLong() } ?: positionMs

                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Slider(
                                    value = progress,
                                    onValueChange = { seekingTo = it },
                                    onValueChangeFinished = {
                                        seekingTo?.let { target ->
                                            onSeek(target)
                                            positionMs = (target * durationMs).toLong()
                                        }
                                        seekingTo = null
                                    },
                                    enabled = durationMs > 0L && !failed,
                                    colors = SliderDefaults.colors(
                                        thumbColor = MaterialTheme.colorScheme.primary,
                                        activeTrackColor = MaterialTheme.colorScheme.primary,
                                        inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(28.dp)
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = formatDuration(shownPositionMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = formatDuration(durationMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        // Balanced transport controls row (LTR so rewind stays left and forward stays right)
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                            // Repeat one toggle
                            Surface(
                                onClick = onToggleRepeat,
                                shape = CircleShape,
                                color = if (repeatOne) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f)
                                },
                                modifier = Modifier
                                    .size(42.dp)
                                    .bounceClick()
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (repeatOne) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                                        contentDescription = stringResource(R.string.external_repeat_one),
                                        tint = if (repeatOne) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            // Rewind 10s
                            Surface(
                                onClick = {
                                    onSeekDelta(-10_000L)
                                    positionMs = (positionMs - 10_000L).coerceAtLeast(0L)
                                },
                                enabled = durationMs > 0L && !failed,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f),
                                modifier = Modifier
                                    .size(46.dp)
                                    .bounceClick()
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Replay10,
                                        contentDescription = stringResource(R.string.external_replay_10),
                                        tint = MaterialTheme.colorScheme.onSurface.copy(
                                            alpha = if (durationMs > 0L && !failed) 1f else 0.4f
                                        ),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }

                            // Primary Play / Pause / Retry hero button
                            Box(
                                modifier = Modifier
                                    .size(62.dp)
                                    .bounceClick(scaleDown = 0.90f)
                                    .shadow(
                                        elevation = 8.dp,
                                        shape = RoundedCornerShape(playCorner),
                                        ambientColor = MaterialTheme.colorScheme.primary,
                                        spotColor = MaterialTheme.colorScheme.primary
                                    )
                                    .clip(RoundedCornerShape(playCorner))
                                    .background(MaterialTheme.colorScheme.primary)
                                    .clickable(onClick = onPlayPause),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = when {
                                        failed -> Icons.Rounded.Refresh
                                        isPlaying -> Icons.Rounded.Pause
                                        else -> Icons.Rounded.PlayArrow
                                    },
                                    contentDescription = stringResource(
                                        if (isPlaying) R.string.notification_pause else R.string.notification_play
                                    ),
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(34.dp)
                                )
                            }

                            // Forward 10s
                            Surface(
                                onClick = {
                                    onSeekDelta(10_000L)
                                    positionMs = (positionMs + 10_000L).coerceAtMost(durationMs)
                                },
                                enabled = durationMs > 0L && !failed,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f),
                                modifier = Modifier
                                    .size(46.dp)
                                    .bounceClick()
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Forward10,
                                        contentDescription = stringResource(R.string.external_forward_10),
                                        tint = MaterialTheme.colorScheme.onSurface.copy(
                                            alpha = if (durationMs > 0L && !failed) 1f else 0.4f
                                        ),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }

                            // Playback speed pill (1.0x / 1.25x / 1.5x / 2.0x / 0.75x)
                            val speedActive = kotlin.math.abs(playbackSpeed - 1.0f) > 0.01f
                            val speedLabel = when {
                                playbackSpeed % 1f == 0f -> "${playbackSpeed.toInt()}×"
                                else -> "${playbackSpeed}×"
                            }
                            Surface(
                                onClick = onCycleSpeed,
                                shape = CircleShape,
                                color = if (speedActive) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f)
                                },
                                modifier = Modifier
                                    .height(42.dp)
                                    .widthIn(min = 42.dp)
                                    .bounceClick()
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                ) {
                                    Text(
                                        text = speedLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (speedActive) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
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
}
