package com.paper.reader.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shown on the launch after a crash: the saved error, to copy and send. [onCopy] and [onDismiss]
 * both close it; the report is then forgotten.
 */
@Composable
fun CrashReportDialog(report: String, onCopy: () -> Unit, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PaperColors.CoverPaper,
        title = {
            Text(
                text = "Paper closed unexpectedly",
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                color = PaperColors.Ink
            )
        },
        text = {
            Column {
                Text(
                    text = "Copy this report and send it along so the problem can be fixed.",
                    fontFamily = PaperFonts.Literary,
                    color = PaperColors.Ink
                )
                SelectionContainer(
                    Modifier
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = report,
                        fontFamily = PaperFonts.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        color = PaperColors.QuietText
                    )
                }
            }
        },
        confirmButton = {
            PaperTextButton(onClick = {
                clipboard.setText(AnnotatedString(report))
                onCopy()
            },
                tone = ButtonTone.PRIMARY
            ) { Text("Copy report", color = PaperColors.CoverPaper) }
        },
        dismissButton = {
            PaperTextButton(onClick = onDismiss) { Text("Dismiss", color = PaperColors.Ink) }
        }
    )
}
