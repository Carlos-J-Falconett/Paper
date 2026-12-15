package com.paper.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.paper.reader.core.convert.book.ConversionException
import com.paper.reader.core.convert.book.PdfToEpubConverter
import com.paper.reader.core.storage.LocalEpubPackage
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

/**
 * Builds real PDFs on the device (a text layer drawn with [PdfDocument], and a scanned page
 * that is only an image), converts them with [PdfToEpubConverter], and checks the EPUB.
 */
@RunWith(AndroidJUnit4::class)
class PdfToEpubInstrumentedTest {
    private lateinit var context: Context
    private lateinit var dir: File

    private val paragraphs = listOf(
        "The rain had not stopped for three days, and the old ferryman said the river would rise before the week was out. Everyone in the village knew he was right, though nobody wanted to say so.",
        "Marta packed the last of the jars into the cart. Her brother watched from the doorway, hands deep in his pockets, saying nothing at all for a long while.",
        "By evening the water had reached the second step of the church, and the bells rang although no one had climbed the tower to pull the ropes."
    )

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        dir = File(context.cacheDir, "pdf-epub-test").apply { deleteRecursively(); mkdirs() }
    }

    @Test
    fun textPdfWithHeadingsAndScannedPageBecomesEpub() = runBlocking {
        val pdf = File(dir, "novel.pdf")
        writePdf(pdf, chapters = listOf("Chapter One", "Chapter Two", "Chapter Three"), scannedLastPage = true)
        val out = File(dir, "novel.epub")
        val stages = mutableSetOf<PdfToEpubConverter.Stage>()

        val summary = PdfToEpubConverter(context).convert(pdf, out, title = "The Flood", author = "Test Author") { stages += it.stage }

        assertEquals(4, summary.pages)
        assertEquals("one scanned page goes through OCR", 1, summary.ocrPages)
        assertTrue(PdfToEpubConverter.Stage.RECOGNIZING in stages)
        assertEquals("en", summary.language)

        val meta = LocalEpubPackage.inspect(out)
        assertEquals("The Flood", meta.title)
        assertEquals("Test Author", meta.author)
        assertTrue("cover + chapters in the spine", meta.spine.size >= 4)
        assertTrue(meta.coverHref != null)

        val text = allXhtml(out)
        assertTrue(text, text.contains("<h1>Chapter One</h1>"))
        assertTrue(text.contains("<h1>Chapter Two</h1>"))
        // Lines were joined back into the original paragraphs.
        assertTrue(text, text.contains("the old ferryman said the river would rise before the week was out."))
        assertTrue(text.contains("saying nothing at all for a long while."))
        // The footer "Page N" is gone.
        assertFalse(text.contains("Page 2"))
        // OCR read the scanned page.
        assertTrue(text, text.contains("scanned", ignoreCase = true))

        val nav = ZipFile(out).use { z -> String(z.getInputStream(z.getEntry("OEBPS/nav.xhtml")).readBytes()) }
        assertTrue(nav.contains("Chapter Three"))
    }

    @Test
    fun bookmarksBecomeTheTableOfContents() = runBlocking {
        val pdf = File(dir, "plain.pdf")
        // No headings in the text; only bookmarks.
        writePdf(pdf, chapters = listOf(null, null, null), scannedLastPage = false)
        PDFBoxResourceLoader.init(context)
        val withOutline = File(dir, "outlined.pdf")
        PDDocument.load(pdf).use { doc ->
            val outline = PDDocumentOutline()
            listOf("Arrival", "The Storm", "Afterwards").forEachIndexed { i, title ->
                outline.addLast(PDOutlineItem().apply {
                    this.title = title
                    setDestination(doc.getPage(i))
                })
            }
            doc.documentCatalog.documentOutline = outline
            doc.save(withOutline)
        }
        val out = File(dir, "outlined.epub")
        val summary = PdfToEpubConverter(context).convert(withOutline, out, title = "Outlined")
        assertEquals(3, summary.chapters)
        val nav = ZipFile(out).use { z -> String(z.getInputStream(z.getEntry("OEBPS/nav.xhtml")).readBytes()) }
        assertTrue(nav, nav.contains("Arrival") && nav.contains("The Storm") && nav.contains("Afterwards"))
    }

    @Test
    fun pictureOnlyPdfIsRefused() = runBlocking {
        val pdf = File(dir, "pictures.pdf")
        val doc = PdfDocument()
        repeat(3) { i ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(400, 600, i + 1).create())
            val bmp = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40 * i, 120, 200)) }
            page.canvas.drawBitmap(bmp, 0f, 0f, null)
            doc.finishPage(page)
        }
        pdf.outputStream().use { doc.writeTo(it) }
        doc.close()
        try {
            PdfToEpubConverter(context).convert(pdf, File(dir, "pictures.epub"), title = "Pictures")
            fail("expected ConversionException")
        } catch (e: ConversionException) {
            assertTrue(e.message!!.isNotBlank())
        }
    }

    // ------------------------------------------------------------------ fixtures

    private fun writePdf(file: File, chapters: List<String?>, scannedLastPage: Boolean) {
        val doc = PdfDocument()
        val body = Paint().apply { textSize = 11f; typeface = Typeface.SERIF; isAntiAlias = true }
        val heading = Paint().apply { textSize = 20f; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD); isAntiAlias = true }
        val footer = Paint().apply { textSize = 8f; typeface = Typeface.SERIF }
        chapters.forEachIndexed { index, title ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(400, 600, index + 1).create())
            val canvas = page.canvas
            var y = 90f
            if (title != null) {
                canvas.drawText(title, 40f, y, heading)
                y += 40f
            }
            for (p in paragraphs) {
                y = drawParagraph(canvas, p, body, y, indent = 14f) + 6f
            }
            canvas.drawText("Page ${index + 1}", 185f, 580f, footer)
            doc.finishPage(page)
        }
        if (scannedLastPage) {
            // A "scan": the text is only pixels in an image, with no text layer.
            val page = doc.startPage(PdfDocument.PageInfo.Builder(400, 600, chapters.size + 1).create())
            val bmp = Bitmap.createBitmap(1200, 1800, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(Color.WHITE)
            val big = Paint().apply { textSize = 42f; typeface = Typeface.SERIF; color = Color.BLACK; isAntiAlias = true }
            var y = 200f
            for (line in listOf("This page was scanned from paper.", "The words are only pixels here,", "so the converter has to read them.")) {
                c.drawText(line, 120f, y, big)
                y += 60f
            }
            page.canvas.drawBitmap(bmp, null, android.graphics.RectF(0f, 0f, 400f, 600f), null)
            doc.finishPage(page)
            bmp.recycle()
        }
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
    }

    /** Draws [text] wrapped to 320 pt; the first line indented. Returns the y after the last line. */
    private fun drawParagraph(canvas: Canvas, text: String, paint: Paint, startY: Float, indent: Float): Float {
        val maxWidth = 320f
        var y = startY
        var line = ""
        var first = true
        for (word in text.split(" ")) {
            val candidate = if (line.isEmpty()) word else "$line $word"
            val width = paint.measureText(candidate) + if (first) indent else 0f
            if (width > maxWidth && line.isNotEmpty()) {
                canvas.drawText(line, 40f + if (first) indent else 0f, y, paint)
                y += 14f
                line = word
                first = false
            } else {
                line = candidate
            }
        }
        if (line.isNotEmpty()) {
            canvas.drawText(line, 40f + if (first) indent else 0f, y, paint)
            y += 14f
        }
        return y
    }

    private fun allXhtml(epub: File): String = ZipFile(epub).use { z ->
        z.entries().toList()
            .filter { it.name.startsWith("OEBPS/text/") }
            .sortedBy { it.name }
            .joinToString("\n") { String(z.getInputStream(it).readBytes()) }
    }
}
