package com.paper.reader.core.sources

import com.paper.reader.core.database.SourceItemRefDao
import com.paper.reader.core.database.SourceItemRefEntity
import com.paper.reader.core.network.ConnectionTestResult
import com.paper.reader.core.network.CoverFetchResult
import com.paper.reader.core.network.ExternalSourceRouter
import com.paper.reader.core.network.ManifestPageDto
import com.paper.reader.core.network.ManifestResponseDto
import com.paper.reader.core.network.PaperJson
import com.paper.reader.core.network.ServerException
import com.paper.reader.core.network.downloadResumable
import com.paper.reader.core.network.promotePartAtomically
import com.paper.reader.core.settings.PreferencesStore
import com.paper.reader.core.settings.TokenStore
import com.paper.reader.core.sources.connectors.PlexConnector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Keeps the servers the user added (Komga, Kavita, Jellyfin, Emby, Plex, Audiobookshelf, OPDS,
 * WebDAV), their connection state, and serves their pages, covers and files to the readers.
 */
class ExternalSourceManager(
    private val preferencesStore: PreferencesStore,
    private val tokenStore: TokenStore,
    private val refDao: SourceItemRefDao,
    private val transport: SourceTransport,
    scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val plexTvBase: String = PlexConnector.PLEX_TV
) : ExternalSourceRouter {

    val accounts: StateFlow<List<SourceAccount>> = preferencesStore.sourceAccountsJsonFlow
        .map(::decodeAccounts)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _statuses = MutableStateFlow<Map<String, SourceStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, SourceStatus>> = _statuses.asStateFlow()

    private val connectors = ConcurrentHashMap<String, SourceConnector>()
    private val editLock = Mutex()

    suspend fun currentAccounts(): List<SourceAccount> =
        decodeAccounts(preferencesStore.sourceAccountsJsonFlow.first())

    fun hasAccounts(): Boolean = accounts.value.any { it.enabled }

    /** True while at least one enabled added server hasn't failed its last contact. */
    fun anyReachable(statuses: Map<String, SourceStatus>, accounts: List<SourceAccount>): Boolean =
        accounts.any { it.enabled && statuses[it.id]?.reachable != false }

    fun secretFor(account: SourceAccount): String = tokenStore.getSecret(account.secretKey)

    // ---- Accounts ---------------------------------------------------------------------------

    fun newAccountId(): String = UUID.randomUUID().toString().replace("-", "").take(8)

    /** Adds or replaces an account. A `null` [secret] keeps the stored one. */
    suspend fun save(account: SourceAccount, secret: String?) = editLock.withLock {
        if (secret != null) tokenStore.setSecret(account.secretKey, secret)
        val list = currentAccounts().filterNot { it.id == account.id } + account
        preferencesStore.setSourceAccountsJson(encodeAccounts(list))
        connectors.remove(account.id)
        _statuses.update { it - account.id }
    }

    suspend fun remove(accountId: String) = editLock.withLock {
        val list = currentAccounts()
        list.firstOrNull { it.id == accountId }?.let { tokenStore.setSecret(it.secretKey, "") }
        preferencesStore.setSourceAccountsJson(encodeAccounts(list.filterNot { it.id == accountId }))
        connectors.remove(accountId)
        _statuses.update { it - accountId }
    }

    /** Tries an account that may not be saved yet. Returns the result and the address it resolved to. */
    suspend fun test(account: SourceAccount, secret: String): Pair<ConnectionTestResult, String> = withContext(Dispatchers.IO) {
        try {
            val connector = SourceConnectors.create(account, secret, transport, plexTvBase)
            val summary = connector.test()
            ConnectionTestResult(true, "Connected · $summary") to connector.resolvedBaseUrl
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ConnectionTestResult(false, e.message ?: "Connection failed") to account.baseUrl
        }
    }

    private fun connector(account: SourceAccount): SourceConnector =
        connectors.getOrPut(account.id) { SourceConnectors.create(account, secretFor(account), transport, plexTvBase) }

    private suspend fun connectorForItem(itemId: String): Pair<SourceConnector, SourceItemRefEntity> {
        val ref = refDao.getById(itemId)
            ?: throw ServerException.NotFound("This title is no longer on its server. Refresh the catalog.")
        val account = currentAccounts().firstOrNull { it.id == ref.accountId }
            ?: throw ServerException.SourceUnavailable(ref.accountId, "The server for this title was removed.")
        return connector(account) to ref
    }

    // ---- Sync -------------------------------------------------------------------------------

    /** Lists everything on one server. Errors are recorded on the account and rethrown. */
    suspend fun snapshot(account: SourceAccount): ExternalCatalogMapper.Snapshot {
        setStatus(account.id) { it.copy(syncing = true) }
        try {
            val entries = connector(account).fetchCatalog()
            val snapshot = ExternalCatalogMapper.snapshot(account, entries)
            setStatus(account.id) {
                it.copy(
                    syncing = false, reachable = true, error = null,
                    lastSyncedAtEpochMillis = clock(), itemCount = snapshot.items.size
                )
            }
            return snapshot
        } catch (e: CancellationException) {
            setStatus(account.id) { it.copy(syncing = false) }
            throw e
        } catch (e: Exception) {
            setStatus(account.id) {
                it.copy(
                    syncing = false, error = e.message ?: "Sync failed",
                    reachable = if (e is ServerException.SourceUnavailable) false else it.reachable
                )
            }
            throw e
        }
    }

    /** Re-checks servers that failed, so they come back once they're reachable again. */
    suspend fun recheckUnreachable(): Boolean {
        var recovered = false
        for (account in currentAccounts().filter { it.enabled && statuses.value[it.id]?.reachable == false }) {
            try {
                connector(account).test()
                setStatus(account.id) { it.copy(reachable = true, error = null) }
                recovered = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Still down.
            }
        }
        return recovered
    }

    fun markUnreachable(accountId: String, message: String?) =
        setStatus(accountId) { it.copy(reachable = false, error = message ?: it.error) }

    fun markAllUnreachable(message: String) {
        accounts.value.forEach { markUnreachable(it.id, message) }
    }

    private fun markContact(accountId: String) {
        if (_statuses.value[accountId]?.reachable != true) setStatus(accountId) { it.copy(reachable = true, error = null) }
    }

    private fun setStatus(accountId: String, transform: (SourceStatus) -> SourceStatus) {
        _statuses.update { it + (accountId to transform(it[accountId] ?: SourceStatus())) }
    }

    private suspend fun <T> tracked(accountId: String, block: suspend () -> T): T = try {
        block().also { markContact(accountId) }
    } catch (e: ServerException.SourceUnavailable) {
        markUnreachable(accountId, e.message)
        throw e
    }

    // ---- Reading ----------------------------------------------------------------------------

    override suspend fun fetchManifest(itemId: String): ManifestResponseDto {
        val (connector, ref) = connectorForItem(itemId)
        if (ref.readMode == "epub") {
            return ManifestResponseDto(itemId = itemId, format = "epub", mode = "epub")
        }
        val listed = ExternalCatalogMapper.decodePages(ref.pagesJson)
        val pages: List<ManifestPageDto> = when {
            !listed.isNullOrEmpty() -> listed.mapIndexed { i, p ->
                ManifestPageDto(index = i, width = p.width?.toDouble(), height = p.height?.toDouble())
            }
            ref.pageUrlTemplate != null -> {
                val sizes = try {
                    tracked(ref.accountId) { connector.pageSizes(ref.remoteId) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ServerException.SourceUnavailable) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                val count = ref.pageCount?.takeIf { it > 0 } ?: sizes?.size ?: 0
                List(count) { i ->
                    val size = sizes?.getOrNull(i)
                    ManifestPageDto(index = i, width = size?.width?.toDouble(), height = size?.height?.toDouble())
                }
            }
            else -> emptyList()
        }
        return ManifestResponseDto(
            itemId = itemId,
            format = ref.format,
            mode = "pages",
            pageCount = pages.size,
            pages = pages
        )
    }

    private fun pageUrl(ref: SourceItemRefEntity, pageIndex: Int, widthPx: Int): String? {
        ExternalCatalogMapper.decodePages(ref.pagesJson)?.let { return it.getOrNull(pageIndex)?.url }
        return ref.pageUrlTemplate
            ?.replace("{page0}", pageIndex.toString())
            ?.replace("{page1}", (pageIndex + 1).toString())
            ?.replace("{width}", widthPx.toString())
    }

    override suspend fun fetchPage(itemId: String, pageIndex: Int, widthPx: Int): ByteArray {
        val (connector, ref) = connectorForItem(itemId)
        val url = pageUrl(ref, pageIndex, widthPx)
            ?: throw ServerException.NotFound("This title has to be downloaded before it can be read.")
        return tracked(ref.accountId) { connector.getBytes(url) }
    }

    override suspend fun fetchCover(itemId: String): CoverFetchResult {
        val (connector, ref) = connectorForItem(itemId)
        val url = ref.coverUrl ?: pageUrl(ref, 0, COVER_WIDTH_PX) ?: return CoverFetchResult.NotFound
        return try {
            val bytes = tracked(ref.accountId) { connector.getBytes(url) }
            if (bytes.isEmpty()) CoverFetchResult.NotFound else CoverFetchResult.Fresh(bytes, null, null)
        } catch (_: ServerException.NotFound) {
            CoverFetchResult.NotFound
        }
    }

    override suspend fun fetchFallbackCover(itemId: String): ByteArray? {
        val (connector, ref) = connectorForItem(itemId)
        val url = pageUrl(ref, 0, COVER_WIDTH_PX) ?: return null
        return try {
            tracked(ref.accountId) { connector.getBytes(url) }
        } catch (e: ServerException.SourceUnavailable) {
            throw e
        } catch (_: ServerException) {
            null
        }
    }

    override suspend fun downloadFile(
        itemId: String,
        destination: File,
        expectedSize: Long,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        val (connector, ref) = connectorForItem(itemId)
        destination.parentFile?.mkdirs()
        val partFile = File(destination.parentFile, "${destination.name}.part")
        val fileUrl = ref.fileUrl
        if (fileUrl == null) {
            tracked(ref.accountId) { buildCbzFromPages(connector, ref, partFile, destination, onProgress) }
            return@withContext
        }
        var existingBytes = if (partFile.exists()) partFile.length() else 0L
        if (expectedSize > 0L && existingBytes > expectedSize) {
            partFile.delete()
            existingBytes = 0L
        }
        if (expectedSize > 0L && existingBytes == expectedSize) {
            promotePartAtomically(partFile, destination)
            onProgress(expectedSize, expectedSize)
            return@withContext
        }
        val headers = connector.authHeaders()
        val accountName = connector.account.name
        tracked(ref.accountId) {
            downloadResumable(
                client = transport.downloadClient,
                partFile = partFile,
                destination = destination,
                existingBytes = existingBytes,
                expectedSize = expectedSize,
                buildRequest = { Request.Builder().url(fileUrl).get().apply { headers.forEach { (k, v) -> header(k, v) } } },
                mapStatus = { SourceTransport.statusError(it, ref.accountId, accountName) },
                mapNetwork = { SourceTransport.networkError(it, ref.accountId, accountName) },
                onProgress = onProgress
            )
        }
    }

    /** Servers that only serve page images (Plex, page-streaming OPDS) are saved as a CBZ. */
    private suspend fun buildCbzFromPages(
        connector: SourceConnector,
        ref: SourceItemRefEntity,
        partFile: File,
        destination: File,
        onProgress: (Long, Long) -> Unit
    ) {
        val count = ExternalCatalogMapper.decodePages(ref.pagesJson)?.size ?: ref.pageCount ?: 0
        if (count <= 0) throw ServerException.InvalidResponse("${connector.account.name} has no pages for this title.")
        ZipOutputStream(FileOutputStream(partFile)).use { zip ->
            zip.setLevel(0)
            for (i in 0 until count) {
                val url = pageUrl(ref, i, DOWNLOAD_WIDTH_PX) ?: break
                val bytes = connector.getBytes(url)
                val crc = CRC32().apply { update(bytes) }
                zip.putNextEntry(ZipEntry("%04d.%s".format(i + 1, imageExtension(bytes))).apply {
                    method = ZipEntry.STORED
                    size = bytes.size.toLong()
                    compressedSize = bytes.size.toLong()
                    this.crc = crc.value
                })
                zip.write(bytes)
                zip.closeEntry()
                onProgress((i + 1).toLong(), count.toLong())
            }
        }
        promotePartAtomically(partFile, destination)
    }

    private fun imageExtension(bytes: ByteArray): String = when {
        bytes.size > 3 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> "png"
        bytes.size > 11 && String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> "webp"
        bytes.size > 3 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() -> "gif"
        else -> "jpg"
    }

    companion object {
        private const val COVER_WIDTH_PX = 600
        private const val DOWNLOAD_WIDTH_PX = 2400
        private val ACCOUNTS = ListSerializer(SourceAccount.serializer())

        fun decodeAccounts(json: String): List<SourceAccount> =
            if (json.isBlank()) emptyList()
            else runCatching { PaperJson.instance.decodeFromString(ACCOUNTS, json) }.getOrDefault(emptyList())

        fun encodeAccounts(list: List<SourceAccount>): String = PaperJson.instance.encodeToString(ACCOUNTS, list)
    }
}
