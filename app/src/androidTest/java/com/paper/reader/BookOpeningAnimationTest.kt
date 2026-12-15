package com.paper.reader

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.paper.reader.core.domain.ShelfBook
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.SpineStyleGenerator
import com.paper.reader.core.network.MediaServerClient
import com.paper.reader.core.settings.InMemoryTokenStore
import com.paper.reader.core.storage.BookStorage
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.storage.SnapshotLayout
import com.paper.reader.core.storage.StoragePaths
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.feature.shelf.OpeningPage
import com.paper.reader.feature.shelf.OpeningPlan
import com.paper.reader.feature.shelf.PullOutAndOpeningOverlay
import com.paper.reader.feature.shelf.PullOutSession
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Steps the pull-out and opening choreography on a fake book with a manual clock, saving frames
 * to the app cache `opening-shots/`, and checks that navigation happens once at the end.
 */
@RunWith(AndroidJUnit4::class)
class BookOpeningAnimationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val shotsDir = File(context.cacheDir, "opening-shots").apply { mkdirs() }

    /** A stand-in reader snapshot: a page of ruled text lines, easy to spot in the frames. */
    private fun fakeScreen(width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.rgb(246, 241, 229))
        val line = android.graphics.Paint().apply { color = android.graphics.Color.rgb(60, 60, 60) }
        var y = height * 0.1f
        while (y < height * 0.9f) {
            canvas.drawRect(width * 0.1f, y, width * 0.9f, y + height * 0.008f, line)
            y += height * 0.03f
        }
        return bitmap
    }

    private fun save(name: String) {
        val image = composeRule.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(shotsDir, "$name.png")).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** A two-page reader snapshot: a blue-tinted left page and a rust-tinted right page. */
    private fun fakeSpread(width: Int, height: Int): Bitmap {
        val bitmap = fakeScreen(width, height)
        val canvas = android.graphics.Canvas(bitmap)
        val half = width / 2f
        canvas.drawRect(half * 0.15f, height * 0.06f, half * 0.85f, height * 0.09f, android.graphics.Paint().apply { color = android.graphics.Color.rgb(40, 80, 160) })
        canvas.drawRect(half * 1.15f, height * 0.06f, half * 1.85f, height * 0.09f, android.graphics.Paint().apply { color = android.graphics.Color.rgb(170, 70, 40) })
        return bitmap
    }

    @Test
    fun pullOutThenOpen_playsAllStagesAndNavigatesOnce() = runOpening(SnapshotLayout.PAGE, "")

    @Test
    fun twoPageSnapshot_opensFlatOntoBothPages() = runOpening(SnapshotLayout.SPREAD, "spread_")

    private fun runOpening(layout: SnapshotLayout, prefix: String) {
        val sandbox = File(context.cacheDir, "opening-test-${System.nanoTime()}")
        val paths = StoragePaths(File(sandbox, "files").apply { mkdirs() }, File(sandbox, "cache").apply { mkdirs() })
        val client = MediaServerClient({ "https://localhost" }, InMemoryTokenStore(initialPublic = ""), paths.serverPagesCacheDir)
        val covers = CoverRepository(paths, BookStorage(context, paths), { null }, client)

        val title = "The Quiet Valley"
        val book = ShelfBook(
            id = "book-1",
            title = title,
            spineTitle = title,
            author = "A. Writer",
            isManga = false,
            style = SpineStyleGenerator.forTitle(title),
            openTarget = OpenTarget.LocalChapter("chapter-1"),
            localChapterId = "chapter-1"
        )
        var navigations = 0

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Box(Modifier.fillMaxSize().background(PaperColors.ReadingPage)) {
                PullOutAndOpeningOverlay(
                    session = PullOutSession(
                        books = listOf(book),
                        initialSelectedId = book.id,
                        // A spine sitting low on a shelf, as measured in root coordinates.
                        measuredBoundsById = mapOf(book.id to Rect(300f, 1500f, 380f, 1850f))
                    ),
                    coverRepository = covers,
                    downloadStates = emptyMap(),
                    followedSeries = emptySet(),
                    onCloseFinished = {},
                    prepareOpening = { b, _, screen ->
                        val image = if (layout == SnapshotLayout.SPREAD) fakeSpread(screen.width, screen.height) else fakeScreen(screen.width, screen.height)
                        OpeningPlan(b.openTarget, "c:chapter-1", OpeningPage(image, layout, rightToLeft = false, stripWidthFraction = 1f))
                    },
                    onNavigateToTarget = { _, _ -> navigations++ },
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

        listOf(120L to "1_pull", 300L to "2_turning", 1000L to "3_landed").forEach { (ms, name) ->
            composeRule.mainClock.advanceTimeBy(ms)
            composeRule.waitForIdle()
            save(prefix + name)
        }

        composeRule.onNodeWithText("Open").performClick()
        listOf(250L to "4_glide", 350L to "5_swing", 300L to "6_flat", 250L to "7_zoom", 250L to "8_zoomed").forEach { (ms, name) ->
            composeRule.mainClock.advanceTimeBy(ms)
            composeRule.waitForIdle()
            save(prefix + name)
        }
        composeRule.mainClock.advanceTimeBy(1000)
        composeRule.waitForIdle()
        assertEquals(1, navigations)
        sandbox.deleteRecursively()
    }
}
