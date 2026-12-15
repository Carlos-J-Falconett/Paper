package com.paper.reader.reader.common

import android.app.TimePickerDialog
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalContext
import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.PaperTextButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.model.BookPaging
import com.paper.reader.core.model.ComicDisplayPrefs
import com.paper.reader.core.model.LineSpacingPreset
import com.paper.reader.core.model.MangaDirection
import com.paper.reader.core.model.NightLightMode
import com.paper.reader.core.model.NightLightSchedule
import com.paper.reader.core.model.PageFlipStyle
import com.paper.reader.core.model.PageTurnInput
import com.paper.reader.core.model.ResolvedTitleMetadata
import com.paper.reader.core.ui.TitleTagRow
import com.paper.reader.core.model.PageMarginPreset
import com.paper.reader.core.model.PdfFitMode
import com.paper.reader.core.model.ReaderFontFamily
import com.paper.reader.core.model.ReaderSettings
import com.paper.reader.core.model.ReaderTextAlign
import com.paper.reader.core.settings.PreferencesStore
import com.paper.reader.core.ui.LocalFoldState
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import com.paper.reader.core.ui.PaperSegmentedControl
import com.paper.reader.core.ui.SettingIcons
import com.paper.reader.core.ui.PaperThemes
import com.paper.reader.core.ui.ReaderDisplayMetrics
import com.paper.reader.core.ui.computeReaderDisplayMetrics
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Tracks the local clock minute (`0..1439`) while [enabled] is true, waking cleanly on each
 * minute boundary so scheduled Night Light transitions happen live while reading.
 */
@Composable
fun rememberCurrentMinutesOfDay(enabled: Boolean): Int {
    var nowMinutes by remember {
        val now = java.time.LocalTime.now()
        mutableIntStateOf(now.hour * 60 + now.minute)
    }
    LaunchedEffect(enabled) {
        if (!enabled) return@LaunchedEffect
        while (true) {
            val now = java.time.LocalTime.now()
            nowMinutes = now.hour * 60 + now.minute
            val msToNextMinute = ((60 - now.second) * 1_000L - now.nano / 1_000_000L + 250L)
                .coerceIn(1_000L, 61_000L)
            delay(msToNextMinute)
        }
    }
    return nowMinutes
}

/** Live effective Night Light state taking both manual mode and the daily timer into account. */
@Composable
fun rememberNightLightActive(settings: ReaderSettings): Boolean {
    val nowMinutes = rememberCurrentMinutesOfDay(enabled = settings.nightLightScheduleEnabled)
    return settings.isNightLightActiveAt(nowMinutes)
}

/**
 * Shared Night Light control (Off / On / Timer) with customizable start/end times and warmth slider.
 * Used in both the Reader's View Settings sheet and the app Settings screen.
 */
@Composable
fun NightLightSettingControl(
    settings: ReaderSettings,
    store: PreferencesStore,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val is24Hour = remember(context) { DateFormat.is24HourFormat(context) }
    val mode = settings.nightLightMode
    val nowMinutes = rememberCurrentMinutesOfDay(enabled = mode == NightLightMode.TIMER)
    val startLabel = remember(settings.nightLightStartMinutes, is24Hour) {
        NightLightSchedule.formatTime(settings.nightLightStartMinutes, is24Hour)
    }
    val endLabel = remember(settings.nightLightEndMinutes, is24Hour) {
        NightLightSchedule.formatTime(settings.nightLightEndMinutes, is24Hour)
    }
    val timerActiveNow = mode == NightLightMode.TIMER &&
        NightLightSchedule.isWithinWindow(nowMinutes, settings.nightLightStartMinutes, settings.nightLightEndMinutes)

    val subtitle = when (mode) {
        NightLightMode.OFF -> "Warm amber tint and gentle dimming for low-light reading"
        NightLightMode.ON -> "Warm amber tint always on while reading"
        NightLightMode.TIMER -> if (timerActiveNow) {
            "Active now · automatically turns off at $endLabel"
        } else {
            "Scheduled · automatically turns on at $startLabel"
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingBlock(title = "Night Light", subtitle = subtitle) {
            PaperSegmentedControl(
                options = NightLightMode.entries,
                selected = mode,
                labelOf = { it.displayName },
                onSelect = { chosen -> scope.launch { store.setNightLightMode(chosen) } }
            )
        }

        if (mode == NightLightMode.TIMER) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ScheduleTimeButton(
                    label = "Turn On",
                    timeText = startLabel,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val h = settings.nightLightStartMinutes / 60
                        val m = settings.nightLightStartMinutes % 60
                        TimePickerDialog(
                            context,
                            { _, pickedHour, pickedMinute ->
                                scope.launch {
                                    store.setNightLightSchedule(
                                        startMinutes = pickedHour * 60 + pickedMinute,
                                        endMinutes = settings.nightLightEndMinutes
                                    )
                                }
                            },
                            h,
                            m,
                            is24Hour
                        ).show()
                    }
                )
                ScheduleTimeButton(
                    label = "Turn Off",
                    timeText = endLabel,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val h = settings.nightLightEndMinutes / 60
                        val m = settings.nightLightEndMinutes % 60
                        TimePickerDialog(
                            context,
                            { _, pickedHour, pickedMinute ->
                                scope.launch {
                                    store.setNightLightSchedule(
                                        startMinutes = settings.nightLightStartMinutes,
                                        endMinutes = pickedHour * 60 + pickedMinute
                                    )
                                }
                            },
                            h,
                            m,
                            is24Hour
                        ).show()
                    }
                )
            }
        }

        if (mode != NightLightMode.OFF) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Warmth",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 12.sp,
                        color = PaperColors.QuietText
                    )
                    Text(
                        text = "${(settings.nightLightStrength * 100f).roundToInt()}%",
                        fontFamily = PaperFonts.UiSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        color = PaperColors.Ink
                    )
                }
                Slider(
                    value = settings.nightLightStrength,
                    onValueChange = { v -> scope.launch { store.setNightLightStrength(v) } },
                    valueRange = ReaderSettings.MIN_NIGHT_LIGHT..ReaderSettings.MAX_NIGHT_LIGHT,
                    colors = SliderDefaults.colors(
                        thumbColor = PaperColors.Ink,
                        activeTrackColor = PaperColors.Rust
                    )
                )
            }
        }
    }
}

@Composable
private fun ScheduleTimeButton(
    label: String,
    timeText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(PaperColors.SegmentBackground)
            .border(1.dp, PaperColors.Ink.copy(alpha = 0.25f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            fontFamily = PaperFonts.UiSans,
            fontSize = 11.sp,
            color = PaperColors.QuietText
        )
        Text(
            text = timeText,
            fontFamily = PaperFonts.Literary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            color = PaperColors.Ink
        )
    }
}

/** What kind of content is currently open in the reader, so View Settings shows tailored controls. */
enum class ReaderContentKind {
    EPUB,
    PDF,
    TEXT,
    MANGA
}

/** App theme picker: System, then every theme in [PaperThemes.all] (Light, Sepia, Dark). */
@Composable
fun ThemeSettingControl(themeId: String, store: PreferencesStore, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val selected = PaperThemes.choices.firstOrNull { it.first == themeId } ?: PaperThemes.choices.first()
    SettingBlock(title = "Theme", subtitle = "System follows your phone's dark mode", modifier = modifier) {
        PaperSegmentedControl(
            options = PaperThemes.choices,
            selected = selected,
            labelOf = { it.second },
            onSelect = { choice -> scope.launch { store.setAppTheme(choice.first) } },
            icon = { choice, tint -> SettingIcons.theme(choice.first, tint) }
        )
    }
}

private enum class BookTurnChoice(val label: String) {
    SWIPE("Swipe"),
    TAP("Tap"),
    SCROLL("Scroll")
}

/** How pages turn: exclusive Swipe / Tap / Scroll choice, Flip Animation (greyed out for Tap), and Page Arrows. */
@Composable
fun PageTurnSettingControls(settings: ReaderSettings, store: PreferencesStore, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val selectedChoice = when {
        !settings.bookPaging.isPaged -> BookTurnChoice.SCROLL
        settings.pageTurnInput == PageTurnInput.TAP -> BookTurnChoice.TAP
        else -> BookTurnChoice.SWIPE
    }
    val isTapMode = selectedChoice == BookTurnChoice.TAP
    val modeHint = when (selectedChoice) {
        BookTurnChoice.SWIPE -> "Swipe across the page to flip forward or back"
        BookTurnChoice.TAP -> "Tap right for next, left for previous (reversed for manga) · center toggles UI"
        BookTurnChoice.SCROLL -> "Continuous vertical scrolling · horizontal swipe and side taps are off"
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingBlock(
            title = "Books (EPUB & PDF)",
            subtitle = modeHint
        ) {
            PaperSegmentedControl(
                options = BookTurnChoice.entries,
                selected = selectedChoice,
                labelOf = { it.label },
                onSelect = { choice ->
                    scope.launch {
                        when (choice) {
                            BookTurnChoice.SWIPE -> store.setPageTurnInput(PageTurnInput.SWIPE)
                            BookTurnChoice.TAP -> store.setPageTurnInput(PageTurnInput.TAP)
                            BookTurnChoice.SCROLL -> store.setBookPaging(BookPaging.SCROLL)
                        }
                    }
                }
            )
        }
        if (settings.bookPaging.isPaged) {
            SettingBlock(
                title = "Flip Animation",
                subtitle = if (isTapMode) {
                    "Only available when Swipe is selected"
                } else {
                    settings.pageFlipStyle.description
                }
            ) {
                PaperSegmentedControl(
                    options = PageFlipStyle.entries,
                    selected = settings.pageFlipStyle,
                    labelOf = { it.displayName },
                    enabled = !isTapMode,
                    onSelect = { style -> scope.launch { store.setPageFlipStyle(style) } }
                )
            }
        }
        SettingSwitch(
            title = "Page Arrows",
            subtitle = "Show Previous and Next arrow buttons while reading and in the bottom bar",
            checked = settings.showTurnArrows,
            onCheckedChange = { scope.launch { store.setShowTurnArrows(it) } }
        )
    }
}

/**
 * Adaptive in-reader View Settings sheet (full-width bottom sheet on phones & cover screens;
 * centered floating panel on foldable inner screens and tablets).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReaderViewSettingsSheet(
    visible: Boolean,
    contentKind: ReaderContentKind,
    settings: ReaderSettings,
    themeId: String,
    store: PreferencesStore,
    displayMetrics: ReaderDisplayMetrics = computeReaderDisplayMetrics(LocalFoldState.current, settings.pageMargins),
    readsAsLongStrip: Boolean = false,
    /** The open title's type; when given, direction changes apply to this title only. */
    titleMetadata: ResolvedTitleMetadata? = null,
    /** The saved long-strip preference, when [settings] has it paused for this title. */
    longStripPreference: Boolean? = null,
    /** Comic page settings (global and per title); shown for comics. */
    comicDisplay: ComicDisplayPrefs? = null,
    /** Live screen-brightness preview while dragging inside View Settings; null restores saved value. */
    onBrightnessPreview: (Float?) -> Unit = {},
    onTitleDirectionChange: (MangaDirection?) -> Unit = {},
    onEditTags: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val fold = LocalFoldState.current
    val scope = rememberCoroutineScope()
    val enhancePages by store.enhancePagesFlow.collectAsState(initial = true)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(PaperColors.Shadow.copy(alpha = 0.48f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        )
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut()
        ) {
            val widthMod = if (displayMetrics.sheetMaxWidthDp > 0) {
                Modifier
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .widthIn(max = displayMetrics.sheetMaxWidthDp.dp)
                    .fillMaxWidth()
                    .border(1.5.dp, PaperColors.Ink)
            } else {
                Modifier
                    .fillMaxWidth()
            }

            Column(
                modifier = widthMod
                    .heightIn(max = 560.dp)
                    .background(PaperColors.CoverPaper)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
            ) {
                if (displayMetrics.sheetMaxWidthDp == 0) {
                    PaperHairlineDivider(thickness = 1.5.dp)
                }

                // Header with active screen optimization badge
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PaperColors.Chrome)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "View Settings",
                            fontFamily = PaperFonts.Literary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                            color = PaperColors.Ink
                        )
                        val spreadTag = if (fold.isWide && (settings.pageSpreads || fold.isBookPosture) &&
                            (contentKind == ReaderContentKind.MANGA || settings.bookPaging.isPaged)
                        ) " · 2-Page Spread" else ""
                        Text(
                            text = "Optimized for ${displayMetrics.profileLabel}$spreadTag",
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 11.sp,
                            color = PaperColors.AccentTeal
                        )
                    }
                    PaperTextButton(onClick = onDismiss, tone = ButtonTone.PRIMARY) {
                        Text(
                            text = "Done",
                            fontFamily = PaperFonts.Literary,
                            fontWeight = FontWeight.SemiBold,
                            color = PaperColors.CoverPaper
                        )
                    }
                }
                PaperHairlineDivider()

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    titleMetadata?.let { meta ->
                        SheetSectionLabel("THIS TITLE")
                        TitleTagRow(metadata = meta, onEdit = onEditTags)
                    }

                    // 1. PAGE TURNING: every way the pages move, in one place.
                    if (titleMetadata != null) PaperHairlineDivider(color = PaperColors.SegmentBackground)
                    SheetSectionLabel("PAGE TURNING")
                    val isManga = contentKind == ReaderContentKind.MANGA
                    val scrolls = if (isManga) readsAsLongStrip || settings.mangaDirection == MangaDirection.TOP_TO_BOTTOM
                    else !settings.bookPaging.isPaged
                    val isRtlReader = isManga && !scrolls && settings.mangaDirection == MangaDirection.RIGHT_TO_LEFT
                    val isTapMode = !scrolls && settings.pageTurnInput == PageTurnInput.TAP
                    if (isManga) {
                        SettingBlock(
                            title = "Reading Direction",
                            subtitle = when {
                                readsAsLongStrip -> "Long strip detected · reads top to bottom"
                                titleMetadata == null -> null
                                titleMetadata.directionOverride != null ->
                                    "Set for this title · ${titleMetadata.category.displayName} default is " +
                                        titleMetadata.defaultDirection.displayName.lowercase()
                                else -> "${titleMetadata.category.displayName} default · changes apply to this title only"
                            }
                        ) {
                            PaperSegmentedControl(
                                options = MangaDirection.entries,
                                selected = settings.mangaDirection,
                                labelOf = { it.displayName },
                                onSelect = { dir ->
                                    if (titleMetadata != null) onTitleDirectionChange(dir)
                                    else scope.launch { store.setMangaDirection(dir) }
                                },
                                icon = SettingIcons.direction
                            )
                            if (titleMetadata?.directionOverride != null) {
                                PaperTextButton(onClick = { onTitleDirectionChange(null) }) {
                                    Text(
                                        text = "Use ${titleMetadata.category.displayName} default " +
                                            "(${titleMetadata.defaultDirection.displayName})",
                                        fontFamily = PaperFonts.UiSans,
                                        fontSize = 12.sp,
                                        color = PaperColors.Ink
                                    )
                                }
                            }
                        }
                        if (!scrolls) {
                            SettingBlock(
                                title = "Page Turn",
                                subtitle = when {
                                    isTapMode && isRtlReader -> "Tap left for next, right for previous · center toggles controls"
                                    isTapMode -> "Tap right for next, left for previous · center toggles controls"
                                    isRtlReader -> "Swipe right for next, left for previous"
                                    else -> "Swipe left for next, right for previous"
                                }
                            ) {
                                PaperSegmentedControl(
                                    options = PageTurnInput.entries,
                                    selected = settings.pageTurnInput,
                                    labelOf = { it.displayName },
                                    onSelect = { input -> scope.launch { store.setPageTurnInput(input) } }
                                )
                            }
                            SettingBlock(
                                title = "Flip Animation",
                                subtitle = if (isTapMode) {
                                    "Only available when Swipe is selected"
                                } else {
                                    settings.pageFlipStyle.description
                                }
                            ) {
                                PaperSegmentedControl(
                                    options = PageFlipStyle.entries,
                                    selected = settings.pageFlipStyle,
                                    labelOf = { it.displayName },
                                    enabled = !isTapMode,
                                    onSelect = { style -> scope.launch { store.setPageFlipStyle(style) } }
                                )
                            }
                        }
                    } else {
                        val selectedBookChoice = when {
                            scrolls -> BookTurnChoice.SCROLL
                            isTapMode -> BookTurnChoice.TAP
                            else -> BookTurnChoice.SWIPE
                        }
                        SettingBlock(
                            title = "Page Turn",
                            subtitle = when (selectedBookChoice) {
                                BookTurnChoice.SCROLL -> "One continuous page · horizontal swipe & side taps are off"
                                BookTurnChoice.TAP -> "Tap right for next, left for previous · center toggles controls"
                                BookTurnChoice.SWIPE -> "Swipe left for next, right for previous"
                            }
                        ) {
                            PaperSegmentedControl(
                                options = BookTurnChoice.entries,
                                selected = selectedBookChoice,
                                labelOf = { it.label },
                                onSelect = { choice ->
                                    scope.launch {
                                        when (choice) {
                                            BookTurnChoice.SWIPE -> store.setPageTurnInput(PageTurnInput.SWIPE)
                                            BookTurnChoice.TAP -> store.setPageTurnInput(PageTurnInput.TAP)
                                            BookTurnChoice.SCROLL -> store.setBookPaging(BookPaging.SCROLL)
                                        }
                                    }
                                }
                            )
                        }
                        if (!scrolls) {
                            SettingBlock(
                                title = "Flip Animation",
                                subtitle = if (isTapMode) {
                                    "Only available when Swipe is selected"
                                } else {
                                    settings.pageFlipStyle.description
                                }
                            ) {
                                PaperSegmentedControl(
                                    options = PageFlipStyle.entries,
                                    selected = settings.pageFlipStyle,
                                    labelOf = { it.displayName },
                                    enabled = !isTapMode,
                                    onSelect = { style -> scope.launch { store.setPageFlipStyle(style) } }
                                )
                            }
                        }
                    }

                    if (fold.isWide && !scrolls) {
                        SettingSwitch(
                            title = "Two-Page Spread",
                            subtitle = if (fold.isBookPosture) "Always on while the phone is half-folded"
                            else "Show facing pages side by side on the inner screen",
                            checked = settings.pageSpreads || fold.isBookPosture,
                            onCheckedChange = { enabled ->
                                if (!fold.isBookPosture) scope.launch { store.setPageSpreads(enabled) }
                            }
                        )
                    }
                    if (isManga) {
                        SettingSwitch(
                            title = "Auto Long Strip",
                            subtitle = when {
                                titleMetadata?.directionOverride != null -> "Paused while this title has its own direction"
                                else -> "Read tall manhwa and webtoon strips top to bottom"
                            },
                            checked = longStripPreference ?: settings.longStripAutoDetect,
                            onCheckedChange = { scope.launch { store.setLongStripAutoDetect(it) } }
                        )
                    }
                    SettingSwitch(
                        title = "Page Arrows",
                        subtitle = if (isRtlReader) {
                            "On-screen and bottom-bar arrows (left = next, right = previous)"
                        } else {
                            "On-screen and bottom-bar arrows (right = next, left = previous)"
                        },
                        checked = settings.showTurnArrows,
                        onCheckedChange = { scope.launch { store.setShowTurnArrows(it) } }
                    )

                    // 2. FORMAT-SPECIFIC OPTIONS
                    if (contentKind == ReaderContentKind.PDF) {
                        PaperHairlineDivider(color = PaperColors.SegmentBackground)
                        SheetSectionLabel("PDF DISPLAY")
                        val pdfInSpreads = fold.isWide && (settings.pageSpreads || fold.isBookPosture)
                        if (settings.bookPaging.isPaged) {
                            val pdfFitOptions = if (pdfInSpreads) {
                                listOf(PdfFitMode.FIT_PAGE, PdfFitMode.STRETCH_80)
                            } else {
                                PdfFitMode.entries
                            }
                            val selectedPdfFit = if (settings.pdfFitMode in pdfFitOptions) {
                                settings.pdfFitMode
                            } else {
                                PdfFitMode.FIT_PAGE
                            }
                            SettingBlock(
                                title = "Page Scaling",
                                subtitle = when (selectedPdfFit) {
                                    PdfFitMode.FIT_PAGE -> "Uniform page height and width across the book · wide spreads keep their own shape"
                                    PdfFitMode.STRETCH_80 -> "Stretches to full width at 80% screen height · leaves top & bottom space to avoid distortion"
                                    PdfFitMode.FIT_WIDTH -> "Fit Width maximizes small print on narrow phone or cover screens"
                                }
                            ) {
                                PaperSegmentedControl(
                                    options = pdfFitOptions,
                                    selected = selectedPdfFit,
                                    labelOf = { it.displayName },
                                    onSelect = { mode -> scope.launch { store.setPdfFitMode(mode) } },
                                    icon = SettingIcons.pdfFit
                                )
                            }
                        }
                        SettingSwitch(
                            title = "Dark Paper for PDFs",
                            subtitle = "Softly invert bright white PDF pages when Dark theme is active",
                            checked = settings.pdfInvertInDark,
                            onCheckedChange = { scope.launch { store.setPdfInvertInDark(it) } }
                        )
                    }

                    if (contentKind == ReaderContentKind.EPUB || contentKind == ReaderContentKind.TEXT) {
                        PaperHairlineDivider(color = PaperColors.SegmentBackground)
                        SheetSectionLabel("TYPOGRAPHY & PAGE")

                        // Text size with quick step buttons + slider
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SettingTitle("Text Size", null)
                                Text(
                                    text = "${(settings.textScale * 100f).roundToInt()}%",
                                    fontFamily = PaperFonts.UiSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    color = PaperColors.AccentTeal
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch { store.setTextScale(settings.textScale - 0.1f) }
                                    },
                                    modifier = Modifier.size(width = 48.dp, height = 38.dp),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                                ) {
                                    Text("A-", fontFamily = PaperFonts.Literary, fontSize = 13.sp, color = PaperColors.Ink)
                                }
                                Slider(
                                    value = settings.textScale,
                                    onValueChange = { v -> scope.launch { store.setTextScale(v) } },
                                    valueRange = ReaderSettings.MIN_TEXT_SCALE..ReaderSettings.MAX_TEXT_SCALE,
                                    colors = SliderDefaults.colors(
                                        thumbColor = PaperColors.Ink,
                                        activeTrackColor = PaperColors.AccentTeal
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = {
                                        scope.launch { store.setTextScale(settings.textScale + 0.1f) }
                                    },
                                    modifier = Modifier.size(width = 48.dp, height = 38.dp),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                                ) {
                                    Text("A+", fontFamily = PaperFonts.Literary, fontSize = 15.sp, color = PaperColors.Ink)
                                }
                            }
                        }

                        val fontOptions = if (contentKind == ReaderContentKind.EPUB) {
                            ReaderFontFamily.entries
                        } else {
                            listOf(ReaderFontFamily.SERIF, ReaderFontFamily.SANS, ReaderFontFamily.MONO)
                        }
                        val selectedFont = if (settings.fontFamily in fontOptions) {
                            settings.fontFamily
                        } else {
                            ReaderFontFamily.SERIF
                        }
                        SettingBlock(title = "Typeface", subtitle = null) {
                            PaperSegmentedControl(
                                options = fontOptions,
                                selected = selectedFont,
                                labelOf = { it.displayName },
                                onSelect = { family -> scope.launch { store.setFontFamily(family) } },
                                icon = SettingIcons.typeface
                            )
                        }

                        SettingBlock(title = "Line Spacing", subtitle = null) {
                            PaperSegmentedControl(
                                options = LineSpacingPreset.entries,
                                selected = settings.lineSpacing,
                                labelOf = { it.displayName },
                                onSelect = { preset -> scope.launch { store.setLineSpacing(preset) } },
                                icon = SettingIcons.lineSpacing
                            )
                        }

                        SettingBlock(
                            title = "Page Margins",
                            subtitle = "${displayMetrics.profileLabel} base: ${displayMetrics.horizontalMarginDp} dp"
                        ) {
                            PaperSegmentedControl(
                                options = PageMarginPreset.entries,
                                selected = settings.pageMargins,
                                labelOf = { it.displayName },
                                onSelect = { preset -> scope.launch { store.setPageMargins(preset) } },
                                icon = SettingIcons.margins
                            )
                        }

                        SettingBlock(title = "Alignment", subtitle = null) {
                            PaperSegmentedControl(
                                options = ReaderTextAlign.entries,
                                selected = settings.textAlign,
                                labelOf = { it.displayName },
                                onSelect = { align -> scope.launch { store.setTextAlign(align) } },
                                icon = SettingIcons.textAlign
                            )
                        }
                    }

                    if (contentKind == ReaderContentKind.MANGA) {
                        PaperHairlineDivider(color = PaperColors.SegmentBackground)
                        SheetSectionLabel("PAGE DISPLAY")
                        if (comicDisplay != null) {
                            ComicDisplayControls(
                                prefs = comicDisplay,
                                titleKey = titleMetadata?.key,
                                store = store,
                                enhancePages = enhancePages
                            )
                        } else {
                            SettingSwitch(
                                title = "Enhance Low-Quality Pages",
                                subtitle = "Sharpen soft scans and restore contrast on faded manga pages",
                                checked = enhancePages,
                                onCheckedChange = { scope.launch { store.setEnhancePages(it) } }
                            )
                        }
                    }

                    // 3. APPEARANCE & COMFORT
                    PaperHairlineDivider(color = PaperColors.SegmentBackground)
                    SheetSectionLabel("COMFORT")
                    ThemeSettingControl(themeId = themeId, store = store)

                    ReaderBrightnessSettingControl(
                        brightness = settings.readerBrightness,
                        onBrightnessPreview = onBrightnessPreview,
                        onBrightnessChange = { v ->
                            onBrightnessPreview(null)
                            scope.launch { store.setReaderBrightness(v) }
                        }
                    )

                    NightLightSettingControl(settings = settings, store = store)

                    if (contentKind == ReaderContentKind.EPUB) {
                        SettingSwitch(
                            title = "Skip Credit & Promo Pages",
                            subtitle = "Hide translator credits, Discord links, and promo chapters in novels",
                            checked = settings.skipPromoPages,
                            onCheckedChange = { scope.launch { store.setSkipPromoPages(it) } }
                        )
                    }

                    SettingSwitch(
                        title = "Keep Screen Awake",
                        subtitle = "Prevent display timeout while reading",
                        checked = settings.keepScreenAwake,
                        onCheckedChange = { scope.launch { store.setKeepScreenAwake(it) } }
                    )

                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
internal fun SheetSectionLabel(title: String) {
    Text(
        text = title,
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 1.8.sp,
        color = PaperColors.QuietText
    )
}

@Composable
internal fun SettingBlock(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingTitle(title, subtitle)
        content()
    }
}

@Composable
internal fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            SettingTitle(title, subtitle)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = PaperColors.CoverPaper,
                checkedTrackColor = PaperColors.AccentTeal
            )
        )
    }
}

@Composable
private fun ReaderBrightnessSettingControl(
    brightness: Float,
    onBrightnessPreview: (Float?) -> Unit,
    onBrightnessChange: (Float) -> Unit
) {
    val context = LocalContext.current
    val systemFraction = remember(context, brightness) { readSystemBrightnessFraction(context) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val isCustom = dragging != null ||
        brightness in ReaderSettings.MIN_READER_BRIGHTNESS..ReaderSettings.MAX_READER_BRIGHTNESS
    val displayValue = (dragging
        ?: if (brightness in ReaderSettings.MIN_READER_BRIGHTNESS..ReaderSettings.MAX_READER_BRIGHTNESS) brightness else systemFraction)
        .coerceIn(ReaderSettings.MIN_READER_BRIGHTNESS, ReaderSettings.MAX_READER_BRIGHTNESS)
    var lastDragged by remember { mutableFloatStateOf(displayValue) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                SettingTitle(
                    title = "Screen Brightness",
                    subtitle = "Changes screen brightness only while reading; leaves device brightness untouched"
                )
            }
            Text(
                text = if (isCustom) "${(displayValue * 100f).roundToInt()}%" else "Device",
                fontFamily = PaperFonts.UiSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                color = if (isCustom) PaperColors.AccentTeal else PaperColors.QuietText
            )
        }
        Slider(
            value = displayValue,
            onValueChange = { v ->
                val clamped = v.coerceIn(ReaderSettings.MIN_READER_BRIGHTNESS, ReaderSettings.MAX_READER_BRIGHTNESS)
                dragging = clamped
                lastDragged = clamped
                onBrightnessPreview(clamped)
            },
            onValueChangeFinished = {
                dragging = null
                onBrightnessChange(lastDragged)
            },
            valueRange = ReaderSettings.MIN_READER_BRIGHTNESS..ReaderSettings.MAX_READER_BRIGHTNESS,
            colors = SliderDefaults.colors(
                thumbColor = PaperColors.Ink,
                activeTrackColor = PaperColors.AccentTeal
            )
        )
        if (isCustom) {
            PaperTextButton(onClick = {
                dragging = null
                onBrightnessChange(ReaderSettings.BRIGHTNESS_SYSTEM)
            }) {
                Text(
                    text = "Follow Device Brightness",
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 12.sp,
                    color = PaperColors.Ink
                )
            }
        }
    }
}

@Composable
internal fun SettingTitle(title: String, subtitle: String?) {
    Text(
        text = title,
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        color = PaperColors.Ink
    )
    if (subtitle != null) {
        Text(
            text = subtitle,
            fontFamily = PaperFonts.UiSans,
            fontSize = 12.sp,
            color = PaperColors.QuietText
        )
    }
}
