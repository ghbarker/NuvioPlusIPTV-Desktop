package com.nuvio.app.features.vpn

import com.nuvio.app.features.livetv.stalker.DesktopStalkerRelay
import com.nuvio.app.features.livetv.stalker.StalkerMediaPolicy
import java.io.Closeable
import com.nuvio.app.features.livetv.data.LiveTvDns
import com.nuvio.app.features.livetv.data.desktopXtreamRoutes
import com.nuvio.app.features.player.desktop.DesktopMediaRelay
import com.nuvio.app.features.player.sanitizePlaybackHeaders
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit

internal fun usesXtreamRelay(url: String, type: String?): Boolean {
    if (type.equals("dash", true) || !url.startsWith("http", true)) return false
    val parsed = url.toHttpUrlOrNull() ?: return false
    if (parsed.encodedPath.endsWith(".mpd", true)) return false
    return desktopXtreamRoutes().attempts(url).isNotEmpty()
}

private val directMedia by lazy {
    OkHttpClient.Builder().dns(LiveTvDns.provider).readTimeout(45, TimeUnit.SECONDS)
        .followSslRedirects(false).build()
}

internal class WindowsPreparedMedia(
    val url: String,
    val headers: Map<String, String>,
    private val relay: Closeable? = null,
    private val lease: WindowsPlaybackVpn.Lease? = null,
) : Closeable {
    override fun close() {
        try { relay?.close() } finally { lease?.close() }
    }
}

/** Called from the owning player's IO scope. Close the result even when player creation fails. */
internal suspend fun prepareWindowsMedia(
    ticket: WindowsPlaybackVpn.Ticket,
    url: String,
    headers: Map<String, String>,
    streamType: String?,
    stalkerPolicy: StalkerMediaPolicy?,
): WindowsPreparedMedia {
    if (WindowsPlaybackVpn.requiresRelay(ticket, url)) {
        val lease = WindowsPlaybackVpn.acquire(ticket)
        try {
            val relay = WindowsVpnMedia.open(url, headers, streamType, lease.session, {
                WindowsPlaybackVpn.requireCurrent(ticket)
            }, stalkerPolicy)
            return WindowsPreparedMedia(relay.url, emptyMap(), relay, lease)
        } catch (failure: Throwable) {
            lease.close()
            throw failure
        }
    }
    if (stalkerPolicy == null && usesXtreamRelay(url, streamType)) {
        val source = checkNotNull(url.toHttpUrlOrNull())
        val allowed = sanitizePlaybackHeaders(headers)
        val client = directMedia.newBuilder()
            .addInterceptor(desktopXtreamRoutes().interceptor)
            .addNetworkInterceptor { chain ->
                WindowsPlaybackVpn.requireCurrent(ticket)
                val request = chain.request()
                val target = request.url
                val local = target.scheme == source.scheme && target.host == source.host && target.port == source.port
                val builder = request.newBuilder()
                allowed.forEach { (name, value) ->
                    if (name.equals("User-Agent", true) || (local && name.lowercase() !in
                            setOf("host", "connection", "range", "content-length", "accept-encoding", "proxy-authorization")))
                        builder.header(name, value)
                }
                chain.proceed(builder.build())
            }.build()
        val transport = DesktopMediaRelay.open(url, client, { WindowsPlaybackVpn.requireCurrent(ticket) }, streamType)
        return WindowsPreparedMedia(transport.url, emptyMap(), transport)
    }
    val relay = stalkerPolicy?.let { DesktopStalkerRelay.open(url, it, streamType) }
    return if (relay == null) WindowsPreparedMedia(url, headers)
    else WindowsPreparedMedia(relay.url, emptyMap(), relay)
}