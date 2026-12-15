package com.paper.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.reader.comic.ComicPageReader
import com.paper.reader.reader.comic.FilePageSource
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Drives the continuous strip with a synthetic webtoon chapter: auto-detection overrides a paged
 * preference, swiping advances pages, and zooming does not block scrolling.
 * Screenshots land in the app cache `long-strip-shots/` for visual inspection.
 */
@RunWith(AndroidJUnit4::class)
class LongStripReaderUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var dir: File
    private lateinit var shotsDir: File

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        dir = File(context.cacheDir, "long-strip-ui-${System.nanoTime()}").apply { mkdirs() }
        shotsDir = File(context.cacheDir, "long-strip-shots").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun writePage(name: String, width: Int, height: Int, label: String): File {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 28f }
        val line = Paint().apply { color = Color.rgb(180, 60, 40); strokeWidth = 2f }
        var y = 0
        while (y < height) {
            canvas.drawLine(0f, y.toFloat(), width.toFloat(), y.toFloat(), line)
            canvas.drawText("$label  y=$y  — fine print should stay crisp", 24f, y + 60f, text)
            y += 400
        }
        val f = File(dir, name)
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
        return f
    }

    private fun shot(name: String) {
        val image = composeRule.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(shotsDir, "$name.png")).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun webtoonChapter_readsAsZoomableStripEvenWithPagedPreference() {
        val pages = (1..3).map { writePage("$it.jpg", 720, 9_000, "Page $it") }
        val source = FilePageSource(pages)
        var reportedPage = -1

        composeRule.setContent {
            ComicPageReader(
                pageSource = source,
                initialPage = 0,
                direction = MangaDirection.RIGHT_TO_LEFT, // paged preference
                isComicSurround = true,
                previousItemTitle = null,
                nextItemTitle = null,
                onPageChanged = { reportedPage = it },
                onNavigatePreviousItem = {},
                onNavigateNextItem = {},
                modifier = Modifier.fillMaxSize(),
                longStripAutoDetect = true
            )
        }
        composeRule.waitUntil(10_000) { reportedPage == 0 }
        composeRule.waitForIdle()
        Thread.sleep(800) // let tiles decode
        composeRule.waitForIdle()
        shot("01_strip_top")

        // Keep swiping until page 2 reaches the focus line: proves it's a vertical strip.
        repeat(12) {
            if (reportedPage < 1) {
                composeRule.onRoot().performTouchInput { swipeUp(durationMillis = 250) }
                composeRule.waitForIdle()
            }
        }
        assertTrue("strip should scroll to page 2, was $reportedPage", reportedPage >= 1)
        Thread.sleep(500)
        composeRule.waitForIdle()
        shot("02_strip_page2")

        // Zoom in with a pinch, then make sure vertical scrolling still advances.
        composeRule.onRoot().performTouchInput {
            pinch(
                start0 = center + Offset(-60f, 0f), end0 = center + Offset(-300f, 0f),
                start1 = center + Offset(60f, 0f), end1 = center + Offset(300f, 0f)
            )
        }
        composeRule.waitForIdle()
        Thread.sleep(300)
        shot("03_zoomed")
        val beforeZoomScroll = reportedPage
        repeat(12) {
            if (reportedPage <= beforeZoomScroll) {
                composeRule.onRoot().performTouchInput { swipeUp(durationMillis = 250) }
                composeRule.waitForIdle()
            }
        }
        assertTrue("zoomed strip must keep scrolling (stuck on $beforeZoomScroll)", reportedPage > beforeZoomScroll)
        Thread.sleep(500)
        composeRule.waitForIdle()
        shot("04_zoomed_scrolled")

        composeRule.onNodeWithContentDescription("Page ${reportedPage + 1} of 3").assertExists()
        source.close()
    }
}
