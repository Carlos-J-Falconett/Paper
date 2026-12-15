package com.paper.reader

import com.paper.reader.core.database.ReadingLogEntity
import com.paper.reader.core.domain.CalendarMonthRange
import com.paper.reader.core.domain.ReadingDelta
import com.paper.reader.core.domain.ReadingStatsBuilder
import com.paper.reader.core.domain.ReadingStreakCalculator
import com.paper.reader.core.domain.ReadingTracker
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class ReadingStatsTests {

    private fun tracker(out: MutableList<ReadingDelta>) = ReadingTracker(onRead = { out += it })

    @Test
    fun forwardTurnsCountPagesWordsAndProgress() {
        val out = mutableListOf<ReadingDelta>()
        val t = tracker(out)
        t.onPage(9, 100) // Restored position: a baseline, not reading.
        t.onPage(10, 100, words = 250)
        t.onPage(12, 100) // Two-page spread.
        assertEquals(3, out.sumOf { it.pages })
        assertEquals(250, out.sumOf { it.words })
        // Started at page 10 of 100, now on page 13.
        assertEquals(0.10f, out.first().startProgress, 0.001f)
        assertEquals(0.13f, out.last().progress, 0.001f)
    }

    @Test
    fun anEpubReportsItsOwnProgress() {
        val out = mutableListOf<ReadingDelta>()
        val t = tracker(out)
        t.onPage(0, 0, progress = 0.40f)
        t.onPage(1, 0, words = 300, progress = 0.42f)
        assertEquals(0.40f, out.single().startProgress, 0.001f)
        assertEquals(0.42f, out.single().progress, 0.001f)
    }

    @Test
    fun jumpsAndGoingBackAreNotReading() {
        val out = mutableListOf<ReadingDelta>()
        val t = tracker(out)
        t.onPage(0, 300)
        t.onPage(200, 300) // Dragged the slider.
        t.onPage(150, 300) // Back.
        t.onPage(151, 300)
        assertEquals(1, out.sumOf { it.pages })
    }

    @Test
    fun theEndCountsOnceAndIsFullProgress() {
        val out = mutableListOf<ReadingDelta>()
        val t = tracker(out)
        t.onPage(8, 10)
        t.onPage(9, 10)
        assertEquals(1f, out.last().progress, 0.001f)
        assertEquals(1, out.sumOf { it.finished })
        t.onPage(8, 10)
        t.onPage(9, 10)
        t.onFinished()
        assertEquals(1, out.sumOf { it.finished })
    }

    private fun chapter(id: String, series: String?, kind: ChapterKind, title: String, pos: Int, pages: Int, opened: Long?, media: MediaType) =
        ChapterModel(
            id = id, title = title, sortOrder = id.filter { it.isDigit() }.toIntOrNull() ?: 0, kind = kind,
            fileNames = emptyList(), lastPosition = pos, pageCount = pages, lastOpenedEpochMillis = opened,
            addedAtEpochMillis = 0, mediaType = media, seriesLocalId = series
        )

    private fun item(id: String, series: String?, title: String, number: Double?, pos: Int, pages: Int, opened: Long?) =
        ServerItemModel(
            id = id, library = ServerLibrary.MANGA, kind = MediaType.COMIC, relPath = "$title.cbz", title = title,
            format = "cbz", seriesId = series, seriesName = series?.let { "Sakamoto Days" }, number = number,
            pages = pages, streamPosition = pos, streamPageCount = pages, streamOpenedEpochMillis = opened
        )

    @Test
    fun dayGroupsChaptersIntoTheirSeriesAndPicksTheMostRead() {
        val month = YearMonth.of(2026, 12)
        val items = (1..10).map { n ->
            item("m$n", "sd", "Chapter $n", n.toDouble(), if (n <= 4) 19 else if (n == 5) 4 else 0, 20, if (n <= 5) n * 1000L else null)
        }
        val novel = chapter("b1", null, ChapterKind.EPUB, "A Novel", 4, 30, 9_000, MediaType.BOOK)
        val log = listOf(
            ReadingLogEntity("2026-12-05", "s:m3", pages = 20, finished = 1, updatedAt = 1, startProgress = 0f, endProgress = 1f),
            ReadingLogEntity("2026-12-05", "s:m4", pages = 20, finished = 1, updatedAt = 2, startProgress = 0f, endProgress = 1f),
            ReadingLogEntity("2026-12-05", "c:b1", pages = 12, words = 3_000, updatedAt = 3, startProgress = 0.10f, endProgress = 0.16f),
            ReadingLogEntity("2026-12-06", "c:b1", pages = 5, words = 1_200, updatedAt = 4),
            ReadingLogEntity("2026-11-30", "c:b1", pages = 5, updatedAt = 0) // Another month.
        )
        val stats = ReadingStatsBuilder.build(month, log, listOf<SeriesModel>(), listOf(novel), items)

        assertEquals(2, stats.daysRead)
        val fifth = stats.days.getValue(LocalDate.of(2026, 12, 5))
        assertEquals(2, fifth.stories.size)
        val manga = fifth.stories.first { it.isManga }
        assertEquals("Sakamoto Days", manga.title)
        assertEquals(40, manga.pages)
        assertEquals(2, manga.finished)
        assertEquals(listOf("Chapter 3", "Chapter 4"), manga.items)
        // Most read that day by pages: the manga (40) over the novel (12).
        assertEquals("Sakamoto Days", fifth.top.title)
        // Where the series stands now: chapters 1–4 done of 10, on chapter 5.
        val p = manga.progress!!
        assertEquals(4, p.done)
        assertEquals(10, p.total)
        assertEquals("Chapter 5", p.currentLabel)
        assertEquals(5, p.position)

        val book = fifth.stories.first { !it.isManga }
        assertEquals(3_000, book.words)
        // One book that day: how far it got. Two chapters of the manga: no single figure.
        assertEquals(0.10f, book.dayStart!!, 0.001f)
        assertEquals(0.16f, book.dayEnd!!, 0.001f)
        assertEquals(null, manga.dayStart)
        val bp = book.progress!!
        assertTrue(bp.positionIsChapter)
        assertEquals(5, bp.position)
        assertEquals(30, bp.positionCount)

        assertEquals(57, stats.pages)
        assertEquals(4_200, stats.words)
    }

    @Test
    fun streaksTrackCurrentLongestAndPerYearRuns() {
        val today = LocalDate.of(2026, 12, 8)
        val dates = listOf(
            // 5-day streak in 2025 (all-time best).
            LocalDate.of(2025, 11, 1),
            LocalDate.of(2025, 11, 2),
            LocalDate.of(2025, 11, 3),
            LocalDate.of(2025, 11, 4),
            LocalDate.of(2025, 11, 5),
            // 4-day streak in Mar 2026 (2026 best).
            LocalDate.of(2026, 3, 10),
            LocalDate.of(2026, 3, 11),
            LocalDate.of(2026, 3, 12),
            LocalDate.of(2026, 3, 13),
            // Current 3-day streak ending yesterday (still alive today).
            LocalDate.of(2026, 12, 5),
            LocalDate.of(2026, 12, 6),
            LocalDate.of(2026, 12, 7)
        )
        val streaks = ReadingStreakCalculator.compute(dates, today)
        assertEquals(3, streaks.current)
        assertFalse(streaks.readToday)
        assertEquals(5, streaks.longest!!.days)
        assertEquals(LocalDate.of(2025, 11, 1), streaks.longest!!.start)
        assertEquals(LocalDate.of(2025, 11, 5), streaks.longest!!.end)

        // Reading today extends the streak to 4 and marks readToday = true.
        val afterToday = ReadingStreakCalculator.compute(dates + today, today)
        assertEquals(4, afterToday.current)
        assertTrue(afterToday.readToday)

        // Per-year longest streak in 2026 (tie of 4 days: Dec 5–8 beats Mar 10–13 as most recent).
        val best2026 = ReadingStreakCalculator.longestInYear(dates + today, 2026)!!
        assertEquals(4, best2026.days)
        assertEquals(LocalDate.of(2026, 12, 5), best2026.start)
        assertEquals(LocalDate.of(2026, 12, 8), best2026.end)

        // Skipping two days resets current streak to 0 while keeping longest.
        val broken = ReadingStreakCalculator.compute(dates, LocalDate.of(2026, 12, 10))
        assertEquals(0, broken.current)
        assertEquals(5, broken.longest!!.days)
    }

    @Test
    fun rereadDetectionCountsRereadPagesWordsAndCompletionsWithoutFalsePositives() {
        // 1. Item already finished in reading_log -> forward turns count as reread.
        val out1 = mutableListOf<ReadingDelta>()
        val t1 = tracker(out1)
        t1.configure(previouslyFinished = true)
        t1.onPage(0, 10)
        t1.onPage(1, 10, words = 200)
        t1.onPage(9, 10, words = 400)
        assertEquals(9, out1.sumOf { it.pages })
        assertEquals(9, out1.sumOf { it.rereadPages })
        assertEquals(600, out1.sumOf { it.rereadWords })
        assertEquals(1, out1.sumOf { it.rereadFinished })

        // 2. Opening a previously finished item on its last page and closing logs nothing.
        val out2 = mutableListOf<ReadingDelta>()
        val t2 = tracker(out2)
        t2.configure(previouslyFinished = true)
        t2.onPage(9, 10)
        assertTrue(out2.isEmpty())

        // 3. Library-completed item: peeking back 2 pages is NOT a reread; restarting at page 0 IS.
        val out3 = mutableListOf<ReadingDelta>()
        val t3 = tracker(out3)
        t3.configure(previouslyFinished = false, alreadyCompletedInLibrary = true)
        t3.onPage(19, 20)
        t3.onPage(17, 20)
        t3.onPage(18, 20)
        assertEquals(0, out3.sumOf { it.rereadPages })
        t3.onPage(0, 20) // Jumped back to start -> reread mode.
        t3.onPage(1, 20)
        assertEquals(1, out3.sumOf { it.rereadPages })
    }

    @Test
    fun yearlyRecapAggregatesMonthlyMostReadRereadsStreaksAndDeletedSnapshots() {
        val items = listOf(
            item("m1", "sd", "Chapter 1", 1.0, 19, 20, 1_000L),
            item("m2", "sd", "Chapter 2", 2.0, 19, 20, 2_000L)
        )
        val novel = chapter("b1", null, ChapterKind.EPUB, "Project Hail Mary", 10, 30, 3_000L, MediaType.BOOK)
        val log = listOf(
            // January: novel read (30 pages, 9,000 words)
            ReadingLogEntity("2026-01-10", "c:b1", pages = 30, words = 9_000, finished = 0, updatedAt = 1),
            // February: manga + a deleted book preserved via snapshot
            ReadingLogEntity("2026-02-01", "s:m1", pages = 20, finished = 1, updatedAt = 2),
            ReadingLogEntity("2026-02-02", "s:m2", pages = 20, finished = 1, updatedAt = 3),
            ReadingLogEntity(
                day = "2026-02-03",
                itemKey = "c:deleted_book",
                pages = 50,
                words = 14_000,
                finished = 1,
                updatedAt = 4,
                storyKey = "rc:deleted_book",
                storyTitle = "Removed Classic",
                itemTitle = "Removed Classic",
                isManga = false
            ),
            // March: reread of Chapter 1
            ReadingLogEntity(
                day = "2026-03-15",
                itemKey = "s:m1",
                pages = 20,
                finished = 1,
                updatedAt = 5,
                rereadPages = 20,
                rereadFinished = 1
            )
        )
        val allDays = listOf(
            LocalDate.of(2026, 1, 10),
            LocalDate.of(2026, 2, 1),
            LocalDate.of(2026, 2, 2),
            LocalDate.of(2026, 2, 3),
            LocalDate.of(2026, 3, 15)
        )

        val recap = ReadingStatsBuilder.buildYear(
            year = 2026,
            yearLog = log,
            allActiveDays = allDays,
            today = LocalDate.of(2026, 12, 8),
            series = emptyList(),
            chapters = listOf(novel),
            serverItems = items
        )

        assertTrue(recap.hasData)
        assertEquals(140, recap.pages)
        assertEquals(23_000, recap.words)
        assertEquals(5, recap.daysRead)
        assertEquals(3, recap.titlesRead)
        assertEquals(4, recap.finished)
        assertEquals(3, recap.longestStreak!!.days)
        assertEquals(LocalDate.of(2026, 2, 1), recap.longestStreak!!.start)
        assertEquals(LocalDate.of(2026, 2, 3), recap.longestStreak!!.end)

        // Month-by-month most read.
        assertEquals(12, recap.months.size)
        assertEquals("Project Hail Mary", recap.months[0].topStory?.title) // Jan
        assertEquals("Removed Classic", recap.months[1].topStory?.title) // Feb (50p > 40p manga, survived deletion!)
        assertEquals("Sakamoto Days", recap.months[2].topStory?.title) // Mar
        assertNull(recap.months[3].topStory) // Apr empty
        assertEquals(YearMonth.of(2026, 2), recap.peakMonth!!.month)

        // Top story of the year: Sakamoto Days (60p) > Removed Classic (50p) > Project Hail Mary (30p).
        assertEquals("Sakamoto Days", recap.topStories.first().title)
        assertEquals(60, recap.topStories.first().pages)

        // Rereads.
        assertEquals(1, recap.rereads.size)
        assertEquals("Sakamoto Days", recap.rereads.single().title)
        assertEquals(20, recap.totalRereadPages)
        assertEquals(1, recap.totalRereadFinished)
    }

    @Test
    fun calendarMonthRangeShowsInstallMonthThroughCurrentPlusEarlierStatsMonths() {
        val today = LocalDate.of(2026, 12, 8)

        // Installed in June, no reading yet: June..December all viewable, nothing before June.
        val sinceJune = CalendarMonthRange.viewableMonths(
            installMonth = YearMonth.of(2026, 6),
            activeDays = emptyList(),
            today = today
        )
        assertEquals(
            (6..12).map { YearMonth.of(2026, it) },
            sinceJune
        )
        assertNull(CalendarMonthRange.previous(YearMonth.of(2026, 6), sinceJune))
        assertEquals(YearMonth.of(2026, 7), CalendarMonthRange.next(YearMonth.of(2026, 6), sinceJune))
        assertNull(CalendarMonthRange.next(YearMonth.of(2026, 12), sinceJune))

        // Installed this month with no prior stats: only current month viewable.
        val freshInstall = CalendarMonthRange.viewableMonths(
            installMonth = YearMonth.of(2026, 12),
            activeDays = emptyList(),
            today = today
        )
        assertEquals(listOf(YearMonth.of(2026, 12)), freshInstall)
        assertNull(CalendarMonthRange.previous(YearMonth.of(2026, 12), freshInstall))
        assertNull(CalendarMonthRange.next(YearMonth.of(2026, 12), freshInstall))

        // Earlier stats month (March) restored before June install: March + June..December.
        val withRestored = CalendarMonthRange.viewableMonths(
            installMonth = YearMonth.of(2026, 6),
            activeDays = listOf(LocalDate.of(2026, 3, 14)),
            today = today
        )
        assertEquals(
            listOf(YearMonth.of(2026, 3)) + (6..12).map { YearMonth.of(2026, it) },
            withRestored
        )
        assertEquals(YearMonth.of(2026, 3), CalendarMonthRange.previous(YearMonth.of(2026, 6), withRestored))
        assertEquals(YearMonth.of(2026, 6), CalendarMonthRange.next(YearMonth.of(2026, 3), withRestored))
    }
}
