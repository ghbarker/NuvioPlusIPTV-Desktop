package com.nuvio.app.features.livetv.sports.probe

import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import com.nuvio.app.features.vpn.WindowsPreparedMedia
import com.nuvio.app.features.vpn.prepareWindowsMedia
import com.nuvio.app.features.livetv.stalker.StalkerGateway
import com.nuvio.app.features.trailer.desktop.LibMpv
import com.sun.jna.Pointer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal actual val sportsProbeSupported: Boolean get() = LibMpv.instance != null

// Match the player's public request headers without forwarding credentials to
// arbitrary redirect targets from a background probe.
internal fun sportsProbeHeaderOptions(headers: Map<String, String>): Map<String, String> = buildMap {
    headers.forEach { (name, value) ->
        if (value.isBlank() || value.any { it == '\r' || it == '\n' || it == '\u0000' }) return@forEach
        when {
            name.equals("User-Agent", true) -> put("user-agent", value)
            name.equals("Referer", true) -> put("referrer", value)
            name.equals("Origin", true) -> put("http-header-fields", "Origin: ${value.replace("\\", "\\\\").replace(",", "\\,")}")
        }
    }
}

internal actual suspend fun probeSportsSource(source: SportsProbeSource): SportsProbeResult {
    fun result(status: SportsProbeStatus, detail: String) =
        SportsProbeResult(status, checkedAtMs = LiveTvClock.nowMs(), detail = detail)
    if (StalkerGateway.isLocator(source.url)) return result(SportsProbeStatus.PROTECTED, "Protected portal stream")
    val url = source.url.toHttpUrlOrNull()
        ?: return result(SportsProbeStatus.UNVERIFIED, "Unsupported stream address")
    return withContext(Dispatchers.IO) {
        val api = LibMpv.instance ?: return@withContext result(SportsProbeStatus.UNVERIFIED, "Player unavailable")
        val player = api.mpv_create() ?: return@withContext result(SportsProbeStatus.UNVERIFIED, "Player unavailable")
        val ticket = WindowsPlaybackVpn.current()
        var prepared: WindowsPreparedMedia? = null
        try {
            if (!ticket.enabled && source.stalkerMediaPolicy == null &&
                source.headers.keys.any { it.equals("Authorization", true) || it.equals("Cookie", true) }
            ) return@withContext result(SportsProbeStatus.PROTECTED, "Stream uses sign-in headers")
            val media = try {
                prepareWindowsMedia(ticket, url.toString(), source.headers, source.streamType, source.stalkerMediaPolicy)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@withContext result(SportsProbeStatus.PROTECTED, "The selected protected route is unavailable")
            }
            prepared = media
            val timeout = source.checkTimeoutMs.coerceIn(1_000, SPORTS_ADDON_PROBE_TIMEOUT_MS)
            val options = buildMap { putAll(mapOf(
                "config" to "no", "load-scripts" to "no", "ytdl" to "no",
                "msg-level" to "all=no", "ao" to "null", "vo" to "null", "sid" to "no", "hwdec" to "no",
                "audio-display" to "no", "network-timeout" to (timeout / 1000.0).toString(),
            ))
                putAll(sportsProbeHeaderOptions(media.headers))
                if (media.url.startsWith("http://127.0.0.1:")) put("stream-lavf-o", "http_proxy=")
            }
            if (options.any { (name, value) -> api.mpv_set_option_string(player, name, value) < 0 } ||
                api.mpv_initialize(player) < 0
            ) return@withContext result(SportsProbeStatus.UNVERIFIED, "Player unavailable")
            if (!WindowsPlaybackVpn.isCurrent(ticket) ||
                api.mpv_command(player, arrayOf("loadfile", media.url, "replace")) < 0
            ) {
                return@withContext result(SportsProbeStatus.UNAVAILABLE, "Could not open stream")
            }
            val deadline = System.nanoTime() + timeout * 1_000_000
            while (System.nanoTime() < deadline) {
                ensureActive()
                if (!WindowsPlaybackVpn.isCurrent(ticket)) {
                    return@withContext result(SportsProbeStatus.PROTECTED, "VPN settings changed")
                }
                val event = api.mpv_wait_event(player, 0.08)?.getInt(0) ?: LibMpv.EVENT_NONE
                if (event == LibMpv.EVENT_END_FILE || event == LibMpv.EVENT_SHUTDOWN) {
                    return@withContext result(SportsProbeStatus.UNAVAILABLE, "Stream ended before video played")
                }
                val width = api.property(player, "video-params/w")?.toIntOrNull() ?: 0
                val height = api.property(player, "video-params/h")?.toIntOrNull() ?: 0
                val time = api.property(player, "playback-time")?.toDoubleOrNull()
                if (width > 0 && height > 0 && time != null && time > 0.15) {
                    return@withContext SportsProbeResult(
                        status = SportsProbeStatus.WORKING, width = width, height = height,
                        checkedAtMs = LiveTvClock.nowMs(), playbackVerified = true,
                        frameRate = api.property(player, "estimated-vf-fps")?.toFloatOrNull() ?: 0f,
                    )
                }
            }
            result(SportsProbeStatus.UNVERIFIED, "Timed out")
        } finally {
            prepared?.close()
            api.mpv_terminate_destroy(player)
        }
    }
}

private fun LibMpv.property(player: Pointer, name: String): String? =
    mpv_get_property_string(player, name)?.let { pointer ->
        try { pointer.getString(0, "UTF-8") } finally { mpv_free(pointer) }
    }

internal actual suspend fun sportsProbeTransportChanges(onChange: () -> Unit) {
    WindowsPlaybackVpn.changes.drop(1).collect { onChange() }
}
