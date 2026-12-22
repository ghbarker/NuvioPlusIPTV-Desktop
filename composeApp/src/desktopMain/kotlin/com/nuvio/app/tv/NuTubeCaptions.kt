/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.features.trailer.TrailerCaption
import com.nuvio.app.features.trailer.TrailerExtractionPlatform
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Only accept caption URLs from the video service. Never send account credentials. */
internal fun nuTubeCaptionUrl(raw: String): HttpUrl? {
    val url = raw.toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null) return null
    val trusted = listOf("youtube.com", "googlevideo.com").any { url.host == it || url.host.endsWith(".$it") }
    if (!trusted || !url.encodedPath.contains("timedtext")) return null
    return url.newBuilder().setQueryParameter("fmt", "vtt").build()
}

internal fun validWebVtt(bytes: ByteArray): Boolean =
    bytes.size <= 4 * 1024 * 1024 &&
        bytes.decodeToString().removePrefix("\uFEFF").let { it == "WEBVTT" || it.startsWith("WEBVTT\n") || it.startsWith("WEBVTT\r") || it.startsWith("WEBVTT ") }

/** Fetch through the same protected route as playback, then hand the player a local file. */
internal suspend fun downloadNuTubeCaption(
    track: TrailerCaption, ticket: WindowsPlaybackVpn.Ticket,
): File? = withContext(Dispatchers.IO) {
    val url = nuTubeCaptionUrl(track.url) ?: return@withContext null
    var lease: WindowsPlaybackVpn.Lease? = null
    try {
        WindowsPlaybackVpn.requireCurrent(ticket)
        val base = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(20, TimeUnit.SECONDS).build()
        val client = if (ticket.enabled) {
            lease = WindowsPlaybackVpn.acquire(ticket)
            lease.session.protect(base)
        } else base
        val request = Request.Builder().url(url).apply {
            TrailerExtractionPlatform.defaultHeaders.forEach { (key, value) -> header(key, value) }
        }.build()
        val bytes = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            val body = response.body ?: return@withContext null
            if (body.source().request(4L * 1024 * 1024 + 1)) return@withContext null
            body.bytes()
        }
        WindowsPlaybackVpn.requireCurrent(ticket)
        if (!validWebVtt(bytes)) return@withContext null
        val file = Files.createTempFile("nuvio-caption-", ".vtt").toFile()
        try { file.writeBytes(bytes); file } catch (failure: Exception) { file.delete(); throw failure }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    } finally {
        lease?.close()
    }
}
