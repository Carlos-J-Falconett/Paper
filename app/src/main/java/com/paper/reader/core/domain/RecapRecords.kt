package com.paper.reader.core.domain

import com.paper.reader.core.database.ReadingLogEntity
import com.paper.reader.core.database.ReadingRecordEntity
import com.paper.reader.core.database.ReadingSessionEntity
import com.paper.reader.core.database.ReadingUndisturbedSessionEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Personal records the recaps can celebrate. Every kind is "higher is better": time-of-day
 * records store a score ([earlyScore], [lateScore]) that [display] turns back into a clock time.
 *
 * The four speed records come from [RollingWindowRecorder] (kept per day in `reading_records`);
 * the rest are worked out from what the reading log, sittings and focus sessions already keep.
 */
enum class RecordKind(val title: String, val unit: String) {
    WORDS_IN_A_MINUTE("Most words in one minute", "words"),
    PAGES_IN_A_MINUTE("Most pages in one minute", "pages"),
    WORDS_IN_AN_HOUR("Most words in one hour", "words"),
    PAGES_IN_AN_HOUR("Most pages in one hour", "pages"),
    CHAPTERS_IN_A_SITTING("Most chapters in one sitting", "chapters"),
    LONGEST_UNDISTURBED_MINUTES("Longest focused reading", "minutes"),
    EARLIEST_READ("Earliest reading", "time"),
    LATEST_READ("Latest reading", "time"),
    MOST_TITLES_IN_A_DAY("Most titles in one day", "titles"),
    LONGEST_STREAK("Longest reading streak", "days");

    /** The record's value as words to show: "412 words", "6:05 AM", "3 days". */
    fun display(value: Int): String = when (this) {
        EARLIEST_READ -> clock(EARLY_LIMIT_MIN - value)
        LATEST_READ -> clock((LATE_FROM_MIN + value) % MINUTES_PER_DAY)
        else -> "$value ${if (value == 1) unit.removeSuffix("s") else unit}"
    }

    companion object {
        /** The speed records [RollingWindowRecorder] measures and `reading_records` keeps. */
        val MEASURED = listOf(WORDS_IN_A_MINUTE, PAGES_IN_A_MINUTE, WORDS_IN_AN_HOUR, PAGES_IN_AN_HOUR)

        /** Which record makes the best "new record" card, most impressive first. */
        val CARD_ORDER = listOf(
            WORDS_IN_A_MINUTE, PAGES_IN_A_MINUTE, WORDS_IN_AN_HOUR, PAGES_IN_AN_HOUR,
            LONGEST_UNDISTURBED_MINUTES, CHAPTERS_IN_A_SITTING, MOST_TITLES_IN_A_DAY,
            LONGEST_STREAK, LATEST_READ, EARLIEST_READ
        )

        private const val MINUTES_PER_DAY = 24 * 60
        /** Readings starting between 4:00 and noon count as early… */
        private const val EARLY_FROM_MIN = 4 * 60
        private const val EARLY_LIMIT_MIN = 12 * 60
        /** …and ones ending between 18:00 and 4:00 as late. */
        private const val LATE_FROM_MIN = 18 * 60

        /** How early a reading starting [minuteOfDay] is (higher is earlier), or null if not a morning. */
        fun earlyScore(minuteOfDay: Int): Int? =
            if (minuteOfDay in EARLY_FROM_MIN until EARLY_LIMIT_MIN) EARLY_LIMIT_MIN - minuteOfDay else null

        /** How late a reading ending [minuteOfDay] is (higher is later), or null if not an evening or night. */
        fun lateScore(minuteOfDay: Int): Int? = when {
            minuteOfDay >= LATE_FROM_MIN -> minuteOfDay - LATE_FROM_MIN
            minuteOfDay < EARLY_FROM_MIN -> minuteOfDay + MINUTES_PER_DAY - LATE_FROM_MIN
            else -> null
        }

        private fun clock(minuteOfDay: Int): String {
            val h = minuteOfDay / 60
            val m = minuteOfDay % 60
            val h12 = if (h % 12 == 0) 12 else h % 12
            return "%d:%02d %s".format(h12, m, if (h < 12) "AM" else "PM")
        }
    }
}

/** One record set on one day: its [value], and the story read when it was set, if known. */
data class RecordValue(
    val kind: RecordKind,
    val value: Int,
    val day: LocalDate,
    val storyTitle: String? = null
)

/** A period's best for one kind, and whether it beat everything before the period. */
data class PeriodRecord(
    val best: RecordValue,
    /** The best before the period started; null when there was none (a first). */
    val previousBest: RecordValue?
) {
    /** A new personal best: better than every earlier day (a first record counts only with history). */
    val isNew: Boolean get() = previousBest != null && best.value > previousBest.value
}

/**
 * Measures reading speed over sliding windows (a minute, an hour) as reading happens, across books
 * and chapters. Each step's words and pages are spread over the active time it took (what
 * [ReadingTracker] credits, idle-capped), so a page read slowly over three minutes isn't counted
 * as read in the minute it was turned. Steps with no measured time can't be timed and are left out.
 */
class RollingWindowRecorder {
    private data class Segment(val start: Long, val end: Long, val words: Int, val pages: Int)

    /** The best words and pages over the minute and the hour ending now; null below the floors. */
    data class Windows(
        val wordsInAMinute: Int?,
        val pagesInAMinute: Int?,
        val wordsInAnHour: Int?,
        val pagesInAnHour: Int?
    ) {
        fun values(): Map<RecordKind, Int> = buildMap {
            wordsInAMinute?.let { put(RecordKind.WORDS_IN_A_MINUTE, it) }
            pagesInAMinute?.let { put(RecordKind.PAGES_IN_A_MINUTE, it) }
            wordsInAnHour?.let { put(RecordKind.WORDS_IN_AN_HOUR, it) }
            pagesInAnHour?.let { put(RecordKind.PAGES_IN_AN_HOUR, it) }
        }
    }

    private val segments = ArrayDeque<Segment>()

    /**
     * Reading done during the [activeSeconds] before [now]: [words] of text, and [pages] counted
     * for page records only when [countPages] (comics; a book's speed is in words).
     */
    fun add(now: Long, activeSeconds: Int, words: Int, pages: Int, countPages: Boolean): Windows {
        if (activeSeconds > 0 && (words > 0 || pages > 0)) {
            val start = now - activeSeconds * 1000L
            segments.addLast(Segment(start, now, words.coerceAtLeast(0), if (countPages) pages.coerceAtLeast(0) else 0))
        }
        while (segments.isNotEmpty() && segments.first().end < now - HOUR_MS) segments.removeFirst()
        return Windows(
            wordsInAMinute = window(now, MINUTE_MS, MIN_MINUTE_COVER_MS) { it.words }?.takeIf { it in 1..MAX_WORDS_PER_MINUTE },
            pagesInAMinute = window(now, MINUTE_MS, MIN_MINUTE_COVER_MS) { it.pages }?.takeIf { it in 1..MAX_PAGES_PER_MINUTE },
            wordsInAnHour = window(now, HOUR_MS, MIN_HOUR_COVER_MS) { it.words }?.takeIf { it > 0 },
            pagesInAnHour = window(now, HOUR_MS, MIN_HOUR_COVER_MS) { it.pages }?.takeIf { it > 0 }
        )
    }

    /** What was read in the [length] ending [end], or null with less than [minCover] of it read. */
    private fun window(end: Long, length: Long, minCover: Long, amount: (Segment) -> Int): Int? {
        val from = end - length
        var total = 0.0
        var covered = 0L
        for (s in segments) {
            val overlap = minOf(s.end, end) - maxOf(s.start, from)
            if (overlap <= 0) continue
            val duration = (s.end - s.start).coerceAtLeast(1L)
            total += amount(s) * overlap.toDouble() / duration
            covered += overlap
        }
        return if (covered >= minCover) total.toInt() else null
    }

    companion object {
        const val MINUTE_MS = 60_000L
        const val HOUR_MS = 3_600_000L
        /** A minute record needs at least half a minute of reading in it… */
        const val MIN_MINUTE_COVER_MS = 30_000L
        /** …and an hour record ten minutes. */
        const val MIN_HOUR_COVER_MS = 600_000L
        /** Beyond these it's skimming or a glitch, not reading. */
        const val MAX_WORDS_PER_MINUTE = 1_500
        const val MAX_PAGES_PER_MINUTE = 60
    }
}

/** Every record per day, from the measured speed records and the tables recaps already read. */
object PersonalRecords {

    /**
     * The best value of each kind on each day: the [measured] speed records, plus records worked
     * out from the [log] (titles in a day, streaks), [sessions] (earliest and latest reading) and
     * [undisturbed] focus sessions (longest focus, chapters in one sitting).
     */
    fun dailyBests(
        measured: List<ReadingRecordEntity>,
        log: List<ReadingLogEntity>,
        sessions: List<ReadingSessionEntity>,
        undisturbed: List<ReadingUndisturbedSessionEntity>,
        zone: ZoneId = ZoneId.systemDefault()
    ): List<RecordValue> {
        val out = ArrayList<RecordValue>()
        fun date(day: String): LocalDate? = runCatching { LocalDate.parse(day) }.getOrNull()

        for (r in measured) {
            val kind = runCatching { RecordKind.valueOf(r.kind) }.getOrNull() ?: continue
            val d = date(r.day) ?: continue
            if (r.value > 0) out += RecordValue(kind, r.value, d, r.storyTitle)
        }

        undisturbed.groupBy { it.day }.forEach { (day, rows) ->
            val d = date(day) ?: return@forEach
            rows.maxByOrNull { it.durationSeconds }?.takeIf { it.durationSeconds >= 60 }?.let {
                out += RecordValue(RecordKind.LONGEST_UNDISTURBED_MINUTES, it.durationSeconds / 60, d, it.storyTitle)
            }
            // At most a chapter a minute: an EPUB's cover, title and contents pages count as
            // chapters too, and paging past them isn't reading three chapters.
            rows.map { it to minOf(it.chaptersCompleted, it.durationSeconds / 60) }
                .maxByOrNull { it.second }?.takeIf { it.second > 0 }?.let { (s, chapters) ->
                    out += RecordValue(RecordKind.CHAPTERS_IN_A_SITTING, chapters, d, s.storyTitle)
                }
        }

        sessions.filter { it.activeSeconds > 0 || it.pages > 0 }.groupBy { it.day }.forEach { (day, rows) ->
            val d = date(day) ?: return@forEach
            fun minute(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).let { it.hour * 60 + it.minute }
            rows.mapNotNull { s -> RecordKind.earlyScore(minute(s.startedAt))?.let { it to s } }
                .maxByOrNull { it.first }
                ?.let { (score, s) -> out += RecordValue(RecordKind.EARLIEST_READ, score, d, s.storyTitle) }
            rows.mapNotNull { s -> RecordKind.lateScore(minute(s.endedAt))?.let { it to s } }
                .maxByOrNull { it.first }
                ?.let { (score, s) -> out += RecordValue(RecordKind.LATEST_READ, score, d, s.storyTitle) }
        }

        val reading = log.filter { it.pages > 0 || it.words > 0 || it.finished > 0 }
        reading.groupBy { it.day }.forEach { (day, rows) ->
            val d = date(day) ?: return@forEach
            val titles = rows.map { it.storyKey?.takeIf(String::isNotBlank) ?: it.itemKey }.distinct().size
            if (titles > 0) out += RecordValue(RecordKind.MOST_TITLES_IN_A_DAY, titles, d)
        }

        // A streak is credited to the day it reached its length.
        val days = reading.mapNotNull { date(it.day) }.distinct().sorted()
        var run = 0
        var previous: LocalDate? = null
        for (d in days) {
            run = if (previous != null && d == previous.plusDays(1)) run + 1 else 1
            out += RecordValue(RecordKind.LONGEST_STREAK, run, d)
            previous = d
        }
        return out
    }

    /** For each kind, the best inside [period] and the best before it began. */
    fun forPeriod(bests: List<RecordValue>, period: ClosedRange<LocalDate>): Map<RecordKind, PeriodRecord> {
        val byKind = bests.groupBy { it.kind }
        return buildMap {
            for ((kind, values) in byKind) {
                val inside = values.filter { it.day in period }.maxWithOrNull(compareBy<RecordValue> { it.value }.thenBy { it.day })
                    ?: continue
                val before = values.filter { it.day < period.start }.maxByOrNull { it.value }
                put(kind, PeriodRecord(inside, before))
            }
        }
    }
}
