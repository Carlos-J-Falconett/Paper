package com.paper.reader.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Flat e-ink segmented control with square hairlines.
 */
@Composable
fun <T> PaperSegmentedControl(
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    /** When false, renders greyed out and ignores selections. */
    enabled: Boolean = true,
    /** Optional picture above each label, drawn in the given tint (ink when selected). */
    icon: (@Composable (option: T, tint: Color) -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .alpha(if (enabled) 1f else 0.38f)
            .background(PaperColors.SegmentBackground)
            .border(1.dp, PaperColors.Ink)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .defaultMinSize(minHeight = 40.dp)
                    .background(if (isSelected) PaperColors.SegmentSelected else Color.Transparent)
                    .then(
                        if (isSelected) Modifier.border(1.dp, PaperColors.Ink) else Modifier
                    )
                    .clickable(enabled = enabled, role = Role.Tab) { onSelect(option) }
                    .semantics { this.selected = isSelected },
                contentAlignment = Alignment.Center
            ) {
                val tint = if (isSelected) PaperColors.Ink else PaperColors.QuietText
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = if (icon != null) 6.dp else 0.dp)
                ) {
                    if (icon != null) {
                        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { icon(option, tint) }
                    }
                    Text(
                        text = labelOf(option),
                        fontFamily = PaperFonts.Literary,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        fontSize = if (icon != null) 12.sp else 13.sp,
                        color = tint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 2.dp, vertical = if (icon != null) 2.dp else 6.dp)
                    )
                }
            }
        }
    }
}

/**
 * E-ink framed progress bar (8 dp height, 1.5 dp ink outline).
 * Supports trailing-edge (RTL) fill for right-to-left manga (01-product-and-features.md §6).
 */
@Composable
fun PaperProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 8.dp,
    fillFromTrailing: Boolean = false,
    fillColor: Color = PaperColors.Ink,
    trackColor: Color = PaperColors.CoverPaper
) {
    val clamped = progress.coerceIn(0f, 1f)
    val percent = (clamped * 100f).roundToInt()
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(clamped, 0f..1f)
                contentDescription = "$percent percent read"
            }
    ) {
        drawRect(color = trackColor)
        val fillWidth = size.width * clamped
        if (fillWidth > 0f) {
            val left = if (fillFromTrailing) size.width - fillWidth else 0f
            drawRect(
                color = fillColor,
                topLeft = Offset(left, 0f),
                size = Size(fillWidth, size.height)
            )
        }
        val stroke = 1.5.dp.toPx()
        drawRect(
            color = PaperColors.Ink,
            topLeft = Offset(stroke / 2f, stroke / 2f),
            size = Size(size.width - stroke, size.height - stroke),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke)
        )
    }
}

@Composable
fun PaperThinProgressLine(
    progress: Float,
    modifier: Modifier = Modifier,
    fillFromTrailing: Boolean = false
) {
    val clamped = progress.coerceIn(0f, 1f)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp)
    ) {
        drawRect(color = PaperColors.SegmentBackground)
        val fillWidth = size.width * clamped
        if (fillWidth > 0f) {
            val left = if (fillFromTrailing) size.width - fillWidth else 0f
            drawRect(
                color = PaperColors.Ink,
                topLeft = Offset(left, 0f),
                size = Size(fillWidth, size.height)
            )
        }
    }
}

@Composable
fun PaperHairlineDivider(
    modifier: Modifier = Modifier,
    thickness: Dp = 1.dp,
    color: Color = PaperColors.Ink
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(thickness)
            .background(color)
    )
}

@Composable
fun PaperDashedDivider(
    modifier: Modifier = Modifier,
    color: Color = PaperColors.QuietText.copy(alpha = 0.5f)
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
    ) {
        drawLine(
            color = color,
            start = Offset(0f, 0f),
            end = Offset(size.width, 0f),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
        )
    }
}

@Composable
fun PaperOfflineBanner(
    modifier: Modifier = Modifier,
    text: String = "Not connected to server. Only downloaded books can be read."
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(PaperColors.Rust.copy(alpha = 0.12f))
            .border(1.dp, PaperColors.Rust)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = text,
            fontFamily = PaperFonts.UiSans,
            fontSize = 12.sp,
            color = PaperColors.Rust,
            fontWeight = FontWeight.Medium
        )
    }
}

/**
 * Non-interactive Night Light warm tint + subtle dimming overlay over reader content
 * (01-product-and-features.md §7, 04-reader-implementations.md §1).
 */
@Composable
fun NightLightOverlay(
    enabled: Boolean,
    strength: Float,
    modifier: Modifier = Modifier
) {
    if (!enabled) return
    val clamped = strength.coerceIn(0.1f, 0.7f)
    Canvas(modifier = modifier.fillMaxSize()) {
        // Warm amber multiply tint
        drawRect(
            color = PaperColors.NightLightAmber.copy(alpha = clamped * 0.45f),
            blendMode = BlendMode.Multiply
        )
        // Gentle dimming veil
        drawRect(
            color = Color.Black.copy(alpha = clamped * 0.25f)
        )
    }
}
