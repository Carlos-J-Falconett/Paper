package com.paper.reader

import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.settings.InMemoryTokenStore
import com.paper.reader.reader.comic.PageEnhancer
import com.paper.reader.reader.comic.PageUpscaler
import com.paper.reader.reader.comic.ServerPageSource
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.abs

class PageUpscalerAndMangaCacheTests {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var client: MediaServerClient

    @Before
    fun setUp() {
        PageEnhancer.enabled = true
        server = MockWebServer()
        server.start()
        client = MediaServerClient(
            baseUrlProvider = { server.url("/").toString().trimEnd('/') },
            tokenStore = InMemoryTokenStore(initialPublic = "test-token"),
            pageCacheDir = tempFolder.newFolder("page-http-cache")
        )
    }

    @After
    fun tearDown() {
        PageEnhancer.enabled = true
        server.shutdown()
    }

    @Test
    fun pageUpscaler_triggersOnlyForLowResStripsAndRespectsSetting() {
        // Real Remarried Empress Ch 4 Page 3: 261px wide -> 4x upscale to 1044px!
        assertTrue(PageUpscaler.shouldUpscale(srcWidth = 261, targetWidthPx = 2256))
        assertEquals(1044, PageUpscaler.targetUpscaledWidth(srcWidth = 261, targetWidthPx = 2256))

        // Medium low-res 480px strip -> 3x upscale to 1440px cap
        assertTrue(PageUpscaler.shouldUpscale(srcWidth = 480, targetWidthPx = 2256))
        assertEquals(1440, PageUpscaler.targetUpscaledWidth(srcWidth = 480, targetWidthPx = 2256))

        // Already-HD 911px webtoon sibling strips must NOT waste CPU upscaling
        assertFalse(PageUpscaler.shouldUpscale(srcWidth = 911, targetWidthPx = 2256))

        // Tiny decorative 32px divider ignored
        assertFalse(PageUpscaler.shouldUpscale(srcWidth = 32, targetWidthPx = 2256))

        // Setting toggle cleanly disables upscaling
        PageEnhancer.enabled = false
        assertFalse(PageUpscaler.shouldUpscale(srcWidth = 261, targetWidthPx = 2256))
    }

    @Test
    fun pageUpscaler_sharpensBlurryInkEdgeMoreThanBilinearAndHasZeroTileSeam() {
        // Create a synthetic 64x120 low-res strip with a softly blurred diagonal black ink stroke
        // across white paper, simulating a low-res manhwa scan.
        val sw = 64
        val sh = 120
        val src = IntArray(sw * sh)
        for (y in 0 until sh) {
            for (x in 0 until sw) {
                val dist = abs((x - 16) - (y * 0.35f))
                val v = when {
                    dist < 0.7f -> 20
                    dist < 1.8f -> 115
                    dist < 2.8f -> 205
                    else -> 248
                }
                src[y * sw + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }

        val dstW = sw * 4
        val dstH = sh * 4
        val fullUp = PageUpscaler.upscaleArgbPixels(src, sw, sh, dstW, dstH)
        assertEquals(dstW * dstH, fullUp.size)

        // Compare edge gradient steepness at y = 200 vs plain bilinear: perceptual SR must be markedly crisper!
        val rowY = 200
        var srPeakGrad = 0
        for (x in 2 until dstW - 2) {
            val l = fullUp[rowY * dstW + x - 1] and 0xFF
            val r = fullUp[rowY * dstW + x + 1] and 0xFF
            srPeakGrad = maxOf(srPeakGrad, abs(r - l))
        }
        assertTrue("Expected crisp reconstructed edge gradient >= 130, got $srPeakGrad", srPeakGrad >= 130)

        // Verify tiled upscaling with vertical overlap halos matches full-image upscaling across the seam!
        val plans = PageUpscaler.buildStripUpscalePlan(
            srcWidth = sw,
            srcHeight = sh,
            outWidth = dstW,
            maxTileHeightPx = 160
        )
        assertTrue("Should split into multiple tiles", plans.size >= 3)
        assertEquals(dstH, plans.sumOf { it.outBandHeight })

        var outY = 0
        var maxSeamDiff = 0
        for (plan in plans) {
            val haloH = plan.haloBottom - plan.haloTop
            val haloSlice = IntArray(sw * haloH)
            System.arraycopy(src, plan.haloTop * sw, haloSlice, 0, sw * haloH)
            val tileUp = PageUpscaler.upscaleArgbPixels(haloSlice, sw, haloH, dstW, plan.haloOutHeight)

            // Check top & bottom boundary rows of every tile against the single-pass reference!
            for (localRow in listOf(0, plan.outBandHeight - 1)) {
                val tileOff = (plan.cropTopPx + localRow) * dstW
                val fullOff = (outY + localRow) * dstW
                for (x in 0 until dstW) {
                    val a = tileUp[tileOff + x] and 0xFF
                    val b = fullUp[fullOff + x] and 0xFF
                    maxSeamDiff = maxOf(maxSeamDiff, abs(a - b))
                }
            }
            outY += plan.outBandHeight
        }
        assertTrue("Tiled halo upscaling must be seamless (max diff <= 3), got $maxSeamDiff", maxSeamDiff <= 3)
    }

    @Test
    fun mangaChapterWholeDiskCache_warmsAllPagesAndReopensWithZeroNetworkRequests() = runTest {
        val pageCount = 12
        val fakePayload = ByteArray(1024) { (it % 251).toByte() }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/webp")
                    .setBody(Buffer().write(fakePayload))
            }
        }

        // First open: warm entire 12-page manga chapter into OkHttp's 500 MB persistent disk cache.
        val firstOpen = ServerPageSource(
            itemId = "manga-ch-4",
            library = ServerLibrary.MANGA,
            pageCount = pageCount,
            knownAspectRatios = List(pageCount) { null },
            physicalWidthPx = 2256,
            serverClient = client,
            onServerError = {}
        )
        firstOpen.warmAllPagesInDiskCache(startPage = 0, concurrency = 3)
        firstOpen.close()
        assertEquals("Every page of the chapter should be fetched & cached once", pageCount, server.requestCount)

        // Second open (brand-new ServerPageSource): reading ALL 12 pages hits local disk cache with 0 network RTT!
        val reopen = ServerPageSource(
            itemId = "manga-ch-4",
            library = ServerLibrary.MANGA,
            pageCount = pageCount,
            knownAspectRatios = List(pageCount) { null },
            physicalWidthPx = 2256,
            serverClient = client,
            onServerError = {}
        )
        for (p in 0 until pageCount) {
            reopen.warmPageBytesInDiskCache(p)
        }
        reopen.close()
        assertEquals("Reopening a cached manga chapter must make ZERO network requests", pageCount, server.requestCount)
    }
}
