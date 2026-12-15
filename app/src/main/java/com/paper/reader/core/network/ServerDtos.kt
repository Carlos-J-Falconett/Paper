package com.paper.reader.core.network

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant

/**
 * Decodes JSON numbers OR numeric strings (e.g. `12`, `12.5`, `"12"`, `"12.5"`, `null`) into Double?.
 */
object FlexibleDoubleSerializer : KSerializer<Double?> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexibleDouble", PrimitiveKind.STRING)

    @OptIn(ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: Double?) {
        if (value == null) encoder.encodeNull() else encoder.encodeDouble(value)
    }

    override fun deserialize(decoder: Decoder): Double? {
        val jsonDecoder = decoder as? JsonDecoder
            ?: return runCatching { decoder.decodeDouble() }.getOrNull()
        val element = jsonDecoder.decodeJsonElement()
        val primitive = element as? JsonPrimitive ?: return null
        val content = primitive.contentOrNull?.trim() ?: return null
        if (content.isEmpty() || content.equals("null", ignoreCase = true)) return null
        return primitive.doubleOrNull ?: content.toDoubleOrNull()
    }
}

/**
 * Decodes JSON ints, floats, numeric strings, or nulls into Int?.
 */
object FlexibleIntSerializer : KSerializer<Int?> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexibleInt", PrimitiveKind.STRING)

    @OptIn(ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: Int?) {
        if (value == null) encoder.encodeNull() else encoder.encodeInt(value)
    }

    override fun deserialize(decoder: Decoder): Int? {
        val jsonDecoder = decoder as? JsonDecoder
            ?: return runCatching { decoder.decodeInt() }.getOrNull()
        val element = jsonDecoder.decodeJsonElement()
        val primitive = element as? JsonPrimitive ?: return null
        val content = primitive.contentOrNull?.trim() ?: return null
        if (content.isEmpty() || content.equals("null", ignoreCase = true)) return null
        return primitive.intOrNull
            ?: primitive.doubleOrNull?.toInt()
            ?: content.toDoubleOrNull()?.toInt()
    }
}

/**
 * Decodes epoch seconds from Long, Double/float (e.g. Python `time.time()`), numeric string,
 * ISO-8601 Instant string (e.g. `"2026-11-27T05:00:00Z"`), or null into Long?.
 */
object FlexibleEpochSecondsSerializer : KSerializer<Long?> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexibleEpochSeconds", PrimitiveKind.STRING)

    @OptIn(ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: Long?) {
        if (value == null) encoder.encodeNull() else encoder.encodeLong(value)
    }

    override fun deserialize(decoder: Decoder): Long? {
        val jsonDecoder = decoder as? JsonDecoder
            ?: return runCatching { decoder.decodeLong() }.getOrNull()
        val element = jsonDecoder.decodeJsonElement()
        val primitive = element as? JsonPrimitive ?: return null
        val content = primitive.contentOrNull?.trim() ?: return null
        if (content.isEmpty() || content.equals("null", ignoreCase = true)) return null
        primitive.longOrNull?.let { return it }
        primitive.doubleOrNull?.let { return it.toLong() }
        content.toDoubleOrNull()?.let { return it.toLong() }
        return runCatching { Instant.parse(content).epochSecond }.getOrNull()
    }
}

/**
 * Decodes booleans, `"true"`/`"false"`, `"yes"`/`"no"`, `1`/`0`, or null into Boolean?.
 */
object FlexibleBooleanSerializer : KSerializer<Boolean?> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexibleBoolean", PrimitiveKind.STRING)

    @OptIn(ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: Boolean?) {
        if (value == null) encoder.encodeNull() else encoder.encodeBoolean(value)
    }

    override fun deserialize(decoder: Decoder): Boolean? {
        val jsonDecoder = decoder as? JsonDecoder
            ?: return runCatching { decoder.decodeBoolean() }.getOrNull()
        val element = jsonDecoder.decodeJsonElement()
        val primitive = element as? JsonPrimitive ?: return null
        primitive.booleanOrNull?.let { return it }
        val content = primitive.contentOrNull?.trim()?.lowercase() ?: return null
        return when (content) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
    }
}

/**
 * Flexible `pages` field decoder for `/api/items/{id}/manifest`:
 * - Array of page objects (with optional `index`, `name`, `width`/`w`, `height`/`h`)
 * - Array of plain filename strings (`["001.jpg", "002.jpg"]`)
 * - Integer count (`22`) -> synthesizes 22 default-ratio pages
 * - `null` -> `null`
 */
object FlexibleManifestPagesSerializer : KSerializer<List<ManifestPageDto>?> {
    private val delegate = ListSerializer(ManifestPageDto.serializer())
    override val descriptor: SerialDescriptor = delegate.descriptor

    @OptIn(ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: List<ManifestPageDto>?) {
        if (value == null) encoder.encodeNull() else delegate.serialize(encoder, value)
    }

    override fun deserialize(decoder: Decoder): List<ManifestPageDto>? {
        val jsonDecoder = decoder as? JsonDecoder ?: return delegate.deserialize(decoder)
        val element = jsonDecoder.decodeJsonElement()
        return when (element) {
            is JsonNull -> null
            is JsonPrimitive -> {
                val count = element.intOrNull ?: element.contentOrNull?.toIntOrNull() ?: return null
                if (count <= 0) emptyList() else List(count) { idx -> ManifestPageDto(index = idx) }
            }
            is JsonArray -> {
                element.mapIndexedNotNull { arrayIdx, item ->
                    when (item) {
                        is JsonObject -> {
                            val idx = item.flexInt("index") ?: item.flexInt("page") ?: arrayIdx
                            val name = item.flexString("name") ?: item.flexString("file")
                            val w = item.flexDouble("width") ?: item.flexDouble("w")
                            val h = item.flexDouble("height") ?: item.flexDouble("h")
                            ManifestPageDto(index = idx, name = name, width = w, height = h)
                        }
                        is JsonPrimitive -> {
                            val name = item.contentOrNull
                            ManifestPageDto(index = arrayIdx, name = name)
                        }
                        else -> null
                    }
                }
            }
            else -> null
        }
    }

    private fun JsonObject.flexString(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.flexInt(key: String): Int? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.intOrNull ?: p.doubleOrNull?.toInt() ?: p.contentOrNull?.trim()?.toDoubleOrNull()?.toInt()
    }

    private fun JsonObject.flexDouble(key: String): Double? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.doubleOrNull ?: p.contentOrNull?.trim()?.toDoubleOrNull()
    }
}

object FlexibleNonNullLongSerializer : KSerializer<Long> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexibleNonNullLong", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Long) = encoder.encodeLong(value)

    override fun deserialize(decoder: Decoder): Long =
        FlexibleEpochSecondsSerializer.deserialize(decoder) ?: 0L
}

object FlexibleNonNullBooleanSerializer : KSerializer<Boolean> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexibleNonNullBoolean", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Boolean) = encoder.encodeBoolean(value)

    override fun deserialize(decoder: Decoder): Boolean =
        FlexibleBooleanSerializer.deserialize(decoder) ?: false
}

@Serializable
data class FeedResponseDto(
    val items: List<FeedItemDto> = emptyList(),
    @SerialName("next_since")
    @Serializable(with = FlexibleNonNullLongSerializer::class)
    val nextSince: Long = 0L,
    @Serializable(with = FlexibleNonNullBooleanSerializer::class)
    val more: Boolean = false
)

@Serializable
data class FeedItemDto(
    val id: String,
    val library: String = "",
    val kind: String = "book",
    @SerialName("rel_path")
    val relPath: String = "",
    @SerialName("series_id")
    val seriesId: String? = null,
    @Serializable(with = FlexibleNonNullLongSerializer::class)
    val size: Long = 0L,
    @Serializable(with = FlexibleNonNullBooleanSerializer::class)
    val deleted: Boolean = false,
    @SerialName("renamed_to")
    val renamedTo: String? = null,
    @Serializable(with = FlexibleEpochSecondsSerializer::class)
    val seq: Long? = null,
    val read: String? = null,
    val meta: FeedItemMetaDto? = null,
    @Serializable(with = FlexibleBooleanSerializer::class)
    val flagged: Boolean? = null,
    @SerialName("flag_reason")
    val flagReason: String? = null,
    @Serializable(with = FlexibleEpochSecondsSerializer::class)
    @SerialName("flagged_at")
    val flaggedAt: Long? = null
)

@Serializable
data class FeedItemMetaDto(
    val title: String? = null,
    val author: String? = null,
    val format: String? = null,
    val series: String? = null,
    @Serializable(with = FlexibleDoubleSerializer::class)
    val number: Double? = null,
    @SerialName("number_type")
    val numberType: String? = null,
    @Serializable(with = FlexibleDoubleSerializer::class)
    val volume: Double? = null,
    @SerialName("chapter_title")
    val chapterTitle: String? = null,
    @Serializable(with = FlexibleIntSerializer::class)
    val pages: Int? = null,
    @Serializable(with = FlexibleBooleanSerializer::class)
    val flagged: Boolean? = null,
    @SerialName("flag_reason")
    val flagReason: String? = null,
    @Serializable(with = FlexibleEpochSecondsSerializer::class)
    @SerialName("flagged_at")
    val flaggedAt: Long? = null
)

@Serializable
data class FlagRequestDto(
    val flagged: Boolean = true,
    val reason: String? = null,
    val note: String? = null
)

@Serializable
data class ServerFlagEntryDto(
    @SerialName("item_id")
    val itemId: String? = null,
    @SerialName("id")
    val idFallback: String? = null,
    val reason: String? = null,
    val note: String? = null,
    @SerialName("flagged_at")
    @Serializable(with = FlexibleEpochSecondsSerializer::class)
    val flaggedAt: Long? = null
) {
    val resolvedItemId: String get() = itemId ?: idFallback ?: ""
    val combinedReason: String?
        get() = listOfNotNull(
            reason?.trim()?.takeIf { it.isNotEmpty() },
            note?.trim()?.takeIf { it.isNotEmpty() }
        ).joinToString(" — ").ifBlank { null }
}

@Serializable
data class FlagsListResponseDto(
    val flags: List<ServerFlagEntryDto> = emptyList()
)

@Serializable
data class ManifestResponseDto(
    @SerialName("item_id")
    val itemId: String? = null,
    @SerialName("id")
    val idFallback: String? = null,
    val format: String = "",
    val mode: String = "",
    @SerialName("page_count")
    @Serializable(with = FlexibleIntSerializer::class)
    val pageCount: Int? = null,
    @SerialName("count")
    @Serializable(with = FlexibleIntSerializer::class)
    val countFallback: Int? = null,
    @Serializable(with = FlexibleManifestPagesSerializer::class)
    val pages: List<ManifestPageDto>? = null,
    val epub: ManifestEpubDto? = null,
    val links: ManifestLinksDto? = null
) {
    val resolvedItemId: String get() = itemId ?: idFallback ?: ""
    val resolvedPageCount: Int get() = (pageCount ?: countFallback ?: pages?.size ?: 0).coerceAtLeast(0)
}

@Serializable
data class ManifestPageDto(
    @Serializable(with = FlexibleIntSerializer::class)
    val index: Int? = null,
    val name: String? = null,
    @Serializable(with = FlexibleDoubleSerializer::class)
    val width: Double? = null,
    @Serializable(with = FlexibleDoubleSerializer::class)
    val height: Double? = null
) {
    /**
     * Aspect ratio (width / height). Defaults to 2:3 if missing or invalid (03-server-integration.md §4).
     */
    val aspectRatio: Float
        get() {
            val w = width ?: return 2f / 3f
            val h = height ?: return 2f / 3f
            if (w <= 0.0 || h <= 0.0 || !w.isFinite() || !h.isFinite()) return 2f / 3f
            // Webtoon/manhwa strips can be 1:20 or taller, so only guard against degenerate values.
            return (w / h).toFloat().coerceIn(0.02f, 6f)
        }
}

@Serializable
data class ManifestEpubDto(
    val opf: String? = null,
    val spine: List<ManifestEpubSpineItemDto>? = null
) {
    val linearSpine: List<ManifestEpubSpineItemDto>
        get() = spine.orEmpty().filter { it.linear != false && !it.href.isNullOrBlank() }
}

@Serializable
data class ManifestEpubSpineItemDto(
    val href: String? = null,
    @SerialName("media_type")
    val mediaType: String? = null,
    @Serializable(with = FlexibleBooleanSerializer::class)
    val linear: Boolean? = true
)

@Serializable
data class ManifestLinksDto(
    @Serializable(with = FlexibleEpochSecondsSerializer::class)
    val expires: Long? = null,
    val base: String? = null,
    val contents: String? = null
)

@Serializable
data class CoverCacheMeta(
    val etag: String? = null,
    val lastModified: String? = null,
    val updatedAtEpochMillis: Long = 0L,
    val notFound: Boolean = false
)

object PaperJson {
    val instance: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        coerceInputValues = true
    }
}
