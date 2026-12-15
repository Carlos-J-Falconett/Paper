package com.paper.reader.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * How much a button stands out. Every button in Paper has a visible shape (never bare text):
 * - [NEUTRAL]: ink outline on a faint fill, for ordinary actions and Cancel.
 * - [PRIMARY]: filled teal, the one main action of a dialog or screen.
 * - [DANGER]: rust outline, for deleting or removing.
 * - [DANGER_FILLED]: filled rust, when deleting is the dialog's main action.
 */
enum class ButtonTone { NEUTRAL, PRIMARY, DANGER, DANGER_FILLED }

private val PaperButtonShape = RoundedCornerShape(10.dp)

/** The color a tone's outline and text use. */
private fun toneColor(tone: ButtonTone): Color = when (tone) {
    ButtonTone.DANGER, ButtonTone.DANGER_FILLED -> PaperColors.Rust
    ButtonTone.PRIMARY -> PaperColors.AccentTeal
    ButtonTone.NEUTRAL -> PaperColors.Ink
}

/**
 * A button that looks like one, with whatever content the caller puts in it (usually a Text).
 * Drop-in for Material's TextButton: at least 44 dp tall, outlined or filled by [tone]. Callers
 * that color their text should use [PaperColors.CoverPaper] on the filled tones.
 */
@Composable
fun PaperTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: ButtonTone = ButtonTone.NEUTRAL,
    content: @Composable RowScope.() -> Unit
) {
    val padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
    val color = toneColor(tone)
    if (tone == ButtonTone.PRIMARY || tone == ButtonTone.DANGER_FILLED) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = PaperButtonShape,
            contentPadding = padding,
            colors = ButtonDefaults.buttonColors(
                containerColor = color,
                contentColor = PaperColors.CoverPaper,
                // Dimmed in its own color, so a label colored by the caller stays readable.
                disabledContainerColor = color.copy(alpha = 0.4f),
                disabledContentColor = PaperColors.CoverPaper
            ),
            modifier = modifier.heightIn(min = 44.dp),
            content = content
        )
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = PaperButtonShape,
            contentPadding = padding,
            border = BorderStroke(1.5.dp, if (enabled) color.copy(alpha = if (tone == ButtonTone.NEUTRAL) 0.55f else 1f) else PaperColors.QuietText.copy(alpha = 0.35f)),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = color.copy(alpha = 0.06f),
                contentColor = color,
                disabledContentColor = PaperColors.QuietText.copy(alpha = 0.6f)
            ),
            modifier = modifier.heightIn(min = 44.dp),
            content = content
        )
    }
}

/** The book loader inside a busy [PaperTextButton], before its label. */
@Composable
fun PaperButtonBusyBook() {
    PaperBusyBook(size = 26.dp)
    Spacer(Modifier.width(8.dp))
}

/**
 * A [PaperTextButton] with a label and an optional leading icon, at least 48 dp tall. While [busy]
 * the book loader takes the icon's place.
 */
@Composable
fun PaperButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tone: ButtonTone = ButtonTone.NEUTRAL,
    enabled: Boolean = true,
    busy: Boolean = false
) {
    PaperTextButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp), enabled = enabled, tone = tone) {
        if (busy) {
            PaperButtonBusyBook()
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, fontFamily = PaperFonts.UiSans, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1)
    }
}

/**
 * One choice in a menu: a full-width row with an icon and its words, framed so it clearly reads as
 * something to press. [tone] colors it (teal for the main thing to do, rust for removing). While
 * [busy] (its work under way) the book loader takes the icon's place.
 */
@Composable
fun PaperMenuItem(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: ButtonTone = ButtonTone.NEUTRAL,
    enabled: Boolean = true,
    maxLines: Int = 1,
    busy: Boolean = false
) {
    // A busy row can't be pressed again but isn't dimmed: its work is under way.
    val lit = enabled || busy
    val color = if (lit) toneColor(tone) else PaperColors.QuietText
    val fillAlpha = if (!lit || tone == ButtonTone.NEUTRAL) 0.05f else 0.10f
    val borderAlpha = if (!lit || tone == ButtonTone.NEUTRAL) 0.35f else 0.7f
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .alpha(if (lit) 1f else 0.50f)
            .background(color.copy(alpha = fillAlpha), PaperButtonShape)
            .border(1.dp, color.copy(alpha = borderAlpha), PaperButtonShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (busy) {
            PaperBusyBook(size = 26.dp)
        } else {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        }
        Text(
            text,
            fontFamily = PaperFonts.UiSans,
            fontWeight = FontWeight.Medium,
            fontSize = 15.sp,
            color = color,
            maxLines = maxLines
        )
    }
}

/** A small heading over a group of [PaperMenuItem]s. */
@Composable
fun PaperMenuHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 1.5.sp,
        color = PaperColors.QuietText,
        modifier = modifier.padding(top = 6.dp, bottom = 2.dp)
    )
}
