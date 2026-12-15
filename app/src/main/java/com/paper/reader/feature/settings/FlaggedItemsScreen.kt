package com.paper.reader.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.paper.reader.AppContainer
import com.paper.reader.core.domain.FlaggedExcelExporter
import com.paper.reader.core.domain.FlaggedPage
import com.paper.reader.core.domain.FlaggedPageRepository
import com.paper.reader.core.model.NOT_CONNECTED_TO_SERVER_MESSAGE
import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.resolveServerItemOpenTarget
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperDashedDivider
import com.paper.reader.core.ui.PaperFlaggedTag
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lists every user-flagged non-chapter page and flagged chapter across the library so the user
 * can review them, restore hidden pages, sync chapter flags, or export everything to Excel (.xlsx).
 */
@Composable
fun FlaggedItemsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenTarget: (OpenTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val flaggedPages by container.flaggedPages.observeAll().collectAsState(initial = emptyList())
    val flaggedItems by container.libraryRepository.flaggedServerItemsFlow.collectAsState()
    val allChapters by container.libraryRepository.chaptersFlow.collectAsState()
    val allServerItems by container.libraryRepository.serverItemsFlow.collectAsState()
    val serverReachable by container.catalogRepository.serverReachable.collectAsState()

    // 0 = Flagged Pages, 1 = Flagged Chapters
    var activeTab by remember { mutableIntStateOf(if (flaggedPages.isNotEmpty() || flaggedItems.isEmpty()) 0 else 1) }

    val downloadedByRemoteId = remember(allChapters) {
        allChapters.filter { it.remoteId != null }.associateBy { it.remoteId!! }
    }

    data class FlaggedPageGroup(val groupTitle: String, val pages: List<FlaggedPage>)
    data class FlaggedChapterGroup(val groupTitle: String, val items: List<ServerItemModel>)

    val pageGroups = remember(flaggedPages) {
        flaggedPages
            .groupBy { it.seriesTitle.ifBlank { "Standalone" } }
            .entries
            .sortedWith { a, b -> NaturalOrder.compareStrings(a.key, b.key) }
            .map { (title, list) ->
                FlaggedPageGroup(
                    groupTitle = title,
                    pages = list.sortedWith { a, b ->
                        NaturalOrder.compareStrings(a.chapterTitle.orEmpty(), b.chapterTitle.orEmpty())
                            .takeIf { it != 0 }
                            ?: a.pageIndex.compareTo(b.pageIndex)
                                .takeIf { it != 0 }
                            ?: a.subPage.compareTo(b.subPage)
                    }
                )
            }
    }

    val chapterGroups = remember(flaggedItems) {
        flaggedItems
            .groupBy { it.seriesName?.takeIf(String::isNotBlank) ?: "Standalone" }
            .entries
            .sortedWith { a, b ->
                when {
                    a.key == "Standalone" && b.key != "Standalone" -> 1
                    b.key == "Standalone" && a.key != "Standalone" -> -1
                    else -> NaturalOrder.compareStrings(a.key, b.key)
                }
            }
            .map { (title, list) ->
                FlaggedChapterGroup(title, list.sortedWith(NaturalOrder.serverItemComparator))
            }
    }

    val pendingCount = remember(flaggedItems) { flaggedItems.count { it.flagPendingSync } }
    val hasAnyFlagged = flaggedPages.isNotEmpty() || flaggedItems.isNotEmpty()
    val dateFmt = remember { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }

    // Save .xlsx via Storage Access Framework (works anywhere: Downloads, Drive, OneDrive, SD card).
    val createExcelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(FlaggedExcelExporter.MIME_TYPE)
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        FlaggedExcelExporter.writeToStream(
                            flaggedPages = flaggedPages,
                            flaggedChapters = flaggedItems,
                            outputStream = out
                        )
                    } ?: error("Could not open destination file.")
                }
            }
            result.fold(
                onSuccess = {
                    snackbarHostState.showSnackbar(
                        "Exported ${flaggedPages.size} page(s) & ${flaggedItems.size} chapter(s) to Excel (.xlsx)."
                    )
                },
                onFailure = { err ->
                    snackbarHostState.showSnackbar("Excel export failed: ${err.message ?: "unknown error"}")
                }
            )
        }
    }

    fun shareExcelWorkbook() {
        scope.launch {
            val shareResult = withContext(Dispatchers.IO) {
                runCatching {
                    val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
                    val outFile = File(exportDir, FlaggedExcelExporter.defaultFileName())
                    outFile.outputStream().use { out ->
                        FlaggedExcelExporter.writeToStream(
                            flaggedPages = flaggedPages,
                            flaggedChapters = flaggedItems,
                            outputStream = out
                        )
                    }
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
                }
            }
            shareResult.fold(
                onSuccess = { fileUri ->
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = FlaggedExcelExporter.MIME_TYPE
                        putExtra(Intent.EXTRA_STREAM, fileUri)
                        putExtra(Intent.EXTRA_SUBJECT, "Paper — Flagged Pages & Chapters (.xlsx)")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Share Excel Report (.xlsx)"))
                },
                onFailure = { err ->
                    snackbarHostState.showSnackbar("Could not share Excel file: ${err.message ?: "unknown error"}")
                }
            )
        }
    }

    fun copyChecklist() {
        val text = buildString {
            appendLine("Paper — Flagged Report (${flaggedPages.size} page(s), ${flaggedItems.size} chapter(s))")
            if (flaggedPages.isNotEmpty()) {
                appendLine()
                appendLine("# Flagged Pages (${flaggedPages.size})")
                pageGroups.forEach { g ->
                    appendLine()
                    appendLine("## ${g.groupTitle}")
                    g.pages.forEach { p ->
                        val ch = p.chapterTitle?.let { "$it · " }.orEmpty()
                        val path = p.sourcePath?.let { " ($it)" }.orEmpty()
                        appendLine("- $ch${p.pageLocationLabel}$path — ${p.fullReasonLabel}")
                    }
                }
            }
            if (flaggedItems.isNotEmpty()) {
                appendLine()
                appendLine("# Flagged Chapters (${flaggedItems.size})")
                chapterGroups.forEach { g ->
                    appendLine()
                    appendLine("## ${g.groupTitle}")
                    g.items.forEach { item ->
                        val reason = item.flagReason ?: "Issue reported"
                        appendLine("- ${item.displayChapterLabel} (${item.relPath}) — $reason")
                    }
                }
            }
        }
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Flagged Report", text))
        scope.launch {
            snackbarHostState.showSnackbar("Copied ${flaggedPages.size} page(s) & ${flaggedItems.size} chapter(s) to clipboard.")
        }
    }

    Box(modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage)) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PaperColors.Chrome)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = PaperColors.Ink)
                }
                Text(
                    text = "Flagged Items",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    color = PaperColors.Ink,
                    modifier = Modifier.weight(1f)
                )
                if (activeTab == 1) {
                    IconButton(
                        onClick = {
                            scope.launch {
                                val pushed = container.catalogRepository.syncPendingAndSharedFlags()
                                snackbarHostState.showSnackbar(
                                    if (pushed > 0) "Synced $pushed flag update(s) with server."
                                    else "Flags checked against server."
                                )
                            }
                        }
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = "Sync flags with server", tint = PaperColors.Ink)
                    }
                }
                if (hasAnyFlagged) {
                    IconButton(onClick = { shareExcelWorkbook() }) {
                        Icon(Icons.Default.Share, contentDescription = "Share Excel (.xlsx)", tint = PaperColors.Ink)
                    }
                    IconButton(onClick = { copyChecklist() }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy flagged list", tint = PaperColors.Ink)
                    }
                }
            }
            PaperHairlineDivider(thickness = 1.5.dp)

            // Tab switcher: Flagged Pages vs Flagged Chapters
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PaperColors.CoverPaper)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(
                    "Pages (${flaggedPages.size})" to 0,
                    "Chapters (${flaggedItems.size})" to 1
                ).forEach { (label, tabIdx) ->
                    val selected = activeTab == tabIdx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(if (selected) PaperColors.Ink else PaperColors.ReadingPage)
                            .border(1.dp, if (selected) PaperColors.Ink else PaperColors.QuietText)
                            .clickable { activeTab = tabIdx }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = if (selected) PaperColors.CoverPaper else PaperColors.Ink
                        )
                    }
                }
            }
            PaperHairlineDivider()

            // Summary & Excel Export action bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PaperColors.CoverPaper)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (activeTab == 0) {
                            "${flaggedPages.size} flagged page(s)"
                        } else {
                            "${flaggedItems.size} flagged chapter(s)"
                        },
                        fontFamily = PaperFonts.Literary,
                        fontSize = 14.sp,
                        color = PaperColors.Ink
                    )
                    if (activeTab == 1 && pendingCount > 0) {
                        Text(
                            text = "$pendingCount pending server sync",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp,
                            color = PaperColors.Rust
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .background(if (hasAnyFlagged) PaperColors.AccentTeal else PaperColors.SegmentBackground)
                        .border(1.dp, if (hasAnyFlagged) PaperColors.Ink else PaperColors.QuietText)
                        .clickable(enabled = hasAnyFlagged) {
                            createExcelLauncher.launch(FlaggedExcelExporter.defaultFileName())
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.TableChart,
                        contentDescription = null,
                        tint = if (hasAnyFlagged) PaperColors.CoverPaper else PaperColors.QuietText,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Export Excel (.xlsx)",
                        fontFamily = PaperFonts.UiSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        color = if (hasAnyFlagged) PaperColors.CoverPaper else PaperColors.QuietText
                    )
                }
            }
            PaperHairlineDivider()

            if (activeTab == 0) {
                if (flaggedPages.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "No Flagged Pages",
                                fontFamily = PaperFonts.Literary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 20.sp,
                                color = PaperColors.Ink
                            )
                            Text(
                                text = "Tap the flag icon in any reader to mark pages that don't belong to the chapter (such as translation credits or Discord promos). Flagged pages are hidden automatically and can be exported to an Excel (.xlsx) spreadsheet here.",
                                fontFamily = PaperFonts.UiSans,
                                fontSize = 13.sp,
                                color = PaperColors.QuietText,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        pageGroups.forEach { group ->
                            item(key = "fp_hdr_${group.groupTitle}") {
                                SettingsSectionHeader(group.groupTitle.uppercase())
                                PaperHairlineDivider()
                            }
                            items(group.pages, key = { it.id }) { page ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            val target = FlaggedPageRepository.resolveOpenTarget(
                                                flagged = page,
                                                localChapters = allChapters,
                                                serverItems = allServerItems,
                                                serverReachable = serverReachable
                                            )
                                            if (target is OpenTarget.Unavailable) {
                                                val msg = if (target.isNotConnected) {
                                                    "$NOT_CONNECTED_TO_SERVER_MESSAGE — ${page.chapterTitle ?: page.seriesTitle} isn't downloaded on this device."
                                                } else {
                                                    target.reason
                                                }
                                                scope.launch { snackbarHostState.showSnackbar(msg) }
                                            } else {
                                                onOpenTarget(target)
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 64.dp)
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    text = page.chapterTitle?.takeIf { it.isNotBlank() } ?: page.seriesTitle,
                                                    fontFamily = PaperFonts.Literary,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 15.sp,
                                                    color = PaperColors.Ink,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                PaperFlaggedTag(label = page.shortPageLabel.uppercase())
                                            }
                                            Text(
                                                text = "${page.pageLocationLabel} · ${page.mediaType} · ${dateFmt.format(Date(page.flaggedAtEpochMillis))}",
                                                fontFamily = PaperFonts.UiSans,
                                                fontSize = 11.sp,
                                                color = PaperColors.QuietText
                                            )
                                            Text(
                                                text = page.fullReasonLabel,
                                                fontFamily = PaperFonts.UiSans,
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 13.sp,
                                                color = PaperColors.Rust
                                            )
                                            if (!page.sourcePath.isNullOrBlank()) {
                                                Text(
                                                    text = page.sourcePath,
                                                    fontFamily = PaperFonts.Monospace,
                                                    fontSize = 11.sp,
                                                    color = PaperColors.QuietText,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                scope.launch {
                                                    container.flaggedPages.unflagPageNow(page.id)
                                                    snackbarHostState.showSnackbar(
                                                        "Removed flag & restored ${page.shortPageLabel}."
                                                    )
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircleOutline,
                                                contentDescription = "Unflag & restore page",
                                                tint = PaperColors.AccentTeal
                                            )
                                        }
                                    }
                                    PaperDashedDivider(modifier = Modifier.padding(horizontal = 16.dp))
                                }
                            }
                        }
                        item { Spacer(Modifier.height(24.dp)) }
                    }
                }
            } else {
                if (flaggedItems.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "No Flagged Chapters",
                                fontFamily = PaperFonts.Literary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 20.sp,
                                color = PaperColors.Ink
                            )
                            Text(
                                text = "Tap the flag icon inside any server reader (and switch to Flag Chapter) or long-press a chapter in Contents to mark a bad chapter.",
                                fontFamily = PaperFonts.UiSans,
                                fontSize = 13.sp,
                                color = PaperColors.QuietText,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        chapterGroups.forEach { group ->
                            item(key = "fg_hdr_${group.groupTitle}") {
                                SettingsSectionHeader(group.groupTitle.uppercase())
                                PaperHairlineDivider()
                            }
                            items(group.items, key = { it.id }) { item ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            val target = resolveServerItemOpenTarget(
                                                item,
                                                downloadedByRemoteId[item.id],
                                                serverReachable
                                            )
                                            if (target is OpenTarget.Unavailable) {
                                                val msg = if (target.isNotConnected) {
                                                    "$NOT_CONNECTED_TO_SERVER_MESSAGE — ${item.displayChapterLabel} isn't downloaded on this device."
                                                } else {
                                                    target.reason
                                                }
                                                scope.launch { snackbarHostState.showSnackbar(msg) }
                                            } else {
                                                onOpenTarget(target)
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 64.dp)
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    text = item.displayChapterLabel,
                                                    fontFamily = PaperFonts.Literary,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 15.sp,
                                                    color = PaperColors.Ink
                                                )
                                                PaperFlaggedTag(
                                                    label = if (item.flagPendingSync) "PENDING SYNC" else "FLAGGED"
                                                )
                                            }
                                            if (!item.flagReason.isNullOrBlank()) {
                                                Text(
                                                    text = item.flagReason,
                                                    fontFamily = PaperFonts.UiSans,
                                                    fontWeight = FontWeight.Medium,
                                                    fontSize = 13.sp,
                                                    color = PaperColors.Rust
                                                )
                                            }
                                            Text(
                                                text = item.relPath,
                                                fontFamily = PaperFonts.Monospace,
                                                fontSize = 11.sp,
                                                color = PaperColors.QuietText,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                scope.launch {
                                                    container.catalogRepository.clearItemFlag(item.id)
                                                    snackbarHostState.showSnackbar("Cleared flag for ${item.displayChapterLabel}.")
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircleOutline,
                                                contentDescription = "Mark fixed / clear flag",
                                                tint = PaperColors.AccentTeal
                                            )
                                        }
                                    }
                                    PaperDashedDivider(modifier = Modifier.padding(horizontal = 16.dp))
                                }
                            }
                        }
                        item { Spacer(Modifier.height(24.dp)) }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}
