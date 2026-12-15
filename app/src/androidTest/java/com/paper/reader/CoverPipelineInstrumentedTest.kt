package com.paper.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.ReadMode
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.settings.InMemoryTokenStore
import com.paper.reader.core.storage.BookStorage
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.storage.StoragePaths
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class CoverPipelineInstrumentedTest {

    private fun gradientCover(w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint()
        for (y in 0 until h) {
            val v = 255 * y / h
            paint.color = Color.rgb(v, 255 - v, 128)
            canvas.drawLine(0f, y.toFloat(), w.toFloat(), y.toFloat(), paint)
        }
        return bmp
    }

    @Test
    fun smallCovers_areUpscaledAndSharpened_largeOnesPassThrough() {
        val small = gradientCover(300, 450)
        val enhanced = CoverRepository.enhanceIfSmall(small)
        assertEquals(600, enhanced.width)
        assertEquals(900, enhanced.height)

        val large = gradientCover(1000, 1500)
        assertSame(large, CoverRepository.enhanceIfSmall(large))
    }

    @Test
    fun einkTreatment_fitsShelfSizeAndDithersInsteadOfBanding() {
        val eink = CoverRepository.applyEinkTreatment(gradientCover(1200, 1800))
        assertTrue(eink.width <= 600 && eink.height <= 900)
        // Ordered dithering mixes neighbouring levels within a smooth gradient band.
        val y = eink.height / 3
        val distinct = (0 until 8).map { eink.getPixel(it, y) }.toSet()
        assertTrue("expected dithered pixels, got $distinct", distinct.size > 1)
    }

    @Test
    fun spineStrip_isTheCoversCentreAtSpineHeight() {
        val cover = Bitmap.createBitmap(600, 900, Bitmap.Config.ARGB_8888)
        Canvas(cover).apply {
            drawColor(Color.BLUE)
            drawRect(0f, 0f, 60f, 900f, Paint().apply { color = Color.GREEN })
            drawRect(270f, 0f, 330f, 900f, Paint().apply { color = Color.RED })
        }
        val spine = CoverRepository.spineStrip(cover)
        assertEquals(480, spine.height)
        val expectedW = 600 * CoverRepository.SPINE_STRIP_FRACTION * (480f / 900f)
        assertTrue(abs(spine.width - expectedW) <= 1f)
        assertEquals(Color.RED, spine.getPixel(spine.width / 2, spine.height / 2))
        assertEquals(Color.BLUE, spine.getPixel(2, spine.height / 2))
    }

    @Test
    fun storedSpines_showOnRelaunchWithoutRefetching() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sandbox = File(context.cacheDir, "cover-cache-test-${System.nanoTime()}")
        val paths = StoragePaths(File(sandbox, "files").apply { mkdirs() }, File(sandbox, "cache").apply { mkdirs() })
        val png = ByteArrayOutputStream().also { gradientCover(1000, 1500).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val coverRequests = AtomicInteger()
        val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.path.orEmpty().endsWith("/cover")) {
                        coverRequests.incrementAndGet()
                        MockResponse().setResponseCode(200).setHeader("ETag", "\"c1\"").setBody(Buffer().write(png))
                    } else MockResponse().setResponseCode(404)
            }
            start()
        }
        try {
            fun newRepository(): CoverRepository {
                val client = MediaServerClient(
                    baseUrlProvider = { server.url("/").toString().trimEnd('/') },
                    tokenStore = InMemoryTokenStore(initialPublic = "token"),
                    pageCacheDir = paths.serverPagesCacheDir
                )
                return CoverRepository(paths, BookStorage(context, paths), { null }, client)
            }
            val source = CoverSource.RemoteItem("item-1", ServerLibrary.BOOKS)

            // First launch: fetched once, spine and shelf renditions stored on disk.
            val first = newRepository()
            assertNotNull(first.loadSpine(source))
            assertNotNull(first.loadCover(source, shelfEink = true))
            assertEquals(1, coverRequests.get())
            assertEquals(2, paths.coverRenditionsDir.listFiles().orEmpty().count { it.name.endsWith(".png") })

            // Relaunch: warming puts the spine in memory before the shelf asks, with no network.
            val relaunched = newRepository()
            relaunched.warmSpines()
            val warmed = relaunched.getCachedSpine(source)
            assertNotNull(warmed)
            assertSame(warmed, relaunched.loadSpine(source))
            assertNotNull(relaunched.loadCover(source, shelfEink = true))
            assertEquals(1, coverRequests.get())
        } finally {
            server.shutdown()
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun precacheCatalogCovers_storesCoversWithoutDownloadingFilesAndWorksFullyOffline() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sandbox = File(context.cacheDir, "cover-precache-test-${System.nanoTime()}")
        val paths = StoragePaths(File(sandbox, "files").apply { mkdirs() }, File(sandbox, "cache").apply { mkdirs() })
        val png = ByteArrayOutputStream().also { gradientCover(1000, 1500).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

        val reachable = AtomicBoolean(true)
        val fileDownloadRequests = AtomicInteger(0)
        val coverRequests = AtomicInteger(0)

        val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    if (path.endsWith("/file")) {
                        fileDownloadRequests.incrementAndGet()
                        return MockResponse().setResponseCode(500)
                    }
                    if (path == "/api/items/book-1/cover" || path == "/api/items/manga-2/cover") {
                        coverRequests.incrementAndGet()
                        return MockResponse().setResponseCode(200).setHeader("ETag", "\"v1\"").setBody(Buffer().write(png))
                    }
                    if (path.endsWith("/cover")) {
                        coverRequests.incrementAndGet()
                        return MockResponse().setResponseCode(404)
                    }
                    return MockResponse().setResponseCode(404)
                }
            }
            start()
        }

        val catalog = listOf(
            ServerItemModel(
                id = "book-1", library = ServerLibrary.BOOKS, kind = MediaType.BOOK,
                relPath = "Dune.epub", title = "Dune", format = "epub", readMode = ReadMode.EPUB
            ),
            ServerItemModel(
                id = "txt-nocover", library = ServerLibrary.BOOKS, kind = MediaType.BOOK,
                relPath = "Notes.txt", title = "Notes", format = "txt"
            ),
            // Chapter 1 has no cover (404), Chapter 2 has cover -> series should cache ch2 & remember it
            ServerItemModel(
                id = "manga-1", library = ServerLibrary.MANGA, kind = MediaType.COMIC,
                relPath = "Berserk/Ch 1", title = "Ch 1", format = "images",
                seriesId = "ser-b", seriesName = "Berserk", number = 1.0, readMode = ReadMode.PAGES
            ),
            ServerItemModel(
                id = "manga-2", library = ServerLibrary.MANGA, kind = MediaType.COMIC,
                relPath = "Berserk/Ch 2", title = "Ch 2", format = "images",
                seriesId = "ser-b", seriesName = "Berserk", number = 2.0, readMode = ReadMode.PAGES
            )
        )

        try {
            fun newRepository(): CoverRepository {
                val client = MediaServerClient(
                    baseUrlProvider = { server.url("/").toString().trimEnd('/') },
                    tokenStore = InMemoryTokenStore(initialPublic = "token"),
                    pageCacheDir = paths.serverPagesCacheDir
                )
                return CoverRepository(
                    paths = paths,
                    bookStorage = BookStorage(context, paths),
                    chapterLookup = { null },
                    serverClient = client,
                    serverReachableProvider = { reachable.get() }
                )
            }

            // 1. Online precache fetches covers & builds BOTH spine and shelf renditions, NEVER downloads files!
            val onlineRepo = newRepository()
            onlineRepo.precacheCatalogCovers(catalog, emptyList())
            assertEquals("Book files must never be downloaded by cover cache", 0, fileDownloadRequests.get())
            val stats = onlineRepo.cachedCoverStats()
            assertEquals(2, stats.cachedCoverCount)
            assertTrue(stats.totalBytes > 0L)

            val requestsAfterPrecache = coverRequests.get()

            // 2. Re-running precache skips everything already cached (including negatively cached txt-nocover)
            onlineRepo.precacheCatalogCovers(catalog, emptyList())
            assertEquals(requestsAfterPrecache, coverRequests.get())

            // 3. Simulate app restart completely OFFLINE: server shut down + reachable = false
            reachable.set(false)
            server.shutdown()

            val offlineRepo = newRepository()
            offlineRepo.warmSpines()

            val bookSource = CoverSource.RemoteItem("book-1", ServerLibrary.BOOKS)
            val seriesSource = CoverSource.SeriesFallback(
                "ms:ser-b",
                listOf(
                    CoverSource.RemoteItem("manga-1", ServerLibrary.MANGA),
                    CoverSource.RemoteItem("manga-2", ServerLibrary.MANGA)
                )
            )
            val txtSource = CoverSource.RemoteItem("txt-nocover", ServerLibrary.BOOKS)

            // Spines and shelf covers for BOTH standalone book and manga series load instantly offline!
            assertNotNull("Book spine must load offline", offlineRepo.loadSpine(bookSource))
            assertNotNull("Book shelf cover must load offline", offlineRepo.loadCover(bookSource, shelfEink = true))
            assertNotNull("Series spine must load offline", offlineRepo.loadSpine(seriesSource))
            assertNotNull("Series shelf cover must load offline", offlineRepo.loadCover(seriesSource, shelfEink = true))
            assertNull("Coverless item returns null cleanly offline", offlineRepo.loadSpine(txtSource))

            // Toggling Full-Color Covers while offline derives from locally cached raw art with zero network!
            offlineRepo.setFullColor(true)
            assertNotNull("Full-color spine must derive offline from cached raw art", offlineRepo.loadSpine(bookSource))
            assertNotNull("Full-color shelf cover must derive offline from cached raw art", offlineRepo.loadCover(seriesSource, shelfEink = true))

            assertEquals("No network cover requests allowed while offline", requestsAfterPrecache, coverRequests.get())
            assertFalse(offlineRepo.precacheState.value.isRunning)
        } finally {
            runCatching { server.shutdown() }
            sandbox.deleteRecursively()
        }
    }
}
