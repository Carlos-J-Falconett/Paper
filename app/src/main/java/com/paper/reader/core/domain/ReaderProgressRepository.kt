package com.paper.reader.core.domain

import com.paper.reader.core.database.ChapterDao
import com.paper.reader.core.database.ServerItemDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages debounced reader progress persistence (1 s settle + immediate flush on exit)
 * and Reading-tab removal without losing saved page positions (01 §5/§6, 02 §5).
 */
class ReaderProgressRepository(
    private val chapterDao: ChapterDao,
    private val serverItemDao: ServerItemDao,
    private val scope: CoroutineScope,
    private val debounceMillis: Long = 1_000L
) {
    private val pendingJobs = ConcurrentHashMap<String, Job>()

    suspend fun markChapterOpened(chapterId: String, pageCount: Int = 0, now: Long = System.currentTimeMillis()) {
        chapterDao.updateLastOpened(chapterId, now)
        if (pageCount > 0) {
            chapterDao.updatePageCount(chapterId, pageCount)
        }
    }

    suspend fun markServerItemOpened(serverItemId: String, pageCount: Int = 0, now: Long = System.currentTimeMillis()) {
        val existing = serverItemDao.getById(serverItemId) ?: return
        serverItemDao.updateStreamProgress(
            id = serverItemId,
            position = existing.streamPosition,
            pageCount = if (pageCount > 0) pageCount else existing.streamPageCount,
            opened = now
        )
    }

    fun scheduleChapterPositionSave(chapterId: String, position: Int, pageCount: Int) {
        val key = "c:$chapterId"
        pendingJobs.remove(key)?.cancel()
        pendingJobs[key] = scope.launch {
            delay(debounceMillis)
            saveChapterPositionImmediate(chapterId, position, pageCount)
        }
    }

    suspend fun saveChapterPositionImmediate(
        chapterId: String,
        position: Int,
        pageCount: Int,
        now: Long = System.currentTimeMillis()
    ) {
        pendingJobs.remove("c:$chapterId")?.cancel()
        val safePos = position.coerceAtLeast(0)
        chapterDao.updateProgress(chapterId, safePos, pageCount, now)
    }

    fun scheduleStreamPositionSave(serverItemId: String, position: Int, pageCount: Int) {
        val key = "s:$serverItemId"
        pendingJobs.remove(key)?.cancel()
        pendingJobs[key] = scope.launch {
            delay(debounceMillis)
            saveStreamPositionImmediate(serverItemId, position, pageCount)
        }
    }

    suspend fun saveStreamPositionImmediate(
        serverItemId: String,
        position: Int,
        pageCount: Int,
        now: Long = System.currentTimeMillis()
    ) {
        pendingJobs.remove("s:$serverItemId")?.cancel()
        val safePos = position.coerceAtLeast(0)
        serverItemDao.updateStreamProgress(serverItemId, safePos, pageCount, now)
    }

    /**
     * Removes a story from the Reading tab by clearing lastOpened/streamOpened
     * while preserving page positions (01-product-and-features.md §5).
     */
    suspend fun removeStoryFromReading(story: ReadingStoryRow) {
        for (chapterId in story.localChapterIds) {
            pendingJobs.remove("c:$chapterId")?.cancel()
            chapterDao.updateLastOpened(chapterId, null)
        }
        for (serverId in story.serverItemIds) {
            pendingJobs.remove("s:$serverId")?.cancel()
            serverItemDao.clearStreamOpened(serverId)
        }
    }
}
