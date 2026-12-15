package com.paper.reader.reader.epub

import android.os.Build
import android.view.Surface
import android.view.View
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Cameras that sit in the screen but aren't reported as display cutouts, so text would run under
 * them. Samsung keeps the inner screen's camera of its foldables to itself (`udcCutout` in
 * `dumpsys window displays`; the public `DisplayCutout` is empty), and EPUB lines passing over it
 * lost a few letters.
 *
 * Each entry is the camera's bounds on the screen in its natural orientation, at the screen's full
 * resolution, as the device reports it. A lower resolution setting scales them; rotating the
 * screen and a window that doesn't start at the screen's corner are accounted for.
 */
internal object HiddenCameras {

    data class Known(
        /** `Build.MODEL` starts with this (all regional variants). */
        val modelPrefix: String,
        /** The screen's natural (rotation 0) size at full resolution, in pixels. */
        val naturalWidthPx: Int,
        val naturalHeightPx: Int,
        val cameras: List<CutoutRectPx>
    )

    val KNOWN: List<Known> = listOf(
        // Galaxy Z Fold7, inner screen: `udcCutout` Rect(1665, 22 - 1747, 104) on 2256×2504
        // (read on the user's SM-F976W, 2026-12-14). The cover screen reports its own camera.
        Known("SM-F976", 2256, 2504, listOf(CutoutRectPx(1665, 22, 1747, 104)))
    )

    /**
     * The hidden cameras of [model]'s screen, in window pixels: the screen is [screenWidthPx] ×
     * [screenHeightPx] as currently rotated ([rotation], a `Surface.ROTATION_*`), and the window
     * starts at ([windowLeftPx], [windowTopPx]) on it. Empty for any other device or screen.
     */
    fun inWindow(
        model: String,
        screenWidthPx: Int,
        screenHeightPx: Int,
        rotation: Int,
        windowLeftPx: Int,
        windowTopPx: Int,
        known: List<Known> = KNOWN
    ): List<CutoutRectPx> {
        val quarterTurn = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
        val naturalW = if (quarterTurn) screenHeightPx else screenWidthPx
        val naturalH = if (quarterTurn) screenWidthPx else screenHeightPx
        if (naturalW <= 0 || naturalH <= 0) return emptyList()
        val entry = known.firstOrNull { k ->
            model.startsWith(k.modelPrefix, ignoreCase = true) &&
                // The same screen (not the cover screen), at any resolution setting.
                abs(naturalW.toFloat() / naturalH - k.naturalWidthPx.toFloat() / k.naturalHeightPx) < 0.01f
        } ?: return emptyList()
        val scale = naturalW.toFloat() / entry.naturalWidthPx
        return entry.cameras.map { c ->
            val scaled = CutoutRectPx(
                (c.left * scale).roundToInt(), (c.top * scale).roundToInt(),
                (c.right * scale).roundToInt(), (c.bottom * scale).roundToInt()
            )
            val r = rotate(scaled, naturalW, naturalH, rotation)
            CutoutRectPx(r.left - windowLeftPx, r.top - windowTopPx, r.right - windowLeftPx, r.bottom - windowTopPx)
        }.filter { !it.isEmpty }
    }

    /** [r] on a [w] × [h] natural screen, as it lies once the screen is turned to [rotation]. */
    internal fun rotate(r: CutoutRectPx, w: Int, h: Int, rotation: Int): CutoutRectPx = when (rotation) {
        // Turned a quarter one way: the natural top edge becomes the left edge…
        Surface.ROTATION_90 -> CutoutRectPx(r.top, w - r.right, r.bottom, w - r.left)
        Surface.ROTATION_180 -> CutoutRectPx(w - r.right, h - r.bottom, w - r.left, h - r.top)
        // …or the right edge.
        Surface.ROTATION_270 -> CutoutRectPx(h - r.bottom, r.left, h - r.top, r.right)
        else -> r
    }

    /** The hidden cameras over [view]'s window right now, from its display and position. */
    fun inWindowOf(view: View): List<CutoutRectPx> {
        val display = view.display ?: return emptyList()
        val size = android.graphics.Point()
        @Suppress("DEPRECATION")
        display.getRealSize(size)
        val origin = IntArray(2)
        view.rootView.getLocationOnScreen(origin)
        return inWindow(Build.MODEL, size.x, size.y, display.rotation, origin[0], origin[1])
    }
}
