package com.paper.reader.core.sources

import com.paper.reader.core.database.SourceItemRefEntity
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.FeedItemDto
import com.paper.reader.core.network.FeedItemMetaDto
import com.paper.reader.core.network.PaperJson
import kotlinx.serialization.builtins.ListSerializer
import java.security.MessageDigest

/** Turns what a connector found into catalog rows, so added servers show up like Paper's own. */
object ExternalCatalogMapper {

    data class Snapshot(val items: List<FeedItemDto>, val refs: List<SourceItemRefEntity>)

    fun snapshot(account: SourceAccount, entries: List<ExternalEntry>): Snapshot {
        val unique = entries.distinctBy { it.remoteId }
        val items = ArrayList<FeedItemDto>(unique.size)
        val refs = ArrayList<SourceItemRefEntity>(unique.size)
        for (entry in unique) {
            val id = ExternalIds.item(account.id, entry.remoteId)
            val library = libraryFor(entry)
            val readMode = readModeFor(entry, library)
            items += FeedItemDto(
                id = id,
                library = library.wireName,
                kind = if (library == ServerLibrary.MANGA) "comic" else "book",
                relPath = relPathFor(account, entry),
                seriesId = entry.seriesRemoteId?.let { ExternalIds.series(account.id, it) },
                size = entry.size.coerceAtLeast(0L),
                read = readMode,
                meta = FeedItemMetaDto(
                    title = entry.title,
                    author = entry.author,
                    format = entry.format,
                    series = entry.seriesName,
                    number = entry.number,
                    numberType = entry.numberType,
                    volume = entry.volume,
                    pages = entry.pageCount ?: entry.pages?.size
                )
            )
            refs += SourceItemRefEntity(
                itemId = id,
                accountId = account.id,
                remoteId = entry.remoteId,
                format = entry.format,
                readMode = readMode,
                fileUrl = entry.fileUrl,
                pageUrlTemplate = entry.pageUrlTemplate,
                pagesJson = entry.pages?.let { PaperJson.instance.encodeToString(PAGES, it) },
                coverUrl = entry.coverUrl,
                pageCount = entry.pageCount ?: entry.pages?.size
            )
        }
        return Snapshot(items, refs)
    }

    fun decodePages(json: String?): List<ExternalPage>? =
        json?.let { runCatching { PaperJson.instance.decodeFromString(PAGES, it) }.getOrNull() }

    /** Comic files always go to Manga; otherwise the server's library name decides, then the format. */
    fun libraryFor(entry: ExternalEntry): ServerLibrary {
        val format = entry.format.lowercase()
        if (format in COMIC_FORMATS) return ServerLibrary.MANGA
        val named = entry.shelfNames.firstNotNullOfOrNull(::libraryForName)
        return when {
            format == "epub" && named == ServerLibrary.MANGA && entry.pageUrlTemplate != null -> ServerLibrary.MANGA
            format == "pdf" && named == ServerLibrary.MANGA -> ServerLibrary.MANGA
            else -> ServerLibrary.BOOKS
        }
    }

    /**
     * Pages stream when the server serves page images; EPUBs open from the downloaded file; other
     * files (CBZ, PDF without page images…) are downloaded first, then opened.
     */
    fun readModeFor(entry: ExternalEntry, library: ServerLibrary): String? {
        val format = entry.format.lowercase()
        val hasPages = entry.pageUrlTemplate != null || !entry.pages.isNullOrEmpty()
        return when {
            format == "epub" && library == ServerLibrary.BOOKS -> if (entry.fileUrl != null) "epub" else null
            hasPages -> "pages"
            format == "epub" && entry.fileUrl != null -> "epub"
            else -> null
        }
    }

    /** Where a download is stored: one folder per server, then the series. Unique per item. */
    fun relPathFor(account: SourceAccount, entry: ExternalEntry): String {
        val folder = safe(account.name.ifBlank { account.type }) + "-" + account.id
        val series = entry.seriesName?.let(::safe)?.takeIf { it.isNotBlank() }
        val name = safe(entry.title).ifBlank { "Untitled" }.take(80) + " [" + shortHash(entry.remoteId) + "]"
        val file = if (entry.format == "images") name else "$name.${entry.format}"
        return listOfNotNull(folder, series, file).joinToString("/")
    }

    private fun safe(s: String) = s.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), " ").replace(Regex("""\s+"""), " ").trim().trim('.')

    private fun shortHash(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).take(4).joinToString("") { "%02x".format(it) }

    private val PAGES = ListSerializer(ExternalPage.serializer())
}
