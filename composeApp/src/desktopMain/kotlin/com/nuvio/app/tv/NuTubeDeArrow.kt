/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jetbrains.skia.Image
import java.util.concurrent.TimeUnit

internal data class DeArrowBranding(val title: String? = null, val thumbnailTime: Double? = null, val image: ImageBitmap? = null)

internal fun parseDeArrowBranding(raw: String): DeArrowBranding {
    if (raw.length > 1_000_000) return DeArrowBranding()
    return runCatching {
        val obj = Json.parseToJsonElement(raw).jsonObject
        fun trusted(item: JsonObject) = item["locked"]?.jsonPrimitive?.booleanOrNull == true ||
            (item["votes"]?.jsonPrimitive?.intOrNull ?: -1) >= 0
        val title = (obj["titles"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .firstOrNull { trusted(it) && it["original"]?.jsonPrimitive?.booleanOrNull != true }
            ?.get("title")?.jsonPrimitive?.contentOrNull?.trim()?.take(300)?.takeIf { it.isNotBlank() }
        val time = (obj["thumbnails"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .firstOrNull { trusted(it) && it["original"]?.jsonPrimitive?.booleanOrNull != true }
            ?.get("timestamp")?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 && it <= 604800 }
        DeArrowBranding(title, time)
    }.getOrDefault(DeArrowBranding())
}

private object DeArrowCache {
    data class Key(val id: String, val titles: Boolean, val thumbnails: Boolean, val ticket: WindowsPlaybackVpn.Ticket)
    val permits = Semaphore(3)
    val entries = object : LinkedHashMap<Key, DeArrowBranding>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, DeArrowBranding>?) = size > 80
    }
}

private suspend fun loadDeArrow(id: String, titles: Boolean, thumbnails: Boolean, ticket: WindowsPlaybackVpn.Ticket): DeArrowBranding =
    withContext(Dispatchers.IO) {
        if (!id.matches(Regex("[A-Za-z0-9_-]{11}"))) return@withContext DeArrowBranding()
        val key = DeArrowCache.Key(id, titles, thumbnails, ticket)
        synchronized(DeArrowCache.entries) { DeArrowCache.entries[key] }?.let { return@withContext it }
        DeArrowCache.permits.withPermit {
            synchronized(DeArrowCache.entries) { DeArrowCache.entries[key] }?.let { return@withPermit it }
            var lease: WindowsPlaybackVpn.Lease? = null
            try {
                WindowsPlaybackVpn.requireCurrent(ticket)
                val base = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
                    .callTimeout(12, TimeUnit.SECONDS).build()
                val client = if (ticket.enabled) { lease = WindowsPlaybackVpn.acquire(ticket); lease.session.protect(base) } else base
                fun fetch(url: HttpUrl, max: Long): ByteArray? = client.newCall(Request.Builder().url(url).build())
                    .execute().use { r ->
                        if (!r.isSuccessful || r.body.source().request(max + 1)) null else r.body.bytes()
                    }
                val root = HttpUrl.Builder().scheme("https").host("sponsor.ajay.app")
                val brandingUrl = root.build().newBuilder().addPathSegments("api/branding")
                    .addQueryParameter("videoID", id).addQueryParameter("fetchAll", "true").build()
                val branding = fetch(brandingUrl, 1_000_000)?.decodeToString()?.let(::parseDeArrowBranding)
                    ?: return@withPermit DeArrowBranding()
                val image = if (thumbnails && branding.thumbnailTime != null) {
                    val url = root.build().newBuilder().addPathSegments("api/v1/getThumbnail")
                        .addQueryParameter("videoID", id).addQueryParameter("time", branding.thumbnailTime.toString()).build()
                    fetch(url, 4_000_000)?.let { bytes -> runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() }
                } else null
                WindowsPlaybackVpn.requireCurrent(ticket)
                val result = branding.copy(title = branding.title.takeIf { titles }, image = image)
                synchronized(DeArrowCache.entries) { DeArrowCache.entries[key] = result }
                result
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { DeArrowBranding() }
            finally { lease?.close() }
        }
    }

@Composable
internal fun rememberDeArrow(id: String?, titles: Boolean, thumbnails: Boolean): DeArrowBranding {
    val ticket by WindowsPlaybackVpn.changes.collectAsState()
    val branding by produceState(DeArrowBranding(), id, titles, thumbnails, ticket) {
        value = if (id != null && (titles || thumbnails)) loadDeArrow(id, titles, thumbnails, ticket) else DeArrowBranding()
    }
    return branding
}
