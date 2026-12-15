package com.paper.reader

import androidx.compose.ui.geometry.Rect
import com.paper.reader.core.domain.BookshelfBackWall
import com.paper.reader.core.domain.BookshelfCabinetFrame
import com.paper.reader.core.domain.BookshelfColorPreset
import com.paper.reader.core.domain.BookshelfConfig
import com.paper.reader.core.domain.BookshelfConfigCodec
import com.paper.reader.core.domain.BookshelfContentFilter
import com.paper.reader.core.domain.BookshelfDensity
import com.paper.reader.core.domain.BookshelfLighting
import com.paper.reader.core.domain.BookshelfShadowDepth
import com.paper.reader.core.domain.BookshelfSmartFilter
import com.paper.reader.core.domain.DEFAULT_BOOKCASE_ID
import com.paper.reader.core.domain.DividerKind
import com.paper.reader.core.domain.MultiBookshelfSettings
import com.paper.reader.core.domain.ShelfDivider
import com.paper.reader.core.domain.ShelfDividerCodec
import com.paper.reader.core.domain.ShelfDomainBuilder
import com.paper.reader.core.domain.ShelfFaceOutMode
import com.paper.reader.core.domain.ShelfItem
import com.paper.reader.core.domain.ShelfSortMode
import com.paper.reader.core.domain.ShelfSpinePalette
import com.paper.reader.core.domain.computeSideBySideBookcaseCount
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.MetadataKeys
import com.paper.reader.core.model.ReadMode
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.model.ShelfFilter
import com.paper.reader.core.model.TitleMetadataModel
import com.paper.reader.feature.shelf.coverFlightPose
import com.paper.reader.feature.shelf.coverTiles
import com.paper.reader.feature.shelf.landingSections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookshelfFrameworkTests {

    @Test
    fun alphabeticalMixedSort_interleavesBooksAndMangaAlphabetically() {
        val items = listOf(
            // Prose books & series
            item(id = "b-dune", title = "Dune", kind = MediaType.BOOK, format = "epub", readMode = ReadMode.EPUB),
            item(id = "b-ak1", title = "Ascendance Vol 1", kind = MediaType.BOOK, seriesId = "s-asc", seriesName = "Ascendance", number = 1.0, format = "epub", readMode = ReadMode.EPUB),
            item(id = "b-ak2", title = "Ascendance Vol 2", kind = MediaType.BOOK, seriesId = "s-asc", seriesName = "Ascendance", number = 2.0, format = "epub", readMode = ReadMode.EPUB),
            item(id = "b-mist", title = "Mistborn", kind = MediaType.BOOK, format = "epub", readMode = ReadMode.EPUB),
            // Manga series
            item(id = "m-berserk", title = "Ch 1", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "s-ber", seriesName = "Berserk", number = 1.0),
            item(id = "m-vagabond", title = "Ch 1", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "s-vag", seriesName = "Vagabond", number = 1.0),
            item(id = "m-kaguya", title = "Ch 1", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "s-kag", seriesName = "Kaguya-sama", number = 1.0)
        )

        val byType = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = emptyList(),
            serverItems = items,
            filter = ShelfFilter.ALL,
            serverReachable = true,
            sortMode = ShelfSortMode.BY_TYPE
        )
        // By Type puts prose first, then comic sections at the end.
        assertEquals(listOf("Ascendance", "Dune", "Mistborn", "Manga"), byType.map { it.title })

        val mixed = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = emptyList(),
            serverItems = items,
            filter = ShelfFilter.ALL,
            serverReachable = true,
            sortMode = ShelfSortMode.ALPHABETICAL_MIXED
        )
        assertEquals(
            listOf("Ascendance", "Berserk", "Dune", "Kaguya-sama", "Mistborn", "Vagabond"),
            mixed.map { it.title }
        )
        assertTrue(mixed.none { it.isMangaSection })

        // Cover grid tiles also keep the single unified A–Z order without trailing manga sections.
        val (tiles, sections) = coverTiles(mixed)
        assertTrue(sections.isEmpty())
        assertEquals(
            listOf("Ascendance", "Berserk", "Dune", "Kaguya-sama", "Mistborn", "Vagabond"),
            tiles.map { it.label }
        )
    }

    @Test
    fun alphabeticalMixedSort_keepsSameTitleProseBeforeMangaWhenCrossMediaGroupingDisabled() {
        val items = listOf(
            item(id = "m-ov", title = "Ch 1", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "s-ov-m", seriesName = "Overlord", number = 1.0),
            item(id = "b-ov", title = "Vol 1", kind = MediaType.BOOK, seriesId = "s-ov-b", seriesName = "Overlord", number = 1.0, format = "epub", readMode = ReadMode.EPUB)
        )
        val mixed = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = emptyList(),
            serverItems = items,
            filter = ShelfFilter.ALL,
            serverReachable = true,
            sortMode = ShelfSortMode.ALPHABETICAL_MIXED,
            groupAcrossTypes = false
        )
        assertEquals(2, mixed.size)
        assertFalse(mixed[0].books.first().isManga)
        assertTrue(mixed[1].books.first().isManga)
    }

    @Test
    fun crossMediaSeries_groupedInAllTypes_andStrictlyFilteredByTypeWhenNarrowed() {
        val items = listOf(
            // Overlord Light Novels (2 main vols + 1 LN side story series)
            item(id = "ln-1", title = "Overlord Vol. 1", kind = MediaType.BOOK, seriesId = "s-ov-ln", seriesName = "Overlord", number = 1.0, format = "epub", readMode = ReadMode.EPUB),
            item(id = "ln-2", title = "Overlord Vol. 2", kind = MediaType.BOOK, seriesId = "s-ov-ln", seriesName = "Overlord", number = 2.0, format = "epub", readMode = ReadMode.EPUB),
            item(id = "ln-ss", title = "Overlord Short Stories Vol. 1", kind = MediaType.BOOK, seriesId = "s-ov-ln-ss", seriesName = "Overlord Short Stories", number = 1.0, format = "epub", readMode = ReadMode.EPUB),
            // Overlord Manga + Manga Spin-off
            item(id = "m-1", title = "Ch 1", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "s-ov-m", seriesName = "Overlord (Manga)", number = 1.0),
            item(id = "m-sp", title = "Ch 1", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "s-ov-m-sp", seriesName = "Overlord: The Undead King Oh!", number = 1.0),
            // Unrelated manga sharing a word (must NOT merge)
            item(id = "m-ber", title = "Ch 1", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "s-ber", seriesName = "Berserk", number = 1.0),
            item(id = "ln-bg", title = "Vol 1", kind = MediaType.BOOK, seriesId = "s-bg", seriesName = "Berserk of Gluttony", number = 1.0, format = "epub", readMode = ReadMode.EPUB)
        )
        val metadata = mapOf(
            MetadataKeys.remoteSeries("s-ov-ln") to TitleMetadataModel(MetadataKeys.remoteSeries("s-ov-ln"), ContentCategory.LIGHT_NOVEL),
            MetadataKeys.remoteSeries("s-ov-ln-ss") to TitleMetadataModel(MetadataKeys.remoteSeries("s-ov-ln-ss"), ContentCategory.LIGHT_NOVEL),
            MetadataKeys.remoteSeries("s-ov-m") to TitleMetadataModel(MetadataKeys.remoteSeries("s-ov-m"), ContentCategory.MANGA),
            MetadataKeys.remoteSeries("s-ov-m-sp") to TitleMetadataModel(MetadataKeys.remoteSeries("s-ov-m-sp"), ContentCategory.MANGA),
            MetadataKeys.remoteSeries("s-ber") to TitleMetadataModel(MetadataKeys.remoteSeries("s-ber"), ContentCategory.MANGA),
            MetadataKeys.remoteSeries("s-bg") to TitleMetadataModel(MetadataKeys.remoteSeries("s-bg"), ContentCategory.LIGHT_NOVEL)
        )

        // 1. All Types (By Type): Overlord LN + LN Side Stories + Manga + Manga Spin-off are ONE group!
        val allTypes = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = emptyList(),
            serverItems = items,
            filter = ShelfFilter.ALL,
            serverReachable = true,
            titleMetadata = metadata,
            sortMode = ShelfSortMode.BY_TYPE,
            groupAcrossTypes = true
        )
        val overlordAll = allTypes.single { it.title == "Overlord" }
        assertEquals(5, overlordAll.books.size)
        assertTrue(overlordAll.books.any { !it.isManga && it.serverItemId == "ln-1" })
        assertTrue(overlordAll.books.any { !it.isManga && it.serverItemId == "ln-ss" })
        assertTrue(overlordAll.books.any { it.isManga && it.remoteSeriesId == "s-ov-m" })
        assertTrue(overlordAll.books.any { it.isManga && it.remoteSeriesId == "s-ov-m-sp" })
        // Berserk (Manga) and Berserk of Gluttony (LN) stay separate!
        assertEquals(1, allTypes.single { it.title == "Berserk of Gluttony" }.books.size)
        assertEquals(listOf("Berserk"), allTypes.single { it.isMangaSection }.books.map { it.title })

        // Pull-out sections label Light Novel main, LN side story, Manga, and Manga spin-off clearly.
        val sections = landingSections(overlordAll.books)
        assertEquals("Overlord (Light Novel) · 2", sections[0].header)
        assertTrue(sections.any { it.header == "Manga" })

        // 2. Light Novel filter: ONLY Overlord Light Novels + Light Novel side stories (no Manga!)
        val lightNovelsOnly = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = emptyList(),
            serverItems = items,
            filter = ShelfFilter.ALL,
            serverReachable = true,
            titleMetadata = metadata,
            categoryFilter = ContentCategory.LIGHT_NOVEL,
            sortMode = ShelfSortMode.BY_TYPE,
            groupAcrossTypes = false
        )
        val overlordLn = lightNovelsOnly.single { it.title == "Overlord" }
        assertEquals(listOf("ln-1", "ln-2", "ln-ss"), overlordLn.books.map { it.serverItemId })
        assertTrue(overlordLn.books.none { it.isManga })

        // 3. Manga filter: ONLY Overlord Manga + Overlord Manga spin-off (no Light Novels!)
        val mangaOnly = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = emptyList(),
            serverItems = items,
            filter = ShelfFilter.ALL,
            serverReachable = true,
            titleMetadata = metadata,
            categoryFilter = ContentCategory.MANGA,
            sortMode = ShelfSortMode.BY_TYPE,
            groupAcrossTypes = false
        )
        val mangaTitles = mangaOnly.flatMap { it.books }.map { it.title }
        assertEquals(listOf("Berserk", "Overlord (Manga)", "Overlord: The Undead King Oh!"), mangaTitles)
        assertTrue(mangaOnly.flatMap { it.books }.all { it.isManga })
    }

    @Test
    fun crossMediaSeries_proseSpinOffJoinsMangaMainSeriesInAllTypes() {
        val items = listOf(
            item(id = "tg-m", title = "Ch 1", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "s-tg-m", seriesName = "Tokyo Ghoul", number = 1.0),
            item(id = "tg-ln", title = "Vol 1", kind = MediaType.BOOK, seriesId = "s-tg-ln", seriesName = "Tokyo Ghoul: Days", number = 1.0, format = "epub", readMode = ReadMode.EPUB)
        )
        val allTypes = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = emptyList(),
            serverItems = items,
            filter = ShelfFilter.ALL,
            serverReachable = true,
            groupAcrossTypes = true
        )
        val tg = allTypes.single { it.title == "Tokyo Ghoul" }
        assertEquals(2, tg.books.size)
        assertTrue(tg.books.any { it.isManga })
        assertTrue(tg.books.any { !it.isManga })
    }

    @Test
    fun contentFilter_splitsBooksAndMangaAcrossMultipleShelves() {
        val items = listOf(
            item(id = "b-dune", title = "Dune", kind = MediaType.BOOK, format = "epub", readMode = ReadMode.EPUB),
            item(id = "m-berserk", title = "Ch 1", library = ServerLibrary.MANGA, kind = MediaType.COMIC, seriesId = "s-ber", seriesName = "Berserk", number = 1.0)
        )
        val all = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = emptyList(),
            serverItems = items,
            filter = ShelfFilter.ALL,
            serverReachable = true,
            sortMode = ShelfSortMode.ALPHABETICAL_MIXED
        )

        val booksShelf = BookshelfContentFilter.BOOKS_AND_NOVELS.applyTo(all)
        val mangaShelf = BookshelfContentFilter.COMICS_AND_MANGA.applyTo(all)

        assertEquals(listOf("Dune"), booksShelf.flatMap { it.books }.map { it.title })
        assertEquals(listOf("Berserk"), mangaShelf.flatMap { it.books }.map { it.title })
    }

    @Test
    fun dividerCodec_legacyJsonWithoutBookcaseIdDefaultsToPrimaryBookcase() {
        val legacyJson = """[{"id":"d1","shelf":1,"offsetDp":48,"kind":{"type":"simple","color":"TEAL","label":"Favs"}}]"""
        val decoded = ShelfDividerCodec.decode(legacyJson)
        assertEquals(1, decoded.size)
        assertEquals(DEFAULT_BOOKCASE_ID, decoded.first().bookcaseId)

        val secondShelfDivider = ShelfDivider(
            id = "d2",
            shelf = 0,
            offsetDp = 120,
            kind = DividerKind.Simple(),
            bookcaseId = "shelf_manga"
        )
        val roundTripped = ShelfDividerCodec.decode(ShelfDividerCodec.encode(listOf(decoded.first(), secondShelfDivider)))
        assertEquals(listOf(DEFAULT_BOOKCASE_ID, "shelf_manga"), roundTripped.map { it.bookcaseId })
    }

    @Test
    fun bookshelfConfigCodec_roundTripsMultiBookshelfSettingsAndCustomColors() {
        val original = MultiBookshelfSettings(
            bookcases = listOf(
                BookshelfConfig(
                    id = DEFAULT_BOOKCASE_ID,
                    name = "Books",
                    styleName = "WARM_OAK",
                    customColorArgb = BookshelfColorPreset.CHERRY.argb,
                    sortMode = ShelfSortMode.ALPHABETICAL_MIXED,
                    contentFilter = BookshelfContentFilter.BOOKS_AND_NOVELS
                ),
                BookshelfConfig(
                    id = "shelf_2",
                    name = "Manga",
                    styleName = "MIDNIGHT_STUDY",
                    customColorArgb = BookshelfColorPreset.FOREST.argb,
                    sortMode = ShelfSortMode.BY_TYPE,
                    contentFilter = BookshelfContentFilter.COMICS_AND_MANGA
                )
            ),
            sideBySideOnWide = true
        )
        val decoded = BookshelfConfigCodec.decode(BookshelfConfigCodec.encode(original))
        assertNotNull(decoded)
        assertEquals(original, decoded)
    }

    @Test
    fun computeSideBySideCount_adaptsToPhoneFoldableAndTablet() {
        // Single bookshelf -> always 1
        assertEquals(1, computeSideBySideBookcaseCount(availableWidthDp = 700, isWide = true, bookcaseCount = 1, sideBySideEnabled = true))
        // Disabled -> always 1
        assertEquals(1, computeSideBySideBookcaseCount(availableWidthDp = 700, isWide = true, bookcaseCount = 2, sideBySideEnabled = false))
        // Narrow cover screen / regular phone -> 1
        assertEquals(1, computeSideBySideBookcaseCount(availableWidthDp = 380, isWide = false, bookcaseCount = 2, sideBySideEnabled = true))
        // Z Fold unfolded inner screen (~670 dp) -> 2 side-by-side
        assertEquals(2, computeSideBySideBookcaseCount(availableWidthDp = 670, isWide = true, bookcaseCount = 2, sideBySideEnabled = true))
        assertEquals(2, computeSideBySideBookcaseCount(availableWidthDp = 670, isWide = true, bookcaseCount = 4, sideBySideEnabled = true))
        // Wide tablet (>= 860 dp) -> up to 3 side-by-side
        assertEquals(3, computeSideBySideBookcaseCount(availableWidthDp = 960, isWide = true, bookcaseCount = 3, sideBySideEnabled = true))
        assertEquals(3, computeSideBySideBookcaseCount(availableWidthDp = 960, isWide = true, bookcaseCount = 5, sideBySideEnabled = true))
    }

    @Test
    fun shelfCustomization_allConfigFieldsRoundTripCleanly() {
        val full = MultiBookshelfSettings(
            bookcases = listOf(
                BookshelfConfig(
                    id = DEFAULT_BOOKCASE_ID,
                    name = "Showcase",
                    styleName = "DARK_WALNUT",
                    customColorArgb = BookshelfColorPreset.FOREST.argb,
                    sortMode = ShelfSortMode.RECENTLY_READ,
                    contentFilter = BookshelfContentFilter.ALL,
                    lighting = BookshelfLighting.GALLERY_COOL,
                    shadowDepth = BookshelfShadowDepth.DEEP,
                    eveningWarmth = true,
                    backWall = BookshelfBackWall.BRICK,
                    cabinetFrame = BookshelfCabinetFrame.ARCHED_ALCOVE,
                    density = BookshelfDensity.SHOWCASE,
                    faceOutMode = ShelfFaceOutMode.FIRST_OF_SERIES,
                    faceOutBookIds = setOf("s:1", "ms:2"),
                    naturalLean = true,
                    horizontalStacks = true,
                    spinePalette = ShelfSpinePalette.COVER_MATCHED,
                    showReadingCues = true,
                    smartFilter = BookshelfSmartFilter.FAVORITES,
                    genreFilter = "Fantasy",
                    pinnedGroupIds = setOf("gs:1"),
                    showRowLabels = true
                )
            ),
            sideBySideOnWide = true
        )
        val decoded = BookshelfConfigCodec.decode(BookshelfConfigCodec.encode(full))
        assertEquals(full, decoded)

        // Legacy saved JSON referencing the removed GLASS_DOORS frame falls back to NONE cleanly.
        val legacyJson = BookshelfConfigCodec.encode(full).replace("\"ARCHED_ALCOVE\"", "\"GLASS_DOORS\"")
        val legacyDecoded = BookshelfConfigCodec.decode(legacyJson)
        assertNotNull(legacyDecoded)
        assertEquals(BookshelfCabinetFrame.NONE, legacyDecoded!!.primary.cabinetFrame)
    }

    @Test
    fun faceOutBookFlight_staysFrontFacingThroughoutPullOutAndReturn() {
        val shelfCover = Rect(left = 40f, top = 300f, right = 112f, bottom = 408f)
        val landingSlot = Rect(left = 100f, top = 80f, right = 240f, bottom = 290f)
        for (p in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            val pose = coverFlightPose(
                progress = p,
                coverRect = shelfCover,
                slotRect = landingSlot,
                bookWpx = 140f,
                bookHpx = 210f,
                endScale = 1f,
                arcPx = 56f
            )
            assertNotNull(pose)
            assertEquals("Cover must remain facing front (0°) at progress=$p", 0f, pose!!.turn, 0.001f)
        }
        val startPose = coverFlightPose(0f, shelfCover, landingSlot, 140f, 210f, 1f, 56f)!!
        assertEquals(shelfCover.left, startPose.x, 0.5f)
        assertEquals(shelfCover.top, startPose.y, 0.5f)
    }

    @Test
    fun packIntoShelfRows_supportsDensityFaceOutHorizontalStacksAndRowLabels() {
        val items = listOf(
            item(id = "b1", title = "Alpha", kind = MediaType.BOOK, format = "epub", readMode = ReadMode.EPUB),
            item(id = "b2", title = "Beta", kind = MediaType.BOOK, format = "epub", readMode = ReadMode.EPUB),
            item(id = "b3", title = "Gamma", kind = MediaType.BOOK, format = "epub", readMode = ReadMode.EPUB),
            item(id = "b4", title = "Delta", kind = MediaType.BOOK, format = "epub", readMode = ReadMode.EPUB)
        )
        val groups = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = emptyList(),
            serverItems = items,
            filter = ShelfFilter.ALL,
            serverReachable = true
        )

        // Horizontal stacks fold consecutive standalone books into ShelfItem.Stack
        val stackedRows = ShelfDomainBuilder.packIntoShelfRows(
            groups = groups,
            availableRowWidthDp = 360,
            horizontalStacks = true
        )
        assertTrue(stackedRows.first().items.any { it is ShelfItem.Stack })
        assertEquals("A – G", stackedRows.first().rowIndexLabel)

        // Face-out mode marks books in segment.faceOutIds and widens them
        val faceOutRows = ShelfDomainBuilder.packIntoShelfRows(
            groups = groups,
            availableRowWidthDp = 360,
            density = BookshelfDensity.COMPACT,
            faceOutMode = ShelfFaceOutMode.ALL_COVERS
        )
        val firstSeg = faceOutRows.first().segments.first()
        assertTrue(firstSeg.books.all { it.id in firstSeg.faceOutIds })
        assertEquals(BookshelfDensity.COMPACT.scale, firstSeg.densityScale, 0.001f)
    }

    @Test
    fun smartFilters_filterReadingFinishedFavoritesAndCustomPicks() {
        val items = listOf(
            item(id = "b-unread", title = "Unread Book", kind = MediaType.BOOK, format = "epub", readMode = ReadMode.EPUB),
            ServerItemModel(
                id = "b-reading", library = ServerLibrary.BOOKS, relPath = "Reading", title = "Reading Book",
                kind = MediaType.BOOK, format = "epub", readMode = ReadMode.EPUB,
                pages = 100, streamPosition = 40, streamPageCount = 100, streamOpenedEpochMillis = 5000L, seq = 2L
            ),
            ServerItemModel(
                id = "b-done", library = ServerLibrary.BOOKS, relPath = "Done", title = "Finished Book",
                kind = MediaType.BOOK, format = "epub", readMode = ReadMode.EPUB,
                pages = 100, streamPosition = 99, streamPageCount = 100, streamOpenedEpochMillis = 9000L, seq = 3L
            )
        )
        val groups = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = emptyList(),
            serverItems = items,
            filter = ShelfFilter.ALL,
            serverReachable = true,
            sortMode = ShelfSortMode.RECENTLY_READ
        )
        // Recently Read puts Finished Book (9000) before Reading Book (5000) before Unread
        assertEquals(listOf("Finished Book", "Reading Book", "Unread Book"), groups.map { it.title })

        val reading = ShelfDomainBuilder.applySmartFilter(groups, BookshelfSmartFilter.CURRENTLY_READING)
        assertEquals(listOf("Reading Book"), reading.map { it.title })

        val finished = ShelfDomainBuilder.applySmartFilter(groups, BookshelfSmartFilter.FINISHED)
        assertEquals(listOf("Finished Book"), finished.map { it.title })

        val unread = ShelfDomainBuilder.applySmartFilter(groups, BookshelfSmartFilter.UNREAD)
        assertEquals(listOf("Unread Book"), unread.map { it.title })

        val favs = ShelfDomainBuilder.applySmartFilter(groups, BookshelfSmartFilter.FAVORITES, favoriteBookIds = setOf("s:b-unread"))
        assertEquals(listOf("Unread Book"), favs.map { it.title })

        val custom = ShelfDomainBuilder.applySmartFilter(groups, BookshelfSmartFilter.CUSTOM_PICKED, pinnedGroupIds = setOf("gi:b-done"))
        assertEquals(listOf("Finished Book"), custom.map { it.title })
    }

    private fun item(
        id: String,
        title: String,
        library: ServerLibrary = ServerLibrary.BOOKS,
        kind: MediaType = MediaType.BOOK,
        seriesId: String? = null,
        seriesName: String? = null,
        number: Double? = null,
        format: String = "images",
        readMode: ReadMode = ReadMode.PAGES
    ) = ServerItemModel(
        id = id,
        library = library,
        relPath = "${seriesName ?: title}/$title",
        title = title,
        kind = kind,
        format = format,
        readMode = readMode,
        seriesId = seriesId,
        seriesName = seriesName,
        number = number,
        seq = 1L
    )
}
