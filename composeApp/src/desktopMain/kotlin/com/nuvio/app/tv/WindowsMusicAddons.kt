/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * Music addon protocol informed by Nuvio One by zoga2o3-ops, samde and contributors.
 * https://github.com/zoga2o3-ops/Nuvio-One/blob/54951ad0aca957299fea1d38f13b76e08097ff60/app/src/main/java/com/nuvio/tv/music/MusicAddons.kt
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

@Serializable
internal data class WindowsMusicAddon(
    val base: String, val name: String, val enabled: Boolean = true,
    val qualities: List<WindowsMusicAddonQuality> = emptyList(), val quality: String? = null,
    val defaults: Map<String, String> = emptyMap(), val requiresLossless: Boolean = false,
)

@Serializable
internal data class WindowsMusicAddonQuality(val value: String, val label: String)

internal fun musicAddonOptions(manifest: JsonObject, base: String): WindowsMusicAddon? {
    fun JsonElement?.textValue() = (this as? JsonPrimitive)?.contentOrNull?.take(200)
    if (manifest["id"].textValue().isNullOrBlank() || manifest["bitchordAuth"].textValue() == "true") return null
    val resources = (manifest["resources"] as? JsonArray).orEmpty().mapNotNull { it.textValue() }
    if (resources.isNotEmpty() && resources.none { it.equals("search", true) }) return null
    val name = manifest["name"].textValue()?.trim()?.take(100)?.takeIf { it.isNotBlank() } ?: return null
    val settings = (manifest["settings"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.take(32)
    val defaults = settings.mapNotNull { setting ->
        val key = setting["key"].textValue()?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) }
        val value = setting["default"].textValue()
        if (key != null && value != null) key to value else null
    }.toMap()
    val qualitySetting = settings.firstOrNull { it["key"].textValue() == "quality" }
    val qualities = (qualitySetting?.get("options") as? JsonArray).orEmpty().take(32).mapNotNull { option ->
        val obj = option as? JsonObject ?: return@mapNotNull null
        val value = obj["value"].textValue()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        WindowsMusicAddonQuality(value, obj["label"].textValue() ?: value)
    }.distinctBy { it.value }
    return WindowsMusicAddon(base, name, qualities = qualities, quality = qualities.firstOrNull()?.value,
        defaults = defaults, requiresLossless = manifest["checkValidLossless"].textValue() == "true")
}

internal fun WindowsMusicAddon.requestOptions(): Map<String, String> =
    defaults + ("quality" to (quality?.takeIf { picked -> qualities.any { it.value == picked } }
        ?: qualities.firstOrNull()?.value ?: "LOSSLESS"))

internal fun musicMatchText(raw: String): String = raw.lowercase(java.util.Locale.ROOT)
    .replace(Regex("""\s*[\[(](?:official (?:audio|video|music video)|lyrics|lyric video)[\])]\s*"""), " ")
    .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().replace(Regex("\\s+"), " ")

internal fun musicAddonBase(raw: String): HttpUrl? {
    val url = raw.trim().toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
    if (!url.isHttps && url.host !in setOf("localhost", "127.0.0.1", "::1")) return null
    val path = url.encodedPath.removeSuffix("/manifest.json").trimEnd('/')
    return url.newBuilder().encodedPath(path.ifEmpty { "/" }).build()
}

internal class WindowsMusicAddons private constructor(profile: String) {
    private val store = DesktopStorage.store("music-addons-$profile")
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val baseClient = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(2500, TimeUnit.MILLISECONDS).build()
    fun enabled() = store.rawGet("prefer") == "true"
    fun setEnabled(value: Boolean) { store.updateRaw { it["prefer"] = value.toString() } }
    fun list(): List<WindowsMusicAddon> = runCatching {
        json.decodeFromString<List<WindowsMusicAddon>>(store.rawGet("sources").orEmpty())
    }.getOrDefault(emptyList())
    fun save(items: List<WindowsMusicAddon>) {
        store.updateRaw { it["sources"] = json.encodeToString(kotlinx.serialization.builtins.ListSerializer(WindowsMusicAddon.serializer()), items.take(12)) }
    }
    private suspend fun get(base: HttpUrl, parts: List<String>, query: String?, ticket: WindowsPlaybackVpn.Ticket,
                            options: Map<String, String> = emptyMap()): JsonObject =
        withContext(Dispatchers.IO) {
            WindowsPlaybackVpn.requireCurrent(ticket)
            val builder = base.newBuilder()
            parts.forEach(builder::addPathSegment)
            options.forEach { (key, value) -> builder.addQueryParameter(key, value) }
            if (query != null) builder.addQueryParameter("q", query)
            var lease: WindowsPlaybackVpn.Lease? = null
            try {
                val client = if (WindowsPlaybackVpn.requiresRelay(ticket, base.toString())) {
                    lease = WindowsPlaybackVpn.acquire(ticket)
                    lease.session.protect(baseClient)
                } else baseClient
                val body = client.newCall(Request.Builder().url(builder.build()).build()).execute().use { response ->
                    check(response.isSuccessful)
                    check(!response.body.source().request(1_000_001))
                    response.body.string()
                }
                WindowsPlaybackVpn.requireCurrent(ticket)
                json.parseToJsonElement(body).jsonObject
            } finally { lease?.close() }
        }
    suspend fun inspect(raw: String, ticket: WindowsPlaybackVpn.Ticket): WindowsMusicAddon? {
        return try {
        val base = musicAddonBase(raw) ?: return null
        val manifest = get(base, listOf("manifest.json"), null, ticket)
        musicAddonOptions(manifest, base.toString().trimEnd('/'))
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
    }

    /** A bounded search may substitute only an exact title and artist match. */
    suspend fun resolve(title: String, artist: String, ticket: WindowsPlaybackVpn.Ticket): String? {
        if (!enabled() || musicMatchText(title).isBlank() || musicMatchText(artist).isBlank()) return null
        val sources = list().filter { it.enabled }.take(8)
        if (sources.isEmpty()) return null
        val task = scope.async {
            coroutineScope {
                sources.map { source -> async {
                    try {
                        val base = musicAddonBase(source.base) ?: return@async null
                        val result = get(base, listOf("search"), "$artist $title", ticket, source.requestOptions())
                        val hit = (result["tracks"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.firstOrNull {
                            musicMatchText(it["title"]?.jsonPrimitive?.contentOrNull.orEmpty()) == musicMatchText(title) &&
                                musicMatchText(it["artist"]?.jsonPrimitive?.contentOrNull.orEmpty()) == musicMatchText(artist) &&
                                !it["id"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()
                        } ?: return@async null
                        val stream = get(base, listOf("stream", hit.getValue("id").jsonPrimitive.content), null, ticket, source.requestOptions())
                        val encrypted = stream["encrypted"]?.jsonPrimitive?.contentOrNull
                        if (encrypted != null && encrypted !in setOf("false", "none", "")) return@async null
                        val url = stream["url"]?.jsonPrimitive?.contentOrNull?.let { base.resolve(it) }
                        url?.takeIf { it.username.isEmpty() && it.password.isEmpty() && (it.isHttps || it.host in setOf("localhost", "127.0.0.1")) }?.toString()
                    } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
                } }.awaitAll().firstOrNull { it != null }
            }
        }
        return try { withTimeoutOrNull(2500) { task.await() } } finally { task.cancel() }
    }
    companion object {
        private val profiles = mutableMapOf<String, WindowsMusicAddons>()
        @Synchronized fun forProfile(profile: String) = profiles.getOrPut(profile) { WindowsMusicAddons(profile) }
    }
}
