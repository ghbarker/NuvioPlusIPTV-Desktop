/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/homelessbrian/NuvioPlusIPTV
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import com.sun.jna.platform.win32.Crypt32Util
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

// Keep the secret out of generated toString methods, sync, diagnostics and backup exports.
@kotlinx.serialization.Serializable
internal class HookConfig(val url: String, val options: WebhookOptions)

internal object PlaybackHooks {
    private val config = MutableStateFlow<HookConfig?>(null)
    private val file get() = DesktopStorage.rootDir.resolve("playback-hook.dat")
    private val disabled = HookConfig("", WebhookOptions())

    @Synchronized fun load(): HookConfig {
        config.value?.let { return it }
        val value = runCatching {
            val clear = Crypt32Util.cryptUnprotectData(Files.readAllBytes(file))
            try { Json.decodeFromString<HookConfig>(clear.decodeToString()) } finally { clear.fill(0) }
        }.getOrDefault(disabled)
        config.value = value
        return value
    }

    @Synchronized fun save(next: HookConfig) {
        require(next.url.isEmpty() || validWebhook(next.url))
        val effective = if (next.url.isEmpty()) disabled else if (next.url != load().url)
            HookConfig(next.url, next.options.copy(enabled = false)) else next
        if (effective === disabled) {
            Files.deleteIfExists(file)
        } else {
            val clear = Json.encodeToString(HookConfig.serializer(), effective).encodeToByteArray()
            val bytes = try { Crypt32Util.cryptProtectData(clear) } finally { clear.fill(0) }
            Files.createDirectories(file.parent)
            val temp = Files.createTempFile(file.parent, "hook-", ".tmp")
            try {
                Files.write(temp, bytes)
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally { Files.deleteIfExists(temp) }
        }
        config.value = effective
    }

    private class Pending(val config: HookConfig, val event: PlaybackEvent)
    private val client by lazy { webhookClient() }
    private val queue by lazy {
        // Serial, bounded and deliberately transient. Never replay old lighting commands on restart.
        val channel = Channel<Pending>(12, BufferOverflow.DROP_OLDEST)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (pending in channel) {
                if (config.value === pending.config && System.currentTimeMillis() - pending.event.time < 5000) {
                    postWebhook(client, pending.config.url, pending.event)
                }
            }
        }
        channel
    }

    fun enqueue(config: HookConfig, event: PlaybackEvent) {
        if (this.config.value !== config) return
        if (event.item?.allowed(config.options) == true) queue.trySend(Pending(config, event))
    }

    suspend fun test(config: HookConfig): Boolean = withContext(Dispatchers.IO) {
        postWebhook(client, config.url, PlaybackEvent("webhook_test", null))
    }
}

internal fun validWebhook(url: String): Boolean {
    if (url.length > 2048 || url.any { it.isWhitespace() || it.isISOControl() }) return false
    val parsed = url.toHttpUrlOrNull() ?: return false
    if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty() || parsed.fragment != null) return false
    if (parsed.isHttps) return true
    val host = parsed.host
    if (host == "localhost" || host == "::1" || host.endsWith(".local") || host.endsWith(".home.arpa")) return true
    val parts = host.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4 || parts.any { it !in 0..255 } || parts.joinToString(".") != host) return false
    return parts[0] == 10 || parts[0] == 127 || (parts[0] == 172 && parts[1] in 16..31) ||
        (parts[0] == 192 && parts[1] == 168)
}

internal fun webhookClient() = OkHttpClient.Builder()
    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
    .callTimeout(3, TimeUnit.SECONDS).connectTimeout(2, TimeUnit.SECONDS)
    .build()

internal fun postWebhook(client: Call.Factory, url: String, event: PlaybackEvent): Boolean {
    if (!validWebhook(url)) return false
    return try {
        // Home automation receivers can close an idle socket without announcing it.
        // Avoid replaying a non-idempotent action or losing the next event to a stale socket.
        val request = Request.Builder().url(url).header("Connection", "close")
            .post(event.json().toRequestBody("application/json".toMediaType())).build()
        client.newCall(request).execute().use { it.isSuccessful }
    } catch (_: Exception) {
        // A network exception can contain the complete secret webhook address.
        false
    }
}
