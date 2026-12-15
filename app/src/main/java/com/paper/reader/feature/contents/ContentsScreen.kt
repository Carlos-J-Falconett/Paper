package com.paper.reader.feature.contents

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.platform.LocalContext
import com.paper.reader.core.domain.DownloadWorker
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import com.paper.reader.feature.shelf.ContentsDealOverlay
import com.paper.reader.feature.shelf.DealTimeline
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import com.paper.reader.core.domain.MediaClassifier
import com.paper.reader.core.model.MetadataKeys
import com.paper.reader.core.ui.EditTitleMetadataDialog
import com.paper.reader.core.ui.TitleTagRow
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.AppContainer
import com.paper.reader.core.domain.FlagSyncOutcome
import com.paper.reader.core.domain.downloadedChaptersForRemoteSeries
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.DownloadState
import com.paper.reader.core.model.NOT_CONNECTED_TO_SERVER_MESSAGE
import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.formatByteSize
import com.paper.reader.core.model.formatNumber
import com.paper.reader.core.model.resolveServerItemOpenTarget
import com.paper.reader.core.network.ServerException
import com.paper.reader.core.ui.ConfirmTypedDeleteDialog
import com.paper.reader.core.ui.FlagChapterDialog
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.ui.PaperBookCover
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperDashedDivider
import com.paper.reader.core.ui.PaperFlaggedTag
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import com.paper.reader.core.ui.PaperOfflineBanner
import com.paper.reader.core.ui.PaperProgressBar
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class ContentsChapterRow(
    val key: String,
    val label: String,
    val title: String?,
    val volume: Double?,
    val progress: Float?,
    val lastOpenedEpochMillis: Long?,
    val isDownloaded: Boolean,
    val isCurrent: Boolean,
    val isNew: Boolean,
    val openTarget: OpenTarget,
    val serverItemId: String?,
    val isFlagged: Boolean = false,
    val flagReason: String? = null,
    /** The chapter's own cover: its volume's cover when one was found online, else its first page. */
    val coverSource: CoverSource? = null
) {
    val isCompleted: Boolean get() = (progress ?: 0f) >= 0.99f
}

data class ContentsVolumeSection(
    val sectionKey: String,
    val headerTitle: String?, // Null if no volume grouping applies
    val rows: List<ContentsChapterRow>,
    val readCount: Int
)

/**
 * Manga / Comic Contents screen matching 01 §4 and 05 §4:
 * - Header with 60x90 cover, title, chapter count, average progress bar.
 * - Tracked uppercase Literata `CONTENTS` label.
 * - Volume grouping with strong bottom rule and `x of y read` summary.
 * - Most recently opened highlighted as CURRENT (`#E3EBE8`), up to 3 unread chapters after it marked NEW.
 * - Leading run of 5+ completed chapters collapsed into one expandable summary row.
 */
@Composable
fun ContentsScreen(
    seriesKey: String,
    isRemote: Boolean,
    container: AppContainer,
    onBack: () -> Unit,
    onOpenTarget: (OpenTarget) -> Unit,
    onOpenLocalSeriesDetail: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val localSeries by container.libraryRepository.seriesFlow.collectAsState()
    val localChapters by container.libraryRepository.chaptersFlow.collectAsState()
    val serverItems by container.libraryRepository.serverItemsFlow.collectAsState()
    val serverReachable by container.catalogRepository.serverReachable.collectAsState()
    val followedSeries by container.preferencesStore.followedSeriesFlow.collectAsState(initial = emptySet())
    val downloadStates by container.downloadRepository.downloadStates.collectAsState()

    var showOverflowMenu by remember { mutableStateOf(false) }
    var collapsedRunExpanded by remember { mutableStateOf(false) }
    var flagDialogRow by remember { mutableStateOf<ContentsChapterRow?>(null) }
    var showTagEditor by remember { mutableStateOf(false) }
    var showDeleteLocalCopyDialog by remember { mutableStateOf(false) }
    val titleMetadata by container.titleMetadataRepository.metadataFlow.collectAsState()

    val downloadedRemoteChapters = remember(isRemote, seriesKey, localChapters, serverItems, localSeries) {
        if (isRemote) {
            downloadedChaptersForRemoteSeries(seriesKey, localChapters, serverItems, localSeries)
        } else {
            emptyList()
        }
    }

    // Build rows for either remote server series or local series
    val model = remember(seriesKey, isRemote, localSeries, localChapters, serverItems, serverReachable) {
        buildContentsModel(
            seriesKey = seriesKey,
            isRemote = isRemote,
            localSeries = localSeries,
            localChapters = localChapters,
            serverItems = serverItems,
            serverReachable = serverReachable
        )
    }

    val isFollowed = isRemote && seriesKey in followedSeries

    val seriesMetadata = remember(seriesKey, isRemote, localSeries, localChapters, serverItems, titleMetadata, model.title) {
        if (isRemote) {
            val items = serverItems.filter { !it.deleted && it.seriesId == seriesKey }
            MediaClassifier.resolve(
                MetadataKeys.remoteSeries(seriesKey),
                MediaClassifier.forRemoteSeries(model.title, items),
                titleMetadata[MetadataKeys.remoteSeries(seriesKey)]
            )
        } else {
            localSeries.firstOrNull { it.localId == seriesKey }?.let { series ->
                MediaClassifier.resolve(
                    MetadataKeys.localSeries(seriesKey),
                    MediaClassifier.forLocalSeries(series, localChapters.filter { it.seriesLocalId == seriesKey }),
                    titleMetadata[MetadataKeys.localSeries(seriesKey)]
                )
            }
        }
    }

    // Leading run of >= 5 completed chapters across flat order (01 §4)
    val flatRows = remember(model.sections) { model.sections.flatMap { it.rows } }
    val leadingCompletedCount = remember(flatRows) {
        var count = 0
        for (row in flatRows) {
            if (row.isCompleted && !row.isCurrent) count++ else break
        }
        if (count >= 5) count else 0
    }
    val hiddenLeadingKeys = remember(flatRows, leadingCompletedCount, collapsedRunExpanded) {
        if (leadingCompletedCount >= 5 && !collapsedRunExpanded) {
            flatRows.take(leadingCompletedCount).map { it.key }.toSet()
        } else {
            emptySet()
        }
    }

    // Arriving from the shelf, the series' chapter covers are dealt into this screen's own rows
    // (ContentsDealOverlay); otherwise the deal stays finished and everything shows at once.
    val arrival = remember(seriesKey) { ContentsArrivals.take(seriesKey) }
    val dealProgress = remember(arrival) { Animatable(if (arrival != null) 0f else 1f) }
    // Where the screen and its covers are, in window pixels, measured for the deal.
    var screenBounds by remember { mutableStateOf<Rect?>(null) }
    var headerCoverBounds by remember { mutableStateOf<Rect?>(null) }
    val rowCoverBounds = remember { mutableStateMapOf<String, Rect>() }
    // The rows dealt into, top to bottom: those laid out on screen when the deal starts.
    var dealtKeys by remember { mutableStateOf<List<String>>(emptyList()) }
    val timeline = remember(dealtKeys.size) { DealTimeline(dealtKeys.size) }
    val measuring = arrival != null && dealProgress.value < 1f
    LaunchedEffect(arrival) {
        if (arrival == null) return@LaunchedEffect
        try {
            withTimeoutOrNull(400) {
                snapshotFlow { screenBounds != null && headerCoverBounds != null && (rowCoverBounds.isNotEmpty() || flatRows.isEmpty()) }
                    .first { it }
            }
            val bottom = screenBounds?.bottom ?: Float.MAX_VALUE
            dealtKeys = flatRows.asSequence()
                .filter { it.key !in hiddenLeadingKeys }
                .map { it.key }
                .filter { key -> rowCoverBounds[key]?.let { it.bottom <= bottom } == true }
                .take(arrival.thumbs.size)
                .toList()
            arrival.started = true
            dealProgress.animateTo(1f, tween(ContentsArrival.DEAL_MS, easing = LinearEasing))
        } finally {
            dealProgress.snapTo(1f)
            ContentsArrivals.finished()
        }
    }
    val p = { dealProgress.value }
    val chromeAlpha = { timeline.chrome(p()) }
    val windowSize = LocalWindowInfo.current.containerSize

    fun handleRowTap(row: ContentsChapterRow) {
        when (val target = row.openTarget) {
            is OpenTarget.Unavailable -> {
                scope.launch {
                    if (target.isNotConnected) {
                        val result = snackbarHostState.showSnackbar(
                            message = "$NOT_CONNECTED_TO_SERVER_MESSAGE — ${row.label} isn't downloaded on this device.",
                            actionLabel = "Retry"
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            val ok = container.catalogRepository.retryConnection()
                            snackbarHostState.showSnackbar(
                                if (ok) "Connected to media server." else "Still not connected to server."
                            )
                        }
                    } else {
                        snackbarHostState.showSnackbar(target.reason)
                    }
                }
            }
            is OpenTarget.DownloadThenOpen -> {
                scope.launch {
                    val item = container.libraryRepository.getServerItem(target.serverItemId) ?: return@launch
                    snackbarHostState.showSnackbar("Downloading ${item.displayChapterLabel}…")
                    container.downloadRepository.downloadItem(item)
                        .onSuccess { ch -> onOpenTarget(OpenTarget.LocalChapter(ch.id)) }
                        .onFailure { err ->
                            val msg = if (err is ServerException && err.affectsGlobalReachability) {
                                "$NOT_CONNECTED_TO_SERVER_MESSAGE — ${row.label} isn't downloaded on this device."
                            } else {
                                err.message ?: "Download failed"
                            }
                            snackbarHostState.showSnackbar(msg)
                        }
                }
            }
            else -> onOpenTarget(target)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { screenBounds = it.boundsInWindow() }
            .drawBehind {
                // While dealt into, the background covers the whole window (under the system
                // bars too), fading in over the shelf.
                val origin = screenBounds?.topLeft ?: Offset.Zero
                drawRect(
                    PaperColors.ReadingPage,
                    topLeft = -origin,
                    size = Size(windowSize.width.toFloat(), windowSize.height.toFloat()),
                    alpha = timeline.backdrop(p())
                )
            }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar with custom "Shelf" back button and overflow menu
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = chromeAlpha() }
                    .background(PaperColors.Chrome)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable { onBack() }
                        .padding(horizontal = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Shelf",
                        tint = PaperColors.Ink
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Shelf",
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = PaperColors.Ink
                    )
                }

                Box {
                    IconButton(onClick = { showOverflowMenu = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Series options",
                            tint = PaperColors.Ink
                        )
                    }
                    DropdownMenu(
                        expanded = showOverflowMenu,
                        onDismissRequest = { showOverflowMenu = false },
                        containerColor = PaperColors.CoverPaper
                    ) {
                        if (seriesMetadata != null) {
                            DropdownMenuItem(
                                text = { Text("Tags & Genres", fontFamily = PaperFonts.Literary) },
                                onClick = {
                                    showOverflowMenu = false
                                    showTagEditor = true
                                }
                            )
                        }
                        if (isRemote) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (isFollowed) "Stop Following" else "Follow Series",
                                        fontFamily = PaperFonts.Literary
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    scope.launch {
                                        if (isFollowed) container.downloadRepository.unfollowSeries(seriesKey)
                                        else container.downloadRepository.followSeries(seriesKey)
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Download All", fontFamily = PaperFonts.Literary) },
                                enabled = serverReachable,
                                onClick = {
                                    showOverflowMenu = false
                                    if (!serverReachable) {
                                        scope.launch { snackbarHostState.showSnackbar("$NOT_CONNECTED_TO_SERVER_MESSAGE.") }
                                    } else {
                                        if (Build.VERSION.SDK_INT >= 33 && !DownloadWorker.canNotify(context)) {
                                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                        container.downloadRepository.launchDownloadAllForSeries(seriesKey)
                                        scope.launch { snackbarHostState.showSnackbar("Downloading series in the background…") }
                                    }
                                }
                            )
                            val hasLocalCopy = downloadedRemoteChapters.isNotEmpty()
                            val deleteLocalColor = if (hasLocalCopy) PaperColors.Rust else PaperColors.QuietText.copy(alpha = 0.5f)
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (hasLocalCopy) {
                                            "Delete Local Copy (${downloadedRemoteChapters.size} ch.)"
                                        } else {
                                            "Delete Local Copy"
                                        },
                                        fontFamily = PaperFonts.Literary,
                                        color = deleteLocalColor
                                    )
                                },
                                enabled = hasLocalCopy,
                                onClick = {
                                    showOverflowMenu = false
                                    showDeleteLocalCopyDialog = true
                                }
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text("Edit Series", fontFamily = PaperFonts.Literary) },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenLocalSeriesDetail(seriesKey)
                                }
                            )
                        }
                    }
                }
            }
            PaperHairlineDivider(thickness = 1.5.dp, modifier = Modifier.graphicsLayer { alpha = chromeAlpha() })

            if (isRemote && !serverReachable) {
                PaperOfflineBanner(
                    modifier = Modifier
                        .graphicsLayer { alpha = chromeAlpha() }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            if (showTagEditor && seriesMetadata != null) {
                EditTitleMetadataDialog(
                    title = model.title,
                    metadata = seriesMetadata,
                    onDismiss = { showTagEditor = false },
                    onSave = { category, genres, direction ->
                        showTagEditor = false
                        container.appScope.launch {
                            container.titleMetadataRepository.saveUserMetadata(seriesMetadata.key, category, genres, direction)
                        }
                    }
                )
            }

            LazyColumn(modifier = Modifier.fillMaxSize(), userScrollEnabled = !measuring) {
                // Header with 60x90 cover, title, chapter count, average progress
                item(key = "header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PaperBookCover(
                            title = model.title,
                            author = model.author,
                            isManga = true,
                            coverSource = model.coverSource,
                            coverRepository = container.coverRepository,
                            compact = true,
                            modifier = Modifier
                                .size(width = 60.dp, height = 90.dp)
                                .graphicsLayer { alpha = timeline.headerCover(p()) }
                                .then(if (measuring) Modifier.onGloballyPositioned { headerCoverBounds = it.boundsInWindow() } else Modifier)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .graphicsLayer { alpha = chromeAlpha() },
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = model.title,
                                fontFamily = PaperFonts.Literary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 20.sp,
                                color = PaperColors.Ink,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            seriesMetadata?.let { metadata ->
                                TitleTagRow(
                                    metadata = metadata,
                                    showDirection = true,
                                    onEdit = { showTagEditor = true }
                                )
                            }
                            val readTotal = flatRows.count { it.isCompleted }
                            Text(
                                text = "${flatRows.size} ${if (flatRows.size == 1) "chapter" else "chapters"} · $readTotal read",
                                fontFamily = PaperFonts.UiSans,
                                fontSize = 13.sp,
                                color = PaperColors.QuietText
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                PaperProgressBar(
                                    progress = model.averageProgress,
                                    height = 8.dp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${(model.averageProgress * 100f).roundToInt()}%",
                                    fontFamily = PaperFonts.UiSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    color = PaperColors.Ink
                                )
                            }
                        }
                    }

                    // CONTENTS tracked label (tracking ~2.5)
                    Text(
                        text = "CONTENTS",
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        letterSpacing = 2.5.sp,
                        color = PaperColors.QuietText,
                        modifier = Modifier
                            .graphicsLayer { alpha = chromeAlpha() }
                            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
                    )
                    PaperHairlineDivider(thickness = 1.5.dp, modifier = Modifier.graphicsLayer { alpha = chromeAlpha() })
                }

                // Leading collapsed run summary row if >= 5 leading completed chapters
                if (leadingCompletedCount >= 5) {
                    item(key = "collapsed_completed_run") {
                        Column(Modifier.graphicsLayer { alpha = chromeAlpha() }) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .background(PaperColors.Chrome)
                                .clickable { collapsedRunExpanded = !collapsedRunExpanded }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (collapsedRunExpanded) {
                                    "Hide $leadingCompletedCount completed chapters"
                                } else {
                                    "$leadingCompletedCount completed chapters"
                                },
                                fontFamily = PaperFonts.Literary,
                                fontWeight = FontWeight.Medium,
                                fontSize = 14.sp,
                                color = PaperColors.AccentTeal
                            )
                            Icon(
                                imageVector = if (collapsedRunExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (collapsedRunExpanded) "Collapse read chapters" else "Expand read chapters",
                                tint = PaperColors.AccentTeal
                            )
                        }
                        PaperHairlineDivider()
                        }
                    }
                }

                // Volume sections and chapter rows
                model.sections.forEach { section ->
                    val visibleRows = section.rows.filter { it.key !in hiddenLeadingKeys }
                    if (visibleRows.isNotEmpty()) {
                        if (!section.headerTitle.isNullOrBlank()) {
                            item(key = "sec_${section.sectionKey}") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer { alpha = chromeAlpha() }
                                        .padding(top = 12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = section.headerTitle,
                                            fontFamily = PaperFonts.Literary,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 14.sp,
                                            color = PaperColors.Ink
                                        )
                                        Text(
                                            text = "${section.readCount} of ${section.rows.size} read",
                                            fontFamily = PaperFonts.UiSans,
                                            fontSize = 12.sp,
                                            color = PaperColors.QuietText
                                        )
                                    }
                                    PaperHairlineDivider(thickness = 1.5.dp, modifier = Modifier.padding(horizontal = 16.dp))
                                }
                            }
                        }

                        items(visibleRows, key = { it.key }) { row ->
                            val dlState = row.serverItemId?.let { downloadStates[it] } ?: DownloadState.Idle
                            val dealt = dealtKeys.indexOf(row.key)
                            ContentsChapterRowView(
                                coverAlpha = { if (dealt >= 0) timeline.rowCover(dealt, p()) else timeline.rest(p()) },
                                contentAlpha = { if (dealt >= 0) timeline.rowContent(dealt, p()) else timeline.rest(p()) },
                                onCoverPlaced = if (measuring) { bounds -> rowCoverBounds[row.key] = bounds } else null,
                                row = row,
                                seriesTitle = model.title,
                                coverRepository = container.coverRepository,
                                downloadState = dlState,
                                onTap = { handleRowTap(row) },
                                onLongPress = if (row.serverItemId != null) {
                                    { flagDialogRow = row }
                                } else null,
                                onDownload = {
                                    val sid = row.serverItemId ?: return@ContentsChapterRowView
                                    scope.launch {
                                        val item = container.libraryRepository.getServerItem(sid) ?: return@launch
                                        container.downloadRepository.enqueueDownload(item)
                                    }
                                }
                            )
                        }
                    }
                }

                item(key = "end_pad") { Spacer(Modifier.height(24.dp)) }
            }
        }

        flagDialogRow?.let { row ->
            val sid = row.serverItemId
            if (sid != null) {
                FlagChapterDialog(
                    chapterTitle = "${model.title} · ${row.label}",
                    isAlreadyFlagged = row.isFlagged,
                    existingReason = row.flagReason,
                    onDismiss = { flagDialogRow = null },
                    onSubmitFlag = { reason, note ->
                        flagDialogRow = null
                        scope.launch {
                            when (val outcome = container.catalogRepository.flagItem(sid, reason, note)) {
                                FlagSyncOutcome.SyncedToServer ->
                                    snackbarHostState.showSnackbar("Flagged ${row.label} on server.")
                                is FlagSyncOutcome.SavedLocallyPendingSync ->
                                    snackbarHostState.showSnackbar(outcome.message)
                            }
                        }
                    },
                    onClearFlag = {
                        flagDialogRow = null
                        scope.launch {
                            container.catalogRepository.clearItemFlag(sid)
                            snackbarHostState.showSnackbar("Cleared flag for ${row.label}.")
                        }
                    }
                )
            }
        }

        if (showDeleteLocalCopyDialog && isRemote) {
            val count = downloadedRemoteChapters.size
            val totalBytes = remember(downloadedRemoteChapters) {
                downloadedRemoteChapters.sumOf { container.bookStorage.fileSizeBytes(it) }
            }
            val noun = if (count == 1) "chapter" else "chapters"
            val sizeDetail = if (totalBytes > 0L) " (${formatByteSize(totalBytes)})" else ""
            ConfirmTypedDeleteDialog(
                title = "Delete Local Copy?",
                message = "Delete $count downloaded $noun for \"${model.title}\"$sizeDetail from this device? Your reading progress will be preserved and you can still read or re-download from the server.",
                confirmLabel = "Delete Local Copy",
                safetyNote = "This removes all downloaded chapters of this story from your device and pauses auto-follow downloads. Type \"delete\" below to confirm.",
                onConfirm = {
                    showDeleteLocalCopyDialog = false
                    scope.launch {
                        val removed = container.downloadRepository.removeDownloadsForSeries(seriesKey)
                        snackbarHostState.showSnackbar("Deleted local copy of \"${model.title}\" ($removed removed).")
                    }
                },
                onDismiss = { showDeleteLocalCopyDialog = false }
            )
        }

        if (arrival != null && dealProgress.value < 1f) {
            val origin = screenBounds?.topLeft ?: Offset.Zero
            val header = headerCoverBounds
            if (header != null) {
                ContentsDealOverlay(
                    timeline = timeline,
                    thumbs = arrival.thumbs,
                    from = arrival.from.translate(-origin),
                    headerCover = header.translate(-origin),
                    rowCovers = dealtKeys.mapNotNull { rowCoverBounds[it]?.translate(-origin) },
                    area = Rect(Offset.Zero, screenBounds?.size ?: Size.Zero),
                    progress = p,
                    front = arrival.front
                )
            } else {
                // Until the screen is laid out, the cover stays where the shelf left it.
                val from = arrival.from.translate(-origin)
                val density = LocalDensity.current
                Box(
                    Modifier
                        .offset { IntOffset(from.left.roundToInt(), from.top.roundToInt()) }
                        .size(with(density) { from.width.toDp() }, with(density) { from.height.toDp() })
                ) { arrival.front() }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContentsChapterRowView(
    /** Read while drawing, for the deal from the shelf: the cover's, and everything else's. */
    coverAlpha: () -> Float,
    contentAlpha: () -> Float,
    onCoverPlaced: ((Rect) -> Unit)?,
    row: ContentsChapterRow,
    seriesTitle: String,
    coverRepository: CoverRepository,
    downloadState: DownloadState,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)?,
    onDownload: () -> Unit
) {
    val unavailableTarget = row.openTarget as? OpenTarget.Unavailable
    val unavailable = unavailableTarget != null
    val pct = ((row.progress ?: 0f) * 100f).roundToInt()

    val spoken = buildString {
        append(row.label)
        if (!row.title.isNullOrBlank() && row.title != row.label) append(", ${row.title}")
        if (row.isFlagged) append(", flagged issue: ${row.flagReason ?: "reported bad chapter"}")
        if (row.isCurrent) append(", current chapter")
        if (row.isNew) append(", new")
        if (row.isCompleted) append(", read")
        else if (row.progress != null) append(", $pct percent read")
        if (unavailableTarget != null) append(", ${unavailableTarget.reason}")
        else if (row.isDownloaded) append(", downloaded")
    }

    val rowBackground = if (row.isCurrent) PaperColors.CurrentRowHighlight else PaperColors.ReadingPage
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind { drawRect(rowBackground, alpha = contentAlpha()) }
            .alpha(if (unavailable) 0.45f else 1f)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PaperBookCover(
                title = seriesTitle,
                author = null,
                isManga = true,
                coverSource = row.coverSource,
                coverRepository = coverRepository,
                compact = true,
                rangeLabel = row.label,
                modifier = Modifier
                    .size(width = 40.dp, height = 60.dp)
                    .graphicsLayer { alpha = coverAlpha() }
                    .then(if (onCoverPlaced != null) Modifier.onGloballyPositioned { onCoverPlaced(it.boundsInWindow()) } else Modifier)
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer { alpha = contentAlpha() },
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = row.label,
                        fontFamily = PaperFonts.Literary,
                        fontWeight = if (row.isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = if (row.isCurrent) PaperColors.AccentTeal else PaperColors.Ink
                    )
                    if (row.isFlagged) {
                        PaperFlaggedTag()
                    }
                    if (row.isCurrent) {
                        StatusTag(text = "CURRENT", bg = PaperColors.AccentTeal, fg = PaperColors.CoverPaper)
                    } else if (row.isNew) {
                        StatusTag(text = "NEW", bg = PaperColors.Rust, fg = PaperColors.CoverPaper)
                    }
                    if (row.isCompleted) {
                        StatusTag(text = "READ", bg = PaperColors.SegmentBackground, fg = PaperColors.Ink)
                    }
                }

                if (row.isFlagged) {
                    Text(
                        text = "⚑ ${row.flagReason ?: "Flagged as wrong/broken"}",
                        fontFamily = PaperFonts.UiSans,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        color = PaperColors.Rust,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!row.title.isNullOrBlank() && row.title != row.label) {
                    Text(
                        text = row.title,
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 13.sp,
                        color = PaperColors.QuietText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (unavailableTarget != null) {
                    Text(
                        text = unavailableTarget.reason,
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 11.sp,
                        color = PaperColors.Rust
                    )
                } else if (row.progress != null && !row.isCompleted) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PaperProgressBar(
                            progress = row.progress,
                            height = 6.dp,
                            modifier = Modifier.width(120.dp)
                        )
                        Text(
                            text = "$pct%",
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 11.sp,
                            color = PaperColors.QuietText
                        )
                    }
                }
            }

            // Right download indicator
            Box(Modifier.graphicsLayer { alpha = contentAlpha() }) {
            if (row.isDownloaded) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Downloaded",
                    tint = PaperColors.AccentTeal,
                    modifier = Modifier.size(18.dp)
                )
            } else if (row.serverItemId != null && !unavailable) {
                when (downloadState) {
                    is DownloadState.Downloading -> {
                        Text(
                            text = "${downloadState.percent}%",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = PaperColors.AccentTeal
                        )
                    }
                    else -> {
                        IconButton(onClick = onDownload) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Download chapter",
                                tint = PaperColors.Ink
                            )
                        }
                    }
                }
            }
            }
        }
        PaperDashedDivider(modifier = Modifier.graphicsLayer { alpha = contentAlpha() }.padding(horizontal = 16.dp))
    }
}

@Composable
private fun StatusTag(text: String, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color) {
    Box(
        modifier = Modifier
            .background(bg)
            .border(0.75.dp, PaperColors.Ink)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = text,
            fontFamily = PaperFonts.UiSans,
            fontWeight = FontWeight.Bold,
            fontSize = 9.sp,
            letterSpacing = 0.8.sp,
            color = fg
        )
    }
}

private data class ContentsModel(
    val title: String,
    val author: String?,
    val coverSource: CoverSource?,
    val averageProgress: Float,
    val sections: List<ContentsVolumeSection>
)

private fun buildContentsModel(
    seriesKey: String,
    isRemote: Boolean,
    localSeries: List<com.paper.reader.core.model.SeriesModel>,
    localChapters: List<ChapterModel>,
    serverItems: List<ServerItemModel>,
    serverReachable: Boolean
): ContentsModel {
    if (isRemote) {
        val downloadedByRemoteId = localChapters.filter { it.remoteId != null }.associateBy { it.remoteId!! }
        val items = serverItems
            .filter { !it.deleted && it.seriesId == seriesKey }
            .sortedWith(NaturalOrder.serverItemComparator)

        val title = items.firstNotNullOfOrNull { it.seriesName?.takeIf(String::isNotBlank) }
            ?: localSeries.firstOrNull { it.remoteId == seriesKey }?.title
            ?: "Series"
        val author = items.firstNotNullOfOrNull { it.author?.takeIf(String::isNotBlank) }
        val coverCandidates = buildList {
            for (item in items) {
                downloadedByRemoteId[item.id]?.let { add(CoverSource.LocalChapter(it.id)) }
                add(CoverSource.RemoteItem(item.id, item.library))
            }
        }

        // Determine most recently opened chapter index ("current")
        val openedTimes = items.map { item ->
            val ch = downloadedByRemoteId[item.id]
            listOfNotNull(ch?.lastOpenedEpochMillis, item.streamOpenedEpochMillis).maxOrNull()
        }
        val currentIdx = openedTimes.indices
            .filter { openedTimes[it] != null }
            .maxByOrNull { openedTimes[it]!! }

        // Up to the last 3 unread chapters after the current one marked NEW (01 §4)
        val newIndices = if (currentIdx != null) {
            ((currentIdx + 1) until items.size)
                .filter { idx ->
                    val ch = downloadedByRemoteId[items[idx].id]
                    val p = ch?.progress ?: items[idx].streamProgress
                    p == null || p < 0.01f
                }
                .takeLast(3)
                .toSet()
        } else {
            emptySet()
        }

        val rows = items.mapIndexed { idx, item ->
            val ch = downloadedByRemoteId[item.id]
            val progress = ch?.progress ?: item.streamProgress
            val target = resolveServerItemOpenTarget(item, ch, serverReachable)
            ContentsChapterRow(
                key = "s:${item.id}",
                label = item.displayChapterLabel,
                title = item.chapterTitle?.takeIf(String::isNotBlank) ?: item.title,
                volume = item.volume,
                progress = progress,
                lastOpenedEpochMillis = openedTimes[idx],
                isDownloaded = ch != null,
                isCurrent = idx == currentIdx,
                isNew = idx in newIndices,
                openTarget = target,
                serverItemId = item.id,
                isFlagged = item.flagged,
                flagReason = item.flagReason,
                coverSource = ch?.let { CoverSource.LocalChapter(it.id) } ?: CoverSource.RemoteItem(item.id, item.library)
            )
        }

        val avgProgress = if (rows.isEmpty()) 0f else {
            (rows.sumOf { (it.progress ?: 0f).toDouble() } / rows.size).toFloat().coerceIn(0f, 1f)
        }

        val hasVolumes = rows.any { it.volume != null }
        val sections = if (hasVolumes) {
            val grouped = LinkedHashMap<Double?, MutableList<ContentsChapterRow>>()
            for (r in rows) {
                grouped.getOrPut(r.volume) { mutableListOf() }.add(r)
            }
            grouped.entries.map { (vol, list) ->
                ContentsVolumeSection(
                    sectionKey = vol?.toString() ?: "none",
                    headerTitle = vol?.let { "Volume ${formatNumber(it)}" } ?: "Chapters",
                    rows = list,
                    readCount = list.count { it.isCompleted }
                )
            }
        } else {
            listOf(
                ContentsVolumeSection(
                    sectionKey = "all",
                    headerTitle = null,
                    rows = rows,
                    readCount = rows.count { it.isCompleted }
                )
            )
        }

        return ContentsModel(
            title = title,
            author = author,
            coverSource = coverCandidates.takeIf { it.isNotEmpty() }?.let {
                CoverSource.SeriesFallback("ms:$seriesKey", it)
            },
            averageProgress = avgProgress,
            sections = sections
        )
    } else {
        val series = localSeries.firstOrNull { it.localId == seriesKey }
        val chapters = localChapters
            .filter { it.seriesLocalId == seriesKey }
            .sortedBy { it.sortOrder }

        val currentIdx = chapters.indices
            .filter { chapters[it].lastOpenedEpochMillis != null }
            .maxByOrNull { chapters[it].lastOpenedEpochMillis!! }

        val newIndices = if (currentIdx != null) {
            ((currentIdx + 1) until chapters.size)
                .filter { (chapters[it].progress ?: 0f) < 0.01f }
                .takeLast(3)
                .toSet()
        } else {
            emptySet()
        }

        val rows = chapters.mapIndexed { idx, ch ->
            ContentsChapterRow(
                key = "c:${ch.id}",
                label = "Ch. ${idx + 1}",
                title = ch.title,
                volume = null,
                progress = ch.progress,
                lastOpenedEpochMillis = ch.lastOpenedEpochMillis,
                isDownloaded = true,
                isCurrent = idx == currentIdx,
                isNew = idx in newIndices,
                openTarget = OpenTarget.LocalChapter(ch.id),
                serverItemId = ch.remoteId,
                coverSource = CoverSource.LocalChapter(ch.id)
            )
        }
        val avgProgress = if (rows.isEmpty()) 0f else {
            (rows.sumOf { (it.progress ?: 0f).toDouble() } / rows.size).toFloat().coerceIn(0f, 1f)
        }
        return ContentsModel(
            title = series?.title ?: "Series",
            author = null,
            coverSource = chapters.map { CoverSource.LocalChapter(it.id) }.takeIf { it.isNotEmpty() }?.let {
                CoverSource.SeriesFallback("ml:$seriesKey", it)
            },
            averageProgress = avgProgress,
            sections = listOf(
                ContentsVolumeSection(
                    sectionKey = "local",
                    headerTitle = null,
                    rows = rows,
                    readCount = rows.count { it.isCompleted }
                )
            )
        )
    }
}
