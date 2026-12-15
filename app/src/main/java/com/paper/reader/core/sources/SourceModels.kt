package com.paper.reader.core.sources

import com.paper.reader.core.model.ServerLibrary
import kotlinx.serialization.Serializable

/** How a server type signs in. Drives which fields the add-server form shows. */
enum class SourceAuth {
    /** Username + password, or an API key in the secret field when the username is left blank. */
    USER_PASSWORD_OR_KEY,
    /** API key / token only. */
    KEY_ONLY,
    /** Optional username + password (open catalogs need none). */
    OPTIONAL_USER_PASSWORD
}

/**
 * Every kind of server Paper can read from besides its own Paper Media Server. Wire names are
 * stored in saved accounts, so never rename them.
 */
enum class SourceType(
    val wireName: String,
    val displayName: String,
    val blurb: String,
    val auth: SourceAuth,
    val urlHint: String,
    val secretLabel: String = "Password"
) {
    KOMGA(
        "komga", "Komga",
        "Comics, manga and ebooks. Pages stream straight from the server.",
        SourceAuth.USER_PASSWORD_OR_KEY, "https://komga.example.com",
        secretLabel = "Password or API key"
    ),
    KAVITA(
        "kavita", "Kavita",
        "Manga, comics and books. Uses your Kavita API key (User Settings → 3rd Party Clients).",
        SourceAuth.KEY_ONLY, "https://kavita.example.com",
        secretLabel = "API key"
    ),
    JELLYFIN(
        "jellyfin", "Jellyfin",
        "Books libraries: EPUB, PDF and CBZ files.",
        SourceAuth.USER_PASSWORD_OR_KEY, "https://jellyfin.example.com",
        secretLabel = "Password or API key"
    ),
    EMBY(
        "emby", "Emby",
        "Books libraries: EPUB, PDF and CBZ files.",
        SourceAuth.USER_PASSWORD_OR_KEY, "https://emby.example.com",
        secretLabel = "Password or API key"
    ),
    PLEX(
        "plex", "Plex",
        "Plex has no book libraries, so Paper reads comics kept in a Photos library: " +
            "one album per series, one sub-album per chapter. Leave the address blank to find your server automatically.",
        SourceAuth.USER_PASSWORD_OR_KEY, "https://192-168-1-5.abc123.plex.direct:32400",
        secretLabel = "Password or Plex token"
    ),
    AUDIOBOOKSHELF(
        "audiobookshelf", "Audiobookshelf",
        "The ebooks in your book libraries (EPUB, PDF, CBZ).",
        SourceAuth.USER_PASSWORD_OR_KEY, "https://abs.example.com",
        secretLabel = "Password or API token"
    ),
    OPDS(
        "opds", "OPDS Catalog",
        "Calibre, Calibre-Web, Stump, Ubooquity, COPS, Codex and any other OPDS feed. " +
            "Use the catalog address, such as https://host/opds.",
        SourceAuth.OPTIONAL_USER_PASSWORD, "https://calibre.example.com/opds"
    ),
    WEBDAV(
        "webdav", "Nextcloud / WebDAV",
        "Book and comic files in a folder on Nextcloud, ownCloud, a NAS, or any WebDAV share.",
        SourceAuth.OPTIONAL_USER_PASSWORD, "https://cloud.example.com/remote.php/dav/files/me/Books",
        secretLabel = "Password or app password"
    );

    companion object {
        fun fromWire(value: String?): SourceType? = entries.firstOrNull { it.wireName == value }
    }
}

/** A server the user added. The password/key lives in the encrypted [com.paper.reader.core.settings.TokenStore]. */
@Serializable
data class SourceAccount(
    val id: String,
    val type: String,
    val name: String,
    val baseUrl: String,
    val username: String = "",
    val enabled: Boolean = true
) {
    val sourceType: SourceType? get() = SourceType.fromWire(type)
    val secretKey: String get() = "source.$id"
}

/** Live state of one added server, shown in Settings. */
data class SourceStatus(
    val reachable: Boolean? = null,
    val syncing: Boolean = false,
    val lastSyncedAtEpochMillis: Long? = null,
    val itemCount: Int = 0,
    val error: String? = null
)

/** One page of a title whose pages are listed individually (Plex photos). */
@Serializable
data class ExternalPage(
    val url: String,
    val width: Int? = null,
    val height: Int? = null
)

/** A readable title as a connector found it, before it becomes a catalog row. */
data class ExternalEntry(
    val remoteId: String,
    val title: String,
    val format: String,
    val author: String? = null,
    val seriesRemoteId: String? = null,
    val seriesName: String? = null,
    val number: Double? = null,
    val numberType: String? = null,
    val volume: Double? = null,
    val pageCount: Int? = null,
    val size: Long = 0L,
    /** Whole-file download address. */
    val fileUrl: String? = null,
    /** Page image address with `{page0}`, `{page1}` (0- or 1-based page) and optional `{width}`. */
    val pageUrlTemplate: String? = null,
    /** Explicit page list, for servers without a page address pattern. */
    val pages: List<ExternalPage>? = null,
    val coverUrl: String? = null,
    /** Library or collection names this title sits under, used to tell books from comics. */
    val shelfNames: List<String> = emptyList()
)

/** Catalog item ids for added servers: `ext:<account id>:<server's own id>`. */
object ExternalIds {
    private const val PREFIX = "ext:"

    fun item(accountId: String, remoteId: String) = "$PREFIX$accountId:$remoteId"
    fun series(accountId: String, remoteSeriesId: String) = "$PREFIX$accountId:s:$remoteSeriesId"
    fun accountPrefix(accountId: String) = "$PREFIX$accountId:"

    fun isExternal(id: String?): Boolean = id?.startsWith(PREFIX) == true

    fun accountOf(id: String?): String? {
        if (!isExternal(id)) return null
        return id!!.removePrefix(PREFIX).substringBefore(':').takeIf { it.isNotBlank() }
    }
}

/** Formats a comic reader opens as pages. */
internal val COMIC_FORMATS = setOf("cbz", "cbr", "cb7", "cbt", "zip", "rar", "images")

internal fun libraryForName(name: String): ServerLibrary? {
    val n = name.lowercase()
    return when {
        Regex("""manga|comic|manhwa|manhua|webtoon|graphic novel|bande|bd\b""").containsMatchIn(n) -> ServerLibrary.MANGA
        Regex("""book|novel|ebook|epub|fiction|literature|library of""").containsMatchIn(n) -> ServerLibrary.BOOKS
        else -> null
    }
}
