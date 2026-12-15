package com.paper.reader

import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.CoverFetchResult
import com.paper.reader.core.network.FeedResponseDto
import com.paper.reader.core.network.ManifestResponseDto
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.network.PaperJson
import com.paper.reader.core.network.ServerException
import com.paper.reader.core.settings.InMemoryTokenStore
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MediaServerClientTests {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var tokenStore: InMemoryTokenStore
    private lateinit var client: MediaServerClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        tokenStore = InMemoryTokenStore(initialPublic = "pub-secret")
        client = MediaServerClient(
            baseUrlProvider = { server.url("/").toString().trimEnd('/') },
            tokenStore = tokenStore,
            pageCacheDir = tempFolder.newFolder("http-cache")
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun pageWidthNormalization_roundsUpToNearest10AndCapsAt2400() {
        assertEquals(1080, MediaServerClient.normalizePageWidthPx(1080))
        assertEquals(1090, MediaServerClient.normalizePageWidthPx(1081))
        assertEquals(2400, MediaServerClient.normalizePageWidthPx(2401))
        assertEquals(2400, MediaServerClient.normalizePageWidthPx(4000))
    }

    @Test
    fun signedEpubUrl_preservesSlashesAndEncodesSegments() {
        val url = MediaServerClient.buildSignedEpubChapterUrl(
            baseServerUrl = "https://paper.ts.net",
            contentsBase = "/signed/abc123/",
            spineHref = "OEBPS/Chapter 1/page one.xhtml"
        )
        assertEquals("https://paper.ts.net/signed/abc123/OEBPS/Chapter%201/page%20one.xhtml", url)
    }

    @Test
    fun feedJsonDecodesNumericStringsAndTombstones() {
        val json = """
            {
              "items": [
                {
                  "id": "i1",
                  "library": "manga",
                  "kind": "comic",
                  "rel_path": "S/Ch 12.5",
                  "series_id": "ser1",
                  "size": 1000,
                  "deleted": false,
                  "seq": 50,
                  "read": "pages",
                  "meta": {
                    "title": "Chapter 12.5",
                    "number": "12.5",
                    "volume": "3",
                    "pages": 24
                  }
                },
                {
                  "id": "i2",
                  "library": "books",
                  "deleted": true,
                  "renamed_to": "i3",
                  "seq": 51
                }
              ],
              "next_since": 51,
              "more": false
            }
        """.trimIndent()
        val parsed = PaperJson.instance.decodeFromString<FeedResponseDto>(json)
        assertEquals(2, parsed.items.size)
        assertEquals(12.5, parsed.items[0].meta?.number)
        assertEquals(3.0, parsed.items[0].meta?.volume)
        assertTrue(parsed.items[1].deleted)
        assertNull(parsed.items[1].meta)
        assertEquals("i3", parsed.items[1].renamedTo)
    }

    @Test
    fun connectionTest_callsUnauthenticatedHealthThenAuthenticatedBooksFeed() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"items":[],"next_since":0,"more":false}"""))

        val result = client.testConnection()
        assertTrue(result.connected)

        val req1 = server.takeRequest()
        assertEquals("/api/health", req1.path)
        assertNull(req1.getHeader("Authorization"))

        val req2 = server.takeRequest()
        assertEquals("/api/items?library=books&since=0&limit=1", req2.path)
        assertEquals("Bearer pub-secret", req2.getHeader("Authorization"))
    }

    @Test
    fun chapterFlaggingEndpoints_postDeleteGetFlagsAndFeedFlagFields() = runTest {
        // 1. POST /api/items/{id}/flag
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        client.submitItemFlag("m-ch1", reason = "Missing pages", note = "Pages 4-8 blank")
        val postReq = server.takeRequest()
        assertEquals("POST", postReq.method)
        assertEquals("/api/items/m-ch1/flag", postReq.path)
        assertEquals("Bearer pub-secret", postReq.getHeader("Authorization"))
        val body = postReq.body.readUtf8()
        assertTrue(body.contains("Missing pages"))
        assertTrue(body.contains("Pages 4-8 blank"))

        // 2. DELETE /api/items/{id}/flag
        server.enqueue(MockResponse().setResponseCode(204))
        client.clearItemFlag("m-ch1")
        val delReq = server.takeRequest()
        assertEquals("DELETE", delReq.method)
        assertEquals("/api/items/m-ch1/flag", delReq.path)
        assertEquals("Bearer pub-secret", delReq.getHeader("Authorization"))

        // 3. GET /api/flags (wrapped object format)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"flags":[{"item_id":"m-ch1","reason":"Wrong chapter","note":"Duplicate of ch 2","flagged_at":1790000000}]}"""
            )
        )
        val wrapped = client.fetchAllServerFlags()
        assertNotNull(wrapped)
        assertEquals(1, wrapped!!.size)
        assertEquals("m-ch1", wrapped[0].resolvedItemId)
        assertEquals("Wrong chapter — Duplicate of ch 2", wrapped[0].combinedReason)
        assertEquals("/api/flags", server.takeRequest().path)

        // 4. GET /api/flags (bare JSON array format)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """[{"id":"m-ch2","reason":"Blurry / low quality"}]"""
            )
        )
        val bare = client.fetchAllServerFlags()
        assertNotNull(bare)
        assertEquals(1, bare!!.size)
        assertEquals("m-ch2", bare[0].resolvedItemId)
        assertEquals("Blurry / low quality", bare[0].combinedReason)
        server.takeRequest()

        // 5. GET /api/flags returning 404 returns null cleanly (graceful fallback)
        server.enqueue(MockResponse().setResponseCode(404))
        assertNull(client.fetchAllServerFlags())
        server.takeRequest()

        // 6. Feed JSON with optional server flag fields
        val flaggedFeedJson = """
            {
              "items": [
                {
                  "id": "m-ch9",
                  "library": "manga",
                  "kind": "comic",
                  "rel_path": "S/Ch 9",
                  "flagged": true,
                  "flag_reason": "Pages out of order",
                  "flagged_at": 1790000123
                }
              ],
              "next_since": 9,
              "more": false
            }
        """.trimIndent()
        val parsed = PaperJson.instance.decodeFromString<FeedResponseDto>(flaggedFeedJson)
        assertEquals(true, parsed.items.first().flagged)
        assertEquals("Pages out of order", parsed.items.first().flagReason)
        assertEquals(1790000123L, parsed.items.first().flaggedAt)
    }

    @Test
    fun coverConditionalRevalidation_handles304AndFresh() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("ETag", "\"v1\"")
                .setBody(Buffer().write(byteArrayOf(1, 2, 3, 4)))
        )
        val first = client.fetchCover("item1", ServerLibrary.BOOKS)
        assertTrue(first is CoverFetchResult.Fresh)
        assertEquals("\"v1\"", (first as CoverFetchResult.Fresh).etag)

        server.enqueue(MockResponse().setResponseCode(304))
        val second = client.fetchCover("item1", ServerLibrary.BOOKS, etag = "\"v1\"")
        assertTrue(second is CoverFetchResult.NotModified)
        val secondReq = server.takeRequest()
        val condReq = server.takeRequest()
        assertEquals("\"v1\"", condReq.getHeader("If-None-Match"))
        assertEquals("/api/items/item1/cover", secondReq.path)
    }

    @Test
    fun resumableDownload_appendsOn206_restartsOn200_discardsOversized_andVerifiesFinalSize() = runTest {
        val payload = "0123456789ABCDEF".toByteArray() // 16 bytes
        val dest = File(tempFolder.root, "downloads/book.cbz")
        val part = File(dest.parentFile, "book.cbz.part")
        dest.parentFile!!.mkdirs()

        // 1. Existing 6-byte partial -> sends Range: bytes=6- and appends on 206
        part.writeBytes(payload.copyOfRange(0, 6))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setBody(Buffer().write(payload.copyOfRange(6, 16)))
        )
        client.downloadFileResumable("b1", ServerLibrary.MANGA, dest, expectedSize = 16L) { _, _ -> }
        val rangeReq = server.takeRequest()
        assertEquals("bytes=6-", rangeReq.getHeader("Range"))
        assertArrayEquals(payload, dest.readBytes())
        assertFalse(part.exists())

        // 2. Server returns 200 to a Range request -> truncates and replaces cleanly
        dest.delete()
        part.writeBytes("OLD_PART".toByteArray())
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(Buffer().write(payload))
        )
        client.downloadFileResumable("b1", ServerLibrary.MANGA, dest, expectedSize = 16L) { _, _ -> }
        server.takeRequest()
        assertArrayEquals(payload, dest.readBytes())

        // 3. Oversized partial (> expectedSize) is discarded and downloaded fresh without Range
        dest.delete()
        part.writeBytes("WAY_TOO_LARGE_PARTIAL_CONTENT_BYTES".toByteArray())
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(Buffer().write(payload))
        )
        client.downloadFileResumable("b1", ServerLibrary.MANGA, dest, expectedSize = 16L) { _, _ -> }
        val freshReq = server.takeRequest()
        assertNull(freshReq.getHeader("Range"))
        assertArrayEquals(payload, dest.readBytes())

        // 4. Truncated response leaves .part intact and throws IncompleteDownload (does NOT mark offline)
        dest.delete()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(Buffer().write(payload.copyOfRange(0, 8)))
        )
        try {
            client.downloadFileResumable("b1", ServerLibrary.MANGA, dest, expectedSize = 16L) { _, _ -> }
            fail("Expected IncompleteDownload")
        } catch (e: ServerException.IncompleteDownload) {
            assertFalse(e.affectsGlobalReachability)
            assertTrue(part.exists())
            assertEquals(8L, part.length())
            assertFalse(dest.exists())
        }
    }

    @Test
    fun errorClassification_502and401AffectReachability_404DoesNot() = runTest {
        server.enqueue(MockResponse().setResponseCode(502))
        try {
            client.fetchFeedPage(ServerLibrary.BOOKS, 0L)
            fail("Expected ServerClosed")
        } catch (e: ServerException.ServerClosed) {
            assertTrue(e.affectsGlobalReachability)
        }

        server.enqueue(MockResponse().setResponseCode(401))
        try {
            client.fetchFeedPage(ServerLibrary.BOOKS, 0L)
            fail("Expected Unauthorized")
        } catch (e: ServerException.Unauthorized) {
            assertTrue(e.affectsGlobalReachability)
        }

        server.enqueue(MockResponse().setResponseCode(404))
        try {
            client.fetchManifest("missing", ServerLibrary.BOOKS)
            fail("Expected NotFound")
        } catch (e: ServerException.NotFound) {
            assertFalse(e.affectsGlobalReachability)
        }
    }

    @Test
    fun manifestJsonDecodesFlexibleRealWorldServerShapes() {
        // 1. Manga manifest with missing item_id, null mode/format, unindexed pages, string dims, float expires, null contents
        val mangaJson = """
            {
              "id": "manga-ch-1",
              "format": null,
              "mode": null,
              "page_count": "2",
              "pages": [
                { "name": "001.jpg", "w": 800, "h": 1200 },
                { "name": "002.jpg", "width": "1000", "height": "1500" }
              ],
              "links": {
                "expires": 1790000000.42,
                "base": "/signed",
                "contents": null
              }
            }
        """.trimIndent()
        val m1 = PaperJson.instance.decodeFromString<ManifestResponseDto>(mangaJson)
        assertEquals("manga-ch-1", m1.resolvedItemId)
        assertEquals(2, m1.resolvedPageCount)
        assertEquals(0, m1.pages!![0].index)
        assertEquals(800.0 / 1200.0, m1.pages!![0].aspectRatio.toDouble(), 0.01)
        assertEquals(1790000000L, m1.links?.expires)

        // 2. Pages as plain filename array
        val stringPagesJson = """
            { "item_id": "m2", "pages": ["p1.jpg", "p2.jpg", "p3.jpg"] }
        """.trimIndent()
        val m2 = PaperJson.instance.decodeFromString<ManifestResponseDto>(stringPagesJson)
        assertEquals(3, m2.resolvedPageCount)
        assertEquals("p2.jpg", m2.pages!![1].name)

        // 3. Pages as integer count
        val intPagesJson = """
            { "item_id": "m3", "pages": 15 }
        """.trimIndent()
        val m3 = PaperJson.instance.decodeFromString<ManifestResponseDto>(intPagesJson)
        assertEquals(15, m3.resolvedPageCount)

        // 4. EPUB manifest with ISO-8601 expires and nullable linear flag
        val epubJson = """
            {
              "item_id": "ep1",
              "mode": "epub",
              "epub": {
                "opf": "content.opf",
                "spine": [
                  { "href": "ch1.xhtml", "linear": null },
                  { "href": "notes.xhtml", "linear": false },
                  { "href": "ch2.xhtml", "linear": "true" }
                ]
              },
              "links": {
                "expires": "2026-12-01T00:00:00Z",
                "contents": "/signed/ep1/"
              }
            }
        """.trimIndent()
        val m4 = PaperJson.instance.decodeFromString<ManifestResponseDto>(epubJson)
        assertEquals(listOf("ch1.xhtml", "ch2.xhtml"), m4.epub!!.linearSpine.map { it.href })
        assertTrue((m4.links?.expires ?: 0L) > 1700000000L)
    }
}
