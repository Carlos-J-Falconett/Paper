package com.paper.reader.core.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Paper's loading indicator: a small book whose pages turn while something loads, used everywhere
 * the app used to show a spinning circle.
 */
@Composable
fun PaperLoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
) {
    BookLoader(isLoading = true, modifier = modifier, size = size, entrance = LoaderEntrance.Pop)
}

/**
 * The book loader at an inline size, for a busy button, menu row or status line: the words beside
 * it say what is happening.
 */
@Composable
fun PaperBusyBook(
    modifier: Modifier = Modifier,
    size: Dp = 26.dp,
) {
    BookLoader(isLoading = true, modifier = modifier, size = size, entrance = LoaderEntrance.Pop)
}

/**
 * A status line for work under way (importing, converting, moving, looking up covers): the busy
 * book, then [text]. Callers keep their progress bar under it when they know how far along it is.
 */
@Composable
fun PaperBusyStatus(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = PaperColors.QuietText,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        PaperBusyBook(size = 22.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            fontFamily = PaperFonts.UiSans,
            fontSize = 12.sp,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Pull-to-refresh with the book loader, for [androidx.compose.material3.pulltorefresh.PullToRefreshBox]'s
 * `indicator`: the book slides down with the pull, opens and turns its pages while [isRefreshing],
 * then closes and rises away. No card behind it: the book is opaque (paper pages, a striped
 * cover), so it covers just its own shape, open or closed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoxScope.PaperRefreshIndicator(state: PullToRefreshState, isRefreshing: Boolean) {
    val pulled = state.distanceFraction
    // The book starts as soon as the pull begins; let go early and it just closes again.
    val loading = isRefreshing || pulled > 0.15f
    // The book's slot stays down until the book has finished leaving, so its exit is seen.
    var bookOut by remember { mutableStateOf(false) }
    LaunchedEffect(loading) {
        if (loading) {
            bookOut = true
        } else {
            // A pull let go within a frame never starts the book, so it never reports hiding.
            delay(REFRESH_EXIT_FALLBACK_MS)
            bookOut = false
        }
    }
    val held by animateFloatAsState(if (bookOut) 1f else 0f, tween(220), label = "refreshBook")
    val bookHeight = REFRESH_BOOK_SIZE * 0.7f
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .height(bookHeight + REFRESH_BOOK_GAP * 2)
            .clipToBounds(),
        contentAlignment = Alignment.TopCenter
    ) {
        BookLoader(
            isLoading = loading,
            size = REFRESH_BOOK_SIZE,
            onHidden = { bookOut = false },
            modifier = Modifier.graphicsLayer {
                val down = maxOf(pulled.coerceAtMost(1f), held)
                val bookPx = bookHeight.toPx()
                translationY = -bookPx + (bookPx + REFRESH_BOOK_GAP.toPx()) * down
                alpha = (down * 3f).coerceAtMost(1f)
            }
        )
    }
}

private val REFRESH_BOOK_SIZE = 48.dp
private val REFRESH_BOOK_GAP = 12.dp
/** Longer than the book's whole exit (the page in flight, closing, rising). */
private const val REFRESH_EXIT_FALLBACK_MS = 2_500L

/** How the book arrives and leaves: dropping in from above, or popping in place. */
enum class LoaderEntrance { Drop, Pop }

/**
 * Book loader, a drop-in replacement for a loading spinner.
 *
 * isLoading = true  -> the closed book drops in, opens, and its pages flip endlessly
 * isLoading = false -> the page in flight lands, the book closes, rises and fades away, then [onHidden]
 *
 * Pass entrance = LoaderEntrance.Pop to pop in place instead of dropping in.
 * The book looks the same everywhere: a white cover with dark stripes, cream pages lined with text.
 */
@Composable
fun BookLoader(
    isLoading: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    entrance: LoaderEntrance = LoaderEntrance.Drop,
    onHidden: () -> Unit = {},
) {
    val loading by rememberUpdatedState(isLoading)
    val hiddenCallback by rememberUpdatedState(onHidden)
    val pop by rememberUpdatedState(entrance == LoaderEntrance.Pop)

    var startNanos by remember { mutableStateOf<Long?>(null) }
    var stopSec by remember { mutableStateOf<Double?>(null) }
    var frame by remember { mutableStateOf(BookFrame.Hidden) }

    LaunchedEffect(isLoading) {
        val s = startNanos
        if (isLoading && s == null) {
            stopSec = null
            startNanos = withFrameNanos { it }
        } else if (!isLoading && s != null && stopSec == null) {
            stopSec = (withFrameNanos { it } - s) / 1e9
        }
    }

    LaunchedEffect(startNanos) {
        val s = startNanos ?: return@LaunchedEffect
        while (true) {
            val now = withFrameNanos { it }
            val f = BookTimeline.frame((now - s) / 1e9, stopSec, pop)
            if (f.finished) {
                frame = BookFrame.Hidden
                stopSec = null
                if (loading) startNanos = now else { startNanos = null; hiddenCallback() }
                break
            }
            frame = f
        }
    }

    val half = size / 2
    val height = size * 0.7f
    val stroke = max(1.2f, size.value * 0.04f).dp

    Box(
        modifier
            .size(size, height)
            .semantics {
                if (isLoading) {
                    contentDescription = "Loading"
                    progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                }
            }
    ) {
        val f = frame
        if (!f.visible) return@Box
        val open = abs(f.coverAngle) / 180f

        Box(
            Modifier.fillMaxSize().graphicsLayer {
                translationY = f.offset * this.size.height * 1.2f
                translationX = -this.size.width / 4f * (1f - open) // centred when closed
                alpha = f.alpha
                transformOrigin = TransformOrigin(0.75f, 0.5f) // centre of the closed book
                scaleX = f.scale
                scaleY = f.scale
            }
        ) {
            Leaf(0f, 0f, half, height, size, stroke, LeafFace.PAGE)
            // The cover shows its striped front until it has swung past upright, then its inside.
            Leaf(
                f.coverAngle, if (f.pages.isEmpty()) 3f else 1f, half, height, size, stroke,
                if (abs(f.coverAngle) <= 90f) LeafFace.COVER else LeafFace.PAGE
            )
            f.pages.forEach { p ->
                key(p.index) {
                    Leaf(-180f * easeInOut(p.progress), 2f - abs(p.progress - 0.5f), half, height, size, stroke, LeafFace.PAGE)
                }
            }
        }
    }
}

/** If pages swing away from the viewer instead of toward, set to -1f. */
private const val FLIP_DIRECTION = 1f

private enum class LeafFace { COVER, PAGE }

@Composable
private fun Leaf(angle: Float, z: Float, width: Dp, height: Dp, bookSize: Dp, stroke: Dp, face: LeafFace) {
    Box(
        Modifier
            .offset(x = width)
            .size(width, height)
            .zIndex(z)
            .graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0.5f)
                rotationY = angle * FLIP_DIRECTION
                cameraDistance = bookSize.toPx() * 4f
            }
            .drawBehind { drawLeaf(face, stroke.toPx(), bookSize.toPx() * 0.05f) }
    )
}

// The book's own colors, the same in every theme: it reads on light paper and dark shelves alike.
private val CoverWhite = Color(0xFFFBFAF6)
private val BookInk = Color(0xFF26251F)
private val PageCream = Color(0xFFF3ECDC)
private val PageText = Color(0xFF26251F).copy(alpha = 0.32f)

/** One leaf of the book: the striped cover, or a page with lines of text, outlined in ink. */
private fun DrawScope.drawLeaf(face: LeafFace, strokePx: Float, cornerPx: Float) {
    val w = size.width
    val h = size.height
    val corner = CornerRadius(cornerPx)
    when (face) {
        LeafFace.COVER -> {
            drawRoundRect(CoverWhite, cornerRadius = corner)
            // Dark diagonal stripes, like the hatching on the shelf boards.
            val gap = w / 3.2f
            val band = w / 8f
            clipRect {
                var x = -h
                while (x < w + h) {
                    drawLine(BookInk, Offset(x, h), Offset(x + h, 0f), strokeWidth = band)
                    x += gap
                }
            }
        }
        LeafFace.PAGE -> {
            drawRoundRect(PageCream, cornerRadius = corner)
            // Lines of text: fewer on a small book, the last one of the page short.
            val rows = if (h < 60f) 3 else 5
            val left = w * 0.18f
            val right = w * 0.82f
            val top = h * 0.22f
            val step = h * 0.56f / (rows - 1)
            val thickness = max(1f, h * 0.03f)
            for (i in 0 until rows) {
                val end = if (i == rows - 1) left + (right - left) * 0.55f else right
                drawLine(PageText, Offset(left, top + step * i), Offset(end, top + step * i), strokeWidth = thickness)
            }
        }
    }
    val inset = strokePx / 2f
    drawRoundRect(
        BookInk,
        topLeft = Offset(inset, inset),
        size = Size(w - strokePx, h - strokePx),
        cornerRadius = corner,
        style = Stroke(width = strokePx)
    )
}

// ---------------------------------------------------------------------------
// Timeline: pure function of elapsed time (and the time loading stopped).
// ---------------------------------------------------------------------------

internal data class FlipPage(val index: Int, val progress: Float)

internal data class BookFrame(
    val visible: Boolean = true,
    val offset: Float = 0f,     // -1 = above, 0 = resting
    val alpha: Float = 1f,
    val scale: Float = 1f,
    val coverAngle: Float = 0f, // 0 closed, -180 open
    val pages: List<FlipPage> = emptyList(),
    val finished: Boolean = false,
) {
    companion object {
        val Hidden = BookFrame(visible = false)
        val Finished = BookFrame(visible = false, finished = true)
    }
}

internal object BookTimeline {
    const val DROP = 0.35
    const val OPEN = 0.35
    const val FLIP = 0.6
    const val INTERVAL = 0.5
    const val CLOSE = 0.35
    const val RISE = 0.3
    const val FLIP_START = DROP + OPEN

    private fun pageCount(stopT: Double) = max(1, ceil((stopT - FLIP_START) / INTERVAL).toInt())
    private fun flipEnd(stopT: Double) = FLIP_START + (pageCount(stopT) - 1) * INTERVAL + FLIP

    fun frame(t: Double, stopT: Double?, pop: Boolean = false): BookFrame {
        if (t < DROP) {
            if (pop) {
                val p = t / DROP
                return BookFrame(scale = PopEase.scaleIn(p).toFloat(), alpha = PopEase.alphaIn(p).toFloat())
            }
            val p = easeOut(t / DROP)
            return BookFrame(offset = -(1 - p).toFloat(), alpha = p.toFloat())
        }
        if (t < FLIP_START) {
            return BookFrame(coverAngle = -180f * easeInOut(((t - DROP) / OPEN).toFloat()))
        }
        val end = stopT?.let { flipEnd(it) }
        if (end == null || t < end) {
            val local = t - FLIP_START
            val maxK = stopT?.let { pageCount(it) - 1 } ?: Int.MAX_VALUE
            val first = max(0, floor((local - FLIP) / INTERVAL).toInt() + 1)
            val last = min(maxK, floor(local / INTERVAL).toInt())
            val pages = (first..last).map { k -> FlipPage(k, ((local - k * INTERVAL) / FLIP).toFloat()) }
            return BookFrame(coverAngle = -180f, pages = pages)
        }
        if (t < end + CLOSE) {
            return BookFrame(coverAngle = -180f * (1f - easeInOut(((t - end) / CLOSE).toFloat())))
        }
        if (t < end + CLOSE + RISE) {
            if (pop) {
                val p = (t - end - CLOSE) / RISE
                return BookFrame(scale = PopEase.scaleOut(p).toFloat(), alpha = PopEase.alphaOut(p).toFloat())
            }
            val p = easeIn((t - end - CLOSE) / RISE)
            return BookFrame(offset = -p.toFloat(), alpha = (1 - p).toFloat())
        }
        return BookFrame.Finished
    }
}

/** Curves for [LoaderEntrance.Pop]: grow in with a slight overshoot, shrink away; p runs 0..1. */
internal object PopEase {
    private const val OVERSHOOT = 1.70158

    /** 0 → 1 with a little overshoot past 1 before settling (ease-out-back). */
    fun scaleIn(p: Double): Double {
        val q = p.coerceIn(0.0, 1.0) - 1
        return 1 + (OVERSHOOT + 1) * q * q * q + OVERSHOOT * q * q
    }

    /** Fully visible in the first 60% of the entrance. */
    fun alphaIn(p: Double): Double = (p / 0.6).coerceIn(0.0, 1.0)

    /** A small swell, then shrinking to nothing (mirror of [scaleIn]'s feel). */
    fun scaleOut(p: Double): Double {
        val q = p.coerceIn(0.0, 1.0)
        return (1 + 0.08 * sin(q * Math.PI)) * (1 - q * q * q)
    }

    /** Fades over the last 60% of the exit. */
    fun alphaOut(p: Double): Double = ((1 - p) / 0.6).coerceIn(0.0, 1.0)
}

private fun easeInOut(p: Float) = if (p < 0.5f) 4f * p * p * p else 1f - (-2f * p + 2f).pow(3) / 2f
private fun easeOut(p: Double) = 1 - (1 - p).pow(3)
private fun easeIn(p: Double) = p * p * p
