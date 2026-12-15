package com.paper.reader.core.sources.connectors

import com.paper.reader.core.sources.ExternalEntry
import com.paper.reader.core.sources.ExternalPage
import com.paper.reader.core.sources.SourceAccount
import com.paper.reader.core.sources.SourceConnector
import com.paper.reader.core.sources.SourceTransport
import com.paper.reader.core.sources.arr
import com.paper.reader.core.sources.bool
import com.paper.reader.core.sources.child
import com.paper.reader.core.sources.long
import com.paper.reader.core.sources.num
import com.paper.reader.core.sources.obj
import com.paper.reader.core.sources.objects
import com.paper.reader.core.sources.parseJson
import com.paper.reader.core.sources.str

/**
 * Komga REST API v1. Signs in with Basic auth, or with an API key (`X-API-Key`) when the username
 * is blank. Pages stream from `/api/v1/books/{id}/pages/{n}` (1-based).
 */
class KomgaConnector(account: SourceAccount, secret: String, transport: SourceTransport) :
    SourceConnector(account, secret, transport) {

    override suspend fun authHeaders(): Map<String, String> =
        if (account.username.isBlank()) mapOf("X-API-Key" to secret) else basicAuth()

    override suspend fun test(): String {
        requireBase()
        val libraries = parseJson(getText("$base/api/v1/libraries"), name).arr().orEmpty()
        return "${libraries.size} ${if (libraries.size == 1) "library" else "libraries"}"
    }

    override suspend fun fetchCatalog(): List<ExternalEntry> {
        requireBase()
        val libraryNames = parseJson(getText("$base/api/v1/libraries"), name).arr().orEmpty()
            .mapNotNull { it.obj() }
            .associate { it.str("id").orEmpty() to it.str("name").orEmpty() }
        val seriesTitles = HashMap<String, String>()
        pages("$base/api/v1/series") { s ->
            val id = s.str("id") ?: return@pages
            seriesTitles[id] = s.child("metadata").obj().str("title") ?: s.str("name").orEmpty()
        }
        val entries = ArrayList<ExternalEntry>()
        pages("$base/api/v1/books") { b ->
            if (b.bool("deleted") == true) return@pages
            val id = b.str("id") ?: return@pages
            val media = b.child("media").obj()
            val status = media.str("status")
            if (status != null && status != "READY" && status != "OUTDATED") return@pages
            val metadata = b.child("metadata").obj()
            val format = formatFor(media.str("mediaType"), b.str("url"))
            val isEpubText = media.str("mediaProfile") == "EPUB" || (format == "epub" && media.str("mediaProfile") == null)
            val seriesId = b.str("seriesId")
            entries += ExternalEntry(
                remoteId = id,
                title = metadata.str("title") ?: b.str("name") ?: "Untitled",
                format = format,
                author = metadata.objects("authors")
                    .firstOrNull { it.str("role") in setOf("writer", "author", null) }
                    ?.str("name"),
                seriesRemoteId = seriesId,
                seriesName = seriesId?.let { seriesTitles[it] } ?: b.str("seriesTitle"),
                number = metadata.num("numberSort") ?: metadata.str("number")?.toDoubleOrNull() ?: b.num("number"),
                pageCount = media.long("pagesCount")?.toInt(),
                size = b.long("sizeBytes") ?: 0L,
                fileUrl = "$base/api/v1/books/$id/file",
                pageUrlTemplate = if (isEpubText) null else "$base/api/v1/books/$id/pages/{page1}",
                coverUrl = "$base/api/v1/books/$id/thumbnail",
                shelfNames = listOfNotNull(libraryNames[b.str("libraryId")])
            )
        }
        return entries
    }

    override suspend fun pageSizes(remoteId: String): List<ExternalPage>? =
        parseJson(getText("$base/api/v1/books/$remoteId/pages"), name).arr()?.mapNotNull { el ->
            val p = el.obj() ?: return@mapNotNull null
            ExternalPage(url = "", width = p.num("width")?.toInt(), height = p.num("height")?.toInt())
        }

    /** Walks Komga's paged list endpoints (`content` + `last`). */
    private suspend fun pages(url: String, onItem: (kotlinx.serialization.json.JsonObject) -> Unit) {
        var page = 0
        while (page < MAX_PAGES) {
            val body = parseJson(getText("$url?page=$page&size=$PAGE_SIZE&unpaged=false"), name).obj()
            val content = body.objects("content")
            content.forEach(onItem)
            if (content.isEmpty() || body.bool("last") != false) break
            page++
        }
    }

    companion object {
        private const val PAGE_SIZE = 500
        private const val MAX_PAGES = 2_000

        fun formatFor(mediaType: String?, url: String?): String {
            val mt = mediaType.orEmpty().lowercase()
            return when {
                "epub" in mt -> "epub"
                "pdf" in mt -> "pdf"
                "rar" in mt -> "cbr"
                "7z" in mt -> "cb7"
                "zip" in mt -> "cbz"
                else -> url?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.length in 2..5 } ?: "cbz"
            }
        }
    }
}
