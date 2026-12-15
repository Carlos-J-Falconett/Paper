package com.paper.reader.core.domain

import com.paper.reader.core.database.PageBookmarkDao
import com.paper.reader.core.database.PageBookmarkEntity
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.NOT_CONNECTED_TO_SERVER_MESSAGE
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.resolveServerItemOpenTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

/** Domain model for a single bookmarked page inside a book or manga/comic chapter. */
data class PageBookmark(
    val id: String,
    val itemKey: String,
    val targetMode: String,
    val targetId: String,
    val pageIndex: Int,
    val subPage: Int = 0,
    val subFraction: Float = 0f,
    val totalPages: Int = 0,
    val storyTitle: String,
    val chapterTitle: String? = null,
    val isManga: Boolean = false,
    val isEpub: Boolean = false,
    val createdAtEpochMillis: Long
) {
    /** Human-readable page indicator (e.g. "Page 14 / 22" or "Ch. 4 · Page 7 / 18"). */
    val pageLabel: String
        get() = if (isEpub) {
            val ch = pageIndex + 1
            if (totalPages > 0) "Ch. $ch · Page ${subPage + 1} / $totalPages"
            else "Ch. $ch · Page ${subPage + 1}"
        } else {
            if (totalPages > 0) "Page ${pageIndex + 1} / $totalPages"
            else "Page ${pageIndex + 1}"
        }

    /** Subtitle combining optional chapter label and exact page indicator. */
    val displaySubtitle: String
        get() = listOfNotNull(
            chapterTitle?.takeIf { it.isNotBlank() && !it.equals(storyTitle, ignoreCase = true) },
            pageLabel
        ).joinToString(" · ")
}

fun PageBookmarkEntity.toDomain(): PageBookmark = PageBookmark(
    id = id,
    itemKey = itemKey,
    targetMode = targetMode,
    targetId = targetId,
    pageIndex = pageIndex,
    subPage = subPage,
    subFraction = subFraction,
    totalPages = totalPages,
    storyTitle = storyTitle,
    chapterTitle = chapterTitle,
    isManga = isManga,
    isEpub = isEpub,
    createdAtEpochMillis = createdAt
)

/**
 * Manages page-level bookmarks across local books, downloaded server items, and streamed chapters.
 * Server-backed items share the stable key `s:<remoteId>` so bookmarks stay attached whether the
 * user streams or downloads the chapter/book.
 */
class PageBookmarkRepository(
    private val dao: PageBookmarkDao,
    private val scope: CoroutineScope
) {
    fun observeAll(): Flow<List<PageBookmark>> =
        dao.observeAll().map { list -> list.map(PageBookmarkEntity::toDomain) }

    fun observeForItem(itemKey: String): Flow<List<PageBookmark>> =
        dao.observeForItem(itemKey).map { list -> list.map(PageBookmarkEntity::toDomain) }

    /**
     * Toggles a bookmark on the exact `(pageIndex, subPage)` of [itemKey].
     * Returns `true` if a bookmark was created, `false` if an existing bookmark on that page was removed.
     */
    suspend fun toggleBookmark(
        itemKey: String,
        targetMode: String,
        targetId: String,
        pageIndex: Int,
        subPage: Int,
        subFraction: Float,
        totalPages: Int,
        storyTitle: String,
        chapterTitle: String?,
        isManga: Boolean,
        isEpub: Boolean
    ): Boolean {
        val safePage = pageIndex.coerceAtLeast(0)
        val safeSub = if (isEpub) subPage.coerceAtLeast(0) else 0
        val existing = dao.findExact(itemKey, safePage, safeSub)
        if (existing != null) {
            dao.deleteById(existing.id)
            return false
        }
        val entity = PageBookmarkEntity(
            id = UUID.randomUUID().toString(),
            itemKey = itemKey,
            targetMode = targetMode,
            targetId = targetId,
            pageIndex = safePage,
            subPage = safeSub,
            subFraction = if (isEpub) subFraction.coerceIn(0f, 1f) else 0f,
            totalPages = totalPages.coerceAtLeast(0),
            storyTitle = storyTitle.trim().ifBlank { "Untitled" },
            chapterTitle = chapterTitle?.trim()?.takeIf { it.isNotBlank() },
            isManga = isManga,
            isEpub = isEpub,
            createdAt = System.currentTimeMillis()
        )
        dao.upsert(entity)
        return true
    }

    fun deleteBookmark(id: String) {
        scope.launch { dao.deleteById(id) }
    }

    companion object {
        const val MODE_LOCAL = "local"
        const val MODE_STREAM_PAGES = "stream_pages"
        const val MODE_STREAM_EPUB = "stream_epub"

        /** Stable bookmark item key shared between downloaded and streamed copies of the same item. */
        fun itemKeyFor(target: OpenTarget, chapter: ChapterModel?): String? = when (target) {
            is OpenTarget.StreamPages -> "s:${target.serverItemId}"
            is OpenTarget.StreamEpub -> "s:${target.serverItemId}"
            is OpenTarget.LocalChapter -> {
                val remoteId = chapter?.remoteId
                if (!remoteId.isNullOrBlank()) "s:$remoteId" else "c:${target.chapterId}"
            }
            else -> null
        }

        fun targetModeAndId(target: OpenTarget): Pair<String, String>? = when (target) {
            is OpenTarget.LocalChapter -> MODE_LOCAL to target.chapterId
            is OpenTarget.StreamPages -> MODE_STREAM_PAGES to target.serverItemId
            is OpenTarget.StreamEpub -> MODE_STREAM_EPUB to target.serverItemId
            else -> null
        }

        /** Computes fractional position (0..1) inside an EPUB chapter for reflow-resilient bookmarking. */
        fun epubSubFraction(pageInChapter: Int, chapterPageCount: Int): Float =
            if (chapterPageCount <= 1) 0f
            else (pageInChapter.toFloat() / (chapterPageCount - 1).toFloat()).coerceIn(0f, 1f)

        /**
         * Resolves the best [OpenTarget] to jump directly to [bookmark]'s exact saved page,
         * preferring a downloaded local copy if one exists and falling back to streaming when online.
         */
        fun resolveOpenTarget(
            bookmark: PageBookmark,
            localChapters: List<ChapterModel>,
            serverItems: List<ServerItemModel>,
            serverReachable: Boolean
        ): OpenTarget {
            val epubFrac = if (bookmark.isEpub) bookmark.subFraction else null
            // 1. Server-backed bookmark: prefer downloaded local chapter if present.
            if (bookmark.itemKey.startsWith("s:")) {
                val remoteId = bookmark.itemKey.removePrefix("s:")
                val downloaded = localChapters.firstOrNull { it.remoteId == remoteId }
                if (downloaded != null) {
                    return OpenTarget.LocalChapter(
                        chapterId = downloaded.id,
                        initialPage = bookmark.pageIndex,
                        initialSubFraction = epubFrac
                    )
                }
                val serverItem = serverItems.firstOrNull { it.id == remoteId && !it.deleted }
                if (serverItem != null) {
                    val base = resolveServerItemOpenTarget(serverItem, null, serverReachable)
                    return when (base) {
                        is OpenTarget.StreamPages -> base.copy(initialPage = bookmark.pageIndex)
                        is OpenTarget.StreamEpub -> base.copy(initialPage = bookmark.pageIndex, initialSubFraction = epubFrac)
                        else -> base
                    }
                }
                return if (!serverReachable) {
                    OpenTarget.Unavailable(NOT_CONNECTED_TO_SERVER_MESSAGE, isNotConnected = true)
                } else {
                    OpenTarget.Unavailable("Bookmarked item is no longer in your library.")
                }
            }

            // 2. Local-only bookmark.
            val localId = bookmark.itemKey.removePrefix("c:")
            val local = localChapters.firstOrNull { it.id == localId }
                ?: localChapters.firstOrNull { it.id == bookmark.targetId }
            if (local != null) {
                return OpenTarget.LocalChapter(
                    chapterId = local.id,
                    initialPage = bookmark.pageIndex,
                    initialSubFraction = epubFrac
                )
            }
            return OpenTarget.Unavailable("Bookmarked file is no longer on this device.")
        }

        /** Resolves cover art for a bookmark row in the Reading tab's Bookmarks list. */
        fun resolveCoverSource(
            bookmark: PageBookmark,
            localChapters: List<ChapterModel>,
            serverItems: List<ServerItemModel>
        ): CoverSource? {
            if (bookmark.itemKey.startsWith("s:")) {
                val remoteId = bookmark.itemKey.removePrefix("s:")
                val local = localChapters.firstOrNull { it.remoteId == remoteId }
                val remote = serverItems.firstOrNull { it.id == remoteId && !it.deleted }
                if (local != null && remote != null) {
                    return CoverSource.SeriesFallback(
                        cacheKey = "bm:$remoteId",
                        candidates = listOf(
                            CoverSource.LocalChapter(local.id),
                            CoverSource.RemoteItem(remote.id, remote.library)
                        )
                    )
                }
                if (local != null) return CoverSource.LocalChapter(local.id)
                if (remote != null) return CoverSource.RemoteItem(remote.id, remote.library)
            } else {
                val localId = bookmark.itemKey.removePrefix("c:")
                val local = localChapters.firstOrNull { it.id == localId }
                if (local != null) return CoverSource.LocalChapter(local.id)
            }
            return null
        }
    }
}
