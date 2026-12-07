package com.nuvio.app.features.vpn

import com.nuvio.app.features.livetv.stalker.DesktopStalkerRelay
import com.nuvio.app.features.livetv.stalker.StalkerMediaPolicy
import java.io.Closeable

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
            val relay = WindowsWireGuardMedia.open(url, headers, streamType, lease.session, {
                WindowsPlaybackVpn.requireCurrent(ticket)
            }, stalkerPolicy)
            return WindowsPreparedMedia(relay.url, emptyMap(), relay, lease)
        } catch (failure: Throwable) {
            lease.close()
            throw failure
        }
    }
    val relay = stalkerPolicy?.let { DesktopStalkerRelay.open(url, it, streamType) }
    return if (relay == null) WindowsPreparedMedia(url, headers)
    else WindowsPreparedMedia(relay.url, emptyMap(), relay)
}