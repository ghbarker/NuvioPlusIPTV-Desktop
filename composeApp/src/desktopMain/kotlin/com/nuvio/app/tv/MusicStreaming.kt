/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.features.player.desktop.DesktopMediaRelay
import com.nuvio.app.features.trailer.InAppYouTubeExtractor
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import com.nuvio.app.features.vpn.WindowsPreparedMedia
import com.nuvio.app.tv.music.MusicAudioQuality
import com.nuvio.app.tv.music.Song
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

internal interface MusicSource {
    fun playback(track: ServerTrack): Request
    fun playback(track: ServerTrack, quality: MusicStreamQuality): Request = playback(track)
    fun audio(track: ServerTrack, quality: MusicQuality): Call
    fun protectedLogin(): String
}

// Sources without server-side conversion keep their original stream.
internal enum class MusicStreamQuality(val label: String, val kbps: Int) {
    Original("Best available", 0), Low("Low · 96 kbps", 96),
    Medium("Medium · 192 kbps", 192), High("High · 320 kbps", 320)
}

internal class MusicEntry private constructor(
    val file: File?,
    val source: MusicSource?,
    val remote: ServerTrack?,
    val onlineSong: Song? = null,
) {
    val path get() = file?.path
    val title get() = onlineSong?.title ?: remote?.song?.title ?: file?.nameWithoutExtension.orEmpty()
    val artist get() = onlineSong?.artist ?: remote?.song?.artist.orEmpty()
    val thumbnailUrl get() = onlineSong?.thumbnailUrl

    constructor(file: File) : this(file, null, null, null)
    constructor(source: MusicSource, remote: ServerTrack) : this(null, source, remote, null)
    constructor(song: Song, localOffline: File? = null) : this(localOffline, null, null, song)
}

private val musicTransport = OkHttpClient.Builder().readTimeout(35, TimeUnit.SECONDS)
    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()

private val onlineMusicTransport = OkHttpClient.Builder().readTimeout(35, TimeUnit.SECONDS)
    .followRedirects(true).followSslRedirects(true).retryOnConnectionFailure(true).build()

private const val ONLINE_AUDIO_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

// Player-facing URLs never contain a server name, password, song path or Subsonic token.
// Each range read is signed again and belongs to the same playback protection policy.
internal suspend fun MusicEntry.prepare(ticket: WindowsPlaybackVpn.Ticket, quality: MusicStreamQuality = MusicStreamQuality.Original): WindowsPreparedMedia {
    val server = checkNotNull(source)
    val song = checkNotNull(remote)
    val address = server.playback(song, quality).url
    val lease = if (WindowsPlaybackVpn.requiresRelay(ticket, address.toString())) WindowsPlaybackVpn.acquire(ticket) else null
    try {
        val transport = lease?.session?.protect(musicTransport) ?: musicTransport
        val origin = address.newBuilder().query(null).build()
        val relay = DesktopMediaRelay.open(origin.toString(), Call.Factory { request ->
            WindowsPlaybackVpn.requireCurrent(ticket)
            check(request.url == origin)
            val fresh = server.playback(song, quality)
            check(fresh.url.newBuilder().query(null).build() == origin)
            transport.newCall(fresh.newBuilder().method(request.method, null)
                .header("Accept-Encoding", "identity").apply {
                    request.header("Range")?.let { header("Range", it) }
                }.build())
        }, { url ->
            WindowsPlaybackVpn.requireCurrent(ticket)
            check(url.newBuilder().query(null).build() == origin)
        }, "single-audio")
        return WindowsPreparedMedia(relay.url, emptyMap(), relay, lease)
    } catch (failure: Throwable) {
        lease?.close()
        throw failure
    }
}

/** No online stream would play. [message] holds short reasons that are safe to show on screen. */
internal class OnlineAudioUnavailable(reason: String) : IOException(reason)

/**
 * Resolves an online YouTube Music [Song] stream (checking optional music add-ons first,
 * then extracting an audio stream at [quality]) and relays it through [DesktopMediaRelay]
 * under the active [WindowsPlaybackVpn.Ticket].
 */
internal suspend fun MusicEntry.prepareOnline(
    ticket: WindowsPlaybackVpn.Ticket,
    quality: MusicAudioQuality = MusicAudioQuality.HIGH,
    addonProfile: String? = null,
    onDiagnosis: (() -> String) -> Unit = {},
): WindowsPreparedMedia {
    val song = checkNotNull(onlineSong)
    WindowsPlaybackVpn.requireCurrent(ticket)
    val alternateUrl = addonProfile?.takeIf { it.isNotBlank() }?.let { profile ->
        runCatching { WindowsMusicAddons.forProfile(profile).resolve(song.title, song.artist, ticket) }.getOrNull()
    }
    val reasons = mutableListOf<String>()
    val extractor = InAppYouTubeExtractor()
    val candidates = alternateUrl?.let { listOf(Triple(it, ONLINE_AUDIO_UA, "add-on")) }
        ?: extractor.extractAudioStreams(song.videoId, quality.maxBitrateKbps) { reasons += it }
            .map { Triple(it.url, it.userAgent.ifBlank { ONLINE_AUDIO_UA }, it.client) }
    // YouTube can hand out links it then refuses, so each one is tried before the player gets it.
    // The last resort is the combined stream NuTube falls back to; the player takes its sound.
    var lease: WindowsPlaybackVpn.Lease? = null
    var target: okhttp3.HttpUrl? = null
    var transport: OkHttpClient = onlineMusicTransport
    var agent = ONLINE_AUDIO_UA
    var source = ""
    var upstream = "not asked"
    // YouTube's combined stream can be a playlist (HLS) instead of one file.
    var playlist = false
    suspend fun accept(address: String, userAgent: String, name: String): Boolean {
        val url = address.toHttpUrlOrNull() ?: return false
        val held = if (WindowsPlaybackVpn.requiresRelay(ticket, url.toString())) WindowsPlaybackVpn.acquire(ticket) else null
        val client = held?.session?.protect(onlineMusicTransport) ?: onlineMusicTransport
        // Ask the way the song will be fetched. With a known length that is in pieces, and the
        // last piece is tried too: a link can give its start and refuse the rest.
        val size = url.queryParameter("clen")?.toLongOrNull()?.takeIf { it > 0L }
        val ranges = if (size == null) listOf("bytes=0-")
            else listOf("bytes=0-${minOf(65_535L, size - 1)}", "bytes=${maxOf(0L, size - 65_536L)}-${size - 1}")
        val refusal = runCatching {
            ranges.firstNotNullOfOrNull { range ->
                client.newCall(Request.Builder().url(url).header("User-Agent", userAgent)
                    .header("Range", range).build()).execute().use {
                    playlist = it.request.url.encodedPath.endsWith(".m3u8", true) ||
                        it.header("Content-Type").orEmpty().contains("mpegurl", true)
                    if (it.isSuccessful) null else "HTTP ${it.code}"
                }
            }
        }.getOrElse { it::class.simpleName ?: "no answer" }
        if (refusal != null) {
            held?.close()
            reasons += "$name stream: $refusal"
            return false
        }
        lease = held
        target = url
        transport = client
        agent = userAgent
        source = name
        return true
    }
    var found = false
    for ((address, userAgent, name) in candidates) {
        if (accept(address, userAgent, name)) { found = true; break }
    }
    if (!found && alternateUrl == null) {
        extractor.extractSingleUrl("https://www.youtube.com/watch?v=${song.videoId}")?.let { found = accept(it, ONLINE_AUDIO_UA, "combined") }
    }
    val chosen = target
        ?: throw OnlineAudioUnavailable(reasons.distinct().take(4).joinToString("; ").ifBlank { "no stream found" })
    try {
        // A playlist names its own parts, so each request goes where the relay asks. A single
        // file always goes to the one signed link.
        val origin = if (playlist) chosen else chosen.newBuilder().query(null).build()
        val relay = DesktopMediaRelay.open(
            origin = origin.toString(),
            transport = Call.Factory { request ->
                WindowsPlaybackVpn.requireCurrent(ticket)
                val forwarded = Request.Builder()
                    .url(if (playlist) request.url else chosen)
                    .method(request.method, null)
                    .header("User-Agent", agent)
                    .header("Accept-Encoding", "identity")
                    .apply {
                        request.header("Range")?.let { header("Range", it) }
                    }
                    .build()
                // Remember what YouTube answered, so a failure can say so.
                val size = chosen.queryParameter("clen")?.toLongOrNull()?.takeIf { it > 0L && !playlist }
                transport.newBuilder().apply {
                    if (size != null) addInterceptor(MusicChunks(transport, size, { code -> upstream = "$code on a later piece" }))
                }.addInterceptor { chain ->
                    chain.proceed(chain.request()).also {
                        upstream = "${it.code} ${it.header("Content-Type").orEmpty().substringBefore(';').take(40)}"
                    }
                }.build().newCall(forwarded)
            },
            checkRoute = { url ->
                WindowsPlaybackVpn.requireCurrent(ticket)
                check(url.isHttps || url.host in setOf("localhost", "127.0.0.1"))
            },
            streamType = if (playlist) "hls" else "single-audio",
        )
        val refused = reasons.distinct().take(3).joinToString(", ")
        onDiagnosis {
            "$source: YouTube $upstream; ${relay.summary()}" + if (refused.isEmpty()) "" else "; earlier: $refused"
        }
        return WindowsPreparedMedia(relay.url, emptyMap(), relay, lease)
    } catch (failure: Throwable) {
        lease?.close()
        throw failure
    }
}
