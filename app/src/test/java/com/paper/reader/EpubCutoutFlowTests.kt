package com.paper.reader

import com.paper.reader.reader.epub.CutoutRectPx
import com.paper.reader.reader.epub.EpubCutoutFlow
import com.paper.reader.reader.epub.LineSlotLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpubCutoutFlowTests {

    @Test
    fun topCenterPunchHole_splitsTopLinesAroundBothSidesAndRestoresFullWidthBelow() {
        // 1080px phone with top-center punch-hole at x=495..585, y=0..92.
        val windowCutouts = listOf(CutoutRectPx(left = 495, top = 0, right = 585, bottom = 92))
        // Column starts at x=60, y=72, width=960, height=2000; 24px horizontal / 18px vertical breathing pad.
        val colCutouts = EpubCutoutFlow.toColumnCutouts(
            windowCutouts = windowCutouts,
            columnLeftInWindowPx = 60,
            columnTopInWindowPx = 72,
            columnWidthPx = 960,
            columnHeightPx = 2000,
            padHorizPx = 24,
            padVertPx = 18
        )
        assertEquals(listOf(CutoutRectPx(left = 411, top = 0, right = 549, bottom = 38)), colCutouts)

        // Line 1 (y=0..48) overlaps the camera -> splits across left [0..411] and right [549..960].
        val line1 = EpubCutoutFlow.lineSlot(colCutouts, areaWidthPx = 960, yTop = 0, yBottom = 48, minUsableSpanPx = 150)
        assertEquals(LineSlotLayout.SplitAround(leftEndPx = 411, rightStartPx = 549, columnWidthPx = 960), line1)

        // Line 2 (y=48..96) is completely below the padded camera bottom (38) -> full width!
        val line2 = EpubCutoutFlow.lineSlot(colCutouts, areaWidthPx = 960, yTop = 48, yBottom = 96, minUsableSpanPx = 150)
        assertEquals(LineSlotLayout.FullWidth, line2)
    }

    @Test
    fun leftAndRightCornerCameras_indentOnlyTheBlockedSide() {
        val leftCam = listOf(CutoutRectPx(left = 0, top = 0, right = 110, bottom = 70))
        val slotLeft = EpubCutoutFlow.lineSlot(leftCam, areaWidthPx = 800, yTop = 0, yBottom = 48, minUsableSpanPx = 150)
        assertEquals(LineSlotLayout.SingleSpan(startPx = 110, endPx = 800), slotLeft)

        val rightCam = listOf(CutoutRectPx(left = 690, top = 0, right = 800, bottom = 70))
        val slotRight = EpubCutoutFlow.lineSlot(rightCam, areaWidthPx = 800, yTop = 0, yBottom = 48, minUsableSpanPx = 150)
        assertEquals(LineSlotLayout.SingleSpan(startPx = 0, endPx = 690), slotRight)
    }

    @Test
    fun landscapeSideCamera_onlyIndentsMiddleLinesBesideCamera() {
        // Camera sits midway down the left edge of the column (y=420..520).
        val sideCam = listOf(CutoutRectPx(left = 0, top = 420, right = 100, bottom = 520))
        assertEquals(LineSlotLayout.FullWidth, EpubCutoutFlow.lineSlot(sideCam, 1200, yTop = 0, yBottom = 48, minUsableSpanPx = 160))
        assertEquals(
            LineSlotLayout.SingleSpan(startPx = 100, endPx = 1200),
            EpubCutoutFlow.lineSlot(sideCam, 1200, yTop = 430, yBottom = 478, minUsableSpanPx = 160)
        )
        assertEquals(LineSlotLayout.FullWidth, EpubCutoutFlow.lineSlot(sideCam, 1200, yTop = 530, yBottom = 578, minUsableSpanPx = 160))
    }

    @Test
    fun wideNotchLeavingInsufficientRoomOnBothSides_skipsBelowCutout() {
        val wideNotch = listOf(CutoutRectPx(left = 80, top = 0, right = 520, bottom = 95))
        val slot = EpubCutoutFlow.lineSlot(wideNotch, areaWidthPx = 600, yTop = 0, yBottom = 48, minUsableSpanPx = 150)
        assertEquals(LineSlotLayout.SkipBelow(clearY = 95), slot)
    }

    @Test
    fun unfoldedTwoColumnFoldable_onlyRightPageTracksRightHalfCamera() {
        // 2176px unfolded screen with inner punch-hole camera on the right half at x=1560..1640, y=10..90.
        val windowCutouts = listOf(CutoutRectPx(left = 1560, top = 10, right = 1640, bottom = 90))
        val leftCol = EpubCutoutFlow.toColumnCutouts(
            windowCutouts = windowCutouts,
            columnLeftInWindowPx = 84,
            columnTopInWindowPx = 84,
            columnWidthPx = 920,
            columnHeightPx = 1650,
            padHorizPx = 20,
            padVertPx = 16
        )
        val rightCol = EpubCutoutFlow.toColumnCutouts(
            windowCutouts = windowCutouts,
            columnLeftInWindowPx = 1172,
            columnTopInWindowPx = 84,
            columnWidthPx = 920,
            columnHeightPx = 1650,
            padHorizPx = 20,
            padVertPx = 16
        )
        assertTrue(leftCol.isEmpty())
        assertEquals(listOf(CutoutRectPx(left = 368, top = 0, right = 488, bottom = 22)), rightCol)
        assertFalse(EpubCutoutFlow.hasOverlap(leftCol, 0, 1650))
        assertTrue(EpubCutoutFlow.hasOverlap(rightCol, 0, 48))
    }

    @Test
    fun scrollSafeInsets_protectsNearestEdgeForTopAndLandscapeSideCameras() {
        val topCam = listOf(CutoutRectPx(left = 495, top = 0, right = 585, bottom = 90))
        assertEquals(
            CutoutRectPx(left = 0, top = 106, right = 0, bottom = 0),
            EpubCutoutFlow.scrollSafeInsetsPx(topCam, 0, 0, 1080, 2340, padPx = 16)
        )

        val leftCam = listOf(CutoutRectPx(left = 0, top = 495, right = 90, bottom = 585))
        assertEquals(
            CutoutRectPx(left = 106, top = 0, right = 0, bottom = 0),
            EpubCutoutFlow.scrollSafeInsetsPx(leftCam, 0, 0, 2340, 1080, padPx = 16)
        )
    }
}
