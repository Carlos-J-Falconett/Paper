package com.paper.reader.feature.recap

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.paper.reader.AppContainer
import com.paper.reader.core.domain.AllStatsCatalog
import com.paper.reader.core.domain.LibraryTotals
import com.paper.reader.core.domain.MonthlyDeck
import com.paper.reader.core.domain.PersonalRecords
import com.paper.reader.core.domain.ReadingStatsBuilder
import com.paper.reader.core.domain.RecapCard
import com.paper.reader.core.domain.RecapSources
import com.paper.reader.core.domain.StatSection
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import com.paper.reader.core.ui.PaperLoadingIndicator
import com.paper.reader.core.ui.PaperMenuItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** The three recaps: Monthly, Yearly (still being made) and All Stats. */
@Composable
fun RecapChooser(onMonthly: () -> Unit, onAllStats: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PaperColors.CoverPaper,
        title = { Text("Recap", fontFamily = PaperFonts.Literary, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PaperMenuItem("Monthly", Icons.Outlined.CalendarMonth, onClick = onMonthly)
                PaperMenuItem("Yearly · In progress", Icons.Outlined.AutoAwesome, onClick = {}, enabled = false)
                PaperMenuItem("All Stats", Icons.Outlined.Style, onClick = onAllStats)
            }
        },
        confirmButton = {}
    )
}

/** What every recap reads: all reading data, the library, and the titles' metadata. */
private class RecapInputs(
    val sources: RecapSources,
    val series: List<com.paper.reader.core.model.SeriesModel>,
    val chapters: List<com.paper.reader.core.model.ChapterModel>,
    val serverItems: List<com.paper.reader.core.model.ServerItemModel>,
    val metadata: Map<String, com.paper.reader.core.model.TitleMetadataModel>
) {
    val activeDays: List<LocalDate> by lazy {
        sources.log.filter { it.pages > 0 || it.words > 0 || it.finished > 0 }
            .mapNotNull { runCatching { LocalDate.parse(it.day) }.getOrNull() }.distinct()
    }
    val bests by lazy { PersonalRecords.dailyBests(sources.records, sources.log, sources.sessions, sources.undisturbed) }

    /** Months with any reading, oldest first. */
    val months: List<YearMonth> by lazy { activeDays.map { YearMonth.from(it) }.distinct().sorted() }
}

@Composable
private fun rememberRecapInputs(container: AppContainer): RecapInputs? {
    val sources by remember { container.readingLog.allSources() }.collectAsState(initial = null)
    val series by container.libraryRepository.seriesFlow.collectAsState()
    val chapters by container.libraryRepository.chaptersFlow.collectAsState()
    val serverItems by container.libraryRepository.serverItemsFlow.collectAsState()
    val metadata by container.titleMetadataRepository.metadataFlow.collectAsState()
    val s = sources ?: return null
    return remember(s, series, chapters, serverItems, metadata) { RecapInputs(s, series, chapters, serverItems, metadata) }
}

private fun epochRange(range: ClosedRange<LocalDate>): Pair<Long, Long> {
    val zone = ZoneId.systemDefault()
    return range.start.atStartOfDay(zone).toInstant().toEpochMilli() to
        range.endInclusive.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
}

private fun monthName(m: YearMonth): String = "${m.month.getDisplayName(TextStyle.FULL, Locale.US)} ${m.year}"

/** A full-screen recap page with a close button and a [title] row. */
@Composable
private fun RecapPage(onDismiss: () -> Unit, header: @Composable () -> Unit, content: @Composable BoxScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxSize()
                .background(PaperColors.ReadingPage)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close recap", tint = PaperColors.Ink) }
                Box(Modifier.weight(1f)) { header() }
                Spacer(Modifier.width(48.dp))
            }
            PaperHairlineDivider(thickness = 1.dp)
            Box(Modifier.fillMaxWidth().weight(1f)) { content() }
        }
    }
}

/**
 * Monthly recap: the month's four cards, face down, to pick and turn over. Opens on the last full
 * month with reading (or this month when it's the only one), with arrows through the others.
 */
@Composable
fun MonthlyRecapScreen(container: AppContainer, onDismiss: () -> Unit) {
    val inputs = rememberRecapInputs(container)
    val today = remember { LocalDate.now() }
    val thisMonth = YearMonth.from(today)
    var chosen by remember { mutableStateOf<YearMonth?>(null) }
    val months = inputs?.months.orEmpty()
    val month = chosen ?: months.lastOrNull { it < thisMonth } ?: months.lastOrNull()
    var shuffle by remember { mutableIntStateOf(0) }

    val highlights by remember(month) {
        month?.let { container.epubHighlights.observeInRange(epochRange(it.atDay(1)..it.atEndOfMonth()).first, epochRange(it.atDay(1)..it.atEndOfMonth()).second) }
            ?: flowOf(emptyList())
    }.collectAsState(initial = emptyList())

    // The deck for [month]. Recomputed when reading data changes (a sync, a page read elsewhere),
    // but the cards on the table stay put meanwhile: only a different month starts over.
    val dealt by produceState<Pair<YearMonth?, List<RecapCard>>?>(null, inputs, month, highlights) {
        if (value?.first != month) value = null
        val inp = inputs ?: return@produceState
        val m = month ?: run { value = null to emptyList(); return@produceState }
        value = m to withContext(Dispatchers.Default) {
            val period = m.atDay(1)..m.atEndOfMonth()
            val slice = inp.sources.slice(period)
            val recap = ReadingStatsBuilder.buildMonth(
                m, slice.log, inp.activeDays, today, inp.series, inp.chapters, inp.serverItems,
                slice.hourly, slice.sessions, highlights, inp.metadata, slice.chapterTimings, slice.undisturbed
            )
            val days = ReadingStatsBuilder.build(m, slice.log, inp.series, inp.chapters, inp.serverItems).days.values
            MonthlyDeck.build(recap, days, PersonalRecords.forPeriod(inp.bests, period))
        }
    }

    val deck = dealt?.second
    val context = androidx.compose.ui.platform.LocalContext.current
    val revealedKinds = remember(month, shuffle) { month?.let { RecapPrefs.revealed(context, it) }.orEmpty() }

    RecapPage(
        onDismiss = onDismiss,
        header = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                val index = month?.let { months.indexOf(it) } ?: -1
                IconButton(onClick = { chosen = months[index - 1]; shuffle++ }, enabled = index > 0, modifier = Modifier.alpha(if (index > 0) 1f else 0.3f)) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Earlier month", tint = PaperColors.Ink)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("MONTHLY RECAP", fontFamily = PaperFonts.UiSans, fontWeight = FontWeight.SemiBold, fontSize = 10.sp, letterSpacing = 1.4.sp, color = PaperColors.QuietText)
                    Text(
                        month?.let { monthName(it) + if (it == thisMonth) " (so far)" else "" } ?: "No reading yet",
                        fontFamily = PaperFonts.Literary, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, color = PaperColors.Ink
                    )
                }
                IconButton(onClick = { chosen = months[index + 1]; shuffle++ }, enabled = index in 0 until months.lastIndex, modifier = Modifier.alpha(if (index in 0 until months.lastIndex) 1f else 0.3f)) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Later month", tint = PaperColors.Ink)
                }
            }
        }
    ) {
        val cards = deck
        when {
            cards == null -> PaperLoadingIndicator(Modifier.align(Alignment.Center))
            cards.isEmpty() -> Text(
                "Read a little this month and there will be cards for you.",
                fontFamily = PaperFonts.Literary, fontSize = 16.sp, color = PaperColors.QuietText, textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(32.dp)
            )
            else -> RecapCardRow(
                cards, container.coverRepository,
                key = shuffle * 1000 + (month?.hashCode() ?: 0),
                revealedKinds = revealedKinds,
                onRevealed = { card -> month?.let { RecapPrefs.reveal(context, it, card.kind.name) } }
            )
        }
    }
}

private enum class StatsPeriod(val title: String) { ALL_TIME("All time"), THIS_YEAR("This year"), THIS_MONTH("This month") }

/**
 * All Stats: every statistic Paper keeps, visible and hidden, as face-down cards grouped by
 * subject. Tap a card to turn it over; each section can be turned over at once.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AllStatsScreen(container: AppContainer, onDismiss: () -> Unit) {
    val inputs = rememberRecapInputs(container)
    val today = remember { LocalDate.now() }
    var period by remember { mutableStateOf(StatsPeriod.ALL_TIME) }
    val bookmarks by remember { container.pageBookmarks.observeAll() }.collectAsState(initial = emptyList())
    val range: ClosedRange<LocalDate> = when (period) {
        StatsPeriod.ALL_TIME -> (inputs?.sources?.firstDay ?: today)..today
        StatsPeriod.THIS_YEAR -> LocalDate.of(today.year, 1, 1)..today
        StatsPeriod.THIS_MONTH -> today.withDayOfMonth(1)..today
    }
    val highlights by remember(range) {
        val (from, to) = epochRange(range)
        container.epubHighlights.observeInRange(from, to)
    }.collectAsState(initial = emptyList())

    // Kept on screen while recomputing, so the cards don't blink away when data changes.
    val sections by produceState<List<StatSection>?>(null, inputs, range, highlights, bookmarks) {
        val inp = inputs ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val slice = inp.sources.slice(range)
            val recap = ReadingStatsBuilder.buildYear(
                year = today.year, yearLog = slice.log, allActiveDays = inp.activeDays, today = today,
                series = inp.series, chapters = inp.chapters, serverItems = inp.serverItems,
                hourlyActivity = slice.hourly, sessions = slice.sessions, yearHighlights = highlights,
                titleMetadata = inp.metadata, chapterTimings = slice.chapterTimings, undisturbedSessions = slice.undisturbed,
                period = range
            )
            val library = LibraryTotals(
                titlesOnShelf = inp.serverItems.count { !it.deleted && it.seriesId == null } +
                    inp.serverItems.filter { !it.deleted }.mapNotNull { it.seriesId }.distinct().size +
                    inp.chapters.count { it.remoteId == null && it.seriesLocalId == null } +
                    inp.series.count { it.remoteId == null },
                downloaded = inp.chapters.count { it.remoteId != null },
                pageBookmarks = bookmarks.size
            )
            AllStatsCatalog.build(recap, PersonalRecords.forPeriod(inp.bests, range), library)
        }
    }
    // Turned-over cards stay turned over: across periods, and the next time All Stats opens.
    val context = androidx.compose.ui.platform.LocalContext.current
    val flipped = remember {
        mutableStateMapOf<String, Boolean>().apply { RecapPrefs.allStatsFlipped(context).forEach { put(it, true) } }
    }
    fun setFlipped(keys: List<String>, up: Boolean) {
        keys.forEach { flipped[it] = up }
        RecapPrefs.setAllStatsFlipped(context, flipped.filterValues { it }.keys.toSet())
    }

    RecapPage(
        onDismiss = onDismiss,
        header = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("All Stats", fontFamily = PaperFonts.Literary, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, color = PaperColors.Ink)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                    StatsPeriod.entries.forEach { p ->
                        val on = p == period
                        Text(
                            p.title,
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 12.sp,
                            color = if (on) PaperColors.CoverPaper else PaperColors.Ink,
                            modifier = Modifier
                                .background(if (on) PaperColors.Ink else PaperColors.CoverPaper)
                                .border(1.dp, PaperColors.Ink)
                                .clickable(role = Role.Tab) { period = p }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    ) {
        val list = sections
        if (list == null) {
            PaperLoadingIndicator(Modifier.align(Alignment.Center))
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
                // Each card wears its own celestial card, dealt in catalog order through the deck.
                val firstCard = list.runningFold(0) { n, s -> n + s.cards.size }
                items(list.size, key = { list[it].title }) { sectionIndex ->
                    val section = list[sectionIndex]
                    val keys = section.cards.map { "${section.title}/${it.label}" }
                    val allUp = keys.all { flipped[it] == true }
                    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(section.title.uppercase(), fontFamily = PaperFonts.UiSans, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 1.4.sp, color = PaperColors.Ink, modifier = Modifier.weight(1f))
                            Text(
                                if (allUp) "Turn face down" else "Flip all",
                                fontFamily = PaperFonts.UiSans, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = PaperColors.AccentTeal,
                                modifier = Modifier.clickable(role = Role.Button) { setFlipped(keys, !allUp) }.padding(8.dp)
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            section.cards.forEachIndexed { i, card ->
                                val key = keys[i]
                                val up = flipped[key] == true
                                val angle by animateFloatAsState(if (up) 180f else 0f, tween(450), label = "statFlip")
                                val celestial = rememberCelestialCard(firstCard[sectionIndex] + i)
                                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(STAT_CARD_WIDTH)) {
                                    FlipCard(
                                        angle = angle,
                                        back = { CelestialBack(celestial) },
                                        modifier = Modifier
                                            .size(STAT_CARD_WIDTH, STAT_CARD_WIDTH * CARD_RATIO)
                                            .clickable(role = Role.Button) { setFlipped(listOf(key), !up) }
                                            .semantics { contentDescription = if (up) "${card.label}: ${card.value}" else "${card.label}, face down, tap to turn over" }
                                    ) { StatCardFace(card, celestial) }
                                    Text(
                                        card.label, fontFamily = PaperFonts.UiSans, fontSize = 10.sp, lineHeight = 12.sp,
                                        color = PaperColors.QuietText, textAlign = TextAlign.Center, maxLines = 2,
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val STAT_CARD_WIDTH = 104.dp
