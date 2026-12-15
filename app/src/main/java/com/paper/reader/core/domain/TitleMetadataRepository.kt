package com.paper.reader.core.domain

import com.paper.reader.core.database.TitleMetadataDao
import com.paper.reader.core.database.toDomain
import com.paper.reader.core.database.toEntity
import com.paper.reader.core.model.ContentCategory
import com.paper.reader.core.model.GenreCatalog
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.core.model.MetadataKeys
import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.PageLayout
import com.paper.reader.core.model.ReadMode
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.TitleMetadataModel
import com.paper.reader.core.network.ManifestResponseDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Stores each title's type, genres and reading direction (one row per series or standalone
 * title, keyed by [MetadataKeys]). Catalog syncs never touch these rows.
 */
class TitleMetadataRepository(
    private val dao: TitleMetadataDao,
    scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val writeLock = Mutex()
    private val probeAttempted = ConcurrentHashMap.newKeySet<String>()

    val metadataFlow: StateFlow<Map<String, TitleMetadataModel>> = dao.observeAll()
        .map { list -> list.map { it.toDomain() }.associateBy { it.key } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private suspend fun edit(key: String, transform: (TitleMetadataModel) -> TitleMetadataModel) {
        writeLock.withLock {
            val current = dao.getByKey(key)?.toDomain() ?: TitleMetadataModel(key = key)
            val updated = transform(current).copy(key = key, updatedAtEpochMillis = clock())
            dao.upsert(updated.toEntity())
        }
    }

    /**
     * Saves an edit from the tag editor. A `null` [category] or [genres] puts that field back on
     * automatic detection.
     */
    suspend fun saveUserMetadata(
        key: String,
        category: ContentCategory?,
        genres: List<String>?,
        directionOverride: MangaDirection?
    ) = edit(key) { current ->
        current.copy(
            category = category,
            categoryUserSet = category != null,
            genres = genres?.let(GenreCatalog::normalizeAll).orEmpty(),
            genresUserSet = genres != null,
            directionOverride = directionOverride
        )
    }

    /** Reader quick switch: `null` goes back to the type's default direction. */
    suspend fun setDirectionOverride(key: String, direction: MangaDirection?) = edit(key) {
        it.copy(directionOverride = direction)
    }

    /**
     * Records what was learned about a title while reading or probing (a long strip, an EPUB's
     * chapter count). Never overrides the user's own choice, which is kept separately.
     */
    suspend fun recordAutoCategory(key: String, category: ContentCategory) {
        if (metadataFlow.value[key]?.autoCategory == category) return
        edit(key) { it.copy(autoCategory = category) }
    }

    /**
     * Records a comic's page layout seen in the reader. A single short or odd chapter must not flip
     * a whole series, so a paged result only counts for chapters of [MIN_PAGES_FOR_PAGED]+ pages and
     * never replaces a strip; a strip is unambiguous and always counts.
     */
    suspend fun recordLayout(key: String, layout: PageLayout, pageCount: Int) {
        if (shouldRecordLayout(metadataFlow.value[key]?.layout, layout, pageCount)) {
            edit(key) { it.copy(layout = layout) }
        }
    }

    /**
     * Looks at the page shapes of one chapter per comic series that hasn't been checked yet, before
     * it is ever opened. A long strip makes the series a manhwa (or manhua, when its name says so)
     * read top to bottom; printed pages are read sideways whatever the series is tagged.
     * Needs the server to report page sizes in the manifest; series without sizes are skipped.
     */
    suspend fun probeComicLayouts(
        serverItems: List<ServerItemModel>,
        fetchManifest: suspend (ServerItemModel) -> ManifestResponseDto,
        /**
         * Whether a chapter's pages are slices of one long strip ([PageContinuity]), from a few of
         * its pages; null when it can't tell. Asked only when page shapes say "pages".
         */
        checkSlices: suspend (ServerItemModel, pageCount: Int) -> Boolean? = { _, _ -> null }
    ) {
        val stored = metadataFlow.value
        val bySeries = serverItems
            .filter { it.isMangaLike && !it.deleted && it.seriesId != null && it.readMode == ReadMode.PAGES }
            .groupBy { it.seriesId!! }
        for ((seriesId, items) in bySeries) {
            val key = MetadataKeys.remoteSeries(seriesId)
            val existing = stored[key]
            val upToDate = existing?.layout != null && existing.updatedAtEpochMillis >= PROBE_RULES_UPDATED_AT
            if (upToDate || key in probeAttempted) continue
            val sorted = items.sortedWith(NaturalOrder.serverItemComparator)
            // A chapter from the middle: first chapters are often a cover page or a prologue.
            val sample = sorted[sorted.size / 2]
            val manifest = try {
                fetchManifest(sample)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            probeAttempted.add(key)
            if (manifest == null) continue
            val ratios = manifest.pages.orEmpty()
                .filter { (it.width ?: 0.0) > 0.0 && (it.height ?: 0.0) > 0.0 }
                .map { it.aspectRatio }
            if (ratios.size < 2) continue
            val shapes = PageLayout.classify(ratios, ratios.size) ?: continue
            val sliced = shapes == PageLayout.PAGED && try {
                checkSlices(sample, ratios.size) == true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            // A strip the reader already found stays a strip.
            val layout = if (sliced || existing?.layout == PageLayout.STRIP) PageLayout.STRIP else shapes
            val title = sorted.firstNotNullOfOrNull { it.seriesName?.takeIf(String::isNotBlank) } ?: sample.title
            val guess = MediaClassifier.classify(MediaClassifier.forRemoteSeries(title, sorted)).category
            val learned = when {
                layout == PageLayout.PAGED -> guess
                guess == ContentCategory.MANHUA -> ContentCategory.MANHUA
                else -> ContentCategory.MANHWA
            }
            edit(key) { it.copy(autoCategory = learned, layout = layout) }
        }
    }

    companion object {
        /** Bump when the probe rules change so series checked under older rules are checked again. */
        const val PROBE_RULES_UPDATED_AT = 1796256462000L // 2026-12-03T00:07:42Z

        /** Shorter chapters (notices, covers, extras) don't decide a series' layout on their own. */
        const val MIN_PAGES_FOR_PAGED = 8

        fun shouldRecordLayout(current: PageLayout?, seen: PageLayout, pageCount: Int): Boolean = when {
            current == seen -> false
            seen == PageLayout.STRIP -> true
            current == null -> pageCount >= MIN_PAGES_FOR_PAGED
            else -> false
        }
    }
}
