package com.paper.reader.core.convert.book

import android.graphics.Bitmap
import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.DrawObject
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.state.Concatenate
import com.tom_roush.pdfbox.contentstream.operator.state.Restore
import com.tom_roush.pdfbox.contentstream.operator.state.Save
import com.tom_roush.pdfbox.contentstream.operator.state.SetGraphicsStateParameters
import com.tom_roush.pdfbox.contentstream.operator.state.SetMatrix
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.ByteArrayOutputStream
import java.io.Writer
import kotlin.math.abs
import kotlin.math.max

/**
 * Reads the text layer of a PDF page with PdfBox: every line with its position, font size,
 * and bold/italic runs. It also reads the images drawn on the page and the bookmarks.
 */
class PdfTextExtractor(private val document: PDDocument) {

    /** What one page holds before OCR is considered. */
    class RawPage(
        val content: PageContent,
        /** Share of the page covered by its biggest image (0..1); a scan is close to 1. */
        val largestImageCoverage: Float
    ) {
        val charCount: Int get() = content.lines.sumOf { it.text.count { c -> !c.isWhitespace() } }
    }

    val pageCount: Int get() = document.numberOfPages

    fun title(): String? = document.documentInformation?.title?.trim()?.takeIf { it.isNotEmpty() }
    fun author(): String? = document.documentInformation?.author?.trim()?.takeIf { it.isNotEmpty() }

    fun extractPage(index: Int, keepImages: Boolean = true): RawPage {
        val page = document.getPage(index)
        val box = page.cropBox
        val rotated = page.rotation % 180 != 0
        val width = if (rotated) box.height else box.width
        val height = if (rotated) box.width else box.height

        val lines = LineCollector().apply {
            setSortByPosition(true)
            setStartPage(index + 1)
            setEndPage(index + 1)
            writeText(document, NullWriter)
        }.lines

        val images = ImageLocator(page, height).run()
        val pageArea = max(1f, width * height)
        val coverage = images.maxOfOrNull { (it.width * it.height) / pageArea } ?: 0f
        val kept = if (!keepImages) emptyList() else images
            .filter { it.image.width >= MIN_IMAGE_PX && it.image.height >= MIN_IMAGE_PX }
            // A full-page image behind text is a background or the scan under an OCR layer: skip it.
            .filter { lines.isEmpty() || (it.width * it.height) / pageArea < 0.8f }
            .mapNotNull { located -> encode(located.image)?.let { (bytes, type, w, h) -> PageImage(located.top, bytes, type, w, h) } }

        return RawPage(PageContent(index, width, height, lines, kept), coverage.coerceIn(0f, 1f))
    }

    /** Bookmarks, flattened, with zero-based page indices. */
    fun outline(): List<OutlineEntry> {
        val root = document.documentCatalog?.documentOutline ?: return emptyList()
        val out = mutableListOf<OutlineEntry>()
        fun walk(node: PDOutlineNode, level: Int) {
            for (item in node.children()) {
                if (out.size > MAX_OUTLINE_ENTRIES) return
                val page = runCatching { item.findDestinationPage(document) }.getOrNull()
                val index = page?.let { document.pages.indexOf(it) } ?: -1
                val title = item.title?.trim().orEmpty()
                if (index >= 0 && title.isNotEmpty()) out.add(OutlineEntry(title, index, level))
                walk(item, level + 1)
            }
        }
        runCatching { walk(root, 0) }
        return out
    }

    // ------------------------------------------------------------------ text

    private class LineCollector : PDFTextStripper() {
        val lines = mutableListOf<TextLine>()
        private val runs = mutableListOf<TextRun>()
        private val positions = mutableListOf<TextPosition>()

        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
            if (textPositions.isEmpty()) {
                appendRun(text, false, false)
                return
            }
            positions.addAll(textPositions)
            val styles = textPositions.map(::styleOf)
            if (styles.all { it == styles[0] }) {
                appendRun(text, styles[0].first, styles[0].second)
                return
            }
            // A "word" can mix styles (a bold first letter); split it where the font changes.
            var start = 0
            var style = styles[0]
            for (i in 1..textPositions.size) {
                val next = if (i < textPositions.size) styles[i] else null
                if (next != style) {
                    val chunk = textPositions.subList(start, i).joinToString("") { it.unicode ?: "" }
                    appendRun(chunk, style.first, style.second)
                    start = i
                    if (next != null) style = next
                }
            }
        }

        override fun writeWordSeparator() {
            appendRun(" ", false, false)
        }

        override fun writeLineSeparator() {
            flushLine()
        }

        override fun endPage(page: PDPage?) {
            flushLine()
        }

        // Nothing goes to the writer; everything is collected above.
        override fun writeString(text: String) = Unit
        override fun writeParagraphStart() = Unit
        override fun writeParagraphEnd() = Unit
        override fun writeParagraphSeparator() = Unit
        override fun writePageStart() = Unit
        override fun writePageEnd() = Unit
        override fun startPage(page: PDPage?) = Unit

        private fun appendRun(text: String, bold: Boolean, italic: Boolean) {
            if (text.isEmpty()) return
            val last = runs.lastOrNull()
            if (last != null && (last.bold == bold && last.italic == italic || text.isBlank())) {
                runs[runs.lastIndex] = last.copy(text = last.text + text)
            } else {
                runs.add(TextRun(text, bold, italic))
            }
        }

        private fun flushLine() {
            if (positions.isNotEmpty() && runs.any { it.text.isNotBlank() }) {
                val visible = positions.filter { !it.unicode.isNullOrBlank() }.ifEmpty { positions }
                val sizes = visible.map { fontSizeOf(it) }.sorted()
                val size = sizes[sizes.size / 2]
                val left = visible.minOf { it.xDirAdj }
                val right = visible.maxOf { it.xDirAdj + it.widthDirAdj }
                val baseline = visible.map { it.yDirAdj }.sorted()[visible.size / 2]
                val height = visible.maxOf { it.heightDir }.coerceAtLeast(size * 0.7f)
                lines.add(
                    TextLine(
                        runs = runs.toList(),
                        x = left,
                        y = baseline - height,
                        width = (right - left).coerceAtLeast(0f),
                        height = height,
                        fontSize = size
                    )
                )
            }
            runs.clear()
            positions.clear()
        }

        private fun styleOf(p: TextPosition): Pair<Boolean, Boolean> {
            val font = p.font ?: return false to false
            val name = font.name?.lowercase().orEmpty()
            val descriptor = font.fontDescriptor
            val bold = "bold" in name || "black" in name || "heavy" in name || "semibold" in name ||
                descriptor?.isForceBold == true || (descriptor?.fontWeight ?: 0f) >= 600f
            val italic = "italic" in name || "oblique" in name ||
                descriptor?.isItalic == true || abs(descriptor?.italicAngle ?: 0f) > 1f
            return bold to italic
        }

        private fun fontSizeOf(p: TextPosition): Float {
            val pt = p.fontSizeInPt
            // Some PDFs set size 1 and scale with the text matrix; fall back to the glyph height.
            return if (pt > 2f) pt else (p.heightDir / 0.7f).coerceAtLeast(1f)
        }
    }

    private object NullWriter : Writer() {
        override fun write(cbuf: CharArray, off: Int, len: Int) = Unit
        override fun flush() = Unit
        override fun close() = Unit
    }

    // ------------------------------------------------------------------ images

    private class LocatedImage(val image: PDImageXObject, val top: Float, val width: Float, val height: Float)

    /** Walks the page's drawing commands and records where each image is drawn. */
    private class ImageLocator(private val page: PDPage, private val pageHeight: Float) : PDFStreamEngine() {
        private val found = mutableListOf<LocatedImage>()

        init {
            addOperator(Concatenate())
            addOperator(DrawObject())
            addOperator(SetGraphicsStateParameters())
            addOperator(Save())
            addOperator(Restore())
            addOperator(SetMatrix())
        }

        fun run(): List<LocatedImage> {
            runCatching { processPage(page) }
            return found
        }

        override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
            if (operator.name == "Do" && found.size < MAX_IMAGES_PER_PAGE) {
                val name = operands.firstOrNull() as? COSName
                val xobject = name?.let { runCatching { resources?.getXObject(it) }.getOrNull() }
                if (xobject is PDImageXObject) {
                    val ctm = graphicsState.currentTransformationMatrix
                    val w = abs(ctm.scalingFactorX)
                    val h = abs(ctm.scalingFactorY)
                    // PDF y grows upwards; the top of the image in top-down coordinates:
                    val top = pageHeight - (ctm.translateY + h)
                    found.add(LocatedImage(xobject, top.coerceAtLeast(0f), w, h))
                    return
                }
                if (xobject is PDFormXObject) {
                    super.processOperator(operator, operands)
                    return
                }
                return
            }
            super.processOperator(operator, operands)
        }
    }

    private data class Encoded(val bytes: ByteArray, val mediaType: String, val width: Int, val height: Int)

    private fun encode(image: PDImageXObject): Encoded? {
        val bitmap = runCatching { image.image }.getOrNull() ?: return null
        return try {
            val scaled = if (max(bitmap.width, bitmap.height) > MAX_IMAGE_EDGE) {
                val s = MAX_IMAGE_EDGE.toFloat() / max(bitmap.width, bitmap.height)
                Bitmap.createScaledBitmap(bitmap, (bitmap.width * s).toInt().coerceAtLeast(1), (bitmap.height * s).toInt().coerceAtLeast(1), true)
            } else bitmap
            // Line art and images with transparency stay PNG; photos become JPEG.
            val png = image.suffix == "png" && scaled.hasAlpha()
            val out = ByteArrayOutputStream()
            scaled.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 85, out)
            val result = Encoded(out.toByteArray(), if (png) "image/png" else "image/jpeg", scaled.width, scaled.height)
            if (scaled !== bitmap) scaled.recycle()
            result
        } catch (_: Throwable) {
            null
        } finally {
            bitmap.recycle()
        }
    }

    companion object {
        private const val MIN_IMAGE_PX = 64
        private const val MAX_IMAGE_EDGE = 1600
        private const val MAX_IMAGES_PER_PAGE = 24
        private const val MAX_OUTLINE_ENTRIES = 2000
    }
}
