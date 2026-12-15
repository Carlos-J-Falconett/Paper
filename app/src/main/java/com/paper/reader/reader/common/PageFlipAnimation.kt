package com.paper.reader.reader.common

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.paper.reader.core.model.PageFlipStyle
import com.paper.reader.core.ui.LocalFoldState
import com.paper.reader.core.ui.PaperColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Active page-flip transition animation used by [BookFlipStage]. */
val LocalPageFlipStyle = staticCompositionLocalOf { PageFlipStyle.BOOK_FLIP }

/** Whether programmatic turns (taps / arrows) play the flip animation (disabled in Tap mode). */
val LocalAnimatePageTurns = staticCompositionLocalOf { true }

/**
 * Receives window-space rendered bounds of image tiles inside a mounted [BookFlipStage] slot so
 * page-flip animations stay strictly fitted to the image(s) rather than flipping blank surround bars.
 */
internal class PageFlipSlotBoundsCollector(
    private val onUpdate: (token: Any, windowRect: Rect) -> Unit,
    private val onRemove: (token: Any) -> Unit
) {
    fun report(token: Any, windowRect: Rect) = onUpdate(token, windowRect)
    fun remove(token: Any) = onRemove(token)
}

internal val LocalPageFlipBoundsCollector = staticCompositionLocalOf<PageFlipSlotBoundsCollector?> { null }

/**
 * Computes the exact drawn image rectangle inside a container of [containerWidth]×[containerHeight]
 * for content of [contentWidth]×[contentHeight] using [contentScale] and [alignment].
 */
internal fun computeFittedContentRect(
    containerWidth: Float,
    containerHeight: Float,
    contentWidth: Int,
    contentHeight: Int,
    contentScale: ContentScale,
    alignment: Alignment = Alignment.Center
): Rect {
    if (containerWidth <= 0f || containerHeight <= 0f) return Rect.Zero
    if (contentWidth <= 0 || contentHeight <= 0) {
        return Rect(0f, 0f, containerWidth, containerHeight)
    }
    val srcSize = Size(contentWidth.toFloat(), contentHeight.toFloat())
    val dstSize = Size(containerWidth, containerHeight)
    val factor = contentScale.computeScaleFactor(srcSize, dstSize)
    val drawnW = (srcSize.width * factor.scaleX).coerceAtLeast(1f)
    val drawnH = (srcSize.height * factor.scaleY).coerceAtLeast(1f)
    val offset = alignment.align(
        size = IntSize(drawnW.roundToInt(), drawnH.roundToInt()),
        space = IntSize(containerWidth.roundToInt(), containerHeight.roundToInt()),
        layoutDirection = LayoutDirection.Ltr
    )
    val left = offset.x.toFloat().coerceIn(0f, containerWidth)
    val top = offset.y.toFloat().coerceIn(0f, containerHeight)
    val right = (offset.x.toFloat() + drawnW).coerceIn(left, containerWidth)
    val bottom = (offset.y.toFloat() + drawnH).coerceIn(top, containerHeight)
    return Rect(left, top, right, bottom)
}

internal fun unionRects(a: Rect, b: Rect): Rect = Rect(
    left = minOf(a.left, b.left),
    top = minOf(a.top, b.top),
    right = maxOf(a.right, b.right),
    bottom = maxOf(a.bottom, b.bottom)
)

internal fun intersectRect(a: Rect, b: Rect): Rect? {
    val l = maxOf(a.left, b.left)
    val t = maxOf(a.top, b.top)
    val r = minOf(a.right, b.right)
    val bt = minOf(a.bottom, b.bottom)
    return if (r - l > 0.5f && bt - t > 0.5f) Rect(l, t, r, bt) else null
}

internal fun clampRectToStage(rect: Rect, stageWidth: Float, stageHeight: Float): Rect? {
    if (stageWidth <= 0f || stageHeight <= 0f) return null
    return intersectRect(rect, Rect(0f, 0f, stageWidth, stageHeight))
}

/**
 * Reports this composable's rendered image rectangle to an enclosing [BookFlipStage] so that in
 * Fit / 80% modes only the actual image frame flips instead of the surrounding background bars.
 */
@Composable
fun Modifier.reportPageFlipImageBounds(
    contentWidthPx: Int,
    contentHeightPx: Int,
    contentScale: ContentScale,
    alignment: Alignment = Alignment.Center
): Modifier {
    val collector = LocalPageFlipBoundsCollector.current ?: return this
    val token = remember { Any() }
    val latestW by rememberUpdatedState(contentWidthPx)
    val latestH by rememberUpdatedState(contentHeightPx)
    val latestScale by rememberUpdatedState(contentScale)
    val latestAlignment by rememberUpdatedState(alignment)
    DisposableEffect(collector, token) {
        onDispose { collector.remove(token) }
    }
    return this.onGloballyPositioned { coords ->
        if (!coords.isAttached) return@onGloballyPositioned
        val w = coords.size.width.toFloat()
        val h = coords.size.height.toFloat()
        if (w <= 0f || h <= 0f) return@onGloballyPositioned
        val local = computeFittedContentRect(
            containerWidth = w,
            containerHeight = h,
            contentWidth = latestW,
            contentHeight = latestH,
            contentScale = latestScale,
            alignment = latestAlignment
        )
        if (local.width > 1f && local.height > 1f) {
            collector.report(token, local.translate(coords.positionInWindow()))
        }
    }
}

private class StageSlotBoundsStore {
    private val perSlot = HashMap<Int, HashMap<Any, Rect>>()

    fun update(slotIndex: Int, token: Any, windowRect: Rect) {
        perSlot.getOrPut(slotIndex) { HashMap() }[token] = windowRect
    }

    fun remove(slotIndex: Int, token: Any) {
        val map = perSlot[slotIndex] ?: return
        map.remove(token)
        if (map.isEmpty()) perSlot.remove(slotIndex)
    }

    fun resolveStageLocal(
        slotIndex: Int,
        stageOriginInWindow: Offset,
        stageWidth: Float,
        stageHeight: Float
    ): Rect? {
        val map = perSlot[slotIndex] ?: return null
        if (map.isEmpty()) return null
        var union: Rect? = null
        for (winRect in map.values) {
            val local = winRect.translate(Offset(-stageOriginInWindow.x, -stageOriginInWindow.y))
            val clamped = clampRectToStage(local, stageWidth, stageHeight) ?: continue
            union = if (union == null) clamped else unionRects(union, clamped)
        }
        return union
    }
}

/**
 * Physical paper-turn easing: gentle lift inertia off the resting stack, fluid glide across the
 * center spine, and soft air-cushioned settle onto the facing page.
 */
private val BookFlipEasing = CubicBezierEasing(0.32f, 0.05f, 0.20f, 1.0f)

/** Natural physical full page-turn durations (ms) per [PageFlipStyle]. */
private const val PHYSICAL_FULL_FLIP_MS = 480
private const val PHYSICAL_CURL_FLIP_MS = 460
private const val PHYSICAL_STACK_FLIP_MS = 350
private const val PHYSICAL_SLIDE_FLIP_MS = 300
private const val PHYSICAL_DRAG_SETTLE_MS = 440f
private const val PHYSICAL_FLICK_SETTLE_MS = 340f
private const val PHYSICAL_CANCEL_SETTLE_MS = 280f

private fun PageFlipStyle.fullFlipDurationMs(): Int = when (this) {
    PageFlipStyle.SLIDE -> PHYSICAL_SLIDE_FLIP_MS
    PageFlipStyle.CURL -> PHYSICAL_CURL_FLIP_MS
    PageFlipStyle.BOOK_FLIP -> PHYSICAL_FULL_FLIP_MS
    PageFlipStyle.STACK -> PHYSICAL_STACK_FLIP_MS
}

/** Vertical zone where a curl gesture starts: top corner, middle roll, or bottom corner. */
internal enum class CurlTouchZone {
    UPPER,
    MIDDLE,
    LOWER
}

internal fun resolveCurlTouchZone(touchY: Float, top: Float, height: Float): CurlTouchZone {
    if (height <= 0f) return CurlTouchZone.LOWER
    val frac = ((touchY - top) / height).coerceIn(0f, 1f)
    return when {
        frac < 0.34f -> CurlTouchZone.UPPER
        frac > 0.66f -> CurlTouchZone.LOWER
        else -> CurlTouchZone.MIDDLE
    }
}

/**
 * Pure convex-polygon half-plane clipper (Sutherland–Hodgman) for diagonal physical page curls.
 * When [keepLessOrEqual] is true, keeps `{ p | p·N <= d }`; otherwise keeps `{ p | p·N >= d }`.
 */
internal fun clipPolygonByHalfPlane(
    polygon: List<Offset>,
    nx: Float,
    ny: Float,
    d: Float,
    keepLessOrEqual: Boolean
): List<Offset> {
    if (polygon.isEmpty()) return emptyList()
    val out = ArrayList<Offset>(polygon.size + 1)
    fun inside(p: Offset): Boolean {
        val dot = p.x * nx + p.y * ny
        return if (keepLessOrEqual) dot <= d else dot >= d
    }
    var prev = polygon.last()
    var prevIn = inside(prev)
    for (curr in polygon) {
        val currIn = inside(curr)
        if (currIn != prevIn) {
            val prevDot = prev.x * nx + prev.y * ny
            val currDot = curr.x * nx + curr.y * ny
            val denom = currDot - prevDot
            val t = if (abs(denom) > 1e-6f) ((d - prevDot) / denom).coerceIn(0f, 1f) else 0.5f
            out += Offset(prev.x + (curr.x - prev.x) * t, prev.y + (curr.y - prev.y) * t)
        }
        if (currIn) out += curr
        prev = curr
        prevIn = currIn
    }
    return out
}

/** Exact isometric mirror reflection of [p] across the fold line `nx*x + ny*y = dFold`. */
internal fun reflectPointAcrossFold(p: Offset, nx: Float, ny: Float, dFold: Float): Offset {
    val dist = p.x * nx + p.y * ny - dFold
    return Offset(p.x - 2f * dist * nx, p.y - 2f * dist * ny)
}

/**
 * Builds the pure 2D affine reflection [Matrix] across line `nx*x + ny*y = dFold` (unit `(nx, ny)`)
 * so GPU layers draw the real horizontally/diagonally mirrored back side of a curling page.
 */
internal fun buildFoldReflectionMatrix(nx: Float, ny: Float, dFold: Float): Matrix {
    val m = Matrix()
    val v = m.values
    v[0] = 1f - 2f * nx * nx
    v[1] = -2f * nx * ny
    v[4] = -2f * nx * ny
    v[5] = 1f - 2f * ny * ny
    v[10] = 1f
    v[12] = 2f * dFold * nx
    v[13] = 2f * dFold * ny
    v[15] = 1f
    return m
}

/**
 * Builds the rigid-body 2D transform `Reflect_fold ∘ Mirror_spine` (determinant = +1, zero text
 * mirroring) that maps the opposite facing page (`toLayer`'s landing half) onto the back face of a
 * curling bound-book leaf pivoted at [hingeX]. Collapses to the exact identity matrix when the fold
 * reaches `x = hingeX` (`ny = 0, dFold = nx * hingeX`).
 */
internal fun buildSpreadBackPageMatrix(nx: Float, ny: Float, dFold: Float, hingeX: Float): Matrix {
    val a = 1f - 2f * nx * nx
    val b = -2f * nx * ny
    val c = 1f - 2f * ny * ny
    val tx = 2f * dFold * nx
    val ty = 2f * dFold * ny
    val m = Matrix()
    val v = m.values
    v[0] = -a
    v[1] = -b
    v[4] = b
    v[5] = c
    v[10] = 1f
    v[12] = 2f * a * hingeX + tx
    v[13] = 2f * b * hingeX + ty
    v[15] = 1f
    return m
}

/**
 * Builds a gently bowed cylindrical flap [Path] for a middle-edge horizontal page curl.
 * [cornerTrailX] pulls the top/bottom outer corners subtly toward [foldX] while the vertical
 * center (`midY`) peaks at exact [outerX], keeping the rolled sheet strictly inside page bounds
 * and collapsing to an exact rectangle when `bowY == 0f && cornerTrailX == 0f`.
 */
private fun buildBowedMiddleFlapPath(
    foldX: Float,
    outerX: Float,
    top: Float,
    bottom: Float,
    bowY: Float,
    dirX: Float = 1f,
    cornerTrailX: Float = 0f
): Path = Path().apply {
    val midY = (top + bottom) * 0.5f
    val cornerX = outerX + dirX * cornerTrailX
    val edgeCtrlX = outerX - dirX * cornerTrailX
    val midX = (foldX + cornerX) * 0.5f
    moveTo(foldX, top)
    quadraticTo(midX, top + bowY * 0.45f, cornerX, top + bowY)
    if (cornerTrailX > 0.25f) {
        quadraticTo(edgeCtrlX, midY, cornerX, bottom - bowY)
    } else {
        lineTo(cornerX, bottom - bowY)
    }
    quadraticTo(midX, bottom - bowY * 0.45f, foldX, bottom)
    close()
}

private fun mirrorRectAcrossX(rect: Rect, axisX: Float): Rect = Rect(
    left = 2f * axisX - rect.right,
    top = rect.top,
    right = 2f * axisX - rect.left,
    bottom = rect.bottom
)

private fun List<Offset>.toClosedPath(): Path = Path().apply {
    if (isEmpty()) return@apply
    moveTo(first().x, first().y)
    for (i in 1 until size) lineTo(this@toClosedPath[i].x, this@toClosedPath[i].y)
    close()
}

/**
 * Reading-distance perspective camera multipliers: keep natural real-book depth without
 * extreme vertical trapezoid flare.
 */
private const val TWO_PAGE_CAMERA_DISTANCE = 38f
private const val SINGLE_PAGE_3D_CAMERA_DISTANCE = 28f

/** Avoid exact 90.0f singular 3D projection matrix that can flicker on mobile GPUs. */
private const val MAX_HALF_FLIP_DEGREES = 89.5f

private data class ActiveFlip(
    val from: Int,
    val to: Int,
    val direction: Int // +1 forward, -1 backward
)

/**
 * Controller for [BookFlipStage] allowing external inputs (side taps, bottom-bar arrows) to trigger
 * smooth physical page-flip animations with exact draw ordering.
 */
class BookFlipController {
    internal var flipHandler: ((Int) -> Boolean)? = null

    /** Triggers a physical flip by [delta] (+1 next, -1 previous). Returns false at item boundaries. */
    fun turn(delta: Int): Boolean = flipHandler?.invoke(delta) ?: false
}

/**
 * Locked-120fps, zero-flicker, GPU-cached physical page-flip stage.
 *
 * Uses [rememberGraphicsLayer] so `fromIndex` stays mounted in its exact live slot when a flip
 * starts and `toIndex` mounts ONCE and seamlessly becomes the resting slot when the flip commits—
 * eliminating the 4× composable teardown/rebuild jank spike while keeping 0 recompositions/frame.
 */
@Composable
fun BookFlipStage(
    currentIndex: Int,
    itemCount: Int,
    isSpread: Boolean,
    isRtl: Boolean,
    bgColor: Color,
    dragEnabled: Boolean,
    controller: BookFlipController,
    onIndexCommitted: (Int) -> Unit,
    modifier: Modifier = Modifier,
    pageContent: @Composable (index: Int) -> Unit
) {
    if (itemCount <= 0) return

    val scope = rememberCoroutineScope()
    val flipStyle = LocalPageFlipStyle.current
    val animateTurns = LocalAnimatePageTurns.current
    val latestFlipStyle by rememberUpdatedState(flipStyle)
    val latestAnimateTurns by rememberUpdatedState(animateTurns)
    val latestCurrent by rememberUpdatedState(currentIndex.coerceIn(0, itemCount - 1))
    val latestCount by rememberUpdatedState(itemCount)
    val latestOnCommitted by rememberUpdatedState(onIndexCommitted)

    var restingIndex by remember { mutableIntStateOf(currentIndex.coerceIn(0, itemCount - 1)) }
    var activeFlip by remember { mutableStateOf<ActiveFlip?>(null) }
    var isUserDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var curlTouchZone by remember { mutableStateOf(CurlTouchZone.LOWER) }
    val progress = remember { Animatable(0f) }
    var animJob by remember { mutableStateOf<Job?>(null) }

    val fromLayer = rememberGraphicsLayer()
    val toLayer = rememberGraphicsLayer()
    val boundsStore = remember { StageSlotBoundsStore() }

    val fold = LocalFoldState.current
    var containerWindowOrigin by remember { mutableStateOf(Offset.Zero) }
    var containerWidthPx by remember { mutableFloatStateOf(0f) }
    var containerHeightPx by remember { mutableFloatStateOf(0f) }
    val hingeFraction = remember(fold.verticalHingeX, containerWindowOrigin.x, containerWidthPx) {
        computeLocalHingeFraction(fold.verticalHingeX, containerWindowOrigin.x, containerWidthPx)
    }

    // Keep resting index synced when external source changes (e.g. spreads rebuilt on wide-page probe).
    LaunchedEffect(currentIndex, itemCount) {
        if (activeFlip == null) {
            restingIndex = currentIndex.coerceIn(0, (itemCount - 1).coerceAtLeast(0))
        }
    }

    fun commitFlipAtomically(target: Int) {
        Snapshot.withMutableSnapshot {
            restingIndex = target
            activeFlip = null
            isUserDragging = false
            dragFraction = 0f
            latestOnCommitted(target)
        }
    }

    fun launchProgrammaticTurn(delta: Int): Boolean {
        val dir = if (delta >= 0) 1 else -1
        val base = activeFlip?.let { inFlight ->
            animJob?.cancel()
            commitFlipAtomically(inFlight.to)
            inFlight.to
        } ?: latestCurrent

        val target = base + dir
        if (target !in 0 until latestCount) return false

        animJob?.cancel()
        if (!latestAnimateTurns) {
            commitFlipAtomically(target)
            return true
        }
        curlTouchZone = CurlTouchZone.LOWER
        Snapshot.withMutableSnapshot {
            dragFraction = 0f
            isUserDragging = true
            activeFlip = ActiveFlip(from = base, to = target, direction = dir)
        }
        animJob = scope.launch {
            progress.snapTo(0f)
            isUserDragging = false
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = latestFlipStyle.fullFlipDurationMs(), easing = BookFlipEasing)
            )
            commitFlipAtomically(target)
            progress.snapTo(0f)
        }
        return true
    }

    controller.flipHandler = { launchProgrammaticTurn(it) }

    val currentFlip = activeFlip
    val safeResting = restingIndex.coerceIn(0, itemCount - 1)
    val mountedIndices = if (currentFlip == null) {
        listOf(safeResting)
    } else if (currentFlip.from == currentFlip.to) {
        listOf(currentFlip.from.coerceIn(0, itemCount - 1))
    } else {
        listOf(
            currentFlip.from.coerceIn(0, itemCount - 1),
            currentFlip.to.coerceIn(0, itemCount - 1)
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
            .onGloballyPositioned { coords ->
                containerWindowOrigin = coords.positionInWindow()
                containerWidthPx = coords.size.width.toFloat()
                containerHeightPx = coords.size.height.toFloat()
            }
            .pointerInput(dragEnabled, isRtl) {
                if (!dragEnabled) return@pointerInput
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downTimeMs = SystemClock.uptimeMillis()
                    var totalDx = 0f
                    var totalDy = 0f
                    var dragging = false
                    var dragDir = 0
                    var dragTarget: Int? = null
                    var lastNonZeroDx = 0f

                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.count { it.pressed } > 1) {
                            if (dragging) {
                                val startFrac = dragFraction
                                animJob?.cancel()
                                animJob = scope.launch {
                                    progress.snapTo(startFrac)
                                    isUserDragging = false
                                    progress.animateTo(0f, tween(150, easing = BookFlipEasing))
                                    activeFlip = null
                                }
                            }
                            return@awaitEachGesture
                        }
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (dragging && dragTarget != null) {
                                val startFrac = dragFraction
                                val elapsedMs = (SystemClock.uptimeMillis() - downTimeMs).coerceAtLeast(1L)
                                val signedTotalDx = if (isRtl) totalDx * dragDir else -totalDx * dragDir
                                val avgVelocityPxPerMs = signedTotalDx / elapsedMs.toFloat()
                                val recentForward = (if (isRtl) lastNonZeroDx * dragDir else -lastNonZeroDx * dragDir) > 8f
                                val isFastFlick = avgVelocityPxPerMs > 0.30f && signedTotalDx > slop * 1.4f
                                val shouldCommit = startFrac > 0.20f || isFastFlick || (startFrac > 0.06f && recentForward)
                                val finalTarget = dragTarget
                                animJob?.cancel()
                                animJob = scope.launch {
                                    progress.snapTo(startFrac)
                                    isUserDragging = false
                                    if (shouldCommit) {
                                        val baseMs = if (isFastFlick) PHYSICAL_FLICK_SETTLE_MS else PHYSICAL_DRAG_SETTLE_MS
                                        val remainingMs = ((1f - startFrac) * baseMs).toInt()
                                            .coerceIn(140, PHYSICAL_DRAG_SETTLE_MS.toInt())
                                        progress.animateTo(1f, tween(remainingMs, easing = BookFlipEasing))
                                        commitFlipAtomically(finalTarget)
                                        progress.snapTo(0f)
                                    } else {
                                        val backMs = (startFrac * PHYSICAL_CANCEL_SETTLE_MS).toInt()
                                            .coerceIn(110, PHYSICAL_CANCEL_SETTLE_MS.toInt())
                                        progress.animateTo(0f, tween(backMs, easing = BookFlipEasing))
                                        activeFlip = null
                                    }
                                }
                            }
                            break
                        }

                        val delta = change.positionChange()
                        totalDx += delta.x
                        totalDy += delta.y
                        if (abs(delta.x) > 0.5f) lastNonZeroDx = delta.x

                        if (!dragging && abs(totalDx) > slop && abs(totalDx) > abs(totalDy) * 1.1f) {
                            val wantedDir = if (isRtl) {
                                if (totalDx > 0f) 1 else -1
                            } else {
                                if (totalDx < 0f) 1 else -1
                            }
                            val base = activeFlip?.let { inFlight ->
                                animJob?.cancel()
                                commitFlipAtomically(inFlight.to)
                                inFlight.to
                            } ?: latestCurrent

                            val candidate = base + wantedDir
                            if (candidate in 0 until latestCount) {
                                dragging = true
                                dragDir = wantedDir
                                dragTarget = candidate
                                val b = boundsStore.resolveStageLocal(
                                    slotIndex = base,
                                    stageOriginInWindow = containerWindowOrigin,
                                    stageWidth = size.width.coerceAtLeast(1).toFloat(),
                                    stageHeight = size.height.coerceAtLeast(1).toFloat()
                                )
                                curlTouchZone = if (b != null) {
                                    resolveCurlTouchZone(down.position.y, b.top, b.height)
                                } else {
                                    resolveCurlTouchZone(down.position.y, 0f, size.height.coerceAtLeast(1).toFloat())
                                }
                                animJob?.cancel()
                                Snapshot.withMutableSnapshot {
                                    dragFraction = 0f
                                    isUserDragging = true
                                    activeFlip = ActiveFlip(from = base, to = candidate, direction = wantedDir)
                                }
                            }
                        }

                        if (dragging && dragTarget != null) {
                            change.consume()
                            val width = size.width.coerceAtLeast(1).toFloat()
                            val activeBoundsWidth = activeFlip?.let { f ->
                                boundsStore.resolveStageLocal(
                                    slotIndex = f.from,
                                    stageOriginInWindow = containerWindowOrigin,
                                    stageWidth = width,
                                    stageHeight = size.height.coerceAtLeast(1).toFloat()
                                )?.width
                            }
                            val dragSpan = (activeBoundsWidth ?: width).coerceAtLeast(width * 0.45f) * 0.72f
                            val signedDx = if (isRtl) totalDx * dragDir else -totalDx * dragDir
                            dragFraction = (signedDx / dragSpan).coerceIn(0f, 1f)
                        }
                    }
                }
            }
    ) {
        // Stably keyed page slots: `from` stays mounted when flipping starts and `to` stays
        // mounted when flipping commits—zero teardown/rebuild stutter at flip start or end.
        for (idx in mountedIndices) {
            key(idx) {
                val slotCollector = remember(boundsStore, idx) {
                    PageFlipSlotBoundsCollector(
                        onUpdate = { token, rect -> boundsStore.update(idx, token, rect) },
                        onRemove = { token -> boundsStore.remove(idx, token) }
                    )
                }
                CompositionLocalProvider(LocalPageFlipBoundsCollector provides slotCollector) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawWithContent {
                                val flip = activeFlip
                                when {
                                    flip == null -> this@drawWithContent.drawContent()
                                    idx == flip.from -> fromLayer.record { this@drawWithContent.drawContent() }
                                    idx == flip.to -> toLayer.record { this@drawWithContent.drawContent() }
                                }
                            }
                    ) {
                        pageContent(idx)
                    }
                }
            }
        }

        if (currentFlip != null) {
            val leafTurnsRightToLeft = if (isRtl) currentFlip.direction < 0 else currentFlip.direction > 0
            val progressProvider = remember(progress) {
                { (if (isUserDragging) dragFraction else progress.value).coerceIn(0f, 1f) }
            }
            val fromBoundsProvider: (Size) -> Rect = { stageSize ->
                boundsStore.resolveStageLocal(
                    slotIndex = currentFlip.from,
                    stageOriginInWindow = containerWindowOrigin,
                    stageWidth = stageSize.width,
                    stageHeight = stageSize.height
                ) ?: Rect(0f, 0f, stageSize.width, stageSize.height)
            }
            val toBoundsProvider: (Size) -> Rect = { stageSize ->
                boundsStore.resolveStageLocal(
                    slotIndex = currentFlip.to,
                    stageOriginInWindow = containerWindowOrigin,
                    stageWidth = stageSize.width,
                    stageHeight = stageSize.height
                ) ?: fromBoundsProvider(stageSize)
            }
            when (flipStyle) {
                PageFlipStyle.SLIDE -> BoundedSlideFlipOverlay(
                    fromLayer = fromLayer,
                    toLayer = toLayer,
                    progressProvider = progressProvider,
                    fromBoundsProvider = fromBoundsProvider,
                    toBoundsProvider = toBoundsProvider,
                    leafTurnsRightToLeft = leafTurnsRightToLeft,
                    bgColor = bgColor
                )
                PageFlipStyle.CURL -> if (isSpread) {
                    TwoPageBoundCurlFlipOverlay(
                        fromLayer = fromLayer,
                        toLayer = toLayer,
                        progressProvider = progressProvider,
                        fromBoundsProvider = fromBoundsProvider,
                        toBoundsProvider = toBoundsProvider,
                        leafTurnsRightToLeft = leafTurnsRightToLeft,
                        hingeFraction = hingeFraction,
                        curlZone = curlTouchZone,
                        bgColor = bgColor
                    )
                } else {
                    BoundedPeelCurlFlipOverlay(
                        fromLayer = fromLayer,
                        toLayer = toLayer,
                        progressProvider = progressProvider,
                        fromBoundsProvider = fromBoundsProvider,
                        toBoundsProvider = toBoundsProvider,
                        leafTurnsRightToLeft = leafTurnsRightToLeft,
                        curlZone = curlTouchZone,
                        bgColor = bgColor
                    )
                }
                PageFlipStyle.BOOK_FLIP -> if (isSpread) {
                    TwoPageHingeFlipOverlay(
                        fromLayer = fromLayer,
                        toLayer = toLayer,
                        progressProvider = progressProvider,
                        fromBoundsProvider = fromBoundsProvider,
                        toBoundsProvider = toBoundsProvider,
                        leafTurnsRightToLeft = leafTurnsRightToLeft,
                        hingeFraction = hingeFraction,
                        bgColor = bgColor
                    )
                } else {
                    SinglePage3DFlipOverlay(
                        fromLayer = fromLayer,
                        toLayer = toLayer,
                        progressProvider = progressProvider,
                        fromBoundsProvider = fromBoundsProvider,
                        toBoundsProvider = toBoundsProvider,
                        leafTurnsRightToLeft = leafTurnsRightToLeft,
                        bgColor = bgColor
                    )
                }
                PageFlipStyle.STACK -> BoundedStackFlipOverlay(
                    fromLayer = fromLayer,
                    toLayer = toLayer,
                    progressProvider = progressProvider,
                    fromBoundsProvider = fromBoundsProvider,
                    toBoundsProvider = toBoundsProvider,
                    leafTurnsRightToLeft = leafTurnsRightToLeft,
                    bgColor = bgColor
                )
            }
        }
    }
}

/**
 * Draws realistic cylindrical paper-curl lighting (gutter shadow, overhead specular paper sheen
 * across the bowed belly, outer-edge roll shadow) plus a crisp physical paper-edge rim along the
 * turning sheet's outer edge, strictly bounded to `[left..right, top..bottom]`.
 */
private fun DrawScope.drawPhysicalLeafShading(
    left: Float,
    right: Float,
    spineOnLeft: Boolean,
    turnIntensity: Float,
    isDarkPaper: Boolean,
    top: Float = 0f,
    bottom: Float = size.height
) {
    val paneW = (right - left).coerceAtLeast(1f)
    val paneH = (bottom - top).coerceAtLeast(1f)
    val intensity = turnIntensity.coerceIn(0f, 1f)
    if (intensity <= 0.005f) return

    val spineAlpha = (if (isDarkPaper) 0.24f else 0.18f) * intensity
    val midShadow = (if (isDarkPaper) 0.08f else 0.05f) * intensity
    val sheenAlpha = (if (isDarkPaper) 0.08f else 0.18f) * intensity
    val outerRoll = (if (isDarkPaper) 0.14f else 0.10f) * intensity
    val edgeAlpha = (if (isDarkPaper) 0.30f else 0.22f) * intensity

    val curlBrush = if (spineOnLeft) {
        Brush.horizontalGradient(
            0.00f to Color.Black.copy(alpha = spineAlpha),
            0.16f to Color.Black.copy(alpha = midShadow),
            0.42f to Color.White.copy(alpha = sheenAlpha),
            0.76f to Color.Black.copy(alpha = outerRoll),
            1.00f to Color.Black.copy(alpha = edgeAlpha),
            startX = left,
            endX = right
        )
    } else {
        Brush.horizontalGradient(
            0.00f to Color.Black.copy(alpha = edgeAlpha),
            0.24f to Color.Black.copy(alpha = outerRoll),
            0.58f to Color.White.copy(alpha = sheenAlpha),
            0.84f to Color.Black.copy(alpha = midShadow),
            1.00f to Color.Black.copy(alpha = spineAlpha),
            startX = left,
            endX = right
        )
    }
    drawRect(brush = curlBrush, topLeft = Offset(left, top), size = Size(paneW, paneH))

    val rimWidth = 2.dp.toPx().coerceAtMost(paneW * 0.04f)
    val hairline = 1.dp.toPx().coerceAtLeast(1f)
    val paperEdgeColor = Color(0xFFF7F2E8).copy(alpha = (if (isDarkPaper) 0.18f else 0.48f) * intensity)
    val outerHairlineColor = Color.Black.copy(alpha = (if (isDarkPaper) 0.42f else 0.28f) * intensity)
    if (spineOnLeft) {
        drawRect(
            color = paperEdgeColor,
            topLeft = Offset((right - rimWidth).coerceAtLeast(left), top),
            size = Size(rimWidth, paneH)
        )
        drawRect(
            color = outerHairlineColor,
            topLeft = Offset((right - hairline).coerceAtLeast(left), top),
            size = Size(hairline, paneH)
        )
    } else {
        drawRect(
            color = paperEdgeColor,
            topLeft = Offset(left, top),
            size = Size(rimWidth, paneH)
        )
        drawRect(
            color = outerHairlineColor,
            topLeft = Offset(left, top),
            size = Size(hairline, paneH)
        )
    }
}

/**
 * Soft geometrically-projected cast shadow onto a flat underlying page pane while a turning leaf
 * lifts off it (Phase 1) or settles down onto it (Phase 2), strictly within `[paneLeft..paneRight, top..bottom]`.
 */
private fun DrawScope.drawProjectedLeafShadow(
    paneLeft: Float,
    paneRight: Float,
    spineOnLeft: Boolean,
    /** 0f = leaf flat on this pane, 1f = leaf upright at 90° over the spine. */
    elevationFraction: Float,
    isLandingPhase: Boolean,
    isDarkPaper: Boolean,
    top: Float = 0f,
    bottom: Float = size.height
) {
    val paneW = (paneRight - paneLeft).coerceAtLeast(1f)
    val paneH = (bottom - top).coerceAtLeast(1f)
    val elev = elevationFraction.coerceIn(0f, 1f)
    val projFrac = cos(elev * PI / 2.0).toFloat().coerceIn(0f, 1f)
    val baseMax = if (isDarkPaper) 0.40f else 0.30f
    val shadowAlpha = if (isLandingPhase) {
        val descent = 1f - elev
        (baseMax * sin(descent * PI).toFloat().coerceAtLeast(0f)).coerceIn(0f, baseMax)
    } else {
        (baseMax * (1f - elev)).coerceIn(0f, baseMax)
    }
    if (shadowAlpha <= 0.004f) return

    val sweep = (paneW * (0.20f + 0.72f * projFrac)).coerceIn(1f, paneW)
    if (spineOnLeft) {
        drawRect(
            brush = Brush.horizontalGradient(
                0.00f to Color.Black.copy(alpha = shadowAlpha),
                0.55f to Color.Black.copy(alpha = shadowAlpha * 0.40f),
                1.00f to Color.Transparent,
                startX = paneLeft,
                endX = paneLeft + sweep
            ),
            topLeft = Offset(paneLeft, top),
            size = Size(sweep, paneH)
        )
    } else {
        val startX = (paneRight - sweep).coerceAtLeast(paneLeft)
        drawRect(
            brush = Brush.horizontalGradient(
                0.00f to Color.Transparent,
                0.45f to Color.Black.copy(alpha = shadowAlpha * 0.40f),
                1.00f to Color.Black.copy(alpha = shadowAlpha),
                startX = startX,
                endX = paneRight
            ),
            topLeft = Offset(startX, top),
            size = Size((paneRight - startX).coerceAtLeast(1f), paneH)
        )
    }
}

/**
 * Draws the physical curled-paper back-fold band and soft drop shadow cast directly onto the
 * already-flat next page sitting underneath in peel-curl mode, bounded strictly inside [bounds].
 */
private fun DrawScope.drawSinglePageCurlFoldAndShadow(
    peelX: Float,
    leafTurnsRightToLeft: Boolean,
    t: Float,
    bgColor: Color,
    isDarkPaper: Boolean,
    bounds: Rect = Rect(0f, 0f, size.width, size.height)
) {
    val intensity = sin(t * PI).toFloat().coerceIn(0f, 1f)
    if (intensity <= 0.004f) return

    val bLeft = bounds.left
    val bRight = bounds.right
    val bTop = bounds.top
    val bW = bounds.width.coerceAtLeast(1f)
    val bH = bounds.height.coerceAtLeast(1f)

    val maxCurlW = bW * 0.16f
    val curlBackTone = if (isDarkPaper) {
        Color(
            red = (bgColor.red + 0.07f).coerceAtMost(1f),
            green = (bgColor.green + 0.07f).coerceAtMost(1f),
            blue = (bgColor.blue + 0.08f).coerceAtMost(1f)
        )
    } else {
        Color(
            red = (bgColor.red * 0.96f).coerceIn(0f, 1f),
            green = (bgColor.green * 0.95f).coerceIn(0f, 1f),
            blue = (bgColor.blue * 0.93f).coerceIn(0f, 1f)
        )
    }
    val shadowAlpha = (if (isDarkPaper) 0.44f else 0.30f) * intensity
    val shadowW = (bW * (0.08f + 0.14f * intensity)).coerceAtLeast(10f)

    if (leafTurnsRightToLeft) {
        // Unpeeled outgoing page sits on [bLeft .. peelX]; flat next page is exposed on [peelX .. bRight].
        val sEnd = (peelX + shadowW).coerceAtMost(bRight)
        if (sEnd > peelX + 1f) {
            drawRect(
                brush = Brush.horizontalGradient(
                    0.00f to Color.Black.copy(alpha = shadowAlpha),
                    0.40f to Color.Black.copy(alpha = shadowAlpha * 0.42f),
                    1.00f to Color.Transparent,
                    startX = peelX,
                    endX = sEnd
                ),
                topLeft = Offset(peelX, bTop),
                size = Size(sEnd - peelX, bH)
            )
        }
        val curlW = (maxCurlW * intensity).coerceAtMost((peelX - bLeft).coerceAtLeast(0f))
        if (curlW > 2f) {
            val cLeft = peelX - curlW
            drawRect(
                brush = Brush.horizontalGradient(
                    0.00f to Color.Black.copy(alpha = (if (isDarkPaper) 0.28f else 0.18f) * intensity),
                    0.22f to curlBackTone.copy(alpha = 0.94f),
                    0.56f to Color.White.copy(alpha = if (isDarkPaper) 0.18f else 0.88f),
                    0.88f to curlBackTone.copy(alpha = 0.96f),
                    1.00f to Color.Black.copy(alpha = (if (isDarkPaper) 0.34f else 0.24f) * intensity),
                    startX = cLeft,
                    endX = peelX
                ),
                topLeft = Offset(cLeft, bTop),
                size = Size(curlW, bH)
            )
            val backShadowW = (curlW * 0.45f).coerceAtMost((cLeft - bLeft).coerceAtLeast(0f))
            if (backShadowW > 1f) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        0.00f to Color.Transparent,
                        1.00f to Color.Black.copy(alpha = shadowAlpha * 0.55f),
                        startX = cLeft - backShadowW,
                        endX = cLeft
                    ),
                    topLeft = Offset(cLeft - backShadowW, bTop),
                    size = Size(backShadowW, bH)
                )
            }
        }
    } else {
        // Turning L->R: unpeeled outgoing page sits on [peelX .. bRight]; flat incoming page on [bLeft .. peelX].
        val sStart = (peelX - shadowW).coerceAtLeast(bLeft)
        if (peelX > sStart + 1f) {
            drawRect(
                brush = Brush.horizontalGradient(
                    0.00f to Color.Transparent,
                    0.60f to Color.Black.copy(alpha = shadowAlpha * 0.42f),
                    1.00f to Color.Black.copy(alpha = shadowAlpha),
                    startX = sStart,
                    endX = peelX
                ),
                topLeft = Offset(sStart, bTop),
                size = Size(peelX - sStart, bH)
            )
        }
        val curlW = (maxCurlW * intensity).coerceAtMost((bRight - peelX).coerceAtLeast(0f))
        if (curlW > 2f) {
            val cRight = peelX + curlW
            drawRect(
                brush = Brush.horizontalGradient(
                    0.00f to Color.Black.copy(alpha = (if (isDarkPaper) 0.34f else 0.24f) * intensity),
                    0.12f to curlBackTone.copy(alpha = 0.96f),
                    0.44f to Color.White.copy(alpha = if (isDarkPaper) 0.18f else 0.88f),
                    0.78f to curlBackTone.copy(alpha = 0.94f),
                    1.00f to Color.Black.copy(alpha = (if (isDarkPaper) 0.28f else 0.18f) * intensity),
                    startX = peelX,
                    endX = cRight
                ),
                topLeft = Offset(peelX, bTop),
                size = Size(curlW, bH)
            )
            val backShadowW = (curlW * 0.45f).coerceAtMost((bRight - cRight).coerceAtLeast(0f))
            if (backShadowW > 1f) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        0.00f to Color.Black.copy(alpha = shadowAlpha * 0.55f),
                        1.00f to Color.Transparent,
                        startX = cRight,
                        endX = cRight + backShadowW
                    ),
                    topLeft = Offset(cRight, bTop),
                    size = Size(backShadowW, bH)
                )
            }
        }
    }
}

/**
 * Pure GPU 2-page open-book center-hinge flip bounded strictly to the fitted page image bounds.
 * Blank letterbox/pillarbox surround outside the fitted pages stays completely still.
 */
@Composable
private fun TwoPageHingeFlipOverlay(
    fromLayer: GraphicsLayer,
    toLayer: GraphicsLayer,
    progressProvider: () -> Float,
    fromBoundsProvider: (Size) -> Rect,
    toBoundsProvider: (Size) -> Rect,
    leafTurnsRightToLeft: Boolean,
    hingeFraction: Float,
    bgColor: Color
) {
    val isDarkPaper = bgColor.luminance() < 0.35f

    Box(modifier = Modifier.fillMaxSize()) {
        // 1. Flat base spread: stationary half of `fromLayer` + already-waiting flat half of `toLayer`.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val t = progressProvider()
            val hingeX = size.width * hingeFraction
            val fromBounds = fromBoundsProvider(size)
            val toBounds = toBoundsProvider(size)

            drawRect(color = bgColor)

            // Stationary side of `fromLayer`
            val staticHalf = if (leafTurnsRightToLeft) {
                Rect(0f, 0f, hingeX, size.height)
            } else {
                Rect(hingeX, 0f, size.width, size.height)
            }
            val fromStaticRect = intersectRect(fromBounds, staticHalf)
            val toLandingRect = intersectRect(toBounds, staticHalf)
            if (fromStaticRect != null) {
                val p2 = ((t - 0.5f) * 2f).coerceIn(0f, 1f)
                // If `from` extends outside `to`'s landing half (e.g. wide splash -> solo page),
                // gently dissolve the protruding static edge during Phase 2 so it never snaps off.
                val coveredByLanding = toLandingRect != null &&
                    toLandingRect.left <= fromStaticRect.left + 2f &&
                    toLandingRect.right >= fromStaticRect.right - 2f &&
                    toLandingRect.top <= fromStaticRect.top + 2f &&
                    toLandingRect.bottom >= fromStaticRect.bottom - 2f
                clipRect(fromStaticRect.left, fromStaticRect.top, fromStaticRect.right, fromStaticRect.bottom) {
                    drawRect(color = bgColor, topLeft = fromStaticRect.topLeft, size = fromStaticRect.size)
                    drawLayer(fromLayer)
                    if (t > 0.5f && !coveredByLanding) {
                        drawRect(
                            color = bgColor.copy(alpha = p2),
                            topLeft = fromStaticRect.topLeft,
                            size = fromStaticRect.size
                        )
                    }
                    if (t > 0.5f) {
                        drawProjectedLeafShadow(
                            paneLeft = fromStaticRect.left,
                            paneRight = fromStaticRect.right,
                            spineOnLeft = !leafTurnsRightToLeft,
                            elevationFraction = 1f - p2,
                            isLandingPhase = true,
                            isDarkPaper = isDarkPaper,
                            top = fromStaticRect.top,
                            bottom = fromStaticRect.bottom
                        )
                    }
                }
            }

            // Already-flat revealed side of `toLayer` sitting quietly underneath the lifting leaf
            val revealHalf = if (leafTurnsRightToLeft) {
                Rect(hingeX, 0f, size.width, size.height)
            } else {
                Rect(0f, 0f, hingeX, size.height)
            }
            val toRevealRect = intersectRect(toBounds, revealHalf)
            if (toRevealRect != null) {
                clipRect(toRevealRect.left, toRevealRect.top, toRevealRect.right, toRevealRect.bottom) {
                    drawRect(color = bgColor, topLeft = toRevealRect.topLeft, size = toRevealRect.size)
                    drawLayer(toLayer)
                    if (t < 0.5f) {
                        val p1 = (t * 2f).coerceIn(0f, 1f)
                        drawProjectedLeafShadow(
                            paneLeft = toRevealRect.left,
                            paneRight = toRevealRect.right,
                            spineOnLeft = leafTurnsRightToLeft,
                            elevationFraction = p1,
                            isLandingPhase = false,
                            isDarkPaper = isDarkPaper,
                            top = toRevealRect.top,
                            bottom = toRevealRect.bottom
                        )
                    }
                }
            }
        }

        // 2. Phase 1 lifting leaf (`fromLayer` turning half): pivots cleanly off center hinge.
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val t = progressProvider()
                    alpha = if (t < 0.5f) 1f else 0f
                    cameraDistance = TWO_PAGE_CAMERA_DISTANCE * density
                    val fromBounds = fromBoundsProvider(size)
                    val pivotYFrac = if (size.height > 0f) {
                        ((fromBounds.top + fromBounds.bottom) * 0.5f / size.height).coerceIn(0f, 1f)
                    } else 0.5f
                    transformOrigin = TransformOrigin(hingeFraction, pivotYFrac)
                    val p1 = (t * 2f).coerceIn(0f, 1f)
                    rotationY = if (leafTurnsRightToLeft) -p1 * MAX_HALF_FLIP_DEGREES else p1 * MAX_HALF_FLIP_DEGREES
                }
        ) {
            val t = progressProvider()
            if (t >= 0.5f) return@Canvas
            val hingeX = size.width * hingeFraction
            val fromBounds = fromBoundsProvider(size)
            val turnHalf = if (leafTurnsRightToLeft) {
                Rect(hingeX, 0f, size.width, size.height)
            } else {
                Rect(0f, 0f, hingeX, size.height)
            }
            val leafRect = intersectRect(fromBounds, turnHalf) ?: return@Canvas
            clipRect(leafRect.left, leafRect.top, leafRect.right, leafRect.bottom) {
                drawRect(color = bgColor, topLeft = leafRect.topLeft, size = leafRect.size)
                drawLayer(fromLayer)
                drawPhysicalLeafShading(
                    left = leafRect.left,
                    right = leafRect.right,
                    spineOnLeft = leafTurnsRightToLeft,
                    turnIntensity = sin(t * PI).toFloat(),
                    isDarkPaper = isDarkPaper,
                    top = leafRect.top,
                    bottom = leafRect.bottom
                )
            }
        }

        // 3. Phase 2 landing leaf (`toLayer` opposite half): settles gently onto the resting side.
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val t = progressProvider()
                    alpha = if (t >= 0.5f) 1f else 0f
                    cameraDistance = TWO_PAGE_CAMERA_DISTANCE * density
                    val toBounds = toBoundsProvider(size)
                    val pivotYFrac = if (size.height > 0f) {
                        ((toBounds.top + toBounds.bottom) * 0.5f / size.height).coerceIn(0f, 1f)
                    } else 0.5f
                    transformOrigin = TransformOrigin(hingeFraction, pivotYFrac)
                    val p2 = ((t - 0.5f) * 2f).coerceIn(0f, 1f)
                    rotationY = if (leafTurnsRightToLeft) (1f - p2) * MAX_HALF_FLIP_DEGREES else -(1f - p2) * MAX_HALF_FLIP_DEGREES
                }
        ) {
            val t = progressProvider()
            if (t < 0.5f) return@Canvas
            val hingeX = size.width * hingeFraction
            val showRight = !leafTurnsRightToLeft
            val toBounds = toBoundsProvider(size)
            val landHalf = if (showRight) {
                Rect(hingeX, 0f, size.width, size.height)
            } else {
                Rect(0f, 0f, hingeX, size.height)
            }
            val leafRect = intersectRect(toBounds, landHalf) ?: return@Canvas
            clipRect(leafRect.left, leafRect.top, leafRect.right, leafRect.bottom) {
                drawRect(color = bgColor, topLeft = leafRect.topLeft, size = leafRect.size)
                drawLayer(toLayer)
                drawPhysicalLeafShading(
                    left = leafRect.left,
                    right = leafRect.right,
                    spineOnLeft = showRight,
                    turnIntensity = sin(t * PI).toFloat(),
                    isDarkPaper = isDarkPaper,
                    top = leafRect.top,
                    bottom = leafRect.bottom
                )
            }
        }
    }
}

/**
 * Pure GPU single-page 3D hinged book flip strictly bounded to the fitted image rectangle:
 * the outgoing page lifts and swings around its inner spine edge (left for LTR forward, right for
 * RTL manga forward) while casting a retreating shadow onto the flat incoming image underneath.
 */
@Composable
private fun SinglePage3DFlipOverlay(
    fromLayer: GraphicsLayer,
    toLayer: GraphicsLayer,
    progressProvider: () -> Float,
    fromBoundsProvider: (Size) -> Rect,
    toBoundsProvider: (Size) -> Rect,
    leafTurnsRightToLeft: Boolean,
    bgColor: Color
) {
    val isDarkPaper = bgColor.luminance() < 0.35f

    Box(modifier = Modifier.fillMaxSize()) {
        // 1. Flat incoming image sitting calmly underneath inside `toBounds`.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val t = progressProvider()
            val toBounds = toBoundsProvider(size)
            drawRect(color = bgColor)
            clipRect(toBounds.left, toBounds.top, toBounds.right, toBounds.bottom) {
                drawLayer(toLayer)
                drawProjectedLeafShadow(
                    paneLeft = toBounds.left,
                    paneRight = toBounds.right,
                    spineOnLeft = leafTurnsRightToLeft,
                    elevationFraction = t,
                    isLandingPhase = false,
                    isDarkPaper = isDarkPaper,
                    top = toBounds.top,
                    bottom = toBounds.bottom
                )
            }
        }

        // 2. Lifting outgoing image pivoting around its spine edge in 3D inside `fromBounds`.
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val t = progressProvider()
                    val fromBounds = fromBoundsProvider(size)
                    val pivotX = if (leafTurnsRightToLeft) fromBounds.left else fromBounds.right
                    val pivotXFrac = if (size.width > 0f) (pivotX / size.width).coerceIn(0f, 1f) else 0f
                    val pivotYFrac = if (size.height > 0f) {
                        ((fromBounds.top + fromBounds.bottom) * 0.5f / size.height).coerceIn(0f, 1f)
                    } else 0.5f
                    cameraDistance = SINGLE_PAGE_3D_CAMERA_DISTANCE * density
                    transformOrigin = TransformOrigin(pivotXFrac, pivotYFrac)
                    rotationY = if (leafTurnsRightToLeft) -t * MAX_HALF_FLIP_DEGREES else t * MAX_HALF_FLIP_DEGREES
                }
        ) {
            val t = progressProvider()
            val fromBounds = fromBoundsProvider(size)
            clipRect(fromBounds.left, fromBounds.top, fromBounds.right, fromBounds.bottom) {
                drawRect(color = bgColor, topLeft = fromBounds.topLeft, size = fromBounds.size)
                drawLayer(fromLayer)
                drawPhysicalLeafShading(
                    left = fromBounds.left,
                    right = fromBounds.right,
                    spineOnLeft = leafTurnsRightToLeft,
                    turnIntensity = sin(t * PI).toFloat(),
                    isDarkPaper = isDarkPaper,
                    top = fromBounds.top,
                    bottom = fromBounds.bottom
                )
            }
        }
    }
}

/**
 * Pure GPU realistic single-page curl strictly bounded to the fitted image rectangle:
 * - [CurlTouchZone.UPPER]: lifts from the top-outer corner along a diagonal fold axis.
 * - [CurlTouchZone.LOWER]: lifts from the bottom-outer corner along a diagonal fold axis.
 * - [CurlTouchZone.MIDDLE]: rolls the entire outer vertical edge horizontally with a gently
 *   bowed cylindrical silhouette, mirrored back-face bleed-through, specular paper sheen,
 *   and soft drop shadows cast onto both the unpeeled page and the flat incoming page below.
 */
@Composable
private fun BoundedPeelCurlFlipOverlay(
    fromLayer: GraphicsLayer,
    toLayer: GraphicsLayer,
    progressProvider: () -> Float,
    fromBoundsProvider: (Size) -> Rect,
    toBoundsProvider: (Size) -> Rect,
    leafTurnsRightToLeft: Boolean,
    curlZone: CurlTouchZone,
    bgColor: Color
) {
    val isDarkPaper = bgColor.luminance() < 0.35f

    Canvas(modifier = Modifier.fillMaxSize()) {
        val t = progressProvider().coerceIn(0f, 1f)
        val fromBounds = fromBoundsProvider(size)
        val toBounds = toBoundsProvider(size)
        val activeBounds = unionRects(fromBounds, toBounds)

        // Calm static surround outside the fitted image frame.
        drawRect(color = bgColor)

        if (activeBounds.width <= 1f || activeBounds.height <= 1f) return@Canvas
        if (t <= 0.0005f) {
            clipRect(fromBounds.left, fromBounds.top, fromBounds.right, fromBounds.bottom) {
                drawLayer(fromLayer)
            }
            return@Canvas
        }
        if (t >= 0.9995f) {
            clipRect(toBounds.left, toBounds.top, toBounds.right, toBounds.bottom) {
                drawLayer(toLayer)
            }
            return@Canvas
        }

        drawSinglePageCurl(
            fromLayer = fromLayer,
            toLayer = toLayer,
            t = t,
            fromBounds = fromBounds,
            toBounds = toBounds,
            activeBounds = activeBounds,
            leafTurnsRightToLeft = leafTurnsRightToLeft,
            curlZone = curlZone,
            bgColor = bgColor,
            isDarkPaper = isDarkPaper
        )
    }
}

private fun DrawScope.drawSinglePageCurl(
    fromLayer: GraphicsLayer,
    toLayer: GraphicsLayer,
    t: Float,
    fromBounds: Rect,
    toBounds: Rect,
    activeBounds: Rect,
    leafTurnsRightToLeft: Boolean,
    curlZone: CurlTouchZone,
    bgColor: Color,
    isDarkPaper: Boolean
) {
    val dirX = if (leafTurnsRightToLeft) 1f else -1f
    val intensity = sin(t * PI).toFloat().coerceIn(0f, 1f)
    val bW = activeBounds.width.coerceAtLeast(1f)
    val bH = activeBounds.height.coerceAtLeast(1f)

    val nx: Float
    val ny: Float
    val dFold: Float
    val unpeeledPath: Path?
    val peeledPath: Path?
    val flapPath: Path?
    val foldMid: Offset
    val maxFlapDist: Float

    if (curlZone == CurlTouchZone.MIDDLE) {
        nx = dirX
        ny = 0f
        val outerSrcX = if (leafTurnsRightToLeft) activeBounds.right else activeBounds.left
        val foldX = outerSrcX - dirX * bW * t
        dFold = dirX * foldX
        val outerReflectedX = 2f * foldX - outerSrcX
        val flapSpan = abs(outerReflectedX - foldX)

        unpeeledPath = if (leafTurnsRightToLeft) {
            if (foldX > activeBounds.left + 0.5f) {
                Path().apply { addRect(Rect(activeBounds.left, activeBounds.top, foldX, activeBounds.bottom)) }
            } else null
        } else {
            if (foldX < activeBounds.right - 0.5f) {
                Path().apply { addRect(Rect(foldX, activeBounds.top, activeBounds.right, activeBounds.bottom)) }
            } else null
        }
        peeledPath = if (leafTurnsRightToLeft) {
            if (activeBounds.right > foldX + 0.5f) {
                Path().apply { addRect(Rect(foldX, activeBounds.top, activeBounds.right, activeBounds.bottom)) }
            } else null
        } else {
            if (foldX > activeBounds.left + 0.5f) {
                Path().apply { addRect(Rect(activeBounds.left, activeBounds.top, foldX, activeBounds.bottom)) }
            } else null
        }
        val bowY = (bH * 0.026f * intensity).coerceAtMost(flapSpan * 0.25f)
        val cornerTrailX = (flapSpan * 0.16f).coerceAtMost(bW * 0.036f) * intensity
        flapPath = if (flapSpan > 1f) {
            buildBowedMiddleFlapPath(
                foldX = foldX,
                outerX = outerReflectedX,
                top = activeBounds.top,
                bottom = activeBounds.bottom,
                bowY = bowY,
                dirX = dirX,
                cornerTrailX = cornerTrailX
            )
        } else null
        foldMid = Offset(foldX, (activeBounds.top + activeBounds.bottom) * 0.5f)
        maxFlapDist = flapSpan.coerceAtLeast(16f)
    } else {
        // Diagonal fold axis normal N pointing toward the lifting outer corner:
        // starts at ~23° for a natural corner lift and gently straightens toward ~5° across the turn.
        val tiltRad = 0.40f * (1f - t) + 0.09f * t
        val dirY = if (curlZone == CurlTouchZone.UPPER) -1f else 1f
        nx = dirX * cos(tiltRad)
        ny = dirY * sin(tiltRad)

        val corners = listOf(
            Offset(activeBounds.left, activeBounds.top),
            Offset(activeBounds.right, activeBounds.top),
            Offset(activeBounds.right, activeBounds.bottom),
            Offset(activeBounds.left, activeBounds.bottom)
        )
        var dMin = Float.POSITIVE_INFINITY
        var dMax = Float.NEGATIVE_INFINITY
        for (c in corners) {
            val dot = c.x * nx + c.y * ny
            if (dot < dMin) dMin = dot
            if (dot > dMax) dMax = dot
        }
        dFold = dMax - t * (dMax - dMin)

        val unpeeledPoly = clipPolygonByHalfPlane(corners, nx, ny, dFold, keepLessOrEqual = true)
        val peeledPoly = clipPolygonByHalfPlane(corners, nx, ny, dFold, keepLessOrEqual = false)
        val curledFlapPoly = peeledPoly.map { reflectPointAcrossFold(it, nx, ny, dFold) }

        val foldPts = peeledPoly.filter { abs(it.x * nx + it.y * ny - dFold) < 1.5f }
        foldMid = if (foldPts.size >= 2) {
            Offset((foldPts.first().x + foldPts.last().x) * 0.5f, (foldPts.first().y + foldPts.last().y) * 0.5f)
        } else {
            Offset(activeBounds.center.x, activeBounds.center.y)
        }
        unpeeledPath = if (unpeeledPoly.size >= 3) unpeeledPoly.toClosedPath() else null
        peeledPath = if (peeledPoly.size >= 3) peeledPoly.toClosedPath() else null
        flapPath = if (curledFlapPoly.size >= 3) curledFlapPoly.toClosedPath() else null
        maxFlapDist = if (curledFlapPoly.isNotEmpty()) {
            curledFlapPoly.maxOf { p -> abs(p.x * nx + p.y * ny - dFold) }.coerceAtLeast(16f)
        } else 16f
    }

    clipRect(activeBounds.left, activeBounds.top, activeBounds.right, activeBounds.bottom) {
        // 1. Incoming page sitting 100% flat and motionless inside `toBounds`.
        clipRect(toBounds.left, toBounds.top, toBounds.right, toBounds.bottom) {
            drawLayer(toLayer)
            // Soft cast shadow falling onto the freshly exposed next page (+N side).
            if (peeledPath != null && intensity > 0.005f) {
                val nextShadowW = (bW * (0.08f + 0.14f * intensity)).coerceAtLeast(14f)
                val nextShadowAlpha = (if (isDarkPaper) 0.48f else 0.34f) * intensity
                clipPath(peeledPath) {
                    drawRect(
                        brush = Brush.linearGradient(
                            0.00f to Color.Black.copy(alpha = nextShadowAlpha),
                            0.28f to Color.Black.copy(alpha = nextShadowAlpha * 0.50f),
                            0.65f to Color.Black.copy(alpha = nextShadowAlpha * 0.14f),
                            1.00f to Color.Transparent,
                            start = foldMid,
                            end = Offset(foldMid.x + nx * nextShadowW, foldMid.y + ny * nextShadowW)
                        ),
                        topLeft = toBounds.topLeft,
                        size = toBounds.size
                    )
                }
            }
        }

        // 2. Remaining unpeeled outgoing page inside `unpeeledPath` ∩ `fromBounds`.
        if (unpeeledPath != null) {
            clipPath(unpeeledPath) {
                clipRect(fromBounds.left, fromBounds.top, fromBounds.right, fromBounds.bottom) {
                    drawRect(color = bgColor, topLeft = fromBounds.topLeft, size = fromBounds.size)
                    drawLayer(fromLayer)

                    // Real shaped drop shadow cast by the lifted curled sheet onto the unpeeled page.
                    if (flapPath != null && intensity > 0.005f) {
                        val liftNear = (bW * 0.016f * intensity).coerceAtLeast(3f)
                        val liftFar = (bW * 0.042f * intensity).coerceAtLeast(8f)
                        translate(left = -nx * liftFar, top = -ny * liftFar) {
                            drawPath(
                                path = flapPath,
                                color = Color.Black.copy(alpha = (if (isDarkPaper) 0.18f else 0.10f) * intensity)
                            )
                        }
                        translate(left = -nx * liftNear, top = -ny * liftNear) {
                            drawPath(
                                path = flapPath,
                                color = Color.Black.copy(alpha = (if (isDarkPaper) 0.30f else 0.19f) * intensity)
                            )
                        }
                    }
                }
            }
        }

        // 3. Curled-over paper flap showing mirrored back of `fromLayer`, cylindrical 3D roll highlight,
        //    inner crease shadow, and crisp physical paper-edge rim.
        if (flapPath != null) {
            val isMiddle = curlZone == CurlTouchZone.MIDDLE
            val curlLightDepth = maxFlapDist.coerceAtMost(bW * if (isMiddle) 0.48f else 0.42f).coerceAtLeast(24f)

            val paperBackTint = if (isDarkPaper) {
                Color(
                    red = (bgColor.red + 0.11f).coerceAtMost(1f),
                    green = (bgColor.green + 0.11f).coerceAtMost(1f),
                    blue = (bgColor.blue + 0.12f).coerceAtMost(1f)
                )
            } else {
                Color(
                    red = (bgColor.red * 0.96f).coerceIn(0f, 1f),
                    green = (bgColor.green * 0.945f).coerceIn(0f, 1f),
                    blue = (bgColor.blue * 0.91f).coerceIn(0f, 1f)
                )
            }

            clipPath(flapPath) {
                // Opaque backing so underlying page never bleeds through.
                drawRect(color = paperBackTint, topLeft = activeBounds.topLeft, size = activeBounds.size)

                // Mirror-reflected `fromLayer` faintly showing through the paper back.
                val reflectMatrix = buildFoldReflectionMatrix(nx, ny, dFold)
                withTransform({ transform(reflectMatrix) }) {
                    clipRect(fromBounds.left, fromBounds.top, fromBounds.right, fromBounds.bottom) {
                        drawLayer(fromLayer)
                    }
                }
                // Semi-opaque paper fiber veil over the mirrored ink for realistic paper translucency.
                drawRect(
                    color = paperBackTint.copy(alpha = if (isDarkPaper) 0.78f else 0.75f),
                    topLeft = activeBounds.topLeft,
                    size = activeBounds.size
                )

                // Cylindrical 3D curl roll lighting perpendicular to the fold axis (-N direction).
                val highlightAlpha = (if (isDarkPaper) 0.24f else 0.70f) * intensity.coerceAtLeast(0.35f)
                val creaseAlpha = (if (isDarkPaper) 0.36f else 0.24f) * intensity.coerceAtLeast(0.35f)
                val outerShadeAlpha = (if (isDarkPaper) 0.24f else 0.13f) * intensity.coerceAtLeast(0.35f)
                drawRect(
                    brush = if (isMiddle) {
                        Brush.linearGradient(
                            0.00f to Color.Black.copy(alpha = creaseAlpha),
                            0.09f to Color.Black.copy(alpha = creaseAlpha * 0.28f),
                            0.24f to Color.White.copy(alpha = highlightAlpha),
                            0.46f to Color.White.copy(alpha = highlightAlpha * 0.26f),
                            0.72f to Color.Transparent,
                            0.91f to Color.Black.copy(alpha = outerShadeAlpha * 0.65f),
                            1.00f to Color.Black.copy(alpha = outerShadeAlpha),
                            start = foldMid,
                            end = Offset(foldMid.x - nx * curlLightDepth, foldMid.y - ny * curlLightDepth)
                        )
                    } else {
                        Brush.linearGradient(
                            0.00f to Color.Black.copy(alpha = creaseAlpha),
                            0.08f to Color.Black.copy(alpha = creaseAlpha * 0.25f),
                            0.20f to Color.White.copy(alpha = highlightAlpha),
                            0.40f to Color.White.copy(alpha = highlightAlpha * 0.22f),
                            0.65f to Color.Transparent,
                            0.90f to Color.Black.copy(alpha = outerShadeAlpha * 0.6f),
                            1.00f to Color.Black.copy(alpha = outerShadeAlpha),
                            start = foldMid,
                            end = Offset(foldMid.x - nx * curlLightDepth, foldMid.y - ny * curlLightDepth)
                        )
                    },
                    topLeft = activeBounds.topLeft,
                    size = activeBounds.size
                )
            }

            // Subtle crisp paper-edge rim along the lifted sheet silhouette.
            drawPath(
                path = flapPath,
                color = if (isDarkPaper) {
                    Color.White.copy(alpha = 0.16f * intensity)
                } else {
                    Color.Black.copy(alpha = 0.20f * intensity)
                },
                style = Stroke(width = 1.dp.toPx())
            )
        }
    }
}

/**
 * Pure GPU bound-book two-page spread curl strictly bounded to the fitted spread rectangles:
 * - Lifts the turning page from the upper corner, middle outer edge, or lower corner depending on
 *   [curlZone] ([CurlTouchZone.UPPER], [CurlTouchZone.MIDDLE], [CurlTouchZone.LOWER]).
 * - Stops cleanly AT the center book spine (`x = hingeX`) — the fold never detaches from or crosses
 *   past the center binding — while the turning leaf unfolds across the spine to cover the resting
 *   opposite page with the real next facing page rendered right-side up via [buildSpreadBackPageMatrix].
 */
@Composable
private fun TwoPageBoundCurlFlipOverlay(
    fromLayer: GraphicsLayer,
    toLayer: GraphicsLayer,
    progressProvider: () -> Float,
    fromBoundsProvider: (Size) -> Rect,
    toBoundsProvider: (Size) -> Rect,
    leafTurnsRightToLeft: Boolean,
    hingeFraction: Float,
    curlZone: CurlTouchZone,
    bgColor: Color
) {
    val isDarkPaper = bgColor.luminance() < 0.35f

    Canvas(modifier = Modifier.fillMaxSize()) {
        val t = progressProvider().coerceIn(0f, 1f)
        val fromBounds = fromBoundsProvider(size)
        val toBounds = toBoundsProvider(size)
        val activeBounds = unionRects(fromBounds, toBounds)

        // Calm static surround outside the fitted spread bounds.
        drawRect(color = bgColor)

        if (activeBounds.width <= 1f || activeBounds.height <= 1f) return@Canvas
        if (t <= 0.0005f) {
            clipRect(fromBounds.left, fromBounds.top, fromBounds.right, fromBounds.bottom) {
                drawLayer(fromLayer)
            }
            return@Canvas
        }
        if (t >= 0.9995f) {
            clipRect(toBounds.left, toBounds.top, toBounds.right, toBounds.bottom) {
                drawLayer(toLayer)
            }
            return@Canvas
        }

        val hingeX = size.width * hingeFraction
        val turningHalf = if (leafTurnsRightToLeft) {
            Rect(hingeX, 0f, size.width, size.height)
        } else {
            Rect(0f, 0f, hingeX, size.height)
        }
        val landingHalf = if (leafTurnsRightToLeft) {
            Rect(0f, 0f, hingeX, size.height)
        } else {
            Rect(hingeX, 0f, size.width, size.height)
        }

        val turningBounds = intersectRect(fromBounds, turningHalf)
        if (turningBounds == null || turningBounds.width <= 2f) {
            // Solo portrait page sitting only on the stationary half with a blank turning side:
            // curl the visible page smoothly instead of snapping.
            drawSinglePageCurl(
                fromLayer = fromLayer,
                toLayer = toLayer,
                t = t,
                fromBounds = fromBounds,
                toBounds = toBounds,
                activeBounds = activeBounds,
                leafTurnsRightToLeft = leafTurnsRightToLeft,
                curlZone = curlZone,
                bgColor = bgColor,
                isDarkPaper = isDarkPaper
            )
            return@Canvas
        }

        val fromStaticRect = intersectRect(fromBounds, landingHalf)
        val toRevealRect = intersectRect(toBounds, turningHalf)
        val toLandingRect = intersectRect(toBounds, landingHalf)

        // Anchor the turning leaf flush to the center spine `hingeX` and span the union of the
        // outgoing turning page and the spine-mirror of the incoming landing page so the back face
        // settles at exact 100% coverage with zero pop even if scanned page widths vary slightly.
        val anchoredTurn = if (leafTurnsRightToLeft) {
            Rect(hingeX, turningBounds.top, turningBounds.right.coerceAtLeast(hingeX + 1f), turningBounds.bottom)
        } else {
            Rect(turningBounds.left.coerceAtMost(hingeX - 1f), turningBounds.top, hingeX, turningBounds.bottom)
        }
        val sheetBounds = if (toLandingRect != null) {
            val mirroredLanding = mirrorRectAcrossX(toLandingRect, hingeX)
            val merged = unionRects(anchoredTurn, mirroredLanding)
            if (leafTurnsRightToLeft) {
                Rect(hingeX, merged.top, merged.right, merged.bottom)
            } else {
                Rect(merged.left, merged.top, hingeX, merged.bottom)
            }
        } else {
            anchoredTurn
        }
        val leafW = sheetBounds.width.coerceAtLeast(1f)
        val leafH = sheetBounds.height.coerceAtLeast(1f)
        val dirX = if (leafTurnsRightToLeft) 1f else -1f
        val intensity = sin(t * PI).toFloat().coerceIn(0f, 1f)

        val nx: Float
        val ny: Float
        val dFold: Float
        val unpeeledPath: Path?
        val peeledPath: Path?
        val flapPath: Path?
        val foldMid: Offset
        val maxFlapDist: Float

        if (curlZone == CurlTouchZone.MIDDLE) {
            nx = dirX
            ny = 0f
            val outerSrcX = if (leafTurnsRightToLeft) sheetBounds.right else sheetBounds.left
            val foldX = outerSrcX - dirX * leafW * t // advances from outer edge and stops at exact `hingeX` at t = 1
            dFold = dirX * foldX
            val outerReflectedX = 2f * foldX - outerSrcX
            val flapSpan = abs(outerReflectedX - foldX)

            unpeeledPath = if (leafTurnsRightToLeft) {
                if (foldX > sheetBounds.left + 0.5f) {
                    Path().apply { addRect(Rect(sheetBounds.left, sheetBounds.top, foldX, sheetBounds.bottom)) }
                } else null
            } else {
                if (foldX < sheetBounds.right - 0.5f) {
                    Path().apply { addRect(Rect(foldX, sheetBounds.top, sheetBounds.right, sheetBounds.bottom)) }
                } else null
            }
            peeledPath = if (leafTurnsRightToLeft) {
                if (sheetBounds.right > foldX + 0.5f) {
                    Path().apply { addRect(Rect(foldX, sheetBounds.top, sheetBounds.right, sheetBounds.bottom)) }
                } else null
            } else {
                if (foldX > sheetBounds.left + 0.5f) {
                    Path().apply { addRect(Rect(sheetBounds.left, sheetBounds.top, foldX, sheetBounds.bottom)) }
                } else null
            }
            val bowY = (leafH * 0.022f * intensity).coerceAtMost(flapSpan * 0.22f)
            val cornerTrailX = (flapSpan * 0.14f).coerceAtMost(leafW * 0.045f) * intensity
            flapPath = if (flapSpan > 1f) {
                buildBowedMiddleFlapPath(
                    foldX = foldX,
                    outerX = outerReflectedX,
                    top = sheetBounds.top,
                    bottom = sheetBounds.bottom,
                    bowY = bowY,
                    dirX = dirX,
                    cornerTrailX = cornerTrailX
                )
            } else null
            foldMid = Offset(foldX, (sheetBounds.top + sheetBounds.bottom) * 0.5f)
            maxFlapDist = flapSpan.coerceAtLeast(16f)
        } else {
            // Diagonal upper/lower corner lift whose tilt decays cleanly to 0° at `t = 1` so the
            // fold line stops vertically flush along the center spine `x = hingeX`.
            val tiltRad = 0.42f * (1f - t) * sqrt(1f - t)
            val dirY = if (curlZone == CurlTouchZone.UPPER) -1f else 1f
            nx = dirX * cos(tiltRad)
            ny = dirY * sin(tiltRad)

            val sheetCorners = listOf(
                Offset(sheetBounds.left, sheetBounds.top),
                Offset(sheetBounds.right, sheetBounds.top),
                Offset(sheetBounds.right, sheetBounds.bottom),
                Offset(sheetBounds.left, sheetBounds.bottom)
            )
            val dMax = sheetCorners.maxOf { it.x * nx + it.y * ny }
            val dSpineMax = maxOf(
                hingeX * nx + sheetBounds.top * ny,
                hingeX * nx + sheetBounds.bottom * ny
            )
            dFold = dMax - t * (dMax - dSpineMax)

            val unpeeledPoly = clipPolygonByHalfPlane(sheetCorners, nx, ny, dFold, keepLessOrEqual = true)
            val peeledPoly = clipPolygonByHalfPlane(sheetCorners, nx, ny, dFold, keepLessOrEqual = false)
            val curledFlapPoly = peeledPoly.map { reflectPointAcrossFold(it, nx, ny, dFold) }

            val foldPts = peeledPoly.filter { abs(it.x * nx + it.y * ny - dFold) < 1.5f }
            foldMid = if (foldPts.size >= 2) {
                Offset((foldPts.first().x + foldPts.last().x) * 0.5f, (foldPts.first().y + foldPts.last().y) * 0.5f)
            } else {
                Offset(hingeX, (sheetBounds.top + sheetBounds.bottom) * 0.5f)
            }
            unpeeledPath = if (unpeeledPoly.size >= 3) unpeeledPoly.toClosedPath() else null
            peeledPath = if (peeledPoly.size >= 3) peeledPoly.toClosedPath() else null
            flapPath = if (curledFlapPoly.size >= 3) curledFlapPoly.toClosedPath() else null
            maxFlapDist = if (curledFlapPoly.isNotEmpty()) {
                curledFlapPoly.maxOf { p -> abs(p.x * nx + p.y * ny - dFold) }.coerceAtLeast(16f)
            } else 16f
        }

        clipRect(activeBounds.left, activeBounds.top, activeBounds.right, activeBounds.bottom) {
            // 1a. Freshly revealed next page sitting 100% flat on the turning side (`toRevealRect`).
            if (toRevealRect != null) {
                clipRect(toRevealRect.left, toRevealRect.top, toRevealRect.right, toRevealRect.bottom) {
                    drawLayer(toLayer)
                    if (peeledPath != null && intensity > 0.005f) {
                        val nextShadowW = (leafW * (0.12f + 0.18f * intensity)).coerceAtLeast(14f)
                        val nextShadowAlpha = (if (isDarkPaper) 0.46f else 0.32f) * intensity
                        clipPath(peeledPath) {
                            drawRect(
                                brush = Brush.linearGradient(
                                    0.00f to Color.Black.copy(alpha = nextShadowAlpha),
                                    0.30f to Color.Black.copy(alpha = nextShadowAlpha * 0.48f),
                                    0.68f to Color.Black.copy(alpha = nextShadowAlpha * 0.12f),
                                    1.00f to Color.Transparent,
                                    start = foldMid,
                                    end = Offset(foldMid.x + nx * nextShadowW, foldMid.y + ny * nextShadowW)
                                ),
                                topLeft = toRevealRect.topLeft,
                                size = toRevealRect.size
                            )
                        }
                    }
                }
            }

            // 1b. Resting opposite page (`fromStaticRect`) sitting flat while the curling leaf
            //     glides across the center spine to cover it like a physical open book.
            if (fromStaticRect != null) {
                clipRect(fromStaticRect.left, fromStaticRect.top, fromStaticRect.right, fromStaticRect.bottom) {
                    drawLayer(fromLayer)
                    if (toLandingRect == null && t > 0.72f) {
                        val fade = ((t - 0.72f) / 0.28f).coerceIn(0f, 1f)
                        drawRect(
                            color = bgColor.copy(alpha = fade),
                            topLeft = fromStaticRect.topLeft,
                            size = fromStaticRect.size
                        )
                    }
                    if (flapPath != null && intensity > 0.005f) {
                        val liftNear = (leafW * 0.022f * intensity).coerceAtLeast(3f)
                        val liftFar = (leafW * 0.058f * intensity).coerceAtLeast(8f)
                        translate(left = -nx * liftFar, top = -ny * liftFar) {
                            drawPath(
                                path = flapPath,
                                color = Color.Black.copy(alpha = (if (isDarkPaper) 0.20f else 0.11f) * intensity)
                            )
                        }
                        translate(left = -nx * liftNear, top = -ny * liftNear) {
                            drawPath(
                                path = flapPath,
                                color = Color.Black.copy(alpha = (if (isDarkPaper) 0.34f else 0.21f) * intensity)
                            )
                        }
                    }
                }
            }

            // 2. Remaining unpeeled portion of the turning page (`unpeeledPath` ∩ `turningBounds`).
            if (unpeeledPath != null) {
                clipPath(unpeeledPath) {
                    clipRect(turningBounds.left, turningBounds.top, turningBounds.right, turningBounds.bottom) {
                        drawRect(color = bgColor, topLeft = turningBounds.topLeft, size = turningBounds.size)
                        drawLayer(fromLayer)
                        if (flapPath != null && intensity > 0.005f) {
                            val liftNear = (leafW * 0.022f * intensity).coerceAtLeast(3f)
                            val liftFar = (leafW * 0.058f * intensity).coerceAtLeast(8f)
                            translate(left = -nx * liftFar, top = -ny * liftFar) {
                                drawPath(
                                    path = flapPath,
                                    color = Color.Black.copy(alpha = (if (isDarkPaper) 0.20f else 0.11f) * intensity)
                                )
                            }
                            translate(left = -nx * liftNear, top = -ny * liftNear) {
                                drawPath(
                                    path = flapPath,
                                    color = Color.Black.copy(alpha = (if (isDarkPaper) 0.34f else 0.21f) * intensity)
                                )
                            }
                        }
                    }
                }
            }

            // Subtle bound-book center spine gutter shadow underneath the turning leaf.
            if (intensity > 0.005f) {
                val spineBand = (leafW * 0.055f).coerceIn(8f, 24f)
                val spinePeak = (if (isDarkPaper) 0.24f else 0.11f) * intensity
                drawRect(
                    brush = Brush.horizontalGradient(
                        0.0f to Color.Transparent,
                        0.44f to Color.Black.copy(alpha = spinePeak * 0.45f),
                        0.50f to Color.Black.copy(alpha = spinePeak),
                        0.56f to Color.Black.copy(alpha = spinePeak * 0.45f),
                        1.0f to Color.Transparent,
                        startX = hingeX - spineBand,
                        endX = hingeX + spineBand
                    ),
                    topLeft = Offset(hingeX - spineBand, activeBounds.top),
                    size = Size(spineBand * 2f, activeBounds.height)
                )
            }

            // 3. Curled-over leaf unfolding across the center spine to cover the opposite page,
            //    carrying the real next facing page (`toLandingRect`) upright on its back face.
            if (flapPath != null) {
                val isMiddle = curlZone == CurlTouchZone.MIDDLE
                val curlLightDepth = maxFlapDist.coerceAtMost(leafW * if (isMiddle) 0.68f else 0.60f).coerceAtLeast(24f)

                clipPath(flapPath) {
                    // Opaque page base so the opposite page being covered never bleeds through.
                    drawRect(color = bgColor, topLeft = activeBounds.topLeft, size = activeBounds.size)

                    if (toLandingRect != null) {
                        val backPageMatrix = buildSpreadBackPageMatrix(nx, ny, dFold, hingeX)
                        withTransform({ transform(backPageMatrix) }) {
                            clipRect(
                                toLandingRect.left,
                                toLandingRect.top,
                                toLandingRect.right,
                                toLandingRect.bottom
                            ) {
                                drawLayer(toLayer)
                            }
                        }
                        // Realistic cylindrical paper-curl lighting that keeps the back-face artwork/text
                        // sharp and fades cleanly to exact 0 as the leaf settles flat onto the opposite page.
                        if (intensity > 0.005f) {
                            val creaseAlpha = (if (isDarkPaper) 0.34f else 0.24f) * intensity
                            val highlightAlpha = (if (isDarkPaper) 0.14f else 0.38f) * intensity
                            val outerShadeAlpha = (if (isDarkPaper) 0.18f else 0.10f) * intensity
                            drawRect(
                                brush = Brush.linearGradient(
                                    0.00f to Color.Black.copy(alpha = creaseAlpha),
                                    0.09f to Color.Black.copy(alpha = creaseAlpha * 0.24f),
                                    0.22f to Color.White.copy(alpha = highlightAlpha),
                                    0.44f to Color.White.copy(alpha = highlightAlpha * 0.20f),
                                    0.70f to Color.Transparent,
                                    0.90f to Color.Black.copy(alpha = outerShadeAlpha * 0.55f),
                                    1.00f to Color.Black.copy(alpha = outerShadeAlpha),
                                    start = foldMid,
                                    end = Offset(foldMid.x - nx * curlLightDepth, foldMid.y - ny * curlLightDepth)
                                ),
                                topLeft = activeBounds.topLeft,
                                size = activeBounds.size
                            )
                        }
                    } else if (intensity > 0.005f) {
                        // Landing onto a blank facing side (e.g. closing onto a solo cover):
                        // show translucent paper back with faint mirrored bleed that settles cleanly to bgColor.
                        val paperBackTint = if (isDarkPaper) {
                            Color(
                                red = (bgColor.red + 0.10f).coerceAtMost(1f),
                                green = (bgColor.green + 0.10f).coerceAtMost(1f),
                                blue = (bgColor.blue + 0.11f).coerceAtMost(1f)
                            )
                        } else {
                            Color(
                                red = (bgColor.red * 0.96f).coerceIn(0f, 1f),
                                green = (bgColor.green * 0.945f).coerceIn(0f, 1f),
                                blue = (bgColor.blue * 0.91f).coerceIn(0f, 1f)
                            )
                        }
                        val reflectMatrix = buildFoldReflectionMatrix(nx, ny, dFold)
                        withTransform({ transform(reflectMatrix) }) {
                            clipRect(turningBounds.left, turningBounds.top, turningBounds.right, turningBounds.bottom) {
                                drawLayer(fromLayer)
                            }
                        }
                        // Blend mirrored ink down to pure bgColor as the blank leaf finishes settling.
                        drawRect(
                            color = paperBackTint.copy(alpha = (0.76f * intensity).coerceIn(0f, 1f)),
                            topLeft = activeBounds.topLeft,
                            size = activeBounds.size
                        )
                        drawRect(
                            color = bgColor.copy(alpha = (1f - intensity).coerceIn(0f, 1f)),
                            topLeft = activeBounds.topLeft,
                            size = activeBounds.size
                        )
                        val creaseAlpha = (if (isDarkPaper) 0.30f else 0.20f) * intensity
                        val highlightAlpha = (if (isDarkPaper) 0.16f else 0.42f) * intensity
                        drawRect(
                            brush = Brush.linearGradient(
                                0.00f to Color.Black.copy(alpha = creaseAlpha),
                                0.22f to Color.White.copy(alpha = highlightAlpha),
                                0.65f to Color.Transparent,
                                1.00f to Color.Black.copy(alpha = creaseAlpha * 0.45f),
                                start = foldMid,
                                end = Offset(foldMid.x - nx * curlLightDepth, foldMid.y - ny * curlLightDepth)
                            ),
                            topLeft = activeBounds.topLeft,
                            size = activeBounds.size
                        )
                    }
                }

                // Crisp physical paper-edge rim along the turning leaf silhouette (fades out at t = 1).
                if (intensity > 0.005f) {
                    drawPath(
                        path = flapPath,
                        color = if (isDarkPaper) {
                            Color.White.copy(alpha = 0.16f * intensity)
                        } else {
                            Color.Black.copy(alpha = 0.20f * intensity)
                        },
                        style = Stroke(width = 1.dp.toPx())
                    )
                }
            }
        }
    }
}

/**
 * Pure GPU side-by-side slide strictly bounded to the fitted image rectangle: the letterbox/pillarbox
 * surround stays calm and motionless while only the page images slide cleanly within their frame.
 */
@Composable
private fun BoundedSlideFlipOverlay(
    fromLayer: GraphicsLayer,
    toLayer: GraphicsLayer,
    progressProvider: () -> Float,
    fromBoundsProvider: (Size) -> Rect,
    toBoundsProvider: (Size) -> Rect,
    leafTurnsRightToLeft: Boolean,
    bgColor: Color
) {
    val isDarkPaper = bgColor.luminance() < 0.35f

    Canvas(modifier = Modifier.fillMaxSize()) {
        val t = progressProvider()
        val fromBounds = fromBoundsProvider(size)
        val toBounds = toBoundsProvider(size)
        val activeBounds = unionRects(fromBounds, toBounds)
        val spanW = activeBounds.width.coerceAtLeast(1f)
        val outDx = if (leafTurnsRightToLeft) -t * spanW else t * spanW
        val inDx = if (leafTurnsRightToLeft) (1f - t) * spanW else -(1f - t) * spanW

        drawRect(color = bgColor)
        clipRect(activeBounds.left, activeBounds.top, activeBounds.right, activeBounds.bottom) {
            // Outgoing page image sliding out
            translate(left = outDx) {
                clipRect(fromBounds.left, fromBounds.top, fromBounds.right, fromBounds.bottom) {
                    drawLayer(fromLayer)
                }
            }
            // Incoming page image sliding in right behind it
            translate(left = inDx) {
                clipRect(toBounds.left, toBounds.top, toBounds.right, toBounds.bottom) {
                    drawLayer(toLayer)
                }
            }
            // Subtle seam shadow strictly across the image height
            val intensity = sin(t * PI).toFloat().coerceIn(0f, 1f)
            if (intensity > 0.01f) {
                val seamX = if (leafTurnsRightToLeft) activeBounds.right + outDx else activeBounds.left + outDx
                val sw = (spanW * 0.045f).coerceIn(8f, 36f)
                val alpha = (if (isDarkPaper) 0.32f else 0.16f) * intensity
                if (leafTurnsRightToLeft) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.Black.copy(alpha = alpha),
                            1f to Color.Transparent,
                            startX = seamX,
                            endX = seamX + sw
                        ),
                        topLeft = Offset(seamX, activeBounds.top),
                        size = Size(sw, activeBounds.height)
                    )
                } else {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.Transparent,
                            1f to Color.Black.copy(alpha = alpha),
                            startX = seamX - sw,
                            endX = seamX
                        ),
                        topLeft = Offset(seamX - sw, activeBounds.top),
                        size = Size(sw, activeBounds.height)
                    )
                }
            }
        }
    }
}

/**
 * Pure GPU Cover / Stack animation strictly bounded to the fitted image rectangle: the top page
 * glides smoothly off while casting a soft elevation shadow over the stationary incoming page below.
 */
@Composable
private fun BoundedStackFlipOverlay(
    fromLayer: GraphicsLayer,
    toLayer: GraphicsLayer,
    progressProvider: () -> Float,
    fromBoundsProvider: (Size) -> Rect,
    toBoundsProvider: (Size) -> Rect,
    leafTurnsRightToLeft: Boolean,
    bgColor: Color
) {
    val isDarkPaper = bgColor.luminance() < 0.35f

    Canvas(modifier = Modifier.fillMaxSize()) {
        val t = progressProvider()
        val fromBounds = fromBoundsProvider(size)
        val toBounds = toBoundsProvider(size)
        val activeBounds = unionRects(fromBounds, toBounds)
        val spanW = activeBounds.width.coerceAtLeast(1f)
        val dx = if (leafTurnsRightToLeft) -t * spanW else t * spanW

        drawRect(color = bgColor)
        clipRect(activeBounds.left, activeBounds.top, activeBounds.right, activeBounds.bottom) {
            // 1. Resting incoming page underneath, gently brightening as top sheet lifts off
            clipRect(toBounds.left, toBounds.top, toBounds.right, toBounds.bottom) {
                drawLayer(toLayer)
                val dimAlpha = (if (isDarkPaper) 0.26f else 0.14f) * (1f - t)
                if (dimAlpha > 0.004f) {
                    drawRect(
                        color = Color.Black.copy(alpha = dimAlpha),
                        topLeft = toBounds.topLeft,
                        size = toBounds.size
                    )
                }
            }

            // 2. Soft drop shadow cast by the gliding top sheet's trailing edge onto the page below
            val shadowAlpha = (if (isDarkPaper) 0.42f else 0.26f) * sin(t * PI).toFloat().coerceIn(0f, 1f)
            val shadowW = (spanW * 0.10f).coerceIn(12f, 64f)
            if (shadowAlpha > 0.004f) {
                if (leafTurnsRightToLeft) {
                    val edgeX = fromBounds.right + dx
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.Black.copy(alpha = shadowAlpha),
                            1f to Color.Transparent,
                            startX = edgeX,
                            endX = edgeX + shadowW
                        ),
                        topLeft = Offset(edgeX, fromBounds.top),
                        size = Size(shadowW, fromBounds.height)
                    )
                } else {
                    val edgeX = fromBounds.left + dx
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.Transparent,
                            1f to Color.Black.copy(alpha = shadowAlpha),
                            startX = edgeX - shadowW,
                            endX = edgeX
                        ),
                        topLeft = Offset(edgeX - shadowW, fromBounds.top),
                        size = Size(shadowW, fromBounds.height)
                    )
                }
            }

            // 3. Gliding outgoing top page clipped strictly to `fromBounds`
            translate(left = dx) {
                clipRect(fromBounds.left, fromBounds.top, fromBounds.right, fromBounds.bottom) {
                    drawRect(color = bgColor, topLeft = fromBounds.topLeft, size = fromBounds.size)
                    drawLayer(fromLayer)
                }
            }
        }
    }
}

/**
 * Hardware-captured outgoing snapshot used by [PageFlipOverlay] for flicker-free EPUB WebView flips.
 * Held opaque at `t = 0` until [readyToAnimate] becomes true (after Chromium commits the new page),
 * then smoothly flips over the already-flat live WebView underneath.
 */
data class PageFlipSnapshot(
    val outgoing: Bitmap,
    val readyToAnimate: Boolean = false,
    /** +1 for next page, -1 for previous page. */
    val direction: Int,
    /** True on wide/foldable two-column open-book layouts so the leaf hinges at the center spine. */
    val isSpread: Boolean,
    val token: Int,
    /** True when initiated by an interactive finger drag rather than a tap/arrow press. */
    val interactiveDrag: Boolean = false,
    /** Set true when an interactive drag is cancelled/released back to the starting page. */
    val cancelToOrigin: Boolean = false
)

/**
 * Plays a smooth, zero-recomposition physical paper-flip animation over a live EPUB WebView,
 * supporting both programmatic turns (taps/arrows/chapter switches) and 1:1 interactive finger drags.
 */
@Composable
fun PageFlipOverlay(
    snapshot: PageFlipSnapshot,
    onFinished: (cancelled: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    isDragging: Boolean = false,
    dragFractionProvider: (() -> Float)? = null
) {
    val progress = remember(snapshot.token) { Animatable(0f) }
    val outgoingImage = remember(snapshot.token, snapshot.outgoing) { snapshot.outgoing.asImageBitmap() }
    val latestOnFinished by rememberUpdatedState(onFinished)
    val latestDragProvider by rememberUpdatedState(dragFractionProvider)
    val isDarkPaper = PaperColors.isDark
    val bgColor = PaperColors.ReadingPage

    val fold = LocalFoldState.current
    var containerWindowX by remember { mutableFloatStateOf(0f) }
    var containerWidthPx by remember { mutableFloatStateOf(0f) }
    val hingeFraction = remember(fold.verticalHingeX, containerWindowX, containerWidthPx) {
        computeLocalHingeFraction(fold.verticalHingeX, containerWindowX, containerWidthPx)
    }

    LaunchedEffect(snapshot.token, snapshot.readyToAnimate, isDragging, snapshot.cancelToOrigin) {
        if (isDragging) return@LaunchedEffect
        if (snapshot.cancelToOrigin) {
            val startFrac = latestDragProvider?.invoke()?.coerceIn(0f, 1f) ?: progress.value
            progress.snapTo(startFrac)
            val backMs = (startFrac * PHYSICAL_CANCEL_SETTLE_MS).toInt()
                .coerceIn(100, PHYSICAL_CANCEL_SETTLE_MS.toInt())
            progress.animateTo(0f, tween(durationMillis = backMs, easing = BookFlipEasing))
            latestOnFinished(true)
            return@LaunchedEffect
        }
        if (snapshot.readyToAnimate) {
            val startFrac = if (snapshot.interactiveDrag) {
                latestDragProvider?.invoke()?.coerceIn(0f, 1f) ?: 0f
            } else {
                0f
            }
            progress.snapTo(startFrac)
            val durationMs = if (snapshot.interactiveDrag) {
                ((1f - startFrac) * PHYSICAL_DRAG_SETTLE_MS).toInt()
                    .coerceIn(140, PHYSICAL_DRAG_SETTLE_MS.toInt())
            } else {
                PHYSICAL_FULL_FLIP_MS
            }
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = durationMs, easing = BookFlipEasing)
            )
            latestOnFinished(false)
        }
    }

    val forward = snapshot.direction >= 0
    val progressProvider = remember(progress, isDragging, snapshot.readyToAnimate) {
        {
            when {
                !snapshot.readyToAnimate -> 0f
                isDragging -> (latestDragProvider?.invoke() ?: 0f).coerceIn(0f, 1f)
                else -> progress.value.coerceIn(0f, 1f)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                containerWindowX = coords.positionInWindow().x
                containerWidthPx = coords.size.width.toFloat()
            }
    ) {
        if (!snapshot.readyToAnimate) {
            // Hold outgoing 100% opaque while WebView paints the new page underneath (~16–32ms).
            Image(
                bitmap = outgoingImage,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize()
            )
            return@Box
        }

        if (snapshot.isSpread) {
            // 1. Outgoing stationary half: stays 100% opaque during Phase 1 (0..0.5), then unveils
            // the live WebView's newly rendered facing page cleanly along the landing curve during Phase 2.
            Image(
                bitmap = outgoingImage,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        val t = progressProvider()
                        val hingeX = size.width * hingeFraction
                        if (forward) {
                            val p2 = ((t - 0.5f) * 2f).coerceIn(0f, 1f)
                            val reveal = (hingeX * cos((1f - p2) * PI / 2.0)).toFloat().coerceIn(0f, hingeX)
                            val peelEdge = (hingeX - reveal).coerceIn(0f, hingeX)
                            if (peelEdge > 0.5f) {
                                clipRect(left = 0f, top = 0f, right = peelEdge, bottom = size.height) {
                                    this@drawWithContent.drawContent()
                                    if (p2 > 0.01f) {
                                        val shadow = ((if (isDarkPaper) 0.38f else 0.28f) * sin(p2 * PI).toFloat().coerceAtLeast(0f))
                                            .coerceIn(0f, 0.40f)
                                        val sw = (hingeX * 0.32f).coerceAtLeast(1f)
                                        val sLeft = (peelEdge - sw).coerceAtLeast(0f)
                                        drawRect(
                                            brush = Brush.horizontalGradient(
                                                0.00f to Color.Transparent,
                                                0.55f to Color.Black.copy(alpha = shadow * 0.42f),
                                                1.00f to Color.Black.copy(alpha = shadow),
                                                startX = sLeft,
                                                endX = peelEdge
                                            ),
                                            topLeft = Offset(sLeft, 0f),
                                            size = Size((peelEdge - sLeft).coerceAtLeast(1f), size.height)
                                        )
                                    }
                                }
                            }
                        } else {
                            val rightW = (size.width - hingeX).coerceAtLeast(1f)
                            val p2 = ((t - 0.5f) * 2f).coerceIn(0f, 1f)
                            val reveal = (rightW * cos((1f - p2) * PI / 2.0)).toFloat().coerceIn(0f, rightW)
                            val peelEdge = (hingeX + reveal).coerceIn(hingeX, size.width)
                            if (peelEdge < size.width - 0.5f) {
                                clipRect(left = peelEdge, top = 0f, right = size.width, bottom = size.height) {
                                    this@drawWithContent.drawContent()
                                    if (p2 > 0.01f) {
                                        val shadow = ((if (isDarkPaper) 0.38f else 0.28f) * sin(p2 * PI).toFloat().coerceAtLeast(0f))
                                            .coerceIn(0f, 0.40f)
                                        val sw = (rightW * 0.32f).coerceAtLeast(1f)
                                        val sRight = (peelEdge + sw).coerceAtMost(size.width)
                                        drawRect(
                                            brush = Brush.horizontalGradient(
                                                0.00f to Color.Black.copy(alpha = shadow),
                                                0.45f to Color.Black.copy(alpha = shadow * 0.42f),
                                                1.00f to Color.Transparent,
                                                startX = peelEdge,
                                                endX = sRight
                                            ),
                                            topLeft = Offset(peelEdge, 0f),
                                            size = Size((sRight - peelEdge).coerceAtLeast(1f), size.height)
                                        )
                                    }
                                }
                            }
                        }
                    }
            )

            // 2. Retreating cast shadow on live WebView during Phase 1 + curved paper shading during Phase 2.
            Canvas(modifier = Modifier.fillMaxSize()) {
                val t = progressProvider()
                val hingeX = size.width * hingeFraction
                if (t < 0.5f) {
                    val p1 = (t * 2f).coerceIn(0f, 1f)
                    if (forward) {
                        drawProjectedLeafShadow(
                            paneLeft = hingeX,
                            paneRight = size.width,
                            spineOnLeft = true,
                            elevationFraction = p1,
                            isLandingPhase = false,
                            isDarkPaper = isDarkPaper
                        )
                    } else {
                        drawProjectedLeafShadow(
                            paneLeft = 0f,
                            paneRight = hingeX,
                            spineOnLeft = false,
                            elevationFraction = p1,
                            isLandingPhase = false,
                            isDarkPaper = isDarkPaper
                        )
                    }
                } else {
                    val p2 = ((t - 0.5f) * 2f).coerceIn(0f, 1f)
                    val turnIntensity = sin(t * PI).toFloat().coerceIn(0f, 1f)
                    if (turnIntensity > 0.004f) {
                        if (forward) {
                            val reveal = (hingeX * cos((1f - p2) * PI / 2.0)).toFloat().coerceIn(0f, hingeX)
                            val peelEdge = (hingeX - reveal).coerceIn(0f, hingeX)
                            if (hingeX - peelEdge > 2f) {
                                drawPhysicalLeafShading(
                                    left = peelEdge,
                                    right = hingeX,
                                    spineOnLeft = false,
                                    turnIntensity = turnIntensity,
                                    isDarkPaper = isDarkPaper
                                )
                            }
                        } else {
                            val rightW = (size.width - hingeX).coerceAtLeast(1f)
                            val reveal = (rightW * cos((1f - p2) * PI / 2.0)).toFloat().coerceIn(0f, rightW)
                            val peelEdge = (hingeX + reveal).coerceIn(hingeX, size.width)
                            if (peelEdge - hingeX > 2f) {
                                drawPhysicalLeafShading(
                                    left = hingeX,
                                    right = peelEdge,
                                    spineOnLeft = true,
                                    turnIntensity = turnIntensity,
                                    isDarkPaper = isDarkPaper
                                )
                            }
                        }
                    }
                }
            }

            // 3. Phase 1 lifting leaf (outgoingImage): pivots around center fold crease with gentle perspective.
            Image(
                bitmap = outgoingImage,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val t = progressProvider()
                        alpha = if (t < 0.5f) 1f else 0f
                        cameraDistance = TWO_PAGE_CAMERA_DISTANCE * density
                        transformOrigin = TransformOrigin(hingeFraction, 0.5f)
                        val p1 = (t * 2f).coerceIn(0f, 1f)
                        rotationY = if (forward) -p1 * MAX_HALF_FLIP_DEGREES else p1 * MAX_HALF_FLIP_DEGREES
                    }
                    .drawWithContent {
                        val t = progressProvider()
                        if (t >= 0.5f) return@drawWithContent
                        val hingeX = size.width * hingeFraction
                        val left = if (forward) hingeX else 0f
                        val right = if (forward) size.width else hingeX
                        clipRect(left = left, top = 0f, right = right, bottom = size.height) {
                            this@drawWithContent.drawContent()
                            drawPhysicalLeafShading(
                                left = left,
                                right = right,
                                spineOnLeft = forward,
                                turnIntensity = sin(t * PI).toFloat(),
                                isDarkPaper = isDarkPaper
                            )
                        }
                    }
            )
        } else {
            // Single-page physical paper peel-curl over the already-flat live WebView underneath.
            Image(
                bitmap = outgoingImage,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        val t = progressProvider()
                        val peelX = if (forward) size.width * (1f - t) else size.width * t
                        if (forward && peelX > 0.5f) {
                            clipRect(left = 0f, top = 0f, right = peelX, bottom = size.height) {
                                this@drawWithContent.drawContent()
                            }
                        } else if (!forward && peelX < size.width - 0.5f) {
                            clipRect(left = peelX, top = 0f, right = size.width, bottom = size.height) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    }
            )
            Canvas(modifier = Modifier.fillMaxSize()) {
                val t = progressProvider()
                val peelX = if (forward) size.width * (1f - t) else size.width * t
                drawSinglePageCurlFoldAndShadow(
                    peelX = peelX,
                    leafTurnsRightToLeft = forward,
                    t = t,
                    bgColor = bgColor,
                    isDarkPaper = isDarkPaper
                )
            }
        }
    }
}

/**
 * Computes the hinge x-fraction (0..1) inside a container at [containerWindowX] with width
 * [containerWidthPx]. Returns 0.5f unless the container genuinely straddles the vertical fold
 * near its center (prevents skewed splits in multi-window / split-screen mode).
 */
internal fun computeLocalHingeFraction(
    verticalHingeWindowX: Float?,
    containerWindowX: Float,
    containerWidthPx: Float
): Float {
    if (verticalHingeWindowX == null || containerWidthPx <= 0f) return 0.5f
    val localFraction = (verticalHingeWindowX - containerWindowX) / containerWidthPx
    return if (localFraction in 0.44f..0.56f) localFraction else 0.5f
}

/**
 * Subtle literary paper spine crease drawn along the center hinge of a wide two-page book spread
 * (e.g. Z Fold inner screen), reinforcing the feel of an open physical hardcover.
 */
@Composable
fun OpenBookSpineCrease(modifier: Modifier = Modifier) {
    val shadow = PaperColors.Shadow
    val isDark = PaperColors.isDark
    val fold = LocalFoldState.current
    var containerWindowX by remember { mutableFloatStateOf(0f) }
    var containerWidthPx by remember { mutableFloatStateOf(0f) }
    val hingeFraction = remember(fold.verticalHingeX, containerWindowX, containerWidthPx) {
        computeLocalHingeFraction(fold.verticalHingeX, containerWindowX, containerWidthPx)
    }
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                containerWindowX = coords.positionInWindow().x
                containerWidthPx = coords.size.width.toFloat()
            }
    ) {
        val centerX = size.width * hingeFraction
        val halfBand = (size.width * 0.022f).coerceIn(10f, 26f)
        val peakAlpha = if (isDark) 0.24f else 0.085f
        drawRect(
            brush = Brush.horizontalGradient(
                0f to Color.Transparent,
                0.42f to shadow.copy(alpha = peakAlpha * 0.45f),
                0.5f to shadow.copy(alpha = peakAlpha),
                0.58f to shadow.copy(alpha = peakAlpha * 0.45f),
                1f to Color.Transparent,
                startX = centerX - halfBand,
                endX = centerX + halfBand
            ),
            topLeft = Offset(centerX - halfBand, 0f),
            size = Size(halfBand * 2f, size.height)
        )
    }
}
