package com.paper.reader.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.GenreCatalog
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.core.model.PageLayout
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.ReadMode
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.model.TitleMetadataModel

@Database(
    entities = [
        SeriesEntity::class,
        ChapterEntity::class,
        ServerItemEntity::class,
        TitleMetadataEntity::class,
        SourceItemRefEntity::class,
        ReadingLogEntity::class,
        ReadingHourlyEntity::class,
        ReadingSessionEntity::class,
        ReadingChapterTimingEntity::class,
        ReadingUndisturbedSessionEntity::class,
        EpubHighlightEntity::class,
        PageBookmarkEntity::class,
        FlaggedPageEntity::class,
        ReadingRecordEntity::class
    ],
    version = 17,
    exportSchema = true
)
@TypeConverters(PaperTypeConverters::class)
abstract class PaperDatabase : RoomDatabase() {
    abstract fun seriesDao(): SeriesDao
    abstract fun chapterDao(): ChapterDao
    abstract fun serverItemDao(): ServerItemDao
    abstract fun titleMetadataDao(): TitleMetadataDao
    abstract fun sourceItemRefDao(): SourceItemRefDao
    abstract fun readingLogDao(): ReadingLogDao
    abstract fun readingHourlyDao(): ReadingHourlyDao
    abstract fun readingSessionDao(): ReadingSessionDao
    abstract fun readingChapterTimingDao(): ReadingChapterTimingDao
    abstract fun readingUndisturbedSessionDao(): ReadingUndisturbedSessionDao
    abstract fun readingRecordDao(): ReadingRecordDao
    abstract fun epubHighlightDao(): EpubHighlightDao
    abstract fun pageBookmarkDao(): PageBookmarkDao
    abstract fun flaggedPageDao(): FlaggedPageDao

    companion object {
        const val DATABASE_NAME = "paper_reader.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE server_items ADD COLUMN flagged INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE server_items ADD COLUMN flag_reason TEXT")
                db.execSQL("ALTER TABLE server_items ADD COLUMN flagged_at INTEGER")
                db.execSQL("ALTER TABLE server_items ADD COLUMN flag_pending_sync INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `title_metadata` (
                        `target_key` TEXT NOT NULL,
                        `category` TEXT,
                        `category_user_set` INTEGER NOT NULL DEFAULT 0,
                        `auto_category` TEXT,
                        `genres` TEXT NOT NULL,
                        `genres_user_set` INTEGER NOT NULL DEFAULT 0,
                        `direction_override` TEXT,
                        `updated_at` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`target_key`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE title_metadata ADD COLUMN page_layout TEXT")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `source_item_refs` (
                        `item_id` TEXT NOT NULL,
                        `account_id` TEXT NOT NULL,
                        `remote_id` TEXT NOT NULL,
                        `format` TEXT NOT NULL,
                        `read_mode` TEXT,
                        `file_url` TEXT,
                        `page_url_template` TEXT,
                        `pages_json` TEXT,
                        `cover_url` TEXT,
                        `page_count` INTEGER,
                        PRIMARY KEY(`item_id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_source_item_refs_account_id` ON `source_item_refs` (`account_id`)")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reading_log` (
                        `day` TEXT NOT NULL,
                        `item_key` TEXT NOT NULL,
                        `pages` INTEGER NOT NULL DEFAULT 0,
                        `words` INTEGER NOT NULL DEFAULT 0,
                        `seconds` INTEGER NOT NULL DEFAULT 0,
                        `finished` INTEGER NOT NULL DEFAULT 0,
                        `updated_at` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`day`, `item_key`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_log_day` ON `reading_log` (`day`)")
            }
        }

        /** Reading log: how far through the item reading started and stopped each day. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `start_progress` REAL NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `end_progress` REAL NOT NULL DEFAULT -1")
            }
        }

        /** Reading log: reread tracking and title/story snapshots for yearly recaps. */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `reread_pages` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `reread_words` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `reread_finished` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `story_key` TEXT")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `story_title` TEXT")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `item_title` TEXT")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `is_manga` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** EPUB highlights & notes table, plus hidden highlight/note counters on reading_log for yearly recaps. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `highlights_added` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `notes_added` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `epub_highlights` (
                        `id` TEXT NOT NULL,
                        `book_key` TEXT NOT NULL,
                        `spine_index` INTEGER NOT NULL,
                        `block_index` INTEGER NOT NULL,
                        `start_offset` INTEGER NOT NULL,
                        `end_offset` INTEGER NOT NULL,
                        `selected_text` TEXT NOT NULL,
                        `note` TEXT,
                        `color` TEXT NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_epub_highlights_book_key` ON `epub_highlights` (`book_key`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_epub_highlights_book_key_spine_index` ON `epub_highlights` (`book_key`, `spine_index`)")
            }
        }

        /** Multi-paragraph EPUB highlights: inclusive ending block index (-1 = same as block_index). */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `epub_highlights` ADD COLUMN `end_block_index` INTEGER NOT NULL DEFAULT -1")
            }
        }

        /** Page-level bookmarks for books and manga chapters. */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `page_bookmarks` (
                        `id` TEXT NOT NULL,
                        `item_key` TEXT NOT NULL,
                        `target_mode` TEXT NOT NULL,
                        `target_id` TEXT NOT NULL,
                        `page_index` INTEGER NOT NULL,
                        `sub_page` INTEGER NOT NULL DEFAULT 0,
                        `sub_fraction` REAL NOT NULL DEFAULT 0,
                        `total_pages` INTEGER NOT NULL DEFAULT 0,
                        `story_title` TEXT NOT NULL,
                        `chapter_title` TEXT,
                        `is_manga` INTEGER NOT NULL DEFAULT 0,
                        `is_epub` INTEGER NOT NULL DEFAULT 0,
                        `created_at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_page_bookmarks_item_key` ON `page_bookmarks` (`item_key`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_page_bookmarks_created_at` ON `page_bookmarks` (`created_at`)")
            }
        }

        /** User-flagged non-chapter pages (exportable to Excel and hidden during reading). */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `flagged_pages` (
                        `id` TEXT NOT NULL,
                        `item_key` TEXT NOT NULL,
                        `target_mode` TEXT NOT NULL,
                        `target_id` TEXT NOT NULL,
                        `series_title` TEXT NOT NULL,
                        `chapter_title` TEXT,
                        `source_path` TEXT,
                        `media_type` TEXT NOT NULL,
                        `page_index` INTEGER NOT NULL,
                        `sub_page` INTEGER NOT NULL DEFAULT 0,
                        `total_pages` INTEGER NOT NULL DEFAULT 0,
                        `is_epub` INTEGER NOT NULL DEFAULT 0,
                        `reason` TEXT NOT NULL,
                        `note` TEXT,
                        `flagged_at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_flagged_pages_item_key` ON `flagged_pages` (`item_key`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_flagged_pages_item_key_page_index_sub_page` ON `flagged_pages` (`item_key`, `page_index`, `sub_page`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_flagged_pages_flagged_at` ON `flagged_pages` (`flagged_at`)")
            }
        }

        /** Learned perceptual hashes (`dHash`) of promo/credit/Discord pages across the library. */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `promo_fingerprints` (
                        `dhash` INTEGER NOT NULL,
                        `aspect_ratio` REAL NOT NULL,
                        `source` TEXT NOT NULL,
                        `label` TEXT,
                        `series_hint` TEXT,
                        `flag_id` TEXT,
                        `hit_count` INTEGER NOT NULL DEFAULT 1,
                        `created_at` INTEGER NOT NULL,
                        PRIMARY KEY(`dhash`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_promo_fingerprints_source` ON `promo_fingerprints` (`source`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_promo_fingerprints_created_at` ON `promo_fingerprints` (`created_at`)")
            }
        }

        /**
         * Hidden Yearly Recap telemetry: richer per-day reading behavior columns on `reading_log`,
         * 24-hour reading histogram (`reading_hourly_activity`), and idle-capped active reading
         * sessions (`reading_sessions`).
         */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `author` TEXT")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `category` TEXT")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `genres_json` TEXT")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `active_seconds` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `bookmarks_added` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `bookmark_jumps` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `zoom_uses` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `night_light_pages` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `unfolded_spread_pages` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `single_page_pages` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `offline_pages` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `offline_words` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `light_theme_pages` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `sepia_theme_pages` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reading_log` ADD COLUMN `dark_theme_pages` INTEGER NOT NULL DEFAULT 0")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reading_hourly_activity` (
                        `day` TEXT NOT NULL,
                        `hour` INTEGER NOT NULL,
                        `pages` INTEGER NOT NULL DEFAULT 0,
                        `words` INTEGER NOT NULL DEFAULT 0,
                        `active_seconds` INTEGER NOT NULL DEFAULT 0,
                        `updated_at` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`day`, `hour`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_hourly_activity_day` ON `reading_hourly_activity` (`day`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reading_sessions` (
                        `id` TEXT NOT NULL,
                        `sitting_id` TEXT NOT NULL,
                        `day` TEXT NOT NULL,
                        `day_of_week` INTEGER NOT NULL,
                        `start_hour` INTEGER NOT NULL,
                        `started_at` INTEGER NOT NULL,
                        `ended_at` INTEGER NOT NULL,
                        `active_seconds` INTEGER NOT NULL DEFAULT 0,
                        `item_key` TEXT NOT NULL,
                        `story_key` TEXT,
                        `story_title` TEXT,
                        `author` TEXT,
                        `category` TEXT,
                        `genres` TEXT NOT NULL,
                        `is_manga` INTEGER NOT NULL DEFAULT 0,
                        `pages` INTEGER NOT NULL DEFAULT 0,
                        `words` INTEGER NOT NULL DEFAULT 0,
                        `finished` INTEGER NOT NULL DEFAULT 0,
                        `night_light_pages` INTEGER NOT NULL DEFAULT 0,
                        `theme_id` TEXT,
                        `unfolded_spread_pages` INTEGER NOT NULL DEFAULT 0,
                        `offline_pages` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_sessions_day` ON `reading_sessions` (`day`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_sessions_sitting_id` ON `reading_sessions` (`sitting_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_sessions_story_key` ON `reading_sessions` (`story_key`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_sessions_started_at` ON `reading_sessions` (`started_at`)")
            }
        }

        /** The automatic promo-page scanners were removed; their learned page templates go too. */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `promo_fingerprints`")
            }
        }

        /**
         * Hidden pace & focus telemetry: per-chapter/page/book timing (`reading_chapter_timing`)
         * and uninterrupted foreground reading sessions per story (`reading_undisturbed_sessions`).
         */
        /** Personal speed records (best words/pages in a minute and an hour, per day) for recaps. */
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reading_records` (
                        `day` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `value` INTEGER NOT NULL DEFAULT 0,
                        `story_key` TEXT,
                        `story_title` TEXT,
                        `achieved_at` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`day`, `kind`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_records_day` ON `reading_records` (`day`)")
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reading_chapter_timing` (
                        `item_key` TEXT NOT NULL,
                        `chapter_index` INTEGER NOT NULL,
                        `story_key` TEXT,
                        `story_title` TEXT,
                        `item_title` TEXT,
                        `chapter_title` TEXT,
                        `is_manga` INTEGER NOT NULL DEFAULT 0,
                        `active_seconds` INTEGER NOT NULL DEFAULT 0,
                        `pages` INTEGER NOT NULL DEFAULT 0,
                        `timed_pages` INTEGER NOT NULL DEFAULT 0,
                        `page_dwell_ms` INTEGER NOT NULL DEFAULT 0,
                        `words` INTEGER NOT NULL DEFAULT 0,
                        `completed` INTEGER NOT NULL DEFAULT 0,
                        `completions` INTEGER NOT NULL DEFAULT 0,
                        `first_read_at` INTEGER NOT NULL DEFAULT 0,
                        `completed_at` INTEGER,
                        `last_read_at` INTEGER NOT NULL DEFAULT 0,
                        `day` TEXT NOT NULL,
                        PRIMARY KEY(`item_key`, `chapter_index`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_chapter_timing_story_key` ON `reading_chapter_timing` (`story_key`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_chapter_timing_day` ON `reading_chapter_timing` (`day`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reading_undisturbed_sessions` (
                        `id` TEXT NOT NULL,
                        `day` TEXT NOT NULL,
                        `story_key` TEXT NOT NULL,
                        `story_title` TEXT NOT NULL,
                        `is_manga` INTEGER NOT NULL DEFAULT 0,
                        `started_at` INTEGER NOT NULL,
                        `ended_at` INTEGER NOT NULL,
                        `duration_seconds` INTEGER NOT NULL DEFAULT 0,
                        `pages` INTEGER NOT NULL DEFAULT 0,
                        `words` INTEGER NOT NULL DEFAULT 0,
                        `chapters_completed` INTEGER NOT NULL DEFAULT 0,
                        `items_touched` INTEGER NOT NULL DEFAULT 1,
                        `end_reason` TEXT NOT NULL DEFAULT 'active',
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_undisturbed_sessions_day` ON `reading_undisturbed_sessions` (`day`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_undisturbed_sessions_story_key` ON `reading_undisturbed_sessions` (`story_key`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_undisturbed_sessions_started_at` ON `reading_undisturbed_sessions` (`started_at`)")
            }
        }

        fun create(context: Context): PaperDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                PaperDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                    MIGRATION_9_10,
                    MIGRATION_10_11,
                    MIGRATION_11_12,
                    MIGRATION_12_13,
                    MIGRATION_13_14,
                    MIGRATION_14_15,
                    MIGRATION_15_16,
                    MIGRATION_16_17
                )
                .build()
    }
}

fun SeriesEntity.toDomain(): SeriesModel = SeriesModel(
    localId = localId,
    title = title,
    createdAtEpochMillis = createdAt,
    remoteId = remoteId
)

fun SeriesModel.toEntity(): SeriesEntity = SeriesEntity(
    localId = localId,
    title = title,
    createdAt = createdAtEpochMillis,
    remoteId = remoteId
)

fun ChapterEntity.toDomain(): ChapterModel = ChapterModel(
    id = id,
    title = title,
    sortOrder = sortOrder,
    kind = ChapterKind.fromWire(kind),
    fileNames = fileNames,
    lastPosition = lastPosition,
    pageCount = pageCount,
    lastOpenedEpochMillis = lastOpened,
    addedAtEpochMillis = addedAt,
    mediaType = MediaType.fromWire(mediaType),
    remoteId = remoteId,
    storagePath = storagePath,
    seriesLocalId = seriesLocalId
)

fun ChapterModel.toEntity(): ChapterEntity = ChapterEntity(
    id = id,
    title = title,
    sortOrder = sortOrder,
    kind = kind.wireName,
    fileNames = fileNames,
    lastPosition = lastPosition,
    pageCount = pageCount,
    lastOpened = lastOpenedEpochMillis,
    addedAt = addedAtEpochMillis,
    mediaType = mediaType.wireName,
    remoteId = remoteId,
    storagePath = storagePath,
    seriesLocalId = seriesLocalId
)

fun ServerItemEntity.toDomain(): ServerItemModel = ServerItemModel(
    id = id,
    library = ServerLibrary.fromWire(library),
    kind = MediaType.fromWire(kind),
    relPath = relPath,
    // Some servers send broken book metadata (e.g. the cover's file path as the title).
    title = com.paper.reader.core.storage.EmbeddedTitle.forServerItem(title, relPath),
    author = com.paper.reader.core.storage.EmbeddedTitle.authorForServerItem(author, title),
    format = format,
    seriesId = seriesId,
    seriesName = seriesName,
    number = number,
    numberType = numberType,
    volume = volume,
    chapterTitle = chapterTitle,
    pages = pages,
    size = size,
    deleted = deleted,
    renamedTo = renamedTo,
    seq = seq,
    readMode = ReadMode.fromWire(readMode),
    streamPosition = streamPosition,
    streamPageCount = streamPageCount,
    streamOpenedEpochMillis = streamOpened,
    flagged = flagged,
    flagReason = flagReason,
    flaggedAtEpochMillis = flaggedAt,
    flagPendingSync = flagPendingSync
)

fun ServerItemModel.toEntity(): ServerItemEntity = ServerItemEntity(
    id = id,
    library = library.wireName,
    kind = kind.wireName,
    relPath = relPath,
    title = title,
    author = author,
    format = format,
    seriesId = seriesId,
    seriesName = seriesName,
    number = number,
    numberType = numberType,
    volume = volume,
    chapterTitle = chapterTitle,
    pages = pages,
    size = size,
    deleted = deleted,
    renamedTo = renamedTo,
    seq = seq,
    readMode = readMode?.wireName,
    streamPosition = streamPosition,
    streamPageCount = streamPageCount,
    streamOpened = streamOpenedEpochMillis,
    flagged = flagged,
    flagReason = flagReason,
    flaggedAt = flaggedAtEpochMillis,
    flagPendingSync = flagPendingSync
)

fun TitleMetadataEntity.toDomain(): TitleMetadataModel = TitleMetadataModel(
    key = targetKey,
    category = ContentCategory.fromWire(category),
    categoryUserSet = categoryUserSet,
    autoCategory = ContentCategory.fromWire(autoCategory),
    genres = GenreCatalog.normalizeAll(genres),
    genresUserSet = genresUserSet,
    directionOverride = directionOverride?.let { wire ->
        MangaDirection.entries.firstOrNull { it.wireName == wire }
    },
    layout = PageLayout.fromWire(pageLayout),
    updatedAtEpochMillis = updatedAt
)

fun TitleMetadataModel.toEntity(): TitleMetadataEntity = TitleMetadataEntity(
    targetKey = key,
    category = category?.wireName,
    categoryUserSet = categoryUserSet,
    autoCategory = autoCategory?.wireName,
    genres = genres,
    genresUserSet = genresUserSet,
    directionOverride = directionOverride?.wireName,
    pageLayout = layout?.wireName,
    updatedAt = updatedAtEpochMillis
)
