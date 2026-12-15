package com.paper.reader.core.domain

import android.net.Uri
import androidx.room.withTransaction
import com.paper.reader.core.database.PaperDatabase
import com.paper.reader.core.database.SeriesEntity
import com.paper.reader.core.database.toDomain
import com.paper.reader.core.database.toEntity
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.covers.SpineArtNames
import com.paper.reader.core.storage.BookStorage
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.storage.ImportProgress
import com.paper.reader.core.storage.ImportResult
import com.paper.reader.core.storage.LocalImportPlanner
import com.paper.reader.core.storage.StoragePaths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Local library, imports, and series management repository (01 §3, 02 §5).
 */
class LibraryRepository(
    private val database: PaperDatabase,
    private val bookStorage: BookStorage,
    private val coverRepository: CoverRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** Called when a book's series changed, so its file can follow into the series folder. */
    private val onFolderLayoutChanged: () -> Unit = {}
) {
    private val seriesDao = database.seriesDao()
    private val chapterDao = database.chapterDao()
    private val serverItemDao = database.serverItemDao()

    val seriesFlow: StateFlow<List<SeriesModel>> = seriesDao.observeAll()
        .map { list -> list.map { it.toDomain() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val chaptersFlow: StateFlow<List<ChapterModel>> = chapterDao.observeAll()
        .map { list -> list.map { it.toDomain() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val serverItemsFlow: StateFlow<List<ServerItemModel>> = serverItemDao.observeNonDeleted()
        .map { list -> list.map { it.toDomain() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val flaggedServerItemsFlow: StateFlow<List<ServerItemModel>> = serverItemDao.observeFlagged()
        .map { list -> list.map { it.toDomain() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    suspend fun getChapter(chapterId: String): ChapterModel? =
        chapterDao.getById(chapterId)?.toDomain()

    suspend fun getServerItem(serverItemId: String): ServerItemModel? =
        serverItemDao.getById(serverItemId)?.toDomain()

    suspend fun getSeries(localId: String): SeriesModel? =
        seriesDao.getById(localId)?.toDomain()

    suspend fun createLocalSeries(title: String): SeriesModel {
        val cleaned = title.trim().ifBlank { "Untitled Series" }
        val series = SeriesModel(
            localId = UUID.randomUUID().toString(),
            title = cleaned,
            createdAtEpochMillis = System.currentTimeMillis(),
            remoteId = null
        )
        seriesDao.upsert(series.toEntity())
        return series
    }

    suspend fun renameSeries(localId: String, newTitle: String) {
        val cleaned = newTitle.trim()
        if (cleaned.isNotEmpty()) {
            seriesDao.updateTitle(localId, cleaned)
            onFolderLayoutChanged()
        }
    }

    private val _importProgress = MutableStateFlow<ImportProgress?>(null)

    /** Files copied so far while an import runs; null when idle. */
    val importProgress: StateFlow<ImportProgress?> = _importProgress.asStateFlow()

    /**
     * Adds picked files to the library on this device. With no [targetSeriesLocalId], files that
     * belong together (`Berserk v01`, `Berserk v02`…) become a series.
     */
    suspend fun importFiles(uris: List<Uri>, targetSeriesLocalId: String? = null): ImportResult {
        if (targetSeriesLocalId == null) {
            return importSelection(bookStorage.describeUris(uris))
        }
        val described = bookStorage.describeUris(uris)
        val (spines, books) = described.sources.partition { SpineArtNames.targetOf(it.name) != null }
        val startingOrder = chapterDao.getBySeriesLocalId(targetSeriesLocalId).size
        val seriesTitle = seriesDao.getById(targetSeriesLocalId)?.title
        val result = if (books.isEmpty() && spines.isNotEmpty()) {
            ImportResult.Success(emptyList())
        } else {
            bookStorage.importUris(books.map { it.uri }, targetSeriesLocalId, startingOrder, seriesTitle)
        }
        if (result is ImportResult.Success) {
            if (result.chapters.isNotEmpty()) {
                database.withTransaction {
                    chapterDao.upsertAll(result.chapters.map { it.toEntity() })
                    renumberSeriesLocked(targetSeriesLocalId)
                }
            }
            val imported = result.chapters.map { ImportedChapter(it, it.fileNames.firstOrNull() ?: it.title, emptyList(), targetSeriesLocalId) }
            applySpineArt(imported, spines, targetSeriesLocalId)
            warmCovers(result.chapters)
        }
        return result
    }

    /** A chapter just imported, with the picked file it came from (for matching spine art). */
    private data class ImportedChapter(
        val chapter: ChapterModel,
        val sourceName: String,
        val folder: List<String>,
        val seriesId: String?
    )

    /**
     * Spine art that came with an import:
     * - `spine.jpg` next to the files: the series those files became, or the single book there
     *   (inside a folder of page images: that chapter);
     * - `<Book> spine.jpg` / `<Book>.spine.png`: the book (or series) of that name;
     * - a `spine.*` image stored inside a CBZ or EPUB: that book, and its series when the series
     *   has none yet (a manga series shows one spine for all its volumes).
     */
    private suspend fun applySpineArt(
        imported: List<ImportedChapter>,
        spines: List<BookStorage.ImportSource>,
        targetSeriesId: String? = null
    ) {
        val seriesTitles = imported.mapNotNull { it.seriesId }.distinct()
            .associateWith { seriesDao.getById(it)?.title.orEmpty() }
        fun one(list: List<ImportedChapter>): String? {
            val series = list.map { it.seriesId }.distinct()
            return when {
                list.isEmpty() -> null
                series.size == 1 && series[0] != null -> "ml:${series[0]}"
                list.size == 1 -> "c:${list[0].chapter.id}"
                else -> null
            }
        }
        for (spine in spines) {
            val target = SpineArtNames.targetOf(spine.name) ?: continue
            val key = if (target.isEmpty()) {
                targetSeriesId?.let { "ml:$it" }
                    ?: imported.firstOrNull { it.chapter.kind == ChapterKind.IMAGES && it.folder == spine.folder }
                        ?.let { "c:${it.chapter.id}" }
                    ?: one(imported.filter {
                        (it.chapter.kind != ChapterKind.IMAGES && it.folder == spine.folder) ||
                            (it.chapter.kind == ChapterKind.IMAGES && it.folder.dropLast(1) == spine.folder)
                    })
                    ?: one(imported)
            } else {
                imported.firstOrNull {
                    it.sourceName.substringBeforeLast('.').equals(target, ignoreCase = true) ||
                        it.chapter.title.equals(target, ignoreCase = true)
                }?.let { "c:${it.chapter.id}" }
                    ?: seriesTitles.entries.firstOrNull { it.value.equals(target, ignoreCase = true) }?.let { "ml:${it.key}" }
            } ?: continue
            runCatching { coverRepository.setSpineArt(key, bookStorage.readBytes(spine.uri)) }
        }
        // Spine images stored inside the books themselves.
        val bySeries = LinkedHashMap<String, ByteArray>()
        for (imp in imported.sortedBy { it.chapter.sortOrder }) {
            val kind = imp.chapter.kind
            if (kind != ChapterKind.CBZ && kind != ChapterKind.EPUB) continue
            val file = bookStorage.resolvePrimaryFile(imp.chapter) ?: continue
            val bytes = SpineArtNames.readEmbedded(file) ?: continue
            val own = "c:${imp.chapter.id}"
            if (!coverRepository.hasSpineArt(own)) coverRepository.setSpineArt(own, bytes)
            imp.seriesId?.let { bySeries.putIfAbsent(it, bytes) }
        }
        bySeries.forEach { (seriesId, bytes) ->
            if (!coverRepository.hasSpineArt("ml:$seriesId")) coverRepository.setSpineArt("ml:$seriesId", bytes)
        }
    }

    /** Adds everything in a picked folder; each sub-folder of chapters becomes a series. */
    suspend fun importFolder(treeUri: Uri): ImportResult {
        _importProgress.value = ImportProgress(0, 0)
        return try {
            importSelection(bookStorage.listTree(treeUri))
        } finally {
            _importProgress.value = null
        }
    }

    private suspend fun importSelection(picked: BookStorage.ImportSelection): ImportResult = withContext(Dispatchers.IO) {
        // Spine art images ride along with the books; they are not books (or comic pages) themselves.
        val (spines, bookSources) = picked.sources.partition { SpineArtNames.targetOf(it.name) != null }
        val selection = picked.copy(sources = bookSources)
        val imported = mutableListOf<ImportedChapter>()
        fun record(ch: ChapterModel, planned: com.paper.reader.core.storage.PlannedChapter, seriesId: String?) {
            val src = planned.files.firstOrNull()?.let { selection.sources.getOrNull(it) }
            imported.add(ImportedChapter(ch, src?.name ?: ch.title, src?.folder.orEmpty(), seriesId))
        }
        val plan = LocalImportPlanner.plan(selection.candidates(), selection.rootName)
        if (plan.chapterCount == 0) {
            val reason = plan.skipped.take(3).joinToString("\n")
            return@withContext ImportResult.Failure(reason.ifBlank { "No books, comics or images found." })
        }
        val errors = plan.skipped.toMutableList()
        val created = mutableListOf<ChapterModel>()
        val seriesTitles = mutableListOf<String>()
        val now = System.currentTimeMillis()
        var copied = 0
        _importProgress.value = ImportProgress(0, plan.fileCount)
        val onFile = { _importProgress.value = ImportProgress(++copied, plan.fileCount) }
        try {
            for (planned in plan.series) {
                // Adding more chapters of a series already on the shelf continues that series.
                val existing = seriesDao.getAllOnce().firstOrNull { it.remoteId == null && it.title.equals(planned.title, ignoreCase = true) }
                val series = existing?.toDomain() ?: createLocalSeries(planned.title)
                var order = chapterDao.getBySeriesLocalId(series.localId).size
                val chapters = planned.chapters.mapNotNull { ch ->
                    runCatching { bookStorage.copyPlanned(ch, selection.sources, series.localId, order, now, series.title, onFile) }
                        .onSuccess { order++; record(it, ch, series.localId) }
                        .onFailure { errors.add("${ch.title}: ${it.message ?: "import failed"}") }
                        .getOrNull()
                }
                if (chapters.isNotEmpty()) {
                    database.withTransaction {
                        chapterDao.upsertAll(chapters.map { it.toEntity() })
                        renumberSeriesLocked(series.localId)
                    }
                    created.addAll(chapters)
                    seriesTitles.add(series.title)
                } else if (existing == null) {
                    seriesDao.deleteById(series.localId)
                }
            }
            val books = plan.standalone.mapNotNull { ch ->
                runCatching { bookStorage.copyPlanned(ch, selection.sources, null, 0, now, onFileCopied = onFile) }
                    .onSuccess { record(it, ch, null) }
                    .onFailure { errors.add("${ch.title}: ${it.message ?: "import failed"}") }
                    .getOrNull()
            }
            if (books.isNotEmpty()) chapterDao.upsertAll(books.map { it.toEntity() })
            created.addAll(books)
        } finally {
            _importProgress.value = null
        }
        if (created.isEmpty()) {
            return@withContext ImportResult.Failure(errors.take(3).joinToString("\n").ifBlank { "Nothing could be imported." })
        }
        runCatching { applySpineArt(imported, spines) }
        warmCovers(created)
        ImportResult.Success(created, seriesTitles, errors)
    }

    /**
     * Adds a file made on this device (a converted EPUB) as a new local chapter. The file is moved
     * into the library, next to its source's series folder. When [source] is in a local series,
     * the new chapter goes into that series too.
     */
    suspend fun addGeneratedChapter(
        file: File,
        title: String,
        kind: ChapterKind,
        source: ChapterModel?
    ): ChapterModel = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val sourceSeries = source?.seriesLocalId?.let { seriesDao.getById(it) }
        val paths = bookStorage.paths
        val storagePath = paths.freeLibraryPath(
            sourceSeries?.title?.let { StoragePaths.safeName(it) },
            "${StoragePaths.safeName(title)}.${kind.wireName}"
        )
        val dest = StoragePaths.resolveWithin(paths.libraryDir, storagePath)
        val name = dest.name
        try {
            dest.parentFile?.mkdirs()
            if (!file.renameTo(dest)) {
                file.copyTo(dest, overwrite = true)
                file.delete()
            }
            // Server series are mirrored from the catalog; a converted copy stays out of them.
            val seriesId = sourceSeries?.localId?.takeIf { sourceSeries.remoteId == null }
            val chapter = ChapterModel(
                id = id,
                title = title,
                sortOrder = seriesId?.let { chapterDao.getBySeriesLocalId(it).size } ?: 0,
                kind = kind,
                fileNames = listOf(name),
                storagePath = storagePath,
                lastPosition = 0,
                pageCount = bookStorage.probePageCount(kind, dest),
                lastOpenedEpochMillis = null,
                addedAtEpochMillis = System.currentTimeMillis(),
                mediaType = MediaType.BOOK,
                seriesLocalId = seriesId
            )
            database.withTransaction {
                chapterDao.upsertAll(listOf(chapter.toEntity()))
                if (seriesId != null) renumberSeriesLocked(seriesId)
            }
            warmCovers(listOf(chapter))
            chapter
        } catch (e: Exception) {
            dest.delete()
            throw e
        }
    }

    private fun warmCovers(chapters: List<ChapterModel>) {
        scope.launch {
            chapters.forEach { ch -> runCatching { coverRepository.loadSpine(CoverSource.LocalChapter(ch.id)) } }
        }
    }

    suspend fun renameChapter(chapterId: String, newTitle: String) {
        val cleaned = newTitle.trim()
        if (cleaned.isNotEmpty()) {
            chapterDao.updateTitle(chapterId, cleaned)
        }
    }

    /**
     * Moves a local standalone book (or chapter from another local series) into a target local series,
     * renumbering contiguously after the move (01 §3.2).
     */
    suspend fun moveChapterToSeries(chapterId: String, targetSeriesLocalId: String) {
        database.withTransaction {
            val chapter = chapterDao.getById(chapterId) ?: return@withTransaction
            val targetSeries = seriesDao.getById(targetSeriesLocalId) ?: return@withTransaction
            if (targetSeries.remoteId != null) return@withTransaction // Remote series order is server-defined
            val oldSeriesId = chapter.seriesLocalId
            val existingCount = chapterDao.getBySeriesLocalId(targetSeriesLocalId).size
            chapterDao.updateSeriesAndOrder(chapterId, targetSeriesLocalId, existingCount)
            if (oldSeriesId != null && oldSeriesId != targetSeriesLocalId) {
                renumberSeriesLocked(oldSeriesId)
            }
            renumberSeriesLocked(targetSeriesLocalId)
        }
        onFolderLayoutChanged()
    }

    /**
     * Detaches a chapter from its series WITHOUT deleting the chapter or its files (01 §3.2, 02 §2.1).
     */
    suspend fun removeChapterFromSeries(chapterId: String) {
        database.withTransaction {
            val chapter = chapterDao.getById(chapterId) ?: return@withTransaction
            val oldSeriesId = chapter.seriesLocalId ?: return@withTransaction
            chapterDao.updateSeriesAndOrder(chapterId, null, 0)
            renumberSeriesLocked(oldSeriesId)
        }
        onFolderLayoutChanged()
    }

    /**
     * Reorders chapters inside a local series contiguously `0..n-1`.
     * Refuses to reorder remote server series because server metadata defines order (01 §3.2).
     */
    suspend fun reorderSeriesChapters(seriesLocalId: String, orderedChapterIds: List<String>) {
        database.withTransaction {
            val series = seriesDao.getById(seriesLocalId) ?: return@withTransaction
            if (series.remoteId != null) return@withTransaction
            val existing = chapterDao.getBySeriesLocalId(seriesLocalId).associateBy { it.id }
            var order = 0
            for (id in orderedChapterIds) {
                if (existing.containsKey(id)) {
                    chapterDao.updateSeriesAndOrder(id, seriesLocalId, order++)
                }
            }
            // Append any remaining chapters not in the list just in case
            for (ch in existing.values.sortedBy { it.sortOrder }) {
                if (ch.id !in orderedChapterIds) {
                    chapterDao.updateSeriesAndOrder(ch.id, seriesLocalId, order++)
                }
            }
        }
    }

    suspend fun deleteLocalChapter(chapterId: String) {
        val chapter = chapterDao.getById(chapterId)?.toDomain() ?: return
        bookStorage.deleteChapterFiles(chapter)
        coverRepository.invalidateChapter(chapterId)
        if (chapter.remoteId == null) coverRepository.removeSpineArt("c:$chapterId")
        database.withTransaction {
            chapterDao.deleteById(chapterId)
            chapter.seriesLocalId?.let { renumberSeriesLocked(it) }
        }
    }

    suspend fun deleteLocalSeriesWithChapters(seriesLocalId: String) {
        val chapters = chapterDao.getBySeriesLocalId(seriesLocalId).map { it.toDomain() }
        for (ch in chapters) {
            bookStorage.deleteChapterFiles(ch)
            coverRepository.invalidateChapter(ch.id)
            if (ch.remoteId == null) coverRepository.removeSpineArt("c:${ch.id}")
        }
        coverRepository.removeSpineArt("ml:$seriesLocalId")
        seriesDao.deleteById(seriesLocalId)
    }

    private suspend fun renumberSeriesLocked(seriesLocalId: String) {
        val chapters = chapterDao.getBySeriesLocalId(seriesLocalId)
            .sortedWith(compareBy<com.paper.reader.core.database.ChapterEntity> { it.sortOrder }.thenBy { it.addedAt })
        chapters.forEachIndexed { idx, ch ->
            if (ch.sortOrder != idx) {
                chapterDao.updateSeriesAndOrder(ch.id, seriesLocalId, idx)
            }
        }
    }
}
