package com.paper.reader

import com.paper.reader.core.database.ReadingLogEntity
import com.paper.reader.core.database.ReadingRecordEntity
import com.paper.reader.core.database.ReadingSessionEntity
import com.paper.reader.core.database.ReadingUndisturbedSessionEntity
import com.paper.reader.core.domain.AllStatsCatalog
import com.paper.reader.core.domain.DayStats
import com.paper.reader.core.domain.LibraryTotals
import com.paper.reader.core.domain.MonthlyDeck
import com.paper.reader.core.domain.PeriodRecord
import com.paper.reader.core.domain.PersonalRecords
import com.paper.reader.core.domain.ReaderPersona
import com.paper.reader.core.domain.ReadingStatsBuilder
import com.paper.reader.core.domain.RecapCardKind
import com.paper.reader.core.domain.RecordKind
import com.paper.reader.core.domain.RecordValue
import com.paper.reader.core.domain.RollingWindowRecorder
import com.paper.reader.core.domain.StoryDay
import com.paper.reader.core.domain.StoryYearSummary
import com.paper.reader.core.domain.YearlyRecap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

class RecapTests {

    // --- Personal records -----------------------------------------------------------------------

    @Test
    fun speedIsMeasuredOverTheTimeReadingTookNotWhenThePageTurned() {
        val r = RollingWindowRecorder()
        // One minute of reading, 300 words in it.
        assertEquals(300, r.add(60_000, 60, 300, 1, countPages = false).wordsInAMinute)
        // A slow page: 600 words over three minutes is 200 a minute, not 600.
        val slow = RollingWindowRecorder()
        assertEquals(200, slow.add(180_000, 180, 600, 1, countPages = false).wordsInAMinute)
    }

    @Test
    fun tooLittleReadingUntimedStepsAndGlitchesSetNoRecord() {
        val r = RollingWindowRecorder()
        // 20 seconds of reading isn't a minute's record.
        assertNull(r.add(20_000, 20, 200, 1, countPages = false).wordsInAMinute)
        // A step with no measured time can't be timed.
        assertNull(RollingWindowRecorder().add(60_000, 0, 500, 1, countPages = false).wordsInAMinute)
        // 3,000 words in a minute is skimming or a glitch.
        assertNull(RollingWindowRecorder().add(60_000, 60, 3_000, 1, countPages = false).wordsInAMinute)
        // Pages only count for comics.
        assertNull(RollingWindowRecorder().add(60_000, 60, 300, 5, countPages = false).pagesInAMinute)
        assertEquals(5, RollingWindowRecorder().add(60_000, 60, 0, 5, countPages = true).pagesInAMinute)
    }

    @Test
    fun anHourRecordNeedsTenMinutesOfReading() {
        val r = RollingWindowRecorder()
        var now = 0L
        var last: RollingWindowRecorder.Windows? = null
        // Nine one-minute pages: not yet an hour's record; the tenth makes one.
        repeat(9) { now += 60_000; last = r.add(now, 60, 250, 1, countPages = false) }
        assertNull(last!!.wordsInAnHour)
        now += 60_000
        assertEquals(2_500, r.add(now, 60, 250, 1, countPages = false).wordsInAnHour)
    }

    @Test
    fun recordsFromTheLogSittingsAndFocusSessions() {
        val log = listOf(
            ReadingLogEntity("2026-11-01", "c:a", pages = 5, storyKey = "rs:a"),
            ReadingLogEntity("2026-11-01", "c:b", pages = 5, storyKey = "rs:b"),
            ReadingLogEntity("2026-11-02", "c:a", pages = 5, storyKey = "rs:a"),
            ReadingLogEntity("2026-11-03", "c:a", pages = 5, storyKey = "rs:a"),
            ReadingLogEntity("2026-11-05", "c:a", pages = 5, storyKey = "rs:a")
        )
        val utc = ZoneOffset.UTC
        fun at(day: String, h: Int, m: Int) = LocalDate.parse(day).atTime(h, m).toInstant(utc).toEpochMilli()
        val sessions = listOf(
            ReadingSessionEntity("s1", "x", "2026-11-01", 6, 6, at("2026-11-01", 6, 5), at("2026-11-01", 23, 40), activeSeconds = 600, itemKey = "c:a", storyTitle = "A", pages = 3)
        )
        val focus = listOf(
            ReadingUndisturbedSessionEntity("u1", "2026-11-02", "rs:a", "A", startedAt = 0, endedAt = 0, durationSeconds = 1_500, chaptersCompleted = 3)
        )
        val bests = PersonalRecords.dailyBests(
            listOf(ReadingRecordEntity("2026-11-03", RecordKind.WORDS_IN_A_MINUTE.name, 310, storyTitle = "A")),
            log, sessions, focus, utc
        )
        fun best(kind: RecordKind) = bests.filter { it.kind == kind }.maxByOrNull { it.value }
        assertEquals(310, best(RecordKind.WORDS_IN_A_MINUTE)!!.value)
        assertEquals(2, best(RecordKind.MOST_TITLES_IN_A_DAY)!!.value)
        assertEquals(3, best(RecordKind.LONGEST_STREAK)!!.value)
        assertEquals(25, best(RecordKind.LONGEST_UNDISTURBED_MINUTES)!!.value)
        assertEquals(3, best(RecordKind.CHAPTERS_IN_A_SITTING)!!.value)
        assertEquals("6:05 AM", RecordKind.EARLIEST_READ.display(best(RecordKind.EARLIEST_READ)!!.value))
        assertEquals("11:40 PM", RecordKind.LATEST_READ.display(best(RecordKind.LATEST_READ)!!.value))
        // Past midnight is later than the evening before it.
        assertTrue(RecordKind.lateScore(60)!! > RecordKind.lateScore(23 * 60)!!)
        assertEquals("1:00 AM", RecordKind.LATEST_READ.display(RecordKind.lateScore(60)!!))
    }

    @Test
    fun aRecordIsNewOnlyWhenItBeatsEveryEarlierDay() {
        val k = RecordKind.WORDS_IN_A_MINUTE
        val bests = listOf(
            RecordValue(k, 250, LocalDate.of(2026, 10, 3)),
            RecordValue(k, 300, LocalDate.of(2026, 11, 8)),
            RecordValue(k, 280, LocalDate.of(2026, 11, 20))
        )
        val nov = PersonalRecords.forPeriod(bests, LocalDate.of(2026, 11, 1)..LocalDate.of(2026, 11, 30))[k]!!
        assertEquals(300, nov.best.value)
        assertTrue(nov.isNew)
        val oct = PersonalRecords.forPeriod(bests, LocalDate.of(2026, 10, 1)..LocalDate.of(2026, 10, 31))[k]!!
        // A first ever value has nothing to beat.
        assertFalse(oct.isNew)
    }

    // --- Monthly deck ---------------------------------------------------------------------------

    private fun story(title: String, pages: Int, words: Int = 0, manga: Boolean = true) = StoryYearSummary(
        storyKey = "rs:$title", title = title, isManga = manga, cover = null, pages = pages, words = words,
        finished = 0, daysRead = 3, rereadPages = 0, rereadWords = 0, rereadFinished = 0, itemsCount = 1, progress = null
    )

    private fun recap(
        top: List<StoryYearSummary> = listOf(story("Berserk", 400)),
        fastest: Pair<String, Int>? = "Chapter 12" to 252,
        focus: Int = 0,
        persona: ReaderPersona? = null
    ) = YearlyRecap(
        year = 2026, pages = 400, words = 0, daysRead = 5, titlesRead = top.size, finished = 0,
        longestStreak = null, allTimeLongestStreak = null, currentStreak = 0, months = emptyList(),
        topStories = top, rereads = emptyList(), totalRereadPages = 0, totalRereadWords = 0, totalRereadFinished = 0,
        peakMonth = null, fastestCompletedChapter = fastest, longestUndisturbedSessionSeconds = focus, readerPersona = persona
    )

    private val day = DayStats(
        LocalDate.of(2026, 11, 12),
        listOf(StoryDay("rs:Berserk", "Berserk", true, null, 120, 0, 2, listOf("Ch 1"), null))
    )

    @Test
    fun theFourCardsAreFavoriteBiggestDayRecordAndFastestChapter() {
        val records = mapOf(
            RecordKind.PAGES_IN_A_MINUTE to PeriodRecord(
                RecordValue(RecordKind.PAGES_IN_A_MINUTE, 9, LocalDate.of(2026, 11, 3), "Berserk"),
                RecordValue(RecordKind.PAGES_IN_A_MINUTE, 7, LocalDate.of(2026, 9, 1))
            )
        )
        val cards = MonthlyDeck.build(recap(), listOf(day), records)
        assertEquals(
            listOf(RecapCardKind.FAVORITE_STORY, RecapCardKind.BIGGEST_DAY, RecapCardKind.NEW_RECORD, RecapCardKind.FASTEST_CHAPTER),
            cards.map { it.kind }
        )
        assertEquals(listOf("I", "II", "III", "IV"), cards.map { it.numeral })
        assertEquals("Berserk", cards[0].headline)
        assertEquals("Thursday, November 12", cards[1].headline)
        assertEquals("9 pages", cards[2].headline)
        assertTrue(cards[2].detail, cards[2].detail.contains("beating 7 pages"))
        assertEquals("Read in 4 min 12 s", cards[3].detail)
    }

    @Test
    fun missingCardsGiveWayToTheNextAndAnOldRecordIsTheMonthsBest() {
        val notNew = mapOf(
            RecordKind.WORDS_IN_A_MINUTE to PeriodRecord(
                RecordValue(RecordKind.WORDS_IN_A_MINUTE, 220, LocalDate.of(2026, 11, 3)),
                RecordValue(RecordKind.WORDS_IN_A_MINUTE, 300, LocalDate.of(2026, 9, 1))
            )
        )
        val cards = MonthlyDeck.build(recap(fastest = null, focus = 1_800, persona = ReaderPersona.NIGHT_OWL), listOf(day), notNew)
        assertEquals(
            listOf(RecapCardKind.FAVORITE_STORY, RecapCardKind.BIGGEST_DAY, RecapCardKind.BEST_EFFORT, RecapCardKind.LONGEST_FOCUS),
            cards.map { it.kind }
        )
        assertEquals("YOUR BEST", cards[2].label)
        assertTrue(MonthlyDeck.build(recap(top = emptyList()).copy(daysRead = 0), emptyList(), emptyMap()).isEmpty())
    }

    // --- All Stats ------------------------------------------------------------------------------

    @Test
    fun allStatsHasACardForEveryStatPaperKeeps() {
        val sections = AllStatsCatalog.build(recap(), emptyMap(), LibraryTotals())
        val shown = sections.flatMap { s -> s.cards.flatMap { it.sources } }.toSet()
        val fields = YearlyRecap::class.java.declaredFields
            .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .map { it.name }
        val computed = listOf("novelEquivalents", "mangaTankobonEquivalents", "lotrTrilogyEquivalents", "harryPotterSeriesEquivalents", "estimatedStackCm")
        val missing = (fields + computed).filter { it !in shown }
        assertTrue("No card for: $missing", missing.isEmpty())
        val missingRecords = RecordKind.entries.filter { "record:${it.name}" !in shown }
        assertTrue("No card for records: $missingRecords", missingRecords.isEmpty())
        // Nothing shows blank: a stat without data says so.
        assertTrue(sections.all { s -> s.cards.all { it.value.isNotBlank() } })
    }

    // --- Month recap ----------------------------------------------------------------------------

    @Test
    fun aMonthsRecapOnlyCountsThatMonth() {
        val log = listOf(
            ReadingLogEntity("2026-10-30", "c:x", pages = 50, storyKey = "rc:x", storyTitle = "X", itemTitle = "X"),
            ReadingLogEntity("2026-11-02", "c:x", pages = 20, storyKey = "rc:x", storyTitle = "X", itemTitle = "X"),
            ReadingLogEntity("2026-11-03", "c:x", pages = 30, storyKey = "rc:x", storyTitle = "X", itemTitle = "X")
        )
        val recap = ReadingStatsBuilder.buildMonth(
            YearMonth.of(2026, 11), log, emptyList(), LocalDate.of(2026, 12, 14), emptyList(), emptyList(), emptyList()
        )
        assertEquals(50, recap.pages)
        assertEquals(2, recap.daysRead)
        assertEquals(listOf(YearMonth.of(2026, 11)), recap.months.map { it.month })
        assertEquals(2, recap.longestStreak!!.days)
    }
}
