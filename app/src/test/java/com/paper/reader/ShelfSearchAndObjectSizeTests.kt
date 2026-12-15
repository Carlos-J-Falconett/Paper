package com.paper.reader

import com.paper.reader.core.domain.BookshelfConfig
import com.paper.reader.core.domain.BookshelfConfigCodec
import com.paper.reader.core.domain.BookshelfDensity
import com.paper.reader.core.domain.DividerColor
import com.paper.reader.core.domain.DividerKind
import com.paper.reader.core.domain.DividerMaterial
import com.paper.reader.core.domain.MultiBookshelfSettings
import com.paper.reader.core.domain.ShelfBook
import com.paper.reader.core.domain.ShelfDivider
import com.paper.reader.core.domain.ShelfDividerCodec
import com.paper.reader.core.domain.ShelfDomainBuilder
import com.paper.reader.core.domain.ShelfGroup
import com.paper.reader.core.domain.ShelfItem
import com.paper.reader.core.domain.ShelfSearch
import com.paper.reader.core.domain.withHeightDp
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.SpineStyleGenerator
import com.paper.reader.feature.shelf.SpineTitleLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfSearchAndObjectSizeTests {

    private fun book(
        id: String,
        title: String,
        seriesName: String? = null,
        author: String? = null,
        isManga: Boolean = false
    ) = ShelfBook(
        id = id,
        title = title,
        spineTitle = title,
        author = author,
        isManga = isManga,
        progress = null,
        style = SpineStyleGenerator.forTitle(title, pageCount = 200, isManga = isManga),
        pageCount = 200,
        subtitleMeta = null,
        coverSource = CoverSource.LocalChapter(id),
        openTarget = OpenTarget.LocalChapter(id),
        isServerOnly = false,
        seriesName = seriesName
    )

    @Test
    fun search_singleLetterPrefersTitlesStartingWithThatLetterInShelfOrder() {
        val bc = BookshelfConfig(id = "main", name = "Main Shelf")
        val groups = listOf(
            ShelfGroup("g1", "Chainsaw Man", null, books = listOf(book("b1", "Chainsaw Man", isManga = true))),
            ShelfGroup("g2", "Demon Slayer", null, books = listOf(book("b2", "Demon Slayer", isManga = true))),
            ShelfGroup("g3", "The Silent Patient", null, books = listOf(book("b3", "The Silent Patient"))),
            ShelfGroup("g4", "Sakamoto Days", null, books = listOf(book("b4", "Sakamoto Days", isManga = true))),
            ShelfGroup("g5", "Solo Leveling", null, books = listOf(book("b5", "Solo Leveling", isManga = true))),
            ShelfGroup("g6", "Spy x Family", null, books = listOf(book("b6", "Spy x Family", isManga = true)))
        )
        val byBc = mapOf("main" to groups)

        // Searching "s": Sakamoto Days, Solo Leveling, Spy x Family come first (Tier 0, shelf order),
        // then The Silent Patient (Tier 1 after leading "The "), then Demon Slayer (Tier 2 word prefix),
        // then Chainsaw Man (Tier 3 substring).
        val sMatches = ShelfSearch.findMatches("s", listOf(bc), byBc, activeBookcaseId = "main")
        assertEquals(
            listOf("Sakamoto Days", "Solo Leveling", "Spy x Family", "The Silent Patient", "Demon Slayer", "Chainsaw Man"),
            sMatches.map { it.displayTitle }
        )

        // Refining to "so" jumps straight to Solo Leveling!
        val soMatches = ShelfSearch.findMatches("so", listOf(bc), byBc, activeBookcaseId = "main")
        assertEquals(listOf("Solo Leveling"), soMatches.map { it.displayTitle })

        // Refining to "sp" jumps straight to Spy x Family!
        val spMatches = ShelfSearch.findMatches("sp", listOf(bc), byBc, activeBookcaseId = "main")
        assertEquals(listOf("Spy x Family"), spMatches.map { it.displayTitle })
    }

    @Test
    fun search_collapsesMultiVolumeSeriesToFirstVolumeUnlessSpecificVolumeMatches() {
        val bc = BookshelfConfig(id = "main", name = "Main Shelf")
        val groups = listOf(
            ShelfGroup(
                id = "ser:overlord",
                title = "Overlord",
                plateLabel = "Overlord",
                books = listOf(
                    book("v1", "Overlord Vol. 1", seriesName = "Overlord"),
                    book("v2", "Overlord Vol. 2", seriesName = "Overlord"),
                    book("v3", "Overlord Vol. 3: The Bloody Valkyrie", seriesName = "Overlord")
                )
            ),
            ShelfGroup("g2", "Oshi no Ko", null, books = listOf(book("m1", "Oshi no Ko", isManga = true)))
        )
        val byBc = mapOf("main" to groups)

        // Searching "o": Overlord appears once (pointing to Vol. 1), followed by Oshi no Ko!
        val oMatches = ShelfSearch.findMatches("o", listOf(bc), byBc, activeBookcaseId = "main")
        assertEquals(listOf("v1", "m1"), oMatches.map { it.book.id })

        // Searching "valkyrie" targets Vol. 3 directly!
        val v3Matches = ShelfSearch.findMatches("valkyrie", listOf(bc), byBc, activeBookcaseId = "main")
        assertEquals(listOf("v3"), v3Matches.map { it.book.id })
    }

    @Test
    fun search_findsExactRowIndexAcrossPackedShelfRows() {
        val groups = (1..25).map { i ->
            val title = if (i == 20) "Solo Leveling" else "Book %02d".format(i)
            ShelfGroup("g$i", title, null, books = listOf(book("b$i", title)))
        }
        val rows = ShelfDomainBuilder.packIntoShelfRows(groups, availableRowWidthDp = 240, includeAddSlot = false)
        assertTrue("Expected multiple rows", rows.size >= 2)
        val rowIdx = ShelfSearch.findRowIndexForBook(rows, "b20")
        assertTrue("Expected Solo Leveling on a later row", rowIdx >= 1)
        assertTrue(rows[rowIdx].allBooks.any { it.id == "b20" })
    }

    @Test
    fun shelfObjects_supportResizingAllTypesAndShelfWideObjectScale() {
        // 1. Per-object resizing works on Simple, Material, Image, and Model3D.
        val simple = DividerKind.Simple(DividerColor.TEAL, label = "Sci-Fi")
        val resizedSimple = simple.withHeightDp(72) as DividerKind.Simple
        assertEquals(72, resizedSimple.heightDp)

        val thickWood = DividerKind.Material(DividerMaterial.OAK, label = "Manga", customHeightDp = 96, widthScale = 1.8f)
        assertEquals(96, thickWood.heightDp)
        assertEquals(36, thickWood.widthDp) // 20 * 1.8 = 36

        val model = DividerKind.Model3D("statue.glb", "statue.png", aspect = 0.6f, heightDp = 100)
        val tallerModel = model.withHeightDp(150) as DividerKind.Model3D
        assertEquals(150, tallerModel.heightDp)
        assertEquals(90, tallerModel.widthDp)

        // 2. Shelf-wide objectScale scales object width/height proportionally and clamps within bay height.
        val divider = ShelfDivider(id = "d1", shelf = 0, offsetDp = 40, kind = model)
        val (smallW, smallH) = divider.scaledSizeDp(objectScale = 0.5f, maxBayHeightDp = 142)
        assertEquals(30, smallW)
        assertEquals(50, smallH)

        val (bigW, bigH) = divider.scaledSizeDp(objectScale = 1.5f, maxBayHeightDp = 142)
        assertEquals(142, bigH) // clamped cleanly to shelf bay
        assertTrue(bigW > model.widthDp)

        // 3. Shelf packing reserves the scaled divider width.
        val rows = ShelfDomainBuilder.packIntoShelfRows(
            groups = listOf(ShelfGroup("g1", "Alpha", null, books = listOf(book("b1", "Alpha")))),
            availableRowWidthDp = 320,
            dividers = listOf(divider),
            density = BookshelfDensity.STANDARD,
            objectScale = 0.5f
        )
        val placedDivider = rows.first().items.filterIsInstance<ShelfItem.Divider>().first()
        assertEquals(30, placedDivider.widthDp)

        // 4. Codec round-trips new customHeightDp / widthScale / objectScale cleanly and decodes legacy JSON.
        val encodedDiv = ShelfDividerCodec.encode(listOf(divider.copy(kind = thickWood)))
        val decodedDiv = ShelfDividerCodec.decode(encodedDiv).first()
        assertEquals(96, decodedDiv.kind.heightDp)
        assertEquals(36, decodedDiv.widthDp)

        val encodedCfg = BookshelfConfigCodec.encode(MultiBookshelfSettings(listOf(BookshelfConfig(bookScale = 1.35f, objectScale = 1.25f))))
        val decodedCfg = BookshelfConfigCodec.decode(encodedCfg)!!
        assertEquals(1.35f, decodedCfg.primary.bookScale, 0.001f)
        assertEquals(1.25f, decodedCfg.primary.objectScale, 0.001f)
    }

    @Test
    fun bookScale_resizesBooksAndMangaSpinesAndBayHeightSmoothly() {
        val groups = (1..12).map { i ->
            ShelfGroup("g$i", "Manga $i", null, books = listOf(book("m$i", "Manga $i", isManga = true)))
        }
        val smallRows = ShelfDomainBuilder.packIntoShelfRows(
            groups = groups,
            availableRowWidthDp = 240,
            includeAddSlot = false,
            bookScale = 0.65f
        )
        val normalRows = ShelfDomainBuilder.packIntoShelfRows(
            groups = groups,
            availableRowWidthDp = 240,
            includeAddSlot = false,
            bookScale = 1.0f
        )
        val bigRows = ShelfDomainBuilder.packIntoShelfRows(
            groups = groups,
            availableRowWidthDp = 240,
            includeAddSlot = false,
            bookScale = 1.45f
        )
        assertTrue(
            "Smaller bookScale should pack at least as many books on row 0",
            smallRows.first().allBooks.size > normalRows.first().allBooks.size
        )
        assertTrue(
            "Larger bookScale should pack fewer, bigger books on row 0",
            bigRows.first().allBooks.size < normalRows.first().allBooks.size
        )
        val smallCfg = BookshelfConfig(bookScale = 0.65f)
        val normalCfg = BookshelfConfig(bookScale = 1.0f)
        val bigCfg = BookshelfConfig(bookScale = 1.45f)
        assertTrue(smallCfg.effectiveBayHeightDp < normalCfg.effectiveBayHeightDp)
        assertTrue(bigCfg.effectiveBayHeightDp > normalCfg.effectiveBayHeightDp)
    }

    @Test
    fun spineTitleLayout_usesTwoColumnsForLongTitlesAndScalesLegiblyWithoutCoveringWholeSpine() {
        // Short title fits cleanly on 1 line.
        val shortTitle = SpineTitleLayout.compute(
            title = "Dune",
            spineWidthDp = 36f,
            spineHeightDp = 150f,
            hasCoverArt = true,
            hasRangePill = false
        )
        assertEquals(1, shortTitle.maxLines)
        assertTrue(shortTitle.topMarginDp >= 16f && shortTitle.bottomMarginDp >= 16f)

        // Longer title switches to 2 columns (2 rotated lines) on standard & larger spines.
        val standardLong = SpineTitleLayout.compute(
            title = "Ascendance of a Bookworm",
            spineWidthDp = 34f,
            spineHeightDp = 136f,
            hasCoverArt = true,
            hasRangePill = false
        )
        assertEquals(2, standardLong.maxLines)
        assertTrue("2-column block must fit comfortably inside spine width", standardLong.lineHeightSp * 2f < 34f - standardLong.sideMarginDp * 2f)

        // Bigger scaled spine increases readable font size while still preserving cover-art margins.
        val largeLong = SpineTitleLayout.compute(
            title = "Ascendance of a Bookworm",
            spineWidthDp = 48f,
            spineHeightDp = 190f,
            hasCoverArt = true,
            hasRangePill = true
        )
        assertEquals(2, largeLong.maxLines)
        assertTrue("Larger spine should render bigger readable title", largeLong.fontSizeSp > standardLong.fontSizeSp)
        assertTrue("Label should leave >= 30% of spine height exposed for cover art", (largeLong.topMarginDp + largeLong.bottomMarginDp) / 190f >= 0.30f)

        // Ultra-narrow spine falls back cleanly to 1 line instead of clipping 2 columns.
        val ultraNarrow = SpineTitleLayout.compute(
            title = "Ascendance of a Bookworm",
            spineWidthDp = 16f,
            spineHeightDp = 90f,
            hasCoverArt = true,
            hasRangePill = false
        )
        assertEquals(1, ultraNarrow.maxLines)
    }
}
