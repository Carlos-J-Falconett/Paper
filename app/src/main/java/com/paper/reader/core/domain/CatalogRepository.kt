package com.paper.reader.core.domain

import androidx.room.withTransaction
import com.paper.reader.core.database.PaperDatabase
import com.paper.reader.core.database.SeriesEntity
import com.paper.reader.core.database.ServerItemEntity
import com.paper.reader.core.database.toDomain
import com.paper.reader.core.model.NOT_CONNECTED_TO_SERVER_MESSAGE
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.FeedItemDto
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.network.ServerException
import com.paper.reader.core.settings.PreferencesStore
import com.paper.reader.core.settings.TokenStore
import com.paper.reader.core.storage.BookStorage
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.storage.StoragePaths
import com.paper.reader.core.sources.ExternalIds
import com.paper.reader.core.sources.ExternalSourceManager
import com.paper.reader.core.sources.SourceAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed interface FlagSyncOutcome {
    data object SyncedToServer : FlagSyncOutcome
    data class SavedLocallyPendingSync(val message: String) : FlagSyncOutcome
}

/**
 * Coordinates per-library change-feed catalog sync, transaction-before-cursor durability,
 * shared chapter flagging sync, reachability tracking, rename resolution, and post-sync
 * download maintenance.
 */
class CatalogRepository(
    private val database: PaperDatabase,
    private val serverClient: MediaServerClient,
    private val preferencesStore: PreferencesStore,
    private val tokenStore: TokenStore,
    private val paths: StoragePaths,
    private val bookStorage: BookStorage,
    private val coverRepository: CoverRepository? = null,
    private val networkAvailabilityProvider: () -> Boolean = { true },
    private val sources: ExternalSourceManager? = null,
    scope: CoroutineScope? = null,
    private val downloadRepositoryProvider: () -> DownloadRepository
) {
    private val serverItemDao = database.serverItemDao()
    private val sourceRefDao = database.sourceItemRefDao()
    private val chapterDao = database.chapterDao()
    private val seriesDao = database.seriesDao()

    private val syncMutex = Mutex()

    @Volatile
    private var lastSuccessfulContactMs: Long = 0L

    /** Whether Paper's own media server answered last. */
    private val _serverReachable = MutableStateFlow(networkAvailabilityProvider() && hasPaperServer())

    /**
     * Whether any server can be streamed from right now: Paper's own media server (when configured)
     * or at least one added server (Komga, Plex…) that hasn't failed its last contact.
     */
    val serverReachable: StateFlow<Boolean> = if (sources != null && scope != null) {
        combine(_serverReachable, tokenStore.publicTokenFlow, sources.statuses, sources.accounts) { paper, token, statuses, accounts ->
            (paper && token.isNotBlank()) || (sources.anyReachable(statuses, accounts) && networkAvailabilityProvider())
        }.stateIn(scope, SharingStarted.Eagerly, _serverReachable.value)
    } else {
        _serverReachable.asStateFlow()
    }

    private fun hasPaperServer(): Boolean = tokenStore.getPublicToken().isNotBlank()

    @Volatile
    private var lastExternalSyncMs: Long = 0L

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _isUserRefreshing = MutableStateFlow(false)
    val isUserRefreshing: StateFlow<Boolean> = _isUserRefreshing.asStateFlow()

    private val _lastSyncError = MutableStateFlow<String?>(null)
    val lastSyncError: StateFlow<String?> = _lastSyncError.asStateFlow()

    fun hasActiveNetwork(): Boolean = networkAvailabilityProvider()

    fun reportServerError(error: Throwable) {
        if (error is CancellationException) return
        if (error is ServerException.SourceUnavailable) {
            sources?.markUnreachable(error.accountId, error.message)
            return
        }
        if (error is ServerException && error.affectsGlobalReachability) {
            _serverReachable.value = false
            _lastSyncError.value = error.message
        }
    }

    fun markOffline(message: String? = NOT_CONNECTED_TO_SERVER_MESSAGE) {
        _serverReachable.value = false
        if (!networkAvailabilityProvider()) sources?.markAllUnreachable(message ?: NOT_CONNECTED_TO_SERVER_MESSAGE)
        if (!message.isNullOrBlank()) {
            _lastSyncError.value = message
        }
    }

    fun markReachable() {
        lastSuccessfulContactMs = System.currentTimeMillis()
        _serverReachable.value = true
        _lastSyncError.value = null
    }

    /**
     * Returning to foreground checks server reachability in BOTH directions:
     * - If offline or network returned, probes health and triggers a quiet background sync.
     * - If previously reachable and the cooldown has elapsed, verifies the server is still up
     *   so shutting down the PC or leaving home updates the UI quickly.
     */
    suspend fun recheckReachabilityOnForeground() = withContext(Dispatchers.IO) {
        if (!networkAvailabilityProvider()) {
            if (hasPaperServer() || sources?.hasAccounts() == true) markOffline()
            return@withContext
        }
        if (_isSyncing.value) return@withContext
        val sourcesRecovered = sources?.recheckUnreachable() == true
        if (tokenStore.getPublicToken().isBlank()) {
            _serverReachable.value = false
            if (sourcesRecovered) syncCatalog(userInitiated = false)
            return@withContext
        }

        val wasReachable = _serverReachable.value
        val now = System.currentTimeMillis()
        if (wasReachable && now - lastSuccessfulContactMs < FOREGROUND_RECHECK_COOLDOWN_MS) {
            return@withContext
        }

        try {
            val ok = serverClient.checkHealthQuick()
            if (ok) {
                markReachable()
                if (!wasReachable) {
                    syncCatalog(userInitiated = false)
                }
            } else {
                markOffline()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ServerException) {
            if (e.affectsGlobalReachability) {
                reportServerError(e)
            }
        } catch (_: Exception) {
            markOffline()
        }
    }

    /**
     * User-initiated reconnect attempt from offline banners or "Not Connected to Server" prompts.
     */
    suspend fun retryConnection(): Boolean = withContext(Dispatchers.IO) {
        if (!networkAvailabilityProvider()) {
            markOffline()
            return@withContext false
        }
        val sourcesRecovered = sources?.recheckUnreachable() == true
        if (tokenStore.getPublicToken().isBlank()) {
            if (sourcesRecovered) syncCatalog(userInitiated = false)
            return@withContext sourcesRecovered || serverReachable.value
        }
        try {
            val ok = serverClient.checkHealthQuick()
            if (ok) {
                markReachable()
                syncCatalog(userInitiated = false)
                true
            } else {
                markOffline()
                false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ServerException) {
            reportServerError(e)
            false
        } catch (_: Exception) {
            markOffline()
            false
        }
    }

    /**
     * Flags a server chapter/item as wrong/broken.
     * Saves immediately in Room (offline-first) and pushes to `POST /api/items/{id}/flag`.
     */
    suspend fun flagItem(
        itemId: String,
        reason: String,
        note: String? = null
    ): FlagSyncOutcome = withContext(Dispatchers.IO) {
        val combined = listOfNotNull(
            reason.trim().takeIf { it.isNotEmpty() },
            note?.trim()?.takeIf { it.isNotEmpty() }
        ).joinToString(" — ").ifBlank { "Chapter issue" }
        val now = System.currentTimeMillis()

        serverItemDao.updateFlagState(
            id = itemId,
            flagged = true,
            reason = combined,
            flaggedAt = now,
            pendingSync = true
        )

        if (ExternalIds.isExternal(itemId)) {
            serverItemDao.markFlagSynced(itemId)
            return@withContext FlagSyncOutcome.SavedLocallyPendingSync("Flagged on this device. This server doesn't share flags.")
        }
        if (tokenStore.getPublicToken().isBlank()) {
            return@withContext FlagSyncOutcome.SavedLocallyPendingSync("Flagged locally (server token not set).")
        }

        try {
            serverClient.submitItemFlag(itemId, reason = reason, note = note)
            serverItemDao.markFlagSynced(itemId)
            FlagSyncOutcome.SyncedToServer
        } catch (e: CancellationException) {
            throw e
        } catch (e: ServerException.NotFound) {
            FlagSyncOutcome.SavedLocallyPendingSync("Flagged locally — server /flag endpoint not available yet; will sync once enabled.")
        } catch (e: ServerException.HttpStatus) {
            if (e.statusCode == 405) {
                FlagSyncOutcome.SavedLocallyPendingSync("Flagged locally — server /flag endpoint not available yet; will sync once enabled.")
            } else {
                FlagSyncOutcome.SavedLocallyPendingSync("Flagged locally (will retry sync): ${e.message}")
            }
        } catch (e: Exception) {
            reportServerError(e)
            FlagSyncOutcome.SavedLocallyPendingSync("Flagged locally — will send to server when back online.")
        }
    }

    /**
     * Clears a flag locally and calls `DELETE /api/items/{id}/flag`.
     */
    suspend fun clearItemFlag(itemId: String): FlagSyncOutcome = withContext(Dispatchers.IO) {
        serverItemDao.updateFlagState(
            id = itemId,
            flagged = false,
            reason = null,
            flaggedAt = null,
            pendingSync = true
        )

        if (tokenStore.getPublicToken().isBlank() || ExternalIds.isExternal(itemId)) {
            serverItemDao.markFlagSynced(itemId)
            return@withContext FlagSyncOutcome.SyncedToServer
        }

        try {
            serverClient.clearItemFlag(itemId)
            serverItemDao.markFlagSynced(itemId)
            FlagSyncOutcome.SyncedToServer
        } catch (e: CancellationException) {
            throw e
        } catch (e: ServerException.NotFound) {
            serverItemDao.markFlagSynced(itemId)
            FlagSyncOutcome.SyncedToServer
        } catch (e: Exception) {
            reportServerError(e)
            FlagSyncOutcome.SavedLocallyPendingSync("Cleared locally — will sync to server when online.")
        }
    }

    /**
     * Pushes queued local flag changes (`flag_pending_sync = true`) and pulls shared flags
     * from optional `GET /api/flags` so all devices stay in sync.
     */
    suspend fun syncPendingAndSharedFlags(): Int = withContext(Dispatchers.IO) {
        if (tokenStore.getPublicToken().isBlank()) return@withContext 0
        var pushed = 0
        val pending = serverItemDao.getPendingFlagSync().filterNot { ExternalIds.isExternal(it.id) }
        for (entity in pending) {
            try {
                if (entity.flagged) {
                    serverClient.submitItemFlag(entity.id, reason = entity.flagReason, note = null)
                } else {
                    serverClient.clearItemFlag(entity.id)
                }
                serverItemDao.markFlagSynced(entity.id)
                pushed++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep pending for next sync attempt
            }
        }

        // Pull shared flags from GET /api/flags if the server implements it
        val remoteFlags = runCatching { serverClient.fetchAllServerFlags() }.getOrNull()
        if (remoteFlags != null) {
            val remoteById = remoteFlags
                .filter { it.resolvedItemId.isNotBlank() }
                .associateBy { it.resolvedItemId }

            database.withTransaction {
                val allItems = serverItemDao.getAllNonDeletedOnce()
                for (item in allItems) {
                    if (item.flagPendingSync) continue // Don't clobber unpushed local action
                    if (ExternalIds.isExternal(item.id)) continue // Added servers keep flags on this device
                    val remote = remoteById[item.id]
                    if (remote != null) {
                        val remoteMillis = remote.flaggedAt?.let { if (it < 10_000_000_000L) it * 1000L else it }
                        if (!item.flagged || item.flagReason != remote.combinedReason) {
                            serverItemDao.updateFlagState(
                                id = item.id,
                                flagged = true,
                                reason = remote.combinedReason ?: item.flagReason ?: "Flagged on server",
                                flaggedAt = remoteMillis ?: item.flaggedAt ?: System.currentTimeMillis(),
                                pendingSync = false
                            )
                        }
                    } else if (item.flagged) {
                        // Cleared on server by admin after replacing chapter!
                        serverItemDao.updateFlagState(
                            id = item.id,
                            flagged = false,
                            reason = null,
                            flaggedAt = null,
                            pendingSync = false
                        )
                    }
                }
            }
        }
        pushed
    }

    /**
     * Runs incremental change-feed sync for Books and Manga libraries.
     * Prevents duplicate concurrent refreshes.
     *
     * @param userInitiated true when the user explicitly pulled to refresh or tapped Sync,
     * so background launch syncs don't show a pull-to-refresh spinner over the cached shelf.
     */
    suspend fun syncCatalog(
        runPostSyncDownloads: Boolean = true,
        userInitiated: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!syncMutex.tryLock()) {
            return@withContext Result.success(Unit)
        }
        _isSyncing.value = true
        if (userInitiated) {
            _isUserRefreshing.value = true
        }
        try {
            preferencesStore.ensureCatalogSchemaVersion()

            val hasPublicToken = tokenStore.getPublicToken().isNotBlank()
            var syncSucceeded = false
            var syncFailure: Throwable? = null

            if (hasPublicToken) {
                if (!networkAvailabilityProvider()) {
                    val offlineError = ServerException.Unreachable(NOT_CONNECTED_TO_SERVER_MESSAGE)
                    syncFailure = offlineError
                    markOffline()
                } else {
                    try {
                        syncLibrary(ServerLibrary.BOOKS)
                        syncLibrary(ServerLibrary.MANGA)
                        syncPendingAndSharedFlags()
                        syncSucceeded = true
                        markReachable()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        syncFailure = e
                        reportServerError(e)
                        if (e !is ServerException || !e.affectsGlobalReachability) {
                            _lastSyncError.value = e.message ?: "Sync failed"
                        }
                    }
                }
            } else if (serverItemDao.getAllNonDeletedOnce().isNotEmpty()) {
                _serverReachable.value = false
            }

            val external = syncExternalSources(force = userInitiated)
            if (!hasPublicToken && external.attempted > 0 && external.succeeded == 0) {
                syncFailure = external.firstError
            }
            if (external.succeeded > 0) syncSucceeded = true

            if (syncSucceeded) {
                applyRenamesAndMetadataUpdates()
                if (runPostSyncDownloads) {
                    downloadRepositoryProvider().syncDownloadsAfterCatalogUpdate()
                }
                coverRepository?.let { covers ->
                    val allActive = serverItemDao.getAllNonDeletedOnce().map { it.toDomain() }
                    val allChapters = chapterDao.getAllOnce().map { it.toDomain() }
                    covers.launchPrecacheCatalogCovers(allActive, allChapters)
                }
            }

            if (syncFailure != null) Result.failure(syncFailure) else Result.success(Unit)
        } finally {
            _isSyncing.value = false
            _isUserRefreshing.value = false
            syncMutex.unlock()
        }
    }

    data class ExternalSyncResult(val attempted: Int, val succeeded: Int, val firstError: Throwable?)

    /**
     * Re-reads every added server's catalog. Each server is a full snapshot: new titles appear,
     * changed ones update (keeping reading progress), and titles gone from the server are hidden.
     * Background syncs skip servers read in the last [EXTERNAL_SYNC_MIN_INTERVAL_MS].
     */
    suspend fun syncExternalSources(force: Boolean = true, onlyAccountId: String? = null): ExternalSyncResult {
        val manager = sources ?: return ExternalSyncResult(0, 0, null)
        val accounts = manager.currentAccounts().filter { it.enabled && (onlyAccountId == null || it.id == onlyAccountId) }
        if (accounts.isEmpty()) return ExternalSyncResult(0, 0, null)
        if (!networkAvailabilityProvider()) {
            manager.markAllUnreachable(NOT_CONNECTED_TO_SERVER_MESSAGE)
            return ExternalSyncResult(accounts.size, 0, ServerException.Unreachable(NOT_CONNECTED_TO_SERVER_MESSAGE))
        }
        val now = System.currentTimeMillis()
        if (!force && onlyAccountId == null && now - lastExternalSyncMs < EXTERNAL_SYNC_MIN_INTERVAL_MS) {
            return ExternalSyncResult(0, 0, null)
        }
        lastExternalSyncMs = now
        var succeeded = 0
        var firstError: Throwable? = null
        for (account in accounts) {
            try {
                val snapshot = manager.snapshot(account)
                applyExternalSnapshot(account, snapshot)
                succeeded++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (firstError == null) firstError = e
            }
        }
        return ExternalSyncResult(accounts.size, succeeded, firstError)
    }

    private suspend fun applyExternalSnapshot(
        account: SourceAccount,
        snapshot: com.paper.reader.core.sources.ExternalCatalogMapper.Snapshot
    ) {
        val present = snapshot.items.mapTo(HashSet()) { it.id }
        database.withTransaction {
            snapshot.items.chunked(SQL_BATCH).forEach { upsertFeedItemsLocked(it) }
            sourceRefDao.deleteByAccount(account.id)
            snapshot.refs.chunked(SQL_BATCH).forEach { sourceRefDao.upsertAll(it) }
            val gone = serverItemDao.getNonDeletedIdsWithPrefix(ExternalIds.accountPrefix(account.id)).filterNot { it in present }
            gone.chunked(SQL_BATCH).forEach { serverItemDao.markDeleted(it) }
        }
    }

    /** Forgets an added server: its titles leave the catalog; downloaded copies stay readable. */
    suspend fun removeSourceAccount(accountId: String) = withContext(Dispatchers.IO) {
        sources?.remove(accountId)
        database.withTransaction {
            serverItemDao.getNonDeletedIdsWithPrefix(ExternalIds.accountPrefix(accountId))
                .chunked(SQL_BATCH).forEach { serverItemDao.markDeleted(it) }
            sourceRefDao.deleteByAccount(accountId)
        }
    }

    /**
     * Transaction-before-cursor invariant:
     * Upsert every item in one Room transaction, commit, and ONLY THEN persist cursor.
     */
    suspend fun syncLibrary(library: ServerLibrary) {
        var cursor = preferencesStore.getCursor(library)
        var pageSafetyCounter = 0
        do {
            val page = serverClient.fetchFeedPage(
                library = library,
                since = cursor,
                limit = MediaServerClient.FEED_PAGE_LIMIT
            )
            database.withTransaction {
                upsertFeedItemsLocked(page.items)
            }
            val nextCursor = page.nextSince
            preferencesStore.setCursor(library, nextCursor)
            val stuck = page.more && nextCursor == cursor && page.items.isEmpty()
            cursor = nextCursor
            pageSafetyCounter++
            if (stuck || pageSafetyCounter > 10_000) break
        } while (page.more)
    }

    internal suspend fun upsertFeedItemsLocked(dtos: List<FeedItemDto>) {
        if (dtos.isEmpty()) return
        val existingById = serverItemDao.getByIds(dtos.map { it.id }).associateBy { it.id }
        val merged = dtos.map { dto -> mergeFeedDto(dto, existingById[dto.id]) }
        serverItemDao.upsertAll(merged)
    }

    /**
     * Merges a FeedItemDto into a ServerItemEntity:
     * - Preserves local stream reading progress.
     * - Tombstones without `meta` retain prior cached metadata.
     * - Preserves local unpushed flag edits (`flagPendingSync == true`), otherwise adopts server flag fields.
     */
    internal fun mergeFeedDto(dto: FeedItemDto, existing: ServerItemEntity?): ServerItemEntity {
        val meta = dto.meta
        val effectiveRelPath = dto.relPath.ifBlank { existing?.relPath.orEmpty() }
        val fallbackTitle = inferTitleFromPath(effectiveRelPath)
        val fallbackFormat = inferFormatFromPath(effectiveRelPath)

        val resolvedTitle = meta?.title?.takeIf { it.isNotBlank() }
            ?: existing?.title?.takeIf { it.isNotBlank() }
            ?: fallbackTitle
        val resolvedFormat = meta?.format?.takeIf { it.isNotBlank() }
            ?: existing?.format?.takeIf { it.isNotBlank() }
            ?: fallbackFormat

        val retainMeta = dto.deleted && meta == null

        val dtoFlagged = dto.flagged ?: meta?.flagged
        val dtoFlagReason = dto.flagReason ?: meta?.flagReason
        val dtoFlaggedAtRaw = dto.flaggedAt ?: meta?.flaggedAt
        val dtoFlaggedAtMillis = dtoFlaggedAtRaw?.let { if (it < 10_000_000_000L) it * 1000L else it }

        val keepLocalPendingFlag = existing?.flagPendingSync == true
        val resolvedFlagged = when {
            keepLocalPendingFlag -> existing.flagged
            dtoFlagged != null -> dtoFlagged
            else -> existing?.flagged ?: false
        }
        val resolvedFlagReason = when {
            keepLocalPendingFlag -> existing.flagReason
            dtoFlagged == false -> null
            dtoFlagReason != null -> dtoFlagReason
            else -> existing?.flagReason
        }
        val resolvedFlaggedAt = when {
            keepLocalPendingFlag -> existing.flaggedAt
            dtoFlagged == false -> null
            dtoFlaggedAtMillis != null -> dtoFlaggedAtMillis
            else -> existing?.flaggedAt
        }

        return ServerItemEntity(
            id = dto.id,
            library = dto.library.ifBlank { existing?.library ?: ServerLibrary.BOOKS.wireName },
            kind = dto.kind.ifBlank { existing?.kind ?: "book" },
            relPath = effectiveRelPath,
            title = resolvedTitle,
            author = if (retainMeta) existing?.author else (meta?.author ?: existing?.author),
            format = resolvedFormat,
            seriesId = dto.seriesId ?: if (retainMeta) existing?.seriesId else null,
            seriesName = if (retainMeta) existing?.seriesName else (meta?.series ?: existing?.seriesName),
            number = if (retainMeta) existing?.number else (meta?.number ?: existing?.number),
            numberType = if (retainMeta) existing?.numberType else (meta?.numberType ?: existing?.numberType),
            volume = if (retainMeta) existing?.volume else (meta?.volume ?: existing?.volume),
            chapterTitle = if (retainMeta) existing?.chapterTitle else (meta?.chapterTitle ?: existing?.chapterTitle),
            pages = if (retainMeta) existing?.pages else (meta?.pages ?: existing?.pages),
            size = if (dto.size > 0L || existing == null) dto.size else existing.size,
            deleted = dto.deleted,
            renamedTo = dto.renamedTo,
            seq = dto.seq ?: existing?.seq ?: 0L,
            readMode = dto.read ?: if (retainMeta) existing?.readMode else null,
            streamPosition = existing?.streamPosition ?: 0,
            streamPageCount = existing?.streamPageCount ?: 0,
            streamOpened = existing?.streamOpened,
            flagged = resolvedFlagged,
            flagReason = resolvedFlagReason,
            flaggedAt = resolvedFlaggedAt,
            flagPendingSync = keepLocalPendingFlag
        )
    }

    internal suspend fun applyRenamesAndMetadataUpdates() {
        val downloadedChapters = chapterDao.getDownloadedServerChapters().map { it.toDomain() }
        if (downloadedChapters.isEmpty()) return
        val allServerItems = serverItemDao.getAllOnce().map { it.toDomain() }

        val actions = RenameResolver.computeActions(downloadedChapters, allServerItems)
        for (action in actions) {
            when (action) {
                is RenameAction.RelinkAndMove -> applyRelinkAndMove(action)
                is RenameAction.MergeCollision -> applyMergeCollision(action)
            }
        }

        val activeById = allServerItems.filter { !it.deleted }.associateBy { it.id }
        val refreshedChapters = chapterDao.getDownloadedServerChapters()
        database.withTransaction {
            for (ch in refreshedChapters) {
                val rid = ch.remoteId ?: continue
                val item = activeById[rid] ?: continue
                if (ch.title != item.title) {
                    chapterDao.updateTitle(ch.id, item.title)
                }
                if (!item.seriesId.isNullOrBlank() && !item.seriesName.isNullOrBlank()) {
                    val shell = seriesDao.getByRemoteId(item.seriesId)
                    if (shell != null && shell.title != item.seriesName) {
                        seriesDao.updateTitle(shell.localId, item.seriesName)
                    }
                }
            }
        }
    }

    private suspend fun applyRelinkAndMove(action: RenameAction.RelinkAndMove) {
        val oldPath = action.oldStoragePath
        val newPath = action.newStoragePath
        if (!oldPath.isNullOrBlank() && oldPath != newPath) {
            moveLibraryFile(oldPath, newPath)
        }

        val target = action.targetItem
        database.withTransaction {
            val targetSeriesLocalId = ensureRemoteSeriesShellLocked(target)
            val existing = chapterDao.getById(action.chapter.id) ?: return@withTransaction
            chapterDao.upsert(
                existing.copy(
                    remoteId = target.id,
                    storagePath = newPath,
                    title = target.title,
                    mediaType = target.kind.wireName,
                    seriesLocalId = targetSeriesLocalId,
                    pageCount = maxOf(existing.pageCount, target.effectivePageCount)
                )
            )
            val oldSeriesId = existing.seriesLocalId
            if (oldSeriesId != null && oldSeriesId != targetSeriesLocalId) {
                val oldSeries = seriesDao.getById(oldSeriesId)
                if (oldSeries?.remoteId != null && chapterDao.getBySeriesLocalId(oldSeriesId).isEmpty()) {
                    seriesDao.deleteById(oldSeriesId)
                }
            }
            if (targetSeriesLocalId != null && !target.seriesId.isNullOrBlank()) {
                downloadRepositoryProvider().renumberRemoteSeriesChaptersLocked(targetSeriesLocalId, target.seriesId)
            }
        }
    }

    private suspend fun applyMergeCollision(action: RenameAction.MergeCollision) {
        val target = action.targetItem
        val winner = action.winnerChapter
        val loser = action.loserChapter
        val targetPath = action.targetStoragePath

        val destFile = paths.libraryFile(targetPath)
        if (!destFile.exists() && !winner.storagePath.isNullOrBlank() && winner.storagePath != targetPath) {
            moveLibraryFile(winner.storagePath, targetPath)
        }
        if (!loser.storagePath.isNullOrBlank() && loser.storagePath != targetPath) {
            bookStorage.deleteChapterFiles(loser)
        }

        database.withTransaction {
            val targetSeriesLocalId = ensureRemoteSeriesShellLocked(target)
            chapterDao.deleteById(loser.id)
            val winnerEntity = chapterDao.getById(winner.id) ?: return@withTransaction
            chapterDao.upsert(
                winnerEntity.copy(
                    remoteId = target.id,
                    storagePath = targetPath,
                    title = target.title,
                    mediaType = target.kind.wireName,
                    seriesLocalId = targetSeriesLocalId,
                    pageCount = maxOf(winnerEntity.pageCount, loser.pageCount, target.effectivePageCount)
                )
            )
            val oldLoserSeries = loser.seriesLocalId
            if (oldLoserSeries != null && oldLoserSeries != targetSeriesLocalId) {
                val oldSeries = seriesDao.getById(oldLoserSeries)
                if (oldSeries?.remoteId != null && chapterDao.getBySeriesLocalId(oldLoserSeries).isEmpty()) {
                    seriesDao.deleteById(oldLoserSeries)
                }
            }
            if (targetSeriesLocalId != null && !target.seriesId.isNullOrBlank()) {
                downloadRepositoryProvider().renumberRemoteSeriesChaptersLocked(targetSeriesLocalId, target.seriesId)
            }
        }
    }

    private suspend fun ensureRemoteSeriesShellLocked(item: com.paper.reader.core.model.ServerItemModel): String? {
        val remoteSeriesId = item.seriesId?.takeIf { it.isNotBlank() } ?: return null
        val existing = seriesDao.getByRemoteId(remoteSeriesId)
        if (existing != null) return existing.localId
        val created = SeriesEntity(
            localId = UUID.randomUUID().toString(),
            title = item.seriesName?.takeIf { it.isNotBlank() } ?: item.title,
            createdAt = System.currentTimeMillis(),
            remoteId = remoteSeriesId
        )
        seriesDao.upsert(created)
        return created.localId
    }

    private fun moveLibraryFile(oldRelPath: String, newRelPath: String) {
        runCatching {
            val oldFile = paths.libraryFile(oldRelPath)
            val newFile = paths.libraryFile(newRelPath)
            if (!oldFile.exists()) return
            newFile.parentFile?.mkdirs()
            if (newFile.exists()) newFile.delete()
            if (!oldFile.renameTo(newFile)) {
                oldFile.copyTo(newFile, overwrite = true)
                oldFile.delete()
            }
            var parent: File? = oldFile.parentFile
            val root = (paths.libraryRootOf(oldFile) ?: return).canonicalFile
            while (parent != null && parent.canonicalFile != root) {
                val kids = parent.listFiles()
                if (kids == null || kids.isEmpty()) {
                    parent.delete()
                    parent = parent.parentFile
                } else break
            }
        }
    }

    companion object {
        private const val FOREGROUND_RECHECK_COOLDOWN_MS = 15_000L
        private const val EXTERNAL_SYNC_MIN_INTERVAL_MS = 20L * 60L * 1000L
        private const val SQL_BATCH = 400

        fun inferTitleFromPath(relPath: String): String {
            val last = relPath.trimEnd('/').substringAfterLast('/').substringAfterLast('\\')
            if (last.isBlank()) return "Untitled"
            val dot = last.lastIndexOf('.')
            return if (dot > 0) last.substring(0, dot) else last
        }

        fun inferFormatFromPath(relPath: String): String {
            val last = relPath.trimEnd('/').substringAfterLast('/').substringAfterLast('\\')
            val dot = last.lastIndexOf('.')
            return if (dot > 0 && dot < last.lastIndex) last.substring(dot + 1).lowercase() else "images"
        }
    }
}
