package com.paper.reader

import com.paper.reader.core.database.ChapterDao
import com.paper.reader.core.database.ChapterEntity
import com.paper.reader.core.database.ServerItemDao
import com.paper.reader.core.database.ServerItemEntity
import com.paper.reader.core.domain.ReaderProgressRepository
import com.paper.reader.core.domain.ReadingStoryRow
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.settings.InMemoryTokenStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressAndSyncIsolationTests {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun debouncedSaves_coalesceRapidTurnsAndFlushImmediatelyOnExit() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val chapterDao = FakeChapterDao()
        val serverDao = FakeServerItemDao()
        chapterDao.upsert(
            ChapterEntity(
                id = "c1", title = "Book", sortOrder = 0, kind = "pdf",
                fileNames = listOf("a.pdf"), lastPosition = 0, pageCount = 100,
                lastOpened = 1000L, addedAt = 1000L, mediaType = "book"
            )
        )

        val repo = ReaderProgressRepository(
            chapterDao = chapterDao,
            serverItemDao = serverDao,
            scope = scope,
            debounceMillis = 1_000L
        )

        // Rapid page turns within 1 second must not trigger a write per swipe
        repo.scheduleChapterPositionSave("c1", 1, 100)
        scope.advanceTimeBy(300)
        repo.scheduleChapterPositionSave("c1", 2, 100)
        scope.advanceTimeBy(300)
        repo.scheduleChapterPositionSave("c1", 3, 100)
        scope.runCurrent()
        assertEquals(0, chapterDao.progressWriteCount)

        // Settling past 1 second writes final position once
        scope.advanceTimeBy(1_001)
        scope.runCurrent()
        assertEquals(1, chapterDao.progressWriteCount)
        assertEquals(3, chapterDao.getById("c1")!!.lastPosition)

        // Immediate save on exit cancels pending debounce and writes immediately
        repo.scheduleChapterPositionSave("c1", 9, 100)
        repo.saveChapterPositionImmediate("c1", 10, 100, now = 5000L)
        scope.advanceTimeBy(2_000)
        scope.runCurrent()
        assertEquals(2, chapterDao.progressWriteCount)
        assertEquals(10, chapterDao.getById("c1")!!.lastPosition)
    }

    @Test
    fun removeStoryFromReading_clearsLastOpenedAndStreamOpenedWhilePreservingPositions() = runTest {
        val chapterDao = FakeChapterDao()
        val serverDao = FakeServerItemDao()
        chapterDao.upsert(
            ChapterEntity(
                id = "c1", title = "Ch1", sortOrder = 0, kind = "cbz",
                fileNames = emptyList(), lastPosition = 18, pageCount = 30,
                lastOpened = 9000L, addedAt = 1000L, mediaType = "comic",
                remoteId = "s1", storagePath = "manga/S/1.cbz"
            )
        )
        serverDao.upsert(
            ServerItemEntity(
                id = "s1", library = "manga", kind = "comic", relPath = "S/1",
                title = "Ch1", format = "images", streamPosition = 18,
                streamPageCount = 30, streamOpened = 8000L
            )
        )

        val repo = ReaderProgressRepository(chapterDao, serverDao, this)
        repo.removeStoryFromReading(
            ReadingStoryRow(
                storyKey = "rs:ser",
                storyTitle = "Series",
                chapterLabel = "Ch. 1",
                isUpNext = false,
                isFinished = false,
                currentPageOneBased = 19,
                totalPages = 30,
                progress = 19f / 30f,
                lastOpenedEpochMillis = 9000L,
                coverSource = null,
                openTarget = OpenTarget.LocalChapter("c1"),
                localChapterIds = listOf("c1"),
                serverItemIds = listOf("s1"),
                isServerOnly = false
            )
        )

        val chAfter = chapterDao.getById("c1")!!
        val srvAfter = serverDao.getById("s1")!!
        assertNull(chAfter.lastOpened)
        assertEquals(18, chAfter.lastPosition)
        assertNull(srvAfter.streamOpened)
        assertEquals(18, srvAfter.streamPosition)
    }

    @Test
    fun connectionTest_reports401CleanlyAndRecoversWhenTokenUpdated() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val tokens = InMemoryTokenStore(initialPublic = "pub-bad")
            val client = MediaServerClient(
                baseUrlProvider = { server.url("/").toString().trimEnd('/') },
                tokenStore = tokens,
                pageCacheDir = tempFolder.newFolder("auth-test-cache")
            )

            // Rejected token returns clean failure message
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            server.enqueue(MockResponse().setResponseCode(401))
            val badResult = client.testConnection()
            assertFalse(badResult.connected)
            assertTrue(badResult.message.contains("401") || badResult.message.contains("token", ignoreCase = true))

            server.takeRequest() // health
            val badReq = server.takeRequest()
            assertEquals("Bearer pub-bad", badReq.getHeader("Authorization"))

            // Updating token allows subsequent connection test to succeed
            tokens.setPublicToken("pub-good")
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"items":[],"next_since":0,"more":false}"""))
            val okResult = client.testConnection()
            assertTrue(okResult.connected)
        } finally {
            server.shutdown()
        }
    }

    private class FakeChapterDao : ChapterDao {
        private val map = LinkedHashMap<String, ChapterEntity>()
        private val flow = MutableStateFlow<List<ChapterEntity>>(emptyList())
        var progressWriteCount = 0

        private fun emit() { flow.value = map.values.toList() }

        override fun observeAll(): Flow<List<ChapterEntity>> = flow
        override suspend fun getAllOnce(): List<ChapterEntity> = map.values.toList()
        override suspend fun getById(id: String): ChapterEntity? = map[id]
        override suspend fun getByRemoteId(remoteId: String): ChapterEntity? = map.values.firstOrNull { it.remoteId == remoteId }
        override suspend fun getBySeriesLocalId(seriesLocalId: String): List<ChapterEntity> =
            map.values.filter { it.seriesLocalId == seriesLocalId }.sortedBy { it.sortOrder }
        override suspend fun getDownloadedServerChapters(): List<ChapterEntity> = map.values.filter { it.remoteId != null }
        override suspend fun upsert(chapter: ChapterEntity) { map[chapter.id] = chapter; emit() }
        override suspend fun upsertAll(chapters: List<ChapterEntity>) { chapters.forEach { map[it.id] = it }; emit() }
        override suspend fun deleteById(id: String) { map.remove(id); emit() }
        override suspend fun updateTitle(id: String, title: String) { map[id]?.let { map[id] = it.copy(title = title); emit() } }
        override suspend fun updateSeriesAndOrder(id: String, seriesLocalId: String?, sortOrder: Int) {
            map[id]?.let { map[id] = it.copy(seriesLocalId = seriesLocalId, sortOrder = sortOrder); emit() }
        }
        override suspend fun updateProgress(id: String, position: Int, pageCount: Int, lastOpened: Long) {
            progressWriteCount++
            map[id]?.let {
                map[id] = it.copy(
                    lastPosition = position,
                    pageCount = if (pageCount > 0) pageCount else it.pageCount,
                    lastOpened = lastOpened
                )
                emit()
            }
        }
        override suspend fun updateLastOpened(id: String, lastOpened: Long?) {
            map[id]?.let { map[id] = it.copy(lastOpened = lastOpened); emit() }
        }
        override suspend fun updatePageCount(id: String, pageCount: Int) {
            map[id]?.let { map[id] = it.copy(pageCount = pageCount); emit() }
        }
        override suspend fun updateStoragePath(id: String, storagePath: String) {
            map[id]?.let { map[id] = it.copy(storagePath = storagePath); emit() }
        }
        override suspend fun getByStoragePath(storagePath: String): List<ChapterEntity> =
            map.values.filter { it.storagePath == storagePath }
    }

    private class FakeServerItemDao : ServerItemDao {
        private val map = LinkedHashMap<String, ServerItemEntity>()
        private val flow = MutableStateFlow<List<ServerItemEntity>>(emptyList())

        private fun emit() { flow.value = map.values.toList() }

        override fun observeAll(): Flow<List<ServerItemEntity>> = flow
        override fun observeNonDeleted(): Flow<List<ServerItemEntity>> = flow
        override suspend fun getAllOnce(): List<ServerItemEntity> = map.values.toList()
        override suspend fun getAllNonDeletedOnce(): List<ServerItemEntity> = map.values.filter { !it.deleted }
        override suspend fun getById(id: String): ServerItemEntity? = map[id]
        override suspend fun getByIds(ids: List<String>): List<ServerItemEntity> = ids.mapNotNull { map[it] }
        override suspend fun getNonDeletedByLibrary(library: String): List<ServerItemEntity> =
            map.values.filter { !it.deleted && it.library == library }
        override suspend fun getNonDeletedBySeriesId(seriesId: String): List<ServerItemEntity> =
            map.values.filter { !it.deleted && it.seriesId == seriesId }
        override suspend fun upsert(item: ServerItemEntity) { map[item.id] = item; emit() }
        override suspend fun upsertAll(items: List<ServerItemEntity>) { items.forEach { map[it.id] = it }; emit() }
        override suspend fun updateStreamProgress(id: String, position: Int, pageCount: Int, opened: Long?) {
            map[id]?.let {
                map[id] = it.copy(
                    streamPosition = position,
                    streamPageCount = if (pageCount > 0) pageCount else it.streamPageCount,
                    streamOpened = opened
                )
                emit()
            }
        }
        override suspend fun clearStreamOpened(id: String) {
            map[id]?.let { map[id] = it.copy(streamOpened = null); emit() }
        }
        override suspend fun updateStreamOpened(id: String, opened: Long?) {
            map[id]?.let { map[id] = it.copy(streamOpened = opened); emit() }
        }
        override fun observeFlagged(): Flow<List<ServerItemEntity>> =
            MutableStateFlow(map.values.filter { !it.deleted && it.flagged })
        override suspend fun getPendingFlagSync(): List<ServerItemEntity> =
            map.values.filter { it.flagPendingSync }
        override suspend fun updateFlagState(
            id: String,
            flagged: Boolean,
            reason: String?,
            flaggedAt: Long?,
            pendingSync: Boolean
        ) {
            map[id]?.let {
                map[id] = it.copy(
                    flagged = flagged,
                    flagReason = reason,
                    flaggedAt = flaggedAt,
                    flagPendingSync = pendingSync
                )
                emit()
            }
        }
        override suspend fun markFlagSynced(id: String) {
            map[id]?.let { map[id] = it.copy(flagPendingSync = false); emit() }
        }

        override suspend fun getNonDeletedIdsWithPrefix(prefix: String): List<String> =
            map.values.filter { !it.deleted && it.id.startsWith(prefix) }.map { it.id }

        override suspend fun markDeleted(ids: List<String>) {
            ids.forEach { id -> map[id]?.let { map[id] = it.copy(deleted = true) } }
            emit()
        }
    }
}
