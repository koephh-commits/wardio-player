package com.mwmods.wardio.ui.activities

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.MediaStore
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.mwmods.wardio.tools.ExternalAudio
import com.mwmods.wardio.tools.SettingsManager
import com.mwmods.wardio.tools.Song
import com.mwmods.wardio.ui.components.SongCoverImage
import com.mwmods.wardio.ui.theme.WardioTheme
import com.mwmods.wardio.ui.utils.formatDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The small popup player shown when an audio file is opened from another app (a file manager's
 * "Open with" list). It floats over the app that opened the file.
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

    // The file being played, as read from its tags (null until they are read).
    private val song = mutableStateOf<Song?>(null)

    // True from the moment a file is received until its tags are read and playback has started.
    private val preparing = mutableStateOf(true)

    // What the play / pause button shows: the player is playing, or about to (buffering).
    private val isPlaying = mutableStateOf(false)

    // True when the file could not be played; the card shows a message instead of the artist.
    private val failed = mutableStateOf(false)

    // Set when back / X is pressed: the card is removed right away, so it does not flicker
    // (spinner, play icon) while the window fades out.
    private val closing = mutableStateOf(false)

    // The file currently loaded, so the same intent delivered twice does not restart the song.
    private var loadedUri: Uri? = null

    // Where to continue after the system recreated this screen (the old player went with it).
    private var resumePositionMs = 0L
    private var resumePlaying = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setFinishOnTouchOutside(false)

        if (savedInstanceState != null) {
            resumePositionMs = savedInstanceState.getLong(KEY_POSITION, 0L)
            resumePlaying = savedInstanceState.getBoolean(KEY_PLAYING, true)
        }

        val settings = SettingsManager.getInstance(applicationContext)
        player = createPlayer(settings.repeatMode == 1)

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
                        position = { player?.currentPosition ?: 0L },
                        duration = { player?.duration?.takeIf { it > 0L } ?: 0L },
                        onPlayPause = { togglePlayPause() },
                        onSeek = { fraction -> seekTo(fraction) },
                        onClose = { closePlayer() }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // A different file than the one recreated from: start it from the beginning.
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
    }

    override fun onStop() {
        super.onStop()
        // The user left the popup (Home, another app): close it, so the file does not go on
        // playing with nothing on screen to control it. Not when the screen was just turned off,
        // and not for a rotation-like recreation.
        if (!isFinishing && !isChangingConfigurations && isScreenOn()) closePlayer()
    }

    override fun onDestroy() {
        releasePlayer()
        super.onDestroy()
    }

    private fun isScreenOn(): Boolean =
        (getSystemService(POWER_SERVICE) as PowerManager).isInteractive

    private fun createPlayer(repeatOne: Boolean): ExoPlayer {
        val p = ExoPlayer.Builder(applicationContext)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                // The player takes audio focus by itself: starting it pauses the app's own
                // music, and the app's music starting again pauses it.
                /* handleAudioFocus= */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        p.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    // End of the file: stop on it, back at the start (play replays it).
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
            // Nothing to play: do not leave an empty popup open.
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
                // Another file arrived while the tags were being read: that one wins.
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
            // The file could not be played: tapping play tries again.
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

    private fun releasePlayer() {
        player?.release()
        player = null
        isPlaying.value = false
    }

    /** Back button and X: stop the file and close the popup. */
    private fun closePlayer() {
        if (closing.value) return
        closing.value = true
        releasePlayer()
        finish()
    }

    private companion object {
        const val KEY_POSITION = "position_ms"
        const val KEY_PLAYING = "playing"
    }
}

@Composable
private fun ExternalPlayerPopup(
    song: Song?,
    preparing: Boolean,
    isPlaying: Boolean,
    failed: Boolean,
    position: () -> Long,
    duration: () -> Long,
    onPlayPause: () -> Unit,
    onSeek: (Float) -> Unit,
    onClose: () -> Unit
) {
    var positionMs by remember(song?.id) { mutableLongStateOf(0L) }
    var durationMs by remember(song?.id) { mutableLongStateOf(song?.duration ?: 0L) }
    // While the user drags the bar this holds the dragged value (0..1) and the clock is not polled.
    var seekingTo by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(song?.id) {
        while (true) {
            if (seekingTo == null) positionMs = position()
            val d = duration()
            if (d > 0L) durationMs = d
            delay(250)
        }
    }

    // Covers the whole screen, so a tap outside the card does nothing: only back / X close it.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 16.dp)
            ) {
                // Header: app mark on one side, the X on the other.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_launcher_monochrome_art),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.notification_close)
                        )
                    }
                }

                if (preparing || song == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(112.dp)
                            .padding(end = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    // Cover, title / artist and the play-pause button.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // A file opened from outside has no image behind its URI (it is the audio
                        // itself), so only its own extracted cover is used.
                        SongCoverImage(
                            coverUrl = song.coverUrl,
                            modifier = Modifier.size(64.dp),
                            shape = RoundedCornerShape(14.dp)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            val artist = song.artist
                                .takeIf { it.isNotBlank() && it != MediaStore.UNKNOWN_STRING }
                                ?: stringResource(R.string.unknown_artist)
                            Text(
                                text = if (failed) stringResource(R.string.external_play_failed) else artist,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (failed) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .clickable(onClick = onPlayPause),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = stringResource(
                                    if (isPlaying) R.string.notification_pause else R.string.notification_play
                                ),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Seek bar. Time runs left to right in every language, like the app's own player.
                    val progress = seekingTo
                        ?: if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                    val shownPositionMs =
                        seekingTo?.let { (it * durationMs).toLong() } ?: positionMs
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = formatDuration(shownPositionMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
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
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 4.dp)
                            )
                            Text(
                                text = formatDuration(durationMs),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
