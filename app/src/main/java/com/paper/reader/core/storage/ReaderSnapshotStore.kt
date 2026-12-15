package com.paper.reader.core.storage

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** How the reader laid out the screen in a snapshot; decides how the opening animation plays. */
enum class SnapshotLayout { PAGE, SPREAD, STRIP }

@Serializable
data class ReaderSnapshotInfo(
    val layout: SnapshotLayout,
    val rightToLeft: Boolean,
    /** The reader's screen size when the snapshot was taken, in pixels. */
    val screenWidth: Int,
    val screenHeight: Int,
    val takenAtEpochMillis: Long,
    /** Snapshots before [CURRENT_VERSION] guessed the two-page layout wrongly and are ignored. */
    val version: Int = 1
) {
    companion object {
        const val CURRENT_VERSION = 2
    }
}

class ReaderSnapshot(val image: Bitmap, val info: ReaderSnapshotInfo)

/** What the opening animation ended on, for the reader to show until its own first page is drawn. */
class ReaderHandoff(val targetKey: String, val image: Bitmap)

/**
 * Pictures of the reader screen as it was last seen, one per title and screen shape (a foldable's
 * inner and outer screens), so opening a book from the shelf can zoom straight into that page.
 * Keys are `c:<local chapter>` or `s:<server item>`.
 */
class ReaderSnapshotStore(private val dir: File) {
    companion object {
        // About a foldable's inner screen at 70%: sharp enough mid-zoom, quick to encode and decode.
        private const val MAX_LONG_SIDE_PX = 1600
        private const val JPEG_QUALITY = 88
        private const val MAX_FILES = 160
        /** A snapshot is used only when its shape matches the screen this closely. */
        private const val ASPECT_TOLERANCE = 0.04f
        /** Screens at least this wide for their height (a foldable's inner screen) get their own slot. */
        private const val WIDE_ASPECT = 0.7f
    }

    private val json = Json { ignoreUnknownKeys = true }

    private val _handoff = MutableStateFlow<ReaderHandoff?>(null)
    val handoff: StateFlow<ReaderHandoff?> = _handoff.asStateFlow()

    fun offerHandoff(targetKey: String, image: Bitmap) {
        _handoff.value = ReaderHandoff(targetKey, image)
    }

    /** The hand-off for [targetKey], removed so it is shown only once. */
    fun takeHandoff(targetKey: String): ReaderHandoff? {
        val current = _handoff.value ?: return null
        if (current.targetKey != targetKey) return null
        _handoff.value = null
        return current
    }

    /** Saves [screen]; the inner and outer screens of a foldable each keep their own snapshot. */
    suspend fun save(targetKey: String, screen: Bitmap, info: ReaderSnapshotInfo) =
        withContext(Dispatchers.IO) {
            runCatching {
                dir.mkdirs()
                val scale = MAX_LONG_SIDE_PX.toFloat() / max(screen.width, screen.height)
                val sized = if (scale < 1f) {
                    Bitmap.createScaledBitmap(
                        screen,
                        (screen.width * scale).roundToInt().coerceAtLeast(1),
                        (screen.height * scale).roundToInt().coerceAtLeast(1),
                        true
                    )
                } else screen
                val base = baseName(targetKey, wideScreen = screen.width >= screen.height * WIDE_ASPECT)
                writeAtomically(File(dir, "$base.jpg")) { sized.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
                writeAtomically(File(dir, "$base.json")) { it.write(json.encodeToString(info).toByteArray()) }
                if (sized !== screen) sized.recycle()
                trim()
            }
        }

    /**
     * The newest snapshot among [targetKeys] whose shape matches a [screenWidth]×[screenHeight]
     * screen, or null.
     */
    suspend fun load(targetKeys: List<String>, screenWidth: Int, screenHeight: Int): ReaderSnapshot? =
        withContext(Dispatchers.IO) {
            if (screenWidth <= 0 || screenHeight <= 0) return@withContext null
            val aspect = screenWidth.toFloat() / screenHeight
            val best = targetKeys.flatMap { key -> listOf(true, false).map { baseName(key, it) } }
                .mapNotNull { base ->
                    val info = runCatching {
                        json.decodeFromString<ReaderSnapshotInfo>(File(dir, "$base.json").readText())
                    }.getOrNull() ?: return@mapNotNull null
                    if (info.version < ReaderSnapshotInfo.CURRENT_VERSION) return@mapNotNull null
                    val shotAspect = info.screenWidth.toFloat() / info.screenHeight.coerceAtLeast(1)
                    if (abs(shotAspect - aspect) / aspect > ASPECT_TOLERANCE) return@mapNotNull null
                    base to info
                }
                .maxByOrNull { it.second.takenAtEpochMillis }
                ?: return@withContext null
            val image = runCatching { BitmapFactory.decodeFile(File(dir, "${best.first}.jpg").path) }.getOrNull()
                ?: return@withContext null
            ReaderSnapshot(image, best.second)
        }

    private fun baseName(targetKey: String, wideScreen: Boolean) =
        StoragePaths.sha256Hex("$targetKey|${if (wideScreen) "wide" else "narrow"}")

    private fun trim() {
        val shots = dir.listFiles { f -> f.name.endsWith(".jpg") }.orEmpty()
        if (shots.size <= MAX_FILES) return
        shots.sortedBy { it.lastModified() }.take(shots.size - MAX_FILES).forEach { shot ->
            shot.delete()
            File(dir, shot.name.removeSuffix(".jpg") + ".json").delete()
        }
    }

    private fun writeAtomically(file: File, write: (FileOutputStream) -> Unit) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        FileOutputStream(tmp).use(write)
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }
}
