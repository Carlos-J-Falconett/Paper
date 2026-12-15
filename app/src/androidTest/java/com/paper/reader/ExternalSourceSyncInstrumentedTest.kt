package com.paper.reader

import android.content.Context
import android.graphics.Bitmap
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.paper.reader.core.database.PaperDatabase
import com.paper.reader.core.database.toDomain
import com.paper.reader.core.domain.CatalogRepository
import com.paper.reader.core.domain.DownloadRepository
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ReadMode
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.settings.InMemoryTokenStore
import com.paper.reader.core.settings.PreferencesStore
import com.paper.reader.core.sources.ExternalIds
import com.paper.reader.core.sources.ExternalSourceManager
import com.paper.reader.core.sources.SourceAccount
import com.paper.reader.core.sources.SourceType
import com.paper.reader.core.storage.BookStorage
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.storage.StoragePaths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A Komga server added alongside (and without) Paper's own: catalog sync into Room, reading
 * progress kept across syncs, titles removed on the server hidden, pages streamed, a chapter
 * downloaded, and the account removed.
 */
@RunWith(AndroidJUnit4::class)
class ExternalSourceSyncInstrumentedTest {
    private lateinit var context: Context
    private lateinit var sandboxDir: File
    private lateinit var paths: StoragePaths
    private lateinit var db: PaperDatabase
    private lateinit var prefs: PreferencesStore
    private lateinit var testScope: CoroutineScope

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        sandboxDir = File(context.cacheDir, "paper_sources_${UUID.randomUUID()}").apply { mkdirs() }
        paths = StoragePaths(
            filesRoot = File(sandboxDir, "files").apply { mkdirs() },
            cacheRoot = File(sandboxDir, "cache").apply { mkdirs() }
        )
        db = Room.inMemoryDatabaseBuilder(context, PaperDatabase::class.java).allowMainThreadQueries().build()
        prefs = PreferencesStore(PreferenceDataStoreFactory.create(produceFile = { File(sandboxDir, "prefs.preferences_pb") }))
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        testScope.cancel()
        db.close()
        sandboxDir.deleteRecursively()
    }

    private fun jpeg(): ByteArray {
        val bmp = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    private fun cbz(pages: Int): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            repeat(pages) { i ->
                zip.putNextEntry(ZipEntry("%03d.jpg".format(i + 1)))
                zip.write(jpeg())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun komgaSyncStreamDownloadAndRemove() = runBlocking {
        val cbzBytes = cbz(2)
        val pageBytes = jpeg()
        var phase = 1
        val requests = mutableListOf<RecordedRequest>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(requests) { requests += request }
                val path = request.path.orEmpty().substringBefore('?')
                val b2 = """{"id":"B2","seriesId":"S1","libraryId":"L1","name":"Ch 2","sizeBytes":10,
                    "media":{"status":"READY","mediaType":"application/zip","pagesCount":2},"metadata":{"title":"Chapter 2","numberSort":2}}"""
                val b1Title = if (phase == 1) "Chapter 1" else "Chapter 1: Romance Dawn"
                val b1 = """{"id":"B1","seriesId":"S1","libraryId":"L1","name":"Ch 1","sizeBytes":${cbzBytes.size},
                    "media":{"status":"READY","mediaType":"application/zip","pagesCount":2},"metadata":{"title":"$b1Title","numberSort":1}}"""
                return when (path) {
                    "/api/v1/libraries" -> MockResponse().setBody("""[{"id":"L1","name":"Manga"}]""")
                    "/api/v1/series" -> MockResponse().setBody("""{"content":[{"id":"S1","libraryId":"L1","name":"One Piece"}],"last":true}""")
                    "/api/v1/books" -> MockResponse().setBody(
                        """{"content":[$b1${if (phase == 1) ",$b2" else ""}],"last":true}"""
                    )
                    "/api/v1/books/B1/pages" -> MockResponse().setBody("""[{"number":1,"width":40,"height":60},{"number":2,"width":40,"height":2000}]""")
                    "/api/v1/books/B1/pages/1" -> MockResponse().setBody(Buffer().write(pageBytes))
                    "/api/v1/books/B1/file" -> MockResponse().setBody(Buffer().write(cbzBytes))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val tokenStore = InMemoryTokenStore(initialPublic = "")
            val client = MediaServerClient({ "https://paper.invalid" }, tokenStore, paths.serverPagesCacheDir)
            val manager = ExternalSourceManager(prefs, tokenStore, db.sourceItemRefDao(), client.sourceTransport(), testScope)
            client.externalSources = manager
            val bookStorage = BookStorage(context, paths)
            val coverRepo = CoverRepository(paths, bookStorage, { null }, client)
            lateinit var dlRepo: DownloadRepository
            val catRepo = CatalogRepository(
                database = db,
                serverClient = client,
                preferencesStore = prefs,
                tokenStore = tokenStore,
                paths = paths,
                bookStorage = bookStorage,
                downloadRepositoryProvider = { dlRepo },
                sources = manager,
                scope = testScope
            )
            dlRepo = DownloadRepository(db, client, prefs, paths, bookStorage, coverRepo, testScope) { catRepo.reportServerError(it) }

            val account = SourceAccount("k1", SourceType.KOMGA.wireName, "Home Komga", server.url("/").toString().trimEnd('/'))
            manager.save(account, "api-key")

            // 1. First sync, with no Paper server configured at all.
            assertTrue(catRepo.syncCatalog(userInitiated = true).isSuccess)
            val b1Id = ExternalIds.item("k1", "B1")
            val b1 = db.serverItemDao().getById(b1Id)!!.toDomain()
            assertEquals(ServerLibrary.MANGA, b1.library)
            assertEquals(ReadMode.PAGES, b1.readMode)
            assertEquals("One Piece", b1.seriesName)
            assertEquals(ExternalIds.series("k1", "S1"), b1.seriesId)
            assertEquals(2, db.serverItemDao().getNonDeletedIdsWithPrefix("ext:k1:").size)
            repeat(20) { if (!catRepo.serverReachable.value) delay(50) }
            assertTrue("an added server counts as reachable", catRepo.serverReachable.value)

            // 2. Read a few pages, then sync again after the server renamed B1 and removed B2.
            db.serverItemDao().updateStreamProgress(b1Id, position = 1, pageCount = 2, opened = 1234L)
            phase = 2
            assertTrue(catRepo.syncCatalog(userInitiated = true).isSuccess)
            val renamed = db.serverItemDao().getById(b1Id)!!
            assertEquals("Chapter 1: Romance Dawn", renamed.title)
            assertEquals("reading progress survives the sync", 1, renamed.streamPosition)
            assertTrue("titles removed on the server are hidden", db.serverItemDao().getById(ExternalIds.item("k1", "B2"))!!.deleted)

            // 3. Stream: manifest with page sizes, then a page image, signed with the API key.
            val manifest = client.fetchManifest(b1Id, ServerLibrary.MANGA)
            assertEquals(2, manifest.resolvedPageCount)
            assertEquals(2000.0, manifest.pages!![1].height)
            val page = client.fetchStreamedPage(b1Id, 0, 1080, ServerLibrary.MANGA)
            assertTrue(page.contentEquals(pageBytes))

            // 4. Download the chapter for offline reading.
            val chapter = dlRepo.downloadItem(db.serverItemDao().getById(b1Id)!!.toDomain()).getOrThrow()
            assertEquals(ChapterKind.CBZ, chapter.kind)
            assertEquals(b1Id, chapter.remoteId)
            val file = paths.libraryFile(chapter.storagePath!!)
            assertEquals(cbzBytes.size.toLong(), file.length())
            assertTrue(chapter.storagePath!!.startsWith("Home Komga-k1/One Piece/"))
            val komgaCalls = synchronized(requests) { requests.toList() }
            assertTrue(komgaCalls.all { it.getHeader("X-API-Key") == "api-key" })

            // 5. Remove the server: its titles leave the catalog, the download stays.
            catRepo.removeSourceAccount("k1")
            assertTrue(db.serverItemDao().getNonDeletedIdsWithPrefix("ext:k1:").isEmpty())
            assertTrue(manager.currentAccounts().isEmpty())
            assertTrue(file.exists())
            assertNotNull(db.chapterDao().getById(chapter.id))
            assertFalse(tokenStore.getSecret(account.secretKey).isNotEmpty())
        } finally {
            server.shutdown()
        }
    }
}
