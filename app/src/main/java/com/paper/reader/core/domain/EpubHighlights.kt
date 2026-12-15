package com.paper.reader.core.domain

import androidx.compose.ui.graphics.Color
import com.paper.reader.core.database.EpubHighlightDao
import com.paper.reader.core.database.EpubHighlightEntity
import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.OpenTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * E-ink-friendly highlight tints readable in both Light and Dark themes.
 */
enum class HighlightColor(
    val wireName: String,
    val label: String,
    val lightFill: Color,
    val darkFill: Color,
    val swatch: Color,
    val underline: Color
) {
    AMBER(
        wireName = "amber",
        label = "Amber",
        lightFill = Color(0x66E6B84C),
        darkFill = Color(0x5CE6B84C),
        swatch = Color(0xFFD9A32A),
        underline = Color(0xFFC28A14)
    ),
    APRICOT(
        wireName = "apricot",
        label = "Apricot",
        lightFill = Color(0x5CE68E4C),
        darkFill = Color(0x5CEB995C),
        swatch = Color(0xFFDD7E3B),
        underline = Color(0xFFC76B2A)
    ),
    ROSE(
        wireName = "rose",
        label = "Rose",
        lightFill = Color(0x4DC85A4A),
        darkFill = Color(0x5CE07262),
        swatch = Color(0xFFC25444),
        underline = Color(0xFFB34434)
    ),
    PINK(
        wireName = "pink",
        label = "Pink",
        lightFill = Color(0x52EC7EB2),
        darkFill = Color(0x5CF28FBC),
        swatch = Color(0xFFE068A0),
        underline = Color(0xFFCC538C)
    ),
    LAVENDER(
        wireName = "lavender",
        label = "Lavender",
        lightFill = Color(0x4D936CC4),
        darkFill = Color(0x5CA984DB),
        swatch = Color(0xFF8860BD),
        underline = Color(0xFF764EAD)
    ),
    SKY(
        wireName = "sky",
        label = "Sky",
        lightFill = Color(0x4D4B89C8),
        darkFill = Color(0x5C63A0DF),
        swatch = Color(0xFF3E7EC0),
        underline = Color(0xFF316DAC)
    ),
    TEAL(
        wireName = "teal",
        label = "Teal",
        lightFill = Color(0x4D2A7A6B),
        darkFill = Color(0x5C3FA896),
        swatch = Color(0xFF2A7A6B),
        underline = Color(0xFF2A7A6B)
    ),
    SAGE(
        wireName = "sage",
        label = "Sage",
        lightFill = Color(0x527EA35E),
        darkFill = Color(0x5C8FB56E),
        swatch = Color(0xFF6B8F4C),
        underline = Color(0xFF5D7F40)
    ),
    GRAPHITE(
        wireName = "graphite",
        label = "Graphite",
        lightFill = Color(0x407C7870),
        darkFill = Color(0x5C9C978E),
        swatch = Color(0xFF7A756D),
        underline = Color(0xFF67625B)
    );

    fun fillFor(isDark: Boolean): Color = if (isDark) darkFill else lightFill

    companion object {
        fun fromWire(value: String?): HighlightColor =
            entries.firstOrNull { it.wireName == value } ?: AMBER
    }
}

data class EpubHighlight(
    val id: String,
    val bookKey: String,
    val spineIndex: Int,
    val blockIndex: Int,
    val startOffset: Int,
    val endBlockIndex: Int = blockIndex,
    val endOffset: Int,
    val selectedText: String,
    val note: String?,
    val color: HighlightColor,
    val createdAt: Long,
    val updatedAt: Long
) {
    val hasNote: Boolean get() = !note.isNullOrBlank()
    val effectiveEndBlockIndex: Int get() = if (endBlockIndex >= blockIndex) endBlockIndex else blockIndex
}

fun EpubHighlightEntity.toDomain(): EpubHighlight = EpubHighlight(
    id = id,
    bookKey = bookKey,
    spineIndex = spineIndex,
    blockIndex = blockIndex,
    startOffset = startOffset,
    endBlockIndex = if (endBlockIndex >= blockIndex) endBlockIndex else blockIndex,
    endOffset = endOffset,
    selectedText = selectedText,
    note = note,
    color = HighlightColor.fromWire(color),
    createdAt = createdAt,
    updatedAt = updatedAt
)

fun EpubHighlight.toEntity(): EpubHighlightEntity = EpubHighlightEntity(
    id = id,
    bookKey = bookKey,
    spineIndex = spineIndex,
    blockIndex = blockIndex,
    startOffset = startOffset,
    endBlockIndex = effectiveEndBlockIndex,
    endOffset = endOffset,
    selectedText = selectedText,
    note = note,
    color = color.wireName,
    createdAt = createdAt,
    updatedAt = updatedAt
)

/**
 * Persists EPUB highlights and notes, and silently logs highlight/note counts into [readingLog]
 * for the Yearly Recap.
 */
class EpubHighlightRepository(
    private val dao: EpubHighlightDao,
    private val readingLog: ReadingLogRepository,
    private val scope: CoroutineScope
) {
    fun observeForBook(bookKey: String): Flow<List<EpubHighlight>> =
        dao.observeForBook(bookKey).map { rows -> rows.map { it.toDomain() } }

    /** All highlights created in `[startMs, endMs)`, for hidden Yearly Recap stats. */
    fun observeInRange(startMs: Long, endMs: Long): Flow<List<EpubHighlightEntity>> =
        dao.observeInRange(startMs, endMs)

    fun addHighlight(
        bookKey: String,
        logItemKey: String?,
        logMeta: ReadingLogMeta?,
        spineIndex: Int,
        blockIndex: Int,
        startOffset: Int,
        endBlockIndex: Int = blockIndex,
        endOffset: Int,
        selectedText: String,
        note: String? = null,
        color: HighlightColor = HighlightColor.AMBER,
        now: Long = System.currentTimeMillis()
    ): EpubHighlight {
        val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() }
        val highlight = EpubHighlight(
            id = UUID.randomUUID().toString(),
            bookKey = bookKey,
            spineIndex = spineIndex,
            blockIndex = blockIndex,
            startOffset = startOffset,
            endBlockIndex = maxOf(blockIndex, endBlockIndex),
            endOffset = endOffset,
            selectedText = selectedText,
            note = cleanNote,
            color = color,
            createdAt = now,
            updatedAt = now
        )
        scope.launch {
            dao.upsert(highlight.toEntity())
            if (logItemKey != null) {
                readingLog.recordAnnotation(
                    itemKey = logItemKey,
                    highlights = 1,
                    notes = if (cleanNote != null) 1 else 0,
                    meta = logMeta,
                    now = now
                )
            }
        }
        return highlight
    }

    fun updateNote(
        id: String,
        logItemKey: String?,
        logMeta: ReadingLogMeta?,
        note: String?,
        now: Long = System.currentTimeMillis()
    ) {
        val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() }
        scope.launch {
            val previous = dao.getById(id)
            dao.updateNote(id, cleanNote, now)
            // Only count a new note in stats when a highlight goes from no note -> has note.
            if (logItemKey != null && previous != null && previous.note.isNullOrBlank() && cleanNote != null) {
                readingLog.recordAnnotation(
                    itemKey = logItemKey,
                    highlights = 0,
                    notes = 1,
                    meta = logMeta,
                    now = now
                )
            }
        }
    }

    fun updateColor(id: String, color: HighlightColor, now: Long = System.currentTimeMillis()) {
        scope.launch {
            dao.updateColor(id, color.wireName, now)
        }
    }

    fun deleteHighlight(id: String) {
        scope.launch {
            dao.deleteById(id)
        }
    }

    companion object {
        /**
         * Stable book key shared between streamed and downloaded copies of the same server book so
         * highlights and notes survive downloading or re-opening from the server.
         */
        fun bookKeyFor(target: OpenTarget, chapter: ChapterModel?): String? = when (target) {
            is OpenTarget.StreamEpub -> "s:${target.serverItemId}"
            is OpenTarget.LocalChapter -> {
                val remote = chapter?.remoteId
                if (!remote.isNullOrBlank()) "s:$remote" else "c:${target.chapterId}"
            }
            else -> null
        }
    }
}
