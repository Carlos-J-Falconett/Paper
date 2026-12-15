package com.paper.reader.feature.shelf

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.paper.reader.core.domain.ShelfBook
import com.paper.reader.core.domain.ShelfDomainBuilder
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.ui.PaperBookCover
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Dominant cover color cache for Cover-Matched spine mode (key -> fillArgb to inkArgb). */
internal object CoverColorSampler {
    private val cache = LruCache<String, Pair<Int, Int>>(256)

    fun getCached(key: String): Pair<Int, Int>? = cache.get(key)

    fun sample(key: String, bitmap: Bitmap): Pair<Int, Int> {
        cache.get(key)?.let { return it }
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return (0xFFEAE5D8.toInt() to 0xFF1E1D1A.toInt())
        val stepX = (w / 10).coerceAtLeast(1)
        val stepY = (h / 12).coerceAtLeast(1)
        var bestR = 0L
        var bestG = 0L
        var bestB = 0L
        var weightedCount = 0L
        var fallbackR = 0L
        var fallbackG = 0L
        var fallbackB = 0L
        var fallbackCount = 0L
        var y = stepY
        while (y < h - stepY) {
            var x = stepX
            while (x < w - stepX) {
                val px = bitmap.getPixel(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                fallbackR += r; fallbackG += g; fallbackB += b; fallbackCount++
                val maxC = maxOf(r, g, b)
                val minC = minOf(r, g, b)
                val sat = maxC - minC
                // Prefer colorful/midtone pixels over stark white/black cover margins.
                if (maxC in 30..235 && sat >= 18) {
                    val weight = 1 + (sat / 32)
                    bestR += r * weight
                    bestG += g * weight
                    bestB += b * weight
                    weightedCount += weight
                }
                x += stepX
            }
            y += stepY
        }
        val (fr, fg, fb) = if (weightedCount > 0L) {
            Triple((bestR / weightedCount).toInt(), (bestG / weightedCount).toInt(), (bestB / weightedCount).toInt())
        } else if (fallbackCount > 0L) {
            Triple((fallbackR / fallbackCount).toInt(), (fallbackG / fallbackCount).toInt(), (fallbackB / fallbackCount).toInt())
        } else {
            Triple(220, 212, 198)
        }
        val fill = Color(fr / 255f, fg / 255f, fb / 255f, 1f)
        val ink = if (fill.luminance() > 0.48f) Color(0xFF1A1917) else Color(0xFFF6F1E6)
        val result = fill.toArgb() to ink.toArgb()
        cache.put(key, result)
        return result
    }
}

/**
 * Resolves an override `(fillColor, inkColor)` for a spine according to [paletteMode].
 * Returns `null` for [com.paper.reader.core.domain.ShelfSpinePalette.CLASSIC_PAPER] so the
 * standard Paper cover-strip / deterministic spine renders untouched.
 */
@Composable
internal fun rememberSpineColorOverride(
    book: ShelfBook,
    paletteMode: com.paper.reader.core.domain.ShelfSpinePalette,
    coverRepository: CoverRepository
): Pair<Color, Color>? {
    if (paletteMode == com.paper.reader.core.domain.ShelfSpinePalette.CLASSIC_PAPER) return null

    if (paletteMode == com.paper.reader.core.domain.ShelfSpinePalette.COVER_MATCHED) {
        val source = book.coverSource
        val cacheKey = source?.let { "${book.id}:${it.hashCode()}" } ?: book.id
        var sampled by remember(cacheKey) { mutableStateOf(CoverColorSampler.getCached(cacheKey)) }
        LaunchedEffect(cacheKey, source) {
            if (sampled != null || source == null) return@LaunchedEffect
            val bmp = coverRepository.getCachedIfAvailable(source, shelfEink = false)
                ?: runCatching { coverRepository.loadCover(source, shelfEink = false) }.getOrNull()
            if (bmp != null && !bmp.isRecycled) {
                sampled = withContext(Dispatchers.Default) { CoverColorSampler.sample(cacheKey, bmp) }
            }
        }
        val pair = sampled
        return if (pair != null) Color(pair.first) to Color(pair.second)
        else Color(book.style.fillArgb) to Color(book.style.inkArgb)
    }

    return when (paletteMode) {
        com.paper.reader.core.domain.ShelfSpinePalette.MONOCHROME_CREAM ->
            Color(0xFFF1EADC) to Color(0xFF201D18)
        com.paper.reader.core.domain.ShelfSpinePalette.MONOCHROME_CHARCOAL ->
            Color(0xFF26272B) to Color(0xFFECE4D0)
        com.paper.reader.core.domain.ShelfSpinePalette.COLOR_BY_TYPE -> {
            val cat = book.metadata?.category ?: if (book.isManga) ContentCategory.MANGA else ContentCategory.BOOK
            when (cat) {
                ContentCategory.BOOK -> Color(0xFFEDE3D0) to Color(0xFF241D15)
                ContentCategory.LIGHT_NOVEL -> Color(0xFFD5E1D2) to Color(0xFF1D2B1F)
                ContentCategory.WEB_NOVEL -> Color(0xFFD9DCEB) to Color(0xFF1E2235)
                ContentCategory.MANGA -> Color(0xFF2B313B) to Color(0xFFF0EDE5)
                ContentCategory.MANHWA -> Color(0xFF1F5054) to Color(0xFFF3EFE6)
                ContentCategory.MANHUA -> Color(0xFF823C2C) to Color(0xFFF7F0E6)
                ContentCategory.COMIC -> Color(0xFFD6A44A) to Color(0xFF21180B)
            }
        }
        com.paper.reader.core.domain.ShelfSpinePalette.COLOR_BY_STATUS -> {
            val p = book.progress
            when {
                p != null && p >= 0.99f -> Color(0xFFD5AD59) to Color(0xFF1F170A)
                p != null && p > 0f -> Color(0xFF256468) to Color(0xFFF4F1E8)
                else -> Color(0xFFEBE7DD) to Color(0xFF242421)
            }
        }
        else -> null
    }
}

/**
 * Physical reading cues drawn on a spine or face-out book when enabled:
 * - In progress: tiny rust bookmark ribbon peeking out above the top edge
 * - Finished: gold finish band & diamond accent near the top
 * - Unread: clean small unread dot near the base
 */
@Composable
internal fun ReadingCueOverlay(
    progress: Float?,
    modifier: Modifier = Modifier
) {
    val isFinished = progress != null && progress >= 0.99f
    val isInProgress = progress != null && progress > 0f && progress < 0.99f
    val isUnread = progress == null || progress <= 0f
    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (isInProgress) {
            // Swallowtail bookmark ribbon peeking out above the top edge of the book
            val rw = 6.dp.toPx().coerceAtMost(w * 0.34f)
            val rh = 9.dp.toPx()
            val rx = (w * 0.62f).coerceIn(3.dp.toPx(), (w - rw - 2.dp.toPx()).coerceAtLeast(0f))
            val topY = -6.dp.toPx()
            val path = Path().apply {
                moveTo(rx, topY)
                lineTo(rx + rw, topY)
                lineTo(rx + rw, topY + rh)
                lineTo(rx + rw * 0.5f, topY + rh - 2.5.dp.toPx())
                lineTo(rx, topY + rh)
                close()
            }
            drawPath(path, Color(0xFFB33E2D))
            drawPath(path, Color(0xFF5E1E14), style = androidx.compose.ui.graphics.drawscope.Stroke(0.75.dp.toPx()))
        } else if (isFinished) {
            // Subtle gold band + tiny finished diamond near the top
            val bandY = 4.dp.toPx()
            drawRect(Color(0xFFD9AE48), Offset(1.dp.toPx(), bandY), Size((w - 2.dp.toPx()).coerceAtLeast(0f), 2.5.dp.toPx()))
            val cx = w * 0.5f
            val cy = bandY + 6.dp.toPx()
            val r = 2.6.dp.toPx()
            val star = Path().apply {
                moveTo(cx, cy - r)
                lineTo(cx + r, cy)
                lineTo(cx, cy + r)
                lineTo(cx - r, cy)
                close()
            }
            drawPath(star, Color(0xFFE8C15D))
        } else if (isUnread) {
            // Crisp unread dot near the lower spine
            val r = 2.2.dp.toPx()
            drawCircle(Color(0xFFFAF6EE).copy(alpha = 0.85f), r + 0.8.dp.toPx(), Offset(w * 0.5f, h - 8.dp.toPx()))
            drawCircle(PaperColors.AccentTeal, r, Offset(w * 0.5f, h - 8.dp.toPx()))
        }
    }
}

/**
 * Displays a book front-cover-out on the shelf (bookstore showcase style) with a slim cream page
 * block along the right edge and subtle shadow.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FaceOutBookView(
    book: ShelfBook,
    coverRepository: CoverRepository,
    densityScale: Float,
    isHiddenForAnimation: Boolean,
    showReadingCues: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onMeasuredBounds: (LayoutCoordinates?) -> Unit,
    modifier: Modifier = Modifier
) {
    val totalW = ShelfDomainBuilder.bookDisplayWidthDp(book, isFaceOut = true, densityScale = densityScale)
    val coverW = (totalW - 4).coerceAtLeast(36)
    val coverH = (112f * densityScale).toInt().coerceIn(66, 210)

    DisposableEffect(book.id) { onDispose { onMeasuredBounds(null) } }

    Box(
        modifier = modifier
            .width(totalW.dp)
            .height(coverH.dp)
            .alpha(if (isHiddenForAnimation) 0f else 1f)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = "${book.title}, displayed cover face out"
            }
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
    ) {
        // Slim cream page block on the right edge for 3D shelf thickness
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .width(4.dp)
                .height((coverH - 2).dp)
                .background(Color(0xFFEDE6D6))
                .border(0.75.dp, PaperColors.Ink)
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .width(coverW.dp)
                .height(coverH.dp)
                .onPlaced { onMeasuredBounds(it) }
                .border(1.25.dp, PaperColors.Ink)
        ) {
            PaperBookCover(
                title = book.title,
                author = book.author,
                isManga = book.isManga,
                coverSource = book.coverSource,
                coverRepository = coverRepository,
                style = book.style,
                rangeLabel = book.rangeLabel,
                shelfEink = true,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (showReadingCues) {
            ReadingCueOverlay(progress = book.progress)
        }
    }
}

/**
 * Displays 2–3 standalone books stacked horizontally flat on the shelf plank as a decorative break.
 * Each book in the stack is individually tappable & long-pressable.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HorizontalBookStackView(
    books: List<ShelfBook>,
    stackWidthDp: Int,
    densityScale: Float,
    hiddenBookIds: Set<String>,
    paletteMode: com.paper.reader.core.domain.ShelfSpinePalette,
    showReadingCues: Boolean,
    coverRepository: CoverRepository,
    onBookTap: (ShelfBook) -> Unit,
    onBookLongPress: (ShelfBook) -> Unit,
    onMeasureBook: (String, LayoutCoordinates?) -> Unit,
    modifier: Modifier = Modifier
) {
    // Bottom-most book first in `books`, render top-to-bottom so the last book sits on top of the pile.
    val orderedTopFirst = remember(books) { books.asReversed() }
    Column(
        modifier = modifier.width(stackWidthDp.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        orderedTopFirst.forEachIndexed { idx, book ->
            val override = rememberSpineColorOverride(book, paletteMode, coverRepository)
            val fill = override?.first ?: Color(book.style.fillArgb)
            val ink = override?.second ?: Color(book.style.inkArgb)
            val bookH = (21f * densityScale).toInt().coerceIn(13, 34)
            // Slight organic horizontal stagger so the stack looks hand-piled.
            val staggerDp = ((abs(book.id.hashCode()) % 5) - 2) * 1.5f
            val widthShrink = if (idx == 0 && orderedTopFirst.size > 1) 4 else 0

            DisposableEffect(book.id) { onDispose { onMeasureBook(book.id, null) } }
            Box(
                modifier = Modifier
                    .offset(x = staggerDp.dp)
                    .width((stackWidthDp - widthShrink).coerceAtLeast(44).dp)
                    .height(bookH.dp)
                    .alpha(if (book.id in hiddenBookIds) 0f else 1f)
                    .onPlaced { onMeasureBook(book.id, it) }
                    .background(fill)
                    .border(1.dp, PaperColors.Ink)
                    .combinedClickable(
                        onClick = { onBookTap(book) },
                        onLongClick = { onBookLongPress(book) }
                    )
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = book.title
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.White.copy(alpha = 0.16f),
                            0.5f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.22f)
                        )
                    )
                    // Gold/ink horizontal bookbinding end-bands on left and right
                    drawLine(ink.copy(alpha = 0.45f), Offset(6.dp.toPx(), 0f), Offset(6.dp.toPx(), size.height), 0.75.dp.toPx())
                    drawLine(ink.copy(alpha = 0.45f), Offset(size.width - 6.dp.toPx(), 0f), Offset(size.width - 6.dp.toPx(), size.height), 0.75.dp.toPx())
                    if (showReadingCues && book.progress != null && book.progress >= 0.99f) {
                        drawCircle(Color(0xFFE3BA52), 2.5.dp.toPx(), Offset(size.width - 11.dp.toPx(), size.height * 0.5f))
                    } else if (showReadingCues && book.progress != null && book.progress > 0f) {
                        drawRect(Color(0xFFB33E2D), Offset(size.width - 14.dp.toPx(), 0f), Size(4.dp.toPx(), size.height))
                    }
                }
                Text(
                    text = book.spineTitle,
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 9.sp,
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                )
            }
        }
    }
}
