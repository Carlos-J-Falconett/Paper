package com.paper.reader

import android.view.Surface
import com.paper.reader.reader.epub.CutoutRectPx
import com.paper.reader.reader.epub.HiddenCameras
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a foldable's unreported inner camera lies in the reader's window. */
class HiddenCamerasTests {
    private val fold7 = CutoutRectPx(1665, 22, 1747, 104)

    @Test
    fun theFold7InnerScreenCameraIsFoundAtFullResolution() {
        assertEquals(listOf(fold7), HiddenCameras.inWindow("SM-F976W", 2256, 2504, Surface.ROTATION_0, 0, 0))
        assertEquals(listOf(fold7), HiddenCameras.inWindow("SM-F976B", 2256, 2504, Surface.ROTATION_0, 0, 0))
    }

    @Test
    fun otherScreensAndDevicesHaveNone() {
        // The cover screen reports its own camera.
        assertTrue(HiddenCameras.inWindow("SM-F976W", 1080, 2520, Surface.ROTATION_0, 0, 0).isEmpty())
        assertTrue(HiddenCameras.inWindow("Pixel 9", 2256, 2504, Surface.ROTATION_0, 0, 0).isEmpty())
    }

    @Test
    fun aLowerResolutionSettingScalesIt() {
        val scaled = HiddenCameras.inWindow("SM-F976W", 1692, 1878, Surface.ROTATION_0, 0, 0).single()
        assertEquals(CutoutRectPx(1249, 17, 1310, 78), scaled)
    }

    @Test
    fun turningTheScreenMovesItToTheMatchingEdge() {
        // Natural top edge → left edge at ROTATION_90, right edge at ROTATION_270 (as Android rotates cutouts).
        val left = HiddenCameras.inWindow("SM-F976W", 2504, 2256, Surface.ROTATION_90, 0, 0).single()
        assertEquals(CutoutRectPx(22, 2256 - 1747, 104, 2256 - 1665), left)
        val right = HiddenCameras.inWindow("SM-F976W", 2504, 2256, Surface.ROTATION_270, 0, 0).single()
        assertEquals(CutoutRectPx(2504 - 104, 1665, 2504 - 22, 1747), right)
        val upsideDown = HiddenCameras.inWindow("SM-F976W", 2256, 2504, Surface.ROTATION_180, 0, 0).single()
        assertEquals(CutoutRectPx(2256 - 1747, 2504 - 104, 2256 - 1665, 2504 - 22), upsideDown)
    }

    @Test
    fun aWindowThatDoesNotStartAtTheCornerSeesItShifted() {
        val shifted = HiddenCameras.inWindow("SM-F976W", 2256, 2504, Surface.ROTATION_0, 1128, 0).single()
        assertEquals(CutoutRectPx(1665 - 1128, 22, 1747 - 1128, 104), shifted)
    }
}
