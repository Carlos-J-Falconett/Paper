package com.paper.reader.feature.recap

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.cos

// The recap's own colors, the same in every theme (like the book loader): white gloves and cream
// cards in ink, legible on a light page and a dark one.
internal val GloveWhite = Color(0xFFFBFAF6)
internal val RecapInk = Color(0xFF26251F)
internal val CardPaper = Color(0xFFF3ECDC)

/**
 * The back of a recap card, centred on [center], [cardSize] in pixels, turned [rotation] degrees:
 * cream paper, an ink border, a hatched frame and an inner rule. The middle is left blank (the
 * card art is still to be designed).
 */
internal fun DrawScope.drawCardBack(center: Offset, cardSize: Size, rotation: Float = 0f) {
    val w = cardSize.width
    val h = cardSize.height
    val stroke = (w * 0.025f).coerceAtLeast(1.2f)
    translate(center.x, center.y) {
        rotate(rotation, pivot = Offset.Zero) {
            val outer = RoundRect(-w / 2, -h / 2, w / 2, h / 2, CornerRadius(w * 0.07f))
            val outerPath = Path().apply { addRoundRect(outer) }
            drawPath(outerPath, CardPaper)
            clipPath(outerPath) {
                var x = -w / 2 - h
                while (x < w / 2) {
                    drawLine(RecapInk.copy(alpha = 0.45f), Offset(x, h / 2), Offset(x + h, -h / 2), stroke * 0.5f)
                    x += w * 0.06f
                }
            }
            val inset = w * 0.1f
            val inner = RoundRect(-w / 2 + inset, -h / 2 + inset, w / 2 - inset, h / 2 - inset, CornerRadius(w * 0.04f))
            val innerPath = Path().apply { addRoundRect(inner) }
            drawPath(innerPath, CardPaper)
            drawPath(innerPath, RecapInk, style = Stroke(stroke * 0.7f))
            drawPath(outerPath, RecapInk, style = Stroke(stroke))
        }
    }
}

/** [drawCardBack] filling this whole draw area (for a card laid out as its own box). */
internal fun DrawScope.drawCardBackFill() {
    clipRect { drawCardBack(Offset(size.width / 2, size.height / 2), size) }
}
