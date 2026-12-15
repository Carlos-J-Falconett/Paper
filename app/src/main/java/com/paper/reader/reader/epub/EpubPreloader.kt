package com.paper.reader.reader.epub

import com.paper.reader.core.storage.EpubPackageMetadata
import com.paper.reader.core.storage.LocalEpubArchive
import com.paper.reader.core.storage.LocalEpubPackage
import com.paper.reader.core.ui.PaperColors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** A book opened ahead of the reader, with the chapters around the reading position parsed. */
internal class PreloadedEpub(
    val file: File,
    val archive: LocalEpubArchive,
    val metadata: EpubPackageMetadata,
    val memoryCache: EpubMemoryCache
)

/**
 * Opens a book while it is still on the shelf (pulled out, before it is tapped), so the reader
 * starts laying out pages the moment it appears instead of unzipping and parsing first.
 * Holds one book; the reader takes it over, including closing its archive.
 */
object EpubPreloader {
    private var held: PreloadedEpub? = null
    // The file being opened right now, and a signal for when it's done.
    private var loading: Pair<File, CompletableDeferred<Unit>>? = null

    /** Opens [file] and parses the chapters around [startSpine]. */
    suspend fun preload(file: File, startSpine: Int) = withContext(Dispatchers.IO) {
        val done = CompletableDeferred<Unit>()
        synchronized(this@EpubPreloader) {
            if (held?.file == file || loading?.first == file) return@withContext
            held?.archive?.close()
            held = null
            loading = file to done
        }
        try {
            open(file, startSpine)
        } finally {
            synchronized(this@EpubPreloader) { if (loading?.second === done) loading = null }
            done.complete(Unit)
        }
    }

    private suspend fun open(file: File, startSpine: Int) = withContext(Dispatchers.IO) {
        val archive = LocalEpubArchive(file)
        val metadata = try {
            LocalEpubPackage.inspect(archive)
        } catch (e: Throwable) {
            archive.close()
            throw e
        }
        if (metadata.spine.isEmpty()) {
            archive.close()
            return@withContext
        }
        val preloaded = PreloadedEpub(file, archive, metadata, EpubMemoryCache(archive))
        synchronized(this@EpubPreloader) {
            held?.archive?.close()
            held = preloaded
        }
        val linkColor = PaperColors.palette.accentTeal
        val start = startSpine.coerceIn(0, metadata.spine.lastIndex)
        // Just the chapter the reader opens on and the next: enough to show the first pages.
        for (index in listOf(start, start + 1)) {
            if (index !in metadata.spine.indices) continue
            ensureActive()
            preloaded.memoryCache.getOrParseChapter(index, metadata.spine[index].href, linkColor)
        }
    }

    /** The preloaded [file], handed over to the caller, or null. */
    internal fun take(file: File): PreloadedEpub? = synchronized(this) {
        held?.takeIf { it.file == file }?.also { held = null }
    }

    /**
     * Like [take], but when [file] is still being opened, waits for it (up to [timeoutMs]) rather
     * than opening the book a second time alongside it.
     */
    internal suspend fun awaitTake(file: File, timeoutMs: Long = 4_000L): PreloadedEpub? {
        val pending = synchronized(this) { loading?.takeIf { it.first == file }?.second }
        if (pending != null) withTimeoutOrNull(timeoutMs) { pending.await() }
        return take(file)
    }
}
