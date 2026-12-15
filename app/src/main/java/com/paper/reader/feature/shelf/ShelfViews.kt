@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.paper.reader.feature.shelf

import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.Constraints
import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.PaperButton
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.FileDownloadOff
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.Popup
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import com.paper.reader.reader.common.OpeningHandover
import com.paper.reader.feature.contents.ContentsArrival
import com.paper.reader.feature.contents.ContentsArrivals
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.WindowInsets
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.toSize
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.paper.reader.core.domain.BookshelfBackWall
import com.paper.reader.core.domain.BookshelfConfig
import com.paper.reader.core.domain.DividerColor
import com.paper.reader.core.domain.DividerKind
import com.paper.reader.core.domain.ShelfBook
import com.paper.reader.core.domain.ShelfDivider
import com.paper.reader.core.domain.ShelfItem
import com.paper.reader.core.domain.ShelfDomainBuilder
import com.paper.reader.core.domain.ShelfRow
import com.paper.reader.core.domain.ShelfSpinePalette
import com.paper.reader.core.model.DownloadState
import com.paper.reader.core.model.OpenTarget
import com.paper.reader.core.model.SpineBandStyle
import com.paper.reader.core.model.SpinePattern
import com.paper.reader.core.storage.CoverRepository
import com.paper.reader.core.storage.SnapshotLayout
import com.paper.reader.core.ui.PaperBookCover
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.TitleTagRow
import com.paper.reader.core.ui.PaperPalettes
import com.paper.reader.core.ui.PaperProgressBar
import com.paper.reader.core.ui.PaperThinProgressLine
import com.paper.reader.core.ui.drawPaperPattern
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Single physical book/manga spine (01 §2.4, 05 §2).
 * Treated as a single accessible button; decorative elements are excluded from TalkBack.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookSpineView(
    book: ShelfBook,
    coverRepository: CoverRepository,
    isHiddenForAnimation: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    /** The spine's layout, kept to find where it is when it's tapped (null once it leaves). */
    onMeasuredBounds: (LayoutCoordinates?) -> Unit,
    modifier: Modifier = Modifier,
    densityScale: Float = 1f,
    spinePalette: ShelfSpinePalette = ShelfSpinePalette.CLASSIC_PAPER,
    showReadingCues: Boolean = false
) {
    val style = book.style
    val scaledW = ShelfDomainBuilder.bookDisplayWidthDp(book, isFaceOut = false, densityScale = densityScale)
    val scaledH = (style.heightDp * densityScale).toInt().coerceIn(62, 232)

    val spokenDescription = remember(book) {
        buildString {
            append(book.title)
            if (!book.seriesName.isNullOrBlank() && book.seriesIndex != null && book.seriesTotal != null) {
                append(", ${book.seriesName} series, book ${book.seriesIndex} of ${book.seriesTotal}")
            } else if (book.isManga && book.chapterCount > 1) {
                append(", manga series, ${book.chapterCount} chapters")
            }
            book.progress?.let { p ->
                val pct = (p * 100f).roundToInt()
                append(", $pct percent read")
            }
            if (book.isServerOnly) {
                append(", on media server")
            }
        }
    }

    // A row scrolled off the shelf leaves no stale position behind: its books then fade in at
    // their landing slot instead of flying from where the row used to be.
    DisposableEffect(book.id) { onDispose { onMeasuredBounds(null) } }
    Box(
        modifier = modifier
            .width(scaledW.dp)
            .height(scaledH.dp)
            .alpha(if (isHiddenForAnimation) 0f else 1f)
            // Unclipped, so a spine half under the header still starts its flight where it really is.
            // Its layout is kept once placed and read only when a book is tapped: reporting the
            // position on every frame of a scroll cost each visible book a callback per frame.
            .onPlaced { onMeasuredBounds(it) }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = spokenDescription
            }
            .combinedClickable(
                onClick = onTap,
                onLongClick = onLongPress
            )
    ) {
        SpineFace(
            book = book,
            coverRepository = coverRepository,
            spinePalette = spinePalette,
            densityScale = densityScale,
            modifier = Modifier.fillMaxSize()
        )
        if (showReadingCues) {
            ReadingCueOverlay(progress = book.progress)
        }
    }
}

/** Spine art of the series a book belongs to, used when the book has none of its own. */
fun spineArtFallbackKeys(book: ShelfBook): List<String> = listOfNotNull(
    book.localSeriesId?.let { "ml:$it" },
    book.remoteSeriesId?.let { "ms:$it" }
)

/** Rounded-spine lighting: dark edges, a soft highlight left of center. */
private val SpineRoundingBrush = Brush.horizontalGradient(
    0f to Color.Black.copy(alpha = 0.30f),
    0.14f to Color.Black.copy(alpha = 0.05f),
    0.34f to Color.White.copy(alpha = 0.10f),
    0.58f to Color.Transparent,
    0.86f to Color.Black.copy(alpha = 0.08f),
    1f to Color.Black.copy(alpha = 0.30f)
)

/**
 * Visual spine shared by the shelf and the 3D pull-out book. When the item has cover art, the
 * spine shows a strip from the middle of the cover with a paper title label; otherwise the deterministic Paper spine is drawn.
 */
@Composable
fun SpineFace(
    book: ShelfBook,
    coverRepository: CoverRepository,
    modifier: Modifier = Modifier,
    spinePalette: ShelfSpinePalette = ShelfSpinePalette.CLASSIC_PAPER,
    densityScale: Float = 1f
) {
    val style = book.style
    val paletteOverride = rememberSpineColorOverride(book, spinePalette, coverRepository)
    val fillColor = paletteOverride?.first ?: Color(style.fillArgb)
    val inkColor = paletteOverride?.second ?: Color(style.inkArgb)
    val fullColor by coverRepository.fullColor.collectAsState()
    val coverRevision by coverRepository.revision.collectAsState()
    val source = book.coverSource
    // Dedicated spine art (the book's own, else its series'), when someone added one.
    val spineArtKey = remember(source, book.localSeriesId, book.remoteSeriesId, coverRevision) {
        coverRepository.spineArtKey(source, spineArtFallbackKeys(book))
    }
    var spineArt by remember(book.id, fullColor, spineArtKey, spinePalette) {
        mutableStateOf(
            if (paletteOverride != null) null
            else spineArtKey?.let { coverRepository.getCachedSpineArt(it) }
                ?: source?.let { coverRepository.getCachedSpine(it) }
        )
    }
    LaunchedEffect(source, fullColor, coverRevision, spineArtKey, spinePalette) {
        if (paletteOverride != null) {
            spineArt = null
            return@LaunchedEffect
        }
        if (spineArtKey != null) {
            coverRepository.loadSpineArt(spineArtKey)?.let { spineArt = it; return@LaunchedEffect }
        }
        if (source != null) {
            val cached = coverRepository.getCachedSpine(source)
            if (cached != null) {
                spineArt = cached
            } else {
                val loaded = coverRepository.loadSpine(source)
                if (loaded != null || spineArt == null || spineArt?.isRecycled == true) {
                    spineArt = loaded
                }
            }
        } else {
            spineArt = null
        }
    }
    val art = if (paletteOverride != null) null else spineArt?.takeIf { !it.isRecycled }
    // Real spine art carries its own lettering: no paper title label over it.
    val isSpineArt = art != null && spineArtKey != null

    Box(modifier = modifier.clearAndSetSemantics {}) {
        if (art != null) {
            Image(
                bitmap = art.asImageBitmap(),
                contentDescription = null,
                // Spine art always keeps its full height (titles sit at the top and bottom):
                // wider art loses a little of its sides, narrower art is stretched to the spine.
                contentScale = when {
                    !isSpineArt -> ContentScale.Crop
                    art.width.toFloat() / art.height >= style.widthDp.toFloat() / style.heightDp -> ContentScale.FillHeight
                    else -> ContentScale.FillBounds
                },
                alignment = if (isSpineArt) Alignment.Center else Alignment.CenterStart,
                filterQuality = FilterQuality.High,
                modifier = Modifier.fillMaxSize()
            )
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            if (art == null) {
                drawRect(color = fillColor)
                drawPaperPattern(style.pattern, inkColor = inkColor, alpha = 0.16f)

                // Decorative spine bands
                val bandColor = inkColor.copy(alpha = 0.65f)
                val strokeThin = 1.dp.toPx()
                when (style.bandStyle) {
                    SpineBandStyle.TOP_BOTTOM_SINGLE -> {
                        drawLine(bandColor, Offset(0f, 10.dp.toPx()), Offset(size.width, 10.dp.toPx()), strokeThin)
                        drawLine(bandColor, Offset(0f, size.height - 10.dp.toPx()), Offset(size.width, size.height - 10.dp.toPx()), strokeThin)
                    }
                    SpineBandStyle.TOP_BOTTOM_DOUBLE -> {
                        drawLine(bandColor, Offset(0f, 8.dp.toPx()), Offset(size.width, 8.dp.toPx()), strokeThin)
                        drawLine(bandColor, Offset(0f, 12.dp.toPx()), Offset(size.width, 12.dp.toPx()), strokeThin)
                        drawLine(bandColor, Offset(0f, size.height - 8.dp.toPx()), Offset(size.width, size.height - 8.dp.toPx()), strokeThin)
                        drawLine(bandColor, Offset(0f, size.height - 12.dp.toPx()), Offset(size.width, size.height - 12.dp.toPx()), strokeThin)
                    }
                    SpineBandStyle.CENTER_RULE -> {
                        val inset = 3.dp.toPx()
                        drawRect(
                            color = bandColor.copy(alpha = 0.35f),
                            topLeft = Offset(inset, 6.dp.toPx()),
                            size = Size(size.width - inset * 2, size.height - 12.dp.toPx()),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.75.dp.toPx())
                        )
                    }
                    SpineBandStyle.NONE -> Unit
                }
            }

            drawRect(brush = SpineRoundingBrush)

            // Subtle reading progress indicator near bottom edge
            val progress = book.progress
            if (progress != null && progress > 0f) {
                val barH = 3.dp.toPx()
                val barY = size.height - barH - 2.dp.toPx()
                val trackInk = if (art != null) PaperColors.Ink else inkColor
                drawRect(
                    color = if (art != null) PaperColors.CoverPaper.copy(alpha = 0.8f) else inkColor.copy(alpha = 0.2f),
                    topLeft = Offset(2.dp.toPx(), barY),
                    size = Size(size.width - 4.dp.toPx(), barH)
                )
                drawRect(
                    color = if (progress >= 0.99f) PaperColors.AccentTeal else trackInk.copy(alpha = 0.85f),
                    topLeft = Offset(2.dp.toPx(), barY),
                    size = Size((size.width - 4.dp.toPx()) * progress.coerceIn(0f, 1f), barH)
                )
            }

            // Crisp top & side ink outline (bottom sits on shelf board)
            val outline = 1.25.dp.toPx()
            drawLine(PaperColors.Ink, Offset(0f, 0f), Offset(size.width, 0f), outline)
            drawLine(PaperColors.Ink, Offset(0f, 0f), Offset(0f, size.height), outline)
            drawLine(PaperColors.Ink, Offset(size.width, 0f), Offset(size.width, size.height), outline)
        }

        // Vertical spine title: automatically adapts font size and switches to 2 columns (2 rotated
        // lines) for longer titles so the series name stays legible without truncating to "..."
        // and without covering the entire spine.
        val showRangePill = book.isManga && !book.rangeLabel.isNullOrBlank() && style.widthDp >= 26
        if (!isSpineArt) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                val spineW = maxWidth.value
                val spineH = maxHeight.value
                val hasArt = art != null
                val metrics = remember(book.spineTitle, spineW, spineH, hasArt, showRangePill) {
                    SpineTitleLayout.compute(
                        title = book.spineTitle,
                        spineWidthDp = spineW,
                        spineHeightDp = spineH,
                        hasCoverArt = hasArt,
                        hasRangePill = showRangePill
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            top = metrics.topMarginDp.dp,
                            bottom = metrics.bottomMarginDp.dp,
                            start = metrics.sideMarginDp.dp,
                            end = metrics.sideMarginDp.dp
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = book.spineTitle,
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = metrics.fontSizeSp.sp,
                        lineHeight = metrics.lineHeightSp.sp,
                        textAlign = TextAlign.Center,
                        color = if (hasArt) PaperColors.Ink else inkColor,
                        maxLines = metrics.maxLines,
                        softWrap = metrics.maxLines > 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                            lineHeightStyle = LineHeightStyle(
                                alignment = LineHeightStyle.Alignment.Center,
                                trim = LineHeightStyle.Trim.Both
                            )
                        ),
                        modifier = Modifier
                            .verticalRotated()
                            .rotate(90f)
                            .then(
                                if (hasArt) {
                                    Modifier
                                        .background(PaperColors.CoverPaper.copy(alpha = 0.92f))
                                        .border(0.75.dp, PaperColors.Ink)
                                        .padding(horizontal = 5.dp, vertical = 2.dp)
                                } else Modifier
                            )
                    )
                }
            }
        }

        // Optional manga chapter range pill near bottom (e.g. "1–9")
        if (showRangePill) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 7.dp)
                    .background(if (art != null) PaperColors.CoverPaper else fillColor.copy(alpha = 0.92f))
                    .border(0.75.dp, if (art != null) PaperColors.Ink else inkColor.copy(alpha = 0.7f))
                    .padding(horizontal = 2.dp, vertical = 1.dp)
            ) {
                Text(
                    text = book.rangeLabel!!,
                    fontFamily = PaperFonts.UiSans,
                    fontWeight = FontWeight.Bold,
                    fontSize = (7f * densityScale).coerceIn(6.5f, 9.5f).sp,
                    color = if (art != null) PaperColors.Ink else inkColor,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Computed typography & framing margins for a rotated vertical book/manga spine title.
 * When a title doesn't comfortably fit on 1 line and the spine has room, [maxLines] becomes `2`
 * (which displays as 2 crisp vertical columns inside the spine), keeping generous margins so the
 * label never covers the entire spine.
 */
internal data class SpineTitleMetrics(
    val fontSizeSp: Float,
    val lineHeightSp: Float,
    val maxLines: Int,
    val topMarginDp: Float,
    val bottomMarginDp: Float,
    val sideMarginDp: Float
)

internal object SpineTitleLayout {
    private const val CHAR_WIDTH_RATIO = 0.56f
    private const val LINE_HEIGHT_RATIO = 1.14f
    private const val MIN_FONT_SP = 7.2f
    private const val MAX_SINGLE_LINE_SP = 13.0f
    private const val MAX_TWO_LINE_SP = 11.8f

    fun compute(
        title: String,
        spineWidthDp: Float,
        spineHeightDp: Float,
        hasCoverArt: Boolean,
        hasRangePill: Boolean
    ): SpineTitleMetrics {
        val cleanLen = title.trim().length.coerceAtLeast(1)
        val safeW = spineWidthDp.coerceAtLeast(14f)
        val safeH = spineHeightDp.coerceAtLeast(60f)

        // Leave generous margins so the title never covers the whole spine (cover art & bands stay visible).
        val topFraction = if (hasCoverArt) 0.16f else 0.11f
        val bottomFraction = when {
            hasRangePill -> 0.20f
            hasCoverArt -> 0.16f
            else -> 0.11f
        }
        val topMargin = (safeH * topFraction).coerceIn(10f, 34f)
        val bottomMargin = (safeH * bottomFraction).coerceIn(if (hasRangePill) 18f else 10f, 40f)
        val sideFraction = if (hasCoverArt) 0.11f else 0.08f
        val sideMargin = (safeW * sideFraction).coerceIn(2f, 7f)

        val plateHorizPad = if (hasCoverArt) 11f else 2f
        val plateVertPad = if (hasCoverArt) 5f else 1f
        val availLength = (safeH - topMargin - bottomMargin - plateHorizPad).coerceAtLeast(28f)
        val availThickness = (safeW - sideMargin * 2f - plateVertPad).coerceAtLeast(10f)

        val maxOneLineSp = (availThickness * 0.54f).coerceIn(MIN_FONT_SP, MAX_SINGLE_LINE_SP)
        val estOneLineLen = cleanLen * (maxOneLineSp * CHAR_WIDTH_RATIO)

        // Short titles that fit comfortably on 1 line stay crisp & single-line.
        if (estOneLineLen <= availLength * 0.92f) {
            return SpineTitleMetrics(
                fontSizeSp = maxOneLineSp,
                lineHeightSp = maxOneLineSp * LINE_HEIGHT_RATIO,
                maxLines = 1,
                topMarginDp = topMargin,
                bottomMarginDp = bottomMargin,
                sideMarginDp = sideMargin
            )
        }

        // For longer titles, switch to 2 columns (2 rotated lines) whenever the spine is wide enough.
        val canTwoLines = availThickness >= 15.5f
        if (canTwoLines) {
            val maxTwoLineByThickness = (availThickness / (2f * LINE_HEIGHT_RATIO + 0.06f))
                .coerceIn(MIN_FONT_SP, MAX_TWO_LINE_SP)
            // Target ~1.82x single-line capacity across 2 wrapped lines so words wrap cleanly without ellipsis.
            val fitTwoLineSp = ((availLength * 1.82f) / (cleanLen * CHAR_WIDTH_RATIO))
                .coerceIn(MIN_FONT_SP, maxTwoLineByThickness)
            val chosenSp = minOf(maxTwoLineByThickness, fitTwoLineSp).coerceAtLeast(MIN_FONT_SP)
            return SpineTitleMetrics(
                fontSizeSp = chosenSp,
                lineHeightSp = chosenSp * LINE_HEIGHT_RATIO,
                maxLines = 2,
                topMarginDp = topMargin,
                bottomMarginDp = bottomMargin,
                sideMarginDp = sideMargin
            )
        }

        // Ultra-narrow spine: keep 1 line and step font size down slightly to show more characters.
        val fitOneLineSp = ((availLength * 0.95f) / (cleanLen * CHAR_WIDTH_RATIO))
            .coerceIn(MIN_FONT_SP, maxOneLineSp)
        return SpineTitleMetrics(
            fontSizeSp = fitOneLineSp,
            lineHeightSp = fitOneLineSp * LINE_HEIGHT_RATIO,
            maxLines = 1,
            topMarginDp = topMargin,
            bottomMarginDp = bottomMargin,
            sideMarginDp = sideMargin
        )
    }
}

/**
 * Swaps width/height constraints so rotated vertical text measures along the spine height.
 */
internal fun Modifier.verticalRotated(): Modifier = layout { measurable, constraints ->
    val rotatedConstraints = constraints.copy(
        minWidth = constraints.minHeight,
        maxWidth = constraints.maxHeight,
        minHeight = constraints.minWidth,
        maxHeight = constraints.maxWidth
    )
    val placeable = measurable.measure(rotatedConstraints)
    layout(placeable.height, placeable.width) {
        placeable.place(
            x = -(placeable.width / 2 - placeable.height / 2),
            y = -(placeable.height / 2 - placeable.width / 2)
        )
    }
}

/**
 * One physical bookcase shelf row (05-ui-and-interactions.md §2):
 * - Row book area height: 146 dp (books align to bottom)
 * - Board height: 24 dp (thick enough to slide a finger along) with diagonal hatch & crisp ink top/bottom edges
 * - Label strip height: 22 dp with centered series plates beneath grouped spines
 */
@Composable
fun BookcaseShelfRow(
    row: ShelfRow,
    coverRepository: CoverRepository,
    hiddenBookIds: Set<String>,
    onBookTap: (ShelfBook) -> Unit,
    onBookLongPress: (ShelfBook) -> Unit,
    onMeasureBook: (String, LayoutCoordinates?) -> Unit,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onBrowseServer: () -> Unit,
    onNewSeries: () -> Unit,
    modifier: Modifier = Modifier,
    onDividerTap: (ShelfDivider) -> Unit = {},
    onDividerLongPress: (ShelfDivider) -> Unit = {},
    /** Long-press on bare shelf: where, in dp from the shelf's left end. */
    onEmptySpotLongPress: (Int) -> Unit = {},
    /** Press, hold and drag a divider to move it; null = dividers can't be moved here. */
    dividerMove: DividerMoveHandler? = null,
    /** The divider being moved right now: drawn faintly where it stood. */
    movingDividerId: String? = null,
    /** Where the book bay (books start at its left edge) is on screen, for dropping dividers. */
    onMeasureBay: (Rect) -> Unit = {},
    /** Selected visual bookshelf style (wall, plank material, and nameplate style). */
    shelfStyle: BookshelfStyle = BookshelfStyle.PAPER_PRINT,
    /** Optional custom color finish tinting the bookshelf's style. */
    shelfCustomColor: Color? = null,
    /** Full per-bookshelf visual & display customization config. */
    bookcaseConfig: BookshelfConfig = BookshelfConfig(),
    /** Optional book id currently spotlighted by the Library search bar. */
    highlightedBookId: String? = null
) {
    var showAddMenu by remember { mutableStateOf(false) }
    // Sliding a finger along the strip under the shelf: the book it's under, and that book's center.
    var scrub by remember(row) { mutableStateOf<Pair<ShelfBook, Float>?>(null) }
    val haptics = LocalHapticFeedback.current
    val palette = PaperColors.palette
    val isEveningNow = remember { isEveningHourNow() }
    val densityScale = bookcaseConfig.effectiveBookScale
    val bayHeightDp = bookcaseConfig.effectiveBayHeightDp
    // The add slot goes right after the last book (before any divider further along).
    val addSlotAt = if (row.showAddSlot) {
        row.items.indexOfLast { it is ShelfItem.Books || it is ShelfItem.Stack } + 1
    } else -1
    val lastBooksItemIdx = row.items.indexOfLast { it is ShelfItem.Books }

    // Objects hanging over the shelf board draw over it: the bay then goes on top of the board.
    val bayOverlapsBoard = row.inFront.any { it.divider.effectiveOverhangDp > 0 } ||
        row.items.any { it is ShelfItem.Divider && it.divider.effectiveOverhangDp > 0 }
    Column(modifier = modifier.fillMaxWidth()) {
        // 1. Book spine bay (density-scaled height, bottom-aligned). Items carry their own gaps.
        Box(
            modifier = Modifier
                .zIndex(if (bayOverlapsBoard) 1f else 0f)
                .fillMaxWidth()
                .height(bayHeightDp.dp)
                .drawBehind {
                    drawShelfBay(shelfStyle, palette, row.rowIndex, shelfCustomColor)
                    if (bookcaseConfig.backWall != BookshelfBackWall.STYLE_DEFAULT) {
                        drawCustomBackWall(bookcaseConfig.backWall, shelfStyle, palette, shelfCustomColor)
                    }
                    drawShelfAtmosphereOverlay(
                        style = shelfStyle,
                        lighting = bookcaseConfig.lighting,
                        shadowDepth = bookcaseConfig.shadowDepth,
                        eveningWarmth = bookcaseConfig.eveningWarmth,
                        isEveningNow = isEveningNow,
                        cabinetFrame = bookcaseConfig.cabinetFrame,
                        customColor = shelfCustomColor
                    )
                }
                .padding(horizontal = 8.dp)
                .onGloballyPositioned { onMeasureBay(it.boundsInRoot()) }
                .pointerInput(row) {
                    detectTapGestures(onLongPress = { at ->
                        val x = (at.x / density).toInt()
                        // Only bare shelf: not over a book or a divider.
                        var left = 0
                        val onSomething = row.items.any { item ->
                            val hit = item !is ShelfItem.Space && x in left until left + item.widthDp
                            left += item.widthDp
                            hit
                        }
                        if (!onSomething) onEmptySpotLongPress(x)
                    })
                }
        ) {
        Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {
            val addSlot: @Composable () -> Unit = {
                Spacer(Modifier.width(ShelfDomainBuilder.GROUP_GAP_DP.dp))
                ShelfAddSlot(showAddMenu, { showAddMenu = it }, onImportFiles, onImportFolder, onBrowseServer, onNewSeries)
            }
            val addSlotWidth = ShelfDomainBuilder.GROUP_GAP_DP + ShelfDomainBuilder.ADD_SLOT_WIDTH_DP
            row.items.forEachIndexed { index, item ->
                if (index == addSlotAt) addSlot()
                when (item) {
                    is ShelfItem.Books -> Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(ShelfDomainBuilder.SPINE_GAP_DP.dp)
                    ) {
                        item.segment.books.forEachIndexed { bIdx, book ->
                            val isFaceOut = book.id in item.segment.faceOutIds
                            val isScrubbed = scrub?.first?.id == book.id
                            val isSearchHit = highlightedBookId != null && book.id == highlightedBookId
                            val isLastBookInRow = index == lastBooksItemIdx && bIdx == item.segment.books.lastIndex
                            val leanDegrees = if (!bookcaseConfig.naturalLean || isFaceOut || isSearchHit) {
                                0f
                            } else if (isLastBookInRow && row.items.lastIndex == index) {
                                6.5f
                            } else {
                                ((kotlin.math.abs(book.id.hashCode()) % 5) - 2) * 0.65f
                            }
                            val itemModifier = Modifier
                                .graphicsLayer {
                                    if (isScrubbed || isSearchHit) translationY = -10.dp.toPx()
                                    if (leanDegrees != 0f) {
                                        transformOrigin = TransformOrigin(0.5f, 1f)
                                        rotationZ = leanDegrees
                                    }
                                }
                                .then(
                                    if (isSearchHit) Modifier.border(2.5.dp, PaperColors.AccentTeal)
                                    else Modifier
                                )
                            if (isFaceOut) {
                                FaceOutBookView(
                                    book = book,
                                    coverRepository = coverRepository,
                                    densityScale = densityScale,
                                    isHiddenForAnimation = book.id in hiddenBookIds,
                                    showReadingCues = bookcaseConfig.showReadingCues,
                                    onTap = { onBookTap(book) },
                                    onLongPress = { onBookLongPress(book) },
                                    onMeasuredBounds = { coords -> onMeasureBook(book.id, coords) },
                                    modifier = itemModifier
                                )
                            } else {
                                BookSpineView(
                                    book = book,
                                    coverRepository = coverRepository,
                                    isHiddenForAnimation = book.id in hiddenBookIds,
                                    onTap = { onBookTap(book) },
                                    onLongPress = { onBookLongPress(book) },
                                    onMeasuredBounds = { coords -> onMeasureBook(book.id, coords) },
                                    densityScale = densityScale,
                                    spinePalette = bookcaseConfig.spinePalette,
                                    showReadingCues = bookcaseConfig.showReadingCues,
                                    modifier = itemModifier
                                )
                            }
                        }
                    }
                    is ShelfItem.Stack -> {
                        val stackHighlighted = highlightedBookId != null && item.books.any { it.id == highlightedBookId }
                        HorizontalBookStackView(
                            books = item.books,
                            stackWidthDp = item.widthDp,
                            densityScale = densityScale,
                            hiddenBookIds = hiddenBookIds,
                            paletteMode = bookcaseConfig.spinePalette,
                            showReadingCues = bookcaseConfig.showReadingCues,
                            coverRepository = coverRepository,
                            onBookTap = onBookTap,
                            onBookLongPress = onBookLongPress,
                            onMeasureBook = onMeasureBook,
                            modifier = if (stackHighlighted) Modifier.border(2.5.dp, PaperColors.AccentTeal) else Modifier
                        )
                    }
                    is ShelfItem.Divider -> ShelfDividerView(
                        item.divider,
                        onTap = { onDividerTap(item.divider) },
                        onLongPress = { onDividerLongPress(item.divider) },
                        scale = dividerScaleOnShelf(item.divider, bookcaseConfig.objectScale, bayHeightDp),
                        move = dividerMove,
                        modifier = Modifier
                            .dividerSlot(item.trimDp, item.divider.effectiveOverhangDp)
                            .then(if (item.divider.id == movingDividerId) Modifier.alpha(0.3f) else Modifier)
                    )
                    // The space before a divider gives up the add slot's room.
                    is ShelfItem.Space -> Spacer(
                        Modifier.width((item.widthDp - if (index == addSlotAt) addSlotWidth else 0).coerceAtLeast(0).dp)
                    )
                }
            }
            if (addSlotAt == row.items.size) addSlot()
        }
            // Objects standing in front of the books: they take no room, so they are drawn last.
            row.inFront.forEach { front ->
                ShelfDividerView(
                    front.divider,
                    onTap = { onDividerTap(front.divider) },
                    onLongPress = { onDividerLongPress(front.divider) },
                    scale = dividerScaleOnShelf(front.divider, bookcaseConfig.objectScale, bayHeightDp),
                    move = dividerMove,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset(x = front.startDp.dp)
                        .dividerSlot(0, front.divider.effectiveOverhangDp)
                        .then(if (front.divider.id == movingDividerId) Modifier.alpha(0.3f) else Modifier)
                )
            }
        }

        // 2 + 3. Board and name strip. Slide a finger along them to read the name of each book
        // above it; letting go just puts the name away (tap a book to open it).
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(row) {
                    fun at(x: Float) = row.bookAt(x / density - 8f)
                    detectHorizontalDragGestures(
                        onDragStart = { start ->
                            scrub = at(start.x)
                            if (scrub != null) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        },
                        onDragEnd = { scrub = null },
                        onDragCancel = { scrub = null },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val next = at(change.position.x)
                            if (next?.first?.id != scrub?.first?.id) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scrub = next
                        }
                    )
                }
        ) {
            // 2. Shelf board (24 dp styled plank + optional engraved row index plaque)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .clearAndSetSemantics {}
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawShelfPlank(shelfStyle, palette, row.rowIndex, shelfCustomColor)
                }
                if (bookcaseConfig.showRowLabels) {
                    row.rowIndexLabel?.let { plaque ->
                        ShelfRowIndexPlaque(
                            label = plaque,
                            style = shelfStyle,
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 10.dp)
                        )
                    }
                }
            }

            // 3. Label strip (22 dp): each series' plate centered under all its books on this shelf,
            // dividers standing among them included.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .background(shelfStyle.labelStripBackground(palette, shelfCustomColor))
                    .padding(horizontal = 8.dp)
                    .clearAndSetSemantics {},
                contentAlignment = Alignment.CenterStart
            ) {
                row.plates.forEach { plate ->
                    if (plate.label.isNullOrBlank()) return@forEach
                    Box(
                        modifier = Modifier
                            .offset(x = plate.startDp.dp)
                            .width(plate.widthDp.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        ShelfPlateTag(
                            label = plate.label,
                            style = shelfStyle,
                            palette = palette,
                            customColor = shelfCustomColor
                        )
                    }
                }
            }
            scrub?.let { (book, centerDp) -> ShelfNameBubble(book, centerDp, bayHeightDp) }
        }
    }
}

/**
 * The name of the book a finger is over on the strip under a shelf, floating above the shelf
 * at that book. Shown while sliding along the strip.
 */
@Composable
private fun ShelfNameBubble(book: ShelfBook, centerDp: Float, bayHeightDp: Int = 146) {
    val density = LocalDensity.current
    val position = remember(centerDp, bayHeightDp) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val center = anchorBounds.left + with(density) { (8f + centerDp).dp.toPx() }
                val x = (center - popupContentSize.width / 2f).toInt().coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
                // Above the shelf's books.
                val y = anchorBounds.top - with(density) { (bayHeightDp + 6).dp.roundToPx() } - popupContentSize.height
                return IntOffset(x, y.coerceAtLeast(0))
            }
        }
    }
    Popup(popupPositionProvider = position) {
        Column(
            modifier = Modifier
                .widthIn(max = 280.dp)
                .background(PaperColors.CoverPaper, RoundedCornerShape(8.dp))
                .border(1.5.dp, PaperColors.Ink, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = book.title,
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                color = PaperColors.Ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            val detail = listOfNotNull(
                book.metadata?.category?.displayName?.uppercase(),
                book.rangeLabel ?: book.subtitleMeta
            ).joinToString(" · ")
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 11.sp,
                    color = PaperColors.QuietText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** The "+" slot after the last book, opening [AddToLibraryMenu]. */
@Composable
private fun ShelfAddSlot(
    showMenu: Boolean,
    onShowMenu: (Boolean) -> Unit,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onBrowseServer: () -> Unit,
    onNewSeries: () -> Unit
) {
    Box(modifier = Modifier.padding(bottom = 1.dp)) {
        Box(
            modifier = Modifier
                .width(ShelfDomainBuilder.ADD_SLOT_WIDTH_DP.dp)
                .height(112.dp)
                .background(PaperColors.CoverPaper.copy(alpha = 0.6f))
                .border(1.dp, PaperColors.QuietText)
                .clickable(role = Role.Button) { onShowMenu(true) }
                .semantics { contentDescription = "Add books or series" },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = null,
                tint = PaperColors.Ink,
                modifier = Modifier.size(20.dp)
            )
        }
        AddToLibraryMenu(
            expanded = showMenu,
            onDismiss = { onShowMenu(false) },
            onImportFiles = onImportFiles,
            onImportFolder = onImportFolder,
            onBrowseServer = onBrowseServer,
            onNewSeries = onNewSeries
        )
    }
}

/** The "+" menu: add files or a folder from the phone, browse the server, or start a series. */
@Composable
fun AddToLibraryMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onBrowseServer: () -> Unit,
    onNewSeries: () -> Unit
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = PaperColors.CoverPaper
    ) {
        DropdownMenuItem(
            text = { Text("Add Files from Phone", fontFamily = PaperFonts.Literary) },
            onClick = {
                onDismiss()
                onImportFiles()
            }
        )
        DropdownMenuItem(
            text = { Text("Add Folder from Phone", fontFamily = PaperFonts.Literary) },
            onClick = {
                onDismiss()
                onImportFolder()
            }
        )
        DropdownMenuItem(
            text = { Text("Browse Media Server", fontFamily = PaperFonts.Literary) },
            onClick = {
                onDismiss()
                onBrowseServer()
            }
        )
        DropdownMenuItem(
            text = { Text("New Series", fontFamily = PaperFonts.Literary) },
            onClick = {
                onDismiss()
                onNewSeries()
            }
        )
    }
}

enum class PullOutPhase {
    FLYING_OUT,
    PULLED_OUT,
    OPENING,
    RETURNING
}

data class PullOutSession(
    val books: List<ShelfBook>,
    val initialSelectedId: String,
    val measuredBoundsById: Map<String, Rect>,
    /**
     * Set when the series was opened from a cover tile (Covers layout): every book flies out of
     * this cover, already facing front, instead of sliding out of its own spine.
     */
    val coverRect: Rect? = null,
    /**
     * Books that are already displayed cover-face-out on the bookshelf: they lift and glide
     * straight out with their cover facing the user (`turn = 0°`) instead of snapping to spine.
     */
    val faceOutBookIds: Set<String> = emptySet(),
    /** Spin-off series that go with these books (shown in [books] when [showingSpinOffs]). */
    val spinOffCount: Int = 0,
    val showingSpinOffs: Boolean = false
)

@Composable
fun rememberReducedMotionEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val scale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        scale == 0f
    }
}

private fun easeOutCubic(x: Float): Float = 1f - (1f - x) * (1f - x) * (1f - x)

private fun easeInOutCubic(x: Float): Float =
    if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).let { it * it * it } / 2f

private val LANDING_SIDE_PADDING = 24.dp
private val LANDING_VERTICAL_PADDING = 12.dp
private val LANDING_LABEL_HEIGHT = 24.dp

/** Size and arrangement of the pulled-out covers; see [landingGrid]. */
internal data class LandingGrid(
    val columns: Int,
    val bookWidth: Dp,
    val columnGap: Dp,
    val rowGap: Dp,
    val withLabels: Boolean
) {
    val bookHeight: Dp get() = bookWidth * 1.5f
    /** Distance from one row's top to the next one's. */
    val rowPitch: Dp get() = bookHeight + (if (withLabels) LANDING_LABEL_HEIGHT else 0.dp) + rowGap
}

/**
 * Picks the largest cover size (140 dp down to 84 dp) at which all [count] books fit in
 * [width]×[height] when wrapped into rows. A single book gets the large 176 dp cover.
 */
internal fun landingGrid(count: Int, width: Dp, height: Dp): LandingGrid {
    if (count <= 1) return LandingGrid(1, 176.dp, 28.dp, 16.dp, withLabels = false)
    val usableW = width - LANDING_SIDE_PADDING * 2
    val usableH = height - LANDING_VERTICAL_PADDING * 2
    fun gridFor(bookWidth: Dp): LandingGrid {
        val gap = if (bookWidth >= 124.dp) 28.dp else 16.dp
        val fit = ((usableW + gap) / (bookWidth + gap)).toInt().coerceAtLeast(1)
        // Spread short series evenly instead of leaving a lone book on the last row.
        val rowsNeeded = (count + fit - 1) / fit
        val columns = (count + rowsNeeded - 1) / rowsNeeded
        return LandingGrid(columns, bookWidth, gap, 16.dp, withLabels = true)
    }
    var bookWidth = 140.dp
    while (bookWidth >= 84.dp) {
        val grid = gridFor(bookWidth)
        val rows = (count + grid.columns - 1) / grid.columns
        if (grid.rowPitch * rows - grid.rowGap <= usableH) return grid
        bookWidth -= 4.dp
    }
    return gridFor(84.dp)
}

/** One visual section inside the pulled-out series grid (main series + each spin-off/side story). */
internal data class LandingSection(
    val header: String?,
    val books: List<ShelfBook>
)

/**
 * Splits a pulled-out series into labeled sections when it includes spin-offs or side stories;
 * plain series (no spin-offs) stay one unlabeled grid.
 */
internal fun landingSections(books: List<ShelfBook>): List<LandingSection> {
    if (books.size <= 1 || books.none { it.isSpinOff }) {
        return listOf(LandingSection(header = null, books = books))
    }
    val sections = mutableListOf<LandingSection>()
    val mainBooks = books.filter { !it.isSpinOff }
    if (mainBooks.isNotEmpty()) {
        val mainFirst = mainBooks.first()
        val mainTitle = mainFirst.seriesName?.takeIf { it.isNotBlank() } ?: mainFirst.title
        val hasCrossMedia = books.any { it.isManga } && books.any { !it.isManga }
        val mainHeader = if (hasCrossMedia) {
            val cat = mainFirst.metadata?.category?.displayName ?: if (mainFirst.isManga) "Manga" else "Book"
            if (mainBooks.size > 1) "$mainTitle ($cat) · ${mainBooks.size}" else "$mainTitle ($cat)"
        } else {
            "$mainTitle · ${mainBooks.size}"
        }
        sections += LandingSection(header = mainHeader, books = mainBooks)
    }
    val spinOffs = books.filter { it.isSpinOff }
    val byKey = LinkedHashMap<String, MutableList<ShelfBook>>()
    for (b in spinOffs) {
        val key = b.spinOffKey ?: b.spinOffName ?: b.seriesName ?: b.id
        byKey.getOrPut(key) { mutableListOf() }.add(b)
    }
    for ((_, list) in byKey) {
        val first = list.first()
        val rawName = first.spinOffName?.takeIf { it.isNotBlank() }
            ?: first.seriesName?.takeIf { it.isNotBlank() }
            ?: first.title
        val label = if (list.size > 1) "$rawName · ${list.size}" else rawName
        sections += LandingSection(header = label, books = list)
    }
    return sections
}

private val LANDING_SECTION_HEADER_HEIGHT = 24.dp

/** Height share of the overlay used by the landing slots (the slim info sheet sits below). */
private const val LANDING_AREA_FRACTION = 0.78f
/** Space reserved at the bottom for the compact book details bar. */
private val BOTTOM_SHEET_RESERVE = 148.dp
private const val UNFOCUSED_SCALE = 0.9f

/** Where one book is drawn during the flight, in overlay pixels (top-left of the cover's hinge). */
internal class FlightPose(
    val x: Float,
    val y: Float,
    val scale: Float,
    val turn: Float,
    val thicknessPx: Float,
    val shadowAlpha: Float,
    val alpha: Float
)

/**
 * Pose of a flying book at [progress] (0 = in its shelf slot, 1 = landed):
 * - 0 – 0.35: it slides out of the shelf toward the viewer (grows about the spine's center, lifts,
 *   and starts casting a shadow), still showing its spine;
 * - 0.3 – 1: it travels on an arc to its landing slot, turning 90° to present the cover.
 * Without a measured spine the book fades in at its slot; without a slot it waits on the shelf.
 */
private fun flightPose(
    progress: Float,
    spineRect: Rect?,
    slotRect: Rect?,
    bookWpx: Float,
    bookHpx: Float,
    endScale: Float,
    arcPx: Float
): FlightPose? {
    val slide = easeOutCubic((progress / 0.35f).coerceIn(0f, 1f))
    val travel = easeInOutCubic(((progress - 0.3f) / 0.7f).coerceIn(0f, 1f))
    val turnT = easeInOutCubic(((progress - 0.32f) / 0.58f).coerceIn(0f, 1f))
    // Landed pose: cover square-on, shrunk about its center when unfocused.
    val endX = slotRect?.let { it.left + (1f - endScale) * bookWpx / 2f }
    val endY = slotRect?.let { it.top + (1f - endScale) * bookHpx / 2f }

    if (spineRect == null || spineRect.height <= 0f) {
        if (endX == null || endY == null) return null
        return FlightPose(endX, endY, endScale, 0f, bookWpx * 0.16f, 0.28f * travel, travel)
    }

    val startScale = spineRect.height / bookHpx
    val thicknessPx = (spineRect.width / startScale).coerceIn(bookWpx * 0.08f, bookWpx * 0.34f)
    // Pulled-out pose: about 30% larger around the spine's center and lifted clear of the shelf.
    val pulledScale = startScale * (1f + 0.3f * slide)
    val centerX = spineRect.center.x
    val centerY = spineRect.center.y - spineRect.height * 0.22f * slide
    val pulledX = centerX + thicknessPx * pulledScale / 2f
    val pulledY = centerY - bookHpx * pulledScale / 2f
    if (endX == null || endY == null) {
        return FlightPose(pulledX, pulledY, pulledScale, 90f, thicknessPx, 0.2f * slide, 1f)
    }
    return FlightPose(
        x = lerp(pulledX, endX, travel),
        y = lerp(pulledY, endY, travel) - arcPx * 4f * travel * (1f - travel),
        scale = lerp(pulledScale, endScale, travel),
        turn = 90f * (1f - turnT),
        thicknessPx = thicknessPx,
        shadowAlpha = 0.2f * slide + 0.08f * travel,
        alpha = 1f
    )
}

/**
 * Pose of a book leaving a front-facing cover (Covers layout or a face-out shelf book): it lifts
 * off already facing front (`turn = 0°`) and glides straight to its landing slot, growing or
 * shrinking to the slot's size on a gentle arc.
 */
internal fun coverFlightPose(
    progress: Float,
    coverRect: Rect,
    slotRect: Rect?,
    bookWpx: Float,
    bookHpx: Float,
    endScale: Float,
    arcPx: Float
): FlightPose? {
    if (coverRect.width <= 0f || coverRect.height <= 0f) return null
    val startScale = coverRect.width / bookWpx
    if (slotRect == null) {
        val lift = easeOutCubic((progress / 0.35f).coerceIn(0f, 1f))
        return FlightPose(
            x = coverRect.left,
            y = coverRect.top - coverRect.height * 0.14f * lift,
            scale = startScale * (1f + 0.08f * lift),
            turn = 0f,
            thicknessPx = bookWpx * 0.16f,
            shadowAlpha = 0.2f * lift,
            alpha = 1f
        )
    }
    val t = easeInOutCubic(progress)
    val endX = slotRect.left + (1f - endScale) * bookWpx / 2f
    val endY = slotRect.top + (1f - endScale) * bookHpx / 2f
    return FlightPose(
        x = lerp(coverRect.left, endX, t),
        y = lerp(coverRect.top, endY, t) - arcPx * 4f * t * (1f - t),
        scale = lerp(startScale, endScale, t),
        turn = 0f,
        thicknessPx = bookWpx * 0.16f,
        shadowAlpha = 0.28f * minOf(1f, progress * 3f),
        alpha = 1f
    )
}

/** A pulled-out book: [Book3D] with a soft contact shadow, the spine art and the shelf cover. */
@Composable
private fun ShelfBook3D(
    book: ShelfBook,
    coverRepository: CoverRepository,
    width: Dp,
    height: Dp,
    turnDegrees: Float,
    thickness: Dp,
    shadowAlpha: Float,
    highlighted: Boolean,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.size(width = width, height = height)) {
        // The shadow follows the cover's projected width as it turns.
        val cosTurn = kotlin.math.cos(Math.toRadians(turnDegrees.toDouble())).toFloat().coerceAtLeast(0f)
        if (shadowAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .offset(x = 5.dp, y = 7.dp)
                    .size(width = width, height = height)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        scaleX = cosTurn
                    }
                    .background(PaperColors.Shadow.copy(alpha = shadowAlpha))
            )
        }
        Book3D(
            turnDegrees = turnDegrees,
            coverWidth = width,
            coverHeight = height,
            thickness = thickness,
            spine = {
                SpineFace(book = book, coverRepository = coverRepository, modifier = Modifier.fillMaxSize())
            },
            front = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (highlighted) Modifier.border(2.dp, PaperColors.AccentTeal) else Modifier)
                ) {
                    PaperBookCover(
                        title = book.title,
                        author = book.author,
                        isManga = book.isManga,
                        coverSource = book.coverSource,
                        coverRepository = coverRepository,
                        style = book.style,
                        rangeLabel = book.rangeLabel,
                        shelfEink = true,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        )
    }
}

/** Per-book flight timing: books in a series leave the shelf one after another. */
private const val FLIGHT_MS = 1150
private const val FLIGHT_STAGGER_MS = 70
private const val MAX_STAGGERED_BOOKS = 6

// Opening timeline; stages overlap (see startOpen).
private const val GLIDE_MS = 480
private const val SWING_MS = 780
private const val ZOOM_MS = 560
private const val SPREAD_REST_MS = 180L
/** The zoomed contents page fades into the Contents screen. */
private const val CONTENTS_FADE_MS = 200
/** Chapter cards dealt into the Contents list. */
private const val ROLL_MS = 440
private const val UNROLL_MS = 1100
/** Emphasized decelerate-in/out: a quick, soft start and a long settle. */
private val OpeningEasing = CubicBezierEasing(0.3f, 0f, 0.1f, 1f)
/** Symmetric ease for the zoom/unroll, so it neither lurches nor drags at the end. */
private val ZoomEasing = CubicBezierEasing(0.55f, 0f, 0.25f, 1f)

/**
 * Pull-out and 3D book-opening overlay implementing the state machine in 05-ui-and-interactions.md §3:
 * `shelf -> flying -> pulledOut -> opening -> reader` and `pulledOut -> returning -> shelf`.
 *
 * Each book is a rigid 3D object ([Book3D]): it slides up out of its shelf slot spine-first, then
 * flies to its landing slot while turning 90° to present the cover. Opening glides the chosen book
 * to center, swings the cover open on its hinge over the page block ([OpeningBook3D]), and zooms
 * into the title page before navigating.
 */
@Composable
fun PullOutAndOpeningOverlay(
    session: PullOutSession,
    coverRepository: CoverRepository,
    downloadStates: Map<String, DownloadState>,
    followedSeries: Set<String>,
    onCloseFinished: () -> Unit,
    /**
     * Works out where a book leads and the page to reveal while opening it, for a screen of the
     * given pixel size; [toContents] keeps a series' chapter list instead of resuming it.
     */
    prepareOpening: suspend (book: ShelfBook, toContents: Boolean, screen: IntSize) -> OpeningPlan,
    onNavigateToTarget: (ShelfBook, OpeningPlan) -> Unit,
    /** An opening into the reader has begun; it ends on the reader's full screen. */
    onReaderOpeningStarted: () -> Unit = {},
    onDownloadBook: (ShelfBook) -> Unit,
    onRemoveDownload: (ShelfBook) -> Unit,
    onDeleteSeriesLocalCopies: (remoteSeriesId: String, title: String) -> Unit = { _, _ -> },
    downloadedSeriesCounts: Map<String, Int> = emptyMap(),
    onRenameBook: (ShelfBook) -> Unit,
    onMoveToSeries: (ShelfBook) -> Unit = {},
    onEditSeries: (String) -> Unit,
    onDeleteLocalBook: (ShelfBook) -> Unit,
    onFlagBook: (ShelfBook) -> Unit = {},
    /** Show (true) or hide the series' spin-offs: called before the books go back to swap them. */
    onToggleSpinOffs: (Boolean) -> Unit = {},
    onEditTags: (ShelfBook) -> Unit = {},
    onToggleFollowSeries: (String, Boolean) -> Unit,
    onDownloadAllSeries: (String) -> Unit,
    serverReachable: Boolean = true,
    liveBooksById: Map<String, ShelfBook> = emptyMap(),
    onUnavailableAttempt: (ShelfBook, OpenTarget.Unavailable) -> Unit = { _, _ -> }
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var phase by remember(session) {
        mutableStateOf(if (reducedMotion) PullOutPhase.PULLED_OUT else PullOutPhase.FLYING_OUT)
    }
    var selectedBookId by remember(session) { mutableStateOf(session.initialSelectedId) }
    val selectedBookBase = session.books.firstOrNull { it.id == selectedBookId } ?: session.books.first()
    val selectedBook = liveBooksById[selectedBookBase.id] ?: selectedBookBase

    val totalFlightMs = FLIGHT_MS + FLIGHT_STAGGER_MS * (session.books.size - 1).coerceIn(0, MAX_STAGGERED_BOOKS)
    // Pull-out flight progress (0 = on shelf, 1 = landed), shared by all books with per-book stagger.
    val flightProgress = remember(session) { Animatable(if (reducedMotion) 1f else 0f) }
    // Landing slots in root coordinates, measured before the flight starts.
    val slotRects = remember(session) { mutableStateMapOf<String, Rect>() }
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }

    // Book opening animation channels (~1.85s total per 05 §3)
    val openingStageAlpha = remember(session) { Animatable(0f) }
    val openingGlide = remember(session) { Animatable(0f) }
    val openingCoverAngle = remember(session) { Animatable(0f) } // 0 -> -168 deg
    val openingZoomScale = remember(session) { Animatable(1f) }
    val openingPaperFade = remember(session) { Animatable(0f) }
    var openingFromRect by remember(session) { mutableStateOf<Rect?>(null) }
    // Page-reveal opening: zoom from the open book to the full screen (0 -> 1).
    val openingZoom = remember(session) { Animatable(0f) }
    // Long-strip opening: the cover rolls up into a rod (0 -> 1), which then unrolls the strip
    // down the screen (0 -> 1), and the margins beside a centred strip fade in (0 -> 1).
    val openingRoll = remember(session) { Animatable(0f) }
    // A comic series' cover handed to the Contents screen, which deals its chapters itself.
    var dealArrival by remember(session) { mutableStateOf<ContentsArrival?>(null) }
    val openingUnroll = remember(session) { Animatable(0f) }
    val openingMargins = remember(session) { Animatable(0f) }
    var openingPlan by remember(session) { mutableStateOf<OpeningPlan?>(null) }
    val windowSize = LocalWindowInfo.current.containerSize
    // Plans (and the background caching they start) are prepared as soon as a book is the
    // focused one, so tapping it starts the animation on the very next frame.
    val preparedPlans = remember(session) { mutableMapOf<Pair<String, OpenTarget>, Deferred<OpeningPlan>>() }
    fun planFor(book: ShelfBook, toContents: Boolean): Deferred<OpeningPlan> {
        // A failed plan must not fail the overlay's scope: fall back to the plain opening.
        fun prepare() = scope.async {
            try {
                prepareOpening(book, toContents, windowSize)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                OpeningPlan(book.openTarget, null, null)
            }
        }
        if (toContents) return prepare()
        return preparedPlans.getOrPut(book.id to book.openTarget) { prepare() }
    }
    LaunchedEffect(session, selectedBookId, phase == PullOutPhase.PULLED_OUT) {
        if (phase != PullOutPhase.PULLED_OUT) return@LaunchedEffect
        val book = session.books.firstOrNull { it.id == selectedBookId } ?: return@LaunchedEffect
        val live = liveBooksById[book.id] ?: book
        if (live.openTarget !is OpenTarget.Unavailable) planFor(live, toContents = false)
    }

    // Guard against duplicate navigation
    var didNavigate by remember(session) { mutableStateOf(false) }
    // Set once the next screen has been asked for: from then on, Back is that screen's.
    var handedOver by remember(session) { mutableStateOf(false) }
    fun handOver(book: ShelfBook, plan: OpeningPlan) {
        handedOver = true
        onNavigateToTarget(book, plan)
    }

    LaunchedEffect(session) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (!reducedMotion) {
            withTimeoutOrNull(400) {
                snapshotFlow { slotRects.size >= session.books.size }.first { it }
            }
            flightProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = totalFlightMs, easing = LinearEasing)
            )
            phase = PullOutPhase.PULLED_OUT
        }
    }

    fun startReturn() {
        if (phase == PullOutPhase.OPENING || phase == PullOutPhase.RETURNING) return
        if (reducedMotion) {
            onCloseFinished()
            return
        }
        phase = PullOutPhase.RETURNING
        scope.launch {
            flightProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = (totalFlightMs * 0.8f).roundToInt(), easing = LinearEasing)
            )
            onCloseFinished()
        }
    }

    fun startOpen(book: ShelfBook, zoomToFill: Float, toContents: Boolean = false) {
        if (phase != PullOutPhase.PULLED_OUT || didNavigate) return
        val liveBook = liveBooksById[book.id] ?: book
        selectedBookId = liveBook.id
        val target = liveBook.openTarget
        if (target is OpenTarget.Unavailable) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onUnavailableAttempt(liveBook, target)
            return
        }

        didNavigate = true
        val planning = planFor(liveBook, toContents)
        if (reducedMotion) {
            scope.launch {
                val plan = planning.await()
                openingPaperFade.animateTo(1f, tween(120))
                handOver(liveBook, plan)
            }
            return
        }

        openingFromRect = slotRects[liveBook.id]
        phase = PullOutPhase.OPENING
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        scope.launch {
            launch { openingStageAlpha.animateTo(1f, tween(320, easing = LinearOutSlowInEasing)) }
            val plan = planning.await()
            openingPlan = plan
            val series = plan.target as? OpenTarget.MangaContents
            if (plan.contentsDeal != null && series != null) {
                // Comic series to its chapter list: the list opens now, takes the cover from where
                // it sits and deals the chapters into its own rows, so it ends on itself.
                val from = openingFromRect ?: Rect(
                    offset = Offset(windowSize.width * 0.5f - 90f, windowSize.height * 0.4f - 135f),
                    size = Size(180f, 270f)
                )
                val arrival = ContentsArrival(
                    seriesKey = series.seriesKey,
                    thumbs = plan.dealThumbs,
                    from = from,
                    front = {
                        PaperBookCover(
                            title = liveBook.title,
                            author = liveBook.author,
                            isManga = liveBook.isManga,
                            coverSource = liveBook.coverSource,
                            coverRepository = coverRepository,
                            style = liveBook.style,
                            rangeLabel = liveBook.rangeLabel,
                            shelfEink = true,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                )
                dealArrival = arrival
                ContentsArrivals.offer(arrival)
                handOver(liveBook, plan)
                return@launch
            }
            // A comic series going to its chapter list opens on its printed contents page.
            val page = plan.page ?: plan.contentsPage
            if (plan.page != null) onReaderOpeningStarted()
            // How long the whole opening runs, from the stages below.
            val totalMs: Long = when {
                page == null -> GLIDE_MS * 3L / 4 + SWING_MS + ZOOM_MS
                page.layout == SnapshotLayout.STRIP ->
                    GLIDE_MS * 2L / 3 + ROLL_MS + UNROLL_MS + (if (page.stripWidthFraction < 0.999f) 180 else 0)
                else -> GLIDE_MS * 3L / 4 +
                    (if (page.layout == SnapshotLayout.SPREAD) SWING_MS + SPREAD_REST_MS + ZOOM_MS else maxOf(SWING_MS.toLong(), SWING_MS * 7L / 10 + ZOOM_MS)) +
                    (if (plan.page == null) CONTENTS_FADE_MS else 0)
            }
            // The next screen is opened while the last stage eases to a stop: it builds unseen
            // beneath, then fades in as the motion lands, instead of freezing the final frame
            // while it builds and then popping in.
            val navigates = plan.target !is OpenTarget.DownloadThenOpen && plan.target !is OpenTarget.Unavailable
            val handover = if (navigates) {
                launch {
                    delay((totalMs - OpeningHandover.NAV_LEAD_MS).coerceAtLeast(0L))
                    handOver(liveBook, plan)
                }
            } else null
            // Each stage starts while the one before is still easing out, so the book moves in
            // one continuous gesture instead of stopping between steps.
            when {
                page == null -> {
                    // Chapter list: the cover opens on a title page that zooms into paper.
                    launch { openingGlide.animateTo(1f, tween(GLIDE_MS, easing = OpeningEasing)) }
                    delay(GLIDE_MS * 3L / 4)
                    openingCoverAngle.animateTo(168f, tween(SWING_MS, easing = OpeningEasing))
                    launch { openingZoomScale.animateTo(zoomToFill, tween(ZOOM_MS, easing = ZoomEasing)) }
                    delay(ZOOM_MS / 2L)
                    openingPaperFade.animateTo(1f, tween(ZOOM_MS / 2))
                }
                page.layout == SnapshotLayout.STRIP -> {
                    // Long strip: the cover rolls up at the top of the screen, then unrolls the strip.
                    launch { openingGlide.animateTo(1f, tween(GLIDE_MS, easing = OpeningEasing)) }
                    delay(GLIDE_MS * 2L / 3)
                    openingRoll.animateTo(1f, tween(ROLL_MS, easing = OpeningEasing))
                    openingUnroll.animateTo(1f, tween(UNROLL_MS, easing = ZoomEasing))
                    if (page.stripWidthFraction < 0.999f) openingMargins.animateTo(1f, tween(180))
                }
                else -> {
                    // Pages: the cover swings open on its hinge (flat for a spread), then the
                    // page zooms until it fills the screen exactly as the reader shows it.
                    launch { openingGlide.animateTo(1f, tween(GLIDE_MS, easing = OpeningEasing)) }
                    delay(GLIDE_MS * 3L / 4)
                    val swing = launch {
                        openingCoverAngle.animateTo(
                            targetValue = if (page.layout == SnapshotLayout.SPREAD) 180f else 168f,
                            animationSpec = tween(SWING_MS, easing = OpeningEasing)
                        )
                    }
                    if (page.layout == SnapshotLayout.SPREAD) {
                        // A spread lands flat and the open book rests a beat, both pages in view,
                        // before it zooms onto the screen.
                        swing.join()
                        delay(SPREAD_REST_MS)
                        openingZoom.animateTo(1f, tween(ZOOM_MS, easing = ZoomEasing))
                    } else {
                        // The zoom starts as the cover settles.
                        delay(SWING_MS * 7L / 10)
                        openingZoom.animateTo(1f, tween(ZOOM_MS, easing = ZoomEasing))
                        swing.join()
                    }
                    // The contents page, now filling the screen, gives way to the real list.
                    if (plan.page == null) openingPaperFade.animateTo(1f, tween(CONTENTS_FADE_MS))
                }
            }
            if (handover != null) handover.join() else handOver(liveBook, plan)
        }
    }

    // Back puts pulled-out books away instead of closing the app. While they fly (out, back, or a
    // book opening) it waits, until the opening hands over to its screen, whose Back it is then.
    BackHandler(enabled = !handedOver) { if (phase == PullOutPhase.PULLED_OUT) startReturn() }

    val stageColor = PaperColors.OpeningStage
    val scrimColor = PaperColors.Shadow
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { overlayOrigin = it.positionInRoot() }
            .drawBehind {
                // Read while drawing: the scrim animates without recomposing the overlay.
                when {
                    phase == PullOutPhase.OPENING ->
                        drawRect(stageColor.copy(alpha = lerp(0.72f, 1f, openingStageAlpha.value)))
                    else -> drawRect(scrimColor.copy(alpha = 0.55f * flightProgress.value))
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                if (phase == PullOutPhase.PULLED_OUT) startReturn()
            }
    ) {
        val stageWidthPx = constraints.maxWidth.toFloat()
        val stageHeightPx = constraints.maxHeight.toFloat()
        // Where the books land and the details sit, in overlay pixels: the whole stage.
        val area = Rect(0f, 0f, stageWidthPx, stageHeightPx)
        val areaWidth = with(density) { area.width.toDp() }
        val areaHeight = with(density) { area.height.toDp() }
        val areaOffset = IntOffset(area.left.roundToInt(), area.top.roundToInt())
        // Give the pulled-out books as much vertical room as possible above the slim bottom bar.
        val landingHeight = (areaHeight - BOTTOM_SHEET_RESERVE).coerceAtLeast(areaHeight * LANDING_AREA_FRACTION)
        val openWidth = minOf(areaWidth * 0.62f, 240.dp)
        val openHeight = openWidth * 1.5f
        val openWpx = with(density) { openWidth.toPx() }
        val openHpx = with(density) { openHeight.toPx() }
        val zoomToFill = maxOf(stageWidthPx / openWpx, stageHeightPx / openHpx) * 1.08f

        val openingPage = openingPlan?.let { it.page ?: it.contentsPage }
        if (phase == PullOutPhase.OPENING && openingPage != null) {
            // The screen in overlay pixels: where the revealed page ends up.
            val screen = Rect(
                offset = -overlayOrigin,
                size = Size(windowSize.width.toFloat(), windowSize.height.toFloat())
            )
            val front: @Composable () -> Unit = {
                PaperBookCover(
                    title = selectedBook.title,
                    author = selectedBook.author,
                    isManga = selectedBook.isManga,
                    coverSource = selectedBook.coverSource,
                    coverRepository = coverRepository,
                    style = selectedBook.style,
                    rangeLabel = selectedBook.rangeLabel,
                    shelfEink = true,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (openingPage.layout == SnapshotLayout.STRIP) {
                StripUnrollOpening(
                    page = openingPage,
                    screen = screen,
                    from = openingFromRect?.translate(-overlayOrigin),
                    coverRect = Rect(
                        offset = Offset(area.center.x - openWpx / 2f, area.top + area.height * 0.44f - openHpx / 2f),
                        size = Size(openWpx, openHpx)
                    ),
                    glide = { openingGlide.value },
                    roll = { openingRoll.value },
                    unroll = { openingUnroll.value },
                    margins = { openingMargins.value },
                    front = front
                )
            } else {
                PageRevealOpening(
                    page = openingPage,
                    screen = screen,
                    area = screen,
                    from = openingFromRect?.translate(-overlayOrigin),
                    maxOpenWidth = with(density) { (if (openingPage.layout == SnapshotLayout.SPREAD) 760.dp else 260.dp).toPx() },
                    glide = { openingGlide.value },
                    openDegrees = { openingCoverAngle.value },
                    zoom = { openingZoom.value },
                    front = front
                )
            }
        } else if (phase == PullOutPhase.OPENING && openingPlan?.contentsDeal != null) {
            // The cover stays put until the Contents screen, opening over the shelf, draws it.
            val arrival = dealArrival
            val from = arrival?.from?.translate(-overlayOrigin)
            if (arrival != null && from != null && !arrival.started) {
                Box(
                    Modifier
                        .offset { IntOffset(from.left.roundToInt(), from.top.roundToInt()) }
                        .size(with(density) { from.width.toDp() }, with(density) { from.height.toDp() })
                ) { arrival.front() }
            }
        } else if (phase == PullOutPhase.OPENING) {
            // Glide from the landed slot to center, then zoom about the page's center.
            val centerTarget = Rect(
                offset = Offset(area.center.x - openWpx / 2f, area.top + area.height * 0.44f - openHpx / 2f),
                size = Size(openWpx, openHpx)
            )
            val from = openingFromRect?.translate(-overlayOrigin) ?: centerTarget
            OpeningBook3D(
                openDegrees = { openingCoverAngle.value },
                hingeOnRight = selectedBook.readsRightToLeft,
                page = { TitlePage(title = selectedBook.title, author = selectedBook.author, modifier = Modifier.fillMaxSize()) },
                modifier = Modifier
                    .size(openWidth, openHeight)
                    .graphicsLayer {
                        val g = openingGlide.value
                        val rect = Rect(
                            left = lerp(from.left, centerTarget.left, g),
                            top = lerp(from.top, centerTarget.top, g),
                            right = lerp(from.right, centerTarget.right, g),
                            bottom = lerp(from.bottom, centerTarget.bottom, g)
                        )
                        val zoom = openingZoomScale.value
                        val zoomedWidth = rect.width * zoom
                        val zoomedHeight = rect.height * zoom
                        transformOrigin = TransformOrigin(0f, 0f)
                        translationX = rect.center.x - zoomedWidth / 2f
                        translationY = rect.center.y - zoomedHeight / 2f
                        scaleX = zoomedWidth / openWpx
                        scaleY = zoomedHeight / openHpx
                    }
            ) {
                PaperBookCover(
                    title = selectedBook.title,
                    author = selectedBook.author,
                    isManga = selectedBook.isManga,
                    coverSource = selectedBook.coverSource,
                    coverRepository = coverRepository,
                    style = selectedBook.style,
                    rangeLabel = selectedBook.rangeLabel,
                    shelfEink = true,
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            // Landing slots: 1 (standalone) or N (prose series) covers. A series wraps onto as many
            // centered rows as it needs, with covers sized so the whole series fits on screen when
            // possible (scrolling vertically otherwise). Slots hold the books once they've landed;
            // in flight the books are drawn on a full-screen layer above, so a scroll container
            // can never clip a book that starts on a lower shelf.
            val grid = landingGrid(session.books.size, areaWidth, landingHeight)
            val sections = remember(session) { landingSections(session.books) }
            val landed = phase == PullOutPhase.PULLED_OUT
            BoxWithConstraints(
                modifier = Modifier
                    .offset { areaOffset }
                    .size(areaWidth, landingHeight)
            ) {
                // Start scrolled so the tapped book's row is in view before it is measured and flown to.
                val scrollState = rememberScrollState(
                    initial = remember(session, grid, sections) {
                        var yDp = 0.dp
                        var found = false
                        for (sec in sections) {
                            if (sec.header != null) yDp += LANDING_SECTION_HEADER_HEIGHT + 8.dp
                            val idxInSec = sec.books.indexOfFirst { it.id == session.initialSelectedId }
                            if (idxInSec >= 0) {
                                yDp += grid.rowPitch * (idxInSec / grid.columns)
                                found = true
                                break
                            }
                            val secRows = (sec.books.size + grid.columns - 1) / grid.columns
                            yDp += grid.rowPitch * secRows + 8.dp
                        }
                        if (found) with(density) { yDp.toPx() }.roundToInt() else 0
                    }
                )
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(scrollState)
                            .padding(horizontal = LANDING_SIDE_PADDING, vertical = LANDING_VERTICAL_PADDING),
                        verticalArrangement = Arrangement.spacedBy(grid.rowGap)
                    ) {
                        sections.forEachIndexed { secIdx, section ->
                            if (section.header != null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = if (secIdx > 0) 6.dp else 0.dp)
                                        .height(LANDING_SECTION_HEADER_HEIGHT),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = section.header.uppercase(),
                                        fontFamily = PaperFonts.UiSans,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 10.sp,
                                        letterSpacing = 1.6.sp,
                                        color = PaperPalettes.Light.coverPaper.copy(alpha = 0.8f * flightProgress.value),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(1.dp)
                                            .background(PaperPalettes.Light.coverPaper.copy(alpha = 0.25f * flightProgress.value))
                                    )
                                }
                            }
                            val rows = section.books.chunked(grid.columns)
                            rows.forEach { rowBooks ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(grid.columnGap, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    rowBooks.forEach { book ->
                                        val isFocused = book.id == selectedBook.id
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null
                                                ) {
                                                    if (isFocused) {
                                                        startOpen(book, zoomToFill)
                                                    } else {
                                                        selectedBookId = book.id
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                }
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(width = grid.bookWidth, height = grid.bookHeight)
                                                    // Kept current while scrolling so returning/opening start from where the book is.
                                                    // Unclipped: a slot scrolled out of view keeps its real place
                                                    // (clipped bounds collapse to the top-left corner).
                                                    .onGloballyPositioned { coords ->
                                                        slotRects[book.id] = Rect(coords.positionInRoot(), coords.size.toSize())
                                                    }
                                            ) {
                                                if (landed) {
                                                    val focusScale by animateFloatAsState(
                                                        targetValue = if (isFocused) 1f else UNFOCUSED_SCALE,
                                                        animationSpec = tween(220),
                                                        label = "focus_scale"
                                                    )
                                                    ShelfBook3D(
                                                        book = book,
                                                        coverRepository = coverRepository,
                                                        width = grid.bookWidth,
                                                        height = grid.bookHeight,
                                                        turnDegrees = 0f,
                                                        thickness = grid.bookWidth * 0.16f,
                                                        shadowAlpha = 0.28f,
                                                        highlighted = isFocused,
                                                        modifier = Modifier.graphicsLayer {
                                                            scaleX = focusScale
                                                            scaleY = focusScale
                                                        }
                                                    )
                                                }
                                            }
                                            if (session.books.size > 1) {
                                                Spacer(Modifier.height(6.dp))
                                                Text(
                                                    text = book.title,
                                                    fontFamily = PaperFonts.Literary,
                                                    fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Normal,
                                                    fontSize = 11.sp,
                                                    // Always light on the dark scrim.
                                                    color = PaperPalettes.Light.coverPaper
                                                        .copy(alpha = (if (isFocused) 1f else 0.78f) * flightProgress.value),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    textAlign = TextAlign.Center,
                                                    modifier = Modifier.width(grid.bookWidth)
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

            // Flight layer: each book slides out of its shelf slot toward the viewer, then travels
            // to its landing slot while turning to show its cover (and the reverse on return).
            if (!landed) {
                val bookWpx = with(density) { grid.bookWidth.toPx() }
                val bookHpx = with(density) { grid.bookHeight.toPx() }
                val arcPx = with(density) { 56.dp.toPx() }
                // The visible part of the landing list, in overlay pixels.
                val bandTop = area.top
                val bandBottom = area.top + with(density) { landingHeight.toPx() }
                session.books.forEachIndexed { index, book ->
                    val elapsedMs = flightProgress.value * totalFlightMs -
                        FLIGHT_STAGGER_MS * index.coerceAtMost(MAX_STAGGERED_BOOKS)
                    val bookProgress = (elapsedMs / FLIGHT_MS).coerceIn(0f, 1f)
                    val measuredRect = session.measuredBoundsById[book.id]?.translate(-overlayOrigin)
                    val slotRect = slotRects[book.id]?.translate(-overlayOrigin)
                    val endScale = if (book.id == selectedBook.id) 1f else UNFOCUSED_SCALE
                    val pose = when {
                        session.coverRect != null -> coverFlightPose(
                            progress = bookProgress,
                            coverRect = session.coverRect.translate(-overlayOrigin),
                            slotRect = slotRect,
                            bookWpx = bookWpx,
                            bookHpx = bookHpx,
                            endScale = endScale,
                            arcPx = arcPx
                        )
                        book.id in session.faceOutBookIds && measuredRect != null && measuredRect.width > 0f -> coverFlightPose(
                            progress = bookProgress,
                            coverRect = measuredRect,
                            slotRect = slotRect,
                            bookWpx = bookWpx,
                            bookHpx = bookHpx,
                            endScale = endScale,
                            arcPx = arcPx
                        )
                        else -> flightPose(
                            progress = bookProgress,
                            spineRect = measuredRect,
                            slotRect = slotRect,
                            bookWpx = bookWpx,
                            bookHpx = bookHpx,
                            endScale = endScale,
                            arcPx = arcPx
                        )
                    } ?: return@forEachIndexed
                    // A book whose place is scrolled out of view still flies toward it, fading as it
                    // slides past the list's edge rather than vanishing.
                    val slot = slotRects[book.id]?.translate(-overlayOrigin)
                    val slotOutOfView = slot != null && (slot.top < bandTop - 1f || slot.bottom > bandBottom + 1f)
                    val edgeAlpha = if (slotOutOfView) {
                        val h = bookHpx * pose.scale
                        val visible = (minOf(pose.y + h, bandBottom) - maxOf(pose.y, bandTop)).coerceAtLeast(0f) / h.coerceAtLeast(1f)
                        val travel = ((elapsedMs / FLIGHT_MS - 0.3f) / 0.7f).coerceIn(0f, 1f)
                        lerp(1f, visible, travel)
                    } else 1f
                    ShelfBook3D(
                        book = book,
                        coverRepository = coverRepository,
                        width = grid.bookWidth,
                        height = grid.bookHeight,
                        turnDegrees = pose.turn,
                        thickness = with(density) { pose.thicknessPx.toDp() },
                        shadowAlpha = pose.shadowAlpha,
                        highlighted = false,
                        modifier = Modifier.graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 0f)
                            translationX = pose.x
                            translationY = pose.y
                            scaleX = pose.scale
                            scaleY = pose.scale
                            alpha = pose.alpha * edgeAlpha
                        }
                    )
                }
            }
        }

        // Compact bottom info bar appears ONLY after landing (PulledOut phase), leaving maximum
        // vertical room above for browsing series of any size.
        if (phase == PullOutPhase.PULLED_OUT) {
            val dlState = selectedBook.serverItemId?.let { downloadStates[it] } ?: DownloadState.Idle
            val isFollowed = selectedBook.remoteSeriesId?.let { it in followedSeries } == true
            val target = selectedBook.openTarget
            var showMoreMenu by remember(selectedBook.id) { mutableStateOf(false) }

            val hasMoreActions = selectedBook.metadata != null ||
                (selectedBook.localChapterId != null && !selectedBook.isRemoteServerDownload) ||
                selectedBook.serverItemId != null ||
                selectedBook.remoteSeriesId != null

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset { IntOffset(area.left.roundToInt(), (area.bottom - stageHeightPx).roundToInt()) }
                    .width(areaWidth)
                    .background(PaperColors.CoverPaper)
                    .border(1.5.dp, PaperColors.Ink)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { /* Consume tap inside sheet */ }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Row 1: Title + single compact metadata/status line + Close.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = selectedBook.title,
                            fontFamily = PaperFonts.Literary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp,
                            color = PaperColors.Ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val progress = selectedBook.progress
                        val (statusText, statusColor) = when {
                            dlState is DownloadState.Downloading ->
                                "Downloading… ${dlState.percent}%" to PaperColors.AccentTeal
                            dlState is DownloadState.Failed ->
                                dlState.message to PaperColors.Rust
                            target is OpenTarget.Unavailable ->
                                (if (target.isNotConnected) "Offline · Not downloaded" else target.reason) to PaperColors.Rust
                            selectedBook.isFlagged -> {
                                val msg = when {
                                    selectedBook.flaggedChapterCount > 0 ->
                                        "⚑ ${selectedBook.flaggedChapterCount} flagged"
                                    !selectedBook.flagReason.isNullOrBlank() ->
                                        "⚑ ${selectedBook.flagReason}"
                                    else -> "⚑ Flagged"
                                }
                                msg to PaperColors.Rust
                            }
                            else -> {
                                val parts = buildList {
                                    if (session.books.size == 1 && !selectedBook.author.isNullOrBlank()) {
                                        add(selectedBook.author)
                                    }
                                    if (selectedBook.seriesIndex != null && selectedBook.seriesTotal != null) {
                                        add("Book ${selectedBook.seriesIndex} of ${selectedBook.seriesTotal}")
                                    } else {
                                        selectedBook.subtitleMeta?.let { add(it) }
                                    }
                                    if (progress != null) add("${(progress * 100f).roundToInt()}%")
                                    if (selectedBook.isServerOnly) add("Server only")
                                }
                                parts.joinToString(" · ") to PaperColors.QuietText
                            }
                        }
                        if (statusText.isNotEmpty()) {
                            Text(
                                text = statusText,
                                fontFamily = PaperFonts.UiSans,
                                fontSize = 12.sp,
                                color = statusColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(
                        onClick = { startReturn() },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close details",
                            tint = PaperColors.Ink,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Thin progress line when partially/fully read (zero extra clutter when unread).
                val progress = selectedBook.progress
                if (progress != null && progress > 0f) {
                    PaperThinProgressLine(
                        progress = progress,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Row 2: One clean action row (Primary + optional Download/Remove + compact More menu).
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val primaryLabel = when (target) {
                        is OpenTarget.MangaContents -> "Contents"
                        is OpenTarget.StreamPages, is OpenTarget.StreamEpub -> "Read Online"
                        is OpenTarget.DownloadThenOpen -> "Download & Read"
                        is OpenTarget.LocalChapter -> "Open"
                        is OpenTarget.Unavailable -> if (target.isNotConnected) "Read" else "Unavailable"
                    }
                    Button(
                        onClick = { startOpen(selectedBook, zoomToFill, toContents = target is OpenTarget.MangaContents) },
                        enabled = target !is OpenTarget.Unavailable || target.isNotConnected,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PaperColors.Ink,
                            contentColor = PaperColors.CoverPaper
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 44.dp)
                    ) {
                        Text(primaryLabel, fontFamily = PaperFonts.Literary, color = PaperColors.CoverPaper)
                    }

                    if (selectedBook.isServerOnly && selectedBook.serverItemId != null && selectedBook.isLocallySupported) {
                        val canDownload = serverReachable && dlState !is DownloadState.Downloading
                        OutlinedButton(
                            onClick = { onDownloadBook(selectedBook) },
                            enabled = canDownload,
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                        ) {
                            Text(
                                "Download",
                                fontFamily = PaperFonts.Literary,
                                color = if (canDownload) PaperColors.Ink else PaperColors.QuietText
                            )
                        }
                    } else if (selectedBook.isRemoteServerDownload && selectedBook.localChapterId != null) {
                        OutlinedButton(
                            onClick = { onRemoveDownload(selectedBook) },
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                        ) {
                            Text("Delete Copy", fontFamily = PaperFonts.Literary, color = PaperColors.Rust)
                        }
                    } else if (selectedBook.remoteSeriesId != null && selectedBook.isManga) {
                        OutlinedButton(
                            onClick = { onDownloadAllSeries(selectedBook.remoteSeriesId) },
                            enabled = serverReachable,
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                        ) {
                            Text(
                                "Download All",
                                fontFamily = PaperFonts.Literary,
                                color = if (serverReachable) PaperColors.Ink else PaperColors.QuietText
                            )
                        }
                    }

                    if (hasMoreActions) {
                        Box {
                            IconButton(
                                onClick = { showMoreMenu = true },
                                modifier = Modifier
                                    .size(44.dp)
                                    .border(1.dp, PaperColors.Ink.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "More options",
                                    tint = PaperColors.Ink
                                )
                            }
                            DropdownMenu(
                                expanded = showMoreMenu,
                                onDismissRequest = { showMoreMenu = false },
                                containerColor = PaperColors.CoverPaper
                            ) {
                                selectedBook.metadata?.let { meta ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                "Tags & Genres · ${meta.category.displayName}",
                                                fontFamily = PaperFonts.UiSans,
                                                color = PaperColors.Ink
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(Icons.AutoMirrored.Outlined.Label, contentDescription = null, tint = PaperColors.Ink)
                                        },
                                        onClick = {
                                            showMoreMenu = false
                                            onEditTags(selectedBook)
                                        }
                                    )
                                }
                                val remoteSeriesId = selectedBook.remoteSeriesId
                                if (remoteSeriesId != null) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (isFollowed) "Stop Following" else "Follow Series",
                                                fontFamily = PaperFonts.UiSans,
                                                color = PaperColors.Ink
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                if (isFollowed) Icons.Outlined.NotificationsOff else Icons.Outlined.NotificationsActive,
                                                contentDescription = null,
                                                tint = PaperColors.Ink
                                            )
                                        },
                                        onClick = {
                                            showMoreMenu = false
                                            onToggleFollowSeries(remoteSeriesId, !isFollowed)
                                        }
                                    )
                                    if (!selectedBook.isManga && serverReachable) {
                                        DropdownMenuItem(
                                            text = {
                                                Text("Download All", fontFamily = PaperFonts.UiSans, color = PaperColors.Ink)
                                            },
                                            leadingIcon = {
                                                Icon(Icons.Outlined.DownloadForOffline, contentDescription = null, tint = PaperColors.Ink)
                                            },
                                            onClick = {
                                                showMoreMenu = false
                                                onDownloadAllSeries(remoteSeriesId)
                                            }
                                        )
                                    }
                                }
                                if (selectedBook.localChapterId != null && !selectedBook.isRemoteServerDownload) {
                                    DropdownMenuItem(
                                        text = { Text("Rename", fontFamily = PaperFonts.UiSans, color = PaperColors.Ink) },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = null, tint = PaperColors.Ink)
                                        },
                                        onClick = {
                                            showMoreMenu = false
                                            onRenameBook(selectedBook)
                                        }
                                    )
                                    if (selectedBook.localSeriesId != null) {
                                        DropdownMenuItem(
                                            text = { Text("Edit Series", fontFamily = PaperFonts.UiSans, color = PaperColors.Ink) },
                                            leadingIcon = {
                                                Icon(Icons.Outlined.CollectionsBookmark, contentDescription = null, tint = PaperColors.Ink)
                                            },
                                            onClick = {
                                                showMoreMenu = false
                                                onCloseFinished()
                                                onEditSeries(selectedBook.localSeriesId)
                                            }
                                        )
                                    } else {
                                        DropdownMenuItem(
                                            text = { Text("Add to Series", fontFamily = PaperFonts.UiSans, color = PaperColors.Ink) },
                                            leadingIcon = {
                                                Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, tint = PaperColors.Ink)
                                            },
                                            onClick = {
                                                showMoreMenu = false
                                                onMoveToSeries(selectedBook)
                                            }
                                        )
                                    }
                                }
                                if (selectedBook.serverItemId != null) {
                                    val canDeleteLocal = selectedBook.isRemoteServerDownload && selectedBook.localChapterId != null
                                    val deleteLocalColor = if (canDeleteLocal) PaperColors.Rust else PaperColors.QuietText.copy(alpha = 0.5f)
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                "Delete Local Copy",
                                                fontFamily = PaperFonts.UiSans,
                                                color = deleteLocalColor
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Outlined.FileDownloadOff,
                                                contentDescription = null,
                                                tint = deleteLocalColor
                                            )
                                        },
                                        enabled = canDeleteLocal,
                                        onClick = {
                                            showMoreMenu = false
                                            onRemoveDownload(selectedBook)
                                        }
                                    )
                                    if (remoteSeriesId != null) {
                                        val seriesDlCount = downloadedSeriesCounts[remoteSeriesId] ?: 0
                                        val canDeleteSeries = seriesDlCount > 0
                                        val seriesDeleteColor = if (canDeleteSeries) PaperColors.Rust else PaperColors.QuietText.copy(alpha = 0.5f)
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (seriesDlCount > 0) "Delete Series Local Copies ($seriesDlCount)" else "Delete Series Local Copies",
                                                    fontFamily = PaperFonts.UiSans,
                                                    color = seriesDeleteColor
                                                )
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Outlined.DeleteSweep,
                                                    contentDescription = null,
                                                    tint = seriesDeleteColor
                                                )
                                            },
                                            enabled = canDeleteSeries,
                                            onClick = {
                                                showMoreMenu = false
                                                onDeleteSeriesLocalCopies(remoteSeriesId, selectedBook.seriesName ?: selectedBook.title)
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (selectedBook.isFlagged) "Edit / Clear Flag" else "Flag Issue",
                                                fontFamily = PaperFonts.UiSans,
                                                color = PaperColors.Rust
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Flag, contentDescription = null, tint = PaperColors.Rust)
                                        },
                                        onClick = {
                                            showMoreMenu = false
                                            onFlagBook(selectedBook)
                                        }
                                    )
                                } else if (remoteSeriesId != null) {
                                    val seriesDlCount = downloadedSeriesCounts[remoteSeriesId] ?: 0
                                    val canDeleteSeries = seriesDlCount > 0
                                    val deleteLocalColor = if (canDeleteSeries) PaperColors.Rust else PaperColors.QuietText.copy(alpha = 0.5f)
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (seriesDlCount > 0) "Delete Local Copy ($seriesDlCount ch.)" else "Delete Local Copy",
                                                fontFamily = PaperFonts.UiSans,
                                                color = deleteLocalColor
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Outlined.FileDownloadOff,
                                                contentDescription = null,
                                                tint = deleteLocalColor
                                            )
                                        },
                                        enabled = canDeleteSeries,
                                        onClick = {
                                            showMoreMenu = false
                                            onDeleteSeriesLocalCopies(remoteSeriesId, selectedBook.title)
                                        }
                                    )
                                }
                                if (selectedBook.localChapterId != null && !selectedBook.isRemoteServerDownload) {
                                    DropdownMenuItem(
                                        text = { Text("Delete", fontFamily = PaperFonts.UiSans, color = PaperColors.Rust) },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Delete, contentDescription = null, tint = PaperColors.Rust)
                                        },
                                        onClick = {
                                            showMoreMenu = false
                                            onDeleteLocalBook(selectedBook)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Paper reading-page veil at end of opening transition
        val veilColor = PaperColors.ReadingPage
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val alpha = openingPaperFade.value
                    if (alpha > 0f) drawRect(veilColor.copy(alpha = alpha))
                }
        )
    }
}

/** The scale a divider stands at on a shelf with a [bayHeightDp] bay (kept inside the bay, plus its overhang). */
private fun dividerScaleOnShelf(divider: ShelfDivider, objectScale: Float, bayHeightDp: Int): Float {
    val (_, scaledH) = divider.scaledSizeDp(objectScale, ShelfDomainBuilder.maxObjectHeightDp(bayHeightDp, divider))
    return if (divider.kind.heightDp > 0) scaledH.toFloat() / divider.kind.heightDp else objectScale
}

/**
 * A divider's place on the shelf: it reaches [trimDp] past its room on each side (books come into
 * its empty edges) and hangs [overhangDp] below the shelf line, over the board, while taking only
 * its room in the bay.
 */
internal fun Modifier.dividerSlot(trimDp: Int, overhangDp: Int): Modifier {
    if (trimDp == 0 && overhangDp == 0) return this
    return layout { measurable, constraints ->
        // Its own size, whatever room the shelf gives it.
        val placeable = measurable.measure(Constraints())
        val trim = trimDp.dp.roundToPx()
        val overhang = overhangDp.dp.roundToPx()
        val width = (placeable.width - 2 * trim).coerceAtLeast(1)
        val height = (placeable.height - overhang).coerceIn(0, constraints.maxHeight)
        layout(width, height) { placeable.place(-trim, 0) }
    }
}
