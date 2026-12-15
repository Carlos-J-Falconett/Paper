package com.paper.reader.feature.shelf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.paper.reader.core.domain.DividerKind
import com.paper.reader.core.domain.ShelfDivider
import com.paper.reader.core.domain.MAX_DIVIDER_HEIGHT_DP
import com.paper.reader.core.domain.MIN_DIVIDER_HEIGHT_DP
import com.paper.reader.core.domain.ShelfDividerCodec
import com.paper.reader.core.domain.isGlb
import com.paper.reader.core.domain.naturalDividerHeightDp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * The reader's [ShelfDivider]s, kept in the `paper_ui` preferences and shared by every screen.
 * Their pictures, GLB models and model snapshots live in `files/shelf_dividers/`; a file no
 * divider uses any more is deleted.
 */
object ShelfDividerStore {
    private const val KEY = "shelfDividers"
    /** Largest picture accepted (a long GIF can be big, but not this big). */
    private const val MAX_PICTURE_BYTES = 25L * 1024 * 1024
    @Volatile private var state: MutableStateFlow<List<ShelfDivider>>? = null

    fun flow(context: Context): StateFlow<List<ShelfDivider>> = state ?: synchronized(this) {
        state ?: MutableStateFlow(ShelfDividerCodec.decode(prefs(context).getString(KEY, null))).also {
            state = it
            sweep(context, it.value)
        }
    }

    fun newId(): String = UUID.randomUUID().toString()

    /** Stands [divider] on the shelf. */
    fun add(context: Context, divider: ShelfDivider) = save(context, current(context) + divider)

    fun update(context: Context, divider: ShelfDivider) =
        save(context, current(context).map { if (it.id == divider.id) divider else it })

    fun remove(context: Context, id: String) = save(context, current(context).filterNot { it.id == id })

    /** Removes every divider belonging to a deleted bookshelf. */
    fun removeForBookcase(context: Context, bookcaseId: String) =
        save(context, current(context).filterNot { it.bookcaseId == bookcaseId })

    /** A picture picked for a divider that was then not used: deleted unless a divider has it. */
    fun discard(context: Context, kind: DividerKind) {
        val used = current(context).flatMap { pictures(it.kind) }.toSet()
        pictures(kind).filterNot { it in used }.forEach { File(dir(context), it).delete() }
    }

    fun pictureFile(context: Context, name: String): File = File(dir(context), name)

    /**
     * Copies a picked picture into the divider folder and returns it as an [DividerKind.Image]
     * at its natural size, or null if it isn't a picture this phone can show.
     */
    suspend fun importPicture(context: Context, uri: Uri): DividerKind.Image? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val head = resolver.openInputStream(uri)?.use { input -> ByteArray(32).let { b -> b.copyOf(input.read(b).coerceAtLeast(0)) } } ?: return@runCatching null
            val animated = isAnimated(head)
            val ext = when {
                head.startsWith("GIF8") -> "gif"
                head.size > 12 && String(head, 8, 4, Charsets.US_ASCII) == "WEBP" -> "webp"
                head.size > 4 && head[1] == 'P'.code.toByte() && head[2] == 'N'.code.toByte() -> "png"
                else -> "jpg"
            }
            val out = File(dir(context), "${newId()}.$ext")
            var copied = 0L
            resolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        copied += n
                        if (copied > MAX_PICTURE_BYTES) error("too big")
                        output.write(buf, 0, n)
                    }
                }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(out.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                out.delete()
                return@runCatching null
            }
            DividerKind.Image(
                file = out.name,
                aspect = bounds.outWidth.toFloat() / bounds.outHeight,
                heightDp = naturalDividerHeightDp(bounds.outHeight, context.resources.displayMetrics.density),
                animated = animated
            )
        }.getOrNull()
    }

    /** Why a picked 3D file was refused, for the dialog to say. */
    enum class ModelProblem(val message: String) {
        NOT_GLB("Only GLB files (binary glTF) can be used for 3D objects."),
        TOO_BIG("That model is bigger than 25 MB."),
        UNREADABLE("That GLB file couldn't be drawn.")
    }

    /**
     * Copies a picked GLB into the divider folder and takes the snapshot the shelf shows, or says
     * why it can't be used. The model is drawn this once; the shelf only ever shows the snapshot.
     */
    suspend fun importModel(context: Context, uri: Uri): Result<DividerKind.Model3D> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val head = runCatching {
            resolver.openInputStream(uri)?.use { input -> ByteArray(12).let { b -> b.copyOf(input.read(b).coerceAtLeast(0)) } }
        }.getOrNull()
        if (head == null || !isGlb(head)) return@withContext Result.failure(ModelError(ModelProblem.NOT_GLB))
        val id = newId()
        val out = File(dir(context), "$id.glb")
        val thumb = File(dir(context), "$id.png")
        try {
            var copied = 0L
            resolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        copied += n
                        if (copied > MAX_PICTURE_BYTES) throw ModelError(ModelProblem.TOO_BIG)
                        output.write(buf, 0, n)
                    }
                }
            } ?: throw ModelError(ModelProblem.UNREADABLE)
            val shot = ModelSnapshot.take(out) ?: throw ModelError(ModelProblem.UNREADABLE)
            thumb.outputStream().use { shot.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            shot.bitmap.recycle()
            Result.success(
                DividerKind.Model3D(
                    file = out.name,
                    thumbnail = thumb.name,
                    aspect = shot.aspect,
                    heightDp = DEFAULT_MODEL_HEIGHT_DP.coerceAtMost((MAX_DIVIDER_HEIGHT_DP * 2 / shot.aspect).toInt()).coerceAtLeast(MIN_DIVIDER_HEIGHT_DP)
                )
            )
        } catch (e: Throwable) {
            out.delete()
            thumb.delete()
            Result.failure(e as? ModelError ?: ModelError(ModelProblem.UNREADABLE))
        }
    }

    class ModelError(val problem: ModelProblem) : Exception(problem.message)

    /** A new 3D object's height on the shelf, before the reader resizes it. */
    private const val DEFAULT_MODEL_HEIGHT_DP = 96

    private fun ByteArray.startsWith(text: String) =
        size >= text.length && String(this, 0, text.length, Charsets.US_ASCII) == text

    /** GIFs, and WebPs carrying an animation chunk, play on the shelf. */
    private fun isAnimated(head: ByteArray): Boolean =
        head.startsWith("GIF8") ||
            (head.size >= 32 && String(head, 8, 4, Charsets.US_ASCII) == "WEBP" &&
                String(head, 12, 4, Charsets.US_ASCII) == "VP8X" && (head[20].toInt() and 0x02) != 0)

    private fun current(context: Context) = flow(context).value

    private fun save(context: Context, dividers: List<ShelfDivider>) {
        val before = current(context)
        prefs(context).edit().putString(KEY, ShelfDividerCodec.encode(dividers)).apply()
        (flow(context) as MutableStateFlow).value = dividers
        // Pictures the change left unused.
        val kept = dividers.flatMap { pictures(it.kind) }.toSet()
        before.flatMap { pictures(it.kind) }.filterNot { it in kept }.forEach { File(dir(context), it).delete() }
    }

    private fun pictures(kind: DividerKind): List<String> =
        listOfNotNull(kind.file, (kind as? DividerKind.Model3D)?.thumbnail)

    /** Pictures left behind (an app stopped mid-choice): removed once, when the dividers load. */
    private fun sweep(context: Context, dividers: List<ShelfDivider>) {
        val kept = dividers.flatMap { pictures(it.kind) }.toSet()
        dir(context).listFiles()?.filter { it.name !in kept }?.forEach { it.delete() }
    }

    private fun dir(context: Context) = File(context.applicationContext.filesDir, "shelf_dividers").apply { mkdirs() }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("paper_ui", Context.MODE_PRIVATE)
}
