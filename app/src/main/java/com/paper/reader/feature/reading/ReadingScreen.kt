package com.paper.reader.feature.reading

import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.PaperTextButton
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateUtils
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
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.AppContainer
import com.paper.reader.core.domain.CalendarMonthRange
import com.paper.reader.core.domain.DayStats
import com.paper.reader.core.domain.ReadingDomainBuilder
import com.paper.reader.core.domain.ReadingStatsBuilder
import com.paper.reader.core.domain.ReadingStoryRow
import com.paper.reader.core.domain.ReadingStreakCalculator
import com.paper.reader.core.model.NOT_CONNECTED_TO_SERVER_MESSAGE
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.network.ServerException
import com.paper.reader.core.ui.PaperBookCover
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperDashedDivider
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import com.paper.reader.core.ui.PaperOfflineBanner
import com.paper.reader.core.ui.PaperProgressBar
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ReadingScreen(
    container: AppContainer,
    onOpenTarget: (OpenTarget) -> Unit,
    onOpenBookmarks: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val localSeries by container.libraryRepository.seriesFlow.collectAsState()
    val localChapters by container.libraryRepository.chaptersFlow.collectAsState()
    val serverItems by container.libraryRepository.serverItemsFlow.collectAsState()
    val serverReachable by container.catalogRepository.serverReachable.collectAsState()
    val allBookmarks by remember { container.pageBookmarks.observeAll() }
        .collectAsState(initial = emptyList())

    val readingModel = remember(localSeries, localChapters, serverItems, serverReachable) {
        ReadingDomainBuilder.build(
            localSeries = localSeries,
            localChapters = localChapters,
            serverItems = serverItems,
            serverReachable = serverReachable
        )
    }

    // Reading stats: the shown month's log and streaks.
    val context = androidx.compose.ui.platform.LocalContext.current
    val today = remember { java.time.LocalDate.now() }
    val installMonth = remember(context) {
        runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.firstInstallTime.takeIf { it > 0L }?.let { millis ->
                java.time.YearMonth.from(
                    java.time.Instant.ofEpochMilli(millis)
                        .atZone(java.time.ZoneId.systemDefault())
                        .toLocalDate()
                )
            }
        }.getOrNull()
    }
    var statsMonth by remember { mutableStateOf(java.time.YearMonth.from(today)) }
    val monthLog by remember(statsMonth) { container.readingLog.month(statsMonth) }
        .collectAsState(initial = emptyList())
    val activeDays by remember { container.readingLog.activeDays() }
        .collectAsState(initial = emptyList())
    val viewableMonths = remember(installMonth, activeDays, today) {
        CalendarMonthRange.viewableMonths(installMonth, activeDays, today)
    }
    val previousMonth = remember(statsMonth, viewableMonths) {
        CalendarMonthRange.previous(statsMonth, viewableMonths)
    }
    val nextMonth = remember(statsMonth, viewableMonths) {
        CalendarMonthRange.next(statsMonth, viewableMonths)
    }
    val streaks = remember(activeDays, today) {
        ReadingStreakCalculator.compute(activeDays, today)
    }
    val monthStats = remember(statsMonth, monthLog, localSeries, localChapters, serverItems) {
        ReadingStatsBuilder.build(statsMonth, monthLog, localSeries, localChapters, serverItems)
    }
    var openDay by remember { mutableStateOf<DayStats?>(null) }
    // Recap: the chooser, then Monthly or All Stats (Yearly is still in progress).
    var showRecapChooser by remember { mutableStateOf(false) }
    var openRecap by remember { mutableStateOf<String?>(null) }

    var finishedExpanded by remember { mutableStateOf(false) }
    var contextRow by remember { mutableStateOf<ReadingStoryRow?>(null) }

    fun handleTap(row: ReadingStoryRow) {
        when (val target = row.openTarget) {
            is OpenTarget.Unavailable -> {
                scope.launch {
                    if (target.isNotConnected) {
                        val result = snackbarHostState.showSnackbar(
                            message = "$NOT_CONNECTED_TO_SERVER_MESSAGE — \"${row.storyTitle}\" isn't downloaded on this device.",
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
                    snackbarHostState.showSnackbar("Downloading ${item.title}…")
                    container.downloadRepository.downloadItem(item)
                        .onSuccess { ch -> onOpenTarget(OpenTarget.LocalChapter(ch.id)) }
                        .onFailure { err ->
                            val msg = if (err is ServerException && err.affectsGlobalReachability) {
                                "$NOT_CONNECTED_TO_SERVER_MESSAGE — \"${row.storyTitle}\" isn't downloaded on this device."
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

    fun removeFromReading(row: ReadingStoryRow) {
        scope.launch {
            container.progressRepository.removeStoryFromReading(row)
            snackbarHostState.showSnackbar("Removed from Reading. Saved page position kept.")
        }
    }

    Box(modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage)) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 12.dp, top = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Reading",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 30.sp,
                    color = PaperColors.Ink,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Page Bookmarks button right at the top of the Reading tab.
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 40.dp)
                            .border(1.dp, PaperColors.Ink)
                            .background(PaperColors.CoverPaper)
                            .clickable(onClick = onOpenBookmarks)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (allBookmarks.isNotEmpty()) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                            contentDescription = null,
                            tint = if (allBookmarks.isNotEmpty()) PaperColors.AccentTeal else PaperColors.Ink,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (allBookmarks.isNotEmpty()) "Bookmarks · ${allBookmarks.size}" else "Bookmarks",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = PaperColors.Ink
                        )
                    }
                    // Recap: Monthly, Yearly (in progress) and All Stats.
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 40.dp)
                            .clickable { showRecapChooser = true }
                            .border(1.dp, PaperColors.Ink)
                            .background(PaperColors.CoverPaper)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = PaperColors.Ink,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Recap",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = PaperColors.Ink
                        )
                    }
                }
            }
            PaperHairlineDivider(thickness = 1.5.dp)

            val hasServerOnlyRows = readingModel.continueReading.any { it.isServerOnly } ||
                readingModel.finished.any { it.isServerOnly }
            if (!serverReachable && hasServerOnlyRows) {
                PaperOfflineBanner(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }

            run {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item(key = "stats") {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                            ReadingCalendar(
                                stats = monthStats,
                                today = today,
                                coverRepository = container.coverRepository,
                                onMonthChange = { statsMonth = it },
                                onDayTap = { openDay = it },
                                streaks = streaks,
                                previousMonth = previousMonth,
                                nextMonth = nextMonth,
                                modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
                                // Compact enough to leave generous room for Continue Reading below. A
                                // phone on its side has too little height for that: there the days
                                // get a tappable size and the page scrolls.
                                maxHeight = androidx.compose.ui.platform.LocalConfiguration.current.let { c ->
                                    if (c.screenHeightDp < 480 && c.screenWidthDp > c.screenHeightDp) 440.dp
                                    else (c.screenHeightDp * 0.38f).dp.coerceAtLeast(240.dp)
                                }
                            )
                        }
                        PaperHairlineDivider()
                    }
                    if (readingModel.continueReading.isEmpty() && readingModel.finished.isEmpty()) {
                        item(key = "empty") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Nothing in progress",
                                    fontFamily = PaperFonts.Literary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 20.sp,
                                    color = PaperColors.Ink
                                )
                                Text(
                                    text = "Books and manga you start reading will appear here so you can pick up right where you left off.",
                                    fontFamily = PaperFonts.UiSans,
                                    fontSize = 14.sp,
                                    color = PaperColors.QuietText,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            }
                        }
                    }
                    if (readingModel.continueReading.isNotEmpty()) {
                        item(key = "header_continue") {
                            ReadingSectionHeader(label = "CONTINUE READING")
                        }
                        items(readingModel.continueReading, key = { it.storyKey }) { row ->
                            SwipeableReadingRow(
                                row = row,
                                container = container,
                                onTap = { handleTap(row) },
                                onLongPress = { contextRow = row },
                                onRemove = { removeFromReading(row) }
                            )
                        }
                    }

                    if (readingModel.finished.isNotEmpty()) {
                        item(key = "header_finished") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { finishedExpanded = !finishedExpanded }
                                    .defaultMinSize(minHeight = 48.dp)
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "FINISHED (${readingModel.finished.size})",
                                    fontFamily = PaperFonts.Literary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    letterSpacing = 2.2.sp,
                                    color = PaperColors.QuietText
                                )
                                Icon(
                                    imageVector = if (finishedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (finishedExpanded) "Collapse finished" else "Expand finished",
                                    tint = PaperColors.Ink
                                )
                            }
                            PaperHairlineDivider()
                        }
                        if (finishedExpanded) {
                            items(readingModel.finished, key = { it.storyKey }) { row ->
                                SwipeableReadingRow(
                                    row = row,
                                    container = container,
                                    onTap = { handleTap(row) },
                                    onLongPress = { contextRow = row },
                                    onRemove = { removeFromReading(row) }
                                )
                            }
                        }
                    }

                    item(key = "bottom_pad") { Spacer(Modifier.height(20.dp)) }
                }
            }
        }

        if (showRecapChooser) {
            com.paper.reader.feature.recap.RecapChooser(
                onMonthly = { showRecapChooser = false; openRecap = "monthly" },
                onAllStats = { showRecapChooser = false; openRecap = "all" },
                onDismiss = { showRecapChooser = false }
            )
        }
        when (openRecap) {
            "monthly" -> com.paper.reader.feature.recap.MonthlyRecapScreen(container, onDismiss = { openRecap = null })
            "all" -> com.paper.reader.feature.recap.AllStatsScreen(container, onDismiss = { openRecap = null })
        }
        openDay?.let { day ->
            ReadingDayDialog(day = day, coverRepository = container.coverRepository, onDismiss = { openDay = null })
        }

        contextRow?.let { row ->
            AlertDialog(
                onDismissRequest = { contextRow = null },
                containerColor = PaperColors.CoverPaper,
                title = { Text(row.storyTitle, fontFamily = PaperFonts.Literary) },
                text = { Text("Remove this story from the Reading list? Your saved page position will be kept.") },
                confirmButton = {
                    PaperTextButton(
                        onClick = {
                            contextRow = null
                            removeFromReading(row)
                        },
                        tone = ButtonTone.DANGER
                    ) { Text("Remove from Reading", color = PaperColors.Rust) }
                },
                dismissButton = {
                    PaperTextButton(onClick = { contextRow = null }) {
                        Text("Cancel", color = PaperColors.QuietText)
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

@Composable
private fun ReadingSectionHeader(label: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
            letterSpacing = 2.4.sp,
            color = PaperColors.QuietText,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
        )
        PaperHairlineDivider()
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun SwipeableReadingRow(
    row: ReadingStoryRow,
    container: AppContainer,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onRemove: () -> Unit
) {
    val dismissState = rememberSwipeToDismissBoxState()

    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
            onRemove()
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PaperColors.Rust)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = null,
                        tint = PaperColors.CoverPaper
                    )
                    Text(
                        text = "Remove",
                        color = PaperColors.CoverPaper,
                        fontFamily = PaperFonts.UiSans,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    ) {
        val unavailableTarget = row.openTarget as? OpenTarget.Unavailable
        val unavailable = unavailableTarget != null
        val percent = (row.progress * 100f).roundToInt()
        val relativeTime = remember(row.lastOpenedEpochMillis) {
            DateUtils.getRelativeTimeSpanString(
                row.lastOpenedEpochMillis,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE
            ).toString()
        }

        val announcement = buildString {
            append(row.storyTitle)
            row.chapterLabel?.let { append(", $it") }
            if (row.totalPages > 0) append(", page ${row.currentPageOneBased} of ${row.totalPages}")
            append(", $percent percent read, $relativeTime")
            if (unavailableTarget != null) append(", ${unavailableTarget.reason}")
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(PaperColors.ReadingPage)
                .alpha(if (unavailable) 0.45f else 1f)
                .semantics(mergeDescendants = true) { contentDescription = announcement }
                .combinedClickable(onClick = onTap, onLongClick = onLongPress)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PaperBookCover(
                    title = row.storyTitle,
                    author = null,
                    isManga = row.chapterLabel != null,
                    coverSource = row.coverSource,
                    coverRepository = container.coverRepository,
                    compact = true,
                    modifier = Modifier.size(width = 60.dp, height = 90.dp)
                )
                Spacer(Modifier.width(14.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = row.storyTitle,
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        color = PaperColors.Ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!row.chapterLabel.isNullOrBlank()) {
                        Text(
                            text = row.chapterLabel,
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = if (row.isUpNext) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 13.sp,
                            color = if (row.isUpNext) PaperColors.AccentTeal else PaperColors.QuietText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val pageSummary = when {
                            unavailableTarget != null -> unavailableTarget.reason
                            row.isUpNext -> "Ready to start"
                            row.totalPages > 0 -> "Page ${row.currentPageOneBased} of ${row.totalPages}"
                            else -> "In progress"
                        }
                        Text(
                            text = pageSummary,
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 12.sp,
                            color = if (unavailable) PaperColors.Rust else PaperColors.QuietText
                        )
                        Text(
                            text = relativeTime,
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 11.sp,
                            color = PaperColors.QuietText
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PaperProgressBar(
                            progress = row.progress,
                            height = 7.dp,
                            fillColor = if (row.isFinished) PaperColors.AccentTeal else PaperColors.Ink,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "$percent%",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp,
                            color = PaperColors.Ink
                        )
                    }
                }
            }
            PaperDashedDivider(modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}
