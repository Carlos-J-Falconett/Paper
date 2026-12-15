package com.paper.reader

import com.paper.reader.reader.comic.BubbleFinder
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards [BubbleFinder] against regressions on the first pages of the synthetic set
 * ([SyntheticComics]; the full set is measured by [SyntheticBubbleBench]). The floors sit a little
 * under the rates measured when they were set (2026-12-13), so small tuning changes pass and real
 * losses fail.
 */
class SyntheticBubbleRegressionTest {
    private class Score(var hit: Int = 0, var bubbles: Int = 0, var ok: Int = 0, var others: Int = 0) {
        val hitRate get() = hit.toDouble() / bubbles
        val okRate get() = ok.toDouble() / others
        override fun toString() = "bubbles %.3f (%d/%d), left alone %.3f (%d/%d)".format(hitRate, hit, bubbles, okRate, ok, others)
    }

    private fun score(pages: List<SyntheticComics.Built>, ocr: String): Score {
        val s = Score()
        for (built in pages) {
            val page = built.page
            val hints = OcrHints.forPage(built, ocr)
            fun find(x: Int, y: Int) = BubbleFinder.findShape(page.luma, page.width, page.height, x, y, hints)
            for (item in page.items) for (t in item.taps) {
                val found = find(t.x, t.y)
                if (item.kind.positive) {
                    s.bubbles++
                    if (found != null && item.rect != null &&
                        SyntheticComics.iou(item.rect, found.rect.left, found.rect.top, found.rect.right, found.rect.bottom) >= 0.5
                    ) s.hit++
                } else {
                    s.others++
                    if (found == null) s.ok++
                }
            }
            for (a in built.artTaps) {
                s.others++
                if (find(a.tap.x, a.tap.y) == null) s.ok++
            }
        }
        return s
    }

    @Test
    fun syntheticBubblesAreFoundAndArtIsLeftAlone() {
        val pages = SyntheticComics.plan().take(PAGES).map { it() }
        val plain = score(pages, "none")
        println("no OCR: $plain")
        assertTrue("bubbles found without OCR: $plain", plain.hitRate >= MIN_HIT)
        assertTrue("non-bubbles left alone without OCR: $plain", plain.okRate >= MIN_LEFT_ALONE)
        // Text an OCR engine read only ever helps find bubbles, and doesn't open the art.
        val read = score(pages, "oracle")
        println("perfect OCR: $read")
        assertTrue("OCR must not lose bubbles: $read vs $plain", read.hit >= plain.hit)
        assertTrue("non-bubbles left alone with OCR: $read", read.okRate >= MIN_LEFT_ALONE_OCR)
    }

    private companion object {
        const val PAGES = 10
        // Measured: 0.853 of bubble taps found (0.891 with perfect OCR), 1.000 of the rest left alone.
        const val MIN_HIT = 0.82
        const val MIN_LEFT_ALONE = 0.98
        const val MIN_LEFT_ALONE_OCR = 0.97
    }
}
