package com.paper.reader.feature.recap

import android.content.Context
import java.time.YearMonth

/**
 * Which recap cards the reader has turned face up, so they stay that way: per month for the
 * Monthly recap (by card kind), and one set for All Stats (by section and card), across periods
 * and visits.
 */
internal object RecapPrefs {
    private const val FILE = "paper_ui"
    private const val ALL_STATS_KEY = "recapAllStatsFlipped"
    private fun monthKey(month: YearMonth) = "recapRevealed.$month"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun revealed(context: Context, month: YearMonth): Set<String> =
        prefs(context).getStringSet(monthKey(month), emptySet()).orEmpty().toSet()

    fun reveal(context: Context, month: YearMonth, kind: String) {
        val now = revealed(context, month) + kind
        prefs(context).edit().putStringSet(monthKey(month), now).apply()
    }

    fun allStatsFlipped(context: Context): Set<String> =
        prefs(context).getStringSet(ALL_STATS_KEY, emptySet()).orEmpty().toSet()

    fun setAllStatsFlipped(context: Context, keys: Set<String>) {
        prefs(context).edit().putStringSet(ALL_STATS_KEY, keys).apply()
    }
}
