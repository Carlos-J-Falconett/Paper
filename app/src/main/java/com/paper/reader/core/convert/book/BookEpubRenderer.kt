package com.paper.reader.core.convert.book

import com.paper.reader.core.convert.epub.EpubWriter
import com.paper.reader.core.convert.epub.Xml

/**
 * Writes a [StructuredBook] into an [EpubWriter] as plain, semantic XHTML.
 * The stylesheet is kept small and neutral so the reader's own font, size, spacing and margins
 * settings take over. That's the point of converting a PDF.
 */
object BookEpubRenderer {
    /** Chapters longer than this are split over several files (readers load one file at a time). */
    internal const val MAX_DOC_CHARS = 150_000

    internal val STYLESHEET = """
        body { margin: 0; padding: 0; }
        h1, h2 { text-align: center; font-weight: bold; margin: 1.5em 0 1em; line-height: 1.25; page-break-after: avoid; }
        h1 { font-size: 1.5em; }
        h2 { font-size: 1.2em; }
        p { margin: 0; text-indent: 1.4em; text-align: justify; }
        p.first { text-indent: 0; }
        p.scene { text-indent: 0; text-align: center; margin: 1em 0; }
        div.figure { text-align: center; margin: 1em 0; }
        div.figure img { max-width: 100%; height: auto; }
        div.cover { text-align: center; margin: 0; padding: 0; }
        div.cover img { max-width: 100%; max-height: 100%; }
    """.trimIndent()

    fun write(
        book: StructuredBook,
        writer: EpubWriter,
        language: String,
        title: String,
        cover: ByteArray? = null
    ) {
        writer.addStylesheet("styles/book.css", STYLESHEET)
        if (cover != null) {
            writer.addImage("images/cover.jpg", "image/jpeg", cover, isCover = true)
            writer.addDocument(
                "text/cover.xhtml",
                document(language, title, """<div class="cover"><img src="../images/cover.jpg" alt="${Xml.escape(title)}"/></div>"""),
                properties = null
            )
        }
        var imageCount = 0
        book.chapters.forEachIndexed { chapterIndex, chapter ->
            val parts = mutableListOf(StringBuilder())
            var startOfSection = true
            for (block in chapter.blocks) {
                val html = when (block) {
                    is BookBlock.Heading -> {
                        startOfSection = true
                        val tag = if (block.level <= 1) "h1" else "h2"
                        // Headings are bold already; only bold that stands out within one stays.
                        val runs = if (block.runs.all { it.bold || it.text.isBlank() }) {
                            block.runs.map { it.copy(bold = false) }
                        } else {
                            block.runs
                        }
                        "<$tag>${runsToHtml(runs)}</$tag>"
                    }
                    is BookBlock.Paragraph -> {
                        val cls = if (startOfSection) """ class="first"""" else ""
                        startOfSection = false
                        "<p$cls>${runsToHtml(block.runs)}</p>"
                    }
                    is BookBlock.SceneBreak -> {
                        startOfSection = true
                        """<p class="scene">* * *</p>"""
                    }
                    is BookBlock.Image -> {
                        imageCount++
                        val ext = if (block.image.mediaType == "image/png") "png" else "jpg"
                        val href = writer.addImage("images/img%04d.%s".format(imageCount, ext), block.image.mediaType, block.image.bytes)
                        """<div class="figure"><img src="../$href" alt=""/></div>"""
                    }
                }
                if (parts.last().length + html.length > MAX_DOC_CHARS && parts.last().isNotEmpty()) parts.add(StringBuilder())
                parts.last().append(html).append('\n')
            }
            parts.forEachIndexed { partIndex, body ->
                val suffix = if (partIndex == 0) "" else "_${partIndex + 1}"
                val href = "text/ch%03d%s.xhtml".format(chapterIndex + 1, suffix)
                writer.addDocument(
                    href,
                    document(language, chapter.title, body.toString()),
                    tocTitle = if (partIndex == 0) chapter.title else null
                )
            }
        }
    }

    internal fun runsToHtml(runs: List<TextRun>): String = buildString {
        for (run in runs) {
            val text = Xml.escape(run.text)
            when {
                run.bold && run.italic -> append("<strong><em>").append(text).append("</em></strong>")
                run.bold -> append("<strong>").append(text).append("</strong>")
                run.italic -> append("<em>").append(text).append("</em>")
                else -> append(text)
            }
        }
    }

    internal fun document(language: String, title: String, body: String): String {
        val lang = Xml.escape(language)
        return """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="$lang" xml:lang="$lang">
<head>
<meta charset="utf-8"/>
<title>${Xml.escape(title)}</title>
<link rel="stylesheet" type="text/css" href="../styles/book.css"/>
</head>
<body>
$body</body>
</html>
"""
    }
}
