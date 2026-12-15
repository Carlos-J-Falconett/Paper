package com.paper.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.settings.InMemoryTokenStore
import com.paper.reader.core.storage.StreamedBookDiskCache
import com.paper.reader.reader.epub.EPUB_LINK_TAG
import com.paper.reader.reader.epub.EpubBlock
import com.paper.reader.reader.epub.EpubXhtmlParser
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NativeEpubAndBookCacheTests {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var client: MediaServerClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = MediaServerClient(
            baseUrlProvider = { server.url("/").toString().trimEnd('/') },
            tokenStore = InMemoryTokenStore(initialPublic = "test-token"),
            pageCacheDir = tempFolder.newFolder("http-cache")
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun epubXhtmlParser_parsesProseFormattingEntitiesAndAnchors() {
        val html = """
            <?xml version="1.0" encoding="utf-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml">
              <head><title>Chapter 1</title><style>body { color: black; }</style></head>
              <body>
                <h1 id="ch1">Chapter 1: The Seventh Loop</h1>
                <p>Rishe paused&mdash;<em>never again</em>, she thought&hellip;</p>
                <p>Tom & Jerry met <span class="italic">quietly</span> with <strong>resolve</strong>.</p>
                <hr/>
                <blockquote><p>&ldquo;Welcome to Galkhein.&rdquo;</p></blockquote>
              </body>
            </html>
        """.trimIndent()

        val parsed = EpubXhtmlParser.parse(
            spineIndex = 4,
            chapterHref = "OEBPS/Text/ch01.xhtml",
            htmlBytes = html.toByteArray(Charsets.UTF_8),
            linkColor = Color(0xFF4DB6AC)
        )

        assertEquals("Chapter 1: The Seventh Loop", parsed.title)
        assertFalse(parsed.isSingleImageChapter)
        assertEquals(5, parsed.blocks.size)

        val h1 = parsed.blocks[0] as EpubBlock.Heading
        assertEquals(1, h1.level)
        assertTrue("ch1" in h1.anchorIds)
        assertEquals("Chapter 1: The Seventh Loop", h1.text.text)

        val p1 = parsed.blocks[1] as EpubBlock.Paragraph
        assertEquals("Rishe paused—never again, she thought…", p1.text.text)
        assertTrue(p1.text.spanStyles.any { it.item.fontStyle == FontStyle.Italic })

        val p2 = parsed.blocks[2] as EpubBlock.Paragraph
        assertEquals("Tom & Jerry met quietly with resolve.", p2.text.text)
        assertTrue(p2.text.spanStyles.any { it.item.fontStyle == FontStyle.Italic })
        assertTrue(p2.text.spanStyles.any { it.item.fontWeight == FontWeight.SemiBold })

        assertTrue(parsed.blocks[3] is EpubBlock.SceneBreak)

        val quote = parsed.blocks[4] as EpubBlock.Paragraph
        assertTrue(quote.isQuote)
        assertEquals("“Welcome to Galkhein.”", quote.text.text)
    }

    @Test
    fun epubXhtmlParser_promotesSvgCoverAndColorInsertGalleryToFullImages() {
        val coverXhtml = """
            <html xmlns="http://www.w3.org/1999/xhtml">
              <body>
                <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink">
                  <image width="1200" height="1800" xlink:href="../Images/cover%20art.jpg"/>
                </svg>
              </body>
            </html>
        """.trimIndent()

        val cover = EpubXhtmlParser.parse(
            spineIndex = 0,
            chapterHref = "OEBPS/Text/cover.xhtml",
            htmlBytes = coverXhtml.toByteArray(Charsets.UTF_8),
            linkColor = Color(0xFF4DB6AC)
        )
        assertTrue(cover.isSingleImageChapter)
        assertEquals(1, cover.blocks.size)
        val fullCover = cover.blocks.first() as EpubBlock.FullImage
        assertEquals("OEBPS/Images/cover art.jpg", fullCover.archiveHref)

        val galleryXhtml = """
            <html><body>
              <div><img src="../Images/insert1.jpg" alt="Insert 1"/></div>
              <div><img src="../Images/insert2.jpg" alt="Insert 2"/></div>
            </body></html>
        """.trimIndent()
        val gallery = EpubXhtmlParser.parse(
            spineIndex = 2,
            chapterHref = "OEBPS/Text/inserts.xhtml",
            htmlBytes = galleryXhtml.toByteArray(Charsets.UTF_8),
            linkColor = Color(0xFF4DB6AC)
        )
        assertEquals(2, gallery.blocks.size)
        assertEquals("OEBPS/Images/insert1.jpg", (gallery.blocks[0] as EpubBlock.FullImage).archiveHref)
        assertEquals("OEBPS/Images/insert2.jpg", (gallery.blocks[1] as EpubBlock.FullImage).archiveHref)
    }

    @Test
    fun epubXhtmlParser_resolvesClickableTocLinksWithColorAndFragments() {
        val linkColor = Color(0xFF4DB6AC)
        val tocXhtml = """
            <html><body>
              <h1>Table of Contents</h1>
              <p><a href="ch01.xhtml#start">Chapter 1</a></p>
              <p><a href="../Text/ch02.xhtml">Chapter 2</a></p>
            </body></html>
        """.trimIndent()

        val toc = EpubXhtmlParser.parse(
            spineIndex = 1,
            chapterHref = "OEBPS/Text/toc.xhtml",
            htmlBytes = tocXhtml.toByteArray(Charsets.UTF_8),
            linkColor = linkColor
        )
        assertEquals(3, toc.blocks.size)
        val ch1 = toc.blocks[1] as EpubBlock.Paragraph
        assertTrue(ch1.isLinkLine)
        val ch1Ann = ch1.text.getStringAnnotations(EPUB_LINK_TAG, 0, ch1.text.length)
        assertEquals(1, ch1Ann.size)
        assertEquals("OEBPS/Text/ch01.xhtml#start", ch1Ann.first().item)
        assertTrue(ch1.text.spanStyles.any { it.item.color == linkColor })

        val ch2 = toc.blocks[2] as EpubBlock.Paragraph
        val ch2Ann = ch2.text.getStringAnnotations(EPUB_LINK_TAG, 0, ch2.text.length)
        assertEquals("OEBPS/Text/ch02.xhtml", ch2Ann.first().item)
    }

    @Test
    fun streamedBookDiskCache_cachesOnceAndEvictsLruBeyondBudget() = runTest {
        val cacheDir = tempFolder.newFolder("streamed-books")
        val cache = StreamedBookDiskCache(
            cacheDir = cacheDir,
            serverClient = client,
            maxCacheBytes = 1024L
        )

        val book1Bytes = ByteArray(600) { (it % 127).toByte() }
        val book2Bytes = ByteArray(600) { ((it + 33) % 127).toByte() }

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(Buffer().write(book1Bytes))
        )

        val cached1 = cache.getOrCacheBook(
            itemId = "book-1",
            library = ServerLibrary.BOOKS,
            extension = "epub",
            expectedSize = book1Bytes.size.toLong()
        )
        assertNotNull(cached1)
        assertArrayEquals(book1Bytes, cached1!!.readBytes())
        assertEquals(1, server.requestCount)

        // Second call must hit local cache with ZERO additional network requests.
        val cached1Again = cache.getOrCacheBook(
            itemId = "book-1",
            library = ServerLibrary.BOOKS,
            extension = "epub",
            expectedSize = book1Bytes.size.toLong()
        )
        assertEquals(cached1.absolutePath, cached1Again?.absolutePath)
        assertEquals(1, server.requestCount)

        // Mismatched expectedSize must return null on fast lookup.
        assertNull(cache.getCachedFile("book-1", "epub", expectedSize = 999L))

        // Age book-1 mtime so LRU clearly evicts it when book-2 pushes total over 1024 bytes.
        cached1.setLastModified(System.currentTimeMillis() - 60_000L)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(Buffer().write(book2Bytes))
        )

        val cached2 = cache.getOrCacheBook(
            itemId = "book-2",
            library = ServerLibrary.BOOKS,
            extension = "pdf",
            expectedSize = book2Bytes.size.toLong()
        )
        assertNotNull(cached2)
        assertTrue(cached2!!.isFile)
        assertFalse("Oldest book should be evicted once cache budget is exceeded", File(cached1.absolutePath).exists())

        // Oversized books (> MAX_SINGLE_BOOK_BYTES) return null without downloading.
        val tooBig = cache.getOrCacheBook(
            itemId = "giant-book",
            library = ServerLibrary.BOOKS,
            extension = "pdf",
            expectedSize = StreamedBookDiskCache.MAX_SINGLE_BOOK_BYTES + 1L
        )
        assertNull(tooBig)
        assertEquals(2, server.requestCount)
    }
}
