package com.paper.reader.reader.common

import kotlin.math.abs
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import kotlinx.coroutines.delay

/** Minimum time between two item switches, so rapid presses at a boundary switch only once. */
private const val CROSSING_COOLDOWN_MS = 900L
/** Shorter guard between intra-book EPUB spine chapters so flipping frontmatter stays snappy. */
private const val INTRA_BOOK_CROSSING_COOLDOWN_MS = 350L

enum class BoundaryBannerKind {
    START,
    FIN,
    SWITCHING
}

data class BoundaryBannerState(
    val kind: BoundaryBannerKind,
    val label: String
)

/** Which way pages turn sideways, so a pull past the last page in that direction goes on. */
enum class SidewaysPull {
    /** Western comics: the next page comes from the right (the finger moves left). */
    LEFT_TO_RIGHT,
    /** Manga: the next page comes from the left (the finger moves right). */
    RIGHT_TO_LEFT
}

/** Pull past the first / last page that changes chapter, measured along the reading direction. */
private val VERTICAL_PULL_THRESHOLD = 90.dp
private val SIDEWAYS_PULL_THRESHOLD = 110.dp
/** The hint appears once a pull is this far toward the threshold. */
private const val HINT_FROM_FRACTION = 0.15f

/**
 * Chapter boundary pull handler (04-reader-implementations.md §11, extended):
 * - At the first page, pulling back (down, or sideways against [sidewaysPull]) opens the previous
 *   series item, or shows a flourished `Start` when there is none.
 * - At the last page, pulling on (up, or sideways along [sidewaysPull]) opens the next item, or
 *   shows a flourished `End`.
 * - The switch happens as soon as the pull passes the threshold (90 dp vertically, 110 dp
 *   sideways); a hint at that edge fills up on the way. A pull only counts when the gesture began
 *   on that first / last page, so a swipe that arrives there never runs on into the next chapter.
 * - Sideways pulls are off unless [sidewaysPull] is set (paged comics). Disabled when [enabled] is
 *   false (e.g. while zoomed).
 *
 * Non-scrolling content (pagers, text pages) is handled with a raw vertical drag detector.
 * Scrolling lists consume their own drags, so for them the pull is measured from the nested
 * scroll the list could not consume at its ends and evaluated when the finger lifts.
 *
 * Page turns: [onTurn] moves within the item and returns false at its first / last page, in which
 * case the turn crosses into the previous / next item. Turns arrive from the side tap zones
 * ([LocalPageTurnOptions]) and from the bottom-bar arrows ([LocalPageTurnController]). Crossing is
 * rate-limited so a burst of presses at the end never skips past more than one item.
 */
@Composable
fun BoundaryNavigationContainer(
    isAtFirstPage: Boolean,
    isAtLastPage: Boolean,
    enabled: Boolean,
    previousTitle: String?,
    nextTitle: String?,
    onNavigatePrevious: () -> Unit,
    onNavigateNext: () -> Unit,
    modifier: Modifier = Modifier,
    onTurn: ((Int) -> Boolean)? = null,
    /** False when the content handles its own taps (the EPUB WebView). */
    handleTapZones: Boolean = true,
    /** False to switch silently (EPUB chapters inside one book); Start / End still show. */
    announceChapterSwitches: Boolean = true,
    /** Paged readers that turn sideways: pulling past the edge that way changes chapter too. */
    sidewaysPull: SidewaysPull? = null,
    content: @Composable () -> Unit
) {
    val thresholdPx = with(LocalDensity.current) { VERTICAL_PULL_THRESHOLD.toPx() }
    val sideThresholdPx = with(LocalDensity.current) { SIDEWAYS_PULL_THRESHOLD.toPx() }
    // Pull toward the previous item is positive, toward the next negative, on both axes.
    var dragAccumulator by remember { mutableFloatStateOf(0f) }
    var sideAccumulator by remember { mutableFloatStateOf(0f) }
    // A pull that already switched chapter stops counting until the finger lifts.
    var pullSpent by remember { mutableStateOf(false) }
    var banner by remember { mutableStateOf<BoundaryBannerState?>(null) }

    LaunchedEffect(banner) {
        if (banner != null) {
            delay(if (banner?.kind == BoundaryBannerKind.SWITCHING) 1_200L else 1_600L)
            banner = null
        }
    }

    var lastCrossingAt by remember { mutableLongStateOf(0L) }
    val crossingCooldownMs = if (announceChapterSwitches) CROSSING_COOLDOWN_MS else INTRA_BOOK_CROSSING_COOLDOWN_MS

    fun crossToPrevious() {
        val now = SystemClock.uptimeMillis()
        if (now - lastCrossingAt < crossingCooldownMs) return
        lastCrossingAt = now
        if (previousTitle != null) {
            if (announceChapterSwitches) banner = BoundaryBannerState(BoundaryBannerKind.SWITCHING, "Previous: $previousTitle")
            onNavigatePrevious()
        } else {
            banner = BoundaryBannerState(BoundaryBannerKind.START, "Start")
        }
    }

    fun crossToNext() {
        val now = SystemClock.uptimeMillis()
        if (now - lastCrossingAt < crossingCooldownMs) return
        lastCrossingAt = now
        if (nextTitle != null) {
            if (announceChapterSwitches) banner = BoundaryBannerState(BoundaryBannerKind.SWITCHING, "Next: $nextTitle")
            onNavigateNext()
        } else {
            banner = BoundaryBannerState(BoundaryBannerKind.FIN, "End")
        }
    }

    fun turn(delta: Int) {
        val moved = onTurn?.invoke(delta) ?: return
        if (!moved) {
            if (delta < 0) crossToPrevious() else crossToNext()
        }
    }
    // Use lambdas (not `::localFun`, whose FunctionReferenceImpl.equals ignores captured closure
    // variables and freezes the initial closure inside Compose's structural-equality state).
    RegisterPageTurner(if (onTurn != null) { delta -> turn(delta) } else null)
    val latestTurn by rememberUpdatedState<(Int) -> Unit> { delta -> turn(delta) }

    fun evaluateRelease(delta: Float, atFirst: Boolean, atLast: Boolean) {
        if (atFirst && delta > thresholdPx) {
            crossToPrevious()
        } else if (atLast && delta < -thresholdPx) {
            crossToNext()
        }
    }

    /** Switches as soon as a pull reaches its threshold; true when it did. */
    fun pullReached(pull: Float, threshold: Float, atFirst: Boolean, atLast: Boolean): Boolean {
        if (pullSpent) return false
        val reached = (atFirst && pull >= threshold) || (atLast && pull <= -threshold)
        if (!reached) return false
        pullSpent = true
        if (pull > 0f) crossToPrevious() else crossToNext()
        return true
    }

    val latestEnabled by rememberUpdatedState(enabled)
    val latestAtFirst by rememberUpdatedState(isAtFirstPage)
    val latestAtLast by rememberUpdatedState(isAtLastPage)
    val latestEvaluate by rememberUpdatedState<(Float, Boolean, Boolean) -> Unit> { d, f, l ->
        evaluateRelease(d, f, l)
    }
    val latestPullReached by rememberUpdatedState<(Float, Float, Boolean, Boolean) -> Boolean> { p, t, f, l ->
        pullReached(p, t, f, l)
    }

    val listPullConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // Reversing direction mid-pull first unwinds the pull before the list scrolls again.
                val acc = dragAccumulator
                val dy = available.y
                if (acc == 0f || dy == 0f || (acc > 0f) == (dy > 0f)) return Offset.Zero
                val taken = if (acc > 0f) maxOf(dy, -acc) else minOf(dy, -acc)
                dragAccumulator = acc + taken
                return Offset(0f, taken)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!latestEnabled || source != NestedScrollSource.UserInput) return Offset.Zero
                val dy = available.y
                if ((dy > 0f && latestAtFirst) || (dy < 0f && latestAtLast)) {
                    dragAccumulator += dy
                    if (latestPullReached(dragAccumulator, thresholdPx, latestAtFirst, latestAtLast)) dragAccumulator = 0f
                    return Offset(0f, dy)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val delta = dragAccumulator
                dragAccumulator = 0f
                val spent = pullSpent
                pullSpent = false
                if (delta != 0f && latestEnabled && !spent) latestEvaluate(delta, latestAtFirst, latestAtLast)
                return Velocity.Zero
            }
        }
    }

    val turnOptions = LocalPageTurnOptions.current
    val tapToTurn = turnOptions.tapToTurn
    val swipeToTurn = turnOptions.swipeToTurn
    val isRtlNavigation = sidewaysPull == SidewaysPull.RIGHT_TO_LEFT
    Box(
        modifier = modifier
            .fillMaxSize()
            .tapZonePageTurns(
                enabled = enabled && tapToTurn && handleTapZones && onTurn != null,
                isRtl = isRtlNavigation
            ) { latestTurn(it) }
            .nestedScroll(listPullConnection)
            .then(
                if (enabled && swipeToTurn && sidewaysPull != null) {
                    // Watches sideways drags without taking them: the pager or page flip underneath
                    // still gets every event, it just has nowhere further to go at the edge.
                    Modifier.pointerInput(sidewaysPull) {
                        val slop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val startedAtFirst = latestAtFirst
                            val startedAtLast = latestAtLast
                            if (!startedAtFirst && !startedAtLast) return@awaitEachGesture
                            pullSpent = false
                            var totalX = 0f
                            var totalY = 0f
                            var sideways: Boolean? = null
                            try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.changes.count { it.pressed } > 1) break
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    val moved = change.positionChangeIgnoreConsumed()
                                    totalX += moved.x
                                    totalY += moved.y
                                    if (sideways == null && (abs(totalX) > slop || abs(totalY) > slop)) {
                                        sideways = abs(totalX) > abs(totalY) * 1.2f
                                    }
                                    if (sideways != true || pullSpent || !latestEnabled) continue
                                    val pull = if (sidewaysPull == SidewaysPull.RIGHT_TO_LEFT) -totalX else totalX
                                    val atFirst = startedAtFirst && latestAtFirst
                                    val atLast = startedAtLast && latestAtLast
                                    sideAccumulator = if ((pull > 0f && atFirst) || (pull < 0f && atLast)) pull else 0f
                                    if (pullReached(sideAccumulator, sideThresholdPx, atFirst, atLast)) sideAccumulator = 0f
                                }
                            } finally {
                                sideAccumulator = 0f
                                pullSpent = false
                            }
                        }
                    }
                } else {
                    Modifier
                }
            )
            .then(
                if (enabled && (isAtFirstPage || isAtLastPage)) {
                    Modifier.pointerInput(isAtFirstPage, isAtLastPage, previousTitle, nextTitle) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                dragAccumulator = 0f
                                pullSpent = false
                            },
                            onDragCancel = { dragAccumulator = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                if (!pullSpent) {
                                    dragAccumulator += dragAmount
                                    if (pullReached(dragAccumulator, thresholdPx, isAtFirstPage, isAtLastPage)) {
                                        dragAccumulator = 0f
                                    }
                                }
                            },
                            onDragEnd = {
                                val delta = dragAccumulator
                                dragAccumulator = 0f
                                if (!pullSpent) evaluateRelease(delta, isAtFirstPage, isAtLastPage)
                                pullSpent = false
                            }
                        )
                    }
                } else {
                    Modifier
                }
            )
    ) {
        content()

        // The hint sits at the edge being pulled past and fills up toward the switch.
        val sidePull = sideAccumulator
        val verticalPull = dragAccumulator
        val usingSide = sidePull != 0f
        val pull = if (usingSide) sidePull else verticalPull
        val fraction = (abs(pull) / if (usingSide) sideThresholdPx else thresholdPx).coerceIn(0f, 1f)
        val towardPrevious = pull > 0f
        val hintText = when {
            fraction < HINT_FROM_FRACTION -> null
            towardPrevious && isAtFirstPage -> previousTitle?.let { "Previous: $it" } ?: "Start"
            !towardPrevious && isAtLastPage -> nextTitle?.let { "Next: $it" } ?: "End"
            else -> null
        }

        if (hintText != null) {
            val hintAlignment = when {
                !usingSide -> if (towardPrevious) Alignment.TopCenter else Alignment.BottomCenter
                // The next page comes from the right in Western comics, from the left in manga.
                (sidewaysPull == SidewaysPull.RIGHT_TO_LEFT) == towardPrevious -> Alignment.CenterEnd
                else -> Alignment.CenterStart
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(hintAlignment)
                    .padding(20.dp)
                    .widthIn(max = 240.dp)
                    .background(PaperColors.CoverPaper)
                    .border(1.5.dp, PaperColors.Ink)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                val isEdgeWord = hintText == "Start" || hintText == "End"
                Text(
                    text = hintText,
                    fontFamily = if (isEdgeWord) PaperFonts.Flourish else PaperFonts.Literary,
                    fontWeight = if (isEdgeWord) FontWeight.Normal else FontWeight.SemiBold,
                    fontSize = if (isEdgeWord) 26.sp else 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = PaperColors.Ink
                )
                Spacer(Modifier.height(6.dp))
                // Fills as the pull nears the switch.
                Box(
                    Modifier
                        .width(96.dp)
                        .height(2.dp)
                        .background(PaperColors.Ink.copy(alpha = 0.18f))
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fraction)
                            .background(PaperColors.Ink)
                    )
                }
            }
        }

        // Start / End / Switching feedback overlay
        AnimatedVisibility(
            visible = banner != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            banner?.let { b ->
                Box(
                    modifier = Modifier
                        .background(PaperColors.CoverPaper)
                        .border(2.dp, PaperColors.Ink)
                        .padding(horizontal = 28.dp, vertical = 16.dp)
                ) {
                    when (b.kind) {
                        BoundaryBannerKind.FIN -> FlourishWord("End")
                        BoundaryBannerKind.START -> FlourishWord("Start")
                        BoundaryBannerKind.SWITCHING -> {
                            Text(
                                text = b.label,
                                fontFamily = PaperFonts.Literary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp,
                                color = PaperColors.AccentTeal
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A word in handwritten script, for the very start and end of a series. */
@Composable
private fun FlourishWord(word: String) {
    Text(
        text = word,
        fontFamily = PaperFonts.Flourish,
        fontSize = 60.sp,
        color = PaperColors.Ink,
        modifier = Modifier.padding(horizontal = 12.dp)
    )
}
