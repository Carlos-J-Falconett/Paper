package com.paper.reader.core.covers

import android.graphics.Bitmap
import com.paper.reader.core.domain.ShelfBook
import com.paper.reader.core.domain.ShelfDomainBuilder
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ShelfFilter
import com.paper.reader.core.model.TitleMetadataModel
import com.paper.reader.core.sources.TitleNumbers
import com.paper.reader.core.storage.CoverRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.IOException

/** A chapter or volume of a series, with the numbers used to find its volume cover. */
data class ChapterCoverRef(val key: String, val volume: String?, val chapter: String?)

sealed interface OnlineCoverTarget {
    /** Cover key the found image is stored under; null for a lone comic that only has [ChapterCoverRef]s. */
    val key: String?
    val title: String
    val category: ContentCategory

    data class Book(
        override val key: String,
        override val title: String,
        val author: String?,
        override val category: ContentCategory
    ) : OnlineCoverTarget

    data class Series(
        override val key: String?,
        override val title: String,
        override val category: ContentCategory,
        val chapters: List<ChapterCoverRef>,
        /** A standalone comic file: with no volume cover it takes the series cover. */
        val chaptersFallBackToSeries: Boolean = false
    ) : OnlineCoverTarget

    /** Every key this target can write. */
    val allKeys: List<String>
        get() = listOfNotNull(key) + ((this as? Series)?.chapters?.map { it.key }.orEmpty())
}

object OnlineCoverTargets {
    /** One target per shelf title, built from the same grouping the shelf shows. */
    fun build(
        localSeries: List<SeriesModel>,
        localChapters: List<ChapterModel>,
        serverItems: List<ServerItemModel>,
        titleMetadata: Map<String, TitleMetadataModel>
    ): List<OnlineCoverTarget> {
        val groups = ShelfDomainBuilder.buildGroups(
            localSeries = localSeries,
            localChapters = localChapters,
            serverItems = serverItems,
            filter = ShelfFilter.ALL,
            serverReachable = true,
            titleMetadata = titleMetadata
        )
        val itemsBySeries = serverItems.filter { !it.deleted && it.seriesId != null }.groupBy { it.seriesId!! }
        val chaptersBySeries = localChapters.filter { it.seriesLocalId != null }.groupBy { it.seriesLocalId!! }
        val chaptersById = localChapters.associateBy { it.id }
        fun chapterKey(ch: ChapterModel) = ch.remoteId?.let { "s:$it" } ?: "c:${ch.id}"

        val out = mutableListOf<OnlineCoverTarget>()
        groups.flatMap { it.books }.forEach { book ->
            val category = book.metadata?.category
                ?: if (book.isManga) ContentCategory.MANGA else ContentCategory.BOOK
            when {
                book.id.startsWith("ms:") -> {
                    val seriesId = book.id.removePrefix("ms:")
                    val refs = itemsBySeries[seriesId].orEmpty().map { item ->
                        val isVolume = item.numberType.equals("volume", ignoreCase = true)
                        ChapterCoverRef(
                            key = "s:${item.id}",
                            volume = CoverQueries.numberKey(item.volume ?: item.number?.takeIf { isVolume }),
                            chapter = CoverQueries.numberKey(item.number?.takeIf { !isVolume })
                        )
                    }
                    out.add(OnlineCoverTarget.Series(book.id, book.title, category, refs))
                }
                book.id.startsWith("ml:") -> {
                    val localId = book.id.removePrefix("ml:")
                    val refs = chaptersBySeries[localId].orEmpty().map { ch -> localRef(chapterKey(ch), ch.title) }
                    out.add(OnlineCoverTarget.Series(book.id, book.title, category, refs))
                }
                book.isManga -> {
                    // A lone comic file, e.g. "Akira v01.cbz": search by its series name.
                    val chapter = book.localChapterId?.let(chaptersById::get)
                    val key = chapter?.let(::chapterKey) ?: book.serverItemId?.let { "s:$it" } ?: return@forEach
                    val stem = CoverQueries.seriesStem(book.title).ifBlank { book.title }
                    out.add(
                        OnlineCoverTarget.Series(
                            key = null,
                            title = stem,
                            category = category,
                            chapters = listOf(localRef(key, book.title)),
                            chaptersFallBackToSeries = true
                        )
                    )
                }
                else -> {
                    val key = book.serverItemId?.let { "s:$it" } ?: book.localChapterId?.let { "c:$it" } ?: return@forEach
                    out.add(OnlineCoverTarget.Book(key, book.title, book.author, category))
                }
            }
        }
        return out.distinctBy { it.key ?: it.allKeys.joinToString() }
    }

    /** The online-cover key the shelf shows for [book]. */
    fun keyFor(book: ShelfBook): String? = when {
        book.id.startsWith("ms:") || book.id.startsWith("ml:") -> book.id
        else -> book.serverItemId?.let { "s:$it" } ?: book.localChapterId?.let { "c:$it" }
    }

    fun targetFor(book: ShelfBook, targets: List<OnlineCoverTarget>): OnlineCoverTarget? {
        val key = keyFor(book) ?: return null
        return targets.firstOrNull { key in it.allKeys }
    }

    private fun localRef(key: String, title: String): ChapterCoverRef {
        val numbers = TitleNumbers.parse(title)
        return ChapterCoverRef(
            key = key,
            volume = CoverQueries.numberKey(numbers.volume),
            chapter = CoverQueries.numberKey(numbers.number)
        )
    }
}

data class OnlineCoverState(
    val isRunning: Boolean = false,
    val checked: Int = 0,
    val total: Int = 0,
    val foundCount: Int = 0,
    val currentTitle: String? = null
)

/**
 * Looks up covers for titles that don't have an online cover yet and stores what it finds.
 * Runs one title at a time; the providers are free public services.
 */
class OnlineCoverService(
    private val store: OnlineCoverStore,
    private val lookup: OnlineCoverLookup,
    private val coverRepository: CoverRepository,
    private val scope: CoroutineScope,
    private val networkAvailable: () -> Boolean
) {
    companion object {
        /** A title with no match is asked again after this long, in case the catalogs added it. */
        const val RETRY_MISSING_AFTER_MS = 14L * 24 * 60 * 60_000L
        private const val MAX_SIDE_PX = 1400
        private const val JPEG_QUALITY = 90
    }

    private val _state = MutableStateFlow(OnlineCoverState(foundCount = 0))
    val state: StateFlow<OnlineCoverState> = _state.asStateFlow()

    /** How a pass ended; the background worker retries the last two later. */
    enum class PassResult { DONE, OFFLINE, BUSY }

    init {
        scope.launch { _state.value = _state.value.copy(foundCount = store.foundCount()) }
    }

    /**
     * Looks up every title in [targets] that still needs a cover; [force] re-asks titles that
     * had no match (never declined ones). Already-found titles are skipped. Progress is saved as
     * it goes, so a pass that is stopped part way picks up where it left off.
     */
    suspend fun runPass(targets: List<OnlineCoverTarget>, force: Boolean = false): PassResult {
        val pending = targets.filter { needsLookup(it, force) }
        if (pending.isEmpty()) {
            _state.value = OnlineCoverState(foundCount = store.foundCount())
            return PassResult.DONE
        }
        _state.value = OnlineCoverState(isRunning = true, total = pending.size, foundCount = store.foundCount())
        var result = PassResult.DONE
        try {
            for ((index, target) in pending.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (!networkAvailable()) return PassResult.OFFLINE
                _state.value = _state.value.copy(checked = index, currentTitle = target.title)
                try {
                    process(target)
                } catch (_: CoverLookupBusyException) {
                    // Left unrecorded, so the next pass asks again.
                    result = PassResult.BUSY
                } catch (_: IOException) {
                    // Offline or the connection dropped: stop; the pass resumes when the network returns.
                    return PassResult.OFFLINE
                }
                if (index % 10 == 9) store.flush()
            }
        } finally {
            store.flush()
            _state.value = OnlineCoverState(
                checked = _state.value.total,
                total = _state.value.total,
                foundCount = store.foundCount()
            )
        }
        return result
    }

    /** Whether [targets] has titles a pass would look up. */
    fun hasPending(targets: List<OnlineCoverTarget>, force: Boolean = false): Boolean =
        targets.any { needsLookup(it, force) }

    /** Searches again for one title, even if its cover was declined before. */
    suspend fun refreshOne(target: OnlineCoverTarget): Boolean {
        target.allKeys.forEach { key ->
            if (store.entry(key)?.status == OnlineCoverEntry.STATUS_DECLINED) store.remove(key)
        }
        val found = try {
            process(target)
        } catch (_: IOException) {
            false
        }
        store.flush()
        _state.value = _state.value.copy(foundCount = store.foundCount())
        return found
    }

    /** Goes back to the server's or file's own cover and stops looking online for it. */
    fun useOriginal(keys: List<String>) {
        val now = System.currentTimeMillis()
        keys.forEach { key ->
            val old = store.entry(key)
            store.put(key, OnlineCoverEntry(OnlineCoverEntry.STATUS_DECLINED, checkedAtEpochMillis = now))
            old?.fileKey?.let(coverRepository::onlineCoverChanged)
        }
        store.flush()
        coverRepository.onlineCoversChanged()
        _state.value = _state.value.copy(foundCount = store.foundCount())
    }

    fun hasOnlineCover(keys: List<String>): Boolean = keys.any { store.fileKeyFor(it) != null }

    private fun needsLookup(target: OnlineCoverTarget, force: Boolean): Boolean =
        target.allKeys.any { key ->
            val entry = store.entry(key) ?: return@any true
            when (entry.status) {
                OnlineCoverEntry.STATUS_DECLINED -> false
                OnlineCoverEntry.STATUS_MISSING ->
                    force || System.currentTimeMillis() - entry.checkedAtEpochMillis > RETRY_MISSING_AFTER_MS
                else -> entry.fileKey?.let(store::hasImage) != true
            }
        }

    /** Network problems propagate as [IOException]; anything else (a bad image) counts as not found. */
    private suspend fun process(target: OnlineCoverTarget): Boolean = try {
        when (target) {
            is OnlineCoverTarget.Book -> processBook(target)
            is OnlineCoverTarget.Series -> processSeries(target)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        throw e
    } catch (_: Exception) {
        false
    }

    private suspend fun processBook(target: OnlineCoverTarget.Book): Boolean {
        if (store.entry(target.key)?.status == OnlineCoverEntry.STATUS_DECLINED) return false
        val found = lookup.findBook(target.title, target.author, target.category)
        val saved = found != null && saveImage(target.key, found.imageUrl)
        record(target.key, if (saved) found else null, target.key)
        if (saved) coverRepository.onlineCoversChanged()
        return saved
    }

    private suspend fun processSeries(target: OnlineCoverTarget.Series): Boolean {
        val open = target.chapters.filter { store.entry(it.key)?.status != OnlineCoverEntry.STATUS_DECLINED }
        val wantVolumes = open.isNotEmpty()
        val covers = lookup.findSeries(target.title, target.category, wantVolumes)
        val seriesFileKey = target.key ?: "series:${target.category.wireName}:${CoverTitleMatcher.normalize(target.title)}"
        val seriesSaved = covers != null && (store.hasImage(seriesFileKey) || saveImage(seriesFileKey, covers.series.imageUrl))
        if (target.key != null && store.entry(target.key)?.status != OnlineCoverEntry.STATUS_DECLINED) {
            record(target.key, if (seriesSaved) covers?.series else null, seriesFileKey)
        }

        val savedVolumes = mutableMapOf<String, Boolean>()
        for (ref in open) {
            val volume = ref.volume ?: ref.chapter?.let { covers?.chapterVolumes?.get(it) }
            val volumeUrl = volume?.let { covers?.volumeImageUrls?.get(it) }
            val volumeKey = "$seriesFileKey#v$volume"
            val volumeSaved = volumeUrl != null && savedVolumes.getOrPut(volume) {
                store.hasImage(volumeKey) || saveImage(volumeKey, volumeUrl)
            }
            when {
                volumeSaved -> record(ref.key, covers?.series, volumeKey)
                target.chaptersFallBackToSeries && seriesSaved -> record(ref.key, covers?.series, seriesFileKey)
                // Chapters with no volume cover keep their own first page.
                else -> record(ref.key, null, null)
            }
        }
        if (seriesSaved || savedVolumes.values.any { it }) coverRepository.onlineCoversChanged()
        return seriesSaved
    }

    private fun record(key: String, found: FoundCover?, fileKey: String?) {
        val previous = store.entry(key)?.fileKey
        store.put(
            key,
            OnlineCoverEntry(
                status = if (found != null && fileKey != null) OnlineCoverEntry.STATUS_FOUND else OnlineCoverEntry.STATUS_MISSING,
                fileKey = fileKey.takeIf { found != null },
                provider = found?.provider?.wireName,
                matchedTitle = found?.matchedTitle,
                checkedAtEpochMillis = System.currentTimeMillis()
            )
        )
        if (previous != null && previous != fileKey) coverRepository.onlineCoverChanged(previous)
    }

    /** Downloads, shrinks to at most [MAX_SIDE_PX] and stores the image as JPEG. */
    private suspend fun saveImage(fileKey: String, url: String): Boolean {
        val bytes = lookup.download(url) ?: return false
        val bitmap = CoverRepository.decodeDownsampled(bytes, MAX_SIDE_PX) ?: return false
        // Placeholder art ("no cover") from some catalogs is tiny; skip it.
        if (bitmap.width < 80 || bitmap.height < 100) return false
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        bitmap.recycle()
        store.saveImage(fileKey, out.toByteArray())
        coverRepository.onlineCoverChanged(fileKey)
        return true
    }
}
