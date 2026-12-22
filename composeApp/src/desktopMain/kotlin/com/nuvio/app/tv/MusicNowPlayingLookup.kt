/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.features.vpn.appWebVpn
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

private val lyricsClient by lazy {
    OkHttpClient.Builder().addInterceptor(appWebVpn(redirects = false))
        .callTimeout(12, TimeUnit.SECONDS).retryOnConnectionFailure(false)
        .followRedirects(false).followSslRedirects(false).build()
}

internal sealed interface LyricsLookup {
    data class Found(val lines: List<MusicLyric>) : LyricsLookup
    data object Missing : LyricsLookup
    data object Unavailable : LyricsLookup
}

internal suspend fun lookupMusicLyrics(
    title: String,
    artist: String,
    duration: Int,
    client: Call.Factory = lyricsClient,
    endpoint: HttpUrl = "https://lrclib.net/api/get".toHttpUrl(),
): LyricsLookup {
    val url = endpoint.newBuilder()
        .addQueryParameter("track_name", title.take(300))
        .addQueryParameter("artist_name", artist.take(300))
        .apply { if (duration in 1..3600) addQueryParameter("duration", duration.toString()) }
        .build()
    val request = Request.Builder().url(url)
        .header("User-Agent", "NuvioPlusIPTV-Desktop/${AppVersionConfig.VERSION_NAME} (https://github.com/ghbarker/NuvioPlusIPTV-Desktop)")
        .header("Accept", "application/json")
        .build()
    return client.newCall(request).readMusicResponse(LyricsLookup.Unavailable) { response ->
        if (response.code == 404) return@readMusicResponse LyricsLookup.Missing
        if (!response.isSuccessful) return@readMusicResponse LyricsLookup.Unavailable
        val contentType = response.body.contentType()
        if (contentType?.type != "application" || contentType.subtype != "json")
            return@readMusicResponse LyricsLookup.Unavailable
        val bytes = response.body.byteStream().readNBytes(musicLyricsLimit + 1)
        if (bytes.size > musicLyricsLimit) return@readMusicResponse LyricsLookup.Unavailable
        val json = Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
            ?: return@readMusicResponse LyricsLookup.Unavailable
        val lines = sequenceOf("syncedLyrics", "plainLyrics").mapNotNull { key ->
            (json[key] as? JsonPrimitive)?.contentOrNull?.let(::parseMusicLyrics)
        }.firstOrNull()
        if (lines == null) LyricsLookup.Missing else LyricsLookup.Found(lines)
    }
}

internal suspend fun <T> Call.readMusicResponse(failure: T, read: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) {
                val value = response.use {
                    if (!continuation.isActive) return
                    try { read(it) } catch (_: Exception) { failure }
                }
                continuation.resume(value)
            }

            override fun onFailure(call: Call, e: IOException) {
                continuation.resume(failure)
            }
        })
    }
