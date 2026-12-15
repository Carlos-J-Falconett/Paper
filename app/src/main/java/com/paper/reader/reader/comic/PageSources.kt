package com.paper.reader.reader.comic

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.util.LruCache
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.storage.SafeZipArchive
import com.paper.reader.reader.pdf.PdfDocumentRenderer
import com.paper.reader.reader.pdf.applySmartPdfDarkMode
import com.paper.reader.reader.pdf.trimAndCompactPdfBitmapToRgb565
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A page decoded for the continuous vertical strip. Tall webtoon/manhwa pages are cut into
 * horizontal [tiles] (each at most [StripDecoding.MAX_TILE_HEIGHT_PX] tall) so no single bitmap
 * exceeds GPU texture limits, while the full width is preserved for sharp text and line art.
 */
class StripPageImage(
    val tiles: List<Bitmap>,
    val width: Int,
    val height: Int
) {
    val aspectRatio: Float get() = width.toFloat() / height.coerceAtLeast(1).toFloat()
    val byteCount: Int get() = tiles.sumOf { it.allocationByteCount }
    val isValid: Boolean get() = tiles.isNotEmpty() && tiles.none { it.isRecycled }

    /** Index of the tile containing [y] (in this image's pixel space). */
    fun tileIndexAt(y: Float): Int {
        var top = 0
        tiles.forEachIndexed { i, tile ->
            top += tile.height
            if (y < top) return i
        }
        return tiles.lastIndex
    }
}

/**
 * Shared PageSource interface across local image sets, CBZ archives, and streamed server pages
 * (04-reader-implementations.md §4).
 */
interface PageSource : Closeable {
    val pageCount: Int
    val knownAspectRatios: List<Float?> // width/height, null when unknown

    /** Fast synchronous in-memory cache lookup so 3D page flips render cached pages on frame 0 with zero flash. */
    fun cachedImage(index: Int): Bitmap? = null

    /** Fast synchronous in-memory strip cache lookup so continuous strips draw immediately on frame 0. */
    fun cachedStripImage(index: Int): StripPageImage? = null

    /** Single bitmap sized for paged (fit-to-screen) reading and the focused viewer. */
    suspend fun image(index: Int, targetWidthPx: Int? = null): Bitmap?

    /** Full-width, tiled page for the continuous strip. */
    suspend fun stripImage(index: Int, targetWidthPx: Int): StripPageImage?

    /** Cheap width/height probe used for long-strip detection; null when unknown. */
    suspend fun probeAspectRatio(index: Int): Float? = knownAspectRatios.getOrNull(index)

    /** Optional original filename or archive entry name for [index] (used for boundary promo hints). */
    fun pageName(index: Int): String? = null
}

/**
 * Bounded memory cache with in-flight request coalescing (03 §5, 04 §4).
 * Every entry is charged at least [maxBytes] / [maxEntries] so the entry count also stays bounded.
 */
class PageMemoryCache<V : Any>(
    private val maxBytes: Int,
    private val maxEntries: Int,
    private val sizeOfEntry: (V) -> Int,
    private val isUsable: (V) -> Boolean
) {
    private val lru = object : LruCache<Int, V>(maxBytes) {
        override fun sizeOf(key: Int, value: V): Int =
            maxOf(sizeOfEntry(value), maxBytes / maxEntries)
    }

    private val inFlight = ConcurrentHashMap<Int, CompletableDeferred<V?>>()

    fun get(index: Int): V? = lru.get(index)?.takeIf(isUsable)

    suspend fun getOrLoad(index: Int, loader: suspend () -> V?): V? {
        while (true) {
            get(index)?.let { return it }

            val newDeferred = CompletableDeferred<V?>()
            val existing = inFlight.putIfAbsent(index, newDeferred)
            if (existing == null) return loadInto(index, newDeferred, loader)
            try {
                return existing.await()
            } catch (_: CancellationException) {
                // The request we joined was cancelled by its own caller (e.g. a dropped prefetch).
                // Unless this caller is cancelled too, load the page itself rather than give up.
                currentCoroutineContext().ensureActive()
                inFlight.remove(index, existing)
            }
        }
    }

    private suspend fun loadInto(index: Int, newDeferred: CompletableDeferred<V?>, loader: suspend () -> V?): V? =
        try {
            val loaded = loader()
            if (loaded != null && isUsable(loaded)) {
                lru.put(index, loaded)
            }
            newDeferred.complete(loaded)
            loaded
        } catch (e: CancellationException) {
            newDeferred.cancel(e)
            throw e
        } catch (e: Throwable) {
            newDeferred.completeExceptionally(e)
            throw e
        } finally {
            inFlight.remove(index, newDeferred)
        }

    fun clear() {
        lru.evictAll()
    }
}

/**
 * Expanded decoded page cache: ~160 MB / up to 32 RGB_565 pages for book PDFs (16 full spreads
 * hot in RAM so rapid flipping never waits), or up to ~240 MB / 36 pages for comics/manga
 * (enough to keep 10–14 full 2-page spreads hot in memory during rapid flips).
 */
fun decodedPageCache(isBookPdf: Boolean = false): PageMemoryCache<Bitmap> {
    val maxBytes = if (isBookPdf) {
        160 * 1024 * 1024
    } else {
        (Runtime.getRuntime().maxMemory() / 2L)
            .coerceIn(160L * 1024 * 1024, 240L * 1024 * 1024)
            .toInt()
    }
    return PageMemoryCache(
        maxBytes = maxBytes,
        maxEntries = if (isBookPdf) 32 else 36,
        sizeOfEntry = { it.allocationByteCount },
        isUsable = { !it.isRecycled }
    )
}

/** Strip cache sized from the heap; tiles normally live in GPU memory (HARDWARE bitmaps). */
fun stripPageCache(): PageMemoryCache<StripPageImage> {
    val budget = (Runtime.getRuntime().maxMemory() / 3L)
        .coerceIn(64L * 1024 * 1024, 224L * 1024 * 1024)
        .toInt()
    return PageMemoryCache(
        maxBytes = budget,
        maxEntries = 32,
        sizeOfEntry = { it.byteCount },
        isUsable = { it.isValid }
    )
}

object StripDecoding {
    /** Keeps every tile well under common GPU texture limits (4096–16384 px). */
    const val MAX_TILE_HEIGHT_PX = 2048
    const val MAX_STRIP_WIDTH_PX = 2400

    /** Pages taller than ~1:2.2 are treated as webtoon/manhwa long strips. */
    const val LONG_STRIP_RATIO_THRESHOLD = 0.45f

    fun looksLikeLongStrip(ratios: List<Float>): Boolean {
        if (ratios.isEmpty()) return false
        val sorted = ratios.sorted()
        return sorted[sorted.size / 2] < LONG_STRIP_RATIO_THRESHOLD
    }

    /** Largest power-of-two sample that still keeps the decoded width >= [outWidth]. */
    fun sampleSizeFor(srcWidth: Int, outWidth: Int): Int {
        var sample = 1
        while (srcWidth / (sample * 2) >= outWidth) sample *= 2
        return sample
    }

    /**
     * Splits a source of [srcHeight] rows into tile bands whose top edges are aligned to [sample]
     * (avoids sub-sample seams) and whose scaled output heights are contiguous and sum exactly
     * to the scaled total, so tiles stack without gaps or overlap.
     *
     * @return list of (srcTop, srcBottom, outHeight)
     */
    fun tileBands(srcHeight: Int, sample: Int, outScale: Float): List<Triple<Int, Int, Int>> {
        val k = outScale / sample // output px per source px
        val bandSrc = ((MAX_TILE_HEIGHT_PX / k).toInt() / sample * sample).coerceAtLeast(sample)
        val bands = mutableListOf<Triple<Int, Int, Int>>()
        var top = 0
        while (top < srcHeight) {
            val bottom = min(top + bandSrc, srcHeight)
            val outTop = (top * k).roundToInt()
            val outBottom = (bottom * k).roundToInt()
            bands += Triple(top, bottom, (outBottom - outTop).coerceAtLeast(1))
            top = bottom
        }
        return bands
    }
}

internal fun decodeBounds(bytes: ByteArray): Pair<Int, Int>? {
    if (bytes.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    return if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth to bounds.outHeight else null
}

/**
 * Decodes a page for fit-to-screen reading. Keeps enough resolution for ~2x zoom on the
 * viewport width while capping the longest side at 3200 px. Faded scans get their contrast
 * restored by [PageEnhancer]; low-resolution pages are sharpened when drawn ([pageSharpening]).
 */
internal fun decodePageBitmap(
    bytes: ByteArray,
    targetWidthPx: Int?,
    isBookPdf: Boolean = false,
    isSpreadLayout: Boolean = false,
    pdfDarkMode: Boolean = false
): Bitmap? {
    val (w, h) = decodeBounds(bytes) ?: return null
    val target = (targetWidthPx ?: 1080).coerceIn(600, 2400)
    val longest = max(w, h)

    if (isBookPdf) {
        // Opaque PDF book pages: decode in RGB_565 sized for their half-screen (spreads) or full
        // screen (single page), symmetrically trim excess print margins, and optionally apply
        // image-preserving dark mode so embedded photos/illustrations keep their true colors!
        val isPortrait = w <= h
        val effectiveTarget = if (isSpreadLayout && isPortrait) {
            (target / 2).coerceAtLeast(540)
        } else {
            target
        }
        val maxSide = if (isSpreadLayout && isPortrait) 2160f else 2560f
        val scale = minOf(1f, maxSide / longest, (effectiveTarget * 1.4f) / w)
        var sampleSize = 1
        while (1f / (sampleSize * 2) >= scale) sampleSize *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val wantW = (w * scale).roundToInt().coerceAtLeast(1)
        val sized = if (decoded.width <= wantW * 1.15f) {
            decoded
        } else {
            val wantH = (decoded.height * (wantW.toFloat() / decoded.width)).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, wantW, wantH, true).also { if (it !== decoded) decoded.recycle() }
        }
        val trimmed = trimAndCompactPdfBitmapToRgb565(sized)
        return if (pdfDarkMode) applySmartPdfDarkMode(trimmed) else trimmed
    }

    val levels = PageEnhancer.levelsFor(bytes, w)
    val isPortrait = w <= h
    val effectiveDisplayW = if (isSpreadLayout && isPortrait) {
        (target / 2).coerceAtLeast(600)
    } else {
        target
    }
    val maxSide = if (isSpreadLayout && isPortrait) 2200f else 2800f
    val zoomHeadroom = if (isSpreadLayout && isPortrait) 1.45f else 1.75f
    val scale = minOf(1f, maxSide / longest, (effectiveDisplayW * zoomHeadroom) / w)

    var sampleSize = 1
    while (1f / (sampleSize * 2) >= scale) sampleSize *= 2
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
    val wantW = (w * scale).roundToInt().coerceAtLeast(1)
    val page = if (decoded.width <= wantW * 1.15f) {
        decoded
    } else {
        val wantH = (decoded.height * (wantW.toFloat() / decoded.width)).roundToInt().coerceAtLeast(1)
        Bitmap.createScaledBitmap(decoded, wantW, wantH, true).also { if (it !== decoded) decoded.recycle() }
    }
    val leveled = PageEnhancer.applyLevels(page, levels)
    if (PageUpscaler.shouldUpscale(leveled.width, effectiveDisplayW)) {
        val rawUpW = PageUpscaler.targetUpscaledWidth(leveled.width, effectiveDisplayW)
        val rawUpH = (leveled.height * (rawUpW.toDouble() / leveled.width)).roundToInt().coerceAtLeast(1)
        val capFactor = min(1.0, 3200.0 / max(rawUpW, rawUpH).toDouble())
        val finalW = (rawUpW * capFactor).roundToInt().coerceAtLeast(leveled.width)
        val finalH = (rawUpH * capFactor).roundToInt().coerceAtLeast(leveled.height)
        if (finalW > leveled.width && finalH > leveled.height) {
            val upscaled = PageUpscaler.upscaleBitmap(leveled, finalW, finalH)
            if (upscaled !== leveled) leveled.recycle()
            return upscaled
        }
    }
    return leveled
}

private val stripUpscaleDispatcher = Dispatchers.Default.limitedParallelism(2)

/**
 * Decodes a page for the continuous strip at viewport width — automatically running perceptual
 * edge-directed super-resolution ([PageUpscaler]) on genuinely low-resolution strips (e.g.
 * 260–760px wide panels) using overlapping vertical halos so tile seams are completely invisible.
 */
internal fun decodeStripPage(bytes: ByteArray, targetWidthPx: Int): StripPageImage? {
    val (w, h) = decodeBounds(bytes) ?: return null
    if (PageUpscaler.shouldUpscale(w, targetWidthPx)) {
        val outW = PageUpscaler.targetUpscaledWidth(w, targetWidthPx)
        val decoded = decodeFullLowResForUpscale(bytes, w) ?: return null
        return try {
            val plans = PageUpscaler.buildStripUpscalePlan(decoded.width, decoded.height, outW)
            val stripTiles = plans.map { plan ->
                toHardwareIfPossible(upscaleStripTileBand(decoded, outW, plan))
            }
            StripPageImage(stripTiles, outW, stripTiles.sumOf { it.height })
        } finally {
            decoded.recycle()
        }
    }
    return decodeNativeStripPage(bytes, w, h, targetWidthPx)
}

/**
 * Async strip decoder that parallelizes multi-tile super-resolution across 2 CPU cores while
 * bounding transient heap overhead.
 */
internal suspend fun decodeStripPageAsync(bytes: ByteArray, targetWidthPx: Int): StripPageImage? {
    val (w, h) = decodeBounds(bytes) ?: return null
    if (PageUpscaler.shouldUpscale(w, targetWidthPx)) {
        val outW = PageUpscaler.targetUpscaledWidth(w, targetWidthPx)
        val decoded = withContext(Dispatchers.Default) {
            decodeFullLowResForUpscale(bytes, w)
        } ?: return null
        return try {
            val plans = PageUpscaler.buildStripUpscalePlan(decoded.width, decoded.height, outW)
            val stripTiles = coroutineScope {
                plans.map { plan ->
                    async(stripUpscaleDispatcher) {
                        toHardwareIfPossible(upscaleStripTileBand(decoded, outW, plan))
                    }
                }.awaitAll()
            }
            StripPageImage(stripTiles, outW, stripTiles.sumOf { it.height })
        } finally {
            decoded.recycle()
        }
    }
    return withContext(Dispatchers.Default) {
        decodeNativeStripPage(bytes, w, h, targetWidthPx)
    }
}

private fun decodeFullLowResForUpscale(bytes: ByteArray, srcWidth: Int): Bitmap? {
    val levels = PageEnhancer.levelsFor(bytes, srcWidth)
    val opts = BitmapFactory.Options().apply {
        inSampleSize = 1
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val raw = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
        ?: return null
    return PageEnhancer.applyLevels(raw, levels)
}

private fun upscaleStripTileBand(
    src: Bitmap,
    outW: Int,
    plan: PageUpscaler.UpscaleTilePlan
): Bitmap {
    val sw = src.width
    val haloH = (plan.haloBottom - plan.haloTop).coerceAtLeast(1)
    val haloPixels = IntArray(sw * haloH)
    src.getPixels(haloPixels, 0, sw, 0, plan.haloTop, sw, haloH)
    val upscaled = PageUpscaler.upscaleArgbPixels(
        srcPixels = haloPixels,
        srcWidth = sw,
        srcHeight = haloH,
        dstWidth = outW,
        dstHeight = plan.haloOutHeight
    )
    return Bitmap.createBitmap(
        upscaled,
        plan.cropTopPx * outW,
        outW,
        outW,
        plan.outBandHeight,
        Bitmap.Config.ARGB_8888
    )
}

private fun decodeNativeStripPage(bytes: ByteArray, w: Int, h: Int, targetWidthPx: Int): StripPageImage? {
    val outW = min(w, targetWidthPx.coerceIn(320, StripDecoding.MAX_STRIP_WIDTH_PX))
    val levels = PageEnhancer.levelsFor(bytes, w)
    val sample = StripDecoding.sampleSizeFor(w, outW)
    val outScale = outW.toFloat() / (w / sample).coerceAtLeast(1)
    val bands = StripDecoding.tileBands(h, sample, outScale)

    val tiles = if (bands.size == 1) {
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        listOf(scaleTile(decoded, outW, bands[0].third))
    } else {
        decodeTilesWithRegionDecoder(bytes, w, sample, outW, bands)
            ?: decodeTilesBySlicing(bytes, sample, outW, bands)
            ?: return null
    }
    val stripTiles = tiles.map { toHardwareIfPossible(PageEnhancer.applyLevels(it, levels)) }
    return StripPageImage(stripTiles, outW, stripTiles.sumOf { it.height })
}

private fun decodeTilesWithRegionDecoder(
    bytes: ByteArray,
    srcWidth: Int,
    sample: Int,
    outW: Int,
    bands: List<Triple<Int, Int, Int>>
): List<Bitmap>? {
    val decoder = runCatching {
        if (Build.VERSION.SDK_INT >= 31) {
            BitmapRegionDecoder.newInstance(bytes, 0, bytes.size)
        } else {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
        }
    }.getOrNull() ?: return null
    return try {
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val out = ArrayList<Bitmap>(bands.size)
        for ((top, bottom, outH) in bands) {
            val region = decoder.decodeRegion(Rect(0, top, srcWidth, bottom), opts)
            if (region == null) {
                out.forEach { it.recycle() }
                return null
            }
            out += scaleTile(region, outW, outH)
        }
        out
    } catch (e: Exception) {
        null
    } finally {
        decoder.recycle()
    }
}

/** Fallback for formats the region decoder cannot handle (e.g. GIF/BMP). */
private fun decodeTilesBySlicing(
    bytes: ByteArray,
    sample: Int,
    outW: Int,
    bands: List<Triple<Int, Int, Int>>
): List<Bitmap>? {
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val full = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
        ?: return null
    return try {
        bands.map { (top, bottom, outH) ->
            val y = (top / sample).coerceIn(0, full.height - 1)
            val bandH = (ceil(bottom / sample.toFloat()).toInt() - y).coerceIn(1, full.height - y)
            scaleTile(Bitmap.createBitmap(full, 0, y, full.width, bandH), outW, outH)
        }
    } finally {
        full.recycle()
    }
}

private fun scaleTile(src: Bitmap, outW: Int, outH: Int): Bitmap {
    if (src.width == outW && src.height == outH) return src
    val scaled = Bitmap.createScaledBitmap(src, outW, outH, true)
    if (scaled !== src) src.recycle()
    return scaled
}

/** Moves pixel data to GPU memory so long chapters don't pressure the Java heap. */
private fun toHardwareIfPossible(bmp: Bitmap): Bitmap {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return bmp
    val hw = runCatching { bmp.copy(Bitmap.Config.HARDWARE, false) }.getOrNull() ?: return bmp
    bmp.recycle()
    return hw
}

/**
 * Base for sources whose pages are encoded image bytes. Paged and strip decodes are cached
 * separately because they target different resolutions.
 */
abstract class EncodedPageSource(
    isBookPdfCache: Boolean = false
) : PageSource {
    protected val pageCache = decodedPageCache(isBookPdf = isBookPdfCache)
    private val stripCache = stripPageCache()
    private val probedRatios = ConcurrentHashMap<Int, Float>()

    protected open val isBookPdf: Boolean get() = false
    protected open val isSpreadLayout: Boolean get() = false
    protected open val pdfDarkMode: Boolean get() = false

    protected abstract suspend fun pageBytes(index: Int, targetWidthPx: Int?): ByteArray?

    override fun cachedImage(index: Int): Bitmap? =
        if (index in 0 until pageCount) pageCache.get(index) else null

    override fun cachedStripImage(index: Int): StripPageImage? =
        if (index in 0 until pageCount) stripCache.get(index) else null

    override suspend fun image(index: Int, targetWidthPx: Int?): Bitmap? {
        if (index !in 0 until pageCount) return null
        return pageCache.getOrLoad(index) {
            val bytes = pageBytes(index, targetWidthPx) ?: return@getOrLoad null
            withContext(Dispatchers.Default) {
                decodePageBitmap(
                    bytes = bytes,
                    targetWidthPx = targetWidthPx,
                    isBookPdf = isBookPdf,
                    isSpreadLayout = isSpreadLayout,
                    pdfDarkMode = pdfDarkMode
                )
            }
        }
    }

    override suspend fun stripImage(index: Int, targetWidthPx: Int): StripPageImage? {
        if (index !in 0 until pageCount) return null
        return stripCache.getOrLoad(index) {
            val bytes = pageBytes(index, targetWidthPx) ?: return@getOrLoad null
            val decoded = if (isBookPdf && pdfDarkMode) {
                withContext(Dispatchers.Default) {
                    val bmp = decodePageBitmap(
                        bytes = bytes,
                        targetWidthPx = targetWidthPx,
                        isBookPdf = true,
                        isSpreadLayout = false,
                        pdfDarkMode = true
                    ) ?: return@withContext null
                    StripPageImage(listOf(bmp), bmp.width, bmp.height)
                }
            } else {
                decodeStripPageAsync(bytes, targetWidthPx)
            }
            decoded?.also { probedRatios[index] = it.aspectRatio }
        }
    }

    override suspend fun probeAspectRatio(index: Int): Float? {
        if (index !in 0 until pageCount) return null
        knownAspectRatios.getOrNull(index)?.let { return it }
        probedRatios[index]?.let { return it }
        return probeBounds(index)?.let { (w, h) ->
            (w.toFloat() / h.toFloat()).also { probedRatios[index] = it }
        }
    }

    /** Header-only size probe; subclasses may override with something cheaper than full bytes. */
    protected open suspend fun probeBounds(index: Int): Pair<Int, Int>? =
        pageBytes(index, null)?.let(::decodeBounds)

    override fun close() {
        pageCache.clear()
        stripCache.clear()
    }
}

/**
 * PageSource for local imported image files.
 */
class FilePageSource(
    private val files: List<File>
) : EncodedPageSource() {
    override val pageCount: Int get() = files.size
    override val knownAspectRatios: List<Float?> = List(files.size) { null }
    override fun pageName(index: Int): String? = files.getOrNull(index)?.name

    override suspend fun pageBytes(index: Int, targetWidthPx: Int?): ByteArray? =
        withContext(Dispatchers.IO) {
            files.getOrNull(index)?.takeIf { it.exists() }?.readBytes()
        }

    override suspend fun probeBounds(index: Int): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        val f = files.getOrNull(index)?.takeIf { it.exists() } ?: return@withContext null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, opts)
        if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
    }
}

/**
 * Lazy on-demand CBZ PageSource backed by [SafeZipArchive]. Never unpacks the whole archive.
 */
class CbzPageSource(
    cbzFile: File
) : EncodedPageSource() {
    private val archive = SafeZipArchive(cbzFile)
    private val entryNames = archive.imageEntryNames

    override val pageCount: Int get() = entryNames.size
    override val knownAspectRatios: List<Float?> = List(entryNames.size) { null }
    override fun pageName(index: Int): String? = entryNames.getOrNull(index)

    override suspend fun pageBytes(index: Int, targetWidthPx: Int?): ByteArray? =
        withContext(Dispatchers.IO) {
            entryNames.getOrNull(index)?.let { archive.readEntryBytes(it) }
        }

    override fun close() {
        super.close()
        archive.close()
    }
}

/**
 * Authenticated streamed page source backed by:
 * 1. An optional whole-book cached local PDF ([attachLocalPdfFile]) for zero-network ~20ms renders
 *    across all pages once the `.pdf` finishes caching in background.
 * 2. OkHttp's 500 MB disk cache + 32-page RGB_565 decoded memory cache (03 §5, 04 §9).
 */
class ServerPageSource(
    private val itemId: String,
    private val library: ServerLibrary,
    override val pageCount: Int,
    override val knownAspectRatios: List<Float?>,
    private val physicalWidthPx: Int,
    private val serverClient: MediaServerClient,
    private val onServerError: (Throwable) -> Unit,
    override val isBookPdf: Boolean = false,
    override val isSpreadLayout: Boolean = false,
    override val pdfDarkMode: Boolean = false
) : EncodedPageSource(isBookPdfCache = isBookPdf) {

    private val localPdfRenderer = AtomicReference<PdfDocumentRenderer?>(null)
    private val localCbzArchive = AtomicReference<SafeZipArchive?>(null)
    @Volatile
    private var closed = false

    val hasLocalPdfCache: Boolean get() = localPdfRenderer.get() != null
    val hasLocalArchiveCache: Boolean get() = localPdfRenderer.get() != null || localCbzArchive.get() != null

    /**
     * Seamlessly upgrades this streamed PDF source to render directly from a locally cached
     * whole-book `.pdf` file without recreating UI state or causing a visual flicker.
     */
    suspend fun attachLocalPdfFile(pdfFile: File): Boolean = withContext(Dispatchers.IO) {
        if (closed || !isBookPdf || !pdfFile.isFile) return@withContext false
        if (localPdfRenderer.get() != null) return@withContext true
        val renderer = runCatching { PdfDocumentRenderer(pdfFile) }.getOrNull() ?: return@withContext false
        if (closed || renderer.pageCount != pageCount) {
            runCatching { renderer.close() }
            return@withContext false
        }
        val prev = localPdfRenderer.getAndSet(renderer)
        if (prev != null && prev !== renderer) {
            runCatching { prev.close() }
        }
        true
    }

    /**
     * Seamlessly upgrades a streamed CBZ/ZIP manga chapter to read directly from a locally
     * cached archive file without rebuilding reader state.
     */
    suspend fun attachLocalCbzFile(cbzFile: File): Boolean = withContext(Dispatchers.IO) {
        if (closed || isBookPdf || !cbzFile.isFile) return@withContext false
        if (localCbzArchive.get() != null) return@withContext true
        val archive = runCatching { SafeZipArchive(cbzFile) }.getOrNull() ?: return@withContext false
        if (closed || archive.imageEntryNames.size != pageCount) {
            runCatching { archive.close() }
            return@withContext false
        }
        val prev = localCbzArchive.getAndSet(archive)
        if (prev != null && prev !== archive) {
            runCatching { prev.close() }
        }
        true
    }

    override fun cachedImage(index: Int): Bitmap? {
        if (index !in 0 until pageCount) return null
        pageCache.get(index)?.let { return it }
        return localPdfRenderer.get()?.cachedPage(index, darkMode = pdfDarkMode)
    }

    override suspend fun image(index: Int, targetWidthPx: Int?): Bitmap? {
        if (index !in 0 until pageCount) return null
        val localPdf = localPdfRenderer.get()
        if (localPdf != null) {
            return pageCache.getOrLoad(index) {
                localPdf.renderPage(
                    index = index,
                    viewportWidthPx = targetWidthPx ?: physicalWidthPx,
                    isSpreadHalf = isSpreadLayout,
                    darkMode = pdfDarkMode
                ) ?: run {
                    // Fallback to server bytes if local renderer fails for any single page.
                    val bytes = pageBytes(index, targetWidthPx) ?: return@run null
                    withContext(Dispatchers.Default) {
                        decodePageBitmap(
                            bytes = bytes,
                            targetWidthPx = targetWidthPx,
                            isBookPdf = isBookPdf,
                            isSpreadLayout = isSpreadLayout,
                            pdfDarkMode = pdfDarkMode
                        )
                    }
                }
            }
        }
        return super.image(index, targetWidthPx)
    }

    /** Warms a single page into OkHttp's 500 MB disk cache without decoding into RAM. */
    suspend fun warmPageBytesInDiskCache(index: Int) {
        if (closed || index !in 0 until pageCount || hasLocalArchiveCache) return
        runCatching { pageBytes(index, null) }
    }

    /**
     * Proactively caches EVERY page of the current chapter/book into OkHttp's 500 MB persistent
     * disk cache outward from [startPage], using bounded parallel workers so the entire chapter
     * finishes loading quickly in the background without starving the visible pages.
     */
    suspend fun warmAllPagesInDiskCache(startPage: Int, concurrency: Int = 3) {
        if (closed || pageCount <= 0 || hasLocalArchiveCache) return
        val clampedStart = startPage.coerceIn(0, pageCount - 1)
        val order = IntArray(pageCount)
        var k = 0
        for (p in clampedStart until pageCount) order[k++] = p
        for (p in (clampedStart - 1) downTo 0) order[k++] = p

        val cursor = AtomicInteger(0)
        val workerCount = concurrency.coerceIn(1, minOf(4, pageCount))
        coroutineScope {
            repeat(workerCount) {
                launch(Dispatchers.IO) {
                    while (!closed && !hasLocalArchiveCache) {
                        val slot = cursor.getAndIncrement()
                        if (slot >= order.size) break
                        warmPageBytesInDiskCache(order[slot])
                    }
                }
            }
        }
    }

    override suspend fun pageBytes(index: Int, targetWidthPx: Int?): ByteArray? {
        localCbzArchive.get()?.let { archive ->
            val name = archive.imageEntryNames.getOrNull(index)
            if (name != null) {
                val localBytes = withContext(Dispatchers.IO) {
                    runCatching { archive.readEntryBytes(name) }.getOrNull()
                }
                if (localBytes != null) return localBytes
            }
        }
        return try {
            // Always request the stable physical width so paged and strip decodes share the disk cache.
            serverClient.fetchStreamedPage(
                itemId = itemId,
                pageIndex = index,
                physicalWidthPx = physicalWidthPx,
                library = library
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onServerError(e)
            throw e
        }
    }

    override fun close() {
        closed = true
        localPdfRenderer.getAndSet(null)?.let { runCatching { it.close() } }
        localCbzArchive.getAndSet(null)?.let { runCatching { it.close() } }
        super.close()
    }
}
