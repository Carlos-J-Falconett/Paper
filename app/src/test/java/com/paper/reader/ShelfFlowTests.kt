package com.paper.reader

import com.paper.reader.core.domain.DividerColor
import com.paper.reader.core.domain.DividerKind
import com.paper.reader.core.domain.DividerMaterial
import com.paper.reader.core.domain.ShelfBook
import com.paper.reader.core.domain.ShelfDivider
import com.paper.reader.core.domain.ShelfDividerCodec
import com.paper.reader.core.domain.ShelfDomainBuilder
import com.paper.reader.core.domain.ShelfGroup
import com.paper.reader.core.domain.ShelfItem
import com.paper.reader.core.domain.isGlb
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ResolvedTitleMetadata
import com.paper.reader.core.model.SpineStyleGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfFlowTests {

    /** A book exactly [width] dp wide. */
    private fun book(id: String, width: Int = 30) = ShelfBook(
        id = id, title = id, spineTitle = id, isManga = false,
        style = SpineStyleGenerator.forTitle(id, isManga = false).copy(widthDp = width),
        openTarget = OpenTarget.LocalChapter(id)
    )

    private fun group(id: String, n: Int) = ShelfGroup(id = id, title = id, plateLabel = id.uppercase(), books = (1..n).map { book("$id$it") })

    private fun typed(id: String, type: ContentCategory?, parent: String? = null) = book(id).copy(
        isManga = true,
        metadata = type?.let { ResolvedTitleMetadata(id, it, it, false, emptyList(), emptyList(), false, null) },
        spinOffParentKey = parent,
        spinOffOf = parent
    )

    @Test
    fun mangaManhwaManhuaAndComicsGetTheirOwnSections() {
        val sections = ShelfDomainBuilder.comicSections(
            listOf(
                typed("berserk", ContentCategory.MANGA),
                typed("solo", ContentCategory.MANHWA),
                // A spin-off stays with its main series, whatever it's tagged.
                typed("solo-side", ContentCategory.MANHUA, parent = "solo"),
                typed("batman", ContentCategory.COMIC),
                typed("untagged", null),
                typed("mistagged", ContentCategory.LIGHT_NOVEL)
            )
        )
        assertEquals(listOf("MANGA", "MANHWA", "COMICS"), sections.map { it.plateLabel })
        assertEquals(listOf("berserk", "untagged", "mistagged"), sections[0].books.map { it.id })
        assertEquals(listOf("solo", "solo-side"), sections[1].books.map { it.id })
        assertTrue(sections.all { it.isMangaSection })
        assertEquals(3, sections.map { it.id }.distinct().size)
    }

    @Test
    fun slidingAlongAShelfFindsTheBookAbove() {
        val rows = ShelfDomainBuilder.packIntoShelfRows(listOf(group("a", 3)), 400, includeAddSlot = false)
        // Books at 0, 32, 64 (30 wide, 2 apart).
        assertEquals("a1", rows[0].bookAt(5f)?.first?.id)
        assertEquals("a2", rows[0].bookAt(47f)?.first?.id)
        assertEquals(47f, rows[0].bookAt(47f)?.second)
        // Past the last book: still the nearest one.
        assertEquals("a3", rows[0].bookAt(380f)?.first?.id)
        assertEquals(null, ShelfDomainBuilder.packIntoShelfRows(emptyList(), 400, includeAddSlot = false)[0].bookAt(10f))
    }

    @Test
    fun aDividerAmongASeriesKeepsOneNamePlateUnderAllOfIt() {
        // Divider standing after a2: series a runs on after it, then b follows.
        val rows = ShelfDomainBuilder.packIntoShelfRows(
            listOf(group("a", 4), group("b", 2)), availableRowWidthDp = 400, includeAddSlot = false,
            dividers = listOf(ShelfDivider("d", 0, 64))
        )
        val row = rows[0]
        // The books are split in two runs around the divider…
        assertEquals(listOf(listOf("a1", "a2"), listOf("a3", "a4"), listOf("b1", "b2")), row.segments.map { s -> s.books.map { it.id } })
        // …but a's name plate spans both, divider included; b keeps its own.
        val plates = row.plates
        assertEquals(listOf("a", "b"), plates.map { it.groupId })
        assertEquals("A", plates[0].label)
        assertEquals(0, plates[0].startDp)
        assertEquals(row.offsetOf("a4")!! + 30, plates[0].startDp + plates[0].widthDp)
        assertTrue(dividerAt(row, "d")!! in plates[0].startDp until plates[0].startDp + plates[0].widthDp)
        assertEquals(row.offsetOf("b1"), plates[1].startDp)
        assertEquals("B", plates[1].label)
    }

    @Test
    fun seriesFollowOneAnotherAcrossShelves() {
        // Shelf 200 dp: 6 books of 30 + 5 gaps of 2 = 190 fit.
        val rows = ShelfDomainBuilder.packIntoShelfRows(
            listOf(group("a", 4), group("b", 5), group("c", 2)), availableRowWidthDp = 200, includeAddSlot = false
        )
        // Row 1: a1–a4 (128) + gap 14 + b1 (30) = 172; b2 would make 204.
        assertEquals(listOf("a1", "a2", "a3", "a4"), rows[0].segments[0].books.map { it.id })
        assertEquals(listOf("b1"), rows[0].segments[1].books.map { it.id })
        // Series b runs on to the next shelf, then c starts right after it.
        assertTrue(rows[1].segments[0].isContinuation)
        assertEquals(listOf("b2", "b3", "b4", "b5"), rows[1].segments[0].books.map { it.id })
        assertEquals("B (cont.)", rows[1].segments[0].plateLabel)
        assertEquals(listOf("c1"), rows[1].segments[1].books.map { it.id })
        // No shelf is left half empty while books remain.
        rows.filter { it.segments.isNotEmpty() }.dropLast(1).forEach { row ->
            val used = row.usedWidthDp
            assertTrue("row ${row.rowIndex} used $used", used > 200 - 30 - ShelfDomainBuilder.GROUP_GAP_DP)
        }
    }

    private fun dividerAt(row: com.paper.reader.core.domain.ShelfRow, id: String): Int? {
        var x = 0
        for (item in row.items) {
            if (item is ShelfItem.Divider && item.divider.id == id) return x
            x += item.widthDp
        }
        return null
    }

    @Test
    fun dividersStayWhereTheyWerePutAndBooksGoAroundThem() {
        val divider = ShelfDivider("d1", shelf = 0, offsetDp = 70)
        // a1 0–30, a2 32–62; a3 would cross 70, so it goes after the divider (70 + 9 + 3).
        val rows = ShelfDomainBuilder.packIntoShelfRows(listOf(group("a", 5)), 200, includeAddSlot = false, dividers = listOf(divider))
        assertEquals(70, dividerAt(rows[0], "d1"))
        assertEquals(82, rows[0].offsetOf("a3"))
        assertEquals(listOf("a1", "a2", "a3", "a4", "a5"), rows[0].segments.flatMap { s -> s.books.map { it.id } })
        // After the divider the series goes on without a second plate.
        assertEquals(null, rows[0].segments[1].plateLabel)

        // The books change (one removed, one added in front): the divider doesn't move.
        val changed = ShelfGroup(id = "a", title = "a", plateLabel = "A", books = listOf(book("new", 50)) + group("a", 5).books.drop(2))
        val after = ShelfDomainBuilder.packIntoShelfRows(listOf(changed), 200, includeAddSlot = false, dividers = listOf(divider))
        assertEquals(70, dividerAt(after[0], "d1"))
    }

    @Test
    fun dividerOnAnEmptyShelfStaysThere() {
        val rows = ShelfDomainBuilder.packIntoShelfRows(
            listOf(group("a", 2)), 200, includeAddSlot = true,
            dividers = listOf(ShelfDivider("far", shelf = 4, offsetDp = 120), ShelfDivider("edge", shelf = 0, offsetDp = 900))
        )
        assertTrue(rows.size >= 5)
        assertEquals(120, dividerAt(rows[4], "far"))
        // Past the shelf's end (a wider screen placed it): pulled in to stay on the shelf.
        assertEquals(200 - 9, dividerAt(rows[0], "edge"))
        // The add slot still follows the last book.
        assertTrue(rows[0].showAddSlot)
    }

    @Test
    fun dividersSurviveSavingAndUnknownOnesAreSkipped() {
        val saved = listOf(
            ShelfDivider("d1", shelf = 1, offsetDp = 40, kind = DividerKind.Simple(DividerColor.RUST, "To Read")),
            ShelfDivider("d2", shelf = 0, offsetDp = 0)
        )
        assertEquals(saved, ShelfDividerCodec.decode(ShelfDividerCodec.encode(saved)))
        // A divider kind from a later version (a plant image) doesn't cost the others.
        val withFuture = ShelfDividerCodec.encode(saved).removeSuffix("]") +
            """,{"id":"d3","shelf":2,"offsetDp":10,"kind":{"type":"plant","asset":"fern.gif"}}]"""
        assertEquals(saved, ShelfDividerCodec.decode(withFuture))
        assertEquals(emptyList<ShelfDivider>(), ShelfDividerCodec.decode("not json"))
    }

    @Test
    fun templatesPicturesAndModelsKeepTheirSizeAndSurviveSaving() {
        // A wide flower picture 80 dp tall takes 2× its height in shelf.
        val flower = DividerKind.Image(file = "f.png", aspect = 2f, heightDp = 80)
        assertEquals(160, flower.widthDp)
        // A tall thin GIF still takes a sliver.
        assertEquals(6, DividerKind.Image(file = "g.gif", aspect = 0.01f, heightDp = 100, animated = true).widthDp)
        assertEquals(12, DividerKind.Material(DividerMaterial.WALNUT).widthDp)
        assertEquals(20, DividerKind.Material(DividerMaterial.BRASS, "Done").widthDp)

        // A 3D object is sized by its snapshot, like a picture.
        assertEquals(40, DividerKind.Model3D("cat.glb", "cat.png", 40f / 60, 60).widthDp)
        // Only binary glTF 2.0 is taken.
        assertTrue(isGlb(byteArrayOf('g'.code.toByte(), 'l'.code.toByte(), 'T'.code.toByte(), 'F'.code.toByte(), 2, 0, 0, 0, 9)))
        assertFalse(isGlb(byteArrayOf('g'.code.toByte(), 'l'.code.toByte(), 'T'.code.toByte(), 'F'.code.toByte(), 1, 0, 0, 0)))
        assertFalse(isGlb("{\"asset\":{}}".toByteArray()))
        assertFalse(isGlb("# OBJ file\nv 0 0 0".toByteArray()))

        val saved = listOf(
            ShelfDivider("w", 0, 10, DividerKind.Material(DividerMaterial.EBONY, "Classics")),
            ShelfDivider("p", 1, 50, flower),
            ShelfDivider("g", 2, 0, DividerKind.Image("g.gif", 0.8f, 90, animated = true)),
            ShelfDivider("m", 3, 30, DividerKind.Model3D(file = "cat.glb", thumbnail = "cat.png", aspect = 40f / 60, heightDp = 60))
        )
        assertEquals(saved, ShelfDividerCodec.decode(ShelfDividerCodec.encode(saved)))

        // A picture divider pushes the books after it by its own width.
        val rows = ShelfDomainBuilder.packIntoShelfRows(
            listOf(group("a", 3)), 400, includeAddSlot = false, dividers = listOf(ShelfDivider("p", 0, 40, flower))
        )
        assertEquals(40, dividerAt(rows[0], "p"))
        assertEquals(40 + 160 + ShelfDomainBuilder.DIVIDER_GAP_DP, rows[0].offsetOf("a2"))
    }
}
