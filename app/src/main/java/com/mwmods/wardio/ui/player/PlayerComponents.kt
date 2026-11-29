package com.mwmods.wardio.ui.player

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.animation.graphics.ExperimentalAnimationGraphicsApi
import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Scale
import com.mwmods.wardio.R
import com.mwmods.wardio.tools.PlaybackManager
import com.mwmods.wardio.tools.SoftBlur
import com.mwmods.wardio.tools.SoftBlurTransformation
import com.mwmods.wardio.tools.SettingsManager
import com.mwmods.wardio.tools.Song
import com.mwmods.wardio.ui.data.Album
import com.mwmods.wardio.ui.components.SongCoverImage
import com.mwmods.wardio.ui.components.VinylRecordAsyncCover
import com.mwmods.wardio.ui.components.WaveformVisualizer
import com.mwmods.wardio.ui.sheets.AddToPlaylistDialog
import com.mwmods.wardio.ui.sheets.PlayerOptionsBottomSheet
import com.mwmods.wardio.ui.sheets.QueueBottomSheet
import com.mwmods.wardio.ui.sheets.VisualizerSettingsBottomSheet
import com.mwmods.wardio.ui.theme.getControlsPrimaryColor
import com.mwmods.wardio.ui.theme.skipButtonContainerColor
import com.mwmods.wardio.ui.utils.CoverPathShape
import com.mwmods.wardio.ui.utils.CoverShapes
import com.mwmods.wardio.ui.utils.bounceClick
import com.mwmods.wardio.ui.utils.formatDuration
import com.mwmods.wardio.ui.utils.songSwipeGestures
import com.mwmods.wardio.ui.viewmodels.MusicViewModel
import java.io.File
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AlbumStackedCarousel(
    albums: List<Album>,
    onAlbumClick: (Album) -> Unit,
    bottomPadding: Dp,
    activePlaylistId: Long? = null
) {
    val initialPage = remember(activePlaylistId, albums) {
        if (activePlaylistId != null) {
            val idx = albums.indexOfFirst { it.id == activePlaylistId }
            if (idx >= 0) idx else 0
        } else 0
    }
    val pagerState = rememberPagerState(pageCount = { albums.size })

    LaunchedEffect(activePlaylistId) {
        if (initialPage > 0) {
            pagerState.scrollToPage(initialPage)
        }
    }

    VerticalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 32.dp, bottom = bottomPadding + 32.dp),
        pageSpacing = (-240).dp
    ) { page ->
        val album = albums[page]
        val pageOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
        val absPageOffset = abs(pageOffset)

        val scale = 1f - (absPageOffset * 0.1f).coerceIn(0f, 0.4f)
        val alpha = if (pageOffset > 3f || pageOffset < -1f) 0f else (1f - (absPageOffset * 0.3f)).coerceIn(0f, 1f)
        val translationY = if (pageOffset > 0) {
            (pageOffset * 60.dp.value)
        } else {
            -(pageOffset * 300.dp.value)
        }

        val zIndex = 100f - absPageOffset
        val isPlaying = album.id == activePlaylistId

        Box(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    this.alpha = alpha
                    this.translationY = translationY
                    this.shadowElevation = if (pageOffset == 0f) 16f else 4f
                }
                .zIndex(zIndex)
                .fillMaxWidth(0.75f)
                .aspectRatio(0.85f)
                .clickable { onAlbumClick(album) },
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxSize()
            ) {
                Box {
                    AsyncImage(
                        model = album.coverUrl ?: album.albumArtUri ?: R.drawable.ic_wardio_placeholder,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ) {
                            Text(
                                text = album.name,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                    }

                    if (isPlaying) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.4f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(64.dp),
                                tint = Color.White
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))
                                )
                            ),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Text(
                            text = album.artist,
                            color = Color.White,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FullPlayer(
    song: Song,
    isPlaying: Boolean,
    progress: Float,
    onProgressChange: (Float) -> Unit,
    onTogglePlay: () -> Unit,
    onMinimize: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onRefreshSongs: (() -> Unit)? = null,
    onSyncFavorite: ((Long, Boolean) -> Unit)? = null,
    showWaveform: Boolean,
    onToggleWaveform: () -> Unit,
    visualizerData: FloatArray,
    coverShape: Int,
    coverScale: Float,
    coverSpin: Boolean,
    coverVinylEffect: Boolean,
    controlsIconStyle: Int,
    isControlsFilled: Boolean,
    useCustomControlsColor: Boolean,
    controlsColorPalette: Int,
    onShowLyrics: () -> Unit,
    onRequestAudioPermission: () -> Unit,
    onArtistClick: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val settingsManager = remember { SettingsManager.getInstance(context) }


    val activity = context as? Activity

    var isGesturesEnabled by remember { mutableStateOf(settingsManager.isGesturesEnabled) }
    var swipeUpAction by remember { mutableIntStateOf(settingsManager.swipeUpAction) }
    // Live state owned by PlaybackManager, so the glow reacts instantly to the switch in the
    // visualizer sheet and works even when both visualizer strips are turned off.
    val isCoverGlowEnabled = PlaybackManager.getInstance(context).isCoverGlowEnabled
    // Beat energy for the glow (0..1). Only the State object is held here; CoverGlow reads its value
    // in the draw phase, so the player does not recompose on every audio frame because of it.
    val coverGlowEnergy = PlaybackManager.getInstance(context).coverGlowEnergy.collectAsState()
    // The visualizer style / auto-cycle state is owned by PlaybackManager (shared with the mini player).
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isGesturesEnabled = settingsManager.isGesturesEnabled
                swipeUpAction = settingsManager.swipeUpAction
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Auto-cycle through visualizer styles while the visualizer is shown and the setting is enabled.
    VisualizerAutoCycleEffect(PlaybackManager.getInstance(context), showWaveform)

    val isCinematic = settingsManager.isCinematicPlayerEnabled

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    DisposableEffect(isCinematic, isLandscape) {
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (isCinematic || isLandscape) {
                controller.hide(WindowInsetsCompat.Type.statusBars())
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsetsCompat.Type.statusBars())
            }
        }
        onDispose {
            if (isCinematic || isLandscape) {
                val window = activity?.window
                if (window != null) {
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    controller.show(WindowInsetsCompat.Type.statusBars())
                }
            }
        }
    }

    val playbackManager = remember { PlaybackManager.getInstance(context) }
    val sheetPeekHeight = 0.dp
    val sheetFullHeight = 0.dp

    var showQueueSheet by remember { mutableStateOf(false) }
    var showOptionsSheet by remember { mutableStateOf(false) }
    var showAddToPlaylistInPlayer by remember { mutableStateOf(false) }
    var showVolumeBar by remember { mutableStateOf(false) }
    var showSpeedBar by remember { mutableStateOf(false) }
    var showVisualizerSettings by remember { mutableStateOf(false) }
    // Set instead of calling showVisualizerSettings = true directly from the options
    // sheet's onClick. PlayerOptionsBottomSheet is a ModalBottomSheet with its own close
    // animation; flipping showOptionsSheet=false and showVisualizerSettings=true in the
    // same click used to start that close animation and the new sheet's open animation
    // at the same time, so the two sheets briefly fought on screen and the tap read as
    // sluggish/delayed even though the click itself fired instantly. Waiting one beat
    // (below) lets the options sheet's dismiss animation actually finish first.
    var pendingVisualizerSettings by remember { mutableStateOf(false) }

    LaunchedEffect(pendingVisualizerSettings) {
        if (pendingVisualizerSettings) {
            delay(220)
            pendingVisualizerSettings = false
            showVisualizerSettings = true
        }
    }

    val scope = rememberCoroutineScope()
    val pillAnim = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        pillAnim.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow
            )
        )
    }

    fun retriggerPillAnim() {
        scope.launch {
            pillAnim.snapTo(0f)
            pillAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessLow
                )
            )
        }
    }

    LaunchedEffect(showVolumeBar) {
        if (showVolumeBar) {
            delay(3000)
            showVolumeBar = false
            retriggerPillAnim()
        }
    }

    LaunchedEffect(showSpeedBar) {
        if (showSpeedBar) {
            delay(3000)
            showSpeedBar = false
            retriggerPillAnim()
        }
    }
    val density = LocalDensity.current
    val peekHeightPx = with(density) { sheetPeekHeight.toPx() }
    val fullHeightPx = with(density) { sheetFullHeight.toPx() }


    val infiniteTransition = rememberInfiniteTransition(label = "CoverAnimation")
    val scale by infiniteTransition.animateFloat(
        initialValue = 1.1f,
        targetValue = 1.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(24000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "Scale"
    )
    val orbitX by infiniteTransition.animateFloat(
        initialValue = -0.05f,
        targetValue = 0.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(23000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "OrbitX"
    )
    val orbitY by infiniteTransition.animateFloat(
        initialValue = -0.04f,
        targetValue = 0.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(29000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "OrbitY"
    )

    val isSystemDark = isSystemInDarkTheme()
    val isDarkTheme = when (settingsManager.themeMode) {
        1 -> false
        2 -> true
        else -> isSystemDark
    }

    val hasBlurBackground = settingsManager.isBlurEnabled &&
        (if (isCinematic) settingsManager.isBlurCinematicMode
        else if (isDarkTheme) settingsManager.isBlurDarkMode else settingsManager.isBlurLightMode)
    val useBlurControls = hasBlurBackground && settingsManager.isBlurControlsEnabled

    val blurContainerColor = if (isDarkTheme) Color.Black.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.4f)
    val blurPlayContainerColor = if (isDarkTheme) Color.Black.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.5f)

    val infiniteSpinTransition = rememberInfiniteTransition(label = "PlayerCoverSpin")
    val spinRotation by infiniteSpinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "SpinAnimation"
    )


    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
    ) {
        if (!isCinematic && hasBlurBackground) {
            // [توحيد التمويه] نفس أسلوب المشغل المصغر (SoftBlur) بدل Modifier.blur(80.dp)
            SoftBlurredCover(
                model = song.coverUrl ?: song.uri,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(if (isDarkTheme) 0.2f else 0.35f),
                fullPlayer = true,
                outputSize = SoftBlur.FULLSCREEN_OUTPUT_SIZE,
                fallbackRes = R.drawable.ic_artwork_fallback
            )
            if (!isDarkTheme) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.28f))
                )
            }
        }

        if (isCinematic) {
            val cinematicTransform: @Composable (Modifier) -> Modifier = { mod ->
                mod.clipToBounds().graphicsLayer {
                    val dim = size.width.coerceAtMost(size.height)
                    translationX = orbitX * dim
                    translationY = orbitY * dim
                    scaleX = scale
                    scaleY = scale
                }
            }

            Crossfade(targetState = song.id, animationSpec = tween(400)) { _ ->
                val request = remember(song.id) {
                    ImageRequest.Builder(context)
                        .data(song.coverUrl ?: song.uri)
                        .crossfade(true)
                        .fallback(R.drawable.ic_artwork_fallback)
                        .error(R.drawable.ic_artwork_fallback)
                        .build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    modifier = cinematicTransform(Modifier.fillMaxSize()),
                    contentScale = ContentScale.Crop
                )
            }

            if (hasBlurBackground) {
                val blurGradientBrush = if (isLandscape) {
                    Brush.horizontalGradient(
                        0.00f to Color.Transparent,
                        0.35f to Color.Transparent,
                        0.45f to Color.Black.copy(alpha = 0.3f),
                        0.55f to Color.Black.copy(alpha = 0.6f),
                        0.70f to Color.Black.copy(alpha = 0.85f),
                        1.00f to Color.Black.copy(alpha = 0.95f)
                    )
                } else {
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.35f to Color.Transparent,
                        0.45f to Color.Black.copy(alpha = 0.3f),
                        0.55f to Color.Black.copy(alpha = 0.6f),
                        0.70f to Color.Black.copy(alpha = 0.85f),
                        1.00f to Color.Black.copy(alpha = 0.95f)
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                        .drawWithContent {
                            drawContent()
                            drawRect(brush = blurGradientBrush, blendMode = BlendMode.DstIn)
                        }
                ) {
                    Crossfade(targetState = song.id, animationSpec = tween(400)) { _ ->
                        // [توحيد التمويه] SoftBlur بدل Modifier.blur(80.dp)
                        SoftBlurredCover(
                            model = song.coverUrl ?: song.uri,
                            modifier = cinematicTransform(Modifier.fillMaxSize()),
                            fullPlayer = true,
                            outputSize = SoftBlur.FULLSCREEN_OUTPUT_SIZE,
                            fallbackRes = R.drawable.ic_artwork_fallback
                        )
                    }
                }
            } else {
                val surf = MaterialTheme.colorScheme.surface
                val mAlpha = if (isDarkTheme) 0.6f else 0.3f
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            if (isLandscape) {
                                Brush.horizontalGradient(
                                    0.00f to Color.Transparent,
                                    0.30f to Color.Transparent,
                                    0.45f to surf.copy(alpha = mAlpha * 0.3f),
                                    0.50f to surf.copy(alpha = mAlpha * 0.8f),
                                    0.55f to surf,
                                    1.00f to surf
                                )
                            } else {
                                Brush.verticalGradient(
                                    0.00f to Color.Transparent,
                                    0.10f to Color.Transparent,
                                    0.25f to surf.copy(alpha = mAlpha * 0.2f),
                                    0.35f to surf.copy(alpha = mAlpha * 0.5f),
                                    0.42f to surf.copy(alpha = mAlpha * 0.85f),
                                    0.48f to surf.copy(alpha = mAlpha + (1f - mAlpha) * 0.4f),
                                    0.52f to surf.copy(alpha = mAlpha + (1f - mAlpha) * 0.75f),
                                    0.56f to surf.copy(alpha = mAlpha + (1f - mAlpha) * 0.9f),
                                    0.60f to surf,
                                    1.00f to surf
                                )
                            }
                        )
                )
            }
        }

        val coverSection: @Composable () -> Unit = {
            if (isCinematic) {
                Spacer(modifier = Modifier.height(16.dp))

                Box(
                    modifier = Modifier
                        .aspectRatio(1f)
                        .fillMaxWidth()
                        .scale(coverScale)
                        .songSwipeGestures(
                            enabled = isGesturesEnabled,
                            onNext = onNext,
                            onPrevious = onPrevious
                        ),

                )
            } else {
                Spacer(modifier = Modifier.height(16.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .scale(coverScale)
                        .songSwipeGestures(
                            enabled = isGesturesEnabled,
                            onNext = onNext,
                            onPrevious = onPrevious
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    val coverClipShape = CoverShapes.of(coverShape, 28.dp, 0.dp)
                    if (isCoverGlowEnabled) {
                        // التوهج يتبع شكل الغلاف الحقيقي (دائري / مربع / مربع بحواف مدوّرة)
                        // بدل مربع ثابت، ويُرسم مباشرة على الـ Canvas دون graphicsLayer.alpha
                        // (الذي كان ينشئ طبقة خارج الشاشة تقصّ التوهج عند حدود المربع).
                        // الطاقة تأتي من تدفق مخصّص للتوهج (جهير الأغنية) لا من متوسط أعمدة العرض.
                        CoverGlow(
                            energy = coverGlowEnergy,
                            isCircle = coverShape == 2,
                            cornerRadius = if (coverShape == 0) 28.dp else 0.dp,
                            pathShape = coverClipShape as? CoverPathShape,
                            color = if (useBlurControls) Color.White else MaterialTheme.colorScheme.primary,
                            maxSpread = 22.dp,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    if (coverShape == 2 && coverVinylEffect) {
                        VinylRecordAsyncCover(
                            model = song.coverUrl ?: song.uri,
                            rotation = if (coverSpin && isPlaying) spinRotation else 0f,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        val activeShape = coverClipShape
                        Surface(
                            shape = activeShape,
                            modifier = Modifier
                                .fillMaxSize()
                                .rotate(if (coverShape == 2 && coverSpin && isPlaying) spinRotation else 0f),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            tonalElevation = 8.dp
                        ) {
                            SongCoverImage(
                                coverUrl = song.coverUrl ?: song.uri,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                shape = activeShape,
                                iconScale = 0.68f
                            )
                        }
                    }
                }
            }
        }

        val controlsSection: @Composable () -> Unit = {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    horizontalAlignment = Alignment.Start
                ) {
                    Text(
                        song.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        textAlign = TextAlign.Start,
                        color = if (useBlurControls) Color.White else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth().basicMarquee()
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = if (useBlurControls) blurContainerColor else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(percent = 50),
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .widthIn(max = 280.dp)
                                .clickable { onArtistClick?.invoke(song.artist) }
                        ) {
                            Text(
                                song.artist,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (useBlurControls) Color.White else MaterialTheme.colorScheme.onPrimaryContainer,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                textAlign = TextAlign.Start,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).basicMarquee()
                            )
                        }

                        if (settingsManager.isBitrateOnPlayer && song.format.isNotEmpty()) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                color = if (useBlurControls) blurContainerColor else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                shape = RoundedCornerShape(percent = 50),
                            ) {
                                Text(
                                    text = if (song.bitrate != null) "${song.format} | ${song.bitrate / 1000}kbps" else song.format,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (useBlurControls) Color.White else MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                val pillBg = if (useBlurControls) blurContainerColor else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                val isShuffling = playbackManager.isShuffle
                val shuffleIconColor = if (isShuffling) {
                    if (useBlurControls) Color.White else MaterialTheme.colorScheme.primary
                } else {
                    if (useBlurControls) Color.White.copy(alpha = 0.5f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = { playbackManager.toggleShuffle() },
                        shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp, topEnd = 4.dp, bottomEnd = 4.dp),
                        color = pillBg,
                        modifier = Modifier.size(48.dp).bounceClick()
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Shuffle,
                                contentDescription = stringResource(R.string.option_shuffle),
                                tint = shuffleIconColor,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            playbackManager.toggleFavorite { updatedSong ->
                                onSyncFavorite?.invoke(updatedSong.id, updatedSong.isFavorite)
                            }
                        },
                        shape = RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 24.dp, bottomEnd = 24.dp),
                        color = pillBg,
                        modifier = Modifier.size(48.dp).bounceClick()
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (song.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = stringResource(R.string.option_favorite),
                                tint = if (song.isFavorite) {
                                    if (useBlurControls) Color.White else MaterialTheme.colorScheme.primary
                                } else {
                                    if (useBlurControls) Color.White.copy(alpha = 0.5f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                },
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }

            Column {
                // ── فصل التحديث البصري عن تطبيق الـ seek الفعلي على الصوت ──
                // أثناء السحب: نعرض الموضع الجديد فقط بصريًا (لا قفزة صوت مع كل حركة إصبع).
                // عند رفع الإصبع (onValueChangeFinished): تُطبَّق القفزة الفعلية مرة واحدة فقط.
                var isSeeking by remember { mutableStateOf(false) }
                var seekPosition by remember { mutableFloatStateOf(progress) }

                // إذا لم يكن المستخدم يسحب حاليًا، نتبع موضع التشغيل الحقيقي القادم من الخارج
                val displayedProgress = if (isSeeking) seekPosition else progress

                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    LinearWavyProgressIndicator(
                        progress = { displayedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        color = if (useBlurControls) Color.White else MaterialTheme.colorScheme.primary,
                        trackColor = if (useBlurControls) Color.White.copy(alpha = 0.3f) else MaterialTheme.colorScheme.surfaceVariant,
                        amplitude = { 1f }
                    )

                    val infiniteTransition = rememberInfiniteTransition(label = "thumbRotation")
                    val rotation by infiniteTransition.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(2000, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart
                        ),
                        label = "thumbRotation"
                    )

                    Slider(
                        value = displayedProgress,
                        onValueChange = { newValue ->
                            // بصري فقط أثناء السحب — بدون أي مساس بالصوت
                            isSeeking = true
                            seekPosition = newValue
                        },
                        onValueChangeFinished = {
                            // يُطبَّق القفز الفعلي مرة واحدة فقط عند رفع الإصبع
                            onProgressChange(seekPosition)
                            isSeeking = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                        thumb = {
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .graphicsLayer {
                                        rotationZ = if (isPlaying) rotation else 0f
                                    }
                                    .background(color = if (useBlurControls) Color.White else MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(5.dp))
                            )
                        },
                        colors = SliderDefaults.colors(
                            activeTrackColor = Color.Transparent,
                            inactiveTrackColor = Color.Transparent
                        )
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                        .padding(top = 2.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = if (useBlurControls) blurContainerColor else MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(percent = 50)
                    ) {
                        Text(
                            text = formatDuration((song.duration * displayedProgress).toLong()),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (useBlurControls) Color.White else MaterialTheme.colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }

                    Surface(
                        color = if (useBlurControls) blurContainerColor else MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(percent = 50)
                    ) {
                        Text(
                            text = formatDuration(song.duration),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (useBlurControls) Color.White else MaterialTheme.colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            // [توحيد لون الأزرار] اللون المخصّص له الأولوية دائمًا ويعمل مع "تكييف الأزرار" وبدونه، تمامًا كما في
            // المشغل المصغّر ومشغل الكلمات. التكييف يحدّد شكل الحاوية فقط (زجاجية)، أما اللون فمن الإعداد المخصّص.
            val activePrimary = getControlsPrimaryColor(
                useCustomControlsColor, controlsColorPalette,
                onBlurBackdrop = hasBlurBackground
            )
            val activeContainerColor = when {
                useCustomControlsColor -> skipButtonContainerColor(activePrimary, glass = if (useBlurControls) blurContainerColor else null)
                useBlurControls -> blurContainerColor
                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
            }
            val activeIconTint = when {
                useCustomControlsColor -> activePrimary
                useBlurControls -> Color.White
                else -> MaterialTheme.colorScheme.onSurface
            }

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = onPrevious,
                        shape = CircleShape,
                        color = activeContainerColor,
                        modifier = Modifier.size(64.dp).bounceClick()
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            ReusableSkipIcon(
                                isNext = false,
                                controlsIconStyle = controlsIconStyle,
                                isControlsFilled = isControlsFilled,
                                tint = activeIconTint,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                    }

                    @OptIn(ExperimentalAnimationGraphicsApi::class)
                    Surface(
                        onClick = onTogglePlay,
                        shape = CircleShape,
                        color = if (useBlurControls) blurPlayContainerColor else MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(80.dp).bounceClick()
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            val avd = AnimatedImageVector.animatedVectorResource(R.drawable.avd_play_pause_morph)
                            Icon(
                                painter = rememberAnimatedVectorPainter(avd, atEnd = isPlaying),
                                contentDescription = stringResource(R.string.cd_play_pause),
                                modifier = Modifier.size(40.dp),
                                tint = if (useBlurControls) Color.White else MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    Surface(
                        onClick = onNext,
                        shape = CircleShape,
                        color = activeContainerColor,
                        modifier = Modifier.size(64.dp).bounceClick()
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            ReusableSkipIcon(
                                isNext = true,
                                controlsIconStyle = controlsIconStyle,
                                isControlsFilled = isControlsFilled,
                                tint = activeIconTint,
                                modifier = Modifier.size(36.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = if (isLandscape) Modifier.height(12.dp) else Modifier.width(16.dp))

            AnimatedContent(
                targetState = Pair(showVolumeBar, showSpeedBar),
                transitionSpec = {
                    // Without an explicit sizeTransform, AnimatedContent clips the incoming
                    // content to the outgoing content's size during the crossfade. The volume
                    // row is a single short row; the speed+pitch content below it is taller
                    // (speed row + spacer + pitch row + pitch slider). That clip was cutting
                    // the pitch slider off and, worse, letting it overlap/steal touches from
                    // the speed buttons above it instead of laying out below them. Allow the
                    // container to resize to whichever state is target/current so taller
                    // content (the speed+pitch column) gets the full height it needs.
                    fadeIn() togetherWith fadeOut() using SizeTransform(clip = false)
                },
                label = "BarsTransition"
            ) { (isVolumeVisible, isSpeedVisible) ->
                if (isVolumeVisible) {
                    var sliderValue by remember { mutableStateOf(playbackManager.currentVolumePercent) }

                    LaunchedEffect(playbackManager.currentVolumePercent) {
                        sliderValue = playbackManager.currentVolumePercent
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier.width(48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (sliderValue == 0f) Icons.AutoMirrored.Filled.VolumeOff else if (sliderValue < 0.5f) Icons.AutoMirrored.Filled.VolumeDown else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = null,
                                tint = if (hasBlurBackground) Color.White else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        Slider(
                            value = sliderValue,
                            onValueChange = {
                                sliderValue = it
                                playbackManager.setVolume(it)
                            },
                            thumb = {},
                            modifier = Modifier.weight(0.5f),
                            colors = SliderDefaults.colors(
                                activeTrackColor = if (hasBlurBackground) Color.White else MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = if (hasBlurBackground) Color.White.copy(alpha = 0.3f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                            )
                        )

                        Box(
                            modifier = Modifier.width(48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "${(sliderValue * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (hasBlurBackground) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else if (isSpeedVisible) {
                    var speedValue by remember { mutableStateOf(playbackManager.playbackSpeed) }

                    LaunchedEffect(playbackManager.playbackSpeed) {
                        speedValue = playbackManager.playbackSpeed
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        val speedSteps = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

                        Surface(
                            shape = CircleShape,
                            color = if (hasBlurBackground) blurContainerColor else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                speedSteps.forEach { speedOption ->
                                    val isSelected = Math.abs(speedOption - speedValue) < 0.05f
                                    Surface(
                                        onClick = {
                                            speedValue = speedOption
                                            playbackManager.updatePlaybackSpeed(speedOption)
                                        },
                                        shape = CircleShape,
                                        color = if (isSelected) if (hasBlurBackground) Color.White else MaterialTheme.colorScheme.primary else Color.Transparent,
                                        contentColor = if (isSelected) if (hasBlurBackground) Color.Black.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onPrimary else if (hasBlurBackground) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = if (speedOption == 1.0f) "1x" else "${speedOption}x",
                                            style = MaterialTheme.typography.labelSmall,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(vertical = 8.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        AnimatedVisibility(visible = settingsManager.isOptionsBarVisible) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 32.dp)
                                    .graphicsLayer {
                                        scaleX = pillAnim.value
                                        scaleY = pillAnim.value
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val buttonBg = if (useBlurControls) blurContainerColor else MaterialTheme.colorScheme.surfaceContainerHigh

                                    PlayerActionButton(
                                        icon = playbackManager.currentOutputIcon,
                                        label = playbackManager.currentOutputName,
                                        onClick = { showVolumeBar = true },
                                        useBlurControls = useBlurControls,
                                        containerColor = buttonBg
                                    )

                                    PlayerActionButton(
                                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                                        label = stringResource(R.string.player_queue),
                                        onClick = { showQueueSheet = true },
                                        useBlurControls = useBlurControls,
                                        containerColor = buttonBg
                                    )

                                    PlayerActionButton(
                                        icon = Icons.Default.Speed,
                                        label = stringResource(R.string.option_speed),
                                        onClick = { showSpeedBar = true },
                                        useBlurControls = useBlurControls,
                                        containerColor = buttonBg
                                    )

                                    val waveformActiveColor = if (useBlurControls) Color.White else MaterialTheme.colorScheme.primary
                                    val waveformTint by animateColorAsState(
                                        targetValue = if (showWaveform) {
                                            waveformActiveColor
                                        } else if (useBlurControls) {
                                            Color.White
                                        } else {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        },
                                        label = "waveformTint"
                                    )
                                    val waveformBg by animateColorAsState(
                                        targetValue = if (showWaveform) {
                                            waveformActiveColor.copy(alpha = 0.18f)
                                        } else {
                                            buttonBg
                                        },
                                        label = "waveformBg"
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = waveformBg,
                                        modifier = Modifier
                                            .size(36.dp)
                                            .bounceClick()
                                            .combinedClickable(
                                                onClick = {
                                                    val hasAudioPermission = ContextCompat.checkSelfPermission(
                                                        context,
                                                        Manifest.permission.RECORD_AUDIO
                                                    ) == PackageManager.PERMISSION_GRANTED
                                                    if (!hasAudioPermission) {
                                                        onRequestAudioPermission()
                                                    } else {
                                                        playbackManager.toggleFullPlayerVisualizer()
                                                    }
                                                },
                                                onDoubleClick = {
                                                    val hasAudioPermission = ContextCompat.checkSelfPermission(
                                                        context,
                                                        Manifest.permission.RECORD_AUDIO
                                                    ) == PackageManager.PERMISSION_GRANTED
                                                    if (hasAudioPermission) {
                                                        if (!showWaveform) {
                                                            playbackManager.toggleFullPlayerVisualizer()
                                                        }
                                                        playbackManager.updateVisualizerStyle(
                                                            (playbackManager.visualizerStyle + 1) % PlaybackManager.VISUALIZER_STYLE_COUNT
                                                        )
                                                    } else {
                                                        onRequestAudioPermission()
                                                    }
                                                }
                                            )
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                            Icon(
                                                imageVector = Icons.Default.Audiotrack,
                                                contentDescription = stringResource(R.string.option_visualizer),
                                                modifier = Modifier.size(20.dp),
                                                tint = waveformTint
                                            )
                                        }
                                    }

                                    PlayerActionButton(
                                        icon = Icons.Default.MoreHoriz,
                                        label = stringResource(R.string.player_options),
                                        onClick = { showOptionsSheet = true },
                                        useBlurControls = useBlurControls,
                                        containerColor = buttonBg
                                    )

                                    val hasLyrics = playbackManager.currentLyrics != null
                                    val lyricsTint by animateColorAsState(
                                        targetValue = if (hasLyrics) {
                                            if (useBlurControls) Color.White else MaterialTheme.colorScheme.onSecondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                                        },
                                        label = "lyricsTint"
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = buttonBg,
                                        modifier = Modifier.size(36.dp).bounceClick()
                                    ) {
                                        IconButton(
                                            onClick = onShowLyrics,
                                            enabled = hasLyrics
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Lyrics,
                                                contentDescription = stringResource(R.string.option_lyrics),
                                                modifier = Modifier.size(20.dp),
                                                tint = lyricsTint
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        IconButton(
                            onClick = { settingsManager.isOptionsBarVisible = !settingsManager.isOptionsBarVisible },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = if (settingsManager.isOptionsBarVisible) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                                contentDescription = if (settingsManager.isOptionsBarVisible) stringResource(R.string.hide_options) else stringResource(R.string.show_options),
                                tint = if (useBlurControls) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    var totalDragY = 0f
                    var gestureConsumed = false
                    detectDragGestures(
                        onDragStart = {
                            totalDragY = 0f
                            gestureConsumed = false
                        },
                        onDrag = { _, dragAmount ->
                            if (!gestureConsumed) {
                                totalDragY += dragAmount.y
                                val absY = abs(totalDragY)
                                val absX = abs(dragAmount.x)
                                if (absY > 60 && absY > absX * 1.5f) {
                                    if (totalDragY > 0) {
                                        onMinimize()
                                    } else {
                                        when (swipeUpAction) {
                                            1 -> showQueueSheet = true
                                            2 -> {
                                                val eqIntent = android.content.Intent(context, com.mwmods.wardio.ui.activities.EqualizerActivity::class.java)
                                                context.startActivity(eqIntent)
                                            }
                                            3 -> showAddToPlaylistInPlayer = true
                                            4 -> {
                                                try {
                                                    val file = File(song.path)
                                                    if (file.exists()) {
                                                        val contentUri = FileProvider.getUriForFile(
                                                            context,
                                                            "com.mwmods.wardio.fileprovider",
                                                            file
                                                        )
                                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                            type = "audio/*"
                                                            putExtra(Intent.EXTRA_STREAM, contentUri)
                                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                        }
                                                        context.startActivity(Intent.createChooser(shareIntent, context.getString(R.string.option_share)))
                                                    }
                                                } catch (e: Exception) {}
                                            }
                                        }
                                    }
                                    gestureConsumed = true
                                }
                            }
                        }
                    )
                }
        ) {
            if (showWaveform) {
                // With the reflection on, the strip is taller (120dp): the effect keeps ~84dp on top
                // and the remaining ~36dp below its baseline show the faded reflection.
                val showReflection = playbackManager.isVisualizerReflection
                WaveformVisualizer(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .height(if (showReflection) 120.dp else 80.dp)
                        .fillMaxWidth()
                        .alpha(0.6f),
                    magnitudes = visualizerData,
                    color = if (useBlurControls) Color.White else MaterialTheme.colorScheme.primary,
                    style = playbackManager.visualizerStyle,
                    mirror = playbackManager.isVisualizerMirror,
                    reflection = showReflection
                )
            }

            if (isLandscape) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 24.dp, bottom = 24.dp, start = 48.dp, end = 48.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f).padding(end = 32.dp), contentAlignment = Alignment.Center) {
                        coverSection()
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceEvenly
                    ) {
                        controlsSection()
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 48.dp, bottom = 24.dp, start = 24.dp, end = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    coverSection()
                    controlsSection()
                }
            }
        }

        if (showQueueSheet) {
            QueueBottomSheet(
                playbackManager = playbackManager,
                onDismiss = { showQueueSheet = false }
            )
        }

        if (showOptionsSheet) {
            PlayerOptionsBottomSheet(
                playbackManager = playbackManager,
                showWaveform = showWaveform,
                onToggleWaveform = onToggleWaveform,
                onRefreshSongs = onRefreshSongs,
                onSyncFavorite = onSyncFavorite,
                onDismiss = { showOptionsSheet = false },
                onAddToPlaylistClick = {
                    showOptionsSheet = false
                    showAddToPlaylistInPlayer = true
                },
                onShowVisualizerSettings = {
                    showOptionsSheet = false
                    pendingVisualizerSettings = true
                },
                onShowLyrics = {
                    showOptionsSheet = false
                    onShowLyrics()
                }
            )
        }

        if (showAddToPlaylistInPlayer) {
            val currentSongState = playbackManager.currentSong
            if (currentSongState != null) {
                val musicViewModel: MusicViewModel = viewModel()
                LaunchedEffect(Unit) {
                    musicViewModel.loadPlaylists()
                }
                AddToPlaylistDialog(
                    song = currentSongState,
                    viewModel = musicViewModel,
                    playbackManager = playbackManager,
                    onDismiss = {
                        showAddToPlaylistInPlayer = false
                        playbackManager.checkPlaylistStatus()
                        onRefreshSongs?.invoke()
                    }
                )
            }
        }

        if (showVisualizerSettings) {
            VisualizerSettingsBottomSheet(
                playbackManager = playbackManager,
                onClose = { showVisualizerSettings = false },
                onRequestPermission = onRequestAudioPermission
            )
        }
    }
}

@Composable
fun PlayerActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    useBlurControls: Boolean = false,
    containerColor: Color = Color.Transparent,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        modifier = modifier.size(36.dp).bounceClick()
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = label,
                modifier = Modifier.size(20.dp),
                tint = if (useBlurControls) Color.White else MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

/**
 * Auto-cycles the visualizer style while [active] (a visualizer strip is on screen) and the
 * auto-cycle setting is on. Shared by the full player and the mini player: the style lives in
 * [PlaybackManager], so whichever player is on screen drives the same state.
 */
@Composable
private fun VisualizerAutoCycleEffect(playbackManager: PlaybackManager, active: Boolean) {
    val context = LocalContext.current
    val settings = remember { SettingsManager.getInstance(context) }
    val autoCycle = playbackManager.isVisualizerAutoCycle
    LaunchedEffect(active, autoCycle) {
        if (active && autoCycle) {
            while (true) {
                delay(settings.visualizerCycleIntervalSeconds.coerceAtLeast(1) * 1000L)
                playbackManager.advanceVisualizerStyle()
            }
        }
    }
}

@Composable
fun MiniPlayer(
    song: Song,
    isPlaying: Boolean,
    showWaveform: Boolean,
    visualizerData: FloatArray,
    currentOutputIcon: ImageVector,
    coverShape: Int,
    coverScale: Float,
    coverSpin: Boolean,
    coverVinylEffect: Boolean,
    controlsIconStyle: Int,
    isControlsFilled: Boolean,
    useCustomControlsColor: Boolean,
    controlsColorPalette: Int,
    shape: Shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    hasBlurBackground: Boolean = false,
    isDarkTheme: Boolean = false,
    progress: Float? = null,
    onTogglePlay: () -> Unit,
    onExpand: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSearchClick: (() -> Unit)? = null,
    onScrollToCurrent: (() -> Unit)? = null,
    onMinimize: (() -> Unit)? = null
) {
    val infiniteSpinTransition = rememberInfiniteTransition(label = "MiniPlayerSpin")
    val spinRotation by infiniteSpinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "SpinAnimation"
    )

    val miniContext = LocalContext.current
    val miniPlaybackManager = remember { PlaybackManager.getInstance(miniContext) }
    // The mini player has its own auto-cycle: FullPlayer isn't composed while this is on screen.
    VisualizerAutoCycleEffect(miniPlaybackManager, showWaveform)
    // لون زرّي التالي/السابق: نفس الدالة المشتركة مع المشغل الكامل ومشغل الكلمات (يُفتَّح تلقائيًا فوق خلفية التمويه).
    // زر التشغيل وشريط التقدم يبقيان بلون الإعداد الأصلي بلا تفتيح حتى تبقى الأيقونة البيضاء واضحة داخل زر التشغيل.
    val activePrimary = getControlsPrimaryColor(useCustomControlsColor, controlsColorPalette)
    val skipAccent = getControlsPrimaryColor(
        useCustomControlsColor, controlsColorPalette,
        onBlurBackdrop = hasBlurBackground
    )
    val pillMiniIconTint = if (useCustomControlsColor) {
        skipAccent
    } else if (hasBlurBackground) {
        Color.White
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(78.dp)
            .shadow(elevation = if (hasBlurBackground) 4.dp else 8.dp, shape = shape, spotColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
            .clip(shape)
            .pointerInput(Unit) {
                var totalDragX = 0f
                var totalDragY = 0f
                detectDragGestures(
                    onDragStart = {
                        totalDragX = 0f
                        totalDragY = 0f
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        totalDragX += dragAmount.x
                        totalDragY += dragAmount.y
                    },
                    onDragEnd = {
                        if (totalDragY > 50f && kotlin.math.abs(totalDragY) > kotlin.math.abs(totalDragX)) {
                            onMinimize?.invoke()
                        } else if (totalDragX < -50f) {
                            onNext()
                        } else if (totalDragX > 50f) {
                            onPrevious()
                        }
                    }
                )
            }
            .clickable { onExpand() },
        shape = shape,
        color = if (hasBlurBackground) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = if (hasBlurBackground) 0.dp else 4.dp,
        border = miniPlayerBorder(hasBlurBackground)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (hasBlurBackground) {
                MiniPlayerBackdrop(
                    song = song,
                    isDarkTheme = isDarkTheme,
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (showWaveform) {
                // Was alpha 0.20 + blur(16.dp) in primary color: the strip was almost invisible on
                // the cover backdrop. Sharp, ~40% opaque, and white over the dark cover backdrop
                // (like the full player) so the effect is clearly visible while the title and
                // controls drawn on top stay readable.
                WaveformVisualizer(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(0.40f),
                    magnitudes = visualizerData,
                    color = if (hasBlurBackground) Color.White else MaterialTheme.colorScheme.primary,
                    style = miniPlaybackManager.visualizerStyle,
                    mirror = miniPlaybackManager.isVisualizerMirror
                )
            }

            // Top real-time playback progress bar
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .align(Alignment.TopCenter),
                    color = if (useCustomControlsColor) activePrimary else MaterialTheme.colorScheme.primary,
                    trackColor = Color.Transparent
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 1. Cover Art Box
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .scale(coverScale),
                    contentAlignment = Alignment.Center
                ) {
                    if (coverShape == 2 && coverVinylEffect) {
                        VinylRecordAsyncCover(
                            model = song.coverUrl ?: song.uri,
                            rotation = if (coverSpin && isPlaying) spinRotation else 0f,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        val activeShape = CoverShapes.of(coverShape, 14.dp, 4.dp)
                        Surface(
                            shape = activeShape,
                            modifier = Modifier
                                .fillMaxSize()
                                .shadow(3.dp, activeShape)
                                .rotate(if (coverShape == 2 && coverSpin && isPlaying) spinRotation else 0f),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            SongCoverImage(
                                coverUrl = song.coverUrl ?: song.uri,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                shape = activeShape,
                                iconScale = 0.70f
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                // 2. Song Information (Title & Artist)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 4.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = song.title,
                        modifier = Modifier.basicMarquee(),
                        color = if (hasBlurBackground) Color.White else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = currentOutputIcon,
                            contentDescription = null,
                            tint = if (hasBlurBackground) Color.White.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = song.artist,
                            modifier = Modifier
                                .basicMarquee()
                                .weight(1f, fill = false),
                            color = if (hasBlurBackground) Color.White.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1
                        )
                    }
                }

                // 3. Essential Playback Controls (Previous, Play/Pause, Next)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Previous track
                        IconButton(
                            onClick = onPrevious,
                            modifier = Modifier
                                .size(38.dp)
                                .bounceClick()
                        ) {
                            ReusableSkipIcon(
                                isNext = false,
                                controlsIconStyle = controlsIconStyle,
                                isControlsFilled = isControlsFilled,
                                tint = pillMiniIconTint,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        // Play/Pause prominent action button
                        Surface(
                            onClick = onTogglePlay,
                            shape = CircleShape,
                            color = if (useCustomControlsColor) activePrimary else MaterialTheme.colorScheme.primary,
                            contentColor = if (useCustomControlsColor) Color.White else MaterialTheme.colorScheme.onPrimary,
                            shadowElevation = 4.dp,
                            modifier = Modifier
                                .size(46.dp)
                                .bounceClick()
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                // نفس التحوّل المتحرك بين التشغيل والإيقاف المستخدم في المشغل الكامل
                                PlayPauseMorphIcon(
                                    isPlaying = isPlaying,
                                    tint = if (useCustomControlsColor) Color.White else MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }

                        // Next track
                        IconButton(
                            onClick = onNext,
                            modifier = Modifier
                                .size(38.dp)
                                .bounceClick()
                        ) {
                            ReusableSkipIcon(
                                isNext = true,
                                controlsIconStyle = controlsIconStyle,
                                isControlsFilled = isControlsFilled,
                                tint = pillMiniIconTint,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * [توحيد التمويه] صورة الغلاف الضبابية الموحّدة لكل البرنامج.
 * التمويه يتم أثناء التحميل (SoftBlurTransformation على صورة صغيرة) بدل Modifier.blur الذي يعمل
 * على أندرويد 12+ فقط ويترك الغلاف حاداً في الأجهزة الأقدم. النتيجة متطابقة على أي جهاز.
 * استخدمها مع alpha / تدرج داكن فوقها حسب الحاجة.
 */
@Composable
fun SoftBlurredCover(
    model: Any?,
    modifier: Modifier = Modifier,
    level: Int? = null,
    outputSize: Int = SoftBlur.OUTPUT_SIZE,
    fallbackRes: Int = R.drawable.ic_wardio_placeholder,
    fullPlayer: Boolean = false
) {
    val context = LocalContext.current
    // النسبة من الإعدادات: المشغل الأساسي/الخلفيات الكبيرة أو المشغل المصغر.
    val settings = remember { SettingsManager.getInstance(context) }
    val effectiveLevel = level ?: if (fullPlayer) settings.playerBlurLevel else settings.miniPlayerBlurLevel
    val effectiveSize = SoftBlur.outputSizeForLevel(effectiveLevel, outputSize)
    val request = remember(model, effectiveLevel, effectiveSize, fallbackRes) {
        ImageRequest.Builder(context)
            .data(model ?: fallbackRes)
            .size(effectiveSize)
            .scale(Scale.FILL)
            .allowHardware(false)
            .transformations(SoftBlurTransformation(SoftBlur.radiusForLevel(effectiveLevel), effectiveSize))
            .crossfade(true)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Crop
    )
}

/**
 * Shared backdrop of the mini players (song list and lyrics screen): the blurred song cover,
 * shown clearly enough to be recognisable, with a dark gradient on top so the white text and
 * controls stay readable on any cover.
 */
@Composable
fun MiniPlayerBackdrop(
    song: Song,
    isDarkTheme: Boolean,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        SoftBlurredCover(
            model = song.coverUrl ?: song.uri,
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (isDarkTheme) 0.55f else 0.65f)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Black.copy(alpha = if (isDarkTheme) 0.20f else 0.30f),
                            Color.Black.copy(alpha = if (isDarkTheme) 0.55f else 0.50f)
                        )
                    )
                )
        )
    }
}

/** Hairline highlight around a cover-backed mini player; none when the plain color is used. */
fun miniPlayerBorder(hasBlurBackground: Boolean): BorderStroke? =
    if (hasBlurBackground) BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)) else null

@Composable
fun MiniPlayerMinimized(
    song: Song,
    coverShape: Int,
    coverScale: Float,
    coverSpin: Boolean,
    coverVinylEffect: Boolean,
    hasBlurBackground: Boolean = false,
    isDarkTheme: Boolean = false,
    isPlaying: Boolean = false,
    onRestore: () -> Unit,
    onExpandPlayer: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val vibrator = remember(context) { context.getSystemService(Vibrator::class.java) }
    val coroutineScope = rememberCoroutineScope()
    val offsetY = remember { Animatable(0f) }
    var hasVibrated by remember { mutableStateOf(false) }

    // Visual double-bounce hint animation when miniplayer is minimized to indicate swipe up
    LaunchedEffect(Unit) {
        offsetY.animateTo(
            targetValue = -36f,
            animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing)
        )
        offsetY.animateTo(
            targetValue = -8f,
            animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)
        )
        offsetY.animateTo(
            targetValue = -36f,
            animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing)
        )
        offsetY.animateTo(
            targetValue = 0f,
            animationSpec = spring(dampingRatio = 0.5f, stiffness = 300f)
        )
    }

    val dragModifier = Modifier.pointerInput(Unit) {
        detectVerticalDragGestures(
            onDragStart = {
                hasVibrated = false
            },
            onDragEnd = {
                coroutineScope.launch {
                    val reachedLimit = hasVibrated || offsetY.value <= -50f
                    if (reachedLimit) {
                        if (onExpandPlayer != null) {
                            onExpandPlayer()
                        } else {
                            onRestore()
                        }
                    }
                    offsetY.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(dampingRatio = 0.5f, stiffness = 350f)
                    )
                    hasVibrated = false
                }
            },
            onDragCancel = {
                coroutineScope.launch {
                    offsetY.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 350f))
                    hasVibrated = false
                }
            },
            onVerticalDrag = { change, dragAmount ->
                change.consume()
                val rawOffset = offsetY.value + dragAmount
                val clampedOffset = if (rawOffset < -55f) {
                    -55f + (rawOffset + 55f) * 0.35f
                } else {
                    rawOffset
                }.coerceIn(-85f, 0f)

                if (clampedOffset <= -50f && !hasVibrated) {
                    hasVibrated = true
                    vibrator?.let {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            it.vibrate(VibrationEffect.createOneShot(28, VibrationEffect.DEFAULT_AMPLITUDE))
                        } else {
                            @Suppress("DEPRECATION")
                            it.vibrate(28)
                        }
                    }
                }

                coroutineScope.launch {
                    offsetY.snapTo(clampedOffset)
                }
            }
        )
    }

    val infiniteSpinTransition = rememberInfiniteTransition(label = "MiniSpin")
    val spinRotation by infiniteSpinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "SpinAnim"
    )

    Surface(
        onClick = onRestore,
        shape = CircleShape,
        color = if (hasBlurBackground) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.primaryContainer,
        tonalElevation = if (hasBlurBackground) 0.dp else 8.dp,
        modifier = modifier
            .offset { IntOffset(0, offsetY.value.roundToInt()) }
            .then(dragModifier)
            .size(52.dp)
            .scale(coverScale)
            .shadow(6.dp, CircleShape)
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (hasBlurBackground) {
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
            if (coverShape == 2 && coverVinylEffect) {
                VinylRecordAsyncCover(
                    model = song.coverUrl ?: song.uri,
                    rotation = if (coverSpin && isPlaying) spinRotation else 0f,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                val activeShape = CoverShapes.of(coverShape, 8.dp, 0.dp)
                Surface(
                    shape = activeShape,
                    modifier = Modifier
                        .fillMaxSize()
                        .rotate(if (coverShape == 2 && coverSpin && isPlaying) spinRotation else 0f),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    SongCoverImage(
                        coverUrl = song.coverUrl ?: song.uri,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        shape = activeShape,
                        iconScale = 0.68f
                    )
                }
            }
        }
    }
}

/**
 * أشكال أزرار التالي/السابق المخصّصة (غير الافتراضي)، مفتاحها هو قيمة [SettingsManager.controlsIconStyle].
 * لكل شكل: الرسم المفرّغ، والرسم المملوء، وإزاحة بصرية أفقية بالـ dp (للمثلثات فقط، ليبدو الشكل متوسطًا بصريًا).
 * الشكل 0 هو الافتراضي (أيقونات Material) ولا يحتاج إدخالًا هنا.
 */
private class SkipIconStyle(val outlined: Int, val filled: Int, val optical: Float)

private val SkipIconStyles: Map<Int, SkipIconStyle> = mapOf(
    1 to SkipIconStyle(R.drawable.play_2, R.drawable.play_2_filled, 2f),
    2 to SkipIconStyle(R.drawable.play_3, R.drawable.play_3_filled, 2f),
    3 to SkipIconStyle(R.drawable.play_4, R.drawable.play_4_filled, 0f), // مثلث + شريط بحواف دائرية
    4 to SkipIconStyle(R.drawable.play_5, R.drawable.play_5_filled, 0f), // مثلثان (تقديم سريع)
    5 to SkipIconStyle(R.drawable.play_6, R.drawable.play_6_filled, 0f), // سهم زاوية + شريط
    6 to SkipIconStyle(R.drawable.play_7, R.drawable.play_7_filled, 0f), // سهما زاوية
    7 to SkipIconStyle(R.drawable.play_8, R.drawable.play_8_filled, 0f)  // سهم طويل + شريط
)

/** عدد أشكال الأزرار المتاحة في شاشة التخصيص (الافتراضي + المخصّصة). */
const val SKIP_ICON_STYLE_COUNT = 8

/**
 * أيقونة تشغيل/إيقاف متحركة (تحوّل بين المثلث والشريطين) مشتركة بين المشغل المصغّر وشاشة الكلمات.
 * تُرسم دائمًا بنظام LTR: في الواجهة العربية (RTL) كان المثلث ينعكس إلى ◀ خارج أغلفة LTR الخاصة بصفوف الأزرار.
 */
@OptIn(ExperimentalAnimationGraphicsApi::class)
@Composable
fun PlayPauseMorphIcon(
    isPlaying: Boolean,
    tint: Color,
    modifier: Modifier = Modifier
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        val avd = AnimatedImageVector.animatedVectorResource(R.drawable.avd_play_pause_morph)
        Icon(
            painter = rememberAnimatedVectorPainter(avd, atEnd = isPlaying),
            contentDescription = stringResource(R.string.cd_play_pause),
            modifier = modifier,
            tint = tint
        )
    }
}

@Composable
fun ReusableSkipIcon(
    isNext: Boolean,
    controlsIconStyle: Int,
    isControlsFilled: Boolean,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val style = SkipIconStyles[controlsIconStyle]
    if (style != null) {
        val optical = if (isNext) style.optical.dp else (-style.optical).dp
        // السابق = الشكل نفسه معكوسًا أفقيًا
        val flipModifier = if (!isNext) Modifier.scale(scaleX = -1f, scaleY = 1f) else Modifier
        Icon(
            painter = painterResource(if (isControlsFilled) style.filled else style.outlined),
            contentDescription = null,
            tint = tint,
            modifier = modifier.offset(x = optical).then(flipModifier)
        )
    } else {
        val vector = if (isControlsFilled) {
            if (isNext) Icons.Default.SkipNext else Icons.Default.SkipPrevious
        } else {
            if (isNext) Icons.Outlined.SkipNext else Icons.Outlined.SkipPrevious
        }
        Icon(
            imageVector = vector,
            contentDescription = null,
            tint = tint,
            modifier = modifier
        )
    }
}

/**
 * هالة توهج تتفاعل مع الصوت خلف الغلاف.
 *
 * - الغلاف الدائري: تدرّج شعاعي يبدأ من حافة الدائرة نفسها ويتلاشى للخارج.
 * - الغلاف المربع / المدوّر: طبقات متراكمة من مستطيلات مدوّرة تكبر تدريجيًا فتعطي
 *   هالة ناعمة تلتف حول الشكل الحقيقي (نصف قطر الزاوية ينمو مع الطبقة).
 *
 * [energy] هي طاقة الإيقاع (0..1) المحسوبة في PlaybackManager من طيف الصوت الخام
 * (الجهير + الوسط المنخفض) مع كاشف بدايات النبضات وتطبيع تلقائي على علو صوت الأغنية. تصلنا
 * 10–20 مرة في الثانية، فنستوفيها هنا بمعدل تحديث الشاشة ليكون الحراك سلسًا، ونقرأ القيمة داخل
 * مرحلة الرسم فقط فلا يحدث recomposition مع كل إطار.
 *
 * [maxSpread] أقصى امتداد للهالة خارج الغلاف: يجب ألا يتجاوز هامش المشغّل حول الغلاف،
 * وإلا قصّت حافة الشاشة الهالة بخط حاد عند الذروة. القوة تُنقل عبر الشفافية والامتداد معًا.
 *
 * لا تعتمد على Modifier.blur ولا RenderEffect، فتعمل على كل الأجهزة وكل إصدارات أندرويد.
 */
@Composable
private fun CoverGlow(
    energy: State<Float>,
    isCircle: Boolean,
    cornerRadius: Dp,
    color: Color,
    maxSpread: Dp,
    pathShape: CoverPathShape? = null,
    modifier: Modifier = Modifier
) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(energy) {
        snapshotFlow { energy.value }.collectLatest { target ->
            shown.animateTo(
                targetValue = target.coerceIn(0f, 1f),
                animationSpec = tween(60, easing = LinearEasing)
            )
        }
    }
    Box(
        modifier = modifier.drawWithCache {
            // مسار الشكل المخصّص يُبنى مرة واحدة لكل حجم، لا في كل إطار
            val glowPath = pathShape?.buildPath(size)
            onDrawBehind {
            val e = shown.value
            val coverRadius = size.minDimension / 2f
            val spread = maxSpread.toPx() * (0.5f + 0.5f * e)
            // مستوى سكون خافت عند الصمت، ويصعد إلى 0.7 عند ذروة الإيقاع
            val peakAlpha = (0.20f + 0.50f * e).coerceIn(0f, 0.7f)

            if (glowPath != null) {
                // أشكال مخصّصة (قلب، نجمة...): حلقات عريضة تتراكم حول حافة الشكل نفسه
                val layers = 16
                val layerColor = color.copy(alpha = 1f - (1f - peakAlpha).pow(1f / layers))
                for (i in layers downTo 1) {
                    val grow = spread * (i / layers.toFloat()).pow(1.7f)
                    drawPath(
                        path = glowPath,
                        color = layerColor,
                        style = Stroke(width = 2f * grow, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
            } else if (isCircle) {
                val outer = coverRadius + spread
                val edge = coverRadius / outer
                fun at(x: Float) = edge + (1f - edge) * x
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to color.copy(alpha = peakAlpha),
                        edge to color.copy(alpha = peakAlpha),
                        at(0.12f) to color.copy(alpha = peakAlpha * 0.62f),
                        at(0.35f) to color.copy(alpha = peakAlpha * 0.30f),
                        at(0.65f) to color.copy(alpha = peakAlpha * 0.10f),
                        1f to Color.Transparent,
                        center = center,
                        radius = outer
                    ),
                    radius = outer,
                    center = center
                )
            } else {
                val layers = 24
                val corner = cornerRadius.toPx()
                // alpha لكل طبقة بحيث يتراكم عند حافة الغلاف إلى peakAlpha تقريبًا
                val layerColor = color.copy(alpha = 1f - (1f - peakAlpha).pow(1f / layers))
                for (i in layers downTo 1) {
                    val grow = spread * (i / layers.toFloat()).pow(1.7f)
                    drawRoundRect(
                        color = layerColor,
                        topLeft = Offset(-grow, -grow),
                        size = Size(size.width + 2f * grow, size.height + 2f * grow),
                        cornerRadius = CornerRadius(corner + grow)
                    )
                }
            }
            }
        }
    )
}
