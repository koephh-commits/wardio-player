package com.mwmods.wardio.ui.queue

import android.content.Context
import android.content.res.Configuration
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.mwmods.wardio.R
import com.mwmods.wardio.tools.PlaybackManager
import com.mwmods.wardio.tools.Song
import kotlinx.coroutines.delay
import kotlin.math.floor
import kotlin.math.roundToInt

// ═══════════════════════════════════════════════════════════════════
//  Floating "Play next" queue bubble  (ported from the web version)
//  ─────────────────────────────────────────────────────────────────
//  • Shows up by itself as soon as a song is queued with "Play next",
//    hides by itself when the queue is empty again.
//  • Draggable anywhere on the screen (position is remembered); a plain
//    tap opens the queue sheet.
//  • The ring around the "MW" monogram follows the progress of the song
//    that is playing; the badge shows how many songs are waiting.
//  • The sheet lists the waiting songs: tap a name to play it now, drag
//    the handle to reorder, ✕ removes one, "Clear all" empties the queue.
// ═══════════════════════════════════════════════════════════════════

private const val PREFS_NAME = "wardio_queue_bubble"
private const val KEY_X = "pos_x"
private const val KEY_Y = "pos_y"

private val ROW_HEIGHT = 52.dp
private val LIST_PAD_TOP = 6.dp
private val LIST_PAD_BOTTOM = 14.dp
private val LIST_PAD_H = 8.dp
private val ROW_GAP = 2.dp      // vertical inset of each row "card" inside its 52dp slot
private val ROW_RADIUS = 12.dp
private val DANGER = Color(0xFFFF5252)

private class SongListHolder {
    var songs: List<Song> = emptyList()
}

@Composable
fun QueueBubbleHost(
    playbackManager: PlaybackManager,
    playbackProgress: Float,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val queued = playbackManager.getQueuedAhead()
    // Save the session as soon as the queue changes (add / remove / reorder / clear), not only on
    // pause or every 5 s, so closing or killing the app right after never loses it.
    val queuedIdsKey = queued.map { it.id }
    LaunchedEffect(queuedIdsKey) { playbackManager.savePlaybackState() }
    var showSheet by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    // The sheet closes by itself when the queue runs dry (same as the web version).
    LaunchedEffect(queued.isEmpty()) {
        if (queued.isEmpty()) {
            showSheet = false
            showClearConfirm = false
        }
    }

    // Keep the last non-empty list so the sheet can fade out still showing its songs.
    val lastShown = remember { SongListHolder() }
    if (queued.isNotEmpty()) lastShown.songs = queued

    val config = LocalConfiguration.current
    val landscapeCompact = config.orientation == Configuration.ORIENTATION_LANDSCAPE && config.screenHeightDp <= 500
    val density = LocalDensity.current
    val slidePx = with(density) { 12.dp.roundToPx() }

    BoxWithConstraints(modifier = modifier) {
        val boundsW = constraints.maxWidth
        val boundsH = constraints.maxHeight
        val insetTop = WindowInsets.statusBars.getTop(density)
        val insetBottom = WindowInsets.navigationBars.getBottom(density)

        QueueBubble(
            count = queued.size,
            progress = playbackProgress,
            boundsW = boundsW,
            boundsH = boundsH,
            insetTop = insetTop,
            insetBottom = insetBottom,
            onClick = { if (queued.isNotEmpty()) showSheet = true }
        )

        // Dimmed background (tap = close)
        AnimatedVisibility(
            visible = showSheet,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(220))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.6f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { showSheet = false }
            )
        }

        // The sheet itself
        AnimatedVisibility(
            visible = showSheet,
            modifier = Modifier.align(if (landscapeCompact) Alignment.Center else Alignment.BottomCenter),
            enter = fadeIn(tween(220)) + slideInVertically(tween(240)) { slidePx },
            exit = fadeOut(tween(220)) + slideOutVertically(tween(240)) { slidePx }
        ) {
            QueueSheet(
                songs = if (queued.isNotEmpty()) queued else lastShown.songs,
                landscapeCompact = landscapeCompact,
                onClose = { showSheet = false },
                onPlay = { song ->
                    showSheet = false
                    playbackManager.playQueuedSong(song)
                },
                onRemove = { song -> playbackManager.removeFromQueue(song.id) },
                onClearAll = { showClearConfirm = true },
                onMove = { from, to -> playbackManager.moveQueuedSong(from, to) }
            )
        }
    }

    // Back button closes the sheet first (registered only while it is open, so it wins over
    // the other back handlers of the screen).
    if (showSheet) {
        BackHandler { showSheet = false }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            text = { Text(stringResource(R.string.queue_clear_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    playbackManager.clearQueuedAhead()
                    Toast.makeText(context, R.string.queue_cleared, Toast.LENGTH_SHORT).show()
                }) {
                    Text(stringResource(R.string.queue_clear_all), color = DANGER)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

// ───────────────────────────────────────────────────────────────────
//  The floating circle
// ───────────────────────────────────────────────────────────────────

@Composable
private fun QueueBubble(
    count: Int,
    progress: Float,
    boundsW: Int,
    boundsH: Int,
    insetTop: Int,
    insetBottom: Int,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val compact = LocalConfiguration.current.screenWidthDp <= 340
    val sizeDp = if (compact) 50.dp else 56.dp
    val sizePx = with(density) { sizeDp.toPx() }
    val marginPx = with(density) { 8.dp.toPx() }
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    fun clampX(x: Float): Float =
        x.coerceIn(marginPx, maxOf(marginPx, boundsW - sizePx - marginPx))

    fun clampY(y: Float): Float =
        y.coerceIn(insetTop + marginPx, maxOf(insetTop + marginPx, boundsH - insetBottom - sizePx - marginPx))

    fun savePos(x: Float, y: Float) {
        prefs.edit().putFloat(KEY_X, x).putFloat(KEY_Y, y).apply()
    }

    // Saved position, or top-right just below the header (same default as the web version).
    var posX by remember {
        mutableFloatStateOf(
            if (prefs.contains(KEY_X)) prefs.getFloat(KEY_X, 0f)
            else boundsW - sizePx - with(density) { 16.dp.toPx() }
        )
    }
    var posY by remember {
        mutableFloatStateOf(
            if (prefs.contains(KEY_Y)) prefs.getFloat(KEY_Y, 0f)
            else insetTop + with(density) { 90.dp.toPx() }
        )
    }
    var dragging by remember { mutableStateOf(false) }

    // The bubble leaving the screen (queue emptied) or the screen being resized cancels any drag
    // in progress without a "drag ended" callback: never stay stuck in the dragging look.
    LaunchedEffect(count > 0, boundsW, boundsH) { dragging = false }

    // Screen rotated / resized: pull the bubble back inside the screen (it glides there).
    LaunchedEffect(boundsW, boundsH, insetTop, insetBottom, sizePx) {
        val cx = clampX(posX)
        val cy = clampY(posY)
        if (cx != posX || cy != posY) {
            posX = cx
            posY = cy
            savePos(cx, cy)
        }
    }

    val moveSpec: AnimationSpec<Float> =
        if (dragging) snap() else spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow)
    val shownX by animateFloatAsState(clampX(posX), moveSpec, label = "queueBubbleX")
    val shownY by animateFloatAsState(clampY(posY), moveSpec, label = "queueBubbleY")

    // Keep the last count so the badge doesn't flash "0" while the bubble fades out.
    val lastCount = remember { intArrayOf(0) }
    if (count > 0) lastCount[0] = count
    val shownCount = if (count > 0) count else lastCount[0]

    val surface = MaterialTheme.colorScheme.surface
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val elevation by animateDpAsState(if (dragging) 14.dp else 8.dp, label = "queueBubbleElevation")
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(300, easing = LinearEasing),
        label = "queueBubbleProgress"
    )
    val description = stringResource(R.string.queue_bubble_cd)

    // The bubble is positioned with absolute coordinates (independent of RTL).
    Box(
        modifier = Modifier
            .fillMaxSize()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place(shownX.roundToInt(), shownY.roundToInt())
                }
            }
    ) {
        AnimatedVisibility(
            visible = count > 0,
            enter = fadeIn(tween(220)) + scaleIn(tween(220), initialScale = 0.7f),
            exit = fadeOut(tween(220)) + scaleOut(tween(220), targetScale = 0.7f)
        ) {
            Box(
                modifier = Modifier
                    .size(sizeDp)
                    .semantics(mergeDescendants = true) { contentDescription = description }
                    .pointerInput(boundsW, boundsH, insetTop, insetBottom, sizePx) {
                        detectDragGestures(
                            onDragStart = { dragging = true },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                posX = clampX(posX + dragAmount.x)
                                posY = clampY(posY + dragAmount.y)
                            },
                            onDragEnd = {
                                dragging = false
                                savePos(posX, posY)
                            },
                            onDragCancel = {
                                dragging = false
                                savePos(posX, posY)
                            }
                        )
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onClick
                    )
            ) {
                // Round body with ring + monogram
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .shadow(elevation, CircleShape)
                        .background(surface, CircleShape)
                        .border(
                            width = if (dragging) 2.dp else 1.dp,
                            color = if (dragging) primary else onSurface.copy(alpha = 0.06f),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    val trackColor = onSurface.copy(alpha = 0.12f)
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        // Same geometry as the web ring: radius 25 and stroke 3.2 on a 56 grid.
                        val unit = size.width / 56f
                        val strokeWidth = 3.2f * unit
                        val radius = 25f * unit
                        val inset = 28f * unit - radius
                        drawCircle(
                            color = trackColor,
                            radius = radius,
                            style = Stroke(width = strokeWidth)
                        )
                        if (animatedProgress > 0f) {
                            drawArc(
                                color = primary,
                                startAngle = -90f,
                                sweepAngle = 360f * animatedProgress,
                                useCenter = false,
                                topLeft = Offset(inset, inset),
                                size = Size(radius * 2f, radius * 2f),
                                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                            )
                        }
                    }
                    Text(
                        text = "MW",
                        maxLines = 1,
                        softWrap = false,
                        style = TextStyle(
                            brush = Brush.linearGradient(0f to onSurface, 0.6f to primary, 1f to primary),
                            fontFamily = FontFamily.Serif,
                            fontStyle = FontStyle.Italic,
                            fontWeight = FontWeight.Bold,
                            fontSize = if (compact) 13.sp else 15.sp,
                            letterSpacing = if (compact) (-1.2).sp else (-1.5).sp
                        )
                    )
                }

                // Count badge (top corner, slightly outside the circle)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 4.dp, y = (-4).dp)
                        .background(surface, RoundedCornerShape(11.dp))
                        .padding(2.dp)
                        .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                        .background(primary, RoundedCornerShape(9.dp))
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (shownCount > 99) "99+" else shownCount.toString(),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                    )
                }
            }
        }
    }
}

// ───────────────────────────────────────────────────────────────────
//  The queue sheet
// ───────────────────────────────────────────────────────────────────

@Composable
private fun QueueSheet(
    songs: List<Song>,
    landscapeCompact: Boolean,
    onClose: () -> Unit,
    onPlay: (Song) -> Unit,
    onRemove: (Song) -> Unit,
    onClearAll: () -> Unit,
    onMove: (Int, Int) -> Unit
) {
    val screenH = LocalConfiguration.current.screenHeightDp.dp
    val maxH = if (landscapeCompact) screenH - 20.dp else minOf(screenH * 0.78f, 640.dp)
    val shape = if (landscapeCompact) RoundedCornerShape(18.dp)
    else RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    val widthMod = if (landscapeCompact) Modifier.widthIn(min = 340.dp, max = 440.dp)
    else Modifier
        .fillMaxWidth()
        .widthIn(max = 500.dp)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        modifier = widthMod
            .heightIn(max = maxH)
            // Swallow taps on the sheet so they never reach the dimmed background.
            .pointerInput(Unit) { detectTapGestures { } },
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 16.dp
    ) {
        Column {
            // ── Header ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (landscapeCompact) 14.dp else 16.dp,
                        end = if (landscapeCompact) 14.dp else 16.dp,
                        top = if (landscapeCompact) 10.dp else 14.dp,
                        bottom = if (landscapeCompact) 8.dp else 12.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.queue_sheet_title),
                        color = onSurface,
                        fontSize = if (landscapeCompact) 15.sp else 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    if (songs.isNotEmpty()) {
                        Text(
                            text = "(${songs.size})",
                            color = secondary,
                            fontSize = if (landscapeCompact) 12.sp else 13.sp,
                            maxLines = 1
                        )
                    }
                }

                // "Clear all"
                val clearSource = remember { MutableInteractionSource() }
                val clearPressed by clearSource.collectIsPressedAsState()
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (clearPressed) DANGER.copy(alpha = 0.22f) else Color.Transparent)
                        .clickable(
                            interactionSource = clearSource,
                            indication = null,
                            role = Role.Button,
                            onClick = onClearAll
                        )
                        .padding(horizontal = 10.dp, vertical = if (landscapeCompact) 6.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = null,
                        tint = DANGER,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.queue_clear_all),
                        color = DANGER,
                        fontSize = if (landscapeCompact) 12.sp else 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }

                Spacer(Modifier.width(4.dp))

                // Close (✕)
                val closeSize = if (landscapeCompact) 28.dp else 34.dp
                Box(
                    modifier = Modifier
                        .size(closeSize)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.queue_close_cd),
                        tint = secondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(onSurface.copy(alpha = 0.08f))
            )

            QueueList(
                songs = songs,
                modifier = Modifier.weight(1f, fill = false),
                onPlay = onPlay,
                onRemove = onRemove,
                onMove = onMove
            )

            if (!landscapeCompact) {
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
            }
        }
    }
}

@Composable
private fun QueueList(
    songs: List<Song>,
    modifier: Modifier,
    onPlay: (Song) -> Unit,
    onRemove: (Song) -> Unit,
    onMove: (Int, Int) -> Unit
) {
    val density = LocalDensity.current
    val rowPx = with(density) { ROW_HEIGHT.toPx() }
    val padTopPx = with(density) { LIST_PAD_TOP.toPx() }
    val edgePx = with(density) { 40.dp.toPx() }
    val scrollState = rememberScrollState()
    val n = songs.size

    var viewportH by remember { mutableIntStateOf(0) }
    var dragFrom by remember { mutableIntStateOf(-1) }
    var dragDeltaY by remember { mutableFloatStateOf(0f) }
    var scrollStart by remember { mutableIntStateOf(0) }
    var startViewportCenter by remember { mutableFloatStateOf(0f) }
    var dropSlot by remember { mutableIntStateOf(-1) }

    // Where the dragged row would land: "insert before this slot" (0..n). The row is dropped
    // before the first other row whose centre is below the finger, or at the end.
    fun slotFor(from: Int): Int {
        val fingerY = startViewportCenter + dragDeltaY + scrollState.value
        var slot = floor((fingerY - padTopPx) / rowPx - 0.5f).toInt() + 1
        if (slot == from) slot = from + 1
        return slot.coerceIn(0, n)
    }

    // Index the dragged row will have once the list is reordered ("insert before slot" → final index).
    fun landingFor(from: Int, slot: Int): Int = if (slot > from) slot - 1 else slot

    fun resetDrag() {
        dragFrom = -1
        dragDeltaY = 0f
        dropSlot = -1
    }

    fun finishDrag() {
        val from = dragFrom
        val slot = dropSlot
        resetDrag()
        if (from in 0 until n && slot in 0..n) {
            val to = landingFor(from, slot)
            if (to != from) onMove(from, to)
        }
    }

    // Where the dragged row lands if it is released right now (-1 = nothing is being dragged).
    val landing = if (dragFrom != -1 && dropSlot != -1) landingFor(dragFrom, dropSlot) else -1
    val accent = MaterialTheme.colorScheme.primary

    // Vertical position (inside the scrolled content) of the dashed "landing slot" outline.
    // It jumps to the picked-up row when a drag starts, then glides to each new landing index.
    val ghostY = remember { Animatable(0f) }
    // Fades in when a drag starts (hides the single frame before the outline is positioned).
    val ghostAlpha by animateFloatAsState(
        targetValue = if (dragFrom != -1) 1f else 0f,
        animationSpec = tween(120),
        label = "queueLandingAlpha"
    )
    LaunchedEffect(dragFrom) {
        if (dragFrom != -1) ghostY.snapTo(padTopPx + dragFrom * rowPx)
    }
    LaunchedEffect(landing) {
        if (landing != -1) {
            ghostY.animateTo(padTopPx + landing * rowPx, tween(170, easing = FastOutSlowInEasing))
        }
    }

    // If the queue changes while a row is being dragged (a song ended, was removed...), the
    // gesture is cancelled without a callback: drop the half-finished drag so no row stays
    // "lifted" and the auto-scroll stops.
    val orderKey = songs.map { it.id }
    LaunchedEffect(orderKey) { if (dragFrom != -1) resetDrag() }

    // Auto-scroll while the finger is near the top/bottom edge of the list.
    LaunchedEffect(dragFrom, n) {
        if (dragFrom == -1) return@LaunchedEffect
        while (true) {
            val fingerViewportY = startViewportCenter + dragDeltaY
            val step = when {
                fingerViewportY < edgePx -> -10f
                fingerViewportY > viewportH - edgePx -> 10f
                else -> 0f
            }
            if (step != 0f && dragFrom != -1) {
                scrollState.scrollBy(step)
                dropSlot = slotFor(dragFrom)
            }
            delay(16)
        }
    }

    Column(
        modifier = modifier
            .onSizeChanged { viewportH = it.height }
            .verticalScroll(scrollState)
            .drawBehind {
                // Landing slot: a tinted, dashed outline exactly where the dragged song will end
                // up. It lives behind the rows (in the gap the neighbours open for it), so the
                // lifted row can never hide it completely.
                if (dragFrom != -1) {
                    val padH = LIST_PAD_H.toPx()
                    val gap = ROW_GAP.toPx()
                    val topLeft = Offset(padH, ghostY.value + gap)
                    val slotSize = Size(size.width - padH * 2f, rowPx - gap * 2f)
                    val radius = CornerRadius(ROW_RADIUS.toPx())
                    drawRoundRect(
                        color = accent.copy(alpha = 0.12f * ghostAlpha),
                        topLeft = topLeft,
                        size = slotSize,
                        cornerRadius = radius
                    )
                    drawRoundRect(
                        color = accent.copy(alpha = 0.85f * ghostAlpha),
                        topLeft = topLeft,
                        size = slotSize,
                        cornerRadius = radius,
                        style = Stroke(
                            width = 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(12.dp.toPx(), 7.dp.toPx())
                            )
                        )
                    )
                }
            }
            .padding(
                start = LIST_PAD_H,
                end = LIST_PAD_H,
                top = LIST_PAD_TOP,
                bottom = LIST_PAD_BOTTOM
            )
    ) {
        if (songs.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 34.dp, bottom = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(40.dp)
                )
                Text(
                    text = stringResource(R.string.queue_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
            }
        }

        songs.forEachIndexed { index, song ->
            androidx.compose.runtime.key(song.id) {
                val handleModifier = Modifier.pointerInput(song.id, index, n, rowPx, padTopPx) {
                    detectDragGestures(
                        onDragStart = {
                            dragFrom = index
                            dragDeltaY = 0f
                            scrollStart = scrollState.value
                            startViewportCenter = padTopPx + index * rowPx + rowPx / 2f - scrollState.value
                            dropSlot = index + 1
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            dragDeltaY += amount.y
                            dropSlot = slotFor(index)
                        },
                        onDragEnd = { finishDrag() },
                        onDragCancel = { resetDrag() }
                    )
                }

                // The other rows slide one row up/down to open a gap at the landing index.
                val shiftRows = when {
                    dragFrom == -1 || index == dragFrom || landing == -1 -> 0
                    landing > dragFrom && index in (dragFrom + 1)..landing -> -1
                    landing < dragFrom && index in landing until dragFrom -> 1
                    else -> 0
                }

                QueueRow(
                    song = song,
                    position = index + 1,
                    showNextHint = index == 0,
                    dragged = dragFrom == index,
                    dragTranslationY = { dragDeltaY + (scrollState.value - scrollStart) },
                    reordering = dragFrom != -1,
                    shiftTargetPx = shiftRows * rowPx,
                    handleModifier = handleModifier,
                    onPlay = { onPlay(song) },
                    onRemove = { onRemove(song) }
                )
            }
        }
    }
}

@Composable
private fun QueueRow(
    song: Song,
    position: Int,
    showNextHint: Boolean,
    dragged: Boolean,
    dragTranslationY: () -> Float,
    reordering: Boolean,
    shiftTargetPx: Float,
    handleModifier: Modifier,
    onPlay: () -> Unit,
    onRemove: () -> Unit
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surface
    val rowShape = RoundedCornerShape(ROW_RADIUS)
    val infoSource = remember { MutableInteractionSource() }
    val removeSource = remember { MutableInteractionSource() }
    val removePressed by removeSource.collectIsPressedAsState()

    // 0 → resting, 1 → picked up. Drives scale, shadow, border and colours of the dragged row.
    val lift by animateFloatAsState(
        targetValue = if (dragged) 1f else 0f,
        animationSpec = tween(140, easing = FastOutSlowInEasing),
        label = "queueRowLift"
    )
    // Slides this row out of the way while another one is being dragged. It is only applied
    // while `reordering`: the moment the drag ends the list is reordered in the same frame, so
    // the offset must vanish instantly instead of gliding back.
    val shift by animateFloatAsState(
        targetValue = shiftTargetPx,
        animationSpec = tween(170, easing = FastOutSlowInEasing),
        label = "queueRowShift"
    )

    val restingColor = if (showNextHint) accent.copy(alpha = 0.08f) else onSurface.copy(alpha = 0.05f)
    val liftedColor = accent.copy(alpha = 0.16f).compositeOver(surface)
    val cardColor = lerp(restingColor, liftedColor, lift)
    val z = if (dragged) 1f else 0f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .zIndex(z)
            .padding(vertical = ROW_GAP)
            .graphicsLayer {
                translationY = when {
                    dragged -> dragTranslationY()
                    reordering -> shift
                    else -> 0f
                }
                val s = 1f + 0.03f * lift
                scaleX = s
                scaleY = s
                shadowElevation = 14.dp.toPx() * lift
                shape = rowShape
                clip = false
            }
            .background(cardColor, rowShape)
            .then(
                if (lift > 0.01f) Modifier.border(1.5.dp, accent.copy(alpha = 0.85f * lift), rowShape)
                else Modifier
            )
            .padding(horizontal = 8.dp)
            // Same z again as the last layout modifier: the lifted row must be drawn above its
            // neighbours whichever of the two positions the drawing order is read from.
            .zIndex(z),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Drag handle (six dots)
        Box(
            modifier = Modifier
                .size(width = 30.dp, height = 34.dp)
                .then(handleModifier),
            contentAlignment = Alignment.Center
        ) {
            DragDots(
                color = lerp(secondary.copy(alpha = 0.55f), accent, lift),
                modifier = Modifier.size(18.dp)
            )
        }

        // Position number
        Text(
            text = position.toString(),
            color = secondary,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(20.dp),
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
        )

        // Title (+ "Next" hint on the first row) — tap = play it now
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(
                    interactionSource = infoSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onPlay
                ),
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                text = song.title,
                color = onSurface,
                fontSize = 14.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = LocalTextStyle.current.copy(textDirection = TextDirection.Content)
            )
            if (showNextHint) {
                Text(
                    text = stringResource(R.string.queue_next_hint),
                    color = accent,
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
        }

        // Remove (✕)
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(if (removePressed) DANGER.copy(alpha = 0.22f) else Color.Transparent)
                .clickable(
                    interactionSource = removeSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onRemove
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.queue_remove_cd),
                tint = if (removePressed) DANGER else secondary,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@Composable
private fun DragDots(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val unit = size.width / 24f
        val radius = 1.6f * unit
        for (cx in listOf(9f, 15f)) {
            for (cy in listOf(6f, 12f, 18f)) {
                drawCircle(color = color, radius = radius, center = Offset(cx * unit, cy * unit))
            }
        }
    }
}
