package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.livetv.model.DrmInfo
import com.nuvio.app.features.streams.toStreamClearKeys
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal sealed interface DesktopPlaybackProtection {
    data object Clear : DesktopPlaybackProtection

    // Secret values are deliberately omitted from the implementation's string representation.
    class InlineClearKey(val pairs: String) : DesktopPlaybackProtection

    class LicenseServer(val url: HttpUrl, val headers: Map<String, String>, val manifestType: String?) : DesktopPlaybackProtection

    class Rejected(val message: String) : DesktopPlaybackProtection
}

internal fun desktopPlaybackProtection(
    playlistDrm: DrmInfo?,
    addonKeys: String? = null,
): DesktopPlaybackProtection {
    if (playlistDrm != null) {
        val scheme = playlistDrm.scheme.trim().lowercase()
        val license = playlistDrm.license.trim()
        when (scheme) {
            "widevine" -> return DesktopPlaybackProtection.Rejected("This channel requires Widevine DRM, which is unavailable in this Windows player.")
            "playready" -> return DesktopPlaybackProtection.Rejected("This channel requires PlayReady DRM, which is unavailable in this Windows player.")
            "clearkey" -> if (license.startsWith("https://", true) || license.startsWith("http://", true)) {
                val url = license.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
                    ?: return DesktopPlaybackProtection.Rejected("The channel supplied an invalid ClearKey license address.")
                return DesktopPlaybackProtection.LicenseServer(url, playlistDrm.licenseHeaders, playlistDrm.manifestType)
            }
            else -> return DesktopPlaybackProtection.Rejected("This channel uses a DRM scheme the Windows player does not support.")
        }
        return parseDesktopInlineClearKey(license)
    }
    return addonKeys?.let(::parseDesktopInlineClearKey) ?: DesktopPlaybackProtection.Clear
}

internal fun parseDesktopInlineClearKey(raw: String): DesktopPlaybackProtection {
    fun rejected() = DesktopPlaybackProtection.Rejected("The source supplied an invalid ClearKey DRM configuration.")
    if (raw.length !in 1..8192) return rejected()
    val text = raw.trim()
    val values: JsonElement = if (text.startsWith("{") || text.startsWith("[")) {
        val parsed = runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: return rejected()
        val keys = (parsed as? JsonObject)?.get("keys") ?: parsed
        if (keys is JsonArray && keys.any { entry ->
                val item = entry as? JsonObject ?: return@any true
                val type = item["kty"]
                type != null && (type !is JsonPrimitive || !type.isString || type.content != "oct")
            }
        ) return rejected()
        keys
    } else {
        JsonPrimitive(text)
    }
    val supplied = when (values) {
        is JsonArray -> values.size
        is JsonObject -> values.size
        is JsonPrimitive -> values.content.split(',', ';').size
    }
    if (supplied !in 1..32) return rejected()
    val pairs = values.toStreamClearKeys() ?: return rejected()
    val normalized = pairs.split(',')
    if (normalized.size != supplied || normalized.map { it.substringBefore(':') }.distinct().size != supplied) {
        return rejected()
    }
    if (normalized.map { it.substringAfter(':') }.distinct().size > 1) {
        return DesktopPlaybackProtection.Rejected("The Windows player cannot use streams that require more than one ClearKey content key.")
    }
    return DesktopPlaybackProtection.InlineClearKey(pairs)
}
