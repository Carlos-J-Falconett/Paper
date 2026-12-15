package com.paper.reader.feature.settings

import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.PaperTextButton
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.AppContainer
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.formatByteSize
import com.paper.reader.core.ui.ConfirmTypedDeleteDialog
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperDashedDivider
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import kotlinx.coroutines.launch

/**
 * Manage Downloads screen (01-product-and-features.md §9):
 * - Shows ONLY server-derived downloaded chapters.
 * - Groups by local series title, with Standalone fallback.
 * - Displays each file size and total space used.
 * - Delete individual download or Remove All with confirmation (preserving reading position).
 */
@Composable
fun ManageDownloadsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val allSeries by container.libraryRepository.seriesFlow.collectAsState()
    val allChapters by container.libraryRepository.chaptersFlow.collectAsState()

    val seriesById = remember(allSeries) { allSeries.associateBy { it.localId } }
    val downloaded = remember(allChapters) {
        allChapters.filter { it.isServerDownload }
    }

    data class DownloadRow(val chapter: ChapterModel, val bytes: Long)
    data class DownloadGroup(val title: String, val rows: List<DownloadRow>)

    val groups = remember(downloaded, seriesById) {
        downloaded
            .map { ch -> DownloadRow(ch, container.bookStorage.fileSizeBytes(ch)) }
            .groupBy { row ->
                row.chapter.seriesLocalId?.let { seriesById[it]?.title } ?: "Standalone"
            }
            .entries
            .sortedWith { a, b ->
                when {
                    a.key == "Standalone" && b.key != "Standalone" -> 1
                    b.key == "Standalone" && a.key != "Standalone" -> -1
                    else -> NaturalOrder.compareStrings(a.key, b.key)
                }
            }
            .map { (title, list) ->
                DownloadGroup(title, list.sortedBy { it.chapter.sortOrder })
            }
    }

    val totalBytes = remember(groups) { groups.sumOf { g -> g.rows.sumOf { it.bytes } } }
    var showRemoveAllConfirm by remember { mutableStateOf(false) }
    var pendingDeleteRow by remember { mutableStateOf<DownloadRow?>(null) }

    Column(modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage)) {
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
                text = "Manage Downloads",
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp,
                color = PaperColors.Ink,
                modifier = Modifier.weight(1f)
            )
            if (downloaded.isNotEmpty()) {
                PaperTextButton(onClick = { showRemoveAllConfirm = true }, tone = ButtonTone.DANGER) {
                    Text("Remove All", color = PaperColors.Rust, fontFamily = PaperFonts.UiSans)
                }
            }
        }
        PaperHairlineDivider(thickness = 1.5.dp)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PaperColors.CoverPaper)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "${downloaded.size} downloaded item(s)",
                fontFamily = PaperFonts.Literary,
                fontSize = 14.sp,
                color = PaperColors.Ink
            )
            Text(
                text = "Total: ${formatByteSize(totalBytes)}",
                fontFamily = PaperFonts.UiSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = PaperColors.Ink
            )
        }
        PaperHairlineDivider()

        if (downloaded.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No server downloads stored on this device.",
                    fontFamily = PaperFonts.UiSans,
                    color = PaperColors.QuietText
                )
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                groups.forEach { group ->
                    item(key = "hdr:${group.title}") {
                        SettingsSectionHeader(group.title.uppercase())
                        PaperHairlineDivider()
                    }
                    items(group.rows, key = { it.chapter.id }) { row ->
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 56.dp)
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = row.chapter.title,
                                        fontFamily = PaperFonts.Literary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        color = PaperColors.Ink,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${row.chapter.kind.wireName.uppercase()} · ${formatByteSize(row.bytes)}",
                                        fontFamily = PaperFonts.UiSans,
                                        fontSize = 12.sp,
                                        color = PaperColors.QuietText
                                    )
                                }
                                IconButton(
                                    onClick = { pendingDeleteRow = row }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Remove download ${row.chapter.title}",
                                        tint = PaperColors.Rust
                                    )
                                }
                            }
                            PaperDashedDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        }
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }

    pendingDeleteRow?.let { row ->
        val sizeDetail = if (row.bytes > 0L) " (${formatByteSize(row.bytes)})" else ""
        ConfirmTypedDeleteDialog(
            title = "Delete Local Copy?",
            message = "Delete the downloaded copy of \"${row.chapter.title}\"$sizeDetail from this device? Your reading progress will be preserved for online streaming.",
            confirmLabel = "Delete Local Copy",
            safetyNote = "This removes the downloaded file from your device. Type \"delete\" below to confirm.",
            onConfirm = {
                val id = row.chapter.id
                pendingDeleteRow = null
                scope.launch { container.downloadRepository.removeDownload(id) }
            },
            onDismiss = { pendingDeleteRow = null }
        )
    }

    if (showRemoveAllConfirm) {
        ConfirmTypedDeleteDialog(
            title = "Remove All Downloads?",
            message = "Remove all ${downloaded.size} downloaded files (${formatByteSize(totalBytes)})? Your reading progress will be preserved for online streaming.",
            confirmLabel = "Remove All",
            safetyNote = "This deletes every downloaded server copy on this device. Type \"delete\" below to confirm.",
            onConfirm = {
                showRemoveAllConfirm = false
                scope.launch { container.downloadRepository.removeAllDownloads() }
            },
            onDismiss = { showRemoveAllConfirm = false }
        )
    }
}
