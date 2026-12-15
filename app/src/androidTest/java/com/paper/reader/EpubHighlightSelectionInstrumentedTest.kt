package com.paper.reader

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.paper.reader.core.domain.EpubHighlight
import com.paper.reader.core.domain.HighlightColor
import com.paper.reader.core.ui.PaperTheme
import com.paper.reader.reader.epub.EpubHighlightController
import com.paper.reader.reader.epub.EpubLayout
import com.paper.reader.reader.epub.EpubNavigation
import com.paper.reader.reader.epub.LocalEpubReaderView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Sandboxed on-device UI tests for EPUB text selection, word-by-word dragging across lines and
 * paragraphs, blue teardrop selection handles, and floating text-bubble notes.
 * Writes only to a temp file in `context.cacheDir` — never touches the app's real library DB.
 */
@RunWith(AndroidJUnit4::class)
class EpubHighlightSelectionInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val p1Text =
        "Alpha bravo charlie delta echo foxtrot golf hotel india juliet kilo lima mike november oscar papa quebec romeo!."
    private val p2Text =
        "Sierra tango uniform victor whiskey xray yankee zulu lantern harbor meadow river canyon forest valley!”"

    private fun buildTempEpub(context: Context): File {
        val dir = File(context.cacheDir, "epub-highlight-test").apply { mkdirs() }
        val file = File(dir, "sample-${System.nanoTime()}.epub")
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            put("mimetype", "application/epub+zip")
            put(
                "META-INF/container.xml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
                """.trimIndent()
            )
            put(
                "OEBPS/content.opf",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:identifier id="uid">test-book</dc:identifier>
                    <dc:title>Highlight Test Book</dc:title>
                  </metadata>
                  <manifest>
                    <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="ch1"/>
                  </spine>
                </package>
                """.trimIndent()
            )
            put(
                "OEBPS/ch1.xhtml",
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>Chapter 1</title></head>
                  <body>
                    <h1>Chapter One</h1>
                    <p>$p1Text</p>
                    <p>$p2Text</p>
                  </body>
                </html>
                """.trimIndent()
            )
        }
        return file
    }

    /** Returns the center in root coordinates of [word] inside the Text node matched by [node]. */
    private fun wordCenterInRoot(node: SemanticsNodeInteraction, text: String, word: String): Offset {
        val sem = node.fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        val action = sem.config[SemanticsActions.GetTextLayoutResult]
        action.action?.invoke(results)
        val lr = results.first()
        val idx = text.indexOf(word)
        require(idx >= 0) { "Word '$word' not found in '$text'" }
        val midIdx = idx + word.length / 2
        val box = lr.getBoundingBox(midIdx)
        return sem.positionInRoot + box.center
    }

    private fun setupReader(
        highlights: MutableList<EpubHighlight>,
        epubFile: File,
        layout: EpubLayout = EpubLayout(columns = 1)
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val extractDir = File(context.cacheDir, "epub-highlight-extract").apply { mkdirs() }
        composeRule.setContent {
            PaperTheme {
                val controller = EpubHighlightController(
                    highlights = highlights.toList(),
                    onAddHighlight = { spine, block, startOff, endBlock, endOff, selected, note, color ->
                        val h = EpubHighlight(
                            id = UUID.randomUUID().toString(),
                            bookKey = "test-book",
                            spineIndex = spine,
                            blockIndex = block,
                            startOffset = startOff,
                            endBlockIndex = endBlock,
                            endOffset = endOff,
                            selectedText = selected,
                            note = note?.trim()?.takeIf { it.isNotEmpty() },
                            color = color,
                            createdAt = 1L,
                            updatedAt = 1L
                        )
                        highlights.add(h)
                        h
                    },
                    onUpdateNote = { id, note ->
                        val i = highlights.indexOfFirst { it.id == id }
                        if (i >= 0) highlights[i] = highlights[i].copy(note = note?.trim()?.takeIf { it.isNotEmpty() })
                    },
                    onUpdateColor = { id, color ->
                        val i = highlights.indexOfFirst { it.id == id }
                        if (i >= 0) highlights[i] = highlights[i].copy(color = color)
                    },
                    onDeleteHighlight = { id -> highlights.removeAll { it.id == id } }
                )
                LocalEpubReaderView(
                    chapterId = "test-ch",
                    epubFile = epubFile,
                    extractDir = extractDir,
                    spineIndex = 0,
                    textScale = 1.0f,
                    onSpineCountResolved = {},
                    onSpineIndexChanged = {},
                    layout = layout,
                    navigation = EpubNavigation(null, null, {}, {}),
                    highlightController = controller,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasText("Alpha bravo", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun longPressAndSlideSelectsWordByWordNotEndOfRow() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val epub = buildTempEpub(context)
        val highlights = mutableStateListOf<EpubHighlight>()
        try {
            setupReader(highlights, epub)

            val p1Node = composeRule.onNodeWithText("Alpha bravo", substring = true)
            val bravoPos = wordCenterInRoot(p1Node, p1Text, "bravo")
            val deltaPos = wordCenterInRoot(p1Node, p1Text, "delta")

            // Long-press "bravo" and slide smoothly to "delta" on the same row.
            composeRule.onRoot().performTouchInput {
                down(bravoPos)
                advanceEventTime(650)
                val steps = 10
                for (i in 1..steps) {
                    val t = i / steps.toFloat()
                    moveTo(Offset(bravoPos.x + (deltaPos.x - bravoPos.x) * t, bravoPos.y + (deltaPos.y - bravoPos.y) * t))
                    advanceEventTime(20)
                }
                up()
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("selection_handle_start").assertIsDisplayed()
            composeRule.onNodeWithTag("selection_handle_end").assertIsDisplayed()

            composeRule.onNodeWithText("Highlight").performClick()
            composeRule.waitForIdle()

            assertEquals(1, highlights.size)
            assertEquals("bravo charlie delta", highlights.single().selectedText)
        } finally {
            epub.delete()
        }
    }

    @Test
    fun draggingBlueHandleExtendsWordByWordAcrossRowsAndParagraphsAndShowsNoteBubble() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val epub = buildTempEpub(context)
        val highlights = mutableStateListOf<EpubHighlight>()
        try {
            setupReader(highlights, epub)

            val p1Node = composeRule.onNodeWithText("Alpha bravo", substring = true)
            val p2Node = composeRule.onNodeWithText("Sierra tango", substring = true)
            val romeoPos = wordCenterInRoot(p1Node, p1Text, "romeo")
            val uniformPos = wordCenterInRoot(p2Node, p2Text, "uniform")

            // 1. Long-press only "romeo" at the end of paragraph 1 and lift.
            composeRule.onRoot().performTouchInput {
                down(romeoPos)
                advanceEventTime(650)
                up()
            }
            composeRule.waitForIdle()

            // 2. Drag the right blue handle down into paragraph 2 onto "uniform".
            val endHandleCenter = composeRule.onNodeWithTag("selection_handle_end")
                .fetchSemanticsNode().boundsInRoot.center
            // Account for the teardrop knob sitting just below the baseline (same drop as text center).
            val targetHandleDrop = Offset(uniformPos.x, uniformPos.y + (endHandleCenter.y - romeoPos.y))
            composeRule.onRoot().performTouchInput {
                down(endHandleCenter)
                val steps = 16
                for (i in 1..steps) {
                    val t = i / steps.toFloat()
                    moveTo(
                        Offset(
                            endHandleCenter.x + (targetHandleDrop.x - endHandleCenter.x) * t,
                            endHandleCenter.y + (targetHandleDrop.y - endHandleCenter.y) * t
                        )
                    )
                    advanceEventTime(20)
                }
                up()
            }
            composeRule.waitForIdle()

            // 3. Add a note inside the floating text bubble and save.
            composeRule.onNodeWithText("Add Note").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("epub_note_input").performTextInput("Cross-paragraph note!")
            composeRule.onNodeWithText("Save").performClick()
            composeRule.waitForIdle()

            assertEquals(1, highlights.size)
            val saved = highlights.single()
            assertTrue("Expected cross-paragraph selection starting with romeo, got: ${saved.selectedText}", saved.selectedText.startsWith("romeo"))
            assertTrue("Expected cross-paragraph selection containing Sierra tango uniform, got: ${saved.selectedText}", saved.selectedText.contains("Sierra tango uniform"))
            assertFalse("Should not run all the way to the end of paragraph 2, got: ${saved.selectedText}", saved.selectedText.contains("valley"))
            assertEquals("Cross-paragraph note!", saved.note)

            // 4. Tap the highlighted passage in paragraph 2 -> floating text bubble pops up with the note!
            composeRule.onRoot().performTouchInput {
                down(uniformPos)
                advanceEventTime(40)
                up()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("epub_text_bubble").assertIsDisplayed()
            composeRule.onNodeWithText("Cross-paragraph note!").assertIsDisplayed()
        } finally {
            epub.delete()
        }
    }

    @Test
    fun continuousLongPressDragCrossesRowsAndParagraphsWithoutLifting() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val epub = buildTempEpub(context)
        val highlights = mutableStateListOf<EpubHighlight>()
        try {
            setupReader(highlights, epub)

            val p1Node = composeRule.onNodeWithText("Alpha bravo", substring = true)
            val p2Node = composeRule.onNodeWithText("Sierra tango", substring = true)
            val oscarPos = wordCenterInRoot(p1Node, p1Text, "oscar")
            val victorPos = wordCenterInRoot(p2Node, p2Text, "victor")

            // Single continuous gesture: hold "oscar" in paragraph 1, drag straight down into paragraph 2 to "victor".
            composeRule.onRoot().performTouchInput {
                down(oscarPos)
                advanceEventTime(650)
                val steps = 16
                for (i in 1..steps) {
                    val t = i / steps.toFloat()
                    moveTo(
                        Offset(
                            oscarPos.x + (victorPos.x - oscarPos.x) * t,
                            oscarPos.y + (victorPos.y - oscarPos.y) * t
                        )
                    )
                    advanceEventTime(20)
                }
                up()
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Highlight").performClick()
            composeRule.waitForIdle()

            assertEquals(1, highlights.size)
            val sel = highlights.single().selectedText
            assertTrue("Expected selection starting at oscar, got: $sel", sel.startsWith("oscar papa quebec romeo"))
            assertTrue("Expected selection ending at victor, got: $sel", sel.endsWith("Sierra tango uniform victor"))
        } finally {
            epub.delete()
        }
    }

    @Test
    fun pageFlipModeAndLeftBlueHandleBackwardDragWorkWordByWord() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val epub = buildTempEpub(context)
        val highlights = mutableStateListOf<EpubHighlight>()
        try {
            setupReader(highlights, epub, layout = EpubLayout(columns = 2, pageFlipAnimation = true))

            val p1Node = composeRule.onNodeWithText("Alpha bravo", substring = true)
            val deltaPos = wordCenterInRoot(p1Node, p1Text, "delta")
            val bravoPos = wordCenterInRoot(p1Node, p1Text, "bravo")

            // 1. Long-press "delta" and lift.
            composeRule.onRoot().performTouchInput {
                down(deltaPos)
                advanceEventTime(650)
                up()
            }
            composeRule.waitForIdle()

            // 2. Drag the LEFT blue handle backward to "bravo".
            val startHandleCenter = composeRule.onNodeWithTag("selection_handle_start")
                .fetchSemanticsNode().boundsInRoot.center
            val targetDrop = Offset(bravoPos.x, bravoPos.y + (startHandleCenter.y - deltaPos.y))
            composeRule.onRoot().performTouchInput {
                down(startHandleCenter)
                val steps = 12
                for (i in 1..steps) {
                    val t = i / steps.toFloat()
                    moveTo(
                        Offset(
                            startHandleCenter.x + (targetDrop.x - startHandleCenter.x) * t,
                            startHandleCenter.y + (targetDrop.y - startHandleCenter.y) * t
                        )
                    )
                    advanceEventTime(20)
                }
                up()
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Highlight").performClick()
            composeRule.waitForIdle()

            assertEquals(1, highlights.size)
            assertEquals("bravo charlie delta", highlights.single().selectedText)
        } finally {
            epub.delete()
        }
    }

    @Test
    fun draggingToEndOfPhraseIncludesTrailingPunctuationLikeExclamationAndDot() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val epub = buildTempEpub(context)
        val highlights = mutableStateListOf<EpubHighlight>()
        try {
            setupReader(highlights, epub)

            val p1Node = composeRule.onNodeWithText("Alpha bravo", substring = true)
            val p2Node = composeRule.onNodeWithText("Sierra tango", substring = true)
            val quebecPos = wordCenterInRoot(p1Node, p1Text, "quebec")
            val romeoPos = wordCenterInRoot(p1Node, p1Text, "romeo")

            // 1. Long-press "quebec" and slide to "romeo!." -> must include BOTH '!' and '.'!
            composeRule.onRoot().performTouchInput {
                down(quebecPos)
                advanceEventTime(650)
                val steps = 10
                for (i in 1..steps) {
                    val t = i / steps.toFloat()
                    moveTo(Offset(quebecPos.x + (romeoPos.x - quebecPos.x) * t, quebecPos.y + (romeoPos.y - quebecPos.y) * t))
                    advanceEventTime(20)
                }
                up()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Highlight").performClick()
            composeRule.waitForIdle()

            assertEquals("quebec romeo!.", highlights.last().selectedText)

            // 2. Drag right blue handle to the very end of paragraph 2 ("valley!”") -> must include '!”'!
            val forestPos = wordCenterInRoot(p2Node, p2Text, "forest")
            val valleyPos = wordCenterInRoot(p2Node, p2Text, "valley")
            composeRule.onRoot().performTouchInput {
                down(forestPos)
                advanceEventTime(650)
                up()
            }
            composeRule.waitForIdle()

            val endHandleCenter = composeRule.onNodeWithTag("selection_handle_end")
                .fetchSemanticsNode().boundsInRoot.center
            val targetDrop = Offset(valleyPos.x + 40f, valleyPos.y + (endHandleCenter.y - forestPos.y))
            composeRule.onRoot().performTouchInput {
                down(endHandleCenter)
                val steps = 10
                for (i in 1..steps) {
                    val t = i / steps.toFloat()
                    moveTo(
                        Offset(
                            endHandleCenter.x + (targetDrop.x - endHandleCenter.x) * t,
                            endHandleCenter.y + (targetDrop.y - endHandleCenter.y) * t
                        )
                    )
                    advanceEventTime(20)
                }
                up()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Highlight").performClick()
            composeRule.waitForIdle()

            assertEquals("forest valley!”", highlights.last().selectedText)
        } finally {
            epub.delete()
        }
    }
}
