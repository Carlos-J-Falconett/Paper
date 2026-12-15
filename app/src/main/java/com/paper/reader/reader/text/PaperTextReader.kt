package com.paper.reader.reader.text

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.model.BookPaging
import com.paper.reader.core.model.LineSpacingPreset
import com.paper.reader.core.model.ReaderFontFamily
import com.paper.reader.core.model.ReaderSettings
import com.paper.reader.core.model.ReaderTextAlign
import com.paper.reader.core.ui.PaperLoadingIndicator
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.reader.common.BookFlipController
import com.paper.reader.reader.common.BookFlipStage
import com.paper.reader.reader.common.BoundaryNavigationContainer
import com.paper.reader.reader.common.LocalPageTurnController
import com.paper.reader.reader.common.LocalPageTurnOptions
import com.paper.reader.reader.common.LocalReaderChromeToggle
import com.paper.reader.reader.common.LocalTwoPageReporter
import com.paper.reader.reader.common.OpenBookSpineCrease
import com.paper.reader.reader.common.SidewaysPull
import com.paper.reader.reader.common.isCenterTapZone
import com.paper.reader.reader.common.rememberListTurner
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class TextPageSlice(
    val startOffset: Int,
    val endOffset: Int,
    val text: String
)

/**
 * Text encoding fallback & pagination helper (04-reader-implementations.md §6):
 * - Decodes UTF-8 strictly first, falling back to ISO-8859-1.
 * - Paginates into discrete pages via TextMeasurer binary search, capped at 20,000 pages.
 * - Preserves reading place across text-scale / viewport reflows using an anchor character offset.
 */
object TextPaginator {
    const val MAX_PAGES = 20_000

    fun decodeTextBytes(bytes: ByteArray): String {
        val utf8 = try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            null
        }
        val raw = utf8 ?: String(bytes, Charsets.ISO_8859_1)
        return raw
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
    }

    /**
     * Finds the new zero-based page index containing [anchorCharOffset].
     */
    fun pageIndexForAnchorOffset(pages: List<TextPageSlice>, anchorCharOffset: Int): Int {
        if (pages.isEmpty()) return 0
        val idx = pages.indexOfLast { it.startOffset <= anchorCharOffset }
        return idx.coerceIn(0, pages.lastIndex)
    }

    /**
     * Formats paragraphs with 0.6x font-size vertical spacing between paragraphs (04-reader-implementations.md §6)
     * identically for both pagination measurement and rendering.
     */
    fun buildParagraphAnnotated(
        text: String,
        fontSizeSp: Float,
        lineHeightSp: Float,
        textAlign: TextAlign = TextAlign.Justify
    ): AnnotatedString {
        val gapLineHeight: TextUnit = (fontSizeSp * 0.6f).sp
        val hyphens = if (textAlign == TextAlign.Justify) Hyphens.Auto else Hyphens.None
        return buildAnnotatedString {
            val paragraphs = text.split("\n")
            paragraphs.forEachIndexed { i, para ->
                val pStart = length
                append(para)
                val pEnd = length
                if (pEnd > pStart) {
                    addStyle(
                        ParagraphStyle(
                            lineHeight = lineHeightSp.sp,
                            textAlign = textAlign,
                            hyphens = hyphens,
                            lineBreak = LineBreak.Paragraph
                        ),
                        start = pStart,
                        end = pEnd
                    )
                }
                if (i < paragraphs.lastIndex) {
                    append("\n")
                    val gapStart = length
                    append(" ")
                    val gapEnd = length
                    addStyle(SpanStyle(fontSize = (fontSizeSp * 0.1f).sp), gapStart, gapEnd)
                    addStyle(ParagraphStyle(lineHeight = gapLineHeight), gapStart, gapEnd)
                    append("\n")
                }
            }
        }
    }

    fun paginate(
        fullText: String,
        textMeasurer: TextMeasurer,
        style: TextStyle,
        fontSizeSp: Float,
        lineHeightSp: Float,
        maxWidthPx: Int,
        firstPageMaxHeightPx: Int,
        normalPageMaxHeightPx: Int
    ): List<TextPageSlice> {
        if (fullText.isEmpty() || maxWidthPx <= 32 || normalPageMaxHeightPx <= 32) {
            return listOf(TextPageSlice(0, fullText.length, fullText))
        }

        val resolvedAlign = if (style.textAlign == TextAlign.Unspecified) TextAlign.Justify else style.textAlign
        val pages = mutableListOf<TextPageSlice>()
        var offset = 0
        val totalLen = fullText.length
        val widthConstraints = Constraints(maxWidth = maxWidthPx)

        while (offset < totalLen && pages.size < MAX_PAGES) {
            // Skip leading blank lines between pages
            while (offset < totalLen && fullText[offset] == '\n') {
                offset++
            }
            if (offset >= totalLen) break

            val maxHeight = if (pages.isEmpty()) firstPageMaxHeightPx.coerceAtLeast(64) else normalPageMaxHeightPx
            val remaining = totalLen - offset
            // Upper bound guess to keep measurement fast even on very long novels
            val upperLimit = minOf(remaining, 8_000)

            fun measure(length: Int) = textMeasurer.measure(
                text = buildParagraphAnnotated(
                    fullText.substring(offset, offset + length),
                    fontSizeSp,
                    lineHeightSp,
                    resolvedAlign
                ),
                style = style,
                constraints = widthConstraints
            )

            // Lay out a generous chunk once and read where the last fitting line ends, then verify
            // standalone (paragraph-optimal line breaking can differ once a paragraph is cut).
            var bestEnd = fittingSourceLength(fullText, offset, measure(upperLimit), maxHeight, upperLimit)
            var verifyPasses = 0
            while (bestEnd > 1 && verifyPasses < 4) {
                val layout = measure(bestEnd)
                if (layout.size.height <= maxHeight) break
                val shorter = fittingSourceLength(fullText, offset, layout, maxHeight, bestEnd)
                bestEnd = if (shorter < bestEnd) shorter else bestEnd - 1
                verifyPasses++
            }
            if (verifyPasses >= 4 && measure(bestEnd).size.height > maxHeight) {
                bestEnd = binarySearchFit(::measure, maxHeight, bestEnd)
            }

            var endOffset = (offset + bestEnd).coerceAtMost(totalLen)
            // Avoid splitting mid-word when we're not at EOF
            if (endOffset < totalLen) {
                val lastBreak = findWordBreakBackward(fullText, offset, endOffset)
                if (lastBreak > offset + (bestEnd / 3)) {
                    endOffset = lastBreak
                }
            }
            if (endOffset <= offset) {
                endOffset = (offset + 1).coerceAtMost(totalLen)
            }

            pages.add(
                TextPageSlice(
                    startOffset = offset,
                    endOffset = endOffset,
                    text = fullText.substring(offset, endOffset).trimEnd()
                )
            )
            offset = endOffset
            while (offset < totalLen && fullText[offset] == ' ') offset++
        }

        return if (pages.isEmpty()) listOf(TextPageSlice(0, 0, "")) else pages
    }

    /**
     * Source-text length (from [offset]) covered by the lines of [layout] that fit in [maxHeight].
     * [layout] must be built from [buildParagraphAnnotated] of `text.substring(offset, offset + measuredLength)`.
     */
    private fun fittingSourceLength(
        text: String,
        offset: Int,
        layout: androidx.compose.ui.text.TextLayoutResult,
        maxHeight: Int,
        measuredLength: Int
    ): Int {
        if (layout.size.height <= maxHeight) return measuredLength
        var line = layout.getLineForVerticalPosition(maxHeight.toFloat())
        while (line > 0 && layout.getLineBottom(line) > maxHeight) line--
        val annotatedEnd = layout.getLineEnd(line, visibleEnd = false)
        return annotatedToSourceLength(text, offset, measuredLength, annotatedEnd).coerceIn(1, measuredLength)
    }

    /**
     * Maps an offset in [buildParagraphAnnotated] output back to the source: each source `\n`
     * between paragraphs becomes the three characters `\n`, gap space, `\n`.
     */
    internal fun annotatedToSourceLength(text: String, offset: Int, sourceLength: Int, annotatedOffset: Int): Int {
        var annotated = 0
        var source = 0
        while (source < sourceLength) {
            val step = if (text[offset + source] == '\n') 3 else 1
            if (annotated + step > annotatedOffset) break
            annotated += step
            source++
        }
        return source
    }

    private fun binarySearchFit(
        measure: (Int) -> androidx.compose.ui.text.TextLayoutResult,
        maxHeight: Int,
        upper: Int
    ): Int {
        var low = 1
        var high = upper
        var best = 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (measure(mid).size.height <= maxHeight) {
                best = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return best
    }

    private fun findWordBreakBackward(text: String, start: Int, end: Int): Int {
        var i = end
        while (i > start) {
            val c = text[i - 1]
            if (c == '\n' || c == ' ' || c == '\t') return i
            i--
        }
        return end
    }
}

/**
 * Paginated plain-text / Markdown book reader (04-reader-implementations.md §6):
 * - Base 18 sp * textScale, line height 1.65x, justified with auto hyphenation, 0.6x paragraph spacing.
 * - Insets 24 dp vertical, 28 dp horizontal.
 * - First-page uppercase centered heading (13 sp, wide tracking) + rust `❦` ornament.
 * - Tap left third / swipe right -> prev; tap right third / swipe left -> next; middle tap does nothing.
 * - 150 ms cross-fade between pages.
 * - Two-finger pinch changes global textScale (0.7..2.5) and re-paginates preserving anchor char offset.
 */
@Composable
fun PaperTextReader(
    file: File,
    title: String,
    initialPage: Int,
    textScale: Float,
    previousItemTitle: String?,
    nextItemTitle: String?,
    onTextScaleChange: (Float) -> Unit,
    onPageCountResolved: (Int) -> Unit,
    onPageChanged: (Int) -> Unit,
    onNavigatePreviousItem: () -> Unit,
    onNavigateNextItem: () -> Unit,
    modifier: Modifier = Modifier,
    /** Two facing pages, like an open book (foldable inner screen). */
    twoColumns: Boolean = false,
    bookPaging: BookPaging = BookPaging.SWIPE,
    fontFamily: ReaderFontFamily = ReaderFontFamily.SERIF,
    lineSpacing: LineSpacingPreset = LineSpacingPreset.BALANCED,
    horizontalMarginDp: Int = 28,
    verticalMarginDp: Int = 24,
    columnGutterDp: Int = 56,
    maxSingleColumnWidthDp: Int = 0,
    textAlign: ReaderTextAlign = ReaderTextAlign.JUSTIFY
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val toggleChrome = LocalReaderChromeToggle.current

    var fullText by remember(file) { mutableStateOf<String?>(null) }
    var loadError by remember(file) { mutableStateOf<String?>(null) }
    var pages by remember(file) { mutableStateOf<List<TextPageSlice>>(emptyList()) }
    var currentPage by remember(file) { mutableIntStateOf(initialPage.coerceAtLeast(0)) }
    var anchorCharOffset by remember(file) { mutableIntStateOf(-1) }
    var localScale by remember { mutableFloatStateOf(textScale) }
    // Live pinch value; pagination only re-runs once the fingers lift.
    var pinchScale by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(textScale) {
        if (kotlin.math.abs(localScale - textScale) > 0.01f) {
            localScale = textScale
        }
    }

    LaunchedEffect(file) {
        loadError = null
        fullText = withContext(Dispatchers.IO) {
            runCatching { TextPaginator.decodeTextBytes(file.readBytes()) }
                .onFailure { loadError = it.message ?: "Failed to read text file." }
                .getOrNull()
        }
    }

    if (loadError != null) {
        Box(
            modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage),
            contentAlignment = Alignment.Center
        ) {
            Text(text = loadError!!, fontFamily = PaperFonts.Literary, color = PaperColors.Rust)
        }
        return
    }

    val loadedText = fullText
    if (loadedText == null) {
        Box(
            modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage),
            contentAlignment = Alignment.Center
        ) {
            PaperLoadingIndicator()
        }
        return
    }

    val resolvedFontFamily = when (fontFamily) {
        ReaderFontFamily.SERIF, ReaderFontFamily.PUBLISHER -> PaperFonts.Literary
        ReaderFontFamily.SANS -> PaperFonts.UiSans
        ReaderFontFamily.MONO -> PaperFonts.Monospace
    }
    val resolvedAlign = when (textAlign) {
        ReaderTextAlign.JUSTIFY -> TextAlign.Justify
        ReaderTextAlign.LEFT -> TextAlign.Start
    }
    val fontSizeSp = (18f * localScale.coerceIn(ReaderSettings.MIN_TEXT_SCALE, ReaderSettings.MAX_TEXT_SCALE))
    val lineHeightSp = fontSizeSp * lineSpacing.multiplier
    val bodyStyle = remember(fontSizeSp, lineHeightSp, resolvedFontFamily, resolvedAlign, PaperColors.Ink) {
        TextStyle(
            fontFamily = resolvedFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = fontSizeSp.sp,
            lineHeight = lineHeightSp.sp,
            color = PaperColors.Ink,
            textAlign = resolvedAlign,
            hyphens = if (resolvedAlign == TextAlign.Justify) Hyphens.Auto else Hyphens.None,
            lineBreak = LineBreak.Paragraph
        )
    }

    val effectiveTwoColumns = twoColumns && bookPaging.isPaged
    val reportTwoPages = LocalTwoPageReporter.current
    LaunchedEffect(effectiveTwoColumns) { reportTwoPages(effectiveTwoColumns) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(PaperColors.ReadingPage)
    ) {
        val baseHorizMargin = horizontalMarginDp.coerceIn(8, 72).dp
        val effectiveHorizMargin = if (!effectiveTwoColumns && maxSingleColumnWidthDp > 0) {
            val capped = maxSingleColumnWidthDp.dp
            maxOf(baseHorizMargin, ((maxWidth - capped) / 2f).coerceAtLeast(baseHorizMargin))
        } else {
            baseHorizMargin
        }
        val vertInset = verticalMarginDp.coerceIn(10, 56).dp
        val gutter = columnGutterDp.coerceIn(28, 96).dp

        val horizInsetPx = with(density) { effectiveHorizMargin.toPx().toInt() }
        val vertInsetPx = with(density) { vertInset.toPx().toInt() }
        val headingReservePx = with(density) { 78.dp.toPx().toInt() }
        val gutterPx = with(density) { gutter.toPx().toInt() }
        val contentWidthPx = if (effectiveTwoColumns) {
            ((constraints.maxWidth - horizInsetPx * 2 - gutterPx) / 2).coerceAtLeast(100)
        } else {
            (constraints.maxWidth - horizInsetPx * 2).coerceAtLeast(100)
        }
        // With two columns the reader always rests on an even (left-hand) page and turns two at once.
        val step = if (effectiveTwoColumns) 2 else 1
        fun spreadStart(page: Int) = page - page % step
        val contentHeightPx = (constraints.maxHeight - vertInsetPx * 2).coerceAtLeast(100)

        LaunchedEffect(loadedText, contentWidthPx, contentHeightPx, fontSizeSp, lineHeightSp, resolvedFontFamily, resolvedAlign) {
            val computed = withContext(Dispatchers.Default) {
                TextPaginator.paginate(
                    fullText = loadedText,
                    textMeasurer = textMeasurer,
                    style = bodyStyle,
                    fontSizeSp = fontSizeSp,
                    lineHeightSp = lineHeightSp,
                    maxWidthPx = contentWidthPx,
                    firstPageMaxHeightPx = (contentHeightPx - headingReservePx).coerceAtLeast(100),
                    normalPageMaxHeightPx = contentHeightPx
                )
            }
            val targetPage = spreadStart(
                if (anchorCharOffset >= 0) {
                    TextPaginator.pageIndexForAnchorOffset(computed, anchorCharOffset)
                } else {
                    currentPage.coerceIn(0, computed.lastIndex.coerceAtLeast(0))
                }
            )
            pages = computed
            currentPage = targetPage
            anchorCharOffset = computed.getOrNull(targetPage)?.startOffset ?: 0
            onPageCountResolved(computed.size)
            onPageChanged(targetPage)
        }

        if (pages.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PaperLoadingIndicator()
            }
            return@BoxWithConstraints
        }

        val totalPages = pages.size.coerceAtLeast(1)
        val safePage = spreadStart(currentPage.coerceIn(0, pages.lastIndex.coerceAtLeast(0)))

        if (bookPaging == BookPaging.SCROLL) {
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = safePage)
            val visiblePage by remember {
                derivedStateOf {
                    listState.firstVisibleItemIndex.coerceIn(0, pages.lastIndex.coerceAtLeast(0))
                }
            }
            val atTop by remember { derivedStateOf { !listState.canScrollBackward } }
            val atBottom by remember { derivedStateOf { !listState.canScrollForward } }

            LaunchedEffect(visiblePage, pages) {
                if (pages.isNotEmpty() && visiblePage != currentPage) {
                    currentPage = visiblePage
                    anchorCharOffset = pages[visiblePage].startOffset
                    onPageChanged(visiblePage)
                }
            }

            BoundaryNavigationContainer(
                isAtFirstPage = atTop,
                isAtLastPage = atBottom,
                enabled = true,
                previousTitle = previousItemTitle,
                nextTitle = nextItemTitle,
                onNavigatePrevious = onNavigatePreviousItem,
                onNavigateNext = onNavigateNextItem,
                onTurn = rememberListTurner(listState)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var pending = localScale
                                var scaled = false
                                do {
                                    val event = awaitPointerEvent()
                                    if (event.changes.count { it.pressed } >= 2) {
                                        val zoom = event.calculateZoom()
                                        if (zoom != 1f) {
                                            scaled = true
                                            pending = (pending * zoom)
                                                .coerceIn(ReaderSettings.MIN_TEXT_SCALE, ReaderSettings.MAX_TEXT_SCALE)
                                            pinchScale = pending
                                        }
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                    }
                                } while (event.changes.any { it.pressed })
                                pinchScale = null
                                if (scaled && kotlin.math.abs(pending - localScale) > 0.01f) {
                                    localScale = pending
                                    onTextScaleChange(pending)
                                }
                            }
                        }
                        .pointerInput(toggleChrome) {
                            detectTapGestures(
                                onTap = { tap ->
                                    if (isCenterTapZone(tap.x, tap.y, size.width, size.height, isVerticalScroll = true)) {
                                        toggleChrome?.invoke()
                                    }
                                }
                            )
                        }
                ) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(
                            horizontal = effectiveHorizMargin,
                            vertical = vertInset
                        ),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(pages, key = { idx, _ -> idx }) { idx, pageSlice ->
                            TextPageColumn(
                                pageIdx = idx,
                                pageText = pageSlice.text,
                                title = title,
                                totalPages = totalPages,
                                fontSizeSp = fontSizeSp,
                                lineHeightSp = lineHeightSp,
                                textAlign = resolvedAlign,
                                bodyStyle = bodyStyle,
                                fillHeight = false,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                            )
                        }
                    }

                    pinchScale?.let { preview ->
                        Text(
                            text = "Text size ${(preview * 100f).roundToInt()}%",
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 12.sp,
                            color = PaperColors.CoverPaper,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .background(PaperColors.Ink.copy(alpha = 0.8f))
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            return@BoxWithConstraints
        }

        val slice = pages.getOrNull(safePage)
        val spreadCount = ((totalPages + step - 1) / step).coerceAtLeast(1)
        val currentSpreadIdx = (safePage / step).coerceIn(0, spreadCount - 1)
        val flipController = remember(file, effectiveTwoColumns) { BookFlipController() }

        // Read the live page (not this composition's safePage) so quick presses each count.
        fun livePage() = spreadStart(currentPage.coerceIn(0, pages.lastIndex.coerceAtLeast(0)))

        fun commitPage(targetPage: Int) {
            val clamped = spreadStart(targetPage.coerceIn(0, pages.lastIndex.coerceAtLeast(0)))
            currentPage = clamped
            anchorCharOffset = pages.getOrNull(clamped)?.startOffset ?: 0
            onPageChanged(clamped)
        }

        fun goNext(): Boolean {
            if (pages.isEmpty()) return true
            if (bookPaging == BookPaging.PAGE_FLIP) return flipController.turn(1)
            val page = livePage()
            if (page + step >= pages.size) return false
            commitPage(page + step)
            return true
        }

        fun goPrev(): Boolean {
            if (pages.isEmpty()) return true
            if (bookPaging == BookPaging.PAGE_FLIP) return flipController.turn(-1)
            val page = livePage()
            if (page <= 0) return false
            commitPage((page - step).coerceAtLeast(0))
            return true
        }

        @Composable
        fun RenderSpreadContent(spreadIdx: Int) {
            val pageIdx = spreadIdx * step
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PaperColors.ReadingPage)
                    .padding(horizontal = effectiveHorizMargin, vertical = vertInset)
            ) {
                if (effectiveTwoColumns) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        listOf(pageIdx, pageIdx + 1).forEachIndexed { side, idx ->
                            if (side == 1) Spacer(Modifier.width(gutter))
                            TextPageColumn(
                                pageIdx = idx,
                                pageText = pages.getOrNull(idx)?.text,
                                title = title,
                                totalPages = totalPages,
                                fontSizeSp = fontSizeSp,
                                lineHeightSp = lineHeightSp,
                                textAlign = resolvedAlign,
                                bodyStyle = bodyStyle,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        }
                    }
                } else {
                    TextPageColumn(
                        pageIdx = pageIdx,
                        pageText = pages.getOrNull(pageIdx)?.text.orEmpty(),
                        title = title,
                        totalPages = totalPages,
                        fontSizeSp = fontSizeSp,
                        lineHeightSp = lineHeightSp,
                        textAlign = resolvedAlign,
                        bodyStyle = bodyStyle,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        BoundaryNavigationContainer(
            isAtFirstPage = safePage == 0,
            isAtLastPage = safePage + step > totalPages - 1,
            enabled = true,
            previousTitle = previousItemTitle,
            nextTitle = nextItemTitle,
            onNavigatePrevious = onNavigatePreviousItem,
            onNavigateNext = onNavigateNextItem,
            onTurn = { delta -> if (delta > 0) goNext() else goPrev() },
            sidewaysPull = if (bookPaging == BookPaging.PAGE_FLIP) SidewaysPull.LEFT_TO_RIGHT else null
        ) {
            val swipeToTurn = LocalPageTurnOptions.current.swipeToTurn
            val pageTurns = LocalPageTurnController.current
            var swipeAccum by remember { mutableFloatStateOf(0f) }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    // Pinch to adjust global textScale within 0.7..2.5 (04 §6)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var pending = localScale
                            var scaled = false
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.count { it.pressed } >= 2) {
                                    val zoom = event.calculateZoom()
                                    if (zoom != 1f) {
                                        scaled = true
                                        pending = (pending * zoom)
                                            .coerceIn(ReaderSettings.MIN_TEXT_SCALE, ReaderSettings.MAX_TEXT_SCALE)
                                        pinchScale = pending
                                    }
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                            pinchScale = null
                            if (scaled && kotlin.math.abs(pending - localScale) > 0.01f) {
                                localScale = pending
                                onTextScaleChange(pending)
                            }
                        }
                    }
                    // Center-area tap toggles reader UI; side taps turn pages via BoundaryNavigationContainer.
                    .pointerInput(toggleChrome) {
                        detectTapGestures(
                            onTap = { tap ->
                                if (isCenterTapZone(tap.x, tap.y, size.width, size.height, isVerticalScroll = false)) {
                                    toggleChrome?.invoke()
                                }
                            }
                        )
                    }
                    // Horizontal swipe in SWIPE mode (PAGE_FLIP handles interactive drag inside BookFlipStage)
                    .pointerInput(safePage, totalPages, swipeToTurn, bookPaging) {
                        if (!swipeToTurn || bookPaging == BookPaging.PAGE_FLIP) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragStart = { swipeAccum = 0f },
                            onHorizontalDrag = { _, dragAmount -> swipeAccum += dragAmount },
                            onDragEnd = {
                                // Through the controller so a swipe past the last page continues to the next item.
                                if (swipeAccum < -60f) pageTurns?.turn(1)
                                else if (swipeAccum > 60f) pageTurns?.turn(-1)
                                swipeAccum = 0f
                            }
                        )
                    }
            ) {
                val previewFactor = pinchScale?.let { it / localScale } ?: 1f
                if (bookPaging == BookPaging.PAGE_FLIP) {
                    BookFlipStage(
                        currentIndex = currentSpreadIdx,
                        itemCount = spreadCount,
                        isSpread = effectiveTwoColumns,
                        isRtl = false,
                        bgColor = PaperColors.ReadingPage,
                        dragEnabled = swipeToTurn,
                        controller = flipController,
                        onIndexCommitted = { nextSpread -> commitPage(nextSpread * step) },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = previewFactor
                                scaleY = previewFactor
                                transformOrigin = TransformOrigin(0.5f, 0f)
                            }
                    ) { spreadIdx ->
                        RenderSpreadContent(spreadIdx)
                    }
                } else {
                    AnimatedContent(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = previewFactor
                                scaleY = previewFactor
                                transformOrigin = TransformOrigin(0.5f, 0f)
                            },
                        targetState = currentSpreadIdx to (slice?.text.orEmpty()),
                        transitionSpec = {
                            val dir = if (targetState.first >= initialState.first) 1 else -1
                            (slideInHorizontally(tween(220)) { w -> dir * (w / 3) } + fadeIn(tween(180)))
                                .togetherWith(slideOutHorizontally(tween(220)) { w -> -dir * (w / 3) } + fadeOut(tween(160)))
                        },
                        label = "text_page_slide"
                    ) { (spreadIdx, _) ->
                        RenderSpreadContent(spreadIdx)
                    }
                }

                if (effectiveTwoColumns) {
                    OpenBookSpineCrease()
                }

                pinchScale?.let { preview ->
                    Text(
                        text = "Text size ${(preview * 100f).roundToInt()}%",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 12.sp,
                        color = PaperColors.CoverPaper,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .background(PaperColors.Ink.copy(alpha = 0.8f))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

/** One text page: the opening page carries the title ornament. A null [pageText] is a blank verso. */
@Composable
private fun TextPageColumn(
    pageIdx: Int,
    pageText: String?,
    title: String,
    totalPages: Int,
    fontSizeSp: Float,
    lineHeightSp: Float,
    textAlign: TextAlign,
    bodyStyle: TextStyle,
    modifier: Modifier = Modifier,
    fillHeight: Boolean = true
) {
    if (pageText == null) {
        Spacer(modifier)
        return
    }
    val formatted = remember(pageText, fontSizeSp, lineHeightSp, textAlign) {
        TextPaginator.buildParagraphAnnotated(pageText, fontSizeSp, lineHeightSp, textAlign)
    }
    Column(
        modifier = modifier.semantics {
            contentDescription = "Page ${pageIdx + 1} of $totalPages. $pageText"
        }
    ) {
        if (pageIdx == 0) {
            Text(
                text = title.uppercase(),
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                letterSpacing = 2.6.sp,
                color = PaperColors.Ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "❦",
                fontFamily = PaperFonts.Literary,
                fontSize = 16.sp,
                color = PaperColors.Rust,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
        }
        Text(
            text = formatted,
            style = bodyStyle,
            modifier = if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()
        )
    }
}
