package com.paper.reader.core.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import com.paper.reader.core.model.SpinePattern

/**
 * Programmatically drawn e-ink patterns (05-ui-and-interactions.md §1):
 * - Dots: small grid
 * - Hatch: diagonal lines every ~5 dp
 * - Lines: horizontal lines every ~4 dp
 */
fun DrawScope.drawPaperPattern(
    pattern: SpinePattern,
    inkColor: Color = PaperColors.Ink,
    alpha: Float = 0.14f
) {
    if (pattern == SpinePattern.NONE) return
    val color = inkColor.copy(alpha = alpha)
    clipRect {
        when (pattern) {
            SpinePattern.DOTS -> {
                val step = 5.dp.toPx()
                val radius = 0.9.dp.toPx()
                var y = step / 2f
                while (y < size.height) {
                    var x = step / 2f
                    while (x < size.width) {
                        drawCircle(color = color, radius = radius, center = Offset(x, y))
                        x += step
                    }
                    y += step
                }
            }
            SpinePattern.HATCH -> {
                val step = 5.dp.toPx()
                val stroke = 0.75.dp.toPx()
                var offset = -size.height
                while (offset < size.width + size.height) {
                    drawLine(
                        color = color,
                        start = Offset(offset, 0f),
                        end = Offset(offset + size.height, size.height),
                        strokeWidth = stroke
                    )
                    offset += step
                }
            }
            SpinePattern.LINES -> {
                val step = 4.dp.toPx()
                val stroke = 0.75.dp.toPx()
                var y = step
                while (y < size.height) {
                    drawLine(
                        color = color,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = stroke
                    )
                    y += step
                }
            }
            SpinePattern.NONE -> Unit
        }
    }
}
