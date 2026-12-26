/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.i18n.shown
import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.i18n.tx
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerEngineController
import com.nuvio.app.features.player.PlatformPlayerSurface
import com.nuvio.app.features.player.PlayerControlsAction
import com.nuvio.app.features.player.PlayerControlsState
import com.nuvio.app.features.player.PlayerControlSubtitleLanguageItem
import com.nuvio.app.features.player.PlayerControlSubtitleOptionItem
import com.nuvio.app.features.player.PlayerResizeMode
import com.nuvio.app.features.player.next
import com.nuvio.app.features.player.desktop.toggleDesktopAppFullscreen
import com.nuvio.app.features.trailer.TrailerPlaybackResolver
import com.nuvio.app.features.trailer.TrailerPlaybackSource
import com.nuvio.app.features.trailer.InAppYouTubeExtractor
import com.nuvio.app.features.trailer.TrailerCaption
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File

/** Retry at most once, and never reopen a stream after its VPN route changes. */
internal fun nativeMediaRecoveryPosition(
    attempt: Int, routeCurrent: Boolean, snapshot: PlayerPlaybackSnapshot, originalPosition: Long,
): Long? {
    if (attempt != 0 || !routeCurrent) return null
    return if (snapshot.isOpening) originalPosition.coerceAtLeast(0L) else snapshot.positionMs.coerceAtLeast(0L)
}

internal fun preferredNativeCaption(
    tracks: List<com.nuvio.app.features.player.SubtitleTrack>, enabled: Boolean, language: String,
): Int {
    if (!enabled) return -1
    val wanted = language.trim().lowercase().replace('_', '-')
    return (tracks.firstOrNull { wanted.isNotEmpty() && it.language?.lowercase()?.replace('_', '-') == wanted }
        ?: tracks.firstOrNull { wanted.isNotEmpty() && it.language?.lowercase()?.substringBefore('-') == wanted.substringBefore('-') }
        ?: tracks.firstOrNull { it.isSelected }
        ?: tracks.firstOrNull())?.index ?: -1
}

/** Uses the app's native player and playback controls. */
@Composable
internal fun NativeNuTubePlayer(
    videoId: String,
    modifier: Modifier = Modifier,
    initialPositionMs: Long = 0L,
    onProgress: (PlayerPlaybackSnapshot) -> Unit,
    onEnded: () -> Unit,
    onUnavailable: () -> Unit,
    onBack: () -> Unit,
    title: String = "",
    onController: (PlayerEngineController?) -> Unit = {},
    captionsEnabled: Boolean? = null,
    captionLanguage: String = "",
    preferredHeight: Int = 0,
    sponsorSettings: NuTubeSettings? = null,
    musicAddonProfile: String? = null,
    musicArtist: String = "",
    chatLines: List<NuTubeChatLine> = emptyList(),
    chatVisible: Boolean = false,
    chatAppearance: NuTubeChatAppearance = NuTubeChatAppearance(),
    chatSettingsOpen: Boolean = false,
    onChatAppearanceChange: (NuTubeChatAppearance) -> Unit = {},
    onCloseChatSettings: () -> Unit = {},
    resolve: suspend (String) -> TrailerPlaybackSource? = TrailerPlaybackResolver::resolveFromYouTubeUrl,
    downloadCaption: suspend (com.nuvio.app.features.trailer.TrailerCaption, WindowsPlaybackVpn.Ticket) -> File? =
        ::downloadNuTubeCaption,
    resolveCombined: suspend (String) -> String? = InAppYouTubeExtractor()::extractSingleUrl,
) {
    val ticket by WindowsPlaybackVpn.changes.collectAsState()
    val progress by rememberUpdatedState(onProgress)
    val ended by rememberUpdatedState(onEnded)
    val unavailable by rememberUpdatedState(onUnavailable)
    val controllerChanged by rememberUpdatedState(onController)
    key(videoId, ticket) {
        var controller by remember { mutableStateOf<PlayerEngineController?>(null) }
        var releasing by remember { mutableStateOf(false) }
        fun releasePlayerThen(afterRelease: () -> Unit) {
            if (releasing) return
            releasing = true
            val finish = {
                releasing = false
                afterRelease()
            }
            val active = controller
            if (active == null) {
                finish()
            } else {
                active.pause()
                active.releaseBeforeNavigation(onReleased = finish, onReleaseFailed = { finish() })
            }
        }
        var snapshot by remember { mutableStateOf(PlayerPlaybackSnapshot()) }
        var resize by remember { mutableStateOf(PlayerResizeMode.Fit) }
        var trackRevision by remember { androidx.compose.runtime.mutableIntStateOf(0) }
        var recoveryAttempt by remember { androidx.compose.runtime.mutableIntStateOf(0) }
        var resumeAt by remember { mutableStateOf(initialPositionMs.coerceAtLeast(0L)) }
        var resumePlaying by remember { mutableStateOf(true) }
        var source by remember { mutableStateOf<TrailerPlaybackSource?>(null) }
        var splitSourceCaptions by remember { mutableStateOf<List<TrailerCaption>?>(null) }
        var loading by remember { mutableStateOf(true) }
        var localFile by remember { mutableStateOf(false) }
        var addonFailed by remember { mutableStateOf(false) }
        var addonMedia by remember { mutableStateOf<com.nuvio.app.features.vpn.WindowsPreparedMedia?>(null) }
        DisposableEffect(Unit) { onDispose { addonMedia?.close() } }
        val effectiveFormat = sponsorSettings?.effectivePlaybackFormat()
        val targetHeight = effectiveFormat?.first ?: preferredHeight
        val targetCodec = effectiveFormat?.second ?: "auto"
        LaunchedEffect(videoId, ticket, recoveryAttempt, targetHeight, targetCodec) {
            try {
                if (recoveryAttempt > 0) delay(500L)
                if (!WindowsPlaybackVpn.isCurrent(ticket) || !videoId.matches(Regex("[A-Za-z0-9_-]{11}"))) {
                    unavailable()
                    return@LaunchedEffect
                }
                val url = "https://www.youtube.com/watch?v=$videoId"
                if (musicAddonProfile != null && !addonFailed && addonMedia == null) {
                    val ticketAtStart = ticket
                    val alternate = WindowsMusicAddons.forProfile(musicAddonProfile).resolve(title, musicArtist, ticketAtStart)
                    if (alternate != null) {
                        try {
                            val prepared = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.nuvio.app.features.vpn.prepareWindowsMedia(ticketAtStart, alternate, emptyMap(), null, null)
                            }
                            addonMedia = prepared
                            source = TrailerPlaybackSource(videoUrl = prepared.url)
                            loading = false
                            return@LaunchedEffect
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { addonFailed = true }
                    }
                }
                val offline = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val repository = com.nuvio.app.features.downloads.DownloadsRepository
                    repository.findPlayableDownloadByVideoId("nutube:$videoId")?.let(repository::playableLocalFileUri)
                }
                localFile = offline != null
                val combined = if (offline == null && splitSourceCaptions != null) resolveCombined(url) else null
                val resolved = when {
                    offline != null -> TrailerPlaybackSource(videoUrl = offline)
                    combined != null -> TrailerPlaybackSource(videoUrl = combined, captions = splitSourceCaptions.orEmpty())
                    targetHeight > 0 || targetCodec != "auto" -> InAppYouTubeExtractor().extractPlaybackSource(url, targetHeight, targetCodec)
                    else -> resolve(url)
                }
                if (!WindowsPlaybackVpn.isCurrent(ticket) || resolved == null) {
                    unavailable()
                    return@LaunchedEffect
                }
                source = resolved
                loading = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                unavailable()
            }
        }
        var reportedEnd by remember { mutableStateOf(false) }
        var requestedCaption by remember { mutableStateOf<Int?>(null) }
        var activeCaption by remember { mutableStateOf<Int?>(null) }
        var captionError by remember { mutableStateOf(false) }
        val captionFiles = remember { mutableListOf<File>() }
        DisposableEffect(Unit) { onDispose { captionFiles.forEach { it.delete() } } }
        LaunchedEffect(controller) {
            controllerChanged(controller)
        }
        LaunchedEffect(controller, sponsorSettings?.volumeOffsetDb) {
            controller?.setOutputGainDb(sponsorSettings?.volumeOffsetDb ?: 0)
        }
        val playbackSpeed = sponsorSettings?.playbackSpeed ?: 1.0f
        LaunchedEffect(controller, playbackSpeed) {
            controller?.setPlaybackSpeed(playbackSpeed)
        }
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose { controllerChanged(null) }
        }
        val subtitleTracks = remember(controller, snapshot.isOpening, snapshot.durationMs, trackRevision) {
            if (snapshot.isOpening) emptyList() else controller?.getSubtitleTracks().orEmpty()
        }
        var embeddedTracks by remember { mutableStateOf(emptyList<com.nuvio.app.features.player.SubtitleTrack>()) }
        LaunchedEffect(subtitleTracks, activeCaption, requestedCaption) {
            if (activeCaption == null && requestedCaption == null) embeddedTracks = subtitleTracks
        }
        var captionPreferenceApplied by remember { mutableStateOf(false) }
        LaunchedEffect(controller, subtitleTracks, source, snapshot.isOpening, captionsEnabled, captionLanguage) {
            if (!captionPreferenceApplied && captionsEnabled != null && controller != null && !snapshot.isOpening) {
                val separate = source?.captions.orEmpty()
                if (subtitleTracks.isEmpty() && separate.isEmpty()) return@LaunchedEffect
                captionPreferenceApplied = true
                if (subtitleTracks.isNotEmpty()) {
                    val index = preferredNativeCaption(subtitleTracks, captionsEnabled, captionLanguage)
                    controller?.selectSubtitleTrack(index)
                } else if (captionsEnabled) {
                    val lang = captionLanguage.trim().lowercase().replace('_', '-')
                    requestedCaption = separate.indexOfFirst { it.language.lowercase() == lang }.takeIf { it >= 0 }
                        ?: separate.indexOfFirst { it.language.lowercase().substringBefore('-') == lang.substringBefore('-') }.takeIf { it >= 0 }
                        ?: 0
                }
                trackRevision++
            }
        }
        val mediaReady = !snapshot.isOpening && (snapshot.durationMs > 0 || snapshot.isPlaying && snapshot.positionMs > 0)
        LaunchedEffect(requestedCaption, controller, source, ticket, mediaReady) {
            val index = requestedCaption ?: return@LaunchedEffect
            if (!mediaReady) return@LaunchedEffect
            val player = controller ?: return@LaunchedEffect
            val track = source?.captions?.getOrNull(index) ?: return@LaunchedEffect
            val file = downloadCaption(track, ticket)
            if (file == null) {
                captionError = true
                requestedCaption = null
                return@LaunchedEffect
            }
            captionFiles.add(file)
            if (!WindowsPlaybackVpn.isCurrent(ticket)) return@LaunchedEffect
            activeCaption = index
            player.setSubtitleUri(file.absolutePath)
            trackRevision++
        }
        LaunchedEffect(captionError) {
            if (captionError) { delay(3000); captionError = false }
        }
        val subtitleOptions = embeddedTracks.map { track ->
            val language = track.language?.takeIf { it.isNotBlank() } ?: "__unknown__"
            PlayerControlSubtitleOptionItem(
                id = "builtin:${track.index}", languageKey = language, kind = "builtIn",
                index = track.index, title = track.label.ifBlank { tx(Res.string.wct_track_x, track.index + 1) },
                metadata = track.language.orEmpty(), formatBadge = track.formatBadge?.label.orEmpty(),
                isSelected = track.isSelected && activeCaption == null,
            )
        } + source?.captions.orEmpty().mapIndexed { index, track ->
            PlayerControlSubtitleOptionItem(
                id = "separate:$index", languageKey = track.language, kind = "builtIn",
                index = 100_000 + index, title = track.label,
                metadata = if (track.generated) tx(Res.string.wct_auto_generated) else "",
                isSelected = activeCaption == index,
            )
        }
        val selectedSubtitle = subtitleOptions.firstOrNull { it.isSelected }
        val languages = listOf(PlayerControlSubtitleLanguageItem("__off__", tx(Res.string.wct_off), isSelected = selectedSubtitle == null)) +
            subtitleOptions.groupBy { it.languageKey }.map { (language, options) ->
                PlayerControlSubtitleLanguageItem(language, if (language == "__unknown__") tx(Res.string.wct_unknown) else language,
                    options.size, options.any { it.isSelected })
            }
        val controls = PlayerControlsState(
            title = title, providerName = "YouTube", pauseOverlayEnabled = false,
            isPlaying = snapshot.isPlaying, isLoading = snapshot.isLoading,
            durationMs = snapshot.durationMs, positionMs = snapshot.positionMs,
            bufferedPositionMs = snapshot.bufferedPositionMs,
            resizeModeLabel = resize.name, playbackSpeedLabel = "${snapshot.playbackSpeed}x",
            subtitleLanguageItems = languages, subtitleOptionItems = subtitleOptions,
            selectedSubtitleLanguageKey = selectedSubtitle?.languageKey ?: "__off__",
            selectedSubtitleOptionId = selectedSubtitle?.id.orEmpty(),
        )
        var segments by remember { mutableStateOf(emptyList<NuTubeSegment>()) }
        var skipped by remember { mutableStateOf(emptySet<String>()) }
        var notice by remember { mutableStateOf("") }
        var ask by remember { mutableStateOf<NuTubeSegment?>(null) }
        val sponsorEnabled = sponsorSettings?.sponsorEnabled == true
        val categories = sponsorSettings?.sponsorCategories.orEmpty()
        LaunchedEffect(videoId, ticket, sponsorEnabled, categories, localFile) {
            segments = emptyList()
            skipped = emptySet()
            ask = null
            if (sponsorEnabled && categories.isNotEmpty() && !localFile) {
                segments = loadNuTubeSegments(videoId, categories, ticket)
            }
        }
        LaunchedEffect(snapshot.positionMs, snapshot.isPlaying, segments, controller, sponsorEnabled) {
            val player = controller ?: return@LaunchedEffect
            if (!sponsorEnabled || !snapshot.isPlaying) return@LaunchedEffect
            val segment = segments.firstOrNull {
                snapshot.positionMs >= it.startMs && snapshot.positionMs < it.endMs && it.id !in skipped
            }
            if (segment == null) { ask = null; return@LaunchedEffect }
            if (sponsorSettings?.sponsorAsk == true) {
                ask = segment
            } else {
                skipped = skipped + segment.id
                player.seekTo(segment.endMs)
                if (sponsorSettings?.sponsorNotice == true) notice = tx(Res.string.wct_skipped_x, shown(segment.category))
            }
        }
        LaunchedEffect(notice) {
            if (notice.isNotEmpty()) { delay(2500); notice = "" }
        }
        if (source != null && !loading) key(recoveryAttempt) {
            androidx.compose.foundation.layout.Box(modifier) {
            PlatformPlayerSurface(
                sourceUrl = source!!.videoUrl,
                sourceAudioUrl = source!!.audioUrl,
                sourceHeaders = if (addonMedia != null || localFile) emptyMap() else
                    com.nuvio.app.features.trailer.TrailerExtractionPlatform.defaultHeaders +
                    mapOf("Referer" to "https://www.youtube.com/"),
                useYoutubeChunkedPlayback = !localFile && addonMedia == null, modifier = Modifier.fillMaxSize(),
                initialPositionMs = resumeAt, playWhenReady = resumePlaying, resizeMode = resize,
                playerControlsState = controls,
                onPlayerControlsAction = { action ->
                    when (action) {
                        PlayerControlsAction.Back -> { releasePlayerThen(onBack); true }
                        PlayerControlsAction.ResizeMode -> { resize = resize.next(); true }
                        else -> false
                    }
                },
                onPlayerControlsEvent = { type, value ->
                    when (type) {
                        "toggleFullscreen" -> { toggleDesktopAppFullscreen(); true }
                        "setPlaybackSpeed" -> {
                            val speed = value.toFloat().coerceIn(0.25f, 2.0f)
                            controller?.setPlaybackSpeed(speed)
                            sponsorSettings?.updatePlaybackSpeed(speed)
                            true
                        }
                        "selectAudioTrack" -> {
                            val tracks = controller?.getAudioTracks().orEmpty()
                            val index = tracks.firstOrNull { it.id == value.toInt().toString() }?.index
                                ?: tracks.firstOrNull { it.index == value.toInt() }?.index
                            if (index != null) controller?.selectAudioTrack(index)
                            trackRevision++
                            true
                        }
                        "selectBuiltInSubtitleTrack" -> {
                            val index = value.toInt()
                            if (index >= 100_000 && source?.captions?.getOrNull(index - 100_000) != null) {
                                requestedCaption = index - 100_000
                            } else if (index == -1 || embeddedTracks.any { it.index == index }) {
                                requestedCaption = null
                                if (activeCaption != null) controller?.clearExternalSubtitle()
                                activeCaption = null
                                controller?.selectSubtitleTrack(index)
                                trackRevision++
                            }
                            true
                        }
                        else -> false
                    }
                },
                onControllerReady = { controller = it },
                onSnapshot = {
                    snapshot = it
                    progress(it)
                    if (it.isEnded && !reportedEnd) {
                        reportedEnd = true
                        ended()
                    } else if (!it.isEnded) reportedEnd = false
                },
                onError = { error ->
                    if (error != null && source != null && !releasing) {
                        if (addonMedia != null) {
                            releasePlayerThen {
                                addonMedia?.close()
                                addonMedia = null
                                addonFailed = true
                                resumeAt = snapshot.positionMs.coerceAtLeast(0L)
                                source = null
                                loading = true
                                recoveryAttempt++
                            }
                            return@PlatformPlayerSurface
                        }
                        val position = nativeMediaRecoveryPosition(
                            recoveryAttempt, WindowsPlaybackVpn.isCurrent(ticket), snapshot, resumeAt,
                        )
                        if (position != null) {
                            val priorCaptions = source?.takeIf { !it.audioUrl.isNullOrBlank() }?.captions
                            val shouldPlay = snapshot.isPlaying || snapshot.isOpening
                            releasePlayerThen {
                                resumeAt = position
                                resumePlaying = shouldPlay
                                splitSourceCaptions = priorCaptions
                                source = null
                                loading = true
                                recoveryAttempt++
                            }
                        } else {
                            releasePlayerThen { unavailable() }
                        }
                    }
                },
            )
            // The picture is a native window: these go in one of their own, over its place.
            if (ask != null || notice.isNotEmpty() || chatVisible || chatSettingsOpen) {
                com.nuvio.app.features.player.OverVideoHere(Modifier.matchParentSize()) {
                if (ask != null || notice.isNotEmpty()) {
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.TopCenter),
                    ) {
                        ask?.let { segment ->
                            androidx.compose.material3.Button({
                                skipped = skipped + segment.id
                                controller?.seekTo(segment.endMs)
                                ask = null
                                if (sponsorSettings?.sponsorNotice == true) notice = tx(Res.string.wct_skipped_x, shown(segment.category))
                            }) { androidx.compose.material3.Text(tx(Res.string.wct_skip_x, shown(segment.category))) }
                        }
                        if (notice.isNotEmpty()) androidx.compose.material3.Text(notice)
                    }
                }
                if (chatVisible) {
                    NuTubeChatOverlay(chatLines, chatAppearance)
                }
                if (chatSettingsOpen) {
                    NuTubeChatSettingsPanel(chatAppearance, onChatAppearanceChange, onCloseChatSettings)
                }
                }
            }
            }
        } else {
            androidx.compose.foundation.layout.Box(modifier,
                contentAlignment = androidx.compose.ui.Alignment.Center) {
                com.nuvio.app.core.ui.NuvioLoadingIndicator()
            }
        }
    }
}
