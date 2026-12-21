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
    fun audio(track: ServerTrack, quality: MusicQuality): Call
    fun protectedLogin(): String
}

internal class MusicEntry private constructor(
    val file: File?, val source: MusicSource?, val remote: ServerTrack?, val index: Int
) {
    val path get() = file?.path
    val title get() = remote?.song?.title ?: file?.nameWithoutExtension.orEmpty()

    constructor(file: File, index: Int) : this(file, null, null, index)
    constructor(source: MusicSource, remote: ServerTrack, index: Int) : this(null, source, remote, index)
}

private val musicTransport = OkHttpClient.Builder().readTimeout(35, TimeUnit.SECONDS)
    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()

// Player-facing URLs never contain a server name, password, song path or Subsonic token.
// Each range read is signed again and belongs to the same playback protection policy.
internal suspend fun MusicEntry.prepare(ticket: WindowsPlaybackVpn.Ticket): WindowsPreparedMedia {
    val server = checkNotNull(source)
    val song = checkNotNull(remote)
    val address = server.playback(song).url
    val lease = if (WindowsPlaybackVpn.requiresRelay(ticket, address.toString())) WindowsPlaybackVpn.acquire(ticket) else null
    try {
        val transport = lease?.session?.protect(musicTransport) ?: musicTransport
        val origin = address.newBuilder().query(null).build()
        val relay = DesktopMediaRelay.open(origin.toString(), Call.Factory { request ->
            WindowsPlaybackVpn.requireCurrent(ticket)
            check(request.url == origin)
            val fresh = server.playback(song)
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
