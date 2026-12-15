package com.paper.reader.feature.recap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.ByteBuffer
import java.nio.ByteOrder

/*
 * The recap cards are the "Celestial cards" models (glTF binaries in assets/recap/cards): a thin
 * two-sided card, its "Art" side (a celestial body and its name) shown face down, its "Blank"
 * side (cream, ink-bordered) turned up with the stat written on it. Both sides are unlit
 * textures, so the card's 3D turn is drawn with Compose's perspective layer rather than a
 * separate 3D view per card; the textures and proportions come straight from the model files,
 * so replacing or adding a .glb changes the deck.
 */

/** One card model as read from its .glb: its name, its two sides' PNG bytes, and its size in metres. */
internal class GlbCardModel(
    val name: String,
    private val bin: ByteArray,
    private val art: IntRange,
    private val blank: IntRange,
    val widthMetres: Float,
    val heightMetres: Float
) {
    val aspect: Float get() = heightMetres / widthMetres

    fun artPng(): Pair<Int, Int> = art.first to (art.last - art.first + 1)
    fun blankPng(): Pair<Int, Int> = blank.first to (blank.last - blank.first + 1)
    fun bytes(): ByteArray = bin

    companion object {
        private const val MAGIC = 0x46546C67 // "glTF"
        private const val JSON_CHUNK = 0x4E4F534A
        private const val BIN_CHUNK = 0x004E4942

        /**
         * Reads a card from a glTF binary: the base-colour textures of its "Art" and "Blank"
         * materials (or the first two materials, if they're named otherwise) and its extent.
         */
        fun parse(bytes: ByteArray): GlbCardModel {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(buf.int == MAGIC) { "not a glTF binary" }
            buf.int; buf.int // version, length
            var json: JsonObject? = null
            var binStart = -1
            while (buf.remaining() >= 8) {
                val length = buf.int
                val type = buf.int
                val start = buf.position()
                when (type) {
                    JSON_CHUNK -> json = Json.parseToJsonElement(String(bytes, start, length, Charsets.UTF_8)).jsonObject
                    BIN_CHUNK -> binStart = start
                }
                buf.position(start + length)
            }
            val gltf = requireNotNull(json) { "no glTF JSON chunk" }
            require(binStart >= 0) { "no binary chunk" }

            val materials = gltf["materials"]!!.jsonArray.map { it.jsonObject }
            fun material(name: String, fallback: Int) =
                materials.indexOfFirst { it["name"]?.jsonPrimitive?.content.equals(name, ignoreCase = true) }
                    .takeIf { it >= 0 } ?: fallback
            fun imageRange(material: Int): IntRange {
                val texture = materials[material]["pbrMetallicRoughness"]!!.jsonObject["baseColorTexture"]!!.jsonObject["index"]!!.jsonPrimitive.int
                val image = gltf["textures"]!!.jsonArray[texture].jsonObject["source"]!!.jsonPrimitive.int
                val view = gltf["images"]!!.jsonArray[image].jsonObject["bufferView"]!!.jsonPrimitive.int
                val bv = gltf["bufferViews"]!!.jsonArray[view].jsonObject
                val offset = binStart + (bv["byteOffset"]?.jsonPrimitive?.int ?: 0)
                return offset until offset + bv["byteLength"]!!.jsonPrimitive.int
            }

            // The card's extent: the largest POSITION bounds among its meshes.
            var w = 0f
            var h = 0f
            val accessors = gltf["accessors"]!!.jsonArray
            for (mesh in gltf["meshes"]!!.jsonArray) for (prim in mesh.jsonObject["primitives"]!!.jsonArray) {
                val pos = accessors[prim.jsonObject["attributes"]!!.jsonObject["POSITION"]!!.jsonPrimitive.int].jsonObject
                val min = pos["min"] as JsonArray
                val max = pos["max"] as JsonArray
                w = maxOf(w, max[0].jsonPrimitive.float - min[0].jsonPrimitive.float)
                h = maxOf(h, max[1].jsonPrimitive.float - min[1].jsonPrimitive.float)
            }
            val name = gltf["nodes"]?.jsonArray?.firstOrNull()?.jsonObject?.get("name")?.jsonPrimitive?.content.orEmpty()
            return GlbCardModel(name, bytes, imageRange(material("Art", 0)), imageRange(material("Blank", 1)), w, h)
        }
    }
}

/** The bundled deck: card models by file name, decoded textures cached by size. */
internal object CelestialDeck {
    private const val DIR = "recap/cards"

    @Volatile private var files: List<String>? = null
    private val models = HashMap<String, GlbCardModel>()
    private val images = object : LruCache<String, Bitmap>(40 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    fun files(context: Context): List<String> = files ?: synchronized(this) {
        files ?: (context.assets.list(DIR)?.filter { it.endsWith(".glb") }?.sorted().orEmpty()).also { files = it }
    }

    /** The card for [index] (wrapping round the deck). */
    fun fileAt(context: Context, index: Int): String? {
        val all = files(context)
        return if (all.isEmpty()) null else all[Math.floorMod(index, all.size)]
    }

    /** The card whose file name contains [hint] (e.g. "supernova"), else the card at [fallback]. */
    fun fileFor(context: Context, hint: String, fallback: Int): String? =
        files(context).firstOrNull { hint in it } ?: fileAt(context, fallback)

    private fun model(context: Context, file: String): GlbCardModel = synchronized(models) {
        models.getOrPut(file) { GlbCardModel.parse(context.assets.open("$DIR/$file").use { it.readBytes() }) }
    }

    /**
     * One side of [file] decoded for about [widthPx] pixels across (halving the 800 px source while
     * it stays at least that wide). The blank side is shared by every card, so it's cached once.
     */
    fun side(context: Context, file: String, art: Boolean, widthPx: Int): ImageBitmap? = runCatching {
        val m = model(context, file)
        val (offset, length) = if (art) m.artPng() else m.blankPng()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(m.bytes(), offset, length, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= widthPx.coerceAtLeast(1)) sample *= 2
        val key = "${if (art) file else "blank"}@$sample"
        (images.get(key) ?: BitmapFactory.decodeByteArray(m.bytes(), offset, length, BitmapFactory.Options().apply { inSampleSize = sample })
            ?.also { images.put(key, it) })?.asImageBitmap()
    }.getOrNull()
}

/** Which celestial card each monthly recap card wears, by what it tells. */
internal fun celestialHintFor(kind: String): String = when (kind) {
    "FAVORITE_STORY" -> "the-star"
    "BIGGEST_DAY" -> "solar-system"
    "NEW_RECORD" -> "supernova"
    "BEST_EFFORT" -> "red-giant"
    "FASTEST_CHAPTER" -> "comet"
    "LONGEST_FOCUS" -> "black-hole"
    "READER_PERSONA" -> "the-moon"
    "STREAK" -> "constellation"
    else -> "spiral-galaxy"
}

@Immutable
internal data class CelestialCardRef(val file: String?)

@Composable
internal fun rememberCelestialCard(index: Int): CelestialCardRef {
    val context = LocalContext.current
    return remember(index) { CelestialCardRef(CelestialDeck.fileAt(context, index)) }
}

@Composable
internal fun rememberCelestialCard(hint: String, fallback: Int): CelestialCardRef {
    val context = LocalContext.current
    return remember(hint, fallback) { CelestialCardRef(CelestialDeck.fileFor(context, hint, fallback)) }
}

@Composable
private fun rememberSide(card: CelestialCardRef, art: Boolean, widthPx: Int): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    val file = card.file ?: return null
    val image by produceState<ImageBitmap?>(null, file, art, widthPx) {
        value = withContext(Dispatchers.IO) { CelestialDeck.side(context, file, art, widthPx) }
    }
    return image
}

private val CardCorners = RoundedCornerShape(8.dp)

/** The card face down: its celestial art. */
@Composable
internal fun CelestialBack(card: CelestialCardRef) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val px = with(LocalDensity.current) { maxWidth.roundToPx() }
        val art = rememberSide(card, art = true, widthPx = px)
        if (art != null) {
            Image(art, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        } else {
            Box(Modifier.fillMaxSize().background(RecapInk, CardCorners))
        }
    }
}

/** The card turned up: its blank cream side with [content] written inside the ink border. */
@Composable
internal fun CelestialBlankFace(card: CelestialCardRef, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val px = with(LocalDensity.current) { maxWidth.roundToPx() }
        val blank = rememberSide(card, art = false, widthPx = px)
        if (blank != null) {
            Image(blank, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        } else {
            Box(Modifier.fillMaxSize().background(CardPaper, CardCorners).border(1.5.dp, RecapInk, CardCorners))
        }
        Box(Modifier.fillMaxSize().padding(horizontal = maxWidth * 0.09f, vertical = maxWidth * 0.1f)) { content() }
    }
}

/**
 * Lets a card be tilted in depth by dragging across it, up to [maxDegrees] each way, and springs it
 * back flat on release: the card is a 3D object, and this is how you look at it.
 */
internal fun Modifier.tiltable(maxDegrees: Float = 20f): Modifier = composed {
    val tiltX = remember { Animatable(0f) }
    val tiltY = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    this
        .pointerInput(Unit) {
            detectDragGestures(
                onDragEnd = { scope.launch { tiltX.animateTo(0f, spring(0.45f)) }; scope.launch { tiltY.animateTo(0f, spring(0.45f)) } },
                onDragCancel = { scope.launch { tiltX.snapTo(0f) }; scope.launch { tiltY.snapTo(0f) } }
            ) { change, drag ->
                change.consume()
                scope.launch { tiltY.snapTo((tiltY.value + drag.x / size.width * 60f).coerceIn(-maxDegrees, maxDegrees)) }
                scope.launch { tiltX.snapTo((tiltX.value - drag.y / size.height * 60f).coerceIn(-maxDegrees, maxDegrees)) }
            }
        }
        .graphicsLayer {
            rotationX = tiltX.value
            rotationY = tiltY.value
            cameraDistance = 14f * density
        }
}
