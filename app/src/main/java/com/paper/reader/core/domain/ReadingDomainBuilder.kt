package com.paper.reader.core.domain

import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.SeriesModel
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.resolveServerItemOpenTarget

data class ReadingStoryRow(
    val storyKey: String,
    val storyTitle: String,
    val chapterLabel: String?,
    val isUpNext: Boolean,
    val isFinished: Boolean,
    val currentPageOneBased: Int,
    val totalPages: Int,
    val progress: Float,
    val lastOpenedEpochMillis: Long,
    val coverSource: CoverSource?,
    val openTarget: OpenTarget,
    val localChapterIds: List<String>,
    val serverItemIds: List<String>,
    val isServerOnly: Boolean
)

data class ReadingTabModel(
    val continueReading: List<ReadingStoryRow>,
    val finished: List<ReadingStoryRow>
)

/**
 * Groups progress by story (not individual chapter):
 * - Server items with same series_id form one story.
 * - Local books in same local series form one story.
 * - Standalone books/items form individual stories.
 * - Most recently opened local or streamed item wins.
 * - >= 99% advances to next readable item as "Up next", or moves to Finished if final.
 */
object ReadingDomainBuilder {

    const val COMPLETION_THRESHOLD = 0.99f

    fun build(
        localSeries: List<SeriesModel>,
        localChapters: List<ChapterModel>,
        serverItems: List<ServerItemModel>,
        serverReachable: Boolean
    ): ReadingTabModel {
        val activeServer = serverItems.filter { !it.deleted }
        val downloadedByRemoteId = localChapters
            .filter { it.remoteId != null }
            .associateBy { it.remoteId!! }

        val stories = mutableListOf<ReadingStoryRow>()

        // 1. Server series stories (grouped by series_id)
        val serverBySeries = activeServer.filter { it.seriesId != null }.groupBy { it.seriesId!! }
        val serverSeriesIds = serverBySeries.keys
        val claimedChapterIds = mutableSetOf<String>()

        for ((seriesId, rawItems) in serverBySeries) {
            val ordered = rawItems.sortedWith(NaturalOrder.serverItemComparator)
            val allLocalIds = mutableListOf<String>()
            val allServerIds = ordered.map { it.id }

            data class Candidate(
                val index: Int,
                val item: ServerItemModel,
                val chapter: ChapterModel?,
                val openedAt: Long,
                val position: Int,
                val pageCount: Int,
                val progress: Float
            )

            val candidates = mutableListOf<Candidate>()
            ordered.forEachIndexed { idx, item ->
                val ch = downloadedByRemoteId[item.id]
                if (ch != null) {
                    allLocalIds.add(ch.id)
                    claimedChapterIds.add(ch.id)
                }
                val chOpened = ch?.lastOpenedEpochMillis
                val stOpened = item.streamOpenedEpochMillis

                if (chOpened != null || stOpened != null) {
                    val useLocal = ch != null && (stOpened == null || (chOpened != null && chOpened >= stOpened))
                    val opened = if (useLocal) chOpened!! else stOpened!!
                    val pos = if (useLocal) ch.lastPosition else item.streamPosition
                    val count = if (useLocal && ch.pageCount > 0) ch.pageCount else item.effectivePageCount
                    val prog = if (count > 0) ((pos + 1).toFloat() / count.toFloat()).coerceIn(0f, 1f) else 0f
                    candidates.add(Candidate(idx, item, ch, opened, pos, count, prog))
                }
            }

            val latest = candidates.maxByOrNull { it.openedAt } ?: continue
            val seriesTitle = ordered.firstNotNullOfOrNull { it.seriesName?.takeIf(String::isNotBlank) }
                ?: latest.item.title

            if (latest.progress >= COMPLETION_THRESHOLD) {
                val nextItem = findNextReadableServerItem(ordered, latest.index, downloadedByRemoteId, serverReachable)
                if (nextItem != null) {
                    val nextLocal = downloadedByRemoteId[nextItem.id]
                    val target = resolveServerItemOpenTarget(nextItem, nextLocal, serverReachable)
                    val cover = nextLocal?.let { CoverSource.LocalChapter(it.id) }
                        ?: CoverSource.RemoteItem(nextItem.id, nextItem.library)
                    stories.add(
                        ReadingStoryRow(
                            storyKey = "rs:$seriesId",
                            storyTitle = seriesTitle,
                            chapterLabel = "Up next · ${nextItem.displayChapterLabel}",
                            isUpNext = true,
                            isFinished = false,
                            currentPageOneBased = 1,
                            totalPages = nextLocal?.pageCount?.takeIf { it > 0 } ?: nextItem.effectivePageCount,
                            progress = 0f,
                            lastOpenedEpochMillis = latest.openedAt,
                            coverSource = cover,
                            openTarget = target,
                            localChapterIds = allLocalIds,
                            serverItemIds = allServerIds,
                            isServerOnly = nextLocal == null
                        )
                    )
                } else {
                    val target = resolveServerItemOpenTarget(latest.item, latest.chapter, serverReachable)
                    val cover = latest.chapter?.let { CoverSource.LocalChapter(it.id) }
                        ?: CoverSource.RemoteItem(latest.item.id, latest.item.library)
                    stories.add(
                        ReadingStoryRow(
                            storyKey = "rs:$seriesId",
                            storyTitle = seriesTitle,
                            chapterLabel = latest.item.displayChapterLabel,
                            isUpNext = false,
                            isFinished = true,
                            currentPageOneBased = (latest.position + 1).coerceAtLeast(1),
                            totalPages = latest.pageCount,
                            progress = latest.progress,
                            lastOpenedEpochMillis = latest.openedAt,
                            coverSource = cover,
                            openTarget = target,
                            localChapterIds = allLocalIds,
                            serverItemIds = allServerIds,
                            isServerOnly = latest.chapter == null
                        )
                    )
                }
            } else {
                val target = resolveServerItemOpenTarget(latest.item, latest.chapter, serverReachable)
                val cover = latest.chapter?.let { CoverSource.LocalChapter(it.id) }
                    ?: CoverSource.RemoteItem(latest.item.id, latest.item.library)
                stories.add(
                    ReadingStoryRow(
                        storyKey = "rs:$seriesId",
                        storyTitle = seriesTitle,
                        chapterLabel = latest.item.displayChapterLabel,
                        isUpNext = false,
                        isFinished = false,
                        currentPageOneBased = (latest.position + 1).coerceAtLeast(1),
                        totalPages = latest.pageCount,
                        progress = latest.progress,
                        lastOpenedEpochMillis = latest.openedAt,
                        coverSource = cover,
                        openTarget = target,
                        localChapterIds = allLocalIds,
                        serverItemIds = allServerIds,
                        isServerOnly = latest.chapter == null
                    )
                )
            }
        }

        // 2. Local series stories
        val chaptersByLocalSeries = localChapters
            .filter { it.seriesLocalId != null && it.id !in claimedChapterIds }
            .groupBy { it.seriesLocalId!! }

        for (series in localSeries) {
            if (series.remoteId != null && series.remoteId in serverSeriesIds) continue
            val ordered = chaptersByLocalSeries[series.localId]?.sortedBy { it.sortOrder }.orEmpty()
            if (ordered.isEmpty()) continue
            ordered.forEach { claimedChapterIds.add(it.id) }

            val latestIdx = ordered.indices
                .filter { ordered[it].lastOpenedEpochMillis != null }
                .maxByOrNull { ordered[it].lastOpenedEpochMillis!! }
                ?: continue
            val latest = ordered[latestIdx]
            val progress = latest.progress ?: 0f
            val allLocalIds = ordered.map { it.id }
            val allServerIds = ordered.mapNotNull { it.remoteId }

            if (progress >= COMPLETION_THRESHOLD && latestIdx + 1 < ordered.size) {
                val next = ordered[latestIdx + 1]
                stories.add(
                    ReadingStoryRow(
                        storyKey = "rl:${series.localId}",
                        storyTitle = series.title,
                        chapterLabel = "Up next · ${next.title}",
                        isUpNext = true,
                        isFinished = false,
                        currentPageOneBased = 1,
                        totalPages = next.pageCount,
                        progress = 0f,
                        lastOpenedEpochMillis = latest.lastOpenedEpochMillis!!,
                        coverSource = CoverSource.LocalChapter(next.id),
                        openTarget = OpenTarget.LocalChapter(next.id),
                        localChapterIds = allLocalIds,
                        serverItemIds = allServerIds,
                        isServerOnly = false
                    )
                )
            } else {
                stories.add(
                    ReadingStoryRow(
                        storyKey = "rl:${series.localId}",
                        storyTitle = series.title,
                        chapterLabel = latest.title,
                        isUpNext = false,
                        isFinished = progress >= COMPLETION_THRESHOLD,
                        currentPageOneBased = (latest.lastPosition + 1).coerceAtLeast(1),
                        totalPages = latest.pageCount,
                        progress = progress,
                        lastOpenedEpochMillis = latest.lastOpenedEpochMillis!!,
                        coverSource = CoverSource.LocalChapter(latest.id),
                        openTarget = OpenTarget.LocalChapter(latest.id),
                        localChapterIds = allLocalIds,
                        serverItemIds = allServerIds,
                        isServerOnly = false
                    )
                )
            }
        }

        // 3. Standalone local chapters
        val serverById = activeServer.associateBy { it.id }
        val claimedServerIds = mutableSetOf<String>()

        for (chapter in localChapters) {
            if (chapter.id in claimedChapterIds) continue
            val matchedServer = chapter.remoteId?.let { serverById[it] }
            if (matchedServer != null) claimedServerIds.add(matchedServer.id)

            val chOpened = chapter.lastOpenedEpochMillis
            val stOpened = matchedServer?.streamOpenedEpochMillis
            val openedAt = listOfNotNull(chOpened, stOpened).maxOrNull() ?: continue
            val progress = chapter.progress ?: matchedServer?.streamProgress ?: 0f
            val totalPages = if (chapter.pageCount > 0) chapter.pageCount else (matchedServer?.effectivePageCount ?: 0)
            val currentOneBased = (chapter.lastPosition + 1).coerceAtLeast(1)

            stories.add(
                ReadingStoryRow(
                    storyKey = "rc:${chapter.id}",
                    storyTitle = matchedServer?.title ?: chapter.title,
                    chapterLabel = null,
                    isUpNext = false,
                    isFinished = progress >= COMPLETION_THRESHOLD,
                    currentPageOneBased = currentOneBased,
                    totalPages = totalPages,
                    progress = progress,
                    lastOpenedEpochMillis = openedAt,
                    coverSource = CoverSource.LocalChapter(chapter.id),
                    openTarget = OpenTarget.LocalChapter(chapter.id),
                    localChapterIds = listOf(chapter.id),
                    serverItemIds = listOfNotNull(matchedServer?.id),
                    isServerOnly = false
                )
            )
        }

        // 4. Standalone streamed server items (not downloaded)
        for (item in activeServer) {
            if (item.seriesId != null) continue
            if (item.id in claimedServerIds) continue
            if (downloadedByRemoteId.containsKey(item.id)) continue
            val openedAt = item.streamOpenedEpochMillis ?: continue
            val progress = item.streamProgress ?: 0f

            stories.add(
                ReadingStoryRow(
                    storyKey = "ri:${item.id}",
                    storyTitle = item.title,
                    chapterLabel = null,
                    isUpNext = false,
                    isFinished = progress >= COMPLETION_THRESHOLD,
                    currentPageOneBased = (item.streamPosition + 1).coerceAtLeast(1),
                    totalPages = item.effectivePageCount,
                    progress = progress,
                    lastOpenedEpochMillis = openedAt,
                    coverSource = CoverSource.RemoteItem(item.id, item.library),
                    openTarget = resolveServerItemOpenTarget(item, null, serverReachable),
                    localChapterIds = emptyList(),
                    serverItemIds = listOf(item.id),
                    isServerOnly = true
                )
            )
        }

        val sorted = stories.sortedByDescending { it.lastOpenedEpochMillis }
        return ReadingTabModel(
            continueReading = sorted.filterNot { it.isFinished },
            finished = sorted.filter { it.isFinished }
        )
    }

    private fun findNextReadableServerItem(
        ordered: List<ServerItemModel>,
        currentIndex: Int,
        downloadedByRemoteId: Map<String, ChapterModel>,
        serverReachable: Boolean
    ): ServerItemModel? {
        for (i in (currentIndex + 1) until ordered.size) {
            val candidate = ordered[i]
            val target = resolveServerItemOpenTarget(candidate, downloadedByRemoteId[candidate.id], serverReachable)
            if (target !is OpenTarget.Unavailable) return candidate
        }
        return null
    }
}
