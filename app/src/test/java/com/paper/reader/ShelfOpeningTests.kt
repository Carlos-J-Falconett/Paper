package com.paper.reader

import com.paper.reader.core.domain.ShelfBook
import com.paper.reader.core.model.BookPaging
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.SpineStyleGenerator
import com.paper.reader.core.storage.SnapshotLayout
import com.paper.reader.feature.shelf.ShelfOpening
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class ShelfOpeningTests {
    private fun chapter(id: String, order: Int, opened: Long?, position: Int = 0) = ChapterModel(
        id = id, title = "Ch $order", sortOrder = order, kind = ChapterKind.CBZ, fileNames = listOf("$id.cbz"),
        lastPosition = position, pageCount = 10, lastOpenedEpochMillis = opened, addedAtEpochMillis = 0,
        mediaType = MediaType.COMIC, seriesLocalId = "series"
    )

    private val seriesBook = ShelfBook(
        id = "series",
        title = "Series",
        spineTitle = "Series",
        isManga = true,
        style = SpineStyleGenerator.forTitle("Series", isManga = true),
        openTarget = OpenTarget.MangaContents("series", isRemote = false),
        localSeriesId = "series"
    )

    @Test
    fun resumeIndex_picksLatestOrNextAfterFinishedOrFirst() {
        assertNull(ShelfOpening.resumeIndex(emptyList()))
        assertEquals(0, ShelfOpening.resumeIndex(listOf(null to null, null to null)))
        assertEquals(1, ShelfOpening.resumeIndex(listOf(5L to 1f, 9L to 0.4f, null to null)))
        assertEquals(2, ShelfOpening.resumeIndex(listOf(5L to 0.2f, 9L to 1f, null to null)))
        // The last chapter finished: stay on it.
        assertEquals(1, ShelfOpening.resumeIndex(listOf(5L to 1f, 9L to 1f)))
    }

    @Test
    fun seriesCover_resumesTheChapter_butContentsButtonKeepsTheList() {
        val chapters = listOf(chapter("a", 0, opened = 10, position = 9), chapter("b", 1, opened = 20, position = 3), chapter("c", 2, null))

        val resumed = ShelfOpening.resolve(seriesBook, toContents = false, chapters, emptyList(), serverReachable = true)
        assertEquals(OpenTarget.LocalChapter("b"), resumed.target)
        assertEquals(listOf("c:b"), resumed.snapshotKeys)

        val contents = ShelfOpening.resolve(seriesBook, toContents = true, chapters, emptyList(), serverReachable = true)
        assertEquals(seriesBook.openTarget, contents.target)
    }

    @Test
    fun emptySeries_fallsBackToContents() {
        val resolved = ShelfOpening.resolve(seriesBook, toContents = false, emptyList(), emptyList(), serverReachable = true)
        assertEquals(seriesBook.openTarget, resolved.target)
        assertNull(ShelfOpening.targetKey(resolved.target))
    }

    @Test
    fun stripColumn_isNarrowOnlyOnWideScreens() {
        assertEquals(1f, ShelfOpening.stripWidthFraction(1080, 2400, wideScreen = false))
        assertEquals(0.68f * 2208 / 1768, ShelfOpening.stripWidthFraction(1768, 2208, wideScreen = true), 0.001f)
    }

    @Test
    fun readingMode_followsSettingsNotTheKindOfTitle() {
        val novel = seriesBook.copy(isManga = false)
        assertEquals(ShelfOpening.ReadingMode(scrolls = true, rightToLeft = false),
            ShelfOpening.readingMode(novel, BookPaging.SCROLL, MangaDirection.RIGHT_TO_LEFT))
        assertEquals(ShelfOpening.ReadingMode(scrolls = false, rightToLeft = false),
            ShelfOpening.readingMode(novel, BookPaging.PAGE_FLIP, MangaDirection.RIGHT_TO_LEFT))
        // A comic without its own direction reads the way the global setting says.
        assertEquals(ShelfOpening.ReadingMode(scrolls = false, rightToLeft = false),
            ShelfOpening.readingMode(seriesBook, BookPaging.PAGE_FLIP, MangaDirection.LEFT_TO_RIGHT))
        assertEquals(ShelfOpening.ReadingMode(scrolls = true, rightToLeft = false),
            ShelfOpening.readingMode(seriesBook, BookPaging.PAGE_FLIP, MangaDirection.TOP_TO_BOTTOM))
        assertEquals(ShelfOpening.ReadingMode(scrolls = false, rightToLeft = true),
            ShelfOpening.readingMode(seriesBook, BookPaging.SCROLL, MangaDirection.RIGHT_TO_LEFT))
    }

    @Test
    fun snapshotMatches_dropsShotsFromAnotherReadingMode() {
        val paged = ShelfOpening.ReadingMode(scrolls = false, rightToLeft = true)
        val scrolling = ShelfOpening.ReadingMode(scrolls = true, rightToLeft = false)
        assertTrue(ShelfOpening.snapshotMatches(SnapshotLayout.PAGE, paged, spreads = false))
        assertTrue(ShelfOpening.snapshotMatches(SnapshotLayout.SPREAD, paged, spreads = true))
        assertFalse(ShelfOpening.snapshotMatches(SnapshotLayout.SPREAD, paged, spreads = false))
        assertFalse(ShelfOpening.snapshotMatches(SnapshotLayout.STRIP, paged, spreads = true))
        assertFalse(ShelfOpening.snapshotMatches(SnapshotLayout.PAGE, scrolling, spreads = true))
        assertTrue(ShelfOpening.snapshotMatches(SnapshotLayout.STRIP, scrolling, spreads = true))
    }

    @Test
    fun contentsEntries_localSeriesInOrderWithLastOpenedHighlighted() {
        val entries = ShelfOpening.contentsEntries(
            OpenTarget.MangaContents("series", isRemote = false),
            listOf(chapter("b", 2, opened = 50L), chapter("a", 1, opened = 90L), chapter("c", 3, opened = null)),
            emptyList()
        )
        assertEquals(listOf("Ch 1", "Ch 2", "Ch 3"), entries.titles)
        assertEquals(0, entries.currentIndex)
    }

    @Test
    fun contentsWindow_startsAtOneUnlessTheCurrentChapterWouldBeCutOff() {
        assertEquals(0 until 5, ShelfOpening.contentsWindow(count = 5, current = 4, rows = 10))
        assertEquals(0 until 10, ShelfOpening.contentsWindow(count = 40, current = 3, rows = 10))
        // Chapter 31 of 40 on a 10-row page: shown about a third of the way down.
        assertEquals(27 until 37, ShelfOpening.contentsWindow(count = 40, current = 30, rows = 10))
        assertEquals(30 until 40, ShelfOpening.contentsWindow(count = 40, current = 39, rows = 10))
        assertTrue(ShelfOpening.contentsWindow(count = 0, current = null, rows = 10).isEmpty())
    }

    @Test
    fun contentsDeal_foldsALongFinishedRunLikeTheContentsScreen() {
        val done = (1..6).map { chapter("d$it", it, opened = it.toLong(), position = 9) }
        val reading = chapter("r", 7, opened = 100L, position = 2)
        val next = chapter("n", 8, opened = null)
        val deal = ShelfOpening.contentsDeal("Series", OpenTarget.MangaContents("series", isRemote = false), done + reading + next, emptyList())
        assertEquals(8, deal.chapterCount)
        assertEquals(6, deal.collapsedCompleted)
        assertEquals(listOf("Ch 7", "Ch 8"), deal.cards.map { it.title })
        assertTrue(deal.cards[0].isCurrent)
        assertFalse(deal.cards[1].isCurrent)

        // A short finished run stays in the list.
        val short = ShelfOpening.contentsDeal("Series", OpenTarget.MangaContents("series", isRemote = false), done.take(2) + reading, emptyList())
        assertEquals(0, short.collapsedCompleted)
        assertEquals(3, short.cards.size)
    }
}
