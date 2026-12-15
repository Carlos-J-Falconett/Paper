package com.paper.reader.core.ui

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import com.paper.reader.core.model.PageMarginPreset
import kotlin.math.roundToInt

/**
 * Device / window form-factor classes so reader typography, margins, spreads, and chrome adapt
 * cleanly across narrow foldable cover screens (e.g. Z Fold 8 Ultra cover), large slab phones
 * (e.g. Samsung S26+), unfolded foldable inner displays, and tablets.
 */
enum class ScreenFormFactor {
    /** Narrow tall cover screen (width < 400 dp, e.g. Z Fold cover display). */
    COVER_COMPACT,
    /** Standard or large slab phone (400–599 dp, e.g. Samsung S26+). */
    PHONE_STANDARD,
    /** Unfolded foldable inner screen (600–959 dp or active vertical fold, e.g. Z Fold inner). */
    FOLDABLE_INNER,
    /** Wide tablet or landscape widescreen (>= 960 dp without a vertical fold). */
    TABLET_WIDE
}

/**
 * Pure screen-adaptive reader layout metrics computed from [FoldState] and the user's margin preset.
 */
data class ReaderDisplayMetrics(
    val formFactor: ScreenFormFactor,
    val horizontalMarginDp: Int,
    val verticalMarginDp: Int,
    val columnGutterDp: Int,
    /** Maximum width (dp) for single-column / scroll prose on wide screens; 0 = fill available width. */
    val maxSingleColumnWidthDp: Int,
    val pdfPagePaddingDp: Int,
    /** Max width (dp) of the Reader View Settings sheet; 0 = full width. */
    val sheetMaxWidthDp: Int,
    /** Tighter top-bar spacing on narrow cover screens so actions never crowd. */
    val compactChrome: Boolean,
    val profileLabel: String
)

fun classifyScreenFormFactor(
    widthDp: Int,
    hasVerticalFold: Boolean,
    heightDp: Int = 915
): ScreenFormFactor {
    val isNearSquareInner = widthDp >= FoldState.NEAR_SQUARE_INNER_MIN_WIDTH_DP &&
        heightDp > 0 &&
        widthDp.toFloat() / heightDp.toFloat() >= FoldState.NEAR_SQUARE_MIN_ASPECT
    return when {
        hasVerticalFold || isNearSquareInner ->
            if (widthDp >= FoldState.TABLET_MIN_WIDTH_DP && !hasVerticalFold) ScreenFormFactor.TABLET_WIDE
            else ScreenFormFactor.FOLDABLE_INNER
        widthDp < FoldState.COVER_MAX_WIDTH_DP -> ScreenFormFactor.COVER_COMPACT
        widthDp < FoldState.WIDE_MIN_WIDTH_DP -> ScreenFormFactor.PHONE_STANDARD
        widthDp < FoldState.TABLET_MIN_WIDTH_DP -> ScreenFormFactor.FOLDABLE_INNER
        else -> ScreenFormFactor.TABLET_WIDE
    }
}

fun computeReaderDisplayMetrics(
    fold: FoldState,
    marginPreset: PageMarginPreset = PageMarginPreset.STANDARD
): ReaderDisplayMetrics {
    val scale = marginPreset.scale
    return when (fold.formFactor) {
        ScreenFormFactor.COVER_COMPACT -> ReaderDisplayMetrics(
            formFactor = ScreenFormFactor.COVER_COMPACT,
            horizontalMarginDp = (14f * scale).roundToInt().coerceIn(8, 28),
            verticalMarginDp = (16f * scale).roundToInt().coerceIn(10, 28),
            columnGutterDp = 32,
            maxSingleColumnWidthDp = 0,
            pdfPagePaddingDp = 2,
            sheetMaxWidthDp = 0,
            compactChrome = true,
            profileLabel = "Cover Screen"
        )
        ScreenFormFactor.PHONE_STANDARD -> ReaderDisplayMetrics(
            formFactor = ScreenFormFactor.PHONE_STANDARD,
            horizontalMarginDp = (22f * scale).roundToInt().coerceIn(12, 40),
            verticalMarginDp = (22f * scale).roundToInt().coerceIn(14, 36),
            columnGutterDp = 40,
            maxSingleColumnWidthDp = 0,
            pdfPagePaddingDp = 4,
            sheetMaxWidthDp = 0,
            compactChrome = false,
            profileLabel = "Phone"
        )
        ScreenFormFactor.FOLDABLE_INNER -> ReaderDisplayMetrics(
            formFactor = ScreenFormFactor.FOLDABLE_INNER,
            horizontalMarginDp = (18f * scale).roundToInt().coerceIn(10, 42),
            verticalMarginDp = (16f * scale).roundToInt().coerceIn(10, 34),
            columnGutterDp = maxOf(36, fold.verticalHingeWidthDp + 24),
            maxSingleColumnWidthDp = 620,
            pdfPagePaddingDp = 0,
            sheetMaxWidthDp = 480,
            compactChrome = false,
            profileLabel = if (fold.isBookPosture) "Foldable · Book Mode" else "Foldable Inner"
        )
        ScreenFormFactor.TABLET_WIDE -> ReaderDisplayMetrics(
            formFactor = ScreenFormFactor.TABLET_WIDE,
            horizontalMarginDp = (44f * scale).roundToInt().coerceIn(24, 72),
            verticalMarginDp = (30f * scale).roundToInt().coerceIn(18, 48),
            columnGutterDp = maxOf(64, fold.verticalHingeWidthDp + 40),
            maxSingleColumnWidthDp = 680,
            pdfPagePaddingDp = 12,
            sheetMaxWidthDp = 520,
            compactChrome = false,
            profileLabel = "Wide Screen"
        )
    }
}

/**
 * What the current window looks like, for foldable inner/cover screens and large slab phones.
 *
 * Only [isWide] windows (≥ [WIDE_MIN_WIDTH_DP], e.g. a Galaxy Z Fold inner screen) get the
 * two-pane library, page spreads and two-column prose. Phones and the cover screen keep the
 * single-column layout with margins tuned to their width.
 */
data class FoldState(
    val isWide: Boolean = false,
    /** Centre of a vertical fold in window pixels, if the device reports one. */
    val verticalHingeX: Float? = null,
    /** Half-opened with a vertical fold: held like a book. */
    val isBookPosture: Boolean = false,
    /** Half-opened with a horizontal fold: standing like a laptop. */
    val isTabletop: Boolean = false,
    /** Top of a horizontal fold in window pixels (tabletop), if any. */
    val horizontalHingeTop: Float? = null,
    val widthDp: Int = 412,
    val heightDp: Int = 915,
    /** Width of a vertical folding crease in dp, used to widen the open-book spine gutter. */
    val verticalHingeWidthDp: Int = 0,
    val hasVerticalFold: Boolean = false
) {
    val formFactor: ScreenFormFactor
        get() = classifyScreenFormFactor(
            widthDp = if (isWide && widthDp < WIDE_MIN_WIDTH_DP && !hasVerticalFold) WIDE_MIN_WIDTH_DP else widthDp,
            hasVerticalFold = hasVerticalFold,
            heightDp = heightDp
        )

    companion object {
        const val COVER_MAX_WIDTH_DP = 400
        const val NEAR_SQUARE_INNER_MIN_WIDTH_DP = 520
        const val NEAR_SQUARE_MIN_ASPECT = 0.75f
        const val WIDE_MIN_WIDTH_DP = 600
        const val TABLET_MIN_WIDTH_DP = 960
    }
}

val LocalFoldState = compositionLocalOf { FoldState() }

@Composable
fun rememberFoldState(activity: Activity): FoldState {
    val config = LocalConfiguration.current
    val widthDp = config.screenWidthDp
    val heightDp = config.screenHeightDp
    val density = LocalDensity.current.density.coerceAtLeast(1f)
    val layoutFlow = remember(activity) { WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity) }
    val layoutInfo by layoutFlow.collectAsState(initial = WindowLayoutInfo(emptyList()))
    val fold = layoutInfo.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
    val halfOpened = fold?.state == FoldingFeature.State.HALF_OPENED
    val vertical = fold?.orientation == FoldingFeature.Orientation.VERTICAL
    val hasVerticalFold = fold != null && vertical
    val hingeWidthDp = if (hasVerticalFold) {
        (fold.bounds.width() / density).roundToInt().coerceAtLeast(0)
    } else 0
    val isNearSquareInner = widthDp >= FoldState.NEAR_SQUARE_INNER_MIN_WIDTH_DP &&
        heightDp > 0 &&
        widthDp.toFloat() / heightDp.toFloat() >= FoldState.NEAR_SQUARE_MIN_ASPECT
    val isWide = widthDp >= FoldState.WIDE_MIN_WIDTH_DP || hasVerticalFold || isNearSquareInner
    return FoldState(
        isWide = isWide,
        verticalHingeX = if (hasVerticalFold) fold.bounds.exactCenterX() else null,
        isBookPosture = halfOpened && vertical,
        isTabletop = halfOpened && !vertical,
        horizontalHingeTop = if (fold != null && !vertical) fold.bounds.top.toFloat() else null,
        widthDp = widthDp,
        heightDp = heightDp,
        verticalHingeWidthDp = hingeWidthDp,
        hasVerticalFold = hasVerticalFold
    )
}
