package com.paper.reader.reader.common

import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.PaperTextButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.model.ComicDisplayPrefs
import com.paper.reader.core.model.ComicDisplaySettings
import com.paper.reader.core.model.CoverPageMode
import com.paper.reader.core.model.PageFit
import com.paper.reader.core.settings.PreferencesStore
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import com.paper.reader.core.ui.PaperHairlineDivider
import com.paper.reader.core.ui.PaperSegmentedControl
import com.paper.reader.core.ui.SettingIcons
import com.paper.reader.reader.comic.gammaSupported
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Whether the comic controls below change the open title only, or every title. */
private enum class ComicSettingsScope(val label: String) {
    TITLE("This Title"),
    GLOBAL("All Titles")
}

/**
 * Page shaping (crop, split, pairing) and image adjustments for comics. With a title open, the
 * reader picks whether changes apply to this title or to every title, on the same screen.
 */
@Composable
internal fun ComicDisplayControls(
    prefs: ComicDisplayPrefs,
    /** The open title's [com.paper.reader.core.model.MetadataKeys] key; null offers global only. */
    titleKey: String?,
    store: PreferencesStore,
    enhancePages: Boolean,
    /** False where the screen already has its own Enhance switch. */
    showEnhance: Boolean = true
) {
    val scope = rememberCoroutineScope()
    val hasOwn = prefs.hasOwn(titleKey)
    var target by remember(titleKey) {
        mutableStateOf(if (titleKey != null && hasOwn) ComicSettingsScope.TITLE else ComicSettingsScope.GLOBAL)
    }
    val editingTitle = titleKey != null && target == ComicSettingsScope.TITLE
    val shown = if (editingTitle) prefs.titles[titleKey] ?: prefs.global else prefs.global
    var bubbleNotice by remember { mutableStateOf(false) }

    fun update(change: (ComicDisplaySettings) -> ComicDisplaySettings) {
        scope.launch {
            store.updateComicDisplay { current ->
                if (editingTitle && titleKey != null) {
                    current.withTitle(titleKey, change(current.titles[titleKey] ?: current.global))
                } else {
                    current.withGlobal(change(current.global))
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (titleKey != null) {
            SettingBlock(
                title = "Apply To",
                subtitle = when {
                    editingTitle && hasOwn -> "This title has its own page settings"
                    editingTitle -> "Using your global settings · a change here gives this title its own"
                    hasOwn -> "Every title without its own settings · this title has its own, so it won't change"
                    else -> "Every title without its own settings, including this one"
                }
            ) {
                PaperSegmentedControl(
                    options = ComicSettingsScope.entries,
                    selected = target,
                    labelOf = { it.label },
                    onSelect = { target = it },
                    icon = { s, tint -> SettingIcons.scope(s == ComicSettingsScope.GLOBAL, tint) }
                )
                if (hasOwn) {
                    PaperTextButton(onClick = {
                        scope.launch { store.updateComicDisplay { it.withTitle(titleKey, null) } }
                    }) {
                        Text(
                            text = "Use Global Settings for This Title",
                            fontFamily = PaperFonts.UiSans,
                            fontSize = 12.sp,
                            color = PaperColors.Ink
                        )
                    }
                }
            }
        }

        SettingBlock(
            title = "Page Size",
            subtitle = when (shown.pageFit) {
                PageFit.FIT -> "Every regular page shares the same height and width · wide 2-page spreads keep their own shape"
                PageFit.STRETCH_80 -> "Stretches across the width at 80% height · leaves space at top & bottom to avoid distortion"
                PageFit.STRETCH -> "Exactly the size of the screen (or half in spreads), no bars · art is slightly reshaped"
                PageFit.FILL -> "Fills the screen keeping its shape · a little of the edges is cut off"
            }
        ) {
            PaperSegmentedControl(
                options = PageFit.entries,
                selected = shown.pageFit,
                labelOf = { it.displayName },
                onSelect = { fit -> update { it.copy(pageFit = fit) } },
                icon = SettingIcons.pageFit
            )
        }
        SettingSwitch(
            title = "Crop Margins",
            subtitle = "Trim plain white or black borders so the art fills more of the screen",
            checked = shown.cropMargins,
            onCheckedChange = { on -> update { it.copy(cropMargins = on) } }
        )
        SettingSwitch(
            title = "Split Double Pages",
            subtitle = "On a one-page screen, show a wide double page as two pages in reading order",
            checked = shown.splitDoublePages,
            onCheckedChange = { on -> update { it.copy(splitDoublePages = on) } }
        )
        SettingBlock(
            title = "Cover Page Alignment",
            subtitle = when (shown.effectiveCoverPageMode) {
                CoverPageMode.AUTO -> "Keeps page 1 on its own (2–3, 4–5…), and only pairs from page 1 if a split spread aligns on 1–2, 3–4…"
                CoverPageMode.ALONE -> "Always keeps page 1 on its own and pairs pages 2–3, 4–5…"
                CoverPageMode.PAIRED -> "Pairs starting from page 1 (1–2, 3–4…) when a chapter has no cover"
            }
        ) {
            PaperSegmentedControl(
                options = CoverPageMode.entries,
                selected = shown.effectiveCoverPageMode,
                labelOf = { it.displayName },
                onSelect = { mode ->
                    update { it.copy(coverPageMode = mode, shiftSpreads = mode == CoverPageMode.PAIRED) }
                }
            )
        }

        PaperHairlineDivider(color = PaperColors.SegmentBackground)
        SheetSectionLabel("SPEECH BUBBLES")
        SettingBlock(
            title = "Bubble Magnifier",
            subtitle = if (shown.magnifyBubbles) {
                "Tap the words in a speech bubble, thought cloud or caption box to read it larger · " +
                    "tap again to close · sound effects, titles and text over the art are left alone"
            } else {
                "Off · taps on bubbles turn the page or show the controls as usual"
            }
        ) {
            PaperSegmentedControl(
                options = listOf(true, false),
                selected = shown.magnifyBubbles,
                labelOf = { on -> if (on) "Tap to Enlarge" else "Off" },
                onSelect = { on ->
                    if (on && !shown.magnifyBubbles) bubbleNotice = true
                    update { it.copy(magnifyBubbles = on) }
                },
                icon = SettingIcons.bubbles
            )
        }
        if (bubbleNotice) BubbleMagnifierNotice(onDismiss = { bubbleNotice = false })

        PaperHairlineDivider(color = PaperColors.SegmentBackground)
        SheetSectionLabel("ZOOM")
        SettingBlock(
            title = "Press and Hold",
            subtitle = if (shown.holdToOpenPage) {
                "Hold a page to open it on its own, zoomed in where you held · pinch to zoom more " +
                    "or less · pinching the page also works as usual"
            } else {
                "Off · zoom by pinching the page"
            }
        ) {
            PaperSegmentedControl(
                options = listOf(true, false),
                selected = shown.holdToOpenPage,
                labelOf = { on -> if (on) "Open & Zoom" else "Off" },
                onSelect = { on -> update { it.copy(holdToOpenPage = on) } }
            )
        }

        PaperHairlineDivider(color = PaperColors.SegmentBackground)
        SheetSectionLabel("IMAGE")
        if (showEnhance) SettingSwitch(
            title = "Auto Enhance",
            subtitle = "Sharpen soft scans and restore contrast on faded pages · applies to all titles",
            checked = enhancePages,
            onCheckedChange = { scope.launch { store.setEnhancePages(it) } }
        )
        AdjustmentSlider(
            title = "Image Exposure",
            subtitle = "Brightens or darkens the scan image itself (use Screen Brightness in Comfort for backlight)",
            value = shown.brightness,
            range = ComicDisplaySettings.MIN_BRIGHTNESS..ComicDisplaySettings.MAX_BRIGHTNESS,
            label = { v -> signedPercent(v * 100f / ComicDisplaySettings.MAX_BRIGHTNESS) },
            onChange = { v -> update { it.copy(brightness = snap(v, 0f, 0.02f)) } }
        )
        AdjustmentSlider(
            title = "Contrast",
            value = shown.contrast,
            range = ComicDisplaySettings.MIN_CONTRAST..ComicDisplaySettings.MAX_CONTRAST,
            label = { v -> "${(v * 100f).roundToInt()}%" },
            onChange = { v -> update { it.copy(contrast = snap(v, 1f, 0.04f)) } }
        )
        if (gammaSupported) {
            AdjustmentSlider(
                title = "Line Darkness",
                subtitle = "Darkens thin lines and pale scans without crushing white paper",
                value = shown.gamma,
                range = ComicDisplaySettings.MIN_GAMMA..ComicDisplaySettings.MAX_GAMMA,
                label = { v -> if (v == 1f) "Normal" else "γ " + "%.2f".format(v) },
                onChange = { v -> update { it.copy(gamma = snap(v, 1f, 0.05f)) } }
            )
        }
        AdjustmentSlider(
            title = "Color",
            subtitle = "All the way left is grayscale",
            value = shown.saturation,
            range = ComicDisplaySettings.MIN_SATURATION..ComicDisplaySettings.MAX_SATURATION,
            label = { v -> if (v <= 0.01f) "Grayscale" else "${(v * 100f).roundToInt()}%" },
            onChange = { v -> update { it.copy(saturation = snap(snap(v, 1f, 0.04f), 0f, 0.04f)) } }
        )
        AdjustmentSlider(
            title = "Warm Paper",
            subtitle = "Sepia tint, easier on the eyes at night",
            value = shown.sepia,
            range = 0f..1f,
            label = { v -> if (v <= 0.01f) "Off" else "${(v * 100f).roundToInt()}%" },
            onChange = { v -> update { it.copy(sepia = snap(v, 0f, 0.03f)) } }
        )
        if (shown.hasColorAdjustments || shown.hasGamma) {
            PaperTextButton(onClick = { update { it.withNeutralImage() } }) {
                Text(
                    text = "Reset Image Adjustments",
                    fontFamily = PaperFonts.UiSans,
                    fontSize = 12.sp,
                    color = PaperColors.Ink
                )
            }
        }
    }
}

/** Values within [tolerance] of [neutral] snap to it, so "no change" is easy to hit. */
private fun snap(value: Float, neutral: Float, tolerance: Float): Float =
    if (kotlin.math.abs(value - neutral) <= tolerance) neutral else value

private fun signedPercent(value: Float): String {
    val v = value.roundToInt()
    return if (v > 0) "+$v%" else "$v%"
}

@Composable
private fun AdjustmentSlider(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    label: (Float) -> String,
    onChange: (Float) -> Unit,
    subtitle: String? = null
) {
    // The thumb follows the finger; the saved value catches up a moment later.
    var dragging by remember { mutableStateOf<Float?>(null) }
    val showing = dragging ?: value
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) { SettingTitle(title, subtitle) }
            Text(
                text = label(showing),
                fontFamily = PaperFonts.UiSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                color = PaperColors.AccentTeal
            )
        }
        Slider(
            value = showing.coerceIn(range.start, range.endInclusive),
            onValueChange = { v ->
                dragging = v
                onChange(v)
            },
            onValueChangeFinished = { dragging = null },
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = PaperColors.Ink,
                activeTrackColor = PaperColors.AccentTeal
            )
        )
    }
}

/** Shown when the reader turns the Bubble Magnifier on: it is still experimental. */
@Composable
private fun BubbleMagnifierNotice(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PaperColors.CoverPaper,
        title = {
            Text(
                text = "Bubble Magnifier is experimental",
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                color = PaperColors.Ink
            )
        },
        text = {
            Text(
                text = "This feature is still in an experimental phase, so it can't be guaranteed to " +
                    "work every time. Some bubbles may not enlarge, or may enlarge only in part, " +
                    "depending on their shape and the art around them.",
                fontFamily = PaperFonts.Literary,
                color = PaperColors.Ink
            )
        },
        confirmButton = {
            PaperTextButton(onClick = onDismiss, tone = ButtonTone.PRIMARY) {
                Text("Got it", color = PaperColors.CoverPaper)
            }
        }
    )
}
