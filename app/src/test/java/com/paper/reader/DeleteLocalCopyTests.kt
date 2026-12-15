package com.paper.reader

import com.paper.reader.core.domain.downloadedChaptersForRemoteSeries
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.ui.DELETE_CONFIRMATION_WORD
import com.paper.reader.core.ui.isDeleteConfirmationMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteLocalCopyTests {

    @Test
    fun typedDeleteConfirmation_requiresExactWordCaseInsensitiveAndTrimmed() {
        assertEquals("delete", DELETE_CONFIRMATION_WORD)
        assertTrue(isDeleteConfirmationMatch("delete"))
        assertTrue(isDeleteConfirmationMatch("DELETE"))
        assertTrue(isDeleteConfirmationMatch("Delete"))
        assertTrue(isDeleteConfirmationMatch("  DeLeTe \n"))

        assertFalse(isDeleteConfirmationMatch(""))
        assertFalse(isDeleteConfirmationMatch("   "))
        assertFalse(isDeleteConfirmationMatch("del"))
        assertFalse(isDeleteConfirmationMatch("delet"))
        assertFalse(isDeleteConfirmationMatch("deleted"))
        assertFalse(isDeleteConfirmationMatch("delete book"))
        assertFalse(isDeleteConfirmationMatch("remove"))
    }

    @Test
    fun downloadedChaptersForRemoteSeries_tracksOnlyServerDownloadedChaptersForThatSeries() {
        val seriesA = SeriesModel(
            localId = "local-series-a",
            title = "Series A",
            createdAtEpochMillis = 1L,
            remoteId = "remote-series-a"
        )
        val serverItems = listOf(
            serverItem(id = "srv-a-1", seriesId = "remote-series-a"),
            serverItem(id = "srv-a-2", seriesId = "remote-series-a"),
            serverItem(id = "srv-a-old", seriesId = "remote-series-a", deleted = true),
            serverItem(id = "srv-b-1", seriesId = "remote-series-b")
        )

        // When nothing is downloaded from the server, delete-local-copy must stay disabled (empty).
        val localOnlyBook = chapter(
            id = "local-import-1",
            remoteId = null,
            storagePath = "Local/book.epub",
            seriesLocalId = null
        )
        val missingPathServerChapter = chapter(
            id = "broken-1",
            remoteId = "srv-a-1",
            storagePath = null,
            seriesLocalId = seriesA.localId
        )
        assertTrue(
            downloadedChaptersForRemoteSeries(
                remoteSeriesId = "remote-series-a",
                allChapters = listOf(localOnlyBook, missingPathServerChapter),
                allServerItems = serverItems,
                allSeries = listOf(seriesA)
            ).isEmpty()
        )

        // Downloaded chapters for Series A (including one soft-deleted on server but still in shell)
        // are included, while Series B and local-only imports are excluded.
        val dlA1 = chapter(
            id = "ch-a-1",
            remoteId = "srv-a-1",
            storagePath = "Series A/ch1.cbz",
            seriesLocalId = seriesA.localId
        )
        val dlADeletedOnServer = chapter(
            id = "ch-a-old",
            remoteId = "srv-a-old",
            storagePath = "Series A/old.cbz",
            seriesLocalId = seriesA.localId
        )
        val dlB1 = chapter(
            id = "ch-b-1",
            remoteId = "srv-b-1",
            storagePath = "Series B/ch1.cbz",
            seriesLocalId = "local-series-b"
        )

        val matchedA = downloadedChaptersForRemoteSeries(
            remoteSeriesId = "remote-series-a",
            allChapters = listOf(localOnlyBook, dlA1, dlADeletedOnServer, dlB1),
            allServerItems = serverItems,
            allSeries = listOf(seriesA)
        )
        assertEquals(setOf("ch-a-1", "ch-a-old"), matchedA.map { it.id }.toSet())

        val matchedB = downloadedChaptersForRemoteSeries(
            remoteSeriesId = "remote-series-b",
            allChapters = listOf(localOnlyBook, dlA1, dlADeletedOnServer, dlB1),
            allServerItems = serverItems,
            allSeries = listOf(seriesA)
        )
        assertEquals(listOf("ch-b-1"), matchedB.map { it.id })

        // Unrelated series with no downloads returns empty.
        assertTrue(
            downloadedChaptersForRemoteSeries(
                remoteSeriesId = "remote-series-c",
                allChapters = listOf(localOnlyBook, dlA1, dlADeletedOnServer, dlB1),
                allServerItems = serverItems,
                allSeries = listOf(seriesA)
            ).isEmpty()
        )
    }

    private fun serverItem(
        id: String,
        seriesId: String,
        deleted: Boolean = false
    ) = ServerItemModel(
        id = id,
        library = ServerLibrary.MANGA,
        kind = MediaType.COMIC,
        relPath = "$seriesId/$id.cbz",
        title = id,
        format = "cbz",
        seriesId = seriesId,
        seriesName = seriesId,
        deleted = deleted
    )

    private fun chapter(
        id: String,
        remoteId: String?,
        storagePath: String?,
        seriesLocalId: String?
    ) = ChapterModel(
        id = id,
        title = id,
        sortOrder = 0,
        kind = ChapterKind.CBZ,
        fileNames = listOf("$id.cbz"),
        lastPosition = 0,
        pageCount = 20,
        lastOpenedEpochMillis = null,
        addedAtEpochMillis = 1L,
        mediaType = MediaType.COMIC,
        remoteId = remoteId,
        storagePath = storagePath,
        seriesLocalId = seriesLocalId
    )
}
