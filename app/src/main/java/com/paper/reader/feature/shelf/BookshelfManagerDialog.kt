package com.paper.reader.feature.shelf

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.SortByAlpha
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.domain.BookshelfBackWall
import com.paper.reader.core.domain.BookshelfCabinetFrame
import com.paper.reader.core.domain.BookshelfColorPreset
import com.paper.reader.core.domain.BookshelfConfig
import com.paper.reader.core.domain.BookshelfContentFilter
import com.paper.reader.core.domain.BookshelfDensity
import com.paper.reader.core.domain.BookshelfLighting
import com.paper.reader.core.domain.BookshelfShadowDepth
import com.paper.reader.core.domain.BookshelfSmartFilter
import com.paper.reader.core.domain.MAX_BOOK_SCALE
import com.paper.reader.core.domain.MIN_BOOK_SCALE
import com.paper.reader.core.domain.MultiBookshelfSettings
import com.paper.reader.core.domain.ShelfDivider
import com.paper.reader.core.domain.ShelfFaceOutMode
import com.paper.reader.core.domain.ShelfGroup
import com.paper.reader.core.domain.ShelfSortMode
import com.paper.reader.core.domain.ShelfSpinePalette
import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.PaperButton
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import com.paper.reader.core.ui.PaperSegmentedControl

/**
 * Reusable list of the user's bookshelves with live miniature previews, divider counts, reorder
 * arrows, side-by-side large-screen toggle, and "+ Add Bookshelf" action. Shared between the
 * Library's Shelves dialog and Settings → Appearance & Library → Multiple Bookshelves.
 */
@Composable
fun BookshelfManagerContent(
    settings: MultiBookshelfSettings,
    dividers: List<ShelfDivider>,
    onToggleSideBySide: (Boolean) -> Unit,
    onEditBookcase: (BookshelfConfig) -> Unit,
    onMoveBookcase: (String, Int) -> Unit,
    onAddBookcase: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = PaperColors.palette
    val dividerCounts = remember(dividers) { dividers.groupingBy { it.bookcaseId }.eachCount() }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Side-by-side option for foldables & tablets.
        ShelfOptionToggleRow(
            title = "Side-by-Side on Large Screens",
            subtitle = "Show 2–3 bookshelves at once when unfolded or on tablets",
            checked = settings.sideBySideOnWide,
            onCheckedChange = onToggleSideBySide
        )

        // Configured bookshelves
        settings.bookcases.forEachIndexed { idx, bookcase ->
            val style = bookcase.bookshelfStyle
            val colorPreset = BookshelfColorPreset.fromArgb(bookcase.customColorArgb)
            val divCount = dividerCounts[bookcase.id] ?: 0
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PaperColors.CoverPaper)
                    .border(1.dp, PaperColors.Ink)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BookshelfStyleSwatch(
                    style = style,
                    palette = palette,
                    customColor = bookcase.customColor,
                    modifier = Modifier
                        .width(56.dp)
                        .height(44.dp)
                        .border(0.75.dp, PaperColors.Ink.copy(alpha = 0.4f))
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = bookcase.name,
                        fontFamily = PaperFonts.Literary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = PaperColors.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = buildString {
                            append(bookcase.contentFilter.shortLabel)
                            if (bookcase.smartFilter != BookshelfSmartFilter.ALL) {
                                append(" · ${bookcase.smartFilter.displayName}")
                            }
                            append(" · ")
                            append(bookcase.sortMode.shortLabel)
                            append(" · ")
                            append(style.displayName)
                            if (colorPreset != BookshelfColorPreset.DEFAULT) {
                                append(" (${colorPreset.displayName})")
                            }
                        },
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 11.sp,
                        color = PaperColors.QuietText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (divCount > 0) {
                        Text(
                            text = "$divCount ${if (divCount == 1) "divider" else "dividers"}",
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 11.sp,
                            color = PaperColors.AccentTeal
                        )
                    }
                }
                if (settings.bookcases.size > 1) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconButton(
                            onClick = { onMoveBookcase(bookcase.id, -1) },
                            enabled = idx > 0,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ArrowUpward,
                                contentDescription = "Move up",
                                modifier = Modifier.size(16.dp),
                                tint = if (idx > 0) PaperColors.Ink else PaperColors.QuietText.copy(alpha = 0.35f)
                            )
                        }
                        IconButton(
                            onClick = { onMoveBookcase(bookcase.id, 1) },
                            enabled = idx < settings.bookcases.lastIndex,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ArrowDownward,
                                contentDescription = "Move down",
                                modifier = Modifier.size(16.dp),
                                tint = if (idx < settings.bookcases.lastIndex) PaperColors.Ink else PaperColors.QuietText.copy(alpha = 0.35f)
                            )
                        }
                    }
                }
                PaperButton(
                    text = "Edit",
                    icon = Icons.Outlined.Tune,
                    onClick = { onEditBookcase(bookcase) }
                )
            }
        }

        if (settings.bookcases.size < BookshelfStore.MAX_BOOKCASES) {
            PaperButton(
                text = "Add Bookshelf",
                icon = Icons.Outlined.Add,
                tone = ButtonTone.PRIMARY,
                onClick = onAddBookcase,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** Dialog listing all bookshelves so the user can sort, customize, add, or reorder shelves. */
@Composable
fun BookshelfManagerDialog(
    settings: MultiBookshelfSettings,
    activeBookcase: BookshelfConfig,
    dividers: List<ShelfDivider>,
    onSelectSort: (BookshelfConfig, ShelfSortMode) -> Unit,
    onChangeBookScale: (BookshelfConfig, Float) -> Unit,
    onToggleSideBySide: (Boolean) -> Unit,
    onEditBookcase: (BookshelfConfig) -> Unit,
    onMoveBookcase: (String, Int) -> Unit,
    onAddBookcase: () -> Unit,
    onDismiss: () -> Unit
) {
    var sortMenuOpen by remember { mutableStateOf(false) }
    var liveBookScale by remember(activeBookcase.id, activeBookcase.bookScale) {
        mutableFloatStateOf(activeBookcase.bookScale.coerceIn(MIN_BOOK_SCALE, MAX_BOOK_SCALE))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PaperColors.CoverPaper,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Shelves",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 20.sp,
                    color = PaperColors.Ink
                )
                Text(
                    text = "Sort, customize, or organize your bookshelves.",
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 12.sp,
                    color = PaperColors.QuietText
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Active bookshelf quick controls: Sort (A–Z, etc.) and Customize.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PaperColors.ReadingPage)
                        .border(1.dp, PaperColors.Ink)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (settings.bookcases.size > 1) {
                            "ACTIVE SHELF · ${activeBookcase.name.uppercase()}"
                        } else {
                            "CURRENT SHELF"
                        },
                        fontFamily = PaperFonts.UiSans,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        letterSpacing = 0.8.sp,
                        color = PaperColors.QuietText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Sort picker dropdown (all 7 sort modes) for the active bookshelf.
                        Box(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (activeBookcase.sortMode != ShelfSortMode.BY_TYPE) PaperColors.Ink
                                        else PaperColors.CoverPaper
                                    )
                                    .border(1.dp, PaperColors.Ink)
                                    .clickable { sortMenuOpen = true }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.SortByAlpha,
                                    contentDescription = "Sort order",
                                    modifier = Modifier.size(16.dp),
                                    tint = if (activeBookcase.sortMode != ShelfSortMode.BY_TYPE) PaperColors.CoverPaper else PaperColors.Ink
                                )
                                Text(
                                    text = "${activeBookcase.sortMode.shortLabel} ▾",
                                    fontFamily = PaperFonts.UiSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    color = if (activeBookcase.sortMode != ShelfSortMode.BY_TYPE) PaperColors.CoverPaper else PaperColors.Ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            DropdownMenu(
                                expanded = sortMenuOpen,
                                onDismissRequest = { sortMenuOpen = false },
                                containerColor = PaperColors.CoverPaper
                            ) {
                                ShelfSortMode.entries.forEach { mode ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = (if (mode == activeBookcase.sortMode) "✓ " else "") + mode.displayName,
                                                fontFamily = PaperFonts.Literary,
                                                fontWeight = if (mode == activeBookcase.sortMode) FontWeight.SemiBold else FontWeight.Normal,
                                                color = PaperColors.Ink
                                            )
                                        },
                                        onClick = {
                                            sortMenuOpen = false
                                            onSelectSort(activeBookcase, mode)
                                        }
                                    )
                                }
                            }
                        }

                        // Customize active bookshelf.
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .background(PaperColors.CoverPaper)
                                .border(1.dp, PaperColors.Ink)
                                .clickable { onEditBookcase(activeBookcase) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = "Customize shelf",
                                modifier = Modifier.size(16.dp),
                                tint = PaperColors.Ink
                            )
                            Text(
                                text = "Customize",
                                fontFamily = PaperFonts.UiSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                color = PaperColors.Ink,
                                maxLines = 1
                            )
                        }
                    }
                    // Book & Manga size slider (scales all books & manga on the active shelf).
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Book & Manga Size",
                                fontFamily = PaperFonts.UiSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                color = PaperColors.Ink
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${kotlin.math.round(liveBookScale * 100f).toInt()}%",
                                    fontFamily = PaperFonts.UiSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                    color = PaperColors.QuietText
                                )
                                if (kotlin.math.abs(liveBookScale - 1f) > 0.02f) {
                                    Text(
                                        text = "Reset",
                                        fontFamily = PaperFonts.UiSans,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 11.sp,
                                        color = PaperColors.AccentTeal,
                                        modifier = Modifier.clickable {
                                            liveBookScale = 1f
                                            onChangeBookScale(activeBookcase, 1f)
                                        }
                                    )
                                }
                            }
                        }
                        Slider(
                            value = liveBookScale,
                            onValueChange = { v ->
                                liveBookScale = v
                                onChangeBookScale(activeBookcase, v)
                            },
                            valueRange = MIN_BOOK_SCALE..MAX_BOOK_SCALE,
                            colors = SliderDefaults.colors(thumbColor = PaperColors.Ink, activeTrackColor = PaperColors.Ink)
                        )
                    }
                }

                PaperHairlineDivider()

                BookshelfManagerContent(
                    settings = settings,
                    dividers = dividers,
                    onToggleSideBySide = onToggleSideBySide,
                    onEditBookcase = onEditBookcase,
                    onMoveBookcase = onMoveBookcase,
                    onAddBookcase = onAddBookcase
                )
            }
        },
        confirmButton = {
            PaperButton(text = "Done", onClick = onDismiss)
        }
    )
}

private enum class BookshelfCustomizeTab(val label: String) {
    LOOK("Look & Wall"),
    LIGHTING("Lighting"),
    DISPLAY("Display"),
    SPINES("Spines"),
    SMART("Smart & Sort")
}

/**
 * Full 5-tab customizer for a single bookshelf covering Categories 1–5:
 * 1. Lighting & Atmosphere
 * 2. Style, Color, Back Wall & Cabinet Frame
 * 3. Arrangement & Display (Density, Face-Out Covers, Natural Lean, Horizontal Stacks)
 * 4. Spine Look & Reading Cues + Row Index Plaques
 * 5. Smart & Custom Bookshelves + 7 Sort Orders
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookshelfEditorDialog(
    initial: BookshelfConfig,
    isNew: Boolean,
    canDelete: Boolean,
    onSave: (BookshelfConfig) -> Unit,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    availableGenres: List<String> = emptyList(),
    availableGroups: List<ShelfGroup> = emptyList()
) {
    var activeTab by remember(initial.id) { mutableStateOf(BookshelfCustomizeTab.LOOK) }

    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var style by remember(initial.id) { mutableStateOf(initial.bookshelfStyle) }
    var customColorArgb by remember(initial.id) { mutableStateOf(initial.customColorArgb) }
    var sortMode by remember(initial.id) { mutableStateOf(initial.sortMode) }
    var contentFilter by remember(initial.id) { mutableStateOf(initial.contentFilter) }

    // 1. Lighting & Atmosphere
    var lighting by remember(initial.id) { mutableStateOf(initial.lighting) }
    var shadowDepth by remember(initial.id) { mutableStateOf(initial.shadowDepth) }
    var eveningWarmth by remember(initial.id) { mutableStateOf(initial.eveningWarmth) }

    // 2. Back Wall & Cabinet Frame
    var backWall by remember(initial.id) { mutableStateOf(initial.backWall) }
    var cabinetFrame by remember(initial.id) { mutableStateOf(initial.cabinetFrame) }

    // 3. Arrangement & Display Tricks
    var density by remember(initial.id) { mutableStateOf(initial.density) }
    var bookScale by remember(initial.id) {
        mutableFloatStateOf(initial.bookScale.coerceIn(MIN_BOOK_SCALE, MAX_BOOK_SCALE))
    }
    var faceOutMode by remember(initial.id) { mutableStateOf(initial.faceOutMode) }
    var faceOutBookIds by remember(initial.id) { mutableStateOf(initial.faceOutBookIds) }
    var naturalLean by remember(initial.id) { mutableStateOf(initial.naturalLean) }
    var horizontalStacks by remember(initial.id) { mutableStateOf(initial.horizontalStacks) }

    // 4. Spine Look & Reading Cues
    var spinePalette by remember(initial.id) { mutableStateOf(initial.spinePalette) }
    var showReadingCues by remember(initial.id) { mutableStateOf(initial.showReadingCues) }
    var showRowLabels by remember(initial.id) { mutableStateOf(initial.showRowLabels) }

    // 5. Smart & Custom Bookshelves
    var smartFilter by remember(initial.id) { mutableStateOf(initial.smartFilter) }
    var genreFilter by remember(initial.id) { mutableStateOf(initial.genreFilter) }
    var pinnedGroupIds by remember(initial.id) { mutableStateOf(initial.pinnedGroupIds) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PaperColors.CoverPaper,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (isNew) "New Bookshelf" else "Customize · ${initial.name}",
                    fontFamily = PaperFonts.Literary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 19.sp,
                    color = PaperColors.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BookshelfCustomizeTab.entries.forEach { tab ->
                        PaperFilterChip(
                            label = tab.label,
                            selected = activeTab == tab,
                            onClick = { activeTab = tab }
                        )
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (activeTab) {
                    BookshelfCustomizeTab.LOOK -> {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("Bookshelf Name", fontFamily = PaperFonts.UiSans) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        ShelfSectionLabel("Bookshelf Style & Finish")
                        BookshelfStylePicker(
                            selected = style,
                            onSelect = { style = it },
                            customColorArgb = customColorArgb,
                            onSelectColor = { customColorArgb = it }
                        )
                        PaperHairlineDivider(color = PaperColors.SegmentBackground)
                        ShelfSectionLabel("Back Wall Texture")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BookshelfBackWall.entries.forEach { w ->
                                PaperFilterChip(
                                    label = w.displayName,
                                    selected = backWall == w,
                                    onClick = { backWall = w }
                                )
                            }
                        }
                        PaperHairlineDivider(color = PaperColors.SegmentBackground)
                        ShelfSectionLabel("Cabinet Frame & Trim")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BookshelfCabinetFrame.entries.forEach { f ->
                                PaperFilterChip(
                                    label = f.displayName,
                                    selected = cabinetFrame == f,
                                    onClick = { cabinetFrame = f }
                                )
                            }
                        }
                    }

                    BookshelfCustomizeTab.LIGHTING -> {
                        ShelfSectionLabel("Under-Shelf Lighting")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BookshelfLighting.entries.forEach { l ->
                                PaperFilterChip(
                                    label = l.displayName,
                                    selected = lighting == l,
                                    onClick = { lighting = l }
                                )
                            }
                        }
                        PaperHairlineDivider(color = PaperColors.SegmentBackground)
                        ShelfSectionLabel("Shadow & Recess Depth")
                        PaperSegmentedControl(
                            options = BookshelfShadowDepth.entries,
                            selected = shadowDepth,
                            labelOf = { it.displayName },
                            onSelect = { shadowDepth = it }
                        )
                        PaperHairlineDivider(color = PaperColors.SegmentBackground)
                        ShelfOptionToggleRow(
                            title = "Evening Mood",
                            subtitle = "Adds a soft warm twilight glow over the shelves after 6 PM",
                            checked = eveningWarmth,
                            onCheckedChange = { eveningWarmth = it }
                        )
                    }

                    BookshelfCustomizeTab.DISPLAY -> {
                        ShelfSectionLabel("Shelf Zoom & Density")
                        PaperSegmentedControl(
                            options = BookshelfDensity.entries,
                            selected = density,
                            labelOf = { it.displayName },
                            onSelect = { density = it }
                        )
                        PaperHairlineDivider(color = PaperColors.SegmentBackground)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ShelfSectionLabel("Book & Manga Size")
                            Text(
                                text = "${kotlin.math.round(bookScale * 100f).toInt()}%",
                                fontFamily = PaperFonts.UiSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                color = PaperColors.Ink
                            )
                        }
                        Text(
                            text = "Smoothly resize all books, light novels, and manga spines or covers on this shelf.",
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 11.sp,
                            color = PaperColors.QuietText
                        )
                        Slider(
                            value = bookScale,
                            onValueChange = { bookScale = it },
                            valueRange = MIN_BOOK_SCALE..MAX_BOOK_SCALE,
                            colors = SliderDefaults.colors(thumbColor = PaperColors.Ink, activeTrackColor = PaperColors.Ink)
                        )
                        PaperHairlineDivider(color = PaperColors.SegmentBackground)
                        ShelfSectionLabel("Face-Out Featured Covers")
                        Text(
                            text = "Turn covers front-facing right on the shelf (you can also long-press any book to flip it individually).",
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 11.sp,
                            color = PaperColors.QuietText
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ShelfFaceOutMode.entries.forEach { mode ->
                                PaperFilterChip(
                                    label = mode.displayName,
                                    selected = faceOutMode == mode,
                                    onClick = { faceOutMode = mode }
                                )
                            }
                        }
                        if (faceOutBookIds.isNotEmpty()) {
                            PaperButton(
                                text = "Reset ${faceOutBookIds.size} Manual Face-Out",
                                onClick = { faceOutBookIds = emptySet() },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        PaperHairlineDivider(color = PaperColors.SegmentBackground)
                        ShelfOptionToggleRow(
                            title = "Natural Lean & Lived-In",
                            subtitle = "Subtle hand-shelved micro-tilt and leaning end-of-row books",
                            checked = naturalLean,
                            onCheckedChange = { naturalLean = it }
                        )
                        ShelfOptionToggleRow(
                            title = "Horizontal Book Stacks",
                            subtitle = "Stack runs of 2–3 standalone books flat as visual breaks",
                            checked = horizontalStacks,
                            onCheckedChange = { horizontalStacks = it }
                        )
                    }

                    BookshelfCustomizeTab.SPINES -> {
                        ShelfSectionLabel("Spine Palette Mode")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ShelfSpinePalette.entries.forEach { p ->
                                PaperFilterChip(
                                    label = p.displayName,
                                    selected = spinePalette == p,
                                    onClick = { spinePalette = p }
                                )
                            }
                        }
                        PaperHairlineDivider(color = PaperColors.SegmentBackground)
                        ShelfOptionToggleRow(
                            title = "Bookmarks & Reading Cues",
                            subtitle = "Bookmark ribbon on active reads, gold band on finished, dot on unread",
                            checked = showReadingCues,
                            onCheckedChange = { showReadingCues = it }
                        )
                        ShelfOptionToggleRow(
                            title = "Row Index Plaques",
                            subtitle = "Engraved A–D or section plaque on the left of each shelf board",
                            checked = showRowLabels,
                            onCheckedChange = { showRowLabels = it }
                        )
                    }

                    BookshelfCustomizeTab.SMART -> {
                        ShelfSectionLabel("Sort Order")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ShelfSortMode.entries.forEach { m ->
                                PaperFilterChip(
                                    label = m.displayName,
                                    selected = sortMode == m,
                                    onClick = { sortMode = m }
                                )
                            }
                        }
                        PaperHairlineDivider(color = PaperColors.SegmentBackground)
                        ShelfSectionLabel("Media Type")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BookshelfContentFilter.entries.forEach { f ->
                                PaperFilterChip(
                                    label = f.displayName,
                                    selected = contentFilter == f,
                                    onClick = { contentFilter = f }
                                )
                            }
                        }
                        PaperHairlineDivider(color = PaperColors.SegmentBackground)
                        ShelfSectionLabel("Smart Collection Rule")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BookshelfSmartFilter.entries.forEach { sf ->
                                PaperFilterChip(
                                    label = sf.displayName,
                                    selected = smartFilter == sf,
                                    onClick = { smartFilter = sf }
                                )
                            }
                        }
                        if (availableGenres.isNotEmpty() || genreFilter != null) {
                            PaperHairlineDivider(color = PaperColors.SegmentBackground)
                            ShelfSectionLabel("Shelf Genre Filter")
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                PaperFilterChip(
                                    label = "Any Genre",
                                    selected = genreFilter == null,
                                    onClick = { genreFilter = null }
                                )
                                availableGenres.forEach { g ->
                                    PaperFilterChip(
                                        label = g,
                                        selected = genreFilter == g,
                                        onClick = { genreFilter = if (genreFilter == g) null else g }
                                    )
                                }
                            }
                        }
                        if (smartFilter == BookshelfSmartFilter.CUSTOM_PICKED) {
                            PaperHairlineDivider(color = PaperColors.SegmentBackground)
                            ShelfSectionLabel("Pick Titles for This Shelf (${pinnedGroupIds.size} selected)")
                            val pickable = remember(availableGroups) {
                                availableGroups.flatMap { g ->
                                    if (g.isMangaSection) g.books.map { b -> b.id to b.title }
                                    else listOf(g.id to g.title)
                                }.distinctBy { it.first }
                            }
                            if (pickable.isEmpty()) {
                                Text(
                                    text = "Import books or connect a server to pick titles.",
                                    fontFamily = PaperFonts.UiSans,
                                    fontSize = 12.sp,
                                    color = PaperColors.QuietText
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    pickable.forEach { (key, title) ->
                                        val picked = key in pinnedGroupIds
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(if (picked) PaperColors.Ink else PaperColors.ReadingPage)
                                                .border(1.dp, PaperColors.Ink.copy(alpha = 0.4f))
                                                .clickable {
                                                    pinnedGroupIds = if (picked) pinnedGroupIds - key else pinnedGroupIds + key
                                                }
                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = title,
                                                fontFamily = PaperFonts.Literary,
                                                fontSize = 12.sp,
                                                color = if (picked) PaperColors.CoverPaper else PaperColors.Ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (picked) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Check,
                                                    contentDescription = "Selected",
                                                    tint = PaperColors.CoverPaper,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (canDelete && !isNew && onDelete != null) {
                    Spacer(Modifier.height(4.dp))
                    PaperButton(
                        text = "Delete Bookshelf",
                        icon = Icons.Outlined.Delete,
                        tone = ButtonTone.DANGER,
                        onClick = onDelete,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        dismissButton = {
            PaperButton(text = "Cancel", onClick = onDismiss)
        },
        confirmButton = {
            PaperButton(
                text = if (isNew) "Add" else "Save",
                tone = ButtonTone.PRIMARY,
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim().ifBlank { initial.name },
                            styleName = style.name,
                            customColorArgb = customColorArgb,
                            sortMode = sortMode,
                            contentFilter = contentFilter,
                            lighting = lighting,
                            shadowDepth = shadowDepth,
                            eveningWarmth = eveningWarmth,
                            backWall = backWall,
                            cabinetFrame = cabinetFrame,
                            density = density,
                            bookScale = bookScale,
                            faceOutMode = faceOutMode,
                            faceOutBookIds = faceOutBookIds,
                            naturalLean = naturalLean,
                            horizontalStacks = horizontalStacks,
                            spinePalette = spinePalette,
                            showReadingCues = showReadingCues,
                            smartFilter = smartFilter,
                            genreFilter = genreFilter,
                            pinnedGroupIds = pinnedGroupIds,
                            showRowLabels = showRowLabels
                        )
                    )
                }
            )
        }
    )
}

@Composable
private fun ShelfSectionLabel(text: String) {
    Text(
        text = text,
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        color = PaperColors.Ink
    )
}

@Composable
private fun ShelfOptionToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(PaperColors.ReadingPage)
            .border(1.dp, PaperColors.Ink.copy(alpha = 0.25f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = PaperColors.Ink
            )
            Text(
                text = subtitle,
                fontFamily = PaperFonts.UiSans,
                fontSize = 11.sp,
                color = PaperColors.QuietText
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = PaperColors.CoverPaper,
                checkedTrackColor = PaperColors.AccentTeal,
                uncheckedThumbColor = PaperColors.Ink,
                uncheckedTrackColor = PaperColors.Chrome
            )
        )
    }
}

/** Suggests a helpful complementary draft when the user adds another bookshelf. */
internal fun suggestNewBookcaseDraft(existing: List<BookshelfConfig>): BookshelfConfig {
    val index = existing.size + 1
    val hasMangaFocused = existing.any { it.contentFilter == BookshelfContentFilter.COMICS_AND_MANGA }
    val hasBooksFocused = existing.any { it.contentFilter == BookshelfContentFilter.BOOKS_AND_NOVELS }
    val usedStyles = existing.map { it.bookshelfStyle }.toSet()
    val nextStyle = listOf(
        BookshelfStyle.DARK_WALNUT,
        BookshelfStyle.WARM_OAK,
        BookshelfStyle.MIDNIGHT_STUDY,
        BookshelfStyle.JAPANESE_HINOKI,
        BookshelfStyle.BOOKSHOP_CUBE,
        BookshelfStyle.INDUSTRIAL_STEEL,
        BookshelfStyle.GLASS_BRASS,
        BookshelfStyle.FLOATING_MINIMAL
    ).firstOrNull { it !in usedStyles } ?: BookshelfStyle.WARM_OAK

    val (defaultName, defaultFilter) = when {
        existing.size == 1 && !hasMangaFocused -> "Manga Shelf" to BookshelfContentFilter.COMICS_AND_MANGA
        existing.size == 1 && !hasBooksFocused -> "Books Shelf" to BookshelfContentFilter.BOOKS_AND_NOVELS
        else -> "Shelf $index" to BookshelfContentFilter.ALL
    }
    return BookshelfConfig(
        id = "draft_$index",
        name = defaultName,
        styleName = nextStyle.name,
        sortMode = existing.firstOrNull()?.sortMode ?: ShelfSortMode.BY_TYPE,
        contentFilter = defaultFilter
    )
}
