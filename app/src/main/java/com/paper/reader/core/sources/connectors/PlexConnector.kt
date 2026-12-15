package com.paper.reader.core.sources.connectors

import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.network.ServerException
import com.paper.reader.core.sources.ExternalEntry
import com.paper.reader.core.sources.ExternalPage
import com.paper.reader.core.sources.SourceAccount
import com.paper.reader.core.sources.SourceConnector
import com.paper.reader.core.sources.SourceTransport
import com.paper.reader.core.sources.TitleNumbers
import com.paper.reader.core.sources.arr
import com.paper.reader.core.sources.child
import com.paper.reader.core.sources.long
import com.paper.reader.core.sources.num
import com.paper.reader.core.sources.obj
import com.paper.reader.core.sources.objects
import com.paper.reader.core.sources.parseJson
import com.paper.reader.core.sources.str
import okhttp3.FormBody
import kotlinx.serialization.json.JsonObject

/**
 * Plex has no book or comic library type, so Paper reads comics kept in a Photos library: each
 * top-level album is a series and each album holding pictures is a chapter (a series album with
 * pictures directly inside is a one-chapter series). Signs in with a Plex account or a token;
 * a blank address finds the account's server through plex.tv.
 */
class PlexConnector(
    account: SourceAccount,
    secret: String,
    transport: SourceTransport,
    private val plexTvBase: String = PLEX_TV
) : SourceConnector(account, secret, transport) {

    @Volatile private var accountToken: String? = null
    @Volatile private var serverToken: String? = null
    @Volatile private var serverUrl: String? = base.takeIf { it.isNotBlank() }

    override val resolvedBaseUrl: String get() = serverUrl ?: base
    override val canRelogin: Boolean get() = account.username.isNotBlank()

    override fun invalidateLogin() {
        accountToken = null
        serverToken = null
    }

    private val clientHeaders = mapOf(
        "Accept" to "application/json",
        "X-Plex-Client-Identifier" to "paper-${account.id}",
        "X-Plex-Product" to "Paper",
        "X-Plex-Version" to "1.0"
    )

    private suspend fun signIn(): String {
        accountToken?.let { return it }
        val token = if (account.username.isBlank()) {
            secret.trim().ifBlank { throw ServerException.SourceUnavailable(account.id, "Enter your Plex token or sign in.") }
        } else {
            val body = FormBody.Builder().add("login", account.username).add("password", secret).build()
            val response = parseJson(
                transport.send("$plexTvBase/api/v2/users/signin", "POST", body, clientHeaders, account.id, name), name
            ).obj()
            response.str("authToken")
                ?: throw ServerException.SourceUnavailable(account.id, "Plex didn't accept the sign-in.", unauthorized = true)
        }
        accountToken = token
        return token
    }

    /** Finds the server address (when none was entered) and the token that server accepts. */
    private suspend fun connect(): Pair<String, String> {
        val token = signIn()
        val known = serverUrl
        if (known != null) return known to (serverToken ?: token)
        val resources = parseJson(
            transport.get(
                "$plexTvBase/api/v2/resources?includeHttps=1",
                clientHeaders + ("X-Plex-Token" to token), account.id, name
            ),
            name
        ).arr().orEmpty().mapNotNull { it.obj() }
        val server = resources.firstOrNull { it.str("provides").orEmpty().contains("server") }
            ?: throw ServerException.SourceUnavailable(account.id, "No Plex Media Server found on this account.")
        val connections = server.objects("connections").filter { it.str("protocol") == "https" }
        val pick = connections.firstOrNull { it.child("local")?.toString() == "true" && it.child("relay")?.toString() != "true" }
            ?: connections.firstOrNull { it.child("relay")?.toString() != "true" }
            ?: connections.firstOrNull()
            ?: throw ServerException.SourceUnavailable(account.id, "Your Plex server has no secure (https) connection.")
        val url = pick.str("uri")!!.trimEnd('/')
        serverUrl = url
        serverToken = server.str("accessToken") ?: token
        return url to serverToken!!
    }

    override suspend fun authHeaders(): Map<String, String> = clientHeaders + ("X-Plex-Token" to connect().second)

    private suspend fun server(): String = connect().first

    private suspend fun photoSections(): List<Pair<String, String>> {
        val root = parseJson(getText("${server()}/library/sections"), name).obj().child("MediaContainer").obj()
        return root.objects("Directory")
            .filter { it.str("type") == "photo" }
            .mapNotNull { d -> d.str("key")?.let { it to (d.str("title") ?: "Photos") } }
    }

    override suspend fun test(): String {
        val sections = photoSections()
        if (sections.isEmpty()) return "Signed in, but there's no Photos library to read comics from"
        return sections.joinToString(prefix = "Photos libraries: ") { it.second }
    }

    override suspend fun fetchCatalog(): List<ExternalEntry> {
        val server = server()
        val entries = ArrayList<ExternalEntry>()
        for ((sectionKey, sectionName) in photoSections()) {
            for (album in children("$server/library/sections/$sectionKey/all")) {
                if (!album.isAlbum()) continue
                val albumKey = album.str("ratingKey") ?: continue
                walk(server, album, listOf(album.str("title") ?: "Untitled"), albumKey, album.str("thumb"), sectionName, entries, 0)
            }
        }
        return entries
    }

    private suspend fun walk(
        server: String,
        album: JsonObject,
        path: List<String>,
        seriesKey: String,
        seriesThumb: String?,
        sectionName: String,
        out: MutableList<ExternalEntry>,
        depth: Int
    ) {
        val key = album.str("key") ?: return
        val kids = children(server + key)
        val photos = kids.filter { it.isPhoto() }
            .sortedWith(compareBy(NaturalOrder.stringComparator) { it.fileName() })
        if (photos.isNotEmpty()) {
            val chapterName = path.drop(1).joinToString(" · ")
            val numbers = TitleNumbers.parse(chapterName.ifBlank { path.first() })
            out += ExternalEntry(
                remoteId = album.str("ratingKey") ?: key,
                title = chapterName.ifBlank { path.first() },
                format = "images",
                seriesRemoteId = "album:$seriesKey",
                seriesName = path.first(),
                number = numbers.number ?: if (chapterName.isBlank()) 1.0 else null,
                numberType = numbers.numberType,
                volume = numbers.volume,
                pageCount = photos.size,
                size = photos.sumOf { p -> p.parts().sumOf { it.long("size") ?: 0L } },
                pages = photos.mapNotNull { p ->
                    val media = p.objects("Media").firstOrNull()
                    val partKey = p.parts().firstOrNull()?.str("key") ?: return@mapNotNull null
                    ExternalPage(server + partKey, media.num("width")?.toInt(), media.num("height")?.toInt())
                },
                coverUrl = (album.str("thumb") ?: seriesThumb)?.let { server + it },
                shelfNames = listOf(sectionName)
            )
        }
        if (depth >= MAX_DEPTH) return
        for (sub in kids.filter { it.isAlbum() }) {
            walk(server, sub, path + (sub.str("title") ?: "Untitled"), seriesKey, seriesThumb, sectionName, out, depth + 1)
        }
    }

    private suspend fun children(url: String): List<JsonObject> {
        val container = parseJson(getText(url), name).obj().child("MediaContainer").obj()
        return container.objects("Metadata") + container.objects("Directory")
    }

    private fun JsonObject.parts(): List<JsonObject> = objects("Media").flatMap { it.objects("Part") }
    private fun JsonObject.isPhoto(): Boolean = objects("Media").isNotEmpty() && (str("type") ?: "photo") == "photo"
    private fun JsonObject.isAlbum(): Boolean = objects("Media").isEmpty() && str("key").orEmpty().endsWith("/children")
    private fun JsonObject.fileName(): String =
        parts().firstOrNull()?.str("file")?.substringAfterLast('/') ?: str("title").orEmpty()

    companion object {
        const val PLEX_TV = "https://plex.tv"
        private const val MAX_DEPTH = 4
    }
}
