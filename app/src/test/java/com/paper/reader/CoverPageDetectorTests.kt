package com.paper.reader

import com.paper.reader.reader.comic.CoverPageDetector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverPageDetectorTests {

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    /** Builds a synthetic multi-panel interior page with white margins and horizontal/vertical gutters. */
    private fun multiPanelPage(w: Int = 100, h: Int = 150, colorful: Boolean = false): IntArray {
        val px = IntArray(w * h) { rgb(250, 250, 250) }
        val panels = listOf(
            intArrayOf(8, 10, 47, 50),
            intArrayOf(53, 10, 92, 50),
            intArrayOf(8, 58, 92, 96),
            intArrayOf(8, 104, 47, 140),
            intArrayOf(53, 104, 92, 140)
        )
        for ((pIdx, box) in panels.withIndex()) {
            val (x0, y0, x1, y1) = box
            for (y in y0 until y1) {
                for (x in x0 until x1) {
                    val isBorder = x == x0 || x == x1 - 1 || y == y0 || y == y1 - 1
                    px[y * w + x] = when {
                        isBorder -> rgb(20, 20, 20)
                        colorful -> rgb(
                            (60 + (x * 3 + pIdx * 37) % 160),
                            (70 + (y * 2 + pIdx * 53) % 150),
                            (120 + ((x + y) * 2) % 120)
                        )
                        else -> {
                            val v = 70 + ((x * 7 + y * 11 + pIdx * 29) % 130)
                            rgb(v, v, v)
                        }
                    }
                }
            }
        }
        return px
    }

    /** Builds a synthetic full-bleed cover illustration reaching all 4 edges without panel gutters. */
    private fun fullBleedCover(w: Int = 100, h: Int = 150, colorful: Boolean = true): IntArray {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                px[y * w + x] = if (colorful) {
                    rgb(
                        (40 + x * 2).coerceIn(0, 255),
                        (30 + y * 2).coerceIn(0, 255),
                        (210 - y).coerceIn(0, 255)
                    )
                } else {
                    val v = (40 + (y * 2) % 180 + (x % 20)).coerceIn(0, 255)
                    rgb(v, v, v)
                }
            }
        }
        return px
    }

    /** Builds a sparse title/credits cover page (mostly white with centered logo/text block). */
    private fun sparseTitlePage(w: Int = 100, h: Int = 150): IntArray {
        val px = IntArray(w * h) { rgb(252, 252, 252) }
        for (y in 60..85) {
            for (x in 25..75) {
                px[y * w + x] = rgb(30, 30, 30)
            }
        }
        return px
    }

    @Test
    fun colorCoverBeforeMonochromeManga_detectedAsVisualCoverAndKeptAlone() {
        val cover = CoverPageDetector.analyzePixels(fullBleedCover(colorful = true), 100, 150)
        val interiors = List(3) { CoverPageDetector.analyzePixels(multiPanelPage(colorful = false), 100, 150) }
        assertTrue(CoverPageDetector.hasVisualCoverSignals(cover, interiors))
        assertTrue(CoverPageDetector.shouldKeepPage0Alone(cover, interiors))
    }

    @Test
    fun fullBleedColorCoverBeforeColorComicPanels_detectedAsCover() {
        val cover = CoverPageDetector.analyzePixels(fullBleedCover(colorful = true), 100, 150)
        val interiors = List(3) { CoverPageDetector.analyzePixels(multiPanelPage(colorful = true), 100, 150) }
        assertTrue(CoverPageDetector.hasVisualCoverSignals(cover, interiors))
        assertTrue(CoverPageDetector.shouldKeepPage0Alone(cover, interiors))
    }

    @Test
    fun monochromeSingleIllustrationCoverBeforePanels_detectedAsCover() {
        val cover = CoverPageDetector.analyzePixels(fullBleedCover(colorful = false), 100, 150)
        val interiors = List(3) { CoverPageDetector.analyzePixels(multiPanelPage(colorful = false), 100, 150) }
        assertTrue(CoverPageDetector.hasVisualCoverSignals(cover, interiors))
        assertTrue(CoverPageDetector.shouldKeepPage0Alone(cover, interiors))
    }

    @Test
    fun sparseTitlePageBeforeStoryPanels_detectedAsCover() {
        val title = CoverPageDetector.analyzePixels(sparseTitlePage(), 100, 150)
        val interiors = List(3) { CoverPageDetector.analyzePixels(multiPanelPage(colorful = false), 100, 150) }
        assertTrue(CoverPageDetector.hasVisualCoverSignals(title, interiors))
        assertTrue(CoverPageDetector.shouldKeepPage0Alone(title, interiors))
    }

    @Test
    fun regularMultiPanelFirstPageWithoutShiftedSpreads_stillKeptAlone() {
        // Manga chapters normally start with page 1 on its own (2-3, 4-5...) even when page 1 is paneled.
        val page0 = CoverPageDetector.analyzePixels(multiPanelPage(colorful = false), 100, 150)
        val interiors = List(3) { CoverPageDetector.analyzePixels(multiPanelPage(colorful = false), 100, 150) }
        assertFalse(CoverPageDetector.hasVisualCoverSignals(page0, interiors))
        assertTrue(CoverPageDetector.shouldKeepPage0Alone(page0, interiors))
        // Even if interior odd spreads (1-2, 3-4) match, page 0 stays alone.
        assertTrue(CoverPageDetector.shouldKeepPage0Alone(page0, interiors, evenSeamMatches = 0, oddSeamMatches = 1))
    }

    @Test
    fun regularMultiPanelFirstPageWithEvenAlignedSplitSpread_pairsFromPage1() {
        // Chapter missing its cover page where a split 2-page spread falls on an even pair (2-3 or 4-5).
        val page0 = CoverPageDetector.analyzePixels(multiPanelPage(colorful = false), 100, 150)
        val interiors = List(3) { CoverPageDetector.analyzePixels(multiPanelPage(colorful = false), 100, 150) }
        assertFalse(CoverPageDetector.shouldKeepPage0Alone(page0, interiors, evenSeamMatches = 1, oddSeamMatches = 0))
    }

    @Test
    fun splitDoublePageOpeningSpread_innerSeamMatchesAndPairsFromPage1() {
        val full = fullBleedCover(w = 200, h = 150, colorful = true)
        val leftHalf = IntArray(100 * 150)
        val rightHalf = IntArray(100 * 150)
        for (y in 0 until 150) {
            System.arraycopy(full, y * 200, leftHalf, y * 100, 100)
            System.arraycopy(full, y * 200 + 100, rightHalf, y * 100, 100)
        }

        // LTR: page 0 is leftHalf, page 1 is rightHalf.
        assertTrue(CoverPageDetector.innerSeamMatches(leftHalf, 100, 150, rightHalf, 100, 150, isRtl = false))
        // RTL manga: page 0 is rightHalf, page 1 is leftHalf.
        assertTrue(CoverPageDetector.innerSeamMatches(rightHalf, 100, 150, leftHalf, 100, 150, isRtl = true))

        val page0Metrics = CoverPageDetector.analyzePixels(rightHalf, 100, 150)
        val interiors = List(3) { CoverPageDetector.analyzePixels(multiPanelPage(colorful = false), 100, 150) }
        assertFalse(CoverPageDetector.shouldKeepPage0Alone(page0Metrics, interiors, seamMatchesPage1 = true))
    }

    @Test
    fun flatUniformDarkBackgrounds_doNotTriggerFalseSeamMatch() {
        val flatA = IntArray(100 * 150) { rgb(55, 55, 55) }
        val flatB = IntArray(100 * 150) { rgb(58, 58, 58) }
        assertFalse(CoverPageDetector.innerSeamMatches(flatA, 100, 150, flatB, 100, 150, isRtl = true))
    }
}
