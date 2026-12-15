package com.paper.reader.core.domain

import com.paper.reader.core.database.EpubHighlightEntity
import com.paper.reader.core.database.ReadingChapterTimingEntity
import com.paper.reader.core.database.ReadingHourlyEntity
import com.paper.reader.core.database.ReadingLogEntity
import com.paper.reader.core.database.ReadingSessionEntity
import com.paper.reader.core.database.ReadingUndisturbedSessionEntity
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.TitleMetadataModel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Time-of-day reading persona derived from the hidden 24-hour reading histogram. */
enum class ReaderPersona(val displayName: String, val subtitle: String) {
    EARLY_BIRD("Early Bird", "Most of your reading happens in the morning"),
    AFTERNOON_READER("Afternoon Reader", "Your peak reading hours are midday"),
    EVENING_READER("Evening Reader", "You unwind with stories in the evening"),
    NIGHT_OWL("Night Owl", "You live for late-night page turns");

    companion object {
        fun forHour(hour: Int): ReaderPersona = when (hour) {
            in 5..10 -> EARLY_BIRD
            in 11..16 -> AFTERNOON_READER
            in 17..21 -> EVENING_READER
            else -> NIGHT_OWL
        }
    }
}

/** A consecutive run of days with reading activity. */
data class StreakRun(
    val days: Int,
    val start: LocalDate,
    val end: LocalDate
)

/**
 * Which months the Reading calendar can browse: the current month, every month on or after the
 * app's install month (even if unused), and any earlier month that has recorded reading stats.
 */
object CalendarMonthRange {
    fun viewableMonths(
        installMonth: YearMonth?,
        activeDays: Collection<LocalDate>,
        today: LocalDate
    ): List<YearMonth> {
        val current = YearMonth.from(today)
        val set = sortedSetOf<YearMonth>()
        set += current
        for (day in activeDays) {
            val ym = YearMonth.from(day)
            if (!ym.isAfter(current)) set += ym
        }
        val start = installMonth?.takeIf { !it.isAfter(current) } ?: current
        var cursor = start
        while (!cursor.isAfter(current)) {
            set += cursor
            cursor = cursor.plusMonths(1)
        }
        return set.toList()
    }

    fun previous(current: YearMonth, viewable: List<YearMonth>): YearMonth? =
        viewable.lastOrNull { it.isBefore(current) }

    fun next(current: YearMonth, viewable: List<YearMonth>): YearMonth? =
        viewable.firstOrNull { it.isAfter(current) }
}

/** Current and longest reading streaks computed from distinct active reading days. */
data class ReadingStreaks(
    /** Consecutive active reading days ending today, or yesterday if nothing has been read yet today. */
    val current: Int = 0,
    /** True when today already has reading logged. */
    val readToday: Boolean = false,
    /** Longest consecutive run across all considered days (null if none). */
    val longest: StreakRun? = null
)

object ReadingStreakCalculator {
    /**
     * Computes current and longest streaks from [activeDates]. Duplicate or unsorted dates are
     * handled. Tie-breaks equal longest runs in favor of the most recent run.
     */
    fun compute(activeDates: Collection<LocalDate>, today: LocalDate): ReadingStreaks {
        if (activeDates.isEmpty()) return ReadingStreaks()
        val sorted = activeDates.distinct().sorted()
        val longest = longestRun(sorted)

        val dateSet = sorted.toHashSet()
        val readToday = today in dateSet
        var cursor = when {
            readToday -> today
            today.minusDays(1) in dateSet -> today.minusDays(1)
            else -> null
        }
        var current = 0
        while (cursor != null && cursor in dateSet) {
            current++
            cursor = cursor.minusDays(1)
        }
        return ReadingStreaks(current = current, readToday = readToday, longest = longest)
    }

    /** Longest consecutive run of active reading days within [range]. */
    fun longestIn(activeDates: Collection<LocalDate>, range: ClosedRange<LocalDate>): StreakRun? =
        longestRun(activeDates.asSequence().filter { it in range }.distinct().sorted().toList())

    /** Longest consecutive run of active reading days within [year] (Jan 1..Dec 31). */
    fun longestInYear(activeDates: Collection<LocalDate>, year: Int): StreakRun? {
        val inYear = activeDates.asSequence().filter { it.year == year }.distinct().sorted().toList()
        return longestRun(inYear)
    }

    private fun longestRun(sortedDistinct: List<LocalDate>): StreakRun? {
        if (sortedDistinct.isEmpty()) return null
        var bestStart = sortedDistinct[0]
        var bestEnd = sortedDistinct[0]
        var bestLen = 1

        var curStart = sortedDistinct[0]
        var curEnd = sortedDistinct[0]
        var curLen = 1

        for (i in 1 until sortedDistinct.size) {
            val d = sortedDistinct[i]
            if (d == curEnd.plusDays(1)) {
                curEnd = d
                curLen++
            } else {
                curStart = d
                curEnd = d
                curLen = 1
            }
            if (curLen >= bestLen) {
                bestLen = curLen
                bestStart = curStart
                bestEnd = curEnd
            }
        }
        return StreakRun(days = bestLen, start = bestStart, end = bestEnd)
    }
}

/** Where a book or series stands now (not on the day). */
data class StoryProgress(
    /** Chapters (manga) or books (book series) read to the end, of [total]; null for a single book. */
    val done: Int?,
    val total: Int?,
    /** The chapter or book being read now, in a series. */
    val currentLabel: String?,
    /** Position in [currentLabel] (or the single book): page, or chapter for an EPUB. */
    val position: Int,
    val positionCount: Int,
    /** True when [position] counts an EPUB's chapters rather than pages. */
    val positionIsChapter: Boolean,
    val fraction: Float
)

/** One book or series read on one day. */
data class StoryDay(
    val storyKey: String,
    val title: String,
    val isManga: Boolean,
    val cover: CoverSource?,
    val pages: Int,
    val words: Int,
    /** Chapters (or books) read to the end that day. */
    val finished: Int,
    /** Titles of the chapters or books opened that day, in reading order. */
    val items: List<String>,
    val progress: StoryProgress?,
    /**
     * How far through the book (0..1) reading started and stopped that day, when that day was one
     * book or chapter and the reader could tell; null otherwise.
     */
    val dayStart: Float? = null,
    val dayEnd: Float? = null,
    val rereadPages: Int = 0,
    val rereadWords: Int = 0,
    val rereadFinished: Int = 0
) {
    val isReread: Boolean get() = rereadPages > 0 || rereadFinished > 0
}

data class DayStats(
    val date: LocalDate,
    /** Most read first (pages, then words). */
    val stories: List<StoryDay>
) {
    val top: StoryDay get() = stories.first()
    val pages: Int get() = stories.sumOf { it.pages }
    val words: Int get() = stories.sumOf { it.words }
    val finished: Int get() = stories.sumOf { it.finished }
    val rereadPages: Int get() = stories.sumOf { it.rereadPages }
}

data class MonthStats(
    val month: YearMonth,
    val days: Map<LocalDate, DayStats>
) {
    val daysRead: Int get() = days.size
    val pages: Int get() = days.values.sumOf { it.pages }
    val words: Int get() = days.values.sumOf { it.words }
    val titles: Int get() = days.values.flatMap { d -> d.stories.map { it.storyKey } }.toSet().size
}

/** Hidden undisturbed foreground reading-session metrics for one story (`storyKey`). */
data class StoryUndisturbedSummary(
    val storyKey: String,
    val storyTitle: String,
    val isManga: Boolean,
    val sessionCount: Int,
    val totalSeconds: Int,
    val longestSeconds: Int,
    val averageSeconds: Float,
    val mostPagesInOneSession: Int,
    val mostChaptersInOneSession: Int
)

/** One book or series aggregated over a month or a full year (for the Yearly Recap). */
data class StoryYearSummary(
    val storyKey: String,
    val title: String,
    val isManga: Boolean,
    val cover: CoverSource?,
    val pages: Int,
    val words: Int,
    val finished: Int,
    val daysRead: Int,
    val rereadPages: Int,
    val rereadWords: Int,
    val rereadFinished: Int,
    val itemsCount: Int,
    val progress: StoryProgress?,
    val highlights: Int = 0,
    val notes: Int = 0,
    val author: String? = null,
    val category: String? = null,
    val genres: List<String> = emptyList(),
    val activeSeconds: Int = 0,
    val bookmarksAdded: Int = 0,
    val bookmarkJumps: Int = 0,
    val zoomUses: Int = 0,
    /** Hidden average seconds spent per page for this story. */
    val avgSecondsPerPage: Float? = null,
    /** Hidden average active seconds spent per completed chapter for this story. */
    val avgSecondsPerChapter: Float? = null,
    /** Hidden count of completed timed chapters for this story. */
    val completedChaptersTimed: Int = 0,
    /** Hidden count of undisturbed foreground reading sessions for this story. */
    val undisturbedSessionsCount: Int = 0,
    /** Hidden total uninterrupted foreground reading seconds for this story. */
    val totalUndisturbedSeconds: Int = 0,
    /** Hidden longest single undisturbed foreground reading session (seconds) for this story. */
    val longestUndisturbedSeconds: Int = 0,
    /** Hidden average undisturbed reading session length (seconds) for this story. */
    val avgUndisturbedSeconds: Float? = null
) {
    val isReread: Boolean get() = rereadPages > 0 || rereadFinished > 0
    val pagesPerMinute: Float? get() = if (activeSeconds >= 60 && pages > 0) pages * 60f / activeSeconds else null
    val wordsPerMinute: Float? get() = if (activeSeconds >= 60 && words > 0) words * 60f / activeSeconds else null
}

/** One month inside a [YearlyRecap], including that month's most-read book or series. */
data class MonthRecap(
    val month: YearMonth,
    val daysRead: Int,
    val pages: Int,
    val words: Int,
    val finished: Int,
    val titlesRead: Int,
    val topStory: StoryYearSummary?
)

/** Everything needed to show a user's full Yearly Recap (kept hidden until the Recap UI launches). */
data class YearlyRecap(
    val year: Int,
    val pages: Int,
    val words: Int,
    val daysRead: Int,
    val titlesRead: Int,
    val finished: Int,
    val longestStreak: StreakRun?,
    val allTimeLongestStreak: StreakRun?,
    val currentStreak: Int,
    val months: List<MonthRecap>,
    val topStories: List<StoryYearSummary>,
    val rereads: List<StoryYearSummary>,
    val totalRereadPages: Int,
    val totalRereadWords: Int,
    val totalRereadFinished: Int,
    val peakMonth: MonthRecap?,
    val totalHighlights: Int = 0,
    val totalNotes: Int = 0,
    // --- Hidden behavioral recap analytics ---
    val hourlyPages: List<Int> = List(24) { 0 },
    val hourlyWords: List<Int> = List(24) { 0 },
    val hourlyActiveSeconds: List<Int> = List(24) { 0 },
    val peakHour: Int? = null,
    val readerPersona: ReaderPersona? = null,
    val weekdayPages: List<Int> = List(7) { 0 },
    val weekdayWords: List<Int> = List(7) { 0 },
    val peakWeekday: DayOfWeek? = null,
    val weekendShare: Float = 0f,
    val totalActiveSeconds: Int = 0,
    val longestSittingSeconds: Int = 0,
    val longestSittingStory: String? = null,
    val mostChaptersInOneSitting: Int = 0,
    val biggestBingeDay: LocalDate? = null,
    val biggestBingeDayPages: Int = 0,
    val avgMangaPagesPerMinute: Float? = null,
    val avgBookWordsPerMinute: Float? = null,
    val fastestBingeStory: StoryYearSummary? = null,
    val slowestSavoredStory: StoryYearSummary? = null,
    val categoryBreakdown: Map<String, Int> = emptyMap(),
    val topGenres: List<Pair<String, Int>> = emptyList(),
    val topAuthors: List<Pair<String, Int>> = emptyList(),
    val seriesStarted: Int = 0,
    val seriesFinished: Int = 0,
    val mostFaithfulSeries: Pair<String, Int>? = null,
    val fastestFinishedBook: Pair<String, Int>? = null,
    val longestSlowBurnBook: Pair<String, Int>? = null,
    val comebackStory: Pair<String, Int>? = null,
    val marathonStoriesCount: Int = 0,
    val pausedStoriesCount: Int = 0,
    val mostHighlightedStory: StoryYearSummary? = null,
    val highlightColorCounts: Map<String, Int> = emptyMap(),
    val favoriteHighlightColor: String? = null,
    val sampleFavoriteQuote: String? = null,
    val totalBookmarksAdded: Int = 0,
    val totalBookmarkJumps: Int = 0,
    val mostBookmarkedStory: Pair<String, Int>? = null,
    val nightLightPages: Int = 0,
    val unfoldedSpreadPages: Int = 0,
    val singlePagePages: Int = 0,
    val themeBreakdown: Map<String, Int> = emptyMap(),
    val favoriteTheme: String? = null,
    val totalZoomUses: Int = 0,
    val firstReadOfYear: String? = null,
    val firstReadDate: LocalDate? = null,
    val lastReadOfYear: String? = null,
    val lastReadDate: LocalDate? = null,
    val offlinePages: Int = 0,
    val offlineWords: Int = 0,
    val mangaPages: Int = 0,
    val bookPages: Int = 0,
    // --- Hidden pace & focus telemetry (time per page/chapter/book + undisturbed sessions) ---
    val avgSecondsPerPage: Float? = null,
    val avgSecondsPerBookPage: Float? = null,
    val avgSecondsPerMangaPage: Float? = null,
    val avgSecondsPerChapter: Float? = null,
    val avgSecondsPerBookChapter: Float? = null,
    val avgSecondsPerMangaChapter: Float? = null,
    val fastestCompletedChapter: Pair<String, Int>? = null,
    val slowestCompletedChapter: Pair<String, Int>? = null,
    val avgSecondsPerCompletedBook: Float? = null,
    val fastestCompletedBookActiveSeconds: Pair<String, Int>? = null,
    val longestCompletedBookActiveSeconds: Pair<String, Int>? = null,
    val totalUndisturbedSessions: Int = 0,
    val totalUndisturbedSeconds: Int = 0,
    val longestUndisturbedSessionSeconds: Int = 0,
    val longestUndisturbedSessionStory: String? = null,
    val avgUndisturbedSessionSeconds: Float? = null,
    val undisturbedByStory: Map<String, StoryUndisturbedSummary> = emptyMap()
) {
    val hasData: Boolean get() = daysRead > 0 || totalHighlights > 0 || totalNotes > 0 || totalBookmarksAdded > 0

    // Fun equivalents (pure computed comparisons)
    /** Equivalent number of complete Lord of the Rings trilogies (~455,125 words). */
    val lotrTrilogyEquivalents: Float get() = words / 455_125f
    /** Equivalent number of complete Harry Potter 7-book series (~1,084,170 words). */
    val harryPotterSeriesEquivalents: Float get() = words / 1_084_170f
    /** Equivalent number of average 80,000-word novels. */
    val novelEquivalents: Float get() = words / 80_000f
    /** Equivalent number of standard 192-page manga tankōbon volumes. */
    val mangaTankobonEquivalents: Float get() = mangaPages / 192f
    /** Estimated physical height (cm) if every page turned were stacked (~0.085 mm/page). */
    val estimatedStackCm: Float get() = pages * 0.0085f
}

/**
 * Groups the reading log into books and series the way the Reading list does: server items of one
 * series together, local books of one series together, anything else on its own. Falls back to the
 * row's saved title snapshot if a book or server item was later removed from the library.
 */
object ReadingStatsBuilder {
    /** A chapter needs this much reading, over this many timed page turns, to be timed at all. */
    const val MIN_TIMED_CHAPTER_SECONDS = 20
    const val MIN_TIMED_CHAPTER_PAGES = 3

    private data class Item(
        val storyKey: String,
        val storyTitle: String,
        val itemTitle: String,
        val isManga: Boolean,
        val cover: CoverSource?
    )

    private fun resolveItem(
        row: ReadingLogEntity,
        chapterById: Map<String, ChapterModel>,
        serverById: Map<String, ServerItemModel>,
        seriesById: Map<String, SeriesModel>,
        downloadedByRemote: Map<String, ChapterModel>
    ): Item? {
        val key = row.itemKey
        val live = when {
            key.startsWith("c:") -> {
                val ch = chapterById[key.removePrefix("c:")]
                if (ch == null) null else {
                    val si = ch.remoteId?.let { serverById[it] }
                    val manga = ch.isMangaLike || si?.isMangaLike == true
                    when {
                        si?.seriesId != null -> Item(
                            "rs:${si.seriesId}", si.seriesName?.takeIf { it.isNotBlank() } ?: si.title,
                            si.title, manga, CoverSource.LocalChapter(ch.id)
                        )
                        ch.seriesLocalId != null && seriesById[ch.seriesLocalId] != null -> Item(
                            "rl:${ch.seriesLocalId}", seriesById.getValue(ch.seriesLocalId).title,
                            ch.title, manga, CoverSource.LocalChapter(ch.id)
                        )
                        else -> Item(
                            "rc:${ch.id}", si?.title ?: ch.title, si?.title ?: ch.title,
                            manga, CoverSource.LocalChapter(ch.id)
                        )
                    }
                }
            }
            key.startsWith("s:") -> {
                val si = serverById[key.removePrefix("s:")]
                if (si == null) null else {
                    val local = downloadedByRemote[si.id]
                    val cover = CoverSource.RemoteItem(si.id, si.library)
                    when {
                        si.seriesId != null -> Item(
                            "rs:${si.seriesId}", si.seriesName?.takeIf { it.isNotBlank() } ?: si.title,
                            si.title, si.isMangaLike, cover
                        )
                        local != null -> Item("rc:${local.id}", si.title, si.title, si.isMangaLike, cover)
                        else -> Item("ri:${si.id}", si.title, si.title, si.isMangaLike, cover)
                    }
                }
            }
            else -> null
        }
        if (live != null) return live

        // Item was deleted/renamed later: fall back to the saved snapshot so yearly totals stay intact.
        val snapKey = row.storyKey?.takeIf { it.isNotBlank() } ?: return null
        val snapStory = row.storyTitle?.takeIf { it.isNotBlank() } ?: return null
        val snapItem = row.itemTitle?.takeIf { it.isNotBlank() } ?: snapStory
        return Item(snapKey, snapStory, snapItem, row.isManga, cover = null)
    }

    fun build(
        month: YearMonth,
        log: List<ReadingLogEntity>,
        series: List<SeriesModel>,
        chapters: List<ChapterModel>,
        serverItems: List<ServerItemModel>
    ): MonthStats {
        val chapterById = chapters.associateBy { it.id }
        val serverById = serverItems.associateBy { it.id }
        val seriesById = series.associateBy { it.localId }
        val downloadedByRemote = chapters.filter { it.remoteId != null }.associateBy { it.remoteId!! }

        val progressCache = HashMap<String, StoryProgress?>()
        val days = log
            .mapNotNull { row ->
                if (row.pages <= 0 && row.words <= 0 && row.finished <= 0) return@mapNotNull null
                val date = runCatching { LocalDate.parse(row.day) }.getOrNull() ?: return@mapNotNull null
                if (YearMonth.from(date) != month) return@mapNotNull null
                val item = resolveItem(row, chapterById, serverById, seriesById, downloadedByRemote)
                    ?: return@mapNotNull null
                Triple(date, item, row)
            }
            .groupBy { it.first }
            .mapValues { (date, rows) ->
                val stories = rows.groupBy { it.second.storyKey }.map { (key, storyRows) ->
                    val ordered = storyRows.sortedBy { it.third.updatedAt }
                    val latest = ordered.last().second
                    // Progress that day: only meaningful for one book (or one chapter) read that day.
                    val single = storyRows.map { it.third.itemKey }.distinct().size == 1
                    val row = ordered.last().third
                    StoryDay(
                        storyKey = key,
                        title = latest.storyTitle,
                        isManga = storyRows.any { it.second.isManga },
                        cover = ordered.lastOrNull { it.second.cover != null }?.second?.cover,
                        pages = storyRows.sumOf { it.third.pages },
                        words = storyRows.sumOf { it.third.words },
                        finished = storyRows.sumOf { it.third.finished },
                        items = ordered.map { it.second.itemTitle }.distinct(),
                        progress = progressCache.getOrPut(key) {
                            progressOf(key, series, chapters, serverItems, downloadedByRemote)
                        },
                        dayStart = row.startProgress.takeIf { single && it >= 0f && row.endProgress >= 0f },
                        dayEnd = row.endProgress.takeIf { single && it >= 0f && row.startProgress >= 0f },
                        rereadPages = storyRows.sumOf { it.third.rereadPages },
                        rereadWords = storyRows.sumOf { it.third.rereadWords },
                        rereadFinished = storyRows.sumOf { it.third.rereadFinished }
                    )
                }.sortedWith(compareByDescending<StoryDay> { it.pages }.thenByDescending { it.words }.thenBy { it.title })
                DayStats(date, stories)
            }
            .filterValues { it.stories.isNotEmpty() }
        return MonthStats(month, days)
    }

    /** Builds the full Yearly Recap for [year] from that year's log, sessions, hourly activity, timings, undisturbed focus runs, and highlights. */
    /** The recap of one [month]: [buildYear]'s statistics over that month's days only. */
    fun buildMonth(
        month: YearMonth,
        log: List<ReadingLogEntity>,
        allActiveDays: Collection<LocalDate>,
        today: LocalDate,
        series: List<SeriesModel>,
        chapters: List<ChapterModel>,
        serverItems: List<ServerItemModel>,
        hourlyActivity: List<ReadingHourlyEntity> = emptyList(),
        sessions: List<ReadingSessionEntity> = emptyList(),
        highlights: List<EpubHighlightEntity> = emptyList(),
        titleMetadata: Map<String, TitleMetadataModel> = emptyMap(),
        chapterTimings: List<ReadingChapterTimingEntity> = emptyList(),
        undisturbedSessions: List<ReadingUndisturbedSessionEntity> = emptyList()
    ): YearlyRecap = buildYear(
        year = month.year,
        yearLog = log,
        allActiveDays = allActiveDays,
        today = today,
        series = series,
        chapters = chapters,
        serverItems = serverItems,
        hourlyActivity = hourlyActivity,
        sessions = sessions,
        yearHighlights = highlights,
        titleMetadata = titleMetadata,
        chapterTimings = chapterTimings,
        undisturbedSessions = undisturbedSessions,
        period = month.atDay(1)..month.atEndOfMonth()
    )

    fun buildYear(
        year: Int,
        yearLog: List<ReadingLogEntity>,
        allActiveDays: Collection<LocalDate>,
        today: LocalDate,
        series: List<SeriesModel>,
        chapters: List<ChapterModel>,
        serverItems: List<ServerItemModel>,
        hourlyActivity: List<ReadingHourlyEntity> = emptyList(),
        sessions: List<ReadingSessionEntity> = emptyList(),
        yearHighlights: List<EpubHighlightEntity> = emptyList(),
        titleMetadata: Map<String, TitleMetadataModel> = emptyMap(),
        chapterTimings: List<ReadingChapterTimingEntity> = emptyList(),
        undisturbedSessions: List<ReadingUndisturbedSessionEntity> = emptyList(),
        /**
         * The days to recap instead of the calendar [year]: one month, or all time. The month list
         * then covers the period's months and streaks are counted within it.
         */
        period: ClosedRange<LocalDate>? = null
    ): YearlyRecap {
        fun inScope(d: LocalDate): Boolean = period?.contains(d) ?: (d.year == year)
        val chapterById = chapters.associateBy { it.id }
        val serverById = serverItems.associateBy { it.id }
        val seriesById = series.associateBy { it.localId }
        val downloadedByRemote = chapters.filter { it.remoteId != null }.associateBy { it.remoteId!! }
        val progressCache = HashMap<String, StoryProgress?>()

        fun metadataKeyForStory(storyKey: String): String? = when {
            storyKey.startsWith("rs:") -> storyKey
            storyKey.startsWith("rl:") -> "ls:${storyKey.removePrefix("rl:")}"
            storyKey.startsWith("rc:") -> "lc:${storyKey.removePrefix("rc:")}"
            storyKey.startsWith("ri:") -> "si:${storyKey.removePrefix("ri:")}"
            else -> null
        }

        fun resolveAuthor(row: ReadingLogEntity): String? {
            val fromServer = when {
                row.itemKey.startsWith("s:") -> serverById[row.itemKey.removePrefix("s:")]?.author
                row.itemKey.startsWith("c:") -> chapterById[row.itemKey.removePrefix("c:")]?.remoteId?.let { serverById[it]?.author }
                else -> null
            }?.trim()?.takeIf { it.isNotEmpty() }
            return fromServer ?: row.author?.trim()?.takeIf { it.isNotEmpty() }
        }

        fun resolveCategory(storyKey: String, row: ReadingLogEntity, isManga: Boolean): String {
            val meta = metadataKeyForStory(storyKey)?.let { titleMetadata[it] }
            return meta?.category?.wireName
                ?: meta?.autoCategory?.wireName
                ?: row.category?.takeIf { it.isNotBlank() }
                ?: if (isManga) "manga" else "book"
        }

        fun resolveGenres(storyKey: String, row: ReadingLogEntity): List<String> {
            val meta = metadataKeyForStory(storyKey)?.let { titleMetadata[it] }
            val live = meta?.genres.orEmpty()
            return if (live.isNotEmpty()) live else row.genreList
        }

        data class Entry(
            val date: LocalDate,
            val item: Item,
            val row: ReadingLogEntity,
            val author: String?,
            val category: String,
            val genres: List<String>
        )

        val entries = yearLog.mapNotNull { row ->
            val hasActivity = row.pages > 0 || row.words > 0 || row.finished > 0 ||
                row.highlightsAdded > 0 || row.notesAdded > 0 ||
                row.bookmarksAdded > 0 || row.bookmarkJumps > 0 ||
                row.zoomUses > 0 || row.activeSeconds > 0
            if (!hasActivity) return@mapNotNull null
            val date = runCatching { LocalDate.parse(row.day) }.getOrNull() ?: return@mapNotNull null
            if (!inScope(date)) return@mapNotNull null
            val item = resolveItem(row, chapterById, serverById, seriesById, downloadedByRemote)
                ?: Item(
                    storyKey = "removed:${row.itemKey}",
                    storyTitle = "Removed title",
                    itemTitle = "Removed title",
                    isManga = row.isManga,
                    cover = null
                )
            Entry(
                date = date,
                item = item,
                row = row,
                author = resolveAuthor(row),
                category = resolveCategory(item.storyKey, row, item.isManga),
                genres = resolveGenres(item.storyKey, row)
            )
        }

        val chapterTimingsInYear = chapterTimings.filter { row ->
            runCatching { inScope(LocalDate.parse(row.day)) }.getOrDefault(false)
        }
        val timingsByStoryKey = chapterTimingsInYear.groupBy { row ->
            row.storyKey?.takeIf { it.isNotBlank() } ?: row.itemKey
        }
        val undisturbedInYear = undisturbedSessions.filter { s ->
            (s.durationSeconds > 0 || s.pages > 0) &&
                runCatching { inScope(LocalDate.parse(s.day)) }.getOrDefault(false)
        }
        val undisturbedByStory: Map<String, StoryUndisturbedSummary> = undisturbedInYear
            .groupBy { it.storyKey }
            .mapValues { (key, rows) ->
                val latestTitle = rows.maxByOrNull { it.endedAt }?.storyTitle?.takeIf { it.isNotBlank() } ?: key
                val totalSecs = rows.sumOf { it.durationSeconds }
                StoryUndisturbedSummary(
                    storyKey = key,
                    storyTitle = latestTitle,
                    isManga = rows.any { it.isManga },
                    sessionCount = rows.size,
                    totalSeconds = totalSecs,
                    longestSeconds = rows.maxOfOrNull { it.durationSeconds } ?: 0,
                    averageSeconds = if (rows.isNotEmpty()) totalSecs.toFloat() / rows.size else 0f,
                    mostPagesInOneSession = rows.maxOfOrNull { it.pages } ?: 0,
                    mostChaptersInOneSession = rows.maxOfOrNull { it.chaptersCompleted } ?: 0
                )
            }

        fun summarize(subset: List<Entry>): List<StoryYearSummary> =
            subset.groupBy { it.item.storyKey }.map { (key, storyRows) ->
                val ordered = storyRows.sortedWith(compareBy<Entry> { it.date }.thenBy { it.row.updatedAt })
                val latest = ordered.last().item
                val readingRows = storyRows.filter { it.row.pages > 0 || it.row.words > 0 || it.row.finished > 0 }
                val storyIsManga = storyRows.any { it.item.isManga }
                val storyPages = storyRows.sumOf { it.row.pages }
                val storyFinished = storyRows.sumOf { it.row.finished }
                val storyActiveSecs = storyRows.sumOf { it.row.activeSeconds }
                val storyTimings = timingsByStoryKey[key].orEmpty()
                val timedPagesSum = storyTimings.sumOf { it.timedPages }
                val dwellMsSum = storyTimings.sumOf { it.pageDwellMs }
                val storyAvgSecPerPage = when {
                    timedPagesSum > 0 && dwellMsSum > 0L -> (dwellMsSum / 1_000f) / timedPagesSum
                    storyActiveSecs > 0 && storyPages > 0 -> storyActiveSecs.toFloat() / storyPages
                    else -> null
                }
                val completedTimingRows = storyTimings.filter { it.completed && it.activeSeconds > 0 }
                val completedChCount = completedTimingRows.sumOf { it.completions.coerceAtLeast(1) }
                val storyAvgSecPerChapter = when {
                    completedChCount > 0 -> completedTimingRows.sumOf { it.activeSeconds }.toFloat() / completedChCount
                    storyIsManga && storyFinished > 0 && storyActiveSecs > 0 -> storyActiveSecs.toFloat() / storyFinished
                    else -> null
                }
                val storyUndisturbed = undisturbedByStory[key]
                StoryYearSummary(
                    storyKey = key,
                    title = latest.storyTitle,
                    isManga = storyIsManga,
                    cover = ordered.lastOrNull { it.item.cover != null }?.item?.cover,
                    pages = storyPages,
                    words = storyRows.sumOf { it.row.words },
                    finished = storyFinished,
                    daysRead = readingRows.map { it.date }.distinct().size,
                    rereadPages = storyRows.sumOf { it.row.rereadPages },
                    rereadWords = storyRows.sumOf { it.row.rereadWords },
                    rereadFinished = storyRows.sumOf { it.row.rereadFinished },
                    itemsCount = storyRows.map { it.row.itemKey }.distinct().size,
                    progress = progressCache.getOrPut(key) {
                        progressOf(key, series, chapters, serverItems, downloadedByRemote)
                    },
                    highlights = storyRows.sumOf { it.row.highlightsAdded },
                    notes = storyRows.sumOf { it.row.notesAdded },
                    author = ordered.lastOrNull { !it.author.isNullOrBlank() }?.author,
                    category = ordered.lastOrNull()?.category,
                    genres = ordered.flatMap { it.genres }.distinctBy { it.lowercase() },
                    activeSeconds = storyActiveSecs,
                    bookmarksAdded = storyRows.sumOf { it.row.bookmarksAdded },
                    bookmarkJumps = storyRows.sumOf { it.row.bookmarkJumps },
                    zoomUses = storyRows.sumOf { it.row.zoomUses },
                    avgSecondsPerPage = storyAvgSecPerPage,
                    avgSecondsPerChapter = storyAvgSecPerChapter,
                    completedChaptersTimed = completedChCount,
                    undisturbedSessionsCount = storyUndisturbed?.sessionCount ?: 0,
                    totalUndisturbedSeconds = storyUndisturbed?.totalSeconds ?: 0,
                    longestUndisturbedSeconds = storyUndisturbed?.longestSeconds ?: 0,
                    avgUndisturbedSeconds = storyUndisturbed?.averageSeconds
                )
            }.sortedWith(
                compareByDescending<StoryYearSummary> { it.pages }
                    .thenByDescending { it.words }
                    .thenBy { it.title }
            )

        val topStories = summarize(entries)
        val rereads = topStories
            .filter { it.isReread }
            .sortedWith(
                compareByDescending<StoryYearSummary> { it.rereadPages }
                    .thenByDescending { it.rereadFinished }
                    .thenByDescending { it.rereadWords }
                    .thenBy { it.title }
            )

        val byMonth = entries.groupBy { YearMonth.from(it.date) }
        val periodMonths = if (period == null) {
            (1..12).map { YearMonth.of(year, it) }
        } else {
            val last = YearMonth.from(period.endInclusive)
            generateSequence(YearMonth.from(period.start)) { it.plusMonths(1) }.takeWhile { !it.isAfter(last) }.toList()
        }
        val months = periodMonths.map { ym ->
            val mEntries = byMonth[ym].orEmpty()
            val mReadingEntries = mEntries.filter { it.row.pages > 0 || it.row.words > 0 || it.row.finished > 0 }
            val mStories = if (mReadingEntries.isEmpty()) emptyList() else summarize(mReadingEntries)
            MonthRecap(
                month = ym,
                daysRead = mReadingEntries.map { it.date }.distinct().size,
                pages = mEntries.sumOf { it.row.pages },
                words = mEntries.sumOf { it.row.words },
                finished = mEntries.sumOf { it.row.finished },
                titlesRead = mStories.size,
                topStory = mStories.firstOrNull()
            )
        }

        val peakMonth = months
            .filter { it.daysRead > 0 }
            .maxWithOrNull(compareBy<MonthRecap> { it.pages }.thenBy { it.words }.thenBy { it.daysRead })

        val readingEntries = entries.filter { it.row.pages > 0 || it.row.words > 0 || it.row.finished > 0 }
        val yearDates = readingEntries.map { it.date }.distinct()
        val combinedActiveDays = (allActiveDays + yearDates).distinct()
        val allTimeStreaks = ReadingStreakCalculator.compute(combinedActiveDays, today)
        val yearLongestStreak = if (period == null) {
            ReadingStreakCalculator.longestInYear(combinedActiveDays, year)
        } else {
            ReadingStreakCalculator.longestIn(combinedActiveDays, period)
        }

        // 1. Time-of-day 24-hour histogram & reader persona
        val hourlyPagesArr = IntArray(24)
        val hourlyWordsArr = IntArray(24)
        val hourlySecsArr = IntArray(24)
        for (h in hourlyActivity) {
            val d = runCatching { LocalDate.parse(h.day) }.getOrNull() ?: continue
            if (!inScope(d) || h.hour !in 0..23) continue
            hourlyPagesArr[h.hour] += h.pages.coerceAtLeast(0)
            hourlyWordsArr[h.hour] += h.words.coerceAtLeast(0)
            hourlySecsArr[h.hour] += h.activeSeconds.coerceAtLeast(0)
        }
        val peakHour = (0..23)
            .filter { hourlyPagesArr[it] > 0 || hourlyWordsArr[it] > 0 || hourlySecsArr[it] > 0 }
            .maxWithOrNull(compareBy<Int> { hourlyPagesArr[it] }.thenBy { hourlyWordsArr[it] }.thenBy { hourlySecsArr[it] })
        val readerPersona = if (peakHour != null) {
            ReaderPersona.entries.maxWithOrNull(
                compareBy<ReaderPersona> { p -> (0..23).filter { ReaderPersona.forHour(it) == p }.sumOf { hourlyPagesArr[it] } }
                    .thenBy { p -> (0..23).filter { ReaderPersona.forHour(it) == p }.sumOf { hourlyWordsArr[it] } }
                    .thenBy { p -> (0..23).filter { ReaderPersona.forHour(it) == p }.sumOf { hourlySecsArr[it] } }
            )
        } else null

        // 2. Day-of-week distribution (Mon=0..Sun=6)
        val weekdayPagesArr = IntArray(7)
        val weekdayWordsArr = IntArray(7)
        for (e in readingEntries) {
            val idx = e.date.dayOfWeek.value - 1
            weekdayPagesArr[idx] += e.row.pages
            weekdayWordsArr[idx] += e.row.words
        }
        val peakWeekdayIdx = (0..6)
            .filter { weekdayPagesArr[it] > 0 || weekdayWordsArr[it] > 0 }
            .maxWithOrNull(compareBy<Int> { weekdayPagesArr[it] }.thenBy { weekdayWordsArr[it] })
        val peakWeekday = peakWeekdayIdx?.let { DayOfWeek.of(it + 1) }
        val totalPages = entries.sumOf { it.row.pages }
        val weekendPages = weekdayPagesArr[5] + weekdayPagesArr[6]
        val weekendShare = if (totalPages > 0) (weekendPages.toFloat() / totalPages).coerceIn(0f, 1f) else 0f

        // 3. Active reading sessions, sittings, biggest binge day
        val sessionsInYear = sessions.filter { s ->
            runCatching { inScope(LocalDate.parse(s.day)) }.getOrDefault(false)
        }
        val logActiveSeconds = entries.sumOf { it.row.activeSeconds }
        val sessionActiveSeconds = sessionsInYear.sumOf { it.activeSeconds }
        val totalActiveSeconds = if (logActiveSeconds > 0) logActiveSeconds else sessionActiveSeconds

        val bySitting = sessionsInYear.groupBy { it.sittingId }
        val longestSitting = bySitting.values.maxWithOrNull(
            compareBy<List<ReadingSessionEntity>> { grp -> grp.sumOf { it.activeSeconds } }
                .thenBy { grp -> grp.sumOf { it.pages } }
        )
        val longestSittingSeconds = longestSitting?.sumOf { it.activeSeconds } ?: 0
        val longestSittingStory = longestSitting
            ?.groupBy { it.storyTitle?.takeIf { t -> t.isNotBlank() } ?: it.itemKey }
            ?.maxByOrNull { (_, rows) -> rows.sumOf { it.activeSeconds } * 1000L + rows.sumOf { it.pages } }
            ?.key
        val mostChaptersInOneSitting = bySitting.values.maxOfOrNull { grp ->
            maxOf(grp.map { it.itemKey }.distinct().size, grp.sumOf { it.finished })
        } ?: 0

        val dayTotals = readingEntries.groupBy { it.date }
        val biggestBingeEntry = dayTotals.maxWithOrNull(
            compareBy<Map.Entry<LocalDate, List<Entry>>> { (_, rows) -> rows.sumOf { it.row.pages } }
                .thenBy { (_, rows) -> rows.sumOf { it.row.words } }
        )
        val biggestBingeDay = biggestBingeEntry?.key
        val biggestBingeDayPages = biggestBingeEntry?.value?.sumOf { it.row.pages } ?: 0

        // 4. Average reading pace
        val mangaRows = entries.filter { it.item.isManga }
        val bookRows = entries.filter { !it.item.isManga }
        val mangaPages = mangaRows.sumOf { it.row.pages }
        val bookPages = bookRows.sumOf { it.row.pages }
        val mangaActiveSecs = mangaRows.sumOf { it.row.activeSeconds }
        val bookActiveSecs = bookRows.sumOf { it.row.activeSeconds }
        val bookWords = bookRows.sumOf { it.row.words }
        val avgMangaPpm = if (mangaActiveSecs >= 60 && mangaPages > 0) mangaPages * 60f / mangaActiveSecs else null
        val avgBookWpm = if (bookActiveSecs >= 60 && bookWords > 0) bookWords * 60f / bookActiveSecs else null

        val pacedStories = topStories.filter { it.activeSeconds >= 300 && it.pages >= 20 && it.pagesPerMinute != null }
        val fastestBingeStory = pacedStories.maxByOrNull { it.pagesPerMinute!! }
        val slowestSavoredStory = pacedStories.takeIf { it.size >= 2 }?.minByOrNull { it.pagesPerMinute!! }

        // 5. Category, genre & author mix
        val categoryCounts = LinkedHashMap<String, Int>()
        val genreCounts = LinkedHashMap<String, Int>()
        val authorCounts = LinkedHashMap<String, Int>()
        for (e in readingEntries) {
            val weight = e.row.pages.coerceAtLeast(1)
            categoryCounts[e.category] = (categoryCounts[e.category] ?: 0) + weight
            for (g in e.genres) {
                val cleanG = g.trim()
                if (cleanG.isNotEmpty()) {
                    genreCounts[cleanG] = (genreCounts[cleanG] ?: 0) + weight
                }
            }
            val auth = e.author?.trim()
            if (!auth.isNullOrEmpty()) {
                authorCounts[auth] = (authorCounts[auth] ?: 0) + weight
            }
        }
        val categoryBreakdown = categoryCounts.entries
            .sortedByDescending { it.value }
            .associate { it.key to it.value }
        val topGenres = genreCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }
        val topAuthors = authorCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }

        // 6. Series loyalty vs. variety & 7. Marathon / Pause / Comeback / Finish pace
        val readingByStory = readingEntries.groupBy { it.item.storyKey }
        val seriesStarted = readingByStory.keys.count { it.startsWith("rs:") || it.startsWith("rl:") }
        val seriesFinished = topStories.count { s ->
            val p = s.progress
            if (p?.total != null && p.total > 0 && p.done != null) {
                p.done >= p.total
            } else {
                s.finished > 0 && !s.storyKey.startsWith("rs:") && !s.storyKey.startsWith("rl:")
            }
        }
        val mostFaithfulSeries = readingByStory.entries
            .map { (key, rows) ->
                val distinctMonths = rows.map { YearMonth.from(it.date) }.distinct().size
                val title = rows.maxByOrNull { it.row.updatedAt }?.item?.storyTitle ?: key
                Triple(title, distinctMonths, rows.sumOf { it.row.pages })
            }
            .maxWithOrNull(compareBy<Triple<String, Int, Int>> { it.second }.thenBy { it.third })
            ?.let { it.first to it.second }

        val referenceEnd = minOf(today, period?.endInclusive ?: LocalDate.of(year, 12, 31))
        var fastestFinish: Pair<String, Int>? = null
        var fastestFinishPages = -1
        var slowestBurn: Pair<String, Int>? = null
        var bestComeback: Pair<String, Int>? = null
        var marathonStoriesCount = 0
        var pausedStoriesCount = 0

        for ((storyKey, rows) in readingByStory) {
            val title = rows.maxByOrNull { it.row.updatedAt }?.item?.storyTitle ?: storyKey
            val sortedDates = rows.map { it.date }.distinct().sorted()
            if (sortedDates.isEmpty()) continue

            // Comeback detection: largest pause >= 30 days between two reads before returning.
            for (i in 1 until sortedDates.size) {
                val gap = ChronoUnit.DAYS.between(sortedDates[i - 1], sortedDates[i]).toInt()
                val curBest = bestComeback
                if (gap >= 30 && (curBest == null || gap > curBest.second)) {
                    bestComeback = title to gap
                }
            }

            // Marathon story: >= 50 pages or >= 3 chapters finished in a single day.
            val hadMarathonDay = rows.groupBy { it.date }.values.any { dayRows ->
                dayRows.sumOf { it.row.pages } >= 50 || dayRows.sumOf { it.row.finished } >= 3
            }
            if (hadMarathonDay) marathonStoriesCount++

            // Finish duration (for standalone books or stories with a recorded finish).
            val finishDates = rows.filter { it.row.finished > 0 }.map { it.date }
            val isSeries = storyKey.startsWith("rs:") || storyKey.startsWith("rl:")
            if (finishDates.isNotEmpty() && !isSeries) {
                val firstRead = sortedDates.first()
                val firstFinish = finishDates.minOrNull()!!
                val spanDays = (ChronoUnit.DAYS.between(firstRead, firstFinish).toInt() + 1).coerceAtLeast(1)
                val storyPages = rows.sumOf { it.row.pages }
                val curFastest = fastestFinish
                if (curFastest == null || spanDays < curFastest.second ||
                    (spanDays == curFastest.second && storyPages > fastestFinishPages)
                ) {
                    fastestFinish = title to spanDays
                    fastestFinishPages = storyPages
                }
                val curSlowest = slowestBurn
                if (curSlowest == null || spanDays > curSlowest.second) {
                    slowestBurn = title to spanDays
                }
            }

            // Paused story: not completed and untouched for >= 30 days as of referenceEnd.
            val prog = progressCache[storyKey]
            val completed = when {
                prog?.total != null && prog.total > 0 && prog.done != null -> prog.done >= prog.total
                !isSeries -> finishDates.isNotEmpty()
                else -> false
            }
            if (!completed) {
                val daysSinceLast = ChronoUnit.DAYS.between(sortedDates.last(), referenceEnd)
                if (daysSinceLast >= 30) pausedStoriesCount++
            }
        }

        // 8. Highlights, color palette & sample quote
        val mostHighlightedStory = topStories
            .filter { it.highlights > 0 }
            .maxWithOrNull(compareBy<StoryYearSummary> { it.highlights }.thenBy { it.notes })
        val highlightColorCounts = yearHighlights
            .groupingBy { it.color.ifBlank { "amber" } }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .associate { it.key to it.value }
        val favoriteHighlightColor = highlightColorCounts.keys.firstOrNull()
        val sampleFavoriteQuote = pickFavoriteQuote(yearHighlights)

        // 9. Bookmark milestones
        val totalBookmarksAdded = entries.sumOf { it.row.bookmarksAdded }
        val totalBookmarkJumps = entries.sumOf { it.row.bookmarkJumps }
        val mostBookmarkedStory = topStories
            .filter { it.bookmarksAdded > 0 }
            .maxWithOrNull(compareBy<StoryYearSummary> { it.bookmarksAdded }.thenBy { it.bookmarkJumps })
            ?.let { it.title to it.bookmarksAdded }

        // 10. Comfort & foldable habits
        val nightLightPages = entries.sumOf { it.row.nightLightPages }
        val unfoldedSpreadPages = entries.sumOf { it.row.unfoldedSpreadPages }
        val singlePagePages = entries.sumOf { it.row.singlePagePages }
        val themeBreakdown = mapOf(
            "light" to entries.sumOf { it.row.lightThemePages },
            "sepia" to entries.sumOf { it.row.sepiaThemePages },
            "dark" to entries.sumOf { it.row.darkThemePages }
        ).filterValues { it > 0 }
            .entries
            .sortedByDescending { it.value }
            .associate { it.key to it.value }
        val favoriteTheme = themeBreakdown.keys.firstOrNull()
        val totalZoomUses = entries.sumOf { it.row.zoomUses }

        // 11. First & last read of the year
        val sortedSessions = sessionsInYear.sortedBy { it.startedAt }
        val sortedReadingEntries = readingEntries.sortedWith(compareBy<Entry> { it.date }.thenBy { it.row.updatedAt })
        val firstReadOfYear = sortedSessions.firstOrNull()?.storyTitle?.takeIf { it.isNotBlank() }
            ?: sortedReadingEntries.firstOrNull()?.item?.storyTitle
        val firstReadDate = sortedSessions.firstOrNull()?.let { runCatching { LocalDate.parse(it.day) }.getOrNull() }
            ?: sortedReadingEntries.firstOrNull()?.date
        val lastReadOfYear = sortedSessions.lastOrNull()?.storyTitle?.takeIf { it.isNotBlank() }
            ?: sortedReadingEntries.lastOrNull()?.item?.storyTitle
        val lastReadDate = sortedSessions.lastOrNull()?.let { runCatching { LocalDate.parse(it.day) }.getOrNull() }
            ?: sortedReadingEntries.lastOrNull()?.date

        // 12. Offline / travel reading
        val offlinePages = entries.sumOf { it.row.offlinePages }
        val offlineWords = entries.sumOf { it.row.offlineWords }

        // 13. Hidden time per page / chapter / book
        fun avgSecPerPageFor(
            timings: List<ReadingChapterTimingEntity>,
            fallbackActiveSecs: Int,
            fallbackPages: Int
        ): Float? {
            val timedP = timings.sumOf { it.timedPages }
            val dwellMs = timings.sumOf { it.pageDwellMs }
            return when {
                timedP > 0 && dwellMs > 0L -> (dwellMs / 1_000f) / timedP
                fallbackActiveSecs > 0 && fallbackPages > 0 -> fallbackActiveSecs.toFloat() / fallbackPages
                else -> null
            }
        }
        val bookTimings = chapterTimingsInYear.filter { !it.isManga }
        val mangaTimings = chapterTimingsInYear.filter { it.isManga }
        val avgSecondsPerPage = avgSecPerPageFor(chapterTimingsInYear, totalActiveSeconds, totalPages)
        val avgSecondsPerBookPage = avgSecPerPageFor(bookTimings, bookActiveSecs, bookPages)
        val avgSecondsPerMangaPage = avgSecPerPageFor(mangaTimings, mangaActiveSecs, mangaPages)

        fun avgSecPerChapterFor(timings: List<ReadingChapterTimingEntity>): Float? {
            val done = timings.filter { it.completed && it.activeSeconds > 0 }
            val count = done.sumOf { it.completions.coerceAtLeast(1) }
            return if (count > 0) done.sumOf { it.activeSeconds }.toFloat() / count else null
        }
        val avgSecondsPerChapter = avgSecPerChapterFor(chapterTimingsInYear)
        val avgSecondsPerBookChapter = avgSecPerChapterFor(bookTimings)
        val avgSecondsPerMangaChapter = avgSecPerChapterFor(mangaTimings)

        // Only chapters really read count toward the fastest and slowest: a few timed page turns and
        // some reading time (a chapter "finished" by skipping to its end, or an EPUB's cover or
        // contents page, would otherwise be the fastest chapter ever, in a second).
        val completedChapterDurations = chapterTimingsInYear
            .filter { it.completed && it.activeSeconds >= MIN_TIMED_CHAPTER_SECONDS && it.timedPages >= MIN_TIMED_CHAPTER_PAGES }
            .map { row ->
                val perChSecs = (row.activeSeconds / row.completions.coerceAtLeast(1)).coerceAtLeast(1)
                val storyName = row.storyTitle?.takeIf { it.isNotBlank() }
                val chName = row.chapterTitle?.takeIf { it.isNotBlank() }
                val label = when {
                    storyName != null && chName != null && storyName != chName -> "$storyName · $chName"
                    else -> chName ?: storyName ?: row.itemKey
                }
                label to perChSecs
            }
        val fastestCompletedChapter = completedChapterDurations.minByOrNull { it.second }
        val slowestCompletedChapter = completedChapterDurations.takeIf { it.size >= 2 }?.maxByOrNull { it.second }
            ?: completedChapterDurations.firstOrNull()

        // Time per completed book (sums all chapters of each non-manga book across all recorded timings & logs)
        fun canonicalBookKey(itemKey: String): String = when {
            itemKey.startsWith("c:") -> {
                val ch = chapterById[itemKey.removePrefix("c:")]
                if (ch?.remoteId != null) "s:${ch.remoteId}" else itemKey
            }
            else -> itemKey
        }
        val bookTimingsByCanonical = chapterTimings
            .filter { !it.isManga }
            .groupBy { canonicalBookKey(it.itemKey) }
        val completedBookActiveTimes = bookRows
            .groupBy { canonicalBookKey(it.row.itemKey) }
            .mapNotNull { (canonKey, rows) ->
                val finishedCount = rows.sumOf { it.row.finished }
                if (finishedCount <= 0) return@mapNotNull null
                val logSecs = rows.sumOf { it.row.activeSeconds }
                val timingSecs = bookTimingsByCanonical[canonKey].orEmpty().sumOf { it.activeSeconds }
                val totalBookSecs = maxOf(logSecs, timingSecs)
                if (totalBookSecs <= 0) return@mapNotNull null
                val perCompletionSecs = (totalBookSecs / finishedCount.coerceAtLeast(1)).coerceAtLeast(1)
                val bookTitle = rows.maxByOrNull { it.row.updatedAt }?.item?.itemTitle
                    ?: rows.first().item.storyTitle
                bookTitle to perCompletionSecs
            }
        val avgSecondsPerCompletedBook = if (completedBookActiveTimes.isNotEmpty()) {
            completedBookActiveTimes.sumOf { it.second }.toFloat() / completedBookActiveTimes.size
        } else null
        val fastestCompletedBookActiveSeconds = completedBookActiveTimes.minByOrNull { it.second }
        val longestCompletedBookActiveSeconds = completedBookActiveTimes.maxByOrNull { it.second }

        // 14. Hidden undisturbed reading sessions (overall & per story)
        val totalUndisturbedSessions = undisturbedInYear.size
        val totalUndisturbedSeconds = undisturbedInYear.sumOf { it.durationSeconds }
        val longestUndisturbed = undisturbedInYear.maxWithOrNull(
            compareBy<ReadingUndisturbedSessionEntity> { it.durationSeconds }
                .thenBy { it.pages }
        )
        val longestUndisturbedSessionSeconds = longestUndisturbed?.durationSeconds ?: 0
        val longestUndisturbedSessionStory = longestUndisturbed?.storyTitle?.takeIf { it.isNotBlank() }
        val avgUndisturbedSessionSeconds = if (totalUndisturbedSessions > 0) {
            totalUndisturbedSeconds.toFloat() / totalUndisturbedSessions
        } else null

        return YearlyRecap(
            year = year,
            pages = totalPages,
            words = entries.sumOf { it.row.words },
            daysRead = yearDates.size,
            titlesRead = topStories.count { it.pages > 0 || it.words > 0 || it.finished > 0 },
            finished = entries.sumOf { it.row.finished },
            longestStreak = yearLongestStreak,
            allTimeLongestStreak = allTimeStreaks.longest,
            currentStreak = allTimeStreaks.current,
            months = months,
            topStories = topStories,
            rereads = rereads,
            totalRereadPages = entries.sumOf { it.row.rereadPages },
            totalRereadWords = entries.sumOf { it.row.rereadWords },
            totalRereadFinished = entries.sumOf { it.row.rereadFinished },
            peakMonth = peakMonth,
            totalHighlights = entries.sumOf { it.row.highlightsAdded },
            totalNotes = entries.sumOf { it.row.notesAdded },
            hourlyPages = hourlyPagesArr.toList(),
            hourlyWords = hourlyWordsArr.toList(),
            hourlyActiveSeconds = hourlySecsArr.toList(),
            peakHour = peakHour,
            readerPersona = readerPersona,
            weekdayPages = weekdayPagesArr.toList(),
            weekdayWords = weekdayWordsArr.toList(),
            peakWeekday = peakWeekday,
            weekendShare = weekendShare,
            totalActiveSeconds = totalActiveSeconds,
            longestSittingSeconds = longestSittingSeconds,
            longestSittingStory = longestSittingStory,
            mostChaptersInOneSitting = mostChaptersInOneSitting,
            biggestBingeDay = biggestBingeDay,
            biggestBingeDayPages = biggestBingeDayPages,
            avgMangaPagesPerMinute = avgMangaPpm,
            avgBookWordsPerMinute = avgBookWpm,
            fastestBingeStory = fastestBingeStory,
            slowestSavoredStory = slowestSavoredStory,
            categoryBreakdown = categoryBreakdown,
            topGenres = topGenres,
            topAuthors = topAuthors,
            seriesStarted = seriesStarted,
            seriesFinished = seriesFinished,
            mostFaithfulSeries = mostFaithfulSeries,
            fastestFinishedBook = fastestFinish,
            longestSlowBurnBook = slowestBurn,
            comebackStory = bestComeback,
            marathonStoriesCount = marathonStoriesCount,
            pausedStoriesCount = pausedStoriesCount,
            mostHighlightedStory = mostHighlightedStory,
            highlightColorCounts = highlightColorCounts,
            favoriteHighlightColor = favoriteHighlightColor,
            sampleFavoriteQuote = sampleFavoriteQuote,
            totalBookmarksAdded = totalBookmarksAdded,
            totalBookmarkJumps = totalBookmarkJumps,
            mostBookmarkedStory = mostBookmarkedStory,
            nightLightPages = nightLightPages,
            unfoldedSpreadPages = unfoldedSpreadPages,
            singlePagePages = singlePagePages,
            themeBreakdown = themeBreakdown,
            favoriteTheme = favoriteTheme,
            totalZoomUses = totalZoomUses,
            firstReadOfYear = firstReadOfYear,
            firstReadDate = firstReadDate,
            lastReadOfYear = lastReadOfYear,
            lastReadDate = lastReadDate,
            offlinePages = offlinePages,
            offlineWords = offlineWords,
            mangaPages = mangaPages,
            bookPages = bookPages,
            avgSecondsPerPage = avgSecondsPerPage,
            avgSecondsPerBookPage = avgSecondsPerBookPage,
            avgSecondsPerMangaPage = avgSecondsPerMangaPage,
            avgSecondsPerChapter = avgSecondsPerChapter,
            avgSecondsPerBookChapter = avgSecondsPerBookChapter,
            avgSecondsPerMangaChapter = avgSecondsPerMangaChapter,
            fastestCompletedChapter = fastestCompletedChapter,
            slowestCompletedChapter = slowestCompletedChapter,
            avgSecondsPerCompletedBook = avgSecondsPerCompletedBook,
            fastestCompletedBookActiveSeconds = fastestCompletedBookActiveSeconds,
            longestCompletedBookActiveSeconds = longestCompletedBookActiveSeconds,
            totalUndisturbedSessions = totalUndisturbedSessions,
            totalUndisturbedSeconds = totalUndisturbedSeconds,
            longestUndisturbedSessionSeconds = longestUndisturbedSessionSeconds,
            longestUndisturbedSessionStory = longestUndisturbedSessionStory,
            avgUndisturbedSessionSeconds = avgUndisturbedSessionSeconds,
            undisturbedByStory = undisturbedByStory
        )
    }

    private fun pickFavoriteQuote(highlights: List<EpubHighlightEntity>): String? {
        if (highlights.isEmpty()) return null
        val cleaned = highlights.mapNotNull { h ->
            val text = h.selectedText.trim().replace(Regex("\\s+"), " ")
            if (text.isEmpty()) null else Pair(text, !h.note.isNullOrBlank())
        }
        if (cleaned.isEmpty()) return null
        val preferred = cleaned.firstOrNull { (t, hasNote) -> hasNote && t.length in 25..240 }
            ?: cleaned.firstOrNull { (t, _) -> t.length in 25..240 }
            ?: cleaned.first()
        val q = preferred.first
        return if (q.length <= 240) q else q.take(239).trimEnd() + "…"
    }

    /** Where the story stands now, from the library's saved positions. */
    internal fun progressOf(
        storyKey: String,
        series: List<SeriesModel>,
        chapters: List<ChapterModel>,
        serverItems: List<ServerItemModel>,
        downloadedByRemote: Map<String, ChapterModel> = chapters.filter { it.remoteId != null }.associateBy { it.remoteId!! }
    ): StoryProgress? {
        /** Position, count, opened-at and kind of one item, whichever copy was read last. */
        data class Pos(val title: String, val position: Int, val count: Int, val openedAt: Long?, val isEpub: Boolean) {
            val fraction: Float get() = if (count > 0 && openedAt != null) ((position + 1f) / count).coerceIn(0f, 1f) else 0f
        }

        fun chapterPos(ch: ChapterModel) = Pos(ch.title, ch.lastPosition, ch.pageCount, ch.lastOpenedEpochMillis, ch.kind == ChapterKind.EPUB)
        fun serverPos(si: ServerItemModel): Pos {
            val local = downloadedByRemote[si.id]
            val stream = Pos(si.title, si.streamPosition, si.effectivePageCount, si.streamOpenedEpochMillis, si.mappedChapterKind == ChapterKind.EPUB)
            if (local == null) return stream
            val l = chapterPos(local).copy(title = si.title)
            return if ((l.openedAt ?: -1) >= (stream.openedAt ?: -1)) {
                if (l.count > 0) l else l.copy(count = stream.count)
            } else stream
        }

        fun forSeries(items: List<Pos>): StoryProgress? {
            if (items.isEmpty()) return null
            val current = items.filter { it.openedAt != null }.maxByOrNull { it.openedAt!! } ?: return null
            return StoryProgress(
                done = items.count { it.fraction >= ReadingDomainBuilder.COMPLETION_THRESHOLD },
                total = items.size,
                currentLabel = current.title,
                position = (current.position + 1).coerceAtLeast(1),
                positionCount = current.count,
                positionIsChapter = current.isEpub,
                fraction = current.fraction
            )
        }

        fun single(p: Pos) = StoryProgress(
            done = null, total = null, currentLabel = null,
            position = (p.position + 1).coerceAtLeast(1), positionCount = p.count,
            positionIsChapter = p.isEpub, fraction = p.fraction
        )

        return when {
            storyKey.startsWith("rs:") -> {
                val id = storyKey.removePrefix("rs:")
                forSeries(serverItems.filter { it.seriesId == id && !it.deleted }.sortedWith(NaturalOrder.serverItemComparator).map(::serverPos))
            }
            storyKey.startsWith("rl:") -> {
                val id = storyKey.removePrefix("rl:")
                forSeries(chapters.filter { it.seriesLocalId == id }.sortedBy { it.sortOrder }.map(::chapterPos))
            }
            storyKey.startsWith("rc:") -> chapters.firstOrNull { it.id == storyKey.removePrefix("rc:") }?.let { ch ->
                val si = ch.remoteId?.let { id -> serverItems.firstOrNull { it.id == id } }
                single(if (si != null) serverPos(si) else chapterPos(ch))
            }
            storyKey.startsWith("ri:") -> serverItems.firstOrNull { it.id == storyKey.removePrefix("ri:") }?.let { single(serverPos(it)) }
            else -> null
        }
    }
}
