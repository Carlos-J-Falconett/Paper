package com.paper.reader.reader.common

import com.paper.reader.core.ui.PaperBusyBook
import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.widthIn
import kotlinx.coroutines.flow.first
import android.app.Activity
import android.graphics.Bitmap
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.paper.reader.AppContainer
import com.paper.reader.core.domain.EpubHighlightRepository
import com.paper.reader.core.domain.FlagSyncOutcome
import com.paper.reader.core.domain.PageBookmark
import com.paper.reader.core.domain.PageBookmarkRepository
import com.paper.reader.core.domain.ReadingContext
import com.paper.reader.core.domain.ReadingDomainBuilder
import com.paper.reader.core.domain.ReadingLogMeta
import com.paper.reader.core.domain.ReadingLogRepository
import com.paper.reader.core.domain.ReadingTracker
import com.paper.reader.core.domain.MediaClassifier
import com.paper.reader.core.model.BookPaging
import com.paper.reader.core.convert.ConversionRepository
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.MetadataKeys
import com.paper.reader.core.model.NOT_CONNECTED_TO_SERVER_MESSAGE
import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.PageLayout
import com.paper.reader.core.model.PageLayoutMode
import com.paper.reader.core.model.PageTurnInput
import com.paper.reader.core.model.ReadMode
import com.paper.reader.core.model.ReaderSettings
import com.paper.reader.core.model.ResolvedTitleMetadata
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.TitleMetadataModel
import com.paper.reader.core.model.resolveServerItemOpenTarget
import com.paper.reader.core.network.ServerException
import com.paper.reader.core.storage.EpubChapterItem
import com.paper.reader.core.storage.ReaderSnapshotInfo
import com.paper.reader.core.storage.SnapshotLayout
import com.paper.reader.core.ui.PaperLoadingIndicator
import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.EditTitleMetadataDialog
import com.paper.reader.core.ui.ReaderFlagDialog
import com.paper.reader.core.ui.LocalFoldState
import com.paper.reader.core.ui.NightLightOverlay
import com.paper.reader.core.ui.PaperButton
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFlaggedTag
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import com.paper.reader.core.ui.PaperThemes
import com.paper.reader.core.ui.PaperThinProgressLine
import com.paper.reader.core.ui.ReaderDisplayMetrics
import com.paper.reader.core.ui.computeReaderDisplayMetrics
import com.paper.reader.reader.comic.LocalComicDisplay
import com.paper.reader.reader.comic.CbzPageSource
import com.paper.reader.reader.comic.ComicPageReader
import com.paper.reader.reader.comic.FilePageSource
import com.paper.reader.reader.comic.ServerPageSource
import com.paper.reader.reader.epub.EpubBookmarkJump
import com.paper.reader.reader.epub.EpubHighlightController
import com.paper.reader.reader.epub.EpubLayout
import com.paper.reader.reader.epub.EpubNavigation
import com.paper.reader.reader.epub.LocalEpubReaderView
import com.paper.reader.reader.epub.StreamedEpubReaderView
import com.paper.reader.reader.pdf.PdfReaderView
import com.paper.reader.reader.pdf.rememberPdfPageColorFilter
import com.paper.reader.reader.text.PaperTextReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

data class AdjacentItem(
    val title: String,
    val target: OpenTarget,
    val serverItemForPrefetch: ServerItemModel? = null
)

/**
 * Shared Reader Host managing local & streamed readers, progress debouncing + save-on-exit,
 * Night Light overlay, adjacent series navigation, next-chapter prefetch, and reader options menu
 * (01 §6, 03 §§5, 6, 10, 04 §§1, 9, 11).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReaderHostScreen(
    initialTarget: OpenTarget,
    container: AppContainer,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val conversionJobs by container.conversionRepository.jobs.collectAsState()
    LaunchedEffect(Unit) {
        container.conversionRepository.finished.collect { job ->
            when (val state = job.state) {
                is ConversionRepository.State.Done ->
                    snackbarHostState.showSnackbar("\"${job.title}\" is ready as EPUB on your shelf.")
                is ConversionRepository.State.Failed -> snackbarHostState.showSnackbar(state.message)
                else -> Unit
            }
        }
    }
    val globalSettings by container.preferencesStore.readerSettingsFlow.collectAsState(initial = ReaderSettings())
    val allChapters by container.libraryRepository.chaptersFlow.collectAsState()
    val allSeries by container.libraryRepository.seriesFlow.collectAsState()
    val titleMetadata by container.titleMetadataRepository.metadataFlow.collectAsState()
    val allServerItems by container.libraryRepository.serverItemsFlow.collectAsState()
    val serverReachable by container.catalogRepository.serverReachable.collectAsState()

    var activeTarget by remember(initialTarget) { mutableStateOf(initialTarget) }
    // Crossing into the next or previous chapter: where it opens, and the title card that covers
    // the switch until its first page is drawn.
    var arrivalEdge by remember { mutableStateOf<ChapterEdge?>(null) }
    var chapterCard by remember { mutableStateOf<ChapterCard?>(null) }
    val chapterCardAlpha = remember { Animatable(0f) }
    var currentChapter by remember(activeTarget) { mutableStateOf<ChapterModel?>(null) }
    var currentServerItem by remember(activeTarget) { mutableStateOf<ServerItemModel?>(null) }
    var isLoadingItem by remember(activeTarget) { mutableStateOf(true) }

    var position by remember(activeTarget) { mutableIntStateOf(0) }
    var totalCount by remember(activeTarget) { mutableIntStateOf(0) }
    var chromeVisible by remember(activeTarget) { mutableStateOf(false) }
    var showOptionsMenu by remember { mutableStateOf(false) }
    var showFlagDialog by remember { mutableStateOf(false) }
    var showTagEditor by remember { mutableStateOf(false) }
    var showBookmarksDialog by remember { mutableStateOf(false) }
    var showChaptersDialog by remember { mutableStateOf(false) }
    var epubChapters by remember(activeTarget) { mutableStateOf<List<EpubChapterItem>>(emptyList()) }
    var silentJumpTarget by remember(activeTarget) { mutableStateOf<Int?>(null) }
    var initialEpubSubFraction by remember(activeTarget) { mutableFloatStateOf(0f) }
    var epubBookmarkJump by remember(activeTarget) { mutableStateOf<EpubBookmarkJump?>(null) }
    var nonEpubJumpSeq by remember(activeTarget) { mutableIntStateOf(0) }
    var prefetchedNextChapterId by remember(activeTarget) { mutableStateOf<String?>(null) }
    var longStripDetected by remember(activeTarget) { mutableStateOf(false) }
    val pageTurnController = remember { PageTurnController() }
    var showReaderSettings by remember { mutableStateOf(false) }
    val themeId by container.preferencesStore.appThemeFlow.collectAsState(initial = PaperThemes.SYSTEM_ID)
    // Page within the current EPUB chapter and the chapter's page count (0 = not known yet).
    var epubChapterPage by remember(activeTarget) { mutableStateOf(0 to 0) }
    // Words on the EPUB page reported with epubChapterPage.
    var epubPageWords by remember(activeTarget) { mutableIntStateOf(0) }

    val liveServerItem = currentServerItem?.let { cur ->
        allServerItems.firstOrNull { it.id == cur.id } ?: cur
    }

    val fold = LocalFoldState.current
    // What the reader says it shows: two facing pages, or a double-page image.
    var readerShowsTwoPages by remember(activeTarget) { mutableStateOf(false) }

    // The open title's type/genres; its reading direction replaces the global manga direction.
    val readerMetadata = remember(currentChapter, liveServerItem, allServerItems, allSeries, allChapters, titleMetadata) {
        resolveReaderMetadata(currentChapter, liveServerItem, allServerItems, allSeries, allChapters, titleMetadata)
    }
    val settings = remember(globalSettings, readerMetadata) {
        if (readerMetadata == null) {
            globalSettings
        } else {
            globalSettings.copy(
                mangaDirection = readerMetadata.effectiveDirection,
                // A direction the user picked for this title wins over long-strip detection.
                longStripAutoDetect = globalSettings.longStripAutoDetect && readerMetadata.directionOverride == null
            )
        }
    }
    val effectiveNightLightOn = rememberNightLightActive(settings)
    val resolvedThemeId = PaperThemes.resolve(themeId, isSystemInDarkTheme()).id

    val readingLogMeta = remember(activeTarget, currentChapter, liveServerItem, allSeries, readerMetadata) {
        ReadingLogMeta.resolve(activeTarget, currentChapter, liveServerItem, allSeries, readerMetadata)
    }
    val latestLogMeta by rememberUpdatedState(readingLogMeta)
    val latestEffectiveNightLight by rememberUpdatedState(effectiveNightLightOn)
    val latestResolvedThemeId by rememberUpdatedState(resolvedThemeId)
    val latestIsUnfoldedSpread by rememberUpdatedState(readerShowsTwoPages && fold.isWide)

    val activeLogItemKey = remember(activeTarget) {
        when (val t = activeTarget) {
            is OpenTarget.LocalChapter -> ReadingLogRepository.chapterKey(t.chapterId)
            is OpenTarget.StreamPages -> ReadingLogRepository.serverKey(t.serverItemId)
            is OpenTarget.StreamEpub -> ReadingLogRepository.serverKey(t.serverItemId)
            else -> null
        }
    }

    // Page-level bookmarks for the currently open book or manga chapter.
    val bookmarkItemKey = remember(activeTarget, currentChapter?.remoteId) {
        PageBookmarkRepository.itemKeyFor(activeTarget, currentChapter)
    }
    val itemBookmarks by remember(bookmarkItemKey) {
        if (bookmarkItemKey != null) container.pageBookmarks.observeForItem(bookmarkItemKey)
        else kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsState(initial = emptyList())

    // User-flagged non-chapter pages for the currently open item.
    val itemFlaggedPages by remember(bookmarkItemKey) {
        if (bookmarkItemKey != null) container.flaggedPages.observeForItem(bookmarkItemKey)
        else kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    val userExcludedPages = remember(itemFlaggedPages) {
        itemFlaggedPages.filter { !it.isEpub }.map { it.pageIndex }.toSet()
    }
    var visibleOriginalPages by remember(activeTarget) { mutableStateOf<List<Int>>(emptyList()) }
    val reportVisiblePages = remember(activeTarget) { { pages: List<Int> -> visibleOriginalPages = pages } }

    // EPUB highlights & text-bubble notes (also silently logged to reading_log for the Yearly Recap).
    val epubBookKey = remember(activeTarget, currentChapter?.remoteId) {
        EpubHighlightRepository.bookKeyFor(activeTarget, currentChapter)
    }
    val bookHighlights by remember(epubBookKey) {
        if (epubBookKey != null) container.epubHighlights.observeForBook(epubBookKey)
        else kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    val epubHighlightController = remember(epubBookKey, activeLogItemKey, bookHighlights) {
        epubBookKey?.let { bKey ->
            EpubHighlightController(
                highlights = bookHighlights,
                onAddHighlight = { spineIdx, blockIdx, startOff, endBlockIdx, endOff, selected, note, color ->
                    container.epubHighlights.addHighlight(
                        bookKey = bKey,
                        logItemKey = activeLogItemKey,
                        logMeta = latestLogMeta,
                        spineIndex = spineIdx,
                        blockIndex = blockIdx,
                        startOffset = startOff,
                        endBlockIndex = endBlockIdx,
                        endOffset = endOff,
                        selectedText = selected,
                        note = note,
                        color = color
                    )
                },
                onUpdateNote = { id, note ->
                    container.epubHighlights.updateNote(id, activeLogItemKey, latestLogMeta, note)
                },
                onUpdateColor = { id, color ->
                    container.epubHighlights.updateColor(id, color)
                },
                onDeleteHighlight = { id ->
                    container.epubHighlights.deleteHighlight(id)
                }
            )
        }
    }

    // Reading stats: page turns, words, progress, rereads, and hidden recap habits, logged per day.
    val readingTracker = remember(activeTarget) {
        val key = when (val t = activeTarget) {
            is OpenTarget.LocalChapter -> ReadingLogRepository.chapterKey(t.chapterId)
            is OpenTarget.StreamPages -> ReadingLogRepository.serverKey(t.serverItemId)
            is OpenTarget.StreamEpub -> ReadingLogRepository.serverKey(t.serverItemId)
            else -> null
        }
        key?.let { k ->
            ReadingTracker(
                onRead = { delta ->
                    val ctx = ReadingContext(
                        nightLightActive = latestEffectiveNightLight,
                        resolvedThemeId = latestResolvedThemeId,
                        isUnfoldedSpread = latestIsUnfoldedSpread,
                        isOffline = !container.networkMonitor.hasActiveNetwork()
                    )
                    container.readingLog.record(k, delta, latestLogMeta, ctx)
                }
            )
        }
    }
    val latestReadingTracker by rememberUpdatedState(readingTracker)
    val latestStoryKey by rememberUpdatedState(latestLogMeta?.storyKey)

    // Hidden undisturbed reading session & foreground dwell lifecycle:
    // - Backgrounding / locking the screen flushes foreground dwell and ends the undisturbed session.
    // - Returning to foreground restarts the dwell clock without counting backgrounded time.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        if (!isLoadingItem) {
            latestReadingTracker?.onPaused()
            container.readingLog.endUndisturbedSession(ReadingLogRepository.END_REASON_BACKGROUNDED)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!isLoadingItem) {
            latestReadingTracker?.onResumed()
        }
    }
    // Reader exit closes the undisturbed session; chapter-to-chapter navigation within the same
    // story keeps the undisturbed session seamlessly alive across `activeTarget` changes.
    DisposableEffect(Unit) {
        onDispose {
            latestReadingTracker?.flushActiveTime(endUndisturbedReason = ReadingLogRepository.END_REASON_READER_CLOSED)
            container.readingLog.endUndisturbedSession(ReadingLogRepository.END_REASON_READER_CLOSED)
        }
    }

    val reportZoomUse = remember(activeLogItemKey) {
        {
            latestReadingTracker?.touchActivity()
            container.readingLog.touchUndisturbedActivity(latestStoryKey)
            activeLogItemKey?.let { key ->
                container.readingLog.recordZoomUse(key, latestLogMeta)
            }
            Unit
        }
    }
    val readsEpub = activeTarget is OpenTarget.StreamEpub ||
        (activeTarget is OpenTarget.LocalChapter && currentChapter?.kind == ChapterKind.EPUB)
    // Pages and comics: the page index itself. Only once the saved position has been restored.
    LaunchedEffect(readingTracker, position, totalCount, isLoadingItem, readsEpub) {
        if (isLoadingItem || readsEpub) return@LaunchedEffect
        val chapterTitle = latestLogMeta?.itemTitle
        val pendingJump = silentJumpTarget
        if (pendingJump != null) {
            val p = if (totalCount > 0) ((position + 1f) / totalCount).coerceIn(0f, 1f) else -1f
            readingTracker?.onJump(position, progress = p, chapterIndex = 0, chapterTitle = chapterTitle)
            if (position == pendingJump) silentJumpTarget = null
        } else {
            readingTracker?.onPage(position, totalCount, chapterIndex = 0, chapterTitle = chapterTitle)
        }
    }
    // EPUB: position is the chapter; pages are counted within chapters and across chapter turns.
    val epubWalk = remember(activeTarget) { IntArray(3) { -1 } } // last spine, last page, running index
    LaunchedEffect(readingTracker, position, epubChapterPage, isLoadingItem, readsEpub) {
        val (page, pages) = epubChapterPage
        if (isLoadingItem || !readsEpub || readingTracker == null || pages <= 0) return@LaunchedEffect
        val spine = position
        val (lastSpine, lastPage) = epubWalk[0] to epubWalk[1]
        fun epubTitleOf(spineIdx: Int): String =
            epubChapters.firstOrNull { it.spineIndex == spineIdx }?.title?.takeIf { it.isNotBlank() }
                ?: "Chapter ${spineIdx + 1}"
        // How far through the book: whole chapters before this one, plus the way through this one.
        val through = if (totalCount > 0) ((spine + (page + 1f) / pages) / totalCount).coerceIn(0f, 1f) else -1f
        val pendingJump = silentJumpTarget
        if (pendingJump != null) {
            // Explicit chapter fast-forward or bookmark jump: update the progress anchor without
            // logging any skipped pages, words, or completion into reading stats.
            epubWalk[0] = spine
            epubWalk[1] = page
            if (epubWalk[2] < 0) epubWalk[2] = 0
            readingTracker.onJump(
                epubWalk[2],
                progress = through,
                chapterIndex = spine,
                chapterTitle = epubTitleOf(spine)
            )
            if (spine == pendingJump) silentJumpTarget = null
            return@LaunchedEffect
        }
        val crossedToNextChapter = lastSpine >= 0 && spine == lastSpine + 1
        epubWalk[2] = when {
            epubWalk[2] < 0 -> 0
            spine == lastSpine -> epubWalk[2] + (page - lastPage)
            spine == lastSpine + 1 -> epubWalk[2] + 1 + page
            spine == lastSpine - 1 -> epubWalk[2] - 1
            spine > lastSpine -> epubWalk[2] + ReadingTracker.MAX_STEP + 1 // A jump: not read.
            else -> epubWalk[2] - 1
        }
        epubWalk[0] = spine
        epubWalk[1] = page
        val attributedSpine = if (crossedToNextChapter) lastSpine else spine
        readingTracker.onPage(
            index = epubWalk[2],
            count = 0,
            words = epubPageWords,
            progress = through,
            chapterIndex = attributedSpine,
            chapterTitle = epubTitleOf(attributedSpine),
            chapterCompleted = crossedToNextChapter,
            nextChapterIndex = spine,
            nextChapterTitle = epubTitleOf(spine)
        )
        if (totalCount > 0 && spine >= totalCount - 1 && page >= pages - 1) {
            readingTracker.onFinished(chapterIndex = spine, chapterTitle = epubTitleOf(spine))
        }
    }

    // Comic crop/split/pairing/image settings: the title's own, else the global ones.
    val comicDisplayPrefs by container.preferencesStore.comicDisplayFlow.collectAsState(initial = null)
    fun setTitleDirection(direction: MangaDirection?) {
        val key = readerMetadata?.key ?: return
        container.appScope.launch { container.titleMetadataRepository.setDirectionOverride(key, direction) }
    }
    fun onLongStripResult(detected: Boolean) {
        longStripDetected = detected
        val meta = readerMetadata ?: return
        if (detected && !meta.categoryUserSet && meta.directionOverride == null &&
            (meta.category == ContentCategory.MANGA || meta.category == ContentCategory.COMIC)
        ) {
            container.appScope.launch {
                container.titleMetadataRepository.recordAutoCategory(meta.key, ContentCategory.MANHWA)
            }
        }
    }

    fun onPageLayoutResult(layout: PageLayout, pageCount: Int) {
        val meta = readerMetadata ?: return
        if (meta.category.isBookFamily) return
        container.appScope.launch { container.titleMetadataRepository.recordLayout(meta.key, layout, pageCount) }
    }

    // Load active target from DB and immediately record lastOpened/streamOpened
    LaunchedEffect(activeTarget) {
        isLoadingItem = true
        val edge = arrivalEdge
        var finishedInLibrary = false
        val historyKeys = mutableListOf<String>()
        when (val t = activeTarget) {
            is OpenTarget.LocalChapter -> {
                val ch = container.libraryRepository.getChapter(t.chapterId)
                val si = ch?.remoteId?.let { container.libraryRepository.getServerItem(it) }
                currentChapter = ch
                currentServerItem = si
                if (ch != null) {
                    historyKeys += ReadingLogRepository.chapterKey(ch.id)
                    ch.remoteId?.let { historyKeys += ReadingLogRepository.serverKey(it) }
                    finishedInLibrary = ch.pageCount > 0 &&
                        ((ch.lastPosition + 1f) / ch.pageCount) >= ReadingDomainBuilder.COMPLETION_THRESHOLD
                    position = t.initialPage?.coerceAtLeast(0)
                        ?: arrivalPosition(ch.lastPosition, ch.pageCount, edge)
                    initialEpubSubFraction = t.initialSubFraction?.coerceIn(0f, 1f) ?: 0f
                    totalCount = ch.pageCount.coerceAtLeast(0)
                    container.progressRepository.markChapterOpened(ch.id, ch.pageCount)
                    // Prefetch next 3 missing chapters if reading a downloaded server series (03 §10)
                    container.downloadRepository.prefetchNextThreeInSeries(ch)
                }
            }
            is OpenTarget.StreamPages -> {
                val item = container.libraryRepository.getServerItem(t.serverItemId)
                currentChapter = null
                currentServerItem = item
                if (item != null) {
                    historyKeys += ReadingLogRepository.serverKey(item.id)
                    allChapters.firstOrNull { it.remoteId == item.id }?.let {
                        historyKeys += ReadingLogRepository.chapterKey(it.id)
                    }
                    val count = item.effectivePageCount
                    finishedInLibrary = count > 0 &&
                        ((item.streamPosition + 1f) / count) >= ReadingDomainBuilder.COMPLETION_THRESHOLD
                    position = t.initialPage?.coerceAtLeast(0)
                        ?: arrivalPosition(item.streamPosition, count, edge)
                    totalCount = count.coerceAtLeast(0)
                    container.progressRepository.markServerItemOpened(item.id, count)
                }
            }
            is OpenTarget.StreamEpub -> {
                val item = container.libraryRepository.getServerItem(t.serverItemId)
                currentChapter = null
                currentServerItem = item
                if (item != null) {
                    historyKeys += ReadingLogRepository.serverKey(item.id)
                    allChapters.firstOrNull { it.remoteId == item.id }?.let {
                        historyKeys += ReadingLogRepository.chapterKey(it.id)
                    }
                    val count = item.effectivePageCount
                    finishedInLibrary = count > 0 &&
                        ((item.streamPosition + 1f) / count) >= ReadingDomainBuilder.COMPLETION_THRESHOLD
                    position = t.initialPage?.coerceAtLeast(0)
                        ?: arrivalPosition(item.streamPosition, count, edge)
                    initialEpubSubFraction = t.initialSubFraction?.coerceIn(0f, 1f) ?: 0f
                    totalCount = count.coerceAtLeast(0)
                    container.progressRepository.markServerItemOpened(item.id, count)
                }
            }
            else -> Unit
        }
        val loggedFinished = container.readingLog.hasBeenFinished(historyKeys)
        readingTracker?.configure(
            previouslyFinished = loggedFinished,
            alreadyCompletedInLibrary = finishedInLibrary,
            restarted = finishedInLibrary && edge == ChapterEdge.NEXT
        )
        arrivalEdge = null
        isLoadingItem = false
    }

    // Immediate progress flush whenever leaving or switching chapters (01 §6, 04 §1)
    DisposableEffect(activeTarget) {
        onDispose {
            if (isLoadingItem) return@onDispose
            readingTracker?.flushActiveTime()
            val pos = position
            val count = totalCount
            when (val t = activeTarget) {
                is OpenTarget.LocalChapter -> {
                    container.appScope.launch {
                        container.progressRepository.saveChapterPositionImmediate(t.chapterId, pos, count)
                    }
                }
                is OpenTarget.StreamPages -> {
                    container.appScope.launch {
                        container.progressRepository.saveStreamPositionImmediate(t.serverItemId, pos, count)
                    }
                }
                is OpenTarget.StreamEpub -> {
                    container.appScope.launch {
                        container.progressRepository.saveStreamPositionImmediate(t.serverItemId, pos, count)
                    }
                }
                else -> Unit
            }
        }
    }

    // Resolve previous and next items within the same local or server series
    val (prevAdjacent, nextAdjacent) = remember(currentChapter, liveServerItem, allChapters, allServerItems, serverReachable) {
        resolveAdjacentItems(
            currentChapter = currentChapter,
            currentServerItem = liveServerItem,
            allChapters = allChapters,
            allServerItems = allServerItems,
            serverReachable = serverReachable
        )
    }

    // Cross-chapter stream prefetch: as the reader approaches the end of a streamed chapter
    // (final 5 pages, or past page 2 on short chapters), fetch the next chapter's manifest and
    // warm its pages into OkHttp's 500 MB disk cache so crossing chapters is instant!
    val density = LocalDensity.current
    val screenWidthPx = with(density) {
        androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp.toPx().toInt()
    }
    LaunchedEffect(position, totalCount, nextAdjacent, activeTarget) {
        val nearEnd = totalCount > 0 && (
            position >= (totalCount - 5).coerceAtLeast(0) ||
                (totalCount <= 12 && position >= 2)
            )
        if (activeTarget is OpenTarget.StreamPages && nearEnd) {
            val nextServer = nextAdjacent?.serverItemForPrefetch
            if (nextServer != null && nextServer.readMode == ReadMode.PAGES && prefetchedNextChapterId != nextServer.id) {
                prefetchedNextChapterId = nextServer.id
                launch {
                    runCatching {
                        val nextManifest = container.serverClient.fetchManifest(nextServer.id, nextServer.library)
                        val count = nextManifest.pageCount ?: nextManifest.pages?.size ?: 0
                        val warmLimit = if (count <= 25) count else 12
                        for (p in 0 until minOf(warmLimit, count)) {
                            container.serverClient.fetchStreamedPage(
                                itemId = nextServer.id,
                                pageIndex = p,
                                physicalWidthPx = screenWidthPx,
                                library = nextServer.library
                            )
                        }
                    }
                }
            }
        }
    }

    fun persistDebounced(newPos: Int, newTotal: Int = totalCount) {
        if (isLoadingItem) return
        position = newPos.coerceAtLeast(0)
        if (newTotal > 0) totalCount = newTotal
        when (val t = activeTarget) {
            is OpenTarget.LocalChapter ->
                container.progressRepository.scheduleChapterPositionSave(t.chapterId, position, totalCount)
            is OpenTarget.StreamPages ->
                container.progressRepository.scheduleStreamPositionSave(t.serverItemId, position, totalCount)
            is OpenTarget.StreamEpub ->
                container.progressRepository.scheduleStreamPositionSave(t.serverItemId, position, totalCount)
            else -> Unit
        }
    }

    fun switchToAdjacent(adj: AdjacentItem?, edge: ChapterEdge) {
        if (adj == null || chapterCard != null) return
        when (val nextTarget = adj.target) {
            is OpenTarget.Unavailable -> {
                scope.launch {
                    snackbarHostState.showSnackbar("${adj.title}: ${nextTarget.reason}")
                }
            }
            is OpenTarget.DownloadThenOpen -> {
                scope.launch {
                    val item = container.libraryRepository.getServerItem(nextTarget.serverItemId) ?: return@launch
                    container.downloadRepository.downloadItem(item)
                        .onSuccess { ch ->
                            chapterCard = ChapterCard(adj.title, edge)
                            chapterCardAlpha.animateTo(1f, tween(CHAPTER_CARD_IN_MS))
                            arrivalEdge = edge
                            activeTarget = OpenTarget.LocalChapter(ch.id)
                        }
                        .onFailure { err ->
                            val msg = if (err is ServerException && err.affectsGlobalReachability) {
                                "${adj.title}: $NOT_CONNECTED_TO_SERVER_MESSAGE"
                            } else {
                                err.message ?: "Download failed"
                            }
                            snackbarHostState.showSnackbar(msg)
                        }
                }
            }
            else -> scope.launch {
                // The page dims away under the next chapter's title before the switch, so the
                // reader never cuts to a bare loading screen.
                chapterCard = ChapterCard(adj.title, edge)
                chapterCardAlpha.animateTo(1f, tween(CHAPTER_CARD_IN_MS))
                arrivalEdge = edge
                activeTarget = nextTarget
            }
        }
    }

    val isManga = currentChapter?.isMangaLike == true || liveServerItem?.isMangaLike == true
    val isEpub = currentChapter?.kind == ChapterKind.EPUB || activeTarget is OpenTarget.StreamEpub
    val isText = currentChapter?.kind == ChapterKind.TEXT
    val isPdf = currentChapter?.kind == ChapterKind.PDF || (activeTarget is OpenTarget.StreamPages && !isManga)
    val isPageImages = activeTarget is OpenTarget.StreamPages ||
        currentChapter?.kind == ChapterKind.IMAGES || currentChapter?.kind == ChapterKind.CBZ
    val readsAsLongStrip = isPageImages && settings.longStripAutoDetect && longStripDetected
    val isRtlProgress = isManga && !readsAsLongStrip && settings.mangaDirection == MangaDirection.RIGHT_TO_LEFT

    // An EPUB with dozens of chapters in one file is a web novel compilation.
    LaunchedEffect(isEpub, totalCount, readerMetadata?.key) {
        val meta = readerMetadata ?: return@LaunchedEffect
        if (isEpub && totalCount >= MediaClassifier.WEB_NOVEL_MIN_CHAPTERS && !meta.categoryUserSet &&
            meta.category.isBookFamily && meta.category != ContentCategory.WEB_NOVEL
        ) {
            container.titleMetadataRepository.recordAutoCategory(meta.key, ContentCategory.WEB_NOVEL)
        }
    }

    val contentKind = when {
        isManga -> ReaderContentKind.MANGA
        isEpub -> ReaderContentKind.EPUB
        isText -> ReaderContentKind.TEXT
        isPdf -> ReaderContentKind.PDF
        else -> ReaderContentKind.PDF
    }

    val navTitle = liveServerItem?.displayChapterLabel?.takeIf { liveServerItem.seriesId != null }
        ?: currentChapter?.title
        ?: liveServerItem?.title
        ?: "Reader"

    val displayMetrics = remember(fold, settings.pageMargins) {
        computeReaderDisplayMetrics(fold, settings.pageMargins)
    }

    val isMissingTarget = !isLoadingItem && when (activeTarget) {
        is OpenTarget.LocalChapter -> currentChapter == null
        is OpenTarget.StreamPages, is OpenTarget.StreamEpub -> currentServerItem == null
        else -> true
    }

    // Immersive reading: hide chrome & system bars unless the user taps the center area,
    // opens settings/menus/dialogs, uses tabletop posture, or encounters a missing item.
    val effectiveChromeVisible = chromeVisible ||
        showReaderSettings ||
        showOptionsMenu ||
        showFlagDialog ||
        showBookmarksDialog ||
        showChaptersDialog ||
        fold.isTabletop ||
        isMissingTarget

    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }

    // Synchronize system status & navigation bars with chrome visibility; always restore on exit.
    LaunchedEffect(activity, effectiveChromeVisible) {
        val window = activity?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (effectiveChromeVisible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(activity) {
        onDispose {
            val window = activity?.window ?: return@onDispose
            WindowCompat.getInsetsController(window, window.decorView)
                .show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            applyWindowBrightness(window, WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }
    }
    DisposableEffect(activity, settings.keepScreenAwake) {
        val window = activity?.window
        if (window != null) {
            if (settings.keepScreenAwake) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        onDispose { }
    }
    // Live drag override so sliding brightness in the reader chrome or View Settings responds
    // instantaneously on the screen backlight without modifying the device's system brightness.
    var liveBrightnessDrag by remember { mutableStateOf<Float?>(null) }
    val activeReaderBrightness = liveBrightnessDrag ?: settings.readerBrightness
    DisposableEffect(activity, activeReaderBrightness) {
        val window = activity?.window
        if (window != null) {
            val target = if (activeReaderBrightness in ReaderSettings.MIN_READER_BRIGHTNESS..ReaderSettings.MAX_READER_BRIGHTNESS) {
                activeReaderBrightness
            } else {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            applyWindowBrightness(window, target)
        }
        onDispose { }
    }

    // Foldables: show what's being read on the outer screen, for the people across from you.
    val outerScreenCover by container.preferencesStore.outerScreenCoverFlow.collectAsState(initial = false)
    val outerItem = liveServerItem ?: currentChapter?.remoteId?.let { rid -> allServerItems.firstOrNull { it.id == rid } }
    val outerSeriesTitle = outerItem?.seriesName?.takeIf { it.isNotBlank() }
        ?: currentChapter?.seriesLocalId?.let { sid -> allSeries.firstOrNull { it.localId == sid }?.title }
    val coverRevision by container.coverRepository.revision.collectAsState()
    val outerCover by produceState<Bitmap?>(null, outerScreenCover, currentChapter?.id, outerItem?.id, coverRevision) {
        if (!outerScreenCover) return@produceState
        val chapterSource = currentChapter?.let { CoverSource.LocalChapter(it.id) }
            ?: outerItem?.let { CoverSource.RemoteItem(it.id, it.library) }
        val seriesSource = outerItem?.seriesId?.let { CoverSource.SeriesFallback("ms:$it", emptyList()) }
            ?: currentChapter?.seriesLocalId?.let { CoverSource.SeriesFallback("ml:$it", emptyList()) }
        val repo = container.coverRepository
        // A chapter's own first page is often a credits page: prefer a found volume or series cover.
        val source = when {
            chapterSource != null && repo.hasOnlineCover(chapterSource) -> chapterSource
            seriesSource != null && repo.hasOnlineCover(seriesSource) -> seriesSource
            else -> chapterSource
        }
        value = source?.let { runCatching { repo.loadCover(it) }.getOrNull() } ?: value
    }
    val outerContent = OuterCoverContent(
        cover = outerCover,
        title = outerSeriesTitle ?: outerItem?.title ?: currentChapter?.title ?: "",
        subtitle = when {
            outerSeriesTitle != null -> outerItem?.displayChapterLabel ?: currentChapter?.title
            else -> outerItem?.author
        },
        background = PaperColors.ReadingPage,
        ink = PaperColors.Ink,
        quiet = PaperColors.QuietText
    )
    OuterScreenCoverEffect(
        activity = activity,
        enabled = outerScreenCover && !isLoadingItem && (currentChapter != null || outerItem != null),
        content = outerContent,
        keepAwake = settings.keepScreenAwake
    )

    BackHandler(enabled = showReaderSettings) {
        showReaderSettings = false
    }

    // Tabletop posture (half-folded, standing): the page ends at the hinge and the progress and
    // chapter controls fill the lower half, like a laptop's screen and keyboard.
    var contentTopPx by remember { mutableFloatStateOf(0f) }
    val tabletopContentHeight = fold.horizontalHingeTop
        ?.takeIf { fold.isTabletop && it > contentTopPx }
        ?.let { with(density) { (it - contentTopPx).toDp() } }

    val readerBackdrop = if (isManga) PaperColors.ComicSurround else PaperColors.ReadingPage

    val safeTotal = totalCount.coerceAtLeast(0)
    val (chapterPage, chapterPages) = epubChapterPage
    val progressFraction = when {
        safeTotal <= 0 -> 0f
        isEpub && chapterPages > 1 ->
            ((position.toFloat() + (chapterPage + 1).toFloat() / chapterPages.toFloat()) / safeTotal.toFloat())
                .coerceIn(0f, 1f)
        else -> ((position + 1).toFloat() / safeTotal.toFloat()).coerceIn(0f, 1f)
    }
    val progressLabel = when {
        safeTotal <= 0 -> "Loading…"
        isEpub && chapterPages > 1 ->
            "Chapter ${position + 1} of $safeTotal · Page ${chapterPage + 1} of $chapterPages"
        isEpub -> "Chapter ${position + 1} of $safeTotal"
        else -> "${position + 1} of $safeTotal"
    }

    val comicDisplay = if (isManga) comicDisplayPrefs?.effectiveFor(readerMetadata?.key) else null
    val renderReaderContent: @Composable () -> Unit = {
        if (isLoadingItem || (isManga && comicDisplayPrefs == null)) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PaperLoadingIndicator()
            }
        } else {
            when (activeTarget) {
                is OpenTarget.LocalChapter -> {
                    val ch = currentChapter
                    if (ch == null) {
                        ReaderMissingState("Book could not be found.")
                    } else {
                        val routerKey = if (ch.kind == ChapterKind.EPUB) activeTarget else Pair(activeTarget, nonEpubJumpSeq)
                        key(routerKey) {
                            LocalChapterReaderRouter(
                                chapter = ch,
                                container = container,
                                settings = settings,
                                displayMetrics = displayMetrics,
                                position = position,
                                previousTitle = prevAdjacent?.title,
                                nextTitle = nextAdjacent?.title,
                                onPageCountResolved = { count ->
                                    if (count > 0) {
                                        totalCount = count
                                        persistDebounced(position.coerceIn(0, count - 1), count)
                                    }
                                },
                                onPositionChanged = { newPos -> persistDebounced(newPos) },
                                onTextScaleChanged = { scale ->
                                    scope.launch { container.preferencesStore.setTextScale(scale) }
                                },
                                onNavigatePrevious = { switchToAdjacent(prevAdjacent, ChapterEdge.PREVIOUS) },
                                onNavigateNext = { switchToAdjacent(nextAdjacent, ChapterEdge.NEXT) },
                                onLongStripDetected = { onLongStripResult(it) },
                                onPageLayoutDetected = { layout, pages -> onPageLayoutResult(layout, pages) },
                                onEpubChapterPage = { page, count -> epubChapterPage = page to count },
                                onEpubPageWords = { words -> epubPageWords = words },
                                onEpubChaptersResolved = { epubChapters = it },
                                epubInitialFraction = initialEpubSubFraction,
                                epubBookmarkJump = epubBookmarkJump,
                                epubHighlightController = epubHighlightController,
                                userExcludedPages = userExcludedPages
                            )
                        }
                    }
                }
                is OpenTarget.StreamPages -> {
                    val item = currentServerItem
                    if (item == null) {
                        ReaderMissingState("Server item not found.")
                    } else {
                        key(activeTarget, nonEpubJumpSeq) {
                            StreamedPagesHost(
                                item = item,
                                container = container,
                                settings = settings,
                                initialPage = position,
                                previousTitle = prevAdjacent?.title,
                                nextTitle = nextAdjacent?.title,
                                onPageCountResolved = { count ->
                                    if (count > 0) {
                                        totalCount = count
                                        persistDebounced(position.coerceIn(0, count - 1), count)
                                    }
                                },
                                onPositionChanged = { newPos -> persistDebounced(newPos) },
                                onDownloadFallbackReady = { chapterId ->
                                    activeTarget = OpenTarget.LocalChapter(chapterId)
                                },
                                onNavigatePrevious = { switchToAdjacent(prevAdjacent, ChapterEdge.PREVIOUS) },
                                onNavigateNext = { switchToAdjacent(nextAdjacent, ChapterEdge.NEXT) },
                                onLongStripDetected = { onLongStripResult(it) },
                                onPageLayoutDetected = { layout, pages -> onPageLayoutResult(layout, pages) },
                                userExcludedPages = userExcludedPages
                            )
                        }
                    }
                }
                is OpenTarget.StreamEpub -> {
                    val item = currentServerItem
                    if (item == null) {
                        ReaderMissingState("Server item not found.")
                    } else {
                        key(activeTarget) {
                            StreamedEpubReaderView(
                                serverItemId = item.id,
                                library = item.library,
                                serverClient = container.serverClient,
                                spineIndex = position,
                                textScale = settings.textScale,
                                onSpineCountResolved = { count ->
                                    if (count > 0) {
                                        totalCount = count
                                        persistDebounced(position.coerceIn(0, count - 1), count)
                                    }
                                },
                                onSpineIndexChanged = { idx -> persistDebounced(idx) },
                                onServerError = { err -> container.catalogRepository.reportServerError(err) },
                                layout = settings.epubLayout(displayMetrics),
                                navigation = EpubNavigation(
                                    previousItemTitle = prevAdjacent?.title,
                                    nextItemTitle = nextAdjacent?.title,
                                    onPreviousItem = { switchToAdjacent(prevAdjacent, ChapterEdge.PREVIOUS) },
                                    onNextItem = { switchToAdjacent(nextAdjacent, ChapterEdge.NEXT) },
                                    onChapterPage = { page, count -> epubChapterPage = page to count },
                                    onPageWords = { words -> epubPageWords = words },
                                    initialChapterFraction = initialEpubSubFraction,
                                    bookmarkJump = epubBookmarkJump,
                                    onChaptersResolved = { epubChapters = it }
                                ),
                                streamedBookCache = container.streamedBookCache,
                                expectedFileSize = item.size,
                                highlightController = epubHighlightController
                            )
                        }
                    }
                }
                else -> ReaderMissingState("This item cannot be opened.")
            }
        }
    }

    val renderTopBar: @Composable (Modifier) -> Unit = { barMod ->
        Column(modifier = barMod.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PaperColors.Chrome.copy(alpha = 0.97f))
                    .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
                    .padding(
                        horizontal = if (displayMetrics.compactChrome) 2.dp else 4.dp,
                        vertical = 4.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = PaperColors.Ink)
                }
                Text(
                    text = navTitle,
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = if (displayMetrics.compactChrome) 15.sp else 16.sp,
                    color = PaperColors.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isEpub && epubChapters.isNotEmpty() && !isLoadingItem) {
                    IconButton(onClick = { showChaptersDialog = true }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.FormatListBulleted,
                            contentDescription = "Chapters",
                            tint = PaperColors.Ink
                        )
                    }
                }
                val currentSubPage = if (isEpub) epubChapterPage.first else 0
                val isCurrentPageBookmarked = itemBookmarks.any {
                    it.pageIndex == position && (!isEpub || it.subPage == currentSubPage)
                }
                if (bookmarkItemKey != null && !isLoadingItem) {
                    IconButton(
                        onClick = {
                            val modeAndId = PageBookmarkRepository.targetModeAndId(activeTarget) ?: return@IconButton
                            val storyTitle = readingLogMeta?.storyTitle?.takeIf { it.isNotBlank() } ?: navTitle
                            val chapterLabel = liveServerItem?.displayChapterLabel?.takeIf { liveServerItem.seriesId != null }
                                ?: currentChapter?.title?.takeIf { !it.equals(storyTitle, ignoreCase = true) }
                            val subCount = if (isEpub) epubChapterPage.second else 0
                            val bmTotal = if (isEpub) subCount else totalCount
                            val subFrac = if (isEpub) PageBookmarkRepository.epubSubFraction(currentSubPage, subCount) else 0f
                            scope.launch {
                                val added = container.pageBookmarks.toggleBookmark(
                                    itemKey = bookmarkItemKey,
                                    targetMode = modeAndId.first,
                                    targetId = modeAndId.second,
                                    pageIndex = position,
                                    subPage = currentSubPage,
                                    subFraction = subFrac,
                                    totalPages = bmTotal,
                                    storyTitle = storyTitle,
                                    chapterTitle = chapterLabel,
                                    isManga = isManga,
                                    isEpub = isEpub
                                )
                                val msg = if (added) {
                                    activeLogItemKey?.let { key ->
                                        container.readingLog.recordBookmarkAdded(key, latestLogMeta)
                                    }
                                    if (isEpub) "Bookmarked Ch. ${position + 1} · Page ${currentSubPage + 1}"
                                    else "Bookmarked Page ${position + 1}"
                                } else {
                                    "Bookmark removed"
                                }
                                snackbarHostState.showSnackbar(msg)
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (isCurrentPageBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                            contentDescription = if (isCurrentPageBookmarked) "Remove page bookmark" else "Bookmark this page",
                            tint = if (isCurrentPageBookmarked) PaperColors.AccentTeal else PaperColors.Ink
                        )
                    }
                }
                IconButton(onClick = { showReaderSettings = true }) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "View settings",
                        tint = PaperColors.Ink
                    )
                }
                if (bookmarkItemKey != null && !isLoadingItem) {
                    val hasAnyFlag = liveServerItem?.flagged == true || itemFlaggedPages.isNotEmpty()
                    IconButton(onClick = { showFlagDialog = true }) {
                        Icon(
                            imageVector = if (hasAnyFlag) Icons.Default.Flag else Icons.Outlined.Flag,
                            contentDescription = if (hasAnyFlag) "Flagged pages / chapter — edit or clear" else "Flag non-chapter page or issue",
                            tint = if (hasAnyFlag) PaperColors.Rust else PaperColors.Ink
                        )
                    }
                }
                Box {
                    IconButton(onClick = { showOptionsMenu = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Reader options", tint = PaperColors.Ink)
                    }
                    // Chapter moves and one-off actions only: every reading setting (direction, page
                    // turning, night light, tags) lives in View Settings (the Tune button), and
                    // flagging has its own button.
                    DropdownMenu(
                        expanded = showOptionsMenu,
                        onDismissRequest = { showOptionsMenu = false },
                        containerColor = PaperColors.CoverPaper
                    ) {
                        if (prevAdjacent != null) {
                            val prevUnavailableTarget = prevAdjacent.target as? OpenTarget.Unavailable
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (prevUnavailableTarget != null) "Previous: ${prevAdjacent.title} (${prevUnavailableTarget.reason})"
                                        else "Previous: ${prevAdjacent.title}",
                                        fontFamily = PaperFonts.Literary,
                                        color = if (prevUnavailableTarget != null) PaperColors.QuietText else PaperColors.Ink
                                    )
                                },
                                onClick = {
                                    showOptionsMenu = false
                                    switchToAdjacent(prevAdjacent, ChapterEdge.PREVIOUS)
                                }
                            )
                        }
                        if (nextAdjacent != null) {
                            val nextUnavailableTarget = nextAdjacent.target as? OpenTarget.Unavailable
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (nextUnavailableTarget != null) "Next: ${nextAdjacent.title} (${nextUnavailableTarget.reason})"
                                        else "Next: ${nextAdjacent.title}",
                                        fontFamily = PaperFonts.Literary,
                                        color = if (nextUnavailableTarget != null) PaperColors.QuietText else PaperColors.Ink
                                    )
                                },
                                onClick = {
                                    showOptionsMenu = false
                                    switchToAdjacent(nextAdjacent, ChapterEdge.NEXT)
                                }
                            )
                        }
                        if (isEpub && position > 0) {
                            DropdownMenuItem(
                                text = { Text("Previous Chapter", fontFamily = PaperFonts.Literary) },
                                onClick = {
                                    showOptionsMenu = false
                                    val targetSpine = (position - 1).coerceAtLeast(0)
                                    silentJumpTarget = targetSpine
                                    epubChapterPage = -1 to 0
                                    persistDebounced(targetSpine)
                                    epubBookmarkJump = EpubBookmarkJump(
                                        seq = (epubBookmarkJump?.seq ?: 0) + 1,
                                        spineIndex = targetSpine,
                                        fraction = 0f
                                    )
                                }
                            )
                        }
                        if (isEpub && position + 1 < totalCount) {
                            DropdownMenuItem(
                                text = { Text("Next Chapter", fontFamily = PaperFonts.Literary) },
                                onClick = {
                                    showOptionsMenu = false
                                    val targetSpine = (position + 1).coerceAtMost((totalCount - 1).coerceAtLeast(0))
                                    silentJumpTarget = targetSpine
                                    epubChapterPage = -1 to 0
                                    persistDebounced(targetSpine)
                                    epubBookmarkJump = EpubBookmarkJump(
                                        seq = (epubBookmarkJump?.seq ?: 0) + 1,
                                        spineIndex = targetSpine,
                                        fraction = 0f
                                    )
                                }
                            )
                        }
                        // A PDF has fixed pages; as an EPUB it follows the font, size, spacing and margin settings.
                        val pdfBook = currentChapter?.takeIf { it.kind == ChapterKind.PDF && !it.isMangaLike }
                        if (pdfBook != null) {
                            val converting = conversionJobs[pdfBook.id]?.state.let {
                                it is ConversionRepository.State.Queued || it is ConversionRepository.State.Running
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (converting) "Converting to EPUB…" else "Convert to EPUB…",
                                        fontFamily = PaperFonts.Literary,
                                        color = if (converting) PaperColors.QuietText else PaperColors.Ink
                                    )
                                },
                                leadingIcon = if (converting) ({ PaperBusyBook() }) else null,
                                enabled = !converting,
                                onClick = {
                                    showOptionsMenu = false
                                    container.conversionRepository.enqueuePdfToEpub(pdfBook)
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            "Converting to EPUB. It will be on your shelf next to this PDF, and follows your text settings."
                                        )
                                    }
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (itemBookmarks.isNotEmpty()) "Bookmarks (${itemBookmarks.size})" else "Bookmarks",
                                    fontFamily = PaperFonts.Literary
                                )
                            },
                            onClick = {
                                showOptionsMenu = false
                                showBookmarksDialog = true
                            }
                        )
                    }
                }
            }
            PaperHairlineDivider()

            if (liveServerItem?.flagged == true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PaperColors.CoverPaper)
                        .background(PaperColors.Rust.copy(alpha = 0.12f))
                        .clickable { showFlagDialog = true }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PaperFlaggedTag(if (liveServerItem.flagPendingSync) "PENDING SYNC" else "FLAGGED")
                    Text(
                        text = "${liveServerItem.flagReason ?: "Issue reported"} · Tap to edit",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 11.sp,
                        color = PaperColors.Rust,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                PaperHairlineDivider()
            }
        }
    }

    val renderBottomBar: @Composable (Modifier, Boolean) -> Unit = { barMod, centerInTabletop ->
        Column(
            modifier = barMod
                .fillMaxWidth()
                .background(PaperColors.Chrome.copy(alpha = 0.97f))
        ) {
            PaperHairlineDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = if (centerInTabletop) {
                    Arrangement.spacedBy(6.dp, Alignment.CenterVertically)
                } else {
                    Arrangement.spacedBy(6.dp)
                }
            ) {
                ReaderBrightnessBar(
                    brightness = settings.readerBrightness,
                    draggingBrightness = liveBrightnessDrag,
                    onBrightnessDragging = { liveBrightnessDrag = it },
                    onBrightnessCommitted = { v ->
                        liveBrightnessDrag = null
                        scope.launch { container.preferencesStore.setReaderBrightness(v) }
                    },
                    onResetToAuto = {
                        liveBrightnessDrag = null
                        scope.launch { container.preferencesStore.setReaderBrightness(ReaderSettings.BRIGHTNESS_SYSTEM) }
                    }
                )
                PaperThinProgressLine(
                    progress = progressFraction,
                    fillFromTrailing = isRtlProgress
                )
                PageTurnBar(
                    label = progressLabel,
                    showArrows = settings.showTurnArrows,
                    isRtl = isRtlProgress,
                    onTurn = pageTurnController::turn
                )
            }
        }
    }

    val isScrollReading = (isManga && (readsAsLongStrip || settings.mangaDirection == MangaDirection.TOP_TO_BOTTOM)) ||
        (!isManga && settings.bookPaging == BookPaging.SCROLL)
    // EPUB readers track exact hardware camera cutouts directly and wrap words around them on
    // phones, cover screens, and unfolded foldables alike; plain text keeps simple cutout padding.
    val needsCutoutInset = isText && !fold.isWide

    // The shelf's opening animation ends on this title's page; hold it until the reader is drawn.
    var handoff by remember(initialTarget) {
        mutableStateOf(initialTarget.snapshotKey()?.let { container.readerSnapshots.takeHandoff(it) })
    }

    // Snapshots of the page as last seen, so the next opening from the shelf can reveal it.
    val snapshotKey = activeTarget.snapshotKey()
    // A page-image reader has drawn its first page (see LocalPageShownReporter).
    var pageShown by remember(activeTarget) { mutableStateOf(false) }
    val reportPageShown = remember(activeTarget) { { pageShown = true } }
    // One lambda per title: a new one would recompose the whole reader through the static local.
    val reportTwoPages = remember(activeTarget) { { shows: Boolean -> readerShowsTwoPages = shows } }
    val snapshotInfoLayout = when {
        isScrollReading -> SnapshotLayout.STRIP
        // On the narrow outer screen a double-page image is just a letterboxed picture.
        readerShowsTwoPages && fold.isWide -> SnapshotLayout.SPREAD
        else -> SnapshotLayout.PAGE
    }
    val canSnapshot = snapshotKey != null && !effectiveChromeVisible && !isLoadingItem && !isMissingTarget &&
        totalCount > 0 && handoff == null && !showTagEditor
    val latestCanSnapshot by rememberUpdatedState(canSnapshot)
    suspend fun saveSnapshot() {
        val key = snapshotKey ?: return
        val window = activity?.window ?: return
        if (!latestCanSnapshot) return
        val shot = withTimeoutOrNull(150L) { captureWindow(window) } ?: return
        val info = ReaderSnapshotInfo(
            layout = snapshotInfoLayout,
            rightToLeft = isRtlProgress,
            screenWidth = shot.width,
            screenHeight = shot.height,
            takenAtEpochMillis = System.currentTimeMillis(),
            version = ReaderSnapshotInfo.CURRENT_VERSION
        )
        // Saved on the app scope so leaving the reader doesn't cut the write short.
        container.appScope.launch {
            container.readerSnapshots.save(key, shot, info)
            shot.recycle()
        }
    }
    // Once a page has settled (page turns and scrolling have finished).
    LaunchedEffect(snapshotKey, position, epubChapterPage, canSnapshot, snapshotInfoLayout, fold.isWide, readerShowsTwoPages) {
        if (!canSnapshot) return@LaunchedEffect
        delay(SNAPSHOT_SETTLE_MS)
        saveSnapshot()
    }
    // Leaving with the back gesture: a strip may have scrolled since the last snapshot.
    BackHandler(enabled = canSnapshot) {
        scope.launch {
            saveSnapshot()
            onBack()
        }
    }

    val isTapTurnMode = !isScrollReading && settings.pageTurnInput == PageTurnInput.TAP
    CompositionLocalProvider(
        LocalPageTurnController provides pageTurnController,
        // Exclusive Swipe vs Tap page turning in paged modes; arrows remain independently toggleable.
        // In continuous Scroll / long-strip mode, horizontal swipes and side taps stay off.
        LocalPageTurnOptions provides PageTurnOptions(
            tapToTurn = isTapTurnMode,
            swipeToTurn = !isScrollReading && !isTapTurnMode
        ),
        LocalPageFlipStyle provides settings.pageFlipStyle,
        LocalAnimatePageTurns provides !isTapTurnMode,
        LocalTwoPageReporter provides reportTwoPages,
        LocalVisiblePagesReporter provides reportVisiblePages,
        LocalPageShownReporter provides reportPageShown,
        LocalZoomUseReporter provides reportZoomUse,
        LocalComicDisplay provides comicDisplay,
        LocalReaderChromeToggle provides {
            if (!showReaderSettings && !showOptionsMenu && !showFlagDialog) {
                if (chromeVisible) {
                    chromeVisible = false
                } else {
                    // Snapshot the page before the bars cover it; leaving usually starts here.
                    scope.launch {
                        saveSnapshot()
                        chromeVisible = true
                    }
                }
            }
        }
    ) {
        Box(modifier = modifier.fillMaxSize().background(readerBackdrop)) {
            if (tabletopContentHeight != null) {
                // Tabletop posture (half-folded horizontally): upper half = page, lower half = controls.
                Column(modifier = Modifier.fillMaxSize()) {
                    renderTopBar(Modifier)
                    Box(
                        modifier = Modifier
                            .height(tabletopContentHeight)
                            .fillMaxWidth()
                            .onGloballyPositioned { contentTopPx = it.positionInWindow().y }
                    ) {
                        renderReaderContent()
                    }
                    renderBottomBar(Modifier.weight(1f), true)
                }
            } else {
                // Full-screen immersive canvas: content NEVER resizes or reflows when chrome toggles.
                // Prose books reserve cutout clearance so lines never sit under a punch-hole camera;
                // manga and PDFs render edge-to-edge across both halves of a foldable screen.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (needsCutoutInset) Modifier.displayCutoutPadding() else Modifier)
                        .onGloballyPositioned { contentTopPx = it.positionInWindow().y }
                ) {
                    renderReaderContent()
                }

                // Unobtrusive bottom-corner page-turn arrows during immersive reading (orientation-aware).
                val showFloatingArrows = settings.showTurnArrows &&
                    !isScrollReading &&
                    !effectiveChromeVisible &&
                    !isLoadingItem &&
                    !isMissingTarget
                AnimatedVisibility(
                    visible = showFloatingArrows,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(140)),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                        .padding(start = 12.dp, bottom = 14.dp)
                ) {
                    FloatingPageTurnArrow(
                        physicalSide = -1,
                        isRtl = isRtlProgress,
                        onTurn = pageTurnController::turn
                    )
                }
                AnimatedVisibility(
                    visible = showFloatingArrows,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(140)),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                        .padding(end = 12.dp, bottom = 14.dp)
                ) {
                    FloatingPageTurnArrow(
                        physicalSide = 1,
                        isRtl = isRtlProgress,
                        onTurn = pageTurnController::turn
                    )
                }

                // Floating Top Bar overlay — hidden during reading until user taps center area
                AnimatedVisibility(
                    visible = effectiveChromeVisible,
                    enter = slideInVertically(tween(190)) { -it } + fadeIn(tween(180)),
                    exit = slideOutVertically(tween(170)) { -it } + fadeOut(tween(150)),
                    modifier = Modifier.align(Alignment.TopCenter)
                ) {
                    renderTopBar(Modifier)
                }

                // Floating Bottom Bar overlay — hidden during reading until user taps center area
                AnimatedVisibility(
                    visible = effectiveChromeVisible,
                    enter = slideInVertically(tween(190)) { it } + fadeIn(tween(180)),
                    exit = slideOutVertically(tween(170)) { it } + fadeOut(tween(150)),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    renderBottomBar(Modifier, false)
                }
            }

            // Non-interactive Night Light overlay over all reader content (04 §1)
            NightLightOverlay(
                enabled = effectiveNightLightOn,
                strength = settings.nightLightStrength
            )

            // Above the night light: the snapshot already has it.
            // Books are ready once their opening chapter is laid out, not just opened.
            // Page images are ready once the first one is drawn, not just listed.
            val readerReady = !isLoadingItem && (
                isMissingTarget ||
                    (totalCount > 0 && (!isEpub || chapterPages > 0) && (!isPageImages || pageShown))
                )
            OpeningHandoffOverlay(
                handoff = handoff,
                ready = readerReady,
                onGone = { handoff = null }
            )
            ChapterCardOverlay(
                card = chapterCard,
                alpha = { chapterCardAlpha.value },
                backdrop = readerBackdrop,
                ready = readerReady,
                onReady = {
                    chapterCardAlpha.animateTo(0f, tween(CHAPTER_CARD_OUT_MS))
                    chapterCard = null
                }
            )

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
            )

            val editMeta = readerMetadata
            if (showTagEditor && editMeta != null) {
                EditTitleMetadataDialog(
                    title = liveServerItem?.seriesName?.takeIf { it.isNotBlank() } ?: navTitle,
                    metadata = editMeta,
                    onDismiss = { showTagEditor = false },
                    onSave = { category, genres, direction ->
                        showTagEditor = false
                        container.appScope.launch {
                            container.titleMetadataRepository.saveUserMetadata(editMeta.key, category, genres, direction)
                        }
                    }
                )
            }

            if (showFlagDialog && bookmarkItemKey != null) {
                val storyTitle = readingLogMeta?.storyTitle?.takeIf { it.isNotBlank() }
                    ?: liveServerItem?.seriesName?.takeIf { it.isNotBlank() }
                    ?: liveServerItem?.title
                    ?: currentChapter?.title
                    ?: navTitle
                val chapterLabel = liveServerItem?.displayChapterLabel?.takeIf { liveServerItem.seriesId != null }
                    ?: currentChapter?.title?.takeIf { !it.equals(storyTitle, ignoreCase = true) }
                val dialogTitle = if (!chapterLabel.isNullOrBlank() && !chapterLabel.equals(storyTitle, ignoreCase = true)) {
                    "$storyTitle — $chapterLabel"
                } else {
                    storyTitle
                }
                val sourcePath = liveServerItem?.relPath
                    ?: currentChapter?.storagePath
                    ?: currentChapter?.fileNames?.firstOrNull()
                val mediaTypeLabel = when {
                    isEpub -> "EPUB"
                    isText -> "Text"
                    isPdf && !isManga -> "PDF"
                    readerMetadata?.category != null -> readerMetadata.category.displayName
                    isManga -> "Manga"
                    else -> "Book"
                }
                val activeVisiblePages = if (isEpub) {
                    listOf(position.coerceAtLeast(0))
                } else {
                    visibleOriginalPages.ifEmpty { listOf(position.coerceAtLeast(0)) }
                }
                ReaderFlagDialog(
                    itemTitle = dialogTitle,
                    visiblePageIndices = activeVisiblePages,
                    totalPages = totalCount,
                    isEpub = isEpub,
                    epubSubPage = if (isEpub) epubChapterPage.first.coerceAtLeast(0) else 0,
                    epubSubPageCount = if (isEpub) epubChapterPage.second.coerceAtLeast(0) else 0,
                    existingFlaggedPages = itemFlaggedPages,
                    canFlagWholeChapter = liveServerItem != null,
                    isChapterAlreadyFlagged = liveServerItem?.flagged == true,
                    existingChapterReason = liveServerItem?.flagReason,
                    onDismiss = { showFlagDialog = false },
                    onFlagPages = { pageIndices, reason, note ->
                        showFlagDialog = false
                        val modeAndId = PageBookmarkRepository.targetModeAndId(activeTarget)
                        if (modeAndId != null) {
                            scope.launch {
                                val subPg = if (isEpub) epubChapterPage.first.coerceAtLeast(0) else 0
                                val tot = if (isEpub) epubChapterPage.second.coerceAtLeast(0) else totalCount
                                val savedFlags = container.flaggedPages.flagPages(
                                    itemKey = bookmarkItemKey,
                                    targetMode = modeAndId.first,
                                    targetId = modeAndId.second,
                                    seriesTitle = storyTitle,
                                    chapterTitle = chapterLabel,
                                    sourcePath = sourcePath,
                                    mediaType = mediaTypeLabel,
                                    pageIndices = pageIndices,
                                    subPage = subPg,
                                    totalPages = tot,
                                    isEpub = isEpub,
                                    reason = reason,
                                    note = note
                                )
                                val msg = when {
                                    isEpub -> "Flagged Ch. ${position + 1} · Page ${subPg + 1} (export in Settings → Flagged)."
                                    savedFlags.size == 1 ->
                                        "Flagged & hid Page ${pageIndices.first() + 1} (export in Settings → Flagged)."
                                    else ->
                                        "Flagged & hid ${savedFlags.size} pages (export in Settings → Flagged)."
                                }
                                snackbarHostState.showSnackbar(msg)
                            }
                        }
                    },
                    onUnflagPage = { fp ->
                        scope.launch {
                            container.flaggedPages.unflagPageNow(fp.id)
                            snackbarHostState.showSnackbar("Restored ${fp.shortPageLabel}.")
                        }
                    },
                    onSubmitChapterFlag = { reason, note ->
                        val si = liveServerItem ?: return@ReaderFlagDialog
                        showFlagDialog = false
                        scope.launch {
                            when (val outcome = container.catalogRepository.flagItem(si.id, reason, note)) {
                                FlagSyncOutcome.SyncedToServer ->
                                    snackbarHostState.showSnackbar("Chapter flagged & sent to server.")
                                is FlagSyncOutcome.SavedLocallyPendingSync ->
                                    snackbarHostState.showSnackbar(outcome.message)
                            }
                        }
                    },
                    onClearChapterFlag = {
                        val si = liveServerItem ?: return@ReaderFlagDialog
                        showFlagDialog = false
                        scope.launch {
                            when (val outcome = container.catalogRepository.clearItemFlag(si.id)) {
                                FlagSyncOutcome.SyncedToServer ->
                                    snackbarHostState.showSnackbar("Flag cleared on server.")
                                is FlagSyncOutcome.SavedLocallyPendingSync ->
                                    snackbarHostState.showSnackbar(outcome.message)
                            }
                        }
                    }
                )
            }

            if (showBookmarksDialog) {
                ReaderItemBookmarksDialog(
                    bookmarks = itemBookmarks,
                    onJump = { bm ->
                        showBookmarksDialog = false
                        chromeVisible = false
                        activeLogItemKey?.let { key ->
                            container.readingLog.recordBookmarkJump(key, latestLogMeta)
                        }
                        silentJumpTarget = bm.pageIndex
                        if (isEpub) {
                            epubChapterPage = -1 to 0
                            persistDebounced(bm.pageIndex)
                            epubBookmarkJump = EpubBookmarkJump(
                                seq = (epubBookmarkJump?.seq ?: 0) + 1,
                                spineIndex = bm.pageIndex,
                                fraction = bm.subFraction
                            )
                        } else {
                            persistDebounced(bm.pageIndex)
                            nonEpubJumpSeq++
                        }
                    },
                    onDelete = { bm -> container.pageBookmarks.deleteBookmark(bm.id) },
                    onDismiss = { showBookmarksDialog = false }
                )
            }

            if (showChaptersDialog && isEpub && epubChapters.isNotEmpty()) {
                ReaderChaptersDialog(
                    chapters = epubChapters,
                    currentSpineIndex = position,
                    onSelectChapter = { targetSpine ->
                        showChaptersDialog = false
                        chromeVisible = false
                        if (targetSpine != position) {
                            silentJumpTarget = targetSpine
                            epubChapterPage = -1 to 0
                            persistDebounced(targetSpine)
                            epubBookmarkJump = EpubBookmarkJump(
                                seq = (epubBookmarkJump?.seq ?: 0) + 1,
                                spineIndex = targetSpine,
                                fraction = 0f
                            )
                        }
                    },
                    onDismiss = { showChaptersDialog = false }
                )
            }

            ReaderViewSettingsSheet(
                visible = showReaderSettings,
                contentKind = contentKind,
                settings = settings,
                themeId = themeId,
                store = container.preferencesStore,
                displayMetrics = displayMetrics,
                readsAsLongStrip = readsAsLongStrip,
                titleMetadata = readerMetadata,
                longStripPreference = globalSettings.longStripAutoDetect,
                comicDisplay = comicDisplayPrefs,
                onBrightnessPreview = { liveBrightnessDrag = it },
                onTitleDirectionChange = { setTitleDirection(it) },
                onEditTags = {
                    showReaderSettings = false
                    showTagEditor = true
                },
                onDismiss = { showReaderSettings = false }
            )
        }
    }
}

/** How long a page must stay put before it is snapshotted for the shelf's opening animation. */
private const val SNAPSHOT_SETTLE_MS = 1_500L

/** Page by page (one column, or two on a wide screen) or one continuous scroll, tuned for the active screen. */
@Composable
private fun ReaderSettings.epubLayout(displayMetrics: ReaderDisplayMetrics): EpubLayout =
    EpubLayout(
        columns = if (bookPaging == BookPaging.SCROLL) 0 else if (spreadsActive()) 2 else 1,
        pageFlipAnimation = bookPaging.isPaged,
        fontFamily = fontFamily,
        lineHeight = lineSpacing.multiplier,
        horizontalMarginDp = displayMetrics.horizontalMarginDp,
        verticalMarginDp = displayMetrics.verticalMarginDp,
        columnGapDp = displayMetrics.columnGutterDp,
        maxSingleColumnWidthDp = displayMetrics.maxSingleColumnWidthDp,
        textAlign = textAlign,
        skipPromoPages = skipPromoPages
    )

@Composable
private fun LocalChapterReaderRouter(
    chapter: ChapterModel,
    container: AppContainer,
    settings: ReaderSettings,
    displayMetrics: ReaderDisplayMetrics,
    position: Int,
    previousTitle: String?,
    nextTitle: String?,
    onPageCountResolved: (Int) -> Unit,
    onPositionChanged: (Int) -> Unit,
    onTextScaleChanged: (Float) -> Unit,
    onNavigatePrevious: () -> Unit,
    onNavigateNext: () -> Unit,
    onLongStripDetected: (Boolean) -> Unit,
    onPageLayoutDetected: (PageLayout, Int) -> Unit = { _, _ -> },
    onEpubChapterPage: (page: Int, count: Int) -> Unit,
    onEpubPageWords: (words: Int) -> Unit = {},
    onEpubChaptersResolved: (List<EpubChapterItem>) -> Unit = {},
    epubInitialFraction: Float = 0f,
    epubBookmarkJump: EpubBookmarkJump? = null,
    epubHighlightController: EpubHighlightController? = null,
    userExcludedPages: Set<Int> = emptySet()
) {
    val useSpreads = settings.spreadsActive()
    val usePageFlip = settings.bookPaging.isPaged
    when (chapter.kind) {
        ChapterKind.PDF -> {
            val file = remember(chapter) { container.bookStorage.resolvePrimaryFile(chapter) }
            if (file == null || !file.exists()) {
                ReaderMissingState("PDF file is missing from storage.")
            } else {
                val resolvedPdfLayout = when {
                    chapter.isMangaLike && settings.mangaDirection == MangaDirection.TOP_TO_BOTTOM -> PageLayoutMode.VERTICAL
                    chapter.isMangaLike -> PageLayoutMode.PAGE_FLIP
                    settings.bookPaging == BookPaging.SCROLL -> PageLayoutMode.VERTICAL
                    else -> PageLayoutMode.PAGE_FLIP
                }
                PdfReaderView(
                    pdfFile = file,
                    initialPage = position,
                    layoutMode = resolvedPdfLayout,
                    previousItemTitle = previousTitle,
                    nextItemTitle = nextTitle,
                    onPageCountResolved = onPageCountResolved,
                    onPageChanged = onPositionChanged,
                    onNavigatePreviousItem = onNavigatePrevious,
                    onNavigateNextItem = onNavigateNext,
                    spreads = useSpreads,
                    spreadsRightToLeft = chapter.isMangaLike && settings.mangaDirection == MangaDirection.RIGHT_TO_LEFT,
                    pageFlipAnimation = usePageFlip,
                    fitMode = settings.pdfFitMode,
                    invertInDark = settings.pdfInvertInDark,
                    pagePaddingDp = displayMetrics.pdfPagePaddingDp,
                    userExcludedPages = userExcludedPages
                )
            }
        }
        ChapterKind.IMAGES -> {
            val files = remember(chapter) { container.bookStorage.resolveChapterFiles(chapter).filter { it.exists() } }
            val source = remember(files) { FilePageSource(files) }
            DisposableEffect(source) { onDispose { source.close() } }
            LaunchedEffect(source) { onPageCountResolved(source.pageCount) }
            ComicPageReader(
                pageSource = source,
                initialPage = position,
                direction = settings.mangaDirection,
                isComicSurround = true,
                previousItemTitle = previousTitle,
                nextItemTitle = nextTitle,
                onPageChanged = onPositionChanged,
                onNavigatePreviousItem = onNavigatePrevious,
                onNavigateNextItem = onNavigateNext,
                longStripAutoDetect = settings.longStripAutoDetect,
                spreads = useSpreads,
                pageFlipAnimation = usePageFlip,
                userExcludedPages = userExcludedPages,
                onLongStripDetected = onLongStripDetected,
                onPageLayoutDetected = { onPageLayoutDetected(it, source.pageCount) }
            )
        }
        ChapterKind.CBZ -> {
            val file = remember(chapter) { container.bookStorage.resolvePrimaryFile(chapter) }
            if (file == null || !file.exists()) {
                ReaderMissingState("CBZ archive is missing from storage.")
            } else {
                val sourceResult = remember(file) { runCatching { CbzPageSource(file) } }
                val source = sourceResult.getOrNull()
                if (source == null) {
                    ReaderMissingState("This CBZ archive is corrupt or unreadable.")
                } else {
                    DisposableEffect(source) { onDispose { source.close() } }
                    LaunchedEffect(source) { onPageCountResolved(source.pageCount) }
                    ComicPageReader(
                        pageSource = source,
                        initialPage = position,
                        direction = settings.mangaDirection,
                        isComicSurround = true,
                        previousItemTitle = previousTitle,
                        nextItemTitle = nextTitle,
                        onPageChanged = onPositionChanged,
                        onNavigatePreviousItem = onNavigatePrevious,
                        onNavigateNextItem = onNavigateNext,
                        longStripAutoDetect = settings.longStripAutoDetect,
                        spreads = useSpreads,
                        pageFlipAnimation = usePageFlip,
                        userExcludedPages = userExcludedPages,
                        onLongStripDetected = onLongStripDetected,
                        onPageLayoutDetected = { onPageLayoutDetected(it, source.pageCount) }
                    )
                }
            }
        }
        ChapterKind.TEXT -> {
            val file = remember(chapter) { container.bookStorage.resolvePrimaryFile(chapter) }
            if (file == null || !file.exists()) {
                ReaderMissingState("Text file is missing from storage.")
            } else {
                PaperTextReader(
                    file = file,
                    title = chapter.title,
                    initialPage = position,
                    textScale = settings.textScale,
                    previousItemTitle = previousTitle,
                    nextItemTitle = nextTitle,
                    onTextScaleChange = onTextScaleChanged,
                    onPageCountResolved = onPageCountResolved,
                    onPageChanged = onPositionChanged,
                    onNavigatePreviousItem = onNavigatePrevious,
                    onNavigateNextItem = onNavigateNext,
                    twoColumns = useSpreads,
                    bookPaging = if (settings.bookPaging.isPaged) BookPaging.PAGE_FLIP else BookPaging.SCROLL,
                    fontFamily = settings.fontFamily,
                    lineSpacing = settings.lineSpacing,
                    horizontalMarginDp = displayMetrics.horizontalMarginDp,
                    verticalMarginDp = displayMetrics.verticalMarginDp,
                    columnGutterDp = displayMetrics.columnGutterDp,
                    maxSingleColumnWidthDp = displayMetrics.maxSingleColumnWidthDp,
                    textAlign = settings.textAlign
                )
            }
        }
        ChapterKind.EPUB -> {
            val file = remember(chapter) { container.bookStorage.resolvePrimaryFile(chapter) }
            if (file == null || !file.exists()) {
                ReaderMissingState("EPUB file is missing from storage.")
            } else {
                LocalEpubReaderView(
                    chapterId = chapter.id,
                    epubFile = file,
                    extractDir = container.storagePaths.epubExtractDir(chapter.id),
                    spineIndex = position,
                    textScale = settings.textScale,
                    onSpineCountResolved = onPageCountResolved,
                    onSpineIndexChanged = onPositionChanged,
                    layout = settings.epubLayout(displayMetrics),
                    navigation = EpubNavigation(
                        previousItemTitle = previousTitle,
                        nextItemTitle = nextTitle,
                        onPreviousItem = onNavigatePrevious,
                        onNextItem = onNavigateNext,
                        onChapterPage = onEpubChapterPage,
                        onPageWords = onEpubPageWords,
                        initialChapterFraction = epubInitialFraction,
                        bookmarkJump = epubBookmarkJump,
                        onChaptersResolved = onEpubChaptersResolved
                    ),
                    highlightController = epubHighlightController
                )
            }
        }
    }
}

/**
 * Streamed page reader host (04-reader-implementations.md §9):
 * Loads manifest ONLY after non-zero container width is known, creates ServerPageSource,
 * shows retryable "Can't Load from Server" state on failure.
 */
@Composable
private fun StreamedPagesHost(
    item: ServerItemModel,
    container: AppContainer,
    settings: ReaderSettings,
    initialPage: Int,
    previousTitle: String?,
    nextTitle: String?,
    onPageCountResolved: (Int) -> Unit,
    onPositionChanged: (Int) -> Unit,
    onDownloadFallbackReady: (String) -> Unit,
    onNavigatePrevious: () -> Unit,
    onNavigateNext: () -> Unit,
    onLongStripDetected: (Boolean) -> Unit,
    onPageLayoutDetected: (PageLayout, Int) -> Unit = { _, _ -> },
    userExcludedPages: Set<Int> = emptySet()
) {
    val useSpreads = settings.spreadsActive()
    val scope = rememberCoroutineScope()
    // Usually fetched already, when the book was pulled out on the shelf.
    var manifest by remember(item.id) { mutableStateOf(container.readingPrefetcher.manifest(item.id)) }
    var loadError by remember(item.id) { mutableStateOf<String?>(null) }
    var isOfflineError by remember(item.id) { mutableStateOf(false) }
    var retryNonce by remember(item.id) { mutableIntStateOf(0) }
    var downloadingFallback by remember(item.id) { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widthPx = constraints.maxWidth

        LaunchedEffect(item.id, widthPx > 0, retryNonce) {
            if (widthPx <= 0) return@LaunchedEffect
            manifest?.resolvedPageCount?.takeIf { it > 0 }?.let { count ->
                onPageCountResolved(count)
                return@LaunchedEffect
            }
            loadError = null
            isOfflineError = false
            if (!container.catalogRepository.hasActiveNetwork()) {
                container.catalogRepository.markOffline()
                isOfflineError = true
                loadError = NOT_CONNECTED_TO_SERVER_MESSAGE
                return@LaunchedEffect
            }
            try {
                val m = container.serverClient.fetchManifest(item.id, item.library)
                container.catalogRepository.markReachable()
                manifest = m
                val count = m.resolvedPageCount
                if (count <= 0) {
                    loadError = "Server reported no pages for this item."
                } else {
                    onPageCountResolved(count)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                container.catalogRepository.reportServerError(e)
                isOfflineError = (e is ServerException && e.affectsGlobalReachability) ||
                    !container.catalogRepository.hasActiveNetwork()
                loadError = e.message ?: "Can't Load from Server"
            }
        }

        val err = loadError
        val m = manifest
        when {
            err != null -> {
                Box(
                    modifier = Modifier.fillMaxSize().background(PaperColors.ReadingPage).padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = if (isOfflineError) "Not Connected to Server" else "Can't Load from Server",
                            fontFamily = PaperFonts.Literary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 18.sp,
                            color = PaperColors.Ink
                        )
                        Text(
                            text = if (isOfflineError) {
                                "This item isn't downloaded on this device. Connect to your media server to read it, or download it while online."
                            } else err,
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 13.sp,
                            color = PaperColors.QuietText,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        if (isOfflineError && err != NOT_CONNECTED_TO_SERVER_MESSAGE) {
                            Text(
                                text = err,
                                fontFamily = PaperFonts.UiSans,
                                fontSize = 11.sp,
                                color = PaperColors.Rust,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { retryNonce++ }, enabled = !downloadingFallback) {
                                Text("Retry", fontFamily = PaperFonts.Literary, color = PaperColors.Ink)
                            }
                            if (item.isLocallySupported && !isOfflineError) {
                                OutlinedButton(
                                    onClick = {
                                        downloadingFallback = true
                                        scope.launch {
                                            container.downloadRepository.downloadItem(item)
                                                .onSuccess { ch -> onDownloadFallbackReady(ch.id) }
                                                .onFailure { dlErr ->
                                                    downloadingFallback = false
                                                    isOfflineError = dlErr is ServerException && dlErr.affectsGlobalReachability
                                                    loadError = dlErr.message ?: "Download failed"
                                                }
                                        }
                                    },
                                    enabled = !downloadingFallback
                                ) {
                                    Text(
                                        if (downloadingFallback) "Downloading…" else "Download & Read",
                                        fontFamily = PaperFonts.Literary,
                                        color = PaperColors.AccentTeal
                                    )
                                }
                            }
                        }
                    }
                }
            }
            m == null || widthPx <= 0 -> {
                Box(
                    modifier = Modifier.fillMaxSize().background(PaperColors.ReadingPage),
                    contentAlignment = Alignment.Center
                ) {
                    PaperLoadingIndicator()
                }
            }
            else -> {
                val pageCount = m.resolvedPageCount
                val ratios = remember(m, pageCount) {
                    val map = m.pages.orEmpty()
                        .mapIndexed { arrayIdx, page -> (page.index ?: arrayIdx) to page }
                        .toMap()
                    // Unknown sizes stay null so the reader can probe real dimensions (long-strip detection).
                    List(pageCount) { idx ->
                        map[idx]
                            ?.takeIf { (it.width ?: 0.0) > 0.0 && (it.height ?: 0.0) > 0.0 }
                            ?.aspectRatio
                    }
                }
                val isBookPdf = !item.isMangaLike
                val pdfDarkMode = isBookPdf && PaperColors.isDark && settings.pdfInvertInDark
                val pdfColorFilter = if (isBookPdf) {
                    rememberPdfPageColorFilter(invertInDark = settings.pdfInvertInDark)
                } else {
                    null
                }
                val source = remember(item.id, pageCount, widthPx, isBookPdf, useSpreads, pdfDarkMode) {
                    ServerPageSource(
                        itemId = item.id,
                        library = item.library,
                        pageCount = pageCount,
                        knownAspectRatios = ratios,
                        physicalWidthPx = widthPx,
                        serverClient = container.serverClient,
                        onServerError = { e -> container.catalogRepository.reportServerError(e) },
                        isBookPdf = isBookPdf,
                        isSpreadLayout = useSpreads,
                        pdfDarkMode = pdfDarkMode
                    )
                }
                DisposableEffect(source) { onDispose { source.close() } }

                // Whole-book & whole-chapter caching (PDFs, CBZ/ZIP archives, AND image-folder
                // manga/manhwa chapters!):
                // 1) For raw PDF/CBZ archives, cache the whole file into `cache/streamed-books/`
                //    and attach directly to `ServerPageSource` for ~20ms local reads.
                // 2) For image-folder manga/manhwa chapters (or archive fallback), wait 250ms so
                //    visible pages grab the first network slot, then warm EVERY page of the chapter
                //    into OkHttp's 500 MB persistent disk cache with 3 parallel workers!
                LaunchedEffect(source, item.id, isBookPdf) {
                    val isPdfFile = isBookPdf && item.format.equals("pdf", ignoreCase = true)
                    val isCbzFile = !isBookPdf && (
                        item.format.equals("cbz", ignoreCase = true) ||
                            item.format.equals("zip", ignoreCase = true)
                        )
                    var attachedLocal = false
                    if (isPdfFile || isCbzFile) {
                        val ext = if (isPdfFile) "pdf" else "cbz"
                        val existing = container.streamedBookCache.getCachedFile(
                            itemId = item.id,
                            extension = ext,
                            expectedSize = item.size
                        )
                        if (existing != null) {
                            attachedLocal = if (isPdfFile) {
                                source.attachLocalPdfFile(existing)
                            } else {
                                source.attachLocalCbzFile(existing)
                            }
                        }
                        if (!attachedLocal) {
                            val cached = runCatching {
                                container.streamedBookCache.getOrCacheBook(
                                    itemId = item.id,
                                    library = item.library,
                                    extension = ext,
                                    expectedSize = item.size
                                )
                            }.getOrNull()
                            if (cached != null) {
                                attachedLocal = if (isPdfFile) {
                                    source.attachLocalPdfFile(cached)
                                } else {
                                    source.attachLocalCbzFile(cached)
                                }
                            }
                        }
                    }
                    if (!attachedLocal) {
                        // The reader takes over from here; the shelf's head start stops competing.
                        container.readingPrefetcher.readerOpened(item.id)
                        kotlinx.coroutines.delay(250L)
                        source.warmAllPagesInDiskCache(
                            startPage = initialPage,
                            concurrency = 3
                        )
                    }
                }

                val direction = if (item.isMangaLike) {
                    settings.mangaDirection
                } else {
                    when (settings.bookPaging) {
                        BookPaging.SCROLL -> MangaDirection.TOP_TO_BOTTOM
                        BookPaging.SWIPE, BookPaging.PAGE_FLIP -> MangaDirection.LEFT_TO_RIGHT
                    }
                }
                ComicPageReader(
                    pageSource = source,
                    initialPage = initialPage,
                    direction = direction,
                    isComicSurround = item.isMangaLike,
                    previousItemTitle = previousTitle,
                    nextItemTitle = nextTitle,
                    onPageChanged = onPositionChanged,
                    onNavigatePreviousItem = onNavigatePrevious,
                    onNavigateNextItem = onNavigateNext,
                    longStripAutoDetect = item.isMangaLike && settings.longStripAutoDetect,
                    spreads = useSpreads,
                    pageFlipAnimation = settings.bookPaging.isPaged,
                    colorFilter = pdfColorFilter,
                    defaultPageFit = if (!item.isMangaLike && settings.pdfFitMode == com.paper.reader.core.model.PdfFitMode.STRETCH_80) {
                        com.paper.reader.core.model.PageFit.STRETCH_80
                    } else {
                        com.paper.reader.core.model.PageFit.FIT
                    },
                    userExcludedPages = userExcludedPages,
                    onLongStripDetected = onLongStripDetected,
                    onPageLayoutDetected = { onPageLayoutDetected(it, source.pageCount) }
                )
            }
        }
    }
}

/** Type, genres and direction of whatever the reader has open (its series when it has one). */
private fun resolveReaderMetadata(
    chapter: ChapterModel?,
    serverItem: ServerItemModel?,
    allServerItems: List<ServerItemModel>,
    allSeries: List<SeriesModel>,
    allChapters: List<ChapterModel>,
    stored: Map<String, TitleMetadataModel>
): ResolvedTitleMetadata? {
    val key = MetadataKeys.forReaderItem(chapter, serverItem) ?: return null
    val remoteSeriesId = serverItem?.seriesId
    val localSeries = chapter?.seriesLocalId?.let { id -> allSeries.firstOrNull { it.localId == id } }
    val input = when {
        remoteSeriesId != null -> {
            val items = allServerItems.filter { !it.deleted && it.seriesId == remoteSeriesId }.ifEmpty { listOf(serverItem) }
            val title = items.firstNotNullOfOrNull { it.seriesName?.takeIf(String::isNotBlank) } ?: serverItem.title
            MediaClassifier.forRemoteSeries(title, items)
        }
        localSeries != null ->
            MediaClassifier.forLocalSeries(localSeries, allChapters.filter { it.seriesLocalId == localSeries.localId })
        serverItem != null -> MediaClassifier.forServerItem(serverItem)
        chapter != null -> MediaClassifier.forLocalChapter(chapter)
        else -> return null
    }
    return MediaClassifier.resolve(key, input, stored[key])
}

@Composable
private fun ReaderMissingState(message: String) {
    Box(
        modifier = Modifier.fillMaxSize().background(PaperColors.ReadingPage).padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = message, fontFamily = PaperFonts.Literary, color = PaperColors.Rust)
    }
}

private fun resolveAdjacentItems(
    currentChapter: ChapterModel?,
    currentServerItem: ServerItemModel?,
    allChapters: List<ChapterModel>,
    allServerItems: List<ServerItemModel>,
    serverReachable: Boolean
): Pair<AdjacentItem?, AdjacentItem?> {
    // 1. Server series takes precedence if item belongs to a remote series
    val remoteSeriesId = currentServerItem?.seriesId
    if (!remoteSeriesId.isNullOrBlank()) {
        val downloadedByRemoteId = allChapters.filter { it.remoteId != null }.associateBy { it.remoteId!! }
        val ordered = allServerItems
            .filter { !it.deleted && it.seriesId == remoteSeriesId }
            .sortedWith(NaturalOrder.serverItemComparator)
        val idx = ordered.indexOfFirst { it.id == currentServerItem.id }
        if (idx >= 0) {
            val prev = ordered.getOrNull(idx - 1)?.let { item ->
                AdjacentItem(
                    title = item.displayChapterLabel,
                    target = resolveServerItemOpenTarget(item, downloadedByRemoteId[item.id], serverReachable),
                    serverItemForPrefetch = item
                )
            }
            val next = ordered.getOrNull(idx + 1)?.let { item ->
                AdjacentItem(
                    title = item.displayChapterLabel,
                    target = resolveServerItemOpenTarget(item, downloadedByRemoteId[item.id], serverReachable),
                    serverItemForPrefetch = item
                )
            }
            return prev to next
        }
    }

    // 2. Local series fallback
    val localSeriesId = currentChapter?.seriesLocalId
    if (!localSeriesId.isNullOrBlank()) {
        val ordered = allChapters
            .filter { it.seriesLocalId == localSeriesId }
            .sortedBy { it.sortOrder }
        val idx = ordered.indexOfFirst { it.id == currentChapter.id }
        if (idx >= 0) {
            val prev = ordered.getOrNull(idx - 1)?.let { ch ->
                AdjacentItem(title = ch.title, target = OpenTarget.LocalChapter(ch.id))
            }
            val next = ordered.getOrNull(idx + 1)?.let { ch ->
                AdjacentItem(title = ch.title, target = OpenTarget.LocalChapter(ch.id))
            }
            return prev to next
        }
    }

    return null to null
}

/** Which way a chapter was crossed into. */
enum class ChapterEdge { NEXT, PREVIOUS }

private data class ChapterCard(val title: String, val edge: ChapterEdge)

/**
 * Where a chapter opens:
 * - Crossing forward into the next chapter ([ChapterEdge.NEXT]) always starts at the beginning (page 0).
 * - Crossing backward into the previous chapter ([ChapterEdge.PREVIOUS]) opens on its last page.
 * - Opening directly from the library (`edge == null`) resumes at its saved reading position.
 */
internal fun arrivalPosition(saved: Int, pageCount: Int, edge: ChapterEdge?): Int = when {
    edge == ChapterEdge.NEXT -> 0
    edge == ChapterEdge.PREVIOUS && pageCount > 0 -> pageCount - 1
    else -> saved.coerceAtLeast(0)
}

private const val CHAPTER_CARD_IN_MS = 200
private const val CHAPTER_CARD_OUT_MS = 280
/** The card stays at least this long, so a quick switch reads as a pause, not a flash. */
private const val CHAPTER_CARD_MIN_MS = 450L

/**
 * The title of the chapter being crossed into, over the reader's backdrop, while it loads. It
 * waits for [ready] (the new chapter's first page drawn), then [onReady] fades it away.
 */
@Composable
private fun ChapterCardOverlay(
    card: ChapterCard?,
    alpha: () -> Float,
    backdrop: Color,
    ready: Boolean,
    onReady: suspend () -> Unit
) {
    if (card == null) return
    val readyState = rememberUpdatedState(ready)
    LaunchedEffect(card) {
        val shownAt = System.currentTimeMillis()
        // The card fades in over the old chapter, which is still ready: wait for the switch to
        // turn that off before waiting for the new chapter.
        withTimeoutOrNull(CHAPTER_CARD_SWITCH_WAIT_MS) { snapshotFlow { readyState.value }.first { !it } }
        withTimeoutOrNull(CHAPTER_CARD_MAX_WAIT_MS) { snapshotFlow { readyState.value }.first { it } }
        // Let the new page reach the screen beneath first.
        withFrameNanos {}
        withFrameNanos {}
        delay((CHAPTER_CARD_MIN_MS - (System.currentTimeMillis() - shownAt)).coerceAtLeast(0L))
        onReady()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha() }
            .background(backdrop)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .clearAndSetSemantics { contentDescription = card.title },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .padding(24.dp)
                .widthIn(max = 360.dp)
                .background(PaperColors.CoverPaper)
                .border(2.dp, PaperColors.Ink)
                .padding(horizontal = 28.dp, vertical = 18.dp)
        ) {
            Text(
                text = if (card.edge == ChapterEdge.NEXT) "NEXT" else "PREVIOUS",
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                letterSpacing = 2.5.sp,
                color = PaperColors.QuietText
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = card.title,
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp,
                color = PaperColors.Ink,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private const val CHAPTER_CARD_MAX_WAIT_MS = 8_000L
private const val CHAPTER_CARD_SWITCH_WAIT_MS = 2_000L

/** Compact in-reader dialog listing all page bookmarks saved inside the currently open book or chapter. */
@Composable
private fun ReaderItemBookmarksDialog(
    bookmarks: List<PageBookmark>,
    onJump: (PageBookmark) -> Unit,
    onDelete: (PageBookmark) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PaperColors.CoverPaper,
        title = {
            Text(
                text = "Page Bookmarks",
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 19.sp,
                color = PaperColors.Ink
            )
        },
        text = {
            if (bookmarks.isEmpty()) {
                Text(
                    text = "No bookmarks on this item yet. Tap the bookmark icon in the top bar on any page to save it.",
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 13.sp,
                    color = PaperColors.QuietText
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    bookmarks.forEach { bm ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(PaperColors.ReadingPage)
                                .border(1.dp, PaperColors.Ink)
                                .clickable { onJump(bm) }
                                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Bookmark,
                                contentDescription = null,
                                tint = PaperColors.AccentTeal,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = bm.pageLabel,
                                fontFamily = PaperFonts.Literary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = PaperColors.Ink,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { onDelete(bm) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
                                    contentDescription = "Delete bookmark",
                                    tint = PaperColors.Rust,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            PaperButton(text = "Close", onClick = onDismiss)
        }
    )
}

/**
 * Scrollable chapter list for EPUB Books, Light Novels, and Web Novels. Lets the user browse
 * and fast-forward straight to any chapter; jumping saves the new book progress without counting
 * skipped chapters/pages/words into reading stats.
 */
@Composable
private fun ReaderChaptersDialog(
    chapters: List<EpubChapterItem>,
    currentSpineIndex: Int,
    onSelectChapter: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (currentSpineIndex - 2).coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PaperColors.CoverPaper,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Chapters",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 19.sp,
                    color = PaperColors.Ink
                )
                Text(
                    text = "Currently at ${currentSpineIndex + 1} of ${chapters.size} · Skipping won't add unread pages or words to stats",
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 11.sp,
                    color = PaperColors.QuietText
                )
            }
        },
        text = {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(chapters, key = { it.spineIndex }) { ch ->
                    val isCurrent = ch.spineIndex == currentSpineIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isCurrent) PaperColors.Ink else PaperColors.ReadingPage)
                            .border(1.dp, PaperColors.Ink)
                            .clickable { onSelectChapter(ch.spineIndex) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "${ch.spineIndex + 1}",
                            fontFamily = PaperFonts.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = if (isCurrent) PaperColors.CoverPaper.copy(alpha = 0.75f) else PaperColors.QuietText
                        )
                        Text(
                            text = ch.title,
                            fontFamily = PaperFonts.Literary,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 14.sp,
                            color = if (isCurrent) PaperColors.CoverPaper else PaperColors.Ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (isCurrent) {
                            Text(
                                text = "CURRENT",
                                fontFamily = PaperFonts.UiSans,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp,
                                letterSpacing = 0.8.sp,
                                color = PaperColors.AccentTeal
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            PaperButton(text = "Close", onClick = onDismiss)
        }
    )
}

/**
 * Compact brightness slider in the reader's bottom chrome: adjusts screen brightness ONLY for the
 * book or comic currently being read (window-level override) without changing the device's system
 * brightness. Tapping "Auto" restores device brightness.
 */
@Composable
private fun ReaderBrightnessBar(
    brightness: Float,
    draggingBrightness: Float?,
    onBrightnessDragging: (Float) -> Unit,
    onBrightnessCommitted: (Float) -> Unit,
    onResetToAuto: () -> Unit
) {
    val context = LocalContext.current
    val systemFraction = remember(context, brightness) { readSystemBrightnessFraction(context) }
    val isCustom = draggingBrightness != null ||
        brightness in ReaderSettings.MIN_READER_BRIGHTNESS..ReaderSettings.MAX_READER_BRIGHTNESS
    val displayValue = (draggingBrightness
        ?: if (brightness in ReaderSettings.MIN_READER_BRIGHTNESS..ReaderSettings.MAX_READER_BRIGHTNESS) brightness else systemFraction)
        .coerceIn(ReaderSettings.MIN_READER_BRIGHTNESS, ReaderSettings.MAX_READER_BRIGHTNESS)
    var lastDragged by remember { mutableFloatStateOf(displayValue) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.Brightness6,
            contentDescription = "Reader brightness",
            tint = if (isCustom) PaperColors.AccentTeal else PaperColors.QuietText,
            modifier = Modifier.size(18.dp)
        )
        Slider(
            value = displayValue,
            onValueChange = { v ->
                val clamped = v.coerceIn(ReaderSettings.MIN_READER_BRIGHTNESS, ReaderSettings.MAX_READER_BRIGHTNESS)
                lastDragged = clamped
                onBrightnessDragging(clamped)
            },
            onValueChangeFinished = {
                onBrightnessCommitted(lastDragged)
            },
            valueRange = ReaderSettings.MIN_READER_BRIGHTNESS..ReaderSettings.MAX_READER_BRIGHTNESS,
            colors = SliderDefaults.colors(
                thumbColor = PaperColors.Ink,
                activeTrackColor = PaperColors.AccentTeal
            ),
            modifier = Modifier
                .weight(1f)
                .height(32.dp)
        )
        Text(
            text = if (isCustom) "${(displayValue * 100f).roundToInt()}%" else "Auto",
            fontFamily = PaperFonts.UiSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            color = if (isCustom) PaperColors.Ink else PaperColors.QuietText,
            modifier = Modifier
                .border(1.dp, if (isCustom) PaperColors.Ink else PaperColors.QuietText.copy(alpha = 0.45f))
                .clickable(enabled = isCustom, onClick = onResetToAuto)
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .clearAndSetSemantics {
                    contentDescription = if (isCustom) {
                        "Reader brightness ${(displayValue * 100f).roundToInt()} percent. Tap to follow device brightness."
                    } else {
                        "Reader brightness following device."
                    }
                }
        )
    }
}

/**
 * Copies [android.view.Window.getAttributes] into a fresh [WindowManager.LayoutParams] before
 * setting [WindowManager.LayoutParams.screenBrightness]. Mutating `window.attributes` in place
 * causes Android's `Window.setAttributes` (`mWindowAttributes.copyFrom(a)`) to compute zero diff
 * and skip dispatching the screen brightness change to WindowManager!
 */
private fun applyWindowBrightness(window: android.view.Window, targetBrightness: Float) {
    val current = window.attributes
    if (current.screenBrightness == targetBrightness) return
    val updated = WindowManager.LayoutParams().apply {
        copyFrom(current)
        screenBrightness = targetBrightness
    }
    window.attributes = updated
}

internal fun readSystemBrightnessFraction(context: Context): Float = runCatching {
    val cr = context.contentResolver
    // Modern Android (API 29+) stores floating-point brightness in 0f..1f when available.
    val floatVal = runCatching { Settings.System.getFloat(cr, "screen_brightness_float") }.getOrNull()
    if (floatVal != null && floatVal.isFinite() && floatVal in 0f..1f) {
        return@runCatching floatVal.coerceIn(ReaderSettings.MIN_READER_BRIGHTNESS, ReaderSettings.MAX_READER_BRIGHTNESS)
    }
    val raw = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
    (raw / 255f).coerceIn(ReaderSettings.MIN_READER_BRIGHTNESS, ReaderSettings.MAX_READER_BRIGHTNESS)
}.getOrDefault(0.5f)
