package com.paper.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.paper.reader.core.database.ChapterEntity
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.MediaType
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Full UI & end-to-end on-device test on Android 17 exercising EVERY non-private screen & reader,
 * capturing screenshots of each screen for visual inspection.
 */
@RunWith(AndroidJUnit4::class)
class PaperUiEndToEndTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private lateinit var app: PaperApplication
    private lateinit var mockServer: MockWebServer

    private lateinit var pagePng1: ByteArray
    private lateinit var pagePng2: ByteArray
    private lateinit var pagePng3: ByteArray
    private lateinit var cbzPayload: ByteArray

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext<Context>() as PaperApplication
        pagePng1 = makePagePng(600, 900, Color.rgb(185, 85, 65), "MANGA PAGE 1")
        pagePng2 = makePagePng(600, 900, Color.rgb(52, 102, 100), "MANGA PAGE 2")
        pagePng3 = makePagePng(600, 900, Color.rgb(78, 102, 136), "MANGA PAGE 3")
        cbzPayload = makeCbzBytes(listOf("page1.png" to pagePng1, "page2.png" to pagePng2, "page10.png" to pagePng3))

        mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/api/health" -> MockResponse().setResponseCode(200).setBody("""{"status":"ok"}""")
                    path.startsWith("/api/items?library=books") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "items": [
                            {
                              "id": "srv-epub-1",
                              "library": "books",
                              "kind": "book",
                              "rel_path": "Classics/Streamed Odyssey.epub",
                              "size": 12000,
                              "deleted": false,
                              "seq": 1,
                              "read": "epub",
                              "meta": {
                                "title": "Streamed Odyssey",
                                "author": "Homer",
                                "format": "epub",
                                "pages": 2
                              }
                            }
                          ],
                          "next_since": 1,
                          "more": false
                        }
                        """.trimIndent()
                    )
                    path.startsWith("/api/items?library=manga") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "items": [
                            {
                              "id": "srv-manga-1",
                              "library": "manga",
                              "kind": "comic",
                              "rel_path": "Berserk/Ch 01",
                              "series_id": "ser-berserk",
                              "size": ${cbzPayload.size},
                              "deleted": false,
                              "seq": 10,
                              "read": "pages",
                              "meta": {
                                "title": "The Black Swordsman",
                                "author": "Kentaro Miura",
                                "format": "images",
                                "series": "Berserk",
                                "number": "1",
                                "number_type": "chapter",
                                "volume": "1",
                                "chapter_title": "The Black Swordsman",
                                "pages": 3
                              }
                            },
                            {
                              "id": "srv-manga-2",
                              "library": "manga",
                              "kind": "comic",
                              "rel_path": "Berserk/Ch 02",
                              "series_id": "ser-berserk",
                              "size": ${cbzPayload.size},
                              "deleted": false,
                              "seq": 11,
                              "read": "pages",
                              "meta": {
                                "title": "The Brand",
                                "author": "Kentaro Miura",
                                "format": "images",
                                "series": "Berserk",
                                "number": 2,
                                "number_type": "chapter",
                                "volume": 1,
                                "chapter_title": "The Brand",
                                "pages": 3
                              }
                            }
                          ],
                          "next_since": 11,
                          "more": false
                        }
                        """.trimIndent()
                    )
                    path == "/api/items/srv-manga-1/manifest" || path == "/api/items/srv-manga-2/manifest" -> {
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "item_id": "srv-manga-1",
                              "format": null,
                              "mode": "pages",
                              "page_count": 3,
                              "pages": [
                                { "name": "001.png", "width": 600, "height": 900 },
                                { "index": 1, "name": "002.png", "width": 600, "height": 900 },
                                { "index": 2, "name": "003.png", "width": 600, "height": 900 }
                              ],
                              "links": { "expires": 1890000000.5, "contents": null }
                            }
                            """.trimIndent()
                        )
                    }
                    path.startsWith("/api/items/srv-manga-1/pages/0") || path.startsWith("/api/items/srv-manga-2/pages/0") ->
                        MockResponse().setResponseCode(200).addHeader("Content-Type", "image/png").setBody(Buffer().write(pagePng1))
                    path.startsWith("/api/items/srv-manga-1/pages/1") || path.startsWith("/api/items/srv-manga-2/pages/1") ->
                        MockResponse().setResponseCode(200).addHeader("Content-Type", "image/png").setBody(Buffer().write(pagePng2))
                    path.startsWith("/api/items/srv-manga-1/pages/2") || path.startsWith("/api/items/srv-manga-2/pages/2") ->
                        MockResponse().setResponseCode(200).addHeader("Content-Type", "image/png").setBody(Buffer().write(pagePng3))
                    path == "/api/items/srv-manga-1/file" ->
                        MockResponse().setResponseCode(200).setBody(Buffer().write(cbzPayload))
                    path == "/api/items/srv-epub-1/manifest" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "item_id": "srv-epub-1",
                          "format": "epub",
                          "mode": "epub",
                          "epub": {
                            "opf": "OEBPS/content.opf",
                            "spine": [
                              { "href": "ch1.xhtml", "media_type": "application/xhtml+xml", "linear": true },
                              { "href": "ch2.xhtml", "media_type": "application/xhtml+xml", "linear": true }
                            ]
                          },
                          "links": {
                            "expires": 1990000000,
                            "contents": "/signed/epub1/"
                          }
                        }
                        """.trimIndent()
                    )
                    path == "/signed/epub1/ch1.xhtml" -> MockResponse().setResponseCode(200)
                        .addHeader("Content-Type", "application/xhtml+xml")
                        .setBody("<html><body><h1>Streamed Odyssey</h1><p>Sing in me, Muse, of the streamed server EPUB.</p></body></html>")
                    path == "/signed/epub1/ch2.xhtml" -> MockResponse().setResponseCode(200)
                        .addHeader("Content-Type", "application/xhtml+xml")
                        .setBody("<html><body><h1>Chapter Two</h1><p>Second streamed spine chapter.</p></body></html>")
                    path.endsWith("/cover") -> MockResponse().setResponseCode(200)
                        .addHeader("Content-Type", "image/png")
                        .addHeader("ETag", "\"cov-v1\"")
                        .setBody(Buffer().write(pagePng2))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        mockServer.start()

        runBlocking {
            val container = app.container
            seedLocalBooks(container)
            // Seed server catalog via MockWebServer (localhost)
            container.preferencesStore.setMediaServerUrl(mockServer.url("/").toString().trimEnd('/'))
            container.tokenStore.setPublicToken("qa-public-token")
            container.catalogRepository.syncCatalog()
        }
    }

    @After
    fun tearDown() {
        runCatching { mockServer.shutdown() }
    }

    @Test
    fun endToEndWalkthrough_allCoreFeatures() {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Library").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        captureShot("qa_01_shelf.png")

        // 1. Verify Shelf screen shows Library, All/Books/Manga (NO Private tab!)
        composeRule.onNodeWithText("Library").assertIsDisplayed()
        composeRule.onNodeWithText("All").assertIsDisplayed()
        composeRule.onNodeWithText("Books").assertIsDisplayed()
        composeRule.onNodeWithText("Manga").assertIsDisplayed()
        assertTrue("Private tab must be hidden while locked", composeRule.onAllNodesWithText("Private").fetchSemanticsNodes().isEmpty())

        // Filter switches cleanly
        composeRule.onNodeWithText("Books").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Manga").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("All").performClick()
        composeRule.waitForIdle()

        // 2. Open PDF book via spine -> pull-out sheet -> Open -> verify 1 of 4 -> toggle Night Light
        composeRule.onNode(hasContentDescription("Local Test PDF", substring = true)).performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("Open").fetchSemanticsNodes().isNotEmpty()
        }
        captureShot("qa_02_pullout.png")
        composeRule.onNodeWithText("Open").performClick()
        composeRule.waitUntil(6_000) {
            composeRule.onAllNodesWithText("1 of 4").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Reader options").performClick()
        composeRule.onNodeWithText("Night Light Off").performClick()
        composeRule.waitForIdle()
        captureShot("qa_03_pdf_reader.png")
        // Turn Night Light back off for crisp subsequent shots
        composeRule.onNodeWithContentDescription("Reader options").performClick()
        composeRule.onNodeWithText("✓ Night Light On").performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(4_000) {
            composeRule.onAllNodesWithText("Library").fetchSemanticsNodes().isNotEmpty()
        }

        // 3. Open TXT book -> verify pagination & ornament
        composeRule.onNode(hasContentDescription("Local Test Story", substring = true)).performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("Open").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Open").performClick()
        composeRule.waitUntil(6_000) {
            composeRule.onAllNodesWithText("1 of ", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        captureShot("qa_04_text_reader.png")
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(4_000) {
            composeRule.onAllNodesWithText("Library").fetchSemanticsNodes().isNotEmpty()
        }

        // 4. Open CBZ comic -> verify 1 of 3 & RTL direction option
        composeRule.onNode(hasContentDescription("Local Test Manga", substring = true)).performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("Open").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Open").performClick()
        composeRule.waitUntil(6_000) {
            composeRule.onAllNodesWithText("1 of 3").fetchSemanticsNodes().isNotEmpty()
        }
        captureShot("qa_05_cbz_reader.png")
        composeRule.onNodeWithContentDescription("Reader options").performClick()
        composeRule.onNodeWithText("✓ Direction: Right to Left").assertIsDisplayed()
        composeRule.onNodeWithText("Direction: Top to Bottom").performClick()
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(4_000) {
            composeRule.onAllNodesWithText("Library").fetchSemanticsNodes().isNotEmpty()
        }

        // 5. Open Local EPUB -> verify Chapter 1 of 2 -> Next chapter -> Chapter 2 of 2
        composeRule.onNode(hasContentDescription("Local Test EPUB", substring = true)).performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("Open").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Open").performClick()
        composeRule.waitUntil(6_000) {
            composeRule.onAllNodesWithText("Chapter 1 of 2").fetchSemanticsNodes().isNotEmpty()
        }
        captureShot("qa_06_epub_reader.png")
        composeRule.onNodeWithContentDescription("Next chapter").performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("Chapter 2 of 2").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(4_000) {
            composeRule.onAllNodesWithText("Library").fetchSemanticsNodes().isNotEmpty()
        }

        // 6. Open Server Manga Series -> Contents Screen -> Streamed Manga Pages Reader!
        val berserkNodes = composeRule.onAllNodes(hasContentDescription("Berserk", substring = true)).fetchSemanticsNodes()
        if (berserkNodes.isNotEmpty()) {
            composeRule.onNode(hasContentDescription("Berserk", substring = true)).performClick()
            composeRule.waitUntil(3_000) {
                composeRule.onAllNodesWithText("Contents").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Contents").performClick()
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("CONTENTS").fetchSemanticsNodes().isNotEmpty()
            }
            captureShot("qa_07_manga_contents.png")
            // Tap Chapter 1 -> should stream pages cleanly with ZERO JSON error!
            composeRule.onNodeWithText("Ch. 1").performClick()
            composeRule.waitUntil(6_000) {
                composeRule.onAllNodesWithText("1 of 3").fetchSemanticsNodes().isNotEmpty()
            }
            captureShot("qa_08_stream_manga.png")
            composeRule.onNodeWithContentDescription("Back").performClick()
            composeRule.waitUntil(3_000) {
                composeRule.onAllNodesWithText("CONTENTS").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("Shelf").performClick()
            composeRule.waitUntil(3_000) {
                composeRule.onAllNodesWithText("Library").fetchSemanticsNodes().isNotEmpty()
            }
        }

        // 7. Create a New Series -> Add Existing book -> verify SeriesDetailScreen
        composeRule.onNodeWithContentDescription("Add books or series").performClick()
        composeRule.onNodeWithText("New Series").performClick()
        composeRule.onNodeWithText("Series Name").performTextInput("QA Series")
        composeRule.onNodeWithText("Create").performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("Import into Series").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Add Existing").performClick()
        composeRule.onAllNodesWithText("Local Test PDF").onFirst().performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("Local Test PDF").fetchSemanticsNodes().isNotEmpty()
        }
        captureShot("qa_09_series_detail.png")
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("Library").fetchSemanticsNodes().isNotEmpty()
        }

        // 8. Reading tab
        composeRule.onNodeWithText("Reading").performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("CONTINUE READING").fetchSemanticsNodes().isNotEmpty()
        }
        captureShot("qa_10_reading_tab.png")

        // 9. Settings tab & Server Browser & Manage Downloads & Flagged Chapters
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("MEDIA SERVER").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue("PRIVATE section must not exist", composeRule.onAllNodesWithText("PRIVATE").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("Flagged Chapters").performScrollTo().assertIsDisplayed()
        captureShot("qa_11_settings.png")

        composeRule.onNodeWithText("Browse Server").performScrollTo().performClick()
        composeRule.waitUntil(4_000) {
            composeRule.onAllNodesWithText("Media Server").fetchSemanticsNodes().isNotEmpty()
        }
        captureShot("qa_12_server_browser.png")
        composeRule.onNodeWithContentDescription("Close server browser").performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("Manage Downloads").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Manage Downloads").performScrollTo().performClick()
        composeRule.waitUntil(3_000) {
            composeRule.onAllNodesWithText("Manage Downloads").fetchSemanticsNodes().isNotEmpty()
        }
        captureShot("qa_13_manage_downloads.png")
    }

    private fun captureShot(fileName: String) {
        runCatching {
            val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
            val dir = File("/sdcard/Download/paper_qa_shots").apply { mkdirs() }
            FileOutputStream(File(dir, fileName)).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
            }
            bmp.recycle()
        }
    }

    private suspend fun seedLocalBooks(container: AppContainer) {
        val dao = container.database.chapterDao()
        val paths = container.storagePaths
        val now = System.currentTimeMillis()

        val pdfId = "ui-test-pdf"
        val pdfDir = paths.chapterBookDir(pdfId).apply { mkdirs() }
        createPdf(File(pdfDir, "sample.pdf"), 4)
        dao.upsert(
            ChapterEntity(
                id = pdfId, title = "Local Test PDF", sortOrder = 0, kind = ChapterKind.PDF.wireName,
                fileNames = listOf("sample.pdf"), lastPosition = 0, pageCount = 4,
                lastOpened = null, addedAt = now, mediaType = MediaType.BOOK.wireName
            )
        )

        val txtId = "ui-test-txt"
        val txtDir = paths.chapterBookDir(txtId).apply { mkdirs() }
        val paragraph = "Warm e-ink paper and crisp literary typography make reading novels a joy on Android. "
        File(txtDir, "story.txt").writeText((1..12).joinToString("\n\n") { "Chapter $it\n${paragraph.repeat(4)}" })
        dao.upsert(
            ChapterEntity(
                id = txtId, title = "Local Test Story", sortOrder = 0, kind = ChapterKind.TEXT.wireName,
                fileNames = listOf("story.txt"), lastPosition = 0, pageCount = 0,
                lastOpened = null, addedAt = now + 1, mediaType = MediaType.BOOK.wireName
            )
        )

        val cbzId = "ui-test-cbz"
        val cbzDir = paths.chapterBookDir(cbzId).apply { mkdirs() }
        File(cbzDir, "manga.cbz").writeBytes(cbzPayload)
        dao.upsert(
            ChapterEntity(
                id = cbzId, title = "Local Test Manga", sortOrder = 0, kind = ChapterKind.CBZ.wireName,
                fileNames = listOf("manga.cbz"), lastPosition = 0, pageCount = 3,
                lastOpened = null, addedAt = now + 2, mediaType = MediaType.COMIC.wireName
            )
        )

        val epubId = "ui-test-epub"
        val epubDir = paths.chapterBookDir(epubId).apply { mkdirs() }
        createEpub(File(epubDir, "book.epub"))
        dao.upsert(
            ChapterEntity(
                id = epubId, title = "Local Test EPUB", sortOrder = 0, kind = ChapterKind.EPUB.wireName,
                fileNames = listOf("book.epub"), lastPosition = 0, pageCount = 2,
                lastOpened = null, addedAt = now + 3, mediaType = MediaType.BOOK.wireName
            )
        )
    }

    private fun createPdf(file: File, pages: Int) {
        val doc = PdfDocument()
        val paint = Paint().apply { color = Color.BLACK; textSize = 28f }
        for (i in 1..pages) {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(612, 792, i).create())
            page.canvas.drawColor(Color.WHITE)
            page.canvas.drawText("Paper Test PDF Page $i of $pages", 64f, 140f, paint)
            doc.finishPage(page)
        }
        FileOutputStream(file).use { doc.writeTo(it) }
        doc.close()
    }

    private fun createEpub(file: File) {
        val containerXml = """
            <?xml version="1.0"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>
        """.trimIndent()
        val opfXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>Local Test EPUB</dc:title><dc:creator>Paper QA</dc:creator>
              </metadata>
              <manifest>
                <item id="cov" href="cover.png" media-type="image/png" properties="cover-image"/>
                <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                <item id="c2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine><itemref idref="c1"/><itemref idref="c2"/></spine>
            </package>
        """.trimIndent()
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            fun put(name: String, bytes: ByteArray) {
                zos.putNextEntry(ZipEntry(name)); zos.write(bytes); zos.closeEntry()
            }
            put("META-INF/container.xml", containerXml.toByteArray())
            put("OEBPS/content.opf", opfXml.toByteArray())
            put("OEBPS/cover.png", pagePng2)
            put("OEBPS/ch1.xhtml", "<html><body><h1>Chapter One</h1><p>First chapter text rendered with warm e-ink paper CSS.</p></body></html>".toByteArray())
            put("OEBPS/ch2.xhtml", "<html><body><h1>Chapter Two</h1><p>Second chapter text.</p></body></html>".toByteArray())
        }
    }

    private fun makePagePng(w: Int, h: Int, bgColor: Int, label: String): ByteArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(bgColor)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 44f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(label, w / 2f, h / 2f, p)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun makeCbzBytes(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name)); zos.write(bytes); zos.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
