package com.paper.reader.core.domain

import com.paper.reader.core.model.CoverSource
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What a recap card shows. */
enum class RecapCardKind {
    FAVORITE_STORY, BIGGEST_DAY, NEW_RECORD, BEST_EFFORT, FASTEST_CHAPTER,
    LONGEST_FOCUS, READER_PERSONA, STREAK, TOTALS
}

/**
 * One card the dealer hands over: a small [label] across the top ("FAVORITE STORY"), the
 * [headline] in large type, a [detail] line, and a cover when the card is about one story.
 */
data class RecapCard(
    val kind: RecapCardKind,
    val label: String,
    val headline: String,
    val detail: String,
    val cover: CoverSource? = null,
    /** The tarot-style numeral printed on the card (I, II, III, IV). */
    val numeral: String = ""
)

/**
 * The month's four cards, most important first: favourite story, busiest day, a new personal
 * record, and the fastest chapter. A card the month has no data for gives way to the next in
 * [build]'s fallback order (longest focus, reading persona, streak, totals).
 */
object MonthlyDeck {
    const val SIZE = 4

    fun build(recap: YearlyRecap, days: Collection<DayStats>, records: Map<RecordKind, PeriodRecord>): List<RecapCard> {
        if (!recap.hasData && days.isEmpty()) return emptyList()
        val candidates = listOfNotNull(
            favoriteStory(recap),
            biggestDay(days),
            record(records),
            fastestChapter(recap),
            longestFocus(recap),
            persona(recap),
            streak(recap),
            totals(recap)
        )
        return candidates.distinctBy { it.kind }.take(SIZE).mapIndexed { i, card -> card.copy(numeral = NUMERALS[i]) }
    }

    private val NUMERALS = listOf("I", "II", "III", "IV")

    private fun favoriteStory(recap: YearlyRecap): RecapCard? {
        val story = recap.topStories.firstOrNull() ?: return null
        val amount = if (story.isManga || story.words <= 0) RecapFormat.count(story.pages, "page") else RecapFormat.count(story.words, "word")
        return RecapCard(
            RecapCardKind.FAVORITE_STORY, "FAVORITE STORY", story.title,
            "$amount · read on ${RecapFormat.count(story.daysRead, "day")}",
            cover = story.cover
        )
    }

    private fun biggestDay(days: Collection<DayStats>): RecapCard? {
        val day = days.filter { it.pages > 0 || it.words > 0 }
            .maxWithOrNull(compareBy<DayStats> { it.pages + it.words / 250 }.thenBy { it.words }) ?: return null
        val parts = listOfNotNull(
            RecapFormat.count(day.pages, "page").takeIf { day.pages > 0 },
            RecapFormat.count(day.words, "word").takeIf { day.words > 0 }
        ).joinToString(" · ")
        return RecapCard(
            RecapCardKind.BIGGEST_DAY, "BIGGEST DAY", RecapFormat.longDate(day.date),
            "$parts · mostly ${day.top.title}",
            cover = day.top.cover
        )
    }

    private fun record(records: Map<RecordKind, PeriodRecord>): RecapCard? {
        val ordered = RecordKind.CARD_ORDER.mapNotNull { k -> records[k] }
        ordered.firstOrNull { it.isNew }?.let { r ->
            val previous = r.previousBest!!
            return RecapCard(
                RecapCardKind.NEW_RECORD, "NEW RECORD", r.best.kind.display(r.best.value),
                "${r.best.kind.title}, beating ${r.best.kind.display(previous.value)}" + (r.best.storyTitle?.let { " · $it" } ?: "")
            )
        }
        val best = ordered.firstOrNull() ?: return null
        return RecapCard(
            RecapCardKind.BEST_EFFORT, "YOUR BEST", best.best.kind.display(best.best.value),
            "${best.best.kind.title} this month" + (best.best.storyTitle?.let { " · $it" } ?: "")
        )
    }

    private fun fastestChapter(recap: YearlyRecap): RecapCard? {
        val (title, seconds) = recap.fastestCompletedChapter ?: return null
        return RecapCard(RecapCardKind.FASTEST_CHAPTER, "FASTEST CHAPTER", title, "Read in ${RecapFormat.duration(seconds)}")
    }

    private fun longestFocus(recap: YearlyRecap): RecapCard? {
        if (recap.longestUndisturbedSessionSeconds < 60) return null
        return RecapCard(
            RecapCardKind.LONGEST_FOCUS, "LONGEST FOCUS", RecapFormat.duration(recap.longestUndisturbedSessionSeconds),
            "Without a break" + (recap.longestUndisturbedSessionStory?.let { " · $it" } ?: "")
        )
    }

    private fun persona(recap: YearlyRecap): RecapCard? {
        val persona = recap.readerPersona ?: return null
        return RecapCard(
            RecapCardKind.READER_PERSONA, "YOUR HOUR", persona.displayName,
            persona.subtitle + (recap.peakHour?.let { " · most at ${RecapFormat.hour(it)}" } ?: "")
        )
    }

    private fun streak(recap: YearlyRecap): RecapCard? {
        val run = recap.longestStreak?.takeIf { it.days >= 2 } ?: return null
        return RecapCard(
            RecapCardKind.STREAK, "LONGEST STREAK", "${run.days} days in a row",
            "${RecapFormat.shortDate(run.start)} – ${RecapFormat.shortDate(run.end)}"
        )
    }

    private fun totals(recap: YearlyRecap): RecapCard? {
        if (recap.daysRead <= 0) return null
        return RecapCard(
            RecapCardKind.TOTALS, "THE MONTH", RecapFormat.count(recap.pages, "page"),
            "${RecapFormat.count(recap.words, "word")} · ${RecapFormat.count(recap.daysRead, "day")} of reading"
        )
    }
}

/** Shared wording for recap numbers, durations and dates. */
object RecapFormat {
    fun count(n: Int, unit: String): String = "%,d %s".format(Locale.US, n, if (n == 1) unit else unit + "s")

    fun number(n: Int): String = "%,d".format(Locale.US, n)

    fun duration(seconds: Int): String {
        val s = seconds.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return when {
            h > 0 -> if (m > 0) "$h h $m min" else "$h h"
            m > 0 -> if (sec > 0 && m < 10) "$m min $sec s" else "$m min"
            else -> "$sec s"
        }
    }

    fun hour(h: Int): String = when {
        h == 0 -> "midnight"
        h == 12 -> "noon"
        h < 12 -> "$h AM"
        else -> "${h - 12} PM"
    }

    fun percent(f: Float): String = "${(f * 100).toInt()}%"

    fun decimal(f: Float, digits: Int = 1): String = "%.${digits}f".format(Locale.US, f)

    fun longDate(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US))

    fun shortDate(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("MMM d", Locale.US))

    fun fullDate(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US))
}
