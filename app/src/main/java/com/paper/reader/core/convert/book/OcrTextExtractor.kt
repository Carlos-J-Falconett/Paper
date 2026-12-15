package com.paper.reader.core.convert.book

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.Closeable
import kotlin.math.max

/**
 * Reads the text of scanned PDF pages with on-device OCR (ML Kit, Latin scripts, works offline).
 * Pages are drawn with [PdfRenderer]. The lines come back in PDF points, so they mix with
 * text-layer pages in [BookStructureBuilder].
 */
class OcrTextExtractor(private val renderer: PdfRenderer) : Closeable {
    private val recognizer: TextRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /** Must not be called on the main thread (it waits for ML Kit). */
    fun recognizePage(index: Int): PageContent {
        val page = renderer.openPage(index)
        val widthPt = page.width.toFloat()
        val heightPt = page.height.toFloat()
        // About 300 dpi for a paperback page; enough for ML Kit without huge bitmaps.
        val scale = (RENDER_WIDTH_PX / widthPt).coerceIn(1f, 6f)
        val bitmap = Bitmap.createBitmap(
            (widthPt * scale).toInt().coerceAtLeast(1),
            (heightPt * scale).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        try {
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            page.close()
            val result = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)))
            val lines = result.textBlocks.flatMap { block ->
                block.lines.mapNotNull { line ->
                    val box = line.boundingBox ?: return@mapNotNull null
                    val text = line.text.trim()
                    if (text.isEmpty()) return@mapNotNull null
                    val height = box.height() / scale
                    TextLine(
                        runs = listOf(TextRun(text)),
                        x = box.left / scale,
                        y = box.top / scale,
                        width = box.width() / scale,
                        height = height,
                        // A line box is roughly the font's ascender-to-descender height.
                        fontSize = max(1f, height * 0.85f)
                    )
                }
            }
            return PageContent(index, widthPt, heightPt, readingOrder(lines), fromOcr = true)
        } finally {
            bitmap.recycle()
        }
    }

    override fun close() {
        recognizer.close()
    }

    companion object {
        private const val RENDER_WIDTH_PX = 1800f

        /**
         * ML Kit returns blocks, which can be out of order on two-column pages. Lines are sorted
         * top to bottom within each column; a column is a group of lines that starts left of the page middle.
         */
        internal fun readingOrder(lines: List<TextLine>): List<TextLine> {
            if (lines.size < 2) return lines
            val pageLeft = lines.minOf { it.x }
            val pageRight = lines.maxOf { it.right }
            val middle = (pageLeft + pageRight) / 2f
            val leftColumn = lines.filter { it.right <= middle + (pageRight - pageLeft) * 0.02f }
            val rightColumn = lines.filter { it.x >= middle - (pageRight - pageLeft) * 0.02f }
            val twoColumns = leftColumn.size >= 5 && rightColumn.size >= 5 &&
                leftColumn.size + rightColumn.size >= lines.size * 0.85
            return if (twoColumns) {
                val rest = lines - leftColumn.toSet() - rightColumn.toSet()
                (rest.filter { r -> r.y < leftColumn.minOf { it.y } }.sortedBy { it.y }) +
                    leftColumn.sortedBy { it.y } + rightColumn.sortedBy { it.y } +
                    rest.filter { r -> r.y >= leftColumn.minOf { it.y } }.sortedBy { it.y }
            } else {
                lines.sortedWith(compareBy<TextLine> { it.y }.thenBy { it.x })
            }
        }
    }
}
