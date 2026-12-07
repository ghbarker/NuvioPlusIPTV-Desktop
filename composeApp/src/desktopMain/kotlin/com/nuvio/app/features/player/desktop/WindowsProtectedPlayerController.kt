package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.player.AudioTrack
import com.nuvio.app.features.player.PlayerControlsAction
import com.nuvio.app.features.player.PlayerEngineController
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.SubtitleTrack
import java.io.Closeable
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun interface WindowsProtectedWebSink {
    fun onMessage(message: String)
}

internal object WindowsProtectedPlayerBridge {
    external fun create(host: Long, page: String, profile: String, sink: WindowsProtectedWebSink): Long
    external fun send(handle: Long, message: String)
    external fun dispose(handle: Long)
}

internal class WindowsProtectedPlayerController(
    private val initialPositionMs: Long,
    playAtStart: Boolean,
    private val onAction: (PlayerControlsAction) -> Boolean,
    private val onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    private val onPositionHandled: (Boolean) -> Unit,
    private val onError: (String?) -> Unit,
    private val onClosed: () -> Unit,
) : PlayerEngineController, Closeable {
    private var handle = 0L
    private var ready = false
    private var closed = false
    private var released = true
    private var playRequested = playAtStart
    private var muted = false
    private var volume = 1f
    private var lastSnapshot = PlayerPlaybackSnapshot()
    private var initialPositionReported = false
    private val releases = mutableListOf<Pair<() -> Unit, (String) -> Unit>>()
    private val timeout = Timer(5_000) {
        val pending = releases.toList()
        releases.clear()
        pending.forEach { it.second("The Windows protected player is still closing.") }
    }.apply { isRepeats = false }

    fun connect(hwnd: Long, page: String, profilePath: String): Boolean {
        check(SwingUtilities.isEventDispatchThread())
        if (closed || handle != 0L) return false
        NativePlayerBridge.ensureLoaded()
        handle = WindowsProtectedPlayerBridge.create(hwnd, page, profilePath) { raw ->
            if (raw.length <= 2048) SwingUtilities.invokeLater { receive(raw) }
        }
        released = handle == 0L
        return handle != 0L
    }

    private fun receive(raw: String) {
        val event = runCatching { Json.parseToJsonElement(raw) as JsonObject }.getOrNull() ?: return
        runCatching {
            val type = event["type"]?.jsonPrimitive?.content
            if (type == "closed") {
                if (!released) {
                    released = true
                    timeout.stop()
                    if (handle != 0L) WindowsProtectedPlayerBridge.dispose(handle)
                    handle = 0L
                    val pending = releases.toList()
                    releases.clear()
                    onClosed()
                    pending.forEach { it.first() }
                }
                return
            }
            if (closed) return
            when (type) {
                "ready" -> if (!ready) {
                    ready = true
                    sendStart(initialPositionMs)
                    setMuted(muted)
                    setVolume(volume)
                }
                "error" -> onError("The Windows protected player could not open this source.")
                "back" -> onAction(PlayerControlsAction.Back)
                "snapshot" -> {
                    lastSnapshot = playbackSnapshot(event)
                    onSnapshot(lastSnapshot)
                    if (!initialPositionReported && !lastSnapshot.isOpening) {
                        initialPositionReported = true
                        onPositionHandled(initialPositionMs > 0 &&
                            kotlin.math.abs(lastSnapshot.positionMs - initialPositionMs) < 1_500L)
                    }
                }
            }
        }
    }

    private fun sendStart(positionMs: Long) {
        onError(null)
        send("start") {
            put("play", playRequested)
            put("positionMs", positionMs)
        }
    }

    private fun playbackSnapshot(event: JsonObject): PlayerPlaybackSnapshot {
        fun flag(name: String) = event[name]?.jsonPrimitive?.booleanOrNull ?: false
        fun time(name: String) = event[name]?.jsonPrimitive?.longOrNull?.coerceIn(0, 14L * 24 * 60 * 60 * 1_000) ?: 0
        fun dimension(name: String) = (event[name]?.jsonPrimitive?.longOrNull ?: 0).coerceIn(0, 32_768).toInt()
        return PlayerPlaybackSnapshot(
            isOpening = flag("opening"),
            isLoading = flag("loading"),
            isPlaying = flag("playing"),
            isEnded = flag("ended"),
            durationMs = time("durationMs"),
            positionMs = time("positionMs"),
            bufferedPositionMs = time("bufferedMs"),
            playbackSpeed = event["speed"]?.jsonPrimitive?.floatOrNull?.takeIf(Float::isFinite)?.coerceIn(0.25f, 4f) ?: 1f,
            videoWidth = dimension("width"),
            videoHeight = dimension("height"),
            isSeekable = flag("seekable"),
        )
    }

    private fun send(type: String, data: JsonObjectBuilder.() -> Unit = {}) {
        val h = handle
        if (!ready || closed || h == 0L) return
        val message = buildJsonObject { put("type", type); data() }.toString()
        WindowsProtectedPlayerBridge.send(h, message)
    }

    override fun play() { playRequested = true; send("play") }
    override fun pause() { playRequested = false; send("pause") }
    override fun seekTo(positionMs: Long) { send("seek") { put("positionMs", positionMs.coerceAtLeast(0)) } }
    override fun seekBy(offsetMs: Long) = seekTo(lastSnapshot.positionMs + offsetMs)
    override fun trySeekTo(positionMs: Long): Boolean {
        if (!lastSnapshot.isSeekable) return false
        seekTo(positionMs)
        return true
    }
    override fun currentSeekPositionMs(requirePlaying: Boolean): Long? =
        lastSnapshot.takeIf { it.isSeekable && (!requirePlaying || it.isPlaying) }?.positionMs
    override fun retry() { if (ready && !closed) sendStart(lastSnapshot.positionMs) }
    override fun setPlaybackSpeed(speed: Float) {
        if (speed.isFinite()) send("speed") { put("speed", speed.coerceIn(0.25f, 4f)) }
    }
    override fun setMuted(muted: Boolean) {
        this.muted = muted
        send("muted") { put("muted", muted) }
    }
    private fun setVolume(value: Float) {
        volume = value.coerceIn(0f, 1f)
        send("volume") { put("volume", volume) }
    }
    override fun adjustVolumeBy(deltaFraction: Float): Boolean {
        if (!deltaFraction.isFinite()) return false
        setVolume(volume + deltaFraction)
        return true
    }
    override fun getAudioTracks(): List<AudioTrack> = emptyList()
    override fun getSubtitleTracks(): List<SubtitleTrack> = emptyList()
    override fun applyAudioLanguagePreferences(languages: List<String>) = Unit
    override fun selectAudioTrack(index: Int) = Unit
    override fun selectSubtitleTrack(index: Int) = Unit
    override fun setSubtitleUri(url: String) = Unit
    override fun clearExternalSubtitle() = Unit
    override fun clearExternalSubtitleAndSelect(trackIndex: Int) = Unit

    override fun releaseBeforeNavigation(onReleased: () -> Unit, onReleaseFailed: (String) -> Unit) {
        SwingUtilities.invokeLater {
            if (released) onReleased() else {
                releases += onReleased to onReleaseFailed
                timeout.restart()
                close()
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        if (handle != 0L) WindowsProtectedPlayerBridge.dispose(handle)
        handle = 0L
    }
}
