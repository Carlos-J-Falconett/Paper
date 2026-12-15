package com.paper.reader.core.storage

import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.MediaServerClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Bounded LRU disk cache for whole streamed EPUB and PDF book files (`cache/streamed-books/`).
 *
 * Caching the whole book locally eliminates network stalls when flipping pages or crossing
 * chapters quickly, while keeping permanent user downloads (`files/books/`) completely separate.
 */
class StreamedBookDiskCache(
    private val cacheDir: File,
    private val serverClient: MediaServerClient,
    private val maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES
) {
    companion object {
        const val DEFAULT_MAX_CACHE_BYTES = 350L * 1024L * 1024L
        /** Max single book file eligible for automatic whole-book streaming cache. */
        const val MAX_SINGLE_BOOK_BYTES = 150L * 1024L * 1024L
    }

    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<File?>>()
    private val pruneLock = Any()

    private fun fileFor(itemId: String, extension: String): File {
        val safeExt = extension.lowercase().filter { it.isLetterOrDigit() }.ifBlank { "bin" }
        val safeName = "${StoragePaths.sha256Hex(itemId)}.$safeExt"
        return File(cacheDir.apply { mkdirs() }, safeName)
    }

    /** Fast check for an already-cached whole book file; touches mtime for LRU ordering. */
    fun getCachedFile(itemId: String, extension: String, expectedSize: Long = 0L): File? {
        val f = fileFor(itemId, extension)
        if (!f.isFile) return null
        val len = f.length()
        if (len <= 0L) return null
        if (expectedSize > 0L && len != expectedSize) return null
        runCatching { f.setLastModified(System.currentTimeMillis()) }
        return f
    }

    /**
     * Returns the cached book file immediately if present, or downloads the whole book via
     * resumable HTTP into `cache/streamed-books/` (coalescing concurrent callers for the same item).
     */
    suspend fun getOrCacheBook(
        itemId: String,
        library: ServerLibrary,
        extension: String,
        expectedSize: Long = 0L,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): File? {
        if (expectedSize > MAX_SINGLE_BOOK_BYTES) return null
        getCachedFile(itemId, extension, expectedSize)?.let {
            val size = it.length()
            onProgress(size, size)
            return it
        }

        val key = "$itemId|$extension"
        val newDeferred = CompletableDeferred<File?>()
        val existing = inFlight.putIfAbsent(key, newDeferred)
        if (existing != null) {
            return try {
                existing.await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                getCachedFile(itemId, extension, expectedSize)
            }
        }

        val dest = fileFor(itemId, extension)
        return try {
            val cached = withContext(Dispatchers.IO) {
                getCachedFile(itemId, extension, expectedSize)?.let { return@withContext it }
                serverClient.downloadFileResumable(
                    itemId = itemId,
                    library = library,
                    destination = dest,
                    expectedSize = expectedSize,
                    onProgress = onProgress
                )
                if (dest.isFile && dest.length() > 0L) {
                    runCatching { dest.setLastModified(System.currentTimeMillis()) }
                    pruneIfNeeded(protectedFile = dest)
                    dest
                } else {
                    null
                }
            }
            newDeferred.complete(cached)
            cached
        } catch (e: CancellationException) {
            newDeferred.cancel(e)
            throw e
        } catch (e: Throwable) {
            newDeferred.complete(null)
            throw e
        } finally {
            inFlight.remove(key, newDeferred)
        }
    }

    private fun pruneIfNeeded(protectedFile: File) {
        synchronized(pruneLock) {
            val files = cacheDir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") }
                ?: return
            var total = files.sumOf { it.length() }
            if (total <= maxCacheBytes) return
            val ordered = files
                .filter { it.absolutePath != protectedFile.absolutePath }
                .sortedBy { it.lastModified() }
            for (victim in ordered) {
                if (total <= maxCacheBytes) break
                val size = victim.length()
                if (victim.delete()) {
                    total -= size
                }
            }
        }
    }
}
