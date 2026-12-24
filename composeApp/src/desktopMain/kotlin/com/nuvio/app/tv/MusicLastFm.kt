/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.vpn.appWebVpn
import com.sun.jna.platform.win32.Crypt32Util
import java.security.MessageDigest
import java.util.Base64
import java.util.HexFormat
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class LastFmTrack(val title: String, val artist: String, val album: String)
internal data class LastFmPlay(val track: LastFmTrack, val beganAt: Long, val duration: Int)
internal class LastFmSession(val user: String, val token: String)
internal data class LastFmStatus(val user: String, val enabled: Boolean)

/** Counts forward audio time, bounded by elapsed listening time. Each playback can report once. */
internal class LastFmListen(private val beganAt: Long) {
    private data class Sample(val positionMs: Long, val clockMs: Long, val eligible: Boolean)
    private var previous: Sample? = null
    private var listenedMs = 0L
    private var sent = false

    fun sample(track: LastFmTrack, positionMs: Long, durationMs: Long, clockMs: Long, eligible: Boolean): LastFmPlay? {
        if (sent) return null
        val before = previous
        previous = Sample(positionMs, clockMs, eligible)
        if (durationMs <= 30_000 || !eligible || before?.eligible != true) return null
        val advanceMs = (positionMs - before.positionMs).coerceAtLeast(0L)
        val elapsedMs = (clockMs - before.clockMs).coerceAtLeast(0L)
        listenedMs += minOf(advanceMs, elapsedMs)
        if (listenedMs < minOf(durationMs / 2, 240_000L)) return null
        sent = true
        return LastFmPlay(track, beganAt, (durationMs / 1000).toInt())
    }
}

internal class MusicLastFmApi(
    private val key: String,
    private val secret: String,
    private val endpoint: HttpUrl = "https://ws.audioscrobbler.com/2.0/".toHttpUrl(),
    private val client: Call.Factory = OkHttpClient.Builder()
        .addInterceptor(appWebVpn(redirects = false))
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .build(),
) {
    suspend fun token(): String? = send("auth.getToken")?.string("token")?.takeIf(String::isNotBlank)

    fun approvalUrl(token: String): HttpUrl = "https://www.last.fm/api/auth/".toHttpUrl().newBuilder()
        .addQueryParameter("api_key", key)
        .addQueryParameter("token", token)
        .build()

    suspend fun session(token: String): LastFmSession? {
        val result = send("auth.getSession", mapOf("token" to token))?.get("session") as? JsonObject ?: return null
        val user = result.string("name")?.takeIf(String::isNotBlank) ?: return null
        val session = result.string("key")?.takeIf(String::isNotBlank) ?: return null
        return LastFmSession(user, session)
    }

    enum class Sent { YES, REFUSED, TRY_LATER }

    suspend fun scrobble(account: LastFmSession, play: LastFmPlay): Boolean = submit(account, play) == Sent.YES

    suspend fun submit(account: LastFmSession, play: LastFmPlay): Sent {
        val values = mutableMapOf(
            "sk" to account.token,
            "artist" to play.track.artist,
            "track" to play.track.title,
            "timestamp" to play.beganAt.toString(),
            "duration" to play.duration.toString(),
        )
        if (play.track.album.isNotBlank()) values["album"] = play.track.album
        var refusal: Int? = null
        val answer = send("track.scrobble", values, post = true) { refusal = it }
            ?: return if (refusal == null || refusal in WORTH_ANOTHER_TRY) Sent.TRY_LATER else Sent.REFUSED
        val result = answer["scrobbles"] as? JsonObject
        return if ((result?.get("@attr") as? JsonObject)?.string("accepted") == "1") Sent.YES else Sent.REFUSED
    }

    private suspend fun send(
        method: String,
        args: Map<String, String> = emptyMap(),
        post: Boolean = false,
        onRefused: (Int) -> Unit = {},
    ): JsonObject? {
        val signed = args + mapOf("method" to method, "api_key" to key)
        val signatureInput = signed.toSortedMap().entries.joinToString("") { (name, value) -> name + value } + secret
        // Last.fm specifies MD5 for its method signature and excludes the response format.
        val signature = HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(signatureInput.encodeToByteArray()))
        val fields = signed + mapOf("api_sig" to signature, "format" to "json")
        val request = if (post) {
            val body = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
            Request.Builder().url(endpoint).post(body).build()
        } else {
            val url = endpoint.newBuilder().apply { fields.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
            Request.Builder().url(url).build()
        }
        return client.newCall(request).readMusicResponse<JsonObject?>(null) { response ->
            val body = response.body ?: return@readMusicResponse null
            if (body.source().request(64 * 1024 + 1L)) return@readMusicResponse null
            // A refusal can come as HTTP 403 with its reason in the body.
            val answer = runCatching { Json.parseToJsonElement(body.string()) as? JsonObject }.getOrNull()
            answer?.string("error")?.toIntOrNull()?.let(onRefused)
            answer?.takeIf { response.isSuccessful && it["error"] == null }
        }
    }

    private fun JsonObject.string(field: String) = (get(field) as? JsonPrimitive)?.contentOrNull

    companion object {
        /** Session expired, service offline, a passing error, too many requests. */
        private val WORTH_ANOTHER_TRY = setOf(9, 11, 16, 29)

        fun from(key: String, secret: String): MusicLastFmApi? {
            if (!key.matches(Regex("[a-fA-F0-9]{32}")) || !secret.matches(Regex("[a-fA-F0-9]{32}"))) return null
            return MusicLastFmApi(key, secret)
        }
        fun configured(): MusicLastFmApi? {
            val key = System.getenv("NUVIO_LASTFM_API_KEY")?.trim().orEmpty()
            val secret = System.getenv("NUVIO_LASTFM_API_SECRET")?.trim().orEmpty()
            return from(key, secret)
        }
    }
}

internal class MusicLastFm(
    val api: MusicLastFmApi,
    private val store: DesktopStorage.Store,
    private val scope: CoroutineScope,
    private val problem: MutableStateFlow<String?>,
) {
    private class Grant(val account: LastFmSession, val job: Job)

    /** A finished play that hasn't reached Last.fm yet. */
    @Serializable
    private data class Waiting(val user: String, val title: String, val artist: String, val album: String, val beganAt: Long, val duration: Int)
    private val sending = Mutex()
    private var account: LastFmSession? = null
    @Volatile private var grant: Grant? = null
    private val _status = MutableStateFlow<LastFmStatus?>(null)
    val status = _status.asStateFlow()

    @Synchronized fun deactivate() {
        grant?.job?.cancel()
        grant = null
        account = null
        _status.value = null
    }

    @Synchronized
    fun restore() {
        val saved = store.rawGet("lastfm_session") ?: return
        val bytes = Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(saved))
        val values = try { bytes.decodeToString().split('\n', limit = 2) } finally { bytes.fill(0) }
        require(values.size == 2 && values.all(String::isNotBlank))
        apply(LastFmSession(values[0], values[1]), store.getBoolean("lastfm_enabled") == true)
    }

    suspend fun save(account: LastFmSession?, enabled: Boolean) = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext().job
        synchronized(this@MusicLastFm) {
            scope.coroutineContext.ensureActive()
            val protected = account?.let {
                val bytes = "${it.user}\n${it.token}".encodeToByteArray()
                try { Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(bytes)) }
                finally { bytes.fill(0) }
            }
            store.updateRaw(guard = {
                job.ensureActive()
                scope.coroutineContext.ensureActive()
            }) {
                if (protected == null) {
                    it.remove("lastfm_session")
                    it.remove("lastfm_enabled")
                } else {
                    it["lastfm_session"] = protected
                    it["lastfm_enabled"] = enabled.toString()
                }
            }
            apply(account, enabled)
        }
    }

    suspend fun enabled(enabled: Boolean) {
        val current = synchronized(this) { account } ?: return
        save(current, enabled)
    }

    private fun apply(next: LastFmSession?, enabled: Boolean) {
        grant?.job?.cancel()
        account = next
        grant = next?.takeIf { enabled }?.let { Grant(it, Job(scope.coroutineContext.job)) }
        _status.value = next?.let { LastFmStatus(it.user, enabled) }
        grant?.let { current -> scope.launch(current.job) { sendWaiting(current) } }
    }

    /** Reads, changes and saves the waiting plays in one step. Last.fm ignores plays older than two weeks. */
    @Synchronized
    private fun waiting(change: (List<Waiting>) -> List<Waiting> = { it }): List<Waiting> {
        val saved = runCatching { Json.decodeFromString<List<Waiting>>(store.rawGet("lastfm_waiting") ?: "[]") }.getOrDefault(emptyList())
        val now = System.currentTimeMillis() / 1000
        val kept = change(saved).filter { now - it.beganAt < 14 * 24 * 3600L }.takeLast(200)
        if (kept != saved) store.updateRaw { it["lastfm_waiting"] = Json.encodeToString(kept) }
        return kept
    }

    /** Sends the waiting plays, oldest first, until one has to wait longer. */
    private suspend fun sendWaiting(current: Grant) = sending.withLock {
        while (grant === current) {
            val next = waiting().firstOrNull { it.user == current.account.user } ?: break
            val sent = api.submit(current.account, LastFmPlay(LastFmTrack(next.title, next.artist, next.album), next.beganAt, next.duration))
            if (grant !== current) break
            if (sent == MusicLastFmApi.Sent.TRY_LATER) {
                problem.value = "Last.fm could not be reached. This track will be sent later."
                break
            }
            if (sent == MusicLastFmApi.Sent.REFUSED) problem.value = "Last.fm could not record this track."
            waiting { it - next }
        }
    }

    fun onTrackStarted(): ((LastFmPlay) -> Unit)? {
        val current = grant ?: return null
        return { play ->
            scope.launch(current.job) {
                if (grant !== current || !isActive) return@launch
                // Saved before it's sent, so a failed request or a closed app doesn't lose it.
                waiting { it + Waiting(current.account.user, play.track.title, play.track.artist, play.track.album, play.beganAt, play.duration) }
                sendWaiting(current)
            }
        }
    }
}
