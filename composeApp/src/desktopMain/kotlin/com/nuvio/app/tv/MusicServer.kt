/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.features.vpn.ProviderVpnInterceptor
import java.io.*
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.*
import com.sun.jna.platform.win32.Crypt32Util
import java.util.Base64
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl

// Windows adaptation of the Navidrome flows in Brian's TV fork and Nuvio One
// (zoga2o3-ops and contributors). Only the user's own server supplies media files.
internal data class MusicCollection(
    val id: String, val name: String, val artist: String, val playlist: Boolean, val coverArt: String? = null,
)

internal enum class MusicQuality(val label: String, val rate: Int) {
    Original("Original", 0), High("320 kbps", 320), Medium("192 kbps", 192), Low("128 kbps", 128)
}

internal data class ServerTrack(
    val song: LibraryTrack, val remoteId: String, val suffix: String, val coverArt: String? = null,
    val artistId: String? = null,
)

internal class MusicServer(address: String, private val user: String, private val password: String) : MusicSource {
    private val base = address.trim().trimEnd('/').toHttpUrl().also {
        require(it.isHttps || it.host == "127.0.0.1" || it.host == "::1" || it.host == "localhost")
        require(it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null)
        require(user.isNotBlank() && password.isNotEmpty())
    }
    private val owner = mediaProfile("$base|$user", 0)
    private val client = OkHttpClient.Builder()
        .addInterceptor(ProviderVpnInterceptor())
        .followRedirects(false).followSslRedirects(false)
        .readTimeout(30, TimeUnit.SECONDS).build()

    private fun signed(method: String, vararg args: Pair<String, String>): Request {
        val salt = UUID.randomUUID().toString().replace("-", "")
        // Subsonic token authentication, with a new salt for each request.
        val token = MessageDigest.getInstance("MD5").digest((password + salt).encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
        val url = base.newBuilder().addPathSegment("rest").addPathSegment("$method.view")
            .addQueryParameter("u", user).addQueryParameter("t", token).addQueryParameter("s", salt)
            .addQueryParameter("v", "1.16.1").addQueryParameter("c", "NuvioDesktop").addQueryParameter("f", "json")
        args.forEach { (key, value) -> url.addQueryParameter(key, value) }
        return Request.Builder().url(url.build()).build()
    }

    private fun query(method: String, vararg args: Pair<String, String>): JsonObject {
        return client.newCall(signed(method, *args)).execute().use(::queryResult)
    }

    private fun queryResult(response: Response): JsonObject {
        check(response.code == 200)
        val bytes = response.body.byteStream().readNBytes(8 * 1024 * 1024)
        check(bytes.size < 8 * 1024 * 1024)
        val result = Json.parseToJsonElement(bytes.decodeToString()).jsonObject.getValue("subsonic-response").jsonObject
        check(result.text("status") == "ok")
        return result
    }

    private fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.rows(parent: String, key: String) =
        ((get(parent) as? JsonObject)?.get(key) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    fun browse(playlist: Boolean, offset: Int = 0): List<MusicCollection> {
        val items = if (playlist) query("getPlaylists").rows("playlists", "playlist")
        else query("getAlbumList2", "type" to "newest", "size" to PAGE.toString(), "offset" to offset.toString())
            .rows("albumList2", "album")
        return items.filter { it.text("id").isNotBlank() }.map {
            MusicCollection(it.text("id"), it.text("name").ifBlank { it.text("title") }, it.text("artist"),
                playlist, it.text("coverArt").ifBlank { null })
        }
    }

    fun tracks(collection: MusicCollection): List<ServerTrack> {
        val id = "id" to collection.id
        val rows = if (collection.playlist) query("getPlaylist", id).rows("playlist", "entry")
        else query("getAlbum", id).rows("album", "song")
        return tracksFrom(rows, collection)
    }

    suspend fun similarSongs(seed: ServerTrack): List<ServerTrack> {
        val artist = seed.artistId ?: return emptyList()
        val call = client.newCall(signed("getSimilarSongs2", "id" to artist, "count" to "30"))
        call.timeout().timeout(12, TimeUnit.SECONDS)
        return call.readMusicResponse(emptyList()) { response ->
            val rows = queryResult(response).rows("similarSongs2", "song").take(120)
            tracksFrom(rows).asSequence().filter { it.remoteId != seed.remoteId }
                .distinctBy { it.remoteId }.take(30).toList()
        }
    }

    private fun tracksFrom(rows: List<JsonObject>, collection: MusicCollection? = null): List<ServerTrack> {
        return rows.mapNotNull {
            val remote = it.text("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val song = LibraryTrack(
                id = mediaProfile("$owner/$remote", 0),
                title = it.text("title").ifBlank { "Untitled" },
                artist = it.text("artist").ifBlank { collection?.artist.orEmpty() },
                album = it.text("album").ifBlank { collection?.takeUnless { it.playlist }?.name.orEmpty() },
                albumArtist = it.text("albumArtist").ifBlank { collection?.takeUnless { it.playlist }?.artist.orEmpty() },
                track = it.text("track").toIntOrNull() ?: 0,
                disc = it.text("discNumber").toIntOrNull() ?: 1,
                duration = it.text("duration").toIntOrNull() ?: 0
            )
            ServerTrack(song, remote, it.text("suffix").lowercase(), it.text("coverArt").ifBlank { null },
                it.text("artistId").ifBlank { null })
        }
    }

    override fun playback(track: ServerTrack) = signed("stream", "id" to track.remoteId, "format" to "raw")

    override fun playback(track: ServerTrack, quality: MusicStreamQuality) =
        if (quality == MusicStreamQuality.Original) playback(track)
        else signed("stream", "id" to track.remoteId, "format" to "mp3", "maxBitRate" to quality.kbps.toString())

    fun artwork(track: ServerTrack): Call? = artwork(track.coverArt, 640)

    fun artwork(id: String?, size: Int): Call? = id?.takeIf { it.isNotBlank() }?.let {
        client.newCall(signed("getCoverArt", "id" to it, "size" to size.coerceIn(64, 640).toString())).apply {
            timeout().timeout(12, TimeUnit.SECONDS)
        }
    }

    override fun audio(track: ServerTrack, quality: MusicQuality): Call {
        val id = "id" to track.remoteId
        return client.newCall(if (quality == MusicQuality.Original) signed("download", id)
            else signed("stream", id, "format" to "mp3", "maxBitRate" to quality.rate.toString()))
    }

    override fun protectedLogin(): String {
        val bytes = Json.encodeToString(listOf(base.toString(), user, password)).encodeToByteArray()
        return Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(bytes))
    }

    companion object {
        const val PAGE = 60
        fun restore(saved: String): MusicServer {
            val bytes = Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(saved))
            val (url, user, password) = Json.decodeFromString<List<String>>(bytes.decodeToString())
            return MusicServer(url, user, password)
        }
    }
}
