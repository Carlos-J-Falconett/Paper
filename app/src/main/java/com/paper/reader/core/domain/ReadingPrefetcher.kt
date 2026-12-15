package com.paper.reader.core.domain

import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.network.ManifestResponseDto
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.storage.BookStorage
import com.paper.reader.core.storage.StreamedBookDiskCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Gets the chapter a pulled-out book will open ready before it is tapped: the first streamed
 * pages from the reading position go into the disk cache, streamed files are downloaded, and books are
 * opened and parsed ([preloadBook]). One title at a time; a newly pulled-out book replaces the
 * previous one's unfinished work.
 */
class ReadingPrefetcher(
    private val serverClient: MediaServerClient,
    private val streamedBookCache: StreamedBookDiskCache,
    private val bookStorage: BookStorage,
    private val networkAvailable: () -> Boolean,
    private val scope: CoroutineScope,
    /** Opens an EPUB file and parses the chapters around a chapter index, for the reader to take over. */
    private val preloadBook: suspend (file: File, startChapter: Int) -> Unit
) {
    private companion object {
        /** Two workers leave the server free for the page the reader asks for first. */
        const val PAGE_WORKERS = 2
        /** Pages from the reading position cached before opening; the reader caches the rest. */
        const val HEAD_START_PAGES = 8
        const val MAX_MANIFESTS = 24
    }

    private var job: Job? = null
    private var jobKey: String? = null
    private val pagesJobs = ConcurrentHashMap<String, Job>()
    private val manifests = object : LinkedHashMap<String, ManifestResponseDto>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ManifestResponseDto>?) =
            size > MAX_MANIFESTS
    }

    /** A page list fetched ahead for [itemId], so the reader can skip its own request. */
    fun manifest(itemId: String): ManifestResponseDto? = synchronized(manifests) { manifests[itemId] }

    /**
     * The reader has opened [itemId] and caches its own pages from here: stop the head start so
     * it doesn't compete with the pages the reader needs first. Whole-file downloads go on; the
     * reader shares them.
     */
    fun readerOpened(itemId: String) {
        pagesJobs.remove(itemId)?.cancel()
    }

    /**
     * Starts preparing [target]. [chapter]/[item] are its local chapter and server item when
     * known; [screenWidthPx] must match the reader's width so cached pages are reused.
     */
    @Synchronized
    fun prefetch(target: OpenTarget, chapter: ChapterModel?, item: ServerItemModel?, screenWidthPx: Int) {
        val key = when (target) {
            is OpenTarget.LocalChapter -> "c:${target.chapterId}"
            is OpenTarget.StreamPages -> "s:${target.serverItemId}"
            is OpenTarget.StreamEpub -> "s:${target.serverItemId}"
            else -> return
        }
        if (key == jobKey && job?.isActive == true) return
        job?.cancel()
        jobKey = key
        job = scope.launch {
            try {
                when (target) {
                    is OpenTarget.LocalChapter -> if (chapter?.kind == ChapterKind.EPUB) {
                        bookStorage.resolvePrimaryFile(chapter)?.takeIf { it.isFile }?.let { file ->
                            preloadBook(file, chapter.lastPosition)
                        }
                    }
                    is OpenTarget.StreamEpub -> if (item != null && networkAvailable()) {
                        streamedBookCache.getOrCacheBook(item.id, item.library, "epub", item.size)
                            ?.let { file -> preloadBook(file, item.streamPosition) }
                    }
                    is OpenTarget.StreamPages -> if (item != null && networkAvailable()) {
                        prefetchPages(item, screenWidthPx)
                    }
                    else -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best effort: the reader loads whatever isn't ready yet.
            }
        }
    }

    private suspend fun prefetchPages(item: ServerItemModel, screenWidthPx: Int) {
        val manifest = manifest(item.id) ?: serverClient.fetchManifest(item.id, item.library).also { m ->
            synchronized(manifests) { manifests[item.id] = m }
        }
        val format = item.format.lowercase()
        // Whole files are cached as one download, which the reader then reads locally.
        if (format == "pdf" || format == "cbz" || format == "zip") {
            streamedBookCache.getOrCacheBook(item.id, item.library, if (format == "pdf") "pdf" else "cbz", item.size)
            return
        }
        val pageCount = manifest.resolvedPageCount
        if (pageCount <= 0 || screenWidthPx <= 0) return
        val start = item.streamPosition.coerceIn(0, pageCount - 1)
        // The pages the reader shows first; the reader's own caching takes the rest.
        val order = (start until minOf(pageCount, start + HEAD_START_PAGES)) + listOfNotNull((start - 1).takeIf { it >= 0 })
        val cursor = AtomicInteger(0)
        val warm = scope.launch {
            coroutineScope {
                repeat(minOf(PAGE_WORKERS, order.size)) {
                    launch {
                        while (true) {
                            val slot = cursor.getAndIncrement()
                            if (slot >= order.size) break
                            runCatching {
                                serverClient.fetchStreamedPage(item.id, order[slot], screenWidthPx, item.library)
                            }
                        }
                    }
                }
            }
        }
        pagesJobs[item.id] = warm
        try {
            warm.join()
        } finally {
            // Cancelled with this prefetch (another book was pulled out): stop the page downloads too.
            if (warm.isActive) warm.cancel()
            pagesJobs.remove(item.id, warm)
        }
    }
}
