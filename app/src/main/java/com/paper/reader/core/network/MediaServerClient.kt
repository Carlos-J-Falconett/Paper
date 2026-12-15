package com.paper.reader.core.network

import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.settings.PreferencesStore
import com.paper.reader.core.sources.ExternalIds
import com.paper.reader.core.sources.SourceTransport
import com.paper.reader.core.settings.TokenStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import okhttp3.Cache
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.math.ceil

sealed class ServerException(
    message: String,
    val affectsGlobalReachability: Boolean,
    cause: Throwable? = null
) : IOException(message, cause) {
    class NotConfigured(message: String = "Media server token is not configured.") :
        ServerException(message, affectsGlobalReachability = true)

    class Unauthorized(val statusCode: Int) :
        ServerException("Authentication failed ($statusCode). Check your token.", affectsGlobalReachability = true)

    class ServerClosed :
        ServerException("Server application appears closed (502). Start it on your PC.", affectsGlobalReachability = true)

    class Unreachable(message: String, cause: Throwable? = null) :
        ServerException(message, affectsGlobalReachability = true, cause = cause)

    class NotFound(message: String = "Item not found on server (404).") :
        ServerException(message, affectsGlobalReachability = false)

    class HttpStatus(val statusCode: Int, message: String = "Server returned HTTP $statusCode.") :
        ServerException(message, affectsGlobalReachability = false)

    class IncompleteDownload(expected: Long, actual: Long) :
        ServerException("Download incomplete ($actual of $expected bytes). Retry to resume.", affectsGlobalReachability = false)

    class InvalidResponse(message: String, cause: Throwable? = null) :
        ServerException(message, affectsGlobalReachability = false, cause = cause)

    /** An added server (Komga, Plex…) is down or refused the sign-in; Paper's own server is unaffected. */
    class SourceUnavailable(
        val accountId: String,
        message: String,
        cause: Throwable? = null,
        val unauthorized: Boolean = false
    ) : ServerException(message, affectsGlobalReachability = false, cause = cause)
}

sealed interface CoverFetchResult {
    data class Fresh(val bytes: ByteArray, val etag: String?, val lastModified: String?) : CoverFetchResult
    data object NotModified : CoverFetchResult
    data object NotFound : CoverFetchResult
}

data class ConnectionTestResult(
    val connected: Boolean,
    val message: String
)

/** Serves catalog items that belong to an added server (Komga, Plex…) instead of Paper's own. */
interface ExternalSourceRouter {
    suspend fun fetchManifest(itemId: String): ManifestResponseDto
    suspend fun fetchPage(itemId: String, pageIndex: Int, widthPx: Int): ByteArray
    suspend fun fetchCover(itemId: String): CoverFetchResult
    suspend fun fetchFallbackCover(itemId: String): ByteArray?
    suspend fun downloadFile(
        itemId: String,
        destination: File,
        expectedSize: Long,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    )
}

/**
 * Authenticated OkHttp client for Paper's Media Server (03-server-integration.md).
 * - Dedicated 500 MB HTTP disk cache for streamed pages.
 * - Separate tokens per library; never retries private requests with public token.
 * - Stable rounded/capped page widths (nearest 10 px up, max 2400 px).
 * - Resumable `.part` downloads with Range / 206 / 200 / exact size verification / atomic move.
 */
class MediaServerClient(
    private val baseUrlProvider: suspend () -> String,
    private val tokenStore: TokenStore,
    pageCacheDir: File,
    baseOkHttpClient: OkHttpClient? = null
) {
    companion object {
        const val PAGE_DISK_CACHE_BYTES: Long = 500L * 1024L * 1024L
        const val FEED_PAGE_LIMIT = 500
        const val MAX_PAGE_WIDTH_PX = 2400
        const val COVER_FALLBACK_PAGE_WIDTH_PX = 1200
        const val PROGRESS_NOTIFY_CHUNK_BYTES = 256L * 1024L

        /**
         * Round up physical screen width to nearest 10 px and cap at 2400 px (03-server-integration.md §5).
         */
        fun normalizePageWidthPx(physicalWidthPx: Int): Int {
            if (physicalWidthPx <= 0) return 1080
            val rounded = ceil(physicalWidthPx / 10.0).toInt() * 10
            return rounded.coerceIn(10, MAX_PAGE_WIDTH_PX)
        }

        /**
         * Safely builds a signed EPUB chapter URL from `links.contents` + spine `href`,
         * preserving slash structure while URL-encoding path segments (03-server-integration.md §6).
         */
        fun buildSignedEpubChapterUrl(baseServerUrl: String, contentsBase: String, spineHref: String): String {
            val cleanBase = baseServerUrl.trimEnd('/')
            val normalizedContents = when {
                contentsBase.startsWith("https://") || contentsBase.startsWith("http://") ->
                    contentsBase.trimEnd('/')
                contentsBase.startsWith("/") -> "$cleanBase${contentsBase.trimEnd('/')}"
                else -> "$cleanBase/${contentsBase.trimEnd('/')}"
            }
            val encodedHref = spineHref
                .trimStart('/')
                .split('/')
                .joinToString("/") { segment ->
                    URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
                }
            return "$normalizedContents/$encodedHref"
        }
    }

    private val apiClient: OkHttpClient = (baseOkHttpClient ?: OkHttpClient.Builder().build())
        .newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val healthClient: OkHttpClient = apiClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val quickHealthClient: OkHttpClient = apiClient.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val pageCacheClient: OkHttpClient = apiClient.newBuilder()
        .cache(Cache(pageCacheDir.apply { mkdirs() }, PAGE_DISK_CACHE_BYTES))
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (!response.isSuccessful) return@addNetworkInterceptor response
            val cc = response.header("Cache-Control").orEmpty()
            // Keep immutable chapter/book page images warm in local disk cache for at least 7 days
            // unless the server explicitly forbids caching (no-store).
            if (cc.contains("no-store", ignoreCase = true)) {
                response
            } else if (!cc.contains("max-age=", ignoreCase = true)) {
                response.newBuilder()
                    .removeHeader("Pragma")
                    .header("Cache-Control", "public, max-age=604800")
                    .build()
            } else {
                response
            }
        }
        .build()

    private val downloadClient: OkHttpClient = apiClient.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** Handles items from added servers; set once by the app container. */
    @Volatile
    var externalSources: ExternalSourceRouter? = null

    /** HTTP clients for added servers, sharing this client's timeouts and page disk cache. */
    fun sourceTransport(): SourceTransport = SourceTransport(apiClient, pageCacheClient, downloadClient)

    private fun externalFor(itemId: String): ExternalSourceRouter? {
        if (!ExternalIds.isExternal(itemId)) return null
        return externalSources ?: throw ServerException.InvalidResponse("Added servers aren't ready yet.")
    }

    suspend fun checkHealth(): Boolean = withContext(Dispatchers.IO) {
        val url = buildUrl("/api/health")
        val request = Request.Builder().url(url).get().build()
        executeChecked(healthClient, request) { response ->
            response.isSuccessful
        }
    }

    /**
     * Faster health probe (5 s timeout) used for automatic foreground reachability checks
     * and offline "Retry Connection" actions so unreachable servers report quickly.
     */
    suspend fun checkHealthQuick(): Boolean = withContext(Dispatchers.IO) {
        val url = buildUrl("/api/health")
        val request = Request.Builder().url(url).get().build()
        executeChecked(quickHealthClient, request) { response ->
            response.isSuccessful
        }
    }

    /**
     * Exact connection test from 03-server-integration.md §1:
     * 1. Call `/api/health` (15s timeout, unauthenticated).
     * 2. Call `/api/items?library=books&since=0&limit=1` with normal token.
     * 3. Report Connected ONLY when both succeed.
     */
    suspend fun testConnection(): ConnectionTestResult = withContext(Dispatchers.IO) {
        try {
            checkHealth()
            val token = tokenStore.getPublicToken()
            if (token.isBlank()) {
                return@withContext ConnectionTestResult(false, "Server reached, but no public token is configured.")
            }
            fetchFeedPage(library = ServerLibrary.BOOKS, since = 0L, limit = 1)
            ConnectionTestResult(true, "Connected")
        } catch (e: CancellationException) {
            throw e
        } catch (e: ServerException) {
            ConnectionTestResult(false, e.message ?: "Connection failed")
        } catch (e: Exception) {
            ConnectionTestResult(false, e.message ?: "Connection failed")
        }
    }

    /**
     * Reports a bad/broken chapter to the server so all users see it is flagged and the admin
     * can re-acquire it: `POST /api/items/{id}/flag`.
     */
    suspend fun submitItemFlag(
        itemId: String,
        reason: String?,
        note: String?
    ) = withContext(Dispatchers.IO) {
        val token = requireToken()
        val url = buildApiUrl("api", "items", itemId, "flag")
        val payload = PaperJson.instance.encodeToString(
            FlagRequestDto(
                flagged = true,
                reason = reason?.trim()?.takeIf { it.isNotEmpty() },
                note = note?.trim()?.takeIf { it.isNotEmpty() }
            )
        )
        val body = payload.toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(body)
            .build()
        executeChecked(apiClient, request) { Unit }
    }

    /**
     * Clears a chapter flag on the server: `DELETE /api/items/{id}/flag`.
     */
    suspend fun clearItemFlag(itemId: String) = withContext(Dispatchers.IO) {
        val token = requireToken()
        val url = buildApiUrl("api", "items", itemId, "flag")
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .delete()
            .build()
        executeChecked(apiClient, request) { Unit }
    }

    /**
     * Optional shared flags endpoint `GET /api/flags`.
     * Returns null cleanly if the server returns 404/405 (endpoint not enabled yet).
     */
    suspend fun fetchAllServerFlags(): List<ServerFlagEntryDto>? = withContext(Dispatchers.IO) {
        val token = requireToken()
        val url = buildApiUrl("api", "flags")
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        try {
            apiClient.newCall(request).execute().use { response ->
                when (response.code) {
                    404, 405 -> null
                    in 200..299 -> {
                        val raw = response.body?.string()?.trim().orEmpty()
                        if (raw.isEmpty()) return@withContext emptyList()
                        if (raw.startsWith("[")) {
                            PaperJson.instance.decodeFromString<List<ServerFlagEntryDto>>(raw)
                        } else {
                            PaperJson.instance.decodeFromString<FlagsListResponseDto>(raw).flags
                        }
                    }
                    else -> throw mapStatusError(response.code, extractServerErrorMessage(response))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ServerException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchFeedPage(
        library: ServerLibrary,
        since: Long,
        limit: Int = FEED_PAGE_LIMIT
    ): FeedResponseDto = withContext(Dispatchers.IO) {
        val token = requireToken(library)
        val base = buildUrl("/api/items")
        val url = base.newBuilder()
            .addQueryParameter("library", library.wireName)
            .addQueryParameter("since", since.toString())
            .addQueryParameter("limit", limit.toString())
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        executeChecked(apiClient, request) { response ->
            val body = response.body?.string()
                ?: throw ServerException.InvalidResponse("Empty feed response")
            try {
                PaperJson.instance.decodeFromString<FeedResponseDto>(body)
            } catch (e: Exception) {
                throw ServerException.InvalidResponse("Failed to decode feed JSON: ${e.message}", e)
            }
        }
    }

    suspend fun fetchManifest(
        itemId: String,
        library: ServerLibrary
    ): ManifestResponseDto = withContext(Dispatchers.IO) {
        externalFor(itemId)?.let { return@withContext it.fetchManifest(itemId) }
        val token = requireToken(library)
        val url = buildApiUrl("api", "items", itemId, "manifest")
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        executeChecked(apiClient, request) { response ->
            val body = response.body?.string()
                ?: throw ServerException.InvalidResponse("Empty manifest response")
            try {
                PaperJson.instance.decodeFromString<ManifestResponseDto>(body)
            } catch (e: Exception) {
                val preview = body.trim().take(160).replace('\n', ' ')
                throw ServerException.InvalidResponse(
                    "Failed to decode manifest JSON: ${e.message} (body: $preview)",
                    e
                )
            }
        }
    }

    /**
     * Fetches a streamed page image using stable URLs and OkHttp's 500 MB disk cache.
     */
    suspend fun fetchStreamedPage(
        itemId: String,
        pageIndex: Int,
        physicalWidthPx: Int,
        library: ServerLibrary
    ): ByteArray = withContext(Dispatchers.IO) {
        val width = normalizePageWidthPx(physicalWidthPx)
        externalFor(itemId)?.let { return@withContext it.fetchPage(itemId, pageIndex, width) }
        val token = requireToken(library)
        val url = buildApiUrl("api", "items", itemId, "pages", pageIndex.toString())
            .newBuilder()
            .addQueryParameter("width", width.toString())
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        executeChecked(pageCacheClient, request) { response ->
            response.body?.bytes()
                ?: throw ServerException.InvalidResponse("Empty page image response")
        }
    }

    /**
     * Fetches a server cover with conditional revalidation (If-None-Match / If-Modified-Since).
     */
    suspend fun fetchCover(
        itemId: String,
        library: ServerLibrary,
        etag: String? = null,
        lastModified: String? = null
    ): CoverFetchResult = withContext(Dispatchers.IO) {
        externalFor(itemId)?.let { return@withContext it.fetchCover(itemId) }
        val token = requireToken(library)
        val url = buildApiUrl("api", "items", itemId, "cover")
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
        if (!etag.isNullOrBlank()) builder.header("If-None-Match", etag)
        if (!lastModified.isNullOrBlank()) builder.header("If-Modified-Since", lastModified)

        val request = builder.build()
        try {
            apiClient.newCall(request).execute().use { response ->
                when (response.code) {
                    304 -> CoverFetchResult.NotModified
                    404 -> CoverFetchResult.NotFound
                    in 200..299 -> {
                        val bytes = response.body?.bytes()
                        if (bytes == null || bytes.isEmpty()) {
                            CoverFetchResult.NotFound
                        } else {
                            CoverFetchResult.Fresh(
                                bytes = bytes,
                                etag = response.header("ETag"),
                                lastModified = response.header("Last-Modified")
                            )
                        }
                    }
                    else -> throw mapStatusError(response.code)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ServerException) {
            throw e
        } catch (e: Exception) {
            throw mapNetworkError(e)
        }
    }

    /**
     * Fallback shelf artwork for items without a dedicated cover: authenticated page 0 at width 600
     * (03-server-integration.md §7).
     */
    suspend fun fetchFallbackCoverPage0(
        itemId: String,
        library: ServerLibrary
    ): ByteArray? = withContext(Dispatchers.IO) {
        try {
            externalFor(itemId)?.let { return@withContext it.fetchFallbackCover(itemId) }
            fetchStreamedPage(
                itemId = itemId,
                pageIndex = 0,
                physicalWidthPx = COVER_FALLBACK_PAGE_WIDTH_PX,
                library = library
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: ServerException) {
            if (e.affectsGlobalReachability) throw e
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Resumable file download matching 03-server-integration.md §8 verbatim:
     * 1. Inspect `<destination>.part` size.
     * 2. If partial size > expectedSize (> 0), delete it and start at 0.
     * 3. If partial bytes > 0, send `Range: bytes=<have>-`.
     * 4. On 206, append. On 200 after Range, truncate/restart.
     * 5. Verify final size equals expectedSize (unless expectedSize == 0).
     * 6. Atomically replace destination with `.part`.
     */
    suspend fun downloadFileResumable(
        itemId: String,
        library: ServerLibrary,
        destination: File,
        expectedSize: Long,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        externalFor(itemId)?.let { return@withContext it.downloadFile(itemId, destination, expectedSize, onProgress) }
        val token = requireToken(library)
        destination.parentFile?.mkdirs()
        val partFile = File(destination.parentFile, "${destination.name}.part")

        var existingBytes = if (partFile.exists()) partFile.length() else 0L
        if (expectedSize > 0L && existingBytes > expectedSize) {
            partFile.delete()
            existingBytes = 0L
        }

        // If already complete in .part, verify & promote immediately
        if (expectedSize > 0L && existingBytes == expectedSize) {
            promotePartAtomically(partFile, destination)
            onProgress(expectedSize, expectedSize)
            return@withContext
        }

        val url = buildApiUrl("api", "items", itemId, "file")
        downloadResumable(
            client = downloadClient,
            partFile = partFile,
            destination = destination,
            existingBytes = existingBytes,
            expectedSize = expectedSize,
            buildRequest = { Request.Builder().url(url).header("Authorization", "Bearer $token").get() },
            mapStatus = { code -> mapStatusError(code) },
            mapNetwork = { e -> mapNetworkError(e) },
            onProgress = onProgress
        )
    }

    suspend fun resolvedBaseUrl(): String {
        val raw = baseUrlProvider().trim().trimEnd('/')
        return if (raw.isBlank()) PreferencesStore.DEFAULT_MEDIA_SERVER_URL else raw
    }

    private suspend fun buildUrl(path: String): HttpUrl {
        val base = resolvedBaseUrl()
        val full = "$base$path"
        return full.toHttpUrlOrNull()
            ?: throw ServerException.NotConfigured("Invalid media server URL: $base")
    }

    private suspend fun buildApiUrl(vararg segments: String): HttpUrl {
        val base = resolvedBaseUrl()
        val parsed = base.toHttpUrlOrNull()
            ?: throw ServerException.NotConfigured("Invalid media server URL: $base")
        val builder = parsed.newBuilder()
        for (segment in segments) {
            builder.addPathSegment(segment)
        }
        return builder.build()
    }

    private fun requireToken(@Suppress("UNUSED_PARAMETER") library: ServerLibrary = ServerLibrary.BOOKS): String {
        val token = tokenStore.getPublicToken().trim()
        if (token.isEmpty()) {
            throw ServerException.NotConfigured("Media server token is not configured.")
        }
        return token
    }

    private fun <T> executeChecked(
        client: OkHttpClient,
        request: Request,
        parser: (Response) -> T
    ): T {
        val call = client.newCall(request)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val serverDetail = extractServerErrorMessage(response)
                    throw mapStatusError(response.code, serverDetail)
                }
                return parser(response)
            }
        } catch (e: CancellationException) {
            call.cancel()
            throw e
        } catch (e: ServerException) {
            throw e
        } catch (e: Exception) {
            throw mapNetworkError(e)
        }
    }

    private fun extractServerErrorMessage(response: Response): String? {
        val raw = runCatching { response.body?.string()?.trim() }.getOrNull().orEmpty()
        if (raw.isEmpty()) return null
        if (raw.startsWith("{")) {
            val parsed = runCatching {
                PaperJson.instance.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
            }.getOrNull()
            val msg = listOf("error", "detail", "message")
                .firstNotNullOfOrNull { key ->
                    (parsed?.get(key) as? kotlinx.serialization.json.JsonPrimitive)?.content
                }
            if (!msg.isNullOrBlank()) return msg
        }
        return raw.take(140)
    }

    private fun mapStatusError(code: Int, detail: String? = null): ServerException = when (code) {
        401, 403 -> ServerException.Unauthorized(code)
        502 -> ServerException.ServerClosed()
        404 -> ServerException.NotFound(detail ?: "Item not found on server (404).")
        else -> ServerException.HttpStatus(
            code,
            if (!detail.isNullOrBlank()) "Server error ($code): $detail" else "Server returned HTTP $code."
        )
    }

    private fun mapNetworkError(e: Exception): ServerException = when (e) {
        is UnknownHostException -> ServerException.Unreachable("Cannot resolve media server host.", e)
        is SocketTimeoutException -> ServerException.Unreachable("Connection to media server timed out.", e)
        is SSLException -> ServerException.Unreachable("TLS handshake failed with media server.", e)
        is IOException -> {
            val msg = e.message.orEmpty()
            if (msg.contains("Canceled", ignoreCase = true) || msg.contains("Cancelled", ignoreCase = true)) {
                throw CancellationException("Request cancelled", e)
            }
            ServerException.Unreachable("Media server unreachable: ${msg.ifBlank { "network error" }}", e)
        }
        else -> ServerException.Unreachable(e.message ?: "Media server error", e)
    }

    private fun encodeSegment(segment: String): String =
        URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
}

internal fun promotePartAtomically(partFile: File, destination: File) {
    if (destination.exists()) destination.delete()
    if (!partFile.renameTo(destination)) {
        partFile.copyTo(destination, overwrite = true)
        partFile.delete()
    }
}

/**
 * Body of a resumable `.part` download (03-server-integration.md §8): sends `Range` when bytes are
 * already on disk, appends on 206, restarts on 200, verifies the size, then promotes atomically.
 * Shared by Paper's server and added servers.
 */
internal fun downloadResumable(
    client: OkHttpClient,
    partFile: File,
    destination: File,
    existingBytes: Long,
    expectedSize: Long,
    buildRequest: () -> Request.Builder,
    mapStatus: (Int) -> ServerException,
    mapNetwork: (Exception) -> ServerException,
    onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
) {
    val reqBuilder = buildRequest()
    val sentRange = existingBytes > 0L
    if (sentRange) {
        reqBuilder.header("Range", "bytes=$existingBytes-")
    }

    try {
        client.newCall(reqBuilder.build()).execute().use { response ->
            val append: Boolean
            var written: Long
            when (response.code) {
                206 -> {
                    append = sentRange
                    written = if (append) existingBytes else 0L
                }
                200 -> {
                    // Server ignored Range or fresh download: truncate and start from 0
                    append = false
                    written = 0L
                }
                else -> throw mapStatus(response.code)
            }

            val body = response.body
                ?: throw ServerException.InvalidResponse("Empty file download response")
            val contentLength = body.contentLength()
            val totalKnown = when {
                expectedSize > 0L -> expectedSize
                contentLength > 0L -> written + contentLength
                else -> 0L
            }

            var lastNotifiedBytes = written
            onProgress(written, totalKnown)

            body.byteStream().use { input ->
                FileOutputStream(partFile, append).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (written - lastNotifiedBytes >= MediaServerClient.PROGRESS_NOTIFY_CHUNK_BYTES) {
                            lastNotifiedBytes = written
                            onProgress(written, totalKnown)
                        }
                    }
                    output.flush()
                }
            }

            onProgress(written, totalKnown)

            val actualSize = partFile.length()
            if (expectedSize > 0L && actualSize != expectedSize) {
                // Leave `.part` intact so a later retry can resume
                throw ServerException.IncompleteDownload(expectedSize, actualSize)
            }
            promotePartAtomically(partFile, destination)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: ServerException) {
        throw e
    } catch (e: Exception) {
        throw mapNetwork(e)
    }
}
