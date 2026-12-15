package com.paper.reader.reader.common

import android.graphics.Bitmap
import com.paper.reader.reader.comic.PageSource
import com.paper.reader.reader.comic.StripPageImage

/**
 * Transparent [PageSource] wrapper that hides [excludedIndices] (pages the user flagged)
 * without duplicating any decoded bitmaps or breaking saved page progress.
 */
internal class FilteredPageSource(
    private val delegate: PageSource,
    excludedIndices: Set<Int>
) : PageSource {

    private val visibleToOriginal: IntArray = buildList(delegate.pageCount) {
        for (i in 0 until delegate.pageCount) {
            if (i !in excludedIndices) add(i)
        }
    }.let { list ->
        // Never hide every single page of a chapter.
        if (list.isEmpty() && delegate.pageCount > 0) IntArray(delegate.pageCount) { it }
        else list.toIntArray()
    }

    override val pageCount: Int get() = visibleToOriginal.size

    override val knownAspectRatios: List<Float?> =
        if (delegate.knownAspectRatios.isEmpty()) emptyList()
        else visibleToOriginal.map { orig -> delegate.knownAspectRatios.getOrNull(orig) }

    override fun pageName(index: Int): String? =
        if (index in visibleToOriginal.indices) delegate.pageName(visibleToOriginal[index]) else null

    /** Maps a visible index back to the underlying source's 0-based page index for progress saving. */
    fun originalIndex(visibleIndex: Int): Int =
        visibleToOriginal.getOrElse(visibleIndex.coerceIn(0, (visibleToOriginal.size - 1).coerceAtLeast(0))) { 0 }

    /** Maps a saved original page index to the nearest visible index. */
    fun visibleIndexFor(originalIndex: Int): Int {
        if (visibleToOriginal.isEmpty()) return 0
        val exact = visibleToOriginal.binarySearch(originalIndex)
        if (exact >= 0) return exact
        return (-exact - 1).coerceIn(0, visibleToOriginal.lastIndex)
    }

    override fun cachedImage(index: Int): Bitmap? =
        if (index in visibleToOriginal.indices) delegate.cachedImage(visibleToOriginal[index]) else null

    override suspend fun image(index: Int, targetWidthPx: Int?): Bitmap? =
        if (index in visibleToOriginal.indices) delegate.image(visibleToOriginal[index], targetWidthPx) else null

    override fun cachedStripImage(index: Int): StripPageImage? =
        if (index in visibleToOriginal.indices) delegate.cachedStripImage(visibleToOriginal[index]) else null

    override suspend fun stripImage(index: Int, targetWidthPx: Int): StripPageImage? =
        if (index in visibleToOriginal.indices) delegate.stripImage(visibleToOriginal[index], targetWidthPx) else null

    override suspend fun probeAspectRatio(index: Int): Float? =
        if (index in visibleToOriginal.indices) delegate.probeAspectRatio(visibleToOriginal[index]) else null

    /** Lifecycle belongs to the caller's underlying [delegate], not this lightweight view. */
    override fun close() = Unit
}
