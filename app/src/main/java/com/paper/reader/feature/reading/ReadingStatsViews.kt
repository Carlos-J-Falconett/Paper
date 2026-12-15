package com.paper.reader.feature.reading

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.paper.reader.core.domain.DayStats
import com.paper.reader.core.domain.MonthStats
import com.paper.reader.core.domain.ReadingStreaks
import com.paper.reader.core.domain.StoryDay
import com.paper.reader.core.domain.StoryProgress
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.ui.PaperBookCover
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperDashedDivider
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import com.paper.reader.core.ui.PaperProgressBar
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The month's reading as a calendar on the left with the month's stats and current streak to its
 * right, keeping the block compact so Continue Reading sits higher on the screen.
 */
@Composable
fun ReadingCalendar(
    stats: MonthStats,
    today: LocalDate,
    coverRepository: CoverRepository,
    onMonthChange: (YearMonth) -> Unit,
    onDayTap: (DayStats) -> Unit,
    modifier: Modifier = Modifier,
    streaks: ReadingStreaks = ReadingStreaks(),
    previousMonth: YearMonth? = stats.month.minusMonths(1),
    nextMonth: YearMonth? = stats.month.plusMonths(1).takeUnless { stats.month >= YearMonth.from(today) },
    /** The whole calendar (month header, weekdays and days) fits in this height; days shrink to fit. */
    maxHeight: Dp = Dp.Infinity
) {
    val heightLimit = maxHeight
    val locale = Locale.getDefault()
    val month = stats.month
    val firstDay = remember(locale) { WeekFields.of(locale).firstDayOfWeek }
    val weekdays = remember(firstDay) { (0 until 7).map { firstDay.plus(it.toLong()) } }

    val lead = (month.atDay(1).dayOfWeek.value - firstDay.value + 7) % 7
    val cells = lead + month.lengthOfMonth()
    val rows = (cells + 6) / 7
    val cellGap = 3.dp

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 600.dp)
            .padding(horizontal = 16.dp)
    ) {
        val wide = maxWidth >= 460.dp
        val gapBetween = if (wide) 16.dp else 10.dp
        val reservedStatsWidth = if (wide) {
            (maxWidth * 0.36f).coerceIn(164.dp, 220.dp)
        } else {
            (maxWidth * 0.34f).coerceIn(106.dp, 134.dp)
        }
        val calendarMaxWidth = (maxWidth - reservedStatsWidth - gapBetween).coerceAtLeast(150.dp)

        val byWidth = (calendarMaxWidth - cellGap * 6) / 7
        val byHeight = if (heightLimit == Dp.Infinity) {
            byWidth
        } else {
            (heightLimit - CALENDAR_CHROME - cellGap * (rows - 1)) / rows / COVER_HEIGHT_PER_WIDTH
        }
        val cellWidth = minOf(byWidth, byHeight).coerceAtLeast(18.dp)
        val cellHeight = cellWidth * COVER_HEIGHT_PER_WIDTH
        val calendarWidth = cellWidth * 7 + cellGap * 6

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gapBetween),
            verticalAlignment = Alignment.Top
        ) {
            // Left: month header + cover-shaped (2:3) calendar grid.
            Column(
                modifier = Modifier.width(calendarWidth),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().height(32.dp)
                ) {
                    IconButton(
                        onClick = { previousMonth?.let(onMonthChange) },
                        enabled = previousMonth != null,
                        modifier = Modifier.size(30.dp).alpha(if (previousMonth != null) 1f else 0.3f)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "Previous month",
                            tint = PaperColors.Ink,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale)),
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = PaperColors.Ink,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { nextMonth?.let(onMonthChange) },
                        enabled = nextMonth != null,
                        modifier = Modifier.size(30.dp).alpha(if (nextMonth != null) 1f else 0.3f)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Next month",
                            tint = PaperColors.Ink,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(cellGap)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(cellGap)) {
                        for (d in weekdays) {
                            Text(
                                text = d.getDisplayName(TextStyle.NARROW, locale),
                                fontFamily = PaperFonts.UiSans,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PaperColors.QuietText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(cellWidth)
                            )
                        }
                    }
                    for (r in 0 until rows) {
                        Row(horizontalArrangement = Arrangement.spacedBy(cellGap)) {
                            for (c in 0 until 7) {
                                val dayNumber = r * 7 + c - lead + 1
                                Box(modifier = Modifier.size(width = cellWidth, height = cellHeight)) {
                                    if (dayNumber in 1..month.lengthOfMonth()) {
                                        val date = month.atDay(dayNumber)
                                        DayCell(
                                            date = date,
                                            day = stats.days[date],
                                            isToday = date == today,
                                            isFuture = date.isAfter(today),
                                            coverRepository = coverRepository,
                                            onTap = onDayTap
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Right: month stats and current streak.
            MonthStatsPanel(
                stats = stats,
                streaks = streaks,
                locale = locale,
                wide = wide,
                modifier = Modifier.weight(1f).padding(top = 6.dp)
            )
        }
    }
}

/** A book cover's shape: 2 wide by 3 tall, the same as covers on the shelves. */
private const val COVER_HEIGHT_PER_WIDTH = 1.5f

/** Height of the calendar chrome above the day rows: month row, weekdays, gaps. */
private val CALENDAR_CHROME = 58.dp

@Composable
private fun MonthStatsPanel(
    stats: MonthStats,
    streaks: ReadingStreaks,
    locale: Locale,
    wide: Boolean,
    modifier: Modifier = Modifier
) {
    val monthHeading = stats.month.month.getDisplayName(TextStyle.FULL, locale).uppercase(locale)
    val streakValue = "${streaks.current} ${if (streaks.current == 1) "day" else "days"}"
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = monthHeading,
            fontFamily = PaperFonts.UiSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 10.sp,
            letterSpacing = 1.6.sp,
            color = PaperColors.QuietText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        if (wide) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, PaperColors.Ink.copy(alpha = 0.22f))
                    .background(PaperColors.CoverPaper)
                    .padding(horizontal = 10.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    StatFigure(
                        value = stats.daysRead.toString(),
                        label = if (stats.daysRead == 1) "day" else "days",
                        small = true
                    )
                    StatFigure(
                        value = formatCount(stats.pages),
                        label = "pages",
                        small = true
                    )
                }
                PaperDashedDivider()
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    StatFigure(
                        value = formatCount(stats.words),
                        label = "words",
                        small = true
                    )
                    StatFigure(
                        value = stats.titles.toString(),
                        label = if (stats.titles == 1) "title" else "titles",
                        small = true
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, PaperColors.Ink.copy(alpha = 0.22f))
                    .background(PaperColors.CoverPaper)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CompactStatRow(stats.daysRead.toString(), if (stats.daysRead == 1) "day" else "days")
                PaperDashedDivider()
                CompactStatRow(formatCount(stats.pages), "pages")
                PaperDashedDivider()
                CompactStatRow(formatCount(stats.words), "words")
                PaperDashedDivider()
                CompactStatRow(stats.titles.toString(), if (stats.titles == 1) "title" else "titles")
            }
        }

        // Current streak card (longest streak is kept for the yearly recap).
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, PaperColors.Ink.copy(alpha = 0.22f))
                .background(PaperColors.CoverPaper)
                .padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "STREAK",
                fontFamily = PaperFonts.UiSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 9.sp,
                letterSpacing = 1.2.sp,
                color = PaperColors.QuietText
            )
            Text(
                text = streakValue,
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = if (streaks.current > 0) PaperColors.AccentTeal else PaperColors.QuietText,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun CompactStatRow(value: String, label: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = value,
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            color = PaperColors.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            fontFamily = PaperFonts.UiSans,
            fontSize = 10.sp,
            color = PaperColors.QuietText,
            maxLines = 1
        )
    }
}

@Composable
private fun StatFigure(value: String, label: String, small: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontFamily = PaperFonts.Literary, fontWeight = FontWeight.SemiBold, fontSize = if (small) 14.sp else 18.sp, color = PaperColors.Ink)
        Text(label, fontFamily = PaperFonts.UiSans, fontSize = if (small) 10.sp else 11.sp, color = PaperColors.QuietText)
    }
}

@Composable
private fun DayCell(
    date: LocalDate,
    day: DayStats?,
    isToday: Boolean,
    isFuture: Boolean,
    coverRepository: CoverRepository,
    onTap: (DayStats) -> Unit
) {
    val frame = if (isToday) PaperColors.AccentTeal else PaperColors.Ink.copy(alpha = 0.18f)
    val description = if (day == null) {
        date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())) + ", nothing read"
    } else {
        date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())) +
            ", ${day.top.title}, ${day.pages} pages"
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .border(if (isToday) 2.dp else 1.dp, frame)
            .then(
                if (day != null) Modifier.clickable(role = Role.Button) { onTap(day) } else Modifier
            )
            .semantics(mergeDescendants = true) { contentDescription = description }
            .alpha(if (isFuture) 0.35f else 1f)
    ) {
        if (day != null) {
            val top = day.top
            PaperBookCover(
                title = top.title,
                author = null,
                isManga = top.isManga,
                coverSource = top.cover,
                coverRepository = coverRepository,
                compact = true,
                modifier = Modifier.fillMaxSize()
            )
            // Date tab over the cover.
            Text(
                text = date.dayOfMonth.toString(),
                fontFamily = PaperFonts.UiSans,
                fontWeight = FontWeight.Bold,
                fontSize = 9.sp,
                color = PaperColors.CoverPaper,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .background(if (isToday) PaperColors.AccentTeal else PaperColors.Ink)
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
            if (day.stories.size > 1) {
                Text(
                    text = "+${day.stories.size - 1}",
                    fontFamily = PaperFonts.UiSans,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.sp,
                    color = PaperColors.CoverPaper,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .background(PaperColors.Ink.copy(alpha = 0.8f))
                        .padding(horizontal = 3.dp, vertical = 1.dp)
                )
            }
        } else {
            Text(
                text = date.dayOfMonth.toString(),
                fontFamily = PaperFonts.UiSans,
                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                fontSize = 11.sp,
                color = if (isToday) PaperColors.AccentTeal else PaperColors.QuietText,
                modifier = Modifier.align(Alignment.Center)
            )
        }
    }
}

/** Everything read on one day: totals, then each book or series with where it stands now. */
@Composable
fun ReadingDayDialog(
    day: DayStats,
    coverRepository: CoverRepository,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .background(PaperColors.CoverPaper)
                .border(1.dp, PaperColors.Ink)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = day.date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault())),
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 19.sp,
                    color = PaperColors.Ink,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = PaperColors.Ink)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                StatFigure(formatCount(day.pages), "pages")
                if (day.words > 0) StatFigure(formatCount(day.words), "words")
                StatFigure(day.stories.size.toString(), if (day.stories.size == 1) "title" else "titles")
            }
            PaperHairlineDivider()
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                day.stories.forEachIndexed { i, story ->
                    if (i > 0) PaperDashedDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    StoryDayRow(story, coverRepository)
                }
            }
        }
    }
}

@Composable
private fun StoryDayRow(story: StoryDay, coverRepository: CoverRepository) {
    Row(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        PaperBookCover(
            title = story.title,
            author = null,
            isManga = story.isManga,
            coverSource = story.cover,
            coverRepository = coverRepository,
            compact = true,
            modifier = Modifier.size(width = 54.dp, height = 81.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = story.title,
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = PaperColors.Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (story.isManga) "MANGA" else "BOOK",
                    fontFamily = PaperFonts.UiSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 9.sp,
                    letterSpacing = 1.sp,
                    color = PaperColors.QuietText,
                    modifier = Modifier.border(1.dp, PaperColors.QuietText).padding(horizontal = 4.dp, vertical = 1.dp)
                )
                if (story.isReread) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "REREAD",
                        fontFamily = PaperFonts.UiSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 9.sp,
                        letterSpacing = 1.sp,
                        color = PaperColors.AccentTeal,
                        modifier = Modifier.border(1.dp, PaperColors.AccentTeal).padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
            // That day.
            DetailLine(
                buildList {
                    add("${formatCount(story.pages)} ${if (story.pages == 1) "page" else "pages"}")
                    if (story.words > 0) add("${formatCount(story.words)} words")
                }.joinToString(" · "),
                strong = true
            )
            if (story.isReread) {
                val rereadNote = buildList {
                    if (story.rereadPages > 0) {
                        add("${formatCount(story.rereadPages)} ${if (story.rereadPages == 1) "page" else "pages"} reread")
                    }
                    if (story.rereadFinished > 0) {
                        add("finished reread")
                    }
                }.joinToString(" · ")
                if (rereadNote.isNotEmpty()) DetailLine(rereadNote, accent = true)
            }
            // How far it got that day.
            if (story.dayStart != null && story.dayEnd != null) {
                DayProgress(story.dayStart, story.dayEnd)
            }
            if (story.isManga || story.items.size > 1 || story.progress?.total != null) {
                val unit = if (story.isManga) "Chapters" else "Read"
                DetailLine("$unit: ${story.items.shortList()}")
            }
            if (story.finished > 0) {
                val what = when {
                    story.progress?.total == null -> "Finished it"
                    story.isManga -> "Finished ${story.finished} ${if (story.finished == 1) "chapter" else "chapters"}"
                    else -> "Finished ${story.finished} ${if (story.finished == 1) "book" else "books"}"
                }
                DetailLine(what, accent = true)
            }
            // Now.
            story.progress?.let { ProgressNow(it, story.isManga) }
        }
    }
}

/** "12% → 26%" with a bar: the part read that day in teal, what was read before in ink. */
@Composable
private fun DayProgress(start: Float, end: Float) {
    val from = (start * 100f).roundToInt()
    val to = (end * 100f).roundToInt()
    DetailLine(
        if (to > from) "Progress: $from% → $to% (+${to - from}%)" else "Progress: at $to%",
        accent = to > from
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(5.dp)
            .background(PaperColors.Ink.copy(alpha = 0.12f))
    ) {
        Box(Modifier.fillMaxWidth(start.coerceIn(0f, 1f)).height(5.dp).background(PaperColors.Ink.copy(alpha = 0.55f)))
        Row(Modifier.fillMaxWidth()) {
            if (start > 0f) Spacer(Modifier.weight(start.coerceIn(0.001f, 1f)))
            val gained = (end - start).coerceAtLeast(0f)
            if (gained > 0f) Box(Modifier.weight(gained).height(5.dp).background(PaperColors.AccentTeal))
            val rest = (1f - end).coerceAtLeast(0f)
            if (rest > 0f) Spacer(Modifier.weight(rest))
        }
    }
}

@Composable
private fun ProgressNow(p: StoryProgress, isManga: Boolean) {
    val percent = (p.fraction * 100f).roundToInt()
    val where = buildString {
        if (p.total != null && p.done != null) {
            append("${p.done} of ${p.total} ${if (isManga) "chapters" else "books"} read")
            p.currentLabel?.let { append(" · now on $it") }
        } else if (p.positionCount > 0) {
            append(if (p.positionIsChapter) "Chapter ${p.position} of ${p.positionCount}" else "Page ${p.position} of ${p.positionCount}")
            append(" · $percent%")
        }
    }
    if (where.isEmpty()) return
    Spacer(Modifier.height(2.dp))
    Text("NOW", fontFamily = PaperFonts.UiSans, fontWeight = FontWeight.SemiBold, fontSize = 9.sp, letterSpacing = 1.5.sp, color = PaperColors.QuietText)
    DetailLine(where)
    val bar = if (p.total != null && p.done != null && p.total > 0) p.done.toFloat() / p.total else p.fraction
    PaperProgressBar(
        progress = bar.coerceIn(0f, 1f),
        height = 5.dp,
        fillColor = if (bar >= 0.99f) PaperColors.AccentTeal else PaperColors.Ink,
        modifier = Modifier.fillMaxWidth()
    )
    if (p.total != null && p.positionCount > 0) {
        DetailLine(
            (if (p.positionIsChapter) "Chapter ${p.position} of ${p.positionCount}" else "Page ${p.position} of ${p.positionCount}") +
                " in this ${if (isManga) "chapter" else "book"}"
        )
    }
}

@Composable
private fun DetailLine(text: String, strong: Boolean = false, accent: Boolean = false) {
    Text(
        text = text,
        fontFamily = PaperFonts.UiSans,
        fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal,
        fontSize = 12.sp,
        color = when {
            accent -> PaperColors.AccentTeal
            strong -> PaperColors.Ink
            else -> PaperColors.QuietText
        },
        maxLines = 3,
        overflow = TextOverflow.Ellipsis
    )
}

/** "A, B, C and 4 more". */
private fun List<String>.shortList(max: Int = 3): String =
    if (size <= max) joinToString(", ") else take(max).joinToString(", ") + " and ${size - max} more"

internal fun formatCount(n: Int): String = NumberFormat.getIntegerInstance().format(n)
