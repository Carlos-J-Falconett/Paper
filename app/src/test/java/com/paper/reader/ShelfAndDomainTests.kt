package com.paper.reader

import com.paper.reader.core.domain.ReadingDomainBuilder
import com.paper.reader.core.domain.ShelfDomainBuilder
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.NOT_CONNECTED_TO_SERVER_MESSAGE
import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ReadMode
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.model.ShelfFilter
import com.paper.reader.core.model.SpinePattern
import com.paper.reader.core.model.SpineStyleGenerator
import com.paper.reader.core.model.computeProgress
import com.paper.reader.core.model.resolveServerItemOpenTarget
import com.paper.reader.core.storage.CoverRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfAndDomainTests {

    @Test
    fun naturalStringOrder_sortsNumbersNaturally() {
        val input = listOf("Ch 10", "Ch 2", "Ch 1", "Ch 20", "Ch 3")
        val sorted = input.sortedWith(NaturalOrder.stringComparator)
        assertEquals(listOf("Ch 1", "Ch 2", "Ch 3", "Ch 10", "Ch 20"), sorted)
    }

    @Test
    fun serverItemOrder_volumeNullFirst_numberNullLast_duplicatesSeparate() {
        val items = listOf(
            serverItem(id = "v2c1", relPath = "S/v2/c1", volume = 2.0, number = 1.0),
            serverItem(id = "v1null", relPath = "S/v1/extra", volume = 1.0, number = null),
            serverItem(id = "v1c2b", relPath = "S/v1/c2_b", volume = 1.0, number = 2.0),
            serverItem(id = "v1c2a", relPath = "S/v1/c2_a", volume = 1.0, number = 2.0),
            serverItem(id = "vnullc1", relPath = "S/c1", volume = null, number = 1.0),
            serverItem(id = "v1c10", relPath = "S/v1/c10", volume = 1.0, number = 10.0)
        )
        val sortedIds = items.sortedWith(NaturalOrder.serverItemComparator).map { it.id }
        assertEquals(
            listOf("vnullc1", "v1c2a", "v1c2b", "v1c10", "v1null", "v2c1"),
            sortedIds
        )
    }

    @Test
    fun progressMath_zeroBasedAndClamped() {
        assertNull(computeProgress(null, 5, 10))
        assertNull(computeProgress(1000L, 0, 0))
        assertEquals(0.1f, computeProgress(1000L, 0, 10)!!, 0.001f)
        assertEquals(1.0f, computeProgress(1000L, 9, 10)!!, 0.001f)
        assertEquals(1.0f, computeProgress(1000L, 15, 10)!!, 0.001f)
    }

    @Test
    fun spineStyle_isDeterministicWithinBoundsAndPatternsOnlyOnLightFills() {
        val titles = listOf("Dune", "Berserk", "The Left Hand of Darkness", "One Piece", "Moby-Dick", "Vagabond")
        for (t in titles) {
            val a = SpineStyleGenerator.forTitle(t, pageCount = 320, chapterCount = 12, isManga = false)
            val b = SpineStyleGenerator.forTitle(t, pageCount = 320, chapterCount = 12, isManga = false)
            assertEquals(a, b)
            assertTrue("width=${a.widthDp}", a.widthDp in 20..44)
            assertTrue("height=${a.heightDp}", a.heightDp in 112..140)
            if (!a.isLightFill) {
                assertEquals(SpinePattern.NONE, a.pattern)
            }
        }
    }

    @Test
    fun shelfBuilder_downloadedServerItemAppearsOnceAndGroupsCorrectly() {
        val downloadedBook = ChapterModel(
            id = "ch-1",
            title = "Dune",
            sortOrder = 0,
            kind = ChapterKind.EPUB,
            fileNames = emptyList(),
            lastPosition = 3,
            pageCount = 10,
            lastOpenedEpochMillis = 5000L,
            addedAtEpochMillis = 1000L,
            mediaType = MediaType.BOOK,
            remoteId = "srv-dune",
            storagePath = "books/Dune.epub"
        )
        val serverItems = listOf(
            serverItem(id = "srv-dune", title = "Dune", format = "epub", kind = MediaType.BOOK),
            serverItem(id = "srv-neuromancer", title = "Neuromancer", format = "epub", kind = MediaType.BOOK, readMode = ReadMode.EPUB),
            serverItem(id = "srv-m1", title = "Ch 1", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "ser-berserk", seriesName = "Berserk", number = 1.0, format = "images", readMode = ReadMode.PAGES),
            serverItem(id = "srv-m2", title = "Ch 2", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "ser-berserk", seriesName = "Berserk", number = 2.0, format = "images", readMode = ReadMode.PAGES, flagged = true, flagReason = "Missing pages")
        )

        val allGroups = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = listOf(downloadedBook),
            serverItems = serverItems,
            filter = ShelfFilter.ALL,
            serverReachable = true
        )

        val allBooks = allGroups.flatMap { it.books }
        // Dune must appear exactly ONCE (not duplicated!)
        assertEquals(1, allBooks.count { it.title == "Dune" })
        assertFalse(allBooks.first { it.title == "Dune" }.isServerOnly)
        // Neuromancer appears as server-only
        assertTrue(allBooks.first { it.title == "Neuromancer" }.isServerOnly)
        // Berserk manga series collapses to ONE manga spine opening MangaContents and bubbles up flagged count
        val mangaSection = allGroups.firstOrNull { it.isMangaSection }
        assertNotNull(mangaSection)
        assertEquals(1, mangaSection!!.books.size)
        val berserk = mangaSection.books.first()
        assertEquals("Berserk", berserk.title)
        assertEquals("1–2", berserk.rangeLabel)
        assertTrue(berserk.openTarget is OpenTarget.MangaContents)
        assertTrue(berserk.isFlagged)
        assertEquals(1, berserk.flaggedChapterCount)

        val booksOnly = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = listOf(downloadedBook),
            serverItems = serverItems,
            filter = ShelfFilter.BOOKS,
            serverReachable = true
        )
        assertTrue(booksOnly.none { it.isMangaSection })
        assertEquals(2, booksOnly.flatMap { it.books }.size)

        val mangaOnly = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = listOf(downloadedBook),
            serverItems = serverItems,
            filter = ShelfFilter.MANGA,
            serverReachable = true
        )
        assertEquals(1, mangaOnly.size)
        assertTrue(mangaOnly.first().isMangaSection)
    }

    @Test
    fun packIntoShelfRows_emptyLibraryStillRendersAtLeastThreeRowsAndAddSlot() {
        val rows = ShelfDomainBuilder.packIntoShelfRows(emptyList(), availableRowWidthDp = 360)
        assertTrue(rows.size >= 3)
        assertEquals(1, rows.count { it.showAddSlot })
    }

    @Test
    fun readingBuilder_groupsSeriesAdvancesAt99PercentAndMovesFinalToFinished() {
        val items = listOf(
            // Series A: Ch 1 finished (100%) -> should show Up Next Ch 2
            serverItem(
                id = "a1", title = "A Ch 1", seriesId = "sa", seriesName = "Series A",
                kind = MediaType.COMIC, number = 1.0, format = "images", readMode = ReadMode.PAGES,
                streamPos = 19, streamCount = 20, streamOpened = 5000L
            ),
            serverItem(
                id = "a2", title = "A Ch 2", seriesId = "sa", seriesName = "Series A",
                kind = MediaType.COMIC, number = 2.0, format = "images", readMode = ReadMode.PAGES
            ),
            // Series B: final chapter 100% -> should appear under Finished
            serverItem(
                id = "b1", title = "B Ch 1", seriesId = "sb", seriesName = "Series B",
                kind = MediaType.COMIC, number = 1.0, format = "images", readMode = ReadMode.PAGES,
                streamPos = 9, streamCount = 10, streamOpened = 4000L
            )
        )

        val tab = ReadingDomainBuilder.build(
            localSeries = emptyList(),
            localChapters = emptyList(),
            serverItems = items,
            serverReachable = true
        )

        assertEquals(1, tab.continueReading.size)
        val rowA = tab.continueReading.first()
        assertEquals("Series A", rowA.storyTitle)
        assertTrue(rowA.isUpNext)
        assertEquals(OpenTarget.StreamPages("a2"), rowA.openTarget)

        assertEquals(1, tab.finished.size)
        assertEquals("Series B", tab.finished.first().storyTitle)
    }

    @Test
    fun openDecisionMatrix_matchesSpec() {
        val localCh = ChapterModel(
            id = "c1", title = "B", sortOrder = 0, kind = ChapterKind.PDF,
            fileNames = emptyList(), lastPosition = 0, pageCount = 10,
            lastOpenedEpochMillis = null, addedAtEpochMillis = 0L,
            mediaType = MediaType.BOOK, remoteId = "s1", storagePath = "books/B.pdf"
        )
        val pdfPages = serverItem(id = "s1", format = "pdf", readMode = ReadMode.PAGES)
        val epubStream = serverItem(id = "s2", format = "epub", readMode = ReadMode.EPUB)
        val txtDownloadOnly = serverItem(id = "s3", format = "txt", readMode = null)
        val mobiUnsupported = serverItem(id = "s4", format = "mobi", readMode = null)

        // Downloaded always opens local, even offline
        assertEquals(OpenTarget.LocalChapter("c1"), resolveServerItemOpenTarget(pdfPages, localCh, false))
        // Reachable streaming
        assertEquals(OpenTarget.StreamPages("s1"), resolveServerItemOpenTarget(pdfPages, null, true))
        assertEquals(OpenTarget.StreamEpub("s2"), resolveServerItemOpenTarget(epubStream, null, true))
        // Non-streamed supported downloads first
        assertEquals(OpenTarget.DownloadThenOpen("s3"), resolveServerItemOpenTarget(txtDownloadOnly, null, true))
        // Unsupported or unreachable -> Unavailable with accurate offline classification
        val unsupportedTarget = resolveServerItemOpenTarget(mobiUnsupported, null, true)
        assertTrue(unsupportedTarget is OpenTarget.Unavailable)
        assertFalse((unsupportedTarget as OpenTarget.Unavailable).isNotConnected)

        val offlineTarget = resolveServerItemOpenTarget(pdfPages, null, false)
        assertTrue(offlineTarget is OpenTarget.Unavailable)
        assertTrue((offlineTarget as OpenTarget.Unavailable).isNotConnected)
        assertEquals(NOT_CONNECTED_TO_SERVER_MESSAGE, offlineTarget.reason)
    }

    @Test
    fun offlineShelf_hidesUndownloadedServerBooksAndMangaAndKeepsLocalCopies() {
        val downloadedStandaloneBook = ChapterModel(
            id = "ch-dune",
            title = "Dune",
            sortOrder = 0,
            kind = ChapterKind.EPUB,
            fileNames = emptyList(),
            lastPosition = 1,
            pageCount = 10,
            lastOpenedEpochMillis = 5000L,
            addedAtEpochMillis = 1000L,
            mediaType = MediaType.BOOK,
            remoteId = "srv-dune",
            storagePath = "books/Dune.epub"
        )
        val localImportedBook = ChapterModel(
            id = "ch-local",
            title = "Local Notes",
            sortOrder = 0,
            kind = ChapterKind.PDF,
            fileNames = listOf("notes.pdf"),
            lastPosition = 0,
            pageCount = 20,
            lastOpenedEpochMillis = null,
            addedAtEpochMillis = 1000L,
            mediaType = MediaType.BOOK,
            remoteId = null,
            storagePath = "Local/notes.pdf"
        )
        val downloadedProseVol1 = ChapterModel(
            id = "ch-ln1",
            title = "Overlord Vol 1",
            sortOrder = 0,
            kind = ChapterKind.EPUB,
            fileNames = emptyList(),
            lastPosition = 0,
            pageCount = 120,
            lastOpenedEpochMillis = null,
            addedAtEpochMillis = 1200L,
            mediaType = MediaType.BOOK,
            remoteId = "srv-ln1",
            storagePath = "Overlord/v1.epub"
        )
        val downloadedMangaCh1 = ChapterModel(
            id = "ch-berserk-1",
            title = "Ch 1",
            sortOrder = 0,
            kind = ChapterKind.CBZ,
            fileNames = emptyList(),
            lastPosition = 5,
            pageCount = 30,
            lastOpenedEpochMillis = 6000L,
            addedAtEpochMillis = 1500L,
            mediaType = MediaType.COMIC,
            remoteId = "srv-b1",
            storagePath = "Berserk/ch1.cbz"
        )
        val serverItems = listOf(
            // Downloaded standalone server book -> stays visible offline
            serverItem(id = "srv-dune", title = "Dune", format = "epub", kind = MediaType.BOOK, readMode = ReadMode.EPUB),
            // Undownloaded standalone server book -> hidden offline
            serverItem(id = "srv-foundation", title = "Foundation", format = "epub", kind = MediaType.BOOK, readMode = ReadMode.EPUB),
            // Undownloaded standalone comic -> hidden offline
            serverItem(id = "srv-comic-one", title = "Akira One-Shot", library = ServerLibrary.MANGA, kind = MediaType.COMIC, format = "cbz", readMode = ReadMode.PAGES),
            // Partially downloaded prose series: Vol 1 downloaded, Vol 2 server-only
            serverItem(id = "srv-ln1", title = "Overlord Vol 1", format = "epub", kind = MediaType.BOOK, seriesId = "ser-ln", seriesName = "Overlord", number = 1.0, readMode = ReadMode.EPUB),
            serverItem(id = "srv-ln2", title = "Overlord Vol 2", format = "epub", kind = MediaType.BOOK, seriesId = "ser-ln", seriesName = "Overlord", number = 2.0, readMode = ReadMode.EPUB),
            // Undownloaded manga series -> hidden offline
            serverItem(id = "srv-m1", title = "Ch 1", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "ser-op", seriesName = "One Piece", number = 1.0, format = "images", readMode = ReadMode.PAGES),
            serverItem(id = "srv-m2", title = "Ch 2", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "ser-op", seriesName = "One Piece", number = 2.0, format = "images", readMode = ReadMode.PAGES),
            // Partially downloaded manga series (1 of 2 chapters downloaded) -> stays visible offline
            serverItem(id = "srv-b1", title = "Ch 1", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "ser-berserk", seriesName = "Berserk", number = 1.0, format = "cbz", readMode = ReadMode.PAGES),
            serverItem(id = "srv-b2", title = "Ch 2", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "ser-berserk", seriesName = "Berserk", number = 2.0, format = "cbz", readMode = ReadMode.PAGES)
        )

        val localChapters = listOf(downloadedStandaloneBook, localImportedBook, downloadedProseVol1, downloadedMangaCh1)

        val offlineGroups = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = localChapters,
            serverItems = serverItems,
            filter = ShelfFilter.ALL,
            serverReachable = false
        )
        val offlineTitles = offlineGroups.flatMap { it.books }.map { it.title }.toSet()
        assertEquals(setOf("Dune", "Local Notes", "Overlord Vol 1", "Berserk"), offlineTitles)

        val offlineBooks = offlineGroups.flatMap { it.books }
        assertTrue("No server-only entries may appear on offline shelves", offlineBooks.none { it.isServerOnly })

        val dune = offlineBooks.first { it.title == "Dune" }
        assertEquals(OpenTarget.LocalChapter("ch-dune"), dune.openTarget)
        assertNotNull(dune.coverSource)

        val berserk = offlineBooks.first { it.title == "Berserk" }
        assertTrue(berserk.openTarget is OpenTarget.MangaContents)
        assertEquals(1, berserk.chapterCount)
        assertTrue(berserk.subtitleMeta.orEmpty().contains("downloaded"))

        // Reconnecting to the server restores every undownloaded server book and manga automatically.
        val onlineGroups = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = localChapters,
            serverItems = serverItems,
            filter = ShelfFilter.ALL,
            serverReachable = true
        )
        val onlineTitles = onlineGroups.flatMap { it.books }.map { it.title }.toSet()
        assertEquals(
            setOf("Dune", "Local Notes", "Foundation", "Akira One-Shot", "Overlord Vol 1", "Overlord Vol 2", "One Piece", "Berserk"),
            onlineTitles
        )
    }

    @Test
    fun buildCatalogCoverTargets_cachesOneCoverPerComicSeriesAllProseBooksAndReadingItems() {
        val localImported = ChapterModel(
            id = "local-1", title = "Imported PDF", sortOrder = 0, kind = ChapterKind.PDF,
            fileNames = listOf("a.pdf"), lastPosition = 0, pageCount = 10,
            lastOpenedEpochMillis = null, addedAtEpochMillis = 1L, mediaType = MediaType.BOOK
        )
        val downloadedProse = ChapterModel(
            id = "dl-b1", title = "Dune", sortOrder = 0, kind = ChapterKind.EPUB,
            fileNames = emptyList(), lastPosition = 0, pageCount = 10,
            lastOpenedEpochMillis = null, addedAtEpochMillis = 2L, mediaType = MediaType.BOOK,
            remoteId = "b1", storagePath = "books/Dune.epub"
        )
        val mangaChapters = (1..15).map { num ->
            serverItem(
                id = "m-$num",
                title = "Ch $num",
                library = ServerLibrary.MANGA,
                kind = MediaType.COMIC,
                seriesId = "ser-berserk",
                seriesName = "Berserk",
                number = num.toDouble(),
                format = "images",
                readMode = ReadMode.PAGES,
                streamOpened = if (num == 12) 9999L else null
            )
        }
        val items = listOf(
            serverItem(id = "b1", title = "Dune", seriesId = "ser-dune", seriesName = "Dune", number = 1.0, format = "epub"),
            serverItem(id = "b2", title = "Dune Messiah", seriesId = "ser-dune", seriesName = "Dune", number = 2.0, format = "epub"),
            serverItem(id = "solo-1", title = "Neuromancer", format = "epub"),
            serverItem(id = "deleted-1", title = "Gone", format = "epub").copy(deleted = true)
        ) + mangaChapters

        val targets = CoverRepository.buildCatalogCoverTargets(
            serverItems = items,
            downloadedChapters = listOf(localImported, downloadedProse)
        )

        // Expected targets:
        // 1. Berserk comic series -> 1 SeriesFallback
        // 2. Berserk Ch 12 (streamOpened != null) -> 1 RemoteItem for Reading tab
        // 3. Dune (downloaded) -> 1 SeriesFallback(LocalChapter, RemoteItem)
        // 4. Dune Messiah -> 1 RemoteItem
        // 5. Neuromancer -> 1 RemoteItem
        // 6. Imported PDF -> 1 LocalChapter
        // Total = 6 (NOT 20!)
        assertEquals(6, targets.size)
        assertEquals(1, targets.count { it is CoverSource.SeriesFallback && it.cacheKey == "ms:ser-berserk" })
        assertTrue(targets.contains(CoverSource.RemoteItem("m-12", ServerLibrary.MANGA)))
        assertTrue(targets.contains(CoverSource.RemoteItem("b2", ServerLibrary.BOOKS)))
        assertTrue(targets.contains(CoverSource.RemoteItem("solo-1", ServerLibrary.BOOKS)))
        assertTrue(targets.contains(CoverSource.LocalChapter("local-1")))
        assertFalse(targets.any { it is CoverSource.RemoteItem && it.serverItemId == "deleted-1" })
    }

    private fun serverItem(
        id: String,
        title: String = id,
        library: ServerLibrary = ServerLibrary.BOOKS,
        kind: MediaType = MediaType.BOOK,
        relPath: String = "$id.pdf",
        format: String = "pdf",
        seriesId: String? = null,
        seriesName: String? = null,
        volume: Double? = null,
        number: Double? = null,
        readMode: ReadMode? = null,
        streamPos: Int = 0,
        streamCount: Int = 0,
        streamOpened: Long? = null,
        flagged: Boolean = false,
        flagReason: String? = null
    ) = ServerItemModel(
        id = id,
        library = library,
        kind = kind,
        relPath = relPath,
        title = title,
        format = format,
        seriesId = seriesId,
        seriesName = seriesName,
        volume = volume,
        number = number,
        readMode = readMode,
        streamPosition = streamPos,
        streamPageCount = streamCount,
        streamOpenedEpochMillis = streamOpened,
        flagged = flagged,
        flagReason = flagReason
    )
}
