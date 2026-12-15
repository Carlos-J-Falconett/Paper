package com.paper.reader.feature.shelf

import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.rotate
import com.paper.reader.core.ui.PaperFonts
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.paper.reader.core.storage.SnapshotLayout
import com.paper.reader.core.ui.PaperColors
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Which part of the screen image a page face shows. */
private enum class PagePart { WHOLE, LEFT, RIGHT }

private fun lerpRect(a: Rect, b: Rect, t: Float) = Rect(
    left = lerp(a.left, b.left, t),
    top = lerp(a.top, b.top, t),
    right = lerp(a.right, b.right, t),
    bottom = lerp(a.bottom, b.bottom, t)
)

/**
 * Lays out a composable of [sizePx] and moves/scales it onto [rect] (overlay pixels). The rect is
 * read in the layer, so animating it redraws without recomposing.
 */
private fun Modifier.placedOn(sizePx: Size, rect: () -> Rect): Modifier = graphicsLayer {
    val r = rect()
    transformOrigin = TransformOrigin(0f, 0f)
    translationX = r.left
    translationY = r.top
    scaleX = r.width / sizePx.width
    scaleY = r.height / sizePx.height
}

@Composable
private fun PageFace(page: OpeningPage, part: PagePart) {
    val image = remember(page.image) { page.image.asImageBitmap() }
    Canvas(modifier = Modifier.fillMaxSize()) {
        val half = image.width / 2
        val (srcX, srcW) = when (part) {
            PagePart.WHOLE -> 0 to image.width
            PagePart.LEFT -> 0 to half
            PagePart.RIGHT -> half to image.width - half
        }
        drawImage(
            image = image,
            srcOffset = IntOffset(srcX, 0),
            srcSize = IntSize(srcW, image.height),
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            filterQuality = FilterQuality.Medium
        )
    }
}

/**
 * Paged titles: the book glides to the middle, its cover swings open on its hinge (left for
 * books and comics, right for manga), and the page underneath zooms until it fills [screen].
 * For a two-page spread the book opens flat: the inside of the cover is the left-hand page
 * (right-hand for manga), so the open book is exactly the reader's spread.
 *
 * Progress is passed as functions and read only in the layer, so frames never recompose.
 */
@Composable
internal fun PageRevealOpening(
    page: OpeningPage,
    screen: Rect,
    area: Rect,
    from: Rect?,
    maxOpenWidth: Float,
    glide: () -> Float,
    openDegrees: () -> Float,
    zoom: () -> Float,
    front: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val spread = page.layout == SnapshotLayout.SPREAD
    val rtl = page.rightToLeft
    // The open book has the screen's shape, sized to sit in the landing area. An open spread is
    // given most of the area, so both pages read clearly before the zoom takes them to the screen.
    val screenAspect = screen.width / screen.height
    val openW = if (spread) {
        min(min(area.width * 0.94f, maxOpenWidth), area.height * 0.8f * screenAspect)
    } else {
        min(min(area.width * 0.8f, maxOpenWidth), area.height * 0.62f * screenAspect)
    }
    val openH = openW / screenAspect
    val open = Rect(
        offset = Offset(area.center.x - openW / 2f, area.top + area.height * (if (spread) 0.47f else 0.44f) - openH / 2f),
        size = Size(openW, openH)
    )
    // The closed book is the page under the cover: one half of a spread.
    val pageRect = when {
        !spread -> open
        rtl -> Rect(open.left, open.top, open.center.x, open.bottom)
        else -> Rect(open.center.x, open.top, open.right, open.bottom)
    }
    val start = from ?: pageRect
    val faceSize = pageRect.size
    fun currentRect(): Rect {
        val z = zoom()
        if (z <= 0f) return lerpRect(start, pageRect, glide())
        val book = lerpRect(open, screen, z)
        val s = book.width / open.width
        return Rect(
            offset = Offset(book.left + (pageRect.left - open.left) * s, book.top + (pageRect.top - open.top) * s),
            size = Size(pageRect.width * s, pageRect.height * s)
        )
    }
    val modifier = Modifier
        .size(with(density) { faceSize.width.toDp() }, with(density) { faceSize.height.toDp() })
        .placedOn(faceSize, ::currentRect)
    if (spread) {
        SpreadBook3D(
            openDegrees = openDegrees,
            // Book depth (page stacks, spine ridge) melts away as the spread fills the screen.
            depth = { 1f - zoom() },
            hingeOnRight = rtl,
            staticPage = { PageFace(page, if (rtl) PagePart.LEFT else PagePart.RIGHT) },
            leafPage = { PageFace(page, if (rtl) PagePart.RIGHT else PagePart.LEFT) },
            modifier = modifier,
            front = front
        )
    } else {
        OpeningBook3D(
            openDegrees = openDegrees,
            hingeOnRight = rtl,
            page = { PageFace(page, PagePart.WHOLE) },
            coverInside = { OpeningEndpaper() },
            modifier = modifier,
            front = front
        )
    }
}

/**
 * A real book opened at the reader's two pages. The book is closed at first, showing its cover.
 * The cover swings over together with the pages before the bookmark and lands flat as the
 * left-hand page (the right-hand one for manga). The book then lies open: two pages meeting at
 * the spine ridge, the gutter shaded where the paper curves into the binding, and page stacks on
 * both outer edges.
 *
 * Laid out the size of the page that stays put; the turning half is drawn beside it.
 * [depth] fades the book's thickness (1 = full, 0 = flat pages, exactly the reader's screen).
 */
@Composable
private fun SpreadBook3D(
    openDegrees: () -> Float,
    depth: () -> Float,
    hingeOnRight: Boolean,
    staticPage: @Composable () -> Unit,
    leafPage: @Composable () -> Unit,
    modifier: Modifier,
    front: @Composable () -> Unit
) {
    val showLeafInside by remember { derivedStateOf { openDegrees() >= 90f } }
    // The page that stays put has its binding on the hinge side; the turned leaf, once flat, on the other.
    Box(modifier = modifier.clearAndSetSemantics {}) {
        BookPage(
            bindingOnLeft = !hingeOnRight,
            depth = { depth() * (openDegrees() / 180f).coerceIn(0f, 1f) },
            stackDepth = depth,
            content = staticPage
        )
        // The cover's shadow passes over the page as the leaf turns.
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val swing = (openDegrees() / 180f).coerceIn(0f, 1f)
                    val shadow = 0.22f * sin(Math.PI * swing).toFloat()
                    if (shadow > 0.01f) drawRect(Color.Black.copy(alpha = shadow))
                }
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val degrees = openDegrees()
                    transformOrigin = TransformOrigin(if (hingeOnRight) 1f else 0f, 0.5f)
                    rotationY = if (hingeOnRight) degrees else -degrees
                    cameraDistance = 18f * density
                }
                .drawWithContent {
                    drawContent()
                    val degrees = openDegrees()
                    // Light falls off the leaf while it stands up, and returns as it lies flat.
                    val shade = 0.32f * sin(Math.PI * (degrees / 180f).coerceIn(0f, 1f)).toFloat()
                    if (shade > 0.01f) drawRect(Color.Black.copy(alpha = shade))
                }
        ) {
            if (!showLeafInside) {
                front()
            } else {
                // Seen from behind: mirrored back so the page reads the right way round.
                Box(Modifier.fillMaxSize().graphicsLayer { scaleX = -1f }) {
                    BookPage(
                        bindingOnLeft = hingeOnRight,
                        depth = { depth() * (openDegrees() / 180f).coerceIn(0f, 1f) },
                        stackDepth = depth,
                        content = leafPage
                    )
                }
            }
        }
    }
}

/**
 * One page of an open book: [content] with the gutter shading toward its binding edge, a fine
 * spine ridge, and the stack of pages beneath it showing on the outer edge.
 */
@Composable
private fun BookPage(
    bindingOnLeft: Boolean,
    depth: () -> Float,
    stackDepth: () -> Float,
    content: @Composable () -> Unit
) {
    val paper = PaperColors.CoverPaper
    val edgeInk = PaperColors.Ink
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind {
                // Page stack: a few offset sheets peeking out on the outer edge and the bottom.
                val d = stackDepth()
                if (d <= 0.01f) return@drawBehind
                val step = 1.4.dp.toPx() * d
                val outward = if (bindingOnLeft) 1f else -1f
                for (i in 4 downTo 1) {
                    val offset = Offset(step * i * outward, step * i * 0.7f)
                    drawRect(color = paper, topLeft = offset, size = size, alpha = d)
                    drawRect(
                        color = edgeInk.copy(alpha = 0.3f * d),
                        topLeft = offset,
                        size = size,
                        style = Stroke(width = 0.5.dp.toPx())
                    )
                }
            }
            .drawWithContent {
                drawContent()
                val d = depth()
                if (d <= 0.01f) return@drawWithContent
                // Gutter: the paper darkens as it curves down into the binding.
                val gutter = size.width * 0.16f
                val bindingX = if (bindingOnLeft) 0f else size.width
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.34f * d), Color.Black.copy(alpha = 0.08f * d), Color.Transparent),
                        startX = bindingX,
                        endX = if (bindingOnLeft) gutter else size.width - gutter
                    ),
                    topLeft = Offset(if (bindingOnLeft) 0f else size.width - gutter, 0f),
                    size = Size(gutter, size.height)
                )
                // The ridge where the two pages meet.
                drawLine(
                    color = edgeInk.copy(alpha = 0.45f * d),
                    start = Offset(bindingX, 0f),
                    end = Offset(bindingX, size.height),
                    strokeWidth = 1.dp.toPx()
                )
                // The outer edge catches a little light.
                val sheen = size.width * 0.05f
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.White.copy(alpha = 0.10f * d), Color.Transparent),
                        startX = if (bindingOnLeft) size.width else 0f,
                        endX = if (bindingOnLeft) size.width - sheen else sheen
                    ),
                    topLeft = Offset(if (bindingOnLeft) size.width - sheen else 0f, 0f),
                    size = Size(sheen, size.height)
                )
            }
    ) { content() }
}

@Composable
private fun OpeningEndpaper() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(PaperColors.CoverPaper)
        val inset = 8.dp.toPx()
        drawRect(
            color = PaperColors.Ink.copy(alpha = 0.5f),
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2, size.height - inset * 2),
            style = Stroke(width = 0.75.dp.toPx())
        )
    }
}

/**
 * Long strips (webtoons, scrolling books): the cover glides to the middle, rolls up into a
 * scroll rod at the top of the screen, and the rod unrolls the strip down the screen, ending on
 * the reader's view. On a wide screen the strip is a centred column; its margins fade in last.
 */
@Composable
internal fun StripUnrollOpening(
    page: OpeningPage,
    screen: Rect,
    from: Rect?,
    coverRect: Rect,
    glide: () -> Float,
    roll: () -> Float,
    unroll: () -> Float,
    margins: () -> Float,
    front: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val image = remember(page.image) { page.image.asImageBitmap() }
    val rodHeight = with(density) { 22.dp.toPx() }
    val colWidth = screen.width * page.stripWidthFraction
    val column = Rect(screen.center.x - colWidth / 2f, screen.top, screen.center.x + colWidth / 2f, screen.bottom)
    val rodTop = Rect(column.left, screen.top, column.right, screen.top + rodHeight)
    val paperDark = lerp(PaperColors.CoverPaper, PaperColors.Ink, 0.45f)
    val paperLight = PaperColors.CoverPaper
    val ink = PaperColors.Ink

    Canvas(modifier = Modifier.fillMaxSize().clearAndSetSemantics {}) {
        val u = unroll()
        val r = roll()
        val m = margins()
        // The rod travels from the top of the screen to just past the bottom.
        val rodCenterY = lerp(rodTop.center.y, screen.bottom + rodHeight, u)
        if (m > 0f) drawScreenImage(image, screen, alpha = m)
        if (u > 0f) {
            clipRect(column.left, column.top, column.right, rodCenterY) {
                drawScreenImage(image, screen, alpha = 1f)
            }
            // The paper curls toward the rod: a soft shadow just above it.
            val shadow = 18.dp.toPx()
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.22f)),
                    startY = rodCenterY - rodHeight / 2f - shadow,
                    endY = rodCenterY - rodHeight / 2f
                ),
                topLeft = Offset(column.left, rodCenterY - rodHeight / 2f - shadow),
                size = Size(column.width, shadow)
            )
        }
        if (r > 0f) {
            val overhang = 6.dp.toPx()
            val rod = Rect(
                left = column.left - overhang,
                top = rodCenterY - rodHeight / 2f,
                right = column.right + overhang,
                bottom = rodCenterY + rodHeight / 2f
            )
            val alpha = r * (1f - ((u - 0.9f) / 0.1f).coerceIn(0f, 1f))
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(paperDark, paperLight, paperDark), startY = rod.top, endY = rod.bottom),
                topLeft = rod.topLeft,
                size = rod.size,
                cornerRadius = CornerRadius(rodHeight / 2f),
                alpha = alpha
            )
            drawRoundRect(
                color = ink.copy(alpha = 0.6f * alpha),
                topLeft = rod.topLeft,
                size = rod.size,
                cornerRadius = CornerRadius(rodHeight / 2f),
                style = Stroke(width = 1.dp.toPx())
            )
        }
    }

    // The cover: glides in, then squashes up into the rod as it rolls.
    val coverGone by remember { derivedStateOf { roll() >= 1f } }
    if (!coverGone) {
        val start = from ?: coverRect
        Box(
            modifier = Modifier
                .size(with(density) { coverRect.width.toDp() }, with(density) { coverRect.height.toDp() })
                .placedOn(coverRect.size) { lerpRect(lerpRect(start, coverRect, glide()), rodTop, roll()) }
                .graphicsLayer { alpha = roll().let { 1f - it * it } }
        ) { front() }
    }
}

private fun DrawScope.drawScreenImage(image: androidx.compose.ui.graphics.ImageBitmap, screen: Rect, alpha: Float) {
    drawImage(
        image = image,
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(image.width, image.height),
        dstOffset = IntOffset(screen.left.roundToInt(), screen.top.roundToInt()),
        dstSize = IntSize(screen.width.roundToInt(), screen.height.roundToInt()),
        alpha = alpha,
        filterQuality = FilterQuality.Medium
    )
}

/** A row's chapter cover (ContentsScreen); dealt cards are pre-rendered at exactly this size. */
val ContentsRowCoverW = 40.dp
val ContentsRowCoverH = 60.dp
const val MAX_DEALT_CARDS = 12

/** Where one element of the deal is in its own move: 0 before it starts, 1 once it has landed. */
private fun stage(progress: Float, start: Float, length: Float): Float =
    ((progress - start) / length).coerceIn(0f, 1f)

private val DealEasing = androidx.compose.animation.core.CubicBezierEasing(0.25f, 0.1f, 0.15f, 1f)
/** Starts gently and lands softly, for the cover's move up into the header. */
private val SettleEasing = androidx.compose.animation.core.CubicBezierEasing(0.45f, 0f, 0.2f, 1f)

/**
 * When each part of a deal into the Contents screen happens, over its progress 0..1, for
 * [cardCount] dealt rows. Every value is 1 at progress 1, so a screen that wasn't dealt into
 * (progress fixed at 1) shows everything.
 */
class DealTimeline(val cardCount: Int) {
    private val cardLength = 0.3f
    private val stagger = if (cardCount > 1) minOf(0.055f, (0.97f - 0.28f - cardLength) / (cardCount - 1)) else 0f
    fun cardStart(i: Int) = 0.28f + i * stagger
    fun card(i: Int, p: Float) = stage(p, cardStart(i), cardLength)
    /** The screen's background, over the shelf. */
    fun backdrop(p: Float) = stage(p, 0.05f, 0.3f)
    /** Its frame: top bar, header text, labels. */
    fun chrome(p: Float) = stage(p, 0.2f, 0.3f)
    internal fun toMiddle(p: Float) = DealEasing.transform(stage(p, 0f, 0.34f))
    internal fun toHeader(p: Float) = SettleEasing.transform(stage(p, 0.3f, 0.42f))
    /** The header's own cover, appearing under the flying one as it settles there. */
    fun headerCover(p: Float) = stage(p, 0.7f, 0.02f)
    /** The flying cover, fading off its now identical place in the header. */
    internal fun flyingCover(p: Float) = 1f - stage(p, 0.72f, 0.08f)
    /** A dealt row's own cover, under its card as the card lands. */
    fun rowCover(i: Int, p: Float) = stage(p, cardStart(i) + cardLength * 0.96f, 0.02f)
    internal fun flyingCard(i: Int, p: Float) = 1f - stage(p, cardStart(i) + cardLength, 0.06f)
    /** A dealt row's title, tags and background, as its card comes in. */
    fun rowContent(i: Int, p: Float) = stage(p, cardStart(i) + cardLength * 0.6f, 0.15f)
    /** Everything else (rows that weren't dealt, below the fold), at the end. */
    fun rest(p: Float) = stage(p, 0.8f, 0.2f)
}

/**
 * Comic series going to their chapter list, drawn over the Contents screen itself: the series
 * cover glides from the shelf through the middle, tipping forward as the chapters' covers slide
 * out from under it one after another on a gentle arc, each landing on its row's own cover. The
 * cover settles onto the header's. The screen shows its parts as they're reached ([DealTimeline]),
 * so the last frame is the screen itself, with nothing to swap.
 *
 * All rects are in this overlay's pixels: [from] the cover on the shelf, [headerCover] and
 * [rowCovers] the screen's own covers, [area] the screen. Cards are drawn from [thumbs] (rendered
 * ahead at their exact size) in one canvas, so a frame is only a few cheap draws.
 */
@Composable
fun ContentsDealOverlay(
    timeline: DealTimeline,
    thumbs: List<android.graphics.Bitmap?>,
    from: Rect,
    headerCover: Rect,
    rowCovers: List<Rect>,
    area: Rect,
    progress: () -> Float,
    front: @Composable () -> Unit
) {
    val density = LocalDensity.current
    // The cover passes through the middle of the screen, a little larger, on its way to the header.
    val middleW = minOf(area.width * 0.42f, area.height * 0.3f)
    val middle = Rect(
        offset = Offset(area.center.x - middleW / 2f, area.top + area.height * 0.38f - middleW * 0.75f),
        size = Size(middleW, middleW * 1.5f)
    )
    // The two legs overlap, so the cover never comes to a stop on the way.
    fun coverRect(p: Float): Rect =
        lerpRect(lerpRect(from, middle, timeline.toMiddle(p)), headerCover, timeline.toHeader(p))
    // Cards bow out sideways a little on their way down, like a dealt card, not a slide.
    val arc = with(density) { 28.dp.toPx() }
    val images = remember(thumbs) { thumbs.map { it?.asImageBitmap() } }
    val ink = PaperColors.Ink
    val placeholder = PaperColors.CoverPaper

    Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
        val p = progress()
        // Cards: later ones underneath earlier ones, like a deck dealt from the top.
        val cover = coverRect(p)
        val shadowStep = 3.dp.toPx()
        for (i in rowCovers.indices.reversed()) {
            val alpha = timeline.flyingCard(i, p)
            if (p < timeline.cardStart(i) || alpha <= 0f) continue
            val t = DealEasing.transform(timeline.card(i, p))
            val target = rowCovers[i]
            val startLeft = cover.center.x - target.width / 2f
            val startTop = cover.center.y - target.height / 2f
            val bow = arc * sin(Math.PI * t).toFloat() * (if (i % 2 == 0) 1f else -0.6f)
            val left = lerp(startLeft, target.left, t) + bow
            val top = lerp(startTop, target.top, t)
            val tilt = (if (i % 2 == 0) -9f else 7f) * (1f - t)
            val lift = 1f - t
            withTransform({
                translate(left, top)
                rotate(tilt, pivot = Offset(target.width / 2f, target.height / 2f))
            }) {
                if (lift > 0.02f) {
                    drawRect(Color.Black, topLeft = Offset(shadowStep * lift, shadowStep * 1.6f * lift), size = target.size, alpha = 0.22f * lift)
                }
                val image = images.getOrNull(i)
                if (image != null) {
                    drawImage(image, dstSize = IntSize(target.width.roundToInt(), target.height.roundToInt()), alpha = alpha)
                } else {
                    drawRect(placeholder, size = target.size, alpha = alpha)
                    drawRect(ink, size = target.size, style = Stroke(1.dp.toPx()), alpha = alpha)
                }
            }
        }
        // The series cover's shadow, under it and over the cards, lifting off as it settles.
        val coverLift = 1f - stage(p, 0.5f, 0.3f)
        if (coverLift > 0.02f) {
            drawRect(
                Color.Black,
                topLeft = Offset(cover.left + 4.dp.toPx() * coverLift, cover.top + 8.dp.toPx() * coverLift),
                size = cover.size,
                alpha = 0.25f * coverLift
            )
        }
    }

    // The series cover: through the middle with a forward tip as the cards slide out, then onto
    // the header's.
    val coverSize = from.size
    Box(
        Modifier
            .size(with(density) { coverSize.width.toDp() }, with(density) { coverSize.height.toDp() })
            .placedOn(coverSize) { coverRect(progress()) }
            .graphicsLayer {
                val p = progress()
                alpha = timeline.flyingCover(p)
                transformOrigin = TransformOrigin(0.5f, 1f)
                rotationX = 14f * sin(Math.PI * stage(p, 0.22f, 0.5f)).toFloat()
                cameraDistance = 14f * this.density
            }
    ) { front() }
}

/**
 * A row's chapter cover rendered once at the exact size it's dealt at: centre-cropped like the
 * Contents screen's covers, on paper, with its thin ink border. Null [cover] gives a plain card in
 * the series' colour.
 */
fun renderDealThumb(cover: android.graphics.Bitmap?, widthPx: Int, heightPx: Int, fill: Color, ink: Color, borderPx: Float): android.graphics.Bitmap {
    val out = android.graphics.Bitmap.createBitmap(widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(out)
    canvas.drawColor(fill.toArgb())
    if (cover != null && !cover.isRecycled && cover.width > 0 && cover.height > 0) {
        val scale = maxOf(out.width.toFloat() / cover.width, out.height.toFloat() / cover.height)
        val srcW = out.width / scale
        val srcH = out.height / scale
        val src = android.graphics.Rect(
            ((cover.width - srcW) / 2f).roundToInt(),
            ((cover.height - srcH) / 2f).roundToInt(),
            ((cover.width + srcW) / 2f).roundToInt(),
            ((cover.height + srcH) / 2f).roundToInt()
        )
        canvas.drawBitmap(cover, src, android.graphics.Rect(0, 0, out.width, out.height), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
    }
    val border = android.graphics.Paint().apply {
        color = ink.toArgb()
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = borderPx
    }
    canvas.drawRect(borderPx / 2f, borderPx / 2f, out.width - borderPx / 2f, out.height - borderPx / 2f, border)
    out.prepareToDraw()
    return out
}
