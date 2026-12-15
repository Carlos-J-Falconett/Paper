package com.paper.reader.core.domain

import kotlinx.coroutines.flow.combine
import com.paper.reader.core.database.ReadingRecordEntity
import com.paper.reader.core.database.ReadingRecordDao
import com.paper.reader.core.database.ReadingChapterTimingDao
import com.paper.reader.core.database.ReadingChapterTimingEntity
import com.paper.reader.core.database.ReadingHourlyDao
import com.paper.reader.core.database.ReadingHourlyEntity
import com.paper.reader.core.database.ReadingLogDao
import com.paper.reader.core.database.ReadingLogEntity
import com.paper.reader.core.database.ReadingSessionDao
import com.paper.reader.core.database.ReadingSessionEntity
import com.paper.reader.core.database.ReadingUndisturbedSessionDao
import com.paper.reader.core.database.ReadingUndisturbedSessionEntity
import com.paper.reader.core.database.encodeGenresJson
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ResolvedTitleMetadata
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

/**
 * Snapshot of the title/series being read so yearly recaps and streaks keep working even if a
 * book or server item is later deleted or renamed.
 */
data class ReadingLogMeta(
    val storyKey: String,
    val storyTitle: String,
    val itemTitle: String,
    val isManga: Boolean,
    val author: String? = null,
    val category: String? = null,
    val genres: List<String> = emptyList()
) {
    companion object {
        fun resolve(
            target: OpenTarget,
            chapter: ChapterModel?,
            serverItem: ServerItemModel?,
            series: List<SeriesModel>,
            metadata: ResolvedTitleMetadata? = null
        ): ReadingLogMeta? {
            val author = serverItem?.author?.trim()?.takeIf { it.isNotEmpty() }
            val category = metadata?.category?.wireName
            val genres = metadata?.genres.orEmpty()
            return when (target) {
                is OpenTarget.LocalChapter -> {
                    val ch = chapter ?: return null
                    val manga = ch.isMangaLike || serverItem?.isMangaLike == true
                    when {
                        serverItem?.seriesId != null -> ReadingLogMeta(
                            storyKey = "rs:${serverItem.seriesId}",
                            storyTitle = serverItem.seriesName?.takeIf { it.isNotBlank() } ?: serverItem.title,
                            itemTitle = serverItem.title,
                            isManga = manga,
                            author = author,
                            category = category,
                            genres = genres
                        )
                        ch.seriesLocalId != null -> {
                            val s = series.firstOrNull { it.localId == ch.seriesLocalId }
                            if (s != null) {
                                ReadingLogMeta(
                                    storyKey = "rl:${s.localId}",
                                    storyTitle = s.title,
                                    itemTitle = ch.title,
                                    isManga = manga,
                                    author = author,
                                    category = category,
                                    genres = genres
                                )
                            } else {
                                ReadingLogMeta(
                                    storyKey = "rc:${ch.id}",
                                    storyTitle = serverItem?.title ?: ch.title,
                                    itemTitle = serverItem?.title ?: ch.title,
                                    isManga = manga,
                                    author = author,
                                    category = category,
                                    genres = genres
                                )
                            }
                        }
                        else -> ReadingLogMeta(
                            storyKey = "rc:${ch.id}",
                            storyTitle = serverItem?.title ?: ch.title,
                            itemTitle = serverItem?.title ?: ch.title,
                            isManga = manga,
                            author = author,
                            category = category,
                            genres = genres
                        )
                    }
                }
                is OpenTarget.StreamPages, is OpenTarget.StreamEpub -> {
                    val si = serverItem ?: return null
                    when {
                        si.seriesId != null -> ReadingLogMeta(
                            storyKey = "rs:${si.seriesId}",
                            storyTitle = si.seriesName?.takeIf { it.isNotBlank() } ?: si.title,
                            itemTitle = si.title,
                            isManga = si.isMangaLike,
                            author = author,
                            category = category,
                            genres = genres
                        )
                        else -> ReadingLogMeta(
                            storyKey = "ri:${si.id}",
                            storyTitle = si.title,
                            itemTitle = si.title,
                            isManga = si.isMangaLike,
                            author = author,
                            category = category,
                            genres = genres
                        )
                    }
                }
                else -> null
            }
        }
    }
}

/**
 * Snapshot of reader comfort, foldable posture, and network state at the moment pages are read.
 * Stored strictly as hidden stats for Yearly Recaps.
 */
data class ReadingContext(
    val nightLightActive: Boolean = false,
    /** Resolved palette id: `"light"`, `"sepia"`, or `"dark"`. */
    val resolvedThemeId: String = "light",
    val isUnfoldedSpread: Boolean = false,
    val isOffline: Boolean = false
)

/**
 * What one reader step adds to the day's log for one item. [startProgress] is how far through
 * the item the reader was before this step and [progress] where it is after (0..1, or -1 if the
 * reader can't tell); the day keeps the first start and the latest end.
 */
data class ReadingDelta(
    val pages: Int,
    val words: Int,
    val finished: Int,
    val startProgress: Float = -1f,
    val progress: Float = -1f,
    val rereadPages: Int = 0,
    val rereadWords: Int = 0,
    val rereadFinished: Int = 0,
    val highlightsAdded: Int = 0,
    val notesAdded: Int = 0,
    val activeSeconds: Int = 0,
    val bookmarksAdded: Int = 0,
    val bookmarkJumps: Int = 0,
    val zoomUses: Int = 0,
    val sessionId: String? = null,
    /** Number of forward pages with clean uninterrupted dwell duration (hidden pace stat). */
    val timedPages: Int = 0,
    /** Millisecond-accurate uninterrupted dwell time across [timedPages] (hidden pace stat). */
    val pageDwellMs: Long = 0L,
    /** Chapter index within [itemKey] (EPUB spine index, or 0 for single-chapter comics/PDF/text). */
    val chapterIndex: Int = 0,
    /** Optional chapter title snapshot (EPUB chapter title or manga chapter title). */
    val chapterTitle: String? = null,
    /** True when this step finished a chapter (either an EPUB chapter or a manga chapter). */
    val chapterCompleted: Boolean = false,
    /** True when the elapsed gap exceeded [ReadingTracker.MAX_UNDISTURBED_GAP_MS] before this step. */
    val brokeUndisturbed: Boolean = false,
    /** Non-null when this flush also closes the active undisturbed reading session. */
    val endUndisturbedReason: String? = null
) {
    val isEmpty: Boolean
        get() = pages == 0 && words == 0 && finished == 0 &&
            highlightsAdded == 0 && notesAdded == 0 &&
            activeSeconds == 0 && bookmarksAdded == 0 &&
            bookmarkJumps == 0 && zoomUses == 0 &&
            timedPages == 0 && pageDwellMs <= 0L &&
            !chapterCompleted && endUndisturbedReason == null
}

/** Stores what was read each day (see [ReadingLogEntity]) for the Reading calendar & Yearly Recap. */
class ReadingLogRepository(
    private val dao: ReadingLogDao,
    private val scope: CoroutineScope,
    private val hourlyDao: ReadingHourlyDao? = null,
    private val sessionDao: ReadingSessionDao? = null,
    private val chapterTimingDao: ReadingChapterTimingDao? = null,
    private val undisturbedSessionDao: ReadingUndisturbedSessionDao? = null,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val recordDao: ReadingRecordDao? = null
) {
    /** Reading speed over the last minute and hour, across books, for personal records. */
    private val speedWindows = RollingWindowRecorder()
    private val enqueueLock = Any()
    private var tailJob: Job? = null

    private var currentSittingId: String? = null
    private var lastSittingEventMs: Long = 0L

    private data class ActiveUndisturbed(
        val id: String,
        val day: String,
        val storyKey: String,
        val storyTitle: String,
        val isManga: Boolean,
        val startedAt: Long,
        var lastEventMs: Long,
        val itemKeys: MutableSet<String> = mutableSetOf()
    )

    private var activeUndisturbed: ActiveUndisturbed? = null

    private fun enqueueSerialized(block: suspend () -> Unit) {
        synchronized(enqueueLock) {
            val prev = tailJob
            tailJob = scope.launch {
                prev?.join()
                block()
            }
        }
    }

    fun record(
        itemKey: String,
        delta: ReadingDelta,
        meta: ReadingLogMeta? = null,
        context: ReadingContext? = null,
        now: Long = System.currentTimeMillis()
    ) {
        if (delta.isEmpty) return
        val zoned = Instant.ofEpochMilli(now).atZone(zone())
        val day = zoned.toLocalDate().toString()
        val hour = zoned.hour.coerceIn(0, 23)
        val dayOfWeek = zoned.dayOfWeek.value

        val cleanPages = delta.pages.coerceAtLeast(0)
        val cleanWords = delta.words.coerceAtLeast(0)
        val cleanActive = delta.activeSeconds.coerceAtLeast(0)
        val cleanTimedPages = delta.timedPages.coerceAtLeast(0)
        val cleanPageDwellMs = delta.pageDwellMs.coerceAtLeast(0L)
        val nightLightPages = if (context?.nightLightActive == true) cleanPages else 0
        val unfoldedPages = if (context?.isUnfoldedSpread == true) cleanPages else 0
        val singlePages = if (context != null && !context.isUnfoldedSpread) cleanPages else 0
        val offlinePages = if (context?.isOffline == true) cleanPages else 0
        val offlineWords = if (context?.isOffline == true) cleanWords else 0
        val lightPages = if (context?.resolvedThemeId == "light") cleanPages else 0
        val sepiaPages = if (context?.resolvedThemeId == "sepia") cleanPages else 0
        val darkPages = if (context?.resolvedThemeId == "dark") cleanPages else 0
        val genres = meta?.genres.orEmpty()
        val genresJson = encodeGenresJson(genres)
        val cleanAuthor = meta?.author?.trim()?.takeIf { it.isNotEmpty() }
        val cleanCategory = meta?.category?.trim()?.takeIf { it.isNotEmpty() }
        // Personal speed records: the day keeps its best minute and hour of reading.
        val speedRecords = if (recordDao != null && cleanActive > 0 && (cleanPages > 0 || cleanWords > 0)) {
            speedWindows.add(now, cleanActive, cleanWords, cleanPages, countPages = meta?.isManga == true).values()
        } else emptyMap()
        val hasLogActivity = cleanPages > 0 || cleanWords > 0 || delta.finished > 0 ||
            delta.highlightsAdded > 0 || delta.notesAdded > 0 || cleanActive > 0 ||
            delta.bookmarksAdded > 0 || delta.bookmarkJumps > 0 || delta.zoomUses > 0

        enqueueSerialized {
            speedRecords.forEach { (kind, value) ->
                recordDao?.keepBest(day, kind.name, value, meta?.storyKey, meta?.storyTitle, now)
            }
            if (hasLogActivity) {
                dao.record(
                    day = day,
                    itemKey = itemKey,
                    pages = delta.pages,
                    words = delta.words,
                    finished = delta.finished,
                    start = delta.startProgress,
                    end = delta.progress,
                    rereadPages = delta.rereadPages,
                    rereadWords = delta.rereadWords,
                    rereadFinished = delta.rereadFinished,
                    highlightsAdded = delta.highlightsAdded,
                    notesAdded = delta.notesAdded,
                    storyKey = meta?.storyKey,
                    storyTitle = meta?.storyTitle,
                    itemTitle = meta?.itemTitle,
                    isManga = meta?.isManga ?: false,
                    now = now,
                    author = cleanAuthor,
                    category = cleanCategory,
                    genresJson = genresJson,
                    activeSeconds = cleanActive,
                    bookmarksAdded = delta.bookmarksAdded,
                    bookmarkJumps = delta.bookmarkJumps,
                    zoomUses = delta.zoomUses,
                    nightLightPages = nightLightPages,
                    unfoldedSpreadPages = unfoldedPages,
                    singlePagePages = singlePages,
                    offlinePages = offlinePages,
                    offlineWords = offlineWords,
                    lightThemePages = lightPages,
                    sepiaThemePages = sepiaPages,
                    darkThemePages = darkPages
                )
            }

            val hasReadingActivity = cleanPages > 0 || cleanWords > 0 || delta.finished > 0 ||
                cleanActive > 0 || delta.chapterCompleted || cleanTimedPages > 0 || cleanPageDwellMs > 0L

            if (hasReadingActivity) {
                if (cleanPages > 0 || cleanWords > 0 || delta.finished > 0 || cleanActive > 0) {
                    hourlyDao?.record(
                        day = day,
                        hour = hour,
                        pages = cleanPages,
                        words = cleanWords,
                        activeSeconds = cleanActive,
                        now = now
                    )
                    if (sessionDao != null) {
                        val sittingId = if (currentSittingId != null &&
                            (now - lastSittingEventMs) in 0L..ReadingTracker.SESSION_IDLE_SPLIT_MS
                        ) {
                            currentSittingId!!
                        } else {
                            UUID.randomUUID().toString().also { currentSittingId = it }
                        }
                        lastSittingEventMs = now
                        val sessionId = delta.sessionId?.takeIf { it.isNotBlank() } ?: "$sittingId:$itemKey"
                        sessionDao.record(
                            id = sessionId,
                            sittingId = sittingId,
                            day = day,
                            dayOfWeek = dayOfWeek,
                            startHour = hour,
                            startedAt = now,
                            now = now,
                            activeSeconds = cleanActive,
                            itemKey = itemKey,
                            storyKey = meta?.storyKey,
                            storyTitle = meta?.storyTitle,
                            author = cleanAuthor,
                            category = cleanCategory,
                            genres = genres,
                            genresJson = genresJson,
                            isManga = meta?.isManga ?: false,
                            pages = cleanPages,
                            words = cleanWords,
                            finished = delta.finished,
                            nightLightPages = nightLightPages,
                            themeId = context?.resolvedThemeId,
                            unfoldedSpreadPages = unfoldedPages,
                            offlinePages = offlinePages
                        )
                    }
                }

                // Hidden per-chapter & per-page timing (EPUB chapters + manga chapters + full books)
                if (chapterTimingDao != null) {
                    val chIndex = delta.chapterIndex.coerceAtLeast(0)
                    val chTitle = delta.chapterTitle?.trim()?.takeIf { it.isNotEmpty() } ?: meta?.itemTitle
                    val chDone = delta.chapterCompleted || delta.finished > 0
                    chapterTimingDao.record(
                        itemKey = itemKey,
                        chapterIndex = chIndex,
                        storyKey = meta?.storyKey,
                        storyTitle = meta?.storyTitle,
                        itemTitle = meta?.itemTitle,
                        chapterTitle = chTitle,
                        isManga = meta?.isManga ?: false,
                        activeSeconds = cleanActive,
                        pages = cleanPages,
                        timedPages = cleanTimedPages,
                        pageDwellMs = cleanPageDwellMs,
                        words = cleanWords,
                        completed = chDone,
                        completionsDelta = if (chDone) 1 else 0,
                        now = now,
                        day = day
                    )
                }

                // Hidden undisturbed reading session per story
                if (undisturbedSessionDao != null) {
                    val storyKey = meta?.storyKey?.takeIf { it.isNotBlank() } ?: itemKey
                    val storyTitle = meta?.storyTitle?.takeIf { it.isNotBlank() } ?: meta?.itemTitle ?: itemKey
                    val isManga = meta?.isManga ?: false
                    val isClosingFlushOnly = delta.endUndisturbedReason != null &&
                        cleanPages == 0 && cleanWords == 0 && delta.finished == 0 && !delta.chapterCompleted

                    val cur = activeUndisturbed
                    var closingAfterIdle = false
                    if (cur != null) {
                        val idleBroken = delta.brokeUndisturbed ||
                            (now - cur.lastEventMs) > ReadingTracker.MAX_UNDISTURBED_GAP_MS ||
                            now < cur.lastEventMs
                        when {
                            cur.storyKey != storyKey -> {
                                undisturbedSessionDao.markEnded(cur.id, END_REASON_STORY_SWITCHED, cur.lastEventMs)
                                activeUndisturbed = null
                            }
                            idleBroken && isClosingFlushOnly -> {
                                undisturbedSessionDao.markEnded(cur.id, END_REASON_IDLE_GAP, cur.lastEventMs)
                                activeUndisturbed = null
                                closingAfterIdle = true
                            }
                            idleBroken -> {
                                undisturbedSessionDao.markEnded(cur.id, END_REASON_IDLE_GAP, cur.lastEventMs)
                                activeUndisturbed = null
                            }
                        }
                    }

                    val targetSession = activeUndisturbed ?: if (!isClosingFlushOnly && !closingAfterIdle) {
                        val startedAt = (now - (if (delta.brokeUndisturbed) 0L else cleanActive * 1_000L)).coerceAtLeast(0L)
                        ActiveUndisturbed(
                            id = UUID.randomUUID().toString(),
                            day = day,
                            storyKey = storyKey,
                            storyTitle = storyTitle,
                            isManga = isManga,
                            startedAt = startedAt,
                            lastEventMs = now
                        ).also { activeUndisturbed = it }
                    } else null

                    if (targetSession != null) {
                        targetSession.itemKeys.add(itemKey)
                        targetSession.lastEventMs = now
                        val chCompletions = if (delta.chapterCompleted || delta.finished > 0) {
                            maxOf(delta.finished, 1)
                        } else 0
                        val endReason = delta.endUndisturbedReason ?: END_REASON_ACTIVE
                        // Only credit uninterrupted seconds (never add capped idle-gap catch-up time).
                        val undisturbedSecs = if (delta.brokeUndisturbed) 0 else cleanActive
                        undisturbedSessionDao.record(
                            id = targetSession.id,
                            day = targetSession.day,
                            storyKey = targetSession.storyKey,
                            storyTitle = storyTitle,
                            isManga = targetSession.isManga,
                            startedAt = targetSession.startedAt,
                            now = now,
                            durationSeconds = undisturbedSecs,
                            pages = cleanPages,
                            words = cleanWords,
                            chaptersCompleted = chCompletions,
                            itemsTouched = targetSession.itemKeys.size,
                            endReason = endReason
                        )
                        if (delta.endUndisturbedReason != null) {
                            activeUndisturbed = null
                        }
                    }
                }
            } else if (delta.endUndisturbedReason != null && undisturbedSessionDao != null) {
                val cur = activeUndisturbed
                if (cur != null) {
                    undisturbedSessionDao.markEnded(cur.id, delta.endUndisturbedReason, maxOf(cur.lastEventMs, now))
                    activeUndisturbed = null
                }
            }
        }
    }

    /**
     * Marks an active in-reader interaction (e.g., zooming or adding a highlight/bookmark) so the
     * undisturbed session for [storyKey] stays alive without prematurely timing out.
     */
    fun touchUndisturbedActivity(storyKey: String?, now: Long = System.currentTimeMillis()) {
        if (storyKey.isNullOrBlank() || undisturbedSessionDao == null) return
        enqueueSerialized {
            val cur = activeUndisturbed ?: return@enqueueSerialized
            if (cur.storyKey == storyKey && (now - cur.lastEventMs) in 0L..ReadingTracker.MAX_UNDISTURBED_GAP_MS) {
                cur.lastEventMs = now
            }
        }
    }

    /** Explicitly ends any currently active undisturbed reading session with [reason]. */
    fun endUndisturbedSession(reason: String, now: Long = System.currentTimeMillis()) {
        if (undisturbedSessionDao == null) return
        enqueueSerialized {
            val cur = activeUndisturbed ?: return@enqueueSerialized
            undisturbedSessionDao.markEnded(cur.id, reason, maxOf(cur.lastEventMs, now))
            activeUndisturbed = null
        }
    }

    /** Silently records highlights & notes created on an EPUB for the Yearly Recap. */
    fun recordAnnotation(
        itemKey: String,
        highlights: Int,
        notes: Int,
        meta: ReadingLogMeta? = null,
        now: Long = System.currentTimeMillis()
    ) {
        if (highlights <= 0 && notes <= 0) return
        record(
            itemKey = itemKey,
            delta = ReadingDelta(
                pages = 0,
                words = 0,
                finished = 0,
                highlightsAdded = highlights.coerceAtLeast(0),
                notesAdded = notes.coerceAtLeast(0)
            ),
            meta = meta,
            now = now
        )
    }

    /** Silently records a newly added page bookmark for the Yearly Recap. */
    fun recordBookmarkAdded(
        itemKey: String,
        meta: ReadingLogMeta? = null,
        now: Long = System.currentTimeMillis()
    ) {
        record(
            itemKey = itemKey,
            delta = ReadingDelta(pages = 0, words = 0, finished = 0, bookmarksAdded = 1),
            meta = meta,
            now = now
        )
    }

    /** Silently records jumping back to a saved page bookmark for the Yearly Recap. */
    fun recordBookmarkJump(
        itemKey: String,
        meta: ReadingLogMeta? = null,
        now: Long = System.currentTimeMillis()
    ) {
        record(
            itemKey = itemKey,
            delta = ReadingDelta(pages = 0, words = 0, finished = 0, bookmarkJumps = 1),
            meta = meta,
            now = now
        )
    }

    /** Silently records a pinch, double-tap, or bubble-magnify zoom action for the Yearly Recap. */
    fun recordZoomUse(
        itemKey: String,
        meta: ReadingLogMeta? = null,
        now: Long = System.currentTimeMillis()
    ) {
        record(
            itemKey = itemKey,
            delta = ReadingDelta(pages = 0, words = 0, finished = 0, zoomUses = 1),
            meta = meta,
            now = now
        )
    }

    /** True if this item (or its downloaded/streamed counterpart) has already been finished before. */
    suspend fun hasBeenFinished(itemKeys: List<String>): Boolean {
        val clean = itemKeys.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return false
        return dao.hasBeenFinished(clean)
    }

    /** The log for one month (plus nothing else), newest writes included as they happen. */
    fun month(month: YearMonth): Flow<List<ReadingLogEntity>> =
        dao.observeRange(month.atDay(1).toString(), month.atEndOfMonth().toString())

    /** The log for one calendar year (`Jan 1..Dec 31`), live-updated. */
    fun year(year: Int): Flow<List<ReadingLogEntity>> =
        dao.observeRange("$year-01-01", "$year-12-31")

    /** Hidden hourly activity buckets for one calendar year. */
    fun yearHourly(year: Int): Flow<List<ReadingHourlyEntity>> =
        hourlyDao?.observeRange("$year-01-01", "$year-12-31") ?: flowOf(emptyList())

    /** Hidden reading session records for one calendar year. */
    fun yearSessions(year: Int): Flow<List<ReadingSessionEntity>> =
        sessionDao?.observeRange("$year-01-01", "$year-12-31") ?: flowOf(emptyList())

    /** Hidden per-chapter & per-page timing rows updated in one calendar year. */
    fun yearChapterTimings(year: Int): Flow<List<ReadingChapterTimingEntity>> =
        chapterTimingDao?.observeRange("$year-01-01", "$year-12-31") ?: flowOf(emptyList())

    /** All hidden per-chapter & per-page timing rows across all time. */
    fun allChapterTimings(): Flow<List<ReadingChapterTimingEntity>> =
        chapterTimingDao?.observeAll() ?: flowOf(emptyList())

    /** Hidden per-chapter & per-page timing rows for one story (`storyKey`). */
    fun chapterTimingsForStory(storyKey: String): Flow<List<ReadingChapterTimingEntity>> =
        chapterTimingDao?.observeForStory(storyKey) ?: flowOf(emptyList())

    /** Hidden undisturbed reading sessions for one calendar year. */
    fun yearUndisturbedSessions(year: Int): Flow<List<ReadingUndisturbedSessionEntity>> =
        undisturbedSessionDao?.observeRange("$year-01-01", "$year-12-31") ?: flowOf(emptyList())

    /** Hidden undisturbed reading sessions for one specific story (`storyKey`). */
    fun undisturbedSessionsForStory(storyKey: String): Flow<List<ReadingUndisturbedSessionEntity>> =
        undisturbedSessionDao?.observeForStory(storyKey) ?: flowOf(emptyList())

    /**
     * Everything the recaps read, over all time: the log, hourly buckets, sittings, chapter
     * timings, focus sessions and speed records. Small enough to slice by month or year in memory.
     */
    fun allSources(): Flow<RecapSources> {
        val from = "0000-01-01"
        val to = "9999-12-31"
        val core = combine(
            dao.observeRange(from, to),
            hourlyDao?.observeRange(from, to) ?: flowOf(emptyList()),
            sessionDao?.observeRange(from, to) ?: flowOf(emptyList())
        ) { log, hourly, sessions -> Triple(log, hourly, sessions) }
        return combine(
            core,
            chapterTimingDao?.observeAll() ?: flowOf(emptyList()),
            undisturbedSessionDao?.observeAll() ?: flowOf(emptyList()),
            recordDao?.observeRange(from, to) ?: flowOf(emptyList())
        ) { (log, hourly, sessions), timings, undisturbed, records ->
            RecapSources(log, hourly, sessions, timings, undisturbed, records)
        }
    }

    /** All distinct days on which reading was logged, ascending, for streaks. */
    fun activeDays(): Flow<List<LocalDate>> =
        dao.observeActiveDays().map { rows ->
            rows.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }
        }

    /** Years that have recorded reading, newest first. */
    fun availableYears(): Flow<List<Int>> =
        dao.observeAvailableYears().map { rows ->
            rows.mapNotNull { it.toIntOrNull() }
        }

    companion object {
        fun chapterKey(chapterId: String) = "c:$chapterId"
        fun serverKey(serverItemId: String) = "s:$serverItemId"

        const val END_REASON_ACTIVE = "active"
        const val END_REASON_READER_CLOSED = "reader_closed"
        const val END_REASON_BACKGROUNDED = "app_backgrounded"
        const val END_REASON_STORY_SWITCHED = "story_switched"
        const val END_REASON_IDLE_GAP = "idle_gap"
    }
}

/**
 * Turns what the reader shows into reading: forward page turns (a jump of more than [MAX_STEP]
 * pages is a skip, not reading), words of the book pages turned to, how far through the item the
 * reader got, reaching the end, detecting rereadings of already-finished items, and silently
 * tracking idle-capped active session time (never shown in the monthly UI; reserved for Yearly
 * Recaps). One tracker per opened item.
 */
class ReadingTracker(
    private val onRead: (ReadingDelta) -> Unit,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private var last: Int? = null
    private var lastProgress = -1f
    private var finished = false
    private var rereadMode = false
    private var previouslyCompletedInLibrary = false

    private var lastActivityMs: Long? = null
    private var pendingActiveMs: Long = 0L
    private var pendingPageDwellMs: Long = 0L
    private var sessionId: String = UUID.randomUUID().toString()
    private var hasRecordedReading = false
    private var currentChapterIndex: Int = 0
    private var currentChapterTitle: String? = null

    private data class DwellSample(
        val activeSeconds: Int,
        val pageDwellMs: Long,
        val brokeUndisturbed: Boolean
    )

    /**
     * Tells the tracker whether this item was already finished before this session opened.
     * - [previouslyFinished]: already has `finished > 0` in `reading_log`.
     * - [alreadyCompletedInLibrary]: saved library position was already ≥99% (e.g. finished before
     *   stats tracking started).
     * - [restarted]: the reader explicitly opened this completed item back at the beginning.
     */
    fun configure(
        previouslyFinished: Boolean,
        alreadyCompletedInLibrary: Boolean = false,
        restarted: Boolean = false
    ) {
        if (previouslyFinished || (alreadyCompletedInLibrary && restarted)) {
            rereadMode = true
        }
        if (alreadyCompletedInLibrary) {
            previouslyCompletedInLibrary = true
        }
    }

    private fun consumeActiveDwell(clearClockAfter: Boolean = false): DwellSample {
        val now = clock()
        val prev = lastActivityMs
        lastActivityMs = if (clearClockAfter) null else now
        if (prev == null) {
            val carriedMs = pendingPageDwellMs
            pendingPageDwellMs = 0L
            val wholeSecs = (pendingActiveMs / 1_000L).toInt()
            pendingActiveMs %= 1_000L
            return DwellSample(wholeSecs, carriedMs, brokeUndisturbed = false)
        }
        val gap = (now - prev).coerceAtLeast(0L)
        if (gap > SESSION_IDLE_SPLIT_MS) {
            // Long idle gap (e.g., screen left open): rotate session without inflating reading time.
            sessionId = UUID.randomUUID().toString()
            pendingActiveMs = 0L
            pendingPageDwellMs = 0L
            return DwellSample(0, 0L, brokeUndisturbed = true)
        }
        val brokeUndisturbed = gap > MAX_UNDISTURBED_GAP_MS
        pendingActiveMs += gap.coerceAtMost(MAX_PAGE_DWELL_MS)
        val wholeSeconds = (pendingActiveMs / 1_000L).toInt()
        pendingActiveMs %= 1_000L
        val dwellMs = if (brokeUndisturbed) {
            pendingPageDwellMs = 0L
            0L
        } else {
            val total = pendingPageDwellMs + gap
            pendingPageDwellMs = 0L
            total
        }
        return DwellSample(wholeSeconds, dwellMs, brokeUndisturbed = brokeUndisturbed)
    }

    /**
     * Records an active in-reader interaction (zoom, highlight, bookmark) so elapsed foreground
     * dwell time on the current page is preserved without falsely interrupting focus.
     */
    fun touchActivity() {
        val now = clock()
        val prev = lastActivityMs
        if (prev == null) {
            lastActivityMs = now
            return
        }
        val gap = (now - prev).coerceAtLeast(0L)
        if (gap in 0L..MAX_UNDISTURBED_GAP_MS) {
            pendingActiveMs = (pendingActiveMs + gap).coerceAtMost(MAX_PAGE_DWELL_MS)
            pendingPageDwellMs = (pendingPageDwellMs + gap).coerceAtMost(MAX_PAGE_DWELL_MS)
        } else {
            pendingActiveMs = 0L
            pendingPageDwellMs = 0L
        }
        lastActivityMs = now
    }

    /**
     * The reader now shows page [index] (any number that grows as the reader moves on: a page
     * index, or a running page count across a book's chapters) of [count] (0 if unknown), with
     * [words] words on it (0 if unknown), [progress] of the way through the item (0..1; -1 if
     * unknown, in which case it is worked out from [index] and [count] when [count] is known).
     *
     * For EPUBs where flipping from the end of chapter `c` enters chapter `c + 1`, pass
     * [chapterIndex] = `c`, [chapterCompleted] = `true`, and [nextChapterIndex] = `c + 1` so the
     * final page's dwell time and chapter completion are attributed accurately to chapter `c`.
     */
    fun onPage(
        index: Int,
        count: Int,
        words: Int = 0,
        progress: Float = -1f,
        chapterIndex: Int = 0,
        chapterTitle: String? = null,
        chapterCompleted: Boolean = false,
        nextChapterIndex: Int = chapterIndex,
        nextChapterTitle: String? = chapterTitle
    ) {
        val here = when {
            progress >= 0f -> progress.coerceIn(0f, 1f)
            count > 0 -> ((index + 1f) / count).coerceIn(0f, 1f)
            else -> -1f
        }
        val previous = last
        val before = lastProgress
        last = index
        lastProgress = here
        if (previous == null) {
            lastActivityMs = clock()
            currentChapterIndex = nextChapterIndex
            currentChapterTitle = nextChapterTitle
            // Opened an already-finished library item back in the first half -> rereading it.
            if (previouslyCompletedInLibrary && here in 0f..<0.5f) {
                rereadMode = true
            }
            return
        }
        // Jumping back near the start of an item already finished enters reread mode.
        if (!rereadMode && index < previous && here >= 0f) {
            val restartedFromLibrary = previouslyCompletedInLibrary && here < 0.5f
            val restartedSameSession = finished && here < 0.25f
            if (restartedFromLibrary || restartedSameSession) {
                rereadMode = true
                finished = false
            }
        }
        val step = index - previous
        if (step <= 0 || step > MAX_STEP) {
            // Going back or jumping doesn't log skipped pages, but keeps the interaction clock honest.
            lastActivityMs = clock()
            pendingPageDwellMs = 0L
            currentChapterIndex = nextChapterIndex
            currentChapterTitle = nextChapterTitle
            return
        }
        val dwell = consumeActiveDwell()
        val reachedEnd = count > 0 && index >= count - 1 && !finished
        if (reachedEnd) finished = true
        val cleanWords = words.coerceAtLeast(0)
        val fin = if (reachedEnd) 1 else 0
        val completedChapter = chapterCompleted || reachedEnd
        val measuredPages = if (dwell.pageDwellMs > 0L) step else 0
        currentChapterIndex = nextChapterIndex
        currentChapterTitle = nextChapterTitle
        hasRecordedReading = true
        onRead(
            ReadingDelta(
                pages = step,
                words = cleanWords,
                finished = fin,
                startProgress = before,
                progress = if (reachedEnd) 1f else here,
                rereadPages = if (rereadMode) step else 0,
                rereadWords = if (rereadMode) cleanWords else 0,
                rereadFinished = if (rereadMode) fin else 0,
                activeSeconds = dwell.activeSeconds,
                sessionId = sessionId,
                timedPages = measuredPages,
                pageDwellMs = dwell.pageDwellMs,
                chapterIndex = chapterIndex,
                chapterTitle = chapterTitle,
                chapterCompleted = completedChapter,
                brokeUndisturbed = dwell.brokeUndisturbed
            )
        )
    }

    /** Book finished in a way page numbers can't show (an EPUB's last page of its last chapter). */
    fun onFinished(
        chapterIndex: Int = currentChapterIndex,
        chapterTitle: String? = currentChapterTitle
    ) {
        if (finished) return
        finished = true
        val dwell = consumeActiveDwell()
        hasRecordedReading = true
        onRead(
            ReadingDelta(
                pages = 0,
                words = 0,
                finished = 1,
                startProgress = lastProgress,
                progress = 1f,
                rereadFinished = if (rereadMode) 1 else 0,
                activeSeconds = dwell.activeSeconds,
                sessionId = sessionId,
                timedPages = if (dwell.pageDwellMs >= 1_000L) 1 else 0,
                pageDwellMs = dwell.pageDwellMs,
                chapterIndex = chapterIndex,
                chapterTitle = chapterTitle,
                chapterCompleted = true,
                brokeUndisturbed = dwell.brokeUndisturbed
            )
        )
    }

    /**
     * Flushes any trailing idle-capped dwell time spent on the final page when closing the reader
     * or moving to the next chapter. Only emits if actual reading occurred in this session so
     * simply opening and closing a book never creates a phantom reading entry.
     */
    fun flushActiveTime(endUndisturbedReason: String? = null) {
        if (!hasRecordedReading) {
            lastActivityMs = null
            pendingActiveMs = 0L
            pendingPageDwellMs = 0L
            return
        }
        val dwell = consumeActiveDwell(clearClockAfter = endUndisturbedReason != null)
        if (dwell.activeSeconds <= 0 && dwell.pageDwellMs <= 0L && endUndisturbedReason == null) return
        onRead(
            ReadingDelta(
                pages = 0,
                words = 0,
                finished = 0,
                startProgress = lastProgress,
                progress = lastProgress,
                activeSeconds = dwell.activeSeconds,
                sessionId = sessionId,
                timedPages = if (dwell.pageDwellMs >= 1_000L) 1 else 0,
                pageDwellMs = dwell.pageDwellMs,
                chapterIndex = currentChapterIndex,
                chapterTitle = currentChapterTitle,
                brokeUndisturbed = dwell.brokeUndisturbed,
                endUndisturbedReason = endUndisturbedReason
            )
        )
    }

    /**
     * Called when the app goes to background or the screen locks (`ON_PAUSE`): flushes foreground
     * dwell spent so far, ends any active undisturbed reading session, and pauses the activity
     * clock so background time is never counted as reading time.
     */
    fun onPaused() {
        flushActiveTime(endUndisturbedReason = ReadingLogRepository.END_REASON_BACKGROUNDED)
        lastActivityMs = null
        pendingActiveMs = 0L
        pendingPageDwellMs = 0L
    }

    /**
     * Called when returning to the foreground (`ON_RESUME`): restarts the dwell clock cleanly so
     * the next page turn measures only foreground reading time.
     */
    fun onResumed() {
        if (last != null) {
            lastActivityMs = clock()
            pendingActiveMs = 0L
            pendingPageDwellMs = 0L
        }
    }

    /**
     * Explicit jump / fast-forward (e.g. choosing Chapter 10 from the chapter list or jumping to a
     * bookmark): repositions the tracker's anchor to [index] / [progress] without counting any
     * skipped pages, words, or completion into reading stats.
     */
    fun onJump(
        index: Int,
        progress: Float = -1f,
        chapterIndex: Int = currentChapterIndex,
        chapterTitle: String? = currentChapterTitle
    ) {
        last = index
        lastActivityMs = clock()
        pendingPageDwellMs = 0L
        currentChapterIndex = chapterIndex
        currentChapterTitle = chapterTitle
        if (progress >= 0f) {
            lastProgress = progress.coerceIn(0f, 1f)
        }
    }

    companion object {
        const val MAX_STEP = 30
        /** Maximum active dwell time credited for a single page turn (3 minutes). */
        const val MAX_PAGE_DWELL_MS = 180_000L
        /** Maximum gap between page turns before an undisturbed focus session breaks (3 minutes). */
        const val MAX_UNDISTURBED_GAP_MS = 180_000L
        /** Idle gap after which a new reading sitting/session starts (10 minutes). */
        const val SESSION_IDLE_SPLIT_MS = 600_000L
    }
}

/** A day key in [ReadingLogEntity.day] format. */
fun LocalDate.logKey(): String = toString()

/** Every table the recaps read, over all time (see [ReadingLogRepository.allSources]). */
data class RecapSources(
    val log: List<ReadingLogEntity> = emptyList(),
    val hourly: List<ReadingHourlyEntity> = emptyList(),
    val sessions: List<ReadingSessionEntity> = emptyList(),
    val chapterTimings: List<ReadingChapterTimingEntity> = emptyList(),
    val undisturbed: List<ReadingUndisturbedSessionEntity> = emptyList(),
    val records: List<ReadingRecordEntity> = emptyList()
) {
    /** The days in [range] of every table. */
    fun slice(range: ClosedRange<LocalDate>): RecapSources {
        val from = range.start.toString()
        val to = range.endInclusive.toString()
        fun inside(day: String) = day >= from && day <= to
        return RecapSources(
            log.filter { inside(it.day) },
            hourly.filter { inside(it.day) },
            sessions.filter { inside(it.day) },
            chapterTimings.filter { inside(it.day) },
            undisturbed.filter { inside(it.day) },
            records.filter { inside(it.day) }
        )
    }

    /** The first day with anything logged, if any. */
    val firstDay: LocalDate?
        get() = log.minOfOrNull { it.day }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}
