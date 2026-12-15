package com.paper.reader.core.domain

import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** One face-down card in All Stats: what it measures ([label]) and, once flipped, its [value]. */
data class StatCard(
    val label: String,
    val value: String,
    val detail: String = "",
    /** The [YearlyRecap] properties (or record kinds) this card shows; used to prove nothing is left out. */
    val sources: Set<String> = emptySet()
)

data class StatSection(val title: String, val cards: List<StatCard>)

/** Library-wide counts that aren't reading activity. */
data class LibraryTotals(
    val titlesOnShelf: Int = 0,
    val downloaded: Int = 0,
    val pageBookmarks: Int = 0
)

/**
 * Every statistic Paper keeps, visible and hidden, as cards to flip in All Stats. Nothing is truly
 * hidden: each [YearlyRecap] property and each [RecordKind] has a card, with "—" until there's data.
 */
object AllStatsCatalog {
    private const val NONE = "—"

    fun build(recap: YearlyRecap, records: Map<RecordKind, PeriodRecord>, library: LibraryTotals): List<StatSection> {
        val r = recap
        fun card(label: String, value: String?, detail: String = "", vararg sources: String) =
            StatCard(label, value?.takeIf { it.isNotBlank() } ?: NONE, detail, sources.toSet())
        fun dur(seconds: Int) = if (seconds > 0) RecapFormat.duration(seconds) else null
        fun durF(seconds: Float?) = seconds?.takeIf { it > 0f }?.let { RecapFormat.duration(it.roundToInt()) }
        fun titled(p: Pair<String, Int>?, unit: (Int) -> String) = p?.let { unit(it.second) } to (p?.first ?: "")
        fun list(pairs: List<Pair<String, Int>>, unit: String) =
            pairs.take(5).joinToString("\n") { "${it.first} · ${RecapFormat.count(it.second, unit)}" }.ifBlank { null }
        fun map(m: Map<String, Int>, unit: String) =
            m.entries.take(6).joinToString("\n") { "${it.key.replaceFirstChar(Char::uppercase)} · ${RecapFormat.count(it.value, unit)}" }.ifBlank { null }
        fun storyLine(s: StoryYearSummary?) = s?.title

        val volume = StatSection(
            "Reading volume", listOf(
                card("Pages read", RecapFormat.number(r.pages), "", "pages"),
                card("Words read", RecapFormat.number(r.words), "", "words"),
                card("Manga & comic pages", RecapFormat.number(r.mangaPages), "", "mangaPages"),
                card("Book pages", RecapFormat.number(r.bookPages), "", "bookPages"),
                card("Days with reading", RecapFormat.number(r.daysRead), "", "daysRead"),
                card("Titles read", RecapFormat.number(r.titlesRead), "", "titlesRead"),
                card("Books & chapters finished", RecapFormat.number(r.finished), "", "finished"),
                card("Read offline", RecapFormat.count(r.offlinePages, "page"), RecapFormat.count(r.offlineWords, "word"), "offlinePages", "offlineWords"),
                card("In novels", RecapFormat.decimal(r.novelEquivalents), "Average 80,000-word novels", "novelEquivalents"),
                card("In manga volumes", RecapFormat.decimal(r.mangaTankobonEquivalents), "192-page volumes", "mangaTankobonEquivalents"),
                card("In Lord of the Rings", RecapFormat.decimal(r.lotrTrilogyEquivalents, 2), "Whole trilogies, by words", "lotrTrilogyEquivalents"),
                card("In Harry Potter", RecapFormat.decimal(r.harryPotterSeriesEquivalents, 2), "Whole 7-book series, by words", "harryPotterSeriesEquivalents"),
                card("Stack of pages", "${RecapFormat.decimal(r.estimatedStackCm)} cm", "Every page turned, piled up", "estimatedStackCm")
            )
        )

        val pace = StatSection(
            "Time & pace", listOf(
                card("Time reading", dur(r.totalActiveSeconds), "", "totalActiveSeconds"),
                card("Per page", durF(r.avgSecondsPerPage), "", "avgSecondsPerPage"),
                card("Per book page", durF(r.avgSecondsPerBookPage), "", "avgSecondsPerBookPage"),
                card("Per manga page", durF(r.avgSecondsPerMangaPage), "", "avgSecondsPerMangaPage"),
                card("Per chapter", durF(r.avgSecondsPerChapter), "", "avgSecondsPerChapter"),
                card("Per book chapter", durF(r.avgSecondsPerBookChapter), "", "avgSecondsPerBookChapter"),
                card("Per manga chapter", durF(r.avgSecondsPerMangaChapter), "", "avgSecondsPerMangaChapter"),
                card("Per finished book", durF(r.avgSecondsPerCompletedBook), "", "avgSecondsPerCompletedBook"),
                card("Manga pages a minute", r.avgMangaPagesPerMinute?.let { RecapFormat.decimal(it) }, "", "avgMangaPagesPerMinute"),
                card("Book words a minute", r.avgBookWordsPerMinute?.let { RecapFormat.number(it.roundToInt()) }, "", "avgBookWordsPerMinute"),
                titled(r.fastestCompletedChapter) { RecapFormat.duration(it) }.let { (v, t) -> card("Fastest chapter", v, t, "fastestCompletedChapter") },
                titled(r.slowestCompletedChapter) { RecapFormat.duration(it) }.let { (v, t) -> card("Slowest chapter", v, t, "slowestCompletedChapter") },
                titled(r.fastestCompletedBookActiveSeconds) { RecapFormat.duration(it) }.let { (v, t) -> card("Quickest book", v, t, "fastestCompletedBookActiveSeconds") },
                titled(r.longestCompletedBookActiveSeconds) { RecapFormat.duration(it) }.let { (v, t) -> card("Longest book", v, t, "longestCompletedBookActiveSeconds") },
                card("Fastest binge", storyLine(r.fastestBingeStory), r.fastestBingeStory?.pagesPerMinute?.let { "${RecapFormat.decimal(it)} pages a minute" } ?: "", "fastestBingeStory"),
                card("Most savored", storyLine(r.slowestSavoredStory), r.slowestSavoredStory?.pagesPerMinute?.let { "${RecapFormat.decimal(it)} pages a minute" } ?: "", "slowestSavoredStory")
            )
        )

        val weekdays = java.time.DayOfWeek.entries
        val habits = StatSection(
            "Habits", listOf(
                card("Reading persona", r.readerPersona?.displayName, r.readerPersona?.subtitle ?: "", "readerPersona"),
                card("Busiest hour", r.peakHour?.let { RecapFormat.hour(it) }, "", "peakHour"),
                card("Pages by hour", hours(r.hourlyPages), "", "hourlyPages"),
                card("Words by hour", hours(r.hourlyWords), "", "hourlyWords"),
                card("Time by hour", hours(r.hourlyActiveSeconds.map { it / 60 }), "In minutes", "hourlyActiveSeconds"),
                card("Busiest weekday", r.peakWeekday?.getDisplayName(TextStyle.FULL, Locale.US), "", "peakWeekday"),
                card("Pages by weekday", weekdays.mapIndexed { i, d -> "${d.getDisplayName(TextStyle.SHORT, Locale.US)} ${r.weekdayPages.getOrElse(i) { 0 }}" }.joinToString(" · ").takeIf { r.weekdayPages.any { it > 0 } }, "", "weekdayPages"),
                card("Words by weekday", weekdays.mapIndexed { i, d -> "${d.getDisplayName(TextStyle.SHORT, Locale.US)} ${r.weekdayWords.getOrElse(i) { 0 }}" }.joinToString(" · ").takeIf { r.weekdayWords.any { it > 0 } }, "", "weekdayWords"),
                card("Weekend share", if (r.pages > 0) RecapFormat.percent(r.weekendShare) else null, "Of pages read on Saturday or Sunday", "weekendShare"),
                card("Longest sitting", dur(r.longestSittingSeconds), r.longestSittingStory ?: "", "longestSittingSeconds", "longestSittingStory"),
                card("Most chapters in a sitting", r.mostChaptersInOneSitting.takeIf { it > 0 }?.toString(), "", "mostChaptersInOneSitting"),
                card("Biggest binge day", r.biggestBingeDay?.let { RecapFormat.fullDate(it) }, RecapFormat.count(r.biggestBingeDayPages, "page"), "biggestBingeDay", "biggestBingeDayPages"),
                card("Busiest month", r.peakMonth?.month?.let { "${it.month.getDisplayName(TextStyle.FULL, Locale.US)} ${it.year}" }, r.peakMonth?.let { RecapFormat.count(it.pages, "page") } ?: "", "peakMonth"),
                card("Month by month", r.months.filter { it.daysRead > 0 }.joinToString("\n") { "${it.month.month.getDisplayName(TextStyle.SHORT, Locale.US)} ${it.month.year} · ${RecapFormat.count(it.pages, "page")}" + (it.topStory?.let { s -> " · ${s.title}" } ?: "") }.ifBlank { null }, "", "months"),
                card("First read", r.firstReadOfYear, r.firstReadDate?.let { RecapFormat.fullDate(it) } ?: "", "firstReadOfYear", "firstReadDate"),
                card("Latest read", r.lastReadOfYear, r.lastReadDate?.let { RecapFormat.fullDate(it) } ?: "", "lastReadOfYear", "lastReadDate")
            )
        )

        val streaks = StatSection(
            "Streaks", listOf(
                card("Current streak", RecapFormat.count(r.currentStreak, "day"), "", "currentStreak"),
                card("Longest streak in this period", r.longestStreak?.let { RecapFormat.count(it.days, "day") }, r.longestStreak?.let { "${RecapFormat.fullDate(it.start)} – ${RecapFormat.fullDate(it.end)}" } ?: "", "longestStreak"),
                card("Longest streak ever", r.allTimeLongestStreak?.let { RecapFormat.count(it.days, "day") }, r.allTimeLongestStreak?.let { "${RecapFormat.fullDate(it.start)} – ${RecapFormat.fullDate(it.end)}" } ?: "", "allTimeLongestStreak")
            )
        )

        val stories = StatSection(
            "Stories", listOf(
                card("Top stories", r.topStories.take(5).joinToString("\n") { "${it.title} · ${RecapFormat.count(it.pages, "page")}" }.ifBlank { null }, "", "topStories"),
                card("Rereads", r.rereads.take(5).joinToString("\n") { it.title }.ifBlank { null }, "", "rereads"),
                card("Pages reread", RecapFormat.number(r.totalRereadPages), RecapFormat.count(r.totalRereadWords, "word"), "totalRereadPages", "totalRereadWords"),
                card("Finished again", RecapFormat.number(r.totalRereadFinished), "", "totalRereadFinished"),
                card("Types read", map(r.categoryBreakdown, "page"), "", "categoryBreakdown"),
                card("Top genres", list(r.topGenres, "page"), "", "topGenres"),
                card("Top authors", list(r.topAuthors, "page"), "", "topAuthors"),
                card("Series read", RecapFormat.number(r.seriesStarted), "", "seriesStarted"),
                card("Series finished", RecapFormat.number(r.seriesFinished), "", "seriesFinished"),
                titled(r.mostFaithfulSeries) { RecapFormat.count(it, "month") }.let { (v, t) -> card("Most faithful", v, t, "mostFaithfulSeries") },
                titled(r.fastestFinishedBook) { RecapFormat.count(it, "day") }.let { (v, t) -> card("Finished fastest", v, t, "fastestFinishedBook") },
                titled(r.longestSlowBurnBook) { RecapFormat.count(it, "day") }.let { (v, t) -> card("Slowest burn", v, t, "longestSlowBurnBook") },
                titled(r.comebackStory) { "Back after ${RecapFormat.count(it, "day")}" }.let { (v, t) -> card("Comeback", v, t, "comebackStory") },
                card("Marathon stories", RecapFormat.number(r.marathonStoriesCount), "50+ pages or 3+ finishes in one day", "marathonStoriesCount"),
                card("Paused stories", RecapFormat.number(r.pausedStoriesCount), "Unfinished, untouched for 30+ days", "pausedStoriesCount")
            )
        )

        val notes = StatSection(
            "Highlights & bookmarks", listOf(
                card("Highlights", RecapFormat.number(r.totalHighlights), "", "totalHighlights"),
                card("Notes", RecapFormat.number(r.totalNotes), "", "totalNotes"),
                card("Most highlighted", storyLine(r.mostHighlightedStory), r.mostHighlightedStory?.let { RecapFormat.count(it.highlights, "highlight") } ?: "", "mostHighlightedStory"),
                card("Highlight colors", map(r.highlightColorCounts, "highlight"), "", "highlightColorCounts"),
                card("Favorite color", r.favoriteHighlightColor?.replaceFirstChar(Char::uppercase), "", "favoriteHighlightColor"),
                card("A favorite line", r.sampleFavoriteQuote?.let { "“$it”" }, "", "sampleFavoriteQuote"),
                card("Bookmarks added", RecapFormat.number(r.totalBookmarksAdded), "", "totalBookmarksAdded"),
                card("Bookmark jumps", RecapFormat.number(r.totalBookmarkJumps), "", "totalBookmarkJumps"),
                titled(r.mostBookmarkedStory) { RecapFormat.count(it, "bookmark") }.let { (v, t) -> card("Most bookmarked", v, t, "mostBookmarkedStory") }
            )
        )

        val display = StatSection(
            "Display & reading setup", listOf(
                card("Favorite theme", r.favoriteTheme?.replaceFirstChar(Char::uppercase), "", "favoriteTheme"),
                card("Pages by theme", map(r.themeBreakdown, "page"), "", "themeBreakdown"),
                card("With night light", RecapFormat.count(r.nightLightPages, "page"), "", "nightLightPages"),
                card("Two-page spreads", RecapFormat.count(r.unfoldedSpreadPages, "page"), "Unfolded, both pages side by side", "unfoldedSpreadPages"),
                card("Single pages", RecapFormat.count(r.singlePagePages, "page"), "", "singlePagePages"),
                card("Zooms", RecapFormat.number(r.totalZoomUses), "Pinch, double-tap and bubble magnifier", "totalZoomUses")
            )
        )

        val focus = StatSection(
            "Focus", listOf(
                card("Focused sessions", RecapFormat.number(r.totalUndisturbedSessions), "Reading without a break", "totalUndisturbedSessions"),
                card("Focused time", dur(r.totalUndisturbedSeconds), "", "totalUndisturbedSeconds"),
                card("Longest focus", dur(r.longestUndisturbedSessionSeconds), r.longestUndisturbedSessionStory ?: "", "longestUndisturbedSessionSeconds", "longestUndisturbedSessionStory"),
                card("Average focus", durF(r.avgUndisturbedSessionSeconds), "", "avgUndisturbedSessionSeconds"),
                card("Focus by story", r.undisturbedByStory.values.sortedByDescending { it.totalSeconds }.take(5)
                    .joinToString("\n") { "${it.storyTitle} · ${RecapFormat.duration(it.totalSeconds)}" }.ifBlank { null }, "", "undisturbedByStory")
            )
        )

        val recordCards = RecordKind.entries.map { kind ->
            val rec = records[kind]
            StatCard(
                label = kind.title,
                value = rec?.let { kind.display(it.best.value) } ?: NONE,
                detail = rec?.let { listOfNotNull(RecapFormat.fullDate(it.best.day), it.best.storyTitle, if (it.isNew) "New record" else null).joinToString(" · ") } ?: "",
                sources = setOf("record:${kind.name}")
            )
        }

        val libraryCards = StatSection(
            "Library", listOf(
                StatCard("Titles on your shelves", RecapFormat.number(library.titlesOnShelf)),
                StatCard("Downloaded", RecapFormat.number(library.downloaded)),
                StatCard("Page bookmarks saved", RecapFormat.number(library.pageBookmarks)),
                StatCard("Period covered", periodName(r), sources = setOf("year", "hasData"))
            )
        )

        return listOf(volume, pace, habits, streaks, stories, notes, display, focus, StatSection("Personal records", recordCards), libraryCards)
    }

    private fun periodName(r: YearlyRecap): String {
        val active = r.months.filter { it.daysRead > 0 }
        return when {
            active.isEmpty() -> NONE
            active.size == 1 -> "${active.first().month.month.getDisplayName(TextStyle.FULL, Locale.US)} ${active.first().month.year}"
            else -> "${active.first().month.month.getDisplayName(TextStyle.SHORT, Locale.US)} ${active.first().month.year} – " +
                "${active.last().month.month.getDisplayName(TextStyle.SHORT, Locale.US)} ${active.last().month.year}"
        }
    }

    /** A 24-hour series as its busiest hours: "9 PM 120 · 10 PM 96 · …". */
    private fun hours(values: List<Int>): String? {
        if (values.none { it > 0 }) return null
        return values.withIndex().filter { it.value > 0 }.sortedByDescending { it.value }.take(4)
            .joinToString(" · ") { "${RecapFormat.hour(it.index)} ${it.value}" }
    }
}
