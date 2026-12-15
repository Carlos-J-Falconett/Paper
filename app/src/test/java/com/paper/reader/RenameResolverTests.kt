package com.paper.reader

import com.paper.reader.core.domain.RenameAction
import com.paper.reader.core.domain.RenameResolver
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RenameResolverTests {

    @Test
    fun multiHopRenameChain_relinksAndMovesToFinalTarget() {
        val chapter = downloadedChapter("ch1", remoteId = "id-1", storagePath = "manga/S/old.cbz", lastPos = 14)
        val serverItems = listOf(
            item("id-1", deleted = true, renamedTo = "id-2", relPath = "S/old", format = "images"),
            item("id-2", deleted = true, renamedTo = "id-3", relPath = "S/mid", format = "images"),
            item("id-3", deleted = false, renamedTo = null, relPath = "S/final", format = "images")
        )

        val actions = RenameResolver.computeActions(listOf(chapter), serverItems)
        assertEquals(1, actions.size)
        val action = actions.single() as RenameAction.RelinkAndMove
        assertEquals("id-3", action.targetItem.id)
        assertEquals("S/final.cbz", action.newStoragePath)
        assertEquals(14, action.chapter.lastPosition)
    }

    @Test
    fun renameCycle_terminatesSafelyWithoutHanging() {
        val chapter = downloadedChapter("ch1", remoteId = "a", storagePath = "books/a.pdf")
        val serverItems = listOf(
            item("a", deleted = true, renamedTo = "b", relPath = "a.pdf", format = "pdf"),
            item("b", deleted = true, renamedTo = "a", relPath = "b.pdf", format = "pdf")
        )

        val actions = RenameResolver.computeActions(listOf(chapter), serverItems)
        assertTrue(actions.isEmpty())
    }

    @Test
    fun handRenameFallback_matchesSameSeriesNumberVolumeOnlyWhenUnlinked() {
        val chapter = downloadedChapter("ch1", remoteId = "old", storagePath = "manga/S/ch1.cbz")
        val serverItems = listOf(
            item("old", deleted = true, renamedTo = null, seriesId = "ser1", volume = 1.0, number = 5.0, relPath = "S/ch5", format = "images"),
            item("new", deleted = false, renamedTo = null, seriesId = "ser1", volume = 1.0, number = 5.0, relPath = "S/Chapter 05", format = "images")
        )

        val actions = RenameResolver.computeActions(listOf(chapter), serverItems)
        assertEquals(1, actions.size)
        val relink = actions.single() as RenameAction.RelinkAndMove
        assertEquals("new", relink.targetItem.id)
        assertEquals("S/Chapter 05.cbz", relink.newStoragePath)
    }

    @Test
    fun collisionWithAlreadyDownloadedTarget_keepsMoreRecentlyOpenedProgress() {
        val oldChapter = downloadedChapter("ch-old", remoteId = "old", storagePath = "books/old.pdf", lastPos = 42, lastOpened = 9000L)
        val newChapter = downloadedChapter("ch-new", remoteId = "new", storagePath = "books/new.pdf", lastPos = 3, lastOpened = 1000L)
        val serverItems = listOf(
            item("old", deleted = true, renamedTo = "new", library = ServerLibrary.BOOKS, relPath = "old.pdf", format = "pdf"),
            item("new", deleted = false, renamedTo = null, library = ServerLibrary.BOOKS, relPath = "new.pdf", format = "pdf")
        )

        val actions = RenameResolver.computeActions(listOf(oldChapter, newChapter), serverItems)
        assertEquals(1, actions.size)
        val merge = actions.single() as RenameAction.MergeCollision
        assertEquals("ch-old", merge.winnerChapter.id)
        assertEquals(42, merge.winnerChapter.lastPosition)
        assertEquals("ch-new", merge.loserChapter.id)
    }

    @Test
    fun plainServerDeletion_neverDeletesDownloadedChapter() {
        val chapter = downloadedChapter("ch1", remoteId = "gone", storagePath = "books/gone.pdf")
        val serverItems = listOf(
            item("gone", deleted = true, renamedTo = null, library = ServerLibrary.BOOKS, relPath = "gone.pdf", format = "pdf")
        )
        val actions = RenameResolver.computeActions(listOf(chapter), serverItems)
        assertTrue(actions.isEmpty())
    }

    private fun downloadedChapter(
        id: String,
        remoteId: String,
        storagePath: String,
        lastPos: Int = 0,
        lastOpened: Long? = null
    ) = ChapterModel(
        id = id,
        title = id,
        sortOrder = 0,
        kind = ChapterKind.CBZ,
        fileNames = emptyList(),
        lastPosition = lastPos,
        pageCount = 50,
        lastOpenedEpochMillis = lastOpened,
        addedAtEpochMillis = 100L,
        mediaType = MediaType.COMIC,
        remoteId = remoteId,
        storagePath = storagePath
    )

    private fun item(
        id: String,
        deleted: Boolean,
        renamedTo: String?,
        relPath: String,
        format: String,
        library: ServerLibrary = ServerLibrary.MANGA,
        seriesId: String? = null,
        volume: Double? = null,
        number: Double? = null
    ) = ServerItemModel(
        id = id,
        library = library,
        kind = if (library == ServerLibrary.MANGA) MediaType.COMIC else MediaType.BOOK,
        relPath = relPath,
        title = id,
        format = format,
        seriesId = seriesId,
        volume = volume,
        number = number,
        deleted = deleted,
        renamedTo = renamedTo
    )
}
