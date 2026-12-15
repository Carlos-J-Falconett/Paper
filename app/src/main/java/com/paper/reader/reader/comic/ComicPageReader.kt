package com.paper.reader.reader.comic

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.model.CoverPageMode
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.core.model.PageFit
import com.paper.reader.core.model.PageLayout
import com.paper.reader.core.ui.PaperLoadingIndicator
import com.paper.reader.core.ui.LocalFoldState
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperPalettes
import com.paper.reader.reader.common.BookFlipController
import com.paper.reader.reader.common.BookFlipStage
import com.paper.reader.reader.common.BoundaryNavigationContainer
import com.paper.reader.reader.common.FilteredPageSource
import com.paper.reader.reader.common.LocalPageShownReporter
import com.paper.reader.reader.common.LocalTwoPageReporter
import com.paper.reader.reader.common.LocalVisiblePagesReporter
import com.paper.reader.reader.common.SidewaysPull
import com.paper.reader.reader.common.FocusedPage
import com.paper.reader.reader.common.LocalHoldToOpenPage
import com.paper.reader.reader.common.FocusedPageOverlay
import com.paper.reader.reader.common.bitmapFraction
import com.paper.reader.reader.common.fittedFrame
import com.paper.reader.reader.common.fractionIn
import com.paper.reader.reader.common.LocalPageTurnOptions
import com.paper.reader.reader.common.LocalReaderChromeToggle
import com.paper.reader.reader.common.OpenBookSpineCrease
import com.paper.reader.reader.common.SpreadSide
import com.paper.reader.reader.common.Spreads
import com.paper.reader.reader.common.computeLocalHingeFraction
import com.paper.reader.reader.common.isCenterTapZone
import com.paper.reader.reader.common.rememberListTurner
import com.paper.reader.reader.common.rememberPagerTurner
import com.paper.reader.reader.common.ZoomablePageContainer
import com.paper.reader.reader.common.ZoomableVerticalList
import com.paper.reader.reader.common.centeredStripMargin
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Unified PageSource reader for Image sets, CBZ comics, and Streamed server pages
 * (04-reader-implementations.md §§4, 9, 10, 11).
 *
 * - RTL: page 1 starts on the right; swipe right advances (reverseLayout = true).
 * - LTR: ordinary horizontal pager.
 * - Top to Bottom: gapless vertical strip with manifest or 0.7f->decoded aspect ratio,
 *   25% viewport focus reporting, and a pixel-budgeted prefetch/release window.
 * - With [longStripAutoDetect], webtoon/manhwa chapters (pages taller than ~1:2.2) always open
 *   as the continuous strip, whatever the paged direction preference is.
 */
@Composable
fun ComicPageReader(
    pageSource: PageSource,
    initialPage: Int,
    direction: MangaDirection,
    isComicSurround: Boolean,
    previousItemTitle: String?,
    nextItemTitle: String?,
    onPageChanged: (Int) -> Unit,
    onNavigatePreviousItem: () -> Unit,
    onNavigateNextItem: () -> Unit,
    modifier: Modifier = Modifier,
    longStripAutoDetect: Boolean = true,
    onLongStripDetected: (Boolean) -> Unit = {},
    /** The chapter's page layout from the same probe, including webtoons cut into slices. */
    onPageLayoutDetected: (PageLayout) -> Unit = {},
    /** Facing-page spreads (foldable inner screen); the long strip is unaffected. */
    spreads: Boolean = false,
    /** 3D book page-flip animation instead of a flat horizontal slide. */
    pageFlipAnimation: Boolean = false,
    /** Optional color filter (e.g. Dark Grey paper inversion for streamed PDF books). */
    colorFilter: ColorFilter? = null,
    /** Fallback page fit when comic display settings aren't active (e.g. streamed PDF books). */
    defaultPageFit: PageFit = PageFit.FIT,
    /** 0-based original page indices manually flagged by the user to hide from this chapter. */
    userExcludedPages: Set<Int> = emptySet()
) {
    val pageCount = pageSource.pageCount
    if (pageCount <= 0) {
        Box(
            modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "No readable pages found in this item.",
                fontFamily = PaperFonts.Literary,
                color = PaperColors.QuietText
            )
        }
        return
    }

    val clampedInitial = initialPage.coerceIn(0, pageCount - 1)
    val bgColor = if (isComicSurround) PaperColors.ComicSurround else PaperColors.ReadingPage

    // Isolate all pager/list/flip state per PageSource so switching chapters can never inherit the
    // previous chapter's rememberSaveable page or scroll index.
    key(pageSource) {
    // Pages the user flagged are hidden; saved progress stays in original page numbers.
    var currentOriginalPage by remember(pageSource) { mutableIntStateOf(clampedInitial) }
    val activeSource = remember(pageSource, userExcludedPages) {
        if (userExcludedPages.isEmpty()) pageSource else FilteredPageSource(pageSource, userExcludedPages)
    }
    val effectiveInitialPage = (activeSource as? FilteredPageSource)?.visibleIndexFor(currentOriginalPage)
        ?: currentOriginalPage.coerceIn(0, (activeSource.pageCount - 1).coerceAtLeast(0))
    val mappedOnPageChanged: (Int) -> Unit = { visibleIdx ->
        val orig = (activeSource as? FilteredPageSource)?.originalIndex(visibleIdx) ?: visibleIdx
        currentOriginalPage = orig
        onPageChanged(orig)
    }

    // null = still probing; detection only matters when the user isn't already reading vertically.
    var isLongStrip by remember(pageSource) { mutableStateOf<Boolean?>(null) }
    // The widest any reader layout asks for, so the pages checked below are reused as they are.
    val windowWidthPx = LocalWindowInfo.current.containerSize.width.coerceAtLeast(360)
    LaunchedEffect(pageSource) {
        val probeIndices = listOf(clampedInitial, 0, 1, 2, pageCount / 2)
            .filter { it in 0 until pageCount }
            .distinct()
            .take(4)
        val ratios = probeIndices.mapNotNull { idx ->
            try {
                pageSource.probeAspectRatio(idx)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        val detected = StripDecoding.looksLikeLongStrip(ratios)
        isLongStrip = detected
        onLongStripDetected(detected)
        PageLayout.classify(ratios, pageCount)?.let(onPageLayoutDetected)
        if (detected) return@LaunchedEffect
        // A webtoon cut into page-sized slices looks like ordinary pages by shape alone. Looked at
        // after the first page shows, so manga never waits for it; a strip found here switches the
        // reader to scrolling and is remembered for the series.
        val sliced = checkSlicedStrip(pageCount, clampedInitial) { index ->
            pageSource.image(index, windowWidthPx)?.edgeProfiles()
        }
        if (sliced == true) {
            isLongStrip = true
            onLongStripDetected(true)
            onPageLayoutDetected(PageLayout.STRIP)
        }
    }

    val needsDetection = longStripAutoDetect && direction != MangaDirection.TOP_TO_BOTTOM
    val effectiveDirection = when {
        direction == MangaDirection.TOP_TO_BOTTOM -> MangaDirection.TOP_TO_BOTTOM
        longStripAutoDetect && isLongStrip == true -> MangaDirection.TOP_TO_BOTTOM
        else -> direction
    }

    var focusedPage by remember { mutableStateOf<FocusedPage?>(null) }
    // Crop, split, pairing and image adjustments; only comics get them.
    val display = if (isComicSurround) LocalComicDisplay.current else null
    val pageFilter = display.colorFilterOr(colorFilter)
    val gamma = display?.gamma ?: 1f

    CompositionLocalProvider(LocalHoldToOpenPage provides (display?.holdToOpenPage != false)) {
    BubbleMagnifierHost(enabled = display?.magnifyBubbles == true, colorFilter = pageFilter, gamma = gamma) {
    BoxWithConstraints(modifier = modifier.fillMaxSize().background(bgColor)) {
        val screenWidthPx = constraints.maxWidth.coerceAtLeast(360)
        when {
            needsDetection && isLongStrip == null -> {
                PaperLoadingIndicator(modifier = Modifier.align(Alignment.Center))
            }
            effectiveDirection == MangaDirection.TOP_TO_BOTTOM -> {
                key(userExcludedPages) {
                    ContinuousStripReader(
                        pageSource = activeSource,
                        initialPage = effectiveInitialPage,
                        targetWidthPx = screenWidthPx,
                        bgColor = bgColor,
                        previousItemTitle = previousItemTitle,
                        nextItemTitle = nextItemTitle,
                        onPageChanged = mappedOnPageChanged,
                        onOpenFocused = { idx, bmp, at -> focusedPage = FocusedPage(idx, bmp, at) },
                        onNavigatePreviousItem = onNavigatePreviousItem,
                        onNavigateNextItem = onNavigateNextItem,
                        colorFilter = pageFilter,
                        gamma = gamma
                    )
                }
            }
            spreads -> {
                key(userExcludedPages) {
                    SpreadComicReader(
                        pageSource = activeSource,
                        initialPage = effectiveInitialPage,
                        isRtl = effectiveDirection == MangaDirection.RIGHT_TO_LEFT,
                        targetWidthPx = screenWidthPx,
                        bgColor = bgColor,
                        previousItemTitle = previousItemTitle,
                        nextItemTitle = nextItemTitle,
                        onPageChanged = mappedOnPageChanged,
                        onOpenFocused = { idx, bmp, at -> focusedPage = FocusedPage(idx, bmp, at) },
                        onNavigatePreviousItem = onNavigatePreviousItem,
                        onNavigateNextItem = onNavigateNextItem,
                        pageFlipAnimation = pageFlipAnimation,
                        colorFilter = pageFilter,
                        showSpineCrease = !isComicSurround,
                        coverPageMode = display?.effectiveCoverPageMode ?: CoverPageMode.AUTO,
                        cropMargins = display?.cropMargins == true,
                        gamma = gamma,
                        pageFit = display?.pageFit ?: defaultPageFit
                    )
                }
            }
            else -> {
                key(userExcludedPages) {
                    PagedComicReader(
                        pageSource = activeSource,
                        initialPage = effectiveInitialPage,
                        isRtl = effectiveDirection == MangaDirection.RIGHT_TO_LEFT,
                        targetWidthPx = screenWidthPx,
                        bgColor = bgColor,
                        previousItemTitle = previousItemTitle,
                        nextItemTitle = nextItemTitle,
                        onPageChanged = mappedOnPageChanged,
                        onOpenFocused = { idx, bmp, at -> focusedPage = FocusedPage(idx, bmp, at) },
                        onNavigatePreviousItem = onNavigatePreviousItem,
                        onNavigateNextItem = onNavigateNextItem,
                        pageFlipAnimation = pageFlipAnimation,
                        colorFilter = pageFilter,
                        splitDoublePages = display?.splitDoublePages == true,
                        cropMargins = display?.cropMargins == true,
                        gamma = gamma,
                        pageFit = display?.pageFit ?: defaultPageFit
                    )
                }
            }
        }

        focusedPage?.let { (idx, bmp, at) ->
            FocusedPageOverlay(
                bitmap = bmp,
                pageIndexZeroBased = idx,
                totalPages = activeSource.pageCount,
                colorFilter = pageFilter,
                focus = at,
                onDismiss = { focusedPage = null }
            )
        }
    }
}
}
}
}

/** Two pages on screen: a facing pair, or one double-page (landscape) image. */
private suspend fun PageSource.showsTwoPages(first: Int, last: Int): Boolean =
    last > first || Spreads.isDoublePageSpread(runCatching { probeAspectRatio(first) }.getOrNull() ?: 0f)

/**
 * One page at a time. With [splitDoublePages], a wide double page is shown as its two halves in
 * reading order; pages near the reading position are probed for width, and the views are rebuilt
 * around the current page when one turns up (like [SpreadComicReader]). Progress is still the
 * source page number.
 */
@Composable
internal fun PagedComicReader(
    pageSource: PageSource,
    initialPage: Int,
    isRtl: Boolean,
    targetWidthPx: Int,
    bgColor: Color,
    previousItemTitle: String?,
    nextItemTitle: String?,
    onPageChanged: (Int) -> Unit,
    onOpenFocused: (Int, Bitmap, Offset?) -> Unit,
    onNavigatePreviousItem: () -> Unit,
    onNavigateNextItem: () -> Unit,
    pageFlipAnimation: Boolean = false,
    colorFilter: ColorFilter? = null,
    splitDoublePages: Boolean = false,
    cropMargins: Boolean = false,
    gamma: Float = 1f,
    pageFit: PageFit = PageFit.FIT
) {
    val scope = rememberCoroutineScope()
    val reportTwoPages = LocalTwoPageReporter.current
    val reportVisiblePages = LocalVisiblePagesReporter.current
    var isCurrentPageZoomed by remember { mutableStateOf(false) }
    val pageCount = pageSource.pageCount
    val cropCache = remember(pageSource) { PageCropCache() }
    var widePages by remember(pageSource) { mutableStateOf(emptySet<Int>()) }
    val singlePageRatios = remember(pageSource) {
        mutableStateMapOf<Int, Float>().apply {
            pageSource.knownAspectRatios.forEachIndexed { idx, r ->
                if (r != null && !Spreads.isDoublePageSpread(r)) put(idx, r)
            }
        }
    }
    val uniformPageAspect = PageSizing.canonicalPageAspect(singlePageRatios.values)
    val views = remember(pageCount, widePages, splitDoublePages, isRtl) {
        PageViews.build(pageCount, widePages, splitDoublePages, isRtl)
    }
    // The page being read; views are rebuilt around it when a double page turns up.
    var anchorPage by remember(pageSource) { mutableIntStateOf(initialPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))) }

    LaunchedEffect(pageSource) {
        if (singlePageRatios.size >= 3) return@LaunchedEffect
        val samples = listOf(anchorPage, 0, 1, 2, 3, pageCount / 2)
            .filter { it in 0 until pageCount }
            .distinct()
            .take(5)
        for (page in samples) {
            val ratio = try {
                pageSource.probeAspectRatio(page)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (ratio != null && !Spreads.isDoublePageSpread(ratio)) {
                singlePageRatios[page] = ratio
            }
        }
    }

    if (splitDoublePages) {
        LaunchedEffect(pageSource, anchorPage) {
            val hasManifestSizes = pageSource.knownAspectRatios.getOrNull(anchorPage) != null
            val behind = if (hasManifestSizes) SPREAD_PROBE_BEHIND else 2
            val ahead = if (hasManifestSizes) SPREAD_PROBE_AHEAD else 4
            val window = ((anchorPage - behind).coerceAtLeast(0)..minOf(anchorPage + ahead, pageCount - 1))
                .sortedBy { kotlin.math.abs(it - anchorPage) }
            for (page in window) {
                if (page in widePages) continue
                val ratio = try {
                    pageSource.probeAspectRatio(page)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (ratio != null) {
                    if (ratio > PageViews.SPLIT_RATIO) widePages = widePages + page
                    else if (!Spreads.isDoublePageSpread(ratio)) singlePageRatios[page] = ratio
                }
            }
        }
    }
    val onPageRatioLearned: (Int, Float) -> Unit = { page, ratio ->
        if (!Spreads.isDoublePageSpread(ratio) && page !in singlePageRatios) {
            singlePageRatios[page] = ratio
        }
        if (splitDoublePages && ratio > PageViews.SPLIT_RATIO && page !in widePages) widePages = widePages + page
    }

    /** Reports the page, then decodes it and the pages around it. */
    suspend fun CoroutineScope.settleOn(view: PageView, deepAhead: Int, deepBehind: Int, workers: Int) {
        val page = view.page
        if (anchorPage != page) anchorPage = page
        onPageChanged(page)
        val origPage = (pageSource as? FilteredPageSource)?.originalIndex(page) ?: page
        reportVisiblePages(listOf(origPage))
        launch { reportTwoPages(view.half == null && pageSource.showsTwoPages(page, page)) }
        val immediate = listOf(page, page + 1, page - 1, page + 2).filter { it in 0 until pageCount }
        immediate.map { idx -> launch { runCatching { pageSource.image(idx, targetWidthPx) } } }.forEach { it.join() }
        val deep = buildList {
            for (delta in 3..deepAhead) (page + delta).takeIf { it in 0 until pageCount }?.let(::add)
            for (delta in 2..deepBehind) (page - delta).takeIf { it in 0 until pageCount }?.let(::add)
        }.filter { pageSource.cachedImage(it) == null }
        if (deep.isEmpty()) return
        val cursor = java.util.concurrent.atomic.AtomicInteger(0)
        // Waited for, so the next turn's read-ahead starts after this one (or cancels it when the
        // effect restarts) instead of piling up: rapid turns otherwise run out of memory.
        List(minOf(workers, deep.size)) {
            launch {
                while (true) {
                    val slot = cursor.getAndIncrement()
                    if (slot >= deep.size) break
                    val idx = deep[slot]
                    if (pageSource.cachedImage(idx) == null) runCatching { pageSource.image(idx, targetWidthPx) }
                }
            }
        }.forEach { it.join() }
    }

    val tile: @Composable (Int, Boolean) -> Unit = { viewIndex, isActive ->
        val view = views.getOrNull(viewIndex)
        if (view != null) {
            SingleComicPageTile(
                pageSource = pageSource,
                pageIndex = view.page,
                half = view.half,
                targetWidthPx = targetWidthPx,
                bgColor = bgColor,
                colorFilter = colorFilter,
                cropMargins = cropMargins,
                cropCache = cropCache,
                gamma = gamma,
                pageFit = pageFit,
                uniformPageAspect = uniformPageAspect,
                isActivePage = isActive,
                onZoomedChanged = { isCurrentPageZoomed = it },
                onPinchStarted = {},
                onPageRatioLearned = onPageRatioLearned,
                onOpenFocused = onOpenFocused
            )
        }
    }

    if (pageFlipAnimation) {
        var currentView by remember(pageSource) { mutableIntStateOf(PageViews.indexOf(views, anchorPage)) }
        val flipController = remember(pageSource) { BookFlipController() }

        LaunchedEffect(views) {
            if (views.getOrNull(currentView)?.page != anchorPage) currentView = PageViews.indexOf(views, anchorPage)
        }
        LaunchedEffect(currentView, views, pageSource, targetWidthPx) {
            views.getOrNull(currentView)?.let { settleOn(it, deepAhead = 16, deepBehind = 4, workers = 2) }
        }

        BoundaryNavigationContainer(
            isAtFirstPage = currentView == 0,
            isAtLastPage = currentView == views.lastIndex,
            enabled = !isCurrentPageZoomed,
            previousTitle = previousItemTitle,
            nextTitle = nextItemTitle,
            onNavigatePrevious = onNavigatePreviousItem,
            onNavigateNext = onNavigateNextItem,
            onTurn = { delta -> flipController.turn(delta) },
            sidewaysPull = if (isRtl) SidewaysPull.RIGHT_TO_LEFT else SidewaysPull.LEFT_TO_RIGHT
        ) {
            BookFlipStage(
                currentIndex = currentView,
                itemCount = views.size,
                isSpread = false,
                isRtl = isRtl,
                bgColor = bgColor,
                dragEnabled = !isCurrentPageZoomed && LocalPageTurnOptions.current.swipeToTurn,
                controller = flipController,
                onIndexCommitted = { next ->
                    isCurrentPageZoomed = false
                    currentView = next
                },
                modifier = Modifier.fillMaxSize()
            ) { viewIndex ->
                tile(viewIndex, viewIndex == currentView)
            }
        }
        return
    }

    val pagerState = rememberPagerState(initialPage = PageViews.indexOf(views, anchorPage), pageCount = { views.size })
    val latestViews by rememberUpdatedState(views)
    var syncingViews by remember(pageSource) { mutableStateOf(false) }

    LaunchedEffect(views) {
        if (views.getOrNull(pagerState.currentPage)?.page != anchorPage) {
            syncingViews = true
            try {
                pagerState.scrollToPage(PageViews.indexOf(views, anchorPage))
            } finally {
                syncingViews = false
            }
        }
    }
    LaunchedEffect(pagerState, pageSource, targetWidthPx) {
        snapshotFlow { pagerState.currentPage to latestViews }
            .distinctUntilChanged()
            .collect { (index, curViews) ->
                if (syncingViews) return@collect
                curViews.getOrNull(index)?.let { settleOn(it, deepAhead = 12, deepBehind = 1, workers = 1) }
            }
    }

    BoundaryNavigationContainer(
        isAtFirstPage = pagerState.currentPage == 0,
        isAtLastPage = pagerState.currentPage == views.size - 1,
        enabled = !isCurrentPageZoomed,
        previousTitle = previousItemTitle,
        nextTitle = nextItemTitle,
        onNavigatePrevious = onNavigatePreviousItem,
        onNavigateNext = onNavigateNextItem,
        onTurn = rememberPagerTurner(pagerState),
        sidewaysPull = if (isRtl) SidewaysPull.RIGHT_TO_LEFT else SidewaysPull.LEFT_TO_RIGHT
    ) {
        HorizontalPager(
            state = pagerState,
            reverseLayout = isRtl,
            userScrollEnabled = !isCurrentPageZoomed && LocalPageTurnOptions.current.swipeToTurn,
            beyondViewportPageCount = 1,
            key = { index -> views.getOrNull(index)?.let { it.page * 3 + (it.half?.ordinal?.plus(1) ?: 0) } ?: -1 - index },
            modifier = Modifier.fillMaxSize()
        ) { viewIndex ->
            val view = views.getOrNull(viewIndex)
            if (view != null) {
                SingleComicPageTile(
                    pageSource = pageSource,
                    pageIndex = view.page,
                    half = view.half,
                    targetWidthPx = targetWidthPx,
                    bgColor = bgColor,
                    colorFilter = colorFilter,
                    cropMargins = cropMargins,
                    cropCache = cropCache,
                    gamma = gamma,
                    pageFit = pageFit,
                    uniformPageAspect = uniformPageAspect,
                    isActivePage = viewIndex == pagerState.currentPage,
                    onZoomedChanged = { isCurrentPageZoomed = it },
                    onPinchStarted = {
                        if (pagerState.currentPageOffsetFraction != 0f) {
                            scope.launch { pagerState.scrollToPage(pagerState.currentPage) }
                        }
                    },
                    onPageRatioLearned = onPageRatioLearned,
                    onOpenFocused = onOpenFocused
                )
            }
        }
    }
}

@Composable
private fun SingleComicPageTile(
    pageSource: PageSource,
    pageIndex: Int,
    half: PageHalf?,
    targetWidthPx: Int,
    bgColor: Color,
    colorFilter: ColorFilter?,
    cropMargins: Boolean,
    cropCache: PageCropCache,
    gamma: Float,
    pageFit: PageFit,
    uniformPageAspect: Float,
    isActivePage: Boolean,
    onZoomedChanged: (Boolean) -> Unit,
    onPinchStarted: () -> Unit,
    onPageRatioLearned: (Int, Float) -> Unit,
    onOpenFocused: (Int, Bitmap, Offset?) -> Unit
) {
    val load = rememberPageLoad(pageSource, pageIndex, targetWidthPx)
    val label = when (half) {
        null -> "Page ${pageIndex + 1} of ${pageSource.pageCount}"
        else -> "Page ${pageIndex + 1} of ${pageSource.pageCount}, ${half.name.lowercase()} half"
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        val bmp = load.bitmap?.takeIf { !it.isRecycled }
        LaunchedEffect(bmp) {
            if (bmp != null && bmp.height > 0) onPageRatioLearned(pageIndex, bmp.width.toFloat() / bmp.height)
        }
        val rect = bmp?.let { rememberPageRect(cropCache, pageIndex, half, it, cropMargins) }
        when {
            bmp != null && rect != null -> {
                val isWidePage = half == null && Spreads.isDoublePageSpread(bmp.width, bmp.height)
                // Stretch and Fill cover the whole width/screen, so panning may reach every edge.
                val fittedAspect = if (pageFit == PageFit.FIT) {
                    if (isWidePage) rect.aspectRatio else uniformPageAspect
                } else null
                ZoomablePageContainer(
                    pageKey = pageIndex * 3 + (half?.ordinal?.plus(1) ?: 0),
                    maxScale = 5f,
                    contentAspectRatio = fittedAspect,
                    onZoomedChanged = { zoomed ->
                        if (isActivePage) onZoomedChanged(zoomed)
                    },
                    onPinchStarted = onPinchStarted,
                    onLongPressAt = { point, size ->
                        val held = fractionIn(fittedFrame(size, fittedAspect), point)
                        onOpenFocused(pageIndex, bmp, bitmapFraction(held, rect, bmp.width, bmp.height))
                        true
                    },
                    modifier = Modifier.fillMaxSize()
                ) {
                    when {
                        pageFit == PageFit.FIT && !isWidePage -> {
                            val density = LocalDensity.current
                            BoxWithConstraints(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                val (frameW, frameH) = PageSizing.uniformFitSize(
                                    constraints.maxWidth.toFloat(),
                                    constraints.maxHeight.toFloat(),
                                    uniformPageAspect
                                )
                                PageImage(
                                    bitmap = bmp,
                                    rect = rect,
                                    contentDescription = label,
                                    contentScale = ContentScale.FillBounds,
                                    colorFilter = colorFilter,
                                    gamma = gamma,
                                    modifier = Modifier.size(
                                        with(density) { frameW.toDp() },
                                        with(density) { frameH.toDp() }
                                    )
                                )
                            }
                        }
                        pageFit == PageFit.STRETCH_80 -> {
                            PageImage(
                                bitmap = bmp,
                                rect = rect,
                                contentDescription = label,
                                contentScale = ContentScale.FillBounds,
                                colorFilter = colorFilter,
                                gamma = gamma,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight(PageSizing.STRETCH_80_HEIGHT_FRACTION)
                            )
                        }
                        else -> {
                            PageImage(
                                bitmap = bmp,
                                rect = rect,
                                contentDescription = label,
                                contentScale = pageFit.contentScale,
                                colorFilter = colorFilter,
                                gamma = gamma,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }
            bmp != null -> Unit // measuring the border; takes a few milliseconds
            load.error != null -> {
                PageErrorTile(
                    message = load.error!!,
                    onDarkSurround = bgColor == PaperColors.ComicSurround,
                    onRetry = { load.retry++ }
                )
            }
            else -> {
                PaperLoadingIndicator()
            }
        }
    }
}

/** Loading state of one page image, shared by the single-page and spread readers. */
private class PageLoad {
    var bitmap by mutableStateOf<Bitmap?>(null)
    var error by mutableStateOf<String?>(null)
    var retry by mutableIntStateOf(0)
}

@Composable
private fun rememberPageLoad(pageSource: PageSource, pageIndex: Int, targetWidthPx: Int): PageLoad {
    val load = remember(pageSource, pageIndex) {
        PageLoad().apply { bitmap = pageSource.cachedImage(pageIndex) }
    }
    val reportShown = LocalPageShownReporter.current
    val shown = load.bitmap != null || load.error != null
    LaunchedEffect(shown) { if (shown) reportShown() }
    LaunchedEffect(pageSource, pageIndex, load.retry) {
        if (load.retry == 0 && load.bitmap != null && !load.bitmap!!.isRecycled) return@LaunchedEffect
        load.error = null
        try {
            val loaded = pageSource.image(pageIndex, targetWidthPx)
            if (loaded == null) load.error = "Could not decode page ${pageIndex + 1}." else load.bitmap = loaded
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            load.error = e.message ?: "Failed to load page ${pageIndex + 1}."
        }
    }
    return load
}

/** Pages probed for double-page width around the reading position (cheap with manifest sizes). */
private const val SPREAD_PROBE_BEHIND = 4
private const val SPREAD_PROBE_AHEAD = 12

/**
 * Facing-page reader for a foldable's inner screen ([com.paper.reader.reader.common.Spreads]):
 * the cover alone, then two pages meeting at the hinge — right-to-left for manga. Pages near the
 * reading position are probed so a double-page image gets a spread to itself; the pairing is
 * then rebuilt while staying on the same page. Zoom acts on the whole spread.
 */
@Composable
internal fun SpreadComicReader(
    pageSource: PageSource,
    initialPage: Int,
    isRtl: Boolean,
    targetWidthPx: Int,
    bgColor: Color,
    previousItemTitle: String?,
    nextItemTitle: String?,
    onPageChanged: (Int) -> Unit,
    onOpenFocused: (Int, Bitmap, Offset?) -> Unit,
    onNavigatePreviousItem: () -> Unit,
    onNavigateNextItem: () -> Unit,
    pageFlipAnimation: Boolean = false,
    colorFilter: ColorFilter? = null,
    showSpineCrease: Boolean = false,
    /** How page 1 is aligned: auto-detect cover image, always solo (1, 2–3, 4–5…), or pair from 1. */
    coverPageMode: CoverPageMode = CoverPageMode.AUTO,
    cropMargins: Boolean = false,
    gamma: Float = 1f,
    pageFit: PageFit = PageFit.FIT
) {
    val cropCache = remember(pageSource) { PageCropCache() }
    val scope = rememberCoroutineScope()
    val reportTwoPages = LocalTwoPageReporter.current
    val reportVisiblePages = LocalVisiblePagesReporter.current
    val pageCount = pageSource.pageCount
    var widePages by remember(pageSource) { mutableStateOf(emptySet<Int>()) }
    val singlePageRatios = remember(pageSource) {
        mutableStateMapOf<Int, Float>().apply {
            pageSource.knownAspectRatios.forEachIndexed { idx, r ->
                if (r != null && !Spreads.isDoublePageSpread(r)) put(idx, r)
            }
        }
    }
    val uniformPageAspect = PageSizing.canonicalPageAspect(singlePageRatios.values)
    var detectedCoverAlone by remember(pageSource, isRtl) { mutableStateOf(true) }
    LaunchedEffect(pageSource, coverPageMode, isRtl) {
        if (coverPageMode == CoverPageMode.AUTO) {
            detectedCoverAlone = CoverPageDetector.detectCover(pageSource, isRtl = isRtl)
        }
    }
    val effectiveCoverAlone = when (coverPageMode) {
        CoverPageMode.AUTO -> detectedCoverAlone
        CoverPageMode.ALONE -> true
        CoverPageMode.PAIRED -> false
    }
    val spreads = remember(pageCount, widePages, effectiveCoverAlone) {
        Spreads.build(pageCount, widePages, coverAlone = effectiveCoverAlone)
    }
    // The page the reader is on; spreads are rebuilt around it when a wide page turns up.
    var anchorPage by remember(pageSource) { mutableIntStateOf(initialPage) }
    var isCurrentSpreadZoomed by remember { mutableStateOf(false) }

    // Find wide double-page artwork near the reading position (current spread first!).
    // When manifest dimensions are unknown, keep the active network probe window tight so we
    // don't flood the connection pool ahead of visible page renders.
    LaunchedEffect(pageSource, anchorPage) {
        val hasManifestSizes = pageSource.knownAspectRatios.getOrNull(anchorPage) != null
        val behind = if (hasManifestSizes) SPREAD_PROBE_BEHIND else 2
        val ahead = if (hasManifestSizes) SPREAD_PROBE_AHEAD else 6
        val windowStart = (anchorPage - behind).coerceAtLeast(0)
        val windowEnd = minOf(anchorPage + ahead, pageCount - 1)
        val probeOrder = (windowStart..windowEnd).sortedBy { kotlin.math.abs(it - anchorPage) }
        val found = widePages.toMutableSet()
        for (page in probeOrder) {
            val ratio = try {
                pageSource.probeAspectRatio(page)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (ratio != null) {
                if (Spreads.isDoublePageSpread(ratio)) {
                    if (found.add(page)) {
                        widePages = found.toSet()
                    }
                } else if (page !in singlePageRatios) {
                    singlePageRatios[page] = ratio
                }
            }
        }
    }

    val onPageRatioLearned: (Int, Float) -> Unit = { pageIdx, ratio ->
        if (Spreads.isDoublePageSpread(ratio)) {
            if (pageIdx !in widePages) widePages = widePages + pageIdx
        } else if (pageIdx !in singlePageRatios) {
            singlePageRatios[pageIdx] = ratio
        }
    }

    if (pageFlipAnimation) {
        var currentSpreadIdx by remember(pageSource) { mutableIntStateOf(Spreads.indexOf(spreads, initialPage)) }
        val flipController = remember(pageSource) { BookFlipController() }

        LaunchedEffect(spreads) {
            val target = Spreads.indexOf(spreads, anchorPage)
            if (currentSpreadIdx != target) currentSpreadIdx = target
        }

        LaunchedEffect(currentSpreadIdx, spreads, pageSource, targetWidthPx) {
            val spread = spreads.getOrNull(currentSpreadIdx) ?: return@LaunchedEffect
            anchorPage = spread.first
            onPageChanged(spread.first)
            reportVisiblePages(
                spread.toList().map { vis -> (pageSource as? FilteredPageSource)?.originalIndex(vis) ?: vis }
            )
            launch { reportTwoPages(pageSource.showsTwoPages(spread.first, spread.last)) }
            // Priority 1: ensure current spread + next 2 spreads + prev spread finish FIRST.
            val immediatePages = buildList {
                for (p in spread.first..spread.last) add(p)
                for (p in (spread.last + 1)..minOf(spread.last + 4, pageCount - 1)) add(p)
                for (p in (spread.first - 1) downTo maxOf(spread.first - 2, 0)) add(p)
            }
            immediatePages.map { page ->
                launch { runCatching { pageSource.image(page, targetWidthPx) } }
            }.forEach { it.join() }
        }

        // Priority 2: non-cancelling deep pre-decoder that stays alive across rapid flips and
        // continuously keeps +1..+20 pages ahead (10 full spreads!) and -1..-4 behind hot in RAM
        // across 3 parallel workers so rapid consecutive flips hit cachedImage() on frame 0!
        LaunchedEffect(pageSource, targetWidthPx) {
            snapshotFlow { anchorPage }
                .distinctUntilChanged()
                .collect { base ->
                    val lookahead = buildList {
                        for (p in base..minOf(base + 20, pageCount - 1)) add(p)
                        for (p in (base - 1) downTo maxOf(base - 4, 0)) add(p)
                    }.filter { pageSource.cachedImage(it) == null }
                    if (lookahead.isNotEmpty()) {
                        val cursor = java.util.concurrent.atomic.AtomicInteger(0)
                        val workers = minOf(3, lookahead.size)
                        val jobs = List(workers) {
                            launch {
                                while (true) {
                                    val slot = cursor.getAndIncrement()
                                    if (slot >= lookahead.size) break
                                    val page = lookahead[slot]
                                    if (pageSource.cachedImage(page) == null) {
                                        runCatching { pageSource.image(page, targetWidthPx) }
                                    }
                                }
                            }
                        }
                        jobs.forEach { it.join() }
                    }
                }
        }

        BoundaryNavigationContainer(
            isAtFirstPage = currentSpreadIdx == 0,
            isAtLastPage = currentSpreadIdx == spreads.lastIndex,
            enabled = !isCurrentSpreadZoomed,
            previousTitle = previousItemTitle,
            nextTitle = nextItemTitle,
            onNavigatePrevious = onNavigatePreviousItem,
            onNavigateNext = onNavigateNextItem,
            onTurn = { delta -> flipController.turn(delta) },
            sidewaysPull = if (isRtl) SidewaysPull.RIGHT_TO_LEFT else SidewaysPull.LEFT_TO_RIGHT
        ) {
            BookFlipStage(
                currentIndex = currentSpreadIdx,
                itemCount = spreads.size,
                isSpread = true,
                isRtl = isRtl,
                bgColor = bgColor,
                dragEnabled = !isCurrentSpreadZoomed && LocalPageTurnOptions.current.swipeToTurn,
                controller = flipController,
                onIndexCommitted = { next ->
                    isCurrentSpreadZoomed = false
                    currentSpreadIdx = next
                },
                modifier = Modifier.fillMaxSize()
            ) { spreadIndex ->
                SpreadTileContent(
                    pageSource = pageSource,
                    pages = spreads.getOrNull(spreadIndex)?.toList().orEmpty(),
                    pageCount = pageCount,
                    targetWidthPx = targetWidthPx,
                    isRtl = isRtl,
                    widePages = widePages,
                    coverAlone = effectiveCoverAlone,
                    bgColor = bgColor,
                    colorFilter = colorFilter,
                    showSpineCrease = showSpineCrease,
                    isActiveSpread = spreadIndex == currentSpreadIdx,
                    onZoomedChanged = { isCurrentSpreadZoomed = it },
                    onPinchStarted = {},
                    onPageRatioLearned = onPageRatioLearned,
                    onOpenFocused = onOpenFocused,
                    cropMargins = cropMargins,
                    cropCache = cropCache,
                    gamma = gamma,
                    pageFit = pageFit,
                    uniformPageAspect = uniformPageAspect
                )
            }
        }
        return
    }

    val pagerState = rememberPagerState(initialPage = Spreads.indexOf(spreads, initialPage), pageCount = { spreads.size })
    val latestSpreads by rememberUpdatedState(spreads)
    var syncingSpreads by remember(pageSource) { mutableStateOf(false) }

    LaunchedEffect(spreads) {
        val target = Spreads.indexOf(spreads, anchorPage)
        if (pagerState.currentPage != target) {
            syncingSpreads = true
            try {
                pagerState.scrollToPage(target)
            } finally {
                syncingSpreads = false
            }
        }
    }

    LaunchedEffect(pagerState, pageSource, targetWidthPx) {
        snapshotFlow { pagerState.currentPage to latestSpreads }
            .distinctUntilChanged()
            .collect { (index, curSpreads) ->
                if (syncingSpreads) return@collect
                val spread = curSpreads.getOrNull(index) ?: return@collect
                if (Spreads.indexOf(curSpreads, anchorPage) != index) {
                    anchorPage = spread.first
                }
                onPageChanged(spread.first)
                reportVisiblePages(
                    spread.toList().map { vis -> (pageSource as? FilteredPageSource)?.originalIndex(vis) ?: vis }
                )
                launch { reportTwoPages(pageSource.showsTwoPages(spread.first, spread.last)) }
                val immediate = buildList {
                    for (p in (spread.last + 1)..minOf(spread.last + 2, pageCount - 1)) add(p)
                    for (p in (spread.first - 1) downTo maxOf(spread.first - 2, 0)) add(p)
                }
                val jobs = immediate.map { page ->
                    launch { runCatching { pageSource.image(page, targetWidthPx) } }
                }
                jobs.forEach { it.join() }
                for (page in (spread.last + 3)..minOf(spread.last + 14, pageCount - 1)) {
                    if (pageSource.cachedImage(page) == null) {
                        runCatching { pageSource.image(page, targetWidthPx) }
                    }
                }
            }
    }

    BoundaryNavigationContainer(
        isAtFirstPage = pagerState.currentPage == 0,
        isAtLastPage = pagerState.currentPage == spreads.size - 1,
        enabled = !isCurrentSpreadZoomed,
        previousTitle = previousItemTitle,
        nextTitle = nextItemTitle,
        onNavigatePrevious = onNavigatePreviousItem,
        onNavigateNext = onNavigateNextItem,
        onTurn = rememberPagerTurner(pagerState),
        sidewaysPull = if (isRtl) SidewaysPull.RIGHT_TO_LEFT else SidewaysPull.LEFT_TO_RIGHT
    ) {
        HorizontalPager(
            state = pagerState,
            reverseLayout = isRtl,
            userScrollEnabled = !isCurrentSpreadZoomed && LocalPageTurnOptions.current.swipeToTurn,
            beyondViewportPageCount = 1,
            key = { spreads.getOrNull(it)?.first ?: it },
            modifier = Modifier.fillMaxSize()
        ) { spreadIndex ->
            SpreadTileContent(
                pageSource = pageSource,
                pages = spreads.getOrNull(spreadIndex)?.toList().orEmpty(),
                pageCount = pageCount,
                targetWidthPx = targetWidthPx,
                isRtl = isRtl,
                widePages = widePages,
                coverAlone = effectiveCoverAlone,
                bgColor = bgColor,
                colorFilter = colorFilter,
                showSpineCrease = showSpineCrease,
                isActiveSpread = spreadIndex == pagerState.currentPage,
                onZoomedChanged = { isCurrentSpreadZoomed = it },
                onPinchStarted = {
                    if (pagerState.currentPageOffsetFraction != 0f) {
                        scope.launch { pagerState.scrollToPage(pagerState.currentPage) }
                    }
                },
                onPageRatioLearned = onPageRatioLearned,
                onOpenFocused = onOpenFocused,
                cropMargins = cropMargins,
                cropCache = cropCache,
                gamma = gamma,
                pageFit = pageFit,
                uniformPageAspect = uniformPageAspect
            )
        }
    }
}

@Composable
private fun SpreadTileContent(
    pageSource: PageSource,
    pages: List<Int>,
    pageCount: Int,
    targetWidthPx: Int,
    isRtl: Boolean,
    widePages: Set<Int>,
    coverAlone: Boolean,
    bgColor: Color,
    colorFilter: ColorFilter?,
    showSpineCrease: Boolean,
    isActiveSpread: Boolean,
    onZoomedChanged: (Boolean) -> Unit,
    onPinchStarted: () -> Unit,
    onPageRatioLearned: (Int, Float) -> Unit,
    onOpenFocused: (Int, Bitmap, Offset?) -> Unit,
    cropMargins: Boolean = false,
    cropCache: PageCropCache = remember { PageCropCache() },
    gamma: Float = 1f,
    pageFit: PageFit = PageFit.FIT,
    uniformPageAspect: Float = PageSizing.DEFAULT_SINGLE_PAGE_ASPECT
) {
    val fold = LocalFoldState.current
    var containerWindowX by remember { mutableStateOf(0f) }
    val loads = pages.map { rememberPageLoad(pageSource, it, targetWidthPx) }
    val label = if (pages.size == 2) "Pages ${pages[0] + 1} and ${pages[1] + 1} of $pageCount"
    else "Page ${pages.firstOrNull()?.plus(1)} of $pageCount"
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .onGloballyPositioned { containerWindowX = it.positionInWindow().x }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        val bitmaps = loads.map { it.bitmap?.takeIf { bmp -> !bmp.isRecycled } }
        // Immediately report decoded aspect ratios so wide double-page spreads always get a full screen.
        LaunchedEffect(pages, bitmaps) {
            pages.forEachIndexed { i, pageIdx ->
                val bmp = bitmaps.getOrNull(i)
                if (bmp != null && bmp.height > 0) {
                    onPageRatioLearned(pageIdx, bmp.width.toFloat() / bmp.height.toFloat())
                }
            }
        }
        val failed = loads.firstOrNull { it.error != null }
        val rects = pages.indices.map { i ->
            bitmaps.getOrNull(i)?.let { rememberPageRect(cropCache, pages[i], null, it, cropMargins) }
        }
        when {
            pages.isNotEmpty() && bitmaps.all { it != null } && rects.all { it != null } -> {
                val ready = bitmaps.filterNotNull()
                val readyRects = rects.filterNotNull()
                // Only true wide 2-page illustrations (raw uncropped ratio > 1.15) span the full
                // unfolded screen; never let Margin Crop turn a solo page before a spread into a
                // full-screen stretched image.
                val isWideSingle = ready.size == 1 && (
                    pages[0] in widePages ||
                        Spreads.isDoublePageSpread(ready[0].width, ready[0].height)
                    )
                val fittedAspectRatio = when {
                    pageFit != PageFit.FIT -> null
                    isWideSingle -> readyRects[0].aspectRatio
                    else -> uniformPageAspect * 2f
                }
                ZoomablePageContainer(
                    pageKey = pages.first(),
                    maxScale = 5f,
                    // Facing pages (and solo pages with a blank facing page) share a height across two panes.
                    contentAspectRatio = fittedAspectRatio,
                    onZoomedChanged = { zoomed ->
                        if (isActiveSpread) onZoomedChanged(zoomed)
                    },
                    onPinchStarted = onPinchStarted,
                    onLongPressAt = { contentOffset, containerSize ->
                        val w = containerSize.width.toFloat()
                        val xFraction = if (w > 0f) (contentOffset.x / w).coerceIn(0f, 1f) else 0.5f
                        val hinge = computeLocalHingeFraction(fold.verticalHingeX, containerWindowX, w.coerceAtLeast(1f))
                        val hitPage = Spreads.pageIndexAtHorizontalFraction(
                            pages = pages,
                            xFraction = xFraction,
                            hingeFraction = hinge,
                            isRtl = isRtl,
                            isWideSingle = isWideSingle,
                            coverAlone = coverAlone
                        )
                        val hitIdx = hitPage?.let { pages.indexOf(it) }?.takeIf { it in ready.indices }
                        if (hitPage != null && hitIdx != null) {
                            // The held spot within the pressed page: a wide single fills the frame,
                            // facing pages take half of it each.
                            var held = fractionIn(fittedFrame(containerSize, fittedAspectRatio), contentOffset)
                            if (!isWideSingle) held = held.copy(x = if (held.x < 0.5f) held.x * 2f else held.x * 2f - 1f)
                            val bmp = ready[hitIdx]
                            onOpenFocused(hitPage, bmp, bitmapFraction(held, readyRects[hitIdx], bmp.width, bmp.height))
                            true
                        } else {
                            false
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        SpreadPages(
                            pages = pages,
                            bitmaps = ready,
                            rects = readyRects,
                            isRtl = isRtl,
                            isWideSingle = isWideSingle,
                            coverAlone = coverAlone,
                            pageCount = pageCount,
                            colorFilter = colorFilter,
                            gamma = gamma,
                            pageFit = pageFit,
                            uniformPageAspect = uniformPageAspect
                        )
                        if (showSpineCrease && (ready.size == 2 || !isWideSingle)) {
                            OpenBookSpineCrease()
                        }
                    }
                }
            }
            pages.isNotEmpty() && bitmaps.all { it != null } -> Unit // measuring borders
            failed != null -> PageErrorTile(
                message = failed.error!!,
                onDarkSurround = bgColor == PaperColors.ComicSurround,
                onRetry = { failed.retry++ }
            )
            else -> PaperLoadingIndicator()
        }
    }
}

/**
 * One or two pages laid out like an open book, filling each respective half of the foldable
 * screen cleanly up to the physical center hinge. Wide double-page images span the full screen;
 * a single portrait page (e.g. before/after a wide image, or a final odd page) sits in its own
 * half with a blank facing page on the opposite side so its width and height match paired pages.
 */
@Composable
private fun SpreadPages(
    pages: List<Int>,
    bitmaps: List<Bitmap>,
    rects: List<PixelRect>,
    isRtl: Boolean,
    isWideSingle: Boolean,
    coverAlone: Boolean,
    pageCount: Int,
    colorFilter: ColorFilter? = null,
    gamma: Float = 1f,
    pageFit: PageFit = PageFit.FIT,
    uniformPageAspect: Float = PageSizing.DEFAULT_SINGLE_PAGE_ASPECT
) {
    if (bitmaps.size == 1 && isWideSingle) {
        if (pageFit == PageFit.STRETCH_80) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PageImage(
                    bitmap = bitmaps[0],
                    rect = rects[0],
                    contentDescription = "Page ${pages[0] + 1} of $pageCount",
                    contentScale = ContentScale.FillBounds,
                    colorFilter = colorFilter,
                    gamma = gamma,
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(PageSizing.STRETCH_80_HEIGHT_FRACTION)
                )
            }
        } else {
            PageImage(
                bitmap = bitmaps[0],
                rect = rects[0],
                contentDescription = "Page ${pages[0] + 1} of $pageCount",
                contentScale = pageFit.contentScale,
                colorFilter = colorFilter,
                gamma = gamma,
                modifier = Modifier.fillMaxSize()
            )
        }
        return
    }
    val fold = LocalFoldState.current
    val density = LocalDensity.current
    var containerWindowX by remember { mutableStateOf(0f) }
    // Slots for [leftPane, rightPane] as indices into bitmaps/rects/pages (null = blank facing page).
    val slots: List<Int?> = if (bitmaps.size >= 2) {
        if (isRtl) listOf(1, 0) else listOf(0, 1)
    } else {
        val side = Spreads.soloPageSide(pages[0], isRtl = isRtl, coverAlone = coverAlone)
        if (side == SpreadSide.LEFT) listOf(0, null) else listOf(null, 0)
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { containerWindowX = it.positionInWindow().x }
    ) {
        val totalW = constraints.maxWidth.coerceAtLeast(1).toFloat()
        val leftWeight = computeLocalHingeFraction(fold.verticalHingeX, containerWindowX, totalW)
        val rightWeight = (1f - leftWeight).coerceAtLeast(0.42f)
        val halfH = constraints.maxHeight.coerceAtLeast(1).toFloat()
        // Use one shared pane width for uniform Fit sizing so left and right pages always have
        // identical pixel width and height, even if a foldable's hinge sits slightly off-center.
        val sharedPaneW = totalW * minOf(leftWeight, rightWeight)
        val (uniformW, uniformH) = PageSizing.uniformFitSize(sharedPaneW, halfH, uniformPageAspect)

        Row(modifier = Modifier.fillMaxSize()) {
            slots.forEachIndexed { side, i ->
                val paneWeight = if (side == 0) leftWeight else rightWeight
                if (i == null) {
                    Box(
                        modifier = Modifier
                            .weight(paneWeight)
                            .fillMaxHeight()
                    )
                } else {
                    val bmp = bitmaps[i]
                    val rect = rects[i]
                    val paneAlign = if (side == 0) Alignment.CenterEnd else Alignment.CenterStart

                    Box(
                        modifier = Modifier
                            .weight(paneWeight)
                            .fillMaxHeight(),
                        contentAlignment = paneAlign
                    ) {
                        when (pageFit) {
                            PageFit.FIT -> {
                                PageImage(
                                    bitmap = bmp,
                                    rect = rect,
                                    contentDescription = "Page ${pages[i] + 1} of $pageCount",
                                    contentScale = ContentScale.FillBounds,
                                    colorFilter = colorFilter,
                                    alignment = paneAlign,
                                    gamma = gamma,
                                    modifier = Modifier.size(
                                        with(density) { uniformW.toDp() },
                                        with(density) { uniformH.toDp() }
                                    )
                                )
                            }
                            PageFit.STRETCH_80 -> {
                                PageImage(
                                    bitmap = bmp,
                                    rect = rect,
                                    contentDescription = "Page ${pages[i] + 1} of $pageCount",
                                    contentScale = ContentScale.FillBounds,
                                    colorFilter = colorFilter,
                                    alignment = paneAlign,
                                    gamma = gamma,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight(PageSizing.STRETCH_80_HEIGHT_FRACTION)
                                )
                            }
                            PageFit.STRETCH, PageFit.FILL -> {
                                PageImage(
                                    bitmap = bmp,
                                    rect = rect,
                                    contentDescription = "Page ${pages[i] + 1} of $pageCount",
                                    contentScale = pageFit.contentScale,
                                    colorFilter = colorFilter,
                                    alignment = paneAlign,
                                    gamma = gamma,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Fallback width/height used before a page's real size is known (04 §4). */
private const val ESTIMATED_PAGE_RATIO = 0.7f

/**
 * Gapless continuous vertical strip reader tuned for webtoon/manhwa long strips
 * (04-reader-implementations.md §4):
 * - Pages decode at full viewport width (never upscaled) and tall pages are drawn from stacked
 *   tiles, so text stays sharp and no bitmap exceeds GPU limits.
 * - Zero spacing between pages; tiles and pages butt together without hairline seams.
 * - Uses decoded ratios, then manifest ratios, then a 0.7 estimate.
 * - Reports current page around 25% down the viewport.
 * - Prefetches ~3 viewports ahead (at least 3 pages) and drops decoded pages outside a small
 *   window, so memory follows on-screen height rather than page count.
 * - Pinch zoom keeps the strip scrollable; tap the top/bottom of the screen to
 *   scroll by most of a screen.
 */
@Composable
private fun ContinuousStripReader(
    pageSource: PageSource,
    initialPage: Int,
    targetWidthPx: Int,
    bgColor: Color,
    previousItemTitle: String?,
    nextItemTitle: String?,
    onPageChanged: (Int) -> Unit,
    onOpenFocused: (Int, Bitmap, Offset?) -> Unit,
    onNavigatePreviousItem: () -> Unit,
    onNavigateNextItem: () -> Unit,
    colorFilter: ColorFilter? = null,
    gamma: Float = 1f
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialPage)
    val learnedRatios = remember(pageSource) { mutableStateMapOf<Int, Float>() }
    val loadedPages = remember(pageSource) {
        mutableStateMapOf<Int, StripPageImage>().apply {
            for (idx in (initialPage - 1)..(initialPage + 3)) {
                pageSource.cachedStripImage(idx)?.let { put(idx, it) }
            }
        }
    }
    val failedPages = remember(pageSource) { mutableStateMapOf<Int, String>() }
    val inFlight = remember(pageSource) { mutableSetOf<Int>() }
    val reportShown = LocalPageShownReporter.current
    LaunchedEffect(pageSource) {
        snapshotFlow { loadedPages.containsKey(initialPage) || failedPages.containsKey(initialPage) }.first { it }
        reportShown()
    }
    var isZoomed by remember { mutableStateOf(false) }

    fun ratioFor(index: Int): Float =
        learnedRatios[index]
            ?: pageSource.knownAspectRatios.getOrNull(index)
            ?: ESTIMATED_PAGE_RATIO

    fun load(index: Int, decodeWidthPx: Int = targetWidthPx) {
        if (index !in 0 until pageSource.pageCount) return
        // Fast path: promote already-decoded strip from PageSource cache synchronously.
        if (!loadedPages.containsKey(index)) {
            pageSource.cachedStripImage(index)?.let { cached ->
                loadedPages[index] = cached
                failedPages.remove(index)
                learnedRatios[index] = cached.aspectRatio
                return
            }
        }
        // Failed pages wait for an explicit Retry instead of re-requesting on every scroll.
        if (loadedPages.containsKey(index) || failedPages.containsKey(index) || !inFlight.add(index)) return
        scope.launch {
            try {
                val page = pageSource.stripImage(index, decodeWidthPx)
                if (page != null && page.isValid) {
                    loadedPages[index] = page
                    failedPages.remove(index)
                    learnedRatios[index] = page.aspectRatio
                } else {
                    failedPages[index] = "Could not decode page ${index + 1}."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failedPages[index] = e.message ?: "Failed to load page ${index + 1}."
            } finally {
                inFlight.remove(index)
            }
        }
    }

    val currentPageIndex by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val items = info.visibleItemsInfo
            if (items.isEmpty()) return@derivedStateOf initialPage
            val focusY = info.viewportStartOffset + ((info.viewportEndOffset - info.viewportStartOffset) * 0.25f).toInt()
            val hit = items.firstOrNull { focusY in it.offset..(it.offset + it.size) }
            (hit ?: items.first()).index
        }
    }

    val isAtTop by remember {
        derivedStateOf { !listState.canScrollBackward }
    }
    val isAtBottom by remember {
        derivedStateOf { !listState.canScrollForward }
    }

    val reportVisiblePages = LocalVisiblePagesReporter.current
    LaunchedEffect(currentPageIndex, pageSource) {
        onPageChanged(currentPageIndex)
        val orig = (pageSource as? FilteredPageSource)?.originalIndex(currentPageIndex) ?: currentPageIndex
        reportVisiblePages(listOf(orig))
    }

    // Deep pixel-budgeted window: keep 4 pages behind and prefetch ~5 viewports ahead (min. 6 pages)
    // so rapid scrolling through a long-strip webtoon/manhwa chapter never waits on spinners.
    LaunchedEffect(listState, pageSource) {
        snapshotFlow {
            val info = listState.layoutInfo
            val visible = info.visibleItemsInfo
            val viewportH = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
            if (visible.isEmpty()) Triple(initialPage, initialPage, viewportH)
            else Triple(visible.first().index, visible.last().index, viewportH)
        }.distinctUntilChanged().collect { (first, last, viewportH) ->
            val widthPx = listState.layoutInfo.viewportSize.width.coerceAtLeast(1)
            var aheadEnd = last
            var aheadPx = 0f
            while (aheadEnd + 1 < pageSource.pageCount && (aheadEnd - last < 6 || aheadPx < viewportH * 5f)) {
                aheadEnd++
                aheadPx += widthPx / ratioFor(aheadEnd)
            }
            val keepStart = (first - 4).coerceAtLeast(0)
            val keepEnd = aheadEnd + 2
            loadedPages.keys.filter { it < keepStart || it > keepEnd }.forEach { loadedPages.remove(it) }

            // Visible pages first, then pages right behind, then deeply ahead in reading order.
            for (idx in first..last) load(idx)
            load(first - 1)
            load(first - 2)
            for (idx in last + 1..aheadEnd) load(idx)
        }
    }

    val tapToTurn = LocalPageTurnOptions.current.tapToTurn
    val toggleChrome = LocalReaderChromeToggle.current
    BoundaryNavigationContainer(
        isAtFirstPage = isAtTop,
        isAtLastPage = isAtBottom,
        enabled = !isZoomed,
        previousTitle = previousItemTitle,
        nextTitle = nextItemTitle,
        onNavigatePrevious = onNavigatePreviousItem,
        onNavigateNext = onNavigateNextItem,
        onTurn = rememberListTurner(listState)
    ) {
        // Where the strip sits across the screen (left px, width px), for the held spot.
        val stripSpan = remember { FloatArray(2) }
        ZoomableVerticalList(
            listState = listState,
            maxScale = 5f,
            onZoomedChanged = { isZoomed = it },
            onTap = { point, viewport ->
                // Taps on speech bubbles never get here: BubbleMagnifierHost takes them first.
                if (isCenterTapZone(point.x, point.y, viewport.width, viewport.height, isVerticalScroll = true)) {
                    toggleChrome?.invoke()
                } else if (tapToTurn) {
                    // Tap top/bottom 28% to scroll ~3/4 of a screen; the center toggles reader UI.
                    val h = viewport.height.toFloat()
                    val step = h * 0.75f
                    when {
                        point.y > h * 0.72f -> scope.launch { listState.animateScrollBy(step) }
                        point.y < h * 0.28f -> scope.launch { listState.animateScrollBy(-step) }
                    }
                }
            },
            onLongPress = { contentPoint ->
                val hit = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                    contentPoint.y >= it.offset && contentPoint.y < it.offset + it.size
                } ?: return@ZoomableVerticalList
                val page = loadedPages[hit.index] ?: return@ZoomableVerticalList
                val yInPage = (contentPoint.y - hit.offset) / hit.size.coerceAtLeast(1) * page.height
                val tileIndex = page.tileIndexAt(yInPage)
                val tile = page.tiles[tileIndex]
                val tileTop = page.tiles.take(tileIndex).sumOf { it.height }
                val held = Offset(
                    ((contentPoint.x - stripSpan[0]) / stripSpan[1].coerceAtLeast(1f)).coerceIn(0f, 1f),
                    ((yInPage - tileTop) / tile.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                )
                onOpenFocused(hit.index, tile, held)
            },
            modifier = Modifier.fillMaxSize()
        ) { zoomModifier ->
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                // Wide screens centre a phone-width strip; the list still spans the screen so a drag
                // anywhere scrolls it.
                val margin = centeredStripMargin(maxWidth, maxHeight)
                // Sharpen once over the viewport (not per page: a tall page's offscreen layer could be
                // ~10k px high), using the width of the page currently being read. The sharpening scale
                // is viewport width / source width, so the source is scaled up to the viewport.
                val readingPageWidth = loadedPages[listState.firstVisibleItemIndex]?.width ?: 0
                val stripWidth = (maxWidth - margin * 2).coerceAtLeast(1.dp)
                with(LocalDensity.current) {
                    stripSpan[0] = margin.toPx()
                    stripSpan[1] = stripWidth.toPx()
                }
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(0.dp), // Gapless strip
                    contentPadding = PaddingValues(horizontal = margin),
                    modifier = Modifier
                        .fillMaxSize()
                        .then(zoomModifier)
                        .pageSharpening(sourceWidth = (readingPageWidth * (maxWidth / stripWidth)).roundToInt(), sourceHeight = 0)
                        .pageGamma(gamma)
                        .background(bgColor)
                ) {
                    items(count = pageSource.pageCount, key = { it }) { pageIndex ->
                        val page = loadedPages[pageIndex]
                        val err = failedPages[pageIndex]

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(ratioFor(pageIndex))
                                .background(bgColor)
                                .semantics { contentDescription = "Page ${pageIndex + 1} of ${pageSource.pageCount}" },
                            contentAlignment = Alignment.Center
                        ) {
                            when {
                                page != null && page.isValid -> StripPageTiles(page, colorFilter = colorFilter)
                                err != null -> {
                                    PageErrorTile(
                                        message = err,
                                        onDarkSurround = bgColor == PaperColors.ComicSurround,
                                        onRetry = {
                                            failedPages.remove(pageIndex)
                                            load(pageIndex)
                                        }
                                    )
                                }
                                else -> StripPagePlaceholder(pageIndex)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The rows of [page] around the seam above tile [below] (at [seamY] in page pixels) joined into one
 * bitmap, for the magnifier. Null at the page's own top or bottom.
 */
private fun stripSeamPiece(page: StripPageImage, below: Int, seamY: Int, k: Float, width: Float): BubbleMagnifierState.Piece? {
    val upper = page.tiles.getOrNull(below - 1) ?: return null
    val lower = page.tiles.getOrNull(below) ?: return null
    if (upper.isRecycled || lower.isRecycled || upper.width != lower.width) return null
    val reach = (upper.width * STRIP_SEAM_REACH).toInt().coerceAtLeast(1)
    val fromUpper = min(upper.height, reach)
    val fromLower = min(lower.height, reach)
    val joined = runCatching {
        Bitmap.createBitmap(upper.width, fromUpper + fromLower, Bitmap.Config.ARGB_8888)
    }.getOrNull() ?: return null
    val canvas = android.graphics.Canvas(joined)
    fun copyRows(tile: Bitmap, srcTop: Int, rows: Int, destTop: Int): Boolean {
        // GPU tiles can't be drawn onto a software canvas: read them back first.
        val soft = if (tile.config == Bitmap.Config.HARDWARE) {
            runCatching { tile.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return false
        } else {
            tile
        }
        canvas.drawBitmap(
            soft,
            android.graphics.Rect(0, srcTop, tile.width, srcTop + rows),
            android.graphics.Rect(0, destTop, tile.width, destTop + rows),
            null
        )
        if (soft !== tile) soft.recycle()
        return true
    }
    if (!copyRows(upper, upper.height - fromUpper, fromUpper, 0) || !copyRows(lower, 0, fromLower, fromUpper)) {
        joined.recycle()
        return null
    }
    val top = ((seamY - fromUpper) * k).roundToInt().toFloat()
    val bottom = ((seamY + fromLower) * k).roundToInt().toFloat()
    return BubbleMagnifierState.Piece(
        joined,
        PixelRect.full(joined.width, joined.height),
        androidx.compose.ui.geometry.Rect(0f, top, width, bottom)
    )
}

/**
 * Rows taken from each side of a tile seam when a bubble crosses it, as a share of the page width
 * (the tallest sound effect the magnifier takes is half the width).
 */
private const val STRIP_SEAM_REACH = 0.62f

/**
 * Draws a strip page's tiles stacked edge to edge. Destination rows are rounded from the
 * cumulative source height, so adjacent tiles share exact pixel boundaries (no seams).
 */
@Composable
private fun StripPageTiles(page: StripPageImage, colorFilter: ColorFilter? = null) {
    val images = remember(page) { page.tiles.map { it.asImageBitmap() } }
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .bubbleTarget { size ->
                // Same rows as drawn below: each tile is its own piece.
                val k = size.height / page.height.coerceAtLeast(1)
                var srcTop = 0
                page.tiles.mapIndexed { i, tile ->
                    val top = (srcTop * k).roundToInt().toFloat()
                    val bottom = ((srcTop + tile.height) * k).roundToInt().toFloat()
                    val tileTop = srcTop
                    srcTop += tile.height
                    BubbleMagnifierState.Piece(
                        tile,
                        PixelRect.full(tile.width, tile.height),
                        androidx.compose.ui.geometry.Rect(0f, top, size.width, bottom),
                        across = { atTop ->
                            val below = if (atTop) i else i + 1
                            val seamY = if (atTop) tileTop else tileTop + tile.height
                            stripSeamPiece(page, below, seamY, k, size.width)
                        }
                    )
                }
            }
    ) {
        val outW = size.width.roundToInt()
        val k = size.height / page.height.coerceAtLeast(1)
        var srcTop = 0
        images.forEachIndexed { i, image ->
            val tile = page.tiles[i]
            val top = (srcTop * k).roundToInt()
            val bottom = ((srcTop + tile.height) * k).roundToInt()
            drawImage(
                image = image,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(tile.width, tile.height),
                dstOffset = IntOffset(0, top),
                dstSize = IntSize(outW, (bottom - top).coerceAtLeast(1)),
                colorFilter = colorFilter,
                filterQuality = FilterQuality.High
            )
            srcTop += tile.height
        }
    }
}

@Composable
private fun StripPagePlaceholder(pageIndex: Int) {
    // Spinner stays near the top of very tall placeholders so it's visible while scrolling in.
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val spinnerTop = minOf(maxHeight / 2, 240.dp)
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = (spinnerTop - 24.dp).coerceAtLeast(0.dp)),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PaperLoadingIndicator()
            Text(
                text = "${pageIndex + 1}",
                fontFamily = PaperFonts.UiSans,
                fontSize = 12.sp,
                color = PaperColors.QuietText
            )
        }
    }
}

@Composable
private fun PageErrorTile(
    message: String,
    onDarkSurround: Boolean,
    onRetry: () -> Unit
) {
    val fg = if (onDarkSurround) PaperPalettes.Light.coverPaper else PaperColors.Ink
    Column(
        modifier = Modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = message,
            fontFamily = PaperFonts.UiSans,
            fontSize = 13.sp,
            color = fg
        )
        OutlinedButton(onClick = onRetry) {
            Text("Retry", fontFamily = PaperFonts.Literary, color = fg)
        }
    }
}
