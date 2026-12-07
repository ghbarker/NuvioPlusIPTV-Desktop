package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.addons.desktopHttpClient
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer

private val windowsClearKeyCalls by lazy {
    desktopHttpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()
}

private const val ManifestLimit = 512 * 1024
private const val LicenseLimit = 64 * 1024
private const val MaximumKeys = 32

/** The caller may supply a pinned player transport. That transport must disable redirects. */
internal suspend fun licensedDesktopPlaybackProtection(
    protection: DesktopPlaybackProtection.LicenseServer,
    sourceUrl: String,
    sourceHeaders: Map<String, String>,
    streamType: String?,
    calls: Call.Factory = windowsClearKeyCalls,
): DesktopPlaybackProtection {
    fun rejected(message: String) = DesktopPlaybackProtection.Rejected(message)
    val manifestUrl = sourceUrl.toHttpUrlOrNull()?.takeIf {
        it.username.isEmpty() && it.password.isEmpty()
    } ?: return rejected("The ClearKey manifest must use an HTTP or HTTPS address.")
    if (streamType?.equals("dash", true) != true &&
        streamType?.equals("mpd", true) != true &&
        protection.manifestType?.equals("mpd", true) != true &&
        !manifestUrl.encodedPath.endsWith(".mpd", true)
    ) return rejected("The Windows player supports ClearKey license servers for DASH manifests.")

    val result = withTimeoutOrNull(10_000L) {
        try {
            val manifest = boundedClearKeyRequest(
                Request.Builder().url(manifestUrl).withPlaybackHeaders(sourceHeaders).build(),
                calls, ManifestLimit, redirect = true,
            )
            val kids = manifestKeyIds(manifest)
            if (kids.isEmpty()) return@withTimeoutOrNull rejected("The DASH manifest did not declare ClearKey key IDs.")
            val challenge = buildJsonObject {
                put("kids", JsonArray(kids.map { JsonPrimitive(base64Kid(it)) }))
                put("type", "temporary")
            }
            val inherited = sourceHeaders.filterKeys { key ->
                key.equals("User-Agent", true) || key.equals("Referer", true) || key.equals("Origin", true)
            }
            val request = Request.Builder().url(protection.url)
                .withPlaybackHeaders(inherited)
                .withPlaybackHeaders(protection.headers)
                .header("Content-Type", "application/json")
                .post(challenge.toString().toRequestBody("application/json".toMediaType()))
                .build()
            val response = boundedClearKeyRequest(request, calls, LicenseLimit, redirect = false)
            val jwk = Json.parseToJsonElement(response.decodeToString(throwOnInvalidSequence = true)) as? JsonObject
            val type = jwk?.get("type")
            val responseKeys = jwk?.get("keys") as? JsonArray
            if (responseKeys == null || (type != null && type != JsonPrimitive("temporary"))) {
                return@withTimeoutOrNull rejected("The ClearKey license server returned an invalid key set.")
            }
            val normalized = parseDesktopInlineClearKey(responseKeys.toString())
            if (normalized is DesktopPlaybackProtection.Rejected) return@withTimeoutOrNull normalized
            if (normalized !is DesktopPlaybackProtection.InlineClearKey ||
                normalized.pairs.split(',').map { it.substringBefore(':') }.toSet() != kids
            ) return@withTimeoutOrNull rejected("The ClearKey license did not match this DASH manifest.")
            normalized
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            rejected("The Windows player could not obtain the channel's ClearKey DRM license.")
        }
    }
    return result ?: rejected("The ClearKey DRM license request timed out.")
}

private fun Request.Builder.withPlaybackHeaders(values: Map<String, String>): Request.Builder = apply {
    values.forEach { (name, value) ->
        if (!name.equals("Host", true) &&
            !name.equals("Content-Length", true) &&
            !name.equals("Connection", true) &&
            !name.equals("Proxy-Authorization", true) &&
            !name.equals("Transfer-Encoding", true)
        ) header(name, value)
    }
}

private sealed interface ClearKeyHttpReply {
    class Body(val bytes: ByteArray) : ClearKeyHttpReply
    class Redirect(val location: String) : ClearKeyHttpReply
}

private suspend fun boundedClearKeyRequest(
    initial: Request,
    calls: Call.Factory,
    limit: Int,
    redirect: Boolean,
): ByteArray {
    var request = initial
    repeat(4) {
        when (val reply = fetchClearKeyReply(calls, request, limit, redirect)) {
            is ClearKeyHttpReply.Body -> return reply.bytes
            is ClearKeyHttpReply.Redirect -> {
                val target = request.url.resolve(reply.location) ?: throw IOException()
                val origin = initial.url
                if (target.username.isNotEmpty() || target.password.isNotEmpty() ||
                    target.scheme != origin.scheme || target.host != origin.host || target.port != origin.port
                ) throw IOException()
                request = request.newBuilder().url(target).build()
            }
        }
    }
    throw IOException()
}

private suspend fun fetchClearKeyReply(
    calls: Call.Factory,
    request: Request,
    limit: Int,
    redirect: Boolean,
): ClearKeyHttpReply = suspendCancellableCoroutine { continuation ->
    val call = calls.newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            response.use {
                val reply = runCatching {
                    if (response.request.url != request.url || response.priorResponse != null) throw IOException()
                    if (redirect && response.isRedirect) {
                        ClearKeyHttpReply.Redirect(response.header("Location") ?: throw IOException())
                    } else {
                        if (!response.isSuccessful) throw IOException()
                        val body = response.body ?: throw IOException()
                        if (body.contentLength() > limit) throw IOException()
                        val source = body.source()
                        val bytes = Buffer()
                        while (true) {
                            val remaining = limit + 1L - bytes.size
                            val count = source.read(bytes, remaining)
                            if (count == -1L) break
                            if (bytes.size > limit) throw IOException()
                        }
                        ClearKeyHttpReply.Body(bytes.readByteArray())
                    }
                }
                continuation.resumeWith(reply)
            }
        }
    })
}

private val hexKeyId = Regex("^[0-9a-fA-F]{32}$|^[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$")

private fun manifestKeyIds(manifest: ByteArray): Set<String> {
    val factory = XMLInputFactory.newFactory().apply {
        setProperty(XMLInputFactory.SUPPORT_DTD, false)
        setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
        xmlResolver = javax.xml.stream.XMLResolver { _, _, _, _ -> throw javax.xml.stream.XMLStreamException() }
    }
    val reader = factory.createXMLStreamReader(manifest.inputStream())
    try {
        val keys = linkedSetOf<String>()
        var root = false
        while (reader.hasNext()) {
            val event = reader.next()
            if (event == XMLStreamConstants.DTD) throw IOException()
            if (event != XMLStreamConstants.START_ELEMENT) continue
            if (!root) {
                if (reader.localName != "MPD" || reader.namespaceURI != "urn:mpeg:dash:schema:mpd:2011") throw IOException()
                root = true
                continue
            }
            if (reader.localName != "ContentProtection" || reader.namespaceURI != "urn:mpeg:dash:schema:mpd:2011") continue
            val declared = reader.getAttributeValue("urn:mpeg:cenc:2013", "default_KID") ?: continue
            declared.trim().split(Regex("\\s+")).forEach { key ->
                if (!hexKeyId.matches(key)) throw IOException()
                val hex = key.replace("-", "").lowercase()
                if (hex.any { it != '0' }) keys.add(hex)
                if (keys.size > MaximumKeys) throw IOException()
            }
        }
        return keys
    } finally {
        reader.close()
    }
}

private fun base64Kid(hex: String): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(
        ByteArray(16) { index -> hex.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
    )
