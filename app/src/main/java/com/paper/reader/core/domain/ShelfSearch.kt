package com.paper.reader.core.domain

import java.util.Locale

/**
 * One book/series hit returned by [ShelfSearch], carrying the exact bookcase and book identity
 * so the Library screen can scroll straight to its shelf row (or Cover Grid tile) and highlight it.
 */
data class ShelfSearchMatch(
    val bookcaseId: String,
    val bookcaseIndex: Int,
    val book: ShelfBook,
    val displayTitle: String,
    val tier: Int
)

/**
 * Pure prefix-first search & navigation engine for the Library bookshelf and cover grid.
 *
 * Ranking prioritizes prefix matches in shelf visual order so typing `"s"` immediately navigates
 * to where titles starting with `"S"` stand on the shelf, `"so"` narrows to `"Solo..."`, etc.:
 * - Tier 0: Series or book title starts with the query.
 * - Tier 1: Title after leading article (`The `, `A `, `An `) starts with the query.
 * - Tier 2: Any word inside the title/series starts with the query.
 * - Tier 3: Substring match anywhere in title, series name, or author.
 */
object ShelfSearch {

    private val LEADING_ARTICLE = Regex("""^(?:the|a|an)\s+""")
    private val WORD_SPLIT = Regex("""[\s\-_:;/.,!?()\[\]'"]+""")

    /**
     * Finds all matching books across [bookcases] for [rawQuery], ordered by match tier first,
     * then active-bookcase priority, then exact shelf visual order (top-to-bottom, left-to-right).
     */
    fun findMatches(
        rawQuery: String,
        bookcases: List<BookshelfConfig>,
        groupsByBookcaseId: Map<String, List<ShelfGroup>>,
        activeBookcaseId: String? = null
    ): List<ShelfSearchMatch> {
        val query = rawQuery.trim().lowercase(Locale.ROOT)
        if (query.isEmpty() || bookcases.isEmpty()) return emptyList()

        data class ScoredCandidate(
            val match: ShelfSearchMatch,
            val isActiveBookcase: Boolean,
            val visualOrder: Int,
            val seriesDedupeKey: String?,
            val matchedVolumeSpecifically: Boolean
        )

        val candidates = ArrayList<ScoredCandidate>()
        var orderCounter = 0

        bookcases.forEachIndexed { bcIndex, bookcase ->
            val groups = groupsByBookcaseId[bookcase.id].orEmpty()
            val isActive = bookcase.id == activeBookcaseId
            for (group in groups) {
                for (book in group.books) {
                    val visualOrd = orderCounter++
                    val titleLower = book.title.trim().lowercase(Locale.ROOT)
                    val seriesLower = book.seriesName?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    val groupLower = group.title.trim().lowercase(Locale.ROOT)
                    val authorLower = book.author?.trim()?.lowercase(Locale.ROOT).orEmpty()

                    val titleTier = scoreField(titleLower, query)
                    val seriesTier = if (seriesLower.isNotEmpty()) scoreField(seriesLower, query) else Int.MAX_VALUE
                    val groupTier = if (groupLower.isNotEmpty()) scoreField(groupLower, query) else Int.MAX_VALUE
                    val authorTier = if (authorLower.isNotEmpty() && authorLower.contains(query)) 3 else Int.MAX_VALUE

                    val bestTier = minOf(titleTier, seriesTier, groupTier, authorTier)
                    if (bestTier == Int.MAX_VALUE) continue

                    val matchedVolumeSpecifically = titleTier < seriesTier && titleTier < groupTier
                    val displayLabel = when {
                        matchedVolumeSpecifically -> book.title
                        !book.seriesName.isNullOrBlank() && seriesTier <= titleTier -> book.seriesName
                        else -> book.title
                    }
                    val seriesKey = when {
                        !book.seriesName.isNullOrBlank() -> "${bookcase.id}|s:${seriesLower}"
                        !group.isMangaSection && group.books.size > 1 -> "${bookcase.id}|g:${group.id}"
                        else -> null
                    }
                    candidates += ScoredCandidate(
                        match = ShelfSearchMatch(
                            bookcaseId = bookcase.id,
                            bookcaseIndex = bcIndex,
                            book = book,
                            displayTitle = displayLabel,
                            tier = bestTier
                        ),
                        isActiveBookcase = isActive,
                        visualOrder = visualOrd,
                        seriesDedupeKey = seriesKey,
                        matchedVolumeSpecifically = matchedVolumeSpecifically
                    )
                }
            }
        }

        // Collapse duplicate volumes of the same series when they only matched at the series level,
        // keeping the first volume on the shelf so stepping through matches jumps between distinct titles.
        val seenBookIds = HashSet<String>()
        val seenSeriesKeys = HashSet<String>()
        return candidates
            .sortedWith(
                compareBy<ScoredCandidate> { it.match.tier }
                    .thenBy { if (it.isActiveBookcase) 0 else 1 }
                    .thenBy { it.visualOrder }
            )
            .mapNotNull { c ->
                val bookUnique = "${c.match.bookcaseId}|${c.match.book.id}"
                if (!seenBookIds.add(bookUnique)) return@mapNotNull null
                if (!c.matchedVolumeSpecifically && c.seriesDedupeKey != null) {
                    if (!seenSeriesKeys.add(c.seriesDedupeKey)) return@mapNotNull null
                }
                c.match
            }
    }

    /** Finds the row index in [rows] containing [bookId], or -1 if not present. */
    fun findRowIndexForBook(rows: List<ShelfRow>, bookId: String): Int =
        rows.indexOfFirst { row -> row.allBooks.any { it.id == bookId } }

    private fun scoreField(lower: String, query: String): Int {
        if (lower.isEmpty()) return Int.MAX_VALUE
        if (lower.startsWith(query)) return 0
        val noArticle = LEADING_ARTICLE.replaceFirst(lower, "")
        if (noArticle != lower && noArticle.startsWith(query)) return 1
        val words = lower.split(WORD_SPLIT)
        if (words.any { it.startsWith(query) }) return 2
        if (lower.contains(query)) return 3
        return Int.MAX_VALUE
    }
}
