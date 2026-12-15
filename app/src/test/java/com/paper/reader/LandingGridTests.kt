package com.paper.reader

import androidx.compose.ui.unit.dp
import com.paper.reader.core.domain.ShelfBook
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.SpineStyleGenerator
import com.paper.reader.feature.shelf.landingGrid
import com.paper.reader.feature.shelf.landingSections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LandingGridTests {

    @Test
    fun singleBook_getsTheLargeCover() {
        val grid = landingGrid(1, 400.dp, 500.dp)
        assertEquals(1, grid.columns)
        assertEquals(176.dp, grid.bookWidth)
    }

    @Test
    fun longSeries_wrapsIntoRowsThatFitTheScreen() {
        val width = 860.dp
        val height = 590.dp
        val grid = landingGrid(13, width, height)
        val rows = (13 + grid.columns - 1) / grid.columns
        assertTrue("expected several rows, got $rows", rows > 1)
        assertTrue(grid.bookWidth * grid.columns + grid.columnGap * (grid.columns - 1) <= width - 48.dp)
        assertTrue(grid.rowPitch * rows - grid.rowGap <= height - 24.dp)
    }

    @Test
    fun shortSeries_isSpreadEvenly() {
        // 6 books where 5 fit per row: two rows of 3, not 5 + 1.
        val grid = landingGrid(6, 140.dp * 5 + 28.dp * 4 + 48.dp, 1000.dp)
        assertEquals(3, grid.columns)
    }

    @Test
    fun hugeSeries_onNarrowScreen_fallsBackToSmallestCoversAndScrolls() {
        val grid = landingGrid(40, 320.dp, 500.dp)
        assertEquals(84.dp, grid.bookWidth)
        assertTrue(grid.columns >= 2)
    }

    @Test
    fun landingSections_groupsMainAndSpinOffsWhenPresent() {
        fun book(id: String, series: String, spinOffOf: String? = null, spinOffName: String? = null, spinOffKey: String? = null) =
            ShelfBook(
                id = id,
                title = id,
                spineTitle = id,
                author = null,
                isManga = false,
                seriesName = series,
                openTarget = OpenTarget.LocalChapter(id),
                coverSource = null,
                progress = null,
                style = SpineStyleGenerator.forTitle(id, isManga = false),
                spinOffOf = spinOffOf,
                spinOffName = spinOffName,
                spinOffKey = spinOffKey
            )

        val plain = listOf(book("v1", "Overlord"), book("v2", "Overlord"))
        val plainSections = landingSections(plain)
        assertEquals(1, plainSections.size)
        assertNull(plainSections.single().header)

        val mixed = listOf(
            book("v1", "Danmachi"),
            book("v2", "Danmachi"),
            book("so1", "Danmachi: Sword Oratoria", spinOffOf = "Danmachi", spinOffName = "Sword Oratoria", spinOffKey = "dm#SO"),
            book("so2", "Danmachi: Sword Oratoria", spinOffOf = "Danmachi", spinOffName = "Sword Oratoria", spinOffKey = "dm#SO"),
            book("fc1", "Danmachi: Familia Chronicle", spinOffOf = "Danmachi", spinOffName = "Familia Chronicle", spinOffKey = "dm#FC")
        )
        val sections = landingSections(mixed)
        assertEquals(3, sections.size)
        assertEquals("Danmachi · 2", sections[0].header)
        assertEquals(listOf("v1", "v2"), sections[0].books.map { it.id })
        assertEquals("Sword Oratoria · 2", sections[1].header)
        assertEquals(listOf("so1", "so2"), sections[1].books.map { it.id })
        assertEquals("Familia Chronicle", sections[2].header)
        assertEquals(listOf("fc1"), sections[2].books.map { it.id })
    }
}
