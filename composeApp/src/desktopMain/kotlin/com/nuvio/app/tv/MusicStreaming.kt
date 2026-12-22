/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.features.player.desktop.DesktopMediaRelay
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import com.nuvio.app.features.vpn.WindowsPreparedMedia
import okhttp3.*
import java.io.File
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
    val file: File?, val source: MusicSource?, val remote: ServerTrack?
) {
    val path get() = file?.path
    val title get() = remote?.song?.title ?: file?.nameWithoutExtension.orEmpty()

    constructor(file: File) : this(file, null, null)
    constructor(source: MusicSource, remote: ServerTrack) : this(null, source, remote)
}

private val musicTransport = OkHttpClient.Builder().readTimeout(35, TimeUnit.SECONDS)
    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()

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
