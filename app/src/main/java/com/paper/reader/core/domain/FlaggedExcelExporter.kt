package com.paper.reader.core.domain

import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.ServerItemModel
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Generates a real, spec-compliant Microsoft Excel Open XML (`.xlsx`) workbook containing all
 * user-flagged non-chapter pages, flagged chapters, and a breakdown summary sheet.
 *
 * Uses only standard JDK `ZipOutputStream` + OOXML SpreadsheetML (with shared string table,
 * styled frozen headers, auto-filters, and column widths) so it opens cleanly in Microsoft Excel,
 * Google Sheets, LibreOffice Calc, and Apple Numbers with zero external dependency overhead.
 */
object FlaggedExcelExporter {

    const val MIME_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    fun defaultFileName(nowMillis: Long = System.currentTimeMillis()): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return "paper-flagged-items-${fmt.format(Date(nowMillis))}.xlsx"
    }

    /** Writes a complete `.xlsx` workbook directly into [outputStream]. */
    fun writeToStream(
        flaggedPages: List<FlaggedPage>,
        flaggedChapters: List<ServerItemModel>,
        outputStream: OutputStream,
        exportedAtMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ) {
        val bytes = buildWorkbookBytes(flaggedPages, flaggedChapters, exportedAtMillis, timeZone)
        outputStream.write(bytes)
        outputStream.flush()
    }

    /** Builds the complete `.xlsx` workbook as a byte array. */
    fun buildWorkbookBytes(
        flaggedPages: List<FlaggedPage>,
        flaggedChapters: List<ServerItemModel>,
        exportedAtMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): ByteArray {
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
            this.timeZone = timeZone
        }
        val strings = SharedStringTable()

        val sortedPages = flaggedPages.sortedWith { a, b ->
            NaturalOrder.compareStrings(a.seriesTitle, b.seriesTitle)
                .takeIf { it != 0 }
                ?: NaturalOrder.compareStrings(a.chapterTitle.orEmpty(), b.chapterTitle.orEmpty())
                    .takeIf { it != 0 }
                ?: a.pageIndex.compareTo(b.pageIndex)
                    .takeIf { it != 0 }
                ?: a.subPage.compareTo(b.subPage)
        }

        val sortedChapters = flaggedChapters.sortedWith { a, b ->
            val sa = a.seriesName?.takeIf(String::isNotBlank) ?: a.title
            val sb = b.seriesName?.takeIf(String::isNotBlank) ?: b.title
            NaturalOrder.compareStrings(sa, sb)
                .takeIf { it != 0 }
                ?: NaturalOrder.serverItemComparator.compare(a, b)
        }

        val pagesSheetXml = buildFlaggedPagesSheet(sortedPages, dateFmt, strings)
        val chaptersSheetXml = buildFlaggedChaptersSheet(sortedChapters, dateFmt, strings)
        val summarySheetXml = buildSummarySheet(sortedPages, sortedChapters, exportedAtMillis, dateFmt, strings)
        val sharedStringsXml = strings.toXml()

        val baos = ByteArrayOutputStream(16 * 1024)
        ZipOutputStream(baos).use { zip ->
            writeZipEntry(zip, "[Content_Types].xml", CONTENT_TYPES_XML)
            writeZipEntry(zip, "_rels/.rels", ROOT_RELS_XML)
            writeZipEntry(zip, "xl/workbook.xml", WORKBOOK_XML)
            writeZipEntry(zip, "xl/_rels/workbook.xml.rels", WORKBOOK_RELS_XML)
            writeZipEntry(zip, "xl/styles.xml", STYLES_XML)
            writeZipEntry(zip, "xl/sharedStrings.xml", sharedStringsXml)
            writeZipEntry(zip, "xl/worksheets/sheet1.xml", pagesSheetXml)
            writeZipEntry(zip, "xl/worksheets/sheet2.xml", chaptersSheetXml)
            writeZipEntry(zip, "xl/worksheets/sheet3.xml", summarySheetXml)
        }
        return baos.toByteArray()
    }

    private fun buildFlaggedPagesSheet(
        pages: List<FlaggedPage>,
        dateFmt: SimpleDateFormat,
        strings: SharedStringTable
    ): String {
        val headers = listOf(
            "Series / Book",
            "Chapter / Volume",
            "Media Type",
            "Page #",
            "Total Pages",
            "Page Location",
            "Reason",
            "Notes",
            "File / Server Path",
            "Flagged Date",
            "Item Key"
        )
        val colWidths = listOf(28, 24, 13, 10, 12, 22, 26, 32, 44, 21, 20)
        val rows = pages.map { p ->
            listOf<CellValue>(
                CellValue.Text(p.seriesTitle),
                CellValue.Text(p.chapterTitle.orEmpty()),
                CellValue.Text(p.mediaType),
                CellValue.Number(p.oneBasedPageNumber.toLong()),
                if (p.totalPages > 0) CellValue.Number(p.totalPages.toLong()) else CellValue.Text(""),
                CellValue.Text(p.pageLocationLabel),
                CellValue.Text(p.reason),
                CellValue.Text(p.note.orEmpty()),
                CellValue.Text(p.sourcePath.orEmpty()),
                CellValue.Text(dateFmt.format(Date(p.flaggedAtEpochMillis))),
                CellValue.Text(p.itemKey)
            )
        }
        return buildWorksheetXml(
            headers = headers,
            colWidths = colWidths,
            rows = rows,
            strings = strings,
            tabSelected = true,
            includeAutoFilter = true
        )
    }

    private fun buildFlaggedChaptersSheet(
        chapters: List<ServerItemModel>,
        dateFmt: SimpleDateFormat,
        strings: SharedStringTable
    ): String {
        val headers = listOf(
            "Series / Book",
            "Chapter / Volume",
            "Media Type",
            "Format",
            "Reason",
            "Sync Status",
            "File / Server Path",
            "Flagged Date",
            "Item ID"
        )
        val colWidths = listOf(28, 24, 13, 10, 34, 15, 46, 21, 22)
        val rows = chapters.map { item ->
            val series = item.seriesName?.takeIf(String::isNotBlank) ?: item.title
            val chapter = if (!item.seriesName.isNullOrBlank()) item.displayChapterLabel else ""
            val dateText = item.flaggedAtEpochMillis?.let { dateFmt.format(Date(it)) }.orEmpty()
            listOf<CellValue>(
                CellValue.Text(series),
                CellValue.Text(chapter),
                CellValue.Text(item.kind.wireName.replaceFirstChar { it.uppercase() }),
                CellValue.Text(item.format.uppercase(Locale.US)),
                CellValue.Text(item.flagReason ?: "Issue reported"),
                CellValue.Text(if (item.flagPendingSync) "Pending Sync" else "Synced"),
                CellValue.Text(item.relPath),
                CellValue.Text(dateText),
                CellValue.Text(item.id)
            )
        }
        return buildWorksheetXml(
            headers = headers,
            colWidths = colWidths,
            rows = rows,
            strings = strings,
            tabSelected = false,
            includeAutoFilter = true
        )
    }

    private fun buildSummarySheet(
        pages: List<FlaggedPage>,
        chapters: List<ServerItemModel>,
        exportedAtMillis: Long,
        dateFmt: SimpleDateFormat,
        strings: SharedStringTable
    ): String {
        val uniqueSeries = buildSet {
            pages.forEach { add(it.seriesTitle.lowercase(Locale.US)) }
            chapters.forEach { add((it.seriesName?.takeIf(String::isNotBlank) ?: it.title).lowercase(Locale.US)) }
        }
        val rows = mutableListOf<List<CellValue>>(
            listOf(CellValue.Text("Exported At"), CellValue.Text(dateFmt.format(Date(exportedAtMillis)))),
            listOf(CellValue.Text("Total Flagged Pages"), CellValue.Number(pages.size.toLong())),
            listOf(CellValue.Text("Total Flagged Chapters"), CellValue.Number(chapters.size.toLong())),
            listOf(CellValue.Text("Unique Series / Books Affected"), CellValue.Number(uniqueSeries.size.toLong()))
        )
        if (pages.isNotEmpty()) {
            rows += listOf(CellValue.Text(""), CellValue.Text(""))
            rows += listOf(CellValue.Text("Flagged Pages by Reason"), CellValue.Text("Count"))
            pages.groupingBy { it.reason }.eachCount()
                .entries
                .sortedByDescending { it.value }
                .forEach { (reason, count) ->
                    rows += listOf(CellValue.Text(reason), CellValue.Number(count.toLong()))
                }
        }
        return buildWorksheetXml(
            headers = listOf("Metric", "Value"),
            colWidths = listOf(34, 26),
            rows = rows,
            strings = strings,
            tabSelected = false,
            includeAutoFilter = false
        )
    }

    private sealed interface CellValue {
        data class Text(val value: String) : CellValue
        data class Number(val value: Long) : CellValue
    }

    private fun buildWorksheetXml(
        headers: List<String>,
        colWidths: List<Int>,
        rows: List<List<CellValue>>,
        strings: SharedStringTable,
        tabSelected: Boolean,
        includeAutoFilter: Boolean
    ): String {
        val sb = StringBuilder(4096)
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        val tabAttr = if (tabSelected) """ tabSelected="1"""" else ""
        sb.append(
            """<sheetViews><sheetView$tabAttr workbookViewId="0">""" +
                """<pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/>""" +
                """</sheetView></sheetViews>"""
        )
        sb.append("""<sheetFormatPr defaultRowHeight="20"/>""")
        sb.append("<cols>")
        colWidths.forEachIndexed { i, width ->
            val col = i + 1
            sb.append("""<col min="$col" max="$col" width="$width" customWidth="1"/>""")
        }
        sb.append("</cols>")
        sb.append("<sheetData>")

        // Row 1: Styled Header
        sb.append("""<row r="1" ht="24" customHeight="1">""")
        headers.forEachIndexed { colIdx, title ->
            val ref = "${columnLetter(colIdx)}1"
            val sIdx = strings.add(title)
            sb.append("""<c r="$ref" t="s" s="1"><v>$sIdx</v></c>""")
        }
        sb.append("</row>")

        // Data rows
        rows.forEachIndexed { rowOffset, cells ->
            val rowNum = rowOffset + 2
            sb.append("""<row r="$rowNum">""")
            cells.forEachIndexed { colIdx, cell ->
                val ref = "${columnLetter(colIdx)}$rowNum"
                when (cell) {
                    is CellValue.Number -> {
                        sb.append("""<c r="$ref" s="2"><v>${cell.value}</v></c>""")
                    }
                    is CellValue.Text -> {
                        if (cell.value.isNotEmpty()) {
                            val sIdx = strings.add(cell.value)
                            sb.append("""<c r="$ref" t="s" s="0"><v>$sIdx</v></c>""")
                        } else {
                            sb.append("""<c r="$ref" s="0"/>""")
                        }
                    }
                }
            }
            sb.append("</row>")
        }
        sb.append("</sheetData>")

        if (includeAutoFilter && headers.isNotEmpty()) {
            val lastCol = columnLetter(headers.lastIndex)
            val lastRow = (rows.size + 1).coerceAtLeast(1)
            sb.append("""<autoFilter ref="A1:$lastCol$lastRow"/>""")
        }
        sb.append("</worksheet>")
        return sb.toString()
    }

    private class SharedStringTable {
        private val indexByValue = LinkedHashMap<String, Int>()
        private var totalCount = 0

        fun add(raw: String): Int {
            val clean = sanitizeXmlChars(raw)
            totalCount++
            return indexByValue.getOrPut(clean) { indexByValue.size }
        }

        fun toXml(): String {
            val sb = StringBuilder(indexByValue.size * 32 + 160)
            sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            sb.append(
                """<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" """ +
                    """count="$totalCount" uniqueCount="${indexByValue.size}">"""
            )
            for (value in indexByValue.keys) {
                sb.append("""<si><t xml:space="preserve">""")
                appendXmlEscaped(sb, value)
                sb.append("</t></si>")
            }
            sb.append("</sst>")
            return sb.toString()
        }
    }

    internal fun columnLetter(zeroBasedIndex: Int): String {
        var n = zeroBasedIndex
        val chars = StringBuilder()
        while (n >= 0) {
            chars.append(('A'.code + (n % 26)).toChar())
            n = (n / 26) - 1
        }
        return chars.reverse().toString()
    }

    private fun sanitizeXmlChars(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        var changed = false
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val step = Character.charCount(cp)
            val valid = cp == 0x9 || cp == 0xA || cp == 0xD ||
                (cp in 0x20..0xD7FF) ||
                (cp in 0xE000..0xFFFD) ||
                (cp in 0x10000..0x10FFFF)
            if (valid) {
                out.appendCodePoint(cp)
            } else {
                changed = true
            }
            i += step
        }
        return if (changed) out.toString() else text
    }

    private fun appendXmlEscaped(sb: StringBuilder, text: String) {
        for (c in text) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(c)
            }
        }
    }

    private fun writeZipEntry(zip: ZipOutputStream, path: String, xmlContent: String) {
        zip.putNextEntry(ZipEntry(path))
        zip.write(xmlContent.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private val CONTENT_TYPES_XML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
          <Default Extension="xml" ContentType="application/xml"/>
          <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
          <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
          <Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
          <Override PartName="/xl/worksheets/sheet3.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
          <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
          <Override PartName="/xl/sharedStrings.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml"/>
        </Types>
    """.trimIndent()

    private val ROOT_RELS_XML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
        </Relationships>
    """.trimIndent()

    private val WORKBOOK_XML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
          <sheets>
            <sheet name="Flagged Pages" sheetId="1" r:id="rId1"/>
            <sheet name="Flagged Chapters" sheetId="2" r:id="rId2"/>
            <sheet name="Summary" sheetId="3" r:id="rId3"/>
          </sheets>
        </workbook>
    """.trimIndent()

    private val WORKBOOK_RELS_XML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
          <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
          <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet3.xml"/>
          <Relationship Id="rId4" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
          <Relationship Id="rId5" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings" Target="sharedStrings.xml"/>
        </Relationships>
    """.trimIndent()

    private val STYLES_XML = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
          <fonts count="2">
            <font><sz val="11"/><color rgb="FF1A1A1A"/><name val="Calibri"/></font>
            <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
          </fonts>
          <fills count="3">
            <fill><patternFill patternType="none"/></fill>
            <fill><patternFill patternType="gray125"/></fill>
            <fill><patternFill patternType="solid"><fgColor rgb="FF2B4C59"/><bgColor indexed="64"/></patternFill></fill>
          </fills>
          <borders count="2">
            <border><left/><right/><top/><bottom/><diagonal/></border>
            <border><left/><right/><top/><bottom style="thin"><color rgb="FFD0D7DE"/></bottom><diagonal/></border>
          </borders>
          <cellStyleXfs count="1">
            <xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
          </cellStyleXfs>
          <cellXfs count="3">
            <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment vertical="top" wrapText="1"/></xf>
            <xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
            <xf numFmtId="1" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="top"/></xf>
          </cellXfs>
        </styleSheet>
    """.trimIndent()
}
