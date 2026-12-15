package com.paper.reader.feature.shelf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextUtils
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.paper.reader.core.domain.ShelfBook
import com.paper.reader.core.model.BookPaging
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.CoverSource
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.core.model.NaturalOrder
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.ServerItemModel
import com.paper.reader.core.model.resolveServerItemOpenTarget
import com.paper.reader.core.storage.SnapshotLayout
import com.paper.reader.reader.common.snapshotKey
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What the opening animation reveals: a full-screen picture of the page the reader will show,
 * either the reader's own snapshot or the title's first page laid out the way the reader would.
 */
class OpeningPage(
    /** Screen-shaped image; the animation ends with it filling the screen. */
    val image: Bitmap,
    val layout: SnapshotLayout,
    val rightToLeft: Boolean,
    /** On a wide screen, the fraction of the width a vertical strip takes (centred). */
    val stripWidthFraction: Float
)

/** Where tapping a book on the shelf leads, and the page shown while opening it. */
class OpeningPlan(
    val target: OpenTarget,
    /** Key of the reader target ([OpenTarget.LocalChapter] → `c:`, streamed → `s:`) for the hand-off. */
    val targetKey: String?,
    val page: OpeningPage?,
    /** A comic series going to its chapter list: the printed contents page the book opens on. */
    val contentsPage: OpeningPage? = null,
    /** A comic series going to its chapter list: the chapter cards dealt into the list's rows. */
    val contentsDeal: ContentsDeal? = null,
    /** The first cards' covers, rendered at the exact size they're dealt at (null: not loaded). */
    val dealThumbs: List<Bitmap?> = emptyList()
)

/** How comic series open onto their chapter list. */
enum class ContentsOpeningStyle {
    /** The book opens on a printed contents page that zooms into the list. */
    PAGE,
    /** Chapter covers slide out from under the series cover into the list's rows. */
    CARDS
}

/** One chapter row dealt into the list, as the Contents screen shows it. */
data class ContentsCard(val title: String, val cover: CoverSource, val isCurrent: Boolean)

/**
 * The rows a series' Contents screen opens on: [cards] from the top, after a summary row standing
 * in for [collapsedCompleted] finished chapters (0 when the list starts with every chapter).
 */
data class ContentsDeal(val seriesTitle: String, val chapterCount: Int, val cards: List<ContentsCard>, val collapsedCompleted: Int)

/** The chapters printed on a series' contents page, and the one being read (highlighted). */
data class ContentsEntries(val titles: List<String>, val currentIndex: Int?)

/** Manga read right to left open like a Japanese book, with the hinge on the right. */
val ShelfBook.readsRightToLeft: Boolean
    get() = isManga && (metadata?.effectiveDirection ?: MangaDirection.RIGHT_TO_LEFT) == MangaDirection.RIGHT_TO_LEFT

object ShelfOpening {
    /** A vertical strip on a wide screen is at most this wide relative to the screen height. */
    private const val STRIP_WIDTH_TO_HEIGHT = 0.68f
    /** Matches the reader's `Spreads.WIDE_PAGE_RATIO`: wider pages are a double-page image. */
    private const val WIDE_PAGE_RATIO = 1.0f

    data class Resolved(
        val target: OpenTarget,
        /** Snapshot keys of the target, best first. */
        val snapshotKeys: List<String>,
        val chapter: ChapterModel?,
        val item: ServerItemModel?
    )

    /**
     * Resolves the target behind a shelf book. A series cover resumes reading: the chapter read
     * most recently (the next one when that's finished), or the first chapter of a new series.
     * [toContents] keeps the series' chapter list instead.
     */
    fun resolve(
        book: ShelfBook,
        toContents: Boolean,
        chapters: List<ChapterModel>,
        items: List<ServerItemModel>,
        serverReachable: Boolean
    ): Resolved {
        val target = book.openTarget
        return when (target) {
            is OpenTarget.LocalChapter -> {
                val chapter = chapters.firstOrNull { it.id == target.chapterId }
                val item = chapter?.remoteId?.let { rid -> items.firstOrNull { it.id == rid } }
                Resolved(target, keysFor(chapter?.id, chapter?.remoteId), chapter, item)
            }
            is OpenTarget.StreamPages, is OpenTarget.StreamEpub -> {
                val id = (target as? OpenTarget.StreamPages)?.serverItemId ?: (target as OpenTarget.StreamEpub).serverItemId
                val chapter = chapters.firstOrNull { it.remoteId == id }
                Resolved(target, keysFor(chapter?.id, id), chapter, items.firstOrNull { it.id == id })
            }
            is OpenTarget.MangaContents -> if (toContents) {
                Resolved(target, emptyList(), null, null)
            } else {
                resumeSeries(target, chapters, items, serverReachable) ?: Resolved(target, emptyList(), null, null)
            }
            else -> Resolved(target, emptyList(), null, null)
        }
    }

    private fun resumeSeries(
        series: OpenTarget.MangaContents,
        chapters: List<ChapterModel>,
        items: List<ServerItemModel>,
        serverReachable: Boolean
    ): Resolved? {
        if (!series.isRemote) {
            val list = chapters.filter { it.seriesLocalId == series.seriesKey }.sortedBy { it.sortOrder }
            val index = resumeIndex(list.map { it.lastOpenedEpochMillis to it.progress }) ?: return null
            val chapter = list[index]
            return Resolved(OpenTarget.LocalChapter(chapter.id), keysFor(chapter.id, chapter.remoteId), chapter, null)
        }
        val downloaded = chapters.filter { it.remoteId != null }.associateBy { it.remoteId!! }
        val list = items.filter { !it.deleted && it.seriesId == series.seriesKey }
            .sortedWith(NaturalOrder.serverItemComparator)
        val index = resumeIndex(list.map { item ->
            val chapter = downloaded[item.id]
            listOfNotNull(chapter?.lastOpenedEpochMillis, item.streamOpenedEpochMillis).maxOrNull() to
                (chapter?.progress ?: item.streamProgress)
        }) ?: return null
        val item = list[index]
        val chapter = downloaded[item.id]
        val target = resolveServerItemOpenTarget(item, chapter, serverReachable)
        // Not readable right now (offline, or must be downloaded first): show the chapter list.
        if (target !is OpenTarget.LocalChapter && target !is OpenTarget.StreamPages && target !is OpenTarget.StreamEpub) {
            return null
        }
        return Resolved(target, keysFor(chapter?.id, item.id), chapter, item)
    }

    /** The chapter to resume from (lastOpened, progress) pairs in reading order. */
    internal fun resumeIndex(chapters: List<Pair<Long?, Float?>>): Int? {
        if (chapters.isEmpty()) return null
        val current = chapters.indices.filter { chapters[it].first != null }.maxByOrNull { chapters[it].first!! }
            ?: return 0
        val finished = (chapters[current].second ?: 0f) >= 0.99f
        return if (finished && current < chapters.lastIndex) current + 1 else current
    }

    private fun keysFor(chapterId: String?, serverItemId: String?): List<String> =
        listOfNotNull(chapterId?.let { "c:$it" }, serverItemId?.let { "s:$it" })

    fun targetKey(target: OpenTarget): String? = target.snapshotKey()

    /** Strip fraction of the screen width for a vertical strip on a screen this shape. */
    fun stripWidthFraction(screenWidth: Int, screenHeight: Int, wideScreen: Boolean): Float =
        if (!wideScreen || screenWidth <= 0) 1f
        else min(1f, screenHeight * STRIP_WIDTH_TO_HEIGHT / screenWidth)

    /** How the reader moves through a title right now, from the reading settings. */
    data class ReadingMode(val scrolls: Boolean, val rightToLeft: Boolean)

    /**
     * The title's reading settings, the same way the reader resolves them: the title's own
     * direction (or the global manga direction when it has none) for comics, the page-turn
     * setting for books.
     */
    fun readingMode(book: ShelfBook, bookPaging: BookPaging, globalDirection: MangaDirection): ReadingMode {
        if (!book.isManga) return ReadingMode(scrolls = bookPaging == BookPaging.SCROLL, rightToLeft = false)
        val direction = book.metadata?.effectiveDirection ?: globalDirection
        return ReadingMode(
            scrolls = direction == MangaDirection.TOP_TO_BOTTOM,
            rightToLeft = direction == MangaDirection.RIGHT_TO_LEFT
        )
    }

    /**
     * Whether a saved snapshot still shows how the title reads: taken while scrolling and now
     * paged (or the other way round), or two pages while spreads are now off, it is out of date.
     */
    fun snapshotMatches(layout: SnapshotLayout, mode: ReadingMode, spreads: Boolean): Boolean = when {
        (layout == SnapshotLayout.STRIP) != mode.scrolls -> false
        layout == SnapshotLayout.SPREAD && !spreads -> false
        else -> true
    }

    /**
     * Whether a never-opened comic opens onto its first two pages: the reader pairs pages from the
     * first one, unless either is a double-page (landscape) image, which is shown alone.
     */
    fun opensOnSpread(first: Bitmap?, second: Bitmap?): Boolean =
        first != null && second != null &&
            first.width <= first.height * WIDE_PAGE_RATIO && second.width <= second.height * WIDE_PAGE_RATIO

    /** The chapters of [series] in reading order, as the Contents screen lists them. */
    fun contentsEntries(
        series: OpenTarget.MangaContents,
        chapters: List<ChapterModel>,
        items: List<ServerItemModel>
    ): ContentsEntries {
        if (!series.isRemote) {
            val list = chapters.filter { it.seriesLocalId == series.seriesKey }.sortedBy { it.sortOrder }
            val current = list.indices.filter { list[it].lastOpenedEpochMillis != null }
                .maxByOrNull { list[it].lastOpenedEpochMillis!! }
            return ContentsEntries(list.map { it.title }, current)
        }
        val downloaded = chapters.filter { it.remoteId != null }.associateBy { it.remoteId!! }
        val list = items.filter { !it.deleted && it.seriesId == series.seriesKey }
            .sortedWith(NaturalOrder.serverItemComparator)
        val opened = list.map { listOfNotNull(downloaded[it.id]?.lastOpenedEpochMillis, it.streamOpenedEpochMillis).maxOrNull() }
        val current = opened.indices.filter { opened[it] != null }.maxByOrNull { opened[it]!! }
        return ContentsEntries(list.map { it.title }, current)
    }

    /** Finished chapters this many or more at the top of the list fold into one summary row. */
    private const val COLLAPSE_COMPLETED_FROM = 5

    /**
     * The chapter rows the Contents screen opens on, in reading order: covers, titles and the
     * chapter being read, with a leading run of finished chapters folded away as the screen does.
     */
    fun contentsDeal(
        seriesTitle: String,
        series: OpenTarget.MangaContents,
        chapters: List<ChapterModel>,
        items: List<ServerItemModel>
    ): ContentsDeal {
        data class Row(val title: String, val cover: CoverSource, val opened: Long?, val progress: Float?)
        val rows = if (!series.isRemote) {
            chapters.filter { it.seriesLocalId == series.seriesKey }.sortedBy { it.sortOrder }
                .map { Row(it.title, CoverSource.LocalChapter(it.id), it.lastOpenedEpochMillis, it.progress) }
        } else {
            val downloaded = chapters.filter { it.remoteId != null }.associateBy { it.remoteId!! }
            items.filter { !it.deleted && it.seriesId == series.seriesKey }
                .sortedWith(NaturalOrder.serverItemComparator)
                .map { item ->
                    val chapter = downloaded[item.id]
                    Row(
                        title = item.title,
                        cover = chapter?.let { CoverSource.LocalChapter(it.id) } ?: CoverSource.RemoteItem(item.id, item.library),
                        opened = listOfNotNull(chapter?.lastOpenedEpochMillis, item.streamOpenedEpochMillis).maxOrNull(),
                        progress = chapter?.progress ?: item.streamProgress
                    )
                }
        }
        val current = rows.indices.filter { rows[it].opened != null }.maxByOrNull { rows[it].opened!! }
        val leadingDone = rows.indices.takeWhile { (rows[it].progress ?: 0f) >= 0.99f && it != current }.count()
        val collapsed = if (leadingDone >= COLLAPSE_COMPLETED_FROM) leadingDone else 0
        val cards = rows.drop(collapsed).mapIndexed { i, row -> ContentsCard(row.title, row.cover, i + collapsed == current) }
        return ContentsDeal(seriesTitle, rows.size, cards, collapsed)
    }

    /**
     * Which chapters fit on the printed page: from the first, unless the one being read would fall
     * off the end, in which case the page shows the stretch around it. Returns the index range.
     */
    fun contentsWindow(count: Int, current: Int?, rows: Int): IntRange {
        if (count <= 0 || rows <= 0) return IntRange.EMPTY
        if (count <= rows || current == null || current < rows) return 0 until minOf(count, rows)
        val start = (current - rows / 3).coerceIn(0, count - rows)
        return start until start + rows
    }

    /**
     * Draws a printed contents page, screen-shaped, in the Contents screen's colours: the series
     * name, "Contents", then numbered chapter titles on hairline rules, the one being read
     * highlighted. Long series show the stretch around the current chapter and say how many more.
     */
    fun renderContentsPage(
        seriesTitle: String,
        entries: ContentsEntries,
        screenWidth: Int,
        screenHeight: Int,
        paper: Color,
        ink: Color,
        quietInk: Color,
        accent: Color,
        highlight: Color,
        serif: Typeface,
        serifItalic: Typeface
    ): Bitmap {
        val scale = min(1f, 1400f / max(screenWidth, screenHeight))
        val w = (screenWidth * scale).roundToInt().coerceAtLeast(1)
        val h = (screenHeight * scale).roundToInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(paper.toArgb())
        // A page column like a printed book's, even on a wide screen.
        val columnW = min(w * 0.84f, h * 0.72f)
        val left = (w - columnW) / 2f
        val right = left + columnW
        val unit = min(columnW / 18f, h / 30f)

        val kicker = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = quietInk.toArgb()
            typeface = serif
            textSize = unit * 0.62f
            letterSpacing = 0.2f
        }
        val heading = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink.toArgb()
            typeface = serifItalic
            textSize = unit * 1.9f
        }
        var y = h * 0.09f + kicker.textSize
        canvas.drawText(
            TextUtils.ellipsize(seriesTitle.uppercase(), kicker, columnW, TextUtils.TruncateAt.END).toString(),
            left, y, kicker
        )
        y += heading.textSize * 1.25f
        canvas.drawText("Contents", left, y, heading)
        y += unit * 0.8f
        val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink.toArgb(); strokeWidth = max(1f, unit * 0.06f) }
        canvas.drawLine(left, y, right, y, rule)
        y += unit * 0.6f

        val rowH = unit * 1.55f
        val footer = unit * 1.6f
        val rows = ((h * 0.93f - y - footer) / rowH).toInt().coerceAtLeast(1)
        val window = contentsWindow(entries.titles.size, entries.currentIndex, rows)
        val numberPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent.toArgb()
            typeface = serif
            textSize = unit * 0.7f
        }
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink.toArgb()
            typeface = serif
            textSize = unit * 0.78f
        }
        val notePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = quietInk.toArgb()
            typeface = serifItalic
            textSize = unit * 0.66f
        }
        val hairline = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink.copy(alpha = 0.14f).toArgb(); strokeWidth = max(1f, unit * 0.04f) }
        val numberW = numberPaint.measureText("000") + unit * 0.6f
        val readingNote = "reading"
        for (index in window) {
            val isCurrent = index == entries.currentIndex
            if (isCurrent) {
                canvas.drawRect(left - unit * 0.3f, y, right + unit * 0.3f, y + rowH, Paint().apply { color = highlight.toArgb() })
            }
            val baseline = y + rowH / 2f + titlePaint.textSize * 0.35f
            val number = (index + 1).toString()
            canvas.drawText(number, left + numberW - unit * 0.6f - numberPaint.measureText(number), baseline, numberPaint)
            val noteW = if (isCurrent) notePaint.measureText(readingNote) + unit * 0.5f else 0f
            val title = TextUtils.ellipsize(entries.titles[index], titlePaint, columnW - numberW - noteW, TextUtils.TruncateAt.END)
            titlePaint.isFakeBoldText = isCurrent
            canvas.drawText(title.toString(), left + numberW, baseline, titlePaint)
            if (isCurrent) canvas.drawText(readingNote, right - notePaint.measureText(readingNote), baseline, notePaint)
            y += rowH
            canvas.drawLine(left, y, right, y, hairline)
        }
        val more = entries.titles.size - (window.last + 1).coerceAtLeast(0)
        if (more > 0) {
            canvas.drawText("and $more more", left + numberW, y + footer * 0.7f, notePaint)
        }
        return out
    }

    /** The first page's cover source: the chapter itself, never the series. */
    fun firstPageSource(resolved: Resolved): CoverSource? =
        resolved.chapter?.let { CoverSource.LocalChapter(it.id) }
            ?: resolved.item?.let { CoverSource.RemoteItem(it.id, it.library) }

    /**
     * Draws the first page the way the reader opens a new title: the page fitted on the reader's
     * backdrop, or at the top of the strip column. Without any image, a plain title page.
     */
    fun renderFirstPage(
        firstPage: Bitmap?,
        layout: SnapshotLayout,
        /** The facing page of a [SnapshotLayout.SPREAD]; [firstPage] goes on the reading side. */
        secondPage: Bitmap? = null,
        rightToLeft: Boolean = false,
        stripWidthFraction: Float,
        screenWidth: Int,
        screenHeight: Int,
        backdrop: Color,
        ink: Color,
        title: String,
        author: String?
    ): Bitmap {
        // Half resolution is plenty for a page seen for a moment while it zooms.
        val scale = min(1f, 1400f / max(screenWidth, screenHeight))
        val w = (screenWidth * scale).roundToInt().coerceAtLeast(1)
        val h = (screenHeight * scale).roundToInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(backdrop.toArgb())
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        if (layout == SnapshotLayout.SPREAD && firstPage != null && secondPage != null) {
            // Each page fitted in its half and pushed against the spine, as the reader lays them out.
            val (left, right) = if (rightToLeft) secondPage to firstPage else firstPage to secondPage
            val half = w / 2f
            listOf(left to true, right to false).forEach { (pageImage, onLeft) ->
                val fit = min(half / pageImage.width, h.toFloat() / pageImage.height)
                val dw = pageImage.width * fit
                val dh = pageImage.height * fit
                val x = if (onLeft) half - dw else half
                canvas.drawBitmap(pageImage, null, RectF(x, (h - dh) / 2f, x + dw, (h + dh) / 2f), paint)
            }
        } else if (firstPage != null && firstPage.width > 0 && firstPage.height > 0) {
            val dst = if (layout == SnapshotLayout.STRIP) {
                val colW = w * stripWidthFraction
                val left = (w - colW) / 2f
                RectF(left, 0f, left + colW, colW * firstPage.height / firstPage.width)
            } else {
                val fit = min(w.toFloat() / firstPage.width, h.toFloat() / firstPage.height)
                val dw = firstPage.width * fit
                val dh = firstPage.height * fit
                RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f)
            }
            canvas.drawBitmap(firstPage, null, dst, paint)
        } else {
            drawTitlePage(canvas, w, h, ink, title, author)
        }
        return out
    }

    private fun drawTitlePage(canvas: Canvas, w: Int, h: Int, ink: Color, title: String, author: String?) {
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink.toArgb()
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textSize = w * 0.06f
            letterSpacing = 0.12f
        }
        val authorPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink.copy(alpha = 0.7f).toArgb()
            typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
            textSize = w * 0.04f
        }
        val width = (w * 0.72f).roundToInt()
        val titleLayout = StaticLayout.Builder.obtain(title.uppercase(), 0, title.length, titlePaint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(4)
            .build()
        val authorLayout = author?.takeIf { it.isNotBlank() }?.let {
            StaticLayout.Builder.obtain(it, 0, it.length, authorPaint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(2)
                .build()
        }
        val gap = w * 0.05f
        val total = titleLayout.height + (authorLayout?.let { it.height + gap } ?: 0f).toFloat()
        canvas.save()
        canvas.translate((w - width) / 2f, (h - total) / 2f)
        titleLayout.draw(canvas)
        if (authorLayout != null) {
            canvas.translate(0f, titleLayout.height + gap)
            authorLayout.draw(canvas)
        }
        canvas.restore()
    }
}
