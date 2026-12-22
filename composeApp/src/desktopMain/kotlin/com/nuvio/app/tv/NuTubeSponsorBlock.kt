/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal val nuTubeSponsorCategories = mapOf(
    "sponsor" to "Sponsors", "selfpromo" to "Self promotion",
    "interaction" to "Interaction and subscribe reminders", "intro" to "Intros",
    "outro" to "Outros and end cards", "preview" to "Previews and recaps",
    "music_offtopic" to "Non-music parts", "filler" to "Filler",
)

internal data class NuTubeSegment(val id: String, val category: String, val startMs: Long, val endMs: Long)

internal fun parseNuTubeSegments(raw: String, videoId: String, categories: Set<String>): List<NuTubeSegment> {
    if (raw.length > 2_000_000 || !videoId.matches(Regex("[A-Za-z0-9_-]{11}"))) return emptyList()
    return runCatching {
        Json.parseToJsonElement(raw).jsonArray.mapNotNull { it as? JsonObject }
            .filter { it["videoID"]?.jsonPrimitive?.contentOrNull == videoId }
            .flatMap { (it["segments"] as? JsonArray).orEmpty() }
            .mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                val category = obj["category"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                if (category !in categories || obj["actionType"]?.jsonPrimitive?.contentOrNull != "skip") return@mapNotNull null
                val range = obj["segment"] as? JsonArray ?: return@mapNotNull null
                val start = range.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                val end = range.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                if (!start.isFinite() || !end.isFinite() || start < 0 || end <= start || end > 604800) return@mapNotNull null
                val a = (start * 1000).toLong()
                val b = (end * 1000).toLong()
                if (b <= a) return@mapNotNull null
                NuTubeSegment("$category:$a:$b", category, a, b)
            }.distinctBy { it.id }.sortedBy { it.startMs }
    }.getOrDefault(emptyList())
}

internal suspend fun loadNuTubeSegments(videoId: String, categories: Set<String>, ticket: WindowsPlaybackVpn.Ticket): List<NuTubeSegment> =
    withContext(Dispatchers.IO) {
        if (!videoId.matches(Regex("[A-Za-z0-9_-]{11}")) || categories.isEmpty()) return@withContext emptyList()
        var lease: WindowsPlaybackVpn.Lease? = null
        try {
            WindowsPlaybackVpn.requireCurrent(ticket)
            val prefix = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray())
                .take(2).joinToString("") { "%02x".format(it.toInt() and 255) }
            val cats = JsonArray(categories.filter { it in nuTubeSponsorCategories }.map { JsonPrimitive(it) }).toString()
            val url = okhttp3.HttpUrl.Builder().scheme("https").host("sponsor.ajay.app")
                .addPathSegments("api/skipSegments").addPathSegment(prefix).addQueryParameter("categories", cats).build()
            val base = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
                .callTimeout(15, TimeUnit.SECONDS).build()
            val client = if (ticket.enabled) { lease = WindowsPlaybackVpn.acquire(ticket); lease.session.protect(base) } else base
            val raw = client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val body = response.body ?: return@withContext emptyList()
                if (body.source().request(2_000_001)) return@withContext emptyList()
                body.string()
            }
            WindowsPlaybackVpn.requireCurrent(ticket)
            parseNuTubeSegments(raw, videoId, categories)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { emptyList() }
        finally { lease?.close() }
    }
