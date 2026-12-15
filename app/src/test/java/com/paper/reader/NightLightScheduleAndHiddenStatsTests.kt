package com.paper.reader

import com.paper.reader.core.database.EpubHighlightEntity
import com.paper.reader.core.database.ReadingHourlyEntity
import com.paper.reader.core.database.ReadingLogEntity
import com.paper.reader.core.database.ReadingSessionEntity
import com.paper.reader.core.database.encodeGenresJson
import com.paper.reader.core.domain.ReaderPersona
import com.paper.reader.core.domain.ReadingDelta
import com.paper.reader.core.domain.ReadingStatsBuilder
import com.paper.reader.core.domain.ReadingTracker
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.NightLightMode
import com.paper.reader.core.model.NightLightSchedule
import com.paper.reader.core.model.ReaderSettings
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.model.TitleMetadataModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

class NightLightScheduleAndHiddenStatsTests {

    @Test
    fun nightLightOvernightTimerTurnsOnAndOffAtBoundaries() {
        val settings = ReaderSettings(
            nightLightEnabled = false,
            nightLightScheduleEnabled = true,
            nightLightStartMinutes = 23 * 60, // 11:00 PM
            nightLightEndMinutes = 7 * 60     // 7:00 AM
        )
        assertEquals(NightLightMode.TIMER, settings.nightLightMode)

        // Inside 11:00 PM .. 6:59 AM
        assertTrue(settings.isNightLightActiveAt(23 * 60))       // 11:00 PM exact start
        assertTrue(settings.isNightLightActiveAt(23 * 60 + 59))  // 11:59 PM
        assertTrue(settings.isNightLightActiveAt(0))             // 12:00 AM midnight
        assertTrue(settings.isNightLightActiveAt(3 * 60 + 30))   // 3:30 AM
        assertTrue(settings.isNightLightActiveAt(6 * 60 + 59))   // 6:59 AM

        // Outside 7:00 AM .. 10:59 PM
        assertFalse(settings.isNightLightActiveAt(7 * 60))       // 7:00 AM exact end (turns off)
        assertFalse(settings.isNightLightActiveAt(12 * 60))      // 12:00 PM noon
        assertFalse(settings.isNightLightActiveAt(22 * 60 + 59)) // 10:59 PM
    }

    @Test
    fun nightLightDaytimeTimerAndManualModesWork() {
        val daytime = ReaderSettings(
            nightLightEnabled = false,
            nightLightScheduleEnabled = true,
            nightLightStartMinutes = 8 * 60 + 30,
            nightLightEndMinutes = 17 * 60 + 15
        )
        assertFalse(daytime.isNightLightActiveAt(8 * 60 + 29))
        assertTrue(daytime.isNightLightActiveAt(8 * 60 + 30))
        assertTrue(daytime.isNightLightActiveAt(14 * 60))
        assertFalse(daytime.isNightLightActiveAt(17 * 60 + 15))

        val manualOn = ReaderSettings(nightLightEnabled = true, nightLightScheduleEnabled = false)
        assertEquals(NightLightMode.ON, manualOn.nightLightMode)
        assertTrue(manualOn.isNightLightActiveAt(14 * 60))

        val off = ReaderSettings(nightLightEnabled = false, nightLightScheduleEnabled = false)
        assertEquals(NightLightMode.OFF, off.nightLightMode)
        assertFalse(off.isNightLightActiveAt(23 * 60 + 30))
    }

    @Test
    fun nightLightTimeFormattingSupports12And24HourClocks() {
        assertEquals("11:00 PM", NightLightSchedule.formatTime(23 * 60, is24Hour = false))
        assertEquals("7:00 AM", NightLightSchedule.formatTime(7 * 60, is24Hour = false))
        assertEquals("12:00 AM", NightLightSchedule.formatTime(0, is24Hour = false))
        assertEquals("12:30 PM", NightLightSchedule.formatTime(12 * 60 + 30, is24Hour = false))
        assertEquals("23:00", NightLightSchedule.formatTime(23 * 60, is24Hour = true))
        assertEquals("07:05", NightLightSchedule.formatTime(7 * 60 + 5, is24Hour = true))
    }

    @Test
    fun readingTrackerCapsIdleDwellSplitsSessionsAndFlushesTrailingTime() {
        var nowMs = 1_000_000L
        val out = mutableListOf<ReadingDelta>()
        val tracker = ReadingTracker(onRead = { out += it }, clock = { nowMs })

        // Baseline page restore: no delta emitted yet.
        tracker.onPage(0, 100)
        // Flushing without any reading never emits a ghost entry.
        nowMs += 30_000L
        tracker.flushActiveTime()
        assertTrue(out.isEmpty())

        // Turn a page after 25s -> 25 active seconds credited.
        tracker.onPage(0, 100)
        nowMs += 25_000L
        tracker.onPage(1, 100)
        assertEquals(1, out.size)
        assertEquals(25, out.last().activeSeconds)
        val firstSessionId = out.last().sessionId
        assertNotNull(firstSessionId)

        // Slow 5-minute dwell on a single dense page -> capped at 180s, same session.
        nowMs += 300_000L
        tracker.onPage(2, 100)
        assertEquals(180, out.last().activeSeconds)
        assertEquals(firstSessionId, out.last().sessionId)

        // Screen left open for 20 minutes (> 10 min threshold) -> 0s credited & fresh sessionId!
        nowMs += 1_200_000L
        tracker.onPage(3, 100)
        assertEquals(0, out.last().activeSeconds)
        assertNotEquals(firstSessionId, out.last().sessionId)

        // Read final page for 40s, then leave the reader -> flushActiveTime credits 40s.
        nowMs += 40_000L
        tracker.flushActiveTime()
        assertEquals(4, out.size)
        assertEquals(0, out.last().pages)
        assertEquals(40, out.last().activeSeconds)
    }

    @Test
    fun buildYearAggregatesAllHiddenBehavioralRecapMetrics() {
        val novel = ChapterModel(
            id = "b1", title = "Dune", sortOrder = 0, kind = ChapterKind.EPUB,
            fileNames = emptyList(), lastPosition = 99, pageCount = 100,
            lastOpenedEpochMillis = 9_000L, addedAtEpochMillis = 0L,
            mediaType = MediaType.BOOK
        )
        val slowNovel = ChapterModel(
            id = "b2", title = "The Name of the Wind", sortOrder = 0, kind = ChapterKind.EPUB,
            fileNames = emptyList(), lastPosition = 40, pageCount = 100,
            lastOpenedEpochMillis = 10_000L, addedAtEpochMillis = 0L,
            mediaType = MediaType.BOOK
        )
        val mangaItems = listOf(
            ServerItemModel(
                id = "m1", library = ServerLibrary.MANGA, kind = MediaType.COMIC,
                relPath = "vagabond/ch1.cbz", title = "Chapter 1", author = "Takehiko Inoue",
                format = "cbz", seriesId = "vag", seriesName = "Vagabond", number = 1.0,
                pages = 30, streamPosition = 29, streamPageCount = 30, streamOpenedEpochMillis = 2_000L
            ),
            ServerItemModel(
                id = "m2", library = ServerLibrary.MANGA, kind = MediaType.COMIC,
                relPath = "vagabond/ch2.cbz", title = "Chapter 2", author = "Takehiko Inoue",
                format = "cbz", seriesId = "vag", seriesName = "Vagabond", number = 2.0,
                pages = 30, streamPosition = 29, streamPageCount = 30, streamOpenedEpochMillis = 3_000L
            ),
            ServerItemModel(
                id = "m3", library = ServerLibrary.MANGA, kind = MediaType.COMIC,
                relPath = "vagabond/ch3.cbz", title = "Chapter 3", author = "Takehiko Inoue",
                format = "cbz", seriesId = "vag", seriesName = "Vagabond", number = 3.0,
                pages = 30, streamPosition = 29, streamPageCount = 30, streamOpenedEpochMillis = 4_000L
            )
        )

        val yearLog = listOf(
            // Jan 3 (Saturday): Dune started & finished in 2 days (Jan 3 -> Jan 4)
            ReadingLogEntity(
                day = "2026-01-03", itemKey = "c:b1", pages = 40, words = 14_000, finished = 0,
                updatedAt = 100L, storyKey = "rc:b1", storyTitle = "Dune", itemTitle = "Dune",
                isManga = false, author = "Frank Herbert", category = "book",
                genresJson = encodeGenresJson(listOf("Sci-Fi", "Adventure")),
                activeSeconds = 3_600, highlightsAdded = 4, notesAdded = 2,
                bookmarksAdded = 2, bookmarkJumps = 1, nightLightPages = 40,
                unfoldedSpreadPages = 30, singlePagePages = 10, offlinePages = 20, offlineWords = 7_000,
                sepiaThemePages = 40
            ),
            // Jan 4 (Sunday): Dune finished
            ReadingLogEntity(
                day = "2026-01-04", itemKey = "c:b1", pages = 60, words = 21_000, finished = 1,
                updatedAt = 200L, storyKey = "rc:b1", storyTitle = "Dune", itemTitle = "Dune",
                isManga = false, author = "Frank Herbert", category = "book",
                genresJson = encodeGenresJson(listOf("Sci-Fi", "Adventure")),
                activeSeconds = 5_400, highlightsAdded = 2, notesAdded = 1,
                bookmarksAdded = 1, bookmarkJumps = 2, nightLightPages = 60,
                unfoldedSpreadPages = 60, singlePagePages = 0, sepiaThemePages = 60
            ),
            // Feb 7 (Saturday): Vagabond marathon binge (90 pages, 3 chapters)
            ReadingLogEntity(
                day = "2026-02-07", itemKey = "s:m1", pages = 30, finished = 1, updatedAt = 300L,
                storyKey = "rs:vag", storyTitle = "Vagabond", itemTitle = "Chapter 1",
                isManga = true, author = "Takehiko Inoue", category = "manga",
                genresJson = encodeGenresJson(listOf("Seinen", "Historical")),
                activeSeconds = 450, zoomUses = 5, nightLightPages = 30,
                unfoldedSpreadPages = 30, darkThemePages = 30
            ),
            ReadingLogEntity(
                day = "2026-02-07", itemKey = "s:m2", pages = 30, finished = 1, updatedAt = 310L,
                storyKey = "rs:vag", storyTitle = "Vagabond", itemTitle = "Chapter 2",
                isManga = true, author = "Takehiko Inoue", category = "manga",
                genresJson = encodeGenresJson(listOf("Seinen", "Historical")),
                activeSeconds = 450, zoomUses = 3, darkThemePages = 30, singlePagePages = 30
            ),
            ReadingLogEntity(
                day = "2026-02-07", itemKey = "s:m3", pages = 30, finished = 1, updatedAt = 320L,
                storyKey = "rs:vag", storyTitle = "Vagabond", itemTitle = "Chapter 3",
                isManga = true, author = "Takehiko Inoue", category = "manga",
                genresJson = encodeGenresJson(listOf("Seinen", "Historical")),
                activeSeconds = 450, zoomUses = 2, darkThemePages = 30, singlePagePages = 30
            ),
            // March 10 (Tuesday): Vagabond read across a 2nd month
            ReadingLogEntity(
                day = "2026-03-10", itemKey = "s:m1", pages = 10, updatedAt = 400L,
                storyKey = "rs:vag", storyTitle = "Vagabond", itemTitle = "Chapter 1",
                isManga = true, author = "Takehiko Inoue", category = "manga",
                activeSeconds = 150, darkThemePages = 10, singlePagePages = 10
            ),
            // May 15 (Friday): Vagabond comeback after > 60 day pause (3rd distinct month!)
            ReadingLogEntity(
                day = "2026-05-15", itemKey = "s:m2", pages = 15, updatedAt = 500L,
                storyKey = "rs:vag", storyTitle = "Vagabond", itemTitle = "Chapter 2",
                isManga = true, author = "Takehiko Inoue", category = "manga",
                activeSeconds = 300, darkThemePages = 15, singlePagePages = 15
            ),
            // Feb 1 (Sunday): The Name of the Wind paused & untouched for >30 days
            ReadingLogEntity(
                day = "2026-02-01", itemKey = "c:b2", pages = 25, words = 7_500, finished = 0,
                updatedAt = 250L, storyKey = "rc:b2", storyTitle = "The Name of the Wind",
                itemTitle = "The Name of the Wind", isManga = false, author = "Patrick Rothfuss",
                category = "book", genresJson = encodeGenresJson(listOf("Fantasy")),
                activeSeconds = 3_600, lightThemePages = 25, singlePagePages = 25
            )
        )

        val hourly = listOf(
            ReadingHourlyEntity("2026-01-03", 23, pages = 40, words = 14_000, activeSeconds = 3_600),
            ReadingHourlyEntity("2026-01-04", 23, pages = 60, words = 21_000, activeSeconds = 5_400),
            ReadingHourlyEntity("2026-02-07", 0, pages = 90, words = 0, activeSeconds = 1_350),
            ReadingHourlyEntity("2026-03-10", 9, pages = 10, words = 0, activeSeconds = 150)
        )

        val sessions = listOf(
            ReadingSessionEntity(
                id = "sess-1", sittingId = "sit-dune", day = "2026-01-03", dayOfWeek = 6, startHour = 23,
                startedAt = 1_000L, endedAt = 3_601_000L, activeSeconds = 3_600,
                itemKey = "c:b1", storyKey = "rc:b1", storyTitle = "Dune", isManga = false, pages = 40, words = 14_000
            ),
            ReadingSessionEntity(
                id = "sess-m1", sittingId = "sit-vag", day = "2026-02-07", dayOfWeek = 6, startHour = 0,
                startedAt = 10_000_000L, endedAt = 10_450_000L, activeSeconds = 450,
                itemKey = "s:m1", storyKey = "rs:vag", storyTitle = "Vagabond", isManga = true, pages = 30, finished = 1
            ),
            ReadingSessionEntity(
                id = "sess-m2", sittingId = "sit-vag", day = "2026-02-07", dayOfWeek = 6, startHour = 0,
                startedAt = 10_460_000L, endedAt = 10_910_000L, activeSeconds = 450,
                itemKey = "s:m2", storyKey = "rs:vag", storyTitle = "Vagabond", isManga = true, pages = 30, finished = 1
            ),
            ReadingSessionEntity(
                id = "sess-m3", sittingId = "sit-vag", day = "2026-02-07", dayOfWeek = 6, startHour = 0,
                startedAt = 10_920_000L, endedAt = 11_370_000L, activeSeconds = 450,
                itemKey = "s:m3", storyKey = "rs:vag", storyTitle = "Vagabond", isManga = true, pages = 30, finished = 1
            ),
            ReadingSessionEntity(
                id = "sess-last", sittingId = "sit-last", day = "2026-05-15", dayOfWeek = 5, startHour = 22,
                startedAt = 50_000_000L, endedAt = 50_300_000L, activeSeconds = 300,
                itemKey = "s:m2", storyKey = "rs:vag", storyTitle = "Vagabond", isManga = true, pages = 15
            )
        )

        val highlights = listOf(
            EpubHighlightEntity(
                id = "h1", bookKey = "c:b1", spineIndex = 1, blockIndex = 2, startOffset = 0, endOffset = 40,
                selectedText = "I must not fear. Fear is the mind-killer.",
                note = "Iconic litany", color = "teal", createdAt = 1_500L, updatedAt = 1_500L
            ),
            EpubHighlightEntity(
                id = "h2", bookKey = "c:b1", spineIndex = 2, blockIndex = 5, startOffset = 0, endOffset = 20,
                selectedText = "The spice must flow.",
                note = null, color = "teal", createdAt = 1_600L, updatedAt = 1_600L
            ),
            EpubHighlightEntity(
                id = "h3", bookKey = "c:b1", spineIndex = 3, blockIndex = 1, startOffset = 0, endOffset = 20,
                selectedText = "Plans within plans.",
                note = null, color = "amber", createdAt = 1_700L, updatedAt = 1_700L
            )
        )

        val meta = mapOf(
            "rs:vag" to TitleMetadataModel(
                key = "rs:vag",
                category = ContentCategory.MANGA,
                genres = listOf("Seinen", "Historical")
            )
        )

        val recap = ReadingStatsBuilder.buildYear(
            year = 2026,
            yearLog = yearLog,
            allActiveDays = emptyList(),
            today = LocalDate.of(2026, 6, 1),
            series = emptyList(),
            chapters = listOf(novel, slowNovel),
            serverItems = mangaItems,
            hourlyActivity = hourly,
            sessions = sessions,
            yearHighlights = highlights,
            titleMetadata = meta
        )

        // Time of day & persona
        assertEquals(23, recap.peakHour)
        assertEquals(ReaderPersona.NIGHT_OWL, recap.readerPersona)
        assertEquals(100, recap.hourlyPages[23])
        assertEquals(90, recap.hourlyPages[0])

        // Day of week & weekend share (Sat=40+90=130, Sun=60+25=85, Tue=10, Fri=15 -> 215/240)
        assertEquals(DayOfWeek.SATURDAY, recap.peakWeekday)
        assertEquals(215f / 240f, recap.weekendShare, 0.001f)

        // Sessions & binges
        assertEquals(3_600, recap.longestSittingSeconds)
        assertEquals("Dune", recap.longestSittingStory)
        assertEquals(3, recap.mostChaptersInOneSitting)
        assertEquals(LocalDate.of(2026, 2, 7), recap.biggestBingeDay)
        assertEquals(90, recap.biggestBingeDayPages)

        // Reading pace (Manga: 115 pages in 1800s = 3.833 ppm; Books: 42500 words in 12600s = 202.38 wpm)
        assertEquals(115f * 60f / 1800f, recap.avgMangaPagesPerMinute!!, 0.01f)
        assertEquals(42_500f * 60f / 12_600f, recap.avgBookWordsPerMinute!!, 0.05f)
        assertEquals("Vagabond", recap.fastestBingeStory?.title)
        assertEquals("The Name of the Wind", recap.slowestSavoredStory?.title)

        // Category, genre & author mix
        assertEquals(125, recap.categoryBreakdown["book"])
        assertEquals(115, recap.categoryBreakdown["manga"])
        assertEquals("Historical" to 115, recap.topGenres[0])
        assertEquals("Seinen" to 115, recap.topGenres[1])
        assertEquals("Takehiko Inoue", recap.topAuthors.first().first)

        // Series loyalty, comeback, marathon, paused, finish pace
        assertEquals(1, recap.seriesStarted)
        assertEquals(2, recap.seriesFinished) // Vagabond (3/3 done) + Dune (standalone finished)
        assertEquals("Vagabond" to 3, recap.mostFaithfulSeries)
        assertEquals("Vagabond" to 66, recap.comebackStory) // Mar 10 -> May 15 = 66 days
        assertEquals("Dune" to 2, recap.fastestFinishedBook)
        assertEquals(2, recap.marathonStoriesCount) // Dune (60 pages/day) + Vagabond (90 pages/day)
        assertEquals(1, recap.pausedStoriesCount) // The Name of the Wind

        // Highlights & quotes
        assertEquals("Dune", recap.mostHighlightedStory?.title)
        assertEquals("teal", recap.favoriteHighlightColor)
        assertEquals("I must not fear. Fear is the mind-killer.", recap.sampleFavoriteQuote)

        // Bookmarks
        assertEquals(3, recap.totalBookmarksAdded)
        assertEquals(3, recap.totalBookmarkJumps)
        assertEquals("Dune" to 3, recap.mostBookmarkedStory)

        // Comfort, foldable & zoom habits
        assertEquals(130, recap.nightLightPages)
        assertEquals(120, recap.unfoldedSpreadPages)
        assertEquals(120, recap.singlePagePages)
        assertEquals("dark", recap.favoriteTheme) // dark: 115, sepia: 100, light: 25
        assertEquals(10, recap.totalZoomUses)

        // First & last read
        assertEquals("Dune", recap.firstReadOfYear)
        assertEquals(LocalDate.of(2026, 1, 3), recap.firstReadDate)
        assertEquals("Vagabond", recap.lastReadOfYear)
        assertEquals(LocalDate.of(2026, 5, 15), recap.lastReadDate)

        // Offline reading & fun equivalents
        assertEquals(20, recap.offlinePages)
        assertEquals(7_000, recap.offlineWords)
        assertEquals(42_500f / 455_125f, recap.lotrTrilogyEquivalents, 0.0001f)
        assertEquals(115f / 192f, recap.mangaTankobonEquivalents, 0.001f)
        assertEquals(240f * 0.0085f, recap.estimatedStackCm, 0.001f)

        // Verify hidden-only rows (bookmarks/zoom without pages) never leak into visible MonthStats.
        val bookmarkOnlyRow = ReadingLogEntity(
            day = "2026-06-05", itemKey = "c:b1", pages = 0, words = 0, finished = 0,
            bookmarksAdded = 2, zoomUses = 4, activeSeconds = 45
        )
        val june = ReadingStatsBuilder.build(
            YearMonth.of(2026, 6), listOf(bookmarkOnlyRow), emptyList(), listOf(novel), emptyList()
        )
        assertEquals(0, june.daysRead)
        assertEquals(0, june.pages)
    }
}
