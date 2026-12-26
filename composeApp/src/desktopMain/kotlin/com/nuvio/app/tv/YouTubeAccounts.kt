/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.i18n.tx
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.vpn.appWebVpn
import com.sun.jna.platform.win32.Crypt32Util
import kotlinx.coroutines.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.awt.Desktop
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.Base64
import java.util.concurrent.TimeUnit

@Serializable
internal data class YouTubeAccount(val id: String, val name: String, val refresh: String)

@Serializable
private data class YouTubeVault(
    val key: String = "", val clientId: String = "", val secret: String = "",
    val accounts: List<YouTubeAccount> = emptyList(), val selected: String = "",
)

/** Local, profile-scoped credentials. Nothing in this vault participates in settings sync. */
internal class YouTubeAccounts(
    private val store: DesktopStorage.Store,
    private val client: Call.Factory = OkHttpClient.Builder().addInterceptor(appWebVpn(redirects = false))
        .followRedirects(false).callTimeout(20, TimeUnit.SECONDS).build(),
    private val tokenEndpoint: HttpUrl = "https://oauth2.googleapis.com/token".toHttpUrl(),
) {
    private var vault = read()
    var revision by mutableIntStateOf(0)
        private set
    private var accessToken: String? = null
    private var expires = 0L
    private val mutex = kotlinx.coroutines.sync.Mutex()
    val key get() = vault.key
    val clientId get() = vault.clientId
    val secret get() = vault.secret
    val accounts get() = vault.accounts
    val selected get() = vault.selected
    val configured get() = clientId.isNotBlank() && secret.isNotBlank()

    private fun read(): YouTubeVault = runCatching {
        val data = store.rawGet("youtube_vault") ?: return YouTubeVault()
        val bytes = Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(data))
        try { Json.decodeFromString<YouTubeVault>(bytes.decodeToString()) } finally { bytes.fill(0) }
    }.getOrDefault(YouTubeVault())

    @Synchronized private fun save(next: YouTubeVault) {
        val bytes = Json.encodeToString(YouTubeVault.serializer(), next).encodeToByteArray()
        val encrypted = try { Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(bytes)) }
            finally { bytes.fill(0) }
        store.updateRaw { it["youtube_vault"] = encrypted }
        vault = next
        revision++
    }

    @Synchronized fun configure(key: String, id: String, secret: String) {
        val changed = id.trim() != vault.clientId || secret.trim() != vault.secret
        save(vault.copy(key = key.trim().take(256), clientId = id.trim().take(300), secret = secret.trim().take(300),
            accounts = if (changed) emptyList() else accounts, selected = if (changed) "" else selected))
        accessToken = null
        expires = 0
    }

    @Synchronized fun select(id: String) {
        if (accounts.none { it.id == id }) return
        save(vault.copy(selected = id))
        accessToken = null
        expires = 0
    }

    @Synchronized fun remove(id: String) {
        val remaining = accounts.filterNot { it.id == id }
        save(vault.copy(accounts = remaining, selected = selected.takeUnless { it == id } ?: remaining.firstOrNull()?.id.orEmpty()))
        accessToken = null
        expires = 0
    }

    private suspend fun token(fields: Map<String, String>, clientId: String, secret: String): JsonObject? {
        val form = FormBody.Builder().apply {
            (fields + mapOf("client_id" to clientId, "client_secret" to secret)).forEach { (k, v) -> add(k, v) }
        }.build()
        val request = Request.Builder().url(tokenEndpoint).post(form).build()
        return client.newCall(request).readMusicResponse<JsonObject?>(null) { response ->
            if (!response.isSuccessful) return@readMusicResponse null
            val source = response.body?.source() ?: return@readMusicResponse null
            if (source.request(65537)) return@readMusicResponse null
            Json.parseToJsonElement(source.readUtf8()) as? JsonObject
        }
    }

    suspend fun access(): String? {
        mutex.lock()
        try {
            val session = synchronized(this) {
                val account = accounts.find { it.id == selected } ?: return null
                if (System.currentTimeMillis() + 60_000 < expires) return accessToken
                Triple(revision, account, vault.clientId to vault.secret)
            }
            val response = token(mapOf("grant_type" to "refresh_token", "refresh_token" to session.second.refresh),
                session.third.first, session.third.second) ?: return null
            val value = response["access_token"]?.jsonPrimitive?.contentOrNull ?: return null
            synchronized(this) {
                // Switching away and back also invalidates an in-flight refresh.
                if (revision != session.first || selected != session.second.id) return null
                accessToken = value
                expires = System.currentTimeMillis() + (response["expires_in"]?.jsonPrimitive?.longOrNull ?: 300) * 1000
                return value
            }
        } finally { mutex.unlock() }
    }

    /** Opens the system browser only after the user explicitly requests sign-in. */
    suspend fun signIn(): Boolean = withContext(Dispatchers.IO) {
        if (!configured || !Desktop.isDesktopSupported()) return@withContext false
        val configuration = synchronized(this@YouTubeAccounts) { Triple(revision, clientId, secret) }
        val idAtStart = configuration.second
        val verifier = YouTubeOAuth.random()
        val state = YouTubeOAuth.random()
        val code = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 1000
            val redirect = "http://127.0.0.1:${server.localPort}/"
            val url = "https://accounts.google.com/o/oauth2/v2/auth".toHttpUrl().newBuilder()
                .addQueryParameter("client_id", idAtStart).addQueryParameter("redirect_uri", redirect)
                .addQueryParameter("response_type", "code").addQueryParameter("scope", "https://www.googleapis.com/auth/youtube.force-ssl")
                .addQueryParameter("access_type", "offline").addQueryParameter("prompt", "consent select_account")
                .addQueryParameter("state", state).addQueryParameter("code_challenge", YouTubeOAuth.challenge(verifier))
                .addQueryParameter("code_challenge_method", "S256").build()
            Desktop.getDesktop().browse(url.toUri())
            val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3)
            var received: YouTubeOAuth.Callback? = null
            while (received == null && System.nanoTime() < deadline) {
                ensureActive()
                val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
                socket.use {
                    it.soTimeout = 3000
                    val reader = it.getInputStream().bufferedReader(Charsets.US_ASCII)
                    val line = buildString { repeat(4096) {
                        val c = reader.read()
                        if (c < 0 || c == 10) return@buildString
                        append(c.toChar())
                    } }
                    val parts = line.trim().split(' ')
                    received = if (parts.size == 3 && parts[0] == "GET") YouTubeOAuth.callback(parts[1], state) else null
                    val message = tx(Res.string.wct_you_can_close_this_window_and_return_to)
                    it.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: ${message.toByteArray().size}\r\n\r\n$message").toByteArray())
                }
            }
            val authCode = received?.code ?: return@withContext false
            val response = token(mapOf("grant_type" to "authorization_code", "code" to authCode,
                "code_verifier" to verifier, "redirect_uri" to redirect), idAtStart, configuration.third) ?: return@withContext false
            response
        }
        val refresh = code["refresh_token"]?.jsonPrimitive?.contentOrNull ?: return@withContext false
        val access = code["access_token"]?.jsonPrimitive?.contentOrNull ?: return@withContext false
        val identity = client.newCall(Request.Builder()
            .url("https://www.googleapis.com/youtube/v3/channels?part=snippet&mine=true")
            .header("Authorization", "Bearer $access").build()).readMusicResponse<Pair<String, String>?>(null) { response ->
            if (!response.isSuccessful) return@readMusicResponse null
            val source = response.body?.source() ?: return@readMusicResponse null
            if (source.request(65537)) return@readMusicResponse null
            val item = Json.parseToJsonElement(source.readUtf8()).jsonObject["items"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: return@readMusicResponse null
            val channelId = item["id"]?.jsonPrimitive?.contentOrNull ?: return@readMusicResponse null
            channelId to (item["snippet"]?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull ?: channelId)
        } ?: return@withContext false
        synchronized(this@YouTubeAccounts) {
            if (revision != configuration.first || clientId != idAtStart) return@withContext false
            val account = YouTubeAccount(identity.first, identity.second, refresh)
            save(vault.copy(accounts = accounts.filterNot { it.id == account.id } + account, selected = account.id))
            accessToken = access
            expires = System.currentTimeMillis() + (code["expires_in"]?.jsonPrimitive?.longOrNull ?: 300) * 1000
        }
        true
    }

    companion object {
        private val profiles = mutableMapOf<String, YouTubeAccounts>()
        @Synchronized fun forProfile(profile: String): YouTubeAccounts = profiles.getOrPut(profile) {
            YouTubeAccounts(DesktopStorage.store("youtube-accounts-$profile"))
        }
    }
}
