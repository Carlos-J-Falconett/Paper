package com.paper.reader.core.domain

import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.ResolvedTitleMetadata
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.TitleMetadataModel
import java.util.concurrent.ConcurrentHashMap

/** What the classifier knows about a title (a series or a single book). */
data class ClassificationInput(
    val title: String,
    val isComic: Boolean,
    /** Chapter / volume titles and server paths; used for numbering and naming cues. */
    val itemNames: List<String> = emptyList(),
    val formats: Set<String> = emptySet(),
    val itemCount: Int = 1,
    val hasVolumeNumbering: Boolean = false,
    /** EPUB chapter count when known (web novels pack hundreds of chapters into one file). */
    val chapterCount: Int? = null
)

data class AutoClassification(val category: ContentCategory, val genres: List<String>)

/**
 * Guesses a title's [ContentCategory] and a few genres from its name, format and numbering.
 *
 * It is deliberately cheap and offline. Two stronger signals refine it later and are stored as the
 * title's auto category: page shapes (a long strip means manhwa/manhua, see
 * [TitleMetadataRepository.probeComicLayouts] and the reader's long-strip detection) and an EPUB's
 * chapter count. Anything the user picks always wins.
 */
object MediaClassifier {

    /** EPUBs with at least this many chapters read as serialized web novels. */
    const val WEB_NOVEL_MIN_CHAPTERS = 120

    private val bracketTag = Regex("""\[[^]]*]""")
    private val fileExtension = Regex("""\.(epub|pdf|cbz|cbr|zip|txt|md)$""", RegexOption.IGNORE_CASE)
    private val whitespaceRun = Regex("\\s+")
    private val nonLetters = Regex("[^a-z]+")
    private val nonLettersOrHyphen = Regex("[^a-z-]+")

    // The shelf classifies every title each time it is built, running a dozen regexes over all of
    // a series' chapter names; the answer only depends on the input, so it is remembered.
    private val classified = ConcurrentHashMap<ClassificationInput, AutoClassification>()

    fun classify(input: ClassificationInput): AutoClassification {
        classified[input]?.let { return it }
        val name = cleanTitle(input.title)
        val category = if (input.isComic) classifyComic(name, input) else classifyBook(name, input)
        val result = AutoClassification(category, inferGenres(name, category))
        if (classified.size > 5_000) classified.clear()
        classified[input] = result
        return result
    }

    /** Removes scanlator tags like `[DeadPool]` and file extensions so they never read as title words. */
    fun cleanTitle(raw: String): String =
        raw.replace(bracketTag, " ")
            .replace(fileExtension, "")
            .replace('꞉', ':')
            .replace(whitespaceRun, " ")
            .trim()

    private fun classifyBook(name: String, input: ClassificationInput): ContentCategory {
        val lower = name.lowercase()
        val names = input.itemNames.joinToString(" ").lowercase()
        when {
            lower.has("web ?novel") || lower.has("wn") -> return ContentCategory.WEB_NOVEL
            lower.has("light ?novel") || lower.has("ln") -> return ContentCategory.LIGHT_NOVEL
        }
        val volumeNumbered = input.hasVolumeNumbering ||
            names.has("vol(ume)?\\.? ?\\d+") || lower.has("vol(ume)?\\.? ?\\d+")
        // Western novels number "Book 2"; translated light novels number "Vol. 2".
        if (volumeNumbered) return ContentCategory.LIGHT_NOVEL
        if ((input.chapterCount ?: 0) >= WEB_NOVEL_MIN_CHAPTERS) return ContentCategory.WEB_NOVEL

        // Single EPUBs with progression-fantasy names are almost always web novel compilations.
        val webNovelCue = WEB_NOVEL_CUES.any { lower.has(it) }
        if (input.itemCount <= 1 && webNovelCue && "epub" in input.formats) {
            return ContentCategory.WEB_NOVEL
        }
        if (LIGHT_NOVEL_CUES.any { lower.has(it) }) return ContentCategory.LIGHT_NOVEL
        return ContentCategory.BOOK
    }

    private fun classifyComic(name: String, input: ClassificationInput): ContentCategory {
        val lower = name.lowercase()
        val names = input.itemNames.joinToString(" ").lowercase()
        when {
            lower.has("manhwa") || lower.has("webtoon") -> return ContentCategory.MANHWA
            lower.has("manhua") -> return ContentCategory.MANHUA
            lower.has("manga") -> return ContentCategory.MANGA
        }
        if (MANHUA_CUES.any { lower.has(it) } || looksLikePinyin(name)) return ContentCategory.MANHUA
        if (MANHWA_CUES.any { lower.has(it) } || looksLikeKoreanRomanization(name)) return ContentCategory.MANHWA
        val westernNumbering = names.has("#\\d+") || names.has("issue ?\\d+") ||
            names.has("\\((19|20)\\d{2}\\)") || names.has("annual|omnibus|tpb")
        if (westernNumbering || COMIC_CUES.any { lower.has(it) }) return ContentCategory.COMIC
        return ContentCategory.MANGA
    }

    fun inferGenres(name: String, category: ContentCategory): List<String> {
        val lower = cleanTitle(name).lowercase()
        val found = LinkedHashSet<String>()
        for ((pattern, genres) in GENRE_RULES) {
            if (lower.has(pattern)) found.addAll(genres)
        }
        if (category == ContentCategory.MANHUA && found.isEmpty()) found.add("Martial Arts")
        return found.take(3)
    }

    private fun looksLikePinyin(name: String): Boolean {
        val words = name.lowercase().split(nonLetters).filter { it.length >= 2 }
        if (words.size < 2) return false
        val pinyin = words.count { PINYIN_SYLLABLE.matches(it) && it !in ENGLISH_SHORT_WORDS }
        return pinyin == words.size
    }

    private fun looksLikeKoreanRomanization(name: String): Boolean {
        val words = name.lowercase().split(nonLettersOrHyphen).filter { it.length >= 2 }
        if (words.isEmpty()) return false
        return words.count { KOREAN_ROMANIZATION.containsMatchIn(it) && it !in ENGLISH_SHORT_WORDS } >= 2
    }

    private val wordRegexCache = ConcurrentHashMap<String, Regex>()

    /** Whole-word match of [pattern] in a lowercase string. */
    private fun String.has(pattern: String): Boolean =
        wordRegexCache.getOrPut(pattern) { Regex("""(?<![a-z0-9])(?:$pattern)(?![a-z0-9])""") }
            .containsMatchIn(this)

    // --- Building the input for each kind of shelf entry --------------------------------------

    fun forRemoteSeries(title: String, items: List<ServerItemModel>): ClassificationInput =
        ClassificationInput(
            title = title,
            isComic = items.any { it.isMangaLike },
            itemNames = items.take(40).flatMap { listOf(it.title, it.relPath) },
            formats = items.map { it.normalizedFormat }.toSet(),
            itemCount = items.size,
            hasVolumeNumbering = items.any { it.volume != null || it.numberType.equals("volume", ignoreCase = true) },
            chapterCount = epubChapterCount(items)
        )

    fun forServerItem(item: ServerItemModel): ClassificationInput =
        ClassificationInput(
            title = item.seriesName?.takeIf { it.isNotBlank() } ?: item.title,
            isComic = item.isMangaLike,
            itemNames = listOf(item.title, item.relPath),
            formats = setOf(item.normalizedFormat),
            hasVolumeNumbering = item.volume != null || item.numberType.equals("volume", ignoreCase = true),
            chapterCount = epubChapterCount(listOf(item))
        )

    /** A streamed EPUB's page count is its chapter (spine) count. */
    private fun epubChapterCount(items: List<ServerItemModel>): Int? =
        items.filter { it.normalizedFormat == "epub" }.map { it.effectivePageCount }.filter { it > 0 }.maxOrNull()

    fun forLocalSeries(series: SeriesModel, chapters: List<ChapterModel>): ClassificationInput =
        ClassificationInput(
            title = series.title,
            isComic = chapters.isNotEmpty() && chapters.all { it.isMangaLike },
            itemNames = chapters.take(40).map { it.title },
            formats = chapters.map { it.kind.formatName() }.toSet(),
            itemCount = chapters.size
        )

    fun forLocalChapter(chapter: ChapterModel, serverItem: ServerItemModel? = null): ClassificationInput =
        serverItem?.let(::forServerItem) ?: ClassificationInput(
            title = chapter.title,
            isComic = chapter.isMangaLike,
            itemNames = listOfNotNull(chapter.title, chapter.fileNames.firstOrNull()),
            formats = setOf(chapter.kind.formatName())
        )

    private fun ChapterKind.formatName(): String = when (this) {
        ChapterKind.IMAGES -> "images"
        else -> wireName
    }

    fun resolve(key: String, input: ClassificationInput, stored: TitleMetadataModel?): ResolvedTitleMetadata {
        val auto = classify(input)
        return ResolvedTitleMetadata.resolve(key, auto.category, auto.genres, stored)
    }

    // --- Cue tables -----------------------------------------------------------------------------

    private val WEB_NOVEL_CUES = listOf(
        "regress(or|ion)", "returner", "sss-class", "[a-z]-class", "[a-z]-rank", "hunter", "cultivation",
        "leveling", "level up", "ranker", "reincarnat\\w*", "transmigrat\\w*", "system", "apocalypse",
        "murim", "martial", "immortal", "tower"
    )
    private val LIGHT_NOVEL_CUES = listOf(
        "villainess", "isekai", "another world", "reincarnated", "time loop", "short story collection"
    )
    private val MANHUA_CUES = listOf(
        "cultivat\\w*", "immortal\\w*", "sect", "dao", "qi", "martial peak", "martial god", "god of martial",
        "tales of demons", "soul land", "battle through the heavens", "apotheosis", "spirit sword"
    )
    private val MANHWA_CUES = listOf(
        "solo leveling", "leveling", "level up", "hunter", "regress(or|ion)", "returner", "murim", "necromancer",
        "player", "[a-z]-rank", "[a-z]-class", "ranker", "tower of god", "estate developer",
        "northern blade", "omniscient reader", "noblesse", "god of high school", "hardcore", "pigpen",
        "the breaker", "the boxer", "lookism", "remarried empress", "kill the hero", "dungeon reset"
    )
    private val COMIC_CUES = listOf(
        "batman", "superman", "spider-?man", "x-men", "avengers", "justice league", "marvel", "dc comics",
        "wonder woman", "deadpool", "invincible", "hellboy", "the walking dead", "watchmen", "sandman",
        "teenage mutant", "star wars", "transformers"
    )

    private val GENRE_RULES: List<Pair<String, List<String>>> = listOf(
        "love|romance|romantic|married|marriage|bride|wife|husband|darling|kiss\\w*|dating|empress|villainess|crush" to listOf("Romance"),
        "cultivat\\w*|immortal\\w*|sect|dao" to listOf("Cultivation", "Martial Arts"),
        "murim|martial|kung ?fu|blade|swords?(man)?" to listOf("Martial Arts", "Action"),
        "hunter|level(ing)?|level up|player|[a-z]-(rank|class)|ranker|dungeon|tower|system|regress(or|ion)|returner" to listOf("Action", "Fantasy"),
        "necromancer|demons?|dragons?|magic|witch(es)?|wizard|mage|elf|elves|god|gods|sorcer\\w*|fantasy|hat atelier" to listOf("Fantasy"),
        "isekai|another world|reincarnat\\w*|transmigrat\\w*|summoned" to listOf("Isekai"),
        "time loop|loop" to listOf("Fantasy"),
        "boxer|boxing|volleyball|haikyu!*|basketball|soccer|football|baseball|tennis|swimming" to listOf("Sports"),
        "detective|murder|mystery|case files?|diaries" to listOf("Mystery"),
        "death note|monster|killer|psycho\\w*" to listOf("Thriller", "Psychological"),
        "ghosts?|spirits?|yokai|curse[ds]?|souls?|noragami|stray god|vampire|dandadan" to listOf("Supernatural"),
        "high school|school|academy|classroom|polar opposites|b-side" to listOf("School Life"),
        "otaku|wotakoi|komi|kaguya|comedy|romantic killer" to listOf("Comedy"),
        "berserk|dark|horror|fire force|demon slayer|kimetsu" to listOf("Dark Fantasy"),
        "saga|viking|dynasty|kingdom|historical|yona of the dawn|apothecary" to listOf("Historical"),
        "delicious in dungeon|dress-up darling|slice of life|cafe|cooking|meet mom" to listOf("Slice of Life"),
        "dr\\.? ?stone|sci-?fi|space|robot|mecha|cyber\\w*" to listOf("Sci-Fi"),
        "one piece|bleach|soul eater|kagurabachi|adventure" to listOf("Adventure", "Action")
    )

    private val PINYIN_SYLLABLE = Regex(
        "^(zh|ch|sh|[bpmfdtnlgkhjqxrzcsyw])?(iang|iong|uang|ang|eng|ing|ong|uai|ian|iao|uan|ai|ei|ao|ou|an|en|in|un|ia|ie|iu|ua|uo|ue|ui|a|e|i|o|u)(n|ng)?$"
    )
    private val KOREAN_ROMANIZATION = Regex("eo|eu|ui|ae|-(ui|ga|eun|neun|reul|ui)\\b|^(ui|eui)$")
    private val ENGLISH_SHORT_WORDS = setOf(
        "the", "an", "and", "of", "to", "in", "on", "at", "go", "he", "she", "we", "me", "be", "no", "so",
        "a", "i", "you", "is", "it", "my", "by", "as", "or", "do", "up", "us", "man", "can", "one", "sun",
        "fan", "pan", "ran", "tan", "ban", "hen", "ten", "men", "pen", "den", "bin", "tin", "win", "pin",
        "sin", "fin", "gun", "run", "fun", "bun", "nun", "long", "song", "hang", "bang",
        "gang", "sang", "rang", "ping", "king", "ring", "sing", "wing", "die", "tie", "lie", "pie",
        "great", "heart", "hearts", "tears", "dear", "year", "years", "near", "clear", "bear", "fear", "wear",
        "read", "reader", "readers", "leader", "dream", "dreams", "queen", "blue", "true", "guide", "quiet",
        "beauty", "sequel", "season", "people"
    )
}
