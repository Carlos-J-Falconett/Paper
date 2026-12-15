package com.paper.reader.core.convert.book

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.paper.reader.core.convert.epub.EpubWriter
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

/** A conversion that can't produce a useful book; [message] is shown to the reader. */
class ConversionException(message: String) : Exception(message)

/**
 * PDF → reflowable EPUB, on the device.
 * Pages with a text layer are read with PdfBox. Scanned pages (no text, one big image) go
 * through OCR. [BookStructureBuilder] rebuilds paragraphs and chapters, and the result is
 * written with [EpubWriter].
 */
class PdfToEpubConverter(private val context: Context) {

    enum class Stage { READING, RECOGNIZING, WRITING }

    data class Progress(val stage: Stage, val done: Int, val total: Int)

    data class Summary(val pages: Int, val ocrPages: Int, val chapters: Int, val language: String)

    suspend fun convert(
        pdf: File,
        output: File,
        title: String,
        author: String? = null,
        allowOcr: Boolean = true,
        onProgress: (Progress) -> Unit = {}
    ): Summary = withContext(Dispatchers.IO) {
        PDFBoxResourceLoader.init(context.applicationContext)
        val document = try {
            // Big PDFs spill to a temp file instead of filling the heap.
            PDDocument.load(pdf, MemoryUsageSetting.setupMixed(32L * 1024 * 1024).setTempDir(context.cacheDir))
        } catch (e: InvalidPasswordException) {
            throw ConversionException("This PDF is password-protected.")
        } catch (e: Exception) {
            throw ConversionException("This PDF can't be read (${e.message ?: e.javaClass.simpleName}).")
        }
        document.use { doc ->
            if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
            ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    var ocr: OcrTextExtractor? = null
                    try {
                        val extractor = PdfTextExtractor(doc)
                        val total = extractor.pageCount
                        val pages = ArrayList<PageContent>(total)
                        var ocrPages = 0
                        var imageBytes = 0L
                        for (i in 0 until total) {
                            currentCoroutineContext().ensureActive()
                            val raw = runCatching { extractor.extractPage(i, keepImages = imageBytes < MAX_IMAGE_BYTES) }
                                .getOrElse { if (it is CancellationException) throw it else null }
                            val isScan = raw == null || (raw.charCount < SCAN_MAX_CHARS && raw.largestImageCoverage > SCAN_MIN_COVERAGE)
                            val content = if (isScan && allowOcr) {
                                onProgress(Progress(Stage.RECOGNIZING, i, total))
                                val engine = ocr ?: OcrTextExtractor(renderer).also { ocr = it }
                                runCatching { engine.recognizePage(i) }
                                    .onSuccess { ocrPages++ }
                                    .getOrElse { if (it is CancellationException) throw it else raw?.content }
                            } else {
                                onProgress(Progress(Stage.READING, i, total))
                                raw?.content
                            } ?: PageContent(i, 612f, 792f, emptyList())
                            imageBytes += content.images.sumOf { it.bytes.size.toLong() }
                            pages.add(content)
                        }
                        onProgress(Progress(Stage.WRITING, total, total))

                        val allText = pages.asSequence().flatMap { it.lines }.joinToString(" ") { it.text }
                        val letters = allText.count { it.isLetter() }
                        if (letters < MIN_LETTERS_TOTAL || letters < total * MIN_LETTERS_PER_PAGE) {
                            throw ConversionException(
                                if (ocrPages > 0 || !allowOcr) "Almost no text was found. This PDF looks like a comic or picture book; it reads better as it is."
                                else "No text was found in this PDF."
                            )
                        }
                        val language = LanguageGuess.guess(allText, Locale.getDefault().language.ifBlank { "en" })
                        val book = BookStructureBuilder.build(pages, extractor.outline(), fallbackTitle = title)
                        val cover = renderCover(renderer)
                        val bookAuthor = author ?: extractor.author()?.takeUnless(::looksLikeToolName)

                        val tmp = File(output.parentFile, "${output.name}.part")
                        tmp.parentFile?.mkdirs()
                        try {
                            tmp.outputStream().buffered().use { stream ->
                                val writer = EpubWriter(
                                    stream,
                                    EpubWriter.Metadata(title = title, author = bookAuthor, language = language, source = pdf.name)
                                )
                                BookEpubRenderer.write(book, writer, language, title, cover)
                                writer.finish()
                            }
                            if (output.exists()) output.delete()
                            if (!tmp.renameTo(output)) throw ConversionException("Couldn't save the EPUB.")
                        } finally {
                            tmp.delete()
                        }
                        Summary(total, ocrPages, book.chapters.size, language)
                    } finally {
                        ocr?.close()
                    }
                }
            }
        }
    }

    private fun renderCover(renderer: PdfRenderer): ByteArray? = runCatching {
        if (renderer.pageCount == 0) return null
        renderer.openPage(0).use { page ->
            val scale = COVER_WIDTH_PX / page.width.toFloat()
            val bitmap = Bitmap.createBitmap(COVER_WIDTH_PX, (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
            } finally {
                bitmap.recycle()
            }
        }
    }.getOrNull()

    private fun looksLikeToolName(author: String): Boolean {
        val a = author.lowercase()
        return listOf("microsoft", "adobe", "user", "admin", "owner", "unknown", "calibre", "writer").any { it in a }
    }

    companion object {
        /** A page with fewer visible characters than this, covered by an image, is a scan. */
        private const val SCAN_MAX_CHARS = 20
        private const val SCAN_MIN_COVERAGE = 0.5f
        private const val MIN_LETTERS_TOTAL = 400
        private const val MIN_LETTERS_PER_PAGE = 120
        /** Embedded images stop being kept after this many bytes (the text still converts). */
        private const val MAX_IMAGE_BYTES = 80L * 1024 * 1024
        private const val COVER_WIDTH_PX = 1200
    }
}
