package com.paper.reader.reader.comic

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** Which half of a double page a [PageView] shows. */
enum class PageHalf { LEFT, RIGHT }

/** One screen in the single-page reader: a whole page, or one half of a double page. */
data class PageView(val page: Int, val half: PageHalf? = null)

/**
 * Single-page reading order when double pages are split: a wide page becomes its two halves,
 * right half first for right-to-left manga. Without splitting, every page is one view.
 */
object PageViews {
    /** Wider than this (width / height) counts as a double page worth splitting. */
    const val SPLIT_RATIO = 1.15f

    fun build(pageCount: Int, widePages: Set<Int>, split: Boolean, rtl: Boolean): List<PageView> {
        if (!split || widePages.isEmpty()) return List(pageCount.coerceAtLeast(0)) { PageView(it) }
        val views = ArrayList<PageView>(pageCount + widePages.size)
        for (page in 0 until pageCount) {
            if (page in widePages) {
                if (rtl) {
                    views += PageView(page, PageHalf.RIGHT)
                    views += PageView(page, PageHalf.LEFT)
                } else {
                    views += PageView(page, PageHalf.LEFT)
                    views += PageView(page, PageHalf.RIGHT)
                }
            } else {
                views += PageView(page)
            }
        }
        return views
    }

    /** The first view showing [page] (views are in page order); clamped into range. */
    fun indexOf(views: List<PageView>, page: Int): Int {
        if (views.isEmpty()) return 0
        var lo = 0
        var hi = views.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (views[mid].page < page) lo = mid + 1 else hi = mid
        }
        return lo
    }
}

/** A sub-rectangle of a page in source pixels (right/bottom exclusive). */
data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    companion object {
        fun full(width: Int, height: Int) = PixelRect(0, 0, width, height)

        /** The [half] of a [width]×[height] page, or the whole page for null. */
        fun half(width: Int, height: Int, half: PageHalf?): PixelRect = when (half) {
            null -> full(width, height)
            PageHalf.LEFT -> PixelRect(0, 0, width / 2, height)
            PageHalf.RIGHT -> PixelRect(width / 2, 0, width, height)
        }
    }
}

/**
 * Finds the printed area of a page so the plain border around it (white paper, or a black
 * scan bed) can be trimmed. Works on a small grayscale sample of the page.
 */
object PageCrop {
    /** How far (0..255) a pixel must differ from the border color to count as ink. */
    private const val INK_TOLERANCE = 48
    /** Border colors must be at least this light (paper) or at most this dark (black border). */
    private const val LIGHT_BORDER = 185
    private const val DARK_BORDER = 70
    /** A row or column needs this share of ink pixels to count as content (ignores dust). */
    private const val INK_SHARE = 0.006f
    /** Margin kept around the content, as a share of the page side. */
    private const val SAFETY = 0.012f
    /** Crops that keep less than this of a side are left alone (nearly blank page). */
    private const val MIN_KEEP = 0.45f
    /** Crops that remove less than this of the area are not worth the shift. */
    private const val MIN_GAIN = 0.03f

    /** Crop as fractions of the sampled area, in 0..1. */
    data class Bounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun applyTo(rect: PixelRect): PixelRect {
            val w = rect.width
            val h = rect.height
            return PixelRect(
                left = rect.left + (left * w).roundToInt(),
                top = rect.top + (top * h).roundToInt(),
                right = rect.left + (right * w).roundToInt(),
                bottom = rect.top + (bottom * h).roundToInt()
            )
        }
    }

    /**
     * [luma] is row-major grayscale (0..255) of a [width]×[height] sample. Returns null when the
     * page has no plain border, or cropping would not help.
     */
    fun contentBounds(luma: IntArray, width: Int, height: Int): Bounds? {
        if (width < 8 || height < 8 || luma.size < width * height) return null
        val corners = listOf(
            cornerMean(luma, width, 0, 0),
            cornerMean(luma, width, width - 3, 0),
            cornerMean(luma, width, 0, height - 3),
            cornerMean(luma, width, width - 3, height - 3)
        ).sorted()
        // The middle two corners: one corner covered by art doesn't decide the border.
        val border = (corners[1] + corners[2]) / 2
        if (border in (DARK_BORDER + 1) until LIGHT_BORDER) return null

        fun isInk(v: Int) = abs(v - border) > INK_TOLERANCE

        val rowMin = max(1, ceil(width * INK_SHARE).toInt())
        val colMin = max(1, ceil(height * INK_SHARE).toInt())
        var top = -1
        var bottom = -1
        for (y in 0 until height) {
            var ink = 0
            val base = y * width
            for (x in 0 until width) if (isInk(luma[base + x])) ink++
            if (ink >= rowMin) {
                if (top < 0) top = y
                bottom = y
            }
        }
        if (top < 0) return null
        var left = -1
        var right = -1
        for (x in 0 until width) {
            var ink = 0
            for (y in top..bottom) if (isInk(luma[y * width + x])) ink++
            if (ink >= colMin) {
                if (left < 0) left = x
                right = x
            }
        }
        if (left < 0) return null

        val padX = SAFETY * width
        val padY = SAFETY * height
        val l = ((left - padX) / width).coerceIn(0f, 1f)
        val t = ((top - padY) / height).coerceIn(0f, 1f)
        val r = ((right + 1 + padX) / width).coerceIn(0f, 1f)
        val b = ((bottom + 1 + padY) / height).coerceIn(0f, 1f)
        if (r - l < MIN_KEEP || b - t < MIN_KEEP) return null
        if ((r - l) * (b - t) > 1f - MIN_GAIN) return null
        return Bounds(l, t, r, b)
    }

    private fun cornerMean(luma: IntArray, width: Int, x0: Int, y0: Int): Int {
        var sum = 0
        for (y in y0 until y0 + 3) for (x in x0 until x0 + 3) sum += luma[y * width + x]
        return sum / 9
    }
}
