package com.paper.reader.reader.epub

import android.view.View
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat

/**
 * A camera/display cutout exclusion rectangle in pixel coordinates
 * (`left`/`top` inclusive, `right`/`bottom` exclusive).
 */
internal data class CutoutRectPx(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val isEmpty: Boolean get() = width <= 0 || height <= 0

    fun signature(): String = "$left,$top,$right,$bottom"
}

/**
 * Available horizontal text slot(s) for a line occupying vertical band `[yTop, yBottom)` inside a
 * column of width `columnWidthPx`.
 */
internal sealed interface LineSlotLayout {
    /** No cutout overlaps this vertical band: full column width `[0, columnWidthPx]`. */
    data object FullWidth : LineSlotLayout

    /** Single shortened horizontal span `[startPx, endPx]` (e.g. left- or right-edge camera). */
    data class SingleSpan(val startPx: Int, val endPx: Int) : LineSlotLayout {
        val widthPx: Int get() = (endPx - startPx).coerceAtLeast(0)
    }

    /** Camera sits in the middle of the column with enough room on BOTH sides to flow words around it. */
    data class SplitAround(
        val leftEndPx: Int,
        val rightStartPx: Int,
        val columnWidthPx: Int
    ) : LineSlotLayout {
        val leftWidthPx: Int get() = leftEndPx.coerceAtLeast(0)
        val gapPx: Int get() = (rightStartPx - leftEndPx).coerceAtLeast(0)
        val rightWidthPx: Int get() = (columnWidthPx - rightStartPx).coerceAtLeast(0)
    }

    /** Cutout leaves no usable horizontal span; advance vertically to [clearY] below the cutout. */
    data class SkipBelow(val clearY: Int) : LineSlotLayout
}

/**
 * Pure geometry for keeping EPUB text clear of hardware camera cutouts in any orientation
 * (portrait, landscape, folded cover screen, or unfolded 2-column foldable).
 */
internal object EpubCutoutFlow {

    /**
     * Translates window-space cutout rects into a single page column's local coordinate system
     * `(0..columnWidthPx, 0..columnHeightPx)`, inflating each cutout by [padHorizPx] / [padVertPx]
     * so words keep comfortable breathing room around the camera lens.
     */
    fun toColumnCutouts(
        windowCutouts: List<CutoutRectPx>,
        columnLeftInWindowPx: Int,
        columnTopInWindowPx: Int,
        columnWidthPx: Int,
        columnHeightPx: Int,
        padHorizPx: Int,
        padVertPx: Int
    ): List<CutoutRectPx> {
        if (windowCutouts.isEmpty() || columnWidthPx <= 0 || columnHeightPx <= 0) return emptyList()
        val out = ArrayList<CutoutRectPx>(windowCutouts.size)
        for (c in windowCutouts) {
            if (c.isEmpty) continue
            val localLeft = (c.left - padHorizPx - columnLeftInWindowPx).coerceIn(0, columnWidthPx)
            val localRight = (c.right + padHorizPx - columnLeftInWindowPx).coerceIn(0, columnWidthPx)
            val localTop = (c.top - padVertPx - columnTopInWindowPx).coerceIn(0, columnHeightPx)
            val localBottom = (c.bottom + padVertPx - columnTopInWindowPx).coerceIn(0, columnHeightPx)
            if (localRight > localLeft && localBottom > localTop) {
                out += CutoutRectPx(localLeft, localTop, localRight, localBottom)
            }
        }
        return out
    }

    /**
     * Computes where words can sit for a line occupying `[yTop, yBottom)` inside a text area of
     * width [areaWidthPx] shifted by [areaLeftInColumnPx] (e.g. blockquote indent).
     */
    fun lineSlot(
        columnCutouts: List<CutoutRectPx>,
        areaWidthPx: Int,
        yTop: Int,
        yBottom: Int,
        minUsableSpanPx: Int,
        areaLeftInColumnPx: Int = 0
    ): LineSlotLayout {
        if (columnCutouts.isEmpty() || areaWidthPx <= 0 || yBottom <= yTop) return LineSlotLayout.FullWidth
        val areaRight = areaLeftInColumnPx + areaWidthPx
        var blockLeft = Int.MAX_VALUE
        var blockRight = Int.MIN_VALUE
        var maxBottom = yBottom

        for (c in columnCutouts) {
            if (c.top < yBottom && c.bottom > yTop && c.left < areaRight && c.right > areaLeftInColumnPx) {
                val relL = (c.left - areaLeftInColumnPx).coerceIn(0, areaWidthPx)
                val relR = (c.right - areaLeftInColumnPx).coerceIn(0, areaWidthPx)
                if (relR > relL) {
                    if (relL < blockLeft) blockLeft = relL
                    if (relR > blockRight) blockRight = relR
                    if (c.bottom > maxBottom) maxBottom = c.bottom
                }
            }
        }
        if (blockLeft >= blockRight) return LineSlotLayout.FullWidth

        val leftAvail = blockLeft
        val rightAvail = areaWidthPx - blockRight
        val minSpan = minUsableSpanPx.coerceIn(1, areaWidthPx)

        return when {
            leftAvail >= minSpan && rightAvail >= minSpan ->
                LineSlotLayout.SplitAround(
                    leftEndPx = blockLeft,
                    rightStartPx = blockRight,
                    columnWidthPx = areaWidthPx
                )
            leftAvail >= minSpan && leftAvail >= rightAvail ->
                LineSlotLayout.SingleSpan(startPx = 0, endPx = blockLeft)
            rightAvail >= minSpan ->
                LineSlotLayout.SingleSpan(startPx = blockRight, endPx = areaWidthPx)
            else ->
                LineSlotLayout.SkipBelow(clearY = maxBottom)
        }
    }

    /** True if any cutout in [columnCutouts] overlaps `[yTop, yBottom)`. */
    fun hasOverlap(columnCutouts: List<CutoutRectPx>, yTop: Int, yBottom: Int): Boolean {
        if (columnCutouts.isEmpty()) return false
        return columnCutouts.any { it.top < yBottom && it.bottom > yTop }
    }

    /** Highest bottom coordinate among cutouts overlapping `[yTop, yBottom)`, or [yTop] if none. */
    fun clearYBelow(columnCutouts: List<CutoutRectPx>, yTop: Int, yBottom: Int): Int {
        var clearY = yTop
        for (c in columnCutouts) {
            if (c.top < yBottom && c.bottom > yTop && c.bottom > clearY) {
                clearY = c.bottom
            }
        }
        return clearY
    }

    /**
     * For continuous Scroll mode (where text moves vertically across the viewport), returns safe
     * edge insets `(left, top, right, bottom)` in pixels so scrolled text never gets hidden under
     * edge-mounted cameras (including landscape left/right punch-holes or top notches).
     */
    fun scrollSafeInsetsPx(
        windowCutouts: List<CutoutRectPx>,
        containerLeftInWindowPx: Int,
        containerTopInWindowPx: Int,
        containerWidthPx: Int,
        containerHeightPx: Int,
        padPx: Int
    ): CutoutRectPx {
        if (windowCutouts.isEmpty() || containerWidthPx <= 0 || containerHeightPx <= 0) {
            return CutoutRectPx(0, 0, 0, 0)
        }
        var insetL = 0
        var insetT = 0
        var insetR = 0
        var insetB = 0
        for (c in windowCutouts) {
            val l = (c.left - containerLeftInWindowPx).coerceIn(0, containerWidthPx)
            val r = (c.right - containerLeftInWindowPx).coerceIn(0, containerWidthPx)
            val t = (c.top - containerTopInWindowPx).coerceIn(0, containerHeightPx)
            val b = (c.bottom - containerTopInWindowPx).coerceIn(0, containerHeightPx)
            if (r <= l || b <= t) continue
            val distLeft = l
            val distRight = containerWidthPx - r
            val distTop = t
            val distBottom = containerHeightPx - b
            val minDist = minOf(distLeft, distRight, distTop, distBottom)
            when (minDist) {
                distTop -> insetT = maxOf(insetT, b + padPx)
                distBottom -> insetB = maxOf(insetB, containerHeightPx - t + padPx)
                distLeft -> insetL = maxOf(insetL, r + padPx)
                else -> insetR = maxOf(insetR, containerWidthPx - l + padPx)
            }
        }
        return CutoutRectPx(insetL, insetT, insetR, insetB)
    }

    fun signatureOf(cutouts: List<CutoutRectPx>): String =
        if (cutouts.isEmpty()) "" else cutouts.joinToString(";") { it.signature() }
}

/**
 * Tracks the exact hardware camera cutout bounding rectangles in window pixel coordinates,
 * updating automatically across rotation, folding, unfolding, and inset changes.
 */
@Composable
internal fun rememberDisplayCutoutRectsInWindow(): List<CutoutRectPx> {
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    // Subscribe to Compose's displayCutout insets so orientation/fold changes trigger recomposition.
    val dc = WindowInsets.displayCutout
    val insetKey = remember(
        dc.getLeft(density, layoutDirection),
        dc.getTop(density),
        dc.getRight(density, layoutDirection),
        dc.getBottom(density),
        configuration.orientation,
        configuration.screenWidthDp,
        configuration.screenHeightDp
    ) {
        "${dc.getLeft(density, layoutDirection)}:${dc.getTop(density)}:${dc.getRight(density, layoutDirection)}:${dc.getBottom(density)}"
    }

    var rects by remember(view) { mutableStateOf(readCutoutsFromView(view)) }
    DisposableEffect(view, insetKey) {
        val current = readCutoutsFromView(view)
        if (current != rects) rects = current
        val listener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val next = readCutoutsFromView(v)
            if (next != rects) rects = next
        }
        view.addOnLayoutChangeListener(listener)
        onDispose { view.removeOnLayoutChangeListener(listener) }
    }
    return rects
}

/**
 * The cutouts the system reports, plus cameras it keeps quiet about ([HiddenCameras]: a
 * foldable's inner-screen camera), so text flows around every lens on the screen.
 */
private fun readCutoutsFromView(view: View): List<CutoutRectPx> {
    val reported = ViewCompat.getRootWindowInsets(view)?.displayCutout?.boundingRects.orEmpty()
        .map { r -> CutoutRectPx(r.left, r.top, r.right, r.bottom) }
        .filter { !it.isEmpty }
    val hidden = runCatching { HiddenCameras.inWindowOf(view) }.getOrDefault(emptyList())
        .filter { h -> reported.none { r -> r.left < h.right && h.left < r.right && r.top < h.bottom && h.top < r.bottom } }
    return reported + hidden
}
