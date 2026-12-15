package com.paper.reader.reader.comic

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import com.paper.reader.reader.common.Spreads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Decides whether page 0 (page 1) stands alone in two-page spreads (`1 | 2–3 | 4–5…`) or pairs
 * directly with page 1 (`1–2 | 3–4 | 5–6…`).
 *
 * In manga and printed comics, page 1 almost always stands alone—even when it is a paneled opening
 * story page rather than a glossy cover—so the default is `true` (page 1 alone). Auto detection
 * only switches to pairing from page 1 when there is strong structural evidence:
 * 1. Pages 0 and 1 themselves form a continuous split double-page spread along their inner seam.
 * 2. Page 0 is not visually a cover AND interior split double-page spreads before the first
 *    single-file wide spread align on even pairs `(2,3), (4,5)…` rather than odd pairs `(1,2), (3,4)…`.
 */
object CoverPageDetector {

    private const val SAMPLE_LONG_SIDE = 160
    private const val PROBE_DECODE_WIDTH = 360
    private const val MAX_PARITY_PROBE_PAGE = 9

    data class PageMetrics(
        val colorfulFraction: Float,
        val edgeCoverage: Float,
        val gutterCount: Int,
        val inkDensity: Float,
        val aspectRatio: Float
    )

    private data class PixelSample(
        val argb: IntArray,
        val width: Int,
        val height: Int,
        val rawAspectRatio: Float
    )

    /**
     * Probes page 0 and early following pages from [pageSource] to decide whether page 0 should
     * stand alone (`true`) or pair with page 1 (`false`). Defaults to `true` (page 1 alone).
     */
    suspend fun detectCover(pageSource: PageSource, isRtl: Boolean): Boolean {
        if (pageSource.pageCount <= 1) return true
        return withContext(Dispatchers.Default) {
            val page0Bmp = loadForProbe(pageSource, 0) ?: return@withContext true
            val page0Ratio = if (page0Bmp.height > 0) page0Bmp.width.toFloat() / page0Bmp.height.toFloat() else 0.7f
            // A wide double-page opening image always stands alone.
            if (Spreads.isDoublePageSpread(page0Ratio)) return@withContext true

            val sample0 = sampleBitmap(page0Bmp) ?: return@withContext true
            val metrics0 = analyzePixels(sample0.argb, sample0.width, sample0.height, sample0.rawAspectRatio)

            // Collect consecutive non-wide samples from page 1 up to the first single-file wide spread
            // (a wide spread resets spread parity, so pages after it don't tell us page 0's parity).
            val leadingSamples = mutableListOf(sample0)
            val interiorMetrics = mutableListOf<PageMetrics>()
            val maxProbe = min(pageSource.pageCount - 1, MAX_PARITY_PROBE_PAGE)

            for (idx in 1..maxProbe) {
                val bmp = loadForProbe(pageSource, idx) ?: break
                val ratio = if (bmp.height > 0) bmp.width.toFloat() / bmp.height.toFloat() else 0.7f
                if (Spreads.isDoublePageSpread(ratio)) break
                val sample = sampleBitmap(bmp) ?: break
                leadingSamples += sample
                if (interiorMetrics.size < 3) {
                    interiorMetrics += analyzePixels(sample.argb, sample.width, sample.height, sample.rawAspectRatio)
                }

                // Once we have pages 0..3, check if page 0 & 1 form a split opening spread or if
                // page 0 is unmistakably a visual cover (no need to probe deeper).
                if (idx == 1) {
                    val openingSeam = innerSeamMatches(
                        page0Argb = sample0.argb, w0 = sample0.width, h0 = sample0.height,
                        page1Argb = sample.argb, w1 = sample.width, h1 = sample.height,
                        isRtl = isRtl
                    )
                    if (openingSeam) return@withContext false
                }
                if (idx >= 3 && hasVisualCoverSignals(metrics0, interiorMetrics)) {
                    return@withContext true
                }
            }

            if (hasVisualCoverSignals(metrics0, interiorMetrics)) {
                return@withContext true
            }

            // Page 0 looks like a regular paneled page: keep it alone UNLESS split spreads before the
            // first wide page clearly align on even pairs (0-1, 2-3, 4-5...) instead of odd pairs (1-2, 3-4...).
            var evenSeamMatches = 0
            var oddSeamMatches = 0
            for (i in 0 until leadingSamples.lastIndex) {
                val a = leadingSamples[i]
                val b = leadingSamples[i + 1]
                val matched = innerSeamMatches(
                    page0Argb = a.argb, w0 = a.width, h0 = a.height,
                    page1Argb = b.argb, w1 = b.width, h1 = b.height,
                    isRtl = isRtl
                )
                if (matched) {
                    if (i % 2 == 0) evenSeamMatches++ else oddSeamMatches++
                }
            }

            shouldKeepPage0Alone(
                page0 = metrics0,
                interiors = interiorMetrics,
                seamMatchesPage1 = false,
                evenSeamMatches = evenSeamMatches,
                oddSeamMatches = oddSeamMatches
            )
        }
    }

    private suspend fun loadForProbe(pageSource: PageSource, index: Int): Bitmap? {
        pageSource.cachedImage(index)?.takeIf { !it.isRecycled }?.let { return it }
        return try {
            pageSource.image(index, PROBE_DECODE_WIDTH)?.takeIf { !it.isRecycled }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun sampleBitmap(bitmap: Bitmap): PixelSample? = runCatching {
        if (bitmap.isRecycled || bitmap.width < 16 || bitmap.height < 16) return null
        val rawAspect = bitmap.width.toFloat() / bitmap.height.toFloat()
        val scale = min(1f, SAMPLE_LONG_SIDE.toFloat() / max(bitmap.width, bitmap.height))
        val hardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE
        val readable = if (hardware) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        try {
            val small = if (scale < 0.99f) {
                Bitmap.createBitmap(
                    readable, 0, 0, readable.width, readable.height,
                    Matrix().apply { setScale(scale, scale) }, true
                )
            } else {
                readable
            }
            try {
                val w = small.width
                val h = small.height
                val px = IntArray(w * h)
                small.getPixels(px, 0, w, 0, 0, w, h)
                PixelSample(px, w, h, rawAspect)
            } finally {
                if (small !== readable) small.recycle()
            }
        } finally {
            if (readable !== bitmap) readable.recycle()
        }
    }.getOrNull()

    /** Pure pixel analysis of a downsampled page (JVM unit-testable). */
    internal fun analyzePixels(
        argb: IntArray,
        width: Int,
        height: Int,
        rawAspectRatio: Float = if (height > 0) width.toFloat() / height.toFloat() else 0.7f
    ): PageMetrics {
        if (width < 8 || height < 8 || argb.size < width * height) {
            return PageMetrics(0f, 0f, 0, 0f, rawAspectRatio)
        }
        val total = width * height
        val luma = IntArray(total)
        val chroma = IntArray(total)
        var colorful = 0

        for (i in 0 until total) {
            val c = argb[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val ch = maxC - minC
            chroma[i] = ch
            luma[i] = (r * 54 + g * 183 + b * 19) shr 8
            if (ch >= 28 && maxC >= 35 && minC <= 235) colorful++
        }

        val borderLuma = estimateBorderLuma(luma, width, height)
        var inkPixels = 0
        for (i in 0 until total) {
            if (abs(luma[i] - borderLuma) > 35 || chroma[i] >= 25) inkPixels++
        }

        val edgeCoverage = computeEdgeCoverage(luma, chroma, width, height)
        val gutters = countPanelGutters(luma, chroma, borderLuma, width, height)

        return PageMetrics(
            colorfulFraction = colorful.toFloat() / total,
            edgeCoverage = edgeCoverage,
            gutterCount = gutters,
            inkDensity = inkPixels.toFloat() / total,
            aspectRatio = rawAspectRatio
        )
    }

    /**
     * Checks whether the touching inner edges of two adjacent pages form a continuous split
     * double-page illustration. Requires non-blank art along the seam, close RGB match, AND
     * correlated vertical luminance variation so two unrelated flat-tone margins/backgrounds never
     * trigger a false positive.
     */
    internal fun innerSeamMatches(
        page0Argb: IntArray,
        w0: Int,
        h0: Int,
        page1Argb: IntArray,
        w1: Int,
        h1: Int,
        isRtl: Boolean
    ): Boolean {
        if (w0 < 8 || h0 < 8 || w1 < 8 || h1 < 8) return false
        val samples = 64
        val strip = 3
        val x0Start = if (isRtl) 0 else (w0 - strip).coerceAtLeast(0)
        val x1Start = if (isRtl) (w1 - strip).coerceAtLeast(0) else 0

        val luma0List = FloatArray(samples)
        val luma1List = FloatArray(samples)
        var artRows = 0
        var totalDiff = 0L
        var closeRows = 0

        for (s in 0 until samples) {
            val frac = 0.10f + 0.80f * (s.toFloat() / (samples - 1))
            val y0 = (frac * (h0 - 1)).toInt().coerceIn(0, h0 - 1)
            val y1 = (frac * (h1 - 1)).toInt().coerceIn(0, h1 - 1)

            val (r0, g0, b0) = avgRgb(page0Argb, w0, x0Start, min(w0, x0Start + strip), y0)
            val (r1, g1, b1) = avgRgb(page1Argb, w1, x1Start, min(w1, x1Start + strip), y1)

            val l0 = (r0 * 54 + g0 * 183 + b0 * 19) shr 8
            val l1 = (r1 * 54 + g1 * 183 + b1 * 19) shr 8
            val c0 = max(r0, max(g0, b0)) - min(r0, min(g0, b0))
            val c1 = max(r1, max(g1, b1)) - min(r1, min(g1, b1))

            // Both sides must carry real non-blank artwork (white/black margins touching is not a spread).
            val isBlank0 = (l0 >= 232 && c0 <= 20) || (l0 <= 18 && c0 <= 18)
            val isBlank1 = (l1 >= 232 && c1 <= 20) || (l1 <= 18 && c1 <= 18)
            if (isBlank0 && isBlank1) continue

            luma0List[artRows] = l0.toFloat()
            luma1List[artRows] = l1.toFloat()
            artRows++
            val diff = (abs(r0 - r1) + abs(g0 - g1) + abs(b0 - b1)) / 3
            totalDiff += diff
            if (diff <= 28) closeRows++
        }

        if (artRows < samples * 0.45f) return false
        val meanDiff = totalDiff.toFloat() / artRows
        val closeShare = closeRows.toFloat() / artRows
        if (meanDiff > 26f || closeShare < 0.65f) return false

        // Require vertical texture/structure on both touching edges and positive correlation across y,
        // rejecting flat solid gray/black backgrounds on unrelated pages.
        var mean0 = 0f
        var mean1 = 0f
        for (i in 0 until artRows) {
            mean0 += luma0List[i]
            mean1 += luma1List[i]
        }
        mean0 /= artRows
        mean1 /= artRows

        var var0 = 0f
        var var1 = 0f
        var cov = 0f
        for (i in 0 until artRows) {
            val d0 = luma0List[i] - mean0
            val d1 = luma1List[i] - mean1
            var0 += d0 * d0
            var1 += d1 * d1
            cov += d0 * d1
        }
        val std0 = sqrt(var0 / artRows)
        val std1 = sqrt(var1 / artRows)
        if (std0 < 12f || std1 < 12f) return false
        val correlation = cov / sqrt(var0 * var1)
        return correlation >= 0.72f
    }

    /** True when page 0 has clear visual cover cues compared to interior pages. */
    internal fun hasVisualCoverSignals(
        page0: PageMetrics,
        interiors: List<PageMetrics>
    ): Boolean {
        if (interiors.isEmpty()) return true
        val medColor = interiors.map { it.colorfulFraction }.median()
        val medEdge = interiors.map { it.edgeCoverage }.median()
        val medGutters = interiors.map { it.gutterCount.toFloat() }.median()
        val medInk = interiors.map { it.inkDensity }.median()
        val medAspect = interiors.map { it.aspectRatio }.median()

        // 1. Color cover (or color chapter lead page) before monochrome manga interior pages.
        if (page0.colorfulFraction >= 0.12f && medColor <= 0.04f) return true

        // 2. Full-bleed single-illustration cover (no panel gutters) when interior pages have margins or panels.
        if (page0.gutterCount == 0 && page0.edgeCoverage >= 0.60f && (medEdge <= 0.40f || medGutters >= 1f)) {
            return true
        }

        // 3. Unpaneled single-illustration cover vs. multi-panel interior comic/manga pages.
        if (page0.gutterCount == 0 && medGutters >= 1.5f) return true

        // 4. Sparse title / credits / chapter-cover page vs. denser story pages.
        if (page0.gutterCount == 0 && page0.inkDensity < 0.22f && medInk > 0.32f) return true

        // 5. Distinct cover aspect ratio without interior panel gutters.
        if (page0.gutterCount == 0 && abs(page0.aspectRatio - medAspect) > 0.08f) return true

        return false
    }

    /**
     * Final decision for Auto Cover alignment (JVM unit-testable):
     * Keeps page 0 on its own (`true`) by default—even when page 0 is a regular paneled story page—
     * unless pages 0 & 1 share a split double-page seam OR page 0 has no cover signals and interior
     * split spreads align strictly on even pairs `(2,3), (4,5)…`.
     */
    internal fun shouldKeepPage0Alone(
        page0: PageMetrics,
        interiors: List<PageMetrics>,
        seamMatchesPage1: Boolean = false,
        evenSeamMatches: Int = 0,
        oddSeamMatches: Int = 0
    ): Boolean {
        if (seamMatchesPage1) return false
        if (hasVisualCoverSignals(page0, interiors)) return true
        if (evenSeamMatches > oddSeamMatches) return false
        return true
    }

    private fun estimateBorderLuma(luma: IntArray, w: Int, h: Int): Int {
        val c1 = cornerLuma(luma, w, 0, 0)
        val c2 = cornerLuma(luma, w, w - 3, 0)
        val c3 = cornerLuma(luma, w, 0, h - 3)
        val c4 = cornerLuma(luma, w, w - 3, h - 3)
        val sorted = intArrayOf(c1, c2, c3, c4).apply { sort() }
        return (sorted[1] + sorted[2]) / 2
    }

    private fun cornerLuma(luma: IntArray, w: Int, x0: Int, y0: Int): Int {
        var sum = 0
        for (dy in 0..2) {
            val row = (y0 + dy) * w
            for (dx in 0..2) sum += luma[row + x0 + dx]
        }
        return sum / 9
    }

    private fun computeEdgeCoverage(luma: IntArray, chroma: IntArray, w: Int, h: Int): Float {
        val stripX = max(2, (w * 0.03f).toInt())
        val stripY = max(2, (h * 0.03f).toInt())
        val top = stripArtCoverage(luma, chroma, w, 0, w, 0, stripY)
        val bottom = stripArtCoverage(luma, chroma, w, 0, w, h - stripY, h)
        val left = stripArtCoverage(luma, chroma, w, 0, stripX, 0, h)
        val right = stripArtCoverage(luma, chroma, w, w - stripX, w, 0, h)
        return (top + bottom + left + right) / 4f
    }

    private fun stripArtCoverage(
        luma: IntArray,
        chroma: IntArray,
        stride: Int,
        x0: Int,
        x1: Int,
        y0: Int,
        y1: Int
    ): Float {
        var count = 0
        var sumLuma = 0L
        var colorful = 0
        var nonWhite = 0
        for (y in y0 until y1) {
            val row = y * stride
            for (x in x0 until x1) {
                val i = row + x
                val l = luma[i]
                val c = chroma[i]
                sumLuma += l
                if (c >= 25) colorful++
                if (l < 236 || c >= 22) nonWhite++
                count++
            }
        }
        if (count == 0) return 0f
        val meanL = (sumLuma / count).toInt()
        var madSum = 0L
        for (y in y0 until y1) {
            val row = y * stride
            for (x in x0 until x1) {
                madSum += abs(luma[row + x] - meanL)
            }
        }
        val mad = madSum.toFloat() / count
        val colorShare = colorful.toFloat() / count
        if (mad < 10f && colorShare < 0.05f && (meanL >= 236 || meanL <= 20)) return 0f
        return nonWhite.toFloat() / count
    }

    private fun countPanelGutters(
        luma: IntArray,
        chroma: IntArray,
        borderLuma: Int,
        w: Int,
        h: Int
    ): Int {
        var inkTop = -1
        var inkBottom = -1
        for (y in 0 until h) {
            var ink = 0
            val row = y * w
            for (x in 0 until w) {
                if (abs(luma[row + x] - borderLuma) > 35 || chroma[row + x] >= 25) ink++
            }
            if (ink >= max(2, (w * 0.04f).toInt())) {
                if (inkTop < 0) inkTop = y
                inkBottom = y
            }
        }
        if (inkTop < 0 || inkBottom - inkTop < h * 0.25f) return 0

        var inkLeft = -1
        var inkRight = -1
        for (x in 0 until w) {
            var ink = 0
            for (y in inkTop..inkBottom) {
                val i = y * w + x
                if (abs(luma[i] - borderLuma) > 35 || chroma[i] >= 25) ink++
            }
            if (ink >= max(2, ((inkBottom - inkTop) * 0.04f).toInt())) {
                if (inkLeft < 0) inkLeft = x
                inkRight = x
            }
        }
        if (inkLeft < 0 || inkRight - inkLeft < w * 0.25f) return 0

        val spanW = inkRight - inkLeft + 1
        val spanH = inkBottom - inkTop + 1

        val isGutterRow = BooleanArray(h)
        val hasArtRow = BooleanArray(h)
        for (y in inkTop..inkBottom) {
            val row = y * w
            var white = 0
            var black = 0
            var ink = 0
            for (x in inkLeft..inkRight) {
                val i = row + x
                val l = luma[i]
                val c = chroma[i]
                if (l >= 232 && c <= 20) white++
                if (l <= 24 && c <= 20) black++
                if (abs(l - borderLuma) > 35 || c >= 25) ink++
            }
            isGutterRow[y] = (white >= spanW * 0.92f) || (black >= spanW * 0.92f)
            hasArtRow[y] = ink >= spanW * 0.12f
        }
        val hGutters = countInteriorBands(
            isGutter = isGutterRow,
            hasArt = hasArtRow,
            start = inkTop + max(2, (spanH * 0.06f).toInt()),
            end = inkBottom - max(2, (spanH * 0.06f).toInt()),
            maxBandThickness = max(3, (spanH * 0.14f).toInt()),
            neighborWindow = max(4, (spanH * 0.06f).toInt())
        )

        val isGutterCol = BooleanArray(w)
        val hasArtCol = BooleanArray(w)
        for (x in inkLeft..inkRight) {
            var white = 0
            var black = 0
            var ink = 0
            for (y in inkTop..inkBottom) {
                val i = y * w + x
                val l = luma[i]
                val c = chroma[i]
                if (l >= 232 && c <= 20) white++
                if (l <= 24 && c <= 20) black++
                if (abs(l - borderLuma) > 35 || c >= 25) ink++
            }
            isGutterCol[x] = (white >= spanH * 0.92f) || (black >= spanH * 0.92f)
            hasArtCol[x] = ink >= spanH * 0.12f
        }
        val vGutters = countInteriorBands(
            isGutter = isGutterCol,
            hasArt = hasArtCol,
            start = inkLeft + max(2, (spanW * 0.06f).toInt()),
            end = inkRight - max(2, (spanW * 0.06f).toInt()),
            maxBandThickness = max(3, (spanW * 0.14f).toInt()),
            neighborWindow = max(4, (spanW * 0.06f).toInt())
        )

        return hGutters + vGutters
    }

    private fun countInteriorBands(
        isGutter: BooleanArray,
        hasArt: BooleanArray,
        start: Int,
        end: Int,
        maxBandThickness: Int,
        neighborWindow: Int
    ): Int {
        if (start >= end) return 0
        var count = 0
        var i = start
        while (i <= end) {
            if (!isGutter[i]) {
                i++
                continue
            }
            val bandStart = i
            while (i <= end && isGutter[i]) i++
            val bandEnd = i - 1
            val thickness = bandEnd - bandStart + 1
            if (thickness in 1..maxBandThickness) {
                val artBefore = ((bandStart - neighborWindow).coerceAtLeast(0) until bandStart).any { hasArt[it] }
                val artAfter = ((bandEnd + 1)..(bandEnd + neighborWindow).coerceAtMost(hasArt.lastIndex)).any { hasArt[it] }
                if (artBefore && artAfter) count++
            }
        }
        return count
    }

    private fun avgRgb(argb: IntArray, stride: Int, x0: Int, x1: Int, y: Int): Triple<Int, Int, Int> {
        var r = 0
        var g = 0
        var b = 0
        var n = 0
        val row = y * stride
        for (x in x0 until x1) {
            val c = argb[row + x]
            r += (c shr 16) and 0xFF
            g += (c shr 8) and 0xFF
            b += c and 0xFF
            n++
        }
        if (n == 0) return Triple(0, 0, 0)
        return Triple(r / n, g / n, b / n)
    }

    private fun List<Float>.median(): Float {
        if (isEmpty()) return 0f
        val sorted = sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2f
    }
}
