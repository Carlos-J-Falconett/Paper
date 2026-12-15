package com.paper.reader.core.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray

/** Primary bookshelf id; existing single-bookshelf dividers automatically belong to it. */
const val DEFAULT_BOOKCASE_ID = "default"

/**
 * Something the reader stands on the bookshelf to mark a division. It belongs to a place on a
 * specific bookcase ([bookcaseId]), not to a book: shelf [shelf], [offsetDp] from the shelf's
 * left end. Books fill the shelves around it, and it stays there until the reader removes it.
 *
 * What it looks like is its [kind]: a board, a picture or GIF, or a 3D object, each with its own
 * size and drawing.
 */
@Serializable
data class ShelfDivider(
    val id: String,
    /** Shelf, counted from the top (0). */
    val shelf: Int,
    /** Distance of its left side from the shelf's left end. */
    val offsetDp: Int,
    val kind: DividerKind = DividerKind.Simple(),
    /** Which bookshelf this divider belongs to. */
    val bookcaseId: String = DEFAULT_BOOKCASE_ID,
    /**
     * Room between it and the books either side. Below zero the books reach into its edges (a
     * picture's empty margins), so they can almost touch what is drawn. Null: [DEFAULT_DIVIDER_SPACING_DP].
     */
    val spacingDp: Int? = null,
    /**
     * How far a picture or 3D object hangs down over the front of the shelf board and the name
     * strip under it (a figure sitting on the edge, vines draped over it). Boards always stand.
     */
    val overhangDp: Int = 0,
    /** A picture or 3D object standing in front of the books, taking no room on the shelf. */
    val inFront: Boolean = false
) {
    /** Room it takes on the shelf. */
    val widthDp: Int get() = kind.widthDp

    /** Pictures and 3D objects can hang over the shelf or stand in front of the books. */
    val canLeaveTheBay: Boolean get() = kind is DividerKind.Image || kind is DividerKind.Model3D

    /** [overhangDp] where it applies. */
    val effectiveOverhangDp: Int get() = if (canLeaveTheBay) overhangDp.coerceIn(0, MAX_DIVIDER_OVERHANG_DP) else 0

    /** [inFront] where it applies. */
    val standsInFront: Boolean get() = canLeaveTheBay && inFront

    /**
     * The space kept between it and the books when it is [displayWidthDp] wide: at most
     * [MAX_DIVIDER_SPACING_DP], and books reach in at most [MAX_DIVIDER_OVERLAP] of its width per side.
     */
    fun effectiveSpacingDp(displayWidthDp: Int): Int =
        (spacingDp ?: DEFAULT_DIVIDER_SPACING_DP)
            .coerceIn(-(displayWidthDp * MAX_DIVIDER_OVERLAP).toInt(), MAX_DIVIDER_SPACING_DP)

    /** Computes scaled `(widthDp, heightDp)` honoring [objectScale] while clamping safely inside [maxBayHeightDp]. */
    fun scaledSizeDp(objectScale: Float = 1f, maxBayHeightDp: Int = MAX_DIVIDER_HEIGHT_DP): Pair<Int, Int> {
        val safeScale = objectScale.coerceIn(MIN_OBJECT_SCALE, MAX_OBJECT_SCALE)
        val maxH = maxBayHeightDp.coerceAtLeast(MIN_DIVIDER_HEIGHT_DP)
        val rawH = (kind.heightDp * safeScale)
        val clampedH = rawH.coerceIn(MIN_DIVIDER_HEIGHT_DP.toFloat(), maxH.toFloat())
        val effectiveScale = if (kind.heightDp > 0) clampedH / kind.heightDp.toFloat() else safeScale
        val scaledW = (kind.widthDp * effectiveScale).toInt().coerceAtLeast(6)
        return scaledW to clampedH.toInt()
    }
}

/** The space beside a divider unless the reader sets their own. */
const val DEFAULT_DIVIDER_SPACING_DP = 3
const val MAX_DIVIDER_SPACING_DP = 32
/** Books may reach this share of a divider's width into each of its sides (a picture's empty edges). */
const val MAX_DIVIDER_OVERLAP = 0.45f
/** Down over the shelf board (24 dp) and the name strip (22 dp) under it, no further. */
const val MAX_DIVIDER_OVERHANG_DP = 46

/** Tallest a divider/object can stand on a showcase shelf (standard bay is 146 dp, showcase bay is 172 dp). */
const val MAX_DIVIDER_HEIGHT_DP = 166
const val MIN_DIVIDER_HEIGHT_DP = 24
const val MIN_OBJECT_SCALE = 0.50f
const val MAX_OBJECT_SCALE = 1.50f

/**
 * What a divider is. Each kind has its own size on the shelf and its own drawing
 * (`ShelfDividerView`); a kind this version doesn't know is skipped when loading.
 */
@Serializable
sealed interface DividerKind {
    val widthDp: Int
    val heightDp: Int

    /** Its picture file (images, GIFs, 3D models), kept in the divider folder; none for boards. */
    val file: String? get() = null

    /** A plain painted board in one of the [DividerColor]s, with an optional label down it. */
    @Serializable
    @SerialName("simple")
    data class Simple(
        val color: DividerColor = DividerColor.INK,
        val label: String? = null,
        val customHeightDp: Int = BOARD_HEIGHT_DP,
        val widthScale: Float = 1f
    ) : DividerKind {
        override val widthDp: Int
            get() = ((if (label.isNullOrBlank()) 9 else 18) * widthScale.coerceIn(0.6f, 2.2f)).toInt().coerceIn(6, 48)
        override val heightDp: Int get() = customHeightDp.coerceIn(MIN_DIVIDER_HEIGHT_DP, MAX_DIVIDER_HEIGHT_DP)
    }

    /** A board of wood or metal ([DividerMaterial]), with an optional label down it. */
    @Serializable
    @SerialName("material")
    data class Material(
        val material: DividerMaterial = DividerMaterial.OAK,
        val label: String? = null,
        val customHeightDp: Int = BOARD_HEIGHT_DP,
        val widthScale: Float = 1f
    ) : DividerKind {
        override val widthDp: Int
            get() = ((if (label.isNullOrBlank()) 12 else 20) * widthScale.coerceIn(0.6f, 2.2f)).toInt().coerceIn(8, 54)
        override val heightDp: Int get() = customHeightDp.coerceIn(MIN_DIVIDER_HEIGHT_DP, MAX_DIVIDER_HEIGHT_DP)
    }

    /**
     * A picture standing on the shelf (a flower, a figure…), sized by the picture itself: the
     * reader picks its [heightDp] and the width follows the picture's [aspect] (width / height).
     * [animated] pictures (GIF, animated WebP) keep playing.
     */
    @Serializable
    @SerialName("image")
    data class Image(
        override val file: String,
        val aspect: Float,
        override val heightDp: Int,
        val animated: Boolean = false
    ) : DividerKind {
        override val widthDp: Int get() = (heightDp * aspect).toInt().coerceAtLeast(6)
    }

    /**
     * A 3D object (a GLB file) standing on the shelf. On the shelf it is only its [thumbnail], a
     * snapshot taken once when the file was picked, so a shelf full of them costs no more than
     * pictures; the model itself is drawn only when the reader long-presses it to turn it around.
     * Sized like a picture: the reader picks [heightDp], the width follows the snapshot's [aspect].
     */
    @Serializable
    @SerialName("model3d")
    data class Model3D(
        override val file: String,
        val thumbnail: String,
        val aspect: Float,
        override val heightDp: Int
    ) : DividerKind {
        override val widthDp: Int get() = (heightDp * aspect).toInt().coerceAtLeast(6)
    }

    companion object {
        const val BOARD_HEIGHT_DP = 128
    }
}

/** Returns a copy of this [DividerKind] resized to [newHeightDp] (clamped to valid shelf limits). */
fun DividerKind.withHeightDp(newHeightDp: Int): DividerKind {
    val h = newHeightDp.coerceIn(MIN_DIVIDER_HEIGHT_DP, MAX_DIVIDER_HEIGHT_DP)
    return when (this) {
        is DividerKind.Simple -> copy(customHeightDp = h)
        is DividerKind.Material -> copy(customHeightDp = h)
        is DividerKind.Image -> copy(heightDp = h)
        is DividerKind.Model3D -> copy(heightDp = h)
    }
}

/** Wood and metal boards for [DividerKind.Material]. */
@Serializable
enum class DividerMaterial(val displayName: String, val isMetal: Boolean) {
    OAK("Oak", false),
    WALNUT("Walnut", false),
    EBONY("Ebony", false),
    STEEL("Steel", true),
    BRASS("Brass", true),
    COPPER("Copper", true)
}

/** Board colors for a [DividerKind.Simple], named after the Paper palette tokens they use. */
@Serializable
enum class DividerColor(val displayName: String) {
    INK("Ink"),
    PAPER("Paper"),
    TEAL("Teal"),
    RUST("Rust"),
    OCHRE("Ochre"),
    SAGE("Sage"),
    SKY("Sky"),
    ROSE("Rose")
}

/** A picture's natural height on the shelf: its own size, kept between the shelf's limits. */
fun naturalDividerHeightDp(pxHeight: Int, density: Float): Int =
    (pxHeight / density.coerceAtLeast(1f)).toInt().coerceIn(MIN_DIVIDER_HEIGHT_DP, 110)

/**
 * Whether a file starting with [head] is a GLB (binary glTF 2.0): the only 3D format dividers take,
 * since it is one compact file the 3D viewer loads directly. Text glTF, OBJ and the rest are refused.
 */
fun isGlb(head: ByteArray): Boolean =
    head.size >= 8 &&
        head[0] == 'g'.code.toByte() && head[1] == 'l'.code.toByte() &&
        head[2] == 'T'.code.toByte() && head[3] == 'F'.code.toByte() &&
        head[4] == 2.toByte() && head[5] == 0.toByte() && head[6] == 0.toByte() && head[7] == 0.toByte()

object ShelfDividerCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(dividers: List<ShelfDivider>): String = json.encodeToString(dividers)

    /** Dividers this version can't read (a future kind, a damaged entry) are skipped, not the rest. */
    fun decode(text: String?): List<ShelfDivider> {
        if (text.isNullOrBlank()) return emptyList()
        val items = runCatching { json.parseToJsonElement(text).jsonArray }.getOrNull() ?: return emptyList()
        return items.mapNotNull { runCatching { json.decodeFromJsonElement(ShelfDivider.serializer(), it) }.getOrNull() }
    }
}
