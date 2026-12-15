package com.paper.reader.feature.reading

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.paper.reader.core.domain.MonthRecap
import com.paper.reader.core.domain.StoryYearSummary
import com.paper.reader.core.domain.StreakRun
import com.paper.reader.core.domain.YearlyRecap
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.ui.PaperBookCover
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperDashedDivider
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Full-year reading recap: yearly pages & words, longest & current streaks, top titles of the
 * year, month-by-month most-read covers, and rereadings.
 */
@Composable
fun YearlyRecapDialog(
    recap: YearlyRecap,
    availableYears: List<Int>,
    currentYear: Int,
    coverRepository: CoverRepository,
    onYearChange: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val minYear = (availableYears + currentYear).minOrNull() ?: currentYear
    val maxYear = maxOf(currentYear, availableYears.maxOrNull() ?: currentYear)
    val canPrev = recap.year > minYear
    val canNext = recap.year < maxYear

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .heightIn(max = 720.dp)
                .background(PaperColors.CoverPaper)
                .border(1.dp, PaperColors.Ink)
        ) {
            // Header with year switcher.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { onYearChange(recap.year - 1) },
                    enabled = canPrev,
                    modifier = Modifier.alpha(if (canPrev) 1f else 0.3f)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = "Previous year",
                        tint = PaperColors.Ink
                    )
                }
                Text(
                    text = "${recap.year} Recap",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 20.sp,
                    color = PaperColors.Ink,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { onYearChange(recap.year + 1) },
                    enabled = canNext,
                    modifier = Modifier.alpha(if (canNext) 1f else 0.3f)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Next year",
                        tint = PaperColors.Ink
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = PaperColors.Ink)
                }
            }
            PaperHairlineDivider(thickness = 1.5.dp)

            if (!recap.hasData) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "No reading recorded in ${recap.year}",
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 18.sp,
                        color = PaperColors.Ink,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Pages, words, streaks, monthly favorites, and rereadings will gather here automatically as you read.",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 13.sp,
                        color = PaperColors.QuietText,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // 1. Headline yearly totals.
                    RecapSectionLabel("THE YEAR IN NUMBERS")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, PaperColors.Ink.copy(alpha = 0.25f))
                            .background(PaperColors.ReadingPage)
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            RecapStat(formatCount(recap.pages), "pages")
                            RecapStat(formatCount(recap.words), "words")
                            RecapStat(recap.daysRead.toString(), if (recap.daysRead == 1) "day read" else "days read")
                        }
                        PaperDashedDivider(modifier = Modifier.padding(horizontal = 12.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            RecapStat(recap.titlesRead.toString(), if (recap.titlesRead == 1) "title" else "titles")
                            RecapStat(recap.finished.toString(), "finished")
                            RecapStat(
                                formatCount(recap.totalRereadPages),
                                "reread pages",
                                accent = recap.totalRereadPages > 0
                            )
                        }
                    }

                    // 2. Streaks card.
                    RecapSectionLabel("STREAKS")
                    StreaksRecapCard(recap = recap, isCurrentYear = recap.year == currentYear)

                    // 3. Most Read throughout the months.
                    RecapSectionLabel("MOST READ BY MONTH")
                    MonthByMonthRecapGrid(
                        months = recap.months,
                        peakMonth = recap.peakMonth,
                        coverRepository = coverRepository
                    )

                    // 4. Top titles of the year.
                    if (recap.topStories.isNotEmpty()) {
                        RecapSectionLabel("TOP READS OF ${recap.year}")
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, PaperColors.Ink.copy(alpha = 0.25f))
                                .background(PaperColors.ReadingPage)
                        ) {
                            recap.topStories.take(5).forEachIndexed { idx, story ->
                                if (idx > 0) PaperDashedDivider(modifier = Modifier.padding(horizontal = 12.dp))
                                RecapStoryRow(
                                    rank = idx + 1,
                                    story = story,
                                    rereadFocus = false,
                                    coverRepository = coverRepository
                                )
                            }
                        }
                    }

                    // 5. Rereadings section.
                    RecapSectionLabel("REREADINGS")
                    if (recap.rereads.isEmpty()) {
                        Text(
                            text = "No rereadings recorded in ${recap.year} yet.",
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 13.sp,
                            color = PaperColors.QuietText
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, PaperColors.Ink.copy(alpha = 0.25f))
                                .background(PaperColors.ReadingPage)
                        ) {
                            recap.rereads.forEachIndexed { idx, story ->
                                if (idx > 0) PaperDashedDivider(modifier = Modifier.padding(horizontal = 12.dp))
                                RecapStoryRow(
                                    rank = null,
                                    story = story,
                                    rereadFocus = true,
                                    coverRepository = coverRepository
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

@Composable
private fun RecapSectionLabel(text: String) {
    Text(
        text = text,
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 2.sp,
        color = PaperColors.QuietText
    )
}

@Composable
private fun RecapStat(value: String, label: String, accent: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 19.sp,
            color = if (accent) PaperColors.AccentTeal else PaperColors.Ink
        )
        Text(
            text = label,
            fontFamily = PaperFonts.UiSans,
            fontSize = 11.sp,
            color = PaperColors.QuietText
        )
    }
}

@Composable
private fun StreaksRecapCard(recap: YearlyRecap, isCurrentYear: Boolean) {
    val longest = recap.longestStreak
    val allTime = recap.allTimeLongestStreak
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, PaperColors.Ink.copy(alpha = 0.25f))
            .background(PaperColors.ReadingPage)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val days = longest?.days ?: 0
                Text(
                    text = "$days ${if (days == 1) "day" else "days"}",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 20.sp,
                    color = PaperColors.AccentTeal
                )
                Text(
                    text = "Longest in ${recap.year}",
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 11.sp,
                    color = PaperColors.QuietText
                )
                if (longest != null) {
                    Text(
                        text = formatStreakRange(longest),
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 11.sp,
                        color = PaperColors.Ink
                    )
                }
            }
            if (isCurrentYear) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "${recap.currentStreak} ${if (recap.currentStreak == 1) "day" else "days"}",
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 20.sp,
                        color = PaperColors.Ink
                    )
                    Text(
                        text = "Current streak",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 11.sp,
                        color = PaperColors.QuietText
                    )
                }
            }
        }
        if (allTime != null && allTime != longest) {
            PaperDashedDivider()
            Text(
                text = "All-time longest streak: ${allTime.days} ${if (allTime.days == 1) "day" else "days"} (${formatStreakRange(allTime, includeYear = true)})",
                fontFamily = PaperFonts.UiSans,
                fontSize = 12.sp,
                color = PaperColors.QuietText,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun MonthByMonthRecapGrid(
    months: List<MonthRecap>,
    peakMonth: MonthRecap?,
    coverRepository: CoverRepository
) {
    val locale = Locale.getDefault()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columns = if (maxWidth < 340.dp) 3 else 4
        val rows = (months.size + columns - 1) / columns
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (r in 0 until rows) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (c in 0 until columns) {
                        val idx = r * columns + c
                        if (idx < months.size) {
                            val m = months[idx]
                            MonthRecapTile(
                                recap = m,
                                isPeak = peakMonth != null && peakMonth.month == m.month,
                                locale = locale,
                                coverRepository = coverRepository,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthRecapTile(
    recap: MonthRecap,
    isPeak: Boolean,
    locale: Locale,
    coverRepository: CoverRepository,
    modifier: Modifier = Modifier
) {
    val monthLabel = recap.month.month.getDisplayName(TextStyle.SHORT, locale).uppercase(locale)
    val top = recap.topStory
    val borderColor = when {
        isPeak -> PaperColors.AccentTeal
        top != null -> PaperColors.Ink.copy(alpha = 0.35f)
        else -> PaperColors.Ink.copy(alpha = 0.14f)
    }
    Column(
        modifier = modifier
            .border(if (isPeak) 1.5.dp else 1.dp, borderColor)
            .background(PaperColors.ReadingPage)
            .padding(5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = if (isPeak) "$monthLabel ★" else monthLabel,
            fontFamily = PaperFonts.UiSans,
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp,
            letterSpacing = 0.8.sp,
            color = if (isPeak) PaperColors.AccentTeal else PaperColors.QuietText,
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .border(1.dp, PaperColors.Ink.copy(alpha = if (top != null) 0.25f else 0.10f)),
            contentAlignment = Alignment.Center
        ) {
            if (top != null) {
                PaperBookCover(
                    title = top.title,
                    author = null,
                    isManga = top.isManga,
                    coverSource = top.cover,
                    coverRepository = coverRepository,
                    compact = true,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = "—",
                    fontFamily = PaperFonts.Literary,
                    fontSize = 16.sp,
                    color = PaperColors.QuietText.copy(alpha = 0.45f)
                )
            }
        }
        Text(
            text = top?.title ?: "No reading",
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 10.sp,
            color = if (top != null) PaperColors.Ink else PaperColors.QuietText.copy(alpha = 0.55f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = if (recap.pages > 0) "${formatCount(recap.pages)} p." else "0 p.",
            fontFamily = PaperFonts.UiSans,
            fontSize = 10.sp,
            color = if (isPeak) PaperColors.AccentTeal else PaperColors.QuietText,
            maxLines = 1
        )
    }
}

@Composable
private fun RecapStoryRow(
    rank: Int?,
    story: StoryYearSummary,
    rereadFocus: Boolean,
    coverRepository: CoverRepository
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (rank != null) {
            Text(
                text = "$rank",
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                color = if (rank == 1) PaperColors.AccentTeal else PaperColors.QuietText,
                modifier = Modifier.width(22.dp)
            )
        }
        PaperBookCover(
            title = story.title,
            author = null,
            isManga = story.isManga,
            coverSource = story.cover,
            coverRepository = coverRepository,
            compact = true,
            modifier = Modifier.size(width = 44.dp, height = 66.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = story.title,
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = PaperColors.Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (story.isManga) "MANGA" else "BOOK",
                    fontFamily = PaperFonts.UiSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 9.sp,
                    letterSpacing = 1.sp,
                    color = PaperColors.QuietText,
                    modifier = Modifier
                        .border(1.dp, PaperColors.QuietText)
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
            val primaryLine = if (rereadFocus) {
                buildList {
                    add("${formatCount(story.rereadPages)} ${if (story.rereadPages == 1) "page" else "pages"} reread")
                    if (story.rereadWords > 0) add("${formatCount(story.rereadWords)} words")
                    if (story.rereadFinished > 0) {
                        val unit = if (story.isManga) "ch." else "time"
                        val suffix = if (story.rereadFinished == 1) unit else if (story.isManga) "ch." else "times"
                        add("finished ${story.rereadFinished} $suffix")
                    }
                }.joinToString(" · ")
            } else {
                buildList {
                    add("${formatCount(story.pages)} ${if (story.pages == 1) "page" else "pages"}")
                    if (story.words > 0) add("${formatCount(story.words)} words")
                    add("${story.daysRead} ${if (story.daysRead == 1) "day" else "days"}")
                }.joinToString(" · ")
            }
            Text(
                text = primaryLine,
                fontFamily = PaperFonts.UiSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                color = if (rereadFocus) PaperColors.AccentTeal else PaperColors.Ink
            )
            if (!rereadFocus && (story.finished > 0 || story.isReread)) {
                val secondary = buildList {
                    if (story.finished > 0) {
                        val unit = if (story.isManga) {
                            if (story.finished == 1) "chapter" else "chapters"
                        } else {
                            if (story.finished == 1) "book" else "books"
                        }
                        add("Finished ${story.finished} $unit")
                    }
                    if (story.isReread) add("${formatCount(story.rereadPages)} p. reread")
                }.joinToString(" · ")
                Text(
                    text = secondary,
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 11.sp,
                    color = PaperColors.AccentTeal
                )
            }
        }
    }
}

private fun formatStreakRange(run: StreakRun, includeYear: Boolean = false): String {
    val locale = Locale.getDefault()
    val fmt = DateTimeFormatter.ofPattern(if (includeYear) "MMM d, yyyy" else "MMM d", locale)
    return if (run.start == run.end) {
        run.start.format(fmt)
    } else {
        val startFmt = if (includeYear && run.start.year == run.end.year) {
            DateTimeFormatter.ofPattern("MMM d", locale)
        } else {
            fmt
        }
        "${run.start.format(startFmt)} – ${run.end.format(fmt)}"
    }
}
