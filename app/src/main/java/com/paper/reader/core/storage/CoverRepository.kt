package com.paper.reader.core.storage

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.paper.reader.core.covers.OnlineCoverStore
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.CoverCacheMeta
import com.paper.reader.core.network.CoverFetchResult
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.network.PaperJson
import com.paper.reader.core.network.ServerException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class CoverPrecacheState(
    val isRunning: Boolean = false,
    val cachedCount: Int = 0,
    val totalTargets: Int = 0
)

data class CoverCacheStats(
    val cachedCoverCount: Int = 0,
    val totalBytes: Long = 0L
)

/**
 * Cover extraction, persistent ETag/Last-Modified caching, proactive offline shelf-cover
 * pre-caching, separate local/remote in-memory caches, and e-ink cover processing
 * (02 §5, 03 §7, 05 §8).
 *
 * Three renditions are produced from one high-resolution "raw" cover:
 * - raw: up to [DETAIL_MAX_SIDE_PX], lightly sharpened when the source is small;
 * - shelf: Paper e-ink treatment (or original colors when [fullColor] is on), ~600×900;
 * - spine: a strip from the middle of the cover, used to dress shelf spines.
 *
 * When a spine is derived, its parent shelf cover rendition is persisted alongside it so tapping
 * any book on the shelf shows its full cover immediately without re-decoding or hitting the server.
 */
class CoverRepository(
    private val paths: StoragePaths,
    private val bookStorage: BookStorage,
    private val chapterLookup: suspend (String) -> ChapterModel?,
    private val serverClient: MediaServerClient,
    private val serverReachableProvider: () -> Boolean = { true },
    private val onServerError: (Throwable) -> Unit = {},
    initialFullColor: Boolean = false,
    /** Covers found online; when a title has one it replaces the server's or file's cover. */
    private val onlineCovers: OnlineCoverStore? = null,
    /** Dedicated spine images; a title with one shows it instead of a strip of its cover. */
    private val spineArt: com.paper.reader.core.covers.SpineArtStore? = null
) {
    companion object {
        /** Bumped when stored covers need regenerating (v2: 600 px -> 1400 px, original server bytes). */
        private const val DISK_CACHE_VERSION = "v2"
        /** Bumped when the shelf/spine processing changes, so stored renditions are regenerated. */
        private const val RENDITION_VERSION = "r1"
        /** How long a stored remote cover is trusted before it is revalidated in the background. */
        private const val REVALIDATE_AFTER_MS = 6 * 60 * 60_000L
        /** Max remote chapters probed per comic/manga series when searching for a series cover. */
        internal const val MAX_SERIES_REMOTE_PROBES = 5
        private const val PRECACHE_CONCURRENCY = 4
        private const val DETAIL_MAX_SIDE_PX = 1400
        private const val SHELF_TARGET_WIDTH_PX = 600
        private const val SHELF_TARGET_HEIGHT_PX = 900
        private const val SPINE_HEIGHT_PX = 480
        /** Spine art keeps more height than a cover strip: its lettering must stay legible. */
        private const val SPINE_ART_HEIGHT_PX = 900
        /** Fraction of the cover width shown on a spine (≈ spine aspect / cover aspect). */
        const val SPINE_STRIP_FRACTION = 0.38f
        /** Sources smaller than this get a 2× upscale with unsharp masking. */
        private const val ENHANCE_BELOW_SIDE_PX = 900
        private const val JPEG_QUALITY = 92
        private const val PAPER_R = 0xF6
        private const val PAPER_G = 0xF5
        private const val PAPER_B = 0xF0

        // 4×4 Bayer matrix, used to dither posterization so gradients don't band.
        private val BAYER_4 = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

        /**
         * Builds the deduplicated list of cover targets needed for the Shelf and Reading tabs:
         * - One cover per standalone book/comic and per book inside prose series.
         * - One representative cover per comic/manga series (NOT every chapter).
         * - Covers for actively read items (`streamOpenedEpochMillis != null`) so the Reading tab
         *   also displays cached cover art offline.
         * - Covers for purely local imported chapters.
         */
        fun buildCatalogCoverTargets(
            serverItems: List<ServerItemModel>,
            downloadedChapters: List<ChapterModel>
        ): List<CoverSource> {
            val active = serverItems.filter { !it.deleted }
            val downloadedByRemoteId = downloadedChapters
                .filter { it.remoteId != null }
                .associateBy { it.remoteId!! }

            val targets = mutableListOf<CoverSource>()
            val seenRemoteIds = mutableSetOf<String>()
            val seenLocalIds = mutableSetOf<String>()

            // 1. Grouped server series
            val bySeries = active
                .filter { !it.seriesId.isNullOrBlank() }
                .groupBy { it.seriesId!! }

            for ((seriesId, rawItems) in bySeries) {
                val sorted = rawItems.sortedWith(NaturalOrder.serverItemComparator)
                if (sorted.isEmpty()) continue
                val isComicSeries = sorted.any { it.kind == MediaType.COMIC }
                if (isComicSeries) {
                    val candidates = buildList {
                        for (item in sorted) {
                            downloadedByRemoteId[item.id]?.let { add(CoverSource.LocalChapter(it.id)) }
                            add(CoverSource.RemoteItem(item.id, item.library))
                        }
                    }
                    if (candidates.isNotEmpty()) {
                        targets.add(CoverSource.SeriesFallback("ms:$seriesId", candidates))
                        sorted.firstOrNull()?.let { seenRemoteIds.add(it.id) }
                    }
                    // Also cache covers for specific chapters currently active in the Reading tab.
                    for (item in sorted) {
                        if (item.streamOpenedEpochMillis != null &&
                            downloadedByRemoteId[item.id] == null &&
                            seenRemoteIds.add(item.id)
                        ) {
                            targets.add(CoverSource.RemoteItem(item.id, item.library))
                        }
                    }
                } else {
                    for (item in sorted) {
                        if (!seenRemoteIds.add(item.id)) continue
                        val local = downloadedByRemoteId[item.id]
                        if (local != null) {
                            seenLocalIds.add(local.id)
                            targets.add(
                                CoverSource.SeriesFallback(
                                    cacheKey = "b:${item.id}",
                                    candidates = listOf(
                                        CoverSource.LocalChapter(local.id),
                                        CoverSource.RemoteItem(item.id, item.library)
                                    )
                                )
                            )
                        } else {
                            targets.add(CoverSource.RemoteItem(item.id, item.library))
                        }
                    }
                }
            }

            // 2. Standalone server items
            for (item in active) {
                if (!item.seriesId.isNullOrBlank()) continue
                if (!seenRemoteIds.add(item.id)) continue
                val local = downloadedByRemoteId[item.id]
                if (local != null) {
                    seenLocalIds.add(local.id)
                    targets.add(
                        CoverSource.SeriesFallback(
                            cacheKey = "b:${item.id}",
                            candidates = listOf(
                                CoverSource.LocalChapter(local.id),
                                CoverSource.RemoteItem(item.id, item.library)
                            )
                        )
                    )
                } else {
                    targets.add(CoverSource.RemoteItem(item.id, item.library))
                }
            }

            // 3. Purely local chapters (imported files)
            for (chapter in downloadedChapters) {
                if (chapter.remoteId == null && seenLocalIds.add(chapter.id)) {
                    targets.add(CoverSource.LocalChapter(chapter.id))
                }
            }

            return targets
        }

        /**
         * Applies Paper's muted e-ink treatment (05-ui-and-interactions.md §8):
         * - Reduce saturation
         * - Slightly raise contrast and brightness
         * - Posterize to ~7 levels (ordered-dithered, so faces and skies stay smooth)
         * - Multiply against Cover Paper (#F6F5F0)
         */
        fun applyEinkTreatment(source: Bitmap): Bitmap {
            val working = scaleToFit(source, SHELF_TARGET_WIDTH_PX, SHELF_TARGET_HEIGHT_PX, ColorMatrix().apply {
                setSaturation(0.5f)
                val contrast = 1.08f
                val translate = (-0.5f * contrast + 0.5f) * 255f + 8f
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            contrast, 0f, 0f, 0f, translate,
                            0f, contrast, 0f, 0f, translate,
                            0f, 0f, contrast, 0f, translate,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            })
            val w = working.width
            val h = working.height
            val pixels = IntArray(w * h)
            working.getPixels(pixels, 0, w, 0, 0, w, h)
            val levels = 6f // 7 discrete output levels (0..6)
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    val i = row + x
                    val px = pixels[i]
                    // Threshold offset in (-0.5, 0.5) of one posterize step.
                    val d = (BAYER_4[(y and 3) * 4 + (x and 3)] + 0.5f) / 16f - 0.5f
                    val a = (px ushr 24) and 0xFF
                    var r = posterize((px ushr 16) and 0xFF, levels, d)
                    var g = posterize((px ushr 8) and 0xFF, levels, d)
                    var b = posterize(px and 0xFF, levels, d)

                    // Multiply against warm CoverPaper (#F6F5F0)
                    r = (r * PAPER_R) / 255
                    g = (g * PAPER_G) / 255
                    b = (b * PAPER_B) / 255

                    pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            working.setPixels(pixels, 0, w, 0, 0, w, h)
            return working
        }

        private fun posterize(channel: Int, levels: Float, dither: Float): Int {
            val step = (channel / 255f * levels + dither).roundToInt().coerceIn(0, levels.toInt())
            return (step / levels * 255f).roundToInt()
        }

        /** Original colors, just sized for the shelf. */
        fun shelfFullColor(source: Bitmap): Bitmap =
            scaleToFit(source, SHELF_TARGET_WIDTH_PX, SHELF_TARGET_HEIGHT_PX, null)

        /**
         * The middle [SPINE_STRIP_FRACTION] of the cover at full height: the centre is where the
         * artwork's subject usually is, while the left edge is often just background or a border.
         */
        fun spineStrip(shelfCover: Bitmap): Bitmap {
            val stripW = (shelfCover.width * SPINE_STRIP_FRACTION).roundToInt().coerceIn(1, shelfCover.width)
            val left = (shelfCover.width - stripW) / 2
            val scale = min(1f, SPINE_HEIGHT_PX.toFloat() / shelfCover.height.coerceAtLeast(1))
            val outW = (stripW * scale).roundToInt().coerceAtLeast(1)
            val outH = (shelfCover.height * scale).roundToInt().coerceAtLeast(1)
            val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(
                shelfCover,
                android.graphics.Rect(left, 0, left + stripW, shelfCover.height),
                android.graphics.Rect(0, 0, outW, outH),
                Paint(Paint.FILTER_BITMAP_FLAG)
            )
            return out
        }

        private fun scaleToFit(source: Bitmap, maxW: Int, maxH: Int, matrix: ColorMatrix?): Bitmap {
            val scale = min(
                maxW.toFloat() / source.width.coerceAtLeast(1),
                maxH.toFloat() / source.height.coerceAtLeast(1)
            ).coerceAtMost(1f)
            val targetW = (source.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (source.height * scale).roundToInt().coerceAtLeast(1)
            // Halve first when shrinking a lot: one bilinear pass from >2× aliases fine lines.
            var src = source
            while (src.width / 2 >= targetW && src.height / 2 >= targetH) {
                val half = Bitmap.createScaledBitmap(src, src.width / 2, src.height / 2, true)
                if (src !== source) src.recycle()
                src = half
            }
            val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                if (matrix != null) colorFilter = ColorMatrixColorFilter(matrix)
            }
            Canvas(out).drawBitmap(
                src,
                android.graphics.Rect(0, 0, src.width, src.height),
                android.graphics.Rect(0, 0, targetW, targetH),
                paint
            )
            if (src !== source) src.recycle()
            return out
        }

        fun decodeDownsampled(bytes: ByteArray, maxSidePx: Int = DETAIL_MAX_SIDE_PX): Bitmap? {
            if (bytes.isEmpty()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return null

            var sampleSize = 1
            while (max(w / sampleSize, h / sampleSize) >= maxSidePx * 2) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            val longest = max(decoded.width, decoded.height)
            if (longest <= maxSidePx) return decoded
            val scale = maxSidePx.toFloat() / longest.toFloat()
            val nw = (decoded.width * scale).roundToInt().coerceAtLeast(1)
            val nh = (decoded.height * scale).roundToInt().coerceAtLeast(1)
            val resized = Bitmap.createScaledBitmap(decoded, nw, nh, true)
            if (resized !== decoded) decoded.recycle()
            return resized
        }

        /**
         * Low-resolution covers (thumbnails, small server art) get a 2× bilinear upscale followed by
         * an unsharp mask, which restores edge contrast lost to interpolation. Larger covers pass through.
         */
        fun enhanceIfSmall(source: Bitmap): Bitmap {
            if (max(source.width, source.height) >= ENHANCE_BELOW_SIDE_PX) return source
            val factor = min(2f, DETAIL_MAX_SIDE_PX.toFloat() / max(source.width, source.height))
            if (factor <= 1.05f) return source
            val w = (source.width * factor).roundToInt()
            val h = (source.height * factor).roundToInt()
            val up = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(up).drawBitmap(
                source,
                android.graphics.Rect(0, 0, source.width, source.height),
                android.graphics.Rect(0, 0, w, h),
                Paint(Paint.FILTER_BITMAP_FLAG)
            )
            unsharpMask(up, amount = 0.65f)
            return up
        }

        /** In-place unsharp mask with a 3×3 box blur: out = px + amount × (px − blur). */
        internal fun unsharpMask(bitmap: Bitmap, amount: Float) {
            val w = bitmap.width
            val h = bitmap.height
            if (w < 3 || h < 3 || !bitmap.isMutable) return
            val src = IntArray(w * h)
            bitmap.getPixels(src, 0, w, 0, 0, w, h)
            val out = src.copyOf()
            for (y in 1 until h - 1) {
                for (x in 1 until w - 1) {
                    var sr = 0
                    var sg = 0
                    var sb = 0
                    for (dy in -1..1) {
                        val row = (y + dy) * w
                        for (dx in -1..1) {
                            val p = src[row + x + dx]
                            sr += (p ushr 16) and 0xFF
                            sg += (p ushr 8) and 0xFF
                            sb += p and 0xFF
                        }
                    }
                    val p = src[y * w + x]
                    val r = (p ushr 16) and 0xFF
                    val g = (p ushr 8) and 0xFF
                    val b = p and 0xFF
                    val nr = (r + amount * (r - sr / 9f)).roundToInt().coerceIn(0, 255)
                    val ng = (g + amount * (g - sg / 9f)).roundToInt().coerceIn(0, 255)
                    val nb = (b + amount * (b - sb / 9f)).roundToInt().coerceIn(0, 255)
                    out[y * w + x] = (p and -0x1000000) or (nr shl 16) or (ng shl 8) or nb
                }
            }
            bitmap.setPixels(out, 0, w, 0, 0, w, h)
        }

        private fun spineCacheBytes(): Int =
            (Runtime.getRuntime().maxMemory() / 10L).coerceIn(16L * 1024 * 1024, 48L * 1024 * 1024).toInt()

        private fun memoryCacheBytes(): Int =
            (Runtime.getRuntime().maxMemory() / 10L).coerceIn(32L * 1024 * 1024, 96L * 1024 * 1024).toInt()
    }

    private enum class Rendition(val suffix: String) {
        RAW("raw"),
        SHELF_EINK("eink"),
        SHELF_COLOR("color"),
        // "-c": the centre strip; the old left-edge spines ("spine-eink"/"spine-color") are deleted.
        SPINE_EINK("spine-c-eink"),
        SPINE_COLOR("spine-c-color");

        val isSpine: Boolean get() = this == SPINE_EINK || this == SPINE_COLOR

        /** The shelf rendition a spine is cut from. */
        val shelf: Rendition get() = when (this) {
            SPINE_EINK -> SHELF_EINK
            SPINE_COLOR -> SHELF_COLOR
            else -> this
        }

        /** Shelf and spine renditions are stored on disk; raw covers are re-decoded from the source. */
        val isStored: Boolean get() = this != RAW
    }

    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val revalidating = ConcurrentHashMap.newKeySet<String>()
    private val lastChecked = ConcurrentHashMap<String, Long>()
    private val revalidationPermits = Semaphore(4)
    private val keyLocks = ConcurrentHashMap<String, Mutex>()
    private val seriesWinnerCache = ConcurrentHashMap<String, String>()

    @Volatile
    private var precacheJob: Job? = null

    private val _revision = MutableStateFlow(0)

    /** Increments when a cover changed on the server or finished background warming/caching. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private val _fullColor = MutableStateFlow(initialFullColor)

    /** When true, shelf covers and spines keep the artwork's original colors. */
    val fullColor: StateFlow<Boolean> = _fullColor.asStateFlow()

    private val _precacheState = MutableStateFlow(CoverPrecacheState())

    /** Live progress of proactive background cover caching for the offline shelf. */
    val precacheState: StateFlow<CoverPrecacheState> = _precacheState.asStateFlow()

    fun setFullColor(enabled: Boolean) {
        _fullColor.value = enabled
    }

    private val localMemoryCache = object : LruCache<String, Bitmap>(memoryCacheBytes()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    private val remoteMemoryCache = object : LruCache<String, Bitmap>(memoryCacheBytes()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    // Spines are tiny and numerous; a separate cache keeps big detail covers from evicting them.
    private val spineMemoryCache = object : LruCache<String, Bitmap>(spineCacheBytes()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    private fun keyLock(cacheKey: String): Mutex =
        keyLocks.getOrPut(cacheKey) { Mutex() }

    private fun cacheFor(base: String, rendition: Rendition): LruCache<String, Bitmap> = when {
        rendition.isSpine -> spineMemoryCache
        base.startsWith("c:") -> localMemoryCache
        else -> remoteMemoryCache
    }

    private fun shelfRendition() = if (_fullColor.value) Rendition.SHELF_COLOR else Rendition.SHELF_EINK
    private fun spineRendition() = if (_fullColor.value) Rendition.SPINE_COLOR else Rendition.SPINE_EINK

    /** Local chapter id → server item id, so a downloaded chapter shares its online cover. */
    private val chapterRemoteIds = ConcurrentHashMap<String, String>()

    fun setChapterRemoteLinks(chapters: List<ChapterModel>) {
        chapterRemoteIds.clear()
        // "" records "looked up, not a server download" so loads don't query the database again.
        chapters.forEach { ch -> chapterRemoteIds[ch.id] = ch.remoteId.orEmpty() }
    }

    /** The online-cover key of [source]: one per title, whichever way the title is reached. */
    fun onlineKeyFor(source: CoverSource): String = when (source) {
        is CoverSource.LocalChapter ->
            chapterRemoteIds[source.chapterId]?.takeIf { it.isNotEmpty() }?.let { "s:$it" } ?: "c:${source.chapterId}"
        is CoverSource.RemoteItem -> "s:${source.serverItemId}"
        is CoverSource.SeriesFallback ->
            if (source.cacheKey.startsWith("b:")) "s:${source.cacheKey.removePrefix("b:")}" else source.cacheKey
    }

    fun hasOnlineCover(source: CoverSource): Boolean = onlineFileKey(source) != null

    private fun onlineFileKey(source: CoverSource): String? = onlineCovers?.fileKeyFor(onlineKeyFor(source))

    /** An online image was replaced or removed: its derived renditions must be rebuilt. */
    fun onlineCoverChanged(fileKey: String) {
        dropRenditions("o:$fileKey")
    }

    /** Titles gained or lost online covers; screens reload their covers. */
    fun onlineCoversChanged() {
        _revision.value++
    }

    private suspend fun loadOnlineCover(fileKey: String, rendition: Rendition): Bitmap? {
        val store = onlineCovers ?: return null
        val cacheKey = "o:$fileKey"
        storedRendition(cacheKey, rendition)?.let { return it }
        return keyLock(cacheKey).withLock {
            storedRendition(cacheKey, rendition)?.let { return@withLock it }
            val rawKey = memKey(cacheKey, Rendition.RAW)
            val raw = remoteMemoryCache.get(rawKey)?.takeIf { !it.isRecycled }
                ?: runCatching { decodeDownsampled(store.imageFile(fileKey).readBytes()) }.getOrNull()?.let(::enhanceIfSmall)
                ?: return@withLock null
            derive(cacheKey, raw, rendition)
        }
    }

    suspend fun loadCover(source: CoverSource, shelfEink: Boolean = false): Bitmap? =
        load(source, if (shelfEink) shelfRendition() else Rendition.RAW)

    /** The spine-art key of a title: the same per-title key online covers use. */
    fun spineArtKeyFor(source: CoverSource): String = onlineKeyFor(source)

    /**
     * The first of [source]'s own key and [fallbackKeys] (its series) that has spine art, or null
     * when the spine should be cut from the cover as usual.
     */
    fun spineArtKey(source: CoverSource?, fallbackKeys: List<String> = emptyList()): String? {
        val store = spineArt ?: return null
        val own = source?.let { onlineKeyFor(it) }
        return (listOfNotNull(own) + fallbackKeys).firstOrNull { store.has(it) }
    }

    fun hasSpineArt(key: String): Boolean = spineArt?.has(key) == true

    private fun spineArtCacheKey(key: String) = "a:$key"

    fun getCachedSpineArt(key: String): Bitmap? {
        val rendition = spineRendition()
        val cacheKey = spineArtCacheKey(key)
        return cacheFor(cacheKey, rendition).get(memKey(cacheKey, rendition))?.takeIf { !it.isRecycled }
    }

    /** The spine art for [key], sized (and e-ink treated, unless full color) for the shelf. */
    suspend fun loadSpineArt(key: String): Bitmap? = withContext(Dispatchers.IO) {
        val store = spineArt ?: return@withContext null
        if (!store.has(key)) return@withContext null
        val rendition = spineRendition()
        val cacheKey = spineArtCacheKey(key)
        storedRendition(cacheKey, rendition)?.let { return@withContext it }
        keyLock(cacheKey).withLock {
            storedRendition(cacheKey, rendition)?.let { return@withLock it }
            val raw = runCatching { decodeDownsampled(store.file(key).readBytes()) }.getOrNull() ?: return@withLock null
            val treated = if (rendition == Rendition.SPINE_EINK) applyEinkTreatment(raw) else raw
            val scale = min(1f, SPINE_ART_HEIGHT_PX.toFloat() / treated.height.coerceAtLeast(1))
            val out = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    treated,
                    (treated.width * scale).roundToInt().coerceAtLeast(1),
                    (treated.height * scale).roundToInt().coerceAtLeast(1),
                    true
                )
            } else treated
            storeAndCacheRendition(cacheKey, rendition, out)
            out
        }
    }

    /** Saves [bytes] as [key]'s spine art; false when they aren't an image. */
    suspend fun setSpineArt(key: String, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val store = spineArt ?: return@withContext false
        val probe = runCatching { decodeDownsampled(bytes, 256) }.getOrNull() ?: return@withContext false
        probe.recycle()
        dropRenditions(spineArtCacheKey(key))
        store.save(key, bytes)
        _revision.value++
        true
    }

    fun removeSpineArt(key: String) {
        val store = spineArt ?: return
        if (!store.has(key)) return
        dropRenditions(spineArtCacheKey(key))
        store.remove(key)
        _revision.value++
    }

    /** The middle of the cover, dressed for a shelf spine; null when the item has no cover art. */
    suspend fun loadSpine(source: CoverSource): Bitmap? = load(source, spineRendition())

    fun getCachedIfAvailable(source: CoverSource, shelfEink: Boolean = false): Bitmap? =
        cached(source, if (shelfEink) shelfRendition() else Rendition.RAW)

    fun getCachedSpine(source: CoverSource): Bitmap? = cached(source, spineRendition())

    private fun cached(source: CoverSource, rendition: Rendition): Bitmap? {
        onlineFileKey(source)?.let { fileKey ->
            return "o:$fileKey".let { cacheFor(it, rendition).get(memKey(it, rendition)) }?.takeIf { !it.isRecycled }
        }
        return cachedOriginal(source, rendition)
    }

    private fun cachedOriginal(source: CoverSource, rendition: Rendition): Bitmap? = when (source) {
        is CoverSource.LocalChapter -> "c:${source.chapterId}".let { cacheFor(it, rendition).get(memKey(it, rendition)) }
        is CoverSource.RemoteItem -> "s:${source.serverItemId}".let { cacheFor(it, rendition).get(memKey(it, rendition)) }
        is CoverSource.SeriesFallback -> {
            val winnerKey = seriesWinnerCache[source.cacheKey]
            val winnerBmp = winnerKey?.let { key ->
                cacheFor(key, rendition).get(memKey(key, rendition))
            }
            winnerBmp ?: source.candidates.firstNotNullOfOrNull { cachedOriginal(it, rendition) }
        }
    }?.takeIf { !it.isRecycled }

    /** The item's own cover (its first page for comics), ignoring any cover found online. */
    suspend fun loadOriginalCover(source: CoverSource): Bitmap? = load(source, Rendition.RAW, allowOnline = false)

    /**
     * Page [index] of a chapter or streamed item, as the reader shows it (not cached here). For the
     * opening animation of a title never opened before, whose first two pages face each other.
     * [widthPx] is the width streamed pages are fetched at, so they come from the reader's cache.
     */
    suspend fun loadChapterPage(source: CoverSource, index: Int, widthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            when (source) {
                is CoverSource.RemoteItem ->
                    decodeDownsampled(serverClient.fetchStreamedPage(source.serverItemId, index, widthPx, source.library))
                is CoverSource.LocalChapter -> {
                    val chapter = chapterLookup(source.chapterId) ?: return@runCatching null
                    when (chapter.kind) {
                        ChapterKind.IMAGES -> bookStorage.resolveChapterFiles(chapter)
                            .getOrNull(index)?.takeIf { it.exists() }
                            ?.let { decodeDownsampled(it.readBytes()) }
                        ChapterKind.CBZ -> bookStorage.resolvePrimaryFile(chapter)?.takeIf { it.exists() }?.let { file ->
                            SafeZipArchive(file).use { archive ->
                                archive.imageEntryNames.getOrNull(index)?.let { decodeDownsampled(archive.readEntryBytes(it)) }
                            }
                        }
                        ChapterKind.PDF -> bookStorage.resolvePrimaryFile(chapter)?.takeIf { it.exists() }?.let { file ->
                            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                                PdfRenderer(pfd).use { renderer ->
                                    if (index !in 0 until renderer.pageCount) return@use null
                                    renderer.openPage(index).use { page ->
                                        val scale = DETAIL_MAX_SIDE_PX.toFloat() / max(page.width, page.height).coerceAtLeast(1)
                                        val bmp = Bitmap.createBitmap(
                                            (page.width * scale).roundToInt().coerceAtLeast(1),
                                            (page.height * scale).roundToInt().coerceAtLeast(1),
                                            Bitmap.Config.ARGB_8888
                                        )
                                        Canvas(bmp).drawColor(android.graphics.Color.WHITE)
                                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        bmp
                                    }
                                }
                            }
                        }
                        else -> null
                    }
                }
                is CoverSource.SeriesFallback -> null
            }
        }.getOrNull()
    }

    private suspend fun load(source: CoverSource, rendition: Rendition, allowOnline: Boolean = true): Bitmap? =
        withContext(Dispatchers.IO) {
            if (source is CoverSource.LocalChapter && !chapterRemoteIds.containsKey(source.chapterId)) {
                chapterRemoteIds[source.chapterId] = chapterLookup(source.chapterId)?.remoteId.orEmpty()
            }
            if (allowOnline) {
                onlineFileKey(source)?.let { fileKey ->
                    loadOnlineCover(fileKey, rendition)?.let { return@withContext it }
                }
            }
            when (source) {
                is CoverSource.LocalChapter -> loadLocalCover(source.chapterId, rendition)
                is CoverSource.RemoteItem -> loadRemoteCover(source.serverItemId, source.library, rendition)
                is CoverSource.SeriesFallback -> loadSeriesFallback(source, rendition)
            }
        }

    /**
     * Resolves a series cover disk-first so offline launches and large manga series never
     * stall on network requests for chapters before checking cached/local covers.
     */
    private suspend fun loadSeriesFallback(
        source: CoverSource.SeriesFallback,
        rendition: Rendition
    ): Bitmap? {
        if (source.candidates.isEmpty()) return null

        // 1. Check persisted winning candidate first (O(1) on relaunch & offline)
        val savedWinnerKey = seriesWinnerCache[source.cacheKey]
            ?: readSeriesChoice(source.cacheKey)?.also { seriesWinnerCache[source.cacheKey] = it }
        if (savedWinnerKey != null) {
            val matched = source.candidates.firstOrNull { candidateKey(it) == savedWinnerKey }
            if (matched != null) {
                val bmp = when (matched) {
                    is CoverSource.LocalChapter -> loadLocalCover(matched.chapterId, rendition)
                    is CoverSource.RemoteItem -> loadRemoteCover(
                        matched.serverItemId,
                        matched.library,
                        rendition,
                        allowNetwork = false
                    )
                    is CoverSource.SeriesFallback -> loadSeriesFallback(matched, rendition)
                }
                if (bmp != null) return bmp
            }
        }

        // 2. Check ANY candidate already available locally (disk-cached remote cover or local file)
        for (candidate in source.candidates) {
            val bmp = when (candidate) {
                is CoverSource.LocalChapter -> loadLocalCover(candidate.chapterId, rendition)
                is CoverSource.RemoteItem -> {
                    val key = "s:${candidate.serverItemId}"
                    if (hasStoredRendition(key, rendition) || hasDiskCover(key)) {
                        loadRemoteCover(candidate.serverItemId, candidate.library, rendition, allowNetwork = false)
                    } else null
                }
                is CoverSource.SeriesFallback -> loadSeriesFallback(candidate, rendition)
            }
            if (bmp != null) {
                candidateKey(candidate)?.let { recordSeriesChoice(source.cacheKey, it) }
                return bmp
            }
        }

        // 3. Network pass: only when server is reachable, bounded to avoid hammering huge series
        if (!serverReachableProvider()) return null
        var remoteProbes = 0
        for (candidate in source.candidates) {
            if (!serverReachableProvider()) break
            if (candidate !is CoverSource.RemoteItem) continue
            val key = "s:${candidate.serverItemId}"
            if (isNegativelyCachedAndFresh(key)) continue
            if (remoteProbes >= MAX_SERIES_REMOTE_PROBES) break
            remoteProbes++
            val bmp = loadRemoteCover(candidate.serverItemId, candidate.library, rendition, allowNetwork = true)
            if (bmp != null) {
                recordSeriesChoice(source.cacheKey, key)
                return bmp
            }
        }
        return null
    }

    fun invalidateChapter(chapterId: String) {
        val base = "c:$chapterId"
        dropRenditions(base)
        listOf(diskKey(base), base).forEach { key ->
            paths.coverImageFile(key).delete()
            paths.coverMetaFile(key).delete()
        }
    }

    /**
     * Evicts all in-memory decoded cover bitmaps.
     */
    fun clearMemoryCaches() {
        localMemoryCache.evictAll()
        remoteMemoryCache.evictAll()
        spineMemoryCache.evictAll()
    }

    /**
     * Loads every stored spine of the current color mode into memory, so the shelf draws its
     * cover-art spines on the first frame after launch instead of rebuilding them.
     */
    suspend fun warmSpines() = withContext(Dispatchers.IO) {
        val suffix = ".${spineRendition().suffix}.png"
        val all = paths.coverRenditionsDir.listFiles().orEmpty()
        // Left-edge spines from before spines were cut from the centre.
        all.filter { it.name.endsWith(".spine-eink.png") || it.name.endsWith(".spine-color.png") }
            .forEach { it.delete() }
        val files = all.filter { it.name.endsWith(suffix) }
            .sortedByDescending { it.lastModified() }
        var budget = spineMemoryCache.maxSize() * 3L / 4L
        var addedAny = false
        files.chunked(4).forEach { chunk ->
            if (budget <= 0) return@forEach
            chunk.map { file ->
                async {
                    val id = file.name.removeSuffix(".png")
                    val existing = spineMemoryCache.get(id)
                    if (existing != null) {
                        existing to false
                    } else {
                        val decoded = decodeStored(file)
                        if (decoded != null) {
                            spineMemoryCache.put(id, decoded)
                            decoded to true
                        } else {
                            null to false
                        }
                    }
                }
            }.awaitAll().forEach { (bmp, wasAdded) ->
                if (wasAdded) addedAny = true
                budget -= bmp?.allocationByteCount ?: 0
            }
        }
        if (addedAny) {
            _revision.value++
        }
    }

    /**
     * Launches proactive background pre-caching of cover art & shelf/spine renditions for the
     * synced catalog (cancelling any superseded run). Never downloads book/manga content files.
     */
    fun launchPrecacheCatalogCovers(
        serverItems: List<ServerItemModel>,
        downloadedChapters: List<ChapterModel>
    ) {
        precacheJob?.cancel()
        precacheJob = backgroundScope.launch {
            precacheCatalogCovers(serverItems, downloadedChapters)
        }
    }

    /**
     * Proactively caches cover art, shelf renditions, and spine strips locally on disk for every
     * book, standalone comic, and comic/manga series in the catalog so the entire shelf renders
     * with real covers immediately on every launch and while offline.
     */
    suspend fun precacheCatalogCovers(
        serverItems: List<ServerItemModel>,
        downloadedChapters: List<ChapterModel>
    ) = withContext(Dispatchers.IO) {
        val targets = buildCatalogCoverTargets(serverItems, downloadedChapters)
        if (targets.isEmpty()) {
            _precacheState.value = CoverPrecacheState(isRunning = false, cachedCount = 0, totalTargets = 0)
            return@withContext
        }

        val missing = mutableListOf<CoverSource>()
        var alreadyCached = 0
        for (target in targets) {
            if (isTargetReadyOnDisk(target)) {
                alreadyCached++
            } else {
                missing.add(target)
            }
        }

        if (missing.isEmpty()) {
            _precacheState.value = CoverPrecacheState(
                isRunning = false,
                cachedCount = alreadyCached,
                totalTargets = targets.size
            )
            return@withContext
        }

        val completed = AtomicInteger(alreadyCached)
        val newlyFetched = AtomicInteger(0)
        _precacheState.value = CoverPrecacheState(
            isRunning = true,
            cachedCount = alreadyCached,
            totalTargets = targets.size
        )

        val permits = Semaphore(PRECACHE_CONCURRENCY)
        try {
            coroutineScope {
                missing.map { target ->
                    async {
                        permits.withPermit {
                            val needsServer = target !is CoverSource.LocalChapter
                            if (needsServer && !serverReachableProvider()) return@withPermit
                            val bmp = loadSpine(target)
                            val count = completed.incrementAndGet()
                            if (bmp != null) {
                                val fetchedNow = newlyFetched.incrementAndGet()
                                if (fetchedNow % 4 == 0) {
                                    _revision.value++
                                }
                            }
                            _precacheState.value = CoverPrecacheState(
                                isRunning = true,
                                cachedCount = count,
                                totalTargets = targets.size
                            )
                        }
                    }
                }.awaitAll()
            }
        } finally {
            if (newlyFetched.get() > 0) {
                _revision.value++
            }
            val finalCached = targets.count { isTargetReadyOnDisk(it) }
            _precacheState.value = CoverPrecacheState(
                isRunning = false,
                cachedCount = finalCached,
                totalTargets = targets.size
            )
        }
    }

    /** Reports how many cover assets are persisted locally and their combined disk size. */
    suspend fun cachedCoverStats(): CoverCacheStats = withContext(Dispatchers.IO) {
        val dir = paths.coversDir
        if (!dir.exists()) return@withContext CoverCacheStats()
        var count = 0
        var totalBytes = 0L
        dir.listFiles().orEmpty().forEach { file ->
            if (file.isFile) {
                totalBytes += file.length()
                if (file.name.endsWith(".jpg")) count++
            }
        }
        paths.coverRenditionsDir.listFiles().orEmpty().forEach { file ->
            if (file.isFile) totalBytes += file.length()
        }
        CoverCacheStats(cachedCoverCount = count, totalBytes = totalBytes)
    }

    private fun isTargetReadyOnDisk(source: CoverSource): Boolean {
        val spine = spineRendition()
        val shelf = shelfRendition()
        return when (source) {
            is CoverSource.LocalChapter -> {
                val key = "c:${source.chapterId}"
                hasStoredRendition(key, spine) && hasStoredRendition(key, shelf)
            }
            is CoverSource.RemoteItem -> {
                val key = "s:${source.serverItemId}"
                (hasStoredRendition(key, spine) && hasStoredRendition(key, shelf)) ||
                    isNegativelyCachedAndFresh(key)
            }
            is CoverSource.SeriesFallback -> {
                val savedWinner = seriesWinnerCache[source.cacheKey] ?: readSeriesChoice(source.cacheKey)
                if (savedWinner != null &&
                    hasStoredRendition(savedWinner, spine) &&
                    hasStoredRendition(savedWinner, shelf)
                ) {
                    return true
                }
                if (source.candidates.any { c ->
                        val key = candidateKey(c) ?: return@any false
                        hasStoredRendition(key, spine) && hasStoredRendition(key, shelf)
                    }
                ) {
                    return true
                }
                val hasLocal = source.candidates.any { it is CoverSource.LocalChapter }
                if (hasLocal) return false
                val remotes = source.candidates.filterIsInstance<CoverSource.RemoteItem>().take(MAX_SERIES_REMOTE_PROBES)
                remotes.isNotEmpty() && remotes.all { isNegativelyCachedAndFresh("s:${it.serverItemId}") }
            }
        }
    }

    private fun candidateKey(source: CoverSource): String? = when (source) {
        is CoverSource.LocalChapter -> "c:${source.chapterId}"
        is CoverSource.RemoteItem -> "s:${source.serverItemId}"
        is CoverSource.SeriesFallback -> null
    }

    private fun hasStoredRendition(cacheKey: String, rendition: Rendition): Boolean {
        val id = memKey(cacheKey, rendition)
        if (cacheFor(cacheKey, rendition).get(id) != null) return true
        if (!rendition.isStored) return false
        return paths.coverRenditionFile(id).exists() ||
            (rendition.isSpine && hasStoredRendition(cacheKey, rendition.shelf))
    }

    private fun hasDiskCover(cacheKey: String): Boolean =
        paths.coverImageFile(diskKey(cacheKey)).exists() || paths.coverImageFile(cacheKey).exists()

    private fun isNegativelyCachedAndFresh(cacheKey: String): Boolean {
        if (hasDiskCover(cacheKey)) return false
        val diskMeta = paths.coverMetaFile(diskKey(cacheKey))
        if (!diskMeta.exists()) return false
        val meta = runCatching {
            PaperJson.instance.decodeFromString<CoverCacheMeta>(diskMeta.readText())
        }.getOrNull() ?: return false
        return meta.notFound && !isStale(meta)
    }

    private fun readSeriesChoice(seriesCacheKey: String): String? = runCatching {
        val file = paths.seriesCoverChoiceFile(seriesCacheKey)
        if (file.exists()) file.readText().trim().takeIf { it.isNotEmpty() } else null
    }.getOrNull()

    private fun recordSeriesChoice(seriesCacheKey: String, candidateKey: String) {
        if (seriesWinnerCache[seriesCacheKey] == candidateKey) return
        seriesWinnerCache[seriesCacheKey] = candidateKey
        runCatching {
            val file = paths.seriesCoverChoiceFile(seriesCacheKey)
            file.parentFile?.mkdirs()
            file.writeText(candidateKey)
        }
    }

    /**
     * Memory, then the stored rendition on disk; null when neither has it. A missing spine is cut
     * from the stored shelf cover, so spines can be recut without fetching covers again.
     */
    private fun storedRendition(cacheKey: String, rendition: Rendition): Bitmap? {
        val id = memKey(cacheKey, rendition)
        val cache = cacheFor(cacheKey, rendition)
        cache.get(id)?.takeIf { !it.isRecycled }?.let { return it }
        if (!rendition.isStored) return null
        decodeStored(paths.coverRenditionFile(id))?.let { bitmap ->
            cache.put(id, bitmap)
            return bitmap
        }
        if (!rendition.isSpine) return null
        val shelf = storedRendition(cacheKey, rendition.shelf) ?: return null
        return spineStrip(shelf).also { storeAndCacheRendition(cacheKey, rendition, it) }
    }

    private fun decodeStored(file: File): Bitmap? =
        if (file.exists()) runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() else null

    private fun storeRendition(id: String, bitmap: Bitmap) {
        runCatching {
            val file = paths.coverRenditionFile(id)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            // PNG keeps the e-ink dither pattern exact; JPEG would smear it back into blur.
            FileOutputStream(tmp).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun dropRenditions(cacheKey: String) {
        Rendition.entries.forEach { rendition ->
            val id = memKey(cacheKey, rendition)
            cacheFor(cacheKey, rendition).remove(id)
            if (rendition.isStored) paths.coverRenditionFile(id).delete()
        }
    }

    private suspend fun loadLocalCover(chapterId: String, rendition: Rendition): Bitmap? {
        val cacheKey = "c:$chapterId"
        storedRendition(cacheKey, rendition)?.let { return it }

        return keyLock(cacheKey).withLock {
            storedRendition(cacheKey, rendition)?.let { return@withLock it }

            val rawKey = memKey(cacheKey, Rendition.RAW)
            var rawBitmap = localMemoryCache.get(rawKey)?.takeIf { !it.isRecycled }
            if (rawBitmap == null) {
                val diskFile = paths.coverImageFile(diskKey(cacheKey))
                if (diskFile.exists()) {
                    rawBitmap = runCatching { decodeDownsampled(diskFile.readBytes()) }.getOrNull()?.let(::enhanceIfSmall)
                }
            }

            if (rawBitmap == null) {
                val chapter = chapterLookup(chapterId) ?: return@withLock null
                val extracted = extractLocalChapterCover(chapter) ?: return@withLock null
                persistJpeg(paths.coverImageFile(diskKey(cacheKey)), extracted)
                deleteLegacy(cacheKey)
                rawBitmap = enhanceIfSmall(extracted)
            }

            derive(cacheKey, rawBitmap, rendition)
        }
    }

    private suspend fun loadRemoteCover(
        serverItemId: String,
        library: ServerLibrary,
        rendition: Rendition,
        allowNetwork: Boolean = true
    ): Bitmap? {
        val cacheKey = "s:$serverItemId"
        // Stale-while-revalidate: a stored cover shows immediately; the server check runs behind it.
        storedRendition(cacheKey, rendition)?.let { stored ->
            if (allowNetwork && serverReachableProvider()) {
                revalidateInBackground(serverItemId, library)
            }
            return stored
        }

        return keyLock(cacheKey).withLock {
            storedRendition(cacheKey, rendition)?.let { stored ->
                if (allowNetwork && serverReachableProvider()) {
                    revalidateInBackground(serverItemId, library)
                }
                return@withLock stored
            }

            val rawKey = memKey(cacheKey, Rendition.RAW)
            val diskImg = paths.coverImageFile(diskKey(cacheKey))
            val diskMeta = paths.coverMetaFile(diskKey(cacheKey))

            // Read existing cached cover immediately for stale fallback or 304 revalidation
            val cachedMeta = runCatching {
                if (diskMeta.exists()) PaperJson.instance.decodeFromString<CoverCacheMeta>(diskMeta.readText())
                else null
            }.getOrNull()

            val memoryRaw: Bitmap? = remoteMemoryCache.get(rawKey)?.takeIf { !it.isRecycled }
            var rawBitmap: Bitmap? = memoryRaw
            if (rawBitmap == null && diskImg.exists()) {
                rawBitmap = runCatching { decodeDownsampled(diskImg.readBytes()) }.getOrNull()
            }
            // A pre-v2 low-res cover is only a stale fallback: it never sends an ETag, so the server
            // always returns the full-quality cover when reachable.
            val legacyImg = paths.coverImageFile(cacheKey)
            if (rawBitmap == null && legacyImg.exists()) {
                rawBitmap = runCatching { decodeDownsampled(legacyImg.readBytes()) }.getOrNull()
            }

            // Anything already on disk is used now and revalidated behind the scenes when reachable.
            val shouldFetch = rawBitmap == null
            if (!shouldFetch && allowNetwork && serverReachableProvider() &&
                (cachedMeta == null || isStale(cachedMeta) || !diskImg.exists())
            ) {
                revalidateInBackground(serverItemId, library)
            }

            if (shouldFetch && allowNetwork && serverReachableProvider()) {
                // Skip repeated network misses for items confirmed to have no cover on the server.
                if (cachedMeta != null && cachedMeta.notFound && !isStale(cachedMeta)) {
                    return@withLock null
                }
                try {
                    when (val result = serverClient.fetchCover(serverItemId, library, cachedMeta?.etag, cachedMeta?.lastModified)) {
                        is CoverFetchResult.Fresh -> {
                            val decoded = decodeDownsampled(result.bytes)
                            if (decoded != null) {
                                rawBitmap = decoded
                                // Keep the server's original encoding: re-compressing is what softened covers.
                                persistBytes(diskImg, result.bytes)
                                saveMeta(diskMeta, result.etag, result.lastModified, notFound = false)
                                deleteLegacy(cacheKey)
                            }
                        }
                        is CoverFetchResult.NotModified -> {
                            saveMeta(diskMeta, cachedMeta?.etag, cachedMeta?.lastModified, notFound = false)
                        }
                        is CoverFetchResult.NotFound -> {
                            // Fallback to authenticated page 0 (03-server-integration.md §7)
                            val page0Bytes = serverClient.fetchFallbackCoverPage0(serverItemId, library)
                            val decoded = page0Bytes?.let { decodeDownsampled(it) }
                            if (decoded != null) {
                                rawBitmap = decoded
                                persistBytes(diskImg, page0Bytes)
                                saveMeta(diskMeta, null, null, notFound = false)
                                deleteLegacy(cacheKey)
                            } else {
                                saveMeta(diskMeta, null, null, notFound = true)
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ServerException) {
                    if (e.affectsGlobalReachability) {
                        onServerError(e)
                    }
                    // Keep stale cached cover if available
                } catch (_: Exception) {
                    // Keep stale cached cover if available
                }
            }

            val decodedRaw = rawBitmap ?: return@withLock null
            // Only fresh decodes are enhanced; the memory-cached raw already was.
            val finalRaw = if (decodedRaw === memoryRaw) decodedRaw else enhanceIfSmall(decodedRaw)
            derive(cacheKey, finalRaw, rendition)
        }
    }

    private fun isStale(meta: CoverCacheMeta): Boolean =
        System.currentTimeMillis() - meta.updatedAtEpochMillis > REVALIDATE_AFTER_MS

    /**
     * Checks a stored remote cover against the server (ETag / Last-Modified) without blocking the
     * caller. A changed cover replaces the stored files and bumps [revision] so screens redraw.
     */
    private fun revalidateInBackground(serverItemId: String, library: ServerLibrary) {
        if (!serverReachableProvider()) return
        val cacheKey = "s:$serverItemId"
        val now = System.currentTimeMillis()
        // Covers are shown far more often than they change: check each one at most once per window.
        if (now - (lastChecked[cacheKey] ?: 0L) < REVALIDATE_AFTER_MS) return
        lastChecked[cacheKey] = now
        val diskImg = paths.coverImageFile(diskKey(cacheKey))
        val diskMeta = paths.coverMetaFile(diskKey(cacheKey))
        val meta = runCatching {
            if (diskMeta.exists()) PaperJson.instance.decodeFromString<CoverCacheMeta>(diskMeta.readText()) else null
        }.getOrNull()
        if (meta != null && diskImg.exists() && !isStale(meta)) return
        if (!revalidating.add(cacheKey)) return
        backgroundScope.launch {
            try {
                revalidationPermits.withPermit {
                    if (!serverReachableProvider()) return@withPermit
                    when (val result = serverClient.fetchCover(serverItemId, library, meta?.etag, meta?.lastModified)) {
                        is CoverFetchResult.Fresh -> {
                            val unchanged = diskImg.exists() && diskImg.readBytes().contentEquals(result.bytes)
                            if (!unchanged && decodeDownsampled(result.bytes) != null) {
                                persistBytes(diskImg, result.bytes)
                                deleteLegacy(cacheKey)
                                dropRenditions(cacheKey)
                                _revision.value++
                            }
                            saveMeta(diskMeta, result.etag, result.lastModified, notFound = false)
                        }
                        is CoverFetchResult.NotModified -> saveMeta(diskMeta, meta?.etag, meta?.lastModified, notFound = false)
                        // Keep the stored cover (it may be the page-0 fallback); just don't re-ask soon.
                        is CoverFetchResult.NotFound -> saveMeta(diskMeta, null, null, notFound = !diskImg.exists())
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ServerException) {
                if (e.affectsGlobalReachability) {
                    onServerError(e)
                }
                // Offline or server error: keep showing the stored cover.
            } catch (_: Exception) {
                // Offline or server error: keep showing the stored cover.
            } finally {
                revalidating.remove(cacheKey)
            }
        }
    }

    /**
     * Produces (and caches) [rendition] from [raw]. When deriving a spine rendition, its parent
     * shelf cover rendition is also persisted so pulling out the book renders instantly.
     */
    private fun derive(cacheKey: String, raw: Bitmap, rendition: Rendition): Bitmap {
        storedRendition(cacheKey, rendition)?.let { return it }
        val result = when (rendition) {
            Rendition.RAW -> raw
            Rendition.SHELF_EINK -> applyEinkTreatment(raw)
            Rendition.SHELF_COLOR -> shelfFullColor(raw)
            Rendition.SPINE_EINK -> {
                val shelf = storedRendition(cacheKey, Rendition.SHELF_EINK)
                    ?: applyEinkTreatment(raw).also { storeAndCacheRendition(cacheKey, Rendition.SHELF_EINK, it) }
                spineStrip(shelf)
            }
            Rendition.SPINE_COLOR -> {
                val shelf = storedRendition(cacheKey, Rendition.SHELF_COLOR)
                    ?: shelfFullColor(raw).also { storeAndCacheRendition(cacheKey, Rendition.SHELF_COLOR, it) }
                spineStrip(shelf)
            }
        }
        storeAndCacheRendition(cacheKey, rendition, result)
        return result
    }

    private fun storeAndCacheRendition(cacheKey: String, rendition: Rendition, bitmap: Bitmap) {
        val id = memKey(cacheKey, rendition)
        cacheFor(cacheKey, rendition).put(id, bitmap)
        if (rendition.isStored) storeRendition(id, bitmap)
    }

    private fun extractLocalChapterCover(chapter: ChapterModel): Bitmap? {
        return when (chapter.kind) {
            ChapterKind.TEXT -> null // Plain text has no cover (02 §5)
            ChapterKind.IMAGES -> {
                val first = bookStorage.resolveChapterFiles(chapter).firstOrNull { it.exists() } ?: return null
                runCatching { decodeDownsampled(first.readBytes()) }.getOrNull()
            }
            ChapterKind.CBZ -> {
                val file = bookStorage.resolvePrimaryFile(chapter) ?: return null
                if (!file.exists()) return null
                runCatching {
                    SafeZipArchive(file).use { archive ->
                        for (entryName in archive.imageEntryNames.take(5)) {
                            val bmp = decodeDownsampled(archive.readEntryBytes(entryName))
                            if (bmp != null) return@use bmp
                        }
                        null
                    }
                }.getOrNull()
            }
            ChapterKind.EPUB -> {
                val file = bookStorage.resolvePrimaryFile(chapter) ?: return null
                if (!file.exists()) return null
                val bytes = LocalEpubPackage.readCoverBytes(file) ?: return null
                runCatching { decodeDownsampled(bytes) }.getOrNull()
            }
            ChapterKind.PDF -> {
                val file = bookStorage.resolvePrimaryFile(chapter) ?: return null
                if (!file.exists()) return null
                runCatching {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            if (renderer.pageCount <= 0) return@use null
                            renderer.openPage(0).use { page ->
                                val scale = DETAIL_MAX_SIDE_PX.toFloat() / max(page.width, page.height).coerceAtLeast(1)
                                val w = (page.width * scale).roundToInt().coerceAtLeast(1)
                                val h = (page.height * scale).roundToInt().coerceAtLeast(1)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                Canvas(bmp).drawColor(android.graphics.Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                bmp
                            }
                        }
                    }
                }.getOrNull()
            }
        }
    }

    private fun persistJpeg(file: File, bitmap: Bitmap) {
        runCatching {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            persistBytes(file, out.toByteArray())
        }
    }

    private fun persistBytes(file: File, bytes: ByteArray) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            FileOutputStream(tmp).use { it.write(bytes) }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun deleteLegacy(cacheKey: String) {
        paths.coverImageFile(cacheKey).delete()
        paths.coverMetaFile(cacheKey).delete()
    }

    private fun saveMeta(file: File, etag: String?, lastModified: String?, notFound: Boolean = false) {
        runCatching {
            file.parentFile?.mkdirs()
            val meta = CoverCacheMeta(
                etag = etag,
                lastModified = lastModified,
                updatedAtEpochMillis = System.currentTimeMillis(),
                notFound = notFound
            )
            file.writeText(PaperJson.instance.encodeToString(meta))
        }
    }

    private fun diskKey(cacheKey: String): String = "$DISK_CACHE_VERSION|$cacheKey"

    private val renditionBaseIds = ConcurrentHashMap<String, String>()

    /** File-safe id of a rendition, also its memory-cache key: `<hash of source>.<rendition>`. */
    private fun memKey(base: String, rendition: Rendition): String {
        val hash = renditionBaseIds.getOrPut(base) { StoragePaths.sha256Hex("$RENDITION_VERSION|$base") }
        return "$hash.${rendition.suffix}"
    }
}
