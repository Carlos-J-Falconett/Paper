package com.paper.reader

import com.paper.reader.core.convert.book.BookBlock
import com.paper.reader.core.convert.book.BookEpubRenderer
import com.paper.reader.core.convert.book.BookStructureBuilder
import com.paper.reader.core.convert.book.LanguageGuess
import com.paper.reader.core.convert.book.OutlineEntry
import com.paper.reader.core.convert.book.PageContent
import com.paper.reader.core.convert.book.TextLine
import com.paper.reader.core.convert.book.TextRun
import com.paper.reader.core.convert.epub.EpubWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class PdfToEpubConversionTests {

    // A 400×600 pt page, body text 10 pt with 12 pt leading, text block from x=40 to x=360.
    private val pageW = 400f
    private val pageH = 600f
    private val left = 40f
    private val right = 360f

    private fun line(
        text: String,
        y: Float,
        x: Float = left,
        width: Float = right - x,
        size: Float = 10f,
        bold: Boolean = false,
        italic: Boolean = false
    ) = TextLine(listOf(TextRun(text, bold, italic)), x, y, width, size, size)

    private fun page(index: Int, vararg lines: TextLine) = PageContent(index, pageW, pageH, lines.toList())

    /** A page of body lines starting at [startY]; the last line is short (a paragraph end). */
    private fun bodyLines(startY: Float, vararg texts: String): List<TextLine> =
        texts.mapIndexed { i, t ->
            val isLast = i == texts.lastIndex
            line(t, startY + i * 12f, width = if (isLast) 150f else right - left)
        }

    @Test
    fun runningHeadersAndPageNumbersAreRemoved() {
        val pages = (0 until 5).map { i ->
            PageContent(
                i, pageW, pageH,
                listOf(line("THE LONG ROAD", 20f, size = 8f), line("${i + 41}", 575f, size = 8f)) +
                    bodyLines(100f, "It was a long road and the sun was out over the hills", "and nobody came.")
            )
        }
        val book = BookStructureBuilder.build(pages)
        val text = book.chapters.flatMap { it.blocks }.filterIsInstance<BookBlock.Paragraph>().joinToString("\n") { it.text }
        assertFalse(text.contains("THE LONG ROAD"))
        assertFalse(text.contains("41"))
        assertTrue(text.contains("nobody came."))
    }

    @Test
    fun linesJoinIntoParagraphsAndHyphensAreRejoined() {
        val pages = listOf(
            page(
                0,
                line("The rain had not stopped for three days, and the old ferry-", 100f),
                line("man said the river would rise. Every- one in the village", 112f),
                line("knew he was right.", 124f, width = 90f),
                line("She went home.", 136f, x = left + 14f, width = 80f)
            )
        )
        val paragraphs = BookStructureBuilder.build(pages).chapters.flatMap { it.blocks }.filterIsInstance<BookBlock.Paragraph>()
        assertEquals(2, paragraphs.size)
        assertTrue(paragraphs[0].text, paragraphs[0].text.contains("old ferryman said"))
        assertTrue(paragraphs[0].text.endsWith("knew he was right."))
        assertEquals("She went home.", paragraphs[1].text)
    }

    @Test
    fun capitalizedWordAfterLineEndHyphenKeepsTheHyphen() {
        val runs = mutableListOf(TextRun("the Anglo-"))
        BookStructureBuilder.joinLineEnd(runs, "Saxon kings")
        assertEquals("the Anglo-", runs.single().text)
    }

    @Test
    fun paragraphContinuesAcrossPageBreak() {
        val pages = listOf(
            page(0, line("He opened the door and looked out at the empty street where", 500f)),
            page(1, line("the snow was still falling.", 60f, width = 140f))
        )
        val paragraphs = BookStructureBuilder.build(pages).chapters.flatMap { it.blocks }.filterIsInstance<BookBlock.Paragraph>()
        assertEquals(1, paragraphs.size)
        assertTrue(paragraphs[0].text.contains("street where the snow"))
    }

    @Test
    fun chaptersComeFromHeadingsWhenThereAreNoBookmarks() {
        val pages = listOf(
            PageContent(0, pageW, pageH, listOf(line("Chapter One", 80f, size = 18f)) + bodyLines(120f, "First chapter text goes here and on", "to the end.")),
            PageContent(1, pageW, pageH, listOf(line("Capítulo 2", 80f, size = 18f)) + bodyLines(120f, "Second chapter text goes here and on", "to the end."))
        )
        val book = BookStructureBuilder.build(pages)
        assertEquals(listOf("Chapter One", "Capítulo 2"), book.chapters.map { it.title })
        assertTrue(book.chapters[0].blocks.first() is BookBlock.Heading)
    }

    @Test
    fun chapterWordHeadingAtBodySizeIsDetected() {
        val pages = listOf(
            PageContent(0, pageW, pageH, bodyLines(100f, "Some opening words before anything begins here", "really.") +
                listOf(line("CHAPTER 1", 200f)) + bodyLines(240f, "Text of the first chapter is written here in full", "so.")),
            PageContent(1, pageW, pageH, listOf(line("CHAPTER 2", 80f)) + bodyLines(120f, "Text of the second chapter is written here in full", "ok."))
        )
        val titles = BookStructureBuilder.build(pages).chapters.map { it.title }
        assertEquals(listOf("Front Matter", "CHAPTER 1", "CHAPTER 2"), titles)
    }

    @Test
    fun bookmarksDecideChapters() {
        val pages = (0 until 4).map { i ->
            PageContent(i, pageW, pageH, bodyLines(100f, "Body text of page ${i + 1} that runs across the line", "and ends."))
        }
        val outline = listOf(
            OutlineEntry("My Book", 0, 0),
            OutlineEntry("Part A", 0, 1),
            OutlineEntry("Part B", 2, 1)
        )
        val book = BookStructureBuilder.build(pages, outline)
        assertEquals(listOf("Part A", "Part B"), book.chapters.map { it.title })
        // The bookmark title becomes the chapter's heading.
        assertEquals("Part B", (book.chapters[1].blocks.first() as BookBlock.Heading).text)
        assertEquals(2, book.chapters[1].blocks.filterIsInstance<BookBlock.Paragraph>().size)
    }

    @Test
    fun sceneBreaksAndDropCapsAreKept() {
        val pages = listOf(
            page(
                0,
                line("T", 100f, size = 30f),
                line("he night was cold and the fire had gone out long ago", 104f),
                line("before dawn.", 116f, width = 70f),
                line("* * *", 140f, x = 180f, width = 40f),
                line("Morning came.", 164f, width = 80f)
            )
        )
        val blocks = BookStructureBuilder.build(pages).chapters.flatMap { it.blocks }
        assertTrue((blocks[0] as BookBlock.Paragraph).text.startsWith("The night was cold"))
        assertTrue(blocks[1] is BookBlock.SceneBreak)
        assertEquals("Morning came.", (blocks[2] as BookBlock.Paragraph).text)
    }

    @Test
    fun italicRunsSurviveIntoHtml() {
        val html = BookEpubRenderer.runsToHtml(listOf(TextRun("A "), TextRun("very", italic = true), TextRun(" <bold> & ", bold = true)))
        assertEquals("A <em>very</em><strong> &lt;bold&gt; &amp; </strong>", html)
    }

    @Test
    fun languageGuessFindsSpanish() {
        val text = "El hombre caminaba por la calle y no sabía que la noche era larga. Los perros de la casa " .repeat(10)
        assertEquals("es", LanguageGuess.guess(text, "en"))
        assertEquals("en", LanguageGuess.guess("short", "en"))
    }

    @Test
    fun epubPackageIsWellFormed() {
        val out = ByteArrayOutputStream()
        val pages = listOf(
            PageContent(0, pageW, pageH, listOf(line("Chapter One", 80f, size = 18f)) + bodyLines(120f, "Words & more words that fill the first line", "end.")),
            PageContent(1, pageW, pageH, listOf(line("Chapter Two", 80f, size = 18f)) + bodyLines(120f, "Words <again> that fill the line once more", "end."))
        )
        val book = BookStructureBuilder.build(pages)
        val writer = EpubWriter(out, EpubWriter.Metadata(title = "Tom & Jerry", author = "A. Writer", language = "en"))
        BookEpubRenderer.write(book, writer, "en", "Tom & Jerry", cover = byteArrayOf(1, 2, 3))
        writer.finish()

        val entries = linkedMapOf<String, Pair<ZipEntry, ByteArray>>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                entries[e.name] = e to zip.readBytes()
            }
        }
        val first = entries.entries.first()
        assertEquals("mimetype", first.key)
        assertEquals(ZipEntry.STORED, first.value.first.method)
        assertEquals("application/epub+zip", String(first.value.second))

        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val xmlNames = entries.keys.filter { it.endsWith(".opf") || it.endsWith(".xhtml") || it.endsWith(".ncx") || it.endsWith(".xml") }
        // Every XML file parses.
        for (name in xmlNames) factory.newDocumentBuilder().parse(ByteArrayInputStream(entries.getValue(name).second))

        val opf = String(entries.getValue("OEBPS/content.opf").second)
        assertTrue(opf.contains("<dc:title>Tom &amp; Jerry</dc:title>"))
        assertTrue(opf.contains("properties=\"cover-image\""))
        assertTrue(opf.contains("properties=\"nav\""))
        assertTrue(entries.containsKey("OEBPS/text/ch001.xhtml"))
        assertTrue(entries.containsKey("OEBPS/text/ch002.xhtml"))
        val nav = String(entries.getValue("OEBPS/nav.xhtml").second)
        assertTrue(nav.contains("Chapter One") && nav.contains("Chapter Two"))
    }
}
