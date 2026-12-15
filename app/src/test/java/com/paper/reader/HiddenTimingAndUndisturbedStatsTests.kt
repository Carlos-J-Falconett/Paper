package com.paper.reader

import com.paper.reader.core.database.ReadingChapterTimingDao
import com.paper.reader.core.database.ReadingChapterTimingEntity
import com.paper.reader.core.database.ReadingLogDao
import com.paper.reader.core.database.ReadingLogEntity
import com.paper.reader.core.database.ReadingUndisturbedSessionDao
import com.paper.reader.core.database.ReadingUndisturbedSessionEntity
import com.paper.reader.core.domain.ReadingDelta
import com.paper.reader.core.domain.ReadingLogMeta
import com.paper.reader.core.domain.ReadingLogRepository
import com.paper.reader.core.domain.ReadingStatsBuilder
import com.paper.reader.core.domain.ReadingTracker
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.MediaType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class HiddenTimingAndUndisturbedStatsTests {

    @Test
    fun readingTracker_measuresPageDwellEpubChapterTransitionsAndExcludesBackgroundTime() {
        var nowMs = 1_000_000L
        val deltas = mutableListOf<ReadingDelta>()
        val tracker = ReadingTracker(onRead = { deltas += it }, clock = { nowMs })

        // Open EPUB Chapter 0, page 0
        tracker.onPage(index = 0, count = 0, chapterIndex = 0, chapterTitle = "Prologue")
        assertTrue(deltas.isEmpty())

        // Read page 0 for 12.5s, zoom mid-page at 5s (touchActivity preserves foreground dwell!)
        nowMs += 5_000L
        tracker.touchActivity()
        nowMs += 7_500L
        tracker.onPage(
            index = 1,
            count = 0,
            words = 250,
            chapterIndex = 0,
            chapterTitle = "Prologue"
        )
        assertEquals(1, deltas.size)
        assertEquals(12_500L, deltas[0].pageDwellMs)
        assertEquals(1, deltas[0].timedPages)
        assertEquals(0, deltas[0].chapterIndex)
        assertEquals("Prologue", deltas[0].chapterTitle)
        assertFalse(deltas[0].chapterCompleted)
        assertFalse(deltas[0].brokeUndisturbed)

        // Read page 1 of Prologue for 15s, then cross into Chapter 1!
        nowMs += 15_000L
        tracker.onPage(
            index = 2,
            count = 0,
            words = 220,
            chapterIndex = 0,
            chapterTitle = "Prologue",
            chapterCompleted = true,
            nextChapterIndex = 1,
            nextChapterTitle = "Chapter 1"
        )
        assertEquals(2, deltas.size)
        assertEquals(15_000L, deltas[1].pageDwellMs)
        assertEquals(0, deltas[1].chapterIndex)
        assertEquals("Prologue", deltas[1].chapterTitle)
        assertTrue("Crossing into Chapter 1 completes Prologue", deltas[1].chapterCompleted)

        // Read page 0 of Chapter 1 for 10s, then lock phone (ON_PAUSE).
        nowMs += 10_000L
        tracker.onPaused()
        assertEquals(3, deltas.size)
        assertEquals(1, deltas[2].chapterIndex)
        assertEquals("Chapter 1", deltas[2].chapterTitle)
        assertEquals(10_000L, deltas[2].pageDwellMs)
        assertEquals(1, deltas[2].timedPages)
        assertEquals(ReadingLogRepository.END_REASON_BACKGROUNDED, deltas[2].endUndisturbedReason)

        // Phone stays locked for 2 full minutes, then resumes (ON_RESUME).
        nowMs += 120_000L
        tracker.onResumed()

        // Read for 8s after unlocking, then turn page -> ONLY 8s credited, zero lock-screen inflation!
        nowMs += 8_000L
        tracker.onPage(
            index = 3,
            count = 0,
            words = 240,
            chapterIndex = 1,
            chapterTitle = "Chapter 1"
        )
        assertEquals(4, deltas.size)
        assertEquals(8, deltas[3].activeSeconds)
        assertEquals(8_000L, deltas[3].pageDwellMs)
        assertEquals(1, deltas[3].timedPages)
        assertFalse(deltas[3].brokeUndisturbed)

        // Leave screen untouched for 4 minutes (> 3-min undisturbed limit) then turn page:
        // marks brokeUndisturbed = true and excludes the walk-away gap from clean page dwell!
        nowMs += 240_000L
        tracker.onPage(
            index = 4,
            count = 0,
            words = 240,
            chapterIndex = 1,
            chapterTitle = "Chapter 1"
        )
        assertEquals(5, deltas.size)
        assertTrue(deltas[4].brokeUndisturbed)
        assertEquals(0L, deltas[4].pageDwellMs)
        assertEquals(0, deltas[4].timedPages)
    }

    @Test
    fun readingLogRepository_tracksContinuousUndisturbedSessionsAcrossChaptersAndSplitsOnInterruptions() = runTest {
        val logDao = FakeReadingLogDao()
        val timingDao = FakeChapterTimingDao()
        val undisturbedDao = FakeUndisturbedSessionDao()
        val repo = ReadingLogRepository(
            dao = logDao,
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
            chapterTimingDao = timingDao,
            undisturbedSessionDao = undisturbedDao,
            zone = { ZoneOffset.UTC }
        )

        val opMeta1 = ReadingLogMeta("rs:op", "One Piece", "Chapter 1", isManga = true)
        val opMeta2 = ReadingLogMeta("rs:op", "One Piece", "Chapter 2", isManga = true)
        val duneMeta = ReadingLogMeta("rc:dune", "Dune", "Dune", isManga = false)

        val baseMs = LocalDate.of(2026, 6, 10).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() + 36_000_000L

        // 1. Read One Piece Ch 1 (20 pages, 100s, completed)
        repo.record(
            itemKey = "s:op1",
            delta = ReadingDelta(
                pages = 20, words = 0, finished = 1, activeSeconds = 100,
                timedPages = 20, pageDwellMs = 100_000L, chapterIndex = 0, chapterTitle = "Chapter 1",
                chapterCompleted = true
            ),
            meta = opMeta1,
            now = baseMs
        )
        // 2. Seamlessly continue to One Piece Ch 2 (20 pages, 120s, completed) 10s later -> SAME undisturbed session!
        repo.record(
            itemKey = "s:op2",
            delta = ReadingDelta(
                pages = 20, words = 0, finished = 1, activeSeconds = 120,
                timedPages = 20, pageDwellMs = 120_000L, chapterIndex = 0, chapterTitle = "Chapter 2",
                chapterCompleted = true
            ),
            meta = opMeta2,
            now = baseMs + 130_000L
        )
        // 3. Switch to Dune -> closes One Piece session ("story_switched") & starts Dune's session!
        repo.record(
            itemKey = "c:dune",
            delta = ReadingDelta(
                pages = 15, words = 4_500, finished = 0, activeSeconds = 600,
                timedPages = 15, pageDwellMs = 600_000L, chapterIndex = 0, chapterTitle = "Chapter 1",
                chapterCompleted = true
            ),
            meta = duneMeta,
            now = baseMs + 200_000L
        )
        // 4. App backgrounded after 30s trailing dwell on Dune Chapter 2 -> closes Dune session ("app_backgrounded")!
        repo.record(
            itemKey = "c:dune",
            delta = ReadingDelta(
                pages = 0, words = 0, finished = 0, activeSeconds = 30,
                timedPages = 1, pageDwellMs = 30_000L, chapterIndex = 1, chapterTitle = "Chapter 2",
                endUndisturbedReason = ReadingLogRepository.END_REASON_BACKGROUNDED
            ),
            meta = duneMeta,
            now = baseMs + 230_000L
        )
        // 5. Return to Dune later -> creates a 2nd separate undisturbed session for Dune!
        repo.record(
            itemKey = "c:dune",
            delta = ReadingDelta(
                pages = 10, words = 3_000, finished = 1, activeSeconds = 360,
                timedPages = 10, pageDwellMs = 360_000L, chapterIndex = 1, chapterTitle = "Chapter 2",
                chapterCompleted = true, endUndisturbedReason = ReadingLogRepository.END_REASON_READER_CLOSED
            ),
            meta = duneMeta,
            now = baseMs + 300_000L
        )

        advanceUntilIdle()

        // Verify chapter timing rows: 2 manga chapters + 2 EPUB chapters of Dune!
        assertEquals(4, timingDao.rows.size)
        val op1Timing = timingDao.rows["s:op1" to 0]!!
        assertEquals(100, op1Timing.activeSeconds)
        assertEquals(100_000L, op1Timing.pageDwellMs)
        assertEquals(20, op1Timing.timedPages)
        assertTrue(op1Timing.completed)

        val duneCh2Timing = timingDao.rows["c:dune" to 1]!!
        assertEquals(390, duneCh2Timing.activeSeconds) // 30s flush + 360s resumed session
        assertEquals(390_000L, duneCh2Timing.pageDwellMs)
        assertEquals(11, duneCh2Timing.timedPages)
        assertTrue(duneCh2Timing.completed)

        // Verify undisturbed sessions per story:
        // - One Piece: 1 continuous session spanning 2 chapters (220s, 40 pages, 2 chapters completed, 2 items touched)
        // - Dune: 2 separate sessions (630s ended by app_backgrounded; 360s ended by reader_closed)
        assertEquals(3, undisturbedDao.rows.size)
        val opSessions = undisturbedDao.rows.values.filter { it.storyKey == "rs:op" }
        assertEquals(1, opSessions.size)
        assertEquals(220, opSessions[0].durationSeconds)
        assertEquals(40, opSessions[0].pages)
        assertEquals(2, opSessions[0].chaptersCompleted)
        assertEquals(2, opSessions[0].itemsTouched)
        assertEquals(ReadingLogRepository.END_REASON_STORY_SWITCHED, opSessions[0].endReason)

        val duneSessions = undisturbedDao.rows.values
            .filter { it.storyKey == "rc:dune" }
            .sortedBy { it.startedAt }
        assertEquals(2, duneSessions.size)
        assertEquals(630, duneSessions[0].durationSeconds)
        assertEquals(ReadingLogRepository.END_REASON_BACKGROUNDED, duneSessions[0].endReason)
        assertEquals(360, duneSessions[1].durationSeconds)
        assertEquals(ReadingLogRepository.END_REASON_READER_CLOSED, duneSessions[1].endReason)
    }

    @Test
    fun buildYear_aggregatesHiddenTimePerPageChapterBookAndPerStoryUndisturbedSessions() {
        val dune = ChapterModel(
            id = "dune", title = "Dune", sortOrder = 0, kind = ChapterKind.EPUB,
            fileNames = emptyList(), lastPosition = 99, pageCount = 100,
            lastOpenedEpochMillis = 9_000L, addedAtEpochMillis = 0L, mediaType = MediaType.BOOK
        )
        val hobbit = ChapterModel(
            id = "hobbit", title = "The Hobbit", sortOrder = 0, kind = ChapterKind.EPUB,
            fileNames = emptyList(), lastPosition = 49, pageCount = 50,
            lastOpenedEpochMillis = 12_000L, addedAtEpochMillis = 0L, mediaType = MediaType.BOOK
        )
        val yearLog = listOf(
            ReadingLogEntity(
                day = "2026-04-01", itemKey = "c:dune", pages = 30, words = 9_000, finished = 1,
                updatedAt = 100L, storyKey = "rc:dune", storyTitle = "Dune", itemTitle = "Dune",
                isManga = false, activeSeconds = 1_200
            ),
            ReadingLogEntity(
                day = "2026-04-02", itemKey = "c:hobbit", pages = 20, words = 6_000, finished = 1,
                updatedAt = 200L, storyKey = "rc:hobbit", storyTitle = "The Hobbit", itemTitle = "The Hobbit",
                isManga = false, activeSeconds = 600
            ),
            ReadingLogEntity(
                day = "2026-04-03", itemKey = "s:op1", pages = 20, words = 0, finished = 1,
                updatedAt = 300L, storyKey = "rs:op", storyTitle = "One Piece", itemTitle = "Chapter 1",
                isManga = true, activeSeconds = 100
            )
        )
        val chapterTimings = listOf(
            ReadingChapterTimingEntity(
                itemKey = "c:dune", chapterIndex = 0, storyKey = "rc:dune", storyTitle = "Dune",
                itemTitle = "Dune", chapterTitle = "Chapter 1", isManga = false,
                activeSeconds = 600, pages = 15, timedPages = 15, pageDwellMs = 600_000L,
                words = 4_500, completed = true, completions = 1, day = "2026-04-01"
            ),
            ReadingChapterTimingEntity(
                itemKey = "c:dune", chapterIndex = 1, storyKey = "rc:dune", storyTitle = "Dune",
                itemTitle = "Dune", chapterTitle = "Chapter 2", isManga = false,
                activeSeconds = 600, pages = 15, timedPages = 15, pageDwellMs = 600_000L,
                words = 4_500, completed = true, completions = 1, day = "2026-04-01"
            ),
            ReadingChapterTimingEntity(
                itemKey = "c:hobbit", chapterIndex = 0, storyKey = "rc:hobbit", storyTitle = "The Hobbit",
                itemTitle = "The Hobbit", chapterTitle = "An Unexpected Party", isManga = false,
                activeSeconds = 600, pages = 20, timedPages = 20, pageDwellMs = 600_000L,
                words = 6_000, completed = true, completions = 1, day = "2026-04-02"
            ),
            ReadingChapterTimingEntity(
                itemKey = "s:op1", chapterIndex = 0, storyKey = "rs:op", storyTitle = "One Piece",
                itemTitle = "Chapter 1", chapterTitle = "Chapter 1", isManga = true,
                activeSeconds = 100, pages = 20, timedPages = 20, pageDwellMs = 100_000L,
                words = 0, completed = true, completions = 1, day = "2026-04-03"
            )
        )
        val undisturbedSessions = listOf(
            ReadingUndisturbedSessionEntity(
                id = "u1", day = "2026-04-01", storyKey = "rc:dune", storyTitle = "Dune",
                isManga = false, startedAt = 1_000L, endedAt = 701_000L,
                durationSeconds = 700, pages = 18, words = 5_400, chaptersCompleted = 1, endReason = "app_backgrounded"
            ),
            ReadingUndisturbedSessionEntity(
                id = "u2", day = "2026-04-01", storyKey = "rc:dune", storyTitle = "Dune",
                isManga = false, startedAt = 900_000L, endedAt = 1_400_000L,
                durationSeconds = 500, pages = 12, words = 3_600, chaptersCompleted = 1, endReason = "reader_closed"
            ),
            ReadingUndisturbedSessionEntity(
                id = "u3", day = "2026-04-03", storyKey = "rs:op", storyTitle = "One Piece",
                isManga = true, startedAt = 2_000_000L, endedAt = 2_100_000L,
                durationSeconds = 100, pages = 20, words = 0, chaptersCompleted = 1, endReason = "reader_closed"
            )
        )

        val recap = ReadingStatsBuilder.buildYear(
            year = 2026,
            yearLog = yearLog,
            allActiveDays = emptyList(),
            today = LocalDate.of(2026, 6, 1),
            series = emptyList(),
            chapters = listOf(dune, hobbit),
            serverItems = emptyList(),
            chapterTimings = chapterTimings,
            undisturbedSessions = undisturbedSessions
        )

        // Time per page:
        // - Book pages: 1800s / 50 timed pages = 36s/page
        // - Manga pages: 100s / 20 timed pages = 5s/page
        // - Overall: 1900s / 70 timed pages = 27.14s/page
        assertEquals(36f, recap.avgSecondsPerBookPage!!, 0.01f)
        assertEquals(5f, recap.avgSecondsPerMangaPage!!, 0.01f)
        assertEquals(1900f / 70f, recap.avgSecondsPerPage!!, 0.01f)

        // Time per chapter:
        // - Book chapters: (600 + 600 + 600) / 3 = 600s
        // - Manga chapters: 100 / 1 = 100s
        // - Overall: 1900 / 4 = 475s
        assertEquals(600f, recap.avgSecondsPerBookChapter!!, 0.01f)
        assertEquals(100f, recap.avgSecondsPerMangaChapter!!, 0.01f)
        assertEquals(475f, recap.avgSecondsPerChapter!!, 0.01f)
        assertEquals("One Piece · Chapter 1" to 100, recap.fastestCompletedChapter)
        assertEquals(600, recap.slowestCompletedChapter!!.second)

        // Time per completed book: Dune (1200s) & The Hobbit (600s) -> avg 900s
        assertEquals(900f, recap.avgSecondsPerCompletedBook!!, 0.01f)
        assertEquals("The Hobbit" to 600, recap.fastestCompletedBookActiveSeconds)
        assertEquals("Dune" to 1200, recap.longestCompletedBookActiveSeconds)

        // Undisturbed sessions overall & per story
        assertEquals(3, recap.totalUndisturbedSessions)
        assertEquals(1_300, recap.totalUndisturbedSeconds)
        assertEquals(700, recap.longestUndisturbedSessionSeconds)
        assertEquals("Dune", recap.longestUndisturbedSessionStory)
        assertEquals(1_300f / 3f, recap.avgUndisturbedSessionSeconds!!, 0.01f)

        val duneFocus = recap.undisturbedByStory["rc:dune"]
        assertNotNull(duneFocus)
        assertEquals(2, duneFocus!!.sessionCount)
        assertEquals(1_200, duneFocus.totalSeconds)
        assertEquals(700, duneFocus.longestSeconds)
        assertEquals(600f, duneFocus.averageSeconds, 0.01f)

        val duneSummary = recap.topStories.first { it.storyKey == "rc:dune" }
        assertEquals(40f, duneSummary.avgSecondsPerPage!!, 0.01f) // 1200s / 30 pages
        assertEquals(600f, duneSummary.avgSecondsPerChapter!!, 0.01f)
        assertEquals(2, duneSummary.completedChaptersTimed)
        assertEquals(2, duneSummary.undisturbedSessionsCount)
        assertEquals(700, duneSummary.longestUndisturbedSeconds)
        assertEquals(600f, duneSummary.avgUndisturbedSeconds!!, 0.01f)

        // Visible monthly calendar stats stay untouched (zero leakage of hidden metrics).
        val april = ReadingStatsBuilder.build(
            YearMonth.of(2026, 4), yearLog, emptyList(), listOf(dune, hobbit), emptyList()
        )
        assertEquals(3, april.daysRead)
        assertEquals(70, april.pages)
    }

    // ---- Lightweight in-memory DAO fakes for deterministic unit tests ----

    private class FakeReadingLogDao : ReadingLogDao {
        val rows = LinkedHashMap<Pair<String, String>, ReadingLogEntity>()
        override fun observeRange(from: String, to: String): Flow<List<ReadingLogEntity>> = flowOf(rows.values.toList())
        override fun observeAll(): Flow<List<ReadingLogEntity>> = flowOf(rows.values.toList())
        override fun observeActiveDays(): Flow<List<String>> = flowOf(rows.keys.map { it.first }.distinct())
        override fun observeAvailableYears(): Flow<List<String>> = flowOf(rows.keys.map { it.first.take(4) }.distinct())
        override suspend fun hasBeenFinished(itemKeys: List<String>): Boolean =
            rows.values.any { it.itemKey in itemKeys && it.finished > 0 }

        override suspend fun addTo(
            day: String, itemKey: String, pages: Int, words: Int, finished: Int, start: Float, end: Float,
            rereadPages: Int, rereadWords: Int, rereadFinished: Int, highlightsAdded: Int, notesAdded: Int,
            storyKey: String?, storyTitle: String?, itemTitle: String?, isManga: Boolean, now: Long,
            author: String?, category: String?, genresJson: String?, activeSeconds: Int,
            bookmarksAdded: Int, bookmarkJumps: Int, zoomUses: Int, nightLightPages: Int,
            unfoldedSpreadPages: Int, singlePagePages: Int, offlinePages: Int, offlineWords: Int,
            lightThemePages: Int, sepiaThemePages: Int, darkThemePages: Int
        ): Int {
            val k = day to itemKey
            val existing = rows[k] ?: return 0
            rows[k] = existing.copy(
                pages = existing.pages + pages,
                words = existing.words + words,
                finished = existing.finished + finished,
                activeSeconds = existing.activeSeconds + activeSeconds,
                updatedAt = now
            )
            return 1
        }

        override suspend fun insert(row: ReadingLogEntity) {
            rows.putIfAbsent(row.day to row.itemKey, row)
        }
    }

    private class FakeChapterTimingDao : ReadingChapterTimingDao {
        val rows = LinkedHashMap<Pair<String, Int>, ReadingChapterTimingEntity>()
        override fun observeAll(): Flow<List<ReadingChapterTimingEntity>> = flowOf(rows.values.toList())
        override fun observeRange(from: String, to: String): Flow<List<ReadingChapterTimingEntity>> = flowOf(rows.values.toList())
        override fun observeForStory(storyKey: String): Flow<List<ReadingChapterTimingEntity>> =
            flowOf(rows.values.filter { it.storyKey == storyKey })
        override suspend fun getForItem(itemKey: String): List<ReadingChapterTimingEntity> =
            rows.values.filter { it.itemKey == itemKey }

        override suspend fun addTo(
            itemKey: String, chapterIndex: Int, storyKey: String?, storyTitle: String?, itemTitle: String?,
            chapterTitle: String?, isManga: Boolean, activeSeconds: Int, pages: Int, timedPages: Int,
            pageDwellMs: Long, words: Int, completed: Boolean, completionsDelta: Int, now: Long, day: String
        ): Int {
            val k = itemKey to chapterIndex
            val cur = rows[k] ?: return 0
            rows[k] = cur.copy(
                activeSeconds = cur.activeSeconds + activeSeconds,
                pages = cur.pages + pages,
                timedPages = cur.timedPages + timedPages,
                pageDwellMs = cur.pageDwellMs + pageDwellMs,
                words = cur.words + words,
                completed = cur.completed || completed,
                completions = cur.completions + completionsDelta,
                completedAt = if (completed) now else cur.completedAt,
                lastReadAt = maxOf(cur.lastReadAt, now),
                day = day
            )
            return 1
        }

        override suspend fun insert(row: ReadingChapterTimingEntity) {
            rows.putIfAbsent(row.itemKey to row.chapterIndex, row)
        }
    }

    private class FakeUndisturbedSessionDao : ReadingUndisturbedSessionDao {
        val rows = LinkedHashMap<String, ReadingUndisturbedSessionEntity>()
        override fun observeRange(from: String, to: String): Flow<List<ReadingUndisturbedSessionEntity>> = flowOf(rows.values.toList())
        override fun observeForStory(storyKey: String): Flow<List<ReadingUndisturbedSessionEntity>> =
            flowOf(rows.values.filter { it.storyKey == storyKey })
        override fun observeAll(): Flow<List<ReadingUndisturbedSessionEntity>> = flowOf(rows.values.toList())

        override suspend fun addTo(
            id: String, storyTitle: String?, now: Long, durationSeconds: Int, pages: Int, words: Int,
            chaptersCompleted: Int, itemsTouched: Int, endReason: String
        ): Int {
            val cur = rows[id] ?: return 0
            rows[id] = cur.copy(
                endedAt = maxOf(cur.endedAt, now),
                durationSeconds = cur.durationSeconds + durationSeconds,
                pages = cur.pages + pages,
                words = cur.words + words,
                chaptersCompleted = cur.chaptersCompleted + chaptersCompleted,
                itemsTouched = maxOf(cur.itemsTouched, itemsTouched),
                storyTitle = storyTitle ?: cur.storyTitle,
                endReason = endReason
            )
            return 1
        }

        override suspend fun markEnded(id: String, endReason: String, endedAt: Long) {
            val cur = rows[id] ?: return
            rows[id] = cur.copy(endReason = endReason, endedAt = maxOf(cur.endedAt, endedAt))
        }

        override suspend fun insert(row: ReadingUndisturbedSessionEntity) {
            rows.putIfAbsent(row.id, row)
        }
    }
}
