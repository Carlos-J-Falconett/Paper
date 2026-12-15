package com.paper.reader

import android.graphics.Bitmap
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.paper.reader.reader.text.PaperTextReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/** Two-column (open book) text reader for the foldable inner screen. Uses a sandbox file only. */
@RunWith(AndroidJUnit4::class)
class TwoColumnTextReaderTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun twoColumns_turnsTwoPagesAtATime() {
        val paragraph = "It was a quiet morning in the valley, and the river ran slow and silver beneath " +
            "the old stone bridge where the miller's children threw pebbles and counted the ripples. "
        val file = File(context.cacheDir, "two-column-test.txt").apply {
            writeText((1..60).joinToString("\n") { i -> "Line $i. " + paragraph.repeat(1 + i % 3) })
        }
        var pageCount = 0
        val positions = mutableListOf<Int>()
        try {
            composeRule.setContent {
                PaperTextReader(
                    file = file,
                    title = "The Valley",
                    initialPage = 0,
                    textScale = 1f,
                    previousItemTitle = null,
                    nextItemTitle = null,
                    onTextScaleChange = {},
                    onPageCountResolved = { pageCount = it },
                    onPageChanged = { positions += it },
                    onNavigatePreviousItem = {},
                    onNavigateNextItem = {},
                    modifier = Modifier.size(752.dp, 700.dp),
                    twoColumns = true
                )
            }
            composeRule.waitUntil(10_000) { pageCount > 4 }
            composeRule.waitForIdle()
            val dir = File(context.cacheDir, "text-shots").apply { mkdirs() }
            fun shot(name: String) {
                val image = composeRule.onRoot().captureToImage().asAndroidBitmap()
                FileOutputStream(File(dir, name)).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            shot("spread_0.png")

            // Tap the right third: the next spread starts two pages later.
            composeRule.onRoot().tapAt(0.9f)
            composeRule.waitForIdle()
            assertEquals(2, positions.last())
            shot("spread_1.png")

            composeRule.onRoot().tapAt(0.1f)
            composeRule.waitForIdle()
            assertEquals(0, positions.last())
            assertTrue(positions.all { it % 2 == 0 })
        } finally {
            file.delete()
        }
    }
}

private fun SemanticsNodeInteraction.tapAt(xFraction: Float) =
    performTouchInput { click(Offset(width * xFraction, height / 2f)) }
