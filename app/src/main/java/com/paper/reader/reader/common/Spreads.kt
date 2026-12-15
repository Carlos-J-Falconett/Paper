package com.paper.reader.reader.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.paper.reader.core.model.ReaderSettings
import com.paper.reader.core.ui.LocalFoldState

/**
 * Whether readers show spreads now: on a wide (inner) screen when the setting is on, and always
 * while the device is held half-folded like a book.
 */
@Composable
fun ReaderSettings.spreadsActive(): Boolean {
    val fold = LocalFoldState.current
    return fold.isWide && (pageSpreads || fold.isBookPosture)
}

/** On a wide screen a vertical strip is capped at this fraction of the viewport height. */
private const val STRIP_WIDTH_TO_HEIGHT = 0.68f

/**
 * Side margin that centres a vertical (manhwa/webtoon) strip on a wide screen, so panels keep a
 * phone-like width and more of each one fits on screen. Zero on phones and the cover screen.
 */
@Composable
fun centeredStripMargin(viewportWidth: Dp, viewportHeight: Dp): Dp {
    if (!LocalFoldState.current.isWide) return 0.dp
    val stripWidth = minOf(viewportWidth, viewportHeight * STRIP_WIDTH_TO_HEIGHT)
    return ((viewportWidth - stripWidth) / 2).coerceAtLeast(0.dp)
}

/**
 * Two-page spreads for the inner screen of a foldable, like an open book:
 * the cover (first page) stands alone, then pages pair up as facing pages. A wide page
 * (a double-page image, aspect > [WIDE_PAGE_RATIO]) stands alone, and pairing restarts after it
 * so the pages that follow keep their printed facing order.
 */
object Spreads {
    const val WIDE_PAGE_RATIO = 1.0f
    /** Threshold above which a single scan is clearly a wide double-page spread illustration. */
    const val DOUBLE_PAGE_SPREAD_RATIO = 1.15f

    /** True only when a raw, uncropped page is genuinely wide enough to span two facing panes. */
    fun isDoublePageSpread(aspectRatio: Float): Boolean =
        aspectRatio.isFinite() && aspectRatio > DOUBLE_PAGE_SPREAD_RATIO

    /** True only when raw bitmap dimensions represent a genuine wide double-page spread. */
    fun isDoublePageSpread(width: Int, height: Int): Boolean =
        height > 0 && isDoublePageSpread(width.toFloat() / height.toFloat())

    /** Spreads as page ranges covering 0 until [pageCount] in order. */
    fun build(pageCount: Int, widePages: Set<Int> = emptySet(), coverAlone: Boolean = true): List<IntRange> {
        val spreads = ArrayList<IntRange>(pageCount / 2 + 2)
        var page = 0
        if (coverAlone && pageCount > 0) {
            spreads += 0..0
            page = 1
        }
        while (page < pageCount) {
            val next = page + 1
            page = if (page in widePages || next >= pageCount || next in widePages) {
                spreads += page..page
                page + 1
            } else {
                spreads += page..next
                page + 2
            }
        }
        return spreads
    }

    /** Index of the spread that shows [page] (clamped into range). */
    fun indexOf(spreads: List<IntRange>, page: Int): Int {
        if (spreads.isEmpty()) return 0
        val i = spreads.binarySearch { range ->
            when {
                page < range.first -> 1
                page > range.last -> -1
                else -> 0
            }
        }
        return if (i >= 0) i else (-i - 1).coerceIn(0, spreads.size - 1)
    }

    /**
     * Which half of a two-page spread holds a solo non-wide page (with a blank page on the
     * opposite half) so the page keeps the same width and height as paired pages:
     * - A solo cover (`coverAlone && pageIndex == 0`) sits on the trailing half (right in LTR,
     *   left in RTL), like opening the front cover of a physical book or manga.
     * - Any other solo page (before/after a wide double-page image, or a final odd page) sits on
     *   the leading half in reading order (left in LTR, right in RTL).
     */
    fun soloPageSide(pageIndex: Int, isRtl: Boolean, coverAlone: Boolean): SpreadSide {
        val isSoloCover = coverAlone && pageIndex == 0
        val onLeadingSide = !isSoloCover
        return if (isRtl) {
            if (onLeadingSide) SpreadSide.RIGHT else SpreadSide.LEFT
        } else {
            if (onLeadingSide) SpreadSide.LEFT else SpreadSide.RIGHT
        }
    }

    /**
     * Returns the 0-based page index under a horizontal fraction [xFraction] (0..1) in a spread,
     * or null if the touch landed on the blank facing half of a solo portrait page.
     */
    fun pageIndexAtHorizontalFraction(
        pages: List<Int>,
        xFraction: Float,
        hingeFraction: Float = 0.5f,
        isRtl: Boolean = false,
        isWideSingle: Boolean = false,
        coverAlone: Boolean = false
    ): Int? {
        if (pages.isEmpty()) return null
        val split = hingeFraction.coerceIn(0.05f, 0.95f)
        val onLeft = xFraction < split
        if (pages.size >= 2) {
            return if (isRtl) {
                if (onLeft) pages[1] else pages[0]
            } else {
                if (onLeft) pages[0] else pages[1]
            }
        }
        if (isWideSingle) return pages[0]
        val side = soloPageSide(pages[0], isRtl = isRtl, coverAlone = coverAlone)
        val hitImage = (side == SpreadSide.LEFT && onLeft) || (side == SpreadSide.RIGHT && !onLeft)
        return if (hitImage) pages[0] else null
    }
}

enum class SpreadSide { LEFT, RIGHT }
