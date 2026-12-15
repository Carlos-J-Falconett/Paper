package com.paper.reader.core.sources.connectors

import com.paper.reader.core.network.ServerException
import com.paper.reader.core.sources.ExternalEntry
import com.paper.reader.core.sources.SourceAccount
import com.paper.reader.core.sources.SourceConnector
import com.paper.reader.core.sources.SourceTransport
import com.paper.reader.core.sources.TitleNumbers
import com.paper.reader.core.sources.child
import com.paper.reader.core.sources.long
import com.paper.reader.core.sources.obj
import com.paper.reader.core.sources.objects
import com.paper.reader.core.sources.parseJson
import com.paper.reader.core.sources.str
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The ebooks in Audiobookshelf book libraries (audio-only items are skipped). Signs in with
 * username + password, or uses an API token when the username is blank.
 */
class AudiobookshelfConnector(account: SourceAccount, secret: String, transport: SourceTransport) :
    SourceConnector(account, secret, transport) {

    @Volatile private var token: String? = null

    override val canRelogin: Boolean get() = account.username.isNotBlank()

    override fun invalidateLogin() {
        token = null
    }

    override suspend fun authHeaders(): Map<String, String> = mapOf("Authorization" to "Bearer ${login()}")

    private suspend fun login(): String {
        if (account.username.isBlank()) return secret.trim()
        token?.let { return it }
        requireBase()
        val body = buildJsonObject {
            put("username", account.username)
            put("password", secret)
        }.toString().toRequestBody("application/json".toMediaType())
        val user = parseJson(
            transport.send("$base/login", "POST", body, mapOf("x-return-tokens" to "true"), account.id, name), name
        ).obj().child("user").obj()
        val t = user.str("accessToken") ?: user.str("token")
            ?: throw ServerException.SourceUnavailable(account.id, "$name didn't accept the sign-in.", unauthorized = true)
        token = t
        return t
    }

    private suspend fun bookLibraries(): List<Pair<String, String>> =
        parseJson(getText("$base/api/libraries"), name).obj().objects("libraries")
            .filter { (it.str("mediaType") ?: "book") == "book" }
            .mapNotNull { l -> l.str("id")?.let { it to (l.str("name") ?: "Books") } }

    override suspend fun test(): String {
        requireBase()
        val libraries = bookLibraries()
        if (libraries.isEmpty()) return "Signed in, but there's no book library"
        return libraries.joinToString(prefix = "Libraries: ") { it.second }
    }

    override suspend fun fetchCatalog(): List<ExternalEntry> {
        requireBase()
        val entries = ArrayList<ExternalEntry>()
        for ((libraryId, libraryName) in bookLibraries()) {
            var page = 0
            while (page < MAX_PAGES) {
                val body = parseJson(getText("$base/api/libraries/$libraryId/items?limit=$PAGE_SIZE&page=$page&minified=1"), name).obj()
                val results = body.objects("results")
                for (item in results) {
                    val id = item.str("id") ?: continue
                    val media = item.child("media").obj()
                    val ebookFile = media.child("ebookFile").obj()
                    val format = (media.str("ebookFormat") ?: ebookFile.str("ebookFormat"))?.lowercase() ?: continue
                    val metadata = media.child("metadata").obj()
                    val title = metadata.str("title") ?: "Untitled"
                    val (seriesName, seriesNumber) = splitSeries(metadata.str("seriesName"))
                    entries += ExternalEntry(
                        remoteId = id,
                        title = title,
                        format = format,
                        author = metadata.str("authorName"),
                        seriesRemoteId = seriesName?.let { "series:" + it.lowercase() },
                        seriesName = seriesName,
                        number = seriesNumber ?: TitleNumbers.parse(title).number,
                        size = ebookFile.child("metadata").obj().long("size") ?: 0L,
                        fileUrl = "$base/api/items/$id/ebook",
                        coverUrl = "$base/api/items/$id/cover?width=600",
                        shelfNames = listOf(libraryName)
                    )
                }
                val total = body.long("total") ?: 0L
                page++
                if (results.isEmpty() || page.toLong() * PAGE_SIZE >= total) break
            }
        }
        return entries
    }

    companion object {
        private const val PAGE_SIZE = 200
        private const val MAX_PAGES = 1_000

        /** "Mistborn #2, Cosmere #5" → ("Mistborn", 2.0). */
        fun splitSeries(raw: String?): Pair<String?, Double?> {
            val first = raw?.split(',')?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() } ?: return null to null
            val hash = first.lastIndexOf(" #")
            if (hash < 0) return first to null
            return first.substring(0, hash).trim() to first.substring(hash + 2).trim().toDoubleOrNull()
        }
    }
}
