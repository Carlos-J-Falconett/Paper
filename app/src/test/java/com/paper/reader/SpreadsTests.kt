package com.paper.reader

import com.paper.reader.reader.common.ChapterEdge
import com.paper.reader.reader.common.SpreadSide
import com.paper.reader.reader.common.Spreads
import com.paper.reader.reader.common.arrivalPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpreadsTests {

    @Test
    fun coverStandsAlone_thenFacingPairs() {
        assertEquals(listOf(0..0, 1..2, 3..4, 5..5), Spreads.build(6))
    }

    @Test
    fun widePageStandsAlone_andPairingRestartsAfterIt() {
        // Page 4 is a double-page image.
        assertEquals(listOf(0..0, 1..2, 3..3, 4..4, 5..6), Spreads.build(7, widePages = setOf(4)))
    }

    @Test
    fun withoutCover_pairsFromTheFirstPage() {
        assertEquals(listOf(0..1, 2..3, 4..4), Spreads.build(5, coverAlone = false))
    }

    @Test
    fun indexOf_findsTheSpreadShowingAPage() {
        val spreads = Spreads.build(7, widePages = setOf(4))
        assertEquals(0, Spreads.indexOf(spreads, 0))
        assertEquals(1, Spreads.indexOf(spreads, 2))
        assertEquals(3, Spreads.indexOf(spreads, 4))
        assertEquals(4, Spreads.indexOf(spreads, 6))
        assertEquals(4, Spreads.indexOf(spreads, 99))
        assertEquals(0, Spreads.indexOf(emptyList(), 3))
    }

    @Test
    fun soloPageSide_placesPageWithBlankOppositeInReadingOrder() {
        // Single page before/after a wide spread (or odd final page) sits on the leading side.
        assertEquals(SpreadSide.LEFT, Spreads.soloPageSide(pageIndex = 3, isRtl = false, coverAlone = false))
        assertEquals(SpreadSide.RIGHT, Spreads.soloPageSide(pageIndex = 3, isRtl = true, coverAlone = false))
        // Page 0 without coverAlone is a regular leading solo page (e.g. page 1 is wide).
        assertEquals(SpreadSide.LEFT, Spreads.soloPageSide(pageIndex = 0, isRtl = false, coverAlone = false))
        assertEquals(SpreadSide.RIGHT, Spreads.soloPageSide(pageIndex = 0, isRtl = true, coverAlone = false))
        // Solo cover sits on the trailing side (right in LTR book, left in RTL manga).
        assertEquals(SpreadSide.RIGHT, Spreads.soloPageSide(pageIndex = 0, isRtl = false, coverAlone = true))
        assertEquals(SpreadSide.LEFT, Spreads.soloPageSide(pageIndex = 0, isRtl = true, coverAlone = true))
    }

    @Test
    fun pageIndexAtHorizontalFraction_targetsPressedPageInTwoPageSpread() {
        val pages = listOf(4, 5)
        // LTR: page 4 is on the left, page 5 is on the right.
        assertEquals(4, Spreads.pageIndexAtHorizontalFraction(pages, xFraction = 0.25f, isRtl = false))
        assertEquals(5, Spreads.pageIndexAtHorizontalFraction(pages, xFraction = 0.75f, isRtl = false))
        // RTL manga: page 5 is on the left, page 4 is on the right.
        assertEquals(5, Spreads.pageIndexAtHorizontalFraction(pages, xFraction = 0.25f, isRtl = true))
        assertEquals(4, Spreads.pageIndexAtHorizontalFraction(pages, xFraction = 0.75f, isRtl = true))
        // Respects asymmetric foldable hinge split.
        assertEquals(4, Spreads.pageIndexAtHorizontalFraction(pages, xFraction = 0.55f, hingeFraction = 0.58f, isRtl = false))
        assertEquals(5, Spreads.pageIndexAtHorizontalFraction(pages, xFraction = 0.60f, hingeFraction = 0.58f, isRtl = false))
    }

    @Test
    fun pageIndexAtHorizontalFraction_handlesWideAndSoloPagesWithBlankSide() {
        // Wide double-page spread spans both halves.
        assertEquals(4, Spreads.pageIndexAtHorizontalFraction(listOf(4), xFraction = 0.1f, isWideSingle = true))
        assertEquals(4, Spreads.pageIndexAtHorizontalFraction(listOf(4), xFraction = 0.9f, isWideSingle = true))

        // Solo portrait page in LTR: image on left, blank page on right.
        assertEquals(3, Spreads.pageIndexAtHorizontalFraction(listOf(3), xFraction = 0.2f, isRtl = false, isWideSingle = false))
        assertNull(Spreads.pageIndexAtHorizontalFraction(listOf(3), xFraction = 0.8f, isRtl = false, isWideSingle = false))

        // Solo portrait page in RTL: blank page on left, image on right.
        assertNull(Spreads.pageIndexAtHorizontalFraction(listOf(3), xFraction = 0.2f, isRtl = true, isWideSingle = false))
        assertEquals(3, Spreads.pageIndexAtHorizontalFraction(listOf(3), xFraction = 0.8f, isRtl = true, isWideSingle = false))

        // Solo cover in RTL: image on left, blank page on right.
        assertEquals(0, Spreads.pageIndexAtHorizontalFraction(listOf(0), xFraction = 0.2f, isRtl = true, isWideSingle = false, coverAlone = true))
        assertNull(Spreads.pageIndexAtHorizontalFraction(listOf(0), xFraction = 0.8f, isRtl = true, isWideSingle = false, coverAlone = true))
    }

    @Test
    fun isDoublePageSpread_distinguishesSoloPagesFromWideSpreads() {
        assertFalse(Spreads.isDoublePageSpread(800, 1200))
        // Nearly-square single pages must stay in one half of the unfolded screen, not stretch full width.
        assertFalse(Spreads.isDoublePageSpread(1050, 1000))
        assertFalse(Spreads.isDoublePageSpread(1150, 1000))
        // Genuine double-page spreads span both halves.
        assertTrue(Spreads.isDoublePageSpread(1600, 1100))
    }

    @Test
    fun arrivalPosition_nextChapterAlwaysStartsAtBeginning() {
        assertEquals(0, arrivalPosition(saved = 0, pageCount = 24, edge = ChapterEdge.NEXT))
        assertEquals(0, arrivalPosition(saved = 12, pageCount = 24, edge = ChapterEdge.NEXT))
        assertEquals(0, arrivalPosition(saved = 23, pageCount = 24, edge = ChapterEdge.NEXT))
        assertEquals(23, arrivalPosition(saved = 5, pageCount = 24, edge = ChapterEdge.PREVIOUS))
        assertEquals(12, arrivalPosition(saved = 12, pageCount = 24, edge = null))
    }
}
