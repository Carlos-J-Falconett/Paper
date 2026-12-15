package com.paper.reader.core.convert.book

/** A run of text with one style inside a [TextLine]. */
data class TextRun(val text: String, val bold: Boolean = false, val italic: Boolean = false)

/**
 * One visual line of a PDF page, in page coordinates (points, origin top-left).
 * Lines come from the PDF text layer or from OCR; OCR lines have no style and an estimated [fontSize].
 */
data class TextLine(
    val runs: List<TextRun>,
    val x: Float,
    /** Top of the line. */
    val y: Float,
    val width: Float,
    val height: Float,
    val fontSize: Float
) {
    val text: String get() = runs.joinToString("") { it.text }
    val right: Float get() = x + width
    val bottom: Float get() = y + height
    val isBold: Boolean get() = runs.isNotEmpty() && runs.all { it.bold || it.text.isBlank() }
}

/** An image drawn on a page, already encoded for the EPUB. */
class PageImage(
    val y: Float,
    val bytes: ByteArray,
    val mediaType: String,
    val pixelWidth: Int,
    val pixelHeight: Int
)

/** Everything read from one page, top to bottom. */
data class PageContent(
    val index: Int,
    val width: Float,
    val height: Float,
    val lines: List<TextLine>,
    val images: List<PageImage> = emptyList(),
    /** True when the lines came from OCR. */
    val fromOcr: Boolean = false
)

/** A PDF bookmark. [pageIndex] is zero-based; [level] 0 is the top level. */
data class OutlineEntry(val title: String, val pageIndex: Int, val level: Int)

sealed interface BookBlock {
    val page: Int

    data class Heading(val level: Int, val runs: List<TextRun>, override val page: Int) : BookBlock {
        val text: String get() = runs.joinToString("") { it.text }
    }
    data class Paragraph(val runs: List<TextRun>, override val page: Int) : BookBlock {
        val text: String get() = runs.joinToString("") { it.text }
    }
    data class Image(val image: PageImage, override val page: Int) : BookBlock
    data class SceneBreak(override val page: Int) : BookBlock
}

data class BookChapter(val title: String, val blocks: List<BookBlock>)

data class StructuredBook(val chapters: List<BookChapter>)
