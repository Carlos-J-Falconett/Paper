package com.paper.reader.feature.contents

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect

/**
 * A comic series arriving from the shelf: the Contents screen deals [thumbs] into its own rows and
 * moves the series cover from [from] (window pixels, drawn by [front]) onto its header, so the
 * animation ends on the screen itself instead of a picture of it.
 */
class ContentsArrival(
    val seriesKey: String,
    val thumbs: List<Bitmap?>,
    val from: Rect,
    val front: @Composable () -> Unit
) {
    /** Set once the Contents screen draws the cover; the shelf then stops drawing its own copy. */
    var started by mutableStateOf(false)

    companion object {
        /** The deal itself, once the screen has laid out where everything lands. */
        const val DEAL_MS = 1400
        /** How long the shelf is kept beneath: the deal, plus time for the screen's first layout. */
        const val SHELF_HOLD_MS = DEAL_MS + 500
    }
}

/** Hands a [ContentsArrival] from the shelf to the Contents screen it opens. */
object ContentsArrivals {
    private var pending: ContentsArrival? = null

    /** True from [offer] until the screen has finished the deal, for picking its transition. */
    var arriving: Boolean = false
        private set

    fun offer(arrival: ContentsArrival) {
        pending = arrival
        arriving = true
    }

    /** The arrival for [seriesKey], once; null when the screen is opened any other way. */
    fun take(seriesKey: String): ContentsArrival? =
        pending?.takeIf { it.seriesKey == seriesKey }?.also { pending = null }

    fun finished() {
        pending = null
        arriving = false
    }
}
