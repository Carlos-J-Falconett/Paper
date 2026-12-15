package com.paper.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.paper.reader.core.database.PaperDatabase
import com.paper.reader.core.database.toDomain
import com.paper.reader.core.database.toEntity
import com.paper.reader.core.domain.CatalogRepository
import com.paper.reader.core.domain.DownloadRepository
import com.paper.reader.core.domain.FlagSyncOutcome
import com.paper.reader.core.domain.LibraryRepository
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.settings.InMemoryTokenStore
import com.paper.reader.core.settings.PreferencesStore
import com.paper.reader.core.storage.BookStorage
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.storage.StoragePaths
import com.paper.reader.reader.comic.CbzPageSource
import com.paper.reader.reader.comic.FilePageSource
import com.paper.reader.reader.pdf.PdfDocumentRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Real on-device instrumented parity test suite covering all non-private features:
 * - Real Android PdfRenderer & PdfDocumentRenderer
 * - Real Android BitmapFactory with FilePageSource & CbzPageSource
 * - Real CoverRepository local extraction + e-ink processing
 * - Real Room SQLite + LibraryRepository series management
 * - End-to-end CatalogRepository multi-page sync, DownloadRepository resumable transfer,
 *   progress transfer both ways, RenameResolver file move, and deletion preservation.
 *
 * Uses completely isolated temporary directories & in-memory Room DB so it never disturbs
 * the user's real app data or configured tokens.
 */
@RunWith(AndroidJUnit4::class)
class OnDeviceParityInstrumentedTest {

    private lateinit var context: Context
    private lateinit var sandboxDir: File
    private lateinit var paths: StoragePaths
    private lateinit var db: PaperDatabase
    private lateinit var prefs: PreferencesStore
    private lateinit var tokenStore: InMemoryTokenStore
    private lateinit var testScope: CoroutineScope

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        sandboxDir = File(context.cacheDir, "paper_instr_${UUID.randomUUID()}").apply { mkdirs() }
        paths = StoragePaths(
            filesRoot = File(sandboxDir, "files").apply { mkdirs() },
            cacheRoot = File(sandboxDir, "cache").apply { mkdirs() }
        )
        db = Room.inMemoryDatabaseBuilder(context, PaperDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val ds = PreferenceDataStoreFactory.create(
            produceFile = { File(sandboxDir, "prefs.preferences_pb") }
        )
        prefs = PreferencesStore(ds)
        tokenStore = InMemoryTokenStore(initialPublic = "test-public-token")
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        testScope.cancel()
        db.close()
        sandboxDir.deleteRecursively()
    }

    @Test
    fun pdfRenderer_rendersMultiPagePdfAndRespectsMaxDimension() = runBlocking {
        val pdfFile = createTestPdf(File(sandboxDir, "sample.pdf"), pages = 3)
        PdfDocumentRenderer(pdfFile).use { renderer ->
            assertEquals(3, renderer.pageCount)
            val ratio = renderer.pageAspectRatio(0)
            assertTrue("Expected portrait ratio, got $ratio", ratio in 0.6f..0.85f)

            val bmp = renderer.renderPage(0, viewportWidthPx = 1080)
            assertNotNull(bmp)
            assertTrue(bmp!!.width in 1..3200)
            assertTrue(bmp.height in 1..3200)

            val bmp2 = renderer.renderPage(2, viewportWidthPx = 4000)
            assertNotNull(bmp2)
            assertTrue("Must cap longest side at 3200 px", maxOf(bmp2!!.width, bmp2.height) <= 3200)
        }
    }

    @Test
    fun cbzAndImageSetPageSources_decodeNaturallyAndSkipJunk() = runBlocking {
        val png1 = createColoredPng(120, 180, Color.RED)
        val png2 = createColoredPng(120, 180, Color.GREEN)
        val png10 = createColoredPng(120, 180, Color.BLUE)

        // 1. CBZ with __MACOSX junk and dot-file
        val cbzFile = File(sandboxDir, "comic.cbz")
        ZipOutputStream(FileOutputStream(cbzFile)).use { zos ->
            fun put(name: String, bytes: ByteArray) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
            put("__MACOSX/._page1.png", png1)
            put(".hidden.png", png1)
            put("page10.png", png10)
            put("page2.png", png2)
            put("page1.png", png1)
        }

        CbzPageSource(cbzFile).use { source ->
            assertEquals(3, source.pageCount)
            val p0 = source.image(0, 600)
            val p1 = source.image(1, 600)
            val p2 = source.image(2, 600)
            assertNotNull(p0)
            assertNotNull(p1)
            assertNotNull(p2)
            assertEquals(Color.RED, p0!!.getPixel(10, 10))
            assertEquals(Color.GREEN, p1!!.getPixel(10, 10))
            assertEquals(Color.BLUE, p2!!.getPixel(10, 10))
        }

        // 2. FilePageSource
        val f1 = File(sandboxDir, "img_1.png").apply { writeBytes(png1) }
        val f2 = File(sandboxDir, "img_2.png").apply { writeBytes(png2) }
        FilePageSource(listOf(f1, f2)).use { source ->
            assertEquals(2, source.pageCount)
            assertEquals(Color.RED, source.image(0, 600)!!.getPixel(10, 10))
            assertEquals(Color.GREEN, source.image(1, 600)!!.getPixel(10, 10))
        }
    }

    @Test
    fun coverRepository_extractsPdfAndCbzCoversAppliesEinkAndSkipsText() = runBlocking {
        val bookStorage = BookStorage(context, paths)
        val client = MediaServerClient({ "https://localhost" }, tokenStore, paths.serverPagesCacheDir)

        // Create PDF chapter
        val pdfChId = "ch-pdf"
        val pdfDir = paths.chapterBookDir(pdfChId).apply { mkdirs() }
        createTestPdf(File(pdfDir, "novel.pdf"), pages = 2)
        val pdfCh = ChapterModel(
            id = pdfChId, title = "Novel", sortOrder = 0, kind = ChapterKind.PDF,
            fileNames = listOf("novel.pdf"), lastPosition = 0, pageCount = 2,
            lastOpenedEpochMillis = null, addedAtEpochMillis = 100L, mediaType = MediaType.BOOK
        )
        // Create TXT chapter
        val txtChId = "ch-txt"
        val txtDir = paths.chapterBookDir(txtChId).apply { mkdirs() }
        File(txtDir, "story.txt").writeText("Once upon a time...")
        val txtCh = ChapterModel(
            id = txtChId, title = "Story", sortOrder = 0, kind = ChapterKind.TEXT,
            fileNames = listOf("story.txt"), lastPosition = 0, pageCount = 0,
            lastOpenedEpochMillis = null, addedAtEpochMillis = 100L, mediaType = MediaType.BOOK
        )
        db.chapterDao().upsertAll(listOf(pdfCh.toEntity(), txtCh.toEntity()))

        val coverRepo = CoverRepository(
            paths = paths,
            bookStorage = bookStorage,
            chapterLookup = { id -> db.chapterDao().getById(id)?.let {
                if (id == pdfChId) pdfCh else if (id == txtChId) txtCh else null
            } },
            serverClient = client
        )

        val rawPdfCover = coverRepo.loadCover(CoverSource.LocalChapter(pdfChId), shelfEink = false)
        assertNotNull("PDF must yield a cover bitmap", rawPdfCover)
        val einkPdfCover = coverRepo.loadCover(CoverSource.LocalChapter(pdfChId), shelfEink = true)
        assertNotNull("E-ink processed PDF cover must succeed", einkPdfCover)
        assertTrue(einkPdfCover!!.width <= 600 && einkPdfCover.height <= 900)

        val textCover = coverRepo.loadCover(CoverSource.LocalChapter(txtChId), shelfEink = false)
        assertNull("Plain text must have no cover bitmap", textCover)
    }

    @Test
    fun localSeriesManagement_createsMovesReordersDetachesAndDeletesCleanly() = runBlocking {
        val bookStorage = BookStorage(context, paths)
        val client = MediaServerClient({ "https://localhost" }, tokenStore, paths.serverPagesCacheDir)
        val coverRepo = CoverRepository(paths, bookStorage, { null }, client)
        val libRepo = LibraryRepository(db, bookStorage, coverRepo, testScope)

        val series = libRepo.createLocalSeries("My Trilogy")
        val ch1 = ChapterModel("c1", "Book One", 0, ChapterKind.TEXT, listOf("1.txt"), 0, 10, null, 1L, MediaType.BOOK)
        val ch2 = ChapterModel("c2", "Book Two", 0, ChapterKind.TEXT, listOf("2.txt"), 0, 10, null, 2L, MediaType.BOOK)
        val ch3 = ChapterModel("c3", "Book Three", 0, ChapterKind.TEXT, listOf("3.txt"), 0, 10, null, 3L, MediaType.BOOK)
        listOf(ch1, ch2, ch3).forEach {
            val d = paths.chapterBookDir(it.id).apply { mkdirs() }
            File(d, it.fileNames.first()).writeText("hello")
        }
        db.chapterDao().upsertAll(listOf(ch1, ch2, ch3).map { it.toEntity() })

        libRepo.moveChapterToSeries("c1", series.localId)
        libRepo.moveChapterToSeries("c2", series.localId)
        libRepo.moveChapterToSeries("c3", series.localId)

        // Reorder to c3, c1, c2
        libRepo.reorderSeriesChapters(series.localId, listOf("c3", "c1", "c2"))
        val afterReorder = db.chapterDao().getBySeriesLocalId(series.localId)
        assertEquals(listOf("c3", "c1", "c2"), afterReorder.map { it.id })
        assertEquals(listOf(0, 1, 2), afterReorder.map { it.sortOrder })

        // Detach c1 WITHOUT deleting it; remaining renumbered contiguously 0..1
        libRepo.removeChapterFromSeries("c1")
        val c1Standalone = db.chapterDao().getById("c1")
        assertNotNull(c1Standalone)
        assertNull(c1Standalone!!.seriesLocalId)
        assertTrue(File(paths.chapterBookDir("c1"), "1.txt").exists())

        val remaining = db.chapterDao().getBySeriesLocalId(series.localId)
        assertEquals(listOf("c3", "c2"), remaining.map { it.id })
        assertEquals(listOf(0, 1), remaining.map { it.sortOrder })

        // Rename and delete c3
        libRepo.renameChapter("c3", "Book Three Revised")
        assertEquals("Book Three Revised", db.chapterDao().getById("c3")!!.title)
        libRepo.deleteLocalChapter("c3")
        assertNull(db.chapterDao().getById("c3"))
        assertFalse(paths.chapterBookDir("c3").exists())
    }

    @Test
    fun endToEndServerSyncDownloadProgressTransferRenameAndRemoval() = runBlocking {
        val cbzBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("001.png"))
                zos.write(createColoredPng(80, 120, Color.DKGRAY))
                zos.closeEntry()
            }
        }.toByteArray()

        var phase = 1
        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/items?library=books") -> {
                        MockResponse().setResponseCode(200)
                            .setBody("""{"items":[],"next_since":1,"more":false}""")
                    }
                    path.startsWith("/api/items?library=manga") && phase == 1 -> {
                        if (path.contains("since=0")) {
                            MockResponse().setResponseCode(200).setBody(
                                """
                                {
                                  "items": [
                                    {
                                      "id": "m-old",
                                      "library": "manga",
                                      "kind": "comic",
                                      "rel_path": "Vagabond/Ch 01",
                                      "series_id": "ser-vag",
                                      "size": ${cbzBytes.size},
                                      "deleted": false,
                                      "seq": 10,
                                      "read": "pages",
                                      "meta": {
                                        "title": "Vagabond Ch 1",
                                        "format": "images",
                                        "series": "Vagabond",
                                        "number": "1",
                                        "volume": "1",
                                        "pages": 20
                                      }
                                    }
                                  ],
                                  "next_since": 10,
                                  "more": false
                                }
                                """.trimIndent()
                            )
                        } else {
                            MockResponse().setResponseCode(200)
                                .setBody("""{"items":[],"next_since":10,"more":false}""")
                        }
                    }
                    path.startsWith("/api/items?library=manga") && phase == 2 -> {
                        // Organizer rename m-old -> m-new
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "items": [
                                {
                                  "id": "m-old",
                                  "library": "manga",
                                  "deleted": true,
                                  "renamed_to": "m-new",
                                  "seq": 20
                                },
                                {
                                  "id": "m-new",
                                  "library": "manga",
                                  "kind": "comic",
                                  "rel_path": "Vagabond/Volume 1/Chapter 01",
                                  "series_id": "ser-vag",
                                  "size": ${cbzBytes.size},
                                  "deleted": false,
                                  "seq": 21,
                                  "read": "pages",
                                  "meta": {
                                    "title": "Vagabond Chapter 1",
                                    "format": "images",
                                    "series": "Vagabond",
                                    "number": 1,
                                    "volume": 1,
                                    "pages": 20
                                  }
                                }
                              ],
                              "next_since": 21,
                              "more": false
                            }
                            """.trimIndent()
                        )
                    }
                    path == "/api/items/m-old/file" -> {
                        val range = request.getHeader("Range")
                        if (range != null && range.startsWith("bytes=")) {
                            val start = range.removePrefix("bytes=").substringBefore('-').toInt()
                            MockResponse().setResponseCode(206)
                                .setBody(Buffer().write(cbzBytes, start, cbzBytes.size - start))
                        } else {
                            MockResponse().setResponseCode(200).setBody(Buffer().write(cbzBytes))
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        mockServer.start()

        try {
            val bookStorage = BookStorage(context, paths)
            val client = MediaServerClient(
                baseUrlProvider = { mockServer.url("/").toString().trimEnd('/') },
                tokenStore = tokenStore,
                pageCacheDir = paths.serverPagesCacheDir
            )
            val coverRepo = CoverRepository(paths, bookStorage, { null }, client)
            lateinit var dlRepo: DownloadRepository
            val catRepo = CatalogRepository(
                database = db,
                serverClient = client,
                preferencesStore = prefs,
                tokenStore = tokenStore,
                paths = paths,
                bookStorage = bookStorage,
                downloadRepositoryProvider = { dlRepo }
            )
            dlRepo = DownloadRepository(
                database = db,
                serverClient = client,
                preferencesStore = prefs,
                paths = paths,
                bookStorage = bookStorage,
                coverRepository = coverRepo,
                scope = testScope,
                onServerError = { catRepo.reportServerError(it) }
            )

            // 1. Initial sync
            assertTrue(catRepo.syncCatalog().isSuccess)
            assertEquals(10L, prefs.getCursor(ServerLibrary.MANGA))
            val syncedItem = db.serverItemDao().getById("m-old")!!
            assertEquals(1.0, syncedItem.number)

            // 2. Simulate user streamed up to page 7 online before downloading
            db.serverItemDao().updateStreamProgress("m-old", position = 7, pageCount = 20, opened = 5000L)

            // Pre-seed a partial .part file to verify real Range/206 resume!
            val destFile = paths.libraryFile("Vagabond/Ch 01.cbz")
            destFile.parentFile!!.mkdirs()
            val partFile = File(destFile.parentFile, "${destFile.name}.part")
            partFile.writeBytes(cbzBytes.copyOfRange(0, 20))

            val dlResult = dlRepo.downloadItem(
                db.serverItemDao().getById("m-old")!!.toDomain()
            )
            assertTrue("Download must succeed", dlResult.isSuccess)
            val chapter = dlResult.getOrThrow()
            assertEquals("Online streaming position must carry into downloaded chapter", 7, chapter.lastPosition)
            assertEquals("Vagabond/Ch 01.cbz", chapter.storagePath)
            assertTrue(destFile.exists())
            assertEquals(cbzBytes.size.toLong(), destFile.length())

            // Advance local reading to page 12
            db.chapterDao().updateProgress(chapter.id, position = 12, pageCount = 20, lastOpened = 9000L)

            // 3. Organizer rename sync: m-old -> m-new moves file on disk & preserves page 12!
            phase = 2
            assertTrue(catRepo.syncCatalog().isSuccess)
            val renamedChapter = db.chapterDao().getById(chapter.id)!!
            assertEquals("m-new", renamedChapter.remoteId)
            assertEquals("Vagabond/Volume 1/Chapter 01.cbz", renamedChapter.storagePath)
            assertEquals(12, renamedChapter.lastPosition)
            val movedFile = paths.libraryFile("Vagabond/Volume 1/Chapter 01.cbz")
            assertTrue("Moved file must exist at new path", movedFile.exists())
            assertFalse("Old file must be moved away", destFile.exists())

            // 4. Remove download: copies page 12 back to ServerItem, deletes file & empty remote series shell, unfollows
            prefs.setSeriesFollowed("ser-vag", true)
            dlRepo.removeDownload(chapter.id)
            assertNull(db.chapterDao().getById(chapter.id))
            assertFalse(movedFile.exists())
            assertNull("Empty remote series shell must be pruned", db.seriesDao().getByRemoteId("ser-vag"))
            assertFalse("Series must be unfollowed on download removal", "ser-vag" in prefs.followedSeriesFlow.first())

            val serverAfterRemove = db.serverItemDao().getById("m-new")!!
            assertEquals("Local progress must transfer back to ServerItem", 12, serverAfterRemove.streamPosition)
            assertEquals(9000L, serverAfterRemove.streamOpened)
        } finally {
            mockServer.shutdown()
        }
    }

    @Test
    fun chapterFlagging_syncsToServerQueuesOfflineAndPullsSharedServerFlags() = runBlocking {
        var serverOnline = true
        val remoteFlags = linkedMapOf<String, String>()
        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!serverOnline) return MockResponse().setResponseCode(503)
                val path = request.path.orEmpty()
                return when {
                    request.method == "POST" && path.endsWith("/flag") -> {
                        val id = path.removePrefix("/api/items/").removeSuffix("/flag")
                        val parsed = runCatching {
                            com.paper.reader.core.network.PaperJson.instance
                                .decodeFromString<com.paper.reader.core.network.FlagRequestDto>(request.body.readUtf8())
                        }.getOrNull()
                        val combined = listOfNotNull(parsed?.reason, parsed?.note)
                            .joinToString(" — ")
                            .ifBlank { "Flagged" }
                        remoteFlags[id] = combined
                        MockResponse().setResponseCode(200).setBody("""{"ok":true}""")
                    }
                    request.method == "DELETE" && path.endsWith("/flag") -> {
                        val id = path.removePrefix("/api/items/").removeSuffix("/flag")
                        remoteFlags.remove(id)
                        MockResponse().setResponseCode(204)
                    }
                    request.method == "GET" && path == "/api/flags" -> {
                        val entries = remoteFlags.entries.joinToString(",") { (id, reason) ->
                            """{"item_id":"$id","reason":"$reason","flagged_at":1790000000}"""
                        }
                        MockResponse().setResponseCode(200).setBody("""{"flags":[$entries]}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        mockServer.start()

        try {
            val bookStorage = BookStorage(context, paths)
            val client = MediaServerClient(
                baseUrlProvider = { mockServer.url("/").toString().trimEnd('/') },
                tokenStore = tokenStore,
                pageCacheDir = paths.serverPagesCacheDir
            )
            val coverRepo = CoverRepository(paths, bookStorage, { null }, client)
            lateinit var dlRepo: DownloadRepository
            val catRepo = CatalogRepository(db, client, prefs, tokenStore, paths, bookStorage) { dlRepo }
            dlRepo = DownloadRepository(db, client, prefs, paths, bookStorage, coverRepo, testScope) {}

            // Seed two server chapters
            db.serverItemDao().upsertAll(
                listOf(
                    com.paper.reader.core.database.ServerItemEntity(
                        id = "ch-1", library = "manga", kind = "comic", relPath = "Berserk/Ch 1",
                        title = "Ch 1", format = "images", seriesId = "ser-b", seriesName = "Berserk", number = 1.0
                    ),
                    com.paper.reader.core.database.ServerItemEntity(
                        id = "ch-2", library = "manga", kind = "comic", relPath = "Berserk/Ch 2",
                        title = "Ch 2", format = "images", seriesId = "ser-b", seriesName = "Berserk", number = 2.0
                    )
                )
            )

            // 1. Flag ch-1 while server is temporarily offline -> saved locally with flagPendingSync = true
            serverOnline = false
            val offlineOutcome = catRepo.flagItem("ch-1", "Missing pages", "Pages 3-5 missing")
            assertTrue(offlineOutcome is FlagSyncOutcome.SavedLocallyPendingSync)
            val pendingRow = db.serverItemDao().getById("ch-1")!!
            assertTrue(pendingRow.flagged)
            assertTrue(pendingRow.flagPendingSync)
            assertEquals("Missing pages — Pages 3-5 missing", pendingRow.flagReason)

            // 2. Server comes back online & another user flagged ch-2 -> sync pushes ch-1 and pulls ch-2!
            serverOnline = true
            remoteFlags["ch-2"] = "Wrong chapter"
            val pushed = catRepo.syncPendingAndSharedFlags()
            assertEquals(1, pushed)
            assertTrue(remoteFlags.containsKey("ch-1"))

            val ch1AfterSync = db.serverItemDao().getById("ch-1")!!
            assertTrue(ch1AfterSync.flagged)
            assertFalse("Pending flag must be marked synced after push", ch1AfterSync.flagPendingSync)

            val ch2AfterSync = db.serverItemDao().getById("ch-2")!!
            assertTrue("Shared server flag on ch-2 must appear locally", ch2AfterSync.flagged)
            assertEquals("Wrong chapter", ch2AfterSync.flagReason)

            // 3. Admin replaces ch-2 on server and removes its flag -> next sync clears ch-2 locally!
            remoteFlags.remove("ch-2")
            catRepo.syncPendingAndSharedFlags()
            assertFalse(db.serverItemDao().getById("ch-2")!!.flagged)

            // 4. User clears ch-1 flag -> DELETE /api/items/ch-1/flag removes it both locally & remotely
            val clearOutcome = catRepo.clearItemFlag("ch-1")
            assertEquals(FlagSyncOutcome.SyncedToServer, clearOutcome)
            assertFalse(db.serverItemDao().getById("ch-1")!!.flagged)
            assertFalse(remoteFlags.containsKey("ch-1"))
        } finally {
            mockServer.shutdown()
        }
    }

    @Test
    fun catalogSync_preservesCachedCatalogOfflineSupportsRetryAndNeverDownloadsBookFiles() = runBlocking {
        var serverOnline = true
        var networkAvailable = true
        val coverPng = createColoredPng(400, 600, Color.rgb(60, 110, 120))
        var fileDownloads = 0

        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!serverOnline) return MockResponse().setResponseCode(502)
                val path = request.path.orEmpty()
                return when {
                    path == "/api/health" -> MockResponse().setResponseCode(200).setBody("""{"status":"ok"}""")
                    path.startsWith("/api/items?library=books") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "items": [
                            {
                              "id": "offline-book-1",
                              "library": "books",
                              "kind": "book",
                              "rel_path": "SciFi/Hyperion.epub",
                              "size": 500000,
                              "deleted": false,
                              "seq": 1,
                              "read": "epub",
                              "meta": {
                                "title": "Hyperion",
                                "author": "Dan Simmons",
                                "format": "epub",
                                "pages": 24
                              }
                            }
                          ],
                          "next_since": 1,
                          "more": false
                        }
                        """.trimIndent()
                    )
                    path.startsWith("/api/items?library=manga") -> MockResponse().setResponseCode(200)
                        .setBody("""{"items":[],"next_since":0,"more":false}""")
                    path == "/api/items/offline-book-1/cover" -> MockResponse().setResponseCode(200)
                        .addHeader("ETag", "\"hyp-1\"")
                        .setBody(Buffer().write(coverPng))
                    path.endsWith("/file") -> {
                        fileDownloads++
                        MockResponse().setResponseCode(500)
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        mockServer.start()

        try {
            val bookStorage = BookStorage(context, paths)
            val client = MediaServerClient(
                baseUrlProvider = { mockServer.url("/").toString().trimEnd('/') },
                tokenStore = tokenStore,
                pageCacheDir = paths.serverPagesCacheDir
            )
            lateinit var catRepo: CatalogRepository
            val coverRepo = CoverRepository(
                paths = paths,
                bookStorage = bookStorage,
                chapterLookup = { null },
                serverClient = client,
                serverReachableProvider = { catRepo.serverReachable.value },
                onServerError = { catRepo.reportServerError(it) }
            )
            lateinit var dlRepo: DownloadRepository
            catRepo = CatalogRepository(
                database = db,
                serverClient = client,
                preferencesStore = prefs,
                tokenStore = tokenStore,
                paths = paths,
                bookStorage = bookStorage,
                coverRepository = coverRepo,
                networkAvailabilityProvider = { networkAvailable },
                downloadRepositoryProvider = { dlRepo }
            )
            dlRepo = DownloadRepository(db, client, prefs, paths, bookStorage, coverRepo, testScope) {
                catRepo.reportServerError(it)
            }

            // 1. Quiet background sync caches metadata + kicks off cover precache without user-refresh spinner
            assertTrue(catRepo.syncCatalog(userInitiated = false).isSuccess)
            assertTrue(catRepo.serverReachable.value)
            assertFalse(catRepo.isUserRefreshing.value)
            assertEquals("Hyperion", db.serverItemDao().getById("offline-book-1")?.title)
            assertEquals("No book files should be downloaded", 0, fileDownloads)
            assertTrue("No chapters should be downloaded", db.chapterDao().getAllOnce().isEmpty())

            // Ensure covers finish caching
            coverRepo.precacheCatalogCovers(
                db.serverItemDao().getAllNonDeletedOnce().map { it.toDomain() },
                emptyList()
            )
            assertEquals(1, coverRepo.cachedCoverStats().cachedCoverCount)

            // 2. Network drops -> syncCatalog fails fast, marks unreachable, preserves cached catalog & covers!
            networkAvailable = false
            assertTrue(catRepo.syncCatalog(userInitiated = false).isFailure)
            assertFalse(catRepo.serverReachable.value)
            assertEquals("Hyperion", db.serverItemDao().getById("offline-book-1")?.title)
            assertNotNull(
                "Cached cover must still load while offline",
                coverRepo.loadCover(CoverSource.RemoteItem("offline-book-1", ServerLibrary.BOOKS), shelfEink = true)
            )

            // 3. Network returns while server PC is still closed (502) -> retryConnection stays false
            networkAvailable = true
            serverOnline = false
            assertFalse(catRepo.retryConnection())
            assertFalse(catRepo.serverReachable.value)

            // 4. Server comes back online -> retryConnection reconnects cleanly
            serverOnline = true
            assertTrue(catRepo.retryConnection())
            assertTrue(catRepo.serverReachable.value)
        } finally {
            mockServer.shutdown()
        }
    }

    private fun createTestPdf(target: File, pages: Int): File {
        val doc = PdfDocument()
        val paint = Paint().apply {
            color = Color.BLACK
            textSize = 24f
        }
        for (i in 1..pages) {
            val pageInfo = PdfDocument.PageInfo.Builder(612, 792, i).create()
            val page = doc.startPage(pageInfo)
            page.canvas.drawColor(Color.WHITE)
            page.canvas.drawText("Paper Test Page $i", 72f, 120f, paint)
            doc.finishPage(page)
        }
        FileOutputStream(target).use { doc.writeTo(it) }
        doc.close()
        return target
    }

    private fun createColoredPng(w: Int, h: Int, color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(color)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }
}
