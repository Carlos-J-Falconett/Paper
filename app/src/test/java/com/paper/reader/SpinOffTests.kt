package com.paper.reader

import com.paper.reader.core.domain.ShelfDomainBuilder
import com.paper.reader.core.domain.SpinOffs
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.model.ShelfFilter
import com.paper.reader.core.domain.SpinOffs.Candidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpinOffTests {
    private fun s(title: String, author: String? = null) = Candidate("k:$title", title, author, isSeries = true)

    @Test
    fun spinOffsFromTheLibraryAreRecognised() {
        assertTrue(SpinOffs.isSpinOff(s("7th Time Loop", "Touko Amekawa"), s("7th Time Loop Short Stories", "Touko Amekawa")))
        assertTrue(SpinOffs.isSpinOff(s("THE BREAKER"), s("THE BREAKER - NEW WAVES")))
        assertTrue(SpinOffs.isSpinOff(s("My Dress-Up Darling"), s("My Dress-Up Darling XOXO!")))
        assertTrue(SpinOffs.isSpinOff(s("Tokyo Ghoul"), s("Tokyo Ghoul:re")))
        assertTrue(SpinOffs.isSpinOff(s("Is It Wrong to Pick Up Girls in a Dungeon?"), s("Is It Wrong to Pick Up Girls in a Dungeon? On the Side: Sword Oratoria")))
        assertTrue(SpinOffs.isSpinOff(s("Overlord"), s("Overlord: The Undead King Oh!")))
    }

    @Test
    fun unrelatedSeriesThatShareAWordStayApart() {
        assertFalse(SpinOffs.isSpinOff(s("Berserk"), s("Berserk of Gluttony")))
        assertFalse(SpinOffs.isSpinOff(s("The Boxer"), s("The Boxer Rebellion")))
        assertFalse(SpinOffs.isSpinOff(s("Berserk", "Kentaro Miura"), s("Berserk: of Gluttony", "Isshiki Ichika")))
        assertFalse(SpinOffs.isSpinOff(s("One Piece"), s("One Punch Man")))
        assertFalse(SpinOffs.isSpinOff(s("Noblesse"), s("Noblesse")))
        assertFalse(SpinOffs.isSpinOff(s("Solo Leveling"), s("Solo Levelling Ragnarok")))
    }

    @Test
    fun singleBooksCanBeSpinOffsButNotMainSeries() {
        val book = Candidate("b", "7th Time Loop Short Stories", null, isSeries = false)
        assertTrue(SpinOffs.isSpinOff(s("7th Time Loop"), book))
        assertFalse(SpinOffs.isSpinOff(book, s("7th Time Loop Short Stories Extra")))
    }

    @Test
    fun spinOffsOfSpinOffsJoinTheMainSeriesAndCanBeSeparated() {
        val main = s("Re:Zero")
        val ex = s("Re:Zero Ex")
        val exSide = s("Re:Zero Ex Side Story")
        val parents = SpinOffs.parents(listOf(main, ex, exSide))
        assertEquals(main.key, parents[ex.key])
        assertEquals(main.key, parents[exSide.key])
        val apart = SpinOffs.parents(listOf(main, ex), separated = setOf(ex.key))
        assertFalse(ex.key in apart)
        assertEquals(main.key, SpinOffs.separatedParents(listOf(main, ex), setOf(ex.key))[ex.key])
    }

    private fun item(id: String, series: String, seriesId: String, title: String, library: ServerLibrary, author: String? = null, n: Double? = null) =
        ServerItemModel(
            id = id, library = library, kind = if (library == ServerLibrary.MANGA) MediaType.COMIC else MediaType.BOOK,
            relPath = "$series/$title", title = title, author = author, format = if (library == ServerLibrary.MANGA) "cbz" else "epub",
            seriesId = seriesId, seriesName = series, number = n
        )

    private val library = listOf(
        item("v1", "7th Time Loop", "main", "7th Time Loop Vol. 1", ServerLibrary.BOOKS, "Touko Amekawa", 1.0),
        item("v2", "7th Time Loop", "main", "7th Time Loop Vol. 2", ServerLibrary.BOOKS, "Touko Amekawa", 2.0),
        item("ss", "7th Time Loop Short Stories", "short", "7th Time Loop Short Story Collection", ServerLibrary.BOOKS, "Touko Amekawa"),
        item("b1", "THE BREAKER", "breaker", "THE BREAKER 1", ServerLibrary.MANGA, n = 1.0),
        item("n1", "THE BREAKER - NEW WAVES", "waves", "THE BREAKER - NEW WAVES 1", ServerLibrary.MANGA, n = 1.0),
        item("a1", "Another Manga", "another", "Another Manga 1", ServerLibrary.MANGA, n = 1.0)
    )

    @Test
    fun bookSpinOffsShareTheirMainSeriesShelfGroup() {
        val groups = ShelfDomainBuilder.buildGroups(emptyList(), emptyList(), library, ShelfFilter.ALL, serverReachable = true)
        val loop = groups.single { it.title == "7th Time Loop" }
        assertEquals(listOf("v1", "v2", "ss"), loop.books.map { it.serverItemId })
        assertEquals(1, loop.spinOffCount)
        assertEquals("7th Time Loop", loop.books.last().spinOffOf)
        assertTrue(groups.none { it.title == "7th Time Loop Short Stories" })
    }

    @Test
    fun mangaSpinOffsSitRightAfterTheirMainSeries() {
        val groups = ShelfDomainBuilder.buildGroups(emptyList(), emptyList(), library, ShelfFilter.ALL, serverReachable = true)
        // Each type is its own section; the spin-off stays in its main series' section.
        val sections = groups.filter { it.isMangaSection }
        val manga = sections.flatMap { it.books }
        assertEquals(listOf("Another Manga", "THE BREAKER", "THE BREAKER - NEW WAVES"), manga.map { it.title })
        assertEquals("ms:breaker", manga.last().spinOffParentKey)
        assertEquals(1, sections.count { s -> s.books.any { it.title.startsWith("THE BREAKER") } })
    }

    @Test
    fun aSeparatedSpinOffGetsItsOwnShelfAgain() {
        val groups = ShelfDomainBuilder.buildGroups(
            emptyList(), emptyList(), library, ShelfFilter.ALL, serverReachable = true,
            separatedSpinOffs = setOf("gs:short")
        )
        assertEquals(2, groups.single { it.title == "7th Time Loop" }.books.size)
        val apart = groups.single { it.title == "7th Time Loop Short Stories" }
        assertEquals("7th Time Loop", apart.books.single().separatedFrom)
    }

    @Test
    fun sideSeriesInsideOneFolderAreFound() {
        val danmachi = listOf(
            "DanMachi - Familia Chronicle - Volume 01 [Yen Press][Kobo].epub",
            "DanMachi - Minor Myths and Legends - Volume 01 [Yen Press].epub",
            "DanMachi - Sword Oratoria - Volume 01 [Yen Press][Kobo].epub",
            "DanMachi - Volume 01 [Yen Press][Kindle-Kobo].epub",
            "DanMachi - Volume 02 [Yen Press]{v2}[Kobo].epub",
            "Danmachi Vol. 10.epub",
            "Is It Wrong to Try to Pick Up Girls in a Dungeon On the Side - Sword Oratoria - Volume 15 [Yen On].epub"
        )
        assertEquals(
            listOf("Familia Chronicle", "Minor Myths and Legends", "Sword Oratoria", null, null, null, "Sword Oratoria"),
            SpinOffs.sideSeriesLabels("Danmachi", danmachi)
        )
        val mushoku = listOf(
            "Mushoku Tensei - A Journey of Two Lifetimes [Seven Seas][Kobo].epub",
            "Mushoku Tensei - Redundant Reincarnation - Volume 01 [Seven Seas][Kobo].epub",
            "Mushoku Tensei - Volume 01 [Seven Seas]{v2}[Kobo].epub",
            "Mushoku Tensei - Volume 02 [Seven Seas]{v2}[Kobo].epub"
        )
        assertEquals(
            listOf("A Journey of Two Lifetimes", "Redundant Reincarnation", null, null),
            SpinOffs.sideSeriesLabels("Mushoko Tensei", mushoku)
        )
        val index = listOf(
            "A Certain Magical Index - Volume 13 [Yen Press][Kobo].epub",
            "A Certain Magical Index - Volume 13.5 - SS1 [Yen Press][Kobo].epub",
            "A Certain Magical Index NT - Volume 01 [Yen Press][Kobo].epub",
            "A Certain Magical Index - Volume 14 [Yen Press][Kobo].epub"
        )
        assertEquals(listOf(null, "Short Stories", "NT", null), SpinOffs.sideSeriesLabels("A Certain Magical Index", index))
    }

    @Test
    fun plainSeriesFoldersHaveNoSideSeries() {
        val overlord = listOf(
            "Overlord Vol. 15 - The Half-Elf God-kin Part I.epub",
            "Overlord v01 - The Undead King [Yen Press] [LuCaZ] {r3}.epub",
            "Overlord v05 - The Men of the Kingdom (Part I) [Yen Press] [LuCaZ] {r2}.epub"
        )
        assertEquals(listOf(null, null, null), SpinOffs.sideSeriesLabels("Overlord", overlord))
        val inept = listOf(
            "Though I Am An Inept Villainess - Volume 10 [Seven Seas Entertainment].epub",
            "Though I am an Inept Villainess - Volume 01 [Seven Seas][Kobo].epub"
        )
        assertEquals(listOf(null, null), SpinOffs.sideSeriesLabels("Though I am an Inept Villainess", inept))
        val loop = listOf("7th Time Loop Vol. 1.epub", "7th Time Loop Vol. 2.epub")
        assertEquals(listOf(null, null), SpinOffs.sideSeriesLabels("7th Time Loop", loop))
        val boss = listOf("A Wild Last Boss Appeared - Volume 01 [J-Novel Club][Premium].epub", "A Wild Last Boss Appeared - Volume 02 [J-Novel Club][Premium].epub")
        assertEquals(listOf(null, null), SpinOffs.sideSeriesLabels("A Wild Last Boss Appeared", boss))
    }

    @Test
    fun sideSeriesInOneFolderComeAfterTheMainVolumes() {
        fun d(id: String, file: String, n: Double) = ServerItemModel(
            id = id, library = ServerLibrary.BOOKS, kind = MediaType.BOOK, relPath = "Danmachi/$file", title = id,
            format = "epub", seriesId = "dm", seriesName = "Danmachi", number = n, volume = n
        )
        val items = listOf(
            d("so1", "DanMachi - Sword Oratoria - Volume 01 [Yen Press].epub", 1.0),
            d("m1", "DanMachi - Volume 01 [Yen Press].epub", 1.0),
            d("fc1", "DanMachi - Familia Chronicle - Volume 01 [Yen Press].epub", 1.0),
            d("m2", "DanMachi - Volume 02 [Yen Press].epub", 2.0),
            d("so2", "DanMachi - Sword Oratoria - Volume 02 [Yen Press].epub", 2.0)
        )
        val group = ShelfDomainBuilder.buildGroups(emptyList(), emptyList(), items, ShelfFilter.ALL, serverReachable = true).single()
        assertEquals(listOf("m1", "m2", "fc1", "so1", "so2"), group.books.map { it.serverItemId })
        assertEquals(2, group.spinOffCount)
        val so2 = group.books.last()
        assertEquals("Sword Oratoria", so2.spinOffName)
        assertEquals(2, so2.seriesIndex)
        assertEquals(2, so2.seriesTotal)
        val apart = ShelfDomainBuilder.buildGroups(
            emptyList(), emptyList(), items, ShelfFilter.ALL, serverReachable = true,
            separatedSpinOffs = setOf("gs:dm#Sword Oratoria")
        )
        assertEquals(listOf("Danmachi", "Danmachi: Sword Oratoria"), apart.map { it.title })
        assertEquals("Danmachi", apart.last().books.first().separatedFrom)
    }
}
