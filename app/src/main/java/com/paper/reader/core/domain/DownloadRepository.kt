package com.paper.reader.core.domain

import androidx.room.withTransaction
import com.paper.reader.core.database.ChapterEntity
import com.paper.reader.core.database.PaperDatabase
import com.paper.reader.core.database.SeriesEntity
import com.paper.reader.core.database.toDomain
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.DownloadState
import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.network.ServerException
import com.paper.reader.core.settings.PreferencesStore
import com.paper.reader.core.storage.BookStorage
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.storage.StoragePaths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Manages resumable downloads, whole-percent progress updates, progress transfer between
 * ServerItem and Chapter, Follow/Download All, next-3 chapter prefetch, and download removal
 * (01 §9, 02 §5/§6, 03 §8/§10).
 */
class DownloadRepository(
    private val database: PaperDatabase,
    private val serverClient: MediaServerClient,
    private val preferencesStore: PreferencesStore,
    private val paths: StoragePaths,
    private val bookStorage: BookStorage,
    private val coverRepository: CoverRepository,
    private val scope: CoroutineScope,
    private val onServerError: (Throwable) -> Unit
) {
    private val chapterDao = database.chapterDao()
    private val seriesDao = database.seriesDao()
    private val serverItemDao = database.serverItemDao()

    private val _downloadStates = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, DownloadState>> = _downloadStates.asStateFlow()

    private val activeDownloads = ConcurrentHashMap<String, Job>()
    private val seriesQueueMutex = Mutex()

    /** Optional background scheduler (WorkManager foreground work) for "Download All" series queues. */
    var backgroundSeriesDownloader: ((seriesId: String) -> Unit)? = null

    /** Optional hook to cancel an in-flight WorkManager series download when deleting local copies. */
    var cancelBackgroundSeriesDownload: ((seriesId: String) -> Unit)? = null

    /** Optional network availability check so series downloads stop cleanly when connection is lost. */
    var networkAvailable: () -> Boolean = { true }

    data class SeriesDownloadProgress(
        val seriesName: String,
        val currentItemTitle: String,
        val completedCount: Int,
        val totalCount: Int,
        val currentItemPercent: Int
    )

    data class SeriesDownloadOutcome(
        val seriesName: String,
        val downloaded: Int,
        val total: Int,
        val failedCount: Int,
        val stoppedDueToConnection: Boolean
    )

    fun stateFor(serverItemId: String): DownloadState =
        _downloadStates.value[serverItemId] ?: DownloadState.Idle

    fun isDownloading(serverItemId: String): Boolean =
        _downloadStates.value[serverItemId] is DownloadState.Downloading

    fun enqueueDownload(item: ServerItemModel, onComplete: ((Result<ChapterModel>) -> Unit)? = null) {
        if (activeDownloads[item.id]?.isActive == true) return
        val job = scope.launch {
            val result = downloadItem(item)
            onComplete?.invoke(result)
        }
        activeDownloads[item.id] = job
        job.invokeOnCompletion { activeDownloads.remove(item.id, job) }
    }

    suspend fun downloadItem(
        item: ServerItemModel,
        onPercentChanged: ((Int) -> Unit)? = null
    ): Result<ChapterModel> = withContext(Dispatchers.IO) {
        val kind = item.mappedChapterKind
            ?: return@withContext Result.failure(
                IllegalArgumentException("Format ${item.format.uppercase()} is not supported for local download.")
            )

        // Prevent two concurrent downloads of the same item
        val currentState = _downloadStates.value[item.id]
        if (currentState is DownloadState.Downloading) {
            return@withContext Result.failure(IllegalStateException("Download already in progress."))
        }

        val storagePath = downloadPathFor(item)
        val destination = paths.libraryFile(storagePath)
        var lastPublishedPercent = -1

        updateDownloadState(item.id, DownloadState.Downloading(0f, 0))
        onPercentChanged?.invoke(0)
        return@withContext try {
            serverClient.downloadFileResumable(
                itemId = item.id,
                library = item.library,
                destination = destination,
                expectedSize = item.size
            ) { downloaded, total ->
                val fraction = if (total > 0L) {
                    (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                } else 0f
                val percent = (fraction * 100f).roundToInt().coerceIn(0, 100)
                // Publish download progress only when whole percentage increases (02 §6, 03 §8)
                if (percent > lastPublishedPercent) {
                    lastPublishedPercent = percent
                    updateDownloadState(item.id, DownloadState.Downloading(fraction, percent))
                    onPercentChanged?.invoke(percent)
                }
            }

            // Attach Chapter and carry over online streaming progress (03 §8)
            val savedChapter = attachDownloadedChapter(item, kind, storagePath)
            scope.launch {
                runCatching { coverRepository.loadSpine(CoverSource.LocalChapter(savedChapter.id)) }
            }
            clearDownloadState(item.id)
            Result.success(savedChapter)
        } catch (e: CancellationException) {
            clearDownloadState(item.id)
            throw e
        } catch (e: Exception) {
            onServerError(e)
            updateDownloadState(item.id, DownloadState.Failed(e.message ?: "Download failed"))
            Result.failure(e)
        }
    }

    /**
     * Where [item] downloads to: where it already is when re-downloading, else the server's path,
     * or that path with " (2)" when a book added from the phone already has that name in the
     * Paper folder (a download never overwrites someone else's file).
     */
    private suspend fun downloadPathFor(item: ServerItemModel): String {
        chapterDao.getByRemoteId(item.id)?.storagePath?.takeIf { it.isNotBlank() }?.let { return it }
        val wanted = item.localRelativeStoragePath
        val takenByOther = chapterDao.getByStoragePath(wanted).any { it.remoteId != item.id }
        if (!takenByOther) return wanted
        return paths.freeLibraryPath(wanted.substringBeforeLast('/', "").ifEmpty { null }, wanted.substringAfterLast('/'))
    }

    /**
     * Downloads all missing locally-supported items in a server series sequentially in reading order.
     * When [backgroundSeriesDownloader] is configured, runs via foreground WorkManager work so
     * downloads continue in the background while the connection to the server remains available.
     */
    fun launchDownloadAllForSeries(seriesId: String) {
        val bg = backgroundSeriesDownloader
        if (bg != null) {
            bg(seriesId)
        } else {
            scope.launch {
                downloadAllForSeries(seriesId)
            }
        }
    }

    suspend fun seriesTitleFor(seriesId: String): String {
        val items = serverItemDao.getNonDeletedBySeriesId(seriesId)
        return items.firstOrNull { !it.seriesName.isNullOrBlank() }?.seriesName?.trim()
            ?: seriesDao.getByRemoteId(seriesId)?.title?.takeIf { it.isNotBlank() }
            ?: items.firstOrNull()?.title?.takeIf { it.isNotBlank() }
            ?: "Series"
    }

    suspend fun downloadAllForSeries(
        seriesId: String,
        onProgress: ((SeriesDownloadProgress) -> Unit)? = null
    ): SeriesDownloadOutcome = seriesQueueMutex.withLock {
        val items = serverItemDao.getNonDeletedBySeriesId(seriesId)
            .map { it.toDomain() }
            .sortedWith(NaturalOrder.serverItemComparator)

        val seriesName = items.firstOrNull { !it.seriesName.isNullOrBlank() }?.seriesName?.trim()
            ?: seriesDao.getByRemoteId(seriesId)?.title?.takeIf { it.isNotBlank() }
            ?: items.firstOrNull()?.title?.takeIf { it.isNotBlank() }
            ?: "Series"

        val missing = items.filter { item ->
            if (!item.isLocallySupported) return@filter false
            val existing = chapterDao.getByRemoteId(item.id)?.toDomain()
            if (existing != null) {
                val file = bookStorage.resolvePrimaryFile(existing)
                if (file != null && file.exists() && (item.size <= 0L || file.length() == item.size)) {
                    return@filter false
                }
            }
            true
        }

        if (missing.isEmpty()) {
            return@withLock SeriesDownloadOutcome(
                seriesName = seriesName,
                downloaded = 0,
                total = 0,
                failedCount = 0,
                stoppedDueToConnection = false
            )
        }

        var downloadedCount = 0
        var failedCount = 0
        var stoppedDueToConnection = false

        for ((index, item) in missing.withIndex()) {
            if (!networkAvailable()) {
                stoppedDueToConnection = true
                break
            }
            val itemLabel = item.displayChapterLabel.ifBlank { item.title }
            val result = downloadItem(item) { percent ->
                onProgress?.invoke(
                    SeriesDownloadProgress(
                        seriesName = seriesName,
                        currentItemTitle = itemLabel,
                        completedCount = index,
                        totalCount = missing.size,
                        currentItemPercent = percent
                    )
                )
            }
            if (result.isSuccess) {
                downloadedCount++
            } else {
                val err = result.exceptionOrNull()
                if (err is ServerException && err.affectsGlobalReachability || err is java.io.IOException) {
                    stoppedDueToConnection = true
                    break // Stop queue if server became unreachable
                }
                failedCount++
            }
        }

        SeriesDownloadOutcome(
            seriesName = seriesName,
            downloaded = downloadedCount,
            total = missing.size,
            failedCount = failedCount,
            stoppedDueToConnection = stoppedDueToConnection
        )
    }

    suspend fun followSeries(seriesId: String) {
        preferencesStore.setSeriesFollowed(seriesId, true)
        launchDownloadAllForSeries(seriesId)
    }

    suspend fun unfollowSeries(seriesId: String) {
        preferencesStore.setSeriesFollowed(seriesId, false)
    }

    /**
     * While reading a downloaded server-series chapter, download the next 3 supported missing items
     * (03-server-integration.md §10).
     */
    fun prefetchNextThreeInSeries(currentChapter: ChapterModel) {
        val remoteId = currentChapter.remoteId ?: return
        scope.launch(Dispatchers.IO) {
            val currentItem = serverItemDao.getById(remoteId)?.toDomain() ?: return@launch
            val seriesId = currentItem.seriesId ?: return@launch
            val ordered = serverItemDao.getNonDeletedBySeriesId(seriesId)
                .map { it.toDomain() }
                .sortedWith(NaturalOrder.serverItemComparator)
            val idx = ordered.indexOfFirst { it.id == currentItem.id }
            if (idx < 0) return@launch

            var queued = 0
            for (nextIdx in (idx + 1) until ordered.size) {
                if (queued >= 3) break
                val candidate = ordered[nextIdx]
                if (!candidate.isLocallySupported) continue
                val existing = chapterDao.getByRemoteId(candidate.id)
                if (existing != null) continue
                queued++
                downloadItem(candidate)
            }
        }
    }

    /**
     * Removes a server download while preserving reading position by copying local progress
     * back to the ServerItem, removing the file and Chapter row, pruning an empty remote
     * series shell, and unfollowing the series to prevent immediate re-download (01 §9, 02 §5).
     */
    suspend fun removeDownload(chapterId: String) = withContext(Dispatchers.IO) {
        val chapter = chapterDao.getById(chapterId)?.toDomain() ?: return@withContext
        val remoteId = chapter.remoteId

        // 1. Cancel any active download and copy local progress back to ServerItem so online streaming
        //    resumes at the exact place
        if (remoteId != null) {
            activeDownloads.remove(remoteId)?.cancel()
            val serverItem = serverItemDao.getById(remoteId)
            if (serverItem != null) {
                val mergedPageCount = maxOf(chapter.pageCount, serverItem.streamPageCount)
                val mergedOpened = listOfNotNull(chapter.lastOpenedEpochMillis, serverItem.streamOpened).maxOrNull()
                serverItemDao.updateStreamProgress(
                    id = remoteId,
                    position = chapter.lastPosition,
                    pageCount = mergedPageCount,
                    opened = mergedOpened
                )
                // Unfollow series so sync doesn't immediately re-download
                if (!serverItem.seriesId.isNullOrBlank()) {
                    val followed = preferencesStore.getFollowedSeries()
                    if (serverItem.seriesId in followed) {
                        preferencesStore.setSeriesFollowed(serverItem.seriesId, false)
                    }
                }
            }
            clearDownloadState(remoteId)
        }

        // 2. Delete downloaded file, .part, EPUB cache, and cover cache
        bookStorage.deleteChapterFiles(chapter)
        coverRepository.invalidateChapter(chapterId)

        // 3. Delete Chapter row and prune empty remote local-series shell
        database.withTransaction {
            chapterDao.deleteById(chapterId)
            val seriesLocalId = chapter.seriesLocalId
            if (seriesLocalId != null) {
                val series = seriesDao.getById(seriesLocalId)
                if (series != null && series.remoteId != null) {
                    val remaining = chapterDao.getBySeriesLocalId(seriesLocalId)
                    if (remaining.isEmpty()) {
                        seriesDao.deleteById(seriesLocalId)
                    }
                }
            }
        }
    }

    /**
     * Removes every locally downloaded server chapter belonging to [remoteSeriesId] while preserving
     * reading progress on every [ServerItemEntity], cancelling active downloads for the series,
     * unfollowing the series so it does not auto-re-download, and pruning any empty remote shell.
     * Returns the number of local chapter copies deleted.
     */
    suspend fun removeDownloadsForSeries(remoteSeriesId: String): Int = withContext(Dispatchers.IO) {
        cancelBackgroundSeriesDownload?.invoke(remoteSeriesId)
        val followed = preferencesStore.getFollowedSeries()
        if (remoteSeriesId in followed) {
            preferencesStore.setSeriesFollowed(remoteSeriesId, false)
        }

        val serverItems = serverItemDao.getNonDeletedBySeriesId(remoteSeriesId)
        val byId = LinkedHashMap<String, ChapterModel>()
        for (item in serverItems) {
            activeDownloads.remove(item.id)?.cancel()
            clearDownloadState(item.id)
            chapterDao.getByRemoteId(item.id)?.toDomain()?.takeIf { it.isServerDownload }?.let { ch ->
                byId[ch.id] = ch
            }
        }
        val localShell = seriesDao.getByRemoteId(remoteSeriesId)
        if (localShell != null) {
            for (chEntity in chapterDao.getBySeriesLocalId(localShell.localId)) {
                val ch = chEntity.toDomain()
                if (ch.isServerDownload) {
                    byId[ch.id] = ch
                }
            }
        }

        for (ch in byId.values) {
            removeDownload(ch.id)
        }

        if (localShell != null) {
            database.withTransaction {
                if (chapterDao.getBySeriesLocalId(localShell.localId).isEmpty()) {
                    seriesDao.deleteById(localShell.localId)
                }
            }
        }
        byId.size
    }

    suspend fun removeAllDownloads() = withContext(Dispatchers.IO) {
        val downloaded = chapterDao.getDownloadedServerChapters().map { it.toDomain() }
        for (ch in downloaded) {
            removeDownload(ch.id)
        }
    }

    /**
     * Called by CatalogRepository after sync to re-download changed items whose local byte size
     * differs from server `size`, and to fetch missing supported items for followed series.
     */
    suspend fun syncDownloadsAfterCatalogUpdate() = withContext(Dispatchers.IO) {
        val allServerById = serverItemDao.getAllNonDeletedOnce()
            .map { it.toDomain() }
            .associateBy { it.id }

        val downloaded = chapterDao.getDownloadedServerChapters().map { it.toDomain() }

        for (chapter in downloaded) {
            val rid = chapter.remoteId ?: continue
            val item = allServerById[rid] ?: continue
            if (!item.isLocallySupported || item.size <= 0L) continue
            val file = bookStorage.resolvePrimaryFile(chapter) ?: continue
            if (file.exists() && file.length() != item.size) {
                // Remove stale file so resumable download starts cleanly for the updated file
                file.delete()
                File(file.parentFile, "${file.name}.part").delete()
                downloadItem(item)
            }
        }

        // 2. Download missing supported items in followed series
        val followed = preferencesStore.getFollowedSeries()
        for (seriesId in followed) {
            val seriesItems = allServerById.values.filter { it.seriesId == seriesId }
            if (seriesItems.isEmpty()) continue
            downloadAllForSeries(seriesId)
        }
    }

    internal suspend fun attachDownloadedChapter(
        item: ServerItemModel,
        kind: com.paper.reader.core.model.ChapterKind,
        storagePath: String
    ): ChapterModel {
        return database.withTransaction {
            val seriesLocalId = if (!item.seriesId.isNullOrBlank()) {
                val existingSeries = seriesDao.getByRemoteId(item.seriesId)
                if (existingSeries != null) {
                    val newTitle = item.seriesName?.takeIf { it.isNotBlank() } ?: existingSeries.title
                    if (newTitle != existingSeries.title) {
                        seriesDao.updateTitle(existingSeries.localId, newTitle)
                    }
                    existingSeries.localId
                } else {
                    val created = SeriesEntity(
                        localId = UUID.randomUUID().toString(),
                        title = item.seriesName?.takeIf { it.isNotBlank() } ?: item.title,
                        createdAt = System.currentTimeMillis(),
                        remoteId = item.seriesId
                    )
                    seriesDao.upsert(created)
                    created.localId
                }
            } else null

            val existingChapter = chapterDao.getByRemoteId(item.id)
            val latestServer = serverItemDao.getById(item.id)?.toDomain() ?: item
            val knownPageCount = maxOf(
                existingChapter?.pageCount ?: 0,
                latestServer.effectivePageCount
            )

            val entity = if (existingChapter != null) {
                // Keep whichever reading progress is fresher (existing local vs online stream)
                val useStream = latestServer.streamOpenedEpochMillis != null &&
                    (existingChapter.lastOpened == null || latestServer.streamOpenedEpochMillis > existingChapter.lastOpened)
                existingChapter.copy(
                    title = latestServer.title,
                    kind = kind.wireName,
                    mediaType = latestServer.kind.wireName,
                    storagePath = storagePath,
                    seriesLocalId = seriesLocalId,
                    pageCount = knownPageCount,
                    lastPosition = if (useStream) latestServer.streamPosition else existingChapter.lastPosition,
                    lastOpened = if (useStream) latestServer.streamOpenedEpochMillis else existingChapter.lastOpened
                )
            } else {
                // Creating fresh Chapter: carry streaming position/count/opened timestamp (03 §8)
                ChapterEntity(
                    id = UUID.randomUUID().toString(),
                    title = latestServer.title,
                    sortOrder = 0,
                    kind = kind.wireName,
                    fileNames = emptyList(),
                    lastPosition = latestServer.streamPosition,
                    pageCount = knownPageCount,
                    lastOpened = latestServer.streamOpenedEpochMillis,
                    addedAt = System.currentTimeMillis(),
                    mediaType = latestServer.kind.wireName,
                    remoteId = latestServer.id,
                    storagePath = storagePath,
                    seriesLocalId = seriesLocalId
                )
            }

            chapterDao.upsert(entity)
            if (seriesLocalId != null && !item.seriesId.isNullOrBlank()) {
                renumberRemoteSeriesChaptersLocked(seriesLocalId, item.seriesId)
            }
            entity.toDomain()
        }
    }

    internal suspend fun renumberRemoteSeriesChaptersLocked(seriesLocalId: String, remoteSeriesId: String) {
        val orderedIds = serverItemDao.getNonDeletedBySeriesId(remoteSeriesId)
            .map { it.toDomain() }
            .sortedWith(NaturalOrder.serverItemComparator)
            .mapIndexed { idx, item -> item.id to idx }
            .toMap()

        val chapters = chapterDao.getBySeriesLocalId(seriesLocalId)
        val sorted = chapters.sortedBy { orderedIds[it.remoteId] ?: Int.MAX_VALUE }
        sorted.forEachIndexed { idx, ch ->
            if (ch.sortOrder != idx) {
                chapterDao.updateSeriesAndOrder(ch.id, seriesLocalId, idx)
            }
        }
    }

    private fun updateDownloadState(serverItemId: String, state: DownloadState) {
        _downloadStates.update { current -> current + (serverItemId to state) }
    }

    private fun clearDownloadState(serverItemId: String) {
        _downloadStates.update { current -> current - serverItemId }
    }
}

/**
 * Returns every locally downloaded server chapter belonging to [remoteSeriesId], matching both
 * active server catalog items and any remote-mirrored local series shell.
 */
fun downloadedChaptersForRemoteSeries(
    remoteSeriesId: String,
    allChapters: List<ChapterModel>,
    allServerItems: List<ServerItemModel>,
    allSeries: List<SeriesModel> = emptyList()
): List<ChapterModel> {
    val itemIds = allServerItems
        .asSequence()
        .filter { !it.deleted && it.seriesId == remoteSeriesId }
        .map { it.id }
        .toHashSet()
    val localSeriesId = allSeries.firstOrNull { it.remoteId == remoteSeriesId }?.localId
    return allChapters.filter { ch ->
        ch.isServerDownload && (
            (ch.remoteId != null && ch.remoteId in itemIds) ||
                (localSeriesId != null && ch.seriesLocalId == localSeriesId)
            )
    }
}
