package com.paper.reader.core.domain

/**
 * Recognises spin-off series (side stories, short-story collections, sequels, anthologies) so
 * they sit with their main series: "7th Time Loop Short Stories" belongs to "7th Time Loop",
 * "THE BREAKER - NEW WAVES" to "THE BREAKER".
 *
 * A series is a spin-off of another when its name starts with the other's whole name (word by
 * word, ignoring punctuation and case), has something more, and at least one of these holds:
 * - a separator follows the main name (`:`, `-`, `–`, `(`…): "Tokyo Ghoul: re";
 * - the rest names a kind of spin-off ("Short Stories", "Side Story", "Gaiden", "Extra"…);
 * - both list the same author;
 * - the main name is specific (two or more words besides "the/a/an") and the rest is short
 *   (three words or fewer): "My Dress-Up Darling XOXO!".
 * Different authors (when both are known) always mean different series, so "Berserk of Gluttony"
 * never joins "Berserk". Books and manga are matched only among themselves.
 */
object SpinOffs {

    data class Candidate(
        val key: String,
        val title: String,
        val author: String?,
        /** Only series can be a main series; single books can still be spin-offs. */
        val isSeries: Boolean
    )

    private val SEPARATORS = setOf(':', '-', '–', '—', '(', '[', '~', '|', '/', '꞉')
    private val ARTICLES = setOf("the", "a", "an")
    private val KEYWORDS = listOf(
        "short story", "short stories", "side story", "side stories", "gaiden", "spin off", "spinoff",
        "extra", "extras", "anthology", "prequel", "sequel", "after story", "afterstory", "another",
        "sword oratoria", "on the side", "special", "omake", "bonus", "one shot", "oneshot", "collection",
        "origins", "chronicle", "chronicles", "episode", "fanbook", "fan book", "memories", "zero", "ex",
        "if", "side", "official", "comic anthology", "novel", "re"
    )

    private val NON_WORD = Regex("""[^\p{L}\p{N}]+""")
    private val MEDIA_QUALIFIER = Regex(
        """(?i)\s*[\(\[]\s*(?:manga|light\s*novels?|ln|novels?|manhwa|manhua|comics?|webtoon|books?)\s*[\)\]]\s*$"""
    )

    internal fun words(s: String): List<String> = wordLists[s]

    private fun splitWords(s: String): List<String> =
        s.lowercase().replace('꞉', ':').split(NON_WORD).filter { it.isNotEmpty() }

    /** Strips an optional trailing media tag like "(Manga)" or "[Light Novel]" from a series title. */
    fun baseSeriesTitle(title: String): String =
        title.replace(MEDIA_QUALIFIER, "").trim().ifBlank { title.trim() }

    // Matching compares every title with every other each time the shelf is built, and the
    // regexes above ran for both titles of every pair: ~1 s on the main thread on a library of a
    // few hundred series (2026-12-14). These depend only on the string, so they are remembered.
    private val wordLists = StringMemo<List<String>> { splitWords(it) }
    private val baseTitles = StringMemo<String> { baseSeriesTitle(it) }
    private val titleWordLists = StringMemo<List<String>> { words(baseTitles[it]) }
    private val authorWordSets = StringMemo<Set<String>> { words(it).toSet() }

    /** [words] of [baseSeriesTitle] of [title], remembered. */
    internal fun titleWords(title: String): List<String> = titleWordLists[title]

    private fun sameAuthor(a: String?, b: String?): Boolean? {
        val x = a?.let { authorWordSets[it] }?.takeIf { it.isNotEmpty() } ?: return null
        val y = b?.let { authorWordSets[it] }?.takeIf { it.isNotEmpty() } ?: return null
        return x == y || x.containsAll(y) || y.containsAll(x)
    }

    /**
     * True when [a] and [b] represent the same series across different media types (e.g. a Light
     * Novel and its Manga adaptation), ignoring case, punctuation, and trailing "(Manga)" /
     * "(Light Novel)" qualifiers, unless both list different known authors.
     */
    fun isSameSeries(a: Candidate, b: Candidate): Boolean {
        if (a.key == b.key) return false
        val aw = titleWords(a.title)
        val bw = titleWords(b.title)
        if (aw.isEmpty() || aw != bw) return false
        if (sameAuthor(a.author, b.author) == false) return false
        return true
    }

    /** True when [child] is a spin-off of [parent] by the rules above. */
    fun isSpinOff(parent: Candidate, child: Candidate): Boolean {
        if (!parent.isSeries || parent.key == child.key) return false
        val pw = titleWords(parent.title)
        val cw = titleWords(child.title)
        if (pw.isEmpty() || cw.size <= pw.size || cw.subList(0, pw.size) != pw) return false
        if (pw.joinToString("").length < 3) return false
        val authors = sameAuthor(parent.author, child.author)
        if (authors == false) return false
        val rest = cw.subList(pw.size, cw.size)
        val restText = " ${rest.joinToString(" ")} "
        if (KEYWORDS.any { restText.contains(" $it ") }) return true
        if (authors == true) return true
        if (separatorFollows(baseTitles[child.title], pw)) return true
        val significant = pw.count { it !in ARTICLES }
        return significant >= 2 && rest.size <= 3
    }

    /** Whether the character right after the main name's words in [title] is a separator. */
    private fun separatorFollows(title: String, parentWords: List<String>): Boolean {
        var i = 0
        var matched = 0
        val t = title.lowercase()
        while (i < t.length && matched < parentWords.size) {
            while (i < t.length && !t[i].isLetterOrDigit()) i++
            val start = i
            while (i < t.length && t[i].isLetterOrDigit()) i++
            if (t.substring(start, i) != parentWords[matched]) return false
            matched++
        }
        while (i < t.length && !t[i].isLetterOrDigit()) {
            if (t[i] in SEPARATORS) return true
            i++
        }
        return false
    }

    /**
     * For each spin-off, the key of its main series (always a root: spin-offs of spin-offs join
     * the same main series). The most specific main name wins when several match.
     */
    fun parents(candidates: List<Candidate>, separated: Set<String> = emptySet()): Map<String, String> {
        val direct = HashMap<String, String>()
        for (child in candidates) {
            if (child.key in separated) continue
            val parent = candidates
                .filter { isSpinOff(it, child) }
                .maxByOrNull { titleWords(it.title).size }
                ?: continue
            direct[child.key] = parent.key
        }
        // Flatten chains to the root series.
        return direct.mapValues { (_, p) ->
            var root = p
            val seen = HashSet<String>()
            while (direct[root] != null && seen.add(root)) root = direct.getValue(root)
            root
        }
    }

    /**
     * Spin-offs that were [separated] by the user but would otherwise match: key → main key.
     * Lets the menu offer to put them back.
     */
    fun separatedParents(candidates: List<Candidate>, separated: Set<String>): Map<String, String> {
        if (separated.isEmpty()) return emptyMap()
        val all = parents(candidates)
        return all.filterKeys { it in separated }
    }

    /**
     * Side series kept inside one series folder ("Danmachi/DanMachi - Sword Oratoria - Volume 03.epub"
     * next to "Danmachi/DanMachi - Volume 03.epub"). For each file name, the name of the side series
     * it belongs to ("Sword Oratoria"), or null for the main series.
     *
     * The series name of a file is what comes before its volume number, with release tags
     * (`[Yen Press]`, `{v2}`) removed. A short-story volume ("Volume 13.5 - SS1") counts as
     * "Short Stories". The main series is the name that matches the folder, else the most common one.
     * Other names lose the main name in front ("DanMachi - Familia Chronicle" → "Familia Chronicle"),
     * and names that end the same way are one side series ("… On the Side - Sword Oratoria").
     */
    fun sideSeriesLabels(seriesName: String, fileNames: List<String>): List<String?> {
        if (fileNames.size < 2) return fileNames.map { null }
        val bases = fileNames.map(::seriesPartOf)
        val keys = bases.map { words(it).joinToString(" ") }
        val seriesKey = words(seriesName).joinToString(" ")
        val mainKey = keys.firstOrNull { it == seriesKey }
            ?: keys.groupingBy { it }.eachCount().maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { -it.key.length })!!.key
        val mainWords = mainKey.split(' ').filter { it.isNotEmpty() }
        val seriesWords = seriesKey.split(' ').filter { it.isNotEmpty() }

        fun label(base: String, key: String): String? {
            if (key == mainKey || key.isEmpty()) return null
            val w = key.split(' ')
            val prefix = listOf(mainWords, seriesWords).filter { it.isNotEmpty() && w.size > it.size && w.subList(0, it.size) == it }
                .maxByOrNull { it.size }
            if (prefix == null) return base.trim()
            // Keep the original spelling of what follows the main name.
            val tail = dropLeadingWords(base, prefix.size)
            return tail.ifBlank { null }
        }

        val raw = bases.mapIndexed { i, b -> label(b, keys[i]) }
        // Merge labels that end with another, shorter label ("X On the Side - Sword Oratoria" → "Sword Oratoria").
        val distinct = raw.filterNotNull().distinctBy { words(it).joinToString(" ") }
        fun canonical(l: String): String {
            val lw = words(l)
            return distinct
                .filter { o -> val ow = words(o); ow.size < lw.size && lw.takeLast(ow.size) == ow }
                .minByOrNull { words(it).size } ?: distinct.first { words(it) == lw }
        }
        return raw.map { it?.let(::canonical) }
    }

    private val VOLUME_MARKER = Regex(
        """(?i)(?:^|[\s_\-–—,.(])(?:volume|vol\.?|v|book|ln|part)\s*\.?\s*\d"""
    )
    // Closing brackets escaped: Android's ICU regex rejects a bare `}` (the JVM's accepts it).
    private val RELEASE_TAGS = Regex("""\[[^\]]*\]|\{[^\}]*\}""")
    private val FILE_EXTENSION = Regex("""\.[A-Za-z][A-Za-z0-9]{1,4}$""")
    private val SHORT_STORY_MARKER = Regex("""(?i)\bSS\s*\d*\b|short stor|side stor""")

    private val seriesParts = StringMemo<String> { computeSeriesPartOf(it) }

    /** The series part of a file name: text before the volume number, without release tags. */
    internal fun seriesPartOf(fileName: String): String = seriesParts[fileName]

    private fun computeSeriesPartOf(fileName: String): String {
        var t = fileName.substringAfterLast('/').replace(FILE_EXTENSION, "")
        t = t.replace(RELEASE_TAGS, " ")
        val m = VOLUME_MARKER.find(t)
        val before = if (m != null) t.substring(0, m.range.first + if (t[m.range.first].isLetter()) 0 else 1) else t
        val after = if (m != null) t.substring(m.range.last + 1) else ""
        var base = before.trim().trimEnd('-', '–', '—', ',', ':', ' ', '_').trim()
        if (SHORT_STORY_MARKER.containsMatchIn(after) && !SHORT_STORY_MARKER.containsMatchIn(base)) base += " - Short Stories"
        return base
    }

    /** [text] without its first [n] words and the separators after them. */
    private fun dropLeadingWords(text: String, n: Int): String {
        var i = 0
        var count = 0
        while (i < text.length && count < n) {
            while (i < text.length && !text[i].isLetterOrDigit()) i++
            while (i < text.length && text[i].isLetterOrDigit()) i++
            count++
        }
        return text.substring(i).trimStart { !it.isLetterOrDigit() }.trim()
    }
}

/**
 * A remembered pure function of a string. Bounded: it starts over past [MAX] entries, which a
 * library's titles and authors stay well below.
 */
private class StringMemo<T : Any>(private val compute: (String) -> T) {
    private val map = java.util.concurrent.ConcurrentHashMap<String, T>()
    operator fun get(key: String): T {
        map[key]?.let { return it }
        if (map.size > MAX) map.clear()
        return compute(key).also { map[key] = it }
    }
    private companion object {
        const val MAX = 20_000
    }
}
