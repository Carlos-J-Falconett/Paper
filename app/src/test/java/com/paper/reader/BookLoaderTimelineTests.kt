package com.paper.reader

import com.paper.reader.core.ui.BookFrame
import com.paper.reader.core.ui.BookTimeline
import com.paper.reader.core.ui.PopEase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The book loader's animation is a pure function of time: check its phases. */
class BookLoaderTimelineTests {
    @Test
    fun dropsInOpensAndFlipsWhileLoading() {
        val start = BookTimeline.frame(0.0, null)
        assertEquals(-1f, start.offset, 1e-4f)
        assertEquals(0f, start.alpha, 1e-4f)
        assertEquals(0f, start.coverAngle, 1e-4f)

        val opening = BookTimeline.frame(BookTimeline.DROP + BookTimeline.OPEN / 2, null)
        assertTrue(opening.coverAngle < 0f && opening.coverAngle > -180f)

        // Long after starting, the book is open with a page in flight and never finishes.
        for (t in listOf(1.0, 5.3, 60.0, 3600.2)) {
            val f = BookTimeline.frame(t, null)
            assertEquals(-180f, f.coverAngle, 1e-4f)
            assertTrue("pages in flight at $t", f.pages.isNotEmpty())
            assertTrue(f.pages.all { it.progress in 0f..1f })
            assertFalse(f.finished)
        }
    }

    @Test
    fun finishesThePageInFlightThenClosesAndLeaves() {
        val stop = 1.4
        // The page that started before stopping still lands.
        val landing = BookTimeline.frame(stop + 0.1, stop)
        assertTrue(landing.pages.isNotEmpty())
        // ...then the book closes, rises and is finished.
        var t = stop
        var closed = false
        while (t < stop + 5) {
            val f = BookTimeline.frame(t, stop)
            if (f.finished) break
            if (f.pages.isEmpty() && f.coverAngle == 0f) closed = true
            t += 0.01
        }
        assertTrue("closes before leaving", closed)
        assertEquals(BookFrame.Finished, BookTimeline.frame(t, stop))
    }

    @Test
    fun popEntranceGrowsInPlace() {
        assertEquals(0.0, PopEase.scaleIn(0.0), 1e-9)
        assertEquals(1.0, PopEase.scaleIn(1.0), 1e-9)
        assertTrue((0..100).any { PopEase.scaleIn(it / 100.0) > 1.0 }) // a little overshoot
        assertEquals(0.0, PopEase.scaleOut(1.0), 1e-9)
        val f = BookTimeline.frame(0.0, null, pop = true)
        assertEquals(0f, f.offset, 1e-4f)
        assertEquals(0f, f.scale, 1e-4f)
    }
}
