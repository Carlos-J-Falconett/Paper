package com.paper.reader.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.domain.FlaggedPage
import com.paper.reader.core.domain.FlaggedPageRepository

val DEFAULT_FLAG_REASONS = listOf(
    "Missing pages",
    "Wrong chapter",
    "Blurry / low quality",
    "Corrupt / won't load",
    "Pages out of order",
    "Wrong language"
)

/**
 * Shared e-ink dialog for flagging a wrong/broken chapter and sending the flag to the media server.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlagChapterDialog(
    chapterTitle: String,
    isAlreadyFlagged: Boolean,
    existingReason: String?,
    currentPageHint: Int? = null,
    onDismiss: () -> Unit,
    onSubmitFlag: (reason: String, note: String?) -> Unit,
    onClearFlag: () -> Unit
) {
    var selectedReason by remember {
        mutableStateOf(
            DEFAULT_FLAG_REASONS.firstOrNull { existingReason?.startsWith(it, ignoreCase = true) == true }
                ?: DEFAULT_FLAG_REASONS.first()
        )
    }
    var note by remember {
        mutableStateOf(
            if (isAlreadyFlagged && !existingReason.isNullOrBlank()) {
                existingReason.substringAfter(" — ", "")
            } else {
                ""
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PaperColors.CoverPaper,
        title = {
            Text(
                text = if (isAlreadyFlagged) "Chapter Flagged" else "Flag Chapter Issue",
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                color = PaperColors.Ink
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = chapterTitle,
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    color = PaperColors.Ink
                )
                Text(
                    text = "Flagging sends this report to the server so everyone sees the chapter has an issue and it can be replaced.",
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 12.sp,
                    color = PaperColors.QuietText
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DEFAULT_FLAG_REASONS.forEach { reason ->
                        val selected = selectedReason == reason
                        Box(
                            modifier = Modifier
                                .background(if (selected) PaperColors.Rust else PaperColors.ReadingPage)
                                .border(1.dp, if (selected) PaperColors.Ink else PaperColors.QuietText)
                                .clickable { selectedReason = reason }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = reason,
                                fontFamily = PaperFonts.UiSans,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                fontSize = 12.sp,
                                color = if (selected) PaperColors.CoverPaper else PaperColors.Ink
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Details (optional)") },
                    placeholder = {
                        Text(
                            if (currentPageHint != null && currentPageHint > 0) "e.g. Issue starts at page $currentPageHint"
                            else "e.g. Pages 5–9 are blank or wrong series",
                            fontSize = 12.sp
                        )
                    },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            PaperTextButton(
                onClick = { onSubmitFlag(selectedReason, note.trim().ifBlank { null }) },
                tone = ButtonTone.DANGER
            ) {
                Text(
                    text = if (isAlreadyFlagged) "Update Flag" else "Send Flag",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    color = PaperColors.Rust
                )
            }
        },
        dismissButton = {
            if (isAlreadyFlagged) {
                PaperTextButton(onClick = onClearFlag, tone = ButtonTone.PRIMARY) {
                    Text("Clear Flag", color = PaperColors.CoverPaper)
                }
            } else {
                PaperTextButton(onClick = onDismiss) {
                    Text("Cancel", color = PaperColors.QuietText)
                }
            }
        }
    )
}

/**
 * Compact Rust badge displayed on flagged chapters/items across Contents, Shelf, and Server Browser.
 */
@Composable
fun PaperFlaggedTag(
    label: String = "FLAGGED",
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(PaperColors.Rust)
            .border(0.75.dp, PaperColors.Ink)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = label,
            fontFamily = PaperFonts.UiSans,
            fontWeight = FontWeight.Bold,
            fontSize = 9.sp,
            letterSpacing = 0.8.sp,
            color = PaperColors.CoverPaper
        )
    }
}

/**
 * Reader flag dialog allowing the user to flag individual page(s) that do not belong to the
 * chapter (hiding them and logging them for Excel export), and—when reading a server-backed
 * item—optionally switch to flagging the whole chapter issue.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReaderFlagDialog(
    itemTitle: String,
    visiblePageIndices: List<Int>,
    totalPages: Int,
    isEpub: Boolean,
    epubSubPage: Int,
    epubSubPageCount: Int,
    existingFlaggedPages: List<FlaggedPage>,
    canFlagWholeChapter: Boolean,
    isChapterAlreadyFlagged: Boolean,
    existingChapterReason: String?,
    onDismiss: () -> Unit,
    onFlagPages: (pageIndices: List<Int>, reason: String, note: String?) -> Unit,
    onUnflagPage: (FlaggedPage) -> Unit,
    onSubmitChapterFlag: (reason: String, note: String?) -> Unit,
    onClearChapterFlag: () -> Unit
) {
    // 0 = Flag Page(s), 1 = Flag Whole Chapter
    var mode by remember { mutableStateOf(0) }

    val candidatePages = remember(visiblePageIndices) {
        visiblePageIndices.distinct().sorted().ifEmpty { listOf(0) }
    }
    var selectedPages by remember(candidatePages) {
        mutableStateOf(setOf(candidatePages.first()))
    }
    var selectedPageReason by remember {
        mutableStateOf(FlaggedPageRepository.DEFAULT_PAGE_FLAG_REASONS.first())
    }
    var pageNote by remember { mutableStateOf("") }

    var selectedChapterReason by remember {
        mutableStateOf(
            DEFAULT_FLAG_REASONS.firstOrNull { existingChapterReason?.startsWith(it, ignoreCase = true) == true }
                ?: DEFAULT_FLAG_REASONS.first()
        )
    }
    var chapterNote by remember {
        mutableStateOf(
            if (isChapterAlreadyFlagged && !existingChapterReason.isNullOrBlank()) {
                existingChapterReason.substringAfter(" — ", "")
            } else {
                ""
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PaperColors.CoverPaper,
        title = {
            Text(
                text = if (mode == 0) "Flag Non-Chapter Page"
                else if (isChapterAlreadyFlagged) "Chapter Flagged"
                else "Flag Chapter Issue",
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                color = PaperColors.Ink
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = itemTitle,
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    color = PaperColors.Ink
                )

                if (canFlagWholeChapter) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, PaperColors.Ink),
                        horizontalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        listOf("Flag Page" to 0, "Flag Chapter" to 1).forEach { (label, idx) ->
                            val active = mode == idx
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(if (active) PaperColors.Ink else PaperColors.ReadingPage)
                                    .clickable { mode = idx }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    fontFamily = PaperFonts.UiSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    color = if (active) PaperColors.CoverPaper else PaperColors.Ink
                                )
                            }
                        }
                    }
                }

                if (mode == 0) {
                    val pageSummary = when {
                        isEpub -> {
                            val ch = candidatePages.first() + 1
                            if (epubSubPageCount > 0) "Chapter $ch · Page ${epubSubPage + 1} of $epubSubPageCount"
                            else "Chapter $ch · Page ${epubSubPage + 1}"
                        }
                        candidatePages.size == 1 -> {
                            val p = candidatePages.first() + 1
                            if (totalPages > 0) "Page $p of $totalPages" else "Page $p"
                        }
                        else -> "Select which visible page(s) do not belong:"
                    }
                    Text(
                        text = pageSummary,
                        fontFamily = PaperFonts.UiSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        color = PaperColors.Ink
                    )

                    if (!isEpub && candidatePages.size > 1) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            candidatePages.forEach { pageIdx ->
                                val picked = pageIdx in selectedPages
                                Box(
                                    modifier = Modifier
                                        .background(if (picked) PaperColors.Rust else PaperColors.ReadingPage)
                                        .border(1.dp, if (picked) PaperColors.Ink else PaperColors.QuietText)
                                        .clickable {
                                            selectedPages = if (picked) {
                                                if (selectedPages.size > 1) selectedPages - pageIdx else selectedPages
                                            } else {
                                                selectedPages + pageIdx
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = if (picked) "✓ Page ${pageIdx + 1}" else "Page ${pageIdx + 1}",
                                        fontFamily = PaperFonts.UiSans,
                                        fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                                        fontSize = 12.sp,
                                        color = if (picked) PaperColors.CoverPaper else PaperColors.Ink
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = if (isEpub) {
                            "Flagged pages are logged so you can review or export them to Excel (.xlsx) in Settings → Flagged."
                        } else {
                            "Flagged pages are immediately hidden from this chapter and logged for Excel (.xlsx) export in Settings → Flagged."
                        },
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 12.sp,
                        color = PaperColors.QuietText
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FlaggedPageRepository.DEFAULT_PAGE_FLAG_REASONS.forEach { reason ->
                            val selected = selectedPageReason == reason
                            Box(
                                modifier = Modifier
                                    .background(if (selected) PaperColors.Rust else PaperColors.ReadingPage)
                                    .border(1.dp, if (selected) PaperColors.Ink else PaperColors.QuietText)
                                    .clickable { selectedPageReason = reason }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = reason,
                                    fontFamily = PaperFonts.UiSans,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 12.sp,
                                    color = if (selected) PaperColors.CoverPaper else PaperColors.Ink
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = pageNote,
                        onValueChange = { pageNote = it },
                        label = { Text("Notes (optional)") },
                        placeholder = { Text("e.g. Scanlation team Discord recruitment banner", fontSize = 12.sp) },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (existingFlaggedPages.isNotEmpty()) {
                        Text(
                            text = "Already flagged in this chapter (${existingFlaggedPages.size}) — tap × to restore:",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp,
                            color = PaperColors.QuietText
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            existingFlaggedPages.forEach { fp ->
                                Row(
                                    modifier = Modifier
                                        .background(PaperColors.ReadingPage)
                                        .border(1.dp, PaperColors.Rust)
                                        .clickable { onUnflagPage(fp) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = fp.shortPageLabel,
                                        fontFamily = PaperFonts.UiSans,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 11.sp,
                                        color = PaperColors.Rust
                                    )
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Restore ${fp.shortPageLabel}",
                                        tint = PaperColors.Rust,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Flagging sends this report to the server so everyone sees the chapter has an issue and it can be replaced.",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 12.sp,
                        color = PaperColors.QuietText
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DEFAULT_FLAG_REASONS.forEach { reason ->
                            val selected = selectedChapterReason == reason
                            Box(
                                modifier = Modifier
                                    .background(if (selected) PaperColors.Rust else PaperColors.ReadingPage)
                                    .border(1.dp, if (selected) PaperColors.Ink else PaperColors.QuietText)
                                    .clickable { selectedChapterReason = reason }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = reason,
                                    fontFamily = PaperFonts.UiSans,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 12.sp,
                                    color = if (selected) PaperColors.CoverPaper else PaperColors.Ink
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = chapterNote,
                        onValueChange = { chapterNote = it },
                        label = { Text("Details (optional)") },
                        placeholder = {
                            Text(
                                "e.g. Issue starts at page ${candidatePages.first() + 1}",
                                fontSize = 12.sp
                            )
                        },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            if (mode == 0) {
                PaperTextButton(
                    onClick = {
                        onFlagPages(
                            selectedPages.sorted(),
                            selectedPageReason,
                            pageNote.trim().ifBlank { null }
                        )
                    },
                    tone = ButtonTone.DANGER
                ) {
                    val label = if (isEpub) {
                        "Flag Page"
                    } else if (selectedPages.size > 1) {
                        "Flag & Hide (${selectedPages.size})"
                    } else {
                        "Flag & Hide Page"
                    }
                    Text(
                        text = label,
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.SemiBold,
                        color = PaperColors.Rust
                    )
                }
            } else {
                PaperTextButton(
                    onClick = { onSubmitChapterFlag(selectedChapterReason, chapterNote.trim().ifBlank { null }) },
                    tone = ButtonTone.DANGER
                ) {
                    Text(
                        text = if (isChapterAlreadyFlagged) "Update Flag" else "Send Flag",
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.SemiBold,
                        color = PaperColors.Rust
                    )
                }
            }
        },
        dismissButton = {
            if (mode == 1 && isChapterAlreadyFlagged) {
                PaperTextButton(onClick = onClearChapterFlag, tone = ButtonTone.PRIMARY) {
                    Text("Clear Flag", color = PaperColors.CoverPaper)
                }
            } else {
                PaperTextButton(onClick = onDismiss) {
                    Text("Cancel", color = PaperColors.QuietText)
                }
            }
        }
    )
}
