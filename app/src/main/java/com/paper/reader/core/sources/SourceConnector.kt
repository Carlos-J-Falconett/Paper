package com.paper.reader.core.sources

import com.paper.reader.core.network.ServerException
import com.paper.reader.core.sources.connectors.AudiobookshelfConnector
import com.paper.reader.core.sources.connectors.JellyfinConnector
import com.paper.reader.core.sources.connectors.KomgaConnector
import com.paper.reader.core.sources.connectors.OpdsConnector
import com.paper.reader.core.sources.connectors.PlexConnector
import com.paper.reader.core.sources.connectors.WebDavConnector
import okhttp3.Credentials

/**
 * Speaks one server's API: checks the connection, lists every readable title, and signs requests
 * for pages, covers and files.
 */
abstract class SourceConnector(
    val account: SourceAccount,
    protected val secret: String,
    protected val transport: SourceTransport
) {
    protected val base: String = account.baseUrl.trim().trimEnd('/')
    protected val name: String get() = account.name.ifBlank { account.sourceType?.displayName ?: "Server" }

    /** Checks the address and sign-in. Returns a short summary such as "3 libraries". */
    abstract suspend fun test(): String

    /** Every readable title on the server, as a full snapshot. */
    abstract suspend fun fetchCatalog(): List<ExternalEntry>

    /** Page sizes for a paged title when the catalog didn't include them; `null` when unknown. */
    open suspend fun pageSizes(remoteId: String): List<ExternalPage>? = null

    /** Headers that authenticate a request. May sign in first. */
    open suspend fun authHeaders(): Map<String, String> = emptyMap()

    /** Forgets a cached sign-in so the next request signs in again. */
    protected open fun invalidateLogin() {}

    /** Address the account resolved to (Plex finds its server); saved back on the account. */
    open val resolvedBaseUrl: String get() = base

    suspend fun getText(url: String): String = withRelogin { transport.get(url, authHeaders(), account.id, name) }

    suspend fun getBytes(url: String): ByteArray = withRelogin { transport.getBytes(url, authHeaders(), account.id, name) }

    protected suspend fun <T> withRelogin(block: suspend () -> T): T = try {
        block()
    } catch (e: ServerException.SourceUnavailable) {
        if (!e.unauthorized || !canRelogin) throw e
        invalidateLogin()
        block()
    }

    /** Whether a rejected request may be retried after signing in again (session tokens expire). */
    protected open val canRelogin: Boolean = false

    protected fun basicAuth(): Map<String, String> =
        if (account.username.isBlank()) emptyMap()
        else mapOf("Authorization" to Credentials.basic(account.username, secret, Charsets.UTF_8))

    protected fun requireBase() {
        if (base.isBlank()) throw ServerException.SourceUnavailable(account.id, "Enter $name's address.")
    }
}

object SourceConnectors {
    fun create(
        account: SourceAccount,
        secret: String,
        transport: SourceTransport,
        plexTvBase: String = PlexConnector.PLEX_TV
    ): SourceConnector = when (account.sourceType) {
        SourceType.KOMGA -> KomgaConnector(account, secret, transport)
        SourceType.KAVITA -> OpdsConnector(account, secret, transport, kavita = true)
        SourceType.OPDS -> OpdsConnector(account, secret, transport)
        SourceType.JELLYFIN -> JellyfinConnector(account, secret, transport, emby = false)
        SourceType.EMBY -> JellyfinConnector(account, secret, transport, emby = true)
        SourceType.PLEX -> PlexConnector(account, secret, transport, plexTvBase)
        SourceType.AUDIOBOOKSHELF -> AudiobookshelfConnector(account, secret, transport)
        SourceType.WEBDAV -> WebDavConnector(account, secret, transport)
        null -> throw ServerException.SourceUnavailable(account.id, "Unknown server type “${account.type}”.")
    }
}
