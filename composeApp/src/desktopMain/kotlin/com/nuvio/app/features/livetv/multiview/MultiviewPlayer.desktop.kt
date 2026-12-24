package com.nuvio.app.features.livetv.multiview

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.player.LiveTvPlayback
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import com.nuvio.app.features.vpn.WindowsPreparedMedia
import com.nuvio.app.features.vpn.prepareWindowsMedia
import com.nuvio.app.features.livetv.ui.LiveTvViewState
import com.nuvio.app.features.player.clearKeyLavfOptions
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.player.desktop.DesktopPlaybackProtection
import com.nuvio.app.features.player.desktop.desktopPlaybackProtection
import com.nuvio.app.features.player.desktop.licensedDesktopPlaybackProtection
import com.nuvio.app.features.trailer.desktop.NativeMpvSurfacePlayer
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.math.roundToInt

private class DesktopMultiviewLicenseFailure(message: String) : IOException(message)

actual val isMultiviewSupported: Boolean = true

@Composable
actual fun rememberMultiviewPlayer(
    mayPlayChannel: ((LiveChannel) -> Boolean)?,
    beforePrepare: (suspend (LiveChannel) -> Boolean)?,
): MultiviewPlayer {
    val currentGuard = rememberUpdatedState(mayPlayChannel)
    val currentBeforePrepare = rememberUpdatedState(beforePrepare)
    val player = remember {
        fun profile() = ProfileRepository.state.value.activeProfile?.profileIndex ?: ProfileRepository.activeProfileId
        val initialProfile = profile()
        WindowsMultiviewPlayer(
            mayPlay = { channel ->
                profile() == initialProfile && (currentGuard.value?.invoke(channel)
                    ?: LiveTvViewState.list.value.visible.any { it == channel })
            },
            beforePrepare = { channel -> currentBeforePrepare.value?.invoke(channel) ?: true },
        )
    }
    DisposableEffect(player) { onDispose { player.release() } }
    return player
}

@Composable
actual fun PlatformMultiviewSurface(player: MultiviewPlayer, modifier: Modifier) {
    val windows = player as? WindowsMultiviewPlayer ?: return
    val surface by windows.surface.collectAsState()
    Canvas(modifier.clipToBounds().onSizeChanged(windows::setSize)) {
        val renderer = surface ?: return@Canvas
        renderer.frameTick.intValue
        val frame = renderer.currentFrame ?: return@Canvas
        val width = size.width.roundToInt()
        val height = size.height.roundToInt()
        // During resize the renderer can still supply a frame for the previous viewport.
        // Fit that frame without stretching it until libmpv renders the new size.
        if (width <= 0 || height <= 0) return@Canvas
        val target = fitVideoFrame(frame.width, frame.height, width, height)
        drawImage(frame, dstOffset = androidx.compose.ui.unit.IntOffset(
            (width - target.width) / 2, (height - target.height) / 2
        ), dstSize = target)
    }
}

internal fun fitVideoFrame(w: Int, h: Int, width: Int, height: Int): IntSize {
    val scale = minOf(width.toFloat() / w, height.toFloat() / h)
    return IntSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
}

/** All owner and UI state is confined to the Compose dispatcher; libmpv owns a separate thread. */
internal class WindowsMultiviewPlayer(
    private val mayPlay: (LiveChannel) -> Boolean,
    private val beforePrepare: suspend (LiveChannel) -> Boolean,
) : MultiviewPlayer {
    private val owner = SupervisorJob()
    private val scope = CoroutineScope(owner + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(MultiviewTileState())
    private val mutableSurface = MutableStateFlow<NativeMpvSurfacePlayer?>(null)
    override val state: StateFlow<MultiviewTileState> = mutableState.asStateFlow()
    val surface: StateFlow<NativeMpvSurfacePlayer?> = mutableSurface.asStateFlow()
    private var task: Job? = null
    private var channel: LiveChannel? = null
    private var size = IntSize.Zero
    private var paused = false
    private var muted = true
    private var fullSize = false
    private var volume = 100
    private var audioTrack: Int? = null
    private var subtitleTrack: Int? = null
    private var released = false

    init {
        scope.launch {
            WindowsPlaybackVpn.changes.drop(1).collect { replacePlayback() }
        }
    }

    fun setVolume(percent: Int) {
        volume = percent
        mutableSurface.value?.setVolume(percent)
    }

    fun selectAudio(id: Int) {
        audioTrack = id
        mutableSurface.value?.selectAudio(id)
    }

    /** 0 turns subtitles off. */
    fun selectSubtitle(id: Int) {
        subtitleTrack = id
        mutableSurface.value?.selectSubtitle(id)
    }

    override fun play(channel: LiveChannel) {
        if (released) return
        if (this.channel?.key != channel.key) {
            audioTrack = null
            subtitleTrack = null
        }
        this.channel = channel
        replacePlayback()
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        mutableSurface.value?.setMuted(muted)
    }

    override fun setExpanded(expanded: Boolean) {
        fullSize = expanded
        mutableSurface.value?.setFullSize(expanded)
    }

    override fun setPaused(paused: Boolean) {
        if (released || this.paused == paused) return
        this.paused = paused
        replacePlayback()
    }

    fun setSize(size: IntSize) {
        val wasMeasured = measured()
        this.size = size
        mutableSurface.value?.setSize(size.width, size.height)
        if (measured() != wasMeasured) replacePlayback()
    }

    override fun release() {
        if (released) return
        released = true
        channel = null
        mutableSurface.value?.dispose()
        mutableSurface.value = null
        mutableState.value = MultiviewTileState()
        scope.cancel()
    }

    override suspend fun releaseAndJoin() {
        release()
        owner.join()
    }

    private fun measured() = size.width > 0 && size.height > 0

    private fun replacePlayback() {
        if (released) return
        val prior = task
        prior?.cancel()
        mutableSurface.value?.dispose()
        mutableSurface.value = null
        val selected = channel
        val start = !paused && measured() && selected != null
        mutableState.value = MultiviewTileState(isLoading = start)
        task = scope.launch {
            // Wait even if a replacement is cancelled: another replacement can now safely
            // join this task and still know its predecessor has closed the provider connection.
            withContext(NonCancellable) { prior?.join() }
            if (start) playWithReconnect(checkNotNull(selected))
        }
    }

    private suspend fun playWithReconnect(selected: LiveChannel) {
        val protection = desktopPlaybackProtection(selected.drm)
        if (protection is DesktopPlaybackProtection.Rejected) {
            mutableState.value = MultiviewTileState(error = protection.message)
            return
        }
        var retries = 0
        while (mayPlay(selected)) {
            var playingSince = 0L
            try {
                if (!beforePrepare(selected) || !mayPlay(selected)) break
                playOnce(selected, protection) { playingSince = System.nanoTime() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: DesktopMultiviewLicenseFailure) {
                mutableState.value = MultiviewTileState(error = failure.message.orEmpty(), failed = true)
                return
            } catch (_: Exception) {
                // Feed and portal details may contain credentials. Keep the result generic.
            }
            if (playingSince != 0L && System.nanoTime() - playingSince >= 30_000_000_000L) retries = 0
            if (!LiveTvPreferences.currentSettings().autoReconnect || retries >= 3 || !mayPlay(selected)) {
                mutableState.value = MultiviewTileState(error = "This stream could not be played. Select Retry or another channel.", failed = true)
                return
            }
            mutableState.value = MultiviewTileState(isReconnecting = true)
            delay(++retries * 2_000L)
        }
        mutableState.value = MultiviewTileState()
    }

    private suspend fun playOnce(channel: LiveChannel, protection: DesktopPlaybackProtection, onPlaying: () -> Unit) {
        val vpnTicket = WindowsPlaybackVpn.current()
        val request = LiveTvPlayback.requestFor(channel, probeMimeType = false)
        WindowsPlaybackVpn.requireCurrent(vpnTicket)
        check(request.url.toHttpUrlOrNull() != null)
        val authorized = if (protection is DesktopPlaybackProtection.LicenseServer) {
            if (vpnTicket.enabled) throw DesktopMultiviewLicenseFailure("The source requires DASH licensing, which is unavailable through Windows VPN playback.")
            if (request.mediaPolicy != null) throw DesktopMultiviewLicenseFailure("A protected portal source requires a portal-provided DRM transport.")
            licensedDesktopPlaybackProtection(protection, request.url, request.headers, request.streamType)
        } else protection
        if (authorized is DesktopPlaybackProtection.Rejected) throw DesktopMultiviewLicenseFailure(authorized.message)
        val clearKeys = (authorized as? DesktopPlaybackProtection.InlineClearKey)?.pairs
        var connection: WindowsPreparedMedia? = null
        var renderer: NativeMpvSurfacePlayer? = null
        try {
            withContext(Dispatchers.IO) {
                connection = prepareWindowsMedia(vpnTicket, request.url, request.headers, request.streamType, request.mediaPolicy)
            }
            if (!mayPlay(channel) || !WindowsPlaybackVpn.isCurrent(vpnTicket)) return
            val media = checkNotNull(connection)
            val completion = CompletableDeferred<Unit>()
            val next = NativeMpvSurfacePlayer(
                videoUrl = media.url,
                audioUrl = null,
                startPositionMillis = 0L,
                playWhenReady = true,
                initialMuted = muted,
                fillFrame = false,
                scope = scope,
                onReady = {
                    if (mutableSurface.value === renderer) {
                        onPlaying()
                        mutableState.value = mutableState.value.copy(
                            isLoading = false, isPlaying = true, isReconnecting = false, hasRenderedVideoFrame = true,
                        )
                    }
                },
                onEnded = { completion.complete(Unit) },
                onError = { completion.complete(Unit) },
                live = true,
                mayOpenSource = { WindowsPlaybackVpn.isCurrent(vpnTicket) && mayPlay(channel) },
                headers = media.headers,
                lavfOptions = clearKeys?.let(::clearKeyLavfOptions).orEmpty(),
                onVideoParameters = { width, height, fps ->
                    if (mutableSurface.value === renderer) mutableState.value = mutableState.value.copy(
                        videoWidth = width, videoHeight = height, videoFrameRate = fps,
                    )
                },
            )
            renderer = next
            next.setFullSize(fullSize)
            next.setVolume(volume)
            next.selectAudio(audioTrack)
            next.selectSubtitle(subtitleTrack)
            next.setSize(size.width, size.height)
            mutableSurface.value = next
            completion.await()
        } finally {
            renderer?.dispose()
            if (mutableSurface.value === renderer) mutableSurface.value = null
            withContext(NonCancellable + Dispatchers.IO) {
                try { renderer?.awaitReleased() } finally { connection?.close() }
            }
        }
    }
}
