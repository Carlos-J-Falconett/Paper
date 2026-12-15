package com.paper.reader.reader.epub

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.domain.EpubHighlight
import com.paper.reader.core.domain.HighlightColor
import com.paper.reader.core.storage.EpubPackageMetadata
import com.paper.reader.core.storage.LocalEpubArchive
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
import com.paper.reader.reader.common.rememberPagerTurner
import com.paper.reader.reader.common.tapZoneOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Bounded per-book image & parsed-chapter cache so turning onto illustrated EPUB pages renders
 * synchronously on frame 0 (zero flash) and theme/font reflows never re-read the ZIP.
 */
internal class EpubMemoryCache(private val archive: LocalEpubArchive) {
    private val parsedByKey = ConcurrentHashMap<Long, EpubParsedChapter>()
    private val imageCache = object : LruCache<String, Bitmap>(64 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            maxOf(value.allocationByteCount, 256 * 1024)
    }
    private val inFlightImages = ConcurrentHashMap<String, CompletableDeferred<Bitmap?>>()

    fun getOrParseChapter(
        spineIndex: Int,
        href: String,
        linkColor: Color,
        skipPromoPages: Boolean = false
    ): EpubParsedChapter {
        val key = (spineIndex.toLong() shl 33) or
            (if (skipPromoPages) 1L shl 32 else 0L) or
            (linkColor.toArgb().toLong() and 0xFFFFFFFFL)
        parsedByKey[key]?.let { return it }
        val bytes = runCatching { archive.readEntryBytesOrNull(href) }.getOrNull() ?: ByteArray(0)
        val parsed = EpubXhtmlParser.parse(
            spineIndex = spineIndex,
            chapterHref = href,
            htmlBytes = bytes,
            linkColor = linkColor,
            skipPromoPages = skipPromoPages
        )
        parsedByKey[key] = parsed
        return parsed
    }

    // Laid-out pages per chapter for one layout, so going back or jumping reuses them.
    private val spreadsByChapter = ConcurrentHashMap<Int, List<EpubSpread>>()
    @Volatile
    private var spreadsLayoutKey: String? = null

    /** The pages of [spineIndex] for [layoutKey], laid out by [paginate] only the first time. */
    fun getOrPaginate(layoutKey: String, spineIndex: Int, paginate: () -> List<EpubSpread>): List<EpubSpread> {
        if (spreadsLayoutKey != layoutKey) {
            synchronized(spreadsByChapter) {
                if (spreadsLayoutKey != layoutKey) {
                    spreadsByChapter.clear()
                    spreadsLayoutKey = layoutKey
                }
            }
        }
        spreadsByChapter[spineIndex]?.let { return it }
        val spreads = paginate()
        if (spreadsLayoutKey == layoutKey) spreadsByChapter[spineIndex] = spreads
        return spreads
    }

    fun isPaginated(layoutKey: String, spineIndex: Int): Boolean =
        spreadsLayoutKey == layoutKey && spreadsByChapter.containsKey(spineIndex)

    fun cachedBitmap(href: String): Bitmap? =
        imageCache.get(href)?.takeIf { !it.isRecycled }

    suspend fun loadBitmap(href: String, maxSidePx: Int = 2200): Bitmap? {
        cachedBitmap(href)?.let { return it }
        val deferred = CompletableDeferred<Bitmap?>()
        val existing = inFlightImages.putIfAbsent(href, deferred)
        if (existing != null) {
            return try {
                existing.await()
            } catch (_: CancellationException) {
                cachedBitmap(href)
            }
        }
        return try {
            val bmp = withContext(Dispatchers.IO) {
                decodeEpubArchiveBitmap(archive, href, maxSidePx)
            }
            if (bmp != null && !bmp.isRecycled) {
                imageCache.put(href, bmp)
            }
            deferred.complete(bmp)
            bmp
        } catch (e: CancellationException) {
            deferred.cancel(e)
            throw e
        } catch (_: Throwable) {
            deferred.complete(null)
            null
        } finally {
            inFlightImages.remove(href, deferred)
        }
    }

    fun clear() {
        parsedByKey.clear()
        spreadsByChapter.clear()
        imageCache.evictAll()
    }
}

/**
 * Native Compose EPUB reader backed by a locally cached [LocalEpubArchive] and [BookFlipStage].
 *
 * - Renders true book typography using Paper's bundled `Literata` serif font with balanced margins,
 *   full-bleed color covers/illustrations, clickable internal TOC links, and dark-mode comfort.
 * - Pre-paginates the entire book (or a deep 25-chapter rolling window on 400+ chapter web novels)
 *   in the background so fast swiping/flipping across pages AND chapter boundaries hits RAM at
 *   120fps with zero WebView stalls, zero `PixelCopy` races, and zero loading spinners.
 */
/** How many chapters before the opening one are laid out in the background. */
private const val BACKWARD_PAGINATION_CHAPTERS = 30

@Composable
internal fun NativeEpubReaderView(
    archive: LocalEpubArchive,
    metadata: EpubPackageMetadata,
    spineIndex: Int,
    textScale: Float,
    layout: EpubLayout,
    navigation: EpubNavigation,
    onSpineIndexChanged: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Chapters already parsed by [EpubPreloader] for this archive. */
    preloadedCache: EpubMemoryCache? = null,
    /** Optional highlights & text-bubble notes controller. */
    highlightController: EpubHighlightController? = null
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val textMeasurer = rememberTextMeasurer(cacheSize = 256)
    val palette = PaperColors.palette
    val options = LocalPageTurnOptions.current
    val pageTurnController = LocalPageTurnController.current
    val toggleChrome = LocalReaderChromeToggle.current
    val latestNavigation by rememberUpdatedState(navigation)
    val latestOnSpineChanged by rememberUpdatedState(onSpineIndexChanged)
    val latestToggleChrome by rememberUpdatedState(toggleChrome)
    val latestTapToTurn by rememberUpdatedState(options.tapToTurn)
    val latestHighlightController by rememberUpdatedState(highlightController)

    var activeSelection by remember(archive) { mutableStateOf<SpreadSelection?>(null) }
    var openBubble by remember(archive) { mutableStateOf<OpenHighlightBubble?>(null) }
    val renderedBlocks = remember(archive) { mutableStateMapOf<BlockSlotKey, RenderedTextBlock>() }
    val hasHighlightUiOpen = activeSelection != null || openBubble != null
    // Only lock parent scroll/pager once the finger lifts from long-press-drag, so flipping
    // userScrollEnabled mid-gesture never interrupts an active long-press-and-slide selection.
    val lockPagingForHighlights = (activeSelection != null && !activeSelection!!.isDragging) || openBubble != null
    val highlightsList = highlightController?.highlights.orEmpty()
    val highlightsBySpine = remember(highlightsList) {
        highlightsList.groupBy { it.spineIndex }
    }

    val memoryCache = remember(archive) { preloadedCache ?: EpubMemoryCache(archive) }
    val paginationDispatcher = remember(archive) { Dispatchers.Default.limitedParallelism(1) }
    DisposableEffect(memoryCache) {
        onDispose { memoryCache.clear() }
    }

    val spine = metadata.spine
    val spineCount = spine.size
    if (spineCount <= 0) return

    var containerOrigin by remember { mutableStateOf(Offset.Zero) }
    var containerWindowOrigin by remember { mutableStateOf(Offset.Zero) }
    val windowCutouts = rememberDisplayCutoutRectsInWindow()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(PaperColors.ReadingPage)
            .onGloballyPositioned { coords ->
                containerOrigin = coords.positionInRoot()
                containerWindowOrigin = coords.positionInWindow()
            }
    ) {
        val totalW = constraints.maxWidth
        val totalH = constraints.maxHeight
        if (totalW <= 64 || totalH <= 64) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PaperLoadingIndicator()
            }
            return@BoxWithConstraints
        }

        val twoColumns = layout.columns >= 2
        val isScrollMode = !layout.isPaged

        // Generous book-grade margins tuned for foldable inner spreads & slab phones.
        val outerHorizMarginDp: Dp = if (twoColumns) {
            maxOf(layout.horizontalMarginDp, 28).dp
        } else {
            maxOf(layout.horizontalMarginDp, 20).dp
        }
        val vertMarginDp: Dp = if (twoColumns) {
            maxOf(layout.verticalMarginDp, 28).dp
        } else {
            maxOf(layout.verticalMarginDp, 24).dp
        }
        val centerGutterDp: Dp = if (twoColumns) {
            maxOf(layout.columnGapDp, 56).dp
        } else {
            0.dp
        }
        val footerHeightDp: Dp = if (isScrollMode) 0.dp else 26.dp
        val safetyBottomPx = if (isScrollMode) 0 else with(density) { 12.dp.roundToPx() }

        val maxSingleColWidthPx = if (!twoColumns && layout.maxSingleColumnWidthDp > 0) {
            with(density) { layout.maxSingleColumnWidthDp.dp.roundToPx() }
        } else {
            totalW
        }
        val outerHorizPx = with(density) { outerHorizMarginDp.roundToPx() }
        val vertMarginPx = with(density) { vertMarginDp.roundToPx() }
        val gutterPx = with(density) { centerGutterDp.roundToPx() }
        val footerPx = with(density) { footerHeightDp.roundToPx() }

        val effectiveContainerW = if (!twoColumns) minOf(totalW, maxSingleColWidthPx) else totalW
        val pageContentWidthPx = if (twoColumns) {
            ((totalW - outerHorizPx * 2 - gutterPx) / 2).coerceAtLeast(140)
        } else {
            (effectiveContainerW - outerHorizPx * 2).coerceAtLeast(160)
        }
        val pageContentHeightPx = (totalH - vertMarginPx * 2 - footerPx - safetyBottomPx).coerceAtLeast(220)

        // Translate live hardware camera cutouts into each text column's local pixel coordinates so
        // lines wrap around the camera in portrait, landscape, cover screen, and unfolded 2-column spreads.
        val cutoutPadHorizPx = with(density) { 8.dp.roundToPx() }
        val cutoutPadVertPx = with(density) { 6.dp.roundToPx() }
        val winOriginX = containerWindowOrigin.x.roundToInt()
        val winOriginY = containerWindowOrigin.y.roundToInt()
        val leftColumnCutouts = remember(
            windowCutouts,
            twoColumns,
            isScrollMode,
            winOriginX,
            winOriginY,
            totalW,
            effectiveContainerW,
            outerHorizPx,
            vertMarginPx,
            pageContentWidthPx,
            pageContentHeightPx,
            cutoutPadHorizPx,
            cutoutPadVertPx
        ) {
            if (isScrollMode) {
                emptyList()
            } else {
                val colLeftInWindow = if (twoColumns) {
                    winOriginX + outerHorizPx
                } else {
                    winOriginX + ((totalW - effectiveContainerW) / 2) + outerHorizPx
                }
                EpubCutoutFlow.toColumnCutouts(
                    windowCutouts = windowCutouts,
                    columnLeftInWindowPx = colLeftInWindow,
                    columnTopInWindowPx = winOriginY + vertMarginPx,
                    columnWidthPx = pageContentWidthPx,
                    columnHeightPx = pageContentHeightPx,
                    padHorizPx = cutoutPadHorizPx,
                    padVertPx = cutoutPadVertPx
                )
            }
        }
        val rightColumnCutouts = remember(
            windowCutouts,
            twoColumns,
            isScrollMode,
            winOriginX,
            winOriginY,
            outerHorizPx,
            vertMarginPx,
            gutterPx,
            pageContentWidthPx,
            pageContentHeightPx,
            cutoutPadHorizPx,
            cutoutPadVertPx
        ) {
            if (!twoColumns || isScrollMode) {
                emptyList()
            } else {
                EpubCutoutFlow.toColumnCutouts(
                    windowCutouts = windowCutouts,
                    columnLeftInWindowPx = winOriginX + outerHorizPx + pageContentWidthPx + gutterPx,
                    columnTopInWindowPx = winOriginY + vertMarginPx,
                    columnWidthPx = pageContentWidthPx,
                    columnHeightPx = pageContentHeightPx,
                    padHorizPx = cutoutPadHorizPx,
                    padVertPx = cutoutPadVertPx
                )
            }
        }
        val scrollCutoutInsets = remember(windowCutouts, isScrollMode, winOriginX, winOriginY, totalW, totalH, cutoutPadVertPx) {
            if (!isScrollMode) {
                CutoutRectPx(0, 0, 0, 0)
            } else {
                EpubCutoutFlow.scrollSafeInsetsPx(
                    windowCutouts = windowCutouts,
                    containerLeftInWindowPx = winOriginX,
                    containerTopInWindowPx = winOriginY,
                    containerWidthPx = totalW,
                    containerHeightPx = totalH,
                    padPx = cutoutPadVertPx
                )
            }
        }
        val leftCutoutSig = EpubCutoutFlow.signatureOf(leftColumnCutouts)
        val rightCutoutSig = EpubCutoutFlow.signatureOf(rightColumnCutouts)

        // Layout signature: any typography/viewport/theme/camera-position change reflows cleanly while preserving position.
        val paginationKey = remember(
            archive,
            layout.columns,
            layout.fontFamily,
            layout.lineHeight,
            layout.textAlign,
            textScale,
            palette.ink.toArgb(),
            palette.accentTeal.toArgb(),
            pageContentWidthPx,
            pageContentHeightPx,
            leftCutoutSig,
            rightCutoutSig,
            layout.skipPromoPages
        ) {
            listOf(
                archive.epubFile.absolutePath,
                layout.columns,
                layout.fontFamily.ordinal,
                (layout.lineHeight * 100).roundToInt(),
                layout.textAlign.ordinal,
                (textScale * 100).roundToInt(),
                palette.ink.toArgb(),
                palette.accentTeal.toArgb(),
                pageContentWidthPx,
                pageContentHeightPx,
                leftCutoutSig,
                rightCutoutSig,
                layout.skipPromoPages
            ).joinToString("|")
        }

        // Deck state: contiguous spreads from windowStartSpine..windowEndSpine so forward background
        // caching appends ONLY to the tail and NEVER shifts currentFlatIndex mid-flip!
        var deckSpreads by remember(archive) { mutableStateOf<List<EpubSpread>>(emptyList()) }
        var windowStartSpine by remember(archive) { mutableIntStateOf(0) }
        var windowEndSpine by remember(archive) { mutableIntStateOf(-1) }
        var windowGeneration by remember(archive) { mutableIntStateOf(0) }
        var currentFlatIndex by remember(archive) { mutableIntStateOf(0) }
        var isInitialReady by remember(archive) { mutableStateOf(false) }

        // Anchor preserved across typography/theme/rotation reflows.
        var anchorSpine by remember(archive) { mutableIntStateOf(spineIndex.coerceIn(0, spineCount - 1)) }
        var anchorFraction by remember(archive) { mutableStateOf(navigation.initialChapterFraction.coerceIn(0f, 1f)) }
        var lastReportedSpine by remember(archive) { mutableIntStateOf(spineIndex.coerceIn(0, spineCount - 1)) }
        var pendingAnchorJump by remember(archive) { mutableStateOf<Pair<Int, String?>?>(null) }
        var lastHandledBookmarkSeq by remember(archive) { mutableIntStateOf(0) }

        val flipController = remember(archive, twoColumns) { BookFlipController() }

        fun paginateOneSpine(idx: Int): List<EpubSpread> = memoryCache.getOrPaginate(paginationKey, idx) {
            val item = spine[idx]
            val parsed = memoryCache.getOrParseChapter(
                spineIndex = idx,
                href = item.href,
                linkColor = palette.accentTeal,
                skipPromoPages = layout.skipPromoPages
            )
            // Skip pure standalone translator-promo/credits spine chapters at the start or end of a book.
            if (layout.skipPromoPages && parsed.isPromoChapter && spineCount >= 3 && (idx <= 1 || idx >= spineCount - 2)) {
                return@getOrPaginate emptyList()
            }
            EpubBookPaginator.paginateChapter(
                chapter = parsed,
                archive = archive,
                textMeasurer = textMeasurer,
                layout = layout,
                textScale = textScale,
                inkColor = palette.ink,
                pageWidthPx = pageContentWidthPx,
                pageHeightPx = pageContentHeightPx,
                density = density.density,
                leftCutouts = leftColumnCutouts,
                rightCutouts = rightColumnCutouts
            )
        }

        // 1. Initial & Reflow pagination + progressive whole-book background caching.
        LaunchedEffect(paginationKey) {
            val myGen = ++windowGeneration
            val startSpine = anchorSpine.coerceIn(0, spineCount - 1)
            val startFrac = anchorFraction
            // Include 1 previous chapter immediately so flipping backward right away is 0ms instant!
            val winStart = if (spineCount <= 40) 0 else (startSpine - 1).coerceAtLeast(0)

            val initialSpreads = withContext(paginationDispatcher) {
                val out = ArrayList<EpubSpread>(64)
                // Always paginate winStart..startSpine immediately (for <=40 chapters when starting
                // near the front, or just 1-2 chapters if starting deep).
                val immediateStart = if (startSpine - winStart <= 4) winStart else (startSpine - 1).coerceAtLeast(0)
                val immediateEnd = minOf(startSpine + 1, spineCount - 1)
                for (s in immediateStart..immediateEnd) {
                    out.addAll(paginateOneSpine(s))
                }
                Triple(immediateStart, immediateEnd, out)
            }
            if (windowGeneration != myGen) return@LaunchedEffect

            val (immStart, immEnd, immList) = initialSpreads
            val targetIdx = resolveFlatIndexForSpine(immList, startSpine, startFrac)
            windowStartSpine = immStart
            windowEndSpine = immEnd
            deckSpreads = immList
            currentFlatIndex = targetIdx
            isInitialReady = true

            immList.getOrNull(targetIdx)?.let { sp ->
                lastReportedSpine = sp.spineIndex
                latestNavigation.onPageWords(sp.wordCount)
                latestNavigation.onChapterPage(sp.pageInChapter, sp.chapterSpreadCount)
            }

            // Background whole-book forward pagination: appends strictly to the tail so
            // currentFlatIndex NEVER shifts while the user is reading or fast-flipping!
            val eagerTailEnd = if (spineCount <= 80) {
                spineCount - 1
            } else {
                minOf(immEnd + 25, spineCount - 1)
            }
            if (immEnd < eagerTailEnd) {
                var nextSpine = immEnd + 1
                while (nextSpine <= eagerTailEnd && windowGeneration == myGen) {
                    val batchEnd = minOf(nextSpine + 2, eagerTailEnd)
                    val batch = withContext(paginationDispatcher) {
                        val b = ArrayList<EpubSpread>(32)
                        for (s in nextSpine..batchEnd) {
                            b.addAll(paginateOneSpine(s))
                            yield()
                        }
                        b
                    }
                    if (windowGeneration != myGen || windowEndSpine != nextSpine - 1) break
                    deckSpreads = deckSpreads + batch
                    windowEndSpine = batchEnd
                    nextSpine = batchEnd + 1
                }
            }

            // Warm raw parsed chapters for remaining chapters (both before immStart and beyond eagerTailEnd)
            // so TOC jumps or backward crossings resolve in <15ms.
            withContext(Dispatchers.Default) {
                for (s in (immStart - 1) downTo maxOf(0, immStart - 12)) {
                    memoryCache.getOrParseChapter(s, spine[s].href, palette.accentTeal)
                    yield()
                }
                if (eagerTailEnd < spineCount - 1) {
                    for (s in (eagerTailEnd + 1)..minOf(spineCount - 1, eagerTailEnd + 40)) {
                        memoryCache.getOrParseChapter(s, spine[s].href, palette.accentTeal)
                        yield()
                    }
                }
            }

            // Lay out the chapters before the window too (nearest first), so paging back past
            // the start or jumping through the contents finds them ready instead of reflowing.
            for (s in (immStart - 1) downTo maxOf(0, immStart - BACKWARD_PAGINATION_CHAPTERS)) {
                if (windowGeneration != myGen) break
                if (memoryCache.isPaginated(paginationKey, s)) continue
                withContext(paginationDispatcher) { paginateOneSpine(s) }
                yield()
            }
        }

        // 2. Extend tail automatically when reading deep inside a huge 400+ chapter web novel.
        LaunchedEffect(currentFlatIndex, windowEndSpine, spineCount, paginationKey, windowGeneration) {
            if (!isInitialReady || windowEndSpine >= spineCount - 1) return@LaunchedEffect
            val myGen = windowGeneration
            val curSpine = deckSpreads.getOrNull(currentFlatIndex)?.spineIndex ?: return@LaunchedEffect
            if (windowEndSpine - curSpine <= 8) {
                val batchStart = windowEndSpine + 1
                val batchEnd = minOf(windowEndSpine + 12, spineCount - 1)
                val added = withContext(paginationDispatcher) {
                    val b = ArrayList<EpubSpread>(64)
                    for (s in batchStart..batchEnd) {
                        b.addAll(paginateOneSpine(s))
                        yield()
                    }
                    b
                }
                if (windowGeneration == myGen && windowEndSpine == batchStart - 1) {
                    deckSpreads = deckSpreads + added
                    windowEndSpine = batchEnd
                }
            }
        }

        // 3. Respond to external spineIndex changes (scrubber, TOC jump, or bookmark jump).
        val bookmarkJump = navigation.bookmarkJump
        LaunchedEffect(spineIndex, isInitialReady, pendingAnchorJump, bookmarkJump) {
            if (!isInitialReady) return@LaunchedEffect
            val bm = bookmarkJump?.takeIf { it.seq != lastHandledBookmarkSeq }
            val jump = pendingAnchorJump
            val targetSpine = (bm?.spineIndex ?: jump?.first ?: spineIndex).coerceIn(0, spineCount - 1)
            val targetFrac = bm?.fraction?.coerceIn(0f, 1f) ?: 0f
            val targetHash = if (bm != null) null else jump?.second
            if (bm == null && jump == null && targetSpine == lastReportedSpine) return@LaunchedEffect
            if (bm != null) lastHandledBookmarkSeq = bm.seq
            pendingAnchorJump = null

            val existingIdx = resolveFlatIndexForSpine(deckSpreads, targetSpine, fraction = targetFrac, anchorId = targetHash)
            if (existingIdx >= 0 && deckSpreads.getOrNull(existingIdx)?.spineIndex == targetSpine) {
                currentFlatIndex = existingIdx
                anchorSpine = targetSpine
                anchorFraction = targetFrac
                lastReportedSpine = targetSpine
                deckSpreads.getOrNull(existingIdx)?.let { sp ->
                    latestNavigation.onPageWords(sp.wordCount)
                    latestNavigation.onChapterPage(sp.pageInChapter, sp.chapterSpreadCount)
                }
                if ((bm != null || jump != null) && targetSpine != spineIndex) {
                    latestOnSpineChanged(targetSpine)
                }
            } else {
                // Target chapter sits outside current window: build a fresh window starting around targetSpine.
                val myGen = ++windowGeneration
                val newStart = (targetSpine - 1).coerceAtLeast(0)
                val newEnd = minOf(targetSpine + 10, spineCount - 1)
                val rebuilt = withContext(paginationDispatcher) {
                    val out = ArrayList<EpubSpread>(64)
                    for (s in newStart..newEnd) {
                        out.addAll(paginateOneSpine(s))
                        yield()
                    }
                    out
                }
                if (windowGeneration != myGen) return@LaunchedEffect
                val landed = resolveFlatIndexForSpine(rebuilt, targetSpine, fraction = targetFrac, anchorId = targetHash)
                windowStartSpine = newStart
                windowEndSpine = newEnd
                deckSpreads = rebuilt
                currentFlatIndex = landed
                anchorSpine = targetSpine
                anchorFraction = targetFrac
                lastReportedSpine = targetSpine
                rebuilt.getOrNull(landed)?.let { sp ->
                    latestNavigation.onPageWords(sp.wordCount)
                    latestNavigation.onChapterPage(sp.pageInChapter, sp.chapterSpreadCount)
                }
                if ((bm != null || jump != null) && targetSpine != spineIndex) {
                    latestOnSpineChanged(targetSpine)
                }
            }
        }

        // Two columns show facing pages, except a cover or illustration centred on its own.
        val reportTwoPages = LocalTwoPageReporter.current
        LaunchedEffect(currentFlatIndex, deckSpreads, twoColumns, isScrollMode) {
            val spread = deckSpreads.getOrNull(currentFlatIndex) ?: return@LaunchedEffect
            reportTwoPages(twoColumns && !isScrollMode && !spread.isSingleCentered && spread.right != null)
        }

        // Keep bottom bar chapter-page indicator permanently in sync across chapter crossings & reflows.
        LaunchedEffect(currentFlatIndex, deckSpreads.size, isInitialReady) {
            if (!isInitialReady) return@LaunchedEffect
            deckSpreads.getOrNull(currentFlatIndex)?.let { sp ->
                latestNavigation.onPageWords(sp.wordCount)
                latestNavigation.onChapterPage(sp.pageInChapter, sp.chapterSpreadCount)
            }
        }

        // 4. Pre-decode upcoming & adjacent spread images off-UI-thread so illustrations draw on frame 0!
        LaunchedEffect(currentFlatIndex, deckSpreads.size) {
            if (deckSpreads.isEmpty()) return@LaunchedEffect
            val cur = currentFlatIndex.coerceIn(0, deckSpreads.lastIndex)
            val prefetchIndices = buildList {
                add(cur)
                for (d in 1..10) if (cur + d <= deckSpreads.lastIndex) add(cur + d)
                for (d in 1..3) if (cur - d >= 0) add(cur - d)
            }
            for (idx in prefetchIndices) {
                val hrefs = deckSpreads.getOrNull(idx)?.imageHrefs.orEmpty()
                for (href in hrefs) {
                    if (memoryCache.cachedBitmap(href) == null) {
                        launch { memoryCache.loadBitmap(href) }
                    }
                }
            }
        }

        fun onSpreadSelected(newFlatIndex: Int) {
            if (deckSpreads.isEmpty()) return
            val clamped = newFlatIndex.coerceIn(0, deckSpreads.lastIndex)
            currentFlatIndex = clamped
            val sp = deckSpreads[clamped]
            anchorSpine = sp.spineIndex
            anchorFraction = if (sp.chapterSpreadCount > 1) {
                sp.pageInChapter.toFloat() / (sp.chapterSpreadCount - 1).toFloat()
            } else {
                0f
            }
            if (sp.spineIndex != lastReportedSpine) {
                lastReportedSpine = sp.spineIndex
                latestOnSpineChanged(sp.spineIndex)
            }
            latestNavigation.onPageWords(sp.wordCount)
            latestNavigation.onChapterPage(sp.pageInChapter, sp.chapterSpreadCount)
        }

        fun prependPreviousWindowAndStepBack() {
            if (windowStartSpine <= 0) {
                latestNavigation.onPreviousItem()
                return
            }
            val oldStart = windowStartSpine
            val myGen = windowGeneration
            val newStart = (oldStart - 6).coerceAtLeast(0)
            scope.launch {
                val prepended = withContext(paginationDispatcher) {
                    val out = ArrayList<EpubSpread>(48)
                    for (s in newStart until oldStart) {
                        out.addAll(paginateOneSpine(s))
                        yield()
                    }
                    out
                }
                if (prepended.isNotEmpty() && windowGeneration == myGen && windowStartSpine == oldStart) {
                    val landIndex = prepended.lastIndex
                    windowStartSpine = newStart
                    deckSpreads = prepended + deckSpreads
                    onSpreadSelected(landIndex)
                }
            }
        }

        fun handleLinkClick(rawHref: String) {
            if (rawHref.startsWith("http://", true) || rawHref.startsWith("https://", true) || rawHref.startsWith("mailto:", true)) {
                runCatching {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(rawHref)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                }
                return
            }
            val targetPath = decodeEpubPathSafe(rawHref.substringBefore('#').trimStart('/'))
            val targetFrag = rawHref.substringAfter('#', "").takeIf { it.isNotBlank() }
            val matchedSpine = spine.indexOfFirst { item ->
                val clean = decodeEpubPathSafe(item.href.trimStart('/'))
                clean == targetPath || clean.equals(targetPath, ignoreCase = true) ||
                    clean.endsWith("/$targetPath", ignoreCase = true)
            }
            if (matchedSpine >= 0) {
                pendingAnchorJump = matchedSpine to targetFrag
            }
        }

        fun handleSurfaceTap(tapOffset: Offset) {
            if (activeSelection != null || openBubble != null) {
                activeSelection = null
                openBubble = null
                return
            }
            if (isCenterTapZone(tapOffset.x, tapOffset.y, totalW, totalH, isVerticalScroll = isScrollMode)) {
                latestToggleChrome?.invoke()
            } else if (!isScrollMode && latestTapToTurn) {
                val side = tapZoneOf(tapOffset.x, totalW)
                if (side != 0) pageTurnController?.turn(side)
            }
        }

        val latestHandleSurfaceTap by rememberUpdatedState<(Offset) -> Unit> { pos -> handleSurfaceTap(pos) }
        val latestDeckSpreads by rememberUpdatedState(deckSpreads)

        // Dismiss open selection or note bubble whenever pagination reflows or the page turns.
        LaunchedEffect(currentFlatIndex, paginationKey) {
            activeSelection = null
            openBubble = null
        }

        if (!isInitialReady || deckSpreads.isEmpty()) {
            Box(Modifier.fillMaxSize().background(PaperColors.ReadingPage), contentAlignment = Alignment.Center) {
                PaperLoadingIndicator()
            }
            return@BoxWithConstraints
        }

        val safeIndex = currentFlatIndex.coerceIn(0, deckSpreads.lastIndex)
        val atBookStart = safeIndex == 0 && windowStartSpine == 0
        val atBookEnd = safeIndex == deckSpreads.lastIndex && windowEndSpine >= spineCount - 1

        val highlightsEnabled = highlightController != null
        val visibleBlocksProvider: () -> List<RenderedTextBlock> = {
            val viewW = totalW.toFloat()
            val viewH = totalH.toFloat()
            renderedBlocks.values.filter { b ->
                val r = b.boundsInContainer
                r.right > 0f && r.left < viewW && r.bottom > 0f && r.top < viewH
            }
        }
        val onRegisterBlock: (RenderedTextBlock) -> Unit = { b -> renderedBlocks[b.key] = b }
        val onUnregisterBlock: (BlockSlotKey) -> Unit = { key -> renderedBlocks.remove(key) }
        val onHighlightTap: (EpubHighlight, Rect) -> Unit = { h, rect ->
            activeSelection = null
            openBubble = OpenHighlightBubble(highlightId = h.id, anchorRect = rect)
        }
        val onSelectionChange: (SpreadSelection?) -> Unit = { sel ->
            if (sel != null) openBubble = null
            activeSelection = sel
        }

        when {
            // --- MODE 1: CONTINUOUS VERTICAL SCROLL ---
            isScrollMode -> {
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeIndex)

                LaunchedEffect(listState) {
                    snapshotFlow { listState.firstVisibleItemIndex }
                        .distinctUntilChanged()
                        .collect { idx ->
                            val currentDeck = latestDeckSpreads
                            if (idx in currentDeck.indices && idx != currentFlatIndex) {
                                onSpreadSelected(idx)
                            }
                        }
                }

                // Sync programmatic jumps (TOC / scrubber)
                LaunchedEffect(safeIndex) {
                    if (listState.firstVisibleItemIndex != safeIndex && !listState.isScrollInProgress) {
                        listState.scrollToItem(safeIndex)
                    }
                }

                BoundaryNavigationContainer(
                    isAtFirstPage = atBookStart && !listState.canScrollBackward,
                    isAtLastPage = atBookEnd && !listState.canScrollForward,
                    enabled = !lockPagingForHighlights,
                    previousTitle = if (windowStartSpine > 0) "Chapter $windowStartSpine" else navigation.previousItemTitle,
                    nextTitle = navigation.nextItemTitle,
                    onNavigatePrevious = { prependPreviousWindowAndStepBack() },
                    onNavigateNext = { latestNavigation.onNextItem() },
                    onTurn = rememberListTurner(listState),
                    handleTapZones = false,
                    announceChapterSwitches = atBookStart || atBookEnd
                ) {
                    val scrollStartPad = maxOf(0.dp, with(density) { scrollCutoutInsets.left.toDp() })
                    val scrollTopPad = maxOf(vertMarginDp, with(density) { scrollCutoutInsets.top.toDp() })
                    val scrollEndPad = maxOf(0.dp, with(density) { scrollCutoutInsets.right.toDp() })
                    val scrollBottomPad = maxOf(vertMarginDp, with(density) { scrollCutoutInsets.bottom.toDp() })
                    LazyColumn(
                        state = listState,
                        userScrollEnabled = !lockPagingForHighlights,
                        contentPadding = PaddingValues(
                            start = scrollStartPad,
                            top = scrollTopPad,
                            end = scrollEndPad,
                            bottom = scrollBottomPad
                        ),
                        modifier = Modifier
                            .fillMaxSize()
                            .background(PaperColors.ReadingPage)
                            .pointerInput(Unit) {
                                detectTapGestures(onTap = { pos -> latestHandleSurfaceTap(pos) })
                            }
                    ) {
                        itemsIndexed(deckSpreads, key = { idx, sp -> "${sp.spineIndex}:${sp.pageInChapter}:$idx" }) { _, sp ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = outerHorizMarginDp,
                                        vertical = if (sp.pageInChapter == 0) 6.dp else 0.dp
                                    ),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (layout.maxSingleColumnWidthDp > 0) {
                                                Modifier.widthIn(max = layout.maxSingleColumnWidthDp.dp)
                                            } else {
                                                Modifier
                                            }
                                        )
                                ) {
                                    EpubSinglePageContent(
                                        page = sp.left,
                                        memoryCache = memoryCache,
                                        isScrollMode = true,
                                        containerOriginProvider = { containerOrigin },
                                        highlightsEnabled = highlightsEnabled,
                                        chapterHighlights = highlightsBySpine[sp.left.spineIndex].orEmpty(),
                                        activeSelection = activeSelection,
                                        hasHighlightUiOpen = hasHighlightUiOpen,
                                        isDark = palette.isDark,
                                        visibleBlocksProvider = visibleBlocksProvider,
                                        onRegisterBlock = onRegisterBlock,
                                        onUnregisterBlock = onUnregisterBlock,
                                        onLinkClick = { handleLinkClick(it) },
                                        onHighlightTap = onHighlightTap,
                                        onSelectionChange = onSelectionChange,
                                        onLongPressHaptic = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                                        onMoveHaptic = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                                        onBackgroundTap = { latestHandleSurfaceTap(it) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    sp.right?.let { rightPage ->
                                        EpubSinglePageContent(
                                            page = rightPage,
                                            memoryCache = memoryCache,
                                            isScrollMode = true,
                                            containerOriginProvider = { containerOrigin },
                                            highlightsEnabled = highlightsEnabled,
                                            chapterHighlights = highlightsBySpine[rightPage.spineIndex].orEmpty(),
                                            activeSelection = activeSelection,
                                            hasHighlightUiOpen = hasHighlightUiOpen,
                                            isDark = palette.isDark,
                                            visibleBlocksProvider = visibleBlocksProvider,
                                            onRegisterBlock = onRegisterBlock,
                                            onUnregisterBlock = onUnregisterBlock,
                                            onLinkClick = { handleLinkClick(it) },
                                            onHighlightTap = onHighlightTap,
                                            onSelectionChange = onSelectionChange,
                                            onLongPressHaptic = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                                            onMoveHaptic = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                                            onBackgroundTap = { latestHandleSurfaceTap(it) },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // --- MODE 2: PHYSICAL 3D PAGE FLIP (BookFlipStage — locked 120fps, zero fast-swipe glitches!) ---
            layout.pageFlipAnimation -> {
                BoundaryNavigationContainer(
                    isAtFirstPage = atBookStart,
                    isAtLastPage = atBookEnd,
                    enabled = !lockPagingForHighlights,
                    previousTitle = if (windowStartSpine > 0) "Chapter $windowStartSpine" else navigation.previousItemTitle,
                    nextTitle = navigation.nextItemTitle,
                    onNavigatePrevious = { prependPreviousWindowAndStepBack() },
                    onNavigateNext = { latestNavigation.onNextItem() },
                    onTurn = { delta -> flipController.turn(delta) },
                    handleTapZones = false,
                    announceChapterSwitches = atBookStart || atBookEnd,
                    sidewaysPull = SidewaysPull.LEFT_TO_RIGHT
                ) {
                    BookFlipStage(
                        currentIndex = safeIndex,
                        itemCount = deckSpreads.size,
                        isSpread = twoColumns,
                        isRtl = false,
                        bgColor = PaperColors.ReadingPage,
                        dragEnabled = options.swipeToTurn && !lockPagingForHighlights,
                        controller = flipController,
                        onIndexCommitted = { nextIdx -> onSpreadSelected(nextIdx) },
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTapGestures(onTap = { pos -> latestHandleSurfaceTap(pos) })
                            }
                    ) { spreadIdx ->
                        val sp = deckSpreads.getOrNull(spreadIdx)
                        if (sp != null) {
                            EpubSpreadContent(
                                spread = sp,
                                twoColumns = twoColumns,
                                outerHorizMarginDp = outerHorizMarginDp,
                                vertMarginDp = vertMarginDp,
                                centerGutterDp = centerGutterDp,
                                maxSingleColumnWidthDp = layout.maxSingleColumnWidthDp,
                                memoryCache = memoryCache,
                                containerOriginProvider = { containerOrigin },
                                highlightsEnabled = highlightsEnabled,
                                chapterHighlights = highlightsBySpine[sp.spineIndex].orEmpty(),
                                activeSelection = activeSelection,
                                hasHighlightUiOpen = hasHighlightUiOpen,
                                isDark = palette.isDark,
                                visibleBlocksProvider = visibleBlocksProvider,
                                onRegisterBlock = onRegisterBlock,
                                onUnregisterBlock = onUnregisterBlock,
                                onLinkClick = { handleLinkClick(it) },
                                onHighlightTap = onHighlightTap,
                                onSelectionChange = onSelectionChange,
                                onLongPressHaptic = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                                onMoveHaptic = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                                onBackgroundTap = { latestHandleSurfaceTap(it) }
                            )
                        } else {
                            Box(Modifier.fillMaxSize().background(PaperColors.ReadingPage))
                        }
                    }
                }
            }

            // --- MODE 3: HORIZONTAL SWIPE (HorizontalPager with 2-spread lookahead) ---
            else -> {
                val pagerState = rememberPagerState(
                    initialPage = safeIndex,
                    pageCount = { deckSpreads.size }
                )

                LaunchedEffect(pagerState) {
                    snapshotFlow { pagerState.currentPage }
                        .distinctUntilChanged()
                        .collect { idx ->
                            val currentDeck = latestDeckSpreads
                            if (idx in currentDeck.indices && idx != currentFlatIndex) {
                                onSpreadSelected(idx)
                            }
                        }
                }

                LaunchedEffect(safeIndex, deckSpreads.size) {
                    if (pagerState.currentPage != safeIndex && !pagerState.isScrollInProgress) {
                        pagerState.scrollToPage(safeIndex.coerceIn(0, (deckSpreads.size - 1).coerceAtLeast(0)))
                    }
                }

                BoundaryNavigationContainer(
                    isAtFirstPage = atBookStart,
                    isAtLastPage = atBookEnd,
                    enabled = !lockPagingForHighlights,
                    previousTitle = if (windowStartSpine > 0) "Chapter $windowStartSpine" else navigation.previousItemTitle,
                    nextTitle = navigation.nextItemTitle,
                    onNavigatePrevious = { prependPreviousWindowAndStepBack() },
                    onNavigateNext = { latestNavigation.onNextItem() },
                    onTurn = rememberPagerTurner(pagerState),
                    handleTapZones = false,
                    announceChapterSwitches = atBookStart || atBookEnd,
                    sidewaysPull = SidewaysPull.LEFT_TO_RIGHT
                ) {
                    HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = options.swipeToTurn && !lockPagingForHighlights,
                        beyondViewportPageCount = 2,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(PaperColors.ReadingPage)
                            .pointerInput(Unit) {
                                detectTapGestures(onTap = { pos -> latestHandleSurfaceTap(pos) })
                            }
                    ) { spreadIdx ->
                        val sp = deckSpreads.getOrNull(spreadIdx)
                        if (sp != null) {
                            EpubSpreadContent(
                                spread = sp,
                                twoColumns = twoColumns,
                                outerHorizMarginDp = outerHorizMarginDp,
                                vertMarginDp = vertMarginDp,
                                centerGutterDp = centerGutterDp,
                                maxSingleColumnWidthDp = layout.maxSingleColumnWidthDp,
                                memoryCache = memoryCache,
                                containerOriginProvider = { containerOrigin },
                                highlightsEnabled = highlightsEnabled,
                                chapterHighlights = highlightsBySpine[sp.spineIndex].orEmpty(),
                                activeSelection = activeSelection,
                                hasHighlightUiOpen = hasHighlightUiOpen,
                                isDark = palette.isDark,
                                visibleBlocksProvider = visibleBlocksProvider,
                                onRegisterBlock = onRegisterBlock,
                                onUnregisterBlock = onUnregisterBlock,
                                onLinkClick = { handleLinkClick(it) },
                                onHighlightTap = onHighlightTap,
                                onSelectionChange = onSelectionChange,
                                onLongPressHaptic = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                                onMoveHaptic = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                                onBackgroundTap = { latestHandleSurfaceTap(it) }
                            )
                        } else {
                            Box(Modifier.fillMaxSize().background(PaperColors.ReadingPage))
                        }
                    }
                }
            }
        }

        // Floating selection handles + text-bubble notes overlay across all 3 reading modes.
        if (highlightsEnabled) {
            EpubHighlightOverlay(
                selection = activeSelection,
                openBubble = openBubble,
                highlights = highlightsList,
                renderedBlocks = renderedBlocks,
                visibleBlocksProvider = visibleBlocksProvider,
                isDark = palette.isDark,
                onUpdateSelection = { activeSelection = it },
                onUpdateBubble = { openBubble = it },
                onSaveNewHighlight = { sel, note ->
                    val ctrl = latestHighlightController ?: return@EpubHighlightOverlay
                    val startBlock = sel.start.key.blockIndex
                    val startGlobal = sel.start.key.startOffset + sel.start.localOffset
                    val endBlock = sel.end.key.blockIndex
                    val endGlobal = sel.end.key.startOffset + sel.end.localOffset + 1
                    val excerpt = sel.extractSelectedText(renderedBlocks.values)
                    ctrl.onAddHighlight(
                        sel.spineIndex,
                        startBlock,
                        startGlobal,
                        endBlock,
                        endGlobal,
                        excerpt,
                        note,
                        sel.color
                    )
                },
                onSaveNote = { id, note -> latestHighlightController?.onUpdateNote(id, note) },
                onChangeColor = { id, color -> latestHighlightController?.onUpdateColor(id, color) },
                onDeleteHighlight = { id -> latestHighlightController?.onDeleteHighlight(id) }
            )
        }
    }
}

@Composable
private fun EpubSpreadContent(
    spread: EpubSpread,
    twoColumns: Boolean,
    outerHorizMarginDp: Dp,
    vertMarginDp: Dp,
    centerGutterDp: Dp,
    maxSingleColumnWidthDp: Int,
    memoryCache: EpubMemoryCache,
    containerOriginProvider: () -> Offset,
    highlightsEnabled: Boolean,
    chapterHighlights: List<EpubHighlight>,
    activeSelection: SpreadSelection?,
    hasHighlightUiOpen: Boolean,
    isDark: Boolean,
    visibleBlocksProvider: () -> List<RenderedTextBlock>,
    onRegisterBlock: (RenderedTextBlock) -> Unit,
    onUnregisterBlock: (BlockSlotKey) -> Unit,
    onLinkClick: (String) -> Unit,
    onHighlightTap: (EpubHighlight, Rect) -> Unit,
    onSelectionChange: (SpreadSelection?) -> Unit,
    onLongPressHaptic: () -> Unit,
    onMoveHaptic: () -> Unit,
    onBackgroundTap: (Offset) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PaperColors.ReadingPage)
    ) {
        when {
            twoColumns && spread.isSingleCentered -> {
                // Single-page cover, color insert, or standalone TOC/copyright: centered cleanly!
                val isFullImage = spread.left is EpubPage.FullImage
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            horizontal = if (isFullImage) 16.dp else outerHorizMarginDp,
                            vertical = if (isFullImage) 12.dp else vertMarginDp
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .then(if (isFullImage) Modifier.fillMaxWidth() else Modifier.widthIn(max = 460.dp))
                    ) {
                        EpubSinglePageContent(
                            page = spread.left,
                            memoryCache = memoryCache,
                            isScrollMode = false,
                            containerOriginProvider = containerOriginProvider,
                            highlightsEnabled = highlightsEnabled,
                            chapterHighlights = chapterHighlights,
                            activeSelection = activeSelection,
                            hasHighlightUiOpen = hasHighlightUiOpen,
                            isDark = isDark,
                            visibleBlocksProvider = visibleBlocksProvider,
                            onRegisterBlock = onRegisterBlock,
                            onUnregisterBlock = onUnregisterBlock,
                            onLinkClick = onLinkClick,
                            onHighlightTap = onHighlightTap,
                            onSelectionChange = onSelectionChange,
                            onLongPressHaptic = onLongPressHaptic,
                            onMoveHaptic = onMoveHaptic,
                            onBackgroundTap = onBackgroundTap,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
            twoColumns -> {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = outerHorizMarginDp, vertical = vertMarginDp)
                ) {
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        EpubSinglePageContent(
                            page = spread.left,
                            memoryCache = memoryCache,
                            isScrollMode = false,
                            containerOriginProvider = containerOriginProvider,
                            highlightsEnabled = highlightsEnabled,
                            chapterHighlights = chapterHighlights,
                            activeSelection = activeSelection,
                            hasHighlightUiOpen = hasHighlightUiOpen,
                            isDark = isDark,
                            visibleBlocksProvider = visibleBlocksProvider,
                            onRegisterBlock = onRegisterBlock,
                            onUnregisterBlock = onUnregisterBlock,
                            onLinkClick = onLinkClick,
                            onHighlightTap = onHighlightTap,
                            onSelectionChange = onSelectionChange,
                            onLongPressHaptic = onLongPressHaptic,
                            onMoveHaptic = onMoveHaptic,
                            onBackgroundTap = onBackgroundTap,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Spacer(Modifier.width(centerGutterDp))
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        spread.right?.let { rightPage ->
                            EpubSinglePageContent(
                                page = rightPage,
                                memoryCache = memoryCache,
                                isScrollMode = false,
                                containerOriginProvider = containerOriginProvider,
                                highlightsEnabled = highlightsEnabled,
                                chapterHighlights = chapterHighlights,
                                activeSelection = activeSelection,
                                hasHighlightUiOpen = hasHighlightUiOpen,
                                isDark = isDark,
                                visibleBlocksProvider = visibleBlocksProvider,
                                onRegisterBlock = onRegisterBlock,
                                onUnregisterBlock = onUnregisterBlock,
                                onLinkClick = onLinkClick,
                                onHighlightTap = onHighlightTap,
                                onSelectionChange = onSelectionChange,
                                onLongPressHaptic = onLongPressHaptic,
                                onMoveHaptic = onMoveHaptic,
                                onBackgroundTap = onBackgroundTap,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
                OpenBookSpineCrease()
            }
            else -> {
                val isFullImage = spread.left is EpubPage.FullImage
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            horizontal = if (isFullImage) 8.dp else outerHorizMarginDp,
                            vertical = if (isFullImage) 8.dp else vertMarginDp
                        ),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (!isFullImage && maxSingleColumnWidthDp > 0) {
                                    Modifier.widthIn(max = maxSingleColumnWidthDp.dp)
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        EpubSinglePageContent(
                            page = spread.left,
                            memoryCache = memoryCache,
                            isScrollMode = false,
                            containerOriginProvider = containerOriginProvider,
                            highlightsEnabled = highlightsEnabled,
                            chapterHighlights = chapterHighlights,
                            activeSelection = activeSelection,
                            hasHighlightUiOpen = hasHighlightUiOpen,
                            isDark = isDark,
                            visibleBlocksProvider = visibleBlocksProvider,
                            onRegisterBlock = onRegisterBlock,
                            onUnregisterBlock = onUnregisterBlock,
                            onLinkClick = onLinkClick,
                            onHighlightTap = onHighlightTap,
                            onSelectionChange = onSelectionChange,
                            onLongPressHaptic = onLongPressHaptic,
                            onMoveHaptic = onMoveHaptic,
                            onBackgroundTap = onBackgroundTap,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EpubSinglePageContent(
    page: EpubPage,
    memoryCache: EpubMemoryCache,
    isScrollMode: Boolean,
    containerOriginProvider: () -> Offset,
    highlightsEnabled: Boolean,
    chapterHighlights: List<EpubHighlight>,
    activeSelection: SpreadSelection?,
    hasHighlightUiOpen: Boolean,
    isDark: Boolean,
    visibleBlocksProvider: () -> List<RenderedTextBlock>,
    onRegisterBlock: (RenderedTextBlock) -> Unit,
    onUnregisterBlock: (BlockSlotKey) -> Unit,
    onLinkClick: (String) -> Unit,
    onHighlightTap: (EpubHighlight, Rect) -> Unit,
    onSelectionChange: (SpreadSelection?) -> Unit,
    onLongPressHaptic: () -> Unit,
    onMoveHaptic: () -> Unit,
    onBackgroundTap: (Offset) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val quoteRuleColor = PaperColors.QuietText.copy(alpha = 0.45f)
    val latestOnLinkClick by rememberUpdatedState(onLinkClick)
    val latestOnHighlightTap by rememberUpdatedState(onHighlightTap)
    val latestOnSelectionChange by rememberUpdatedState(onSelectionChange)
    val latestOnLongPressHaptic by rememberUpdatedState(onLongPressHaptic)
    val latestOnMoveHaptic by rememberUpdatedState(onMoveHaptic)
    val latestOnBackgroundTap by rememberUpdatedState(onBackgroundTap)
    val latestContainerOriginProvider by rememberUpdatedState(containerOriginProvider)
    val latestVisibleBlocksProvider by rememberUpdatedState(visibleBlocksProvider)
    val latestHasHighlightUiOpen by rememberUpdatedState(hasHighlightUiOpen)
    val latestActiveSelection by rememberUpdatedState(activeSelection)

    when (page) {
        is EpubPage.FullImage -> {
            EpubDecodedImage(
                href = page.archiveHref,
                memoryCache = memoryCache,
                contentDescription = page.caption.ifBlank { "Illustration" },
                modifier = modifier
                    .then(if (isScrollMode) Modifier.height(520.dp) else Modifier.fillMaxSize())
            )
        }
        is EpubPage.Composed -> {
            Column(modifier = modifier) {
                Column(
                    modifier = if (isScrollMode) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth()
                ) {
                    for (item in page.items) {
                        when (item) {
                            is EpubPageItem.BreakBlock -> {
                                val topDp = with(density) { item.topSpacePx.toDp() }
                                val botDp = with(density) { item.bottomSpacePx.toDp() }
                                Text(
                                    text = item.symbol,
                                    fontFamily = PaperFonts.Literary,
                                    fontSize = 14.sp,
                                    color = PaperColors.QuietText,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = topDp, bottom = botDp)
                                )
                            }
                            is EpubPageItem.ImageBlock -> {
                                val topDp = with(density) { item.topSpacePx.toDp() }
                                val botDp = with(density) { item.bottomSpacePx.toDp() }
                                val hDp = with(density) { item.heightPx.toDp() }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = topDp, bottom = botDp)
                                        .height(hDp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    EpubDecodedImage(
                                        href = item.archiveHref,
                                        memoryCache = memoryCache,
                                        contentDescription = "Book illustration",
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                            is EpubPageItem.TextBlock -> {
                                EpubTextBlockItem(
                                    item = item,
                                    spineIndex = page.spineIndex,
                                    quoteRuleColor = quoteRuleColor,
                                    highlightsEnabled = highlightsEnabled,
                                    chapterHighlights = chapterHighlights,
                                    activeSelection = activeSelection,
                                    isDark = isDark,
                                    onRegisterBlock = onRegisterBlock,
                                    onUnregisterBlock = onUnregisterBlock,
                                    latestContainerOriginProvider = { latestContainerOriginProvider },
                                    latestVisibleBlocksProvider = { latestVisibleBlocksProvider },
                                    latestHasHighlightUiOpen = { latestHasHighlightUiOpen },
                                    latestActiveSelection = { latestActiveSelection },
                                    latestOnLinkClick = { latestOnLinkClick },
                                    latestOnHighlightTap = { latestOnHighlightTap },
                                    latestOnSelectionChange = { latestOnSelectionChange },
                                    latestOnLongPressHaptic = { latestOnLongPressHaptic },
                                    latestOnMoveHaptic = { latestOnMoveHaptic },
                                    latestOnBackgroundTap = { latestOnBackgroundTap },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            is EpubPageItem.SplitLineBlock -> {
                                val topDp = with(density) { item.topSpacePx.toDp() }
                                val botDp = with(density) { item.bottomSpacePx.toDp() }
                                val leftW = with(density) { item.leftWidthPx.toDp() }
                                val gapW = with(density) { item.gapPx.toDp() }
                                val rightW = with(density) { item.rightWidthPx.toDp() }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = topDp, bottom = botDp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Box(modifier = Modifier.width(leftW)) {
                                        item.left?.let { leftBlock ->
                                            EpubTextBlockItem(
                                                item = leftBlock,
                                                spineIndex = page.spineIndex,
                                                quoteRuleColor = quoteRuleColor,
                                                highlightsEnabled = highlightsEnabled,
                                                chapterHighlights = chapterHighlights,
                                                activeSelection = activeSelection,
                                                isDark = isDark,
                                                onRegisterBlock = onRegisterBlock,
                                                onUnregisterBlock = onUnregisterBlock,
                                                latestContainerOriginProvider = { latestContainerOriginProvider },
                                                latestVisibleBlocksProvider = { latestVisibleBlocksProvider },
                                                latestHasHighlightUiOpen = { latestHasHighlightUiOpen },
                                                latestActiveSelection = { latestActiveSelection },
                                                latestOnLinkClick = { latestOnLinkClick },
                                                latestOnHighlightTap = { latestOnHighlightTap },
                                                latestOnSelectionChange = { latestOnSelectionChange },
                                                latestOnLongPressHaptic = { latestOnLongPressHaptic },
                                                latestOnMoveHaptic = { latestOnMoveHaptic },
                                                latestOnBackgroundTap = { latestOnBackgroundTap },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(gapW))
                                    Box(modifier = Modifier.width(rightW)) {
                                        item.right?.let { rightBlock ->
                                            EpubTextBlockItem(
                                                item = rightBlock,
                                                spineIndex = page.spineIndex,
                                                quoteRuleColor = quoteRuleColor,
                                                highlightsEnabled = highlightsEnabled,
                                                chapterHighlights = chapterHighlights,
                                                activeSelection = activeSelection,
                                                isDark = isDark,
                                                onRegisterBlock = onRegisterBlock,
                                                onUnregisterBlock = onUnregisterBlock,
                                                latestContainerOriginProvider = { latestContainerOriginProvider },
                                                latestVisibleBlocksProvider = { latestVisibleBlocksProvider },
                                                latestHasHighlightUiOpen = { latestHasHighlightUiOpen },
                                                latestActiveSelection = { latestActiveSelection },
                                                latestOnLinkClick = { latestOnLinkClick },
                                                latestOnHighlightTap = { latestOnHighlightTap },
                                                latestOnSelectionChange = { latestOnSelectionChange },
                                                latestOnLongPressHaptic = { latestOnLongPressHaptic },
                                                latestOnMoveHaptic = { latestOnMoveHaptic },
                                                latestOnBackgroundTap = { latestOnBackgroundTap },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Subtle literary running footer matching printed books (omitted on Scroll & empty pages).
                if (!isScrollMode && page.chapterPageCount > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(26.dp)
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = page.chapterTitle.orEmpty(),
                            fontFamily = PaperFonts.Literary,
                            fontStyle = FontStyle.Italic,
                            fontSize = 11.sp,
                            color = PaperColors.QuietText.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "${page.pageInChapter + 1}",
                            fontFamily = PaperFonts.Literary,
                            fontSize = 11.sp,
                            color = PaperColors.QuietText.copy(alpha = 0.78f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EpubTextBlockItem(
    item: EpubPageItem.TextBlock,
    spineIndex: Int,
    quoteRuleColor: Color,
    highlightsEnabled: Boolean,
    chapterHighlights: List<EpubHighlight>,
    activeSelection: SpreadSelection?,
    isDark: Boolean,
    onRegisterBlock: (RenderedTextBlock) -> Unit,
    onUnregisterBlock: (BlockSlotKey) -> Unit,
    latestContainerOriginProvider: () -> (() -> Offset),
    latestVisibleBlocksProvider: () -> (() -> List<RenderedTextBlock>),
    latestHasHighlightUiOpen: () -> Boolean,
    latestActiveSelection: () -> SpreadSelection?,
    latestOnLinkClick: () -> ((String) -> Unit),
    latestOnHighlightTap: () -> ((EpubHighlight, Rect) -> Unit),
    latestOnSelectionChange: () -> ((SpreadSelection?) -> Unit),
    latestOnLongPressHaptic: () -> (() -> Unit),
    latestOnMoveHaptic: () -> (() -> Unit),
    latestOnBackgroundTap: () -> ((Offset) -> Unit),
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val topDp = with(density) { item.topSpacePx.toDp() }
    val botDp = with(density) { item.bottomSpacePx.toDp() }
    val startInsetDp = with(density) { item.startInsetPx.toDp() }
    val endInsetDp = with(density) { item.endInsetPx.toDp() }
    val slotKey = remember(spineIndex, item.blockIndex, item.startOffset) {
        BlockSlotKey(spineIndex, item.blockIndex, item.startOffset)
    }
    val hasLinks = remember(item.text) {
        item.text.getStringAnnotations(EPUB_LINK_TAG, 0, item.text.length).isNotEmpty()
    }
    val latestChapterHighlights by rememberUpdatedState(chapterHighlights)
    val activeLocalRange = if (activeSelection != null && item.blockIndex >= 0) {
        EpubHighlightLogic.localRangeForSelection(
            selStart = activeSelection.start,
            selEnd = activeSelection.end,
            key = slotKey,
            sliceLength = item.text.length
        )
    } else null
    val activeColor = (activeSelection?.color ?: HighlightColor.AMBER).fillFor(isDark)
    val displayText = remember(
        item.text,
        spineIndex,
        item.blockIndex,
        item.startOffset,
        chapterHighlights,
        activeLocalRange,
        activeColor,
        isDark
    ) {
        if (!highlightsEnabled || item.blockIndex < 0) {
            item.text
        } else {
            EpubHighlightLogic.applyHighlightSpans(
                base = item.text,
                spineIndex = spineIndex,
                blockIndex = item.blockIndex,
                blockStartOffset = item.startOffset,
                chapterHighlights = chapterHighlights,
                activeLocalRange = activeLocalRange,
                activeColor = activeColor,
                isDark = isDark
            )
        }
    }

    var layoutResult by remember(item.text) { mutableStateOf<TextLayoutResult?>(null) }
    var blockOrigin by remember(item.text) { mutableStateOf(Offset.Zero) }
    val interactive = hasLinks || (highlightsEnabled && item.blockIndex >= 0)

    if (highlightsEnabled && item.blockIndex >= 0) {
        DisposableEffect(slotKey) {
            onDispose { onUnregisterBlock(slotKey) }
        }
        LaunchedEffect(slotKey, layoutResult, blockOrigin, item.text.text) {
            val lr = layoutResult ?: return@LaunchedEffect
            val originInContainer = blockOrigin - latestContainerOriginProvider()()
            val bounds = Rect(
                left = originInContainer.x,
                top = originInContainer.y,
                right = originInContainer.x + lr.size.width.toFloat(),
                bottom = originInContainer.y + lr.size.height.toFloat()
            )
            onRegisterBlock(
                RenderedTextBlock(
                    key = slotKey,
                    text = item.text.text,
                    layoutResult = lr,
                    originInContainer = originInContainer,
                    boundsInContainer = bounds
                )
            )
        }
    }

    val blockMod = modifier
        .padding(start = startInsetDp, top = topDp, end = endInsetDp, bottom = botDp)
        .then(
            if (item.isQuote) {
                Modifier
                    .drawBehind {
                        val strokeW = 2.dp.toPx()
                        drawLine(
                            color = quoteRuleColor,
                            start = Offset(4.dp.toPx(), 2.dp.toPx()),
                            end = Offset(4.dp.toPx(), size.height - 2.dp.toPx()),
                            strokeWidth = strokeW
                        )
                    }
                    .padding(start = 18.dp, end = 10.dp)
            } else {
                Modifier
            }
        )
        .then(
            if (interactive) {
                Modifier
                    .onGloballyPositioned { coords ->
                        val newOrigin = coords.positionInRoot()
                        blockOrigin = newOrigin
                        val lr = layoutResult
                        if (highlightsEnabled && item.blockIndex >= 0 && lr != null) {
                            val originInContainer = newOrigin - latestContainerOriginProvider()()
                            val bounds = Rect(
                                left = originInContainer.x,
                                top = originInContainer.y,
                                right = originInContainer.x + lr.size.width.toFloat(),
                                bottom = originInContainer.y + lr.size.height.toFloat()
                            )
                            onRegisterBlock(
                                RenderedTextBlock(
                                    key = slotKey,
                                    text = item.text.text,
                                    layoutResult = lr,
                                    originInContainer = originInContainer,
                                    boundsInContainer = bounds
                                )
                            )
                        }
                    }
                    .pointerInput(item.text, spineIndex, item.blockIndex, item.startOffset, highlightsEnabled) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val longPressMs = viewConfiguration.longPressTimeoutMillis
                            val slop = viewConfiguration.touchSlop
                            var movedPastSlop = false
                            var upChange: androidx.compose.ui.input.pointer.PointerInputChange? = null

                            val timedOut = withTimeoutOrNull(longPressMs) {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        upChange = change
                                        break
                                    }
                                    if ((change.position - down.position).getDistance() > slop) {
                                        movedPastSlop = true
                                        break
                                    }
                                }
                                false
                            } == null

                            if (timedOut && highlightsEnabled && item.blockIndex >= 0) {
                                val lr = layoutResult
                                if (lr != null && item.text.isNotEmpty()) {
                                    val off = EpubHighlightLogic.charOffsetAt(lr, down.position)
                                    val anchorWord = EpubHighlightLogic.selectionWordRangeAt(item.text.text, off)
                                    if (anchorWord != null) {
                                        val anchorStart = TextPoint(slotKey, anchorWord.first)
                                        val anchorEnd = TextPoint(slotKey, anchorWord.last)
                                        val initialColor = latestActiveSelection()?.color ?: HighlightColor.AMBER
                                        latestOnLongPressHaptic()()
                                        var currentSel = SpreadSelection(
                                            spineIndex = spineIndex,
                                            start = anchorStart,
                                            end = anchorEnd,
                                            color = initialColor,
                                            isDragging = true
                                        )
                                        latestOnSelectionChange()(currentSel)
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) {
                                                change.consume()
                                                latestOnSelectionChange()(currentSel.copy(isDragging = false))
                                                break
                                            }
                                            change.consume()
                                            // Convert finger position to container coordinates so dragging
                                            // seamlessly crosses lines, camera cutouts, paragraphs, and 2-column spreads!
                                            val fingerInContainer =
                                                (blockOrigin - latestContainerOriginProvider()()) + change.position
                                            val hit = EpubHighlightLogic.hitTestSpread(
                                                posInContainer = fingerInContainer,
                                                blocks = latestVisibleBlocksProvider()(),
                                                allowedSpineIndex = spineIndex
                                            ) ?: continue
                                            val dragStart = TextPoint(hit.block.key, hit.wordRange.first)
                                            val dragEnd = TextPoint(hit.block.key, hit.wordRange.last)
                                            val newStart = minOf(anchorStart, dragStart)
                                            val newEnd = maxOf(anchorEnd, dragEnd)
                                            if (newStart != currentSel.start || newEnd != currentSel.end) {
                                                latestOnMoveHaptic()()
                                                currentSel = currentSel.copy(start = newStart, end = newEnd)
                                                latestOnSelectionChange()(currentSel)
                                            }
                                        }
                                    }
                                }
                            } else {
                                val up = upChange
                                if (up != null && !movedPastSlop) {
                                    val tapPos = up.position
                                    up.consume()
                                    val originInContainer = blockOrigin - latestContainerOriginProvider()()
                                    if (latestHasHighlightUiOpen()) {
                                        latestOnBackgroundTap()(originInContainer + tapPos)
                                    } else {
                                        val lr = layoutResult
                                        val off = lr?.let { EpubHighlightLogic.charOffsetAt(it, tapPos) }
                                        val hitLink = if (off != null && hasLinks) {
                                            item.text.getStringAnnotations(EPUB_LINK_TAG, off, off)
                                                .firstOrNull()?.item
                                        } else null
                                        val hitHighlight = if (off != null && hitLink == null && highlightsEnabled) {
                                            EpubHighlightLogic.highlightAtOffset(
                                                spineIndex = spineIndex,
                                                blockIndex = item.blockIndex,
                                                blockStartOffset = item.startOffset,
                                                sliceLength = item.text.length,
                                                localOffset = off,
                                                chapterHighlights = latestChapterHighlights
                                            )
                                        } else null
                                        when {
                                            hitLink != null -> latestOnLinkClick()(hitLink)
                                            hitHighlight != null && lr != null -> {
                                                val r = EpubHighlightLogic.localRangeOfHighlight(
                                                    highlight = hitHighlight,
                                                    spineIndex = spineIndex,
                                                    blockIndex = item.blockIndex,
                                                    blockStartOffset = item.startOffset,
                                                    sliceLength = item.text.length
                                                )
                                                val rect = if (r != null) {
                                                    rangeBoundsInContainer(lr, r, originInContainer)
                                                } else {
                                                    val p = originInContainer + tapPos
                                                    Rect(p.x - 10f, p.y - 10f, p.x + 10f, p.y + 10f)
                                                }
                                                latestOnHighlightTap()(hitHighlight, rect)
                                            }
                                            else -> latestOnBackgroundTap()(originInContainer + tapPos)
                                        }
                                    }
                                }
                            }
                        }
                    }
            } else {
                Modifier
            }
        )

    Text(
        text = displayText,
        style = item.style,
        onTextLayout = { layoutResult = it },
        modifier = blockMod
    )
}

@Composable
private fun EpubDecodedImage(
    href: String,
    memoryCache: EpubMemoryCache,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(href, memoryCache) { mutableStateOf(memoryCache.cachedBitmap(href)) }
    LaunchedEffect(href, memoryCache) {
        if (bitmap == null || bitmap?.isRecycled == true) {
            bitmap = memoryCache.loadBitmap(href)
        }
    }
    val bmp = bitmap?.takeIf { !it.isRecycled }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            PaperLoadingIndicator()
        }
    }
}

private fun resolveFlatIndexForSpine(
    spreads: List<EpubSpread>,
    targetSpine: Int,
    fraction: Float,
    anchorId: String? = null
): Int {
    if (spreads.isEmpty()) return 0
    if (!anchorId.isNullOrBlank()) {
        val anchorMatch = spreads.indexOfFirst { it.spineIndex == targetSpine && anchorId in it.anchors }
        if (anchorMatch >= 0) return anchorMatch
    }
    val first = spreads.indexOfFirst { it.spineIndex == targetSpine }
    if (first < 0) {
        // Nearest chapter fallback
        val nearest = spreads.indexOfLast { it.spineIndex <= targetSpine }
        return nearest.coerceIn(0, spreads.lastIndex)
    }
    val last = spreads.indexOfLast { it.spineIndex == targetSpine }.coerceAtLeast(first)
    val count = last - first + 1
    val offset = (fraction.coerceIn(0f, 1f) * (count - 1)).roundToInt()
    return (first + offset).coerceIn(first, last)
}

private fun decodeEpubPathSafe(path: String): String =
    runCatching { URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)
