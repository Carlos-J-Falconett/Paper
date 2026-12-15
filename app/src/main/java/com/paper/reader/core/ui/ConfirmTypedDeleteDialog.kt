package com.paper.reader.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Exact word users must type inside [ConfirmTypedDeleteDialog] to unlock deletion. */
const val DELETE_CONFIRMATION_WORD = "delete"

/**
 * Returns true only when [input] matches [DELETE_CONFIRMATION_WORD] (ignoring leading/trailing
 * whitespace and letter case).
 */
fun isDeleteConfirmationMatch(input: String): Boolean =
    input.trim().equals(DELETE_CONFIRMATION_WORD, ignoreCase = true)

/**
 * Safety-gated deletion dialog: displays what will be removed plus a framed Safety Check section
 * requiring the user to type `"delete"` before the final Delete button becomes enabled.
 */
@Composable
fun ConfirmTypedDeleteDialog(
    title: String,
    message: String,
    confirmLabel: String = "Delete",
    safetyNote: String = "To prevent accidental deletion, type \"$DELETE_CONFIRMATION_WORD\" below.",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    var typedText by remember(title, message) { mutableStateOf("") }
    val isConfirmed = isDeleteConfirmationMatch(typedText)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PaperColors.CoverPaper,
        title = {
            Text(
                text = title,
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                color = PaperColors.Ink
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = message,
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 14.sp,
                    color = PaperColors.Ink
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PaperColors.Rust.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                        .border(1.dp, PaperColors.Rust.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = PaperColors.Rust,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "SAFETY CHECK",
                            fontFamily = PaperFonts.Literary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            letterSpacing = 1.4.sp,
                            color = PaperColors.Rust
                        )
                    }
                    Text(
                        text = safetyNote,
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 12.sp,
                        color = PaperColors.Ink
                    )
                    OutlinedTextField(
                        value = typedText,
                        onValueChange = { typedText = it },
                        placeholder = {
                            Text(
                                text = "Type \"$DELETE_CONFIRMATION_WORD\" to confirm",
                                fontFamily = PaperFonts.UiSans
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            imeAction = ImeAction.Done
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    when {
                        isConfirmed -> Text(
                            text = "Confirmed — tap \"$confirmLabel\" to proceed.",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp,
                            color = PaperColors.AccentTeal
                        )
                        typedText.isNotEmpty() -> Text(
                            text = "Type \"$DELETE_CONFIRMATION_WORD\" exactly to unlock deletion.",
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 11.sp,
                            color = PaperColors.Rust
                        )
                    }
                }
            }
        },
        confirmButton = {
            PaperTextButton(
                onClick = { if (isConfirmed) onConfirm() },
                enabled = isConfirmed,
                tone = ButtonTone.DANGER_FILLED
            ) {
                Text(confirmLabel, color = PaperColors.CoverPaper)
            }
        },
        dismissButton = {
            PaperTextButton(onClick = onDismiss) {
                Text("Cancel", color = PaperColors.QuietText)
            }
        }
    )
}
