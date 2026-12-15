package com.paper.reader.core.covers

import com.paper.reader.core.model.ContentCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A provider is rate-limiting or failing: try the title again on a later pass. */
class CoverLookupBusyException(message: String) : IOException(message)

data class HttpReply(val code: Int, val body: ByteArray?) {
    val ok: Boolean get() = code in 200..299 && body != null
    val text: String? get() = body?.toString(Charsets.UTF_8)
}

/** The few HTTP calls cover lookup needs; faked in tests. */
interface CoverHttp {
    suspend fun get(url: String): HttpReply
    suspend fun postJson(url: String, body: String): HttpReply
}

/**
 * OkHttp with a polite gap between calls to the same host: the public catalogs are free services
 * with rate limits (MangaDex ~5/s, AniList 30–90/min).
 */
class OkHttpCoverHttp(
    baseClient: OkHttpClient = OkHttpClient(),
    private val userAgent: String = "PaperReader/1.0 (Android e-reader; cover lookup)"
) : CoverHttp {
    private val client = baseClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
    private val hostLocks = mutableMapOf<String, Mutex>()
    private val lastCall = mutableMapOf<String, Long>()

    private fun gapFor(host: String): Long = when {
        host.contains("anilist") -> 2_100L
        host == "api.mangadex.org" -> 250L
        host.contains("openlibrary") -> 400L
        else -> 100L
    }

    private suspend fun <T> throttled(url: String, block: () -> T): T {
        val host = url.toHttpUrl().host
        val lock = synchronized(hostLocks) { hostLocks.getOrPut(host) { Mutex() } }
        return lock.withLock {
            val wait = (lastCall[host] ?: 0L) + gapFor(host) - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            try {
                withContext(Dispatchers.IO) { block() }
            } finally {
                lastCall[host] = System.currentTimeMillis()
            }
        }
    }

    override suspend fun get(url: String): HttpReply = throttled(url) {
        val request = Request.Builder().url(url).header("User-Agent", userAgent).build()
        client.newCall(request).execute().use { r -> HttpReply(r.code, if (r.isSuccessful) r.body?.bytes() else null) }
    }

    override suspend fun postJson(url: String, body: String): HttpReply = throttled(url) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { r -> HttpReply(r.code, if (r.isSuccessful) r.body?.bytes() else null) }
    }
}

data class FoundCover(
    val provider: OnlineCoverProvider,
    val sourceId: String,
    val matchedTitle: String,
    val imageUrl: String
)

data class SeriesCovers(
    val series: FoundCover,
    /** Volume number key → image URL (MangaDex only). */
    val volumeImageUrls: Map<String, String> = emptyMap(),
    /** Chapter number key → volume number key (MangaDex only). */
    val chapterVolumes: Map<String, String> = emptyMap()
)

/** Picks the best candidate that clears the threshold; pure for tests. */
object CoverCandidatePicker {
    fun pick(
        query: String,
        author: String?,
        candidates: List<CoverCandidate>,
        threshold: Float,
        preferredOrigins: Set<String> = emptySet()
    ): Pair<CoverCandidate, String>? {
        return candidates
            .filter { it.imageUrl != null && CoverTitleMatcher.authorMatches(author, it.authors) }
            .mapNotNull { c ->
                val best = c.titles.maxByOrNull { CoverTitleMatcher.score(query, it) } ?: return@mapNotNull null
                val score = CoverTitleMatcher.score(query, best)
                if (score < threshold) null else Triple(c, best, score)
            }
            .maxWithOrNull(
                compareBy<Triple<CoverCandidate, String, Float>> { it.third }
                    .thenBy { if (it.first.origin?.lowercase() in preferredOrigins) 1 else 0 }
                    .thenBy { it.first.weight }
            )
            ?.let { it.first to it.second }
    }

    /** Languages (MangaDex) and countries (AniList) a category's originals come from. */
    fun originsFor(category: ContentCategory): Set<String> = when (category) {
        ContentCategory.MANGA, ContentCategory.LIGHT_NOVEL -> setOf("ja", "jp")
        ContentCategory.MANHWA -> setOf("ko", "kr")
        ContentCategory.MANHUA -> setOf("zh", "zh-hk", "cn", "tw")
        ContentCategory.WEB_NOVEL -> setOf("ko", "kr", "zh", "cn")
        else -> emptySet()
    }
}

/**
 * Finds cover art on public catalogs: Open Library for books; MangaDex (with per-volume covers)
 * and AniList for manga, manhwa, manhua, comics and light/web novels.
 */
class OnlineCoverLookup(private val http: CoverHttp) {
    @Volatile
    private var aniListPausedUntil = 0L

    suspend fun findBook(title: String, author: String?, category: ContentCategory): FoundCover? {
        if (category == ContentCategory.LIGHT_NOVEL || category == ContentCategory.WEB_NOVEL) {
            searchAniList(CoverQueries.cleanTitle(title), novels = true, category)?.let { return it }
        }
        for ((query, queryAuthor) in CoverQueries.bookQueries(title, author)) {
            val url = "https://openlibrary.org/search.json".toHttpUrl().newBuilder()
                .addQueryParameter("title", query)
                .apply { if (!queryAuthor.isNullOrBlank()) addQueryParameter("author", queryAuthor) }
                .addQueryParameter("limit", "10")
                .addQueryParameter("fields", "key,title,subtitle,author_name,cover_i,edition_count")
                .build().toString()
            val candidates = fetch(url)?.let(OnlineCoverParsers::parseOpenLibrary).orEmpty()
            // Without an author a bare title like "Dune" could be anything; demand a closer match.
            val threshold = if (queryAuthor.isNullOrBlank()) 0.95f else CoverTitleMatcher.BOOK_THRESHOLD
            val (match, matched) = CoverCandidatePicker.pick(query, queryAuthor, candidates, threshold) ?: continue
            return FoundCover(match.provider, match.sourceId, matched, match.imageUrl!!)
        }
        return null
    }

    /**
     * Series cover plus, from MangaDex, the cover of every volume and which volume each chapter
     * is in. [wantVolumes] skips the extra calls when no chapter needs a volume cover.
     */
    suspend fun findSeries(title: String, category: ContentCategory, wantVolumes: Boolean): SeriesCovers? {
        val query = CoverQueries.cleanTitle(title)
        if (query.isBlank()) return null
        val origins = CoverCandidatePicker.originsFor(category)
        if (category.isBookFamily) {
            return findBook(title, null, category)?.let { SeriesCovers(it) }
        }
        searchMangaDex(query, origins)?.let { (found, origin) ->
            if (!wantVolumes) return SeriesCovers(found)
            val volumes = mangaDexVolumeCovers(found.sourceId, origin)
            val chapters = if (volumes.isNotEmpty()) mangaDexChapterVolumes(found.sourceId) else emptyMap()
            return SeriesCovers(found, volumes, chapters)
        }
        searchAniList(query, novels = false, category)?.let { return SeriesCovers(it) }
        // Western comics and graphic novels are often catalogued as books.
        if (category == ContentCategory.COMIC) {
            findBook(title, null, ContentCategory.BOOK)?.let { return SeriesCovers(it) }
        }
        return null
    }

    /** The image bytes, or null when the image doesn't exist. */
    suspend fun download(url: String): ByteArray? {
        val reply = http.get(url)
        if (reply.code == 429 || reply.code >= 500) throw CoverLookupBusyException("HTTP ${reply.code} for $url")
        return reply.takeIf { it.ok }?.body
    }

    private suspend fun searchMangaDex(query: String, origins: Set<String>): Pair<FoundCover, String?>? {
        val url = "https://api.mangadex.org/manga".toHttpUrl().newBuilder()
            .addQueryParameter("title", query)
            .addQueryParameter("limit", "10")
            .addQueryParameter("includes[]", "cover_art")
            .addQueryParameter("order[relevance]", "desc")
            .apply { listOf("safe", "suggestive", "erotica").forEach { addQueryParameter("contentRating[]", it) } }
            .build().toString()
        val candidates = fetch(url)?.let(OnlineCoverParsers::parseMangaDexSearch).orEmpty()
        val (match, matched) = CoverCandidatePicker.pick(query, null, candidates, CoverTitleMatcher.SERIES_THRESHOLD, origins)
            ?: return null
        return FoundCover(match.provider, match.sourceId, matched, match.imageUrl!!) to match.origin
    }

    private suspend fun mangaDexVolumeCovers(mangaId: String, origin: String?): Map<String, String> {
        val files = mutableMapOf<String, String>()
        var offset = 0
        while (offset < 500) {
            val url = "https://api.mangadex.org/cover".toHttpUrl().newBuilder()
                .addQueryParameter("manga[]", mangaId)
                .addQueryParameter("limit", "100")
                .addQueryParameter("offset", offset.toString())
                .addQueryParameter("order[volume]", "asc")
                .build().toString()
            val body = fetch(url) ?: break
            OnlineCoverParsers.parseMangaDexVolumeCovers(body, origin).forEach { (v, f) -> files.putIfAbsent(v, f) }
            offset += 100
            if (offset >= OnlineCoverParsers.mangaDexCoverTotal(body)) break
        }
        return files.mapValues { (_, file) -> OnlineCoverParsers.mangaDexCoverUrl(mangaId, file) }
    }

    private suspend fun mangaDexChapterVolumes(mangaId: String): Map<String, String> {
        val body = fetch("https://api.mangadex.org/manga/$mangaId/aggregate") ?: return emptyMap()
        return OnlineCoverParsers.parseMangaDexAggregate(body)
    }

    private suspend fun searchAniList(query: String, novels: Boolean, category: ContentCategory): FoundCover? {
        if (System.currentTimeMillis() < aniListPausedUntil) throw CoverLookupBusyException("AniList rate limit")
        val payload = JsonObject(
            mapOf(
                "query" to JsonPrimitive(OnlineCoverParsers.ANILIST_QUERY),
                "variables" to JsonObject(mapOf("s" to JsonPrimitive(query)))
            )
        ).toString()
        val reply = http.postJson("https://graphql.anilist.co", payload)
        if (reply.code == 429) {
            aniListPausedUntil = System.currentTimeMillis() + 60_000L
            throw CoverLookupBusyException("AniList rate limit")
        }
        if (reply.code >= 500) throw CoverLookupBusyException("HTTP ${reply.code} from AniList")
        val candidates = reply.text?.let(OnlineCoverParsers::parseAniList).orEmpty()
            .filter { (it.format == "NOVEL") == novels }
        val (match, matched) = CoverCandidatePicker.pick(
            query, null, candidates, CoverTitleMatcher.SERIES_THRESHOLD, CoverCandidatePicker.originsFor(category)
        ) ?: return null
        return FoundCover(match.provider, match.sourceId, matched, match.imageUrl!!)
    }

    /**
     * The response body, or null for "not there" (404 and the like). Network failures throw
     * [java.io.IOException] and busy servers [CoverLookupBusyException], so a title is never
     * recorded as having no cover just because the phone was offline.
     */
    private suspend fun fetch(url: String): String? {
        val reply = http.get(url)
        if (reply.code == 429 || reply.code >= 500) throw CoverLookupBusyException("HTTP ${reply.code} for $url")
        return reply.takeIf { it.ok }?.text
    }
}
