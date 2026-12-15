package com.paper.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.core.ui.PaperTheme
import com.paper.reader.core.ui.PaperThemes
import com.paper.reader.reader.comic.ComicPageReader
import com.paper.reader.reader.comic.FilePageSource
import com.paper.reader.reader.common.LocalPageTurnController
import com.paper.reader.reader.common.LocalPageTurnOptions
import com.paper.reader.reader.common.PageTurnBar
import com.paper.reader.reader.common.PageTurnController
import com.paper.reader.reader.common.PageTurnOptions
import com.paper.reader.reader.text.PaperTextReader
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Hammers page turning the way an impatient reader would: rapid arrow presses and side taps, both
 * arrows or both sides pressed together, mixed next/previous bursts, and bursts past the last page.
 * Every press must count exactly once, simultaneous opposite presses must do nothing, and a burst
 * at the end must open the next item exactly once.
 */
@RunWith(AndroidJUnit4::class)
class PageTurnStressTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var dir: File
    private var page = -1
    private var nextItemCalls = 0
    private var previousItemCalls = 0

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        dir = File(context.cacheDir, "page-turn-stress-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun pages(count: Int): FilePageSource {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 40f }
        val files = (0 until count).map { i ->
            val bmp = Bitmap.createBitmap(300, 440, Bitmap.Config.RGB_565)
            Canvas(bmp).apply {
                drawColor(Color.WHITE)
                drawText("Page ${i + 1}", 40f, 220f, paint)
            }
            File(dir, "$i.jpg").also { f -> FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) } }
                .also { bmp.recycle() }
        }
        return FilePageSource(files)
    }

    private fun setComicReader(pageCount: Int, options: PageTurnOptions = PageTurnOptions()) {
        val source = pages(pageCount)
        val controller = PageTurnController()
        composeRule.setContent {
            PaperTheme(themeId = PaperThemes.LIGHT.id) {
                CompositionLocalProvider(
                    LocalPageTurnController provides controller,
                    LocalPageTurnOptions provides options
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).testTag("reader")) {
                            ComicPageReader(
                                pageSource = source,
                                initialPage = 0,
                                direction = MangaDirection.LEFT_TO_RIGHT,
                                isComicSurround = true,
                                previousItemTitle = "Previous chapter",
                                nextItemTitle = "Next chapter",
                                onPageChanged = { page = it },
                                onNavigatePreviousItem = { previousItemCalls++ },
                                onNavigateNextItem = { nextItemCalls++ },
                                longStripAutoDetect = false
                            )
                        }
                        PageTurnBar(label = "", showArrows = true, onTurn = controller::turn, modifier = Modifier.testTag("turn-bar"))
                    }
                }
            }
        }
        composeRule.waitUntil(10_000) { page == 0 }
        composeRule.waitForIdle()
    }

    private fun settle() {
        composeRule.waitForIdle()
        Thread.sleep(150)
        composeRule.waitForIdle()
    }

    /** [times] quick taps on a node, 40 ms apart: far faster than the 300 ms page animation. */
    private fun rapidTaps(tag: String? = null, description: String? = null, times: Int, at: (Float, Float) -> Offset) {
        val node = if (tag != null) composeRule.onNodeWithTag(tag) else composeRule.onNodeWithContentDescription(description!!)
        node.performTouchInput {
            repeat(times) {
                down(at(width.toFloat(), height.toFloat()))
                advanceEventTime(40)
                up()
                advanceEventTime(40)
            }
        }
    }

    private fun nextArrow(times: Int) = rapidTaps(description = "Next page", times = times) { w, h -> Offset(w / 2, h / 2) }
    private fun previousArrow(times: Int) = rapidTaps(description = "Previous page", times = times) { w, h -> Offset(w / 2, h / 2) }
    private fun rightSide(times: Int) = rapidTaps(tag = "reader", times = times) { w, h -> Offset(w * 0.9f, h / 2) }
    private fun leftSide(times: Int) = rapidTaps(tag = "reader", times = times) { w, h -> Offset(w * 0.1f, h / 2) }

    @Test
    fun rapidArrowPresses_eachTurnExactlyOnePage() {
        setComicReader(pageCount = 60)
        nextArrow(25)
        settle()
        assertEquals(25, page)
        previousArrow(10)
        settle()
        assertEquals(15, page)
    }

    @Test
    fun rapidSideTaps_eachTurnExactlyOnePage_andNeverZoom() {
        setComicReader(pageCount = 60)
        // Pairs of taps 40 ms apart would be a double-tap zoom if the page saw them.
        rightSide(20)
        settle()
        assertEquals(20, page)
        leftSide(7)
        settle()
        assertEquals(13, page)
        // Still not zoomed: a swipe still turns the page.
        composeRule.onNodeWithTag("reader").performTouchInput { swipeLeft() }
        settle()
        assertEquals(14, page)
    }

    @Test
    fun bothArrowsPressedTogether_doNothing() {
        setComicReader(pageCount = 20)
        nextArrow(3)
        settle()
        assertEquals(3, page)
        composeRule.onNodeWithTag("turn-bar").performTouchInput {
            val prev = Offset(24.dp.toPx(), height / 2f)
            val next = Offset(width - 24.dp.toPx(), height / 2f)
            repeat(10) { round ->
                down(0, prev)
                advanceEventTime(20)
                down(1, next)
                advanceEventTime(60)
                // Alternate which finger lifts first.
                if (round % 2 == 0) { up(0); advanceEventTime(20); up(1) } else { up(1); advanceEventTime(20); up(0) }
                advanceEventTime(40)
            }
        }
        settle()
        assertEquals(3, page)
    }

    @Test
    fun bothSidesTappedTogether_doNothing() {
        setComicReader(pageCount = 20)
        rightSide(4)
        settle()
        assertEquals(4, page)
        composeRule.onNodeWithTag("reader").performTouchInput {
            repeat(10) { round ->
                down(0, Offset(width * 0.1f, height / 2f))
                advanceEventTime(15)
                down(1, Offset(width * 0.9f, height / 2f))
                advanceEventTime(50)
                if (round % 2 == 0) { up(1); advanceEventTime(10); up(0) } else { up(0); advanceEventTime(10); up(1) }
                advanceEventTime(40)
            }
        }
        settle()
        assertEquals(4, page)
    }

    @Test
    fun mixedNextAndPreviousBursts_landWhereTheyAddUp() {
        setComicReader(pageCount = 40)
        // 12 forward and 5 back, interleaved between arrows and taps, without waiting in between.
        nextArrow(4)
        leftSide(2)
        rightSide(5)
        previousArrow(3)
        nextArrow(3)
        settle()
        assertEquals(7, page)
    }

    @Test
    fun burstPastTheLastPage_opensTheNextItemOnce() {
        setComicReader(pageCount = 5)
        nextArrow(4)
        settle()
        assertEquals(4, page)
        nextArrow(12)
        rightSide(12)
        settle()
        assertEquals("a burst at the end must switch items exactly once", 1, nextItemCalls)
        assertEquals(4, page)
        // And the same at the start, once the switch cooldown has passed.
        Thread.sleep(1_000)
        previousArrow(4)
        settle()
        assertEquals(0, page)
        previousArrow(10)
        leftSide(10)
        settle()
        assertEquals(1, previousItemCalls)
    }

    @Test
    fun disabledInputs_doNotTurn() {
        setComicReader(pageCount = 10, options = PageTurnOptions(tapToTurn = false, swipeToTurn = false))
        rightSide(3)
        composeRule.onNodeWithTag("reader").performTouchInput { swipeLeft() }
        settle()
        assertEquals(0, page)
        // The arrows still work.
        nextArrow(2)
        settle()
        assertEquals(2, page)
    }

    @Test
    fun textBook_rapidPressesTurnEveryPage() {
        val file = File(dir, "book.txt").apply {
            writeText((1..400).joinToString("\n\n") { "Paragraph $it. " + "The quick brown fox jumps over the lazy dog. ".repeat(4) })
        }
        val controller = PageTurnController()
        var pageCount = 0
        composeRule.setContent {
            PaperTheme(themeId = PaperThemes.DARK.id) {
                CompositionLocalProvider(LocalPageTurnController provides controller) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).testTag("reader")) {
                            PaperTextReader(
                                file = file,
                                title = "Stress",
                                initialPage = 0,
                                textScale = 1f,
                                previousItemTitle = null,
                                nextItemTitle = "Next book",
                                onTextScaleChange = {},
                                onPageCountResolved = { pageCount = it },
                                onPageChanged = { page = it },
                                onNavigatePreviousItem = { previousItemCalls++ },
                                onNavigateNextItem = { nextItemCalls++ }
                            )
                        }
                        PageTurnBar(label = "", showArrows = true, onTurn = controller::turn, modifier = Modifier.testTag("turn-bar"))
                    }
                }
            }
        }
        composeRule.waitUntil(10_000) { pageCount > 12 }
        nextArrow(6)
        rightSide(6)
        settle()
        assertEquals(12, page)
        leftSide(3)
        settle()
        assertEquals(9, page)
        // Past the last page: the next book opens once.
        nextArrow(pageCount + 10)
        settle()
        assertEquals(pageCount - 1, page)
        assertEquals(1, nextItemCalls)
    }
}
