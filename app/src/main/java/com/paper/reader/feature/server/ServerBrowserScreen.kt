package com.paper.reader.feature.server

import com.paper.reader.core.ui.PaperBusyBook
import com.paper.reader.core.ui.PaperRefreshIndicator
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.platform.LocalContext
import com.paper.reader.core.domain.DownloadWorker
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.paper.reader.core.sources.ExternalIds
import com.paper.reader.feature.shelf.PaperFilterChip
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
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.FileDownloadOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.AppContainer
import com.paper.reader.core.domain.FlagSyncOutcome
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.DownloadState
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.NOT_CONNECTED_TO_SERVER_MESSAGE
import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.model.formatByteSize
import com.paper.reader.core.model.resolveServerItemOpenTarget
import com.paper.reader.core.network.ServerException
import com.paper.reader.core.ui.ConfirmTypedDeleteDialog
import com.paper.reader.core.ui.FlagChapterDialog
import com.paper.reader.core.ui.PaperBookCover
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperDashedDivider
import com.paper.reader.core.ui.PaperFlaggedTag
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import com.paper.reader.core.ui.PaperOfflineBanner
import com.paper.reader.core.ui.PaperSegmentedControl
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Media Server Browser:
 * - Books / Manga selector.
 * - Search across title & series name.
 * - Pull-to-refresh; error banner shown above cached rows without hiding catalog.
 * - Series section (Follow, Download All with remaining bytes) & Standalone section.
 * - Long-press any item to flag or clear a bad chapter report.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerBrowserScreen(
    container: AppContainer,
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenTarget: (OpenTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val publicToken by container.tokenStore.publicTokenFlow.collectAsState()
    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    val sourceAccounts by container.sourceManager.accounts.collectAsState()
    val hasAnyServer = publicToken.isNotBlank() || sourceAccounts.isNotEmpty()
    // null shows every server; "" is Paper's own media server; otherwise an added server's id.
    var selectedSource by remember { mutableStateOf<String?>(null) }
    val allServerItems by container.libraryRepository.serverItemsFlow.collectAsState()
    val allChapters by container.libraryRepository.chaptersFlow.collectAsState()
    val isSyncing by container.catalogRepository.isSyncing.collectAsState()
    val isUserRefreshing by container.catalogRepository.isUserRefreshing.collectAsState()
    val lastSyncError by container.catalogRepository.lastSyncError.collectAsState()
    val serverReachable by container.catalogRepository.serverReachable.collectAsState()
    val downloadStates by container.downloadRepository.downloadStates.collectAsState()
    val followedSeries by container.preferencesStore.followedSeriesFlow.collectAsState(initial = emptySet())

    var selectedLibrary by remember { mutableStateOf(ServerLibrary.BOOKS) }
    var searchQuery by remember { mutableStateOf("") }
    var expandedProseSeriesIds by remember { mutableStateOf(setOf<String>()) }
    var flaggingItem by remember { mutableStateOf<ServerItemModel?>(null) }
    var pendingDelete by remember { mutableStateOf<PendingServerBrowserDelete?>(null) }

    LaunchedEffect(hasAnyServer) {
        if (hasAnyServer && allServerItems.isEmpty()) {
            container.catalogRepository.syncCatalog()
        }
    }

    val downloadedByRemoteId = remember(allChapters) {
        allChapters.filter { it.remoteId != null }.associateBy { it.remoteId!! }
    }

    val filteredItems = remember(allServerItems, selectedLibrary, searchQuery, selectedSource) {
        val q = searchQuery.trim().lowercase()
        allServerItems.filter { item ->
            !item.deleted &&
                item.library == selectedLibrary &&
                (selectedSource == null || (ExternalIds.accountOf(item.id) ?: "") == selectedSource) &&
                (q.isEmpty() ||
                    item.title.lowercase().contains(q) ||
                    (item.seriesName?.lowercase()?.contains(q) == true) ||
                    (item.author?.lowercase()?.contains(q) == true))
        }
    }

    data class ServerSeriesGroup(
        val seriesId: String,
        val title: String,
        val isComic: Boolean,
        val items: List<ServerItemModel>,
        val remainingBytes: Long,
        val missingSupportedCount: Int,
        val downloadedCount: Int,
        val downloadedBytes: Long,
        val flaggedCount: Int
    )

    val seriesGroups = remember(filteredItems, downloadedByRemoteId) {
        filteredItems
            .filter { it.seriesId != null }
            .groupBy { it.seriesId!! }
            .map { (sid, raw) ->
                val ordered = raw.sortedWith(NaturalOrder.serverItemComparator)
                val title = ordered.firstNotNullOfOrNull { it.seriesName?.takeIf(String::isNotBlank) }
                    ?: ordered.first().title
                val missing = ordered.filter { it.isLocallySupported && !downloadedByRemoteId.containsKey(it.id) }
                val downloadedChapters = ordered.mapNotNull { downloadedByRemoteId[it.id] }.filter { it.isServerDownload }
                ServerSeriesGroup(
                    seriesId = sid,
                    title = title,
                    isComic = ordered.any { it.kind == MediaType.COMIC },
                    items = ordered,
                    remainingBytes = missing.sumOf { it.size.coerceAtLeast(0L) },
                    missingSupportedCount = missing.size,
                    downloadedCount = downloadedChapters.size,
                    downloadedBytes = downloadedChapters.sumOf { container.bookStorage.fileSizeBytes(it) },
                    flaggedCount = ordered.count { it.flagged }
                )
            }
            .sortedWith { a, b -> NaturalOrder.compareStrings(a.title, b.title) }
    }

    val standaloneItems = remember(filteredItems) {
        filteredItems
            .filter { it.seriesId == null }
            .sortedWith { a, b -> NaturalOrder.compareStrings(a.title, b.title) }
    }

    fun handleItemTap(item: ServerItemModel) {
        val target = resolveServerItemOpenTarget(item, downloadedByRemoteId[item.id], serverReachable)
        when (target) {
            is OpenTarget.Unavailable -> {
                scope.launch {
                    if (target.isNotConnected) {
                        val result = snackbarHostState.showSnackbar(
                            message = "$NOT_CONNECTED_TO_SERVER_MESSAGE — \"${item.title}\" isn't downloaded on this device.",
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
                    snackbarHostState.showSnackbar("Downloading ${item.title}…")
                    container.downloadRepository.downloadItem(item)
                        .onSuccess { ch -> onOpenTarget(OpenTarget.LocalChapter(ch.id)) }
                        .onFailure { err ->
                            val msg = if (err is ServerException && err.affectsGlobalReachability) {
                                "$NOT_CONNECTED_TO_SERVER_MESSAGE — \"${item.title}\" isn't downloaded on this device."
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

    Box(modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage)) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar with Close and Server Settings
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PaperColors.Chrome)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "Close server browser", tint = PaperColors.Ink)
                }
                Text(
                    text = "Media Server",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    color = PaperColors.Ink,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { container.appScope.launch { container.catalogRepository.syncCatalog(userInitiated = true) } },
                    enabled = hasAnyServer && !isSyncing
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh catalog", tint = PaperColors.Ink)
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Default.Settings, contentDescription = "Server Settings", tint = PaperColors.Ink)
                }
            }
            PaperHairlineDivider(thickness = 1.5.dp)

            if (!hasAnyServer) {
                // Empty state when no token is configured (01 §8)
                Box(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Media Server Not Configured",
                            fontFamily = PaperFonts.Literary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 20.sp,
                            color = PaperColors.Ink
                        )
                        Text(
                            text = "Add your Paper media server, or another server such as Komga, Kavita, Jellyfin, Plex or Calibre, in Settings to browse, stream, and download books and manga.",
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 14.sp,
                            color = PaperColors.QuietText,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Button(
                            onClick = onOpenSettings,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PaperColors.Ink,
                                contentColor = PaperColors.CoverPaper
                            )
                        ) {
                            Text("Open Server Settings", fontFamily = PaperFonts.Literary, color = PaperColors.CoverPaper)
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PaperSegmentedControl(
                        options = listOf(ServerLibrary.BOOKS, ServerLibrary.MANGA),
                        selected = selectedLibrary,
                        labelOf = { it.displayName },
                        onSelect = { selectedLibrary = it }
                    )
                    if (sourceAccounts.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PaperFilterChip("All Servers", selected = selectedSource == null, onClick = { selectedSource = null })
                            if (publicToken.isNotBlank()) {
                                PaperFilterChip("Paper Server", selected = selectedSource == "", onClick = { selectedSource = "" })
                            }
                            sourceAccounts.sortedBy { it.name.lowercase() }.forEach { account ->
                                PaperFilterChip(
                                    account.name,
                                    selected = selectedSource == account.id,
                                    onClick = { selectedSource = account.id }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search ${selectedLibrary.displayName}…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!serverReachable) {
                        PaperOfflineBanner()
                    } else if (!lastSyncError.isNullOrBlank()) {
                        PaperOfflineBanner(text = lastSyncError!!)
                    }
                }

                val browserRefreshState = rememberPullToRefreshState()
                PullToRefreshBox(
                    isRefreshing = isUserRefreshing,
                    onRefresh = {
                        container.appScope.launch { container.catalogRepository.syncCatalog(userInitiated = true) }
                    },
                    state = browserRefreshState,
                    indicator = { PaperRefreshIndicator(browserRefreshState, isUserRefreshing) },
                    modifier = Modifier.weight(1f)
                ) {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        if (seriesGroups.isNotEmpty()) {
                            item(key = "sec_series") {
                                BrowserSectionHeader("SERIES (${seriesGroups.size})")
                            }
                            items(seriesGroups, key = { "sg:${it.seriesId}" }) { group ->
                                val isFollowed = group.seriesId in followedSeries
                                val expanded = group.seriesId in expandedProseSeriesIds
                                val coverCandidates = group.items.map { item ->
                                    downloadedByRemoteId[item.id]?.let { CoverSource.LocalChapter(it.id) }
                                        ?: CoverSource.RemoteItem(item.id, item.library)
                                }

                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (group.isComic) {
                                                    onOpenTarget(OpenTarget.MangaContents(group.seriesId, isRemote = true))
                                                } else {
                                                    expandedProseSeriesIds = if (expanded) {
                                                        expandedProseSeriesIds - group.seriesId
                                                    } else {
                                                        expandedProseSeriesIds + group.seriesId
                                                    }
                                                }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        PaperBookCover(
                                            title = group.title,
                                            author = null,
                                            isManga = group.isComic,
                                            coverSource = CoverSource.SeriesFallback("ms:${group.seriesId}", coverCandidates),
                                            coverRepository = container.coverRepository,
                                            compact = true,
                                            modifier = Modifier.size(width = 40.dp, height = 60.dp)
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = group.title,
                                                fontFamily = PaperFonts.Literary,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 15.sp,
                                                color = PaperColors.Ink,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val detail = buildString {
                                                append("${group.items.size} items")
                                                if (group.missingSupportedCount > 0 && group.remainingBytes > 0L) {
                                                    append(" · ${formatByteSize(group.remainingBytes)} remaining")
                                                } else if (group.missingSupportedCount == 0) {
                                                    append(" · All downloaded")
                                                }
                                            }
                                            Text(
                                                text = detail,
                                                fontFamily = PaperFonts.UiSans,
                                                fontSize = 12.sp,
                                                color = PaperColors.QuietText
                                            )
                                            if (group.flaggedCount > 0) {
                                                Text(
                                                    text = "⚑ ${group.flaggedCount} flagged",
                                                    fontFamily = PaperFonts.UiSans,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 11.sp,
                                                    color = PaperColors.Rust
                                                )
                                            }
                                        }
                                    }

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState())
                                                .padding(start = 64.dp, end = 12.dp, bottom = 8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch {
                                                        if (isFollowed) container.downloadRepository.unfollowSeries(group.seriesId)
                                                        else container.downloadRepository.followSeries(group.seriesId)
                                                    }
                                                },
                                                modifier = Modifier.defaultMinSize(minHeight = 36.dp)
                                            ) {
                                                Text(
                                                    text = if (isFollowed) "Following" else "Follow",
                                                    fontFamily = PaperFonts.UiSans,
                                                    fontSize = 12.sp,
                                                    color = if (isFollowed) PaperColors.AccentTeal else PaperColors.Ink
                                                )
                                            }
                                            if (group.missingSupportedCount > 0) {
                                                OutlinedButton(
                                                    onClick = {
                                                        if (Build.VERSION.SDK_INT >= 33 && !DownloadWorker.canNotify(context)) {
                                                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                                        }
                                                        container.downloadRepository.launchDownloadAllForSeries(group.seriesId)
                                                        scope.launch { snackbarHostState.showSnackbar("Downloading series in the background…") }
                                                    },
                                                    enabled = serverReachable,
                                                    modifier = Modifier.defaultMinSize(minHeight = 36.dp)
                                                ) {
                                                    Text(
                                                        text = "Download All (${group.missingSupportedCount})",
                                                        fontFamily = PaperFonts.UiSans,
                                                        fontSize = 12.sp,
                                                        color = if (serverReachable) PaperColors.Ink else PaperColors.QuietText.copy(alpha = 0.5f)
                                                    )
                                                }
                                            }
                                            val hasLocalCopy = group.downloadedCount > 0
                                            val deleteColor = if (hasLocalCopy) PaperColors.Rust else PaperColors.QuietText.copy(alpha = 0.45f)
                                            OutlinedButton(
                                                onClick = {
                                                    pendingDelete = PendingServerBrowserDelete.Series(
                                                        seriesId = group.seriesId,
                                                        title = group.title,
                                                        downloadedCount = group.downloadedCount,
                                                        totalBytes = group.downloadedBytes
                                                    )
                                                },
                                                enabled = hasLocalCopy,
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (hasLocalCopy) PaperColors.Rust.copy(alpha = 0.7f) else PaperColors.QuietText.copy(alpha = 0.28f)
                                                ),
                                                modifier = Modifier.defaultMinSize(minHeight = 36.dp)
                                            ) {
                                                Text(
                                                    text = "Delete Local Copy",
                                                    fontFamily = PaperFonts.UiSans,
                                                    fontSize = 12.sp,
                                                    color = deleteColor
                                                )
                                            }
                                        }

                                        if (!group.isComic && expanded) {
                                            group.items.forEach { item ->
                                                val dlChapter = downloadedByRemoteId[item.id]
                                                ServerItemRow(
                                                    item = item,
                                                    downloaded = dlChapter,
                                                    downloadState = downloadStates[item.id] ?: DownloadState.Idle,
                                                    serverReachable = serverReachable,
                                                    container = container,
                                                    indented = true,
                                                    onTap = { handleItemTap(item) },
                                                    onLongPress = { flaggingItem = item },
                                                    onDownload = { container.downloadRepository.enqueueDownload(item) },
                                                    onDeleteLocal = {
                                                        if (dlChapter != null && dlChapter.isServerDownload) {
                                                            pendingDelete = PendingServerBrowserDelete.SingleItem(
                                                                chapterId = dlChapter.id,
                                                                title = item.title,
                                                                bytes = container.bookStorage.fileSizeBytes(dlChapter)
                                                            )
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                    PaperDashedDivider(modifier = Modifier.padding(horizontal = 12.dp))
                                }
                            }
                        }

                        if (standaloneItems.isNotEmpty()) {
                            item(key = "sec_standalone") {
                                BrowserSectionHeader("STANDALONE (${standaloneItems.size})")
                            }
                            items(standaloneItems, key = { "si:${it.id}" }) { item ->
                                val dlChapter = downloadedByRemoteId[item.id]
                                ServerItemRow(
                                    item = item,
                                    downloaded = dlChapter,
                                    downloadState = downloadStates[item.id] ?: DownloadState.Idle,
                                    serverReachable = serverReachable,
                                    container = container,
                                    indented = false,
                                    onTap = { handleItemTap(item) },
                                    onLongPress = { flaggingItem = item },
                                    onDownload = { container.downloadRepository.enqueueDownload(item) },
                                    onDeleteLocal = {
                                        if (dlChapter != null && dlChapter.isServerDownload) {
                                            pendingDelete = PendingServerBrowserDelete.SingleItem(
                                                chapterId = dlChapter.id,
                                                title = item.title,
                                                bytes = container.bookStorage.fileSizeBytes(dlChapter)
                                            )
                                        }
                                    }
                                )
                            }
                        }

                        if (seriesGroups.isEmpty() && standaloneItems.isEmpty() && !isSyncing) {
                            item(key = "empty_catalog") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (searchQuery.isNotBlank()) "No matching items."
                                        else "No items cached yet. Pull down to sync.",
                                        fontFamily = PaperFonts.UiSans,
                                        color = PaperColors.QuietText
                                    )
                                }
                            }
                        }
                        item { Spacer(Modifier.height(20.dp)) }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )

        pendingDelete?.let { target ->
            when (target) {
                is PendingServerBrowserDelete.SingleItem -> {
                    val sizeDetail = if (target.bytes > 0L) " (${formatByteSize(target.bytes)})" else ""
                    ConfirmTypedDeleteDialog(
                        title = "Delete Local Copy?",
                        message = "Delete the downloaded copy of \"${target.title}\"$sizeDetail from this device? Your reading progress will be preserved and you can still read or re-download from the server.",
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
                is PendingServerBrowserDelete.Series -> {
                    val noun = if (target.downloadedCount == 1) "file" else "files"
                    val sizeDetail = if (target.totalBytes > 0L) " (${formatByteSize(target.totalBytes)})" else ""
                    ConfirmTypedDeleteDialog(
                        title = "Delete Local Copy?",
                        message = "Delete ${target.downloadedCount} downloaded $noun for \"${target.title}\"$sizeDetail from this device? Your reading progress will be preserved and you can still read or re-download from the server.",
                        confirmLabel = "Delete Local Copy",
                        safetyNote = "This removes all downloaded files for this series from this device and pauses auto-follow downloads. Type \"delete\" below to confirm.",
                        onConfirm = {
                            pendingDelete = null
                            scope.launch {
                                val removed = container.downloadRepository.removeDownloadsForSeries(target.seriesId)
                                snackbarHostState.showSnackbar("Deleted local copy of \"${target.title}\" ($removed removed).")
                            }
                        },
                        onDismiss = { pendingDelete = null }
                    )
                }
            }
        }

        flaggingItem?.let { item ->
            FlagChapterDialog(
                chapterTitle = item.seriesName?.takeIf { it.isNotBlank() }?.let { "$it — ${item.displayChapterLabel}" }
                    ?: item.title,
                isAlreadyFlagged = item.flagged,
                existingReason = item.flagReason,
                onDismiss = { flaggingItem = null },
                onSubmitFlag = { reason, note ->
                    flaggingItem = null
                    scope.launch {
                        when (val outcome = container.catalogRepository.flagItem(item.id, reason, note)) {
                            FlagSyncOutcome.SyncedToServer ->
                                snackbarHostState.showSnackbar("Flag sent to server.")
                            is FlagSyncOutcome.SavedLocallyPendingSync ->
                                snackbarHostState.showSnackbar(outcome.message)
                        }
                    }
                },
                onClearFlag = {
                    flaggingItem = null
                    scope.launch {
                        when (val outcome = container.catalogRepository.clearItemFlag(item.id)) {
                            FlagSyncOutcome.SyncedToServer ->
                                snackbarHostState.showSnackbar("Flag cleared on server.")
                            is FlagSyncOutcome.SavedLocallyPendingSync ->
                                snackbarHostState.showSnackbar(outcome.message)
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun BrowserSectionHeader(label: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            text = label,
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            letterSpacing = 2.sp,
            color = PaperColors.QuietText,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
        PaperHairlineDivider()
    }
}

private sealed interface PendingServerBrowserDelete {
    data class SingleItem(val chapterId: String, val title: String, val bytes: Long) : PendingServerBrowserDelete
    data class Series(val seriesId: String, val title: String, val downloadedCount: Int, val totalBytes: Long) : PendingServerBrowserDelete
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ServerItemRow(
    item: ServerItemModel,
    downloaded: ChapterModel?,
    downloadState: DownloadState,
    serverReachable: Boolean,
    container: AppContainer,
    indented: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDownload: () -> Unit,
    onDeleteLocal: () -> Unit
) {
    val progress = downloaded?.progress ?: item.streamProgress
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = onTap,
                    onLongClick = onLongPress
                )
                .padding(
                    start = if (indented) 36.dp else 12.dp,
                    end = 12.dp,
                    top = 8.dp,
                    bottom = 8.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PaperBookCover(
                title = item.title,
                author = item.author,
                isManga = item.isMangaLike,
                coverSource = downloaded?.let { CoverSource.LocalChapter(it.id) }
                    ?: CoverSource.RemoteItem(item.id, item.library),
                coverRepository = container.coverRepository,
                compact = true,
                modifier = Modifier.size(width = 40.dp, height = 60.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = item.title,
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = PaperColors.Ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (item.flagged) {
                        PaperFlaggedTag(if (item.flagPendingSync) "PENDING" else "FLAGGED")
                    }
                }
                val meta = buildList {
                    add(item.format.uppercase())
                    item.author?.takeIf(String::isNotBlank)?.let { add(it) }
                    if (item.size > 0L) add(formatByteSize(item.size))
                    if (!item.isLocallySupported && !item.isStreamable) add("Unsupported")
                    progress?.let { add("${(it * 100f).roundToInt()}%") }
                }.joinToString(" · ")
                Text(
                    text = meta,
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 11.sp,
                    color = PaperColors.QuietText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.flagged && !item.flagReason.isNullOrBlank()) {
                    Text(
                        text = "⚑ ${item.flagReason}",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 11.sp,
                        color = PaperColors.Rust,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Download state indicator (05 §6)
            when {
                downloaded != null -> {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Downloaded",
                        tint = PaperColors.AccentTeal,
                        modifier = Modifier.padding(8.dp)
                    )
                }
                !item.isLocallySupported -> {
                    Icon(
                        imageVector = Icons.Default.Block,
                        contentDescription = "Format unsupported for download",
                        tint = PaperColors.QuietText,
                        modifier = Modifier.padding(8.dp)
                    )
                }
                downloadState is DownloadState.Downloading -> {
                    Box(
                        modifier = Modifier.size(44.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        // The book loader, with how far the download has got under it.
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            PaperBusyBook(size = 30.dp)
                            Text(
                                text = "${downloadState.percent}%",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = PaperColors.Ink
                            )
                        }
                    }
                }
                downloadState is DownloadState.Failed -> {
                    IconButton(onClick = onDownload, enabled = serverReachable) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Retry download",
                            tint = PaperColors.Rust
                        )
                    }
                }
                else -> {
                    IconButton(onClick = onDownload, enabled = serverReachable) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Download ${item.title}",
                            tint = if (serverReachable) PaperColors.Ink else PaperColors.SegmentBackground
                        )
                    }
                }
            }
            val canDeleteLocal = downloaded != null && downloaded.isServerDownload
            IconButton(
                onClick = onDeleteLocal,
                enabled = canDeleteLocal
            ) {
                Icon(
                    imageVector = Icons.Outlined.FileDownloadOff,
                    contentDescription = if (canDeleteLocal) "Delete local copy of ${item.title}" else "Not downloaded",
                    tint = if (canDeleteLocal) PaperColors.Rust else PaperColors.QuietText.copy(alpha = 0.35f)
                )
            }
        }
        PaperDashedDivider(modifier = Modifier.padding(horizontal = 12.dp))
    }
}
