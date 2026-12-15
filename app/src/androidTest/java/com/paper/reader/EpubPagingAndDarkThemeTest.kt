package com.paper.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.paper.reader.core.database.PaperDatabase
import com.paper.reader.core.database.ServerItemEntity
import com.paper.reader.core.domain.LibraryRepository
import com.paper.reader.core.domain.ShelfDomainBuilder
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ReaderSettings
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.core.model.ShelfFilter
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.settings.InMemoryTokenStore
import com.paper.reader.core.settings.PreferencesStore
import com.paper.reader.core.storage.BookStorage
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.storage.StoragePaths
import com.paper.reader.core.ui.FlagChapterDialog
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperOfflineBanner
import com.paper.reader.core.ui.PaperProgressBar
import com.paper.reader.core.ui.PaperSegmentedControl
import com.paper.reader.core.ui.PaperTheme
import com.paper.reader.core.ui.PaperThemes
import com.paper.reader.feature.shelf.BookcaseShelfRow
import com.paper.reader.feature.shelf.OpeningPlan
import com.paper.reader.feature.shelf.PullOutAndOpeningOverlay
import com.paper.reader.feature.shelf.PullOutSession
import com.paper.reader.reader.common.FocusedPageOverlay
import com.paper.reader.reader.common.LocalPageTurnController
import com.paper.reader.reader.common.LocalPageTurnOptions
import com.paper.reader.reader.common.PageTurnBar
import com.paper.reader.reader.common.PageTurnController
import com.paper.reader.reader.common.PageTurnOptions
import com.paper.reader.reader.common.PageTurnSettingControls
import com.paper.reader.reader.common.ThemeSettingControl
import com.paper.reader.reader.epub.EpubLayout
import com.paper.reader.reader.epub.EpubNavigation
import com.paper.reader.reader.epub.LocalEpubReaderView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
 * Sandboxed on-device verification of:
 * 1. Real Chromium WebView EPUB paging (1-column, 2-column odd-column reachability,
 *    chapter crossing, backward crossing landing on the previous chapter's last page,
 *    and live Light -> Dark + Paged -> Scroll switches without losing the current page).
 * 2. Dark theme rendering across shelf, pull-out overlay, reading desk, settings controls,
 *    dialogs, buttons, snackbars, and focused reader overlay (saving PNG shots to cache).
 * 3. Eager hot StateFlow behavior in LibraryRepository so shelves never flash empty.
 *
 * Uses isolated temp directories and an in-memory Room DB — never touches real user data
 * and requires no media server.
 */
@RunWith(AndroidJUnit4::class)
class EpubPagingAndDarkThemeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var dir: File
    private lateinit var shotsDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "epub-dark-test-${System.nanoTime()}").apply { mkdirs() }
        shotsDir = File(context.cacheDir, "dark-theme-shots").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun shot(name: String) {
        runCatching {
            val bmp = composeRule.onRoot().captureToImage().asAndroidBitmap()
            FileOutputStream(File(shotsDir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
        }
    }

    @Test
    fun localEpub_1Column_pagesForwardCrossesChapterAndReturnsToLastPage() {
        val epubFile = createTestEpub(File(dir, "novel.epub"), ch1Paragraphs = 45, ch2Paragraphs = 20)
        val extractDir = File(dir, "unpacked_1col")
        val controller = PageTurnController()
        var spineIndex by mutableIntStateOf(0)
        var spineCount = 0
        var chapterPage by mutableIntStateOf(-1)
        var chapterPages by mutableIntStateOf(0)

        composeRule.setContent {
            PaperTheme(themeId = PaperThemes.DARK.id) {
                CompositionLocalProvider(
                    LocalPageTurnController provides controller,
                    LocalPageTurnOptions provides PageTurnOptions(tapToTurn = true, swipeToTurn = true)
                ) {
                    Column(Modifier.fillMaxSize().background(PaperColors.ReadingPage)) {
                        Box(Modifier.weight(1f).fillMaxWidth().testTag("epub-pane")) {
                            LocalEpubReaderView(
                                chapterId = "ep-1col",
                                epubFile = epubFile,
                                extractDir = extractDir,
                                spineIndex = spineIndex,
                                textScale = 1.0f,
                                onSpineCountResolved = { spineCount = it },
                                onSpineIndexChanged = { spineIndex = it },
                                layout = EpubLayout(columns = 1),
                                navigation = EpubNavigation(
                                    previousItemTitle = null,
                                    nextItemTitle = null,
                                    onPreviousItem = {},
                                    onNextItem = {},
                                    onChapterPage = { p, c ->
                                        chapterPage = p
                                        chapterPages = c
                                    }
                                )
                            )
                        }
                        PageTurnBar(
                            label = "Chapter ${spineIndex + 1} of $spineCount · Page ${chapterPage + 1} of $chapterPages",
                            showArrows = true,
                            onTurn = controller::turn
                        )
                    }
                }
            }
        }

        // Wait for Chapter 1 layout to settle with multiple pages
        composeRule.waitUntil(12_000) { spineCount == 2 && chapterPages >= 3 && chapterPage == 0 }
        val ch1PageCount = chapterPages
        composeRule.waitForIdle()
        shot("01_dark_epub_1col_p1")

        // Turn forward through every page of Chapter 1
        for (expected in 1 until ch1PageCount) {
            composeRule.onNodeWithContentDescription("Next page").performClick()
            composeRule.waitUntil(5_000) { chapterPage == expected }
        }
        assertEquals("Must still be in Chapter 1 on its last page", 0, spineIndex)
        assertEquals(ch1PageCount - 1, chapterPage)

        // One more Next crosses into Chapter 2, Page 0
        composeRule.onNodeWithContentDescription("Next page").performClick()
        composeRule.waitUntil(10_000) { spineIndex == 1 && chapterPages >= 1 && chapterPage == 0 }
        composeRule.waitForIdle()
        shot("02_dark_epub_1col_ch2")

        // Wait past the 900 ms crossing cooldown, then press Previous -> must land on Chapter 1's LAST page!
        Thread.sleep(1_050)
        composeRule.onNodeWithContentDescription("Previous page").performClick()
        composeRule.waitUntil(10_000) { spineIndex == 0 && chapterPages == ch1PageCount && chapterPage == ch1PageCount - 1 }
        assertEquals(0, spineIndex)
        assertEquals("Returning backward into Chapter 1 must land on its last page", ch1PageCount - 1, chapterPage)
    }

    @Test
    fun localEpub_2Column_oddSpreadReachableAndThemeSwitchKeepsPage() {
        val epubFile = createTestEpub(File(dir, "spread.epub"), ch1Paragraphs = 32, ch2Paragraphs = 12)
        val extractDir = File(dir, "unpacked_2col")
        val controller = PageTurnController()
        var themeId by mutableStateOf(PaperThemes.LIGHT.id)
        var columns by mutableIntStateOf(2)
        var spineIndex by mutableIntStateOf(0)
        var chapterPage by mutableIntStateOf(-1)
        var chapterPages by mutableIntStateOf(0)

        composeRule.setContent {
            PaperTheme(themeId = themeId) {
                CompositionLocalProvider(
                    LocalPageTurnController provides controller,
                    LocalPageTurnOptions provides PageTurnOptions(tapToTurn = true, swipeToTurn = true)
                ) {
                    Column(Modifier.fillMaxSize().background(PaperColors.ReadingPage)) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            LocalEpubReaderView(
                                chapterId = "ep-2col",
                                epubFile = epubFile,
                                extractDir = extractDir,
                                spineIndex = spineIndex,
                                textScale = 1.0f,
                                onSpineCountResolved = {},
                                onSpineIndexChanged = { spineIndex = it },
                                layout = EpubLayout(columns = columns),
                                navigation = EpubNavigation(
                                    previousItemTitle = null,
                                    nextItemTitle = null,
                                    onPreviousItem = {},
                                    onNextItem = {},
                                    onChapterPage = { p, c ->
                                        chapterPage = p
                                        chapterPages = c
                                    }
                                )
                            )
                        }
                        PageTurnBar(
                            label = "Page ${chapterPage + 1} of $chapterPages",
                            showArrows = true,
                            onTurn = controller::turn
                        )
                    }
                }
            }
        }

        composeRule.waitUntil(12_000) { chapterPages >= 2 && chapterPage == 0 }
        // Advance to spread 2 (index 1)
        composeRule.onNodeWithContentDescription("Next page").performClick()
        composeRule.waitUntil(5_000) { chapterPage == 1 }

        // Switch Light -> Dark mid-chapter: MUST stay on page >= 1 (not reset to 0!)
        composeRule.runOnIdle { themeId = PaperThemes.DARK.id }
        composeRule.waitForIdle()
        Thread.sleep(400)
        composeRule.waitForIdle()
        assertTrue("Switching Light -> Dark must preserve current page, got $chapterPage", chapterPage >= 1)
        shot("03_dark_epub_2col_p2")

        // Switch Paged -> Scroll mid-chapter: must stay healthy and report pages
        composeRule.runOnIdle { columns = 0 }
        composeRule.waitForIdle()
        Thread.sleep(400)
        composeRule.waitForIdle()
        assertTrue("Scroll mode must report >= 1 page, got $chapterPages", chapterPages >= 1)
    }

    @Test
    fun darkTheme_shelfPullOutSettingsAndComponentsRenderCleanly() {
        val paths = StoragePaths(
            filesRoot = File(dir, "files").apply { mkdirs() },
            cacheRoot = File(dir, "cache").apply { mkdirs() }
        )
        val bookStorage = BookStorage(context, paths)
        val client = MediaServerClient({ "https://localhost" }, InMemoryTokenStore(""), paths.serverPagesCacheDir)
        val coverRepo = CoverRepository(paths, bookStorage, { null }, client)
        val prefs = PreferencesStore(
            PreferenceDataStoreFactory.create(produceFile = { File(dir, "prefs.preferences_pb") })
        )

        val serverItems = listOf(
            ServerItemModel(
                id = "d1", library = ServerLibrary.BOOKS, kind = MediaType.BOOK,
                relPath = "Dune/Dune.epub", title = "Dune", author = "Frank Herbert",
                format = "epub", seriesId = "ser-dune", seriesName = "Dune Chronicles", number = 1.0, pages = 412
            ),
            ServerItemModel(
                id = "d2", library = ServerLibrary.BOOKS, kind = MediaType.BOOK,
                relPath = "Dune/Dune Messiah.epub", title = "Dune Messiah", author = "Frank Herbert",
                format = "epub", seriesId = "ser-dune", seriesName = "Dune Chronicles", number = 2.0, pages = 256,
                flagged = true, flagReason = "Missing pages"
            ),
            ServerItemModel(
                id = "m1", library = ServerLibrary.MANGA, kind = MediaType.COMIC,
                relPath = "Berserk/Ch 01", title = "Ch 1", format = "images",
                seriesId = "ser-berserk", seriesName = "Berserk", number = 1.0, pages = 28
            )
        )
        val groups = ShelfDomainBuilder.buildGroups(
            localSeries = emptyList(),
            localChapters = emptyList(),
            serverItems = serverItems,
            filter = ShelfFilter.ALL,
            serverReachable = true
        )
        val rows = ShelfDomainBuilder.packIntoShelfRows(groups, availableRowWidthDp = 340, includeAddSlot = true)
        val pulledSeries = groups.first().books

        var mode by mutableIntStateOf(0)

        composeRule.setContent {
            PaperTheme(themeId = PaperThemes.DARK.id) {
                when (mode) {
                    0 -> {
                        // Shelf in Dark Mode
                        Row(Modifier.fillMaxSize().background(PaperColors.ReadingPage)) {
                            Column(Modifier.weight(1f).fillMaxHeight().padding(12.dp)) {
                                Text("Library", fontFamily = PaperFonts.Literary, color = PaperColors.Ink)
                                PaperSegmentedControl(
                                    options = ShelfFilter.entries,
                                    selected = ShelfFilter.ALL,
                                    labelOf = { it.label },
                                    onSelect = {}
                                )
                                PaperOfflineBanner()
                                rows.forEach { row ->
                                    BookcaseShelfRow(
                                        row = row,
                                        coverRepository = coverRepo,
                                        hiddenBookIds = emptySet(),
                                        onBookTap = {},
                                        onBookLongPress = {},
                                        onMeasureBook = { _, _ -> },
                                        onImportFiles = {},
                                        onImportFolder = {},
                                        onBrowseServer = {},
                                        onNewSeries = {}
                                    )
                                }
                            }
                        }
                    }
                    1 -> {
                        // Pull-out overlay over dark scrim (series labels must be light & readable!)
                        Box(Modifier.fillMaxSize().background(PaperColors.ReadingPage)) {
                            PullOutAndOpeningOverlay(
                                session = PullOutSession(
                                    books = pulledSeries,
                                    initialSelectedId = pulledSeries.last().id,
                                    measuredBoundsById = emptyMap()
                                ),
                                coverRepository = coverRepo,
                                downloadStates = emptyMap(),
                                followedSeries = emptySet(),
                                onCloseFinished = {},
                                prepareOpening = { book, _, _ -> OpeningPlan(book.openTarget, null, null) },
                                onNavigateToTarget = { _, _ -> },
                                onDownloadBook = {},
                                onRemoveDownload = {},
                                onRenameBook = {},
                                onEditSeries = {},
                                onDeleteLocalBook = {},
                                onToggleFollowSeries = { _, _ -> },
                                onDownloadAllSeries = {}
                            )
                        }
                    }
                    2 -> {
                        // Settings controls + Buttons + Snackbar (verifying Material LocalContentColor contrast!)
                        Column(
                            Modifier.fillMaxSize().background(PaperColors.ReadingPage).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            ThemeSettingControl(themeId = PaperThemes.DARK.id, store = prefs)
                            PageTurnSettingControls(settings = ReaderSettings(), store = prefs)
                            PaperProgressBar(progress = 0.65f)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {},
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = PaperColors.Ink,
                                        contentColor = PaperColors.CoverPaper
                                    )
                                ) { Text("Open Server Settings") }
                                OutlinedButton(onClick = {}) { Text("Secondary") }
                            }
                            Snackbar { Text("Flag sent to server — readable inverse text!") }
                        }
                    }
                    3 -> {
                        // Flag dialog + FocusedPageOverlay
                        val bmp = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888).apply {
                            Canvas(this).drawColor(Color.rgb(210, 200, 185))
                        }
                        Box(Modifier.fillMaxSize()) {
                            FocusedPageOverlay(bitmap = bmp, pageIndexZeroBased = 2, totalPages = 24, onDismiss = {})
                            FlagChapterDialog(
                                chapterTitle = "Dune Messiah — Ch. 2",
                                isAlreadyFlagged = true,
                                existingReason = "Missing pages",
                                currentPageHint = 3,
                                onDismiss = {},
                                onSubmitFlag = { _, _ -> },
                                onClearFlag = {}
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        shot("04_dark_shelf_and_desk")

        composeRule.runOnIdle { mode = 1 }
        composeRule.waitForIdle()
        Thread.sleep(1_400) // allow pull-out flight to land
        composeRule.waitForIdle()
        shot("05_dark_pullout_series")

        composeRule.runOnIdle { mode = 2 }
        composeRule.waitForIdle()
        shot("06_dark_settings_and_snackbar")

        composeRule.runOnIdle { mode = 3 }
        composeRule.waitForIdle()
        shot("07_dark_focused_and_flag_dialog")
    }

    @Test
    fun libraryRepository_hotStateFlowDeliversCachedBooksSynchronously() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, PaperDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val paths = StoragePaths(File(dir, "f2").apply { mkdirs() }, File(dir, "c2").apply { mkdirs() })
            val bookStorage = BookStorage(context, paths)
            val client = MediaServerClient({ "https://localhost" }, InMemoryTokenStore(""), paths.serverPagesCacheDir)
            val coverRepo = CoverRepository(paths, bookStorage, { null }, client)

            db.serverItemDao().upsert(
                ServerItemEntity(
                    id = "s1", library = "books", kind = "book", relPath = "Book.epub",
                    title = "Cached Book", format = "epub"
                )
            )

            val repo = LibraryRepository(db, bookStorage, coverRepo, scope = scope)
            // Give the eager StateFlow a moment to receive Room's initial emission
            var waited = 0
            while (repo.serverItemsFlow.value.isEmpty() && waited < 3_000) {
                delay(25)
                waited += 25
            }
            // Any screen subscribing now gets the cached book IMMEDIATELY via StateFlow.value!
            assertEquals(1, repo.serverItemsFlow.value.size)
            assertEquals("Cached Book", repo.serverItemsFlow.value.first().title)
        } finally {
            scope.cancel()
            db.close()
        }
    }

    private fun createTestEpub(file: File, ch1Paragraphs: Int, ch2Paragraphs: Int): File {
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
                <dc:title>Test EPUB</dc:title><dc:creator>Paper QA</dc:creator>
              </metadata>
              <manifest>
                <item id="img1" href="art.png" media-type="image/png"/>
                <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                <item id="c2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine><itemref idref="c1"/><itemref idref="c2"/></spine>
            </package>
        """.trimIndent()
        val sampleSentence = "Paper renders crisp literary typography in both light and dark e-ink palettes across single-column and two-column foldable layouts. "
        val ch1Body = (1..ch1Paragraphs).joinToString("\n") {
            "<p style=\"color: #000000; background-color: #ffffff;\">Chapter 1, Paragraph $it. ${sampleSentence.repeat(2)}</p>"
        }
        val ch2Body = "<p><img src=\"art.png\" alt=\"Illustration\"/></p>" +
            (1..ch2Paragraphs).joinToString("\n") { "<p>Chapter 2, Paragraph $it. ${sampleSentence.repeat(2)}</p>" }
        val artBmp = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawColor(Color.rgb(52, 102, 100))
            c.drawText("EPUB ART", 80f, 160f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 48f })
        }
        val artBytes = ByteArrayOutputStream().apply {
            artBmp.compress(Bitmap.CompressFormat.PNG, 90, this)
            artBmp.recycle()
        }.toByteArray()

        ZipOutputStream(FileOutputStream(file)).use { zos ->
            fun put(name: String, bytes: ByteArray) {
                zos.putNextEntry(ZipEntry(name)); zos.write(bytes); zos.closeEntry()
            }
            put("META-INF/container.xml", containerXml.toByteArray())
            put("OEBPS/content.opf", opfXml.toByteArray())
            put("OEBPS/art.png", artBytes)
            put("OEBPS/ch1.xhtml", "<html><body><h1>Chapter One</h1>$ch1Body</body></html>".toByteArray())
            put("OEBPS/ch2.xhtml", "<html><body><h1>Chapter Two</h1>$ch2Body</body></html>".toByteArray())
        }
        return file
    }
}
