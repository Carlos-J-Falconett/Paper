package com.paper.reader.feature.shelf

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout
import com.paper.reader.core.ui.PaperTextButton
import com.paper.reader.core.domain.MAX_DIVIDER_OVERHANG_DP
import com.paper.reader.core.domain.MAX_DIVIDER_SPACING_DP
import com.paper.reader.core.domain.MAX_DIVIDER_OVERLAP
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.zIndex
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Switch
import androidx.compose.ui.graphics.vector.ImageVector
import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.PaperButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Gif
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Hardware
import androidx.compose.material.icons.outlined.Forest
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.Icons
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paper.reader.core.domain.DividerColor
import com.paper.reader.core.domain.DividerKind
import com.paper.reader.core.domain.DividerMaterial
import com.paper.reader.core.domain.MAX_DIVIDER_HEIGHT_DP
import com.paper.reader.core.domain.MIN_DIVIDER_HEIGHT_DP
import com.paper.reader.core.domain.ShelfDivider
import com.paper.reader.core.domain.ShelfDomainBuilder
import com.paper.reader.core.domain.withHeightDp
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Longest label that still fits down a divider. */
private const val MAX_LABEL = 24

/** A typical spine's width, to say how much room a divider takes in books. */
private const val TYPICAL_SPINE_DP = 28

/** The templates offered, in order. */
private enum class Template(val title: String, val icon: ImageVector) {
    SOLID("Solid", Icons.Outlined.Palette),
    WOOD("Wood", Icons.Outlined.Forest),
    METAL("Metal", Icons.Outlined.Hardware),
    PICTURE("Picture", Icons.Outlined.Image),
    GIF("GIF", Icons.Outlined.Gif),
    MODEL("3D", Icons.Outlined.ViewInAr)
}

private fun templateOf(kind: DividerKind): Template = when (kind) {
    is DividerKind.Simple -> Template.SOLID
    is DividerKind.Material -> if (kind.material.isMetal) Template.METAL else Template.WOOD
    is DividerKind.Image -> if (kind.animated) Template.GIF else Template.PICTURE
    is DividerKind.Model3D -> Template.MODEL
}

private val DividerKind.label: String?
    get() = when (this) {
        is DividerKind.Simple -> label
        is DividerKind.Material -> label
        else -> null
    }

/** "about 2 books", said of a divider [widthDp] wide. */
private fun spaceInBooks(widthDp: Int): String {
    val books = (widthDp.toFloat() / TYPICAL_SPINE_DP).roundToInt()
    return when {
        widthDp < TYPICAL_SPINE_DP * 0.75f -> "less than a book"
        books <= 1 -> "about 1 book"
        else -> "about $books books"
    }
}

/**
 * Making or changing a shelf divider: pick a template (solid, wood, metal, a picture, a GIF, a
 * 3D object from a GLB file),
 * set it up while a preview shows it at real size between books and how much shelf it takes,
 * then place it ([isNew]) or save. Nothing changes on the shelf until then. Moving it is done on
 * the shelf itself (hold and drag), not here.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShelfDividerDialog(
    divider: ShelfDivider,
    isNew: Boolean,
    shelfWidthDp: Int,
    onSave: (ShelfDivider) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
    maxBayHeightDp: Int = MAX_DIVIDER_HEIGHT_DP
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember(divider.id) { mutableStateOf(divider) }
    // Pictures chosen in this dialog, so the ones not kept are deleted again.
    val picked = remember(divider.id) { mutableStateListOf<DividerKind>() }
    // The last picture and the last GIF chosen, so switching templates back keeps them.
    var lastPicture by remember(divider.id) { mutableStateOf((divider.kind as? DividerKind.Image)?.takeIf { !it.animated }) }
    var lastGif by remember(divider.id) { mutableStateOf((divider.kind as? DividerKind.Image)?.takeIf { it.animated }) }
    var lastModel by remember(divider.id) { mutableStateOf(divider.kind as? DividerKind.Model3D) }
    var importing by remember { mutableStateOf(false) }
    var pickError by remember { mutableStateOf<String?>(null) }
    var template by remember(divider.id) { mutableStateOf(templateOf(divider.kind)) }
    var label by remember(divider.id) { mutableStateOf(divider.kind.label.orEmpty()) }

    fun finish(save: Boolean) {
        picked.filter { !save || it != draft.kind }.forEach { ShelfDividerStore.discard(context, it) }
        if (save) onSave(draft) else onDismiss()
    }

    val pictureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        pickError = null
        scope.launch {
            val image = ShelfDividerStore.importPicture(context, uri)
            importing = false
            if (image == null) {
                pickError = "That file couldn't be used as a picture."
            } else {
                picked += image
                if (image.animated) lastGif = image else lastPicture = image
                template = if (image.animated) Template.GIF else Template.PICTURE
                draft = draft.copy(kind = image)
            }
        }
    }

    val modelLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        pickError = null
        scope.launch {
            val result = ShelfDividerStore.importModel(context, uri)
            importing = false
            result.onSuccess { model ->
                picked += model
                lastModel = model
                template = Template.MODEL
                draft = draft.copy(kind = model)
            }.onFailure {
                pickError = (it as? ShelfDividerStore.ModelError)?.problem?.message ?: ShelfDividerStore.ModelProblem.UNREADABLE.message
            }
        }
    }

    fun choose(t: Template) {
        template = t
        pickError = null
        val l = label.trim().ifEmpty { null }
        draft = when (t) {
            Template.SOLID -> draft.copy(kind = DividerKind.Simple(label = l))
            Template.WOOD -> draft.copy(kind = DividerKind.Material(DividerMaterial.OAK, l))
            Template.METAL -> draft.copy(kind = DividerKind.Material(DividerMaterial.STEEL, l))
            Template.PICTURE -> lastPicture?.let { draft.copy(kind = it) } ?: draft
            Template.GIF -> lastGif?.let { draft.copy(kind = it) } ?: draft
            Template.MODEL -> lastModel?.let { draft.copy(kind = it) } ?: draft
        }
    }
    // Picture/GIF chosen but no file picked for it yet.
    val waitingForPicture = when (template) {
        Template.PICTURE -> (draft.kind as? DividerKind.Image)?.animated != false
        Template.GIF -> (draft.kind as? DividerKind.Image)?.animated != true
        Template.MODEL -> draft.kind !is DividerKind.Model3D
        else -> false
    }

    AlertDialog(
        onDismissRequest = { finish(save = false) },
        containerColor = PaperColors.CoverPaper,
        title = {
            Text(if (isNew) "New Shelf Divider" else "Shelf Divider", fontFamily = PaperFonts.Literary, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                SectionLabel("STYLE")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Template.entries.forEach { t ->
                        TemplateTile(
                            text = t.title,
                            icon = t.icon,
                            selected = t == template,
                            enabled = !importing,
                            onClick = { choose(t) }
                        )
                    }
                }

                // How it will stand on the shelf, at real size, between books, with where it sits
                // beside it and its size right under both, so every change shows as it's made.
                if (!waitingForPicture) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Box(Modifier.weight(1f)) { ShelfPreview(draft) }
                        Spacer(Modifier.width(12.dp))
                        PlacementControls(draft = draft, onChange = { draft = it })
                    }
                    Text(
                        text = "Takes ${draft.widthDp} dp of shelf (${spaceInBooks(draft.widthDp)}) · ${draft.kind.heightDp} dp tall",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 12.sp,
                        color = PaperColors.QuietText
                    )
                }

                // Size controls for EVERY shelf object & divider (Solid, Wood, Metal, Picture, GIF, 3D).
                if (!waitingForPicture) {
                    val aspectLimit = when (val k = draft.kind) {
                        is DividerKind.Image -> k.aspect
                        is DividerKind.Model3D -> k.aspect
                        else -> null
                    }
                    val ceilingHeight = maxBayHeightDp.coerceIn(MIN_DIVIDER_HEIGHT_DP, MAX_DIVIDER_HEIGHT_DP)
                    val maxHeight = if (aspectLimit != null && aspectLimit > 0f) {
                        minOf(ceilingHeight, (shelfWidthDp / aspectLimit).toInt()).coerceAtLeast(MIN_DIVIDER_HEIGHT_DP)
                    } else {
                        ceilingHeight
                    }
                    val curHeight = draft.kind.heightDp.coerceIn(MIN_DIVIDER_HEIGHT_DP, maxHeight)
                    SectionLabel("OBJECT SIZE")
                    // Quick size presets (Small / Medium / Large / Full)
                    val presets = listOf(
                        "Small" to (MIN_DIVIDER_HEIGHT_DP + ((maxHeight - MIN_DIVIDER_HEIGHT_DP) * 0.22f).roundToInt()),
                        "Medium" to (MIN_DIVIDER_HEIGHT_DP + ((maxHeight - MIN_DIVIDER_HEIGHT_DP) * 0.55f).roundToInt()),
                        "Large" to (MIN_DIVIDER_HEIGHT_DP + ((maxHeight - MIN_DIVIDER_HEIGHT_DP) * 0.82f).roundToInt()),
                        "Full" to maxHeight
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        presets.forEach { (presetName, targetH) ->
                            val selected = kotlin.math.abs(curHeight - targetH) <= 5
                            Box(
                                modifier = Modifier
                                    .background(if (selected) PaperColors.Ink else PaperColors.ReadingPage)
                                    .border(1.dp, PaperColors.Ink)
                                    .clickable { draft = draft.copy(kind = draft.kind.withHeightDp(targetH)) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = presetName,
                                    fontFamily = PaperFonts.UiSans,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 11.sp,
                                    color = if (selected) PaperColors.CoverPaper else PaperColors.Ink
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "−",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = PaperColors.Ink,
                            modifier = Modifier
                                .background(PaperColors.ReadingPage)
                                .border(1.dp, PaperColors.Ink)
                                .clickable {
                                    draft = draft.copy(kind = draft.kind.withHeightDp((curHeight - 6).coerceAtLeast(MIN_DIVIDER_HEIGHT_DP)))
                                }
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                        Slider(
                            value = curHeight.toFloat(),
                            onValueChange = { h ->
                                draft = draft.copy(kind = draft.kind.withHeightDp(h.roundToInt()))
                            },
                            valueRange = MIN_DIVIDER_HEIGHT_DP.toFloat()..maxHeight.toFloat(),
                            colors = SliderDefaults.colors(thumbColor = PaperColors.Ink, activeTrackColor = PaperColors.Ink),
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "+",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = PaperColors.Ink,
                            modifier = Modifier
                                .background(PaperColors.ReadingPage)
                                .border(1.dp, PaperColors.Ink)
                                .clickable {
                                    draft = draft.copy(kind = draft.kind.withHeightDp((curHeight + 6).coerceAtMost(maxHeight)))
                                }
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                    // Board dividers (Solid, Wood, Metal) also get an adjustable thickness slider!
                    val boardWidthScale = when (val k = draft.kind) {
                        is DividerKind.Simple -> k.widthScale
                        is DividerKind.Material -> k.widthScale
                        else -> null
                    }
                    if (boardWidthScale != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SectionLabel("THICKNESS")
                            Text(
                                text = "${(boardWidthScale * 100f).roundToInt()}%",
                                fontFamily = PaperFonts.UiSans,
                                fontSize = 11.sp,
                                color = PaperColors.QuietText
                            )
                        }
                        Slider(
                            value = boardWidthScale.coerceIn(0.6f, 2.2f),
                            onValueChange = { ws ->
                                draft = when (val k = draft.kind) {
                                    is DividerKind.Simple -> draft.copy(kind = k.copy(widthScale = ws))
                                    is DividerKind.Material -> draft.copy(kind = k.copy(widthScale = ws))
                                    else -> draft
                                }
                            },
                            valueRange = 0.6f..2.2f,
                            colors = SliderDefaults.colors(thumbColor = PaperColors.Ink, activeTrackColor = PaperColors.Ink)
                        )
                    }
                }


                // Colors and finishes only for the board templates (not while a picture or model is still to be picked).
                when (val kind = draft.kind.takeIf { template == Template.SOLID || template == Template.WOOD || template == Template.METAL }) {
                    is DividerKind.Simple -> {
                        SectionLabel("COLOR")
                        Swatches(DividerColor.entries, kind.color, { dividerColors(it).first }, { it.displayName }) {
                            draft = draft.copy(kind = kind.copy(color = it))
                        }
                    }
                    is DividerKind.Material -> {
                        SectionLabel(if (kind.material.isMetal) "METAL" else "WOOD")
                        Swatches(
                            DividerMaterial.entries.filter { it.isMetal == kind.material.isMetal },
                            kind.material, { materialShades(it).base }, { it.displayName }
                        ) { draft = draft.copy(kind = kind.copy(material = it)) }
                    }
                    else -> {}
                }

                if (template == Template.SOLID || template == Template.WOOD || template == Template.METAL) {
                    OutlinedTextField(
                        value = label,
                        onValueChange = { text ->
                            label = text.take(MAX_LABEL)
                            val l = label.trim().ifEmpty { null }
                            draft = when (val k = draft.kind) {
                                is DividerKind.Simple -> draft.copy(kind = k.copy(label = l))
                                is DividerKind.Material -> draft.copy(kind = k.copy(label = l))
                                else -> draft
                            }
                        },
                        label = { Text("Label (optional)") },
                        placeholder = { Text("Favorites, To Read, 2024…") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PaperColors.Ink,
                            focusedLabelColor = PaperColors.Ink,
                            cursorColor = PaperColors.Ink
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (template == Template.PICTURE || template == Template.GIF) {
                    val gif = template == Template.GIF
                    Text(
                        text = if (gif) "A GIF (or animated WebP) that keeps playing on the shelf. Its shape decides how much room it takes."
                        else "A picture standing on the shelf, like a flower or a figure. Pictures with a transparent background look best. Its shape decides how much room it takes.",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 12.sp,
                        color = PaperColors.QuietText
                    )
                    PaperButton(
                        text = when {
                            importing -> "Loading…"
                            waitingForPicture -> if (gif) "Choose a GIF" else "Choose a Picture"
                            else -> if (gif) "Choose Another GIF" else "Choose Another Picture"
                        },
                        icon = Icons.Outlined.FolderOpen,
                        // Nothing picked yet: this is the thing to do next.
                        tone = if (waitingForPicture) ButtonTone.PRIMARY else ButtonTone.NEUTRAL,
                        onClick = { pictureLauncher.launch(if (gif) arrayOf("image/gif", "image/webp") else arrayOf("image/*")) },
                        enabled = !importing,
                        busy = importing,
                        modifier = Modifier.fillMaxWidth()
                    )
                    pickError?.let { Text(it, color = PaperColors.Rust, fontSize = 12.sp) }
                }

                if (template == Template.MODEL) {
                    Text(
                        text = "A 3D object from a GLB file. The shelf shows a snapshot of it; long-press it there to spin it around. " +
                            "Keep models small (a few MB) so they open fast.",
                        fontFamily = PaperFonts.UiSans,
                        fontSize = 12.sp,
                        color = PaperColors.QuietText
                    )
                    PaperButton(
                        text = when {
                            importing -> "Preparing model…"
                            waitingForPicture -> "Choose a GLB File"
                            else -> "Choose Another GLB File"
                        },
                        icon = Icons.Outlined.FolderOpen,
                        tone = if (waitingForPicture) ButtonTone.PRIMARY else ButtonTone.NEUTRAL,
                        // GLB has no MIME type most file pickers know, so every file is offered and checked.
                        onClick = { modelLauncher.launch(arrayOf("*/*")) },
                        enabled = !importing,
                        busy = importing,
                        modifier = Modifier.fillMaxWidth()
                    )
                    pickError?.let { Text(it, color = PaperColors.Rust, fontSize = 12.sp) }
                }

                if (!isNew) {
                    PaperButton(
                        text = "Remove Divider",
                        icon = Icons.Outlined.Delete,
                        tone = ButtonTone.DANGER,
                        onClick = { picked.forEach { ShelfDividerStore.discard(context, it) }; onRemove() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            PaperButton(
                text = if (isNew) "Place on Shelf" else "Save",
                icon = Icons.Filled.Check,
                tone = ButtonTone.PRIMARY,
                onClick = { finish(save = true) },
                enabled = !waitingForPicture && !importing
            )
        },
        dismissButton = {
            PaperButton(text = "Cancel", onClick = { finish(save = false) })
        }
    )
}

/**
 * The divider at real size on a strip of shelf, with plain books either side for scale: its
 * spacing, how far it hangs over the board and name strip, or standing in front of the books.
 */
@Composable
private fun ShelfPreview(divider: ShelfDivider) {
    val sample = listOf(118, 132, 104)
    val dw = divider.widthDp
    val spacing = divider.effectiveSpacingDp(dw)
    val gap = spacing.coerceAtLeast(0)
    val trim = (-spacing).coerceAtLeast(0)
    val overhang = divider.effectiveOverhangDp
    val inFront = divider.standsInFront
    val booksWidth = sample.size * 2 * (TYPICAL_SPINE_DP + 2)
    val stripWidth = (booksWidth + if (inFront) 0 else dw - 2 * trim + 2 * gap).coerceAtLeast(dw).dp
    Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        // Over the board and strip below when it hangs over them.
        Box(Modifier.zIndex(1f).width(stripWidth).height(146.dp)) {
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxHeight()) {
                sample.forEach { SampleSpine(it) }
                if (!inFront) {
                    Spacer(Modifier.width(gap.dp))
                    ShelfDividerView(divider, onTap = {}, modifier = Modifier.dividerSlot(trim, overhang))
                    Spacer(Modifier.width(gap.dp))
                }
                sample.reversed().forEach { SampleSpine(it) }
            }
            if (inFront) {
                ShelfDividerView(divider, onTap = {}, modifier = Modifier.align(Alignment.BottomCenter).dividerSlot(0, overhang))
            }
        }
        // The shelf board and the name strip under it.
        Canvas(Modifier.width(stripWidth).height(24.dp)) {
            drawRect(PaperColors.Chrome)
            drawLine(PaperColors.Ink, Offset(0f, 0f), Offset(size.width, 0f), 1.5.dp.toPx())
            drawLine(PaperColors.Ink, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        }
        Box(Modifier.width(stripWidth).height(22.dp).background(PaperColors.SegmentBackground))
    }
}

/**
 * Where the divider sits among the books, as a narrow column of upright sliders beside the
 * preview: the space it keeps from the books (or how far they reach into its empty edges), and for
 * pictures and 3D objects, how far it hangs over the shelf and whether it stands in front.
 *
 * Every part has a fixed size, whatever the screen and whatever is set: Reset appears in a place
 * kept for it, values change in fixed-width labels, and controls that don't apply (a board can't
 * hang over the shelf) are dimmed rather than removed, so nothing around them ever moves.
 */
@Composable
private fun PlacementControls(draft: ShelfDivider, onChange: (ShelfDivider) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionLabel("PLACEMENT")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
            val dw = draft.widthDp
            val spacing = draft.effectiveSpacingDp(dw)
            val canLeave = draft.canLeaveTheBay
            // Up for more room, down to let books reach into its edges.
            UprightSlider(
                label = "Space",
                value = when {
                    draft.standsInFront -> "—"
                    spacing == 0 -> "Touch"
                    else -> "$spacing dp"
                },
                current = spacing.toFloat(),
                range = -(dw * MAX_DIVIDER_OVERLAP).toInt().toFloat()..MAX_DIVIDER_SPACING_DP.toFloat(),
                enabled = !draft.standsInFront,
                downward = false,
                onChange = { onChange(draft.copy(spacingDp = it.roundToInt())) }
            ) {
                if (draft.spacingDp != null && !draft.standsInFront) {
                    Text(
                        "Reset",
                        fontFamily = PaperFonts.UiSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp,
                        color = PaperColors.AccentTeal,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(role = Role.Button) { onChange(draft.copy(spacingDp = null)) }
                            .wrapContentHeight(Alignment.CenterVertically)
                    )
                }
            }
            // Down to hang lower over the board and name strip.
            UprightSlider(
                label = "Hang",
                value = if (!canLeave) "—" else if (draft.effectiveOverhangDp == 0) "0" else "${draft.effectiveOverhangDp} dp",
                current = draft.effectiveOverhangDp.toFloat(),
                range = 0f..MAX_DIVIDER_OVERHANG_DP.toFloat(),
                enabled = canLeave,
                downward = true,
                onChange = { onChange(draft.copy(overhangDp = it.roundToInt())) }
            )
            Column(Modifier.width(IN_FRONT_COLUMN_WIDTH), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "In front",
                    fontFamily = PaperFonts.UiSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp,
                    color = if (canLeave) PaperColors.Ink else PaperColors.QuietText,
                    maxLines = 1
                )
                Switch(
                    checked = canLeave && draft.inFront,
                    onCheckedChange = { onChange(draft.copy(inFront = it)) },
                    enabled = canLeave,
                    colors = SwitchDefaults.colors(checkedThumbColor = PaperColors.CoverPaper, checkedTrackColor = PaperColors.AccentTeal),
                    modifier = Modifier.semantics { contentDescription = "Stand in front of the books" }
                )
            }
        }
    }
}

/**
 * A labelled slider standing upright, [UPRIGHT_SLIDER_HEIGHT] tall; [downward] puts its start at
 * the top. Always [UPRIGHT_COLUMN_WIDTH] wide, with a [UPRIGHT_EXTRA_HEIGHT] place under it for
 * [below] whether or not anything is shown there.
 */
@Composable
private fun UprightSlider(
    label: String,
    value: String,
    current: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    downward: Boolean,
    onChange: (Float) -> Unit,
    below: @Composable () -> Unit = {}
) {
    Column(Modifier.width(UPRIGHT_COLUMN_WIDTH), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            label,
            fontFamily = PaperFonts.UiSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            color = if (enabled) PaperColors.Ink else PaperColors.QuietText,
            maxLines = 1
        )
        Box(Modifier.height(UPRIGHT_SLIDER_HEIGHT), contentAlignment = Alignment.Center) {
            Slider(
                value = current.coerceIn(range.start, range.endInclusive),
                onValueChange = onChange,
                valueRange = range,
                enabled = enabled,
                colors = SliderDefaults.colors(thumbColor = PaperColors.Ink, activeTrackColor = PaperColors.Ink),
                modifier = Modifier
                    .height(UPRIGHT_SLIDER_HEIGHT)
                    .upright(downward)
                    .semantics { contentDescription = label }
            )
        }
        Text(
            value,
            fontFamily = PaperFonts.UiSans,
            fontSize = 10.sp,
            color = PaperColors.QuietText,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Box(Modifier.fillMaxWidth().height(UPRIGHT_EXTRA_HEIGHT), contentAlignment = Alignment.Center) { below() }
    }
}

private val UPRIGHT_SLIDER_HEIGHT = 140.dp
private val UPRIGHT_COLUMN_WIDTH = 52.dp
private val UPRIGHT_EXTRA_HEIGHT = 40.dp
private val IN_FRONT_COLUMN_WIDTH = 60.dp

/**
 * Turns a horizontal control upright: laid out with its width and height swapped, then drawn (and
 * touched) turned a quarter. Its start ends up at the bottom, or at the top when [downward].
 */
private fun Modifier.upright(downward: Boolean): Modifier = this
    .graphicsLayer {
        rotationZ = if (downward) 90f else 270f
        transformOrigin = TransformOrigin(0f, 0f)
    }
    .layout { measurable, constraints ->
        val placeable = measurable.measure(
            Constraints(
                minWidth = constraints.minHeight,
                maxWidth = constraints.maxHeight,
                minHeight = 0,
                maxHeight = constraints.maxWidth
            )
        )
        layout(placeable.height, placeable.width) {
            if (downward) placeable.place(0, -placeable.height) else placeable.place(-placeable.width, 0)
        }
    }

@Composable
private fun SampleSpine(heightDp: Int) {
    Box(
        Modifier
            .padding(horizontal = 1.dp)
            .width(TYPICAL_SPINE_DP.dp)
            .height(heightDp.dp)
            .background(PaperColors.QuietText.copy(alpha = 0.18f))
            .border(1.dp, PaperColors.QuietText.copy(alpha = 0.6f))
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Swatches(
    options: List<T>,
    current: T,
    color: @Composable (T) -> Color,
    name: (T) -> String,
    onPick: (T) -> Unit
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            val selected = option == current
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .border(if (selected) 3.dp else 1.dp, if (selected) PaperColors.AccentTeal else PaperColors.Ink, CircleShape)
                        .padding(if (selected) 4.dp else 2.dp)
                        .background(color(option), CircleShape)
                        .border(1.dp, PaperColors.Ink.copy(alpha = 0.4f), CircleShape)
                        .clickable(role = Role.RadioButton) { onPick(option) }
                        .semantics {
                            contentDescription = name(option)
                            this.selected = selected
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Box(
                            Modifier.size(18.dp).background(PaperColors.CoverPaper, CircleShape).border(1.dp, PaperColors.Ink, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Check, contentDescription = null, tint = PaperColors.Ink, modifier = Modifier.size(13.dp))
                        }
                    }
                }
                if (options.size <= 4) {
                    Text(name(option), fontSize = 10.sp, color = PaperColors.QuietText, fontFamily = PaperFonts.UiSans)
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        fontFamily = PaperFonts.Literary,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 1.5.sp,
        color = PaperColors.QuietText
    )
}
