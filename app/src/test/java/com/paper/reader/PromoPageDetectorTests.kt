package com.paper.reader

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import com.paper.reader.reader.comic.PageSource
import com.paper.reader.reader.comic.StripPageImage
import com.paper.reader.reader.common.FilteredPageSource
import com.paper.reader.reader.common.PromoPageDetector
import com.paper.reader.reader.epub.EpubBlock
import com.paper.reader.reader.epub.EpubXhtmlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromoPageDetectorTests {

    @Test
    fun epubChapter_stripsLeadingAndTrailingPromoBlurbsWithoutTouchingStory() {
        val html = """
            <html><body>
              <p>Read latest chapters exclusively at FastNovelSite.com</p>
              <hr/>
              <h1>Chapter 14: The Glass Tower</h1>
              <p>Rain tapped softly against the library windows as Elena opened the leather ledger.</p>
              <p>Inside were three maps drawn in faded crimson ink.</p>
              <hr/>
              <p>Translated by MoonTL | Proofread by Star | Quality Check: Nova</p>
              <p>Join our Discord server at discord.gg/moontl and support us on ko-fi.com/moontl!</p>
            </body></html>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val parsed = EpubXhtmlParser.parse(
            spineIndex = 3,
            chapterHref = "ch14.xhtml",
            htmlBytes = html,
            linkColor = Color.Blue,
            skipPromoPages = true
        )
        assertFalse(parsed.isPromoChapter)
        val texts = parsed.blocks.mapNotNull {
            when (it) {
                is EpubBlock.Heading -> it.text.text
                is EpubBlock.Paragraph -> it.text.text
                else -> null
            }
        }
        assertEquals(
            listOf(
                "Chapter 14: The Glass Tower",
                "Rain tapped softly against the library windows as Elena opened the leather ledger.",
                "Inside were three maps drawn in faded crimson ink."
            ),
            texts
        )
    }

    @Test
    fun standalonePromoEpubSpineFile_markedAsPromoChapter() {
        val html = """
            <html><body>
              <h1>Credits &amp; Recruitment</h1>
              <p>Brought to you by Aurora Scans. We are recruiting Translators, Proofreaders, and Typesetters!</p>
              <p>Join our Discord: discord.gg/aurorascans or support us on patreon.com/aurorascans.</p>
            </body></html>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val parsed = EpubXhtmlParser.parse(
            spineIndex = 0,
            chapterHref = "credits.xhtml",
            htmlBytes = html,
            linkColor = Color.Blue,
            skipPromoPages = true
        )
        assertTrue(parsed.isPromoChapter)
    }

    @Test
    fun filteredPageSource_mapsVisibleAndOriginalIndicesCleanly() {
        val stub = object : PageSource {
            override val pageCount = 6
            override val knownAspectRatios = listOf(0.7f, 0.68f, 0.71f, 0.72f, 0.70f, 0.75f)
            override fun cachedImage(index: Int): Bitmap? = null
            override suspend fun image(index: Int, targetWidthPx: Int?): Bitmap? = null
            override suspend fun stripImage(index: Int, targetWidthPx: Int): StripPageImage? = null
            override suspend fun probeAspectRatio(index: Int): Float? = knownAspectRatios[index]
            override fun close() = Unit
        }
        // Hide page 0 (opening promo) and page 5 (ending credits).
        val filtered = FilteredPageSource(stub, excludedIndices = setOf(0, 5))
        assertEquals(4, filtered.pageCount)
        assertEquals(listOf(0.68f, 0.71f, 0.72f, 0.70f), filtered.knownAspectRatios)
        assertEquals(1, filtered.originalIndex(0))
        assertEquals(4, filtered.originalIndex(3))
        // Opening saved page 0 maps cleanly to visible 0 (original page 1).
        assertEquals(0, filtered.visibleIndexFor(0))
        assertEquals(0, filtered.visibleIndexFor(1))
        assertEquals(2, filtered.visibleIndexFor(3))
        assertEquals(3, filtered.visibleIndexFor(5))
    }

    @Test
    fun epubPages_stripAllDiscordLinksAnchorsAndBannersEverywhereWhilePreservingStory() {
        val html = """
            <html><body>
              <h1>Chapter 7: Midnight Pact</h1>
              <p>The discord between the two kingdoms lasted a century.</p>
              <p><a href="https://discord.gg/midchapter">Join our Discord!</a></p>
              <p>Join our Discord server at <a href="https://discord.com/invite/xyz123">this link</a>!</p>
              <p><a href="https://discord.gg/banner"><img src="images/discord_promo.png" alt="Discord"/></a></p>
              <p>Elena whispered, <em>"Run!"</em> (https://discord.gg/novels123)</p>
              <p>https://dsc.gg/webnovels</p>
              <p>Read <a href="ch08.xhtml">Chapter 8</a> next.</p>
            </body></html>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val parsed = EpubXhtmlParser.parse(
            spineIndex = 7,
            chapterHref = "ch07.xhtml",
            htmlBytes = html,
            linkColor = Color.Blue,
            skipPromoPages = false // Discord link stripping works on every EPUB page!
        )
        assertFalse(parsed.isPromoChapter)
        // Banner image inside Discord <a> must be gone too.
        assertTrue(parsed.blocks.none { it is EpubBlock.InlineImage || it is EpubBlock.FullImage })

        val texts = parsed.blocks.mapNotNull {
            when (it) {
                is EpubBlock.Heading -> it.text.text
                is EpubBlock.Paragraph -> it.text.text
                else -> null
            }
        }
        assertEquals(
            listOf(
                "Chapter 7: Midnight Pact",
                "The discord between the two kingdoms lasted a century.",
                "Elena whispered, \"Run!\"",
                "Read Chapter 8 next."
            ),
            texts
        )
        // Italic span on "Run!" must still be preserved after stripping the inline Discord URL.
        val elenaBlock = parsed.blocks.filterIsInstance<EpubBlock.Paragraph>().first { it.text.text.startsWith("Elena") }
        assertTrue(elenaBlock.text.spanStyles.any { it.item.fontStyle == androidx.compose.ui.text.font.FontStyle.Italic })
    }

    @Test
    fun epubDiscordOnlySpineFile_becomesEmptyPromoChapter() {
        val html = """
            <html><body>
              <p><a href="https://discord.gg/onlydiscord">Join our Discord community</a></p>
            </body></html>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val parsed = EpubXhtmlParser.parse(
            spineIndex = 0,
            chapterHref = "discord.xhtml",
            htmlBytes = html,
            linkColor = Color.Blue,
            skipPromoPages = true
        )
        assertTrue(parsed.isPromoChapter)
        assertTrue(parsed.blocks.isEmpty())
    }
}
