package com.paper.reader.core.sources.connectors

import com.paper.reader.core.network.ServerException
import com.paper.reader.core.sources.ExternalEntry
import com.paper.reader.core.sources.SourceAccount
import com.paper.reader.core.sources.SourceConnector
import com.paper.reader.core.sources.SourceTransport
import com.paper.reader.core.sources.TitleNumbers
import com.paper.reader.core.sources.child
import com.paper.reader.core.sources.long
import com.paper.reader.core.sources.num
import com.paper.reader.core.sources.obj
import com.paper.reader.core.sources.objects
import com.paper.reader.core.sources.parseJson
import com.paper.reader.core.sources.str
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder

/**
 * Jellyfin and Emby "Books" libraries. Signs in with username + password, or uses an API key
 * when the username is blank. Files are read after downloading them.
 */
class JellyfinConnector(
    account: SourceAccount,
    secret: String,
    transport: SourceTransport,
    private val emby: Boolean
) : SourceConnector(account, secret, transport) {

    @Volatile private var accessToken: String? = null
    @Volatile private var userId: String? = null

    override val canRelogin: Boolean get() = account.username.isNotBlank()

    override fun invalidateLogin() {
        accessToken = null
    }

    private fun authValue(token: String?): String = buildString {
        append("MediaBrowser Client=\"Paper\", Device=\"Android\", DeviceId=\"paper-${account.id}\", Version=\"1.0\"")
        if (token != null) append(", Token=\"$token\"")
    }

    override suspend fun authHeaders(): Map<String, String> {
        val token = if (account.username.isBlank()) secret.trim() else login()
        return mapOf(
            "Authorization" to authValue(token),
            "X-Emby-Authorization" to authValue(token),
            "X-Emby-Token" to token
        )
    }

    private suspend fun login(): String {
        accessToken?.let { return it }
        requireBase()
        val body = buildJsonObject {
            put("Username", account.username)
            put("Pw", secret)
        }.toString().toRequestBody("application/json".toMediaType())
        val headers = mapOf("Authorization" to authValue(null), "X-Emby-Authorization" to authValue(null))
        val response = parseJson(
            transport.send("$base/Users/AuthenticateByName", "POST", body, headers, account.id, name), name
        ).obj()
        val token = response.str("AccessToken")
            ?: throw ServerException.SourceUnavailable(account.id, "$name didn't accept the sign-in.", unauthorized = true)
        userId = response.child("User").obj().str("Id")
        accessToken = token
        return token
    }

    private suspend fun bookLibraries(): List<Pair<String, String>> {
        authHeaders()
        val uid = userId
        val raw = if (uid != null) getText("$base/Users/$uid/Views") else getText("$base/Library/MediaFolders")
        return parseJson(raw, name).obj().objects("Items")
            .filter { it.str("CollectionType").equals("books", ignoreCase = true) }
            .mapNotNull { lib -> lib.str("Id")?.let { it to (lib.str("Name") ?: "Books") } }
    }

    override suspend fun test(): String {
        requireBase()
        val libraries = bookLibraries()
        if (libraries.isEmpty()) return "Signed in, but there's no Books library"
        return libraries.joinToString(prefix = "Books libraries: ") { it.second }
    }

    override suspend fun fetchCatalog(): List<ExternalEntry> {
        requireBase()
        val entries = ArrayList<ExternalEntry>()
        for ((libraryId, libraryName) in bookLibraries()) {
            val folders = HashMap<String, String>()
            pages(libraryId, "Folder", "ParentId") { f ->
                val id = f.str("Id") ?: return@pages
                folders[id] = f.str("Name").orEmpty()
            }
            pages(libraryId, "Book", "Path,MediaSources,ParentId,SeriesName") { b ->
                val id = b.str("Id") ?: return@pages
                val source = b.objects("MediaSources").firstOrNull()
                val path = b.str("Path") ?: source.str("Path")
                val format = path?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.length in 2..5 }
                    ?: source.str("Container")?.lowercase()
                    ?: b.str("Container")?.lowercase()
                    ?: "epub"
                val parentId = b.str("ParentId")
                val folderSeries = parentId?.takeIf { it != libraryId }?.let { folders[it] }
                val seriesName = b.str("SeriesName") ?: folderSeries
                val title = b.str("Name") ?: path?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Untitled"
                val numbers = TitleNumbers.parse(path?.substringAfterLast('/') ?: title)
                entries += ExternalEntry(
                    remoteId = id,
                    title = title,
                    format = format,
                    seriesRemoteId = when {
                        b.str("SeriesName") != null -> "series:" + b.str("SeriesName")!!.lowercase()
                        folderSeries != null -> "folder:$parentId"
                        else -> null
                    },
                    seriesName = seriesName,
                    number = b.num("IndexNumber") ?: numbers.number,
                    numberType = numbers.numberType,
                    volume = b.num("ParentIndexNumber") ?: numbers.volume,
                    size = source.long("Size") ?: 0L,
                    fileUrl = "$base/Items/$id/Download",
                    coverUrl = "$base/Items/$id/Images/Primary?maxWidth=600",
                    shelfNames = listOf(libraryName)
                )
            }
        }
        return entries
    }

    private suspend fun pages(
        parentId: String,
        type: String,
        fields: String,
        onItem: (kotlinx.serialization.json.JsonObject) -> Unit
    ) {
        var start = 0
        while (true) {
            val uid = userId
            val query = "ParentId=${enc(parentId)}&Recursive=true&IncludeItemTypes=$type&Fields=$fields" +
                "&StartIndex=$start&Limit=$PAGE_SIZE"
            val url = when {
                uid == null -> "$base/Items?$query"
                emby -> "$base/Users/$uid/Items?$query"
                else -> "$base/Items?$query&userId=$uid"
            }
            val page = parseJson(getText(url), name).obj()
            val items = page.objects("Items")
            items.forEach(onItem)
            start += items.size
            val total = page.long("TotalRecordCount") ?: start.toLong()
            if (items.isEmpty() || start >= total) break
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    companion object {
        private const val PAGE_SIZE = 500
    }
}
