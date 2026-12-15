package com.paper.reader.core.domain

import com.paper.reader.core.database.FlaggedPageDao
import com.paper.reader.core.database.FlaggedPageEntity
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.NOT_CONNECTED_TO_SERVER_MESSAGE
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.resolveServerItemOpenTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

/** Domain model for a single user-flagged page that does not belong to the chapter. */
data class FlaggedPage(
    val id: String,
    val itemKey: String,
    val targetMode: String,
    val targetId: String,
    val seriesTitle: String,
    val chapterTitle: String? = null,
    val sourcePath: String? = null,
    val mediaType: String,
    /** 0-based original page index (image/PDF/text) or 0-based spine chapter index (EPUB). */
    val pageIndex: Int,
    /** 0-based page within an EPUB chapter (0 for non-EPUB). */
    val subPage: Int = 0,
    val totalPages: Int = 0,
    val isEpub: Boolean = false,
    val reason: String,
    val note: String? = null,
    val flaggedAtEpochMillis: Long
) {
    /** 1-based page number (for EPUB, 1-based chapter/spine number). */
    val oneBasedPageNumber: Int get() = pageIndex + 1

    /** Human-readable page location (e.g. "Page 1 of 24" or "Ch. 4 · Page 2 of 18"). */
    val pageLocationLabel: String
        get() = if (isEpub) {
            val ch = pageIndex + 1
            if (totalPages > 0) "Ch. $ch · Page ${subPage + 1} of $totalPages"
            else "Ch. $ch · Page ${subPage + 1}"
        } else {
            if (totalPages > 0) "Page ${pageIndex + 1} of $totalPages"
            else "Page ${pageIndex + 1}"
        }

    /** Short badge label (e.g. "Page 1" or "Ch. 4 · P.2"). */
    val shortPageLabel: String
        get() = if (isEpub) "Ch. ${pageIndex + 1} · P.${subPage + 1}" else "Page ${pageIndex + 1}"

    /** Combined display reason with optional user note. */
    val fullReasonLabel: String
        get() = if (note.isNullOrBlank()) reason else "$reason — $note"
}

fun FlaggedPageEntity.toDomain(): FlaggedPage = FlaggedPage(
    id = id,
    itemKey = itemKey,
    targetMode = targetMode,
    targetId = targetId,
    seriesTitle = seriesTitle,
    chapterTitle = chapterTitle,
    sourcePath = sourcePath,
    mediaType = mediaType,
    pageIndex = pageIndex,
    subPage = subPage,
    totalPages = totalPages,
    isEpub = isEpub,
    reason = reason,
    note = note,
    flaggedAtEpochMillis = flaggedAt
)

/**
 * Stores and observes user-flagged non-chapter pages across local files, downloaded chapters,
 * and streamed server items. Uses the same stable `itemKey` (`s:<remoteId>` / `c:<chapterId>`) as
 * [PageBookmarkRepository] so flags persist across streaming and local downloads.
 */
class FlaggedPageRepository(
    private val dao: FlaggedPageDao,
    private val scope: CoroutineScope
) {
    fun observeAll(): Flow<List<FlaggedPage>> =
        dao.observeAll().map { list -> list.map(FlaggedPageEntity::toDomain) }

    fun observeForItem(itemKey: String): Flow<List<FlaggedPage>> =
        dao.observeForItem(itemKey).map { list -> list.map(FlaggedPageEntity::toDomain) }

    suspend fun getAllOnce(): List<FlaggedPage> =
        dao.getAllOnce().map(FlaggedPageEntity::toDomain)

    /**
     * Flags one or more [pageIndices] (0-based original indices) on [itemKey] as not belonging
     * to the chapter. Re-flagging an already flagged page updates its reason/note cleanly.
     * Returns the saved [FlaggedPage] entries.
     */
    suspend fun flagPages(
        itemKey: String,
        targetMode: String,
        targetId: String,
        seriesTitle: String,
        chapterTitle: String?,
        sourcePath: String?,
        mediaType: String,
        pageIndices: List<Int>,
        subPage: Int = 0,
        totalPages: Int = 0,
        isEpub: Boolean = false,
        reason: String,
        note: String?
    ): List<FlaggedPage> {
        val cleanReason = reason.trim().ifBlank { DEFAULT_PAGE_FLAG_REASONS.first() }
        val cleanNote = note?.trim()?.takeIf { it.isNotBlank() }
        val cleanSeries = seriesTitle.trim().ifBlank { "Untitled" }
        val cleanChapter = chapterTitle?.trim()?.takeIf { it.isNotBlank() }
        val cleanPath = sourcePath?.trim()?.takeIf { it.isNotBlank() }
        val safeSub = if (isEpub) subPage.coerceAtLeast(0) else 0
        val now = System.currentTimeMillis()
        val saved = ArrayList<FlaggedPage>(pageIndices.size)
        for (rawIdx in pageIndices.distinct()) {
            val safePage = rawIdx.coerceAtLeast(0)
            val existing = dao.findExact(itemKey, safePage, safeSub)
            val entity = FlaggedPageEntity(
                id = existing?.id ?: UUID.randomUUID().toString(),
                itemKey = itemKey,
                targetMode = targetMode,
                targetId = targetId,
                seriesTitle = cleanSeries,
                chapterTitle = cleanChapter,
                sourcePath = cleanPath,
                mediaType = mediaType,
                pageIndex = safePage,
                subPage = safeSub,
                totalPages = totalPages.coerceAtLeast(0),
                isEpub = isEpub,
                reason = cleanReason,
                note = cleanNote,
                flaggedAt = now
            )
            dao.upsert(entity)
            saved += entity.toDomain()
        }
        return saved
    }

    fun unflagPage(id: String) {
        scope.launch { dao.deleteById(id) }
    }

    suspend fun unflagPageNow(id: String) {
        dao.deleteById(id)
    }

    fun clearAll() {
        scope.launch { dao.deleteAll() }
    }

    companion object {
        val DEFAULT_PAGE_FLAG_REASONS = listOf(
            "Not part of chapter",
            "Scanlation / credit page",
            "Discord / donation promo",
            "Aggregator ad / banner",
            "Duplicate / blank / corrupt",
            "Wrong page / misplaced"
        )

        /** Resolves an [OpenTarget] to open the chapter/book containing [flagged]. */
        fun resolveOpenTarget(
            flagged: FlaggedPage,
            localChapters: List<ChapterModel>,
            serverItems: List<ServerItemModel>,
            serverReachable: Boolean
        ): OpenTarget {
            if (flagged.itemKey.startsWith("s:")) {
                val remoteId = flagged.itemKey.removePrefix("s:")
                val downloaded = localChapters.firstOrNull { it.remoteId == remoteId }
                if (downloaded != null) {
                    return OpenTarget.LocalChapter(
                        chapterId = downloaded.id,
                        initialPage = flagged.pageIndex
                    )
                }
                val serverItem = serverItems.firstOrNull { it.id == remoteId && !it.deleted }
                if (serverItem != null) {
                    val base = resolveServerItemOpenTarget(serverItem, null, serverReachable)
                    return when (base) {
                        is OpenTarget.StreamPages -> base.copy(initialPage = flagged.pageIndex)
                        is OpenTarget.StreamEpub -> base.copy(initialPage = flagged.pageIndex)
                        else -> base
                    }
                }
                return if (!serverReachable) {
                    OpenTarget.Unavailable(NOT_CONNECTED_TO_SERVER_MESSAGE, isNotConnected = true)
                } else {
                    OpenTarget.Unavailable("Flagged item is no longer in your library.")
                }
            }
            val localId = flagged.itemKey.removePrefix("c:")
            val local = localChapters.firstOrNull { it.id == localId }
                ?: localChapters.firstOrNull { it.id == flagged.targetId }
            if (local != null) {
                return OpenTarget.LocalChapter(
                    chapterId = local.id,
                    initialPage = flagged.pageIndex
                )
            }
            return OpenTarget.Unavailable("Flagged file is no longer on this device.")
        }
    }
}
