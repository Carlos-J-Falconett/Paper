package com.paper.reader

import com.paper.reader.core.domain.DividerKind
import com.paper.reader.core.domain.ShelfBook
import com.paper.reader.core.domain.ShelfDivider
import com.paper.reader.core.domain.ShelfDividerCodec
import com.paper.reader.core.domain.ShelfDomainBuilder
import com.paper.reader.core.domain.ShelfGroup
import com.paper.reader.core.domain.ShelfItem
import com.paper.reader.core.domain.ShelfRow
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.SpineStyleGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spacing beside dividers, objects hanging over the shelf, and objects standing in front of the books. */
class ShelfDividerPlacementTests {
    private fun book(id: String, width: Int = 30) = ShelfBook(
        id = id, title = id, spineTitle = id, isManga = false,
        style = SpineStyleGenerator.forTitle(id, isManga = false).copy(widthDp = width),
        openTarget = OpenTarget.LocalChapter(id)
    )

    private fun group(id: String, n: Int) = ShelfGroup(id = id, title = id, plateLabel = id.uppercase(), books = (1..n).map { book("$id$it") })

    /** A picture 60 dp tall and 60 wide. */
    private val picture = DividerKind.Image("p.png", aspect = 1f, heightDp = 60)

    private fun pack(vararg dividers: ShelfDivider) =
        ShelfDomainBuilder.packIntoShelfRows(listOf(group("a", 5)), 300, includeAddSlot = false, dividers = dividers.toList())

    /** Where each thing starts on the shelf, in dp. */
    private fun starts(row: ShelfRow): Map<String, Int> {
        val out = HashMap<String, Int>()
        var x = 0
        for (item in row.items) {
            when (item) {
                is ShelfItem.Divider -> out[item.divider.id] = x
                is ShelfItem.Books -> {
                    var bx = x
                    item.segment.books.forEach { out[it.id] = bx; bx += it.style.widthDp + ShelfDomainBuilder.SPINE_GAP_DP }
                }
                else -> Unit
            }
            x += item.widthDp
        }
        return out
    }

    @Test
    fun standardSpacingKeepsTheDividerWhereItWasPut() {
        // a1 0–30, a2 32–62; a3 would cross 70, so it follows the divider (70 + 60 + 3).
        val at = starts(pack(ShelfDivider("d", 0, 70, picture))[0])
        assertEquals(70, at["d"])
        assertEquals(133, at["a3"])
    }

    @Test
    fun aSetSpacingMovesTheDividerUpToTheBooksAndKeepsThatSpaceBothSides() {
        val at = starts(pack(ShelfDivider("d", 0, 70, picture, spacingDp = 1))[0])
        // Right after a2 (ends at 62), 1 dp away; the next book 1 dp after it.
        assertEquals(63, at["d"])
        assertEquals(63 + 60 + 1, at["a3"])
        val wide = starts(pack(ShelfDivider("d", 0, 70, picture, spacingDp = 12))[0])
        // a2 (ending at 62) would come within 12 dp of the divider's place (70): it goes after it,
        // and the divider moves up to a1 (ending at 30).
        assertEquals(30 + 12, wide["d"])
        assertEquals(30 + 12 + 60 + 12, wide["a2"])
    }

    @Test
    fun belowZeroBooksReachIntoThePicturesEdges() {
        val row = pack(ShelfDivider("d", 0, 70, picture, spacingDp = -20))[0]
        val item = row.items.filterIsInstance<ShelfItem.Divider>().single()
        assertEquals(20, item.trimDp)
        // It takes 60 − 2×20 of room; the books touch that room on both sides.
        assertEquals(20, item.widthDp)
        val at = starts(row)
        assertEquals(62, at["d"])
        assertEquals(62 + 20, at["a3"])
        // Never more than 45% of its width per side.
        val most = pack(ShelfDivider("d", 0, 70, picture, spacingDp = -100))[0].items.filterIsInstance<ShelfItem.Divider>().single()
        assertEquals(27, most.trimDp)
    }

    @Test
    fun anObjectInFrontOfTheBooksTakesNoRoom() {
        val plain = pack()[0]
        val rows = pack(ShelfDivider("f", 0, 40, picture, inFront = true))
        assertEquals(plain.items, rows[0].items)
        val front = rows[0].inFront.single()
        assertEquals("f", front.divider.id)
        assertEquals(40, front.startDp)
        // Boards can't stand in front: they stay on the shelf among the books.
        val board = pack(ShelfDivider("b", 0, 40, inFront = true))[0]
        assertTrue(board.inFront.isEmpty())
        assertTrue(board.items.any { it is ShelfItem.Divider })
        // An object in front on a shelf past the books still gets its shelf.
        val far = ShelfDomainBuilder.packIntoShelfRows(listOf(group("a", 2)), 300, includeAddSlot = false, dividers = listOf(ShelfDivider("f", 5, 10, picture, inFront = true)))
        assertEquals("f", far[5].inFront.single().divider.id)
    }

    @Test
    fun hangingOverTheShelfOnlyForPicturesAndModelsAndWithinTheBoardAndStrip() {
        assertEquals(30, ShelfDivider("p", 0, 0, picture, overhangDp = 30).effectiveOverhangDp)
        assertEquals(46, ShelfDivider("p", 0, 0, picture, overhangDp = 400).effectiveOverhangDp)
        assertEquals(0, ShelfDivider("b", 0, 0, overhangDp = 30).effectiveOverhangDp)
        // Hanging over the shelf leaves it room to be taller than the bay.
        val tall = DividerKind.Image("t.png", aspect = 0.5f, heightDp = 166)
        val standing = ShelfDivider("t", 0, 0, tall)
        val hanging = standing.copy(overhangDp = 40)
        assertEquals(ShelfDomainBuilder.maxObjectHeightDp(146, standing) + 40, ShelfDomainBuilder.maxObjectHeightDp(146, hanging))
    }

    @Test
    fun oldSavedDividersReadWithTheStandardPlacementAndNewOnesSurviveSaving() {
        val old = """[{"id":"x","shelf":1,"offsetDp":358,"kind":{"type":"image","file":"g.gif","aspect":1.0,"heightDp":60,"animated":true},"bookcaseId":"default"}]"""
        val read = ShelfDividerCodec.decode(old).single()
        assertNull(read.spacingDp)
        assertEquals(0, read.overhangDp)
        assertEquals(false, read.inFront)
        val saved = listOf(read.copy(spacingDp = -12, overhangDp = 30, inFront = true))
        assertEquals(saved, ShelfDividerCodec.decode(ShelfDividerCodec.encode(saved)))
    }
}
