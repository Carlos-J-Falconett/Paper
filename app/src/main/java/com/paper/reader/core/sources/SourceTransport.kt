package com.paper.reader.core.sources

import com.paper.reader.core.network.PaperJson
import com.paper.reader.core.network.ServerException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * HTTP for added servers. Failures never mark Paper's own server offline: unreachable and
 * sign-in errors become [ServerException.SourceUnavailable] for [accountName].
 */
class SourceTransport(
    val apiClient: OkHttpClient,
    val pageClient: OkHttpClient = apiClient,
    val downloadClient: OkHttpClient = apiClient
) {
    suspend fun get(url: String, headers: Map<String, String>, accountId: String, accountName: String): String =
        execute(Request.Builder().url(url).get(), headers, accountId, accountName, apiClient) { it.body?.string().orEmpty() }

    suspend fun send(
        url: String,
        method: String,
        body: RequestBody?,
        headers: Map<String, String>,
        accountId: String,
        accountName: String
    ): String = execute(Request.Builder().url(url).method(method, body), headers, accountId, accountName, apiClient) {
        it.body?.string().orEmpty()
    }

    suspend fun getBytes(url: String, headers: Map<String, String>, accountId: String, accountName: String): ByteArray =
        execute(Request.Builder().url(url).get(), headers, accountId, accountName, pageClient) {
            it.body?.bytes() ?: throw ServerException.InvalidResponse("Empty image from $accountName")
        }

    suspend fun <T> execute(
        builder: Request.Builder,
        headers: Map<String, String>,
        accountId: String,
        accountName: String,
        client: OkHttpClient,
        parse: (Response) -> T
    ): T = withContext(Dispatchers.IO) {
        headers.forEach { (k, v) -> builder.header(k, v) }
        val request = try {
            builder.build()
        } catch (e: IllegalArgumentException) {
            throw ServerException.SourceUnavailable(accountId, "Invalid address for $accountName.", e)
        }
        val call = client.newCall(request)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw statusError(response.code, accountId, accountName)
                parse(response)
            }
        } catch (e: CancellationException) {
            call.cancel()
            throw e
        } catch (e: ServerException) {
            throw e
        } catch (e: Exception) {
            throw networkError(e, accountId, accountName)
        }
    }

    companion object {
        fun statusError(code: Int, accountId: String, accountName: String): ServerException = when (code) {
            401, 403 -> ServerException.SourceUnavailable(
                accountId, "$accountName rejected the sign-in ($code). Check the username, password or key.",
                unauthorized = true
            )
            404 -> ServerException.NotFound("Not found on $accountName (404).")
            502, 503, 504 -> ServerException.SourceUnavailable(accountId, "$accountName isn't responding ($code).")
            else -> ServerException.HttpStatus(code, "$accountName returned HTTP $code.")
        }

        fun networkError(e: Exception, accountId: String, accountName: String): ServerException {
            val msg = e.message.orEmpty()
            if (e is IOException && (msg.contains("Canceled", true) || msg.contains("Cancelled", true))) {
                throw CancellationException("Request cancelled").apply { initCause(e) }
            }
            val text = when {
                e is UnknownHostException -> "Can't find $accountName's address."
                e is SocketTimeoutException -> "$accountName took too long to answer."
                e is SSLException -> "Secure connection to $accountName failed."
                msg.contains("CLEARTEXT", ignoreCase = true) ->
                    "Paper only connects over HTTPS. Use $accountName's https:// address."
                else -> "Can't reach $accountName: ${msg.ifBlank { "network error" }}"
            }
            return ServerException.SourceUnavailable(accountId, text, cause = e)
        }
    }
}

// Small JSON helpers for connectors, which read loosely-typed server responses.

internal fun parseJson(raw: String, sourceName: String): JsonElement = try {
    PaperJson.instance.parseToJsonElement(raw)
} catch (e: Exception) {
    throw ServerException.InvalidResponse("$sourceName sent something Paper can't read.", e)
}

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.arr(): JsonArray? = this as? JsonArray
internal fun JsonObject?.child(key: String): JsonElement? = this?.get(key)
internal fun JsonObject?.str(key: String): String? =
    (this?.get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject?.num(key: String): Double? =
    (this?.get(key) as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.trim()?.toDoubleOrNull() }
internal fun JsonObject?.long(key: String): Long? =
    (this?.get(key) as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
internal fun JsonObject?.bool(key: String): Boolean? = (this?.get(key) as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject?.objects(key: String): List<JsonObject> =
    (this?.get(key) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
