package com.paper.reader.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface SeriesDao {
    @Query("SELECT * FROM series ORDER BY created_at ASC")
    fun observeAll(): Flow<List<SeriesEntity>>

    @Query("SELECT * FROM series")
    suspend fun getAllOnce(): List<SeriesEntity>

    @Query("SELECT * FROM series WHERE local_id = :localId LIMIT 1")
    suspend fun getById(localId: String): SeriesEntity?

    @Query("SELECT * FROM series WHERE remote_id = :remoteId LIMIT 1")
    suspend fun getByRemoteId(remoteId: String): SeriesEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(series: SeriesEntity)

    @Query("UPDATE series SET title = :title WHERE local_id = :localId")
    suspend fun updateTitle(localId: String, title: String)

    @Query("DELETE FROM series WHERE local_id = :localId")
    suspend fun deleteById(localId: String)
}

@Dao
interface ChapterDao {
    @Query("SELECT * FROM chapters ORDER BY sort_order ASC, added_at ASC")
    fun observeAll(): Flow<List<ChapterEntity>>

    @Query("SELECT * FROM chapters")
    suspend fun getAllOnce(): List<ChapterEntity>

    @Query("SELECT * FROM chapters WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ChapterEntity?

    @Query("SELECT * FROM chapters WHERE remote_id = :remoteId LIMIT 1")
    suspend fun getByRemoteId(remoteId: String): ChapterEntity?

    @Query("SELECT * FROM chapters WHERE series_local_id = :seriesLocalId ORDER BY sort_order ASC, added_at ASC")
    suspend fun getBySeriesLocalId(seriesLocalId: String): List<ChapterEntity>

    @Query("SELECT * FROM chapters WHERE remote_id IS NOT NULL")
    suspend fun getDownloadedServerChapters(): List<ChapterEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(chapter: ChapterEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(chapters: List<ChapterEntity>)

    @Query("DELETE FROM chapters WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("UPDATE chapters SET title = :title WHERE id = :id")
    suspend fun updateTitle(id: String, title: String)

    @Query("UPDATE chapters SET series_local_id = :seriesLocalId, sort_order = :sortOrder WHERE id = :id")
    suspend fun updateSeriesAndOrder(id: String, seriesLocalId: String?, sortOrder: Int)

    @Query("UPDATE chapters SET last_position = :position, page_count = CASE WHEN :pageCount > 0 THEN :pageCount ELSE page_count END, last_opened = :lastOpened WHERE id = :id")
    suspend fun updateProgress(id: String, position: Int, pageCount: Int, lastOpened: Long)

    @Query("UPDATE chapters SET last_opened = :lastOpened WHERE id = :id")
    suspend fun updateLastOpened(id: String, lastOpened: Long?)

    @Query("UPDATE chapters SET page_count = :pageCount WHERE id = :id")
    suspend fun updatePageCount(id: String, pageCount: Int)

    /** Points a chapter at its file's new place after the file was moved. */
    @Query("UPDATE chapters SET storage_path = :storagePath WHERE id = :id")
    suspend fun updateStoragePath(id: String, storagePath: String)

    @Query("SELECT * FROM chapters WHERE storage_path = :storagePath")
    suspend fun getByStoragePath(storagePath: String): List<ChapterEntity>
}

@Dao
interface ServerItemDao {
    @Query("SELECT * FROM server_items")
    fun observeAll(): Flow<List<ServerItemEntity>>

    @Query("SELECT * FROM server_items WHERE deleted = 0")
    fun observeNonDeleted(): Flow<List<ServerItemEntity>>

    @Query("SELECT * FROM server_items")
    suspend fun getAllOnce(): List<ServerItemEntity>

    @Query("SELECT * FROM server_items WHERE deleted = 0")
    suspend fun getAllNonDeletedOnce(): List<ServerItemEntity>

    @Query("SELECT * FROM server_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ServerItemEntity?

    @Query("SELECT * FROM server_items WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<ServerItemEntity>

    @Query("SELECT * FROM server_items WHERE library = :library AND deleted = 0")
    suspend fun getNonDeletedByLibrary(library: String): List<ServerItemEntity>

    @Query("SELECT * FROM server_items WHERE series_id = :seriesId AND deleted = 0")
    suspend fun getNonDeletedBySeriesId(seriesId: String): List<ServerItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ServerItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<ServerItemEntity>)

    @Query(
        "UPDATE server_items SET stream_position = :position, " +
            "stream_page_count = CASE WHEN :pageCount > 0 THEN :pageCount ELSE stream_page_count END, " +
            "stream_opened = :opened WHERE id = :id"
    )
    suspend fun updateStreamProgress(id: String, position: Int, pageCount: Int, opened: Long?)

    @Query("UPDATE server_items SET stream_opened = NULL WHERE id = :id")
    suspend fun clearStreamOpened(id: String)

    @Query("UPDATE server_items SET stream_opened = :opened WHERE id = :id")
    suspend fun updateStreamOpened(id: String, opened: Long?)

    @Query("SELECT * FROM server_items WHERE deleted = 0 AND flagged = 1")
    fun observeFlagged(): Flow<List<ServerItemEntity>>

    @Query("SELECT * FROM server_items WHERE flag_pending_sync = 1")
    suspend fun getPendingFlagSync(): List<ServerItemEntity>

    @Query(
        "UPDATE server_items SET flagged = :flagged, flag_reason = :reason, " +
            "flagged_at = :flaggedAt, flag_pending_sync = :pendingSync WHERE id = :id"
    )
    suspend fun updateFlagState(
        id: String,
        flagged: Boolean,
        reason: String?,
        flaggedAt: Long?,
        pendingSync: Boolean
    )

    @Query("UPDATE server_items SET flag_pending_sync = 0 WHERE id = :id")
    suspend fun markFlagSynced(id: String)

    @Query("SELECT id FROM server_items WHERE id LIKE :prefix || '%' AND deleted = 0")
    suspend fun getNonDeletedIdsWithPrefix(prefix: String): List<String>

    @Query("UPDATE server_items SET deleted = 1 WHERE id IN (:ids)")
    suspend fun markDeleted(ids: List<String>)
}

@Dao
interface SourceItemRefDao {
    @Query("SELECT * FROM source_item_refs WHERE item_id = :itemId LIMIT 1")
    suspend fun getById(itemId: String): SourceItemRefEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(refs: List<SourceItemRefEntity>)

    @Query("DELETE FROM source_item_refs WHERE account_id = :accountId")
    suspend fun deleteByAccount(accountId: String)

    @Query("SELECT COUNT(*) FROM source_item_refs WHERE account_id = :accountId")
    suspend fun countByAccount(accountId: String): Int
}

@Dao
interface TitleMetadataDao {
    @Query("SELECT * FROM title_metadata")
    fun observeAll(): Flow<List<TitleMetadataEntity>>

    @Query("SELECT * FROM title_metadata WHERE target_key = :key LIMIT 1")
    suspend fun getByKey(key: String): TitleMetadataEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: TitleMetadataEntity)

    @Query("DELETE FROM title_metadata WHERE target_key = :key")
    suspend fun deleteByKey(key: String)
}

@Dao
interface ReadingLogDao {
    /** Rows for days `from..to` (inclusive, `yyyy-MM-dd`). */
    @Query("SELECT * FROM reading_log WHERE day BETWEEN :from AND :to ORDER BY day ASC")
    fun observeRange(from: String, to: String): Flow<List<ReadingLogEntity>>

    @Query("SELECT * FROM reading_log ORDER BY day ASC")
    fun observeAll(): Flow<List<ReadingLogEntity>>

    /** Distinct days with real reading activity (`yyyy-MM-dd`), ascending, for streak calculations. */
    @Query("SELECT DISTINCT day FROM reading_log WHERE pages > 0 OR words > 0 OR finished > 0 ORDER BY day ASC")
    fun observeActiveDays(): Flow<List<String>>

    /** Distinct years (`yyyy`) with recorded reading, newest first. */
    @Query("SELECT DISTINCT substr(day, 1, 4) FROM reading_log WHERE pages > 0 OR words > 0 OR finished > 0 ORDER BY 1 DESC")
    fun observeAvailableYears(): Flow<List<String>>

    /** True if any of [itemKeys] has already been finished in the reading log. */
    @Query("SELECT EXISTS(SELECT 1 FROM reading_log WHERE item_key IN (:itemKeys) AND finished > 0)")
    suspend fun hasBeenFinished(itemKeys: List<String>): Boolean

    @Query(
        """
        UPDATE reading_log SET pages = pages + :pages, words = words + :words,
            finished = finished + :finished, updated_at = :now,
            start_progress = CASE WHEN start_progress < 0 THEN :start ELSE start_progress END,
            end_progress = CASE WHEN :end >= 0 THEN :end ELSE end_progress END,
            reread_pages = reread_pages + :rereadPages,
            reread_words = reread_words + :rereadWords,
            reread_finished = reread_finished + :rereadFinished,
            highlights_added = highlights_added + :highlightsAdded,
            notes_added = notes_added + :notesAdded,
            story_key = COALESCE(:storyKey, story_key),
            story_title = COALESCE(:storyTitle, story_title),
            item_title = COALESCE(:itemTitle, item_title),
            is_manga = CASE WHEN :storyKey IS NOT NULL THEN :isManga ELSE is_manga END,
            author = COALESCE(:author, author),
            category = COALESCE(:category, category),
            genres_json = COALESCE(:genresJson, genres_json),
            active_seconds = active_seconds + :activeSeconds,
            bookmarks_added = bookmarks_added + :bookmarksAdded,
            bookmark_jumps = bookmark_jumps + :bookmarkJumps,
            zoom_uses = zoom_uses + :zoomUses,
            night_light_pages = night_light_pages + :nightLightPages,
            unfolded_spread_pages = unfolded_spread_pages + :unfoldedSpreadPages,
            single_page_pages = single_page_pages + :singlePagePages,
            offline_pages = offline_pages + :offlinePages,
            offline_words = offline_words + :offlineWords,
            light_theme_pages = light_theme_pages + :lightThemePages,
            sepia_theme_pages = sepia_theme_pages + :sepiaThemePages,
            dark_theme_pages = dark_theme_pages + :darkThemePages
        WHERE day = :day AND item_key = :itemKey
        """
    )
    suspend fun addTo(
        day: String,
        itemKey: String,
        pages: Int,
        words: Int,
        finished: Int,
        start: Float,
        end: Float,
        rereadPages: Int,
        rereadWords: Int,
        rereadFinished: Int,
        highlightsAdded: Int,
        notesAdded: Int,
        storyKey: String?,
        storyTitle: String?,
        itemTitle: String?,
        isManga: Boolean,
        now: Long,
        author: String? = null,
        category: String? = null,
        genresJson: String? = null,
        activeSeconds: Int = 0,
        bookmarksAdded: Int = 0,
        bookmarkJumps: Int = 0,
        zoomUses: Int = 0,
        nightLightPages: Int = 0,
        unfoldedSpreadPages: Int = 0,
        singlePagePages: Int = 0,
        offlinePages: Int = 0,
        offlineWords: Int = 0,
        lightThemePages: Int = 0,
        sepiaThemePages: Int = 0,
        darkThemePages: Int = 0
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: ReadingLogEntity)

    /** Adds to the day's row for the item, creating it on the first read of the day. */
    @Transaction
    suspend fun record(
        day: String,
        itemKey: String,
        pages: Int,
        words: Int,
        finished: Int,
        start: Float,
        end: Float,
        rereadPages: Int,
        rereadWords: Int,
        rereadFinished: Int,
        highlightsAdded: Int,
        notesAdded: Int,
        storyKey: String?,
        storyTitle: String?,
        itemTitle: String?,
        isManga: Boolean,
        now: Long,
        author: String? = null,
        category: String? = null,
        genresJson: String? = null,
        activeSeconds: Int = 0,
        bookmarksAdded: Int = 0,
        bookmarkJumps: Int = 0,
        zoomUses: Int = 0,
        nightLightPages: Int = 0,
        unfoldedSpreadPages: Int = 0,
        singlePagePages: Int = 0,
        offlinePages: Int = 0,
        offlineWords: Int = 0,
        lightThemePages: Int = 0,
        sepiaThemePages: Int = 0,
        darkThemePages: Int = 0
    ) {
        if (addTo(
                day = day,
                itemKey = itemKey,
                pages = pages,
                words = words,
                finished = finished,
                start = start,
                end = end,
                rereadPages = rereadPages,
                rereadWords = rereadWords,
                rereadFinished = rereadFinished,
                highlightsAdded = highlightsAdded,
                notesAdded = notesAdded,
                storyKey = storyKey,
                storyTitle = storyTitle,
                itemTitle = itemTitle,
                isManga = isManga,
                now = now,
                author = author,
                category = category,
                genresJson = genresJson,
                activeSeconds = activeSeconds,
                bookmarksAdded = bookmarksAdded,
                bookmarkJumps = bookmarkJumps,
                zoomUses = zoomUses,
                nightLightPages = nightLightPages,
                unfoldedSpreadPages = unfoldedSpreadPages,
                singlePagePages = singlePagePages,
                offlinePages = offlinePages,
                offlineWords = offlineWords,
                lightThemePages = lightThemePages,
                sepiaThemePages = sepiaThemePages,
                darkThemePages = darkThemePages
            ) == 0
        ) {
            insert(
                ReadingLogEntity(
                    day = day,
                    itemKey = itemKey,
                    pages = pages,
                    words = words,
                    finished = finished,
                    updatedAt = now,
                    startProgress = start,
                    endProgress = end,
                    rereadPages = rereadPages,
                    rereadWords = rereadWords,
                    rereadFinished = rereadFinished,
                    highlightsAdded = highlightsAdded,
                    notesAdded = notesAdded,
                    storyKey = storyKey,
                    storyTitle = storyTitle,
                    itemTitle = itemTitle,
                    isManga = isManga,
                    author = author,
                    category = category,
                    genresJson = genresJson,
                    activeSeconds = activeSeconds,
                    bookmarksAdded = bookmarksAdded,
                    bookmarkJumps = bookmarkJumps,
                    zoomUses = zoomUses,
                    nightLightPages = nightLightPages,
                    unfoldedSpreadPages = unfoldedSpreadPages,
                    singlePagePages = singlePagePages,
                    offlinePages = offlinePages,
                    offlineWords = offlineWords,
                    lightThemePages = lightThemePages,
                    sepiaThemePages = sepiaThemePages,
                    darkThemePages = darkThemePages
                )
            )
        }
    }
}

@Dao
interface ReadingHourlyDao {
    @Query("SELECT * FROM reading_hourly_activity WHERE day >= :from AND day <= :to")
    fun observeRange(from: String, to: String): Flow<List<ReadingHourlyEntity>>

    @Query("SELECT * FROM reading_hourly_activity WHERE day >= :from AND day <= :to")
    suspend fun getRange(from: String, to: String): List<ReadingHourlyEntity>

    @Query(
        """
        UPDATE reading_hourly_activity
        SET pages = pages + :pages,
            words = words + :words,
            active_seconds = active_seconds + :activeSeconds,
            updated_at = :now
        WHERE day = :day AND hour = :hour
        """
    )
    suspend fun addTo(
        day: String,
        hour: Int,
        pages: Int,
        words: Int,
        activeSeconds: Int,
        now: Long
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: ReadingHourlyEntity)

    @Transaction
    suspend fun record(
        day: String,
        hour: Int,
        pages: Int,
        words: Int,
        activeSeconds: Int,
        now: Long
    ) {
        if (addTo(day, hour, pages, words, activeSeconds, now) == 0) {
            insert(
                ReadingHourlyEntity(
                    day = day,
                    hour = hour,
                    pages = pages,
                    words = words,
                    activeSeconds = activeSeconds,
                    updatedAt = now
                )
            )
        }
    }
}

@Dao
interface ReadingSessionDao {
    @Query("SELECT * FROM reading_sessions WHERE day >= :from AND day <= :to ORDER BY started_at ASC")
    fun observeRange(from: String, to: String): Flow<List<ReadingSessionEntity>>

    @Query("SELECT * FROM reading_sessions WHERE day >= :from AND day <= :to ORDER BY started_at ASC")
    suspend fun getRange(from: String, to: String): List<ReadingSessionEntity>

    @Query(
        """
        UPDATE reading_sessions
        SET ended_at = CASE WHEN :now > ended_at THEN :now ELSE ended_at END,
            active_seconds = active_seconds + :activeSeconds,
            pages = pages + :pages,
            words = words + :words,
            finished = finished + :finished,
            night_light_pages = night_light_pages + :nightLightPages,
            unfolded_spread_pages = unfolded_spread_pages + :unfoldedSpreadPages,
            offline_pages = offline_pages + :offlinePages,
            theme_id = COALESCE(:themeId, theme_id),
            story_key = COALESCE(:storyKey, story_key),
            story_title = COALESCE(:storyTitle, story_title),
            author = COALESCE(:author, author),
            category = COALESCE(:category, category),
            genres = CASE WHEN :genresJson IS NOT NULL THEN :genresJson ELSE genres END,
            is_manga = CASE WHEN :storyKey IS NOT NULL THEN :isManga ELSE is_manga END
        WHERE id = :id
        """
    )
    suspend fun addTo(
        id: String,
        activeSeconds: Int,
        pages: Int,
        words: Int,
        finished: Int,
        nightLightPages: Int,
        unfoldedSpreadPages: Int,
        offlinePages: Int,
        themeId: String?,
        storyKey: String?,
        storyTitle: String?,
        author: String?,
        category: String?,
        genresJson: String?,
        isManga: Boolean,
        now: Long
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: ReadingSessionEntity)

    @Transaction
    suspend fun record(
        id: String,
        sittingId: String,
        day: String,
        dayOfWeek: Int,
        startHour: Int,
        startedAt: Long,
        now: Long,
        activeSeconds: Int,
        itemKey: String,
        storyKey: String?,
        storyTitle: String?,
        author: String?,
        category: String?,
        genres: List<String>,
        genresJson: String?,
        isManga: Boolean,
        pages: Int,
        words: Int,
        finished: Int,
        nightLightPages: Int,
        themeId: String?,
        unfoldedSpreadPages: Int,
        offlinePages: Int
    ) {
        if (addTo(
                id = id,
                activeSeconds = activeSeconds,
                pages = pages,
                words = words,
                finished = finished,
                nightLightPages = nightLightPages,
                unfoldedSpreadPages = unfoldedSpreadPages,
                offlinePages = offlinePages,
                themeId = themeId,
                storyKey = storyKey,
                storyTitle = storyTitle,
                author = author,
                category = category,
                genresJson = genresJson,
                isManga = isManga,
                now = now
            ) == 0
        ) {
            insert(
                ReadingSessionEntity(
                    id = id,
                    sittingId = sittingId,
                    day = day,
                    dayOfWeek = dayOfWeek,
                    startHour = startHour,
                    startedAt = startedAt,
                    endedAt = now,
                    activeSeconds = activeSeconds,
                    itemKey = itemKey,
                    storyKey = storyKey,
                    storyTitle = storyTitle,
                    author = author,
                    category = category,
                    genres = genres,
                    isManga = isManga,
                    pages = pages,
                    words = words,
                    finished = finished,
                    nightLightPages = nightLightPages,
                    themeId = themeId,
                    unfoldedSpreadPages = unfoldedSpreadPages,
                    offlinePages = offlinePages
                )
            )
        }
    }
}

@Dao
interface ReadingChapterTimingDao {
    @Query("SELECT * FROM reading_chapter_timing ORDER BY last_read_at ASC")
    fun observeAll(): Flow<List<ReadingChapterTimingEntity>>

    @Query("SELECT * FROM reading_chapter_timing WHERE day >= :from AND day <= :to ORDER BY last_read_at ASC")
    fun observeRange(from: String, to: String): Flow<List<ReadingChapterTimingEntity>>

    @Query("SELECT * FROM reading_chapter_timing WHERE story_key = :storyKey ORDER BY chapter_index ASC, last_read_at ASC")
    fun observeForStory(storyKey: String): Flow<List<ReadingChapterTimingEntity>>

    @Query("SELECT * FROM reading_chapter_timing WHERE item_key = :itemKey ORDER BY chapter_index ASC")
    suspend fun getForItem(itemKey: String): List<ReadingChapterTimingEntity>

    @Query(
        """
        UPDATE reading_chapter_timing
        SET active_seconds = active_seconds + :activeSeconds,
            pages = pages + :pages,
            timed_pages = timed_pages + :timedPages,
            page_dwell_ms = page_dwell_ms + :pageDwellMs,
            words = words + :words,
            completed = CASE WHEN :completed = 1 THEN 1 ELSE completed END,
            completions = completions + :completionsDelta,
            completed_at = CASE WHEN :completed = 1 THEN :now ELSE completed_at END,
            last_read_at = CASE WHEN :now > last_read_at THEN :now ELSE last_read_at END,
            day = :day,
            story_key = COALESCE(:storyKey, story_key),
            story_title = COALESCE(:storyTitle, story_title),
            item_title = COALESCE(:itemTitle, item_title),
            chapter_title = COALESCE(:chapterTitle, chapter_title),
            is_manga = CASE WHEN :storyKey IS NOT NULL THEN :isManga ELSE is_manga END
        WHERE item_key = :itemKey AND chapter_index = :chapterIndex
        """
    )
    suspend fun addTo(
        itemKey: String,
        chapterIndex: Int,
        storyKey: String?,
        storyTitle: String?,
        itemTitle: String?,
        chapterTitle: String?,
        isManga: Boolean,
        activeSeconds: Int,
        pages: Int,
        timedPages: Int,
        pageDwellMs: Long,
        words: Int,
        completed: Boolean,
        completionsDelta: Int,
        now: Long,
        day: String
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: ReadingChapterTimingEntity)

    @Transaction
    suspend fun record(
        itemKey: String,
        chapterIndex: Int,
        storyKey: String?,
        storyTitle: String?,
        itemTitle: String?,
        chapterTitle: String?,
        isManga: Boolean,
        activeSeconds: Int,
        pages: Int,
        timedPages: Int,
        pageDwellMs: Long,
        words: Int,
        completed: Boolean,
        completionsDelta: Int,
        now: Long,
        day: String
    ) {
        if (addTo(
                itemKey = itemKey,
                chapterIndex = chapterIndex,
                storyKey = storyKey,
                storyTitle = storyTitle,
                itemTitle = itemTitle,
                chapterTitle = chapterTitle,
                isManga = isManga,
                activeSeconds = activeSeconds,
                pages = pages,
                timedPages = timedPages,
                pageDwellMs = pageDwellMs,
                words = words,
                completed = completed,
                completionsDelta = completionsDelta,
                now = now,
                day = day
            ) == 0
        ) {
            insert(
                ReadingChapterTimingEntity(
                    itemKey = itemKey,
                    chapterIndex = chapterIndex,
                    storyKey = storyKey,
                    storyTitle = storyTitle,
                    itemTitle = itemTitle,
                    chapterTitle = chapterTitle,
                    isManga = isManga,
                    activeSeconds = activeSeconds,
                    pages = pages,
                    timedPages = timedPages,
                    pageDwellMs = pageDwellMs,
                    words = words,
                    completed = completed,
                    completions = completionsDelta,
                    firstReadAt = now,
                    completedAt = if (completed) now else null,
                    lastReadAt = now,
                    day = day
                )
            )
        }
    }
}

@Dao
interface ReadingUndisturbedSessionDao {
    @Query("SELECT * FROM reading_undisturbed_sessions WHERE day >= :from AND day <= :to ORDER BY started_at ASC")
    fun observeRange(from: String, to: String): Flow<List<ReadingUndisturbedSessionEntity>>

    @Query("SELECT * FROM reading_undisturbed_sessions WHERE story_key = :storyKey ORDER BY started_at DESC")
    fun observeForStory(storyKey: String): Flow<List<ReadingUndisturbedSessionEntity>>

    @Query("SELECT * FROM reading_undisturbed_sessions ORDER BY started_at ASC")
    fun observeAll(): Flow<List<ReadingUndisturbedSessionEntity>>

    @Query(
        """
        UPDATE reading_undisturbed_sessions
        SET ended_at = CASE WHEN :now > ended_at THEN :now ELSE ended_at END,
            duration_seconds = duration_seconds + :durationSeconds,
            pages = pages + :pages,
            words = words + :words,
            chapters_completed = chapters_completed + :chaptersCompleted,
            items_touched = CASE WHEN :itemsTouched > items_touched THEN :itemsTouched ELSE items_touched END,
            story_title = COALESCE(:storyTitle, story_title),
            end_reason = :endReason
        WHERE id = :id
        """
    )
    suspend fun addTo(
        id: String,
        storyTitle: String?,
        now: Long,
        durationSeconds: Int,
        pages: Int,
        words: Int,
        chaptersCompleted: Int,
        itemsTouched: Int,
        endReason: String
    ): Int

    @Query(
        """
        UPDATE reading_undisturbed_sessions
        SET end_reason = :endReason,
            ended_at = CASE WHEN :endedAt > ended_at THEN :endedAt ELSE ended_at END
        WHERE id = :id
        """
    )
    suspend fun markEnded(id: String, endReason: String, endedAt: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: ReadingUndisturbedSessionEntity)

    @Transaction
    suspend fun record(
        id: String,
        day: String,
        storyKey: String,
        storyTitle: String,
        isManga: Boolean,
        startedAt: Long,
        now: Long,
        durationSeconds: Int,
        pages: Int,
        words: Int,
        chaptersCompleted: Int,
        itemsTouched: Int,
        endReason: String
    ) {
        if (addTo(
                id = id,
                storyTitle = storyTitle,
                now = now,
                durationSeconds = durationSeconds,
                pages = pages,
                words = words,
                chaptersCompleted = chaptersCompleted,
                itemsTouched = itemsTouched,
                endReason = endReason
            ) == 0
        ) {
            insert(
                ReadingUndisturbedSessionEntity(
                    id = id,
                    day = day,
                    storyKey = storyKey,
                    storyTitle = storyTitle,
                    isManga = isManga,
                    startedAt = startedAt,
                    endedAt = now,
                    durationSeconds = durationSeconds,
                    pages = pages,
                    words = words,
                    chaptersCompleted = chaptersCompleted,
                    itemsTouched = itemsTouched,
                    endReason = endReason
                )
            )
        }
    }
}

@Dao
interface EpubHighlightDao {
    @Query("SELECT * FROM epub_highlights WHERE book_key = :bookKey ORDER BY spine_index ASC, block_index ASC, start_offset ASC")
    fun observeForBook(bookKey: String): Flow<List<EpubHighlightEntity>>

    @Query("SELECT * FROM epub_highlights WHERE created_at >= :startMs AND created_at < :endMs ORDER BY created_at ASC")
    fun observeInRange(startMs: Long, endMs: Long): Flow<List<EpubHighlightEntity>>

    @Query("SELECT * FROM epub_highlights WHERE created_at >= :startMs AND created_at < :endMs ORDER BY created_at ASC")
    suspend fun getInRange(startMs: Long, endMs: Long): List<EpubHighlightEntity>

    @Query("SELECT * FROM epub_highlights WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): EpubHighlightEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: EpubHighlightEntity)

    @Query("UPDATE epub_highlights SET note = :note, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateNote(id: String, note: String?, updatedAt: Long)

    @Query("UPDATE epub_highlights SET color = :color, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateColor(id: String, color: String, updatedAt: Long)

    @Query("DELETE FROM epub_highlights WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM epub_highlights WHERE book_key = :bookKey")
    suspend fun deleteForBook(bookKey: String)
}

@Dao
interface PageBookmarkDao {
    @Query("SELECT * FROM page_bookmarks ORDER BY created_at DESC")
    fun observeAll(): Flow<List<PageBookmarkEntity>>

    @Query("SELECT * FROM page_bookmarks WHERE item_key = :itemKey ORDER BY page_index ASC, sub_page ASC")
    fun observeForItem(itemKey: String): Flow<List<PageBookmarkEntity>>

    @Query("SELECT * FROM page_bookmarks WHERE item_key = :itemKey AND page_index = :pageIndex AND sub_page = :subPage LIMIT 1")
    suspend fun findExact(itemKey: String, pageIndex: Int, subPage: Int): PageBookmarkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PageBookmarkEntity)

    @Query("DELETE FROM page_bookmarks WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface FlaggedPageDao {
    @Query("SELECT * FROM flagged_pages ORDER BY flagged_at DESC")
    fun observeAll(): Flow<List<FlaggedPageEntity>>

    @Query("SELECT * FROM flagged_pages ORDER BY series_title ASC, chapter_title ASC, page_index ASC, sub_page ASC")
    suspend fun getAllOnce(): List<FlaggedPageEntity>

    @Query("SELECT * FROM flagged_pages WHERE item_key = :itemKey ORDER BY page_index ASC, sub_page ASC")
    fun observeForItem(itemKey: String): Flow<List<FlaggedPageEntity>>

    @Query("SELECT * FROM flagged_pages WHERE item_key = :itemKey AND page_index = :pageIndex AND sub_page = :subPage LIMIT 1")
    suspend fun findExact(itemKey: String, pageIndex: Int, subPage: Int): FlaggedPageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: FlaggedPageEntity)

    @Query("DELETE FROM flagged_pages WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM flagged_pages WHERE item_key = :itemKey AND page_index = :pageIndex AND sub_page = :subPage")
    suspend fun deleteByKeyAndPage(itemKey: String, pageIndex: Int, subPage: Int)

    @Query("DELETE FROM flagged_pages")
    suspend fun deleteAll()
}


@Dao
interface ReadingRecordDao {
    @Query("SELECT * FROM reading_records WHERE day >= :from AND day <= :to ORDER BY day ASC")
    fun observeRange(from: String, to: String): Flow<List<ReadingRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: ReadingRecordEntity): Long

    @Query(
        """
        UPDATE reading_records
        SET value = :value, story_key = :storyKey, story_title = :storyTitle, achieved_at = :now
        WHERE day = :day AND kind = :kind AND value < :value
        """
    )
    suspend fun raise(day: String, kind: String, value: Int, storyKey: String?, storyTitle: String?, now: Long): Int

    /** Keeps [value] as the day's record of [kind] when it beats what the day already has. */
    @Transaction
    suspend fun keepBest(day: String, kind: String, value: Int, storyKey: String?, storyTitle: String?, now: Long) {
        if (insert(ReadingRecordEntity(day, kind, value, storyKey, storyTitle, now)) == -1L) {
            raise(day, kind, value, storyKey, storyTitle, now)
        }
    }
}
