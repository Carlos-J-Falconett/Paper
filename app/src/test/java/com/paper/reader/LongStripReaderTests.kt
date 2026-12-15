package com.paper.reader

import com.paper.reader.core.network.ManifestPageDto
import com.paper.reader.reader.comic.StripDecoding
import com.paper.reader.reader.text.TextPaginator
import com.paper.reader.core.model.PageContinuity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class LongStripReaderTests {

    @Test
    fun sampleSize_neverDropsBelowTargetWidth() {
        assertEquals(1, StripDecoding.sampleSizeFor(srcWidth = 800, outWidth = 800))
        assertEquals(1, StripDecoding.sampleSizeFor(srcWidth = 1600, outWidth = 1080))
        assertEquals(2, StripDecoding.sampleSizeFor(srcWidth = 2160, outWidth = 1080))
        assertEquals(4, StripDecoding.sampleSizeFor(srcWidth = 4400, outWidth = 1080))
    }

    @Test
    fun tileBands_coverWholeStripContiguouslyAndStayUnderTextureLimit() {
        // 800 x 12000 webtoon page drawn at 1080 px wide (upscale factor would be clamped by caller,
        // but banding must still be exact for any scale).
        val cases = listOf(
            Triple(12_000, 1, 1f),
            Triple(30_000, 2, 1080f / 1000f),
            Triple(7_777, 1, 0.73f),
            Triple(1_500, 1, 1f)
        )
        for ((srcH, sample, scale) in cases) {
            val bands = StripDecoding.tileBands(srcH, sample, scale)
            assertEquals(0, bands.first().first)
            assertEquals(srcH, bands.last().second)
            bands.zipWithNext().forEach { (a, b) -> assertEquals("bands must touch", a.second, b.first) }
            bands.forEach { (top, _, outH) ->
                assertEquals("band tops align to sample", 0, top % sample)
                assertTrue("tile $outH must stay <= ${StripDecoding.MAX_TILE_HEIGHT_PX}", outH <= StripDecoding.MAX_TILE_HEIGHT_PX)
            }
            val expectedTotal = (srcH * (scale / sample)).roundToInt()
            assertEquals("tiles must sum to the scaled height (no seams)", expectedTotal, bands.sumOf { it.third })
        }
    }

    @Test
    fun longStripDetection_usesMedianRatio() {
        assertTrue(StripDecoding.looksLikeLongStrip(listOf(800f / 12000f, 800f / 9000f, 0.7f)))
        assertFalse(StripDecoding.looksLikeLongStrip(listOf(0.7f, 0.68f, 1.4f)))
        // One tall splash page in an ordinary manga is not a webtoon.
        assertFalse(StripDecoding.looksLikeLongStrip(listOf(0.7f, 0.1f, 0.7f)))
        assertFalse(StripDecoding.looksLikeLongStrip(emptyList()))
    }

    @Test
    fun manifestAspectRatio_keepsTallWebtoonPages() {
        val page = ManifestPageDto(index = 0, width = 800.0, height = 16_000.0)
        assertEquals(0.05f, page.aspectRatio, 0.0001f)
    }

    @Test
    fun annotatedOffsets_mapBackToSourceAcrossParagraphGaps() {
        val text = "ab\ncd\nef"
        // Annotated form: "ab" + "\n \n" + "cd" + "\n \n" + "ef"
        assertEquals(2, TextPaginator.annotatedToSourceLength(text, 0, text.length, 2))
        assertEquals(3, TextPaginator.annotatedToSourceLength(text, 0, text.length, 5))
        assertEquals(5, TextPaginator.annotatedToSourceLength(text, 0, text.length, 7))
        assertEquals(text.length, TextPaginator.annotatedToSourceLength(text, 0, text.length, 12))
        // Mid-gap offsets never split a paragraph separator.
        assertEquals(2, TextPaginator.annotatedToSourceLength(text, 0, text.length, 4))
        // Works from a non-zero source offset.
        assertEquals(2, TextPaginator.annotatedToSourceLength(text, 3, 5, 2))
    }
}

class PageContinuityTests {
    private fun profile(vararg values: Float) = FloatArray(PageContinuity.BINS) { values[it % values.size] }
    private val art = profile(20f, 200f, 90f, 160f, 40f, 230f)
    private val otherArt = profile(220f, 30f, 180f, 60f, 210f, 15f)
    private val paper = profile(250f)
    private val black = profile(5f)

    @Test
    fun picturesRunningOnAcrossTheCut_continue() {
        val nextTop = FloatArray(art.size) { art[it] + 4f }
        assertEquals(PageContinuity.Boundary.CONTINUES, PageContinuity.boundary(art, nextTop))
    }

    @Test
    fun differentPictures_break_andPlainEdges_sayNothing() {
        assertEquals(PageContinuity.Boundary.BREAKS, PageContinuity.boundary(art, otherArt))
        assertEquals(PageContinuity.Boundary.BLANK, PageContinuity.boundary(paper, paper))
        assertEquals(PageContinuity.Boundary.BLANK, PageContinuity.boundary(paper, black))
        // A picture meeting a plain margin is a break, as on printed pages.
        assertEquals(PageContinuity.Boundary.BREAKS, PageContinuity.boundary(art, paper))
    }

    @Test
    fun judge_needsTwoTellingEdges() {
        val c = PageContinuity.Boundary.CONTINUES
        val b = PageContinuity.Boundary.BREAKS
        val n = PageContinuity.Boundary.BLANK
        assertEquals(true, PageContinuity.judge(listOf(c, n, c, b)))
        assertEquals(false, PageContinuity.judge(listOf(b, n, b, b)))
        assertEquals(null, PageContinuity.judge(listOf(c, n, n, n)))
        // Manga with white margins everywhere: nothing to judge, the page shapes decide.
        assertEquals(null, PageContinuity.judge(listOf(n, n, n, n)))
    }

    @Test
    fun tallestGap_countsOnlyBandsInsideThePage() {
        // 100 rows of a 40 px wide page: margin at the top (rows 0–9), a 12-row gap at 40–51.
        val rows = BooleanArray(100) { it < 10 || it in 40..51 || it in 70..72 }
        assertEquals(12f / 40f, PageContinuity.tallestGap(rows, 40), 0.0001f)
        assertEquals(0f, PageContinuity.tallestGap(BooleanArray(10) { true }, 40), 0f)
    }

    @Test
    fun judge_blankEdgesWithTallGaps_isASlicedWebtoon() {
        val b = PageContinuity.Boundary.BREAKS
        val n = PageContinuity.Boundary.BLANK
        val blank = List(7) { n }
        // Noblesse: cut in the white space between panels, which shows inside the slices.
        assertEquals(true, PageContinuity.judge(blank, listOf(0f, 0.32f, 0.02f, 0.35f, 0f, 0f, 0f, 0f)))
        // Manga with white margins: gutters stay thin; one splash page isn't enough.
        assertEquals(null, PageContinuity.judge(blank, listOf(0.03f, 0.48f, 0.02f, 0.03f, 0.14f, 0f, 0f, 0f)))
        // Edges that only ever break (printed colour pages) win over any gaps.
        assertEquals(false, PageContinuity.judge(listOf(b, n, b, b, b, n, b), listOf(0.2f, 0.48f, 0.3f, 0f, 0f, 0f, 0f, 0f)))
        // A webtoon slice can end on a panel edge; one picture carrying on plus the gaps decides.
        val c = PageContinuity.Boundary.CONTINUES
        assertEquals(true, PageContinuity.judge(listOf(b, n, c, n, n, b, b), listOf(0f, 0.26f, 0f, 0f, 0f, 0.43f, 0.17f, 0.44f)))
    }

    @Test
    fun plainMarginMeetingFaintEdge_saysNothing() {
        // Printed manga: a page ending in white margin, the next starting with a faint line.
        val faint = FloatArray(PageContinuity.BINS) { if (it % 6 == 0) 215f else 252f }
        val white = FloatArray(PageContinuity.BINS) { 255f }
        assertEquals(PageContinuity.Boundary.BLANK, PageContinuity.boundary(white, faint))
    }

    @Test
    fun edgeProfile_averagesBrightnessIntoColumns() {
        val width = PageContinuity.BINS * 2
        val pixels = IntArray(width * 2) { i -> if ((i % width) < width / 2) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val bins = PageContinuity.edgeProfile(pixels, width, 2)
        assertEquals(0f, bins.first(), 0.5f)
        assertEquals(255f, bins.last(), 0.5f)
    }
}
