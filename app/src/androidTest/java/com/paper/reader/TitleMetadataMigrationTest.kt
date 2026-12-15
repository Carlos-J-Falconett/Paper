package com.paper.reader

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.paper.reader.core.database.PaperDatabase
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** v2 → v3 adds `title_metadata` and keeps the existing catalog rows. Uses its own database file. */
@RunWith(AndroidJUnit4::class)
class TitleMetadataMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        PaperDatabase::class.java
    )

    @Test
    fun migrate2To3_keepsServerItemsAndAddsMetadataTable() {
        val name = "title-metadata-migration-test"
        helper.createDatabase(name, 2).use { db ->
            db.execSQL(
                """
                INSERT INTO server_items (id, library, kind, rel_path, title, format, size, deleted, seq,
                    stream_position, stream_page_count, flagged, flag_pending_sync)
                VALUES ('x1', 'manga', 'comic', 'BERSERK/Chapter 1', 'Chapter 1', 'images', 0, 0, 1, 3, 20, 1, 0)
                """.trimIndent()
            )
        }
        val db = helper.runMigrationsAndValidate(name, 3, true, PaperDatabase.MIGRATION_2_3)
        db.query("SELECT stream_position, flagged FROM server_items WHERE id = 'x1'").use { c ->
            c.moveToFirst()
            assertEquals(3, c.getInt(0))
            assertEquals(1, c.getInt(1))
        }
        db.execSQL(
            "INSERT INTO title_metadata (target_key, category, category_user_set, genres) VALUES ('rs:BERSERK', 'comic', 1, '[\"Horror\"]')"
        )
        db.query("SELECT category, genres_user_set FROM title_metadata").use { c ->
            c.moveToFirst()
            assertEquals("comic", c.getString(0))
            assertEquals(0, c.getInt(1))
        }
        db.close()
    }

    @Test
    fun migrate3To4_addsPageLayoutAndKeepsTags() {
        val name = "title-metadata-migration-test-4"
        helper.createDatabase(name, 3).use { db ->
            db.execSQL(
                "INSERT INTO title_metadata (target_key, auto_category, genres, direction_override) " +
                    "VALUES ('rs:x', 'manhwa', '[\"Romance\"]', 'leftToRight')"
            )
        }
        val db = helper.runMigrationsAndValidate(name, 4, true, PaperDatabase.MIGRATION_3_4)
        db.query("SELECT auto_category, direction_override, page_layout FROM title_metadata").use { c ->
            c.moveToFirst()
            assertEquals("manhwa", c.getString(0))
            assertEquals("leftToRight", c.getString(1))
            assertEquals(true, c.isNull(2))
        }
        db.close()
    }

    @Test
    fun migrate4To5_addsSourceRefsAndKeepsCatalog() {
        val name = "source-refs-migration-test-5"
        helper.createDatabase(name, 4).use { db ->
            db.execSQL(
                """
                INSERT INTO server_items (id, library, kind, rel_path, title, format, size, deleted, seq,
                    stream_position, stream_page_count, flagged, flag_pending_sync)
                VALUES ('x1', 'books', 'book', 'A/B.epub', 'B', 'epub', 10, 0, 1, 4, 9, 0, 0)
                """.trimIndent()
            )
        }
        val db = helper.runMigrationsAndValidate(name, 5, true, PaperDatabase.MIGRATION_4_5)
        db.query("SELECT stream_position FROM server_items WHERE id = 'x1'").use { c ->
            c.moveToFirst()
            assertEquals(4, c.getInt(0))
        }
        db.execSQL(
            "INSERT INTO source_item_refs (item_id, account_id, remote_id, format) VALUES ('ext:a:1', 'a', '1', 'cbz')"
        )
        db.query("SELECT COUNT(*) FROM source_item_refs WHERE account_id = 'a'").use { c ->
            c.moveToFirst()
            assertEquals(1, c.getInt(0))
        }
        db.close()
    }
}
