package com.paper.reader

import android.graphics.Bitmap
import com.paper.reader.core.domain.FlaggedExcelExporter
import com.paper.reader.core.domain.FlaggedPage
import com.paper.reader.core.domain.FlaggedPageRepository
import com.paper.reader.core.model.ChapterKind
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.MediaType
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.ServerLibrary
import com.paper.reader.reader.comic.PageSource
import com.paper.reader.reader.comic.StripPageImage
import com.paper.reader.reader.common.FilteredPageSource
import java.io.ByteArrayInputStream
import java.util.TimeZone
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlaggedPagesAndExcelExportTests {

    private fun sampleFlaggedPages(): List<FlaggedPage> = listOf(
        FlaggedPage(
            id = "fp-1",
            itemKey = "s:srv-10",
            targetMode = "stream_pages",
            targetId = "srv-10",
            seriesTitle = "Dandadan & Friends <Vol. 1>",
            chapterTitle = "Ch. 10",
            sourcePath = "manga/Dandadan/ch_010.cbz",
            mediaType = "Manga",
            pageIndex = 23,
            subPage = 0,
            totalPages = 24,
            isEpub = false,
            reason = "Discord / donation promo",
            note = "Join discord.gg/scans \"Recruiting\" \u0000 🚀",
            flaggedAtEpochMillis = 1_765_000_000_000L
        ),
        FlaggedPage(
            id = "fp-2",
            itemKey = "s:srv-2",
            targetMode = "local",
            targetId = "ch-2",
            seriesTitle = "Dandadan & Friends <Vol. 1>",
            chapterTitle = "Ch. 2",
            sourcePath = "manga/Dandadan/ch_002.cbz",
            mediaType = "Manga",
            pageIndex = 0,
            subPage = 0,
            totalPages = 20,
            isEpub = false,
            reason = "Scanlation / credit page",
            note = null,
            flaggedAtEpochMillis = 1_764_900_000_000L
        ),
        FlaggedPage(
            id = "fp-3",
            itemKey = "c:local-epub-1",
            targetMode = "local",
            targetId = "local-epub-1",
            seriesTitle = "Ascendance of a Bookworm",
            chapterTitle = "Volume 1",
            sourcePath = "/Paper/Books/Bookworm_Vol1.epub",
            mediaType = "EPUB",
            pageIndex = 14,
            subPage = 2,
            totalPages = 18,
            isEpub = true,
            reason = "Not part of chapter",
            note = "Translator's Ko-fi page",
            flaggedAtEpochMillis = 1_765_100_000_000L
        )
    )

    private fun sampleFlaggedChapters(): List<ServerItemModel> = listOf(
        ServerItemModel(
            id = "srv-bad-1",
            library = ServerLibrary.MANGA,
            kind = MediaType.COMIC,
            relPath = "manga/One Piece/ch_1100.cbz",
            title = "One Piece Ch. 1100",
            format = "cbz",
            seriesId = "ser-op",
            seriesName = "One Piece",
            number = 1100.0,
            flagged = true,
            flagReason = "Missing pages — Pages 10-12 missing",
            flaggedAtEpochMillis = 1_765_050_000_000L,
            flagPendingSync = false
        )
    )

    @Test
    fun excelExport_producesValidWellFormedOoxmlWorkbookWithAllSheetsAndEscapedContent() {
        val bytes = FlaggedExcelExporter.buildWorkbookBytes(
            flaggedPages = sampleFlaggedPages(),
            flaggedChapters = sampleFlaggedChapters(),
            exportedAtMillis = 1_765_200_000_000L,
            timeZone = TimeZone.getTimeZone("UTC")
        )
        assertTrue("Workbook bytes should be non-empty", bytes.size > 500)

        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entries[entry.name] = zis.readBytes()
                zis.closeEntry()
            }
        }

        val requiredEntries = listOf(
            "[Content_Types].xml",
            "_rels/.rels",
            "xl/workbook.xml",
            "xl/_rels/workbook.xml.rels",
            "xl/styles.xml",
            "xl/sharedStrings.xml",
            "xl/worksheets/sheet1.xml",
            "xl/worksheets/sheet2.xml",
            "xl/worksheets/sheet3.xml"
        )
        requiredEntries.forEach { path ->
            assertTrue("Missing OOXML entry: $path", entries.containsKey(path))
        }

        // Every XML file inside the .xlsx must parse cleanly with a strict XML parser.
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        entries.forEach { (name, xmlBytes) ->
            val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
            assertTrue("Empty XML document for $name", doc.documentElement != null)
        }

        // Verify sheet names in workbook.xml.
        val workbookDoc = factory.newDocumentBuilder().parse(ByteArrayInputStream(entries["xl/workbook.xml"]!!))
        val sheetNodes = workbookDoc.getElementsByTagName("sheet")
        assertEquals(3, sheetNodes.length)
        assertEquals("Flagged Pages", sheetNodes.item(0).attributes.getNamedItem("name").nodeValue)
        assertEquals("Flagged Chapters", sheetNodes.item(1).attributes.getNamedItem("name").nodeValue)
        assertEquals("Summary", sheetNodes.item(2).attributes.getNamedItem("name").nodeValue)

        // Parse sharedStrings.xml and verify all expected data, natural ordering, and safe escaping.
        val sstDoc = factory.newDocumentBuilder().parse(ByteArrayInputStream(entries["xl/sharedStrings.xml"]!!))
        val tNodes = sstDoc.getElementsByTagName("t")
        val sharedStrings = (0 until tNodes.length).map { tNodes.item(it).textContent }

        assertTrue(sharedStrings.contains("Series / Book"))
        assertTrue(sharedStrings.contains("Page #"))
        assertTrue(sharedStrings.contains("File / Server Path"))
        assertTrue(sharedStrings.contains("Dandadan & Friends <Vol. 1>"))
        assertTrue(sharedStrings.contains("Join discord.gg/scans \"Recruiting\"  🚀"))
        assertTrue(sharedStrings.contains("manga/One Piece/ch_1100.cbz"))
        assertTrue(sharedStrings.contains("Ch. 15 · Page 3 of 18"))

        // Verify Flagged Pages row order: Ascendance first, then Dandadan Ch. 2 before Ch. 10 (natural sort!).
        val sheet1Doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(entries["xl/worksheets/sheet1.xml"]!!))
        val rows = sheet1Doc.getElementsByTagName("row")
        assertEquals(4, rows.length) // 1 header + 3 flagged pages

        fun cellString(rowIdx: Int, colIdx: Int): String {
            val row = rows.item(rowIdx)
            val cells = row.childNodes
            val cell = cells.item(colIdx)
            val value = cell.textContent
            val typeAttr = cell.attributes.getNamedItem("t")?.nodeValue
            return if (typeAttr == "s") sharedStrings[value.toInt()] else value
        }

        // Row 2 -> Ascendance of a Bookworm, Page # = 15
        assertEquals("Ascendance of a Bookworm", cellString(1, 0))
        assertEquals("15", cellString(1, 3))
        // Row 3 -> Dandadan Ch. 2 (naturally before Ch. 10!), Page # = 1
        assertEquals("Ch. 2", cellString(2, 1))
        assertEquals("1", cellString(2, 3))
        // Row 4 -> Dandadan Ch. 10, Page # = 24
        assertEquals("Ch. 10", cellString(3, 1))
        assertEquals("24", cellString(3, 3))
    }

    @Test
    fun excelExport_columnLetterMappingAndEmptyExport() {
        assertEquals("A", FlaggedExcelExporter.columnLetter(0))
        assertEquals("K", FlaggedExcelExporter.columnLetter(10))
        assertEquals("Z", FlaggedExcelExporter.columnLetter(25))
        assertEquals("AA", FlaggedExcelExporter.columnLetter(26))
        assertEquals("AB", FlaggedExcelExporter.columnLetter(27))

        val emptyBytes = FlaggedExcelExporter.buildWorkbookBytes(emptyList(), emptyList())
        assertTrue(emptyBytes.size > 300)
    }

    @Test
    fun userFlaggedAndAutoPromoPages_combinedCleanlyInFilteredPageSource() {
        val stub = object : PageSource {
            override val pageCount = 8
            override val knownAspectRatios = List(8) { 0.7f }
            override fun cachedImage(index: Int): Bitmap? = null
            override suspend fun image(index: Int, targetWidthPx: Int?): Bitmap? = null
            override suspend fun stripImage(index: Int, targetWidthPx: Int): StripPageImage? = null
            override suspend fun probeAspectRatio(index: Int): Float = 0.7f
            override fun close() = Unit
        }
        // Auto-detected promo at page 0 & 7, plus user-flagged middle page 3.
        val combined = setOf(0, 7) + setOf(3)
        val filtered = FilteredPageSource(stub, excludedIndices = combined)
        assertEquals(5, filtered.pageCount)
        assertEquals(listOf(1, 2, 4, 5, 6), (0 until filtered.pageCount).map { filtered.originalIndex(it) })
        // When on original page 3 (just flagged), visibleIndexFor(3) advances cleanly to original page 4 (visible 2).
        assertEquals(2, filtered.visibleIndexFor(3))
        assertEquals(4, filtered.originalIndex(filtered.visibleIndexFor(3)))
    }

    @Test
    fun flaggedPage_resolveOpenTargetPrefersDownloadedLocalCopy() {
        val fp = sampleFlaggedPages().first()
        val downloaded = ChapterModel(
            id = "local-dl-10",
            title = "Ch. 10",
            sortOrder = 10,
            kind = ChapterKind.CBZ,
            fileNames = listOf("ch_010.cbz"),
            lastPosition = 0,
            pageCount = 24,
            lastOpenedEpochMillis = null,
            addedAtEpochMillis = 1L,
            mediaType = MediaType.COMIC,
            remoteId = "srv-10"
        )
        val resolved = FlaggedPageRepository.resolveOpenTarget(
            flagged = fp,
            localChapters = listOf(downloaded),
            serverItems = emptyList(),
            serverReachable = false
        )
        assertTrue(resolved is OpenTarget.LocalChapter)
        val localTarget = resolved as OpenTarget.LocalChapter
        assertEquals("local-dl-10", localTarget.chapterId)
        assertEquals(23, localTarget.initialPage)
    }
}
