package com.paper.reader.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Entity(
    tableName = "series",
    indices = [
        Index(value = ["remote_id"], unique = true)
    ]
)
data class SeriesEntity(
    @PrimaryKey
    @ColumnInfo(name = "local_id")
    val localId: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "remote_id")
    val remoteId: String? = null
)

@Entity(
    tableName = "chapters",
    foreignKeys = [
        ForeignKey(
            entity = SeriesEntity::class,
            parentColumns = ["local_id"],
            childColumns = ["series_local_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["remote_id"], unique = true),
        Index(value = ["series_local_id"]),
        Index(value = ["last_opened"])
    ]
)
data class ChapterEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int,
    @ColumnInfo(name = "kind")
    val kind: String,
    @ColumnInfo(name = "file_names")
    val fileNames: List<String>,
    @ColumnInfo(name = "last_position")
    val lastPosition: Int = 0,
    @ColumnInfo(name = "page_count")
    val pageCount: Int = 0,
    @ColumnInfo(name = "last_opened")
    val lastOpened: Long? = null,
    @ColumnInfo(name = "added_at")
    val addedAt: Long,
    @ColumnInfo(name = "media_type")
    val mediaType: String,
    @ColumnInfo(name = "remote_id")
    val remoteId: String? = null,
    @ColumnInfo(name = "storage_path")
    val storagePath: String? = null,
    @ColumnInfo(name = "series_local_id")
    val seriesLocalId: String? = null
)

@Entity(
    tableName = "server_items",
    indices = [
        Index(value = ["library"]),
        Index(value = ["series_id"]),
        Index(value = ["deleted"])
    ]
)
data class ServerItemEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "library")
    val library: String,
    @ColumnInfo(name = "kind")
    val kind: String,
    @ColumnInfo(name = "rel_path")
    val relPath: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "author")
    val author: String? = null,
    @ColumnInfo(name = "format")
    val format: String,
    @ColumnInfo(name = "series_id")
    val seriesId: String? = null,
    @ColumnInfo(name = "series_name")
    val seriesName: String? = null,
    @ColumnInfo(name = "number")
    val number: Double? = null,
    @ColumnInfo(name = "number_type")
    val numberType: String? = null,
    @ColumnInfo(name = "volume")
    val volume: Double? = null,
    @ColumnInfo(name = "chapter_title")
    val chapterTitle: String? = null,
    @ColumnInfo(name = "pages")
    val pages: Int? = null,
    @ColumnInfo(name = "size")
    val size: Long = 0L,
    @ColumnInfo(name = "deleted")
    val deleted: Boolean = false,
    @ColumnInfo(name = "renamed_to")
    val renamedTo: String? = null,
    @ColumnInfo(name = "seq")
    val seq: Long = 0L,
    @ColumnInfo(name = "read_mode")
    val readMode: String? = null,
    @ColumnInfo(name = "stream_position")
    val streamPosition: Int = 0,
    @ColumnInfo(name = "stream_page_count")
    val streamPageCount: Int = 0,
    @ColumnInfo(name = "stream_opened")
    val streamOpened: Long? = null,
    @ColumnInfo(name = "flagged", defaultValue = "0")
    val flagged: Boolean = false,
    @ColumnInfo(name = "flag_reason")
    val flagReason: String? = null,
    @ColumnInfo(name = "flagged_at")
    val flaggedAt: Long? = null,
    @ColumnInfo(name = "flag_pending_sync", defaultValue = "0")
    val flagPendingSync: Boolean = false
)

/** User-editable type, genres, and reading direction for a series or standalone title. */
@Entity(tableName = "title_metadata")
data class TitleMetadataEntity(
    @PrimaryKey
    @ColumnInfo(name = "target_key")
    val targetKey: String,
    @ColumnInfo(name = "category")
    val category: String? = null,
    @ColumnInfo(name = "category_user_set", defaultValue = "0")
    val categoryUserSet: Boolean = false,
    @ColumnInfo(name = "auto_category")
    val autoCategory: String? = null,
    @ColumnInfo(name = "genres")
    val genres: List<String> = emptyList(),
    @ColumnInfo(name = "genres_user_set", defaultValue = "0")
    val genresUserSet: Boolean = false,
    @ColumnInfo(name = "direction_override")
    val directionOverride: String? = null,
    @ColumnInfo(name = "page_layout")
    val pageLayout: String? = null,
    @ColumnInfo(name = "updated_at", defaultValue = "0")
    val updatedAt: Long = 0L
)

/**
 * What was read on one day of one item (a local chapter/book `c:<id>` or a streamed server item
 * `s:<id>`). Rows only ever grow; the Reading tab's calendar groups them into books and series.
 */
@Entity(
    tableName = "reading_log",
    primaryKeys = ["day", "item_key"],
    indices = [Index(value = ["day"])]
)
data class ReadingLogEntity(
    /** Local date, `yyyy-MM-dd`. */
    @ColumnInfo(name = "day")
    val day: String,
    @ColumnInfo(name = "item_key")
    val itemKey: String,
    /** Pages turned forward (book pages for EPUB, images for manga, pages for PDF/text). */
    @ColumnInfo(name = "pages", defaultValue = "0")
    val pages: Int = 0,
    /** Words on the book pages turned to (EPUB only; 0 where unknown). */
    @ColumnInfo(name = "words", defaultValue = "0")
    val words: Int = 0,
    /** Reading time from older versions; no longer counted or shown. */
    @ColumnInfo(name = "seconds", defaultValue = "0")
    val seconds: Int = 0,
    /** Times the item was read to its end that day. */
    @ColumnInfo(name = "finished", defaultValue = "0")
    val finished: Int = 0,
    @ColumnInfo(name = "updated_at", defaultValue = "0")
    val updatedAt: Long = 0L,
    /** How far through the item (0..1) when reading started that day; -1 if unknown. */
    @ColumnInfo(name = "start_progress", defaultValue = "-1")
    val startProgress: Float = -1f,
    /** How far through the item (0..1) when reading last stopped that day; -1 if unknown. */
    @ColumnInfo(name = "end_progress", defaultValue = "-1")
    val endProgress: Float = -1f,
    /** Subset of [pages] that were a reread of an already-finished item. */
    @ColumnInfo(name = "reread_pages", defaultValue = "0")
    val rereadPages: Int = 0,
    /** Subset of [words] that were a reread of an already-finished item. */
    @ColumnInfo(name = "reread_words", defaultValue = "0")
    val rereadWords: Int = 0,
    /** Subset of [finished] completions that were rereads. */
    @ColumnInfo(name = "reread_finished", defaultValue = "0")
    val rereadFinished: Int = 0,
    /** Snapshot of the story grouping key (`rs:`/`rl:`/`rc:`/`ri:`) so yearly recaps survive deletions. */
    @ColumnInfo(name = "story_key")
    val storyKey: String? = null,
    /** Snapshot of the series/book title for yearly recaps if the item is later removed. */
    @ColumnInfo(name = "story_title")
    val storyTitle: String? = null,
    /** Snapshot of the specific chapter/volume title. */
    @ColumnInfo(name = "item_title")
    val itemTitle: String? = null,
    /** Snapshot of whether this item is manga/comic. */
    @ColumnInfo(name = "is_manga", defaultValue = "0")
    val isManga: Boolean = false,
    /** Highlights created on this item today (kept hidden for the Yearly Recap). */
    @ColumnInfo(name = "highlights_added", defaultValue = "0")
    val highlightsAdded: Int = 0,
    /** Notes added to highlights on this item today (kept hidden for the Yearly Recap). */
    @ColumnInfo(name = "notes_added", defaultValue = "0")
    val notesAdded: Int = 0,
    /** Snapshot of the author/creator for hidden Yearly Recap stats. */
    @ColumnInfo(name = "author")
    val author: String? = null,
    /** Snapshot of the content category wire name (`book`, `manga`, `manhwa`, etc.). */
    @ColumnInfo(name = "category")
    val category: String? = null,
    /** JSON-encoded list of genres snapshotted at reading time (hidden Yearly Recap). */
    @ColumnInfo(name = "genres_json")
    val genresJson: String? = null,
    /** Idle-capped active reading duration in seconds for pace/binge metrics (hidden). */
    @ColumnInfo(name = "active_seconds", defaultValue = "0")
    val activeSeconds: Int = 0,
    /** Page bookmarks created on this item today (hidden). */
    @ColumnInfo(name = "bookmarks_added", defaultValue = "0")
    val bookmarksAdded: Int = 0,
    /** Jumps made back to saved bookmarks on this item today (hidden). */
    @ColumnInfo(name = "bookmark_jumps", defaultValue = "0")
    val bookmarkJumps: Int = 0,
    /** Pinch / double-tap / bubble-magnify zoom actions on this item today (hidden). */
    @ColumnInfo(name = "zoom_uses", defaultValue = "0")
    val zoomUses: Int = 0,
    /** Forward pages read while Night Light (manual or scheduled) was active (hidden). */
    @ColumnInfo(name = "night_light_pages", defaultValue = "0")
    val nightLightPages: Int = 0,
    /** Forward pages read in unfolded two-page / spread layout (hidden). */
    @ColumnInfo(name = "unfolded_spread_pages", defaultValue = "0")
    val unfoldedSpreadPages: Int = 0,
    /** Forward pages read in single-page / portrait / folded layout (hidden). */
    @ColumnInfo(name = "single_page_pages", defaultValue = "0")
    val singlePagePages: Int = 0,
    /** Forward pages read while offline / with no active network (hidden). */
    @ColumnInfo(name = "offline_pages", defaultValue = "0")
    val offlinePages: Int = 0,
    /** Words read while offline / with no active network (hidden). */
    @ColumnInfo(name = "offline_words", defaultValue = "0")
    val offlineWords: Int = 0,
    /** Forward pages read in the Light theme (hidden). */
    @ColumnInfo(name = "light_theme_pages", defaultValue = "0")
    val lightThemePages: Int = 0,
    /** Forward pages read in the Sepia theme (hidden). */
    @ColumnInfo(name = "sepia_theme_pages", defaultValue = "0")
    val sepiaThemePages: Int = 0,
    /** Forward pages read in the Dark theme (hidden). */
    @ColumnInfo(name = "dark_theme_pages", defaultValue = "0")
    val darkThemePages: Int = 0
) {
    val genreList: List<String>
        get() = decodeGenresJson(genresJson)
}

/**
 * Hidden hourly reading activity bucket (`day` + local `hour` 0..23) powering Yearly Recap
 * time-of-day histograms and reader personas (Night Owl / Early Bird / etc.).
 */
@Entity(
    tableName = "reading_hourly_activity",
    primaryKeys = ["day", "hour"],
    indices = [Index(value = ["day"])]
)
data class ReadingHourlyEntity(
    /** Local date, `yyyy-MM-dd`. */
    @ColumnInfo(name = "day")
    val day: String,
    /** Local clock hour, `0..23`. */
    @ColumnInfo(name = "hour")
    val hour: Int,
    @ColumnInfo(name = "pages", defaultValue = "0")
    val pages: Int = 0,
    @ColumnInfo(name = "words", defaultValue = "0")
    val words: Int = 0,
    @ColumnInfo(name = "active_seconds", defaultValue = "0")
    val activeSeconds: Int = 0,
    @ColumnInfo(name = "updated_at", defaultValue = "0")
    val updatedAt: Long = 0L
)

/**
 * Hidden per-item reading session record powering Yearly Recap binge/sitting duration, reading
 * pace (pages/min & words/min), chapters-in-one-sitting, and first/last read of the year.
 * Back-to-back chapters read within 10 minutes share the same [sittingId].
 */
@Entity(
    tableName = "reading_sessions",
    indices = [
        Index(value = ["day"]),
        Index(value = ["sitting_id"]),
        Index(value = ["story_key"]),
        Index(value = ["started_at"])
    ]
)
data class ReadingSessionEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    /** Shared across consecutive chapters/books read without an idle gap > 10 minutes. */
    @ColumnInfo(name = "sitting_id")
    val sittingId: String,
    /** Local date when this session started, `yyyy-MM-dd`. */
    @ColumnInfo(name = "day")
    val day: String,
    /** ISO day of week (`1` = Monday .. `7` = Sunday). */
    @ColumnInfo(name = "day_of_week")
    val dayOfWeek: Int,
    /** Local clock hour (`0..23`) when this session started. */
    @ColumnInfo(name = "start_hour")
    val startHour: Int,
    @ColumnInfo(name = "started_at")
    val startedAt: Long,
    @ColumnInfo(name = "ended_at")
    val endedAt: Long,
    @ColumnInfo(name = "active_seconds", defaultValue = "0")
    val activeSeconds: Int = 0,
    @ColumnInfo(name = "item_key")
    val itemKey: String,
    @ColumnInfo(name = "story_key")
    val storyKey: String? = null,
    @ColumnInfo(name = "story_title")
    val storyTitle: String? = null,
    @ColumnInfo(name = "author")
    val author: String? = null,
    @ColumnInfo(name = "category")
    val category: String? = null,
    @ColumnInfo(name = "genres")
    val genres: List<String> = emptyList(),
    @ColumnInfo(name = "is_manga", defaultValue = "0")
    val isManga: Boolean = false,
    @ColumnInfo(name = "pages", defaultValue = "0")
    val pages: Int = 0,
    @ColumnInfo(name = "words", defaultValue = "0")
    val words: Int = 0,
    @ColumnInfo(name = "finished", defaultValue = "0")
    val finished: Int = 0,
    @ColumnInfo(name = "night_light_pages", defaultValue = "0")
    val nightLightPages: Int = 0,
    @ColumnInfo(name = "theme_id")
    val themeId: String? = null,
    @ColumnInfo(name = "unfolded_spread_pages", defaultValue = "0")
    val unfoldedSpreadPages: Int = 0,
    @ColumnInfo(name = "offline_pages", defaultValue = "0")
    val offlinePages: Int = 0
)

/**
 * Hidden per-chapter & per-page timing record powering Yearly Recap pace and duration metrics:
 * - For EPUB books/novels, each spine chapter gets its own row (`chapter_index = spineIndex`).
 * - For manga/comics/PDF/text, each chapter/item uses `chapter_index = 0`.
 * Aggregating by `item_key` yields total active time per book; aggregating by `(item_key, chapter_index)`
 * yields exact time per chapter; `page_dwell_ms / timed_pages` yields exact time per page.
 */
@Entity(
    tableName = "reading_chapter_timing",
    primaryKeys = ["item_key", "chapter_index"],
    indices = [
        Index(value = ["story_key"]),
        Index(value = ["day"])
    ]
)
data class ReadingChapterTimingEntity(
    @ColumnInfo(name = "item_key")
    val itemKey: String,
    /** EPUB spine chapter index (`0..n-1`), or `0` for single-item manga chapters / PDF / text. */
    @ColumnInfo(name = "chapter_index")
    val chapterIndex: Int,
    @ColumnInfo(name = "story_key")
    val storyKey: String? = null,
    @ColumnInfo(name = "story_title")
    val storyTitle: String? = null,
    @ColumnInfo(name = "item_title")
    val itemTitle: String? = null,
    @ColumnInfo(name = "chapter_title")
    val chapterTitle: String? = null,
    @ColumnInfo(name = "is_manga", defaultValue = "0")
    val isManga: Boolean = false,
    @ColumnInfo(name = "active_seconds", defaultValue = "0")
    val activeSeconds: Int = 0,
    @ColumnInfo(name = "pages", defaultValue = "0")
    val pages: Int = 0,
    /** Number of forward pages with clean measured dwell duration (excludes skips/idle). */
    @ColumnInfo(name = "timed_pages", defaultValue = "0")
    val timedPages: Int = 0,
    /** Cumulative measured dwell milliseconds across [timedPages] for exact time-per-page. */
    @ColumnInfo(name = "page_dwell_ms", defaultValue = "0")
    val pageDwellMs: Long = 0L,
    @ColumnInfo(name = "words", defaultValue = "0")
    val words: Int = 0,
    @ColumnInfo(name = "completed", defaultValue = "0")
    val completed: Boolean = false,
    @ColumnInfo(name = "completions", defaultValue = "0")
    val completions: Int = 0,
    @ColumnInfo(name = "first_read_at", defaultValue = "0")
    val firstReadAt: Long = 0L,
    @ColumnInfo(name = "completed_at")
    val completedAt: Long? = null,
    @ColumnInfo(name = "last_read_at", defaultValue = "0")
    val lastReadAt: Long = 0L,
    /** Local date (`yyyy-MM-dd`) of most recent reading activity in this chapter. */
    @ColumnInfo(name = "day")
    val day: String
)

/**
 * Hidden uninterrupted foreground reading session per story (`story_key`).
 * Spans seamlessly across consecutive chapters of the SAME story while the reader remains in the
 * foreground without long pauses; ends immediately when the app is backgrounded/locked, the user
 * exits the reader, switches to another story, or goes idle beyond [ReadingTracker.MAX_UNDISTURBED_GAP_MS].
 */
@Entity(
    tableName = "reading_undisturbed_sessions",
    indices = [
        Index(value = ["day"]),
        Index(value = ["story_key"]),
        Index(value = ["started_at"])
    ]
)
data class ReadingUndisturbedSessionEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    /** Local date when this undisturbed session started, `yyyy-MM-dd`. */
    @ColumnInfo(name = "day")
    val day: String,
    @ColumnInfo(name = "story_key")
    val storyKey: String,
    @ColumnInfo(name = "story_title")
    val storyTitle: String,
    @ColumnInfo(name = "is_manga", defaultValue = "0")
    val isManga: Boolean = false,
    @ColumnInfo(name = "started_at")
    val startedAt: Long,
    @ColumnInfo(name = "ended_at")
    val endedAt: Long,
    /** Total uninterrupted active reading seconds in this focus session. */
    @ColumnInfo(name = "duration_seconds", defaultValue = "0")
    val durationSeconds: Int = 0,
    @ColumnInfo(name = "pages", defaultValue = "0")
    val pages: Int = 0,
    @ColumnInfo(name = "words", defaultValue = "0")
    val words: Int = 0,
    @ColumnInfo(name = "chapters_completed", defaultValue = "0")
    val chaptersCompleted: Int = 0,
    @ColumnInfo(name = "items_touched", defaultValue = "1")
    val itemsTouched: Int = 1,
    /** `"active"`, `"reader_closed"`, `"app_backgrounded"`, `"story_switched"`, or `"idle_gap"`. */
    @ColumnInfo(name = "end_reason", defaultValue = "'active'")
    val endReason: String = "active"
)

/**
 * Highlighted passage and optional note inside an EPUB book, anchored by parsed block index and
 * character range so it survives font-size, margin, column and theme reflows.
 */
@Entity(
    tableName = "epub_highlights",
    indices = [
        Index(value = ["book_key"]),
        Index(value = ["book_key", "spine_index"])
    ]
)
data class EpubHighlightEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "book_key")
    val bookKey: String,
    @ColumnInfo(name = "spine_index")
    val spineIndex: Int,
    @ColumnInfo(name = "block_index")
    val blockIndex: Int,
    @ColumnInfo(name = "start_offset")
    val startOffset: Int,
    /** Inclusive ending block index for multi-paragraph highlights (-1 means same as [blockIndex]). */
    @ColumnInfo(name = "end_block_index", defaultValue = "-1")
    val endBlockIndex: Int = -1,
    @ColumnInfo(name = "end_offset")
    val endOffset: Int,
    @ColumnInfo(name = "selected_text")
    val selectedText: String,
    @ColumnInfo(name = "note")
    val note: String? = null,
    @ColumnInfo(name = "color")
    val color: String = "amber",
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

/**
 * Page-level bookmark inside any book (EPUB, PDF, Text) or manga/comic chapter (CBZ, Images,
 * Streamed Pages), allowing the user to jump straight back to that exact page from the reader
 * or from the Reading tab's Bookmarks view.
 */
@Entity(
    tableName = "page_bookmarks",
    indices = [
        Index(value = ["item_key"]),
        Index(value = ["created_at"])
    ]
)
data class PageBookmarkEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    /** Stable key: `s:<remoteId>` for server-backed items (shared across stream/download), else `c:<chapterId>`. */
    @ColumnInfo(name = "item_key")
    val itemKey: String,
    /** `"local"`, `"stream_pages"`, or `"stream_epub"`. */
    @ColumnInfo(name = "target_mode")
    val targetMode: String,
    /** Local chapter id or server item id at the time of bookmarking. */
    @ColumnInfo(name = "target_id")
    val targetId: String,
    /** 0-based page index (Manga/PDF/Text) or 0-based spine chapter index (EPUB). */
    @ColumnInfo(name = "page_index")
    val pageIndex: Int,
    /** 0-based page within the EPUB chapter (0 for non-EPUB). */
    @ColumnInfo(name = "sub_page", defaultValue = "0")
    val subPage: Int = 0,
    /** Fractional position (0..1) inside an EPUB chapter so bookmarks survive reflow/fold changes. */
    @ColumnInfo(name = "sub_fraction", defaultValue = "0")
    val subFraction: Float = 0f,
    /** Page count (or EPUB chapter page count) when bookmarked, for "Page X / Y" display. */
    @ColumnInfo(name = "total_pages", defaultValue = "0")
    val totalPages: Int = 0,
    /** Series or book title (e.g. "Overlord", "One Piece"). */
    @ColumnInfo(name = "story_title")
    val storyTitle: String,
    /** Specific chapter/volume subtitle when part of a series (e.g. "Ch. 105"), else null. */
    @ColumnInfo(name = "chapter_title")
    val chapterTitle: String? = null,
    @ColumnInfo(name = "is_manga", defaultValue = "0")
    val isManga: Boolean = false,
    @ColumnInfo(name = "is_epub", defaultValue = "0")
    val isEpub: Boolean = false,
    @ColumnInfo(name = "created_at")
    val createdAt: Long
)

/**
 * User-flagged page that does not belong to the chapter (e.g. scanlation credits, Discord/Patreon
 * promo, aggregator banner, misplaced/duplicate/corrupt page). Hidden from the chapter when
 * reading and exportable to Excel (.xlsx) for review and cleanup.
 */
@Entity(
    tableName = "flagged_pages",
    indices = [
        Index(value = ["item_key"]),
        Index(value = ["item_key", "page_index", "sub_page"], unique = true),
        Index(value = ["flagged_at"])
    ]
)
data class FlaggedPageEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    /** Stable key: `s:<remoteId>` for server-backed items, else `c:<chapterId>`. */
    @ColumnInfo(name = "item_key")
    val itemKey: String,
    /** `"local"`, `"stream_pages"`, or `"stream_epub"`. */
    @ColumnInfo(name = "target_mode")
    val targetMode: String,
    /** Local chapter id or server item id at the time of flagging. */
    @ColumnInfo(name = "target_id")
    val targetId: String,
    /** Series or standalone book title. */
    @ColumnInfo(name = "series_title")
    val seriesTitle: String,
    /** Specific chapter/volume title when part of a series, else null. */
    @ColumnInfo(name = "chapter_title")
    val chapterTitle: String? = null,
    /** Server relative path or local file path/name for library cleanup. */
    @ColumnInfo(name = "source_path")
    val sourcePath: String? = null,
    /** Human-readable media type (e.g. "Manga", "Comic", "PDF", "EPUB", "Text"). */
    @ColumnInfo(name = "media_type")
    val mediaType: String,
    /** 0-based original page index (Manga/Comic/PDF/Text) or 0-based spine chapter index (EPUB). */
    @ColumnInfo(name = "page_index")
    val pageIndex: Int,
    /** 0-based page within an EPUB chapter (0 for non-EPUB). */
    @ColumnInfo(name = "sub_page", defaultValue = "0")
    val subPage: Int = 0,
    /** Total pages in the chapter/book (or EPUB chapter) when flagged. */
    @ColumnInfo(name = "total_pages", defaultValue = "0")
    val totalPages: Int = 0,
    @ColumnInfo(name = "is_epub", defaultValue = "0")
    val isEpub: Boolean = false,
    /** Selected reason category (e.g. "Not part of chapter", "Scanlation / credit page"). */
    @ColumnInfo(name = "reason")
    val reason: String,
    /** Optional user note describing the flagged page. */
    @ColumnInfo(name = "note")
    val note: String? = null,
    @ColumnInfo(name = "flagged_at")
    val flaggedAt: Long
)

private val entitiesJson = Json { ignoreUnknownKeys = true }

fun encodeGenresJson(genres: List<String>): String? {
    val clean = genres.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
    if (clean.isEmpty()) return null
    return entitiesJson.encodeToString(clean)
}

fun decodeGenresJson(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching { entitiesJson.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
}

class PaperTypeConverters {
    private val json = entitiesJson

    @TypeConverter
    fun fromStringList(list: List<String>): String = json.encodeToString(list)

    @TypeConverter
    fun toStringList(value: String): List<String> {
        if (value.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<String>>(value) }.getOrDefault(emptyList())
    }
}

/**
 * Where an added server keeps one catalog item's file, pages and cover. Rows are replaced on every
 * sync of that server; catalog rows and reading progress live in `server_items`.
 */
@Entity(tableName = "source_item_refs", indices = [Index(value = ["account_id"])])
data class SourceItemRefEntity(
    @PrimaryKey
    @ColumnInfo(name = "item_id")
    val itemId: String,
    @ColumnInfo(name = "account_id")
    val accountId: String,
    @ColumnInfo(name = "remote_id")
    val remoteId: String,
    @ColumnInfo(name = "format")
    val format: String,
    @ColumnInfo(name = "read_mode")
    val readMode: String? = null,
    @ColumnInfo(name = "file_url")
    val fileUrl: String? = null,
    @ColumnInfo(name = "page_url_template")
    val pageUrlTemplate: String? = null,
    @ColumnInfo(name = "pages_json")
    val pagesJson: String? = null,
    @ColumnInfo(name = "cover_url")
    val coverUrl: String? = null,
    @ColumnInfo(name = "page_count")
    val pageCount: Int? = null
)

/**
 * The best of each measured speed record on one day (`kind` is a
 * [com.paper.reader.core.domain.RecordKind] name): words or pages read in the best minute and
 * hour, for the recaps' personal records. Only ever raised, never lowered.
 */
@Entity(
    tableName = "reading_records",
    primaryKeys = ["day", "kind"],
    indices = [Index(value = ["day"])]
)
data class ReadingRecordEntity(
    /** Local date, `yyyy-MM-dd`. */
    @ColumnInfo(name = "day")
    val day: String,
    @ColumnInfo(name = "kind")
    val kind: String,
    @ColumnInfo(name = "value", defaultValue = "0")
    val value: Int = 0,
    /** The story being read when the record was set. */
    @ColumnInfo(name = "story_key")
    val storyKey: String? = null,
    @ColumnInfo(name = "story_title")
    val storyTitle: String? = null,
    @ColumnInfo(name = "achieved_at", defaultValue = "0")
    val achievedAt: Long = 0L
)
