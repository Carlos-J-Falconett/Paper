package com.paper.reader.feature.shelf

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import android.widget.ImageView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.paper.reader.core.domain.DividerColor
import com.paper.reader.core.domain.DividerKind
import com.paper.reader.core.domain.DividerMaterial
import com.paper.reader.core.domain.MAX_DIVIDER_HEIGHT_DP
import com.paper.reader.core.domain.MIN_DIVIDER_HEIGHT_DP
import com.paper.reader.core.domain.ShelfDivider
import com.paper.reader.core.domain.withHeightDp
import com.paper.reader.core.ui.ButtonTone
import com.paper.reader.core.ui.PaperButton
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperFonts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.random.Random

/** The palette color of a solid divider board, and the ink that reads on it. */
@Composable
fun dividerColors(color: DividerColor): Pair<Color, Color> = when (color) {
    DividerColor.INK -> PaperColors.Ink to PaperColors.CoverPaper
    DividerColor.PAPER -> PaperColors.CoverPaper to PaperColors.Ink
    DividerColor.TEAL -> PaperColors.AccentTeal to PaperColors.CoverPaper
    DividerColor.RUST -> PaperColors.Rust to PaperColors.CoverPaper
    DividerColor.OCHRE -> PaperColors.Ochre to PaperColors.Ink
    DividerColor.SAGE -> PaperColors.Sage to PaperColors.Ink
    DividerColor.SKY -> PaperColors.Sky to PaperColors.Ink
    DividerColor.ROSE -> PaperColors.Rose to PaperColors.Ink
}

/** Shades of a wood or metal board: base, shadow, highlight, and the ink for a label on it. */
data class MaterialShades(val base: Color, val dark: Color, val light: Color, val ink: Color)

fun materialShades(material: DividerMaterial): MaterialShades = when (material) {
    DividerMaterial.OAK -> MaterialShades(Color(0xFFC89B5E), Color(0xFF9C7039), Color(0xFFDDB97F), Color(0xFF2A1C0E))
    DividerMaterial.WALNUT -> MaterialShades(Color(0xFF6B4428), Color(0xFF4A2D19), Color(0xFF8A5C39), Color(0xFFF3E6D2))
    DividerMaterial.EBONY -> MaterialShades(Color(0xFF2E2622), Color(0xFF171210), Color(0xFF473B34), Color(0xFFEDE3D3))
    DividerMaterial.STEEL -> MaterialShades(Color(0xFFA9B0B6), Color(0xFF6E767D), Color(0xFFE3E7EA), Color(0xFF22272B))
    DividerMaterial.BRASS -> MaterialShades(Color(0xFFC9A646), Color(0xFF8E7020), Color(0xFFF0DC92), Color(0xFF2E2408))
    DividerMaterial.COPPER -> MaterialShades(Color(0xFFB8703F), Color(0xFF7E4420), Color(0xFFE6A57A), Color(0xFFFFF1E6))
}

/**
 * A [ShelfDivider] standing on the shelf, drawn by its kind. Tapping opens its settings; a long
 * press takes it off the shelf to look at ([DividerInspector]); that is the only place a 3D
 * object is drawn live, the shelf shows its snapshot. [scale] draws it bigger (the
 * inspector) without changing its proportions.
 */
/**
 * What a divider on the shelf reports while the reader moves it: press and hold, then drag.
 * Positions are in root coordinates; [onStart] also gets where on the divider it was grabbed.
 * Holding without moving and letting go is [onHold] (take it off the shelf to look at it).
 */
class DividerMoveHandler(
    val onStart: (divider: ShelfDivider, pointer: Offset, grab: Offset) -> Unit,
    val onMove: (pointer: Offset) -> Unit,
    val onDrop: () -> Unit,
    val onCancel: () -> Unit,
    val onHold: (ShelfDivider) -> Unit
)

/**
 * Tap → [onTap]; press, hold and drag → moves it ([move]); press and hold without moving → [DividerMoveHandler.onHold].
 * The shelf row stays composed while the bookcase scrolls under the finger (pinned), so a move can
 * carry a divider to a shelf far away.
 */
@Composable
private fun Modifier.dividerGestures(divider: ShelfDivider, onTap: () -> Unit, move: DividerMoveHandler): Modifier {
    val pinnable = LocalPinnableContainer.current
    val haptics = LocalHapticFeedback.current
    val current by rememberUpdatedState(divider)
    val tap by rememberUpdatedState(onTap)
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return this
        .onGloballyPositioned { coords = it }
        .semantics {
            onClick { tap(); true }
            onLongClick(label = "Look at it") { move.onHold(current); true }
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val held = awaitLongPressOrCancellation(down.id)
                if (held == null) {
                    // Let go before the hold, near where it went down: a tap. (The shelf behind
                    // marks the up consumed by now, so that can't tell; a scroll moves away.)
                    val up = currentEvent.changes.firstOrNull { it.id == down.id }
                    if (up != null && up.changedToUpIgnoreConsumed() &&
                        (up.position - down.position).getDistance() < viewConfiguration.touchSlop
                    ) tap()
                    return@awaitEachGesture
                }
                val c = coords ?: return@awaitEachGesture
                fun root(local: Offset) = (coords?.takeIf { it.isAttached } ?: c).localToRoot(local)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                val pin = pinnable?.pin()
                val start = root(held.position)
                var last = start
                var moved = false
                held.consume()
                move.onStart(current, start, held.position)
                var finished = false
                try {
                    val ended = drag(held.id) { change ->
                        last = root(change.position)
                        if (!moved && (last - start).getDistance() > viewConfiguration.touchSlop) moved = true
                        if (moved) move.onMove(last)
                        change.consume()
                    }
                    finished = true
                    when {
                        !ended -> move.onCancel()
                        moved -> move.onDrop()
                        else -> { move.onCancel(); move.onHold(current) }
                    }
                } finally {
                    if (!finished) move.onCancel()
                    pin?.release()
                }
            }
        }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ShelfDividerView(
    divider: ShelfDivider,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    onLongPress: (() -> Unit)? = null,
    scale: Float = 1f,
    /** On the shelf: press, hold and drag moves it (and a hold alone replaces [onLongPress]). */
    move: DividerMoveHandler? = null
) {
    val kind = divider.kind
    val w = (kind.widthDp * scale).dp
    val h = (kind.heightDp * scale).dp
    val description = when (kind) {
        is DividerKind.Simple -> "Shelf divider" + (kind.label?.let { ", $it" } ?: "")
        is DividerKind.Material -> "${kind.material.displayName} shelf divider" + (kind.label?.let { ", $it" } ?: "")
        is DividerKind.Image -> if (kind.animated) "Animated shelf decoration" else "Picture shelf decoration"
        is DividerKind.Model3D -> "3D shelf object"
    }
    Box(
        modifier = modifier
            .width(w)
            .height(h)
            .then(
                if (move != null) Modifier.dividerGestures(divider, onTap, move)
                else Modifier.combinedClickable(role = Role.Button, onClick = onTap, onLongClick = onLongPress)
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.BottomCenter
    ) {
        when (kind) {
            is DividerKind.Simple -> SolidBoard(kind, scale)
            is DividerKind.Material -> MaterialBoard(kind, divider.id, scale)
            is DividerKind.Image -> DividerPicture(kind.file, kind.animated, h, Modifier.fillMaxSize())
            is DividerKind.Model3D -> ModelStandIn(kind, Modifier.fillMaxSize())
        }
    }
}

private val boardShape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)

@Composable
private fun SolidBoard(kind: DividerKind.Simple, scale: Float) {
    val (board, ink) = dividerColors(kind.color)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(board, boardShape)
            .border(1.25.dp, PaperColors.Ink, boardShape),
        contentAlignment = Alignment.Center
    ) {
        BoardLabel(kind.label, ink, scale) {
            // A notch near the top, like a card divider's tab.
            Box(Modifier.align(Alignment.TopCenter).padding(top = (8 * scale).dp).width((3 * scale).dp).height((14 * scale).dp).background(ink.copy(alpha = 0.6f)))
        }
    }
}

@Composable
private fun MaterialBoard(kind: DividerKind.Material, seed: String, scale: Float) {
    val shades = materialShades(kind.material)
    val metal = kind.material.isMetal
    val shape = if (metal) RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp) else boardShape
    Box(
        modifier = Modifier.fillMaxSize().clip(shape).border(1.25.dp, PaperColors.Ink, shape),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (metal) {
                // Brushed metal: a rounded highlight across the board, fine vertical brushing, rivets.
                drawRect(Brush.horizontalGradient(listOf(shades.dark, shades.light, shades.base, shades.dark)))
                val rnd = Random(seed.hashCode())
                var x = 0f
                while (x < size.width) {
                    drawLine(Color.White.copy(alpha = 0.10f + rnd.nextFloat() * 0.12f), Offset(x, 0f), Offset(x, size.height), 0.6f)
                    x += 1.5f + rnd.nextFloat() * 2.5f
                }
                val r = (size.width * 0.16f).coerceIn(1.5f, 4.dp.toPx())
                listOf(r * 3f, size.height - r * 3f).forEach { y ->
                    val c = Offset(size.width / 2, y)
                    drawCircle(shades.dark, r, c)
                    drawCircle(shades.light, r * 0.55f, c - Offset(r * 0.25f, r * 0.25f))
                }
            } else {
                // Wood: grain lines that wander down the board, and the odd knot.
                drawRect(Brush.horizontalGradient(listOf(shades.dark, shades.base, shades.light, shades.base, shades.dark)))
                val rnd = Random(seed.hashCode())
                val lines = (size.width / 2.2f).toInt().coerceAtLeast(3)
                repeat(lines) { i ->
                    val x0 = size.width * (i + 0.5f) / lines
                    val path = Path().apply {
                        moveTo(x0, 0f)
                        var y = 0f
                        var x = x0
                        while (y < size.height) {
                            y += 10f + rnd.nextFloat() * 18f
                            x = (x + (rnd.nextFloat() - 0.5f) * 1.6f).coerceIn(0f, size.width)
                            lineTo(x, y)
                        }
                    }
                    drawPath(path, shades.dark.copy(alpha = 0.25f + rnd.nextFloat() * 0.3f), style = Stroke(width = 0.7f + rnd.nextFloat() * 0.8f))
                }
                if (size.width > 8f) {
                    val ky = size.height * (0.25f + rnd.nextFloat() * 0.5f)
                    drawOval(shades.dark.copy(alpha = 0.55f), Offset(size.width * 0.3f, ky), Size(size.width * 0.4f, size.width * 0.7f))
                }
                // Edge shading on the top, where the light falls.
                drawRect(shades.light.copy(alpha = 0.35f), size = Size(size.width, 2.dp.toPx()))
            }
        }
        BoardLabel(kind.label, shades.ink, scale) {}
    }
}

@Composable
private fun BoardLabel(label: String?, ink: Color, scale: Float, ifNone: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label.uppercase(),
                fontFamily = PaperFonts.Literary,
                fontWeight = FontWeight.SemiBold,
                fontSize = (9 * scale).sp,
                letterSpacing = 1.sp,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = (8 * scale).dp).verticalRotated().rotate(90f)
            )
        } else {
            ifNone()
        }
    }
}

/** Decoded divider pictures, sized for the shelf, shared by every shelf row. */
private object DividerPictures {
    private val cache = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun get(key: String): ImageBitmap? = cache.get(key)

    fun load(file: File, targetPx: Int): ImageBitmap? {
        val key = "${file.name}@$targetPx"
        cache.get(key)?.let { return it }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outHeight / (sample * 2) >= targetPx) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        return bitmap.asImageBitmap().also { cache.put(key, it) }
    }
}

/**
 * A divider's picture filling its slot. Animated pictures keep playing (Android 9+; older phones
 * show the first frame).
 */
@Composable
fun DividerPicture(file: String, animated: Boolean, height: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val targetPx = with(LocalDensity.current) { height.roundToPx() }.coerceAtLeast(1)
    val path = remember(file) { ShelfDividerStore.pictureFile(context, file) }
    if (animated && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val drawable by produceState<Drawable?>(null, path, targetPx) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    ImageDecoder.decodeDrawable(ImageDecoder.createSource(path)) { decoder, info, _ ->
                        var sample = 1
                        while (info.size.height / (sample * 2) >= targetPx) sample *= 2
                        decoder.setTargetSampleSize(sample)
                    }
                }.getOrNull()
            }
        }
        DisposableEffect(drawable) {
            (drawable as? AnimatedImageDrawable)?.apply { repeatCount = AnimatedImageDrawable.REPEAT_INFINITE; start() }
            onDispose { (drawable as? AnimatedImageDrawable)?.stop() }
        }
        AndroidView(
            factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
            update = { it.setImageDrawable(drawable) },
            modifier = modifier
        )
    } else {
        val bitmap by produceState(DividerPictures.get("${path.name}@$targetPx"), path, targetPx) {
            if (value == null) value = withContext(Dispatchers.IO) { runCatching { DividerPictures.load(path, targetPx) }.getOrNull() }
        }
        bitmap?.let {
            Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Fit, alignment = Alignment.BottomCenter, modifier = modifier)
        }
    }
}

/**
 * A 3D object on the shelf: always its snapshot, never the model itself, so it scrolls like a
 * picture. A placeholder if the snapshot is missing.
 */
@Composable
private fun ModelStandIn(kind: DividerKind.Model3D, modifier: Modifier) {
    val context = LocalContext.current
    val hasThumb = remember(kind.thumbnail) { ShelfDividerStore.pictureFile(context, kind.thumbnail).isFile }
    if (hasThumb) {
        DividerPicture(kind.thumbnail, animated = false, height = kind.heightDp.dp, modifier = modifier)
    } else {
        Box(
            modifier = modifier
                .background(PaperColors.CoverPaper, RoundedCornerShape(6.dp))
                .border(1.dp, PaperColors.Ink, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Outlined.ViewInAr, contentDescription = null, tint = PaperColors.Ink)
        }
    }
}

/**
 * A divider taken off the shelf to look at: it rises out at a bigger size. A 3D object can be
 * turned (drag) and zoomed (pinch); pictures play; boards show their finish up close.
 */
@Composable
fun DividerInspector(
    divider: ShelfDivider,
    onEdit: () -> Unit,
    onDismiss: () -> Unit,
    maxBayHeightDp: Int = MAX_DIVIDER_HEIGHT_DP,
    onResize: ((ShelfDivider) -> Unit)? = null
) {
    val rise = remember { Animatable(0.55f) }
    LaunchedEffect(Unit) { rise.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow)) }
    val model = divider.kind as? DividerKind.Model3D
    // A 3D object starts at the angle its shelf snapshot was taken from, so it lifts off seamlessly.
    var yaw by remember { mutableFloatStateOf(if (model != null) 20f else 0f) }
    var pitch by remember { mutableFloatStateOf(if (model != null) 8f else 0f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    val maxH = maxBayHeightDp.coerceIn(MIN_DIVIDER_HEIGHT_DP, MAX_DIVIDER_HEIGHT_DP)
    var shelfHeight by remember(divider.id, divider.kind.heightDp) {
        mutableFloatStateOf(divider.kind.heightDp.coerceIn(MIN_DIVIDER_HEIGHT_DP, maxH).toFloat())
    }
    // 3D: null while the engine starts, then whether the model could be drawn.
    var modelShown by remember { mutableStateOf<Boolean?>(null) }
    val context = LocalContext.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .padding(24.dp)
                .fillMaxWidth()
                .background(PaperColors.CoverPaper, RoundedCornerShape(12.dp))
                .border(1.5.dp, PaperColors.Ink, RoundedCornerShape(12.dp))
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp)
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, gestureZoom, _ ->
                            yaw = (yaw + pan.x * 0.5f) % 360f
                            if (model != null) pitch = (pitch + pan.y * 0.4f).coerceIn(-85f, 85f)
                            zoom = (zoom * gestureZoom).coerceIn(0.5f, 3f)
                        }
                    }
                    .graphicsLayer { scaleX = rise.value; scaleY = rise.value; alpha = rise.value },
                contentAlignment = Alignment.Center
            ) {
                if (model != null) {
                    // The snapshot holds the place until the first live frame is drawn.
                    if (modelShown != true) {
                        val fit = minOf(300f / model.heightDp, 280f / model.widthDp, 4f)
                        ShelfDividerView(divider, onTap = {}, scale = fit)
                    }
                    if (modelShown != false) {
                        DividerModelView(
                            model = ShelfDividerStore.pictureFile(context, model.file),
                            yawDegrees = yaw,
                            pitchDegrees = pitch,
                            zoom = zoom,
                            onLoaded = { modelShown = it },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else {
                    // As big as fits the stage, same proportions as on the shelf.
                    val fit = minOf(300f / divider.kind.heightDp, 280f / divider.kind.widthDp, 4f) * zoom
                    ShelfDividerView(divider, onTap = {}, scale = fit)
                }
            }
            Text(
                text = when {
                    model == null -> "Pinch to zoom."
                    modelShown == false -> "This model couldn't be drawn; the shelf keeps its snapshot."
                    else -> "Drag to spin it around, pinch to zoom."
                },
                fontFamily = PaperFonts.UiSans,
                fontSize = 12.sp,
                color = PaperColors.QuietText,
                textAlign = TextAlign.Center
            )
            if (onResize != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PaperColors.ReadingPage)
                        .border(1.dp, PaperColors.Ink)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "SHELF SIZE",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            letterSpacing = 0.8.sp,
                            color = PaperColors.QuietText
                        )
                        Text(
                            text = "${shelfHeight.toInt()} dp tall",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp,
                            color = PaperColors.Ink
                        )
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
                            fontSize = 15.sp,
                            color = PaperColors.Ink,
                            modifier = Modifier
                                .background(PaperColors.CoverPaper)
                                .border(1.dp, PaperColors.Ink)
                                .clickable {
                                    val next = (shelfHeight.toInt() - 6).coerceAtLeast(MIN_DIVIDER_HEIGHT_DP)
                                    shelfHeight = next.toFloat()
                                    onResize(divider.copy(kind = divider.kind.withHeightDp(next)))
                                }
                                .padding(horizontal = 9.dp, vertical = 2.dp)
                        )
                        Slider(
                            value = shelfHeight,
                            onValueChange = { v ->
                                shelfHeight = v
                                onResize(divider.copy(kind = divider.kind.withHeightDp(v.toInt())))
                            },
                            valueRange = MIN_DIVIDER_HEIGHT_DP.toFloat()..maxH.toFloat(),
                            colors = SliderDefaults.colors(thumbColor = PaperColors.Ink, activeTrackColor = PaperColors.Ink),
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "+",
                            fontFamily = PaperFonts.UiSans,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = PaperColors.Ink,
                            modifier = Modifier
                                .background(PaperColors.CoverPaper)
                                .border(1.dp, PaperColors.Ink)
                                .clickable {
                                    val next = (shelfHeight.toInt() + 6).coerceAtMost(maxH)
                                    shelfHeight = next.toFloat()
                                    onResize(divider.copy(kind = divider.kind.withHeightDp(next)))
                                }
                                .padding(horizontal = 9.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PaperButton(text = "Edit", icon = Icons.Outlined.Edit, onClick = onEdit)
                PaperButton(text = "Put Back", icon = Icons.Outlined.Check, tone = ButtonTone.PRIMARY, onClick = onDismiss)
            }
        }
    }
}
