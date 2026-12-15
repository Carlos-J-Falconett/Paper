package com.paper.reader.core.model

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Tells a webtoon cut into page-sized slices from printed pages, where page shapes can't.
 *
 * A slice ends mid-picture and the next slice carries on from the very next row of pixels, so the
 * bottom edge of one page matches the top edge of the next. Printed pages each have their own
 * margins and panels, so where their edges show any picture at all, they don't line up. Edges
 * that are plain paper or plain black (margins, gutters) say nothing either way.
 */
object PageContinuity {
    /** Columns each edge row is averaged into, which evens out JPEG noise and resampling. */
    const val BINS = 48
    /** Consecutive pages checked: seven boundaries. */
    const val PAGES_CHECKED = 8

    /**
     * A blank full-width band inside a page at least this tall (× page width) is the empty
     * scroll space between a webtoon's panels. Printed pages measured on the library stay under
     * 0.07 (gutters), apart from the odd title or splash page.
     */
    const val WEBTOON_GAP = 0.25f
    /** Pages with such a band that make a webtoon (one alone can be a printed splash page). */
    const val WEBTOON_GAP_PAGES = 2
    /** Rows whose brightness varies less than this (0–255) across the page are blank. */
    const val BLANK_ROW_RANGE = 24

    /** Below this spread of brightness (0–255) an edge is plain paper or plain black. */
    private const val TEXTURE_MIN = 10f
    /** Edges this close (mean brightness difference, 0–255) are one picture carrying on. */
    private const val MATCH_MAX = 12f

    enum class Boundary { CONTINUES, BREAKS, BLANK }

    /**
     * Brightness profile of [rows] rows of ARGB [pixels] ([width] wide), averaged into [BINS]
     * columns.
     */
    fun edgeProfile(pixels: IntArray, width: Int, rows: Int): FloatArray {
        val sums = FloatArray(BINS)
        val counts = IntArray(BINS)
        if (width <= 0) return sums
        for (row in 0 until rows) {
            for (x in 0 until width) {
                val p = pixels.getOrNull(row * width + x) ?: continue
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val bin = (x * BINS / width).coerceAtMost(BINS - 1)
                sums[bin] += 0.299f * r + 0.587f * g + 0.114f * b
                counts[bin]++
            }
        }
        return FloatArray(BINS) { if (counts[it] > 0) sums[it] / counts[it] else 0f }
    }

    /** Whether the picture runs on from the [bottom] edge of one page into the [top] edge of the next. */
    fun boundary(bottom: FloatArray, top: FloatArray): Boundary {
        if (bottom.size != top.size || bottom.isEmpty()) return Boundary.BLANK
        val plainBottom = spread(bottom) < TEXTURE_MIN
        val plainTop = spread(top) < TEXTURE_MIN
        if (plainBottom && plainTop) return Boundary.BLANK
        val difference = bottom.indices.sumOf { abs(bottom[it] - top[it]).toDouble() } / bottom.size
        return when {
            difference > MATCH_MAX -> Boundary.BREAKS
            // A plain margin meeting a nearly plain edge (a faint line, a page number) matches by
            // chance: printed manga does this all the time. Only picture meeting picture counts.
            plainBottom || plainTop -> Boundary.BLANK
            else -> Boundary.CONTINUES
        }
    }

    /**
     * The tallest run of [blankRows] inside a page (runs touching its top or bottom are margins
     * or cuts, not gaps), as a share of the page [width].
     */
    fun tallestGap(blankRows: BooleanArray, width: Int): Float {
        if (width <= 0) return 0f
        var best = 0
        var y = 0
        val h = blankRows.size
        while (y < h) {
            if (!blankRows[y]) {
                y++
                continue
            }
            val start = y
            while (y < h && blankRows[y]) y++
            if (start > 0 && y < h) best = maxOf(best, y - start)
        }
        return best.toFloat() / width
    }

    /**
     * Like [judge], also weighing the tallest blank band of each page ([gaps], see
     * [tallestGap]): webtoons are often cut in the empty space between panels, where edges say
     * nothing, but that empty space shows inside the slices. Edges that only ever break (printed
     * pages) still win.
     */
    fun judge(boundaries: List<Boundary>, gaps: List<Float>): Boolean? {
        val byEdges = judge(boundaries)
        val gapped = gaps.count { it >= WEBTOON_GAP } >= WEBTOON_GAP_PAGES
        return when {
            byEdges == true -> true
            // Webtoon gaps plus a picture running on from one page into the next: printed pages
            // never carry on, and a slice can still end on a panel's edge now and then.
            gapped && (byEdges == null || boundaries.any { it == Boundary.CONTINUES }) -> true
            else -> byEdges
        }
    }

    /**
     * True when the pages are slices of one long strip, false when they are separate pages, null
     * when too few edges show any picture to tell.
     */
    fun judge(boundaries: List<Boundary>): Boolean? {
        val continues = boundaries.count { it == Boundary.CONTINUES }
        val telling = continues + boundaries.count { it == Boundary.BREAKS }
        if (telling < 2) return null
        val share = continues.toFloat() / telling
        return when {
            share >= 0.6f -> true
            share <= 0.25f -> false
            else -> null
        }
    }

    private fun spread(values: FloatArray): Float {
        val mean = values.average().toFloat()
        return sqrt(values.sumOf { ((it - mean) * (it - mean)).toDouble() }.toFloat() / values.size)
    }
}
