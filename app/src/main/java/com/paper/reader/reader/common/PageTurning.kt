package com.paper.reader.reader.common

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Which page-turn inputs the reader accepts (Reader Settings). */
data class PageTurnOptions(val tapToTurn: Boolean = true, val swipeToTurn: Boolean = true)

val LocalPageTurnOptions = staticCompositionLocalOf { PageTurnOptions() }

/** Callback invoked when the user taps the center area of a book or manga to show/hide reader UI. */
val LocalReaderChromeToggle = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * Routes page turns from inputs outside the reader (the bottom-bar arrows) to whichever reader is
 * showing. Readers register through [BoundaryNavigationContainer]; the newest registration wins.
 */
class PageTurnController {
    private val handlers = ArrayList<(Int) -> Unit>()

    fun register(handler: (Int) -> Unit) {
        handlers += handler
    }

    fun unregister(handler: (Int) -> Unit) {
        handlers.remove(handler)
    }

    /** +1 = next page, -1 = previous page. */
    fun turn(delta: Int) {
        handlers.lastOrNull()?.invoke(delta)
    }
}

val LocalPageTurnController = staticCompositionLocalOf<PageTurnController?> { null }

private class CallbackRef<T>(var current: T)

/** Registers [onTurn] with the screen's [PageTurnController] while in composition. */
@Composable
internal fun RegisterPageTurner(onTurn: ((Int) -> Unit)?) {
    val controller = LocalPageTurnController.current ?: return
    // Store in a plain mutable ref (not structural-equality MutableState) so updated closures
    // always replace earlier ones even if Kotlin/Compose treats function references as equal.
    val latestRef = remember { CallbackRef(onTurn) }
    latestRef.current = onTurn
    DisposableEffect(controller, onTurn != null) {
        if (onTurn == null) return@DisposableEffect onDispose { }
        val handler: (Int) -> Unit = { delta -> latestRef.current?.invoke(delta) }
        controller.register(handler)
        onDispose { controller.unregister(handler) }
    }
}

/**
 * Where a run of quick page turns is heading. Each press moves one page from the previous press's
 * target (not from the page still animating), so rapid presses are never lost, and a next and a
 * previous cancel out. Returns null when the turn would leave the item (a chapter boundary).
 */
class TurnTargetTracker {
    private var target: Int? = null

    fun next(settledPage: Int, inMotion: Boolean, delta: Int, pageCount: Int): Int? {
        val base = target?.takeIf { inMotion } ?: settledPage
        val wanted = base + delta
        if (wanted !in 0 until pageCount) return null
        target = wanted
        return wanted
    }

    fun reset() {
        target = null
    }
}

/** Page turns for a [PagerState]: animated, with quick presses accumulating. */
@Composable
fun rememberPagerTurner(pagerState: PagerState): (Int) -> Boolean {
    val scope = rememberCoroutineScope()
    val tracker = remember(pagerState) { TurnTargetTracker() }
    return remember(pagerState, scope) {
        // A launched turn counts as in motion before its animation starts, and a turn stopped
        // between pages by the next touch still does, so quick presses always add up.
        var job: Job? = null
        val turn: (Int) -> Boolean = { delta ->
            val target = tracker.next(
                settledPage = pagerState.currentPage,
                inMotion = job?.isActive == true || pagerState.isScrollInProgress ||
                    pagerState.currentPageOffsetFraction != 0f,
                delta = delta,
                pageCount = pagerState.pageCount
            )
            if (target != null) {
                job?.cancel()
                job = scope.launch { pagerState.animateToPageAsUserInput(target) }
                true
            } else {
                false
            }
        }
        turn
    }
}

/**
 * Animates to [target] at user-input priority. A touch on a moving pager briefly holds the scroll
 * at that priority (to stop the motion), which would reject an ordinary animateScrollToPage and
 * drop quick taps; a page turn is user input too, so it takes over instead.
 */
private suspend fun PagerState.animateToPageAsUserInput(target: Int) {
    val pageWidth = layoutInfo.pageSize + layoutInfo.pageSpacing
    if (pageWidth > 0) {
        scroll(MutatePriority.UserInput) {
            val distance = ((target - currentPage) - currentPageOffsetFraction) * pageWidth
            var last = 0f
            animate(0f, distance, animationSpec = tween(300)) { value, _ ->
                scrollBy(value - last)
                last = value
            }
        }
    }
    if (currentPage != target || currentPageOffsetFraction != 0f) scrollToPage(target)
}

/**
 * Page turns for a vertical list (long strip, continuous PDF): scrolls most of a screen per turn.
 * Quick presses add up instead of restarting the animation from where it was.
 */
@Composable
fun rememberListTurner(listState: LazyListState, fractionOfViewport: Float = 0.85f): (Int) -> Boolean {
    val scope = rememberCoroutineScope()
    val stepper = remember(listState) { ListScrollStepper(listState) }
    return remember(listState, scope) {
        { delta ->
            val canMove = if (delta > 0) listState.canScrollForward else listState.canScrollBackward
            if (!canMove && !stepper.isMoving) {
                false
            } else {
                val viewport = listState.layoutInfo.viewportSize.height.toFloat()
                stepper.add(scope, delta * viewport * fractionOfViewport)
                true
            }
        }
    }
}

private class ListScrollStepper(private val listState: LazyListState) {
    private var job: Job? = null
    private var remaining = 0f
    val isMoving: Boolean get() = job?.isActive == true

    fun add(scope: CoroutineScope, px: Float) {
        remaining = if (isMoving) remaining + px else px
        job?.cancel()
        val distance = remaining
        job = scope.launch {
            listState.scroll(MutatePriority.UserInput) {
                var last = 0f
                animate(0f, distance, animationSpec = tween(280)) { value, _ ->
                    val consumed = scrollBy(value - last)
                    last = value
                    remaining = distance - value
                    // Stop early at either end of the list.
                    if (consumed == 0f && value != 0f) remaining = 0f
                }
            }
            remaining = 0f
        }
    }
}

/** Tap-zone side for an x position: -1 left third, +1 right third, 0 the middle. */
internal fun tapZoneOf(x: Float, width: Int): Int = when {
    width <= 0 -> 0
    x < width / 3f -> -1
    x > width * 2f / 3f -> 1
    else -> 0
}

/**
 * Page-turn delta (`+1` next, `-1` previous, `0` center) for a tap at [x] within [width].
 * - Left-to-Right (books, Western comics): right third = next (`+1`), left third = previous (`-1`).
 * - Right-to-Left (manga): left third = next (`+1`), right third = previous (`-1`).
 */
internal fun tapZoneTurnDelta(x: Float, width: Int, isRtl: Boolean): Int {
    val side = tapZoneOf(x, width)
    return if (isRtl) -side else side
}

/**
 * Page-turn delta (`+1` next, `-1` previous) for a physical left (`-1`) or right (`+1`) arrow press.
 * - Left-to-Right: right arrow = next (`+1`), left arrow = previous (`-1`).
 * - Right-to-Left (manga): left arrow = next (`+1`), right arrow = previous (`-1`).
 */
internal fun arrowTurnDelta(physicalSide: Int, isRtl: Boolean): Int =
    if (isRtl) -physicalSide else physicalSide

/**
 * Whether a tap at ([x], [y]) lands in the center area that toggles reader chrome (settings,
 * title bar, progress bar). Uses the middle horizontal third (never colliding with left/right
 * page-turn tap zones) and a comfortable vertical band (leaving top/bottom zones free in
 * vertical-scroll / webtoon readers).
 */
internal fun isCenterTapZone(
    x: Float,
    y: Float,
    width: Int,
    height: Int,
    isVerticalScroll: Boolean = false
): Boolean {
    if (width <= 0 || height <= 0) return false
    val inCenterX = x >= width / 3f && x <= width * 2f / 3f
    val topFraction = if (isVerticalScroll) 0.28f else 0.15f
    val bottomFraction = if (isVerticalScroll) 0.72f else 0.85f
    val inCenterY = y >= height * topFraction && y <= height * bottomFraction
    return inCenterX && inCenterY
}

/**
 * Turns pages on quick single-finger taps in the outer thirds. It watches the Initial pass and
 * consumes the lift, so the page's own tap / double-tap zoom never sees a side tap; the middle
 * third is left alone. Two fingers down at once (pinch, or both sides pressed together) never turn.
 * Respects reading orientation via [isRtl]: left = next for RTL manga, right = next for LTR books.
 */
internal fun Modifier.tapZonePageTurns(
    enabled: Boolean,
    isRtl: Boolean = false,
    onTurn: (Int) -> Unit
): Modifier {
    if (!enabled) return this
    // A tap on a speech bubble arrives here already consumed (BubbleMagnifierHost sees it first).
    return pointerInput(isRtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val delta = tapZoneTurnDelta(down.position.x, size.width, isRtl)
            if (delta == 0) return@awaitEachGesture
            val slop = viewConfiguration.touchSlop
            val longPress = viewConfiguration.longPressTimeoutMillis
            var cancelled = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.size > 1) cancelled = true
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) break
                if ((change.position - down.position).getDistance() > slop) cancelled = true
                if (!change.pressed) {
                    if (!cancelled && !change.isConsumed && change.uptimeMillis - down.uptimeMillis < longPress) {
                        change.consume()
                        onTurn(delta)
                    }
                    break
                }
            }
        }
    }
}

/**
 * Bottom-bar previous / next arrows around the position label. Both arrows share one touch
 * handler, so pressing them together turns nothing. Respects reading orientation via [isRtl]:
 * in RTL manga, the left arrow advances to the next page and the right arrow goes to the previous.
 */
@Composable
fun PageTurnBar(
    label: String,
    showArrows: Boolean,
    onTurn: (Int) -> Unit,
    modifier: Modifier = Modifier,
    isRtl: Boolean = false
) {
    val latestOnTurn by rememberUpdatedState(onTurn)
    var pressedSide by remember { mutableIntStateOf(0) }
    val arrowSize = 48.dp
    val leftDelta = arrowTurnDelta(physicalSide = -1, isRtl = isRtl)
    val rightDelta = arrowTurnDelta(physicalSide = 1, isRtl = isRtl)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (!showArrows) Modifier else Modifier.pointerInput(isRtl) {
                    val arrowPx = arrowSize.toPx()
                    fun sideAt(x: Float): Int = when {
                        x < arrowPx -> -1
                        x > size.width - arrowPx -> 1
                        else -> 0
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val side = sideAt(down.position.x)
                        if (side == 0) return@awaitEachGesture
                        down.consume()
                        pressedSide = side
                        // Cancelled by a second finger anywhere on the bar, or by sliding off the arrow.
                        var cancelled = false
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                            if (event.changes.size > 1) cancelled = true
                            val main = event.changes.firstOrNull { it.id == down.id }
                            if (main == null || sideAt(main.position.x) != side) cancelled = true
                            if (event.changes.none { it.pressed }) break
                        }
                        pressedSide = 0
                        if (!cancelled) latestOnTurn(arrowTurnDelta(physicalSide = side, isRtl = isRtl))
                    }
                }
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showArrows) {
            TurnArrow(
                physicalSide = -1,
                turnDelta = leftDelta,
                pressed = pressedSide == -1,
                onTurn = { latestOnTurn(leftDelta) }
            )
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontFamily = PaperFonts.Literary,
                fontSize = 12.sp,
                color = PaperColors.QuietText
            )
        }
        if (showArrows) {
            TurnArrow(
                physicalSide = 1,
                turnDelta = rightDelta,
                pressed = pressedSide == 1,
                onTurn = { latestOnTurn(rightDelta) }
            )
        }
    }
}

@Composable
private fun TurnArrow(physicalSide: Int, turnDelta: Int, pressed: Boolean, onTurn: () -> Unit) {
    val description = if (turnDelta > 0) "Next page" else "Previous page"
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (pressed) PaperColors.SegmentBackground else PaperColors.Chrome)
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick { onTurn(); true }
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (physicalSide < 0) Icons.AutoMirrored.Filled.NavigateBefore else Icons.AutoMirrored.Filled.NavigateNext,
            contentDescription = null,
            tint = PaperColors.Ink
        )
    }
}

/**
 * Unobtrusive floating bottom-corner page-turn arrows shown during immersive reading when
 * Page Arrows are enabled. Placed above the reader canvas so taps turn exactly one page without
 * triggering side-tap zones or leaving the middle of the page obstructed.
 */
@Composable
fun FloatingPageTurnArrow(
    physicalSide: Int,
    isRtl: Boolean,
    onTurn: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestOnTurn by rememberUpdatedState(onTurn)
    val delta = arrowTurnDelta(physicalSide = physicalSide, isRtl = isRtl)
    val description = if (delta > 0) "Next page" else "Previous page"
    var pressed by remember { mutableIntStateOf(0) }

    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(
                if (pressed != 0) PaperColors.SegmentBackground.copy(alpha = 0.92f)
                else PaperColors.Chrome.copy(alpha = 0.72f)
            )
            .border(1.dp, PaperColors.Ink.copy(alpha = 0.22f), CircleShape)
            .pointerInput(physicalSide, isRtl) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    pressed = 1
                    var cancelled = false
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                        if (event.changes.size > 1) cancelled = true
                        val main = event.changes.firstOrNull { it.id == down.id }
                        if (main == null ||
                            main.position.x < 0f || main.position.x > size.width ||
                            main.position.y < 0f || main.position.y > size.height
                        ) {
                            cancelled = true
                        }
                        if (event.changes.none { it.pressed }) break
                    }
                    pressed = 0
                    if (!cancelled) latestOnTurn(arrowTurnDelta(physicalSide = physicalSide, isRtl = isRtl))
                }
            }
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick { latestOnTurn(delta); true }
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (physicalSide < 0) Icons.AutoMirrored.Filled.NavigateBefore else Icons.AutoMirrored.Filled.NavigateNext,
            contentDescription = null,
            tint = PaperColors.Ink.copy(alpha = 0.82f),
            modifier = Modifier.size(24.dp)
        )
    }
}
