package com.mwmods.wardio.ui.activities

import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import com.mwmods.wardio.R
import com.mwmods.wardio.tools.PlaybackManager
import com.mwmods.wardio.tools.Song
import com.mwmods.wardio.ui.theme.WardioTheme
import androidx.compose.foundation.isSystemInDarkTheme
import com.mwmods.wardio.tools.SettingsManager
import kotlinx.coroutines.delay
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import android.os.Vibrator
import com.mwmods.wardio.ui.player.MiniPlayerBackdrop
import com.mwmods.wardio.ui.player.SoftBlurredCover
import com.mwmods.wardio.tools.SoftBlur
import com.mwmods.wardio.ui.player.miniPlayerBorder
import com.mwmods.wardio.ui.utils.bounceClick
import com.mwmods.wardio.ui.utils.formatDuration
import com.mwmods.wardio.ui.utils.triggerLightVibration
import com.mwmods.wardio.ui.theme.getControlsPrimaryColor
import com.mwmods.wardio.ui.theme.skipButtonContainerColor
import com.mwmods.wardio.ui.player.ReusableSkipIcon
import com.mwmods.wardio.ui.player.PlayPauseMorphIcon
import java.util.regex.Pattern

data class LyricsLine(
    val timeMs: Long,
    val text: String,
    val isUnsynced: Boolean = false,
    // End time of this line's display window, in ms. Only meaningful for SRT (which encodes
    // a real start --> end range per block); LRC has no end marker so this stays null and the
    // line is simply considered active until the next line's start, as before.
    val endTimeMs: Long? = null
)

class LyricsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settingsManager = SettingsManager.getInstance(this)
        enableEdgeToEdge()
        // شاشة كلمات الأغاني تبقى مضاءة دائمًا طالما المستخدم بداخلها، بشكل مستقل
        // تمامًا عن إعداد "إبقاء الشاشة قيد التشغيل" (الخاص بواجهة المشغل الرئيسية فقط).
        // الفلاغ مرتبط بنافذة هذه الـ Activity وحدها، فيزول تلقائيًا بمجرد الخروج منها.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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
            val useAmoledPitchBlack = settingsManager.useAmoledPitchBlack

            WardioTheme(
                darkTheme = targetDarkTheme,
                useCustomColors = useCustomColors,
                customColorPalette = customColorPalette,
                useAmoledPitchBlack = useAmoledPitchBlack
            ) {
                LyricsScreen(onBack = { finish() }, isDarkTheme = targetDarkTheme)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LyricsScreen(onBack: () -> Unit, isDarkTheme: Boolean = false) {
    val context = LocalContext.current
    val playbackManager = remember { PlaybackManager.getInstance(context) }
    val song = playbackManager.currentSong
    if (song == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val rawLyrics = playbackManager.currentLyrics
    
    // Auto-close if lyrics are missing for too long after song change
    LaunchedEffect(song.id) {
        delay(2000) // Grace period for extraction
        if (playbackManager.currentLyrics == null) {
            onBack()
        }
    }
    
    val isPlaying = playbackManager.isPlaying
    
    var currentProgress by remember { mutableStateOf(playbackManager.getProgress()) }
    // ── حالة السحب البصري لشريط التقدم: أثناء السحب تتبع الكلمات موضع السحب مباشرة ──
    // (نفس فكرة تطبيق الويب: يتحدث العرض بصريًا لحظة التمرير، والصوت يُطبَّق فعليًا عند رفع الإصبع)
    var isLyricsSeeking by remember { mutableStateOf(false) }
    var lyricsSeekPosition by remember { mutableFloatStateOf(currentProgress) }
    val displayedLyricsProgress = if (isLyricsSeeking) lyricsSeekPosition else currentProgress
    val currentPositionMs = (song.duration * displayedLyricsProgress).toLong()
    
    val lyricsLines = remember(rawLyrics) { 
        val lines = parseLyrics(rawLyrics)
        Log.i("LyricsActivity", "Parsed ${lines.size} synced lines")
        lines
    }
    val lyricsSettings = remember { SettingsManager.getInstance(context) }
    // ── تخصيص أزرار التالي/السابق: نفس إعدادات شاشة "أزرار المشغل" في الإعدادات ──
    // (الشكل، مملوء/مفرّغ، اللون المخصّص). نقرؤها من جديد عند كل ON_RESUME حتى ينعكس أي تغيير فورًا.
    var controlsIconStyle by remember { mutableIntStateOf(lyricsSettings.controlsIconStyle) }
    var isControlsFilled by remember { mutableStateOf(lyricsSettings.isControlsFilled) }
    var useCustomControlsColor by remember { mutableStateOf(lyricsSettings.useCustomControlsColor) }
    var controlsColorPalette by remember { mutableIntStateOf(lyricsSettings.controlsColorPalette) }
    // خيار "أزرار التحكم" في إعدادات التمويه (تكييف ألوان الأزرار مع الخلفية المموّهة)
    var isBlurControlsEnabled by remember { mutableStateOf(lyricsSettings.isBlurControlsEnabled) }
    val controlsLifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(controlsLifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                controlsIconStyle = lyricsSettings.controlsIconStyle
                isControlsFilled = lyricsSettings.isControlsFilled
                useCustomControlsColor = lyricsSettings.useCustomControlsColor
                controlsColorPalette = lyricsSettings.controlsColorPalette
                isBlurControlsEnabled = lyricsSettings.isBlurControlsEnabled
            }
        }
        controlsLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { controlsLifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val listState = rememberLazyListState()
    val vibrator = remember(context) { context.getSystemService(Vibrator::class.java) }
    var textAlignIndex by remember { mutableIntStateOf(lyricsSettings.lyricsTextAlignment) }
    val alignments = listOf(TextAlign.Start, TextAlign.Center)
    var isLyricsMiniPlayerMinimized by remember { mutableStateOf(false) }
    val playNext: () -> Unit = { playbackManager.playNextFromService(startPlayback = playbackManager.isPlaying) }
    val playPrevious: () -> Unit = { playbackManager.playPreviousFromService(startPlayback = playbackManager.isPlaying) }
    // The lyrics screen keeps the device awake unconditionally while it's open — this is
    // independent of the general "Keep Screen On" app setting (SettingsActivity), which
    // defaults to off and covers the whole app. A user reading synced lyrics expects the
    // screen to stay lit for as long as they're looking at it, the same way a video player
    // keeps the screen on during playback; it shouldn't require finding and enabling a
    // separate general setting first. DisposableEffect (not LaunchedEffect) so the flag is
    // reliably cleared the moment this screen leaves composition (back press, closing the
    // lyrics view) rather than only reacting to state changes — a stray FLAG_KEEP_SCREEN_ON
    // left set after leaving this screen would keep draining battery on every other screen
    // in the app afterwards.
    DisposableEffect(Unit) {
        val window = (context as? androidx.activity.ComponentActivity)?.window
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    
    // Sync progress periodically. This runs constantly to keep the playback position updated.
    // (لا نُحدّث أثناء سحب المستخدم للشريط — نفس مبدأ isSeeking في نسخة الويب)
    LaunchedEffect(Unit) {
        while (true) {
            if (!isLyricsSeeking) {
                currentProgress = playbackManager.getProgress()
            }
            delay(250)
        }
    }
    
    // Auto-scroll to current line — only for time-synced lyrics. Unsynced lyrics have no
    // meaningful timeMs to track, so they're shown as a static, non-scrolling block instead.
    val isUnsyncedLyrics = lyricsLines.isNotEmpty() && lyricsLines.all { it.isUnsynced }
    val adjustedPositionMs = currentPositionMs.coerceAtMost(song.duration)
    val activeIndex = remember(adjustedPositionMs, lyricsLines) {
        if (isUnsyncedLyrics) -1 else lyricsLines.indexOfLast { it.timeMs <= adjustedPositionMs }.coerceAtLeast(0)
    }
    // For SRT lines (which carry a real end time), the "active" line should stop being
    // highlighted once its own subtitle window has actually ended, not just once the next
    // line's start time arrives — otherwise a line stays bold/scaled-up through any silence
    // gap between subtitle blocks, which looks stuck rather than synced. LRC lines have no
    // end marker (endTimeMs == null) so they keep the old next-line-start behavior unchanged.
    val activeLineEnded = remember(adjustedPositionMs, activeIndex, lyricsLines) {
        val endTimeMs = lyricsLines.getOrNull(activeIndex)?.endTimeMs
        endTimeMs != null && adjustedPositionMs > endTimeMs
    }
    
    LaunchedEffect(activeIndex) {
        if (lyricsLines.isNotEmpty() && !isUnsyncedLyrics) {
            listState.animateScrollToItem(
                (activeIndex - 2).coerceAtLeast(0)
            )
        }
    }

    val isBlurActive = lyricsSettings.isBlurEnabled && if (isDarkTheme) lyricsSettings.isBlurDarkMode else lyricsSettings.isBlurLightMode
    val lyricsTextColor = if (isBlurActive) Color.White else MaterialTheme.colorScheme.onSurface
    val lyricsMutedColor = if (isBlurActive) Color.White.copy(alpha = 0.3f) else MaterialTheme.colorScheme.onSurfaceVariant
    val lyricsMuted2Color = if (isBlurActive) Color.White.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant
    val lyricsMuted08Color = if (isBlurActive) Color.White.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurface

    Box(modifier = Modifier.fillMaxSize()) {
        if (isBlurActive) {
            // Blurred Background
            Box(modifier = Modifier.fillMaxSize()) {
                // [توحيد التمويه] SoftBlur بدل Modifier.blur(50.dp)
                SoftBlurredCover(
                    model = song.coverUrl ?: song.uri,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(0.5f),
                    outputSize = SoftBlur.FULLSCREEN_OUTPUT_SIZE,
                                    fullPlayer = true
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.6f),
                                    Color.Black.copy(alpha = 0.8f)
                                )
                            )
                        )
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface)
            )
        }

        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Surface(
                        shape = CircleShape,
                        color = if (isBlurActive) Color.White.copy(alpha = 0.15f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(com.mwmods.wardio.R.string.cd_back),
                                tint = if (isBlurActive) Color.White else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        song.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = lyricsTextColor,
                        maxLines = 1
                    )
                    Text(
                        song.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = lyricsMuted2Color,
                        maxLines = 1
                    )
                }
            }

            Box(modifier = Modifier.weight(1f)) {
                val isTransitioning = playbackManager.isTransitioning
                
                androidx.compose.animation.AnimatedVisibility(
                    visible = isTransitioning,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            val infiniteTransition = rememberInfiniteTransition(label = "MixingAnimation")
                            val rotation by infiniteTransition.animateFloat(
                                initialValue = 0f,
                                targetValue = 360f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(2000, easing = LinearEasing),
                                    repeatMode = RepeatMode.Restart
                                ),
                                label = "LogoRotation"
                            )
                            val bounceOffset by infiniteTransition.animateFloat(
                                initialValue = 0f,
                                targetValue = -20f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(1000, easing = FastOutSlowInEasing),
                                    repeatMode = RepeatMode.Reverse
                                ),
                                label = "TextBounce"
                            )
                            
                            Box(modifier = Modifier.size(120.dp), contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(id = com.mwmods.wardio.R.drawable.ic_logo_diamonds),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f),
                                    modifier = Modifier.fillMaxSize().graphicsLayer { rotationZ = rotation }
                                )
                                Icon(
                                    painter = painterResource(id = com.mwmods.wardio.R.drawable.ic_logo_note),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.fillMaxSize(0.6f)
                                )
                            }
                            
                            Spacer(modifier = Modifier.height(24.dp))
                            
                            val transitionText = if (playbackManager.isAutomix) {
                                stringResource(com.mwmods.wardio.R.string.transition_mixing)
                            } else {
                                stringResource(com.mwmods.wardio.R.string.transition_crossfade)
                            }
                            
                            Text(
                                text = transitionText,
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.graphicsLayer {
                                    translationY = bounceOffset
                                }
                            )
                        }
                    }
                }
                
                androidx.compose.animation.AnimatedVisibility(
                    visible = !isTransitioning,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {

            if (lyricsLines.size < 2 && !rawLyrics.isNullOrBlank()) {
                // If we found 0 or only 1 synced line, but we have a raw string, show it.
                val displayLines = rawLyrics.lines()
                    .filter { it.isNotBlank() }
                
                Box(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        displayLines.forEach { line ->
                            Text(
                                text = line,
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontSize = 20.sp,
                                    lineHeight = 28.sp,
                                    textAlign = alignments[textAlignIndex]
                                ),
                                color = lyricsMuted08Color,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                    }
                }
            } else if (lyricsLines.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        stringResource(R.string.lyrics_not_found),
                        style = MaterialTheme.typography.bodyLarge,
                        color = lyricsMuted2Color
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 100.dp, bottom = 300.dp, start = 24.dp, end = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    itemsIndexed(lyricsLines) { index, line ->
                        val isActive = index == activeIndex && !activeLineEnded
                        val isSrtLine = line.endTimeMs != null
                        val color by animateColorAsState(
                            targetValue = if (isActive) lyricsTextColor else lyricsMutedColor,
                            animationSpec = tween(300),
                            label = "LyricColor"
                        )
                        val scale by animateFloatAsState(
                            targetValue = if (isActive) 1.1f else 1.0f,
                            animationSpec = spring(Spring.DampingRatioMediumBouncy),
                            label = "LyricScale"
                        )
                        // SRT lyrics are subtitle-style captions (short, discrete blocks with a
                        // real start/end) rather than continuous song lyrics, so the active one
                        // gets a soft background "card" like a subtitle overlay, and inactive
                        // ones sit further back visually — this only applies to SRT-parsed lines
                        // (endTimeMs != null); LRC lines keep the original look untouched.
                        val srtCardAlpha by animateFloatAsState(
                            targetValue = if (isSrtLine && isActive) 1f else 0f,
                            animationSpec = tween(300),
                            label = "SrtCardAlpha"
                        )

                        // Unsynced lyrics have no real timestamps — parseLyrics() gives each
                        // line a synthetic timeMs equal to its row index (0, 1, 2, 3 ms...) just
                        // to keep lines distinct, not to represent an actual position in the
                        // song. Treating that as a real seek target sends playback to ~0ms no
                        // matter which line is tapped, which looks like the song restarting.
                        // Since there's no real timing to jump to, tapping a line in unsynced
                        // lyrics simply does nothing.
                        val onLineSeek = {
                            if (!line.isUnsynced) {
                                playbackManager.seekToTimeMs(line.timeMs)
                                if (song.duration > 0) {
                                    currentProgress = (line.timeMs.toFloat() / song.duration.toFloat()).coerceIn(0f, 1f)
                                }
                                vibrator?.triggerLightVibration()
                            }
                        }

                        if (line.text.isBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp)
                                    .bounceClick(0.95f)
                                    .clickable(
                                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                        indication = null
                                    ) { onLineSeek() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = androidx.compose.material.icons.Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = color,
                                    modifier = Modifier.size(32.dp).graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                    }
                                )
                            }
                        } else {
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontSize = if (isSrtLine) 22.sp else 24.sp,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                    textAlign = alignments[textAlignIndex],
                                    lineHeight = if (isSrtLine) 30.sp else TextUnit.Unspecified,
                                    letterSpacing = if (isSrtLine) 0.2.sp else TextUnit.Unspecified
                                ),
                                color = if (isSrtLine && isActive) MaterialTheme.colorScheme.onSurface else color,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                    }
                                    .then(
                                        if (isSrtLine) Modifier
                                            .background(
                                                color = lyricsTextColor.copy(alpha = 0.12f * srtCardAlpha),
                                                shape = RoundedCornerShape(14.dp)
                                            )
                                            .padding(horizontal = 16.dp, vertical = 10.dp)
                                        else Modifier
                                    )
                                    .bounceClick(0.95f)
                                    .clickable(
                                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                        indication = null
                                    ) { onLineSeek() }
                            )
                        }
                    }
                }
            }
            }
        }
        }

        // Mini Player
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomCenter
        ) {
            AnimatedContent(
                targetState = isLyricsMiniPlayerMinimized,
                transitionSpec = {
                    fadeIn(tween(200)) + scaleIn(initialScale = 0.8f, animationSpec = tween(300)) togetherWith
                    fadeOut(tween(150)) + scaleOut(targetScale = 0.8f, animationSpec = tween(250)) using
                    SizeTransform(clip = false) { _, _ -> tween(300) }
                },
                modifier = Modifier.fillMaxWidth(),
                label = "lyricsMiniPlayerTransition"
            ) { minimized ->
                if (minimized) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            onClick = { isLyricsMiniPlayerMinimized = false },
                            shape = CircleShape,
                            color = if (isBlurActive) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.primaryContainer,
                            tonalElevation = if (isBlurActive) 0.dp else 8.dp,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 16.dp, bottom = 24.dp)
                                .size(52.dp)
                                .shadow(6.dp, CircleShape)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (isBlurActive) {
                                    // [توحيد التمويه] SoftBlur بدل Modifier.blur(40.dp)
                                    SoftBlurredCover(
                                        model = song.coverUrl ?: song.uri,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .alpha(if (isDarkTheme) 0.2f else 0.35f)
                                    )
                                    if (!isDarkTheme) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(Color.Black.copy(alpha = 0.28f))
                                        )
                                    }
                                }
                                PlayPauseMorphIcon(
                                    isPlaying = isPlaying,
                                    tint = if (isBlurActive) Color.White else MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    }
                } else {
                    val pillMiniColor = if (isBlurActive) {
                        if (isDarkTheme) Color.Black.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.4f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                    val pillMiniIconTint = if (isBlurActive) Color.White else MaterialTheme.colorScheme.onSecondaryContainer
                    // خيار "أزرار التحكم" في إعدادات التمويه: عند تفعيله مع التمويه تأخذ أزرار المشغل
                    // نفس ألوان المشغل الكامل تمامًا (حاوية شبه شفافة + أيقونة بيضاء). عند إيقافه تبقى
                    // الألوان السابقة. الشكل (دوائر + أيقونة التشغيل المتحركة) موحّد في الحالتين.
                    val useBlurControls = isBlurActive && isBlurControlsEnabled
                    val blurPlayContainerColor = if (isDarkTheme) Color.Black.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.5f)
                    // زر التشغيل الرئيسي مميّز بلون واضح ليكون محور المشغل
                    val playFillColor = when {
                        useBlurControls -> blurPlayContainerColor
                        isBlurActive -> Color.White
                        else -> MaterialTheme.colorScheme.primary
                    }
                    // [توحيد لون الأزرار] لون أزرار التالي/السابق: اللون المخصّص من الإعدادات (إن كان مفعّلًا) يعمل هنا
                    // بنفس طريقة المشغل المصغّر والكامل تمامًا — حتى مع خلفية التمويه وسواء فُعِّل "تكييف الأزرار" أم لا
                    // (اللون يُفتَّح تلقائيًا فوق خلفية التمويه إن كان داكنًا). وإن لم يُفعَّل تبقى ألوان الشريط الحالية.
                    val skipPrimary = getControlsPrimaryColor(
                        useCustomControlsColor, controlsColorPalette, isDarkTheme,
                        onBlurBackdrop = isBlurActive
                    )
                    val skipContainerColor = if (useCustomControlsColor) {
                        skipButtonContainerColor(skipPrimary, glass = if (isBlurActive) pillMiniColor else null)
                    } else {
                        pillMiniColor
                    }
                    val skipIconTint = if (useCustomControlsColor) skipPrimary else pillMiniIconTint
                    val playIconTint = when {
                        useBlurControls -> Color.White
                        isBlurActive -> Color.Black.copy(alpha = 0.85f)
                        else -> MaterialTheme.colorScheme.onPrimary
                    }
                    val accentColor = if (isBlurActive) Color.White else MaterialTheme.colorScheme.primary

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp)
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(28.dp),
                            color = if (isBlurActive) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.primaryContainer,
                            tonalElevation = if (isBlurActive) 0.dp else 8.dp,
                            border = miniPlayerBorder(isBlurActive)
                        ) {
                            Box {
                                if (isBlurActive) {
                                    // Same cover backdrop as the mini player on the song list.
                                    MiniPlayerBackdrop(
                                        song = song,
                                        isDarkTheme = isDarkTheme,
                                        modifier = Modifier.matchParentSize()
                                    )
                                }

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    // صف التقدم: الوقت الحالي | الشريط | مدة الأغنية
                                    // (يتبع اتجاه الواجهة مثل شريط المشغل الكامل تمامًا، بدون فرض LTR)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = formatDuration(currentPositionMs),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = pillMiniIconTint.copy(alpha = 0.8f)
                                        )
                                        Box(
                                            modifier = Modifier.weight(1f),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            LinearWavyProgressIndicator(
                                                progress = { displayedLyricsProgress },
                                                modifier = Modifier.fillMaxWidth(),
                                                color = accentColor,
                                                trackColor = if (isBlurActive) Color.White.copy(alpha = 0.3f) else MaterialTheme.colorScheme.surfaceVariant,
                                                amplitude = { 1f }
                                            )
                                            val thumbTransition = rememberInfiniteTransition(label = "lyricsThumbRotation")
                                            val thumbRotation by thumbTransition.animateFloat(
                                                initialValue = 0f,
                                                targetValue = 360f,
                                                animationSpec = infiniteRepeatable(
                                                    animation = tween(2000, easing = LinearEasing),
                                                    repeatMode = RepeatMode.Restart
                                                ),
                                                label = "lyricsThumbRotation"
                                            )

                                            Slider(
                                                value = displayedLyricsProgress,
                                                onValueChange = { newValue ->
                                                    isLyricsSeeking = true
                                                    lyricsSeekPosition = newValue
                                                },
                                                onValueChangeFinished = {
                                                    playbackManager.seekTo(lyricsSeekPosition)
                                                    currentProgress = lyricsSeekPosition
                                                    isLyricsSeeking = false
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                                thumb = {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(14.dp)
                                                            .graphicsLayer {
                                                                rotationZ = if (isPlaying) thumbRotation else 0f
                                                            }
                                                            .background(color = accentColor, shape = RoundedCornerShape(5.dp))
                                                    )
                                                },
                                                colors = SliderDefaults.colors(
                                                    activeTrackColor = Color.Transparent,
                                                    inactiveTrackColor = Color.Transparent
                                                )
                                            )
                                        }
                                        Text(
                                            text = formatDuration(song.duration),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = pillMiniIconTint.copy(alpha = 0.8f)
                                        )
                                    }

                                    // صف التحكم: محاذاة النص | السابق / تشغيل / التالي | تصغير
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // Text align button
                                        Surface(
                                            onClick = {
                                                val next = (textAlignIndex + 1) % alignments.size
                                                textAlignIndex = next
                                                lyricsSettings.lyricsTextAlignment = next
                                            },
                                            shape = CircleShape,
                                            color = pillMiniColor,
                                            modifier = Modifier
                                                .size(40.dp)
                                                .bounceClick()
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = if (alignments[textAlignIndex] == TextAlign.Start) Icons.AutoMirrored.Filled.FormatAlignLeft else Icons.Default.FormatAlignCenter,
                                                    contentDescription = null,
                                                    tint = pillMiniIconTint,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.weight(1f))

                                        // Prev / PlayPause / Next
                                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                // نفس شكل أزرار المشغل الكامل: دوائر منفصلة، والتشغيل أكبرها
                                                Surface(
                                                    onClick = playPrevious,
                                                    shape = CircleShape,
                                                    color = skipContainerColor,
                                                    modifier = Modifier
                                                        .size(44.dp)
                                                        .bounceClick()
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        ReusableSkipIcon(
                                                            isNext = false,
                                                            controlsIconStyle = controlsIconStyle,
                                                            isControlsFilled = isControlsFilled,
                                                            tint = skipIconTint,
                                                            modifier = Modifier.size(24.dp)
                                                        )
                                                    }
                                                }
                                                Surface(
                                                    onClick = { if (isPlaying) playbackManager.pause() else playbackManager.resume() },
                                                    shape = CircleShape,
                                                    color = playFillColor,
                                                    modifier = Modifier
                                                        .size(54.dp)
                                                        .bounceClick()
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        PlayPauseMorphIcon(
                                                            isPlaying = isPlaying,
                                                            tint = playIconTint,
                                                            modifier = Modifier.size(28.dp)
                                                        )
                                                    }
                                                }
                                                Surface(
                                                    onClick = playNext,
                                                    shape = CircleShape,
                                                    color = skipContainerColor,
                                                    modifier = Modifier
                                                        .size(44.dp)
                                                        .bounceClick()
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        ReusableSkipIcon(
                                                            isNext = true,
                                                            controlsIconStyle = controlsIconStyle,
                                                            isControlsFilled = isControlsFilled,
                                                            tint = skipIconTint,
                                                            modifier = Modifier.size(24.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        Spacer(modifier = Modifier.weight(1f))

                                        // Minimize button — moved from the top corner into the controls row
                                        // (takes the place of the removed 1x button, keeping the row balanced)
                                        Surface(
                                            onClick = { isLyricsMiniPlayerMinimized = true },
                                            shape = CircleShape,
                                            color = pillMiniColor,
                                            modifier = Modifier
                                                .size(40.dp)
                                                .bounceClick()
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Default.KeyboardArrowDown,
                                                    contentDescription = stringResource(com.mwmods.wardio.R.string.cd_minimize),
                                                    tint = pillMiniIconTint,
                                                    modifier = Modifier.size(22.dp)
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
    }
}

private fun parseLyrics(raw: String?): List<LyricsLine> {
    if (raw == null) return emptyList()

    // SRT subtitle format: numbered blocks with "00:00:20,000 --> 00:00:24,400" timestamps.
    // Detect it before falling into LRC parsing, since its syntax is completely different.
    val srtTimePattern = Pattern.compile("(\\d{2}):(\\d{2}):(\\d{2})[.,](\\d{3})\\s*-->\\s*(\\d{2}):(\\d{2}):(\\d{2})[.,](\\d{3})")
    if (srtTimePattern.matcher(raw).find()) {
        return parseSrtLyrics(raw, srtTimePattern)
    }

    val wordLevelPattern = Pattern.compile("<(\\d{2}):(\\d{2})\\.(\\d{2,3})>")
    val labelPattern = Regex("^[A-Za-z0-9]+:\\s*")
    
    val normalizedLines = raw.lines().mapNotNull { line ->
        val wMatcher = wordLevelPattern.matcher(line)
        if (!wMatcher.find()) return@mapNotNull line

        val min = wMatcher.group(1)?.toLong() ?: return@mapNotNull null
        val sec = wMatcher.group(2)?.toLong() ?: return@mapNotNull null
        val msPart = wMatcher.group(3) ?: return@mapNotNull null
        val ms = when (msPart.length) {
            1 -> msPart.toLong() * 100
            2 -> msPart.toLong() * 10
            else -> msPart.toLong()
        }
        val totalMs = (min * 60 * 1000) + (sec * 1000) + ms

        val textOnly = wMatcher.reset(line).replaceAll("").trim()
        val cleanText = textOnly.replaceFirst(labelPattern, "").trim()
        if (cleanText.isEmpty()) return@mapNotNull null

        "[%02d:%02d.%02d]%s".format(
            totalMs / 60000, (totalMs % 60000) / 1000, (totalMs % 1000) / 10,
            cleanText
        )
    }.joinToString("\n")
    
    val lines = mutableListOf<LyricsLine>()
    val pattern = Pattern.compile("\\[(\\d{2}):(\\d{2})[.:](\\d{2,3})?\\](.*)")
    var lastTimeMs = 0L
    var hasAnyTimestamp = false

    normalizedLines.lines().forEach { line ->
        val matcher = pattern.matcher(line)
        if (matcher.find()) {
            hasAnyTimestamp = true
            val min = matcher.group(1)?.toLong() ?: 0L
            val sec = matcher.group(2)?.toLong() ?: 0L
            val msPart = matcher.group(3) ?: "00"
            val text = matcher.group(4)?.trim() ?: ""
            
            val ms = when (msPart.length) {
                1 -> msPart.toLong() * 100
                2 -> msPart.toLong() * 10
                else -> msPart.toLong()
            }
            val totalMs = (min * 60 * 1000) + (sec * 1000) + ms
            lastTimeMs = totalMs
            
            if (!text.startsWith("[ti:") && !text.startsWith("[ar:") && !text.startsWith("[al:") && !text.startsWith("[by:")) {
                lines.add(LyricsLine(totalMs, text))
            }
        } else {
            val trimmed = line.trim()
            if (trimmed.isNotEmpty() && !trimmed.startsWith("[")) {
                lines.add(LyricsLine(lastTimeMs, trimmed))
            }
        }
    }

    // Unsynced lyrics: no timestamps found anywhere in the file. Rather than stacking every
    // line on timeMs=0 (which the synced-lyrics UI would render as a jumbled single instant),
    // return it as one line per row that the UI can present as a plain, non-auto-scrolling list.
    if (!hasAnyTimestamp) {
        return normalizedLines.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapIndexed { index, text -> LyricsLine(index * 1L, text, isUnsynced = true) }
    }
    
    val sorted = lines.sortedBy { it.timeMs }.toMutableList()
    if (sorted.isNotEmpty() && sorted[0].timeMs > 2000) {
        sorted.add(0, LyricsLine(0, ""))
    }
    
    return sorted
}

private fun parseSrtLyrics(raw: String, timePattern: Pattern): List<LyricsLine> {
    val lines = mutableListOf<LyricsLine>()
    val blocks = raw.replace("\r\n", "\n").split(Regex("\n\\s*\n"))

    for (block in blocks) {
        val blockLines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (blockLines.isEmpty()) continue

        // Find the timestamp line within this block (skip the leading numeric index line, if present)
        val timeLineIndex = blockLines.indexOfFirst { timePattern.matcher(it).find() }
        if (timeLineIndex == -1) continue

        val matcher = timePattern.matcher(blockLines[timeLineIndex])
        if (!matcher.find()) continue

        val startH = matcher.group(1)?.toLong() ?: 0L
        val startM = matcher.group(2)?.toLong() ?: 0L
        val startS = matcher.group(3)?.toLong() ?: 0L
        val startMs = matcher.group(4)?.toLong() ?: 0L
        val startTotalMs = (startH * 3600 + startM * 60 + startS) * 1000 + startMs

        val endH = matcher.group(5)?.toLong() ?: 0L
        val endM = matcher.group(6)?.toLong() ?: 0L
        val endS = matcher.group(7)?.toLong() ?: 0L
        val endMsPart = matcher.group(8)?.toLong() ?: 0L
        val endTotalMs = (endH * 3600 + endM * 60 + endS) * 1000 + endMsPart

        val textLines = blockLines.drop(timeLineIndex + 1)
        val text = textLines
            .joinToString(" ") { it.replace(Regex("<[^>]*>"), "") }
            .trim()
            .let(::stripNonLyricAnnotations)

        if (text.isNotEmpty()) {
            lines.add(LyricsLine(startTotalMs, text, endTimeMs = endTotalMs))
        }
    }

    val sorted = lines.sortedBy { it.timeMs }.toMutableList()
    if (sorted.isNotEmpty() && sorted[0].timeMs > 2000) {
        sorted.add(0, LyricsLine(0, ""))
    }
    return sorted
}

// SRT files (especially auto-generated captions) often include non-lyric annotations such as
// "[Music]", "(instrumental)", "♪ ♪", or sound-effect descriptions in place of actual words.
// These should never be shown as lyrics. This strips them out; if a line is nothing but such
// an annotation, the whole line becomes empty and is dropped by the caller.
private val nonLyricAnnotationPattern = Pattern.compile(
    "(\\[[^\\]]*\\])" +          // [Music], [Applause], [Instrumental], ...
    "|(\\([^)]*\\))" +            // (music playing), (inaudible), ...
    "|(♪+[^♪]*♪+)" +               // ♪ ... ♪ musical-note-delimited spans
    "|(^\\s*♪+\\s*$)",             // a line that is only musical note symbols
    Pattern.CASE_INSENSITIVE
)

private fun stripNonLyricAnnotations(text: String): String {
    return nonLyricAnnotationPattern.matcher(text).replaceAll(" ")
        .replace(Regex("\\s+"), " ")
        .trim()
}

