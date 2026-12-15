package com.paper.reader

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.reader.text.TextPaginator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TextPaginationInstrumentedTest {

    @Test
    fun pagination_coversWholeBookAndEveryPageFits() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val density = Density(context)
        val measurer = TextMeasurer(createFontFamilyResolver(context), density, LayoutDirection.Ltr)
        val fontSize = 18f
        val lineHeight = fontSize * 1.65f
        val style = TextStyle(
            fontFamily = PaperFonts.Literary,
            fontSize = fontSize.sp,
            lineHeight = lineHeight.sp,
            textAlign = TextAlign.Justify,
            hyphens = Hyphens.Auto,
            lineBreak = LineBreak.Paragraph
        )
        val paragraph = "It was a quiet morning in the valley, and the river ran slow and silver beneath " +
            "the old stone bridge where the miller's children threw pebbles and counted the ripples. "
        val book = (1..120).joinToString("\n") { i -> "Chapter line $i. " + paragraph.repeat(1 + i % 4) }

        val width = 900
        val height = 1500
        val started = System.nanoTime()
        val pages = TextPaginator.paginate(book, measurer, style, fontSize, lineHeight, width, height - 200, height)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        assertTrue(pages.size > 5)
        assertEquals(0, pages.first().startOffset)
        assertEquals(book.length, pages.last().endOffset)
        pages.zipWithNext().forEach { (a, b) ->
            val between = book.substring(a.endOffset, b.startOffset)
            assertTrue("gap between pages must be whitespace only: '$between'", between.isBlank())
        }
        pages.forEachIndexed { i, page ->
            val limit = if (i == 0) height - 200 else height
            val layout = measurer.measure(
                TextPaginator.buildParagraphAnnotated(page.text, fontSize, lineHeight),
                style,
                constraints = Constraints(maxWidth = width)
            )
            assertTrue("page $i is ${layout.size.height}px > $limit", layout.size.height <= limit)
        }
        android.util.Log.i("TextPaginationTest", "Paginated ${book.length} chars into ${pages.size} pages in ${elapsedMs}ms")
    }
}
