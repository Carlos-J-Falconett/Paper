package com.paper.reader.core.convert.epub

import java.io.Closeable
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Writes a reflowable EPUB 3 package (with an EPUB 2 `toc.ncx` for older readers) as a stream.
 * Documents and images go into the zip as they are added, so a long book never sits in memory.
 * The package document, navigation and NCX are written by [finish].
 *
 * Layout: `mimetype` (first, stored), `META-INF/container.xml`, `OEBPS/content.opf`,
 * `OEBPS/nav.xhtml`, `OEBPS/toc.ncx`, `OEBPS/text/…`, `OEBPS/images/…`, `OEBPS/styles/…`.
 */
class EpubWriter(
    output: OutputStream,
    private val metadata: Metadata
) : Closeable {

    data class Metadata(
        val title: String,
        val author: String? = null,
        val language: String = "en",
        val identifier: String = "urn:uuid:${UUID.randomUUID()}",
        val modified: Date = Date(),
        /** Recorded as dc:source, e.g. the original PDF's name. */
        val source: String? = null,
        val pageProgressionRtl: Boolean = false
    )

    data class TocEntry(val title: String, val href: String, val level: Int = 0)

    private class ManifestItem(val id: String, val href: String, val mediaType: String, val properties: String?)

    private val zip = ZipOutputStream(output)
    private val manifest = mutableListOf<ManifestItem>()
    private val spine = mutableListOf<Pair<String, Boolean>>()
    private val toc = mutableListOf<TocEntry>()
    private val usedHrefs = HashSet<String>()
    private var coverImageId: String? = null
    private var finished = false

    init {
        // The mimetype entry must come first and must not be compressed (OCF 3.0 §4.3).
        val bytes = "application/epub+zip".toByteArray(Charsets.US_ASCII)
        val entry = ZipEntry("mimetype").apply {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = bytes.size.toLong()
            crc = CRC32().apply { update(bytes) }.value
        }
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
        zip.setMethod(ZipOutputStream.DEFLATED)
        writeEntry(
            "META-INF/container.xml",
            """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>
""".toByteArray()
        )
    }

    /** Adds a stylesheet at `OEBPS/[href]` (e.g. `styles/book.css`). */
    fun addStylesheet(href: String, css: String) {
        addItem(href, "text/css", css.toByteArray(), properties = null)
    }

    /** Adds an image at `OEBPS/[href]`. Returns its href. [isCover] marks it as the cover image. */
    fun addImage(href: String, mediaType: String, bytes: ByteArray, isCover: Boolean = false): String {
        val item = addItem(href, mediaType, bytes, properties = if (isCover) "cover-image" else null)
        if (isCover) coverImageId = item.id
        return item.href
    }

    /**
     * Adds an XHTML content document at `OEBPS/[href]` and to the reading order.
     * [tocTitle] adds a table-of-contents entry pointing at it.
     */
    fun addDocument(
        href: String,
        xhtml: String,
        tocTitle: String? = null,
        tocLevel: Int = 0,
        linear: Boolean = true,
        properties: String? = null
    ) {
        val item = addItem(href, "application/xhtml+xml", xhtml.toByteArray(Charsets.UTF_8), properties)
        spine.add(item.id to linear)
        if (tocTitle != null) toc.add(TocEntry(tocTitle, item.href, tocLevel))
    }

    /** Writes the package document and navigation, then closes the archive. */
    fun finish() {
        check(!finished) { "already finished" }
        finished = true
        val navXhtml = buildNav()
        writeEntry("OEBPS/nav.xhtml", navXhtml.toByteArray(Charsets.UTF_8))
        writeEntry("OEBPS/toc.ncx", buildNcx().toByteArray(Charsets.UTF_8))
        writeEntry("OEBPS/content.opf", buildOpf().toByteArray(Charsets.UTF_8))
        zip.finish()
        zip.close()
    }

    override fun close() {
        if (!finished) runCatching { zip.close() }
    }

    // ------------------------------------------------------------------ internals

    private fun addItem(href: String, mediaType: String, bytes: ByteArray, properties: String?): ManifestItem {
        require(href.isNotBlank() && !href.startsWith("/") && ".." !in href.split('/')) { "bad href: $href" }
        require(usedHrefs.add(href)) { "duplicate href: $href" }
        val item = ManifestItem("item${manifest.size + 1}", href, mediaType, properties)
        manifest.add(item)
        writeEntry("OEBPS/$href", bytes)
        return item
    }

    private fun writeEntry(name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun buildOpf(): String {
        val lang = Xml.escape(metadata.language)
        val modified = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(metadata.modified)
        return buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
            append("""<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid" xml:lang="$lang">""").append('\n')
            append("""  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">""").append('\n')
            append("""    <dc:identifier id="bookid">${Xml.escape(metadata.identifier)}</dc:identifier>""").append('\n')
            append("""    <dc:title>${Xml.escape(metadata.title)}</dc:title>""").append('\n')
            metadata.author?.takeIf { it.isNotBlank() }?.let {
                append("""    <dc:creator>${Xml.escape(it)}</dc:creator>""").append('\n')
            }
            append("""    <dc:language>$lang</dc:language>""").append('\n')
            metadata.source?.takeIf { it.isNotBlank() }?.let {
                append("""    <dc:source>${Xml.escape(it)}</dc:source>""").append('\n')
            }
            append("""    <meta property="dcterms:modified">$modified</meta>""").append('\n')
            append("""    <meta name="generator" content="Paper"/>""").append('\n')
            // EPUB 2 readers (and Kindle's converter) find the cover through this.
            coverImageId?.let { append("""    <meta name="cover" content="$it"/>""").append('\n') }
            append("  </metadata>\n  <manifest>\n")
            append("""    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>""").append('\n')
            append("""    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""").append('\n')
            for (item in manifest) {
                append("""    <item id="${item.id}" href="${Xml.escape(item.href)}" media-type="${item.mediaType}"""")
                item.properties?.let { append(""" properties="$it"""") }
                append("/>\n")
            }
            append("  </manifest>\n")
            val direction = if (metadata.pageProgressionRtl) """ page-progression-direction="rtl"""" else ""
            append("""  <spine toc="ncx"$direction>""").append('\n')
            for ((id, linear) in spine) {
                append("""    <itemref idref="$id"""")
                if (!linear) append(""" linear="no"""")
                append("/>\n")
            }
            append("  </spine>\n</package>\n")
        }
    }

    private fun buildNav(): String {
        val lang = Xml.escape(metadata.language)
        return buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
            append("<!DOCTYPE html>\n")
            append("""<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="$lang" xml:lang="$lang">""").append('\n')
            append("<head><meta charset=\"utf-8\"/><title>Contents</title></head>\n<body>\n")
            append("""<nav epub:type="toc" id="toc"><h1>Contents</h1>""").append('\n')
            appendNavList(this, toc, 0, 0)
            append("</nav>\n</body>\n</html>\n")
        }
    }

    /** Nested `<ol>` for entries from [start] at [level]; returns the index after the last one used. */
    private fun appendNavList(sb: StringBuilder, entries: List<TocEntry>, start: Int, level: Int): Int {
        var i = start
        sb.append("<ol>\n")
        while (i < entries.size && entries[i].level >= level) {
            val entry = entries[i]
            sb.append("""<li><a href="${Xml.escape(entry.href)}">${Xml.escape(entry.title)}</a>""")
            i++
            if (i < entries.size && entries[i].level > level) {
                sb.append('\n')
                i = appendNavList(sb, entries, i, level + 1)
            }
            sb.append("</li>\n")
        }
        sb.append("</ol>\n")
        return i
    }

    private fun buildNcx(): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("""<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">""").append('\n')
        append("<head>\n")
        append("""  <meta name="dtb:uid" content="${Xml.escape(metadata.identifier)}"/>""").append('\n')
        append("""  <meta name="dtb:depth" content="${(toc.maxOfOrNull { it.level } ?: 0) + 1}"/>""").append('\n')
        append("""  <meta name="dtb:totalPageCount" content="0"/>""").append('\n')
        append("""  <meta name="dtb:maxPageNumber" content="0"/>""").append('\n')
        append("</head>\n")
        append("<docTitle><text>${Xml.escape(metadata.title)}</text></docTitle>\n<navMap>\n")
        var order = 0
        fun points(start: Int, level: Int): Int {
            var i = start
            while (i < toc.size && toc[i].level >= level) {
                val entry = toc[i]
                order++
                append("""<navPoint id="np$order" playOrder="$order"><navLabel><text>${Xml.escape(entry.title)}</text></navLabel><content src="${Xml.escape(entry.href)}"/>""")
                i++
                if (i < toc.size && toc[i].level > level) {
                    append('\n')
                    i = points(i, level + 1)
                }
                append("</navPoint>\n")
            }
            return i
        }
        points(0, 0)
        append("</navMap>\n</ncx>\n")
    }
}

internal object Xml {
    fun escape(text: String): String {
        val sb = StringBuilder(text.length + 16)
        for (ch in text) {
            when {
                ch == '&' -> sb.append("&amp;")
                ch == '<' -> sb.append("&lt;")
                ch == '>' -> sb.append("&gt;")
                ch == '"' -> sb.append("&quot;")
                ch == '\'' -> sb.append("&#39;")
                // Characters XML 1.0 does not allow (control codes some PDFs leak into their text).
                ch < ' ' && ch != '\n' && ch != '\t' && ch != '\r' -> Unit
                ch == '￾' || ch == '￿' -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}
