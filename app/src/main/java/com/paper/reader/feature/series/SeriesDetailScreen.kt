package com.paper.reader.feature.series

import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.PaperTextButton
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.AppContainer
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.storage.ImportResult
import com.paper.reader.core.ui.ConfirmTypedDeleteDialog
import com.paper.reader.core.ui.PaperBookCover
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperDashedDivider
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import kotlinx.coroutines.launch

/**
 * Local series management screen (01-product-and-features.md §3.2):
 * - Import directly into series
 * - Add standalone local books into series
 * - Reorder books contiguously (disabled for remote server series)
 * - Rename series or individual book
 * - Remove a book from series without deleting it
 * - Delete a book (and stored files) or delete entire series with confirmation
 */
@Composable
fun SeriesDetailScreen(
    seriesLocalId: String,
    container: AppContainer,
    onBack: () -> Unit,
    onOpenTarget: (OpenTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val allSeries by container.libraryRepository.seriesFlow.collectAsState()
    val allChapters by container.libraryRepository.chaptersFlow.collectAsState()

    val series = remember(allSeries, seriesLocalId) { allSeries.firstOrNull { it.localId == seriesLocalId } }
    val chapters = remember(allChapters, seriesLocalId) {
        allChapters.filter { it.seriesLocalId == seriesLocalId }.sortedBy { it.sortOrder }
    }
    val standaloneLocalBooks = remember(allChapters) {
        allChapters.filter { it.seriesLocalId == null && !it.isServerDownload }
    }

    val isRemoteSeries = series?.isRemoteShell == true

    var showAddExistingDialog by remember { mutableStateOf(false) }
    var showRenameSeriesDialog by remember { mutableStateOf(false) }
    var renameSeriesText by remember { mutableStateOf("") }
    var renameChapter by remember { mutableStateOf<ChapterModel?>(null) }
    var renameChapterText by remember { mutableStateOf("") }
    var deleteChapter by remember { mutableStateOf<ChapterModel?>(null) }
    var showDeleteSeriesConfirm by remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            scope.launch {
                when (val result = container.libraryRepository.importFiles(uris, targetSeriesLocalId = seriesLocalId)) {
                    is ImportResult.Success -> snackbarHostState.showSnackbar("Added ${result.chapters.size} item(s) to series.")
                    is ImportResult.Failure -> snackbarHostState.showSnackbar(result.message)
                }
            }
        }
    }

    fun moveItem(fromIndex: Int, toIndex: Int) {
        if (isRemoteSeries || fromIndex !in chapters.indices || toIndex !in chapters.indices) return
        val mutable = chapters.map { it.id }.toMutableList()
        val id = mutable.removeAt(fromIndex)
        mutable.add(toIndex, id)
        scope.launch {
            container.libraryRepository.reorderSeriesChapters(seriesLocalId, mutable)
        }
    }

    Box(modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage)) {
        Column(modifier = Modifier.fillMaxSize()) {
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
                    text = series?.title ?: "Series",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    color = PaperColors.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (!isRemoteSeries && series != null) {
                    IconButton(
                        onClick = {
                            renameSeriesText = series.title
                            showRenameSeriesDialog = true
                        }
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = "Rename series", tint = PaperColors.Ink)
                    }
                    IconButton(onClick = { showDeleteSeriesConfirm = true }) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete series", tint = PaperColors.Rust)
                    }
                }
            }
            PaperHairlineDivider(thickness = 1.5.dp)

            if (!isRemoteSeries) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { importLauncher.launch(arrayOf("*/*")) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PaperColors.Ink,
                            contentColor = PaperColors.CoverPaper
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import into Series", fontFamily = PaperFonts.Literary, fontSize = 13.sp, color = PaperColors.CoverPaper)
                    }
                    OutlinedButton(
                        onClick = { showAddExistingDialog = true },
                        enabled = standaloneLocalBooks.isNotEmpty(),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            "Add Existing",
                            fontFamily = PaperFonts.Literary,
                            fontSize = 13.sp,
                            color = if (standaloneLocalBooks.isNotEmpty()) PaperColors.Ink else PaperColors.QuietText
                        )
                    }
                }
                PaperHairlineDivider()
            } else {
                Text(
                    text = "Order is defined by the media server and cannot be manually reordered.",
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 12.sp,
                    color = PaperColors.QuietText,
                    modifier = Modifier.padding(12.dp)
                )
                PaperHairlineDivider()
            }

            if (chapters.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No books in this series yet. Import files or add existing standalone books above.",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 14.sp,
                        color = PaperColors.QuietText
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(chapters, key = { _, ch -> ch.id }) { index, chapter ->
                        val rowStepPx = with(LocalDensity.current) { 56.dp.toPx() }
                        var dragAccumPx by remember(chapter.id, index) { mutableFloatStateOf(0f) }

                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 60.dp)
                                    .clickable { onOpenTarget(OpenTarget.LocalChapter(chapter.id)) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (!isRemoteSeries) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .pointerInput(chapter.id, index, chapters.size) {
                                                detectVerticalDragGestures(
                                                    onDragStart = { dragAccumPx = 0f },
                                                    onDragCancel = { dragAccumPx = 0f },
                                                    onDragEnd = { dragAccumPx = 0f },
                                                    onVerticalDrag = { change, dragAmount ->
                                                        change.consume()
                                                        dragAccumPx += dragAmount
                                                        if (dragAccumPx >= rowStepPx && index < chapters.lastIndex) {
                                                            dragAccumPx = 0f
                                                            moveItem(index, index + 1)
                                                        } else if (dragAccumPx <= -rowStepPx && index > 0) {
                                                            dragAccumPx = 0f
                                                            moveItem(index, index - 1)
                                                        }
                                                    }
                                                )
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DragHandle,
                                            contentDescription = "Drag to reorder ${chapter.title}",
                                            tint = PaperColors.QuietText
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .background(PaperColors.CoverPaper)
                                        .border(1.dp, PaperColors.Ink),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${index + 1}",
                                        fontFamily = PaperFonts.Literary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp,
                                        color = PaperColors.Ink
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                PaperBookCover(
                                    title = series?.title ?: chapter.title,
                                    author = null,
                                    isManga = true,
                                    coverSource = CoverSource.LocalChapter(chapter.id),
                                    coverRepository = container.coverRepository,
                                    compact = true,
                                    modifier = Modifier.size(width = 32.dp, height = 48.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = chapter.title,
                                        fontFamily = PaperFonts.Literary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp,
                                        color = PaperColors.Ink,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = chapter.kind.wireName.uppercase() +
                                            if (chapter.pageCount > 0) " · ${chapter.pageCount} pages" else "",
                                        fontFamily = PaperFonts.UiSans,
                                        fontSize = 12.sp,
                                        color = PaperColors.QuietText
                                    )
                                }

                                if (!isRemoteSeries) {
                                    IconButton(
                                        onClick = { moveItem(index, index - 1) },
                                        enabled = index > 0
                                    ) {
                                        Icon(
                                            Icons.Default.ArrowUpward,
                                            contentDescription = "Move up",
                                            tint = if (index > 0) PaperColors.Ink else PaperColors.SegmentBackground
                                        )
                                    }
                                    IconButton(
                                        onClick = { moveItem(index, index + 1) },
                                        enabled = index < chapters.lastIndex
                                    ) {
                                        Icon(
                                            Icons.Default.ArrowDownward,
                                            contentDescription = "Move down",
                                            tint = if (index < chapters.lastIndex) PaperColors.Ink else PaperColors.SegmentBackground
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            renameChapter = chapter
                                            renameChapterText = chapter.title
                                        }
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = "Rename book", tint = PaperColors.Ink)
                                    }
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                container.libraryRepository.removeChapterFromSeries(chapter.id)
                                                snackbarHostState.showSnackbar("Moved \"${chapter.title}\" to standalone.")
                                            }
                                        }
                                    ) {
                                        Icon(
                                            Icons.Default.LinkOff,
                                            contentDescription = "Remove from series",
                                            tint = PaperColors.QuietText
                                        )
                                    }
                                    IconButton(onClick = { deleteChapter = chapter }) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "Delete book",
                                            tint = PaperColors.Rust
                                        )
                                    }
                                }
                            }
                            PaperDashedDivider(modifier = Modifier.padding(horizontal = 12.dp))
                        }
                    }
                    item { Spacer(Modifier.height(20.dp)) }
                }
            }
        }

        // Add existing standalone books dialog
        if (showAddExistingDialog) {
            AlertDialog(
                onDismissRequest = { showAddExistingDialog = false },
                containerColor = PaperColors.CoverPaper,
                title = { Text("Add Standalone Book", fontFamily = PaperFonts.Literary) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        standaloneLocalBooks.forEach { book ->
                            PaperTextButton(
                                onClick = {
                                    showAddExistingDialog = false
                                    scope.launch {
                                        container.libraryRepository.moveChapterToSeries(book.id, seriesLocalId)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(book.title, color = PaperColors.Ink, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                },
                confirmButton = {
                    PaperTextButton(onClick = { showAddExistingDialog = false }) {
                        Text("Close", color = PaperColors.QuietText)
                    }
                }
            )
        }

        if (showRenameSeriesDialog) {
            AlertDialog(
                onDismissRequest = { showRenameSeriesDialog = false },
                containerColor = PaperColors.CoverPaper,
                title = { Text("Rename Series", fontFamily = PaperFonts.Literary) },
                text = {
                    OutlinedTextField(
                        value = renameSeriesText,
                        onValueChange = { renameSeriesText = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    PaperTextButton(
                        onClick = {
                            val t = renameSeriesText.trim()
                            showRenameSeriesDialog = false
                            if (t.isNotEmpty()) {
                                scope.launch { container.libraryRepository.renameSeries(seriesLocalId, t) }
                            }
                        },
                        tone = ButtonTone.PRIMARY
                    ) { Text("Save", color = PaperColors.CoverPaper) }
                },
                dismissButton = {
                    PaperTextButton(onClick = { showRenameSeriesDialog = false }) { Text("Cancel") }
                }
            )
        }

        renameChapter?.let { ch ->
            AlertDialog(
                onDismissRequest = { renameChapter = null },
                containerColor = PaperColors.CoverPaper,
                title = { Text("Rename Book", fontFamily = PaperFonts.Literary) },
                text = {
                    OutlinedTextField(
                        value = renameChapterText,
                        onValueChange = { renameChapterText = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    PaperTextButton(
                        onClick = {
                            val t = renameChapterText.trim()
                            renameChapter = null
                            if (t.isNotEmpty()) {
                                scope.launch { container.libraryRepository.renameChapter(ch.id, t) }
                            }
                        },
                        tone = ButtonTone.PRIMARY
                    ) { Text("Save", color = PaperColors.CoverPaper) }
                },
                dismissButton = {
                    PaperTextButton(onClick = { renameChapter = null }) { Text("Cancel") }
                }
            )
        }

        deleteChapter?.let { ch ->
            ConfirmTypedDeleteDialog(
                title = "Delete Book?",
                message = "Delete \"${ch.title}\" and its stored files permanently from this device?",
                confirmLabel = "Delete",
                safetyNote = "Permanent deletion: this local file cannot be recovered after deletion. Type \"delete\" below to confirm.",
                onConfirm = {
                    deleteChapter = null
                    scope.launch { container.libraryRepository.deleteLocalChapter(ch.id) }
                },
                onDismiss = { deleteChapter = null }
            )
        }

        if (showDeleteSeriesConfirm) {
            ConfirmTypedDeleteDialog(
                title = "Delete Series?",
                message = "This permanently deletes \"${series?.title ?: "this series"}\" and all ${chapters.size} book(s) inside it from this device.",
                confirmLabel = "Delete Series",
                safetyNote = "Permanent deletion: all local files in this series will be erased. Type \"delete\" below to confirm.",
                onConfirm = {
                    showDeleteSeriesConfirm = false
                    scope.launch {
                        container.libraryRepository.deleteLocalSeriesWithChapters(seriesLocalId)
                        onBack()
                    }
                },
                onDismiss = { showDeleteSeriesConfirm = false }
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}
