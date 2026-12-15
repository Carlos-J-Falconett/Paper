package com.paper.reader

import com.paper.reader.core.database.PageBookmarkDao
import com.paper.reader.core.database.PageBookmarkEntity
import com.paper.reader.core.domain.PageBookmark
import com.paper.reader.core.domain.PageBookmarkRepository
import com.paper.reader.core.domain.ReadingDelta
import com.paper.reader.core.domain.ReadingTracker
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ReadMode
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.storage.LocalEpubPackage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageBookmarksTests {

    private class FakePageBookmarkDao : PageBookmarkDao {
        private val items = MutableStateFlow<List<PageBookmarkEntity>>(emptyList())

        override fun observeAll(): Flow<List<PageBookmarkEntity>> =
            items.map { it.sortedByDescending { e -> e.createdAt } }

        override fun observeForItem(itemKey: String): Flow<List<PageBookmarkEntity>> =
            items.map { list ->
                list.filter { it.itemKey == itemKey }
                    .sortedWith(compareBy<PageBookmarkEntity> { it.pageIndex }.thenBy { it.subPage })
            }

        override suspend fun findExact(itemKey: String, pageIndex: Int, subPage: Int): PageBookmarkEntity? =
            items.value.firstOrNull { it.itemKey == itemKey && it.pageIndex == pageIndex && it.subPage == subPage }

        override suspend fun upsert(entity: PageBookmarkEntity) {
            items.value = items.value.filterNot { it.id == entity.id } + entity
        }

        override suspend fun deleteById(id: String) {
            items.value = items.value.filterNot { it.id == id }
        }
    }

    @Test
    fun toggleBookmark_addsRemovesAndAllowsMultiplePagesPerItem() = runBlocking {
        val dao = FakePageBookmarkDao()
        val repo = PageBookmarkRepository(dao, CoroutineScope(Dispatchers.Unconfined))

        val added1 = repo.toggleBookmark(
            itemKey = "s:ch105",
            targetMode = PageBookmarkRepository.MODE_STREAM_PAGES,
            targetId = "ch105",
            pageIndex = 13,
            subPage = 0,
            subFraction = 0f,
            totalPages = 22,
            storyTitle = "One Piece",
            chapterTitle = "Ch. 105",
            isManga = true,
            isEpub = false
        )
        assertTrue(added1)

        val added2 = repo.toggleBookmark(
            itemKey = "s:ch105",
            targetMode = PageBookmarkRepository.MODE_STREAM_PAGES,
            targetId = "ch105",
            pageIndex = 19,
            subPage = 0,
            subFraction = 0f,
            totalPages = 22,
            storyTitle = "One Piece",
            chapterTitle = "Ch. 105",
            isManga = true,
            isEpub = false
        )
        assertTrue(added2)
        assertEquals(listOf(13, 19), repo.observeForItem("s:ch105").first().map { it.pageIndex })

        // Toggling page 13 again removes only page 13.
        val added1Again = repo.toggleBookmark(
            itemKey = "s:ch105",
            targetMode = PageBookmarkRepository.MODE_STREAM_PAGES,
            targetId = "ch105",
            pageIndex = 13,
            subPage = 0,
            subFraction = 0f,
            totalPages = 22,
            storyTitle = "One Piece",
            chapterTitle = "Ch. 105",
            isManga = true,
            isEpub = false
        )
        assertFalse(added1Again)
        assertEquals(listOf(19), repo.observeForItem("s:ch105").first().map { it.pageIndex })
    }

    @Test
    fun pageBookmarkLabels_formatMangaEpubAndStandaloneBooksCleanly() {
        val manga = PageBookmark(
            id = "1", itemKey = "s:m1", targetMode = "stream_pages", targetId = "m1",
            pageIndex = 13, totalPages = 22, storyTitle = "Berserk", chapterTitle = "Ch. 105",
            isManga = true, isEpub = false, createdAtEpochMillis = 1L
        )
        assertEquals("Page 14 / 22", manga.pageLabel)
        assertEquals("Ch. 105 · Page 14 / 22", manga.displaySubtitle)

        val epub = PageBookmark(
            id = "2", itemKey = "s:e1", targetMode = "stream_epub", targetId = "e1",
            pageIndex = 3, subPage = 6, subFraction = 0.35f, totalPages = 18,
            storyTitle = "Overlord", chapterTitle = "Overlord",
            isManga = false, isEpub = true, createdAtEpochMillis = 2L
        )
        assertEquals("Ch. 4 · Page 7 / 18", epub.pageLabel)
        // Duplicate chapterTitle matching storyTitle is omitted cleanly.
        assertEquals("Ch. 4 · Page 7 / 18", epub.displaySubtitle)
    }

    @Test
    fun itemKeyAndTargetResolution_shareKeyAcrossStreamAndDownloadAndPreserveExactPage() {
        val downloaded = ChapterModel(
            id = "loc-1", title = "Overlord Vol. 1", sortOrder = 0, kind = ChapterKind.EPUB,
            fileNames = emptyList(), lastPosition = 0, pageCount = 12, lastOpenedEpochMillis = 100L,
            addedAtEpochMillis = 50L, mediaType = MediaType.BOOK, remoteId = "srv-ov1"
        )
        val serverEpub = ServerItemModel(
            id = "srv-ov1", library = ServerLibrary.BOOKS, relPath = "Overlord/v1.epub",
            title = "Overlord Vol. 1", kind = MediaType.BOOK, format = "epub", readMode = ReadMode.EPUB
        )
        val serverManga = ServerItemModel(
            id = "srv-m1", library = ServerLibrary.MANGA, relPath = "Berserk/ch1",
            title = "Ch. 1", kind = MediaType.COMIC, format = "images", readMode = ReadMode.PAGES
        )

        // Same stable key whether streaming or downloaded.
        assertEquals("s:srv-ov1", PageBookmarkRepository.itemKeyFor(OpenTarget.StreamEpub("srv-ov1"), null))
        assertEquals("s:srv-ov1", PageBookmarkRepository.itemKeyFor(OpenTarget.LocalChapter("loc-1"), downloaded))

        val epubBm = PageBookmark(
            id = "bm1", itemKey = "s:srv-ov1", targetMode = "stream_epub", targetId = "srv-ov1",
            pageIndex = 4, subPage = 5, subFraction = 0.5f, totalPages = 11,
            storyTitle = "Overlord", isManga = false, isEpub = true, createdAtEpochMillis = 1L
        )
        // Prefers downloaded local chapter with exact spine index + subFraction.
        val resolvedDownloaded = PageBookmarkRepository.resolveOpenTarget(
            bookmark = epubBm,
            localChapters = listOf(downloaded),
            serverItems = listOf(serverEpub),
            serverReachable = false
        )
        assertEquals(OpenTarget.LocalChapter("loc-1", initialPage = 4, initialSubFraction = 0.5f), resolvedDownloaded)

        // Falls back to streaming manga at exact page when online.
        val mangaBm = PageBookmark(
            id = "bm2", itemKey = "s:srv-m1", targetMode = "stream_pages", targetId = "srv-m1",
            pageIndex = 17, totalPages = 24, storyTitle = "Berserk", chapterTitle = "Ch. 1",
            isManga = true, isEpub = false, createdAtEpochMillis = 2L
        )
        val resolvedOnline = PageBookmarkRepository.resolveOpenTarget(
            bookmark = mangaBm,
            localChapters = emptyList(),
            serverItems = listOf(serverManga),
            serverReachable = true
        )
        assertEquals(OpenTarget.StreamPages("srv-m1", initialPage = 17), resolvedOnline)

        // Offline & undownloaded returns Unavailable(isNotConnected = true).
        val resolvedOffline = PageBookmarkRepository.resolveOpenTarget(
            bookmark = mangaBm,
            localChapters = emptyList(),
            serverItems = listOf(serverManga),
            serverReachable = false
        )
        assertTrue(resolvedOffline is OpenTarget.Unavailable && resolvedOffline.isNotConnected)
    }

    @Test
    fun epubSubFraction_clampsSafely() {
        assertEquals(0f, PageBookmarkRepository.epubSubFraction(0, 1), 0.001f)
        assertEquals(0f, PageBookmarkRepository.epubSubFraction(0, 10), 0.001f)
        assertEquals(0.5f, PageBookmarkRepository.epubSubFraction(5, 11), 0.001f)
        assertEquals(1f, PageBookmarkRepository.epubSubFraction(9, 10), 0.001f)
    }

    @Test
    fun readingTracker_onJumpSkipsPagesAndWordsWhileTrackingSubsequentProgress() {
        val deltas = mutableListOf<ReadingDelta>()
        val tracker = ReadingTracker(onRead = { deltas += it })

        // User opens a brand-new book at Chapter 1, Page 1 (progress ~5%).
        tracker.onPage(index = 0, count = 0, words = 250, progress = 0.05f)
        assertTrue(deltas.isEmpty())

        // User already read chapters 1–9 before installing Paper, so they fast-forward to Chapter 10 (progress 50%).
        tracker.onJump(index = 0, progress = 0.50f)
        assertTrue("Jumping to Chapter 10 must not log any pages or words", deltas.isEmpty())

        // Even jumping 1 chapter ahead must never log any pages or words.
        tracker.onJump(index = 0, progress = 0.55f)
        assertTrue(deltas.isEmpty())

        // Now user actually reads one page forward in Chapter 11 -> ONLY that 1 page & its 310 words are logged,
        // starting from the jumped progress (0.55 -> 0.56).
        tracker.onPage(index = 1, count = 0, words = 310, progress = 0.56f)
        assertEquals(1, deltas.size)
        assertEquals(1, deltas.first().pages)
        assertEquals(310, deltas.first().words)
        assertEquals(0.55f, deltas.first().startProgress, 0.001f)
        assertEquals(0.56f, deltas.first().progress, 0.001f)
    }

    @Test
    fun epubTocParsers_extractChapterTitlesFromNavXhtmlAndNcx() {
        val navXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
              <body>
                <nav epub:type="toc">
                  <ol>
                    <li><a href="text/ch01.xhtml">Chapter 1: Departure</a></li>
                    <li><a href="text/ch02.xhtml#top">Chapter 2: The Forest</a></li>
                  </ol>
                </nav>
              </body>
            </html>
        """.trimIndent().toByteArray()
        val navTitles = LocalEpubPackage.parseNavXhtmlTitles("OEBPS/nav.xhtml", navXml)
        assertEquals("Chapter 1: Departure", navTitles["OEBPS/text/ch01.xhtml"])
        assertEquals("Chapter 2: The Forest", navTitles["OEBPS/text/ch02.xhtml"])

        val ncxXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/">
              <navMap>
                <navPoint id="p1"><navLabel><text>Prologue</text></navLabel><content src="ch00.xhtml"/></navPoint>
                <navPoint id="p2"><navLabel><text>Chapter 10: Finale</text></navLabel><content src="ch10.xhtml#sec1"/></navPoint>
              </navMap>
            </ncx>
        """.trimIndent().toByteArray()
        val ncxTitles = LocalEpubPackage.parseNcxTitles("OPS/toc.ncx", ncxXml)
        assertEquals("Prologue", ncxTitles["OPS/ch00.xhtml"])
        assertEquals("Chapter 10: Finale", ncxTitles["OPS/ch10.xhtml"])
    }
}
