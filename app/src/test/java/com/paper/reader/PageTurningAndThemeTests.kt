package com.paper.reader

import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import com.paper.reader.core.model.BookPaging
import com.paper.reader.core.model.LineSpacingPreset
import com.paper.reader.core.model.PageFlipStyle
import com.paper.reader.core.model.PageMarginPreset
import com.paper.reader.core.model.PageTurnInput
import com.paper.reader.core.model.ReaderFontFamily
import com.paper.reader.core.model.ReaderSettings
import com.paper.reader.core.model.ReaderTextAlign
import com.paper.reader.core.ui.FoldState
import com.paper.reader.core.ui.PaperThemes
import com.paper.reader.core.ui.ScreenFormFactor
import com.paper.reader.core.ui.computeReaderDisplayMetrics
import com.paper.reader.core.ui.paperTypography
import com.paper.reader.reader.common.CurlTouchZone
import com.paper.reader.reader.common.TurnTargetTracker
import com.paper.reader.reader.common.arrowTurnDelta
import com.paper.reader.reader.common.buildFoldReflectionMatrix
import com.paper.reader.reader.common.buildSpreadBackPageMatrix
import com.paper.reader.reader.common.clampRectToStage
import com.paper.reader.reader.common.clipPolygonByHalfPlane
import com.paper.reader.reader.common.computeFittedContentRect
import com.paper.reader.reader.common.computeLocalHingeFraction
import com.paper.reader.reader.common.intersectRect
import com.paper.reader.reader.common.isCenterTapZone
import com.paper.reader.reader.common.reflectPointAcrossFold
import com.paper.reader.reader.common.resolveCurlTouchZone
import com.paper.reader.reader.common.tapZoneOf
import com.paper.reader.reader.common.tapZoneTurnDelta
import com.paper.reader.reader.common.unionRects
import com.paper.reader.reader.epub.EpubLayout
import com.paper.reader.reader.epub.EpubWebViewStyling
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class PageTurningAndThemeTests {

    @Test
    fun rapidPresses_eachMoveOnePageFromThePreviousTarget() {
        val tracker = TurnTargetTracker()
        // The pager is still animating towards the first target while the next presses arrive.
        assertEquals(1, tracker.next(settledPage = 0, inMotion = false, delta = 1, pageCount = 10))
        assertEquals(2, tracker.next(settledPage = 0, inMotion = true, delta = 1, pageCount = 10))
        assertEquals(3, tracker.next(settledPage = 1, inMotion = true, delta = 1, pageCount = 10))
        // Once it has settled, presses start from the settled page again.
        assertEquals(4, tracker.next(settledPage = 3, inMotion = false, delta = 1, pageCount = 10))
    }

    @Test
    fun nextAndPreviousTogether_cancelOut() {
        val tracker = TurnTargetTracker()
        assertEquals(5, tracker.next(settledPage = 4, inMotion = false, delta = 1, pageCount = 10))
        assertEquals(4, tracker.next(settledPage = 4, inMotion = true, delta = -1, pageCount = 10))
    }

    @Test
    fun turnsPastEitherEnd_reportTheBoundary() {
        val tracker = TurnTargetTracker()
        assertNull(tracker.next(settledPage = 0, inMotion = false, delta = -1, pageCount = 10))
        assertNull(tracker.next(settledPage = 9, inMotion = false, delta = 1, pageCount = 10))
        // A burst that runs into the end stops at the last page, then reports the boundary.
        assertEquals(9, tracker.next(settledPage = 8, inMotion = false, delta = 1, pageCount = 10))
        assertNull(tracker.next(settledPage = 8, inMotion = true, delta = 1, pageCount = 10))
        assertNull(tracker.next(settledPage = 0, inMotion = false, delta = 1, pageCount = 0))
    }

    @Test
    fun tapZones_areTheOuterThirds() {
        assertEquals(-1, tapZoneOf(10f, 900))
        assertEquals(0, tapZoneOf(450f, 900))
        assertEquals(1, tapZoneOf(890f, 900))
        assertEquals(0, tapZoneOf(10f, 0))
    }

    @Test
    fun tapZonesAndArrows_flipDirectionForRtlManga() {
        // Left-to-Right (books / Western comics): right = next (+1), left = previous (-1).
        assertEquals(-1, tapZoneTurnDelta(100f, 900, isRtl = false))
        assertEquals(0, tapZoneTurnDelta(450f, 900, isRtl = false))
        assertEquals(1, tapZoneTurnDelta(800f, 900, isRtl = false))
        assertEquals(-1, arrowTurnDelta(physicalSide = -1, isRtl = false))
        assertEquals(1, arrowTurnDelta(physicalSide = 1, isRtl = false))

        // Right-to-Left (manga): left = next (+1), right = previous (-1).
        assertEquals(1, tapZoneTurnDelta(100f, 900, isRtl = true))
        assertEquals(0, tapZoneTurnDelta(450f, 900, isRtl = true))
        assertEquals(-1, tapZoneTurnDelta(800f, 900, isRtl = true))
        assertEquals(1, arrowTurnDelta(physicalSide = -1, isRtl = true))
        assertEquals(-1, arrowTurnDelta(physicalSide = 1, isRtl = true))
    }

    @Test
    fun centerTapZone_matchesMiddleThirdAndRespectsVerticalBands() {
        // Paged mode: middle third horizontally, 15%..85% vertically.
        assertTrue(isCenterTapZone(450f, 900f, width = 900, height = 1800, isVerticalScroll = false))
        assertFalse(isCenterTapZone(100f, 900f, width = 900, height = 1800, isVerticalScroll = false))
        assertFalse(isCenterTapZone(800f, 900f, width = 900, height = 1800, isVerticalScroll = false))
        assertFalse(isCenterTapZone(450f, 100f, width = 900, height = 1800, isVerticalScroll = false))
        assertFalse(isCenterTapZone(450f, 1750f, width = 900, height = 1800, isVerticalScroll = false))

        // Vertical scroll / webtoon mode: tighter 28%..72% band keeps top/bottom tap-scroll zones free.
        assertTrue(isCenterTapZone(450f, 900f, width = 900, height = 1800, isVerticalScroll = true))
        assertFalse(isCenterTapZone(450f, 360f, width = 900, height = 1800, isVerticalScroll = true))
        assertFalse(isCenterTapZone(450f, 1440f, width = 900, height = 1800, isVerticalScroll = true))
        assertFalse(isCenterTapZone(450f, 900f, width = 0, height = 1800, isVerticalScroll = false))
    }

    @Test
    fun screenMetrics_optimizeForZFoldCover_S26Plus_andZFoldInner() {
        val cover = computeReaderDisplayMetrics(
            FoldState(isWide = false, widthDp = 360, heightDp = 860),
            PageMarginPreset.STANDARD
        )
        assertEquals(ScreenFormFactor.COVER_COMPACT, cover.formFactor)
        assertTrue("cover screen uses compact margins", cover.horizontalMarginDp <= 16)
        assertTrue(cover.compactChrome)
        assertEquals(2, cover.pdfPagePaddingDp)

        val s26Plus = computeReaderDisplayMetrics(
            FoldState(isWide = false, widthDp = 412, heightDp = 915),
            PageMarginPreset.STANDARD
        )
        assertEquals(ScreenFormFactor.PHONE_STANDARD, s26Plus.formFactor)
        assertTrue(s26Plus.horizontalMarginDp > cover.horizontalMarginDp)
        assertFalse(s26Plus.compactChrome)

        val foldInner = computeReaderDisplayMetrics(
            FoldState(
                isWide = true,
                widthDp = 800,
                heightDp = 880,
                hasVerticalFold = true,
                verticalHingeWidthDp = 24
            ),
            PageMarginPreset.STANDARD
        )
        assertEquals(ScreenFormFactor.FOLDABLE_INNER, foldInner.formFactor)
        assertTrue("inner gutter clears physical hinge", foldInner.columnGutterDp >= 48)
        assertEquals("PDF spreads fill edge-to-edge on inner screen", 0, foldInner.pdfPagePaddingDp)
        assertTrue("single-column measure is capped on wide inner screen", foldInner.maxSingleColumnWidthDp in 560..660)
        assertTrue("settings sheet is width-capped on inner screen", foldInner.sheetMaxWidthDp in 420..520)

        val foldInnerZoomed = computeReaderDisplayMetrics(
            FoldState(isWide = true, widthDp = 560, heightDp = 640, hasVerticalFold = true),
            PageMarginPreset.STANDARD
        )
        assertEquals(ScreenFormFactor.FOLDABLE_INNER, foldInnerZoomed.formFactor)

        val narrow = computeReaderDisplayMetrics(
            FoldState(isWide = false, widthDp = 412, heightDp = 915),
            PageMarginPreset.NARROW
        )
        val wide = computeReaderDisplayMetrics(
            FoldState(isWide = false, widthDp = 412, heightDp = 915),
            PageMarginPreset.WIDE
        )
        assertTrue(narrow.horizontalMarginDp < s26Plus.horizontalMarginDp)
        assertTrue(s26Plus.horizontalMarginDp < wide.horizontalMarginDp)
    }

    @Test
    fun localHingeFraction_tracksPhysicalFoldAndIgnoresSplitScreen() {
        // Centered physical hinge on full-screen foldable
        assertEquals(0.5f, computeLocalHingeFraction(1000f, 0f, 2000f), 0.001f)
        // Slightly offset physical hinge within safe bounds
        assertEquals(0.49f, computeLocalHingeFraction(980f, 0f, 2000f), 0.001f)
        // Multi-window split-screen on right half (hinge at container x = 0) falls back to exact 0.5f
        assertEquals(0.5f, computeLocalHingeFraction(1000f, 1000f, 1000f), 0.001f)
        assertEquals(0.5f, computeLocalHingeFraction(null, 0f, 2000f), 0.001f)
    }

    @Test
    fun bookPaging_parsesAllThreeModesAndLegacyWireValue() {
        assertEquals(BookPaging.SWIPE, BookPaging.fromWire("paged"))
        assertEquals(BookPaging.SWIPE, BookPaging.fromWire("swipe"))
        assertEquals(BookPaging.PAGE_FLIP, BookPaging.fromWire("pageFlip"))
        assertEquals(BookPaging.SCROLL, BookPaging.fromWire("scroll"))
        assertTrue(BookPaging.SWIPE.isPaged)
        assertTrue(BookPaging.PAGE_FLIP.isPaged)
        assertFalse(BookPaging.SCROLL.isPaged)
    }

    @Test
    fun pageFlipStyle_parsesAllFourAnimationsAndExcludesFade() {
        assertEquals(PageFlipStyle.SLIDE, PageFlipStyle.fromWire("slide"))
        assertEquals(PageFlipStyle.CURL, PageFlipStyle.fromWire("curl"))
        assertEquals(PageFlipStyle.BOOK_FLIP, PageFlipStyle.fromWire("bookFlip"))
        assertEquals(PageFlipStyle.STACK, PageFlipStyle.fromWire("stack"))
        assertNull(PageFlipStyle.fromWire("fade"))
        assertNull(PageFlipStyle.fromWire("unknown"))
        assertEquals(4, PageFlipStyle.entries.size)
    }

    @Test
    fun pageTurnInput_isExclusiveSwipeOrTap() {
        val defaultSettings = ReaderSettings()
        assertEquals(PageTurnInput.SWIPE, defaultSettings.pageTurnInput)
        assertTrue(defaultSettings.swipeToTurn)
        assertFalse(defaultSettings.tapToTurn)

        val tapSettings = ReaderSettings(tapToTurn = true, swipeToTurn = false)
        assertEquals(PageTurnInput.TAP, tapSettings.pageTurnInput)

        // Legacy ambiguous state with both enabled resolves cleanly to Swipe.
        val legacyBoth = ReaderSettings(tapToTurn = true, swipeToTurn = true)
        assertEquals(PageTurnInput.SWIPE, legacyBoth.pageTurnInput)
    }

    @Test
    fun diagonalPageCurl_polygonClipAndReflectionMatrixAreExact() {
        val corners = listOf(
            Offset(0f, 0f),
            Offset(1000f, 0f),
            Offset(1000f, 1500f),
            Offset(0f, 1500f)
        )
        // Diagonal fold tilted ~22 degrees lifting bottom-right corner
        val nx = kotlin.math.cos(0.38f)
        val ny = kotlin.math.sin(0.38f)
        val dMax = 1000f * nx + 1500f * ny
        val dFold = dMax - 250f

        val peeled = clipPolygonByHalfPlane(corners, nx, ny, dFold, keepLessOrEqual = false)
        val unpeeled = clipPolygonByHalfPlane(corners, nx, ny, dFold, keepLessOrEqual = true)
        // Corner lift produces a 3-vertex triangle on the peeled side and a 5-vertex pentagon remaining.
        assertEquals(3, peeled.size)
        assertEquals(5, unpeeled.size)

        // Reflection across the fold matches the 2D GPU reflection matrix and is self-inverse.
        val corner = Offset(1000f, 1500f)
        val reflected = reflectPointAcrossFold(corner, nx, ny, dFold)
        val mat = buildFoldReflectionMatrix(nx, ny, dFold)
        val matReflected = mat.map(corner)
        assertEquals(reflected.x, matReflected.x, 0.01f)
        assertEquals(reflected.y, matReflected.y, 0.01f)

        val roundTrip = mat.map(matReflected)
        assertEquals(corner.x, roundTrip.x, 0.01f)
        assertEquals(corner.y, roundTrip.y, 0.01f)
    }

    @Test
    fun curlTouchZone_splitsFittedImageIntoUpperMiddleAndLowerThirds() {
        // Fitted image spanning y = 200..1200 (height = 1000)
        assertEquals(CurlTouchZone.UPPER, resolveCurlTouchZone(touchY = 250f, top = 200f, height = 1000f))
        assertEquals(CurlTouchZone.UPPER, resolveCurlTouchZone(touchY = 530f, top = 200f, height = 1000f))
        assertEquals(CurlTouchZone.MIDDLE, resolveCurlTouchZone(touchY = 550f, top = 200f, height = 1000f))
        assertEquals(CurlTouchZone.MIDDLE, resolveCurlTouchZone(touchY = 700f, top = 200f, height = 1000f))
        assertEquals(CurlTouchZone.MIDDLE, resolveCurlTouchZone(touchY = 850f, top = 200f, height = 1000f))
        assertEquals(CurlTouchZone.LOWER, resolveCurlTouchZone(touchY = 870f, top = 200f, height = 1000f))
        assertEquals(CurlTouchZone.LOWER, resolveCurlTouchZone(touchY = 1200f, top = 200f, height = 1000f))
        // Clamps above/below fitted bounds and handles degenerate height safely.
        assertEquals(CurlTouchZone.UPPER, resolveCurlTouchZone(touchY = 0f, top = 200f, height = 1000f))
        assertEquals(CurlTouchZone.LOWER, resolveCurlTouchZone(touchY = 1800f, top = 200f, height = 1000f))
        assertEquals(CurlTouchZone.LOWER, resolveCurlTouchZone(touchY = 500f, top = 200f, height = 0f))
    }

    @Test
    fun boundSpreadBackPageMatrix_preservesOrientationStopsAtSpineAndMapsCornersExactly() {
        val hingeX = 500f
        val pageW = 400f
        val top = 100f
        val bottom = 1100f

        // 1. At t = 1 (fold flush along the vertical center spine, ny = 0, dFold = nx * hingeX),
        //    the matrix collapses to the exact identity for both LTR (+1) and RTL (-1).
        for (nx in listOf(1f, -1f)) {
            val mat = buildSpreadBackPageMatrix(nx = nx, ny = 0f, dFold = nx * hingeX, hingeX = hingeX)
            for (pt in listOf(Offset(100f, 100f), Offset(500f, 600f), Offset(900f, 1100f))) {
                val mapped = mat.map(pt)
                assertEquals(pt.x, mapped.x, 0.01f)
                assertEquals(pt.y, mapped.y, 0.01f)
            }
        }

        // 2. For an intermediate diagonal fold (LTR lower corner lift), the outer corner of the
        //    next left page (hingeX - pageW, bottom) maps onto the exact reflected position of
        //    the turning right page's outer corner (hingeX + pageW, bottom), with det = +1 (upright).
        val tiltRad = 0.25f
        val nx = kotlin.math.cos(tiltRad)
        val ny = kotlin.math.sin(tiltRad)
        val dMax = (hingeX + pageW) * nx + bottom * ny
        val dSpineMax = maxOf(hingeX * nx + top * ny, hingeX * nx + bottom * ny)
        val t = 0.5f
        val dFold = dMax - t * (dMax - dSpineMax)

        // Center spine segment never detaches (every spine point stays on the unpeeled <= dFold side).
        assertTrue(hingeX * nx + top * ny < dFold)
        assertTrue(hingeX * nx + bottom * ny < dFold)

        val mat = buildSpreadBackPageMatrix(nx, ny, dFold, hingeX)
        val backOuterCorner = Offset(hingeX - pageW, bottom)
        val frontOuterCorner = Offset(hingeX + pageW, bottom)
        val expectedPos = reflectPointAcrossFold(frontOuterCorner, nx, ny, dFold)
        val actualPos = mat.map(backOuterCorner)
        assertEquals(expectedPos.x, actualPos.x, 0.05f)
        assertEquals(expectedPos.y, actualPos.y, 0.05f)

        // Orientation check: 2D cross product of mapped unit basis vectors equals +1 (no mirroring).
        val o = mat.map(Offset(0f, 0f))
        val ex = mat.map(Offset(1f, 0f)) - o
        val ey = mat.map(Offset(0f, 1f)) - o
        val det = ex.x * ey.y - ex.y * ey.x
        assertEquals(1f, det, 0.001f)

        // 3. RTL middle roll halfway across (foldX = hingeX - pageW/2, nx = -1, ny = 0):
        //    outer edge of next right page (hingeX + pageW) lands directly on the center spine (hingeX).
        val rtlFoldX = hingeX - pageW * 0.5f
        val rtlMat = buildSpreadBackPageMatrix(nx = -1f, ny = 0f, dFold = -rtlFoldX, hingeX = hingeX)
        val rtlOuter = rtlMat.map(Offset(hingeX + pageW, 600f))
        assertEquals(hingeX, rtlOuter.x, 0.01f)
        assertEquals(600f, rtlOuter.y, 0.01f)
    }

    @Test
    fun fittedContentRect_matchesImageBoundsInsteadOfFullScreenInFitMode() {
        // Portrait manga page (700x1000) fitted into a tall phone screen (1080x2400):
        // fills full width (1080) with height = 1080 / 0.7 = 1542.86, centered vertically.
        val tallFit = computeFittedContentRect(
            containerWidth = 1080f,
            containerHeight = 2400f,
            contentWidth = 700,
            contentHeight = 1000,
            contentScale = ContentScale.Fit,
            alignment = Alignment.Center
        )
        assertEquals(0f, tallFit.left, 1f)
        assertEquals(1080f, tallFit.right, 1f)
        assertEquals(429f, tallFit.top, 2f)
        assertEquals(1971f, tallFit.bottom, 2f)

        // Portrait page (700x1000) fitted into a wide foldable inner screen (1800x2000):
        // fills full height (2000) with width = 1400, centered horizontally (x = 200..1600).
        val wideFit = computeFittedContentRect(
            containerWidth = 1800f,
            containerHeight = 2000f,
            contentWidth = 700,
            contentHeight = 1000,
            contentScale = ContentScale.Fit,
            alignment = Alignment.Center
        )
        assertEquals(200f, wideFit.left, 1f)
        assertEquals(1600f, wideFit.right, 1f)
        assertEquals(0f, wideFit.top, 1f)
        assertEquals(2000f, wideFit.bottom, 1f)

        // Wide double-page spread (1600x1000) fitted into a tall phone (1080x2400):
        val spreadOnPhone = computeFittedContentRect(
            containerWidth = 1080f,
            containerHeight = 2400f,
            contentWidth = 1600,
            contentHeight = 1000,
            contentScale = ContentScale.Fit,
            alignment = Alignment.Center
        )
        assertEquals(0f, spreadOnPhone.left, 1f)
        assertEquals(1080f, spreadOnPhone.right, 1f)
        assertEquals(675f, spreadOnPhone.height, 2f)

        // Two facing pages union cleanly across the hinge; solo cover only intersects its own half.
        val leftPage = Rect(120f, 100f, 900f, 1900f)
        val rightPage = Rect(900f, 100f, 1680f, 1900f)
        val spreadUnion = unionRects(leftPage, rightPage)
        assertEquals(Rect(120f, 100f, 1680f, 1900f), spreadUnion)
        assertNull(intersectRect(rightPage, Rect(0f, 0f, 900f, 2000f)))
        assertEquals(rightPage, clampRectToStage(rightPage, 1800f, 2000f))
    }

    @Test
    fun themes_resolveSystemAndExplicitChoices() {
        assertEquals(PaperThemes.DARK, PaperThemes.resolve(PaperThemes.SYSTEM_ID, systemDark = true))
        assertEquals(PaperThemes.LIGHT, PaperThemes.resolve(PaperThemes.SYSTEM_ID, systemDark = false))
        assertEquals(PaperThemes.LIGHT, PaperThemes.resolve("light", systemDark = true))
        assertEquals(PaperThemes.SEPIA, PaperThemes.resolve("sepia", systemDark = true))
        assertEquals(PaperThemes.DARK, PaperThemes.resolve("dark", systemDark = false))
        assertEquals(PaperThemes.LIGHT, PaperThemes.resolve("removed-theme", systemDark = false))
        assertEquals(PaperThemes.SYSTEM_ID, PaperThemes.choices.first().first)
        assertEquals(PaperThemes.all.size + 1, PaperThemes.choices.size)
    }

    /** Every theme keeps text readable (WCAG AA 4.5:1) on each surface it is drawn on. */
    @Test
    fun everyTheme_keepsTextReadableOnItsSurfaces() {
        for (theme in PaperThemes.all) {
            val p = theme.palette
            val surfaces = mapOf(
                "page" to p.readingPage,
                "card" to p.coverPaper,
                "chrome" to p.chrome,
                "currentRow" to p.currentRowHighlight
            )
            val texts = mapOf("ink" to p.ink, "quiet" to p.quietText, "teal" to p.accentTeal, "rust" to p.rust)
            for ((sName, surface) in surfaces) {
                for ((tName, text) in texts) {
                    val ratio = contrast(text, surface)
                    assertTrue("${theme.id}: $tName on $sName is ${"%.2f".format(ratio)}:1", ratio >= 4.5)
                }
            }
            // Inverted buttons (ink background, paper label) and selected segments stay readable too.
            assertTrue(contrast(p.coverPaper, p.ink) >= 4.5)
            assertTrue(contrast(p.ink, p.segmentSelected) >= 4.5)
            assertTrue(contrast(p.ink, p.segmentBackground) >= 4.5)
        }
    }

    @Test
    fun epubCss_usesThePaletteAndNeverBareViewportHeight() {
        val dark = PaperThemes.DARK.palette
        val css = EpubWebViewStyling.css(EpubLayout(columns = 1), dark)
        assertTrue(css.contains(hexOf(dark.readingPage)))
        assertTrue(css.contains(hexOf(dark.ink)))
        assertTrue("dark books override hard-coded text colors", css.contains("color: inherit !important"))
        assertTrue(css.contains("column-count: 1"))
        // `vh` resolves to 0 inside the WebView, so it may only appear as a var() fallback.
        assertFalse(Regex("""(?<!, )100vh""").containsMatchIn(css))

        val light = EpubWebViewStyling.css(EpubLayout(columns = 0), PaperThemes.LIGHT.palette)
        assertFalse("light books keep their own colors", light.contains("color: inherit"))
        assertFalse("scroll mode has no columns", light.contains("column-count"))
    }

    @Test
    fun typography_leavesTextColorUnspecifiedSoMaterialComponentsUseLocalContentColor() {
        val t = paperTypography()
        val styles = listOf(
            t.displaySmall, t.headlineMedium, t.headlineSmall,
            t.titleLarge, t.titleMedium, t.titleSmall,
            t.bodyLarge, t.bodyMedium, t.bodySmall,
            t.labelLarge, t.labelMedium, t.labelSmall
        )
        for (style in styles) {
            assertEquals(
                "Typography must not hardcode color (would override Button/Snackbar/OutlinedTextField LocalContentColor)",
                Color.Unspecified,
                style.color
            )
        }
    }

    @Test
    fun epubScript_carriesTheChapterConfigAndLiveUpdate() {
        val js = EpubWebViewStyling.injectJs(
            layout = EpubLayout(columns = 2, pageFlipAnimation = true),
            palette = PaperThemes.LIGHT.palette,
            token = 7,
            startAtEnd = true,
            tapToTurn = false,
            swipeToTurn = true
        )
        assertTrue(js.contains("{cols:2,token:7,end:true,tap:false,swipe:true,flip:true}"))
        assertTrue(js.contains("PaperBridge"))
        assertTrue(js.contains("toggleChrome"))
        assertTrue(js.contains("onFlipReady"))
        assertTrue(js.contains("translate3d"))

        val update = EpubWebViewStyling.updateJs(
            layout = EpubLayout(
                columns = 1,
                pageFlipAnimation = false,
                fontFamily = ReaderFontFamily.SANS,
                lineHeight = LineSpacingPreset.RELAXED.multiplier,
                horizontalMarginDp = 32,
                maxSingleColumnWidthDp = 620,
                textAlign = ReaderTextAlign.LEFT
            ),
            palette = PaperThemes.DARK.palette,
            tapToTurn = true,
            swipeToTurn = false
        )
        assertTrue(update.contains("window.__paper.update("))
        assertTrue(update.contains(hexOf(PaperThemes.DARK.palette.readingPage)))
        assertTrue(update.contains("sans-serif"))
        assertTrue(update.contains("1.95"))
        assertTrue(update.contains("text-align: left"))
        assertTrue(update.contains("620px"))
        assertTrue(update.contains(",1,true,false,false);"))
    }

    private fun hexOf(c: Color): String = String.format("#%06X", c.toArgb() and 0xFFFFFF)

    private fun luminance(c: Color): Double {
        fun ch(v: Float): Double = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }
}
