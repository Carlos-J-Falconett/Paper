package com.paper.reader.reader.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.paper.reader.core.model.CoverPageMode
import com.paper.reader.core.model.PageLayoutMode
import com.paper.reader.core.model.PdfFitMode
import com.paper.reader.core.ui.PaperLoadingIndicator
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.reader.comic.PageSizing
import com.paper.reader.reader.comic.PageSource
import com.paper.reader.reader.comic.BubbleMagnifierHost
import com.paper.reader.reader.comic.LocalComicDisplay
import com.paper.reader.reader.comic.PagedComicReader
import com.paper.reader.reader.comic.SpreadComicReader
import com.paper.reader.reader.comic.colorFilterOr
import com.paper.reader.reader.comic.StripPageImage
import com.paper.reader.reader.common.SidewaysPull
import com.paper.reader.reader.common.Spreads
import com.paper.reader.reader.common.BookFlipController
import com.paper.reader.reader.common.BookFlipStage
import com.paper.reader.reader.common.BoundaryNavigationContainer
import com.paper.reader.reader.common.FilteredPageSource
import com.paper.reader.reader.common.FocusedPage
import com.paper.reader.reader.common.LocalHoldToOpenPage
import com.paper.reader.reader.common.FocusedPageOverlay
import com.paper.reader.reader.common.bitmapFraction
import com.paper.reader.reader.common.fittedFrame
import com.paper.reader.reader.common.fractionIn
import com.paper.reader.reader.common.LocalPageTurnOptions
import com.paper.reader.reader.common.LocalReaderChromeToggle
import com.paper.reader.reader.common.LocalVisiblePagesReporter
import com.paper.reader.reader.common.ZoomablePageContainer
import com.paper.reader.reader.common.ZoomableVerticalList
import com.paper.reader.reader.common.centeredStripMargin
import com.paper.reader.reader.common.isCenterTapZone
import com.paper.reader.reader.common.rememberListTurner
import com.paper.reader.reader.common.rememberPagerTurner
import com.paper.reader.reader.common.reportPageFlipImageBounds
import java.io.Closeable
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Bounded off-main-thread PDF renderer:
 * - Renders crisp opaque pages stored as RGB_565 (~4.5–6.5 MB/page instead of ~28 MB ARGB_8888),
 *   keeping up to 16 pages (~112 MB) warmly cached so flipping single pages or 2-page spreads
 *   never evicts active/adjacent pages or flashes a reload spinner.
 * - Coalesces concurrent requests for the same page index.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PdfDocumentRenderer(pdfFile: File) : Closeable {
    companion object {
        private const val MAX_SINGLE_SIDE_PX = 2560
        private const val MAX_SPREAD_SIDE_PX = 2160
        private const val MAX_CACHE_BYTES = 160 * 1024 * 1024
        private const val MAX_CACHED_PAGES = 32
    }

    private val renderDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(pfd)

    val pageCount: Int = renderer.pageCount

    private val cache = object : LruCache<Long, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: Long, value: Bitmap): Int =
            maxOf(value.allocationByteCount, MAX_CACHE_BYTES / MAX_CACHED_PAGES)
    }
    private val inFlight = ConcurrentHashMap<Long, CompletableDeferred<Bitmap?>>()
    private val aspectRatioCache = ConcurrentHashMap<Int, Float>()
    // PdfRenderer is not thread-safe: closing while a page is open on the render thread crashes
    // natively, so every renderer access (including close) holds this lock.
    private val rendererLock = Any()
    @Volatile
    private var closed = false

    private fun cacheKey(index: Int, darkMode: Boolean): Long =
        (index.toLong() shl 1) or (if (darkMode) 1L else 0L)

    suspend fun pageAspectRatio(index: Int): Float {
        aspectRatioCache[index]?.let { return it }
        if (closed || index !in 0 until pageCount) return 0.707f
        return withContext(renderDispatcher) {
            synchronized(rendererLock) {
                if (closed) return@withContext 0.707f
                aspectRatioCache[index]?.let { return@withContext it }
                runCatching {
                    renderer.openPage(index).use { page ->
                        val ratio = if (page.height > 0) page.width.toFloat() / page.height.toFloat() else 0.707f
                        val clamped = ratio.coerceIn(0.25f, 3.5f)
                        aspectRatioCache[index] = clamped
                        clamped
                    }
                }.getOrDefault(0.707f)
            }
        }
    }

    fun cachedPage(index: Int, darkMode: Boolean = false): Bitmap? =
        if (closed || index !in 0 until pageCount) null
        else cache.get(cacheKey(index, darkMode))?.takeIf { !it.isRecycled }

    suspend fun renderPage(
        index: Int,
        viewportWidthPx: Int,
        isSpreadHalf: Boolean = false,
        darkMode: Boolean = false
    ): Bitmap? {
        if (closed || index !in 0 until pageCount) return null
        val key = cacheKey(index, darkMode)
        cache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        val newDeferred = CompletableDeferred<Bitmap?>()
        val existing = inFlight.putIfAbsent(key, newDeferred)
        if (existing != null) return existing.await()

        return try {
            val rendered = withContext(renderDispatcher) {
                synchronized(rendererLock) {
                    if (closed) return@withContext null
                    cache.get(key)?.takeIf { !it.isRecycled }?.let { return@withContext it }
                    renderer.openPage(index).use { page ->
                        val baseW = page.width.coerceAtLeast(1)
                        val baseH = page.height.coerceAtLeast(1)
                        val nativeRatio = (baseW.toFloat() / baseH.toFloat()).coerceIn(0.25f, 3.5f)
                        aspectRatioCache[index] = nativeRatio

                        // Wide landscape pages get full-screen width even in spread mode;
                        // portrait spread pages render for their half of the display.
                        val effectiveViewportW = if (isSpreadHalf && nativeRatio <= 1.0f) {
                            (viewportWidthPx / 2).coerceAtLeast(540)
                        } else {
                            viewportWidthPx
                        }
                        val maxSide = if (isSpreadHalf && nativeRatio <= 1.0f) {
                            MAX_SPREAD_SIDE_PX
                        } else {
                            MAX_SINGLE_SIDE_PX
                        }
                        val targetW = (effectiveViewportW * 1.35f).coerceAtLeast(720f)
                        var scale = targetW / baseW.toFloat()
                        val longest = max(baseW * scale, baseH * scale)
                        if (longest > maxSide) {
                            scale *= maxSide / longest
                        }
                        val outW = (baseW * scale).roundToInt().coerceAtLeast(1)
                        val outH = (baseH * scale).roundToInt().coerceAtLeast(1)

                        // Android PdfRenderer requires ARGB_8888; render into a temporary buffer,
                        // trim print margins, optionally apply image-preserving dark mode, and compact to RGB_565.
                        val tempArgb = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                        Canvas(tempArgb).drawColor(AndroidColor.WHITE)
                        page.render(tempArgb, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val trimmed = trimAndCompactPdfBitmapToRgb565(tempArgb)
                        if (darkMode) applySmartPdfDarkMode(trimmed) else trimmed
                    }
                }
            }
            if (rendered != null) cache.put(key, rendered)
            newDeferred.complete(rendered)
            rendered
        } catch (e: CancellationException) {
            newDeferred.cancel(e)
            throw e
        } catch (e: Throwable) {
            newDeferred.complete(null)
            null
        } finally {
            inFlight.remove(key, newDeferred)
        }
    }

    override fun close() {
        closed = true
        cache.evictAll()
        synchronized(rendererLock) {
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
    }
}

/**
 * Trims excessive symmetric white print margins around PDF content (capped at 16% per side
 * with a 2% breathing pad around detected ink) and compacts to [Bitmap.Config.RGB_565] in a
 * single copy, immediately recycling the source buffer if replaced.
 *
 * Symmetric vertical + horizontal trimming keeps facing pages aligned at the same baseline
 * and guarantees portrait pages never cross the 1.0 landscape spread threshold.
 */
internal fun trimAndCompactPdfBitmapToRgb565(src: Bitmap): Bitmap {
    val w = src.width
    val h = src.height
    var cropX = 0
    var cropY = 0
    var newW = w
    var newH = h

    if (w >= 120 && h >= 120) {
        val step = max(4, minOf(w, h) / 120)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        val row = IntArray(w)
        var y = 0
        while (y < h) {
            src.getPixels(row, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val px = row[x]
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                if (r < 244 || g < 244 || b < 244) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
                x += step
            }
            y += step
        }
        if (maxX > minX && maxY > minY) {
            val padX = (w * 0.02f).roundToInt()
            val padY = (h * 0.02f).roundToInt()
            val maxCropX = (w * 0.16f).roundToInt()
            val maxCropY = (h * 0.16f).roundToInt()

            val cropLeft = (minX - padX).coerceIn(0, maxCropX)
            val cropRight = (w - 1 - (maxX + padX)).coerceIn(0, maxCropX)
            val cropTop = (minY - padY).coerceIn(0, maxCropY)
            val cropBottom = (h - 1 - (maxY + padY)).coerceIn(0, maxCropY)

            val symX = minOf(cropLeft, cropRight)
            var symY = minOf(cropTop, cropBottom)
            var candW = w - symX * 2
            var candH = h - symY * 2
            // Never allow vertical trimming to turn a portrait PDF page into a wide (>1.0) page.
            if (w < h && candW.toFloat() / candH.coerceAtLeast(1) > 0.95f) {
                val minSafeH = (candW / 0.95f).roundToInt().coerceAtMost(h)
                symY = ((h - minSafeH) / 2).coerceAtLeast(0)
                candH = h - symY * 2
            }
            val savedX = (symX * 2f) / w
            val savedY = (symY * 2f) / h
            if ((savedX >= 0.03f || savedY >= 0.03f) && candW >= w * 0.64f && candH >= h * 0.64f) {
                cropX = symX
                cropY = symY
                newW = candW
                newH = candH
            }
        }
    }

    if (cropX == 0 && cropY == 0 && newW == w && newH == h && src.config == Bitmap.Config.RGB_565) {
        return src
    }

    return runCatching {
        val compacted = Bitmap.createBitmap(newW, newH, Bitmap.Config.RGB_565)
        val canvas = Canvas(compacted)
        canvas.drawColor(AndroidColor.WHITE)
        canvas.drawBitmap(
            src,
            android.graphics.Rect(cropX, cropY, cropX + newW, cropY + newH),
            android.graphics.Rect(0, 0, newW, newH),
            null
        )
        src.recycle()
        compacted
    }.getOrDefault(src)
}

/**
 * Image-preserving PDF Dark Mode processor:
 * - Converts white paper -> comfortable dark grey (#262628) and black text -> crisp white (#F5F5F7).
 * - Detects full-page covers/illustrations AND embedded photos/figures/diagrams on a fast tile grid
 *   (with connected-component bounding-box fill) so every pixel inside an image—including white
 *   highlights, skin tones, and dark shadows—keeps its EXACT original true colors.
 * - Colored text/headings outside images preserve their exact hue via HSL lightness inversion.
 * - Outputs compact [Bitmap.Config.RGB_565] and recycles [src] if replaced.
 */
internal fun applySmartPdfDarkMode(src: Bitmap): Bitmap {
    val w = src.width
    val h = src.height
    if (w < 16 || h < 16) return src

    val blockSize = max(18, minOf(w, h) / 48)
    val cols = (w + blockSize - 1) / blockSize
    val rows = (h + blockSize - 1) / blockSize
    val totalBlocks = cols * rows
    val isImageBlock = BooleanArray(totalBlocks)
    val isColorfulBlock = BooleanArray(totalBlocks)

    // Pass 1: fast subsampled tile classification (every 2nd pixel).
    val step = 2
    val rowBuf = IntArray(w)
    val colorfulCounts = IntArray(totalBlocks)
    val midtoneCounts = IntArray(totalBlocks)
    val nonWhiteCounts = IntArray(totalBlocks)
    val darkCounts = IntArray(totalBlocks)
    val whiteCounts = IntArray(totalBlocks)
    val sampleCounts = IntArray(totalBlocks)

    var y = 0
    while (y < h) {
        src.getPixels(rowBuf, 0, w, 0, y, w, 1)
        val by = y / blockSize
        val rowBase = by * cols
        var x = 0
        while (x < w) {
            val idx = rowBase + (x / blockSize)
            val px = rowBuf[x]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            val chroma = maxC - minC
            val luma = (r * 77 + g * 150 + b * 29) ushr 8
            sampleCounts[idx]++
            if (chroma > 28) colorfulCounts[idx]++
            if (luma in 45..215) midtoneCounts[idx]++
            if (luma < 240 || chroma > 20) nonWhiteCounts[idx]++
            if (luma < 50) darkCounts[idx]++
            if (luma > 240 && chroma <= 16) whiteCounts[idx]++
            x += step
        }
        y += step
    }

    var imageBlockCount = 0
    var colorfulBlockCount = 0
    for (i in 0 until totalBlocks) {
        val n = sampleCounts[i]
        if (n <= 0) continue
        val colorfulRatio = colorfulCounts[i].toFloat() / n
        val midtoneRatio = midtoneCounts[i].toFloat() / n
        val nonWhiteRatio = nonWhiteCounts[i].toFloat() / n
        val darkRatio = darkCounts[i].toFloat() / n
        val whiteRatio = whiteCounts[i].toFloat() / n
        // Require filled color coverage (not thin colored/blue hyperlink text on white paper).
        val colorful = colorfulRatio >= 0.16f && nonWhiteRatio >= 0.56f && whiteRatio < 0.44f
        val denseGrayPhoto = (midtoneRatio >= 0.40f && nonWhiteRatio >= 0.62f) ||
            (darkRatio >= 0.62f && whiteRatio < 0.14f)
        if (colorful) {
            isColorfulBlock[i] = true
            colorfulBlockCount++
        }
        if (colorful || denseGrayPhoto) {
            isImageBlock[i] = true
            imageBlockCount++
        }
    }

    // Full-page cover / color plate / full illustration: preserve 100% original colors as-is!
    val totalSafe = totalBlocks.coerceAtLeast(1)
    if (colorfulBlockCount.toFloat() / totalSafe >= 0.20f ||
        imageBlockCount.toFloat() / totalSafe >= 0.42f
    ) {
        return src
    }

    // Pass 2: group connected image tiles.
    // - Colorful embedded images (>= 2 colorful blocks, >= 4 total blocks): preserve exact original colors.
    // - Pure grayscale embedded illustrations: require a genuine large continuous artwork area
    //   (>= 36 blocks, >= 5x5 bounding box, >= 55% dense) so decorative B&W title graphics or bold
    //   headings never produce un-inverted checkerboard squares on dark-mode prose/title pages.
    val preserveBlock = BooleanArray(totalBlocks)
    val visited = BooleanArray(totalBlocks)
    val queue = IntArray(totalBlocks)
    val compList = IntArray(totalBlocks)

    for (start in 0 until totalBlocks) {
        if (!isImageBlock[start] || visited[start]) continue
        var qHead = 0
        var qTail = 0
        var compSize = 0
        var compColorful = 0
        queue[qTail++] = start
        visited[start] = true
        var minBx = cols
        var maxBx = -1
        var minBy = rows
        var maxBy = -1

        while (qHead < qTail) {
            val cur = queue[qHead++]
            compList[compSize++] = cur
            if (isColorfulBlock[cur]) compColorful++
            val cx = cur % cols
            val cy = cur / cols
            if (cx < minBx) minBx = cx
            if (cx > maxBx) maxBx = cx
            if (cy < minBy) minBy = cy
            if (cy > maxBy) maxBy = cy

            for (dy in -1..1) {
                val ny = cy + dy
                if (ny !in 0 until rows) continue
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = cx + dx
                    if (nx !in 0 until cols) continue
                    val nIdx = ny * cols + nx
                    if (isImageBlock[nIdx] && !visited[nIdx]) {
                        visited[nIdx] = true
                        queue[qTail++] = nIdx
                    }
                }
            }
        }

        val boxW = maxBx - minBx + 1
        val boxH = maxBy - minBy + 1
        val boxArea = (boxW * boxH).coerceAtLeast(1)
        val fillDensity = compSize.toFloat() / boxArea

        val isEmbeddedColorImage = compColorful >= 3 && compSize >= 6 && boxW >= 2 && boxH >= 2
        val isEmbeddedGrayIllustration = compColorful == 0 && compSize >= 36 && boxW >= 5 && boxH >= 5 && fillDensity >= 0.55f

        if (isEmbeddedColorImage || isEmbeddedGrayIllustration) {
            if (fillDensity >= 0.42f) {
                for (ry in minBy..maxBy) {
                    val rBase = ry * cols
                    for (rx in minBx..maxBx) {
                        preserveBlock[rBase + rx] = true
                    }
                }
            } else {
                for (k in 0 until compSize) {
                    preserveBlock[compList[k]] = true
                }
            }
        }
    }

    // Pass 3: convert text & paper rows to dark grey (#262628) + crisp white (#F5F5F7),
    // hue-preserving colored headings, while leaving preserved image regions 100% untouched.
    val out = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565) }.getOrNull() ?: return src
    for (rowY in 0 until h) {
        src.getPixels(rowBuf, 0, w, 0, rowY, w, 1)
        val blockRowBase = (rowY / blockSize) * cols
        for (colX in 0 until w) {
            if (preserveBlock[blockRowBase + (colX / blockSize)]) continue
            val px = rowBuf[colX]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            val chroma = maxC - minC
            if (chroma <= 22) {
                // Neutral text / paper: white(255) -> #262628 (38,38,40), black(0) -> #F5F5F7 (245,245,247)
                val luma = (r * 77 + g * 150 + b * 29) ushr 8
                val inv = 255 - luma
                val outR = 38 + (inv * 207) / 255
                val outG = 38 + (inv * 207) / 255
                val outB = 40 + (inv * 207) / 255
                rowBuf[colX] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
            } else {
                // Colored text/accent outside images: preserve exact hue, flip lightness smoothly.
                rowBuf[colX] = huePreservingDarkInvert(r, g, b, maxC, minC)
            }
        }
        out.setPixels(rowBuf, 0, w, 0, rowY, w, 1)
    }
    src.recycle()
    return out
}

/**
 * Inverts lightness of a colored pixel onto a dark-grey background while keeping its exact hue
 * (e.g., dark navy text stays bright readable blue; red stays coral-red instead of turning cyan).
 */
private fun huePreservingDarkInvert(r: Int, g: Int, b: Int, maxC: Int, minC: Int): Int {
    val rf = r / 255f
    val gf = g / 255f
    val bf = b / 255f
    val maxF = maxC / 255f
    val minF = minC / 255f
    val delta = (maxF - minF).coerceAtLeast(1e-5f)
    val l = (maxF + minF) * 0.5f
    val s = if (l > 0.5f) delta / (2f - maxF - minF).coerceAtLeast(1e-5f) else delta / (maxF + minF).coerceAtLeast(1e-5f)
    val h = when (maxC) {
        r -> ((gf - bf) / delta + (if (gf < bf) 6f else 0f)) / 6f
        g -> ((bf - rf) / delta + 2f) / 6f
        else -> ((rf - gf) / delta + 4f) / 6f
    }
    // Map lightness: 1.0 (white) -> 0.15 (dark grey #262628), 0.0 (black) -> 0.94 (crisp bright).
    // Lift blue/indigo hues (0.55..0.78) slightly higher since blue has lower perceived luminance.
    val isCoolBlue = h in 0.54f..0.78f && s > 0.35f
    val minL = if (isCoolBlue) 0.66f else 0.15f
    val newL = if (isCoolBlue && l < 0.65f) {
        (minL + (0.65f - l) * 0.25f).coerceIn(0.66f, 0.84f)
    } else {
        (0.15f + (1f - l) * 0.79f).coerceIn(0.15f, 0.94f)
    }
    val q = if (newL < 0.5f) newL * (1f + s) else newL + s - newL * s
    val p = 2f * newL - q
    val outR = (hueToChannel(p, q, h + 1f / 3f) * 255f).roundToInt().coerceIn(0, 255)
    val outG = (hueToChannel(p, q, h) * 255f).roundToInt().coerceIn(0, 255)
    val outB = (hueToChannel(p, q, h - 1f / 3f) * 255f).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
}

private fun hueToChannel(p: Float, q: Float, tIn: Float): Float {
    var t = tIn
    if (t < 0f) t += 1f
    if (t > 1f) t -= 1f
    return when {
        t < 1f / 6f -> p + (q - p) * 6f * t
        t < 1f / 2f -> q
        t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
        else -> p
    }
}

/**
 * Matches white PDF pages onto Paper's active Light or Sepia paper tone via soft multiply blend.
 * In Dark Mode with [invertInDark], image-preserving dark mode is baked directly into each cached
 * bitmap by [applySmartPdfDarkMode] so embedded images never get color-inverted!
 */
@Composable
internal fun rememberPdfPageColorFilter(invertInDark: Boolean): ColorFilter? {
    val readingPage = PaperColors.ReadingPage
    val isDarkTheme = PaperColors.isDark
    return remember(invertInDark, isDarkTheme, readingPage) {
        if (!isDarkTheme) ColorFilter.tint(readingPage, BlendMode.Multiply) else null
    }
}

@Composable
fun PdfReaderView(
    pdfFile: File,
    initialPage: Int,
    layoutMode: PageLayoutMode,
    previousItemTitle: String?,
    nextItemTitle: String?,
    onPageCountResolved: (Int) -> Unit,
    onPageChanged: (Int) -> Unit,
    onNavigatePreviousItem: () -> Unit,
    onNavigateNextItem: () -> Unit,
    modifier: Modifier = Modifier,
    /** Facing-page spreads in paged modes (foldable inner screen). */
    spreads: Boolean = false,
    /** Manga order for spreads: the earlier page on the right. */
    spreadsRightToLeft: Boolean = false,
    /** 3D book page-flip animation when paged; false uses smooth horizontal swipe. */
    pageFlipAnimation: Boolean = false,
    /** Fit whole page vs fill viewport width in single-page mode. */
    fitMode: PdfFitMode = PdfFitMode.FIT_PAGE,
    /** Softly invert bright white PDF pages when Dark theme is active. */
    invertInDark: Boolean = false,
    /** Screen-adaptive outer padding around pages in dp. */
    pagePaddingDp: Int = 4,
    /** 0-based original page indices manually flagged by the user to hide from this document. */
    userExcludedPages: Set<Int> = emptySet()
) {
    val docRenderer = remember(pdfFile) {
        runCatching { PdfDocumentRenderer(pdfFile) }.getOrNull()
    }

    DisposableEffect(docRenderer) {
        onDispose { docRenderer?.close() }
    }

    if (docRenderer == null || docRenderer.pageCount <= 0) {
        Box(
            modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Could not open PDF document.",
                fontFamily = PaperFonts.Literary,
                color = PaperColors.Rust
            )
        }
        return
    }

    LaunchedEffect(docRenderer) {
        onPageCountResolved(docRenderer.pageCount)
    }

    val clampedInitial = initialPage.coerceIn(0, docRenderer.pageCount - 1)
    // Match white PDF backgrounds onto Paper's active Light / Sepia / Dark Grey tone.
    // In Dark mode with invertInDark, smart image-preserving dark mode is baked into each cached
    // bitmap so embedded color images keep their true colors!
    val bakeDarkPaper = PaperColors.isDark && invertInDark
    // Comic PDFs get the comic page settings (crop, split, pairing, image adjustments).
    val comicDisplay = LocalComicDisplay.current
    val pdfColorFilter = comicDisplay.colorFilterOr(rememberPdfPageColorFilter(invertInDark = invertInDark))
    val comicGamma = comicDisplay?.gamma ?: 1f
    var focusedPage by remember { mutableStateOf<FocusedPage?>(null) }

    CompositionLocalProvider(LocalHoldToOpenPage provides (comicDisplay?.holdToOpenPage != false)) {
    BubbleMagnifierHost(enabled = comicDisplay?.magnifyBubbles == true, colorFilter = pdfColorFilter, gamma = comicGamma) {
    key(pdfFile) {
    BoxWithConstraints(modifier = modifier.fillMaxSize().background(PaperColors.ReadingPage)) {
        val viewportWidthPx = constraints.maxWidth.coerceAtLeast(360)
        var currentOrigPage by remember(docRenderer) { mutableIntStateOf(clampedInitial) }
        val combinedExcluded = userExcludedPages
        val visiblePdfPages = remember(docRenderer.pageCount, combinedExcluded) {
            val filtered = (0 until docRenderer.pageCount).filter { it !in combinedExcluded }
            if (filtered.isEmpty()) (0 until docRenderer.pageCount).toList() else filtered
        }
        val visiblePdfInitial = remember(visiblePdfPages, currentOrigPage) {
            val idx = visiblePdfPages.binarySearch(currentOrigPage)
            if (idx >= 0) idx else (-idx - 1).coerceIn(0, (visiblePdfPages.size - 1).coerceAtLeast(0))
        }
        when {
            layoutMode == PageLayoutMode.PAGE_FLIP && spreads -> {
                val baseSource = remember(docRenderer, bakeDarkPaper) {
                    PdfSpreadPageSource(docRenderer, darkMode = bakeDarkPaper)
                }
                val pageSource = remember(baseSource, combinedExcluded) {
                    if (combinedExcluded.isEmpty()) baseSource else FilteredPageSource(baseSource, combinedExcluded)
                }
                val visibleInitial = (pageSource as? FilteredPageSource)?.visibleIndexFor(currentOrigPage)
                    ?: currentOrigPage.coerceIn(0, (pageSource.pageCount - 1).coerceAtLeast(0))
                key(userExcludedPages) {
                    SpreadComicReader(
                        pageSource = pageSource,
                        initialPage = visibleInitial,
                        isRtl = spreadsRightToLeft,
                        targetWidthPx = viewportWidthPx,
                        bgColor = PaperColors.ReadingPage,
                        previousItemTitle = previousItemTitle,
                        nextItemTitle = nextItemTitle,
                        onPageChanged = { vis ->
                            val orig = (pageSource as? FilteredPageSource)?.originalIndex(vis) ?: vis
                            currentOrigPage = orig
                            onPageChanged(orig)
                        },
                        onOpenFocused = { idx, bmp, at -> focusedPage = FocusedPage(idx, bmp, at) },
                        onNavigatePreviousItem = onNavigatePreviousItem,
                        onNavigateNextItem = onNavigateNextItem,
                        pageFlipAnimation = pageFlipAnimation,
                        colorFilter = pdfColorFilter,
                        showSpineCrease = true,
                        coverPageMode = comicDisplay?.effectiveCoverPageMode ?: CoverPageMode.ALONE,
                        cropMargins = comicDisplay?.cropMargins == true,
                        gamma = comicGamma,
                        pageFit = comicDisplay?.pageFit
                            ?: if (fitMode == PdfFitMode.STRETCH_80) com.paper.reader.core.model.PageFit.STRETCH_80
                            else com.paper.reader.core.model.PageFit.FIT
                    )
                }
            }
            layoutMode == PageLayoutMode.PAGE_FLIP && comicDisplay != null -> {
                val baseSource = remember(docRenderer, bakeDarkPaper) {
                    PdfSpreadPageSource(docRenderer, darkMode = bakeDarkPaper, isSpreadHalf = false)
                }
                val pageSource = remember(baseSource, combinedExcluded) {
                    if (combinedExcluded.isEmpty()) baseSource else FilteredPageSource(baseSource, combinedExcluded)
                }
                val visibleInitial = (pageSource as? FilteredPageSource)?.visibleIndexFor(currentOrigPage)
                    ?: currentOrigPage.coerceIn(0, (pageSource.pageCount - 1).coerceAtLeast(0))
                key(userExcludedPages) {
                    PagedComicReader(
                        pageSource = pageSource,
                        initialPage = visibleInitial,
                        isRtl = spreadsRightToLeft,
                        targetWidthPx = viewportWidthPx,
                        bgColor = PaperColors.ReadingPage,
                        previousItemTitle = previousItemTitle,
                        nextItemTitle = nextItemTitle,
                        onPageChanged = { vis ->
                            val orig = (pageSource as? FilteredPageSource)?.originalIndex(vis) ?: vis
                            currentOrigPage = orig
                            onPageChanged(orig)
                        },
                        onOpenFocused = { idx, bmp, at -> focusedPage = FocusedPage(idx, bmp, at) },
                        onNavigatePreviousItem = onNavigatePreviousItem,
                        onNavigateNextItem = onNavigateNextItem,
                        pageFlipAnimation = pageFlipAnimation,
                        colorFilter = pdfColorFilter,
                        splitDoublePages = comicDisplay.splitDoublePages,
                        cropMargins = comicDisplay.cropMargins,
                        gamma = comicGamma,
                        pageFit = comicDisplay.pageFit
                    )
                }
            }
            layoutMode == PageLayoutMode.PAGE_FLIP -> {
                key(userExcludedPages) {
                    PdfHorizontalPager(
                        renderer = docRenderer,
                        visiblePages = visiblePdfPages,
                        initialVisibleIndex = visiblePdfInitial,
                        viewportWidthPx = viewportWidthPx,
                        darkMode = bakeDarkPaper,
                        isRtl = spreadsRightToLeft,
                        pageFlipAnimation = pageFlipAnimation,
                        fitMode = fitMode,
                        colorFilter = pdfColorFilter,
                        pagePaddingDp = pagePaddingDp,
                        previousItemTitle = previousItemTitle,
                        nextItemTitle = nextItemTitle,
                        onPageChanged = { orig ->
                            currentOrigPage = orig
                            onPageChanged(orig)
                        },
                        onOpenFocused = { idx, bmp, at -> focusedPage = FocusedPage(idx, bmp, at) },
                        onNavigatePreviousItem = onNavigatePreviousItem,
                        onNavigateNextItem = onNavigateNextItem
                    )
                }
            }
            else -> {
                key(userExcludedPages) {
                    PdfContinuousVertical(
                        renderer = docRenderer,
                        visiblePages = visiblePdfPages,
                        initialVisibleIndex = visiblePdfInitial,
                        viewportWidthPx = viewportWidthPx,
                        darkMode = bakeDarkPaper,
                        colorFilter = pdfColorFilter,
                        pagePaddingDp = pagePaddingDp,
                        previousItemTitle = previousItemTitle,
                        nextItemTitle = nextItemTitle,
                        onPageChanged = { orig ->
                            currentOrigPage = orig
                            onPageChanged(orig)
                        },
                        onOpenFocused = { idx, bmp, at -> focusedPage = FocusedPage(idx, bmp, at) },
                        onNavigatePreviousItem = onNavigatePreviousItem,
                        onNavigateNextItem = onNavigateNextItem
                    )
                }
            }
        }

        focusedPage?.let { (idx, bmp, at) ->
            FocusedPageOverlay(
                bitmap = bmp,
                pageIndexZeroBased = idx,
                totalPages = docRenderer.pageCount,
                colorFilter = pdfColorFilter,
                focus = at,
                onDismiss = { focusedPage = null }
            )
        }
    }
    }
    }
}
}

@Composable
private fun PdfHorizontalPager(
    renderer: PdfDocumentRenderer,
    visiblePages: List<Int>,
    initialVisibleIndex: Int,
    viewportWidthPx: Int,
    darkMode: Boolean,
    isRtl: Boolean = false,
    pageFlipAnimation: Boolean,
    fitMode: PdfFitMode,
    colorFilter: ColorFilter?,
    pagePaddingDp: Int,
    previousItemTitle: String?,
    nextItemTitle: String?,
    onPageChanged: (Int) -> Unit,
    onOpenFocused: (Int, Bitmap, Offset?) -> Unit,
    onNavigatePreviousItem: () -> Unit,
    onNavigateNextItem: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val reportVisiblePages = LocalVisiblePagesReporter.current
    var isZoomed by remember { mutableStateOf(false) }
    val singlePageRatios = remember(renderer) { mutableStateMapOf<Int, Float>() }
    val uniformPageAspect = PageSizing.canonicalPageAspect(singlePageRatios.values)
    val safeInitial = initialVisibleIndex.coerceIn(0, (visiblePages.size - 1).coerceAtLeast(0))
    LaunchedEffect(renderer) {
        val samples = listOf(visiblePages.getOrElse(safeInitial) { 0 }, 0, 1, 2, 3, renderer.pageCount / 2)
            .filter { it in 0 until renderer.pageCount }
            .distinct()
            .take(5)
        for (idx in samples) {
            val r = renderer.pageAspectRatio(idx)
            if (!Spreads.isDoublePageSpread(r)) singlePageRatios[idx] = r
        }
    }

    if (pageFlipAnimation) {
        var currentSlot by remember(renderer, visiblePages) { mutableIntStateOf(safeInitial) }
        val flipController = remember(renderer, visiblePages) { BookFlipController() }

        LaunchedEffect(currentSlot, renderer, visiblePages, viewportWidthPx, darkMode) {
            val origPage = visiblePages.getOrElse(currentSlot) { 0 }
            onPageChanged(origPage)
            reportVisiblePages(listOf(origPage))
            // Priority 1: ensure current + immediate neighbors render first before deeper lookahead.
            val immediate = listOf(currentSlot, currentSlot + 1, currentSlot - 1, currentSlot + 2)
                .mapNotNull { visiblePages.getOrNull(it) }
            val immediateJobs = immediate.map { idx ->
                launch { renderer.renderPage(idx, viewportWidthPx, darkMode = darkMode) }
            }
            immediateJobs.forEach { it.join() }
            // Priority 2: deeply cache the next 12 pages + 4 previous pages so rapid flips never wait.
            val deepAhead = buildList {
                for (delta in 3..14) visiblePages.getOrNull(currentSlot + delta)?.let(::add)
                for (delta in 2..4) visiblePages.getOrNull(currentSlot - delta)?.let(::add)
            }
            for (idx in deepAhead) {
                if (renderer.cachedPage(idx, darkMode) == null) {
                    renderer.renderPage(idx, viewportWidthPx, darkMode = darkMode)
                }
            }
        }

        BoundaryNavigationContainer(
            isAtFirstPage = currentSlot == 0,
            isAtLastPage = currentSlot == visiblePages.lastIndex,
            enabled = !isZoomed,
            previousTitle = previousItemTitle,
            nextTitle = nextItemTitle,
            onNavigatePrevious = onNavigatePreviousItem,
            onNavigateNext = onNavigateNextItem,
            onTurn = { delta -> flipController.turn(delta) },
            sidewaysPull = if (isRtl) SidewaysPull.RIGHT_TO_LEFT else SidewaysPull.LEFT_TO_RIGHT
        ) {
            BookFlipStage(
                currentIndex = currentSlot,
                itemCount = visiblePages.size,
                isSpread = false,
                isRtl = isRtl,
                bgColor = PaperColors.ReadingPage,
                dragEnabled = !isZoomed && LocalPageTurnOptions.current.swipeToTurn,
                controller = flipController,
                onIndexCommitted = { next ->
                    isZoomed = false
                    currentSlot = next
                },
                modifier = Modifier.fillMaxSize()
            ) { slot ->
                val pageIndex = visiblePages.getOrElse(slot) { 0 }
                PdfSinglePageTile(
                    renderer = renderer,
                    pageIndex = pageIndex,
                    viewportWidthPx = viewportWidthPx,
                    darkMode = darkMode,
                    fitMode = fitMode,
                    uniformPageAspect = uniformPageAspect,
                    colorFilter = colorFilter,
                    pagePaddingDp = pagePaddingDp,
                    isActivePage = slot == currentSlot,
                    onZoomedChanged = { isZoomed = it },
                    onPinchStarted = {},
                    onOpenFocused = onOpenFocused
                )
            }
        }
        return
    }

    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { visiblePages.size })

    LaunchedEffect(pagerState, visiblePages, viewportWidthPx, darkMode) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { slot ->
                val origPage = visiblePages.getOrElse(slot) { 0 }
                onPageChanged(origPage)
                reportVisiblePages(listOf(origPage))
                val immediate = listOf(slot, slot + 1, slot - 1, slot + 2)
                    .mapNotNull { visiblePages.getOrNull(it) }
                val immediateJobs = immediate.map { idx ->
                    launch { renderer.renderPage(idx, viewportWidthPx, darkMode = darkMode) }
                }
                immediateJobs.forEach { it.join() }
                for (delta in 3..14) {
                    val idx = visiblePages.getOrNull(slot + delta) ?: continue
                    if (renderer.cachedPage(idx, darkMode) == null) {
                        renderer.renderPage(idx, viewportWidthPx, darkMode = darkMode)
                    }
                }
            }
    }

    BoundaryNavigationContainer(
        isAtFirstPage = pagerState.currentPage == 0,
        isAtLastPage = pagerState.currentPage == visiblePages.lastIndex,
        enabled = !isZoomed,
        previousTitle = previousItemTitle,
        nextTitle = nextItemTitle,
        onNavigatePrevious = onNavigatePreviousItem,
        onNavigateNext = onNavigateNextItem,
        onTurn = rememberPagerTurner(pagerState),
        sidewaysPull = if (isRtl) SidewaysPull.RIGHT_TO_LEFT else SidewaysPull.LEFT_TO_RIGHT
    ) {
        HorizontalPager(
            state = pagerState,
            reverseLayout = isRtl,
            userScrollEnabled = !isZoomed && LocalPageTurnOptions.current.swipeToTurn,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize()
        ) { slot ->
            val pageIndex = visiblePages.getOrElse(slot) { 0 }
            PdfSinglePageTile(
                renderer = renderer,
                pageIndex = pageIndex,
                viewportWidthPx = viewportWidthPx,
                darkMode = darkMode,
                fitMode = fitMode,
                uniformPageAspect = uniformPageAspect,
                colorFilter = colorFilter,
                pagePaddingDp = pagePaddingDp,
                isActivePage = slot == pagerState.currentPage,
                onZoomedChanged = { isZoomed = it },
                onPinchStarted = {
                    if (pagerState.currentPageOffsetFraction != 0f) {
                        scope.launch { pagerState.scrollToPage(pagerState.currentPage) }
                    }
                },
                onOpenFocused = onOpenFocused
            )
        }
    }
}

@Composable
private fun PdfSinglePageTile(
    renderer: PdfDocumentRenderer,
    pageIndex: Int,
    viewportWidthPx: Int,
    darkMode: Boolean,
    fitMode: PdfFitMode,
    uniformPageAspect: Float,
    colorFilter: ColorFilter?,
    pagePaddingDp: Int,
    isActivePage: Boolean,
    onZoomedChanged: (Boolean) -> Unit,
    onPinchStarted: () -> Unit,
    onOpenFocused: (Int, Bitmap, Offset?) -> Unit
) {
    var bitmap by remember(pageIndex, renderer, darkMode) {
        mutableStateOf<Bitmap?>(renderer.cachedPage(pageIndex, darkMode = darkMode))
    }

    LaunchedEffect(pageIndex, renderer, viewportWidthPx, darkMode) {
        if (bitmap == null || bitmap?.isRecycled == true) {
            bitmap = renderer.renderPage(pageIndex, viewportWidthPx, darkMode = darkMode)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PaperColors.ReadingPage)
            .semantics { contentDescription = "Page ${pageIndex + 1} of ${renderer.pageCount}" },
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            val isWidePage = Spreads.isDoublePageSpread(bmp.width, bmp.height)
            val fittedAspect = when {
                fitMode == PdfFitMode.FIT_PAGE && !isWidePage -> uniformPageAspect
                fitMode == PdfFitMode.FIT_PAGE -> bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
                else -> null
            }
            ZoomablePageContainer(
                pageKey = pageIndex,
                maxScale = 5f,
                contentAspectRatio = fittedAspect,
                onZoomedChanged = { zoomed ->
                    if (isActivePage) onZoomedChanged(zoomed)
                },
                onPinchStarted = onPinchStarted,
                onLongPressAt = { point, size ->
                    onOpenFocused(pageIndex, bmp, fractionIn(fittedFrame(size, fittedAspect), point))
                    true
                },
                modifier = Modifier.fillMaxSize()
            ) {
                when {
                    fitMode == PdfFitMode.FIT_WIDTH -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.Center
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "PDF page ${pageIndex + 1} of ${renderer.pageCount}",
                                contentScale = ContentScale.FillWidth,
                                filterQuality = FilterQuality.High,
                                colorFilter = colorFilter,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(bmp.width.toFloat() / bmp.height.coerceAtLeast(1))
                                    .padding(horizontal = pagePaddingDp.dp)
                            )
                        }
                    }
                    fitMode == PdfFitMode.STRETCH_80 -> {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "PDF page ${pageIndex + 1} of ${renderer.pageCount}",
                            contentScale = ContentScale.FillBounds,
                            filterQuality = FilterQuality.High,
                            colorFilter = colorFilter,
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(PageSizing.STRETCH_80_HEIGHT_FRACTION)
                                .reportPageFlipImageBounds(
                                    contentWidthPx = bmp.width,
                                    contentHeightPx = bmp.height,
                                    contentScale = ContentScale.FillBounds
                                )
                        )
                    }
                    !isWidePage -> {
                        val density = LocalDensity.current
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(pagePaddingDp.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            val (frameW, frameH) = PageSizing.uniformFitSize(
                                constraints.maxWidth.toFloat(),
                                constraints.maxHeight.toFloat(),
                                uniformPageAspect
                            )
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "PDF page ${pageIndex + 1} of ${renderer.pageCount}",
                                contentScale = ContentScale.FillBounds,
                                filterQuality = FilterQuality.High,
                                colorFilter = colorFilter,
                                modifier = Modifier
                                    .size(
                                        with(density) { frameW.toDp() },
                                        with(density) { frameH.toDp() }
                                    )
                                    .reportPageFlipImageBounds(
                                        contentWidthPx = bmp.width,
                                        contentHeightPx = bmp.height,
                                        contentScale = ContentScale.FillBounds
                                    )
                            )
                        }
                    }
                    else -> {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "PDF page ${pageIndex + 1} of ${renderer.pageCount}",
                            contentScale = ContentScale.Fit,
                            filterQuality = FilterQuality.High,
                            colorFilter = colorFilter,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(pagePaddingDp.dp)
                                .reportPageFlipImageBounds(
                                    contentWidthPx = bmp.width,
                                    contentHeightPx = bmp.height,
                                    contentScale = ContentScale.Fit
                                )
                        )
                    }
                }
            }
        } else {
            PaperLoadingIndicator()
        }
    }
}

@Composable
private fun PdfContinuousVertical(
    renderer: PdfDocumentRenderer,
    visiblePages: List<Int>,
    initialVisibleIndex: Int,
    viewportWidthPx: Int,
    darkMode: Boolean,
    colorFilter: ColorFilter?,
    pagePaddingDp: Int,
    previousItemTitle: String?,
    nextItemTitle: String?,
    onPageChanged: (Int) -> Unit,
    onOpenFocused: (Int, Bitmap, Offset?) -> Unit,
    onNavigatePreviousItem: () -> Unit,
    onNavigateNextItem: () -> Unit
) {
    val safeInitial = initialVisibleIndex.coerceIn(0, (visiblePages.size - 1).coerceAtLeast(0))
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeInitial)
    val ratios = remember(renderer) { mutableStateMapOf<Int, Float>() }
    val renderedPages = remember(renderer) { mutableStateMapOf<Int, Bitmap>() }
    var isZoomed by remember { mutableStateOf(false) }
    val toggleChrome = LocalReaderChromeToggle.current
    val reportVisiblePages = LocalVisiblePagesReporter.current

    // Learn true page sizes up front (outward from the restored page) so the list doesn't jump (04 §3).
    LaunchedEffect(renderer, visiblePages) {
        val anchorOrig = visiblePages.getOrElse(safeInitial) { 0 }
        val order = visiblePages.sortedBy { abs(it - anchorOrig) }
        for (idx in order) {
            if (!ratios.containsKey(idx)) ratios[idx] = renderer.pageAspectRatio(idx)
        }
    }

    val currentSlot by remember(visiblePages) {
        derivedStateOf {
            val info = listState.layoutInfo
            val items = info.visibleItemsInfo
            if (items.isEmpty()) return@derivedStateOf safeInitial
            val focusY = info.viewportStartOffset + ((info.viewportEndOffset - info.viewportStartOffset) * 0.3f).toInt()
            (items.firstOrNull { focusY in it.offset..(it.offset + it.size) } ?: items.first()).index
        }
    }
    val atTop by remember { derivedStateOf { !listState.canScrollBackward } }
    val atBottom by remember { derivedStateOf { !listState.canScrollForward } }

    LaunchedEffect(currentSlot, visiblePages) {
        val origPage = visiblePages.getOrElse(currentSlot) { 0 }
        onPageChanged(origPage)
        reportVisiblePages(listOf(origPage))
    }

    BoundaryNavigationContainer(
        isAtFirstPage = atTop,
        isAtLastPage = atBottom,
        enabled = !isZoomed,
        previousTitle = previousItemTitle,
        nextTitle = nextItemTitle,
        onNavigatePrevious = onNavigatePreviousItem,
        onNavigateNext = onNavigateNextItem,
        onTurn = rememberListTurner(listState)
    ) {
        // Where the strip sits across the screen (left px, width px), for the held spot.
        val stripSpan = remember { FloatArray(2) }
        ZoomableVerticalList(
            listState = listState,
            maxScale = 5f,
            onZoomedChanged = { isZoomed = it },
            onTap = { point, viewport ->
                if (isCenterTapZone(point.x, point.y, viewport.width, viewport.height, isVerticalScroll = true)) {
                    toggleChrome?.invoke()
                }
            },
            onLongPress = { contentPoint ->
                val hit = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                    contentPoint.y >= it.offset && contentPoint.y < it.offset + it.size
                } ?: return@ZoomableVerticalList
                val origPage = visiblePages.getOrNull(hit.index) ?: return@ZoomableVerticalList
                val held = Offset(
                    ((contentPoint.x - stripSpan[0]) / stripSpan[1].coerceAtLeast(1f)).coerceIn(0f, 1f),
                    ((contentPoint.y - hit.offset) / hit.size.coerceAtLeast(1)).coerceIn(0f, 1f)
                )
                renderedPages[origPage]?.takeIf { !it.isRecycled }?.let { onOpenFocused(origPage, it, held) }
            },
            modifier = Modifier.fillMaxSize()
        ) { zoomModifier ->
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                // Wide screens centre a phone-width column of pages (see centeredStripMargin).
                val margin = centeredStripMargin(maxWidth, maxHeight)
                with(LocalDensity.current) {
                    stripSpan[0] = (margin + pagePaddingDp.dp).toPx()
                    stripSpan[1] = (maxWidth - (margin + pagePaddingDp.dp) * 2).toPx()
                }
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = margin),
                    modifier = Modifier.fillMaxSize().then(zoomModifier).padding(horizontal = pagePaddingDp.dp)
                ) {
                    items(count = visiblePages.size, key = { visiblePages[it] }) { slot ->
                        val pageIndex = visiblePages[slot]
                        var bitmap by remember(pageIndex, renderer, darkMode) {
                            mutableStateOf<Bitmap?>(renderer.cachedPage(pageIndex, darkMode = darkMode))
                        }

                        LaunchedEffect(pageIndex, renderer, viewportWidthPx, darkMode) {
                            val rendered = renderer.renderPage(pageIndex, viewportWidthPx, darkMode = darkMode)
                            bitmap = rendered
                            if (rendered != null) {
                                renderedPages[pageIndex] = rendered
                                // Sync container ratio to the exact trimmed bitmap so ContentScale.FillWidth never clips.
                                ratios[pageIndex] = (rendered.width.toFloat() / rendered.height.coerceAtLeast(1).toFloat())
                                    .coerceIn(0.25f, 3.5f)
                            }
                        }
                        DisposableEffect(pageIndex, renderer) {
                            onDispose { renderedPages.remove(pageIndex) }
                        }

                        val ratio = ratios[pageIndex] ?: 0.707f
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(ratio)
                                .background(PaperColors.CoverPaper)
                                .semantics { contentDescription = "Page ${pageIndex + 1} of ${renderer.pageCount}" },
                            contentAlignment = Alignment.Center
                        ) {
                            val bmp = bitmap
                            if (bmp != null && !bmp.isRecycled) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "PDF page ${pageIndex + 1} of ${renderer.pageCount}",
                                    contentScale = ContentScale.FillWidth,
                                    filterQuality = FilterQuality.High,
                                    colorFilter = colorFilter,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                PaperLoadingIndicator()
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Presents a PDF to the shared spread reader. Pages render at the requested width via the
 * document's own cache; closing is left to [PdfReaderView], which owns the renderer.
 */
private class PdfSpreadPageSource(
    private val renderer: PdfDocumentRenderer,
    private val darkMode: Boolean,
    private val isSpreadHalf: Boolean = true
) : PageSource {
    override val pageCount: Int get() = renderer.pageCount
    override val knownAspectRatios: List<Float?> = emptyList()

    override fun cachedImage(index: Int): Bitmap? = renderer.cachedPage(index, darkMode = darkMode)

    override suspend fun image(index: Int, targetWidthPx: Int?): Bitmap? =
        renderer.renderPage(index, targetWidthPx ?: 1080, isSpreadHalf = isSpreadHalf, darkMode = darkMode)

    override suspend fun stripImage(index: Int, targetWidthPx: Int): StripPageImage? = null

    override suspend fun probeAspectRatio(index: Int): Float = renderer.pageAspectRatio(index)

    override fun close() = Unit
}
