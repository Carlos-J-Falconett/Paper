package com.paper.reader.feature.shelf

import com.paper.reader.core.ui.PaperButtonBusyBook
import com.paper.reader.core.ui.PaperRefreshIndicator
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SortByAlpha
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import com.paper.reader.core.domain.BookshelfConfig
import com.paper.reader.core.domain.BookshelfContentFilter
import com.paper.reader.core.domain.BookshelfSmartFilter
import com.paper.reader.core.domain.DEFAULT_BOOKCASE_ID
import com.paper.reader.core.domain.ShelfGroup
import com.paper.reader.core.domain.ShelfSearch
import com.paper.reader.core.domain.ShelfSortMode
import com.paper.reader.core.domain.computeSideBySideBookcaseCount
import com.paper.reader.core.ui.PaperTextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.paper.reader.core.ui.PaperMenuHeading
import com.paper.reader.core.ui.PaperMenuItem
import com.paper.reader.core.ui.PaperButton
import com.paper.reader.core.ui.ButtonTone
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.FileDownloadOff
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Transform
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.BorderRight
import androidx.compose.material.icons.outlined.BorderLeft
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Public
import com.paper.reader.core.domain.ShelfDivider
import androidx.compose.runtime.SideEffect
import com.paper.reader.core.domain.ShelfRow
import androidx.compose.runtime.saveable.rememberSaveable
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import com.paper.reader.R
import androidx.core.content.res.ResourcesCompat
import android.graphics.Typeface
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalContext
import android.content.ContextWrapper
import android.app.Activity
import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.AppContainer
import com.paper.reader.core.convert.ConversionRepository
import com.paper.reader.core.convert.ConversionWorker
import com.paper.reader.core.domain.DownloadWorker
import com.paper.reader.core.domain.downloadedChaptersForRemoteSeries
import com.paper.reader.core.covers.OnlineCoverTargets
import com.paper.reader.core.domain.FlagSyncOutcome
import com.paper.reader.core.domain.ShelfBook
import com.paper.reader.core.domain.ShelfDomainBuilder
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.NOT_CONNECTED_TO_SERVER_MESSAGE
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.PageLayout
import com.paper.reader.core.model.formatByteSize
import com.paper.reader.reader.comic.edgeProfiles
import com.paper.reader.reader.comic.checkSlicedStrip
import com.paper.reader.core.model.ShelfFilter
import com.paper.reader.core.network.ServerException
import com.paper.reader.core.storage.SnapshotLayout
import com.paper.reader.core.storage.ImportResult
import com.paper.reader.core.ui.ConfirmTypedDeleteDialog
import com.paper.reader.core.ui.EditTitleMetadataDialog
import com.paper.reader.core.ui.FlagChapterDialog
import com.paper.reader.core.ui.LocalFoldState
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperOfflineBanner
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.IntSize
import com.paper.reader.core.model.ReaderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ShelfScreen(
    container: AppContainer,
    onOpenTarget: (OpenTarget) -> Unit,
    onOpenLocalSeriesDetail: (String) -> Unit,
    onOpenServerBrowser: () -> Unit,
    modifier: Modifier = Modifier,
    /** The opening animation wants the whole screen (no tab bar or status bar), like the reader. */
    onOpeningFullScreen: (Boolean) -> Unit = {}
) {
    val shelfActivity = LocalContext.current.let { context ->
        remember(context) { generateSequence(context) { (it as? ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? Activity } }
    }
    fun setOpeningFullScreen(fullScreen: Boolean) {
        onOpeningFullScreen(fullScreen)
        val window = shelfActivity?.window ?: return
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        // The reader hides the system bars too, so the last frame of the opening matches its first.
        if (fullScreen) controller.hide(WindowInsetsCompat.Type.systemBars())
        else controller.show(WindowInsetsCompat.Type.systemBars())
    }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val localSeries by container.libraryRepository.seriesFlow.collectAsState()
    val localChapters by container.libraryRepository.chaptersFlow.collectAsState()
    val serverItems by container.libraryRepository.serverItemsFlow.collectAsState()
    val serverReachable by container.catalogRepository.serverReachable.collectAsState()
    val isUserRefreshing by container.catalogRepository.isUserRefreshing.collectAsState()
    val lastSyncError by container.catalogRepository.lastSyncError.collectAsState()
    val downloadStates by container.downloadRepository.downloadStates.collectAsState()
    val followedSeries by container.preferencesStore.followedSeriesFlow.collectAsState(initial = emptySet())
    val publicToken by container.tokenStore.publicTokenFlow.collectAsState()
    val sourceAccounts by container.sourceManager.accounts.collectAsState()

    val titleMetadata by container.titleMetadataRepository.metadataFlow.collectAsState()
    val readerSettings by container.preferencesStore.readerSettingsFlow.collectAsState(initial = ReaderSettings())

    // The shelf always shows everything; the type chips (Book, Light Novel, Manga, Manhwa…) narrow it.
    val selectedFilter = ShelfFilter.ALL
    var categoryFilter by rememberSaveable { mutableStateOf<ContentCategory?>(null) }
    var genreFilter by rememberSaveable { mutableStateOf<String?>(null) }

    // Bookshelf of spines, or a grid of covers (Settings › Library Layout).
    val libraryLayout by LibraryLayoutPreference.flow(LocalContext.current).collectAsState()
    val shelfSettings by BookshelfStore.flow(LocalContext.current).collectAsState()
    val favoriteBookIds by ShelfFavoritesStore.flow(LocalContext.current).collectAsState()
    val bookcases = shelfSettings.bookcases
    var activeBookcaseIndex by rememberSaveable { mutableIntStateOf(0) }
    val safeActiveIndex = activeBookcaseIndex.coerceIn(0, (bookcases.size - 1).coerceAtLeast(0))
    val activeBookcase = bookcases.getOrElse(safeActiveIndex) { bookcases.first() }
    var showBookshelfManager by remember { mutableStateOf(false) }
    var editingBookcase by remember { mutableStateOf<BookshelfConfig?>(null) }
    var creatingBookcase by remember { mutableStateOf<BookshelfConfig?>(null) }

    // Direct-navigation library search: typing jumps straight to where matching titles sit on the shelf.
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeSearchMatchIndex by remember { mutableIntStateOf(0) }
    var searchScrollNonce by remember { mutableIntStateOf(0) }
    val coverGridState = rememberLazyGridState()
    val keyboardController = LocalSoftwareKeyboardController.current

    // Where each cover tile sits, so a series flies out of the cover that was tapped.
    val coverTileBounds = remember { mutableStateMapOf<String, Rect>() }

    // Spin-offs the user chose to keep apart from their main series.
    val prefsContext = LocalContext.current
    val shelfPrefs = remember { prefsContext.getSharedPreferences("paper_ui", android.content.Context.MODE_PRIVATE) }
    var separatedSpinOffs by remember {
        mutableStateOf(shelfPrefs.getStringSet("separatedSpinOffs", emptySet())!!.toSet())
    }
    fun setSpinOffSeparated(key: String, separated: Boolean) {
        separatedSpinOffs = if (separated) separatedSpinOffs + key else separatedSpinOffs - key
        shelfPrefs.edit().putStringSet("separatedSpinOffs", separatedSpinOffs).apply()
    }

    // Base unfiltered library for category/genre tag counts and live book lookups.
    val baseLibraryGroups = remember(
        localSeries, localChapters, serverItems, selectedFilter, serverReachable, titleMetadata, separatedSpinOffs
    ) {
        ShelfDomainBuilder.buildGroupsRemembered(
            localSeries = localSeries,
            localChapters = localChapters,
            serverItems = serverItems,
            filter = selectedFilter,
            serverReachable = serverReachable,
            titleMetadata = titleMetadata,
            separatedSpinOffs = separatedSpinOffs,
            sortMode = ShelfSortMode.BY_TYPE,
            groupAcrossTypes = true
        )
    }
    val tagSummary = remember(baseLibraryGroups) { ShelfTagSummary.of(baseLibraryGroups) }
    // Drop a type/genre filter that no longer matches anything (e.g. after switching Books ↔ Manga).
    val activeCategory = categoryFilter?.takeIf { it in selectedFilter.categories() }
    val activeGenre = genreFilter?.takeIf { it in tagSummary.genres }

    // Build groups per bookcase: when viewing "All Types" (no single-type chip or shelf filter),
    // cross-media works of the same series group together; when filtered to a specific type (e.g.
    // Manga or Light Novel), only works & side stories of that type are included.
    val groupsByBookcaseId = remember(
        localSeries, localChapters, serverItems, selectedFilter, serverReachable, titleMetadata,
        separatedSpinOffs, bookcases, activeCategory, activeGenre, baseLibraryGroups, favoriteBookIds
    ) {
        val cache = HashMap<Pair<ShelfSortMode, Boolean>, List<ShelfGroup>>()
        cache[ShelfSortMode.BY_TYPE to true] = baseLibraryGroups
        bookcases.associate { cfg ->
            val groupAcrossTypes = activeCategory == null && cfg.contentFilter == BookshelfContentFilter.ALL
            val base = cache.getOrPut(cfg.sortMode to groupAcrossTypes) {
                ShelfDomainBuilder.buildGroupsRemembered(
                    localSeries = localSeries,
                    localChapters = localChapters,
                    serverItems = serverItems,
                    filter = selectedFilter,
                    serverReachable = serverReachable,
                    titleMetadata = titleMetadata,
                    separatedSpinOffs = separatedSpinOffs,
                    sortMode = cfg.sortMode,
                    groupAcrossTypes = groupAcrossTypes
                )
            }
            val scoped = cfg.contentFilter.applyTo(base)
            val smartFiltered = ShelfDomainBuilder.applySmartFilter(
                groups = scoped,
                smartFilter = cfg.smartFilter,
                genreFilter = cfg.genreFilter,
                favoriteBookIds = favoriteBookIds,
                pinnedGroupIds = cfg.pinnedGroupIds
            )
            cfg.id to ShelfDomainBuilder.filterByMetadata(smartFiltered, activeCategory, activeGenre)
        }
    }
    val groups = groupsByBookcaseId[activeBookcase.id].orEmpty()
    val liveBooksById = remember(baseLibraryGroups) {
        baseLibraryGroups.flatMap { it.books }.associateBy { it.id }
    }

    // Each shelved book's layout (scoped by bookcaseId), for where its pull-out flight starts.
    // Read only when a book is tapped, so a plain map: nothing recomposes as books move.
    val measuredBounds = remember { HashMap<String, LayoutCoordinates>() }
    var pullOutSession by remember { mutableStateOf<PullOutSession?>(null) }
    // An opening that handed over to another screen keeps its last frame up until the shelf is
    // torn down beneath that screen. Coming back before that (Back while the reader or chapter list
    // is still fading in) would leave the shelf covered by that frame, or the bare opening stage,
    // with nothing to dismiss it: the shelf being shown again puts the book away.
    var handedOver by remember { mutableStateOf(false) }
    val shelfLifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(shelfLifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && handedOver) {
                handedOver = false
                pullOutSession = null
                setOpeningFullScreen(false)
            }
        }
        shelfLifecycle.addObserver(observer)
        onDispose { shelfLifecycle.removeObserver(observer) }
    }

    // Context menu & modal dialogs
    var contextMenuBook by remember { mutableStateOf<ShelfBook?>(null) }
    var contextMenuBookcaseId by remember { mutableStateOf(DEFAULT_BOOKCASE_ID) }
    // Dividers the reader stands between books on each bookshelf.
    val dividerContext = LocalContext.current
    val shelfDividers by ShelfDividerStore.flow(dividerContext).collectAsState()
    var editingDividerId by remember { mutableStateOf<String?>(null) }
    // A divider being set up before it's placed, and one taken off the shelf to look at.
    var newDivider by remember { mutableStateOf<ShelfDivider?>(null) }
    var inspectedDividerId by remember { mutableStateOf<String?>(null) }

    // Per-visible-bookcase layout metrics so dividers, add-before/after, and cross-shelf drag work on every pane.
    class BookcasePaneState(val listState: LazyListState) {
        var bounds: Rect = Rect.Zero
        var widthDp: Int = 300
        var rows: List<ShelfRow> = emptyList()
        val bays: HashMap<Int, Rect> = HashMap()
    }
    val paneStates = remember { HashMap<String, BookcasePaneState>() }

    fun addDivider(bookcaseId: String, shelf: Int, offsetDp: Int) {
        newDivider = ShelfDivider(
            id = ShelfDividerStore.newId(),
            shelf = shelf,
            offsetDp = offsetDp.coerceAtLeast(0),
            bookcaseId = bookcaseId
        )
    }
    /** Stands a divider just left or right of where [book] is now on [bookcaseId]. */
    fun addDividerBy(bookcaseId: String, book: ShelfBook, after: Boolean) {
        val rows = paneStates[bookcaseId]?.rows
            ?: paneStates.values.firstOrNull()?.rows
            ?: return
        val row = rows.firstOrNull { r -> r.segments.any { seg -> seg.books.any { it.id == book.id } } } ?: return
        val x = row.offsetOf(book.id) ?: return
        addDivider(
            bookcaseId = bookcaseId,
            shelf = row.rowIndex,
            offsetDp = if (after) x + book.style.widthDp + ShelfDomainBuilder.DIVIDER_GAP_DP else x
        )
    }
    // Moving a divider: press, hold and drag it anywhere within a bookcase or across side-by-side bookcases.
    var dividerDrag by remember { mutableStateOf<DividerDrag?>(null) }
    val density = LocalDensity.current.density
    /** Where a divider would land with the finger at [pointer]: (bookcase, shelf, dp from its left end). */
    fun dropTarget(drag: DividerDrag, pointer: Offset): DividerDropTarget? {
        val activePanes = paneStates.entries.filter { (_, p) -> p.bounds != Rect.Zero }
        if (activePanes.isEmpty()) return null
        val (targetBookcaseId, pane) = activePanes.firstOrNull { (_, p) ->
            pointer.x in p.bounds.left..p.bounds.right
        } ?: activePanes.minByOrNull { (_, p) ->
            when {
                pointer.x < p.bounds.left -> p.bounds.left - pointer.x
                pointer.x > p.bounds.right -> pointer.x - p.bounds.right
                else -> 0f
            }
        } ?: return null
        val visible = pane.listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? Int }.toSet()
        // Each shelf answers for its bay plus the board and plates under it.
        val below = 70f * density
        val (shelf, bay) = pane.bays.filterKeys { it in visible }.entries.minByOrNull { (_, r) ->
            when {
                pointer.y < r.top -> r.top - pointer.y
                pointer.y > r.bottom + below -> pointer.y - r.bottom - below
                else -> 0f
            }
        }?.toPair() ?: return null
        val left = (pointer.x - drag.grab.x - bay.left) / density
        val maxOffset = (pane.widthDp - drag.divider.widthDp).coerceAtLeast(0)
        return DividerDropTarget(
            bookcaseId = targetBookcaseId,
            shelf = shelf,
            offsetDp = left.roundToInt().coerceIn(0, maxOffset)
        )
    }
    val dividerMove = remember {
        DividerMoveHandler(
            onStart = { divider, pointer, grab -> dividerDrag = DividerDrag(divider, pointer, grab) },
            onMove = { pointer -> dividerDrag = dividerDrag?.let { d -> d.copy(pointer = pointer, target = dropTarget(d, pointer)) } },
            onDrop = {
                val d = dividerDrag
                dividerDrag = null
                val target = d?.target
                if (d != null && target != null && (
                        target.bookcaseId != d.divider.bookcaseId ||
                            target.shelf != d.divider.shelf ||
                            target.offsetDp != d.divider.offsetDp
                        )
                ) {
                    ShelfDividerStore.update(
                        dividerContext,
                        d.divider.copy(
                            bookcaseId = target.bookcaseId,
                            shelf = target.shelf,
                            offsetDp = target.offsetDp
                        )
                    )
                }
            },
            onCancel = { dividerDrag = null },
            onHold = { inspectedDividerId = it.id }
        )
    }
    // Near the top or bottom of a bookcase while moving a divider: scroll that bookcase to reach other shelves.
    val dragging = dividerDrag != null
    LaunchedEffect(dragging) {
        if (!dragging) return@LaunchedEffect
        val edge = 72f * density
        while (true) {
            withFrameNanos { }
            val d = dividerDrag ?: break
            val paneId = d.target?.bookcaseId ?: d.divider.bookcaseId
            val pane = paneStates[paneId] ?: continue
            val y = d.pointer.y
            val step = when {
                y < pane.bounds.top + edge -> -(1f - (y - pane.bounds.top).coerceAtLeast(0f) / edge) * 18f * density
                y > pane.bounds.bottom - edge -> (1f - (pane.bounds.bottom - y).coerceAtLeast(0f) / edge) * 18f * density
                else -> 0f
            }
            if (step != 0f) {
                pane.listState.scrollBy(step)
                dividerDrag = dividerDrag?.let { it.copy(target = dropTarget(it, it.pointer)) }
            }
        }
    }
    var showNewSeriesDialog by remember { mutableStateOf(false) }
    var newSeriesTitle by remember { mutableStateOf("") }
    var renameTargetBook by remember { mutableStateOf<ShelfBook?>(null) }
    var renameText by remember { mutableStateOf("") }
    var moveToSeriesBook by remember { mutableStateOf<ShelfBook?>(null) }
    var pendingDelete by remember { mutableStateOf<PendingShelfDelete?>(null) }
    var flagTargetBook by remember { mutableStateOf<ShelfBook?>(null) }
    var tagEditBook by remember { mutableStateOf<ShelfBook?>(null) }
    var offlineReadBook by remember { mutableStateOf<ShelfBook?>(null) }
    var retryingConnection by remember { mutableStateOf(false) }

    val userLocalSeries = remember(localSeries) { localSeries.filter { it.remoteId == null } }
    val downloadedSeriesCounts = remember(localChapters, serverItems, localSeries) {
        val remoteIds = buildSet {
            for (item in serverItems) {
                if (!item.deleted && !item.seriesId.isNullOrBlank()) add(item.seriesId)
            }
            for (s in localSeries) {
                if (!s.remoteId.isNullOrBlank()) add(s.remoteId)
            }
        }
        remoteIds.associateWith { sid ->
            downloadedChaptersForRemoteSeries(sid, localChapters, serverItems, localSeries).size
        }
    }

    val importProgress by container.libraryRepository.importProgress.collectAsState()
    val conversionJobs by container.conversionRepository.jobs.collectAsState()
    val activeConversion = conversionJobs.values.firstOrNull { it.state is ConversionRepository.State.Running }
        ?: conversionJobs.values.firstOrNull { it.state is ConversionRepository.State.Queued }
    val shelfContext = LocalContext.current
    // Only for the progress/finished notifications; conversion works without it.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    fun startEpubConversion(book: ShelfBook) {
        val chapterId = book.localChapterId ?: return
        scope.launch {
            val chapter = container.libraryRepository.getChapter(chapterId) ?: return@launch
            container.conversionRepository.enqueuePdfToEpub(chapter)
            if (Build.VERSION.SDK_INT >= 33 && !ConversionWorker.canNotify(shelfContext)) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            snackbarHostState.showSnackbar("Converting \"${book.title}\" to EPUB. It will appear on your shelf when it's ready.")
        }
    }

    LaunchedEffect(Unit) {
        container.conversionRepository.finished.collect { job ->
            when (val state = job.state) {
                is ConversionRepository.State.Done -> {
                    val result = snackbarHostState.showSnackbar(
                        message = "\"${job.title}\" is ready as EPUB.",
                        actionLabel = "Open",
                        duration = SnackbarDuration.Long
                    )
                    if (result == SnackbarResult.ActionPerformed) onOpenTarget(OpenTarget.LocalChapter(state.resultChapterId))
                }
                is ConversionRepository.State.Failed -> snackbarHostState.showSnackbar(state.message, duration = SnackbarDuration.Long)
                else -> Unit
            }
        }
    }

    // Imports run on the app scope so leaving the shelf doesn't stop a big folder halfway.
    // Spine art: the title whose spine art is being picked, and the image picker for it.
    var spineArtTargetKey by remember { mutableStateOf<String?>(null) }
    val spineArtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val key = spineArtTargetKey
        spineArtTargetKey = null
        if (uri != null && key != null) {
            container.appScope.launch {
                val ok = runCatching {
                    container.coverRepository.setSpineArt(key, container.bookStorage.readBytes(uri))
                }.getOrDefault(false)
                scope.launch { snackbarHostState.showSnackbar(if (ok) "Spine art set." else "That image couldn't be used as spine art.") }
            }
        }
    }
    fun pickSpineArt(key: String) {
        spineArtTargetKey = key
        spineArtLauncher.launch(arrayOf("image/*"))
    }

    fun runImport(block: suspend () -> ImportResult) {
        container.appScope.launch {
            val result = block()
            val message = when (result) {
                is ImportResult.Success -> result.summary
                is ImportResult.Failure -> result.message
            }
            // One book or one series added: offer to give it spine art right away.
            val spineKey = (result as? ImportResult.Success)?.singleSpineArtKey
                ?.takeIf { !container.coverRepository.hasSpineArt(it) }
            scope.launch {
                val action = snackbarHostState.showSnackbar(
                    message = message,
                    actionLabel = if (spineKey != null) "Add Spine Art" else null,
                    duration = if (spineKey != null) SnackbarDuration.Long else SnackbarDuration.Short
                )
                if (action == SnackbarResult.ActionPerformed && spineKey != null) pickSpineArt(spineKey)
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) runImport { container.libraryRepository.importFiles(uris) }
    }
    val folderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) runImport { container.libraryRepository.importFolder(uri) }
    }
    val libraryIsEmpty = localChapters.isEmpty() && serverItems.isEmpty() && localSeries.isEmpty()

    val foldState = LocalFoldState.current
    val paperFolder = rememberPaperFolderAccess()
    val folderMove by container.libraryFolderMover.progress.collectAsState()

    /** A book's main series books and the spin-offs shelved with it. */
    fun seriesFamily(book: ShelfBook, sourceGroups: List<ShelfGroup>): Pair<List<ShelfBook>, List<ShelfBook>> {
        val owningGroup = sourceGroups.firstOrNull { g -> g.books.any { it.id == book.id } }
            ?: return listOf(book) to emptyList()
        if (owningGroup.isMangaSection) {
            val rootId = book.spinOffParentKey ?: book.id
            val root = owningGroup.books.firstOrNull { it.id == rootId } ?: book
            return listOf(root) to owningGroup.books.filter { it.spinOffParentKey == rootId }
        }
        val main = owningGroup.books.filter { !it.isSpinOff }
        val spinOffs = owningGroup.books.filter { it.isSpinOff }
        return (main.ifEmpty { listOf(book) }) to spinOffs
    }

    /** The pull-out for [book]: always includes every work in the series (main + spin-offs/side stories). */
    fun pullOutFor(
        book: ShelfBook,
        bookcaseId: String = activeBookcase.id,
        sourceGroups: List<ShelfGroup> = groups,
        coverRect: Rect? = null
    ): PullOutSession {
        val (main, spinOffs) = seriesFamily(book, sourceGroups)
        val owningGroup = sourceGroups.firstOrNull { g -> g.books.any { it.id == book.id } }
        // Standalone book -> that book; prose series -> every book in the series (01 §2.5).
        val mainToPull = if (owningGroup != null && !owningGroup.isMangaSection && main.size > 1) main
        else listOf(main.firstOrNull { it.id == book.id } ?: main.first())
        val books = (mainToPull + spinOffs).distinctBy { it.id }
        val prefix = "$bookcaseId:"
        val boundsForPane = buildMap<String, Rect> {
            measuredBounds.forEach { (k, coords) ->
                if (k.startsWith(prefix) && coords.isAttached) {
                    put(k.removePrefix(prefix), Rect(coords.positionInRoot(), coords.size.toSize()))
                }
            }
        }
        val faceOutOnShelf = paneStates[bookcaseId]?.rows
            ?.flatMap { it.segments }
            ?.flatMap { it.faceOutIds }
            ?.toSet()
            .orEmpty()
        return PullOutSession(
            books = books,
            initialSelectedId = book.id.takeIf { id -> books.any { it.id == id } } ?: books.first().id,
            measuredBoundsById = boundsForPane,
            coverRect = coverRect,
            faceOutBookIds = faceOutOnShelf,
            spinOffCount = spinOffs.mapNotNull { it.spinOffKey }.distinct().size.coerceAtLeast(if (spinOffs.isEmpty()) 0 else 1),
            showingSpinOffs = spinOffs.isNotEmpty()
        )
    }

    fun handleTapBook(
        book: ShelfBook,
        bookcaseId: String = activeBookcase.id,
        sourceGroups: List<ShelfGroup> = groups,
        fromCover: Boolean = false
    ) {
        val session = pullOutFor(
            book = book,
            bookcaseId = bookcaseId,
            sourceGroups = sourceGroups,
            coverRect = if (fromCover) coverTileBounds[book.id] else null
        )
        val booksToPull = session.books
        // Decode stored shelf covers into memory during the spine-first slide so the 3D turn is instant.
        container.appScope.launch {
            booksToPull.forEach { target ->
                target.coverSource?.let { src ->
                    if (container.coverRepository.getCachedIfAvailable(src, shelfEink = true) == null) {
                        runCatching { container.coverRepository.loadCover(src, shelfEink = true) }
                    }
                }
            }
        }
        pullOutSession = session
    }

    val coverRevision by container.coverRepository.revision.collectAsState()

    fun findCoverOnline(book: ShelfBook) {
        container.appScope.launch {
            val targets = OnlineCoverTargets.build(localSeries, localChapters, serverItems, titleMetadata)
            val target = OnlineCoverTargets.targetFor(book, targets)
            val found = target != null && container.onlineCovers.refreshOne(target)
            scope.launch {
                snackbarHostState.showSnackbar(
                    if (found) "Found a cover for ${book.title}." else "No matching cover found online for ${book.title}."
                )
            }
        }
    }

    fun handleDownloadBook(book: ShelfBook) {
        if (!serverReachable) {
            offlineReadBook = book
            return
        }
        val itemId = book.serverItemId ?: return
        scope.launch {
            val item = container.libraryRepository.getServerItem(itemId) ?: return@launch
            container.downloadRepository.enqueueDownload(item)
        }
    }

    fun handleDownloadAndOpen(book: ShelfBook) {
        if (!serverReachable) {
            offlineReadBook = book
            return
        }
        val itemId = book.serverItemId ?: return
        scope.launch {
            val item = container.libraryRepository.getServerItem(itemId) ?: return@launch
            snackbarHostState.showSnackbar("Downloading ${item.title}…")
            val result = container.downloadRepository.downloadItem(item)
            result.onSuccess { chapter ->
                onOpenTarget(OpenTarget.LocalChapter(chapter.id))
            }.onFailure { err ->
                if (err is ServerException && err.affectsGlobalReachability) {
                    offlineReadBook = book
                } else {
                    snackbarHostState.showSnackbar(err.message ?: "Download failed")
                }
            }
        }
    }

    val emptyUserLocalSeries = remember(localSeries, localChapters) {
        localSeries.filter { s ->
            s.remoteId == null && localChapters.none { it.seriesLocalId == s.localId }
        }
    }

    // Colors are read here: the plan is built off the composition.
    val readerBackdrop = PaperColors.ReadingPage
    val comicBackdrop = PaperColors.ComicSurround
    val pageInk = PaperColors.Ink

    /**
     * Where [book] leads and the page to reveal: the reader's last snapshot of it when one fits
     * this screen, otherwise its first page laid out as the reader will show it.
     */
    val shelfDensity = LocalDensity.current.density
    // The book face of the printed contents page; plain serif if the bundled font can't load.
    val contentsSerif = remember(shelfContext) {
        runCatching { ResourcesCompat.getFont(shelfContext, R.font.literata_variable) }.getOrNull() ?: Typeface.SERIF
    }
    val contentsSerifItalic = remember(shelfContext) {
        runCatching { ResourcesCompat.getFont(shelfContext, R.font.literata_italic_variable) }.getOrNull()
            ?: Typeface.create(Typeface.SERIF, Typeface.ITALIC)
    }

    suspend fun prepareOpening(book: ShelfBook, toContents: Boolean, screen: IntSize, wideScreen: Boolean): OpeningPlan {
        val resolved = ShelfOpening.resolve(book, toContents, localChapters, serverItems, serverReachable)
        val series = resolved.target as? OpenTarget.MangaContents
        if (series != null && book.isManga && CONTENTS_OPENING == ContentsOpeningStyle.CARDS) {
            // A comic series going to its chapter list deals its chapters into the list.
            val deal = ShelfOpening.contentsDeal(book.title, series, localChapters, serverItems)
            // Each card's cover drawn once at its dealt size, so the animation only blits them.
            val cardW = (ContentsRowCoverW.value * shelfDensity).roundToInt()
            val cardH = (ContentsRowCoverH.value * shelfDensity).roundToInt()
            val cards = deal.cards.take(MAX_DEALT_CARDS)
            val covers = withTimeoutOrNull(600L) {
                coroutineScope {
                    cards.map { card -> async { runCatching { container.coverRepository.loadCover(card.cover) }.getOrNull() } }
                        .map { it.await() }
                }
            } ?: List(cards.size) { null }
            val thumbs = withContext(Dispatchers.Default) {
                covers.map { cover ->
                    renderDealThumb(
                        cover = cover,
                        widthPx = cardW,
                        heightPx = cardH,
                        fill = if (cover != null) PaperColors.CoverPaper else Color(book.style.fillArgb),
                        ink = PaperColors.Ink,
                        borderPx = shelfDensity
                    )
                }
            }
            return OpeningPlan(target = resolved.target, targetKey = null, page = null, contentsDeal = deal, dealThumbs = thumbs)
        }
        if (series != null && book.isManga && screen.width > 0 && screen.height > 0) {
            // A comic series going to its chapter list opens on a printed contents page.
            val mode = ShelfOpening.readingMode(book, readerSettings.bookPaging, readerSettings.mangaDirection)
            val image = withTimeoutOrNull(700L) {
                withContext(Dispatchers.Default) {
                    ShelfOpening.renderContentsPage(
                        seriesTitle = book.title,
                        entries = ShelfOpening.contentsEntries(series, localChapters, serverItems),
                        screenWidth = screen.width,
                        screenHeight = screen.height,
                        paper = PaperColors.ReadingPage,
                        ink = PaperColors.Ink,
                        quietInk = PaperColors.QuietText,
                        accent = PaperColors.AccentTeal,
                        highlight = PaperColors.CurrentRowHighlight,
                        serif = contentsSerif,
                        serifItalic = contentsSerifItalic
                    )
                }
            }
            image?.prepareToDraw()
            return OpeningPlan(
                target = resolved.target,
                targetKey = null,
                page = null,
                contentsPage = image?.let { OpeningPage(it, SnapshotLayout.PAGE, mode.rightToLeft, 1f) }
            )
        }
        val targetKey = ShelfOpening.targetKey(resolved.target)
        if (targetKey == null || screen.width <= 0 || screen.height <= 0) {
            return OpeningPlan(resolved.target, null, null)
        }
        // Start getting the chapter ready now, while the book is still pulled out.
        container.readingPrefetcher.prefetch(resolved.target, resolved.chapter, resolved.item, screen.width)
        // Never hold the animation up for long: a slow cover just means the plain opening.
        // The animation follows how the title reads now, whatever kind of title it is.
        var mode = ShelfOpening.readingMode(book, readerSettings.bookPaging, readerSettings.mangaDirection)
        // A paged comic gets the same check the reader makes on every opening (webtoons cut into
        // page-sized slices look like pages by shape), so the animation shows the strip the reader
        // will, not facing pages it then abandons. It runs while the book sits on the desk, and the
        // pages it loads are the ones the reader shows first.
        val metadata = book.metadata
        val source = ShelfOpening.firstPageSource(resolved)
        if (book.isManga && !mode.scrolls && metadata != null &&
            metadata.directionOverride == null && readerSettings.longStripAutoDetect && source != null
        ) {
            val pageCount = resolved.item?.effectivePageCount ?: resolved.chapter?.pageCount ?: 0
            val from = (resolved.chapter?.lastPosition ?: resolved.item?.streamPosition ?: 0).coerceAtLeast(0)
            val sliced = withTimeoutOrNull(STRIP_CHECK_TIMEOUT_MS) {
                checkSlicedStrip(pageCount, from) { index ->
                    container.coverRepository.loadChapterPage(source, index, screen.width)?.edgeProfiles()
                }
            }
            if (sliced == true) {
                container.titleMetadataRepository.recordLayout(metadata.key, PageLayout.STRIP, pageCount)
                mode = ShelfOpening.ReadingMode(scrolls = true, rightToLeft = false)
            }
        }
        val spreads = wideScreen && readerSettings.pageSpreads
        val stripFraction = ShelfOpening.stripWidthFraction(screen.width, screen.height, wideScreen)
        val page = withTimeoutOrNull(900L) {
            container.readerSnapshots.load(resolved.snapshotKeys, screen.width, screen.height)
                ?.takeIf { ShelfOpening.snapshotMatches(it.info.layout, mode, spreads) }
                ?.let { shot ->
                    OpeningPage(
                        image = shot.image,
                        layout = shot.info.layout,
                        rightToLeft = mode.rightToLeft,
                        stripWidthFraction = stripFraction
                    )
                } ?: run {
                // Titles read as page images (comics, PDFs) show the page they were left on; facing
                // pages pair from the first one. Text books open on their cover.
                val paged = resolved.target is OpenTarget.StreamPages ||
                    resolved.chapter?.kind in setOf(ChapterKind.IMAGES, ChapterKind.CBZ, ChapterKind.PDF)
                val position = if (!paged) 0 else {
                    val saved = if (resolved.target is OpenTarget.LocalChapter) resolved.chapter?.lastPosition else resolved.item?.streamPosition
                    (saved ?: 0).coerceAtLeast(0)
                }
                val pairs = source != null && paged && spreads && !mode.scrolls
                val firstIndex = if (pairs) position - position % 2 else position
                val firstPage = source?.let {
                    if (firstIndex == 0) runCatching { container.coverRepository.loadOriginalCover(it) }.getOrNull()
                    else container.coverRepository.loadChapterPage(it, firstIndex, screen.width)
                }
                val secondPage = if (pairs) container.coverRepository.loadChapterPage(source!!, firstIndex + 1, screen.width) else null
                val layout = when {
                    mode.scrolls -> SnapshotLayout.STRIP
                    ShelfOpening.opensOnSpread(firstPage, secondPage) -> SnapshotLayout.SPREAD
                    else -> SnapshotLayout.PAGE
                }
                val rtl = mode.rightToLeft
                val image = withContext(Dispatchers.Default) {
                    ShelfOpening.renderFirstPage(
                        firstPage = firstPage,
                        layout = layout,
                        secondPage = secondPage,
                        rightToLeft = rtl,
                        stripWidthFraction = stripFraction,
                        screenWidth = screen.width,
                        screenHeight = screen.height,
                        backdrop = if (book.isManga) comicBackdrop else readerBackdrop,
                        ink = pageInk,
                        title = resolved.chapter?.title ?: resolved.item?.title ?: book.title,
                        author = book.author
                    )
                }
                OpeningPage(image, layout, rtl, stripFraction)
            }
        }
        // Upload to the GPU now, not on the first frame that draws it.
        page?.image?.prepareToDraw()
        return OpeningPlan(resolved.target, targetKey, page)
    }

    val searchMatches = remember(searchQuery, bookcases, groupsByBookcaseId, activeBookcase.id) {
        ShelfSearch.findMatches(
            rawQuery = searchQuery,
            bookcases = bookcases,
            groupsByBookcaseId = groupsByBookcaseId,
            activeBookcaseId = activeBookcase.id
        )
    }
    val safeSearchMatchIndex = if (searchMatches.isEmpty()) 0 else activeSearchMatchIndex.coerceIn(0, searchMatches.lastIndex)
    val activeSearchMatch = searchMatches.getOrNull(safeSearchMatchIndex)
    val highlightedBookId = activeSearchMatch?.book?.id

    // Smoothly navigate directly to the active search hit on the shelf (or Cover Grid).
    LaunchedEffect(activeSearchMatch?.bookcaseId, activeSearchMatch?.book?.id, libraryLayout, searchScrollNonce) {
        val hit = activeSearchMatch ?: return@LaunchedEffect
        if (libraryLayout == LibraryLayout.COVERS) {
            if (activeBookcaseIndex != hit.bookcaseIndex) {
                activeBookcaseIndex = hit.bookcaseIndex
                withFrameNanos { }
            }
            val targetGroups = groupsByBookcaseId[hit.bookcaseId].orEmpty()
            val gridIdx = coverGridItemIndexForBook(targetGroups, hit.book.id)
            if (gridIdx >= 0) {
                runCatching { coverGridState.animateScrollToItem(gridIdx) }
            }
        } else {
            if (paneStates[hit.bookcaseId] == null && activeBookcaseIndex != hit.bookcaseIndex) {
                activeBookcaseIndex = hit.bookcaseIndex
            }
            // Wait up to a few frames if switching to a newly composed bookcase pane.
            var pane = paneStates[hit.bookcaseId]
            var tries = 0
            while ((pane == null || pane.rows.isEmpty()) && tries < 6) {
                withFrameNanos { }
                pane = paneStates[hit.bookcaseId]
                tries++
            }
            if (pane != null) {
                val rowIdx = ShelfSearch.findRowIndexForBook(pane.rows, hit.book.id)
                if (rowIdx >= 0) {
                    val itemOffset = if (libraryIsEmpty) 1 else 0
                    runCatching { pane.listState.animateScrollToItem(index = rowIdx + itemOffset, scrollOffset = -40) }
                }
            }
        }
    }

    Box(modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage)) {
        Row(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                // Top region: Large Library title, quick sort/shelves actions, filter bar, optional offline banner
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // The search field sits between the title and the buttons; on a narrow screen (the
                    // cover screen) it gets its own row under them instead of being squeezed away.
                    val searchField: @Composable (Modifier) -> Unit = { fieldModifier ->
                        // Live direct-navigation search bar between the title and the Shelves button:
                        // typing "s" jumps straight to the "S" section.
                        Row(
                            modifier = fieldModifier
                                .height(ShelfHeaderControlHeight)
                                .background(PaperColors.CoverPaper)
                                .border(
                                    width = if (searchQuery.isNotBlank()) 1.5.dp else 1.dp,
                                    color = if (searchQuery.isNotBlank()) PaperColors.AccentTeal else PaperColors.Ink
                                )
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = "Search library",
                                modifier = Modifier.size(17.dp),
                                tint = if (searchQuery.isNotBlank()) PaperColors.AccentTeal else PaperColors.QuietText
                            )
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Jump to story",
                                        fontFamily = PaperFonts.UiSans,
                                        fontSize = 13.sp,
                                        color = PaperColors.QuietText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = { next ->
                                        searchQuery = next
                                        activeSearchMatchIndex = 0
                                        searchScrollNonce++
                                    },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        fontFamily = PaperFonts.Literary,
                                        fontSize = 14.sp,
                                        color = PaperColors.Ink
                                    ),
                                    cursorBrush = SolidColor(PaperColors.AccentTeal),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(
                                        onSearch = {
                                            keyboardController?.hide()
                                            searchScrollNonce++
                                        }
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (searchQuery.isNotBlank()) {
                                Text(
                                    text = if (searchMatches.isEmpty()) "0" else "${safeSearchMatchIndex + 1}/${searchMatches.size}",
                                    fontFamily = PaperFonts.UiSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    color = if (searchMatches.isEmpty()) PaperColors.Rust else PaperColors.AccentTeal
                                )
                                if (searchMatches.size > 1) {
                                    Icon(
                                        imageVector = Icons.Outlined.KeyboardArrowUp,
                                        contentDescription = "Previous match",
                                        tint = PaperColors.Ink,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clickable {
                                                activeSearchMatchIndex = if (safeSearchMatchIndex > 0) {
                                                    safeSearchMatchIndex - 1
                                                } else {
                                                    searchMatches.lastIndex
                                                }
                                                searchScrollNonce++
                                            }
                                    )
                                    Icon(
                                        imageVector = Icons.Outlined.KeyboardArrowDown,
                                        contentDescription = "Next match",
                                        tint = PaperColors.Ink,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clickable {
                                                activeSearchMatchIndex = (safeSearchMatchIndex + 1) % searchMatches.size
                                                searchScrollNonce++
                                            }
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear search",
                                    tint = PaperColors.QuietText,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clickable {
                                            searchQuery = ""
                                            activeSearchMatchIndex = 0
                                        }
                                )
                            }
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val narrowHeader = maxWidth < NARROW_HEADER_WIDTH
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Library",
                            fontFamily = PaperFonts.Literary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 30.sp,
                            color = PaperColors.Ink
                        )
                        Spacer(Modifier.width(12.dp))
                        if (!narrowHeader) {
                            searchField(Modifier.weight(1f))
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        Spacer(Modifier.width(8.dp))
                        // Which types and genre the shelf shows, as a dropdown (it used to be a row of chips).
                        ShelfTagFilterMenu(
                            shelfFilter = selectedFilter,
                            summary = tagSummary,
                            category = activeCategory,
                            genre = activeGenre,
                            onCategoryChange = { categoryFilter = it },
                            onGenreChange = { genreFilter = it }
                        )
                        Spacer(Modifier.width(8.dp))
                        // Unified Shelves button (houses Sort, Customize, and multi-bookshelf management).
                        Row(
                            modifier = Modifier
                                .height(ShelfHeaderControlHeight)
                                .background(if (bookcases.size > 1) PaperColors.AccentTeal else PaperColors.CoverPaper)
                                .border(1.dp, if (bookcases.size > 1) PaperColors.AccentTeal else PaperColors.Ink)
                                .clickable { showBookshelfManager = true }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ViewColumn,
                                contentDescription = "Shelves, sort, and customize",
                                modifier = Modifier.size(15.dp),
                                tint = if (bookcases.size > 1) PaperColors.CoverPaper else PaperColors.Ink
                            )
                            Text(
                                text = if (bookcases.size > 1) "Shelves (${bookcases.size})" else "Shelves",
                                fontFamily = PaperFonts.UiSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                color = if (bookcases.size > 1) PaperColors.CoverPaper else PaperColors.Ink
                            )
                        }
                    }
                            if (narrowHeader) searchField(Modifier.fillMaxWidth())
                        }
                    }

                    // Matches of the search in the header, to step through or open.
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (searchQuery.isNotBlank() && searchMatches.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                searchMatches.take(12).forEachIndexed { idx, match ->
                                    val selected = idx == safeSearchMatchIndex
                                    Box(
                                        modifier = Modifier
                                            .background(if (selected) PaperColors.AccentTeal else PaperColors.CoverPaper)
                                            .border(1.dp, if (selected) PaperColors.Ink else PaperColors.QuietText)
                                            .clickable {
                                                keyboardController?.hide()
                                                if (selected) {
                                                    val targetGroups = groupsByBookcaseId[match.bookcaseId].orEmpty()
                                                    handleTapBook(
                                                        match.book,
                                                        match.bookcaseId,
                                                        targetGroups,
                                                        fromCover = libraryLayout == LibraryLayout.COVERS
                                                    )
                                                } else {
                                                    activeSearchMatchIndex = idx
                                                    searchScrollNonce++
                                                }
                                            }
                                            .padding(horizontal = 9.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = match.displayTitle,
                                            fontFamily = PaperFonts.Literary,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            fontSize = 11.sp,
                                            color = if (selected) PaperColors.CoverPaper else PaperColors.Ink,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    importProgress?.let { ImportProgressLine(it) }
                    folderMove?.let { PaperFolderMoveLine(it) }
                    PaperFolderPrompt(paperFolder)
                    activeConversion?.let { ConversionProgressLine(it) }
                    if (!serverReachable && (publicToken.isNotBlank() || sourceAccounts.isNotEmpty() || serverItems.isNotEmpty())) {
                        PaperOfflineBanner(text = "Not connected to server. Showing only downloaded books and manga.")
                    } else if (!lastSyncError.isNullOrBlank() && publicToken.isNotBlank()) {
                        PaperOfflineBanner(text = lastSyncError!!)
                    }
                }

                // Bookcase area: supports 1 bookcase on phones or 2–3 side-by-side on unfolded foldables / tablets.
                val shelfRefreshState = rememberPullToRefreshState()
                PullToRefreshBox(
                    isRefreshing = isUserRefreshing,
                    onRefresh = {
                        container.appScope.launch {
                            container.catalogRepository.syncCatalog(userInitiated = true)
                        }
                    },
                    state = shelfRefreshState,
                    indicator = { PaperRefreshIndicator(shelfRefreshState, isUserRefreshing) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        val areaWidthDp = maxWidth.value.toInt()
                        val sideBySideCount = if (libraryLayout == LibraryLayout.COVERS) 1 else {
                            computeSideBySideBookcaseCount(
                                availableWidthDp = areaWidthDp,
                                isWide = foldState.isWide,
                                bookcaseCount = bookcases.size,
                                sideBySideEnabled = shelfSettings.sideBySideOnWide
                            )
                        }
                        val maxStart = (bookcases.size - sideBySideCount).coerceAtLeast(0)
                        val startIdx = safeActiveIndex.coerceIn(0, maxStart)
                        val visibleBookcases = remember(bookcases, startIdx, sideBySideCount) {
                            bookcases.subList(startIdx, (startIdx + sideBySideCount).coerceAtMost(bookcases.size))
                        }

                        val hiddenIds = remember(pullOutSession) {
                            pullOutSession?.books?.map { it.id }?.toSet().orEmpty()
                        }

                        val emptySeriesStrip: @Composable () -> Unit = {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "EMPTY SERIES",
                                    fontFamily = PaperFonts.Literary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    letterSpacing = 1.5.sp,
                                    color = PaperColors.QuietText
                                )
                                emptyUserLocalSeries.forEach { series ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(PaperColors.CoverPaper)
                                            .border(1.dp, PaperColors.Ink)
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = series.title,
                                            fontFamily = PaperFonts.Literary,
                                            fontWeight = FontWeight.Medium,
                                            color = PaperColors.Ink
                                        )
                                        PaperTextButton(onClick = { onOpenLocalSeriesDetail(series.localId) }, tone = ButtonTone.PRIMARY) {
                                            Text("Manage", color = PaperColors.CoverPaper)
                                        }
                                    }
                                }
                            }
                        }

                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            // Switcher strip when there are more bookshelves than fit on screen at once
                            // (e.g., cover screen with 2+ shelves, or 3+ shelves on a 2-pane foldable).
                            if (bookcases.size > visibleBookcases.size) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    bookcases.forEachIndexed { idx, cfg ->
                                        val isVisible = visibleBookcases.any { it.id == cfg.id }
                                        val dotColor = cfg.customColor
                                            ?: cfg.bookshelfStyle.containerBackground(PaperColors.palette)
                                        Row(
                                            modifier = Modifier
                                                .background(if (isVisible) PaperColors.Ink else PaperColors.CoverPaper)
                                                .border(1.dp, PaperColors.Ink)
                                                .clickable { activeBookcaseIndex = idx }
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(9.dp)
                                                    .clip(CircleShape)
                                                    .background(dotColor)
                                                    .border(0.75.dp, if (isVisible) PaperColors.CoverPaper else PaperColors.Ink, CircleShape)
                                            )
                                            Text(
                                                text = cfg.name,
                                                fontFamily = PaperFonts.Literary,
                                                fontWeight = if (isVisible) FontWeight.SemiBold else FontWeight.Normal,
                                                fontSize = 12.sp,
                                                color = if (isVisible) PaperColors.CoverPaper else PaperColors.Ink,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                    if (bookcases.size < BookshelfStore.MAX_BOOKCASES) {
                                        Row(
                                            modifier = Modifier
                                                .background(PaperColors.CoverPaper)
                                                .border(1.dp, PaperColors.QuietText)
                                                .clickable { creatingBookcase = suggestNewBookcaseDraft(bookcases) }
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Add,
                                                contentDescription = "Add bookshelf",
                                                modifier = Modifier.size(14.dp),
                                                tint = PaperColors.Ink
                                            )
                                            Text(
                                                text = "Add",
                                                fontFamily = PaperFonts.UiSans,
                                                fontSize = 11.sp,
                                                color = PaperColors.Ink
                                            )
                                        }
                                    }
                                }
                            }

                            if (libraryLayout == LibraryLayout.COVERS) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .background(PaperColors.ReadingPage)
                                        .border(1.5.dp, PaperColors.Ink)
                                ) {
                                    CoverGridLibrary(
                                        groups = groups,
                                        coverRepository = container.coverRepository,
                                        hiddenBookIds = hiddenIds,
                                        onTileTap = { handleTapBook(it, activeBookcase.id, groups, fromCover = true) },
                                        onTileLongPress = {
                                            contextMenuBookcaseId = activeBookcase.id
                                            contextMenuBook = it
                                        },
                                        onMeasureTile = { id, rect -> coverTileBounds[id] = rect },
                                        onImportFiles = { importLauncher.launch(arrayOf("*/*")) },
                                        onImportFolder = { folderLauncher.launch(null) },
                                        onBrowseServer = onOpenServerBrowser,
                                        onNewSeries = {
                                            newSeriesTitle = ""
                                            showNewSeriesDialog = true
                                        },
                                        header = {
                                            if (libraryIsEmpty) {
                                                EmptyLibraryCard(
                                                    onAddFiles = { importLauncher.launch(arrayOf("*/*")) },
                                                    onAddFolder = { folderLauncher.launch(null) },
                                                    onConnectServer = onOpenServerBrowser
                                                )
                                            }
                                        },
                                        footer = {
                                            if (emptyUserLocalSeries.isNotEmpty()) emptySeriesStrip()
                                        },
                                        gridState = coverGridState,
                                        highlightedBookId = if (activeSearchMatch?.bookcaseId == activeBookcase.id) highlightedBookId else null,
                                        bookScale = activeBookcase.effectiveBookScale
                                    )
                                }
                            } else {
                                val gutterDp = if (foldState.hasVerticalFold && visibleBookcases.size == 2) {
                                    maxOf(10, foldState.verticalHingeWidthDp + 8).dp
                                } else {
                                    10.dp
                                }
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(gutterDp)
                                ) {
                                    visibleBookcases.forEach { bookcase ->
                                        key(bookcase.id) {
                                            // A shelf row holds dozens of books: building one as it scrolls
                                            // into view cost 12-23 ms in that frame. The next row is built
                                            // ahead while idle and passed rows are kept, so scrolling back
                                            // rebuilds nothing. (Building further ahead crowded the idle
                                            // time between frames and missed more of them, on the Fold.)
                                            val paneListState = rememberLazyListState(
                                                cacheWindow = LazyLayoutCacheWindow(ahead = SHELF_CACHE_AHEAD, behind = SHELF_CACHE_BEHIND)
                                            )
                                            val paneState = remember(bookcase.id) { BookcasePaneState(paneListState) }
                                            DisposableEffect(bookcase.id) {
                                                paneStates[bookcase.id] = paneState
                                                onDispose {
                                                    if (paneStates[bookcase.id] === paneState) paneStates.remove(bookcase.id)
                                                }
                                            }
                                            val paneStyle = bookcase.bookshelfStyle
                                            val paneCustomColor = bookcase.customColor
                                            val paneGroups = groupsByBookcaseId[bookcase.id].orEmpty()
                                            val paneDividers = remember(shelfDividers, bookcase.id) {
                                                shelfDividers.filter { it.bookcaseId == bookcase.id }
                                            }

                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .fillMaxHeight()
                                                    .background(paneStyle.containerBackground(PaperColors.palette, paneCustomColor))
                                                    .border(1.5.dp, PaperColors.Ink)
                                                    .onGloballyPositioned { paneState.bounds = it.boundsInRoot() }
                                            ) {
                                                // Slim bookcase header bar when multiple bookshelves are configured.
                                                if (bookcases.size > 1) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .background(PaperColors.CoverPaper)
                                                            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(9.dp)
                                                                .clip(CircleShape)
                                                                .background(
                                                                    paneCustomColor
                                                                        ?: paneStyle.containerBackground(PaperColors.palette)
                                                                )
                                                                .border(0.75.dp, PaperColors.Ink, CircleShape)
                                                        )
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = bookcase.name,
                                                                fontFamily = PaperFonts.Literary,
                                                                fontWeight = FontWeight.SemiBold,
                                                                fontSize = 13.sp,
                                                                color = PaperColors.Ink,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = buildString {
                                                                    append(bookcase.contentFilter.shortLabel)
                                                                    if (bookcase.smartFilter != BookshelfSmartFilter.ALL) {
                                                                        append(" · ${bookcase.smartFilter.displayName}")
                                                                    }
                                                                    append(" · ${bookcase.sortMode.shortLabel}")
                                                                },
                                                                fontFamily = PaperFonts.UiSans,
                                                                fontSize = 10.sp,
                                                                color = PaperColors.QuietText,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                        val paneNextSort = if (bookcase.sortMode == ShelfSortMode.BY_TYPE) {
                                                            ShelfSortMode.ALPHABETICAL_MIXED
                                                        } else {
                                                            ShelfSortMode.BY_TYPE
                                                        }
                                                        IconButton(
                                                            onClick = { BookshelfStore.setSortFor(prefsContext, bookcase.id, paneNextSort) },
                                                            modifier = Modifier.size(30.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Outlined.SortByAlpha,
                                                                contentDescription = "Toggle sort order",
                                                                modifier = Modifier.size(16.dp),
                                                                tint = if (bookcase.sortMode != ShelfSortMode.BY_TYPE) {
                                                                    PaperColors.AccentTeal
                                                                } else {
                                                                    PaperColors.Ink
                                                                }
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = { editingBookcase = bookcase },
                                                            modifier = Modifier.size(30.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Outlined.Tune,
                                                                contentDescription = "Customize bookshelf",
                                                                modifier = Modifier.size(16.dp),
                                                                tint = PaperColors.Ink
                                                            )
                                                        }
                                                    }
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(1.dp)
                                                            .background(PaperColors.Ink)
                                                    )
                                                }

                                                // Optional architectural top frame (Crown Molding or Brass Plaque).
                                                BookcaseCabinetTopHeader(
                                                    cabinetFrame = bookcase.cabinetFrame,
                                                    bookcaseName = bookcase.name,
                                                    style = paneStyle,
                                                    customColor = paneCustomColor
                                                )

                                                BoxWithConstraints(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .fillMaxWidth()
                                                ) {
                                                    val innerWidthDp = (maxWidth.value - 16f).toInt().coerceAtLeast(160)
                                                    val paneRows = remember(
                                                        paneGroups, innerWidthDp, paneDividers,
                                                        bookcase.density, bookcase.bookScale, bookcase.objectScale, bookcase.faceOutBookIds,
                                                        bookcase.faceOutMode, bookcase.horizontalStacks
                                                    ) {
                                                        ShelfDomainBuilder.packIntoShelfRows(
                                                            groups = paneGroups,
                                                            availableRowWidthDp = innerWidthDp,
                                                            includeAddSlot = true,
                                                            dividers = paneDividers,
                                                            density = bookcase.density,
                                                            faceOutIds = bookcase.faceOutBookIds,
                                                            faceOutMode = bookcase.faceOutMode,
                                                            horizontalStacks = bookcase.horizontalStacks,
                                                            bookScale = bookcase.bookScale,
                                                            objectScale = bookcase.objectScale
                                                        )
                                                    }
                                                    SideEffect {
                                                        paneState.rows = paneRows
                                                        paneState.widthDp = innerWidthDp
                                                    }

                                                    LazyColumn(
                                                        state = paneListState,
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(paneStyle.containerBackground(PaperColors.palette, paneCustomColor))
                                                    ) {
                                                        if (libraryIsEmpty) {
                                                            item(key = "empty_library") {
                                                                EmptyLibraryCard(
                                                                    onAddFiles = { importLauncher.launch(arrayOf("*/*")) },
                                                                    onAddFolder = { folderLauncher.launch(null) },
                                                                    onConnectServer = onOpenServerBrowser
                                                                )
                                                            }
                                                        }
                                                        items(paneRows, key = { it.rowIndex }) { row ->
                                                            BookcaseShelfRow(
                                                                row = row,
                                                                coverRepository = container.coverRepository,
                                                                hiddenBookIds = hiddenIds,
                                                                onBookTap = { handleTapBook(it, bookcase.id, paneGroups) },
                                                                onBookLongPress = {
                                                                    contextMenuBookcaseId = bookcase.id
                                                                    contextMenuBook = it
                                                                },
                                                                onMeasureBook = { id, coords ->
                                                                    val key = "${bookcase.id}:$id"
                                                                    if (coords == null) measuredBounds.remove(key) else measuredBounds[key] = coords
                                                                },
                                                                onImportFiles = { importLauncher.launch(arrayOf("*/*")) },
                                                                onImportFolder = { folderLauncher.launch(null) },
                                                                onBrowseServer = onOpenServerBrowser,
                                                                onNewSeries = {
                                                                    newSeriesTitle = ""
                                                                    showNewSeriesDialog = true
                                                                },
                                                                onDividerTap = { editingDividerId = it.id },
                                                                onDividerLongPress = { inspectedDividerId = it.id },
                                                                onEmptySpotLongPress = { x -> addDivider(bookcase.id, row.rowIndex, x) },
                                                                dividerMove = dividerMove,
                                                                movingDividerId = dividerDrag?.divider?.id,
                                                                onMeasureBay = { paneState.bays[row.rowIndex] = it },
                                                                shelfStyle = paneStyle,
                                                                shelfCustomColor = paneCustomColor,
                                                                bookcaseConfig = bookcase,
                                                                highlightedBookId = if (activeSearchMatch?.bookcaseId == bookcase.id) highlightedBookId else null
                                                            )
                                                        }

                                                        if (emptyUserLocalSeries.isNotEmpty() && bookcase.id == visibleBookcases.first().id) {
                                                            item(key = "empty_series_strip") {
                                                                emptySeriesStrip()
                                                            }
                                                        }

                                                        item(key = "bottom_spacer") {
                                                            Spacer(Modifier.height(16.dp))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        dividerDrag?.let { drag ->
                            DividerDragOverlay(
                                drag = drag,
                                baysByBookcase = paneStates.mapValues { (_, p) -> p.bays }
                            )
                        }
                    }
                }
            }
        }

        // Context menu sheet for long-pressed spine (01 §2.5): every choice is a framed row with an
        // icon, grouped by what it does; removing things comes last, in rust.
        contextMenuBook?.let { book ->
            val isFollowed = book.remoteSeriesId?.let { it in followedSeries } == true
            fun act(block: () -> Unit): () -> Unit = {
                contextMenuBook = null
                block()
            }
            AlertDialog(
                onDismissRequest = { contextMenuBook = null },
                containerColor = PaperColors.CoverPaper,
                title = {
                    Text(book.title, fontFamily = PaperFonts.Literary, fontWeight = FontWeight.SemiBold, maxLines = 3)
                },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val remoteSeriesId = book.remoteSeriesId
                        val canReadOnline = book.isServerOnly && book.serverItemId != null && book.isStreamable && serverReachable
                        val canDownload = book.isServerOnly && book.serverItemId != null && book.isLocallySupported && serverReachable
                        if (canReadOnline || canDownload || remoteSeriesId != null) {
                            PaperMenuHeading("Read")
                            if (canReadOnline) {
                                PaperMenuItem("Read Online", Icons.Outlined.Public, act { onOpenTarget(book.openTarget) }, tone = ButtonTone.PRIMARY)
                            }
                            if (canDownload) {
                                PaperMenuItem("Download", Icons.Outlined.Download, act { handleDownloadBook(book) })
                            }
                            if (remoteSeriesId != null) {
                                if (serverReachable) {
                                    PaperMenuItem("Download All in Series", Icons.Outlined.DownloadForOffline, act {
                                        if (Build.VERSION.SDK_INT >= 33 && !DownloadWorker.canNotify(shelfContext)) {
                                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                        container.downloadRepository.launchDownloadAllForSeries(remoteSeriesId)
                                        scope.launch { snackbarHostState.showSnackbar("Downloading series in the background…") }
                                    })
                                }
                                PaperMenuItem(
                                    if (isFollowed) "Stop Following Series" else "Follow Series",
                                    if (isFollowed) Icons.Outlined.NotificationsOff else Icons.Outlined.NotificationsActive,
                                    act {
                                        scope.launch {
                                            if (isFollowed) container.downloadRepository.unfollowSeries(remoteSeriesId)
                                            else container.downloadRepository.followSeries(remoteSeriesId)
                                        }
                                    }
                                )
                            }
                        }

                        if (libraryLayout == LibraryLayout.SHELF) {
                            PaperMenuHeading("Shelf Divider")
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PaperMenuItem("Before", Icons.Outlined.BorderLeft, act { addDividerBy(contextMenuBookcaseId, book, after = false) }, modifier = Modifier.weight(1f))
                                PaperMenuItem("After", Icons.Outlined.BorderRight, act { addDividerBy(contextMenuBookcaseId, book, after = true) }, modifier = Modifier.weight(1f))
                            }
                        }

                        PaperMenuHeading("Look")
                        val hasOnlineCover = remember(book.coverSource, coverRevision) {
                            book.coverSource?.let(container.coverRepository::hasOnlineCover) == true
                        }
                        PaperMenuItem(
                            if (hasOnlineCover) "Use Original Cover" else "Find Cover Online",
                            if (hasOnlineCover) Icons.Outlined.Restore else Icons.Outlined.ImageSearch,
                            act {
                                if (hasOnlineCover) {
                                    OnlineCoverTargets.keyFor(book)?.let { container.onlineCovers.useOriginal(listOf(it)) }
                                } else {
                                    findCoverOnline(book)
                                }
                            }
                        )
                        book.coverSource?.let { src ->
                            val spineKey = container.coverRepository.spineArtKeyFor(src)
                            val hasSpineArt = remember(spineKey, coverRevision) { container.coverRepository.hasSpineArt(spineKey) }
                            PaperMenuItem(if (hasSpineArt) "Change Spine Art" else "Set Spine Art", Icons.Outlined.Brush, act { pickSpineArt(spineKey) })
                            if (hasSpineArt) {
                                PaperMenuItem("Remove Spine Art", Icons.Outlined.HideImage, act { container.coverRepository.removeSpineArt(spineKey) })
                            }
                        }
                        if (libraryLayout == LibraryLayout.SHELF) {
                            val menuBookcase = shelfSettings.byId(contextMenuBookcaseId) ?: activeBookcase
                            val isFaceOut = book.id in menuBookcase.faceOutBookIds
                            PaperMenuItem(
                                if (isFaceOut) "Stand Spine-Out" else "Display Cover Face-Out",
                                Icons.Outlined.AutoStories,
                                act { BookshelfStore.toggleFaceOut(prefsContext, menuBookcase.id, book.id) }
                            )
                        }
                        if (book.metadata != null) {
                            PaperMenuItem("Tags & Genres", Icons.Outlined.Sell, act { tagEditBook = book })
                        }

                        val isFav = book.id in favoriteBookIds
                        PaperMenuHeading("Organize")
                        PaperMenuItem(
                            if (isFav) "Remove from Favorites" else "Add to Favorites",
                            if (isFav) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                            act { ShelfFavoritesStore.toggle(prefsContext, book.id) }
                        )
                        val spinOffKey = book.spinOffKey
                        val convertibleChapterId = book.localChapterId
                        val canConvert = book.localKind == ChapterKind.PDF && convertibleChapterId != null && !book.isManga
                        val isLocalBook = book.localChapterId != null && !book.isRemoteServerDownload
                        if (isLocalBook) {
                            PaperMenuItem("Rename", Icons.Outlined.DriveFileRenameOutline, act {
                                renameTargetBook = book
                                renameText = book.title
                            })
                            if (book.localSeriesId != null) {
                                PaperMenuItem("Edit Series", Icons.Outlined.CollectionsBookmark, act { onOpenLocalSeriesDetail(book.localSeriesId) })
                            } else {
                                PaperMenuItem("Add to Series", Icons.Outlined.CreateNewFolder, act { moveToSeriesBook = book })
                            }
                        }
                        // Spin-offs: keep a wrongly matched series apart, or put a separated one back.
                        if (spinOffKey != null && (book.isSpinOff || book.separatedFrom != null)) {
                            PaperMenuItem(
                                if (book.isSpinOff) "Separate ${book.spinOffName ?: "Spin-off"} from ${book.spinOffOf}" else "Shelve with ${book.separatedFrom}",
                                if (book.isSpinOff) Icons.Outlined.LinkOff else Icons.Outlined.Link,
                                act { setSpinOffSeparated(spinOffKey, separated = book.isSpinOff) },
                                maxLines = 2
                            )
                        }
                        if (canConvert) {
                            val converting = conversionJobs[convertibleChapterId]?.state.let {
                                it is ConversionRepository.State.Queued || it is ConversionRepository.State.Running
                            }
                            PaperMenuItem(
                                if (converting) "Converting to EPUB…" else "Convert to EPUB",
                                Icons.Outlined.Transform,
                                act { startEpubConversion(book) },
                                enabled = !converting,
                                busy = converting
                            )
                        }

                        val isServerSingleBook = book.serverItemId != null
                        val isServerMangaSeries = remoteSeriesId != null && !isServerSingleBook
                        val canRemoveSingleDownload = book.isRemoteServerDownload && book.localChapterId != null
                        val seriesDownloadedChapters = remember(remoteSeriesId, localChapters, serverItems, localSeries) {
                            if (remoteSeriesId != null) {
                                downloadedChaptersForRemoteSeries(remoteSeriesId, localChapters, serverItems, localSeries)
                            } else {
                                emptyList()
                            }
                        }
                        val seriesDownloadedCount = seriesDownloadedChapters.size
                        val seriesDownloadedBytes = remember(seriesDownloadedChapters) {
                            seriesDownloadedChapters.sumOf { container.bookStorage.fileSizeBytes(it) }
                        }

                        if (isServerSingleBook || isServerMangaSeries || isLocalBook) {
                            PaperMenuHeading("Problems & Removing")
                        }
                        if (isServerSingleBook) {
                            PaperMenuItem(
                                if (book.isFlagged) "Edit / Clear Flag" else "Flag Chapter Issue",
                                Icons.Outlined.Flag,
                                act { flagTargetBook = book },
                                tone = ButtonTone.DANGER
                            )
                            PaperMenuItem(
                                text = "Delete Local Copy",
                                icon = Icons.Outlined.FileDownloadOff,
                                onClick = act {
                                    val chId = book.localChapterId ?: return@act
                                    val bytes = localChapters.firstOrNull { it.id == chId }
                                        ?.let(container.bookStorage::fileSizeBytes) ?: 0L
                                    pendingDelete = PendingShelfDelete.ServerChapter(chId, book.title, bytes)
                                },
                                tone = ButtonTone.DANGER,
                                enabled = canRemoveSingleDownload
                            )
                            if (remoteSeriesId != null) {
                                PaperMenuItem(
                                    text = if (seriesDownloadedCount > 0) {
                                        "Delete Series Local Copies ($seriesDownloadedCount)"
                                    } else {
                                        "Delete Series Local Copies"
                                    },
                                    icon = Icons.Outlined.DeleteSweep,
                                    onClick = act {
                                        pendingDelete = PendingShelfDelete.ServerSeries(
                                            remoteSeriesId = remoteSeriesId,
                                            title = book.seriesName ?: book.title,
                                            chapterCount = seriesDownloadedCount,
                                            totalBytes = seriesDownloadedBytes
                                        )
                                    },
                                    tone = ButtonTone.DANGER,
                                    enabled = seriesDownloadedCount > 0
                                )
                            }
                        } else if (isServerMangaSeries) {
                            PaperMenuItem(
                                text = if (seriesDownloadedCount > 0) {
                                    "Delete Local Copy ($seriesDownloadedCount ch.)"
                                } else {
                                    "Delete Local Copy"
                                },
                                icon = Icons.Outlined.FileDownloadOff,
                                onClick = act {
                                    pendingDelete = PendingShelfDelete.ServerSeries(
                                        remoteSeriesId = remoteSeriesId!!,
                                        title = book.title,
                                        chapterCount = seriesDownloadedCount,
                                        totalBytes = seriesDownloadedBytes
                                    )
                                },
                                tone = ButtonTone.DANGER,
                                enabled = seriesDownloadedCount > 0
                            )
                        }
                        if (isLocalBook) {
                            PaperMenuItem(
                                text = "Delete",
                                icon = Icons.Outlined.Delete,
                                onClick = act {
                                    val chId = book.localChapterId ?: return@act
                                    pendingDelete = PendingShelfDelete.LocalChapter(chId, book.title)
                                },
                                tone = ButtonTone.DANGER
                            )
                        }
                    }
                },
                confirmButton = {
                    PaperButton("Close", onClick = { contextMenuBook = null })
                }
            )
        }

        // Setting up a new divider before placing it, or changing one (tap it on the shelf).
        newDivider?.let { draft ->
            val targetWidth = paneStates[draft.bookcaseId]?.widthDp
                ?: paneStates.values.firstOrNull()?.widthDp
                ?: 300
            val targetBayMaxH = ((bookcases.firstOrNull { it.id == draft.bookcaseId } ?: activeBookcase).effectiveBayHeightDp - 4)
            ShelfDividerDialog(
                divider = draft,
                isNew = true,
                shelfWidthDp = targetWidth,
                maxBayHeightDp = targetBayMaxH,
                onSave = {
                    newDivider = null
                    ShelfDividerStore.add(dividerContext, it)
                },
                onRemove = { newDivider = null },
                onDismiss = { newDivider = null }
            )
        }
        shelfDividers.firstOrNull { it.id == editingDividerId }?.let { divider ->
            val targetWidth = paneStates[divider.bookcaseId]?.widthDp
                ?: paneStates.values.firstOrNull()?.widthDp
                ?: 300
            val targetBayMaxH = ((bookcases.firstOrNull { it.id == divider.bookcaseId } ?: activeBookcase).effectiveBayHeightDp - 4)
            ShelfDividerDialog(
                divider = divider,
                isNew = false,
                shelfWidthDp = targetWidth,
                maxBayHeightDp = targetBayMaxH,
                onSave = {
                    editingDividerId = null
                    ShelfDividerStore.update(dividerContext, it)
                },
                onRemove = {
                    editingDividerId = null
                    ShelfDividerStore.remove(dividerContext, divider.id)
                },
                onDismiss = { editingDividerId = null }
            )
        }

        // Multi-bookshelf manager & single-bookshelf customizer dialogs.
        if (showBookshelfManager) {
            BookshelfManagerDialog(
                settings = shelfSettings,
                activeBookcase = activeBookcase,
                dividers = shelfDividers,
                onSelectSort = { bc, mode -> BookshelfStore.setSortFor(prefsContext, bc.id, mode) },
                onChangeBookScale = { bc, scale -> BookshelfStore.setBookScaleFor(prefsContext, bc.id, scale) },
                onToggleSideBySide = { BookshelfStore.setSideBySideOnWide(prefsContext, it) },
                onEditBookcase = {
                    showBookshelfManager = false
                    editingBookcase = it
                },
                onMoveBookcase = { id, delta -> BookshelfStore.moveBookcase(prefsContext, id, delta) },
                onAddBookcase = {
                    showBookshelfManager = false
                    creatingBookcase = suggestNewBookcaseDraft(bookcases)
                },
                onDismiss = { showBookshelfManager = false }
            )
        }
        editingBookcase?.let { target ->
            BookshelfEditorDialog(
                initial = target,
                isNew = false,
                canDelete = bookcases.size > 1,
                availableGenres = tagSummary.genres,
                availableGroups = baseLibraryGroups,
                onSave = { updated ->
                    editingBookcase = null
                    BookshelfStore.updateBookcase(prefsContext, updated)
                },
                onDelete = {
                    editingBookcase = null
                    BookshelfStore.removeBookcase(prefsContext, target.id)
                },
                onDismiss = { editingBookcase = null }
            )
        }
        creatingBookcase?.let { draft ->
            BookshelfEditorDialog(
                initial = draft,
                isNew = true,
                canDelete = false,
                availableGenres = tagSummary.genres,
                availableGroups = baseLibraryGroups,
                onSave = { created ->
                    creatingBookcase = null
                    BookshelfStore.addBookcase(prefsContext, created)
                    activeBookcaseIndex = bookcases.size
                },
                onDismiss = { creatingBookcase = null }
            )
        }
        // Long press: the divider comes off the shelf to be looked at (and resized right away!).
        shelfDividers.firstOrNull { it.id == inspectedDividerId }?.let { divider ->
            val targetBayMaxH = ((bookcases.firstOrNull { it.id == divider.bookcaseId } ?: activeBookcase).effectiveBayHeightDp - 4)
            DividerInspector(
                divider = divider,
                maxBayHeightDp = targetBayMaxH,
                onResize = { resized -> ShelfDividerStore.update(dividerContext, resized) },
                onEdit = {
                    inspectedDividerId = null
                    editingDividerId = divider.id
                },
                onDismiss = { inspectedDividerId = null }
            )
        }

        // Pull-out & opening animation overlay
        pullOutSession?.let { session ->
            PullOutAndOpeningOverlay(
                session = session,
                coverRepository = container.coverRepository,
                downloadStates = downloadStates,
                followedSeries = followedSeries,
                onCloseFinished = {
                    pullOutSession = null
                },
                prepareOpening = { book, toContents, screen ->
                    prepareOpening(book, toContents, screen, foldState.isWide)
                },
                onReaderOpeningStarted = { setOpeningFullScreen(true) },
                onNavigateToTarget = { book, plan ->
                    // Openings that lead to another screen keep drawing until that screen has faded
                    // in over them; only ones that stay on the shelf put the book away now.
                    val staysOnShelf = plan.target is OpenTarget.DownloadThenOpen || plan.target is OpenTarget.Unavailable
                    if (staysOnShelf) {
                        pullOutSession = null
                        setOpeningFullScreen(false)
                    } else {
                        handedOver = true
                    }
                    // Otherwise the overlay stays on its last frame (the reader's page) until the
                    // reader replaces the shelf, so the plain shelf never shows in between.
                    // The reader shows the page the animation ended on until its own page is drawn.
                    val page = plan.page
                    if (page != null && plan.targetKey != null) {
                        container.readerSnapshots.offerHandoff(plan.targetKey, page.image)
                    }
                    when (val target = plan.target) {
                        is OpenTarget.DownloadThenOpen -> handleDownloadAndOpen(book)
                        else -> onOpenTarget(target)
                    }
                },
                onDownloadBook = { handleDownloadBook(it) },
                onRemoveDownload = { book ->
                    val chId = book.localChapterId
                    if (chId != null && book.isRemoteServerDownload) {
                        val bytes = localChapters.firstOrNull { it.id == chId }
                            ?.let(container.bookStorage::fileSizeBytes) ?: 0L
                        pendingDelete = PendingShelfDelete.ServerChapter(chId, book.title, bytes)
                    }
                },
                onDeleteSeriesLocalCopies = { seriesId, seriesTitle ->
                    val downloaded = downloadedChaptersForRemoteSeries(seriesId, localChapters, serverItems, localSeries)
                    if (downloaded.isNotEmpty()) {
                        val bytes = downloaded.sumOf { container.bookStorage.fileSizeBytes(it) }
                        pendingDelete = PendingShelfDelete.ServerSeries(
                            remoteSeriesId = seriesId,
                            title = seriesTitle,
                            chapterCount = downloaded.size,
                            totalBytes = bytes
                        )
                    }
                },
                downloadedSeriesCounts = downloadedSeriesCounts,
                onRenameBook = { book ->
                    renameTargetBook = book
                    renameText = book.title
                },
                onMoveToSeries = { book ->
                    moveToSeriesBook = book
                },
                onEditSeries = onOpenLocalSeriesDetail,
                onDeleteLocalBook = { book ->
                    val chId = book.localChapterId
                    if (chId != null && !book.isRemoteServerDownload) {
                        pendingDelete = PendingShelfDelete.LocalChapter(chId, book.title)
                    }
                },
                onFlagBook = { book ->
                    flagTargetBook = book
                },
                onEditTags = { book -> tagEditBook = book },
                onToggleFollowSeries = { seriesId, follow ->
                    scope.launch {
                        if (follow) container.downloadRepository.followSeries(seriesId)
                        else container.downloadRepository.unfollowSeries(seriesId)
                    }
                },
                onDownloadAllSeries = { seriesId ->
                    if (!serverReachable) {
                        scope.launch { snackbarHostState.showSnackbar("$NOT_CONNECTED_TO_SERVER_MESSAGE.") }
                    } else {
                        if (Build.VERSION.SDK_INT >= 33 && !DownloadWorker.canNotify(shelfContext)) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        container.downloadRepository.launchDownloadAllForSeries(seriesId)
                        scope.launch { snackbarHostState.showSnackbar("Downloading series in the background…") }
                    }
                },
                serverReachable = serverReachable,
                liveBooksById = liveBooksById,
                onUnavailableAttempt = { book, unavailable ->
                    if (unavailable.isNotConnected) {
                        offlineReadBook = book
                    } else {
                        scope.launch { snackbarHostState.showSnackbar(unavailable.reason) }
                    }
                }
            )
        }

        // New Series dialog
        if (showNewSeriesDialog) {
            AlertDialog(
                onDismissRequest = { showNewSeriesDialog = false },
                containerColor = PaperColors.CoverPaper,
                title = { Text("New Series", fontFamily = PaperFonts.Literary) },
                text = {
                    OutlinedTextField(
                        value = newSeriesTitle,
                        onValueChange = { newSeriesTitle = it },
                        label = { Text("Series Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    PaperTextButton(
                        onClick = {
                            val title = newSeriesTitle.trim()
                            if (title.isNotEmpty()) {
                                showNewSeriesDialog = false
                                scope.launch {
                                    val created = container.libraryRepository.createLocalSeries(title)
                                    onOpenLocalSeriesDetail(created.localId)
                                }
                            }
                        },
                        tone = ButtonTone.PRIMARY
                    ) { Text("Create", color = PaperColors.CoverPaper) }
                },
                dismissButton = {
                    PaperTextButton(onClick = { showNewSeriesDialog = false }) {
                        Text("Cancel", color = PaperColors.QuietText)
                    }
                }
            )
        }

        // Rename book dialog
        renameTargetBook?.let { book ->
            AlertDialog(
                onDismissRequest = { renameTargetBook = null },
                containerColor = PaperColors.CoverPaper,
                title = { Text("Rename Book", fontFamily = PaperFonts.Literary) },
                text = {
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    PaperTextButton(
                        onClick = {
                            val id = book.localChapterId
                            val newName = renameText.trim()
                            renameTargetBook = null
                            if (id != null && newName.isNotEmpty()) {
                                scope.launch { container.libraryRepository.renameChapter(id, newName) }
                            }
                        },
                        tone = ButtonTone.PRIMARY
                    ) { Text("Save", color = PaperColors.CoverPaper) }
                },
                dismissButton = {
                    PaperTextButton(onClick = { renameTargetBook = null }) {
                        Text("Cancel", color = PaperColors.QuietText)
                    }
                }
            )
        }

        // Move standalone local book to a local series dialog
        moveToSeriesBook?.let { book ->
            AlertDialog(
                onDismissRequest = { moveToSeriesBook = null },
                containerColor = PaperColors.CoverPaper,
                title = { Text("Add to Series", fontFamily = PaperFonts.Literary) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (userLocalSeries.isEmpty()) {
                            Text(
                                text = "No local series yet. Create a new series first.",
                                fontFamily = PaperFonts.UiSans,
                                color = PaperColors.QuietText
                            )
                        } else {
                            userLocalSeries.forEach { series ->
                                PaperTextButton(
                                    onClick = {
                                        val chId = book.localChapterId
                                        moveToSeriesBook = null
                                        pullOutSession = null
                                        if (chId != null) {
                                            scope.launch {
                                                container.libraryRepository.moveChapterToSeries(chId, series.localId)
                                                snackbarHostState.showSnackbar("Added \"${book.title}\" to ${series.title}.")
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(series.title, color = PaperColors.Ink, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    PaperTextButton(
                        onClick = {
                            moveToSeriesBook = null
                            newSeriesTitle = ""
                            showNewSeriesDialog = true
                        },
                        tone = ButtonTone.PRIMARY
                    ) { Text("New Series", color = PaperColors.CoverPaper) }
                },
                dismissButton = {
                    PaperTextButton(onClick = { moveToSeriesBook = null }) {
                        Text("Cancel", color = PaperColors.QuietText)
                    }
                }
            )
        }

        // Safety-gated delete confirmation dialog (requires typing "delete")
        pendingDelete?.let { target ->
            when (target) {
                is PendingShelfDelete.ServerChapter -> {
                    val sizeDetail = if (target.bytes > 0L) " (${formatByteSize(target.bytes)})" else ""
                    ConfirmTypedDeleteDialog(
                        title = "Delete Local Copy?",
                        message = "Delete the downloaded copy of \"${target.title}\"$sizeDetail from this device? Your reading progress will be preserved and you can still read or re-download it from the server.",
                        confirmLabel = "Delete Local Copy",
                        safetyNote = "This removes the downloaded story file from this device. Type \"delete\" below to confirm.",
                        onConfirm = {
                            pendingDelete = null
                            scope.launch {
                                container.downloadRepository.removeDownload(target.chapterId)
                                snackbarHostState.showSnackbar("Deleted local copy of \"${target.title}\".")
                            }
                        },
                        onDismiss = { pendingDelete = null }
                    )
                }
                is PendingShelfDelete.ServerSeries -> {
                    val noun = if (target.chapterCount == 1) "file" else "files"
                    val sizeDetail = if (target.totalBytes > 0L) " (${formatByteSize(target.totalBytes)})" else ""
                    ConfirmTypedDeleteDialog(
                        title = "Delete Local Copy?",
                        message = "Delete ${target.chapterCount} downloaded $noun for \"${target.title}\"$sizeDetail from this device? Your reading progress will be preserved and you can still read or re-download from the server.",
                        confirmLabel = "Delete Local Copy",
                        safetyNote = "This removes all downloaded chapters/volumes of this story from this device and pauses auto-follow downloads. Type \"delete\" below to confirm.",
                        onConfirm = {
                            pendingDelete = null
                            scope.launch {
                                val removed = container.downloadRepository.removeDownloadsForSeries(target.remoteSeriesId)
                                snackbarHostState.showSnackbar("Deleted local copy of \"${target.title}\" ($removed removed).")
                            }
                        },
                        onDismiss = { pendingDelete = null }
                    )
                }
                is PendingShelfDelete.LocalChapter -> {
                    ConfirmTypedDeleteDialog(
                        title = "Delete Book?",
                        message = "Delete \"${target.title}\" and its stored files permanently from this device? This book is not stored on a server and cannot be recovered.",
                        confirmLabel = "Delete",
                        safetyNote = "Permanent deletion: this local book will be erased from your device. Type \"delete\" below to confirm.",
                        onConfirm = {
                            pendingDelete = null
                            pullOutSession = null
                            scope.launch {
                                container.libraryRepository.deleteLocalChapter(target.chapterId)
                                snackbarHostState.showSnackbar("Deleted \"${target.title}\".")
                            }
                        },
                        onDismiss = { pendingDelete = null }
                    )
                }
            }
        }

        tagEditBook?.let { book ->
            val metadata = book.metadata
            if (metadata != null) {
                EditTitleMetadataDialog(
                    title = book.seriesName ?: book.title,
                    metadata = metadata,
                    onDismiss = { tagEditBook = null },
                    onSave = { category, genres, direction ->
                        tagEditBook = null
                        container.appScope.launch {
                            container.titleMetadataRepository.saveUserMetadata(metadata.key, category, genres, direction)
                        }
                    }
                )
            }
        }

        flagTargetBook?.let { book ->
            val sid = book.serverItemId
            if (sid != null) {
                FlagChapterDialog(
                    chapterTitle = book.title,
                    isAlreadyFlagged = book.isFlagged,
                    existingReason = book.flagReason,
                    onDismiss = { flagTargetBook = null },
                    onSubmitFlag = { reason, note ->
                        flagTargetBook = null
                        scope.launch {
                            when (val outcome = container.catalogRepository.flagItem(sid, reason, note)) {
                                FlagSyncOutcome.SyncedToServer ->
                                    snackbarHostState.showSnackbar("Flagged \"${book.title}\" on server.")
                                is FlagSyncOutcome.SavedLocallyPendingSync ->
                                    snackbarHostState.showSnackbar(outcome.message)
                            }
                        }
                    },
                    onClearFlag = {
                        flagTargetBook = null
                        scope.launch {
                            container.catalogRepository.clearItemFlag(sid)
                            snackbarHostState.showSnackbar("Cleared flag for \"${book.title}\".")
                        }
                    }
                )
            }
        }

        offlineReadBook?.let { book ->
            AlertDialog(
                onDismissRequest = { if (!retryingConnection) offlineReadBook = null },
                containerColor = PaperColors.CoverPaper,
                title = {
                    Text(
                        text = "Not Connected to Server",
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.SemiBold,
                        color = PaperColors.Ink
                    )
                },
                text = {
                    Text(
                        text = "\"${book.title}\" isn't downloaded on this device. Connect to your media server to read it, or download it while online to read anytime.",
                        fontFamily = PaperFonts.UiSans,
                        color = PaperColors.Ink
                    )
                },
                confirmButton = {
                    PaperTextButton(
                        enabled = !retryingConnection,
                        onClick = {
                            retryingConnection = true
                            scope.launch {
                                val reconnected = container.catalogRepository.retryConnection()
                                retryingConnection = false
                                if (reconnected) {
                                    offlineReadBook = null
                                    snackbarHostState.showSnackbar("Connected to media server.")
                                } else {
                                    snackbarHostState.showSnackbar("Still not connected to server.")
                                }
                            }
                        },
                        tone = ButtonTone.PRIMARY
                    ) {
                        if (retryingConnection) PaperButtonBusyBook()
                        Text(
                            if (retryingConnection) "Checking…" else "Retry Connection",
                            color = PaperColors.CoverPaper
                        )
                    }
                },
                dismissButton = {
                    PaperTextButton(
                        enabled = !retryingConnection,
                        onClick = { offlineReadBook = null }
                    ) {
                        Text("OK", color = PaperColors.QuietText)
                    }
                }
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

/** Target awaiting typed-"delete" safety confirmation on [ShelfScreen]. */
private sealed interface PendingShelfDelete {
    val title: String

    data class ServerChapter(
        val chapterId: String,
        override val title: String,
        val bytes: Long
    ) : PendingShelfDelete

    data class ServerSeries(
        val remoteSeriesId: String,
        override val title: String,
        val chapterCount: Int,
        val totalBytes: Long
    ) : PendingShelfDelete

    data class LocalChapter(
        val chapterId: String,
        override val title: String
    ) : PendingShelfDelete
}

/** How comic series open onto their chapter list; the contents page is kept to switch back to. */
private val CONTENTS_OPENING = ContentsOpeningStyle.CARDS
/** How long the opening may spend finding out whether a comic is a sliced long strip. */
private const val STRIP_CHECK_TIMEOUT_MS = 700L

/** How far beyond the visible shelf rows are built ahead of a scroll, and kept after it. */
private val SHELF_CACHE_AHEAD = 300.dp
private val SHELF_CACHE_BEHIND = 1200.dp

/** Below this width the Library header puts its search field on a row of its own. */
private val NARROW_HEADER_WIDTH = 520.dp
