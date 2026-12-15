package com.paper.reader.reader.comic

import android.graphics.Bitmap
import com.paper.reader.core.model.PageContinuity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Rows read at each edge: the outermost can carry a seam from cropping or encoding. */
private const val EDGE_ROWS = 2

/**
 * What the sliced-strip check reads from a page: its [top] and [bottom] edge profiles (see
 * [PageContinuity.edgeProfile]) and its tallest blank band ([PageContinuity.tallestGap]).
 */
class PageEdges(val top: FloatArray, val bottom: FloatArray, val tallestGap: Float, val portrait: Boolean = true)
// [portrait]: not a sliver (see SLIVER_RATIO); square webtoon slices count.

/**
 * Pages more than this many times wider than tall are slivers (a printed page's cut-off bottom,
 * a credits strip). Webtoon slices can be square, but not this wide.
 */
private const val SLIVER_RATIO = 2

/** Rows sampled for blank bands; plenty to measure gaps a quarter of the width tall. */
private const val GAP_SAMPLE_ROWS = 600

/** The edges and blank bands of a page, for [checkSlicedStrip]. */
suspend fun Bitmap.edgeProfiles(): PageEdges? = withContext(Dispatchers.Default) {
    // Pixels of GPU (hardware) bitmaps can't be read directly.
    val readable = if (config == Bitmap.Config.HARDWARE) {
        runCatching { copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return@withContext null
    } else this@edgeProfiles
    try {
        if (readable.width <= 0 || readable.height < EDGE_ROWS * 2) return@withContext null
        val pixels = IntArray(readable.width * EDGE_ROWS)
        readable.getPixels(pixels, 0, readable.width, 0, 0, readable.width, EDGE_ROWS)
        val top = PageContinuity.edgeProfile(pixels, readable.width, EDGE_ROWS)
        readable.getPixels(pixels, 0, readable.width, 0, readable.height - EDGE_ROWS, readable.width, EDGE_ROWS)
        val bottom = PageContinuity.edgeProfile(pixels, readable.width, EDGE_ROWS)
        PageEdges(top, bottom, readable.tallestGap(), portrait = readable.height * SLIVER_RATIO >= readable.width)
    } finally {
        if (readable !== this@edgeProfiles) readable.recycle()
    }
}

/** [PageContinuity.tallestGap] of a page, from up to [GAP_SAMPLE_ROWS] rows. */
private fun Bitmap.tallestGap(): Float {
    if (height * SLIVER_RATIO < width) return 0f
    val step = maxOf(1, height / GAP_SAMPLE_ROWS)
    val rows = (height + step - 1) / step
    val line = IntArray(width)
    val blank = BooleanArray(rows) { r ->
        getPixels(line, 0, width, 0, r * step, width, 1)
        var lo = 255
        var hi = 0
        var x = 0
        while (x < width) {
            val p = line[x]
            val v = (((p shr 16) and 0xFF) * 54 + ((p shr 8) and 0xFF) * 183 + (p and 0xFF) * 19) shr 8
            if (v < lo) lo = v
            if (v > hi) hi = v
            x += 2
        }
        hi - lo < PageContinuity.BLANK_ROW_RANGE
    }
    return PageContinuity.tallestGap(blank, width) * step
}

/**
 * Checks [PageContinuity.PAGES_CHECKED] consecutive pages from [from] (kept clear of the cover)
 * with [loadEdges]: true when they are slices of one long strip, false when separate pages, null
 * when it can't tell.
 */
suspend fun checkSlicedStrip(
    pageCount: Int,
    from: Int,
    loadEdges: suspend (index: Int) -> PageEdges?
): Boolean? {
    if (pageCount < 4) return null
    val count = minOf(PageContinuity.PAGES_CHECKED, pageCount - 1)
    val start = from.coerceIn(1, pageCount - count)
    val edges = (start until start + count).map { index ->
        try {
            loadEdges(index)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
    val boundaries = edges.zipWithNext().mapNotNull { (upper, lower) ->
        // A sliver (a printed page's cut-off bottom, a credits strip) carries its neighbour on,
        // but says nothing about the chapter.
        if (upper == null || lower == null || !upper.portrait || !lower.portrait) null
        else PageContinuity.boundary(upper.bottom, lower.top)
    }
    return PageContinuity.judge(boundaries, edges.mapNotNull { it?.tallestGap })
}
