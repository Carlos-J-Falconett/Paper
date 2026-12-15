package com.paper.reader

import com.paper.reader.core.model.ComicDisplayPrefs
import com.paper.reader.core.model.ComicDisplaySettings
import com.paper.reader.core.model.CoverPageMode
import com.paper.reader.core.model.PageFit
import com.paper.reader.reader.comic.PageSizing
import com.paper.reader.reader.comic.PageCrop
import com.paper.reader.reader.comic.PageHalf
import com.paper.reader.reader.comic.PageView
import com.paper.reader.reader.comic.PageViews
import com.paper.reader.reader.comic.PixelRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ComicDisplayTests {

    // ------------------------------------------------------------------ split double pages

    @Test
    fun widePagesSplitIntoHalvesInReadingOrder() {
        val rtl = PageViews.build(pageCount = 4, widePages = setOf(2), split = true, rtl = true)
        assertEquals(
            listOf(PageView(0), PageView(1), PageView(2, PageHalf.RIGHT), PageView(2, PageHalf.LEFT), PageView(3)),
            rtl
        )
        val ltr = PageViews.build(pageCount = 4, widePages = setOf(2), split = true, rtl = false)
        assertEquals(PageView(2, PageHalf.LEFT), ltr[2])
        assertEquals(PageView(2, PageHalf.RIGHT), ltr[3])
    }

    @Test
    fun withoutSplittingEveryPageIsOneView() {
        val views = PageViews.build(pageCount = 3, widePages = setOf(1), split = false, rtl = true)
        assertEquals(listOf(PageView(0), PageView(1), PageView(2)), views)
    }

    @Test
    fun viewIndexFindsTheFirstHalfOfAPage() {
        val views = PageViews.build(pageCount = 6, widePages = setOf(1, 4), split = true, rtl = true)
        assertEquals(0, PageViews.indexOf(views, 0))
        assertEquals(1, PageViews.indexOf(views, 1))
        assertEquals(3, PageViews.indexOf(views, 2))
        assertEquals(5, PageViews.indexOf(views, 4))
        assertEquals(7, PageViews.indexOf(views, 5))
        assertEquals(7, PageViews.indexOf(views, 99))
    }

    @Test
    fun halvesCoverThePage() {
        assertEquals(PixelRect(0, 0, 500, 700), PixelRect.half(1001, 700, PageHalf.LEFT))
        assertEquals(PixelRect(500, 0, 1001, 700), PixelRect.half(1001, 700, PageHalf.RIGHT))
        assertEquals(PixelRect(0, 0, 1001, 700), PixelRect.half(1001, 700, null))
    }

    // ------------------------------------------------------------------ crop margins

    private fun page(w: Int, h: Int, background: Int, fill: (x: Int, y: Int) -> Int?): IntArray =
        IntArray(w * h) { i -> fill(i % w, i / w) ?: background }

    @Test
    fun whiteMarginsAreFoundAroundTheArt() {
        val w = 200
        val h = 300
        val rnd = Random(7)
        // Art from x 30..169, y 40..259, with scan noise on the paper.
        val luma = page(w, h, 250) { x, y ->
            if (x in 30..169 && y in 40..259) 20 + rnd.nextInt(60) else 245 + rnd.nextInt(10)
        }
        val b = PageCrop.contentBounds(luma, w, h).also { assertNotNull(it) }!!
        assertEquals(30f / w, b.left, 0.02f)
        assertEquals(40f / h, b.top, 0.02f)
        assertEquals(170f / w, b.right, 0.02f)
        assertEquals(260f / h, b.bottom, 0.02f)
        // The safety margin keeps every ink pixel.
        assertTrue(b.left * w <= 30 && b.right * w >= 170)
    }

    @Test
    fun blackScanBorderIsCropped() {
        val luma = page(160, 240, 8) { x, y -> if (x in 20..139 && y in 20..219) 200 else null }
        val b = PageCrop.contentBounds(luma, 160, 240).also { assertNotNull(it) }!!
        assertTrue(b.left > 0.08f && b.right < 0.92f)
    }

    @Test
    fun dustSpecksDoNotStopTheCrop() {
        val luma = page(200, 300, 250) { x, y ->
            when {
                x == 3 && y == 150 -> 0 // one dust speck near the edge
                x in 40..159 && y in 40..259 -> 30
                else -> null
            }
        }
        val b = PageCrop.contentBounds(luma, 200, 300).also { assertNotNull(it) }!!
        assertTrue("the speck must not count as art", b.left > 0.15f)
    }

    @Test
    fun artToTheEdgesOrBlankPagesAreLeftAlone() {
        // Full-bleed art: corners are mid-grey, so there is no plain border.
        val bleed = page(100, 150, 128) { x, y -> (x + y) % 256 }
        assertNull(PageCrop.contentBounds(bleed, 100, 150))
        // A nearly blank page: cropping would blow up a tiny mark.
        val blank = page(100, 150, 250) { x, y -> if (x in 48..52 && y in 70..75) 0 else null }
        assertNull(PageCrop.contentBounds(blank, 100, 150))
        // Art already fills the page apart from a thin line: not worth shifting.
        val full = page(100, 150, 250) { x, y -> if (x in 1..98 && y in 1..148) 20 else null }
        assertNull(PageCrop.contentBounds(full, 100, 150))
    }

    @Test
    fun boundsMapIntoTheHalfBeingShown() {
        val rect = PageCrop.Bounds(0.1f, 0.05f, 0.9f, 0.95f).applyTo(PixelRect(500, 0, 1000, 700))
        assertEquals(PixelRect(550, 35, 950, 665), rect)
    }

    // ------------------------------------------------------------------ settings

    @Test
    fun titleSettingsOverrideGlobalAndCanBeCleared() {
        val global = ComicDisplaySettings(cropMargins = true)
        val own = ComicDisplaySettings(shiftSpreads = true, saturation = 0f)
        var prefs = ComicDisplayPrefs().withGlobal(global).withTitle("ls:1", own)
        assertEquals(own, prefs.effectiveFor("ls:1"))
        assertEquals(global, prefs.effectiveFor("ls:2"))
        assertEquals(global, prefs.effectiveFor(null))
        assertTrue(prefs.hasOwn("ls:1"))

        prefs = ComicDisplayPrefs.decode(prefs.encode())
        assertEquals(own, prefs.effectiveFor("ls:1"))

        prefs = prefs.withTitle("ls:1", null)
        assertFalse(prefs.hasOwn("ls:1"))
        assertEquals(global, prefs.effectiveFor("ls:1"))
    }

    @Test
    fun badStoredDataFallsBackToDefaults() {
        assertEquals(ComicDisplayPrefs(), ComicDisplayPrefs.decode("{not json"))
        assertEquals(ComicDisplayPrefs(), ComicDisplayPrefs.decode(null))
        val wild = ComicDisplayPrefs.decode("""{"global":{"contrast":9.0,"brightness":-5,"future":"x"}}""")
        assertEquals(ComicDisplaySettings.MAX_CONTRAST, wild.global.contrast)
        assertEquals(ComicDisplaySettings.MIN_BRIGHTNESS, wild.global.brightness)
        assertEquals(CoverPageMode.AUTO, ComicDisplaySettings().effectiveCoverPageMode)
        assertEquals(CoverPageMode.PAIRED, ComicDisplaySettings(shiftSpreads = true).effectiveCoverPageMode)
        assertEquals(CoverPageMode.ALONE, ComicDisplaySettings(coverPageMode = CoverPageMode.ALONE).effectiveCoverPageMode)
    }

    @Test
    fun pageSizing_uniformFitIgnoresWideSpreadsAndMatchesEveryRegularPage() {
        // Wide 2-page spreads (1.42, 1.50) are excluded from the canonical single-page aspect ratio.
        val canonical = PageSizing.canonicalPageAspect(listOf(0.68f, 0.72f, 1.42f, 0.70f, 1.50f))
        assertEquals(0.70f, canonical, 0.001f)

        // Two facing panes of the same dimensions produce identical pixel width & height.
        val (w, h) = PageSizing.uniformFitSize(paneWidth = 900f, paneHeight = 1600f, canonicalAspect = canonical)
        assertEquals(900f, w, 0.01f)
        assertEquals(900f / 0.70f, h, 0.01f)

        // Wide pane fits to full height with canonical width.
        val (w2, h2) = PageSizing.uniformFitSize(paneWidth = 1200f, paneHeight = 1000f, canonicalAspect = canonical)
        assertEquals(700f, w2, 0.01f)
        assertEquals(1000f, h2, 0.01f)
    }

    @Test
    fun pageSizing_stretch80FillsWidthAt80PercentHeightAndPersists() {
        val (w, h) = PageSizing.stretch80Size(paneWidth = 1080f, paneHeight = 2000f)
        assertEquals(1080f, w, 0.01f)
        assertEquals(1600f, h, 0.01f)

        val prefs = ComicDisplayPrefs().withGlobal(ComicDisplaySettings(pageFit = PageFit.STRETCH_80))
        val restored = ComicDisplayPrefs.decode(prefs.encode())
        assertEquals(PageFit.STRETCH_80, restored.global.pageFit)
    }

    private fun apply(m: FloatArray, r: Float, g: Float, b: Float): FloatArray =
        FloatArray(3) { row -> m[row * 5] * r + m[row * 5 + 1] * g + m[row * 5 + 2] * b + m[row * 5 + 4] }

    @Test
    fun neutralSettingsLeaveColorsAlone() {
        val m = ComicDisplaySettings().colorMatrix()
        val out = apply(m, 10f, 128f, 240f)
        assertEquals(10f, out[0], 0.001f)
        assertEquals(128f, out[1], 0.001f)
        assertEquals(240f, out[2], 0.001f)
        assertFalse(ComicDisplaySettings().hasColorAdjustments)
    }

    @Test
    fun contrastPivotsOnMidGreyAndBrightnessShifts() {
        val m = ComicDisplaySettings(contrast = 2f).colorMatrix()
        assertEquals(127.5f, apply(m, 127.5f, 127.5f, 127.5f)[0], 0.01f)
        assertEquals(255f, apply(m, 191.25f, 0f, 0f)[0], 0.01f)
        val bright = ComicDisplaySettings(brightness = 0.2f).colorMatrix()
        assertEquals(51f + 100f, apply(bright, 100f, 0f, 0f)[0], 0.01f)
    }

    @Test
    fun zeroSaturationIsGrayscale() {
        val m = ComicDisplaySettings(saturation = 0f).colorMatrix()
        val out = apply(m, 200f, 40f, 90f)
        assertEquals(out[0], out[1], 0.01f)
        assertEquals(out[1], out[2], 0.01f)
    }

    // ------------------------------------------------------------------ speech bubbles

    /**
     * A 300×400 page: white margins of 20 px, a mid-grey panel, and a white elliptic bubble
     * (outline 3 px) centred at (150, 150), 120×70, with lettering rows inside.
     */
    private fun bubblePage(withText: Boolean = true): IntArray {
        val w = 300
        val h = 400
        return IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x < 20 || y < 20 || x >= w - 20 || y >= h - 20) return@IntArray 250
            val dx = (x - 150) / 60.0
            val dy = (y - 150) / 35.0
            val r = dx * dx + dy * dy
            when {
                r <= 0.82 -> {
                    // Letters are 4×7 cells drawn as strokes (their middle stays paper), like real lettering.
                    val ly = (y - 135) % 12
                    val lx = x % 4
                    val stroke = ly == 0 || ly == 6 || lx == 0 || lx == 3
                    val letters = withText && y in 135..165 && ly < 7 && x in 105..195 && (x / 4) % 2 == 0 && stroke
                    if (letters) 15 else 248
                }
                r <= 1.0 -> 10 // outline
                else -> 110 + (x * 7 + y * 3) % 40 // art
            }
        }
    }

    @Test
    fun tapOnLetteringFindsTheWholeBubble() {
        val page = bubblePage()
        val onLetter = com.paper.reader.reader.comic.BubbleFinder.find(page, 300, 400, seedX = 108, seedY = 137)
        assertNotNull(onLetter)
        onLetter!!
        assertTrue(onLetter.toString(), onLetter.left in 85..100 && onLetter.right in 200..216)
        assertTrue(onLetter.toString(), onLetter.top in 112..124 && onLetter.bottom in 176..189)
        val onPaper = com.paper.reader.reader.comic.BubbleFinder.find(page, 300, 400, seedX = 150, seedY = 128)
        assertEquals(onLetter, onPaper)
    }

    @Test
    fun closedBubbleComesWithItsOwnShape() {
        val shape = com.paper.reader.reader.comic.BubbleFinder.findShape(bubblePage(), 300, 400, seedX = 108, seedY = 137)
        assertNotNull(shape)
        val mask = shape!!.mask
        assertNotNull(mask)
        val r = shape.rect
        fun at(x: Int, y: Int) = mask!![(y - r.top) * r.width + (x - r.left)]
        assertTrue("paper inside", at(150, 128))
        assertTrue("lettering inside", at(108, 137))
        assertTrue("outline kept", at(150, 150 - 34))
        // The whole text block is solid: nothing of the page shows through between lines.
        for (y in 135..165) for (x in 105..195) assertTrue("text area ($x,$y)", at(x, y))
        // The ellipse's box corners are art, cut away.
        assertTrue("corner cut", !at(r.left + 2, r.top + 2) && !at(r.right - 3, r.bottom - 3))
    }

    /** White page, a shaded art panel, a sound effect over it (outlined black letters), and an eye. */
    private fun soundEffectPage(): IntArray {
        val w = 400
        val h = 600
        return IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val inPanel = x in 20..379 && y in 100..499
            // Three letters 28×36, 12px apart, each ringed by 3px of white outline.
            val letter = (0..2).firstOrNull { k -> x in (120 + k * 40)..(147 + k * 40) && y in 280..315 }
            val outline = (0..2).any { k -> x in (117 + k * 40)..(150 + k * 40) && y in 277..318 }
            // An eye to the left: a shaded dark shape on light skin, letter-sized.
            val eye = x in 50..85 && y in 282..312
            val skin = x in 44..91 && y in 276..318
            when {
                letter != null -> 10
                eye -> if ((x + y) % 3 == 0) 15 else 150
                skin -> 235
                outline -> 250
                inPanel -> 90 + (x * 7 + y * 3) % 50
                else -> 252
            }
        }
    }

    @Test
    fun soundEffectsAreNotMagnified() {
        // Only bubble text is enlarged: tapping a sound effect drawn over the art does nothing.
        for (x in listOf(125, 175, 220)) {
            assertNull("letter at $x", com.paper.reader.reader.comic.BubbleFinder.findShape(soundEffectPage(), 400, 600, x, 298))
        }
        // Nor just beside it.
        assertNull(com.paper.reader.reader.comic.BubbleFinder.findShape(soundEffectPage(), 400, 600, 155, 298))
    }

    @Test
    fun bigLetteringInsideABubbleIsStillMagnified() {
        // A shout: big letters (sound-effect sized) inside a real outlined speech bubble.
        val w = 400
        val h = 600
        val page = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val dx = (x - 175) / 110.0
            val dy = (y - 300) / 50.0
            val d = dx * dx + dy * dy
            // Outlined 20×24 letters with a 4px stroke.
            val letter = (0..2).any { k ->
                x in (140 + k * 30)..(159 + k * 30) && y in 289..312 &&
                    (x - (140 + k * 30) < 4 || (159 + k * 30) - x < 4 || y - 289 < 4 || 312 - y < 4)
            }
            when {
                letter -> 10
                d <= 0.9 -> 250
                d <= 1.0 -> 20
                x in 20..379 && y in 100..499 -> 90 + (x * 7 + y * 3) % 50
                else -> 252
            }
        }
        val shape = com.paper.reader.reader.comic.BubbleFinder.findShape(page, w, h, 175, 300)
        assertNotNull(shape)
        assertNotNull("cut along the bubble", shape!!.mask)
        assertTrue("whole bubble", shape.rect.left <= 75 && shape.rect.right >= 275)
    }

    @Test
    fun tapOnArtNextToASoundEffectFindsNothing() {
        assertNull(com.paper.reader.reader.comic.BubbleFinder.findShape(soundEffectPage(), 400, 600, 60, 450))
        assertNull(com.paper.reader.reader.comic.BubbleFinder.findShape(soundEffectPage(), 400, 600, 175, 200))
        // The eye: dark and ringed by light skin, but shaded, and alone.
        assertNull(com.paper.reader.reader.comic.BubbleFinder.findShape(soundEffectPage(), 400, 600, 67, 297))
    }

    @Test
    fun tapsAwayFromBubblesFindNothing() {
        val page = bubblePage()
        // On the art.
        assertNull(com.paper.reader.reader.comic.BubbleFinder.find(page, 300, 400, 60, 330))
        // On the page margin (it runs along the page edges).
        assertNull(com.paper.reader.reader.comic.BubbleFinder.find(page, 300, 400, 5, 200))
        // An empty white shape with no lettering isn't a bubble.
        assertNull(com.paper.reader.reader.comic.BubbleFinder.find(bubblePage(withText = false), 300, 400, 150, 150))
    }

    @Test
    fun textWithNoBubbleAroundItIsNotMagnified() {
        // White sky over the whole top half, lettering in it with no outline around it.
        val w = 300
        val h = 400
        val page = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                y < 200 -> {
                    val letters = y in 80..110 && (y - 80) % 12 < 7 && x in 120..180 && (x / 4) % 2 == 0
                    if (letters) 15 else 248
                }
                else -> 110 + (x * 7 + y * 3) % 40
            }
        }
        // Narration in open sky has no bubble: only bubbles (and boxes) are enlarged.
        assertNull(com.paper.reader.reader.comic.BubbleFinder.find(page, w, h, seedX = 150, seedY = 95))
    }

    /** A page of shaded art to draw bubbles, boxes and lettering on (letters are stroked 4×7 cells, 8 px apart, rows 12 px apart). */
    private class Drawing(val w: Int, val h: Int) {
        val px = IntArray(w * h) { i -> 110 + ((i % w) * 7 + (i / w) * 3) % 40 }
        private fun fill(test: (Int, Int) -> Boolean, v: Int) {
            for (y in 0 until h) for (x in 0 until w) if (test(x, y)) px[y * w + x] = v
        }
        fun rectOutline(l: Int, t: Int, r: Int, b: Int) = fill({ x, y -> x in l - 2..r + 2 && y in t - 2..b + 2 }, 10)
        fun rectPaper(l: Int, t: Int, r: Int, b: Int) = fill({ x, y -> x in l..r && y in t..b }, 248)
        fun ellipseOutline(cx: Int, cy: Int, rx: Int, ry: Int) = fill({ x, y -> sq(x - cx, rx + 3) + sq(y - cy, ry + 3) <= 1.0 }, 10)
        fun ellipsePaper(cx: Int, cy: Int, rx: Int, ry: Int) = fill({ x, y -> sq(x - cx, rx) + sq(y - cy, ry) <= 1.0 }, 248)
        fun text(l: Int, t: Int, letters: Int, rows: Int) {
            for (k in 0 until rows) for (j in 0 until letters) {
                val lx = l + j * 8
                val ty = t + k * 12
                for (y in ty until ty + 7) for (x in lx until lx + 4) {
                    if (y == ty || y == ty + 6 || x == lx || x == lx + 3) px[y * w + x] = 15
                }
            }
        }
        private fun sq(d: Int, r: Int) = (d.toDouble() / r).let { it * it }
    }

    private fun dump(d: Drawing, name: String) {
        val dir = System.getenv("BUBBLE_DUMP") ?: return
        java.io.File(dir, "${name}_${d.w}x${d.h}.gray").writeBytes(ByteArray(d.px.size) { d.px[it].toByte() })
    }

    @Test
    fun captionBoxesDrawnOverlappingAreEnlargedTogether() {
        // Two narration boxes drawn as one shape (one outline round both), text in each.
        val d = Drawing(400, 500)
        d.rectOutline(60, 60, 180, 140)
        d.rectOutline(160, 125, 300, 210)
        d.rectPaper(60, 60, 180, 140)
        d.rectPaper(160, 125, 300, 210)
        d.text(72, 75, 12, 4)
        d.text(175, 145, 12, 4)
        dump(d, "syn_boxes")
        for ((x, y) in listOf(74 to 77, 176 to 147)) {
            val shape = com.paper.reader.reader.comic.BubbleFinder.findShape(d.px, d.w, d.h, x, y)
            assertNotNull("tap $x,$y", shape)
            val r = shape!!.rect
            assertTrue("both boxes: $r", r.left <= 60 && r.top <= 60 && r.right >= 300 && r.bottom >= 210)
        }
    }

    @Test
    fun bubblesJoinedByABridgeAreEnlargedTogether() {
        // One character's two balloons joined by a short bridge.
        val d = Drawing(500, 600)
        d.ellipseOutline(130, 130, 75, 45)
        d.ellipseOutline(260, 250, 75, 45)
        d.rectOutline(180, 145, 205, 240)
        d.ellipsePaper(130, 130, 75, 45)
        d.ellipsePaper(260, 250, 75, 45)
        d.rectPaper(180, 145, 205, 240)
        d.text(86, 112, 12, 3)
        d.text(216, 232, 12, 3)
        dump(d, "syn_bridge")
        for ((x, y) in listOf(88 to 115, 218 to 235)) {
            val shape = com.paper.reader.reader.comic.BubbleFinder.findShape(d.px, d.w, d.h, x, y)
            assertNotNull("tap $x,$y", shape)
            val r = shape!!.rect
            assertTrue("both balloons: $r", r.left <= 60 && r.top <= 90 && r.right >= 330 && r.bottom >= 290)
        }
    }

    @Test
    fun aMarkBesideTheTextDoesntPourTheBoxIntoThePanel() {
        // A caption box in a white panel; a sparkle in the panel sits right beside its first letter.
        val d = Drawing(400, 500)
        d.rectOutline(30, 30, 370, 470)
        d.rectPaper(30, 30, 370, 470)
        d.rectOutline(150, 100, 260, 170)
        d.rectPaper(150, 100, 260, 170)
        d.text(154, 112, 12, 4)
        for (y in 120..126) for (x in 141..146) d.px[y * d.w + x] = 150
        val shape = com.paper.reader.reader.comic.BubbleFinder.findShape(d.px, d.w, d.h, 156, 115)
        assertNotNull(shape)
        val r = shape!!.rect
        assertTrue("just the box: $r", r.left >= 144 && r.right <= 266 && r.top >= 94 && r.bottom <= 176)
    }

    /**
     * A 400×500 page of shaded art with a dark bubble at (200, 220), 90×130: a black line, a white
     * line inside it, then dark screentone (dots of grey on near black), and white letters, each in
     * a black halo, in [rows] rows.
     */
    private fun screenedBubblePage(rows: Int = 2): IntArray {
        val w = 400
        val h = 500
        return IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val dx = (x - 200) / 90.0
            val dy = (y - 220) / 130.0
            val r = dx * dx + dy * dy
            // White letters: 6×9 cells (sides, top, middle and bottom bars), 10 px apart, rows 16 px
            // apart, from (160, 200).
            val lx = (x - 160) % 10
            val ly = (y - 200) % 16
            val inText = x in 160..239 && y in 200 until 200 + rows * 16 && lx in 0..5 && ly in 0..8
            val letter = inText && (lx == 0 || lx == 5 || ly == 0 || ly == 4 || ly == 8)
            val halo = x in 157..242 && y in 197 until 200 + rows * 16 - 4
            when {
                r <= 0.88 -> when {
                    letter -> 245
                    halo -> 25
                    // Screentone: a grey dot every few pixels on near black.
                    (x * 5 + y * 3) % 7 == 0 -> 165
                    (x + y * 2) % 5 == 0 -> 120
                    else -> 55
                }
                r <= 0.92 -> 245 // white line (from r = 0.88)
                r <= 1.0 -> 15 // black line
                else -> 140 + (x * 7 + y * 3) % 50 // art
            }
        }
    }

    @Test
    fun aDarkBubbleFilledWithScreentoneIsEnlargedWhole() {
        val page = screenedBubblePage()
        // On a letter, and on the fill just below the text.
        for ((x, y) in listOf(161 to 201, 200 to 238)) {
            val shape = com.paper.reader.reader.comic.BubbleFinder.findShape(page, 400, 500, x, y)
            assertNotNull("tap $x,$y", shape)
            val r = shape!!.rect
            assertTrue("whole bubble: $r", r.left <= 117 && r.right >= 283 && r.top <= 98 && r.bottom >= 342)
            assertTrue("not the art round it: $r", r.left >= 105 && r.right <= 295 && r.top >= 85 && r.bottom <= 355)
            val mask = shape.mask!!
            fun at(px: Int, py: Int) = mask[(py - r.top) * r.width + (px - r.left)]
            assertTrue("fill inside", at(200, 300))
            assertTrue("white line kept", at(200, 220 - 123))
            assertTrue("box corner cut", !at(r.left + 3, r.top + 3))
        }
        // The art beside it isn't a bubble.
        assertNull(com.paper.reader.reader.comic.BubbleFinder.findShape(page, 400, 500, 50, 450))
    }

    @Test
    fun aWordWrittenDownANarrowBubbleIsEnlarged() {
        // "G / A / H": three letters one under another in a tall, narrow bubble.
        val d = Drawing(400, 500)
        d.ellipseOutline(150, 150, 14, 40)
        d.ellipsePaper(150, 150, 14, 40)
        d.text(148, 133, 1, 3)
        dump(d, "syn_vertical")
        for (y in listOf(135, 147, 159)) {
            val shape = com.paper.reader.reader.comic.BubbleFinder.findShape(d.px, d.w, d.h, 149, y)
            assertNotNull("tap at $y", shape)
            val r = shape!!.rect
            assertTrue("the bubble: $r", r.left <= 137 && r.right >= 163 && r.top <= 111 && r.bottom >= 189)
            assertTrue("not the art: $r", r.left >= 128 && r.right <= 172 && r.top >= 102 && r.bottom <= 198)
        }
    }

    @Test
    fun aBubbleWithFaintSpeedLinesRunningIntoItIsStillFound() {
        // Faint speed lines run across the art and on into the bubble's lower left.
        val d = Drawing(400, 500)
        d.ellipseOutline(200, 220, 80, 60)
        d.ellipsePaper(200, 220, 80, 60)
        for (y in 0 until d.h) for (x in 0 until d.w) {
            val dx = (x - 200) / 80.0
            val dy = (y - 220) / 60.0
            val inBubble = dx * dx + dy * dy <= 1.0
            val streak = (x + y * 2) % 9 < 3
            if (streak && (!inBubble || (x < 190 && y > 225)) && d.px[y * d.w + x] != 10) d.px[y * d.w + x] = 195
        }
        d.text(160, 190, 10, 3)
        dump(d, "syn_streaks")
        val shape = com.paper.reader.reader.comic.BubbleFinder.findShape(d.px, d.w, d.h, 162, 192)
        assertNotNull(shape)
        val r = shape!!.rect
        assertTrue("the whole bubble: $r", r.left <= 122 && r.right >= 278 && r.top <= 162 && r.bottom >= 278)
        assertTrue("not the art: $r", r.left >= 110 && r.right <= 290 && r.top >= 150 && r.bottom <= 290)
        val mask = shape.mask!!
        fun at(x: Int, y: Int) = mask[(y - r.top) * r.width + (x - r.left)]
        assertTrue("its clean paper", at(240, 200) && at(200, 250))
    }

    /** Stroked letters 7 px tall and 3–9 px wide (mixed, like real lettering), 4 px apart, rows 12 px apart. */
    private fun mixedText(d: Drawing, l: Int, t: Int, letters: Int, rows: Int): PixelRect {
        var right = l
        for (k in 0 until rows) {
            var lx = l
            for (j in 0 until letters) {
                val lw = 3 + (j * 5 + k * 2) % 7
                val ty = t + k * 12
                for (y in ty until ty + 7) for (x in lx until lx + lw) {
                    if (y == ty || y == ty + 6 || x == lx || x == lx + lw - 1) d.px[y * d.w + x] = 15
                }
                lx += lw + 4
            }
            right = maxOf(right, lx - 4)
        }
        return PixelRect(l, t, right, t + (rows - 1) * 12 + 7)
    }

    @Test
    fun textOnPaleArtWithNoOutlineShowsOnlyItsLettering() {
        // A see-through cloud over faded art: pale, unevenly graded paper with no outline, running
        // on into the art round it. The lettering is enlarged, without the art.
        val d = Drawing(400, 500)
        for (y in 120..270) for (x in 110..300) d.px[y * d.w + x] = 254 - (x - 110) / 12 - (y - 120) / 30
        val text = mixedText(d, 150, 160, 10, 3)
        dump(d, "syn_paleart")
        val shape = com.paper.reader.reader.comic.BubbleFinder.findShape(d.px, d.w, d.h, text.left + 1, text.top + 1)
        assertNotNull(shape)
        val r = shape!!.rect
        assertTrue("the lettering: $r (text $text)", r.left <= text.left && r.right >= text.right && r.top <= text.top && r.bottom >= text.bottom)
        assertTrue("not the art round it: $r (text $text)", r.left >= text.left - 8 && r.right <= text.right + 8 && r.top >= text.top - 8 && r.bottom <= text.bottom + 8)
    }

    @Test
    fun aFaceIsNotABubble() {
        // Light grey skin inside the face's outline, with two marks in it (eyes): no bubble.
        val d = Drawing(400, 500)
        d.ellipseOutline(200, 220, 60, 75)
        for (y in 0 until d.h) for (x in 0 until d.w) {
            val dx = (x - 200) / 60.0
            val dy = (y - 220) / 75.0
            if (dx * dx + dy * dy <= 1.0) d.px[y * d.w + x] = 228
        }
        mixedText(d, 180, 210, 2, 1)
        assertNull(com.paper.reader.reader.comic.BubbleFinder.findShape(d.px, d.w, d.h, 182, 212))
        assertNull(com.paper.reader.reader.comic.BubbleFinder.findShape(d.px, d.w, d.h, 200, 250))
    }

    @Test
    fun darkArtWithLightSpecksIsNotADarkBubble() {
        // A black tree against the white sky above it and grey art elsewhere, with light gaps
        // between its leaves that line up like letters: no bubble.
        val d = Drawing(400, 500)
        for (y in 60..119) for (x in 0 until d.w) d.px[y * d.w + x] = 250
        for (y in 120..300) for (x in 100..300) d.px[y * d.w + x] = 20
        for (k in 0 until 2) for (j in 0 until 8) {
            val lx = 150 + j * 11
            val ty = 180 + k * 14
            for (y in ty until ty + 8) for (x in lx until lx + 6) {
                if (y == ty || y == ty + 7 || x == lx || x == lx + 5) d.px[y * d.w + x] = 240
            }
        }
        assertNull(com.paper.reader.reader.comic.BubbleFinder.findShape(d.px, d.w, d.h, 152, 182))
        assertNull(com.paper.reader.reader.comic.BubbleFinder.findShape(d.px, d.w, d.h, 200, 260))
    }

    @Test
    fun tapLandsOnTheRightPixelsForEachFit() {
        val rect = PixelRect(0, 0, 100, 200)
        val box = androidx.compose.ui.geometry.Size(400f, 400f)
        val fit = com.paper.reader.reader.comic.placedRect(rect, box, androidx.compose.ui.layout.ContentScale.Fit, androidx.compose.ui.Alignment.Center)
        assertEquals(androidx.compose.ui.geometry.Rect(100f, 0f, 300f, 400f), fit)
        val stretch = com.paper.reader.reader.comic.placedRect(rect, box, androidx.compose.ui.layout.ContentScale.FillBounds, androidx.compose.ui.Alignment.Center)
        assertEquals(androidx.compose.ui.geometry.Rect(0f, 0f, 400f, 400f), stretch)
        val fill = com.paper.reader.reader.comic.placedRect(rect, box, androidx.compose.ui.layout.ContentScale.Crop, androidx.compose.ui.Alignment.Center)
        assertEquals(androidx.compose.ui.geometry.Rect(0f, -200f, 400f, 600f), fill)
    }
}
