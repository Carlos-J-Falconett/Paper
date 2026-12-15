package com.paper.reader.core.storage

import android.content.Context
import com.paper.reader.core.model.ChapterKind
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File

/**
 * The title a book carries inside itself: EPUB `dc:title`, the PDF document-info Title, or a
 * CBZ's `ComicInfo.xml` Title. Books added from the phone are named after it, so a file called
 * `dune_v2_final.epub` shows (and is saved) as "Dune".
 */
object EmbeddedTitle {

    fun read(context: Context, kind: ChapterKind, file: File): String? = runCatching {
        when (kind) {
            ChapterKind.EPUB -> LocalEpubPackage.inspect(file).title
            ChapterKind.PDF -> pdfTitle(context, file)
            ChapterKind.CBZ -> SafeZipArchive(file).use { zip ->
                val entry = zip.listAllSafeFileEntries().firstOrNull { it.name.substringAfterLast('/').equals("ComicInfo.xml", true) }
                    ?: return@use null
                comicInfoTitle(String(zip.readEntryBytes(entry.name, 256L * 1024), Charsets.UTF_8))
            }
            else -> null
        }
    }.getOrNull()?.let(::clean)

    private fun pdfTitle(context: Context, file: File): String? {
        PDFBoxResourceLoader.init(context.applicationContext)
        return PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly().setTempDir(context.cacheDir)).use {
            it.documentInformation?.title
        }
    }

    internal fun comicInfoTitle(xml: String): String? =
        Regex("""<Title>\s*([^<]*?)\s*</Title>""", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)
            ?.replace("&amp;", "&")?.replace("&lt;", "<")?.replace("&gt;", ">")?.replace("&quot;", "\"")?.replace("&apos;", "'")

    /** The title, or null when it's empty or only a placeholder that tells nothing about the book. */
    fun clean(raw: String): String? {
        var t = raw.replace(Regex("""\s+"""), " ").trim()
        // Word/Acrobat put these in front of the real title.
        t = t.replace(Regex("""^(Microsoft Word|Microsoft PowerPoint|Untitled document)\s*-\s*""", RegexOption.IGNORE_CASE), "").trim()
        if (t.length < 2 || t.length > 200) return null
        val lower = t.lowercase()
        if (lower in PLACEHOLDERS) return null
        if (Regex("""^[\d\s._-]+$""").matches(t)) return null
        // A file name rather than a title (often what converters leave behind).
        if (Regex("""\.(docx?|pdf|epub|indd|rtf|txt|odt|cbz|cbr|zip|qxd|html?|jpe?g|png|gif|webp|bmp|tiff?)$""", RegexOption.IGNORE_CASE).containsMatchIn(t)) return null
        if (looksLikePath(t)) return null
        return t
    }

    /** "C:\Users\…", "/home/…", "\\server\…": a file location that a converter left in the title. */
    fun looksLikePath(t: String): Boolean =
        Regex("""^[A-Za-z]:[\\/]""").containsMatchIn(t) ||
            t.startsWith("\\\\") ||
            Regex("""^/(home|users|mnt|storage|sdcard|var|tmp|private)/""", RegexOption.IGNORE_CASE).containsMatchIn(t) ||
            t.count { it == '\\' } >= 2

    /**
     * The title to show for a server item: the server's title, unless it's a placeholder or a file
     * path, in which case the server's file name (without extension) stands in.
     */
    fun forServerItem(title: String, relPath: String): String {
        clean(title)?.let { return it }
        val name = relPath.trimEnd('/').substringAfterLast('/')
        val stem = name.replace(Regex("""\.[A-Za-z][A-Za-z0-9]{1,4}$"""), "").trim()
        return stem.ifBlank { title }
    }

    /**
     * The author for a server item, dropping one that only came from the same broken metadata —
     * e.g. "Gavin" when the title is "C:\Users\Gavin\…".
     */
    fun authorForServerItem(author: String?, title: String): String? {
        val a = author?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (looksLikePath(a)) return null
        if (looksLikePath(title)) {
            val segments = title.split('\\', '/').map { it.trim().lowercase() }
            if (a.lowercase() in segments) return null
        }
        return a
    }

    private val PLACEHOLDERS = setOf(
        "untitled", "unknown", "no title", "title", "document", "book", "ebook", "e-book", "none", "null",
        "[no title]", "(untitled)", "pdf", "epub", "cover"
    )
}
