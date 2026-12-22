/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.features.vpn.appWebVpn
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** Official Data API responses for browsing and account actions. */
internal class YouTubeCatalog(
    private val key: String,
    private val access: suspend () -> String? = { null },
    private val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(appWebVpn(redirects = false)).followRedirects(false)
        .callTimeout(20, TimeUnit.SECONDS).build(),
    private val base: HttpUrl = "https://www.googleapis.com/youtube/v3/".toHttpUrl(),
) {
    data class Result(val cards: List<MediaTile>, val next: String? = null)

    private suspend fun request(
        path: String, params: Map<String, String>, body: JsonObject? = null, authenticated: Boolean = false,
    ): JsonObject? {
        val token = access()
        if ((authenticated || body != null) && token == null) return null
        if (key.isBlank() && token == null) return null
        val url = base.newBuilder().addPathSegment(path).apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
            if (token == null) addQueryParameter("key", key)
        }.build()
        val req = Request.Builder().url(url).apply {
            if (token != null) header("Authorization", "Bearer $token")
            if (body != null) post(body.toString().toRequestBody("application/json".toMediaType()))
        }.build()
        return client.newCall(req).readMusicResponse<JsonObject?>(null) { response ->
            if (!response.isSuccessful) return@readMusicResponse null
            val source = response.body?.source() ?: return@readMusicResponse null
            if (source.request(1_048_577)) return@readMusicResponse null
            Json.parseToJsonElement(source.readUtf8()) as? JsonObject
        }
    }

    suspend fun search(query: String, region: String, next: String? = null, type: String = "video,channel,playlist"): Result? {
        if (query.isBlank()) return null
        val params = mutableMapOf("part" to "snippet", "q" to query.take(160), "type" to type,
            "maxResults" to "50", "regionCode" to region)
        if (next != null) params["pageToken"] = next
        return request("search", params)?.let(::result)
    }

    suspend fun playlists(next: String? = null): Result? = request("playlists",
        buildMap { put("part", "snippet"); put("mine", "true"); put("maxResults", "50")
            if (next != null) put("pageToken", next) }, authenticated = true)?.let(::result)

    suspend fun subscriptions(next: String? = null): Result? = request("subscriptions",
        buildMap { put("part", "snippet"); put("mine", "true"); put("maxResults", "50")
            if (next != null) put("pageToken", next) }, authenticated = true)?.let(::result)

    suspend fun liked(next: String? = null): Result? = request("videos",
        buildMap { put("part", "snippet"); put("myRating", "like"); put("maxResults", "50")
            if (next != null) put("pageToken", next) }, authenticated = true)?.let(::result)

    suspend fun musicDiscover(region: String, next: String? = null): Result? = request("videos",
        buildMap { put("part", "snippet"); put("chart", "mostPopular"); put("videoCategoryId", "10")
            put("regionCode", region); put("maxResults", "50"); if (next != null) put("pageToken", next) })?.let(::result)

    suspend fun createPlaylist(title: String): Boolean {
        if (title.isBlank() || title.length > 150) return false
        val body = buildJsonObject {
            putJsonObject("snippet") { put("title", title.trim()) }
            putJsonObject("status") { put("privacyStatus", "private") }
        }
        return request("playlists", mapOf("part" to "snippet,status"), body) != null
    }

    suspend fun deletePlaylist(id: String) = delete("playlists", id)
    suspend fun removePlaylistItem(id: String) = delete("playlistItems", id)

    private suspend fun delete(path: String, id: String): Boolean {
        if (!id.matches(Regex("[A-Za-z0-9_-]{2,160}"))) return false
        val token = access() ?: return false
        val url = base.newBuilder().addPathSegment(path).addQueryParameter("id", id).build()
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").delete().build()
        return client.newCall(req).readMusicResponse(false) { it.isSuccessful }
    }

    suspend fun playlistItems(id: String, next: String? = null): Result? {
        if (!id.matches(Regex("[A-Za-z0-9_-]{2,160}"))) return null
        return request("playlistItems", buildMap {
            put("part", "snippet,contentDetails"); put("playlistId", id); put("maxResults", "50")
            if (next != null) put("pageToken", next)
        })?.let(::result)
    }

    suspend fun like(video: String, liked: Boolean): Boolean {
        if (!video.matches(Regex("[A-Za-z0-9_-]{11}"))) return false
        val token = access() ?: return false
        val url = base.newBuilder().addPathSegment("videos").addPathSegment("rate")
            .addQueryParameter("id", video).addQueryParameter("rating", if (liked) "like" else "none").build()
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token")
            .post(ByteArray(0).toRequestBody()).build()
        return client.newCall(req).readMusicResponse(false) { it.isSuccessful }
    }

    suspend fun addToPlaylist(video: String, playlist: String): Boolean {
        if (!video.matches(Regex("[A-Za-z0-9_-]{11}")) || !playlist.matches(Regex("[A-Za-z0-9_-]{2,160}"))) return false
        val body = buildJsonObject { putJsonObject("snippet") {
            put("playlistId", playlist)
            putJsonObject("resourceId") { put("kind", "youtube#video"); put("videoId", video) }
        } }
        return request("playlistItems", mapOf("part" to "snippet"), body) != null
    }

    private fun result(json: JsonObject) = Result(decode(json.toString()), json.string("nextPageToken"))

    companion object {
        private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.obj(key: String) = get(key) as? JsonObject ?: JsonObject(emptyMap())
        fun decode(text: String): List<MediaTile> = runCatching {
            val root = Json.parseToJsonElement(text) as? JsonObject ?: return emptyList()
            (root["items"] as? JsonArray).orEmpty().mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                val id = item.obj("id")
                val snippet = item.obj("snippet")
                val resource = snippet.obj("resourceId")
                val video = id.string("videoId") ?: item.obj("contentDetails").string("videoId")
                    ?: resource.string("videoId")
                val channel = id.string("channelId") ?: resource.string("channelId")
                val playlist = id.string("playlistId") ?: item.string("id")?.takeIf { item.string("kind") == "youtube#playlist" }
                val path = when {
                    video != null && video.matches(Regex("[A-Za-z0-9_-]{11}")) -> "/watch?v=$video"
                    channel != null -> "/channel/$channel"
                    playlist != null -> "/playlist?list=$playlist"
                    item.string("kind") == "youtube#video" -> item.string("id")?.let { "/watch?v=$it" } ?: return@mapNotNull null
                    else -> return@mapNotNull null
                }
                val thumbs = snippet.obj("thumbnails")
                val art = listOf("high", "medium", "default").firstNotNullOfOrNull { thumbs.obj(it).string("url") }.orEmpty()
                val broadcast = snippet.string("liveBroadcastContent")
                MediaLinks.safeTile(MediaTile(path, snippet.string("title").orEmpty(),
                    snippet.string("channelTitle").orEmpty(), art = art, live = broadcast == "live",
                    upcoming = broadcast == "upcoming", channel = snippet.string("channelId")?.let { "/channel/$it" }.orEmpty(),
                    playlistItemId = item.string("id").orEmpty().takeIf { item.string("kind") == "youtube#playlistItem" }.orEmpty()))
            }.distinctBy { it.catalogKey }.take(50)
        }.getOrDefault(emptyList())
    }
}
