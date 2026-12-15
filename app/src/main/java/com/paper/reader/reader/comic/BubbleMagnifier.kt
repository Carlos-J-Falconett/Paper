package com.paper.reader.reader.comic

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Tap-to-magnify for speech bubbles. Page images register where they are drawn; a tap that lands
 * on a bubble shows an enlarged copy of that bubble over the page, centred where it was, and the
 * next touch puts it away. Taps that miss a bubble keep their usual meaning (turn page, show UI).
 */
class BubbleMagnifierState {
    /**
     * Where one bitmap (or part of it) is drawn inside a layout. A page drawn in bands can give
     * [across]: asked with true (the band's top edge) or false (its bottom), it builds a piece
     * spanning that seam, for a bubble or sound effect drawn across two bands.
     */
    class Piece(
        val bitmap: Bitmap,
        val src: PixelRect,
        val dest: Rect,
        val across: ((top: Boolean) -> Piece?)? = null
    )

    private class Target(val coords: LayoutCoordinates, val pieces: (Size) -> List<Piece>)

    /**
     * A bubble on screen: the part of [bitmap] to show and where it sits, in window pixels.
     * [mask] (alpha) is the bubble's own shape over [src]; [shadow] the same, blurred, with
     * [shadowPad] extra pixels on each side. Both are null for open bubbles (shown as a card).
     */
    class Shown(
        val bitmap: Bitmap,
        val src: PixelRect,
        val windowRect: Rect,
        val mask: Bitmap? = null,
        val shadow: Bitmap? = null,
        val shadowPad: Int = 0,
        /** The page it was found on, and where that page was (window pixels). */
        internal val owner: Any? = null,
        internal val ownerAt: Offset = Offset.Zero
    )

    private val targets = LinkedHashMap<Any, Target>()
    private var sampleKey: Pair<Bitmap, PixelRect>? = null
    private var sample: LumaSample? = null

    var shown by mutableStateOf<Shown?>(null)
        private set

    /** Overlays covering the page (the focused page view) that turn bubble taps off while open. */
    internal var blockers = 0

    /** True while the shown bubble shrinks back into the page. */
    var closing by mutableStateOf(false)
        private set

    fun register(owner: Any, coords: LayoutCoordinates, pieces: (Size) -> List<Piece>) {
        targets[owner] = Target(coords, pieces)
        // The page under the shown bubble moved (turned by the arrow buttons or a key, which sit
        // above the bubble's overlay): the bubble no longer belongs where it is drawn.
        val current = shown
        if (current != null && current.owner === owner && !closing) {
            val at = runCatching { coords.localToWindow(Offset.Zero) }.getOrNull()
            if (at == null || (at - current.ownerAt).getDistance() > PAGE_MOVED_PX) dismiss()
        }
    }

    fun unregister(owner: Any) {
        targets.remove(owner)
        if (shown?.owner === owner) dismiss()
    }

    /** Shrinks the shown bubble back into the page. */
    fun dismiss() {
        if (shown != null) closing = true
    }

    /** Called once the bubble has shrunk back. */
    fun finishClosing() {
        shown = null
        closing = false
    }

    /** Shows the bubble under [windowPos] when there is one; true when it did. */
    fun tryMagnify(windowPos: Offset): Boolean {
        val found = locate(windowPos) ?: return false
        shown = found
        closing = false
        return true
    }

    /** A tap while a bubble is shown: another bubble opens instead, anything else closes it. */
    fun tapWhileShown(windowPos: Offset) {
        val current = shown ?: return
        if (closing) return
        val next = locate(windowPos)
        if (next != null && (next.bitmap !== current.bitmap || next.src != current.src)) {
            shown = next
        } else {
            dismiss()
        }
    }

    private fun locate(windowPos: Offset): Shown? {
        // Later registrations sit on top (e.g. the page sliding in), so look at them first.
        for ((owner, target) in targets.entries.reversed()) {
            val coords = target.coords
            if (!coords.isAttached) continue
            val local = runCatching { coords.windowToLocal(windowPos) }.getOrNull() ?: continue
            if (local.x < 0 || local.y < 0 || local.x > coords.size.width || local.y > coords.size.height) continue
            val size = Size(coords.size.width.toFloat(), coords.size.height.toFloat())
            val tapped = target.pieces(size).firstOrNull { it.dest.contains(local) } ?: continue
            if (tapped.bitmap.isRecycled) return null
            var found = findBubble(tapped, local) ?: return null
            var piece = tapped
            // Cut off by the band's edge: look again across the seam.
            val atTop = found.first.top <= piece.src.top
            val atBottom = found.first.bottom >= piece.src.bottom
            if ((atTop || atBottom) && piece.across != null) {
                val wider = runCatching { piece.across!!(atTop) }.getOrNull()
                if (wider != null && wider.dest.contains(local)) {
                    findBubble(wider, local)?.let {
                        found = it
                        piece = wider
                    }
                }
            }
            val (bubble, mask) = found
            val sx = piece.dest.width / piece.src.width
            val sy = piece.dest.height / piece.src.height
            val topLeft = Offset(
                piece.dest.left + (bubble.left - piece.src.left) * sx,
                piece.dest.top + (bubble.top - piece.src.top) * sy
            )
            val bottomRight = Offset(
                piece.dest.left + (bubble.right - piece.src.left) * sx,
                piece.dest.top + (bubble.bottom - piece.src.top) * sy
            )
            val shadowPad = SHADOW_BLUR * 2
            return Shown(
                bitmap = piece.bitmap,
                src = bubble,
                windowRect = Rect(coords.localToWindow(topLeft), coords.localToWindow(bottomRight)),
                mask = mask?.let { alphaBitmap(it, pad = 0, blur = 1) },
                shadow = mask?.let { alphaBitmap(it, pad = shadowPad, blur = SHADOW_BLUR) },
                shadowPad = shadowPad,
                owner = owner,
                ownerAt = coords.localToWindow(Offset.Zero)
            )
        }
        return null
    }

    private class SampleMask(val values: BooleanArray, val width: Int, val height: Int)

    /** [mask] as an alpha bitmap, [pad] pixels larger on each side, its edge softened by [blur]. */
    private fun alphaBitmap(mask: SampleMask, pad: Int, blur: Int): Bitmap? {
        val w = mask.width + pad * 2
        val h = mask.height + pad * 2
        if (mask.width <= 0 || mask.height <= 0) return null
        var a = IntArray(w * h)
        for (y in 0 until mask.height) for (x in 0 until mask.width) {
            if (mask.values[y * mask.width + x]) a[(y + pad) * w + x + pad] = 255
        }
        // Two box-blur passes, across then down.
        repeat(2) {
            val across = IntArray(w * h)
            for (y in 0 until h) {
                var sum = 0
                for (x in -blur until w + blur) {
                    if (x + blur in 0 until w) sum += a[y * w + x + blur]
                    if (x - blur - 1 in 0 until w) sum -= a[y * w + x - blur - 1]
                    if (x in 0 until w) across[y * w + x] = sum / (blur * 2 + 1)
                }
            }
            val down = IntArray(w * h)
            for (x in 0 until w) {
                var sum = 0
                for (y in -blur until h + blur) {
                    if (y + blur in 0 until h) sum += across[(y + blur) * w + x]
                    if (y - blur - 1 in 0 until h) sum -= across[(y - blur - 1) * w + x]
                    if (y in 0 until h) down[y * w + x] = sum / (blur * 2 + 1)
                }
            }
            a = down
        }
        for (i in a.indices) a[i] = a[i] shl 24
        return runCatching { Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
    }

    private fun findBubble(piece: Piece, local: Offset): Pair<PixelRect, SampleMask?>? {
        val key = piece.bitmap to piece.src
        val luma = if (sampleKey == key) sample else lumaSampleOf(piece.bitmap, piece.src).also {
            sampleKey = key
            sample = it
        }
        luma ?: return null
        val px = piece.src.left + (local.x - piece.dest.left) / piece.dest.width * piece.src.width
        val py = piece.src.top + (local.y - piece.dest.top) / piece.dest.height * piece.src.height
        val seedX = ((px - piece.src.left) * luma.scale).toInt()
        val seedY = ((py - piece.src.top) * luma.scale).toInt()
        val shape = traced(piece, luma, seedX, seedY) { BubbleFinder.findShape(luma.values, luma.width, luma.height, seedX, seedY) } ?: return null
        val found = shape.rect
        val rect = PixelRect(
            left = piece.src.left + (found.left / luma.scale).toInt(),
            top = piece.src.top + (found.top / luma.scale).toInt(),
            right = min(piece.src.right, piece.src.left + (found.right / luma.scale).roundToInt()),
            bottom = min(piece.src.bottom, piece.src.top + (found.bottom / luma.scale).roundToInt())
        ).takeIf { it.width > 0 && it.height > 0 } ?: return null
        return rect to shape.mask?.let { SampleMask(it, found.width, found.height) }
    }

    /**
     * Debug builds, when `<cache>/bubble-debug` exists: saves the sample being searched
     * (`last_<w>x<h>.gray`, for BubbleProbe / BubbleHarness) and logs the finder's reasoning for
     * each tap (tag "BubbleFinder"), for tuning on real pages.
     */
    private inline fun <T> traced(piece: Piece, luma: LumaSample, seedX: Int, seedY: Int, find: () -> T): T {
        val dir = debugDir ?: return find()
        val lines = ArrayList<String>()
        BubbleFinder.debug = { lines += it }
        val started = System.nanoTime()
        val result = try { find() } finally { BubbleFinder.debug = null }
        val ms = (System.nanoTime() - started) / 1_000_000
        runCatching {
            dir.mkdirs()
            val name = "last_${luma.width}x${luma.height}.gray"
            val file = java.io.File(dir, name)
            if (savedSample !== luma) {
                dir.listFiles()?.forEach { if (it.name.startsWith("last_")) it.delete() }
                file.writeBytes(ByteArray(luma.values.size) { luma.values[it].toByte() })
                savedSample = luma
            }
            android.util.Log.d(
                "BubbleFinder",
                "bitmap ${piece.bitmap.width}x${piece.bitmap.height} src=${piece.src} sample=${luma.width}x${luma.height} " +
                    "seed=$seedX,$seedY ${ms}ms -> $result\n" + lines.joinToString("\n")
            )
        }
        return result
    }

    private var savedSample: LumaSample? = null

    companion object {
        /** Where debug builds save the sample being searched; null in release builds. */
        @Volatile var debugDir: java.io.File? = null
    }

    private class LumaSample(val values: IntArray, val width: Int, val height: Int, val scale: Float)

    /** A grayscale copy of [region], at most ~1300 px on its long side (works on GPU bitmaps too). */
    private fun lumaSampleOf(bitmap: Bitmap, region: PixelRect): LumaSample? = runCatching {
        val scale = min(1f, 1300f / max(region.width, region.height))
        val hardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE
        val readable = if (hardware) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        try {
            val small = Bitmap.createBitmap(
                readable, region.left, region.top, region.width, region.height,
                Matrix().apply { setScale(scale, scale) }, true
            )
            try {
                val w = small.width
                val h = small.height
                val px = IntArray(w * h)
                small.getPixels(px, 0, w, 0, 0, w, h)
                for (i in px.indices) {
                    val c = px[i]
                    px[i] = (((c shr 16) and 0xFF) * 54 + ((c shr 8) and 0xFF) * 183 + (c and 0xFF) * 19) shr 8
                }
                LumaSample(px, w, h, w.toFloat() / region.width)
            } finally {
                if (small !== readable) small.recycle()
            }
        } finally {
            if (readable !== bitmap) readable.recycle()
        }
    }.getOrNull()
}

/** The open reader's bubble magnifier; null when the setting is off or the content isn't a comic. */
val LocalBubbleMagnifier = staticCompositionLocalOf<BubbleMagnifierState?> { null }

/** Registers a page image drawn into this layout so taps on it can find bubbles. */
@Composable
fun Modifier.bubbleTarget(pieces: (Size) -> List<BubbleMagnifierState.Piece>): Modifier {
    val magnifier = LocalBubbleMagnifier.current ?: return this
    val owner = remember { Any() }
    val latest by rememberUpdatedState(pieces)
    DisposableEffect(magnifier, owner) { onDispose { magnifier.unregister(owner) } }
    return onGloballyPositioned { coords -> magnifier.register(owner, coords) { size -> latest(size) } }
}

/** Where [rect] of a bitmap lands in a [box] with [contentScale] and [alignment] (as [Image] draws it). */
fun placedRect(rect: PixelRect, box: Size, contentScale: ContentScale, alignment: Alignment): Rect {
    val src = Size(rect.width.toFloat().coerceAtLeast(1f), rect.height.toFloat().coerceAtLeast(1f))
    if (box.width <= 0f || box.height <= 0f) return Rect.Zero
    val factor = contentScale.computeScaleFactor(src, box)
    val drawn = IntSize((src.width * factor.scaleX).roundToInt(), (src.height * factor.scaleY).roundToInt())
    val offset = alignment.align(drawn, IntSize(box.width.roundToInt(), box.height.roundToInt()), LayoutDirection.Ltr)
    return Rect(Offset(offset.x.toFloat(), offset.y.toFloat()), Size(drawn.width.toFloat(), drawn.height.toFloat()))
}

/**
 * Gives the reader a bubble magnifier when [enabled], and draws the enlarged bubble above
 * [content].
 *
 * Bubbles come first: every quick tap on the reader is offered to the magnifier before anything
 * else sees it (page-turn tap zones, the reader menu, double-tap zoom, in every reading mode). A
 * tap that opens a bubble is used up there; any other tap goes on as usual.
 */
@Composable
fun BubbleMagnifierHost(
    enabled: Boolean,
    colorFilter: ColorFilter?,
    gamma: Float,
    content: @Composable () -> Unit
) {
    val state = remember(enabled) { if (enabled) BubbleMagnifierState() else null }
    // Debug builds trace bubble taps only when the folder exists:
    // `adb shell run-as com.paper.reader mkdir cache/bubble-debug` (delete it to stop).
    if (com.paper.reader.BuildConfig.DEBUG && BubbleMagnifierState.debugDir == null) {
        val dir = java.io.File(androidx.compose.ui.platform.LocalContext.current.cacheDir, "bubble-debug")
        if (dir.isDirectory) BubbleMagnifierState.debugDir = dir
    }
    val reportZoomUse = com.paper.reader.reader.common.LocalZoomUseReporter.current
    val latestReport by rememberUpdatedState(reportZoomUse)
    androidx.compose.runtime.CompositionLocalProvider(LocalBubbleMagnifier provides state) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (state != null) Modifier.bubbleTapsFirst(state) { latestReport?.invoke() } else Modifier)
        ) {
            content()
            if (state != null) BubbleMagnifierOverlay(state, colorFilter, gamma)
        }
    }
}

/**
 * Watches taps on the way down to the reader (the Initial pass reaches this box before anything
 * inside it): a quick single-finger tap on a bubble shows it and is consumed, so the page doesn't
 * also turn, the menu doesn't open and no double tap starts.
 */
private fun Modifier.bubbleTapsFirst(state: BubbleMagnifierState, onShown: () -> Unit): Modifier {
    val coords = arrayOfNulls<LayoutCoordinates>(1)
    return onGloballyPositioned { coords[0] = it }.pointerInput(state) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // An open bubble handles its own taps (its overlay closes it or switches bubbles).
            if (state.shown != null || state.blockers > 0) return@awaitEachGesture
            val slop = viewConfiguration.touchSlop
            val longPress = viewConfiguration.longPressTimeoutMillis
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } > 1) return@awaitEachGesture
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if ((change.position - down.position).getDistance() > slop) return@awaitEachGesture
                if (!change.pressed) {
                    val box = coords[0]
                    if (!change.isConsumed && change.uptimeMillis - down.uptimeMillis < longPress &&
                        state.shown == null && box != null && box.isAttached &&
                        state.tryMagnify(box.localToWindow(change.position))
                    ) {
                        change.consume()
                        onShown()
                    }
                    return@awaitEachGesture
                }
            }
        }
    }
}

/** Turns bubble taps off while this composable is shown (an overlay covering the pages). */
@Composable
fun BlockBubbleTaps() {
    val magnifier = LocalBubbleMagnifier.current ?: return
    DisposableEffect(magnifier) {
        magnifier.blockers++
        onDispose { magnifier.blockers-- }
    }
}

/**
 * [src] of [bitmap] enlarged to about [shown] by the page enhancer ([PageUpscaler]: denoise,
 * edge-directed super-resolution and contrast-adaptive sharpening), so an enlarged bubble's
 * lettering stays crisp. Null when it isn't shown larger than its pixels, or on any failure.
 */
internal fun enhancedBubble(bitmap: Bitmap, src: PixelRect, shown: IntSize): Bitmap? = runCatching {
    if (bitmap.isRecycled || src.width < 2 || src.height < 2) return@runCatching null
    val scale = min(shown.width / src.width.toFloat(), shown.height / src.height.toFloat())
    if (scale < MIN_ENHANCE_SCALE) return@runCatching null
    val factor = min(scale, PageUpscaler.MAX_UPSCALE_FACTOR.toFloat())
    val outW = (src.width * factor).roundToInt()
    val outH = (src.height * factor).roundToInt()
    if (outW.toLong() * outH > MAX_ENHANCED_PIXELS) return@runCatching null
    val hardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE
    val readable = if (hardware || bitmap.config != Bitmap.Config.ARGB_8888) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
    try {
        val crop = Bitmap.createBitmap(readable, src.left, src.top, src.width, src.height)
        try {
            PageUpscaler.upscaleBitmap(crop, outW, outH)
        } finally {
            if (crop !== readable) crop.recycle()
        }
    } finally {
        if (readable !== bitmap) readable.recycle()
    }
}.getOrNull()

/** Bubbles shown at least this much larger than their pixels are enhanced; never above this size. */
private const val MIN_ENHANCE_SCALE = 1.15f
private const val MAX_ENHANCED_PIXELS = 6_000_000L

/** Shadow softness, in sample pixels. */
private const val SHADOW_BLUR = 4
/** A page that moved this far (window px) under its shown bubble was turned. */
private const val PAGE_MOVED_PX = 24f

/** Largest enlargement, and how much of the screen the bubble may cover. */
private const val MAX_MAGNIFY = 2.0f
private const val MAX_SCREEN_WIDTH = 0.94f
private const val MAX_SCREEN_HEIGHT = 0.62f

/**
 * The enlarged bubble, drawn over the reader. Like a pop-out on the page: the bubble itself (its
 * own shape, outline and tail) grows out of where it is and covers the art around it; the page
 * isn't dimmed. A tap on another bubble switches to it, any other touch shrinks it back (and does
 * nothing else, so a swipe after reading doesn't turn the page by surprise).
 */
@Composable
fun BubbleMagnifierOverlay(
    state: BubbleMagnifierState,
    colorFilter: ColorFilter?,
    gamma: Float
) {
    val shown = state.shown ?: return
    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val density = LocalDensity.current
    val grow = remember(shown) { Animatable(0f) }
    val closing = state.closing
    LaunchedEffect(shown, closing) {
        if (closing) {
            grow.animateTo(0f, tween(150, easing = FastOutLinearInEasing))
            state.finishClosing()
        } else {
            grow.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootCoords = it }
            .pointerInput(state) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    val up = waitForUpOrCancellation()
                    up?.consume()
                    val root = rootCoords
                    if (up != null && root != null && root.isAttached) {
                        state.tapWhileShown(root.localToWindow(up.position))
                    } else {
                        state.dismiss()
                    }
                }
            }
            .semantics { contentDescription = "Enlarged speech bubble. Tap to close." }
    ) {
        val root = rootCoords ?: return@Box
        if (!root.isAttached) return@Box
        val topLeft = root.windowToLocal(shown.windowRect.topLeft)
        val bubble = Rect(topLeft, shown.windowRect.size)
        val screenW = root.size.width.toFloat()
        val screenH = root.size.height.toFloat()
        if (bubble.width <= 0f || bubble.height <= 0f || screenW <= 0f) return@Box
        val factor = min(MAX_MAGNIFY, min(screenW * MAX_SCREEN_WIDTH / bubble.width, screenH * MAX_SCREEN_HEIGHT / bubble.height))
            .coerceAtLeast(1f)
        val w = bubble.width * factor
        val h = bubble.height * factor
        val margin = with(density) { 8.dp.toPx() }
        val left = (bubble.center.x - w / 2).coerceIn(margin, max(margin, screenW - w - margin))
        val top = (bubble.center.y - h / 2).coerceIn(margin, max(margin, screenH - h - margin))

        val startScale = 1f / factor
        // The bubble enlarged by the page enhancer (super-resolution, made in the background at the
        // size it is shown); until it is ready the page's own pixels are drawn, sharpened.
        val shownSize = IntSize(w.roundToInt(), h.roundToInt())
        val enhanced by produceState<Bitmap?>(null, shown, shownSize) {
            value = withContext(Dispatchers.Default) { enhancedBubble(shown.bitmap, shown.src, shownSize) }
        }
        val image = remember(shown, enhanced) { (enhanced ?: shown.bitmap).asImageBitmap() }
        val painter = remember(shown, enhanced) {
            val e = enhanced
            if (e != null) {
                BitmapPainter(image = image, filterQuality = FilterQuality.High)
            } else {
                BitmapPainter(
                    image = image,
                    srcOffset = IntOffset(shown.src.left, shown.src.top),
                    srcSize = IntSize(shown.src.width, shown.src.height),
                    filterQuality = FilterQuality.High
                )
            }
        }
        val drawnW = enhanced?.width ?: shown.src.width
        val drawnH = enhanced?.height ?: shown.src.height
        val mask = remember(shown) { shown.mask?.asImageBitmap() }
        val shadow = remember(shown) { shown.shadow?.asImageBitmap() }
        val shadowDrop = with(density) { 3.dp.toPx() }
        Box(
            modifier = Modifier
                .offset { IntOffset(left.roundToInt(), top.roundToInt()) }
                .size(with(density) { w.toDp() }, with(density) { h.toDp() })
                .graphicsLayer {
                    // Grows out of the bubble on the page, and shrinks back into it.
                    val s = startScale + (1f - startScale) * grow.value
                    scaleX = s
                    scaleY = s
                    alpha = (grow.value * 4f).coerceAtMost(1f)
                    transformOrigin = TransformOrigin(
                        ((bubble.center.x - left) / w).coerceIn(0f, 1f),
                        ((bubble.center.y - top) / h).coerceIn(0f, 1f)
                    )
                }
        ) {
            val pageImage = @Composable { modifier: Modifier ->
                Image(
                    painter = painter,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    colorFilter = colorFilter,
                    modifier = modifier
                        .fillMaxSize()
                        .pageSharpening(drawnW, drawnH)
                        .pageGamma(gamma)
                )
            }
            if (mask != null) {
                // The bubble's own shape, with a soft shadow under it.
                pageImage(
                    Modifier
                        .drawBehind {
                            if (shadow == null) return@drawBehind
                            val px = shown.shadowPad * size.width / mask.width
                            val py = shown.shadowPad * size.height / mask.height
                            drawImage(
                                image = shadow,
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(shadow.width, shadow.height),
                                dstOffset = IntOffset((-px).roundToInt(), (-py + shadowDrop).roundToInt()),
                                dstSize = IntSize((size.width + 2 * px).roundToInt(), (size.height + 2 * py).roundToInt()),
                                alpha = 0.45f,
                                colorFilter = ColorFilter.tint(Color.Black),
                                filterQuality = FilterQuality.High
                            )
                        }
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawImage(
                                image = mask,
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(mask.width, mask.height),
                                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                                blendMode = BlendMode.DstIn,
                                filterQuality = FilterQuality.High
                            )
                        }
                )
            } else {
                // Open bubbles and captions have no outline to cut along: a rounded card.
                val shape = RoundedCornerShape(10.dp)
                pageImage(Modifier.shadow(10.dp, shape).clip(shape).background(Color.White))
            }
        }
    }
}
