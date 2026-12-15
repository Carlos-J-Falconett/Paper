package com.paper.reader.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatAlignLeft
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.East
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.FormatAlignJustify
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.South
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Swipe
import androidx.compose.material.icons.outlined.ViewWeek
import androidx.compose.material.icons.outlined.West
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.model.BookPaging
import com.paper.reader.core.model.LineSpacingPreset
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.core.model.PageFit
import com.paper.reader.core.model.PageMarginPreset
import com.paper.reader.core.model.PdfFitMode
import com.paper.reader.core.model.ReaderFontFamily
import com.paper.reader.core.model.ReaderTextAlign

/**
 * Pictures for the choices in reader and app settings, passed as `icon =` to
 * [PaperSegmentedControl]. Each draws in the tint it is given (ink when selected).
 */
object SettingIcons {

    @Composable
    private fun Vector(image: ImageVector, tint: Color) =
        Icon(image, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))

    /** A small line drawing in a 22 dp square. */
    @Composable
    private fun Glyph(tint: Color, draw: DrawScope.(stroke: Float) -> Unit) =
        Canvas(Modifier.size(22.dp)) { draw(1.5.dp.toPx()) }

    val paging: @Composable (BookPaging, Color) -> Unit = { mode, tint ->
        Vector(
            when (mode) {
                BookPaging.SWIPE -> Icons.Outlined.Swipe
                BookPaging.PAGE_FLIP -> Icons.Outlined.AutoStories
                BookPaging.SCROLL -> Icons.Outlined.SwapVert
            },
            tint
        )
    }

    val direction: @Composable (MangaDirection, Color) -> Unit = { dir, tint ->
        Vector(
            when (dir) {
                MangaDirection.RIGHT_TO_LEFT -> Icons.Outlined.West
                MangaDirection.LEFT_TO_RIGHT -> Icons.Outlined.East
                MangaDirection.TOP_TO_BOTTOM -> Icons.Outlined.South
            },
            tint
        )
    }

    val textAlign: @Composable (ReaderTextAlign, Color) -> Unit = { align, tint ->
        Vector(
            when (align) {
                ReaderTextAlign.JUSTIFY -> Icons.Outlined.FormatAlignJustify
                ReaderTextAlign.LEFT -> Icons.AutoMirrored.Outlined.FormatAlignLeft
            },
            tint
        )
    }

    val pageFit: @Composable (PageFit, Color) -> Unit = { fit, tint ->
        when (fit) {
            PageFit.FIT -> Vector(Icons.Outlined.FitScreen, tint)
            PageFit.STRETCH_80 -> Glyph(tint) { stroke ->
                val screen = Size(size.width * 0.86f, size.height * 0.86f)
                val origin = Offset((size.width - screen.width) / 2, (size.height - screen.height) / 2)
                drawRect(tint, origin, screen, style = Stroke(stroke * 0.8f))
                val pageH = screen.height * 0.64f
                val pageW = screen.width - stroke * 1.4f
                drawRect(
                    tint,
                    Offset((size.width - pageW) / 2, (size.height - pageH) / 2),
                    Size(pageW, pageH),
                    alpha = 0.85f
                )
            }
            PageFit.STRETCH -> Vector(Icons.Outlined.OpenInFull, tint)
            PageFit.FILL -> Vector(Icons.Outlined.Crop, tint)
        }
    }

    /** "Aa" set in each typeface; the book's own fonts get a book. */
    val typeface: @Composable (ReaderFontFamily, Color) -> Unit = { family, tint ->
        val font = when (family) {
            ReaderFontFamily.SERIF -> FontFamily.Serif
            ReaderFontFamily.SANS -> FontFamily.SansSerif
            ReaderFontFamily.MONO -> FontFamily.Monospace
            ReaderFontFamily.PUBLISHER -> null
        }
        if (font == null) Vector(Icons.AutoMirrored.Outlined.MenuBook, tint)
        else Text("Aa", fontFamily = font, fontWeight = FontWeight.Medium, fontSize = 16.sp, color = tint)
    }

    /** Three lines of text at that spacing. */
    val lineSpacing: @Composable (LineSpacingPreset, Color) -> Unit = { preset, tint ->
        Glyph(tint) { stroke ->
            val gap = size.height * when (preset) {
                LineSpacingPreset.COMPACT -> 0.2f
                LineSpacingPreset.BALANCED -> 0.28f
                LineSpacingPreset.RELAXED -> 0.38f
            }
            val top = (size.height - gap * 2) / 2
            for (i in 0..2) {
                val y = top + gap * i
                drawLine(tint, Offset(size.width * 0.12f, y), Offset(size.width * (if (i == 2) 0.6f else 0.88f), y), stroke)
            }
        }
    }

    /** A page with its text block inset by that margin. */
    val margins: @Composable (PageMarginPreset, Color) -> Unit = { preset, tint ->
        Glyph(tint) { stroke ->
            val pageW = size.width * 0.64f
            val left = (size.width - pageW) / 2
            drawRect(tint, Offset(left, 1f), Size(pageW, size.height - 2f), style = Stroke(stroke * 0.8f))
            val inset = pageW * when (preset) {
                PageMarginPreset.NARROW -> 0.12f
                PageMarginPreset.STANDARD -> 0.22f
                PageMarginPreset.WIDE -> 0.32f
            }
            for (i in 0..3) {
                val y = size.height * (0.28f + 0.15f * i)
                drawLine(tint, Offset(left + inset, y), Offset(left + pageW - inset, y), stroke * 0.9f)
            }
        }
    }

    /** The screen with the page inside it: whole page, or filling the width (running past the edges). */
    val pdfFit: @Composable (PdfFitMode, Color) -> Unit = { mode, tint ->
        Glyph(tint) { stroke ->
            val screen = Size(size.width * 0.86f, size.height * 0.7f)
            val origin = Offset((size.width - screen.width) / 2, (size.height - screen.height) / 2)
            drawRect(tint, origin, screen, style = Stroke(stroke * 0.8f))
            when (mode) {
                PdfFitMode.FIT_PAGE -> {
                    val h = screen.height * 0.78f
                    val w = h * 0.72f
                    drawRect(tint, Offset((size.width - w) / 2, (size.height - h) / 2), Size(w, h))
                }
                PdfFitMode.STRETCH_80 -> {
                    val h = screen.height * 0.66f
                    val w = screen.width - stroke * 1.4f
                    drawRect(tint, Offset((size.width - w) / 2, (size.height - h) / 2), Size(w, h), alpha = 0.85f)
                }
                PdfFitMode.FIT_WIDTH -> {
                    val w = screen.width * 0.82f
                    drawRect(tint, Offset((size.width - w) / 2, 0f), Size(w, size.height), alpha = 0.85f)
                }
            }
        }
    }

    /** Book spines vs cover grid, for Library Layout. */
    val libraryLayout: @Composable (Boolean, Color) -> Unit = { covers, tint ->
        Vector(if (covers) Icons.Outlined.GridView else Icons.Outlined.ViewWeek, tint)
    }

    /** Bubble Magnifier on (a magnifying glass) or off (a plain bubble). */
    val bubbles: @Composable (Boolean, Color) -> Unit = { on, tint ->
        Vector(if (on) Icons.Outlined.ZoomIn else Icons.Outlined.ChatBubbleOutline, tint)
    }

    /** One title vs every title. */
    val scope: @Composable (Boolean, Color) -> Unit = { all, tint ->
        Vector(if (all) Icons.AutoMirrored.Outlined.LibraryBooks else Icons.AutoMirrored.Outlined.MenuBook, tint)
    }

    /** Theme choices by id: System gets the auto icon, the rest a swatch of their paper and ink. */
    val theme: @Composable (String, Color) -> Unit = { id, tint ->
        val spec = PaperThemes.all.firstOrNull { it.id == id }
        if (spec == null) Vector(Icons.Outlined.BrightnessAuto, tint)
        else Box(
            Modifier
                .size(18.dp)
                .background(spec.palette.readingPage, CircleShape)
                .border(1.5.dp, tint, CircleShape)
        )
    }
}
