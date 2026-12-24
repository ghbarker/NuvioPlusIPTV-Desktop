package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.AppPresenceState
import com.nuvio.app.core.ui.LocalNuvioPlatformDensity
import com.nuvio.app.core.ui.PresenceSnapshot
import com.nuvio.app.features.player.desktop.DesktopPlaybackProtection
import com.nuvio.app.features.player.desktop.desktopPlaybackProtection
import com.nuvio.app.features.player.desktop.licensedDesktopPlaybackProtection
import com.nuvio.app.features.livetv.player.LiveTvPlayback
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.nuvio.app.features.player.desktop.DesktopPlayerPictureInPicture
import com.nuvio.app.features.player.desktop.NativePlayerController
import com.nuvio.app.features.player.desktop.NativePlayerHost
import com.nuvio.app.features.player.desktop.WindowsLiveBufferPolicy
import com.nuvio.app.features.player.desktop.WindowsProtectedPlayerSurface
import com.nuvio.app.features.player.desktop.desktopFullscreenChanges
import com.nuvio.app.features.player.thumbs.SeekThumbsPlatform
import com.nuvio.app.features.audiosync.createDesktopAudioSyncFallback
import com.nuvio.app.features.autosync.AutoSyncMpvCoordinator
import com.nuvio.app.features.autosync.DesktopAutoSyncMpvPlatform
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import com.nuvio.app.features.vpn.WindowsPreparedMedia
import com.nuvio.app.features.vpn.prepareWindowsMedia
import com.nuvio.app.features.livetv.stalker.StalkerGateway
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.model.LiveTvLoadReport
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext

@Composable
actual fun PlatformPlayerSurface(
    sourceUrl: String,
    sourceAudioUrl: String?,
    sourceHeaders: Map<String, String>,
    sourceResponseHeaders: Map<String, String>,
    stalkerMediaPolicy: com.nuvio.app.features.livetv.stalker.StalkerMediaPolicy?,
    clearKeys: String?,
    externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle>,
    streamType: String?,
    continuousLive: Boolean,
    movieOrEpisode: Boolean,
    correctIptvPixelAspect: Boolean,
    useYoutubeChunkedPlayback: Boolean,
    modifier: Modifier,
    playWhenReady: Boolean,
    initialPositionMs: Long?,
    initialProgressFraction: Float?,
    initialPositionRequestKey: String?,
    resizeMode: PlayerResizeMode,
    playbackEngine: com.nuvio.app.features.player.AndroidPlaybackEngine?,
    useNativeController: Boolean,
    playerControlsState: PlayerControlsState,
    onPlayerControlsAction: (PlayerControlsAction) -> Boolean,
    onPlayerControlsEvent: (String, Double) -> Boolean,
    onPlayerControlsScrubChange: (Long) -> Boolean,
    onPlayerControlsScrubFinished: (Long) -> Boolean,
    onInitialPositionHandled: (key: String, handled: Boolean) -> Unit,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    onError: (String?) -> Unit,
    sourceAvailable: Boolean,
) {
    val vpnTicket = WindowsPlaybackVpn.changes.collectAsState().value
    val playlistDrm = LiveTvPlayback.bufferChannel(sourceUrl)?.drm
    val privateSource = stalkerMediaPolicy != null || StalkerGateway.isLocator(sourceUrl)
    val drmScheme = playlistDrm?.scheme?.trim()?.lowercase()
    val usesWindowsEme = DesktopHostOs.current == DesktopHostOs.WINDOWS &&
        (drmScheme == "widevine" || drmScheme == "playready")
    // The protected host negotiates the provider's requested system with this WebView2 runtime.
    if (usesWindowsEme && !vpnTicket.enabled && !privateSource) {
        key(vpnTicket) {
            WindowsProtectedPlayerSurface(
                sourceUrl = sourceUrl,
                sourceHeaders = sourceHeaders,
                drm = checkNotNull(playlistDrm),
                sourceAvailable = sourceAvailable,
                modifier = modifier,
                playWhenReady = playWhenReady,
                initialPositionMs = initialPositionMs,
                initialPositionRequestKey = initialPositionRequestKey,
                onPlayerControlsAction = onPlayerControlsAction,
                onInitialPositionHandled = onInitialPositionHandled,
                onControllerReady = onControllerReady,
                onSnapshot = onSnapshot,
                onError = onError,
                mayOpen = { WindowsPlaybackVpn.isCurrent(vpnTicket) && !WindowsPlaybackVpn.current().enabled },
            )
        }
        return
    }
    val admission = remember(playlistDrm, clearKeys, usesWindowsEme, privateSource, vpnTicket.enabled) {
        when {
            usesWindowsEme && vpnTicket.enabled -> DesktopPlaybackProtection.Rejected(
                "This DRM source cannot be played through the Windows playback VPN.",
            )
            usesWindowsEme && privateSource -> DesktopPlaybackProtection.Rejected(
                "A protected portal source requires a portal-provided DRM transport.",
            )
            else -> desktopPlaybackProtection(playlistDrm, clearKeys)
        }
    }
    val resolved = remember(sourceUrl, sourceHeaders, streamType, sourceAvailable, admission, vpnTicket) {
        mutableStateOf<DesktopPlaybackProtection>(admission)
    }
    LaunchedEffect(resolved, privateSource) {
        if (!sourceAvailable || admission !is DesktopPlaybackProtection.LicenseServer) return@LaunchedEffect
        if (!WindowsPlaybackVpn.isCurrent(vpnTicket)) return@LaunchedEffect
        resolved.value = when {
            vpnTicket.enabled -> DesktopPlaybackProtection.Rejected(
                "Windows VPN playback currently supports HLS, MPEG-TS and progressive video. This source requires DASH licensing.",
            )
            privateSource -> DesktopPlaybackProtection.Rejected("A protected portal source requires a portal-provided DRM transport.")
            else -> licensedDesktopPlaybackProtection(admission, sourceUrl, sourceHeaders, streamType)
        }
    }
    val protection = resolved.value
    val clearKeyPairs = (protection as? DesktopPlaybackProtection.InlineClearKey)?.pairs
    val protectionError = (protection as? DesktopPlaybackProtection.Rejected)?.message
    val rejectingSource = sourceAvailable && protectionError != null
    val waitingForLicense = protection is DesktopPlaybackProtection.LicenseServer
    val hasAlternateHosts = remember(sourceUrl, privateSource, streamType) {
        !privateSource && com.nuvio.app.features.vpn.usesXtreamRelay(sourceUrl, streamType)
    }
    val separateAudio = sourceAudioUrl?.takeUnless { it.isBlank() || it == sourceUrl }
    val needsPreparation = privateSource || hasAlternateHosts ||
        (vpnTicket.enabled && (!WindowsPlaybackVpn.isLocalMedia(sourceUrl) || separateAudio != null))
    val reportLiveStartup = continuousLive && DesktopHostOs.current == DesktopHostOs.WINDOWS
    val prepared = remember(sourceUrl, separateAudio, sourceHeaders, stalkerMediaPolicy, streamType, sourceAvailable, vpnTicket) {
        mutableStateOf<WindowsPreparedMedia?>(null)
    }
    val latestOnError = rememberUpdatedState(onError)
    val preparedAudio = remember(prepared) { mutableStateOf<WindowsPreparedMedia?>(null) }
    LaunchedEffect(sourceUrl, rejectingSource, protectionError) {
        if (rejectingSource) latestOnError.value(protectionError)
    }
    LaunchedEffect(prepared, rejectingSource, waitingForLicense) {
        if (!needsPreparation || !sourceAvailable || rejectingSource || waitingForLicense) return@LaunchedEffect
        val relayStartedAt = TimeSource.Monotonic.markNow().takeIf { reportLiveStartup }
        val relayType = if (vpnTicket.enabled) "VPN" else if (hasAlternateHosts) "Xtream" else "portal"
        var owned: WindowsPreparedMedia? = null
        var audio: WindowsPreparedMedia? = null
        try {
            if (privateSource) checkNotNull(stalkerMediaPolicy)
            withContext(Dispatchers.IO) {
                owned = prepareWindowsMedia(vpnTicket, sourceUrl, sourceHeaders, streamType, stalkerMediaPolicy)
                if (separateAudio != null) {
                    // A separately hosted trailer track must never fall back to a direct connection.
                    audio = prepareWindowsMedia(vpnTicket, separateAudio, emptyMap(), null, null)
                }
            }
            WindowsPlaybackVpn.requireCurrent(vpnTicket)
            relayStartedAt?.let {
                LiveTvLoadReport.add("Live TV playback: Windows $relayType route ready in ${it.elapsedNow().liveStartupSeconds()} s")
            }
            preparedAudio.value = audio
            prepared.value = owned
            WindowsPlaybackVpn.awaitChange(vpnTicket)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (WindowsPlaybackVpn.isCurrent(vpnTicket)) {
                relayStartedAt?.let {
                    LiveTvLoadReport.add("Live TV playback: Windows $relayType route failed after ${it.elapsedNow().liveStartupSeconds()} s")
                }
                val message = if (vpnTicket.enabled) failure.message ?: "The protected Windows stream could not be opened."
                else if (hasAlternateHosts) "The Xtream stream could not be opened."
                else "The protected Stalker stream could not be opened. Choose the stream again."
                latestOnError.value(message)
            }
        } finally {
            prepared.value = null
            preparedAudio.value = null
            withContext(NonCancellable + Dispatchers.IO) {
                try { audio?.close() } finally { owned?.close() }
            }
        }
    }
    if (DesktopHostOs.current == DesktopHostOs.MACOS ||
        DesktopHostOs.current == DesktopHostOs.WINDOWS ||
        DesktopHostOs.current == DesktopHostOs.LINUX
    ) {
        NativePlayerSurface(
            sourceUrl = if (needsPreparation) prepared.value?.url.orEmpty() else sourceUrl,
            sourceAudioUrl = if (needsPreparation) preparedAudio.value?.url else separateAudio,
            sourceAvailable = sourceAvailable && !rejectingSource && !waitingForLicense &&
                (!needsPreparation || prepared.value != null) && WindowsPlaybackVpn.isCurrent(vpnTicket),
            sourceHeaders = if (needsPreparation) prepared.value?.headers.orEmpty() else sourceHeaders,
            vpnTicket = vpnTicket,
            clearKeys = clearKeyPairs,
            continuousLive = continuousLive,
            externalSubtitles = if (vpnTicket.enabled) emptyList() else externalSubtitles,
            modifier = modifier,
            playWhenReady = playWhenReady,
            resizeMode = resizeMode,
            initialPositionMs = initialPositionMs ?: 0L,
            initialProgressFraction = initialProgressFraction?.takeIf { !continuousLive && (initialPositionMs ?: 0L) <= 0L && it > 0f && it < 1f },
            initialPositionRequestKey = initialPositionRequestKey,
            playerControlsState = playerControlsState,
            onPlayerControlsAction = onPlayerControlsAction,
            onPlayerControlsEvent = onPlayerControlsEvent,
            onPlayerControlsScrubChange = onPlayerControlsScrubChange,
            onPlayerControlsScrubFinished = onPlayerControlsScrubFinished,
            onInitialPositionHandled = onInitialPositionHandled,
            onControllerReady = onControllerReady,
            onSnapshot = onSnapshot,
            onError = { message ->
                if (WindowsPlaybackVpn.isCurrent(vpnTicket)) {
                    val detail = when {
                        message == null -> null
                        vpnTicket.enabled -> "The VPN-protected stream could not be played."
                        privateSource -> "The protected Stalker stream could not be played."
                        else -> message
                    }
                    onError(detail)
                }
            },
        )
        return
    }

    DesktopStubPlayerSurface(
        modifier = modifier,
        initialPositionRequestKey = initialPositionRequestKey,
        onInitialPositionHandled = onInitialPositionHandled,
        onControllerReady = onControllerReady,
        onSnapshot = onSnapshot,
    )
}

@Composable
private fun NativePlayerSurface(
    sourceUrl: String,
    sourceAudioUrl: String?,
    sourceAvailable: Boolean,
    sourceHeaders: Map<String, String>,
    vpnTicket: WindowsPlaybackVpn.Ticket,
    clearKeys: String?,
    continuousLive: Boolean,
    externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle>,
    modifier: Modifier,
    playWhenReady: Boolean,
    resizeMode: PlayerResizeMode,
    initialPositionMs: Long,
    initialProgressFraction: Float?,
    initialPositionRequestKey: String?,
    playerControlsState: PlayerControlsState,
    onPlayerControlsAction: (PlayerControlsAction) -> Boolean,
    onPlayerControlsEvent: (String, Double) -> Boolean,
    onPlayerControlsScrubChange: (Long) -> Boolean,
    onPlayerControlsScrubFinished: (Long) -> Boolean,
    onInitialPositionHandled: (key: String, handled: Boolean) -> Unit,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    onError: (String?) -> Unit,
) {
    val platformDensity = LocalNuvioPlatformDensity.current
    val host = remember { println("DBG new host ticket=$vpnTicket size"); NativePlayerHost() }
    val controller = remember(host) { NativePlayerController(host) }
    val liveStartup = remember(controller) { WindowsLiveStartupTiming() }
    val liveBufferPolicy = if (continuousLive && DesktopHostOs.current == DesktopHostOs.WINDOWS) {
        val settings by LiveTvPreferences.settings.collectAsState()
        WindowsLiveBufferPolicy(
            enabled = clearKeys == null && settings.timeshiftEnabled,
            rewindAlways = settings.rewindAlways,
            disk = com.nuvio.app.features.player.desktop.WindowsRewindDisk.enabled,
            minutes = settings.timeshiftMinutes,
            adaptiveEnabled = clearKeys == null && settings.adaptiveLiveBufferEnabled && !settings.timeshiftEnabled,
        )
    } else null
    val hostFirstPaintComplete = remember { mutableStateOf(false) }
    val hostFirstFullSizePaintComplete = remember { mutableStateOf(false) }
    val playbackHeaders = remember(sourceHeaders) { sanitizePlaybackHeaders(sourceHeaders) }
    val latestExternalSubtitles = rememberUpdatedState(externalSubtitles)
    val autoSyncScope = rememberCoroutineScope()
    val autoSyncCoordinator = remember(sourceUrl, playbackHeaders, autoSyncScope) {
        val subtitleHeaders: (String) -> Map<String, String> = { subtitleUrl ->
            latestExternalSubtitles.value
                .firstOrNull { it.url == subtitleUrl }
                ?.headers
                .orEmpty()
        }
        AutoSyncMpvCoordinator(
            scope = autoSyncScope,
            sourceUrl = sourceUrl,
            sourceHeaders = playbackHeaders,
            getSubtitleHeaders = subtitleHeaders,
            getPreferredLanguage = { PlayerSettingsRepository.uiState.value.preferredSubtitleLanguage },
            platform = DesktopAutoSyncMpvPlatform,
            audioFallbackFactory = {
                createDesktopAudioSyncFallback(
                    scope = autoSyncScope,
                    controller = controller,
                    sourceUrl = sourceUrl,
                    sourceHeaders = playbackHeaders,
                    getSubtitleHeaders = subtitleHeaders,
                )
            },
        )
    }
    DisposableEffect(autoSyncCoordinator) {
        onDispose { autoSyncCoordinator.dispose() }
    }
    val readyController = remember(controller, autoSyncCoordinator, vpnTicket) {
        if (vpnTicket.enabled) return@remember controller
        // setSubtitleUri replaces the external subtitles, so the retimed copy takes the original's place.
        autoSyncCoordinator.wrap(controller) { _, path -> controller.setSubtitleUri(path) }
    }
    val latestControlsState = rememberUpdatedState(playerControlsState)
    val latestOnPlayerControlsAction = rememberUpdatedState(onPlayerControlsAction)
    val latestOnPlayerControlsEvent = rememberUpdatedState(onPlayerControlsEvent)
    val latestOnPlayerControlsScrubChange = rememberUpdatedState(onPlayerControlsScrubChange)
    val latestOnPlayerControlsScrubFinished = rememberUpdatedState(onPlayerControlsScrubFinished)
    val latestOnInitialPositionHandled = rememberUpdatedState(onInitialPositionHandled)
    val latestOnError = rememberUpdatedState(onError)
    val playerSettings by PlayerSettingsRepository.uiState.collectAsState()
    val decoderPriority = playerSettings.decoderPriority
    val nvidiaRtxSuperResolutionEnabled = playerSettings.nvidiaRtxSuperResolutionEnabled
    val nvidiaRtxHdrEnabled = playerSettings.nvidiaRtxHdrEnabled

    SideEffect {
        onControllerReady(readyController)
    }

    DisposableEffect(host) {
        DesktopPlayerPictureInPicture.setHost(host)
        DesktopPlayerPictureInPicture.setController(controller)
        host.onDisplayableChanged = { displayable ->
            if (!displayable) {
                hostFirstPaintComplete.value = false
                hostFirstFullSizePaintComplete.value = false
            }
        }
        host.onFirstPaint = {
            hostFirstPaintComplete.value = true
        }
        host.onFirstFullSizePaint = {
            hostFirstFullSizePaintComplete.value = true
        }
        onDispose {
            DesktopPlayerPictureInPicture.release()
            host.onDisplayableChanged = null
            host.onFirstPaint = null
            host.onFirstFullSizePaint = null
        }
    }

    LaunchedEffect(controller) {
        if (SeekThumbsPlatform.supported) {
            SeekThumbsPlatform.version.collect { controller.refreshSeekThumbnail() }
        }
    }

    LaunchedEffect(controller) {
        controller.setControlCallbacks(
            onAction = { action -> latestOnPlayerControlsAction.value(action) },
            onEvent = { type, value -> latestOnPlayerControlsEvent.value(type, value) },
            onScrubChange = { positionMs -> latestOnPlayerControlsScrubChange.value(positionMs) },
            onScrubFinished = { positionMs -> latestOnPlayerControlsScrubFinished.value(positionMs) },
        )
    }

    DisposableEffect(controller, sourceAvailable, sourceUrl, sourceAudioUrl, playbackHeaders, clearKeys, vpnTicket) {
        onDispose {
            liveStartup.finish("stopped before video advanced")
            controller.dispose()
        }
    }

    // The controls overlay owns the player shortcuts. After alt-tab, desktop
    // window focus can return to the AWT/Compose host instead of the embedded
    // WebView, so explicitly hand keyboard focus back to the native controls
    // whenever the player window becomes active again.
    DisposableEffect(controller, hostFirstFullSizePaintComplete.value) {
        val uninstall = if (hostFirstFullSizePaintComplete.value) {
            controller.installWindowFocusForwarding()
        } else {
            null
        }
        onDispose { uninstall?.invoke() }
    }

    LaunchedEffect(
        controller,
        sourceAvailable,
        sourceUrl,
        sourceAudioUrl,
        vpnTicket,
        playbackHeaders,
        clearKeys,
        liveBufferPolicy,
        decoderPriority,
        nvidiaRtxSuperResolutionEnabled,
        nvidiaRtxHdrEnabled,
        hostFirstFullSizePaintComplete.value,
        initialPositionMs,
        initialPositionRequestKey,
    ) {
        if (!sourceAvailable || !hostFirstFullSizePaintComplete.value) {
            return@LaunchedEffect
        }
        delay(16L)
        if (!WindowsPlaybackVpn.isCurrent(vpnTicket)) return@LaunchedEffect
        val attempt = if (continuousLive && DesktopHostOs.current == DesktopHostOs.WINDOWS) liveStartup.start() else null
        controller.attach(
            sourceUrl = sourceUrl,
            sourceAudioUrl = sourceAudioUrl,
            sourceHeaders = playbackHeaders,
            mayOpenSource = { WindowsPlaybackVpn.isCurrent(vpnTicket) },
            lavfOptions = clearKeys?.let(::clearKeyLavfOptions).orEmpty(),
            playWhenReady = playWhenReady,
            initialPositionMs = initialPositionMs,
            decoderPriority = decoderPriority,
            nvidiaRtxSuperResolutionEnabled = nvidiaRtxSuperResolutionEnabled,
            nvidiaRtxHdrEnabled = nvidiaRtxHdrEnabled,
            liveBufferPolicy = liveBufferPolicy,
            onError = { message ->
                if (message != null && attempt != null && liveStartup.attempt === attempt) {
                    liveStartup.finish("failed before video advanced")
                }
                latestOnError.value(message)
            },
        )
        initialPositionRequestKey?.let { key ->
            latestOnInitialPositionHandled.value(key, initialPositionMs > 0L || initialProgressFraction != null)
        }
        onControllerReady(readyController)
    }

    LaunchedEffect(controller, sourceAvailable, playWhenReady) {
        if (!sourceAvailable) return@LaunchedEffect
        if (playWhenReady) {
            controller.play()
        } else {
            controller.pause()
        }
    }

    LaunchedEffect(controller, liveBufferPolicy?.adaptiveEnabled) {
        if (liveBufferPolicy?.adaptiveEnabled != true) controller.disableAdaptiveLiveBuffer()
    }

    LaunchedEffect(controller, resizeMode) {
        controller.setResizeMode(resizeMode)
    }

    LaunchedEffect(controller, playerControlsState) {
        controller.updateControls(playerControlsState)
        DesktopPlayerPictureInPicture.setWindowTitle(playerControlsState.pipWindowTitle)
    }

    LaunchedEffect(controller) {
        DesktopPlayerPictureInPicture.changes.drop(1).collect {
            controller.updateControls(latestControlsState.value)
        }
    }

    val mprisPlayer = remember(controller) {
        if (DesktopHostOs.current == DesktopHostOs.LINUX) {
            LinuxMprisPlayer(onCommand = { command ->
                controller.dispatchMediaPlayback(
                    when (command) {
                        LinuxMediaCommand.Play -> true
                        LinuxMediaCommand.Pause, LinuxMediaCommand.Stop -> false
                        LinuxMediaCommand.PlayPause -> null
                    },
                )
            })
        } else {
            null
        }
    }

    DisposableEffect(mprisPlayer) {
        mprisPlayer?.start()
        onDispose { mprisPlayer?.close() }
    }

    LaunchedEffect(controller) {
        AppPresenceState.current.collect { snapshot ->
            val player = snapshot as? PresenceSnapshot.Player
            controller.setNowPlayingMetadata(player?.title, player?.episodeLabel, player?.posterUrl)
            mprisPlayer?.setMetadata(player?.title, player?.episodeLabel, player?.posterUrl)
        }
    }

    LaunchedEffect(controller) {
        desktopFullscreenChanges.drop(1).collect {
            controller.onDesktopFullscreenChanged()
        }
    }

    val pendingFraction = remember(controller, sourceUrl, initialPositionRequestKey) { mutableStateOf(initialProgressFraction) }
    LaunchedEffect(controller, pendingFraction) {
        while (true) {
            if (!controller.isReleasing) {
                val attempt = liveStartup.attempt
                val (snapshot, paused) = withContext(Dispatchers.IO) {
                    controller.snapshot() to controller.isPausedForMediaControls()
                }
                if (attempt != null && liveStartup.attempt === attempt) liveStartup.observe(attempt, snapshot)
                if (snapshot.isSeekable && snapshot.durationMs > 0 && !snapshot.isOpening) {
                    pendingFraction.value?.let { fraction ->
                        pendingFraction.value = null
                        if (snapshot.positionMs < 2_000L) controller.seekTo((snapshot.durationMs * fraction).toLong())
                    }
                }
                onSnapshot(snapshot)
                mprisPlayer?.setPlaying(!paused)
            }
            delay(250L)
        }
    }

    val pipChanges by DesktopPlayerPictureInPicture.changes.collectAsState()
    val isInPip = pipChanges >= 0 && DesktopPlayerPictureInPicture.isEnabled

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        // SwingPanel keeps the stable AWT host. PiP moves only the native player
        // surface to the independent window, so Compose never loses its host peer.
        CompositionLocalProvider(LocalDensity provides platformDensity) {
            SwingPanel(
                factory = { host },
                modifier = if (isInPip) {
                    Modifier
                        .align(Alignment.BottomEnd)
                        .requiredSize(1.dp)
                } else if (hostFirstPaintComplete.value) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier
                        .align(Alignment.BottomEnd)
                        .requiredSize(1.dp)
                },
                background = Color.Black,
            )
        }

        // Placeholder overlay shown when video has moved to PiP window
        if (isInPip) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(24.dp),
                ) {
                    Text(
                        text = playerControlsState.pipPlaceholderTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { DesktopPlayerPictureInPicture.clear() },
                    ) {
                        Text(playerControlsState.pipRestoreLabel)
                    }
                }
            }
        }
    }
}

private fun kotlin.time.Duration.liveStartupSeconds() = LiveTvLoadReport.seconds(inWholeMilliseconds)

/** One report outcome per native attach. Source details are intentionally excluded. */
private class WindowsLiveStartupTiming {
    class Attempt {
        val startedAt = TimeSource.Monotonic.markNow()
        var videoDetected = false
        var previousPlayingPosition: Long? = null
    }

    var attempt: Attempt? = null
        private set

    fun start(): Attempt {
        finish("replaced before video advanced")
        LiveTvLoadReport.add("Live TV playback: Windows player opening")
        return Attempt().also { attempt = it }
    }

    fun observe(current: Attempt, snapshot: PlayerPlaybackSnapshot) {
        if (snapshot.videoHeight > 0) current.videoDetected = true
        if (!snapshot.isPlaying || snapshot.isLoading || snapshot.videoHeight <= 0) return
        val previous = current.previousPlayingPosition
        current.previousPlayingPosition = snapshot.positionMs
        if (previous != null && snapshot.positionMs > previous) finish("video advanced")
    }

    fun finish(outcome: String) {
        val current = attempt ?: return
        attempt = null
        val detected = if (outcome != "video advanced" && current.videoDetected) " (video track detected)" else ""
        LiveTvLoadReport.add("Live TV playback: Windows player $outcome after ${current.startedAt.elapsedNow().liveStartupSeconds()} s$detected")
    }
}

@Composable
private fun DesktopStubPlayerSurface(
    modifier: Modifier,
    initialPositionRequestKey: String?,
    onInitialPositionHandled: (key: String, handled: Boolean) -> Unit,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
) {
    val controller = remember { DesktopStubPlayerController() }

    LaunchedEffect(controller) {
        onControllerReady(controller)
        onSnapshot(PlayerPlaybackSnapshot(isLoading = false))
    }

    LaunchedEffect(initialPositionRequestKey) {
        initialPositionRequestKey?.let { key -> onInitialPositionHandled(key, false) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Desktop in-app playback is not available yet.",
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

private class DesktopStubPlayerController : PlayerEngineController {
    override fun play() = Unit
    override fun pause() = Unit
    override fun seekTo(positionMs: Long) = Unit
    override fun seekBy(offsetMs: Long) = Unit
    override fun retry() = Unit
    override fun setPlaybackSpeed(speed: Float) = Unit
    override fun getAudioTracks(): List<AudioTrack> = emptyList()
    override fun getSubtitleTracks(): List<SubtitleTrack> = emptyList()
    override fun applyAudioLanguagePreferences(languages: List<String>) = Unit
    override fun selectAudioTrack(index: Int) = Unit
    override fun selectSubtitleTrack(index: Int) = Unit
    override fun setSubtitleUri(url: String) = Unit
    override fun clearExternalSubtitle() = Unit
    override fun clearExternalSubtitleAndSelect(trackIndex: Int) = Unit
}
