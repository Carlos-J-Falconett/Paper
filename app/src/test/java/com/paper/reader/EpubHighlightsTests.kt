package com.paper.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import com.paper.reader.core.database.ReadingLogEntity
import com.paper.reader.core.domain.EpubHighlight
import com.paper.reader.core.domain.HighlightColor
import com.paper.reader.core.domain.ReadingStatsBuilder
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.MediaType
import com.paper.reader.reader.epub.EpubHighlightLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class EpubHighlightsTests {

    @Test
    fun wordAndSentenceRangesSnapCleanly() {
        val text = "“Don't panic,” she said. The well-known truth was simple!"
        // Inside "Don't"
        val word = EpubHighlightLogic.wordRangeAt(text, 3)!!
        assertEquals("Don't", text.substring(word.first, word.last + 1))

        // Inside "well-known"
        val hyphenWord = EpubHighlightLogic.wordRangeAt(text, 31)!!
        assertEquals("well-known", text.substring(hyphenWord.first, hyphenWord.last + 1))

        // Space right next to "simple" snaps to "simple"
        val near = EpubHighlightLogic.wordRangeAt(text, text.indexOf("simple") - 1)!!
        assertTrue(text.substring(near.first, near.last + 1) in setOf("was", "simple"))

        // Sentence expansion for the second sentence
        val sent2 = EpubHighlightLogic.sentenceRangeAt(text, hyphenWord.first, hyphenWord.last)
        assertEquals("The well-known truth was simple!", text.substring(sent2.first, sent2.last + 1))

        // Selection word range includes trailing punctuation like "!." and "!”"
        val exclDot = "Watch out!. Next sentence."
        val outRange = EpubHighlightLogic.selectionWordRangeAt(exclDot, exclDot.indexOf("out"))!!
        assertEquals("out!.", exclDot.substring(outRange.first, outRange.last + 1))
        val punctTap = EpubHighlightLogic.selectionWordRangeAt(exclDot, exclDot.indexOf('.'))!!
        assertEquals("out!.", exclDot.substring(punctTap.first, punctTap.last + 1))

        val quoted = "“Stop!” she gasped."
        val stopRange = EpubHighlightLogic.selectionWordRangeAt(quoted, quoted.indexOf("Stop"))!!
        assertEquals("Stop!”", quoted.substring(stopRange.first, stopRange.last + 1))
        val openQuoteRange = EpubHighlightLogic.selectionWordRangeAt(quoted, 0)!!
        assertEquals("“Stop!”", quoted.substring(openQuoteRange.first, openQuoteRange.last + 1))
    }

    @Test
    fun highlightSpansMapAcrossSplitParagraphOffsetsAndPreferNotedOverlap() {
        val hPlain = EpubHighlight(
            id = "h1", bookKey = "c:b1", spineIndex = 0, blockIndex = 2,
            startOffset = 5, endOffset = 25, selectedText = "cross-page highlight",
            note = null, color = HighlightColor.AMBER, createdAt = 1L, updatedAt = 1L
        )
        val hNoted = EpubHighlight(
            id = "h2", bookKey = "c:b1", spineIndex = 0, blockIndex = 2,
            startOffset = 12, endOffset = 20, selectedText = "page hig",
            note = "Remember this clue", color = HighlightColor.TEAL, createdAt = 2L, updatedAt = 2L
        )

        // Second page slice of the paragraph starts at blockStartOffset = 10.
        val slice = AnnotatedString("0123456789abcdefghij")
        val styled = EpubHighlightLogic.applyHighlightSpans(
            base = slice,
            spineIndex = 0,
            blockIndex = 2,
            blockStartOffset = 10,
            chapterHighlights = listOf(hPlain, hNoted),
            activeLocalRange = null,
            activeColor = Color.Cyan,
            isDark = false
        )
        // hPlain covers [5,25) -> local [0, 15); hNoted covers [12,20) -> local [2, 10) with underline.
        val plainSpan = styled.spanStyles.first { it.start == 0 && it.end == 15 }
        assertNull(plainSpan.item.textDecoration)
        val notedSpan = styled.spanStyles.first { it.start == 2 && it.end == 10 }
        assertEquals(TextDecoration.Underline, notedSpan.item.textDecoration)

        // Tapping at local offset 4 (global 14) hits both, preferring the noted highlight.
        val hit = EpubHighlightLogic.highlightAtOffset(0, 2, 10, slice.length, 4, listOf(hPlain, hNoted))
        assertEquals("h2", hit?.id)
        // Tapping at local offset 0 (global 10) hits only hPlain.
        assertEquals("h1", EpubHighlightLogic.highlightAtOffset(0, 2, 10, slice.length, 0, listOf(hPlain, hNoted))?.id)
        // Tapping past end returns null.
        assertNull(EpubHighlightLogic.highlightAtOffset(0, 2, 10, slice.length, 18, listOf(hPlain, hNoted)))

        // Multi-paragraph highlight spanning blocks 2..4 covers start tail, full middle block, and end head.
        val multi = EpubHighlight(
            id = "h3", bookKey = "c:b1", spineIndex = 0, blockIndex = 2,
            startOffset = 15, endBlockIndex = 4, endOffset = 8,
            selectedText = "multi paragraph", note = "Great scene",
            color = HighlightColor.PINK, createdAt = 3L, updatedAt = 3L
        )
        assertEquals(5..19, EpubHighlightLogic.localRangeOfHighlight(multi, 0, 2, 10, 20))
        assertEquals(0..19, EpubHighlightLogic.localRangeOfHighlight(multi, 0, 3, 0, 20))
        assertEquals(0..7, EpubHighlightLogic.localRangeOfHighlight(multi, 0, 4, 0, 20))
        assertNull(EpubHighlightLogic.localRangeOfHighlight(multi, 0, 5, 0, 20))
    }

    @Test
    fun highlightAndNoteStatsStayHiddenFromCalendarButFeedYearlyRecap() {
        val novel = ChapterModel(
            id = "b1", title = "Mistborn", sortOrder = 0, kind = ChapterKind.EPUB,
            fileNames = listOf("mistborn.epub"), lastPosition = 3, pageCount = 20,
            lastOpenedEpochMillis = 1_000L, addedAtEpochMillis = 0L, mediaType = MediaType.BOOK
        )
        val log = listOf(
            // Day 1: normal reading + 2 highlights + 1 note.
            ReadingLogEntity(
                day = "2026-12-07", itemKey = "c:b1", pages = 10, words = 2_500,
                highlightsAdded = 2, notesAdded = 1, updatedAt = 1L
            ),
            // Day 2: only added a highlight and a note (0 pages turned).
            ReadingLogEntity(
                day = "2026-12-08", itemKey = "c:b1", pages = 0, words = 0,
                highlightsAdded = 1, notesAdded = 1, updatedAt = 2L
            )
        )

        // Calendar (Reading tab) only shows actual reading day (Dec 7), not the annotation-only row.
        val monthStats = ReadingStatsBuilder.build(
            month = YearMonth.of(2026, 12),
            log = log,
            series = emptyList(),
            chapters = listOf(novel),
            serverItems = emptyList()
        )
        assertEquals(1, monthStats.daysRead)
        assertEquals(10, monthStats.pages)

        // Yearly Recap silently captures all highlights and notes across the year.
        val recap = ReadingStatsBuilder.buildYear(
            year = 2026,
            yearLog = log,
            allActiveDays = listOf(LocalDate.of(2026, 12, 7)),
            today = LocalDate.of(2026, 12, 8),
            series = emptyList(),
            chapters = listOf(novel),
            serverItems = emptyList()
        )
        assertEquals(3, recap.totalHighlights)
        assertEquals(2, recap.totalNotes)
        assertEquals(1, recap.daysRead)
        assertEquals(3, recap.topStories.single().highlights)
        assertEquals(2, recap.topStories.single().notes)
    }
}
