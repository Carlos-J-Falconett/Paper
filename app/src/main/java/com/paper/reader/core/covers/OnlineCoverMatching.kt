package com.paper.reader.core.covers

import com.paper.reader.core.domain.MediaClassifier
import com.paper.reader.core.model.formatNumber
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.Normalizer

enum class OnlineCoverProvider(val wireName: String, val displayName: String) {
    OPEN_LIBRARY("openLibrary", "Open Library"),
    MANGADEX("mangadex", "MangaDex"),
    ANILIST("anilist", "AniList");

    companion object {
        fun fromWire(value: String?): OnlineCoverProvider? = entries.firstOrNull { it.wireName == value }
    }
}

/** One search result from a cover provider. */
data class CoverCandidate(
    val provider: OnlineCoverProvider,
    val sourceId: String,
    val titles: List<String>,
    val authors: List<String> = emptyList(),
    val imageUrl: String?,
    /** AniList format (MANGA, NOVEL, ONE_SHOT…). */
    val format: String? = null,
    /** ISO language / country of the original work (ja, ko, zh / JP, KR, CN). */
    val origin: String? = null,
    /** Popularity hint used to break ties (edition count, AniList popularity). */
    val weight: Int = 0
)

/**
 * Decides whether a search result is the same work as a library title. Wrong covers are worse
 * than no cover, so matching is strict: titles must agree after normalization, and an author we
 * know must appear among the result's authors.
 */
object CoverTitleMatcher {
    /** Score for a match on one side of a "Series: Subtitle" title rather than the whole title. */
    const val PART_MATCH_SCORE = 0.88f
    const val BOOK_THRESHOLD = 0.85f
    const val SERIES_THRESHOLD = 0.9f

    private val apostrophes = Regex("[’'`´]")
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")
    private val marks = Regex("\\p{M}+")

    fun normalize(raw: String): String {
        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFKD).replace(marks, "")
        val words = decomposed.lowercase()
            .replace("&", " and ")
            .replace(apostrophes, "")
            .replace(nonWord, " ")
            .trim()
            .split(' ')
            .filter { it.isNotEmpty() && it != "x" }
        return words.dropWhile { it == "the" && words.size > 1 }.joinToString(" ")
    }

    /** The whole title plus each side of a `Series: Subtitle` or `Title - Subtitle` split. */
    private fun parts(title: String): List<String> {
        val split = title.split(':', '—', '–').map { it.trim() }.filter { it.isNotEmpty() }
        return if (split.size > 1) listOf(split.first(), split.drop(1).joinToString(" ")) else emptyList()
    }

    fun score(query: String, candidate: String): Float {
        val q = normalize(query)
        val c = normalize(candidate)
        if (q.isEmpty() || c.isEmpty()) return 0f
        if (q == c || q.replace(" ", "") == c.replace(" ", "")) return 1f
        var best = dice(q, c)
        for (part in parts(candidate) + parts(query)) {
            val p = normalize(part)
            if (p.isNotEmpty() && (p == q || p == c)) best = maxOf(best, PART_MATCH_SCORE)
        }
        return best
    }

    fun bestScore(query: String, titles: List<String>): Float =
        titles.maxOfOrNull { score(query, it) } ?: 0f

    /** True when [author]'s surname appears in one of [candidates]; unknown on either side passes. */
    fun authorMatches(author: String?, candidates: List<String>): Boolean {
        val wanted = author?.let(::normalize)?.split(' ')?.filter { it.length > 1 }.orEmpty()
        if (wanted.isEmpty() || candidates.isEmpty()) return true
        val surname = wanted.last()
        return candidates.any { normalize(it).split(' ').contains(surname) }
    }

    private fun dice(a: String, b: String): Float {
        val ta = a.split(' ').toSet()
        val tb = b.split(' ').toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0f
        return 2f * ta.intersect(tb).size / (ta.size + tb.size)
    }
}

/** Turns messy file and catalog names into search queries. */
object CoverQueries {
    private val tags = Regex("""\[[^\]]*\]|\([^)]*\)|\{[^}]*\}""")
    private val numbering = Regex(
        """(?i)[\s_.,:-]*(?:\b(?:vol(?:ume)?|v|tome|ch(?:apter|ap)?|c|ep(?:isode)?|part|book|no)\.?\s*|#)\d+(?:\.\d+)?\b.*$"""
    )
    private val trailingNumber = Regex("""[\s_-]+\d+(?:\.\d+)?$""")
    private val numberThenSubtitle = Regex("""[\s_]+\d+(?:\.\d+)?\s+-\s+.*$""")
    private val edgeJunk = Regex("""^[\s_:.,-]+|[\s_:.,-]+$""")
    private val formatWords = Regex("""(?i)\b(?:epub|pdf|cbz|cbr|official|colou?red|digital|webtoon|raw|scan|complete)\b""")

    fun cleanTitle(raw: String): String =
        MediaClassifier.cleanTitle(raw)
            .replace('_', ' ')
            .replace(tags, " ")
            .replace(formatWords, " ")
            .replace(Regex("\\s+"), " ")
            .replace(edgeJunk, "")

    /**
     * The series name inside a chapter or volume file name: `Berserk v01 - The Black Swordsman`
     * → `Berserk`, `One Piece 001` → `One Piece`. Empty when nothing but numbers remain.
     */
    fun seriesStem(raw: String): String {
        var name = cleanTitle(raw)
        name = name.replace(numbering, "")
        name = name.replace(numberThenSubtitle, "")
        name = name.replace(trailingNumber, "")
        return name.replace(edgeJunk, "").trim()
    }

    /**
     * Title/author pairs to try for a book. `Author - Title` file names are common, so with no
     * known author the part after the dash is also tried, with the part before as the author.
     */
    fun bookQueries(title: String, author: String?): List<Pair<String, String?>> {
        val clean = cleanTitle(title)
        val out = mutableListOf(clean to author?.takeIf { it.isNotBlank() })
        if (author.isNullOrBlank() && clean.contains(" - ")) {
            val before = clean.substringBefore(" - ").trim()
            val after = clean.substringAfterLast(" - ").trim()
            if (before.isNotEmpty() && after.isNotEmpty()) out.add(after to before)
        }
        return out.filter { it.first.isNotBlank() }.distinct()
    }

    /** `1`, `01` and `1.0` are the same volume. */
    fun numberKey(raw: String?): String? {
        val value = raw?.trim()?.toDoubleOrNull() ?: return null
        return formatNumber(value)
    }

    fun numberKey(value: Double?): String? = value?.let(::formatNumber)
}

/** Parses provider responses. Pure, so it is tested against recorded JSON. */
object OnlineCoverParsers {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject
    private fun JsonObject.arr(name: String): JsonArray? = this[name] as? JsonArray

    fun parseOpenLibrary(body: String): List<CoverCandidate> {
        val docs = runCatching { json.parseToJsonElement(body).jsonObject.arr("docs") }.getOrNull() ?: return emptyList()
        return docs.mapNotNull { el ->
            val doc = el as? JsonObject ?: return@mapNotNull null
            val coverId = (doc["cover_i"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            val title = doc["title"].str() ?: return@mapNotNull null
            val subtitle = doc["subtitle"].str()
            CoverCandidate(
                provider = OnlineCoverProvider.OPEN_LIBRARY,
                sourceId = doc["key"].str() ?: coverId.toString(),
                titles = listOfNotNull(title, subtitle?.let { "$title: $it" }),
                authors = doc.arr("author_name")?.mapNotNull { it.str() }.orEmpty(),
                imageUrl = "https://covers.openlibrary.org/b/id/$coverId-L.jpg?default=false",
                weight = (doc["edition_count"] as? JsonPrimitive)?.intOrNull ?: 0
            )
        }
    }

    fun parseMangaDexSearch(body: String): List<CoverCandidate> {
        val data = runCatching { json.parseToJsonElement(body).jsonObject.arr("data") }.getOrNull() ?: return emptyList()
        return data.mapNotNull { el ->
            val manga = el as? JsonObject ?: return@mapNotNull null
            val id = manga["id"].str() ?: return@mapNotNull null
            val attrs = manga.obj("attributes") ?: return@mapNotNull null
            val titles = buildList {
                attrs.obj("title")?.values?.forEach { v -> v.str()?.let(::add) }
                attrs.arr("altTitles")?.forEach { alt -> (alt as? JsonObject)?.values?.forEach { v -> v.str()?.let(::add) } }
            }.distinct()
            val fileName = manga.arr("relationships")
                ?.mapNotNull { it as? JsonObject }
                ?.firstOrNull { it["type"].str() == "cover_art" }
                ?.obj("attributes")?.get("fileName").str()
            CoverCandidate(
                provider = OnlineCoverProvider.MANGADEX,
                sourceId = id,
                titles = titles,
                imageUrl = fileName?.let { mangaDexCoverUrl(id, it) },
                origin = attrs["originalLanguage"].str()
            )
        }
    }

    fun mangaDexCoverUrl(mangaId: String, fileName: String) =
        "https://uploads.mangadex.org/covers/$mangaId/$fileName"

    /**
     * Volume → cover file name. A volume often has covers from several editions; the original
     * language's comes first, then English, then any.
     */
    fun parseMangaDexVolumeCovers(body: String, originalLanguage: String?): Map<String, String> {
        val data = runCatching { json.parseToJsonElement(body).jsonObject.arr("data") }.getOrNull() ?: return emptyMap()
        val byVolume = mutableMapOf<String, MutableList<Pair<String?, String>>>()
        data.forEach { el ->
            val attrs = (el as? JsonObject)?.obj("attributes") ?: return@forEach
            val volume = CoverQueries.numberKey(attrs["volume"].str()) ?: return@forEach
            val file = attrs["fileName"].str() ?: return@forEach
            byVolume.getOrPut(volume) { mutableListOf() }.add(attrs["locale"].str() to file)
        }
        val preference = listOfNotNull(originalLanguage, "en")
        return byVolume.mapValues { (_, options) ->
            preference.firstNotNullOfOrNull { lang -> options.firstOrNull { it.first == lang }?.second }
                ?: options.first().second
        }
    }

    fun mangaDexCoverTotal(body: String): Int =
        runCatching { json.parseToJsonElement(body).jsonObject["total"]?.jsonPrimitive?.intOrNull }.getOrNull() ?: 0

    /** Chapter number → volume number, from MangaDex's `/manga/{id}/aggregate`. */
    fun parseMangaDexAggregate(body: String): Map<String, String> {
        val volumes = runCatching { json.parseToJsonElement(body).jsonObject.obj("volumes") }.getOrNull() ?: return emptyMap()
        val out = mutableMapOf<String, String>()
        volumes.forEach { (volumeKey, volumeEl) ->
            val volume = CoverQueries.numberKey(volumeKey) ?: return@forEach
            val chapters = (volumeEl as? JsonObject)?.get("chapters") ?: return@forEach
            // The API returns an object keyed by chapter, or an array when a volume has one chapter.
            val entries: List<JsonElement> = when (chapters) {
                is JsonObject -> chapters.values.toList()
                is JsonArray -> chapters.toList()
                else -> emptyList()
            }
            entries.forEach { ch ->
                val number = CoverQueries.numberKey((ch as? JsonObject)?.get("chapter").str()) ?: return@forEach
                out.putIfAbsent(number, volume)
            }
        }
        return out
    }

    fun parseAniList(body: String): List<CoverCandidate> {
        val media = runCatching {
            json.parseToJsonElement(body).jsonObject.obj("data")?.obj("Page")?.arr("media")
        }.getOrNull() ?: return emptyList()
        return media.mapNotNull { el ->
            val m = el as? JsonObject ?: return@mapNotNull null
            val id = m["id"].str() ?: return@mapNotNull null
            val title = m.obj("title")
            val titles = buildList {
                listOf("english", "romaji", "native").forEach { k -> title?.get(k).str()?.let(::add) }
                m.arr("synonyms")?.forEach { s -> s.str()?.let(::add) }
            }.distinct()
            val cover = m.obj("coverImage")
            CoverCandidate(
                provider = OnlineCoverProvider.ANILIST,
                sourceId = id,
                titles = titles,
                imageUrl = cover?.get("extraLarge").str() ?: cover?.get("large").str(),
                format = m["format"].str(),
                origin = m["countryOfOrigin"].str(),
                weight = (m["popularity"] as? JsonPrimitive)?.intOrNull ?: 0
            )
        }
    }

    const val ANILIST_QUERY =
        "query(\$s:String){Page(perPage:8){media(search:\$s,type:MANGA){id format countryOfOrigin popularity " +
            "synonyms title{romaji english native} coverImage{extraLarge large}}}}"
}
