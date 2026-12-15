package com.paper.reader.feature.shelf

import com.paper.reader.core.ui.PaperBusyStatus
import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.PaperTextButton
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import com.paper.reader.core.convert.ConversionRepository
import com.paper.reader.core.convert.book.PdfToEpubConverter
import com.paper.reader.core.storage.ImportProgress
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperThinProgressLine

/**
 * Shown on an empty shelf: the library works from files on the phone, with or without a server.
 */
@Composable
fun EmptyLibraryCard(
    onAddFiles: () -> Unit,
    onAddFolder: () -> Unit,
    onConnectServer: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(12.dp)
            .background(PaperColors.CoverPaper)
            .border(1.dp, PaperColors.Ink)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Start your library on this phone",
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 18.sp,
            color = PaperColors.Ink
        )
        Text(
            text = "Add EPUB, PDF and text books, CBZ comics, or folders of manga pages. " +
                "Everything is copied into Paper, so it stays readable offline. " +
                "A folder of chapters becomes a series.",
            fontFamily = PaperFonts.UiSans,
            fontSize = 13.sp,
            color = PaperColors.QuietText
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onAddFiles,
                colors = ButtonDefaults.buttonColors(containerColor = PaperColors.Ink, contentColor = PaperColors.CoverPaper),
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add Files", fontFamily = PaperFonts.Literary, fontSize = 13.sp)
            }
            OutlinedButton(
                onClick = onAddFolder,
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
            ) {
                Icon(Icons.Default.Folder, contentDescription = null, tint = PaperColors.Ink, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add Folder", fontFamily = PaperFonts.Literary, fontSize = 13.sp, color = PaperColors.Ink)
            }
        }
        PaperTextButton(onClick = onConnectServer, modifier = Modifier.align(Alignment.End)) {
            Text("Or connect a media server", color = PaperColors.Ink, fontSize = 13.sp)
        }
    }
}

@Composable
fun ConversionProgressLine(job: ConversionRepository.Job, modifier: Modifier = Modifier) {
    val running = job.state as? ConversionRepository.State.Running
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PaperBusyStatus(
            text = when (running?.stage) {
                null -> "Converting \"${job.title}\" to EPUB…"
                PdfToEpubConverter.Stage.READING -> "Converting \"${job.title}\" to EPUB… page ${running.done + 1} of ${running.total}"
                PdfToEpubConverter.Stage.RECOGNIZING -> "Reading scanned pages of \"${job.title}\"… ${running.done + 1} of ${running.total}"
                PdfToEpubConverter.Stage.WRITING -> "Writing \"${job.title}\" EPUB…"
            }
        )
        PaperThinProgressLine(progress = running?.fraction ?: 0f)
    }
}

@Composable
fun ImportProgressLine(progress: ImportProgress, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PaperBusyStatus(
            text = if (progress.totalFiles == 0) "Reading folder…"
            else "Adding to library… ${progress.copiedFiles} of ${progress.totalFiles} files"
        )
        PaperThinProgressLine(
            progress = if (progress.totalFiles == 0) 0f else progress.copiedFiles.toFloat() / progress.totalFiles
        )
    }
}
