package com.paper.reader.core.convert.book

import kotlin.math.abs
import kotlin.math.max

/**
 * Turns the positioned lines of a PDF into a book: chapters, headings and paragraphs.
 * It is pure and unit tested (ConversionTests).
 *
 * 1. Running headers and footers, and page numbers, are removed.
 * 2. Lines are joined into paragraphs, and words hyphenated at line ends are rejoined.
 * 3. Headings are found from font size, bold, and words such as "Chapter" or "Capítulo".
 * 4. Chapters come from the PDF bookmarks when there are any, otherwise from the headings.
 */
object BookStructureBuilder {
    /** Top and bottom share of a page where running headers and footers live. */
    internal const val FURNITURE_BAND = 0.09f
    /** A line in the header/footer band that repeats on this many pages is a running header. */
    internal const val MIN_REPEATS = 3
    /** Without any structure, the book is split into sections of this many pages. */
    internal const val PAGES_PER_SECTION = 20

    private val PAGE_NUMBER = Regex(
        """^[\s\-–—|.\[\]()]*(page|pág\.?|página|p\.)?\s*(\d{1,4}|[ivxlcdm]{1,7})(\s*(of|de|/)\s*\d{1,4})?[\s\-–—|.\[\]()]*$""",
        RegexOption.IGNORE_CASE
    )
    private val CHAPTER_WORD = Regex(
        """^(chapter|chap\.|cap[íi]tulo|cap\.|chapitre|kapitel|part|parte|partie|book|libro|livre|prologue|pr[óo]logo|epilogue|ep[íi]logo|interlude|interludio|introduction|introducci[óo]n|preface|prefacio|foreword|afterword|acknowledg\w*|agradecimientos|contents|[íi]ndice)\b.*""",
        RegexOption.IGNORE_CASE
    )
    private val BARE_NUMBER = Regex("""^([IVXLCDM]{1,7}|\d{1,3})\.?$""")
    private val SCENE_BREAK = Regex("""^[\s*#~•·◆◇❖§_\-–—=+.]{1,15}$""")
    private const val SENTENCE_END = ".?!:\"”’)…»]"

    fun build(
        pages: List<PageContent>,
        outline: List<OutlineEntry> = emptyList(),
        fallbackTitle: String = "Text"
    ): StructuredBook {
        val metrics = Metrics.of(pages)
        val cleaned = removeFurniture(pages, metrics)
        val blocks = assembleBlocks(cleaned, Metrics.of(cleaned))
        return splitChapters(blocks, outline, fallbackTitle)
    }

    // ---------------------------------------------------------------- metrics

    internal data class Metrics(val bodySize: Float, val leading: Float) {
        companion object {
            fun of(pages: List<PageContent>): Metrics {
                val lines = pages.flatMap { it.lines }.filter { it.fontSize > 0f && it.text.isNotBlank() }
                if (lines.isEmpty()) return Metrics(10f, 12f)
                // Median font size weighted by the number of characters: the body text wins.
                val sorted = lines.sortedBy { it.fontSize }
                val total = sorted.sumOf { it.text.length }
                var acc = 0
                var body = sorted.last().fontSize
                for (line in sorted) {
                    acc += line.text.length
                    if (acc * 2 >= total) {
                        body = line.fontSize; break
                    }
                }
                val gaps = mutableListOf<Float>()
                for (page in pages) {
                    page.lines.zipWithNext().forEach { (a, b) ->
                        if (isBodySize(a.fontSize, body) && isBodySize(b.fontSize, body)) {
                            val dy = b.y - a.y
                            if (dy > body * 0.5f && dy < body * 3f) gaps.add(dy)
                        }
                    }
                }
                val leading = if (gaps.isEmpty()) body * 1.2f else gaps.sorted()[gaps.size / 2]
                return Metrics(body, leading)
            }

            private fun isBodySize(size: Float, body: Float) = abs(size - body) <= body * 0.15f
        }
    }

    private data class Margins(val left: Float, val right: Float)

    private fun marginsOf(page: PageContent, fallback: Margins?): Margins {
        val long = page.lines.filter { it.text.length >= 25 }
        if (long.size < 4) return fallback ?: Margins(
            page.lines.minOfOrNull { it.x } ?: 0f,
            page.lines.maxOfOrNull { it.right } ?: page.width
        )
        val lefts = long.map { it.x }.sorted()
        val rights = long.map { it.right }.sorted()
        return Margins(lefts[lefts.size / 10], rights[(rights.size * 9) / 10])
    }

    // ---------------------------------------------------------------- furniture

    internal fun normalizeFurniture(text: String): String =
        text.lowercase().replace(Regex("\\d+"), "#").replace(Regex("\\s+"), " ").trim()

    internal fun isPageNumber(text: String): Boolean = PAGE_NUMBER.matches(text.trim())

    internal fun isSceneBreak(text: String): Boolean {
        val t = text.trim()
        return t.isNotEmpty() && SCENE_BREAK.matches(t) && t.any { !it.isWhitespace() && it != '.' } && t.length <= 15
    }

    internal fun removeFurniture(pages: List<PageContent>, metrics: Metrics): List<PageContent> {
        fun inBand(line: TextLine, page: PageContent) =
            line.y < page.height * FURNITURE_BAND || line.bottom > page.height * (1f - FURNITURE_BAND)

        // Headings at the top of a page are bigger than running headers; never treat them as furniture.
        fun mayBeFurniture(line: TextLine) = line.fontSize < metrics.bodySize * 1.25f

        val counts = HashMap<String, Int>()
        for (page in pages) {
            page.lines.asSequence()
                .filter { inBand(it, page) && mayBeFurniture(it) }
                .map { normalizeFurniture(it.text) }
                .filter { it.isNotBlank() }
                .toSet()
                .forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        return pages.map { page ->
            page.copy(lines = page.lines.filterNot { line ->
                if (!inBand(line, page) || !mayBeFurniture(line)) return@filterNot false
                val text = line.text.trim()
                if (text.isEmpty()) return@filterNot true
                if (isSceneBreak(text)) return@filterNot false
                isPageNumber(text) || (counts[normalizeFurniture(text)] ?: 0) >= MIN_REPEATS
            })
        }
    }

    // ---------------------------------------------------------------- paragraphs

    private sealed interface Item {
        val y: Float
        data class Line(val line: TextLine) : Item { override val y get() = line.y }
        data class Img(val image: PageImage) : Item { override val y get() = image.y }
    }

    internal fun assembleBlocks(pages: List<PageContent>, metrics: Metrics): List<BookBlock> {
        val out = mutableListOf<BookBlock>()
        var para: MutableList<TextRun>? = null
        var paraPage = 0
        var prev: TextLine? = null
        var prevMargins: Margins? = null
        var prevPage = -1
        var dropCap: String? = null
        var lastMargins: Margins? = null

        fun flush() {
            val runs = para
            if (runs != null) {
                val merged = mergeRuns(runs)
                if (merged.any { it.text.isNotBlank() }) out.add(BookBlock.Paragraph(merged, paraPage))
            }
            para = null
        }

        for (page in pages) {
            val margins = marginsOf(page, lastMargins).also { lastMargins = it }
            val items = (page.lines.map { Item.Line(it) } + page.images.map { Item.Img(it) }).sortedBy { it.y }
            var prevOnPage: TextLine? = null
            for (item in items) {
                if (item is Item.Img) {
                    flush()
                    out.add(BookBlock.Image(item.image, page.index))
                    prev = null
                    continue
                }
                val line = (item as Item.Line).line
                val text = line.text.trim()
                if (text.isEmpty()) continue

                if (isSceneBreak(text)) {
                    flush()
                    if (out.lastOrNull() !is BookBlock.SceneBreak) out.add(BookBlock.SceneBreak(page.index))
                    prev = null
                    prevOnPage = line
                    continue
                }
                // A big first letter set on its own line ("drop cap") belongs to the next line.
                if (text.length <= 2 && text.first().isLetter() && line.fontSize >= metrics.bodySize * 2f) {
                    dropCap = text
                    continue
                }

                val level = headingLevel(line, text, metrics, prevOnPage, page.fromOcr)
                if (level != null) {
                    flush()
                    val last = out.lastOrNull()
                    val continuesHeading = last is BookBlock.Heading && last.page == page.index &&
                        last.level == level && prevOnPage != null &&
                        line.y - prevOnPage.bottom < line.fontSize * 1.2f
                    if (continuesHeading) {
                        out[out.lastIndex] = last.copy(runs = mergeRuns(last.runs + TextRun(" ") + trimRuns(line.runs)))
                    } else {
                        out.add(BookBlock.Heading(level, trimRuns(line.runs), page.index))
                    }
                    prev = null
                    prevOnPage = line
                    continue
                }

                val previous = prev
                val newParagraph = para == null || previous == null ||
                    startsNewParagraph(previous, prevMargins ?: margins, prevPage == page.index, line, margins, metrics)
                if (newParagraph) {
                    flush()
                    para = mutableListOf()
                    paraPage = page.index
                } else {
                    joinLineEnd(para!!, line.text.trimStart())
                }
                val runs = trimRuns(line.runs).toMutableList()
                dropCap?.let { cap ->
                    if (runs.isNotEmpty()) runs[0] = runs[0].copy(text = cap + runs[0].text)
                    dropCap = null
                }
                para!!.addAll(runs)
                prev = line
                prevMargins = margins
                prevPage = page.index
                prevOnPage = line
            }
        }
        flush()
        return out
    }

    private fun headingLevel(
        line: TextLine,
        text: String,
        metrics: Metrics,
        prevOnPage: TextLine?,
        fromOcr: Boolean
    ): Int? {
        if (text.length > 120) return null
        val ratio = line.fontSize / metrics.bodySize
        // OCR sizes are estimates, so it takes a bigger difference to call a line a heading.
        val (h1, h2) = if (fromOcr) 1.9f to 1.5f else 1.6f to 1.25f
        if (ratio >= h1) return 1
        if (ratio >= h2) return 2
        val isolatedAbove = prevOnPage == null || line.y - prevOnPage.bottom > metrics.leading * 1.6f
        if (!isolatedAbove) return null
        if (text.length <= 60 && CHAPTER_WORD.matches(text)) return 1
        if (BARE_NUMBER.matches(text)) return 1
        val words = text.split(Regex("\\s+")).size
        if (line.isBold && text.length <= 60 && words <= 8 && text.last() !in ".,;") return 2
        return null
    }

    private fun startsNewParagraph(
        prev: TextLine,
        prevMargins: Margins,
        samePage: Boolean,
        line: TextLine,
        margins: Margins,
        metrics: Metrics
    ): Boolean {
        val body = metrics.bodySize
        if (samePage) {
            val leading = max(metrics.leading, line.fontSize * 1.1f)
            if (line.y - prev.y > leading * 1.5f) return true
            if (line.y < prev.y - body) return true // a new column
        }
        if (abs(line.fontSize - prev.fontSize) > max(line.fontSize, prev.fontSize) * 0.25f) return true
        val indented = line.x > margins.left + body * 0.8f && line.x < margins.left + body * 6f
        val prevIndented = prev.x > prevMargins.left + body * 0.5f
        val prevText = prev.text.trimEnd()
        val endsSentence = prevText.isNotEmpty() && prevText.last() in SENTENCE_END
        val prevShort = prev.right < prevMargins.right - body * 1.5f
        if (indented && (!prevIndented || (prevShort && endsSentence))) return true
        if (prevShort && endsSentence) return true
        return false
    }

    /** Ends the paragraph's text so [next] can follow: rejoins hyphenated words, otherwise adds a space. */
    internal fun joinLineEnd(runs: MutableList<TextRun>, next: String) {
        if (runs.isEmpty()) return
        val last = runs.last()
        val text = last.text.trimEnd()
        val nextFirst = next.firstOrNull()
        val replacement = when {
            text.endsWith('­') -> text.dropLast(1)
            text.endsWith('-') && text.length >= 2 && text[text.length - 2].isLetter() &&
                nextFirst != null && nextFirst.isLowerCase() -> text.dropLast(1)
            text.endsWith('-') || text.endsWith('—') || text.endsWith('–') || text.endsWith('/') -> text
            else -> "$text "
        }
        runs[runs.lastIndex] = last.copy(text = replacement)
    }

    private fun trimRuns(runs: List<TextRun>): List<TextRun> {
        if (runs.isEmpty()) return runs
        val out = runs.toMutableList()
        out[0] = out[0].copy(text = out[0].text.trimStart())
        out[out.lastIndex] = out[out.lastIndex].copy(text = out[out.lastIndex].text.trimEnd())
        return out.filter { it.text.isNotEmpty() }
    }

    internal fun mergeRuns(runs: List<TextRun>): List<TextRun> {
        val out = mutableListOf<TextRun>()
        for (run in runs) {
            if (run.text.isEmpty()) continue
            val last = out.lastOrNull()
            // Spaces take the style of the text around them instead of splitting a run.
            if (last != null && (last.bold == run.bold && last.italic == run.italic || run.text.isBlank())) {
                out[out.lastIndex] = last.copy(text = last.text + run.text)
            } else {
                out.add(run)
            }
        }
        val trimmedEnd = out.lastOrNull()?.let { it.copy(text = it.text.trimEnd()) }
        if (trimmedEnd != null) out[out.lastIndex] = trimmedEnd
        return out.filter { it.text.isNotEmpty() }
    }

    // ---------------------------------------------------------------- chapters

    internal fun splitChapters(
        blocks: List<BookBlock>,
        outline: List<OutlineEntry>,
        fallbackTitle: String
    ): StructuredBook {
        if (blocks.isEmpty()) return StructuredBook(emptyList())
        chaptersFromOutline(blocks, outline)?.let { return StructuredBook(it) }
        chaptersFromHeadings(blocks)?.let { return StructuredBook(it) }
        return StructuredBook(chaptersByPages(blocks, fallbackTitle))
    }

    private fun chaptersFromOutline(blocks: List<BookBlock>, outline: List<OutlineEntry>): List<BookChapter>? {
        if (outline.isEmpty()) return null
        val levels = outline.map { it.level }.distinct().sorted()
        // A single top entry (the book title) with the chapters below it: use the level below.
        var level = levels.first()
        if (outline.count { it.level == level } < 2 && levels.size > 1) level = levels[1]
        val entries = outline.filter { it.level == level && it.title.isNotBlank() }
            .sortedBy { it.pageIndex }
            .distinctBy { it.pageIndex }
        if (entries.size < 2) return null

        val starts = entries.map { entry -> blocks.indexOfFirst { it.page >= entry.pageIndex }.let { if (it < 0) blocks.size else it } }
        val chapters = mutableListOf<BookChapter>()
        if (starts.first() > 0) {
            chapters.add(BookChapter(frontMatterTitle(blocks.subList(0, starts.first())), blocks.subList(0, starts.first())))
        }
        entries.forEachIndexed { i, entry ->
            val from = starts[i]
            val to = if (i + 1 < starts.size) starts[i + 1] else blocks.size
            if (from >= to) return@forEachIndexed
            val slice = blocks.subList(from, to)
            val title = entry.title.trim()
            val hasOwnHeading = slice.take(3).any { it is BookBlock.Heading && sameTitle(it.text, title) }
            val body = if (hasOwnHeading) slice else listOf(BookBlock.Heading(1, listOf(TextRun(title)), entry.pageIndex)) + slice
            chapters.add(BookChapter(title, body))
        }
        return chapters.takeIf { it.isNotEmpty() }
    }

    private fun chaptersFromHeadings(blocks: List<BookBlock>): List<BookChapter>? {
        val h1 = blocks.indices.filter { (blocks[it] as? BookBlock.Heading)?.level == 1 }
        val h2 = blocks.indices.filter { (blocks[it] as? BookBlock.Heading)?.level == 2 }
        val starts = when {
            h1.size >= 2 || (h1.size == 1 && h1.first() > 0) -> h1
            h2.size >= 2 -> h2
            else -> return null
        }
        val chapters = mutableListOf<BookChapter>()
        if (starts.first() > 0) {
            val front = blocks.subList(0, starts.first())
            chapters.add(BookChapter(frontMatterTitle(front), front))
        }
        starts.forEachIndexed { i, from ->
            val to = if (i + 1 < starts.size) starts[i + 1] else blocks.size
            val slice = blocks.subList(from, to)
            val heading = slice.first() as BookBlock.Heading
            // "Chapter 1" followed by a subtitle heading reads as "Chapter 1: The Storm".
            val sub = slice.getOrNull(1) as? BookBlock.Heading
            val title = if (sub != null && heading.text.length <= 20) "${heading.text}: ${sub.text}" else heading.text
            chapters.add(BookChapter(title.take(100), slice))
        }
        return chapters
    }

    private fun chaptersByPages(blocks: List<BookBlock>, fallbackTitle: String): List<BookChapter> {
        val firstPage = blocks.first().page
        val lastPage = blocks.last().page
        if (lastPage - firstPage < PAGES_PER_SECTION * 1.5) return listOf(BookChapter(fallbackTitle, blocks))
        return blocks.groupBy { (it.page - firstPage) / PAGES_PER_SECTION }
            .toSortedMap()
            .map { (_, slice) -> BookChapter("Pages ${slice.first().page + 1}–${slice.last().page + 1}", slice) }
    }

    private fun frontMatterTitle(blocks: List<BookBlock>): String =
        blocks.firstNotNullOfOrNull { (it as? BookBlock.Heading)?.text?.take(80) } ?: "Front Matter"

    private fun sameTitle(a: String, b: String): Boolean {
        fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val na = norm(a)
        val nb = norm(b)
        return na.isNotEmpty() && nb.isNotEmpty() && (na == nb || na.contains(nb) || nb.contains(na))
    }
}
