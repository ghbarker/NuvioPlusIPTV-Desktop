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
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.MenuOverVideo
import com.nuvio.app.features.player.PlayerEngineController
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.desktop.toggleDesktopAppFullscreen
import com.nuvio.app.TvChoice
import com.nuvio.app.tvTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Native playback shares the same player surface as the rest of the Windows app. */
@Composable
internal fun NativeOnlinePlayback(
    room: MediaDesk.Room, tile: MediaTile, epoch: Long, advanceMusic: Boolean,
    videoSettings: NuTubeSettings?, history: NuTubeHistory?,
) {
    val model = room.catalog
    val ticket = model.request
    val id = tile.videoId ?: return
    val advance by rememberUpdatedState(advanceMusic)
    var snapshot by remember(ticket, id) { mutableStateOf<PlayerPlaybackSnapshot?>(null) }
    var controller by remember(ticket, id) { mutableStateOf<PlayerEngineController?>(null) }
    var failed by remember(ticket, id) { mutableStateOf(false) }
    var muted by remember(ticket, id) { mutableStateOf(false) }
    var attempt by remember(ticket, id) { mutableIntStateOf(0) }
    val resume = remember(ticket, id) { if (room.music || tile.live || tile.upcoming) 0 else history?.resume(tile) ?: 0 }

    var videoMeta by remember(ticket, id) { mutableStateOf<VideoHomeFeed.VideoMeta?>(null) }
    var chatVisible by remember(ticket, id) { mutableStateOf(false) }
    var chatSettingsOpen by remember(ticket, id) { mutableStateOf(false) }
    var chatLines by remember(ticket, id) { mutableStateOf<List<NuTubeChatLine>>(emptyList()) }
    val isLiveStream = tile.live || videoMeta?.isLive == true
    val liveChatKey = videoMeta?.liveChatKey

    LaunchedEffect(ticket, id, room.music) {
        if (room.music) return@LaunchedEffect
        val region = videoSettings?.region?.ifBlank { null } ?: java.util.Locale.getDefault().country.ifBlank { "US" }
        val tvAuth = TvYouTubeAuth.forProfile(room.profile)
        val access = tvAuth.accessToken()
        videoMeta = VideoHomeFeed().loadVideoMetadata(id, region, access, tvAuth.selectedPageId)
    }

    LaunchedEffect(chatVisible, liveChatKey) {
        if (!chatVisible || liveChatKey.isNullOrBlank()) return@LaunchedEffect
        NuTubeLiveChatClient().pollChat(liveChatKey) { lines ->
            chatLines = lines
        }
    }

    LaunchedEffect(ticket, id, epoch, attempt) {
        var playback = NuTubePlayback(tile, ticket)
        var ended = false
        var saved: Pair<Int, Int>? = null
        var sampledAt = 0L
        var savedAt = 0L
        var lastSample: Pair<Int, Boolean>? = null
        val submit = room.lastFm?.takeIf { room.music && tile.author.isNotBlank() }?.onTrackStarted()
        val listen = submit?.let { LastFmListen(System.currentTimeMillis() / 1000) }
        suspend fun save() {
            val entry = playback.progress ?: return
            if (history == null || saved == entry) return
            withContext(Dispatchers.IO) { history.record(tile, entry.first, entry.second, sampledAt) }
            saved = entry
            savedAt = System.nanoTime()
        }
        try {
            while (model.request == ticket && room.epoch == epoch && MediaDesk.room.value === room && !failed) {
                val s = snapshot
                if (s != null) {
                    val sample = OnlineStatus(id, !s.isLoading, when {
                        s.isEnded -> 0
                        s.isPlaying -> 1
                        s.isLoading -> 3
                        else -> 2
                    }, (s.positionMs / 1000).toInt().coerceAtLeast(0),
                        (s.durationMs / 1000).toInt().coerceAtLeast(0), false, 0, ticket)
                    if (listen != null && submit != null && sample.usable && sample.duration > 0) {
                        val point = sample.position to sample.playing
                        if (point != lastSample) {
                            lastSample = point
                            listen.sample(LastFmTrack(tile.title, tile.author, ""), sample.position * 1000L,
                                sample.duration * 1000L, System.nanoTime() / 1_000_000, sample.playing)?.let(submit)
                        }
                    }
                    if (ended && sample.playing) {
                        playback = NuTubePlayback(tile, ticket)
                        ended = false
                    }
                    val before = playback.progress
                    val justEnded = playback.observe(sample) && !ended
                    if (before != playback.progress) sampledAt = System.currentTimeMillis()
                    if (justEnded || saved == null || System.nanoTime() - savedAt >= 10_000_000_000L) save()
                    if (justEnded) {
                        ended = true
                        if (room.music) model.finishMusic(ticket, advance)
                        else model.finishVideo(ticket, videoSettings?.autoplay == true)
                        if (model.request != ticket) break
                    }
                }
                delay(300)
            }
        } finally {
            withContext(NonCancellable) { save() }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (failed) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tx(Res.string.wct_unable_to_play_in_the_native_player_chec), color = Color.White)
                    Row {
                        TextButton({ failed = false; muted = false; snapshot = null; controller = null; attempt++ }) { Text(tx(Res.string.wct_retry)) }
                    }
                }
            } else key(ticket, attempt) {
                NativeNuTubePlayer(
                    videoId = id,
                    modifier = Modifier.fillMaxSize(),
                    initialPositionMs = resume * 1000L,
                    onProgress = { snapshot = it },
                    onEnded = {},
                    onUnavailable = { failed = true },
                    onBack = room::goBack,
                    title = tile.title,
                    onController = { controller = it },
                    captionsEnabled = videoSettings?.captionsOn,
                    captionLanguage = videoSettings?.captionLanguage.orEmpty(),
                    preferredHeight = videoSettings?.preferredHeight ?: 0,
                    sponsorSettings = videoSettings,
                    musicAddonProfile = room.profile.takeIf { room.music },
                    musicArtist = tile.author,
                    chatLines = chatLines,
                    chatVisible = chatVisible && !room.music,
                    chatAppearance = videoSettings?.chatAppearance ?: NuTubeChatAppearance(),
                    chatSettingsOpen = chatSettingsOpen && !room.music,
                    onChatAppearanceChange = { videoSettings?.updateChatAppearance(it) },
                    onCloseChatSettings = { chatSettingsOpen = false },
                )
            }
        }
        if (!failed) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton({ model.move(-1) }, enabled = model.neighbour(-1) != null) { Icon(Icons.Outlined.SkipPrevious, tx(Res.string.wct_previous)) }
                IconButton({ model.move(1) }, enabled = model.neighbour(1) != null) { Icon(Icons.Outlined.SkipNext, tx(Res.string.wct_next)) }
                val player = controller
                IconButton({
                    muted = !muted
                    player?.setMuted(muted)
                }, enabled = player != null) {
                    Icon(if (muted) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,
                        if (muted) tx(Res.string.wct_unmute) else tx(Res.string.wct_mute))
                }
                var menu by remember(ticket) { mutableStateOf("") }
                Box {
                    IconButton({ menu = "audio" }, enabled = player != null) { Icon(Icons.Outlined.VolumeUp, tx(Res.string.wct_audio_tracks)) }
                    MenuOverVideo(menu == "audio", { menu = "" }) {
                        val tracks = player?.getAudioTracks().orEmpty()
                        if (tracks.isEmpty()) DropdownMenuItem(text = { Text(tx(Res.string.wct_no_audio_tracks_available)) }, onClick = { menu = "" })
                        tracks.forEach { track -> DropdownMenuItem(text = { Text(track.label.ifBlank { tx(Res.string.wct_track_x, track.index + 1) }) }, onClick = { player?.selectAudioTrack(track.index); menu = "" }) }
                    }
                }
                Box {
                    IconButton({ menu = "subtitles" }, enabled = player != null) { Icon(Icons.Outlined.ClosedCaption, tx(Res.string.wct_subtitles)) }
                    MenuOverVideo(menu == "subtitles", { menu = "" }) {
                        DropdownMenuItem(text = { Text(tx(Res.string.wct_off)) }, onClick = { player?.selectSubtitleTrack(-1); menu = "" })
                        player?.getSubtitleTracks().orEmpty().forEach { track ->
                            DropdownMenuItem(text = { Text(track.label.ifBlank { tx(Res.string.wct_track_x, track.index + 1) }) }, onClick = { player?.selectSubtitleTrack(track.index); menu = "" })
                        }
                    }
                }
                if (!room.music && videoSettings != null) {
                    val currentSpeed = videoSettings.playbackSpeed
                    val speedLabel = if (currentSpeed == currentSpeed.toInt().toFloat()) "${currentSpeed.toInt()}x" else "${currentSpeed}x"
                    Box {
                        TextButton({ menu = "speed" }, enabled = player != null) { Text(speedLabel) }
                        MenuOverVideo(menu == "speed", { menu = "" }) {
                            NuTubeSettings.speedChoices.forEach { choice ->
                                val label = if (choice == choice.toInt().toFloat()) "${choice.toInt()}x" else "${choice}x"
                                DropdownMenuItem(
                                    text = { Text(label + if (kotlin.math.abs(currentSpeed - choice) < 0.01f) " ✓" else "") },
                                    onClick = {
                                        videoSettings.updatePlaybackSpeed(choice)
                                        player?.setPlaybackSpeed(choice)
                                        menu = ""
                                    },
                                )
                            }
                        }
                    }
                }
                if (!room.music && (isLiveStream || !liveChatKey.isNullOrBlank())) {
                    IconButton(
                        onClick = {
                            chatVisible = !chatVisible
                            if (!chatVisible) chatSettingsOpen = false
                        },
                        enabled = !liveChatKey.isNullOrBlank(),
                    ) {
                        Icon(
                            if (chatVisible) Icons.Outlined.Chat else Icons.Outlined.SpeakerNotesOff,
                            if (chatVisible) tx(Res.string.wct_hide_live_chat) else tx(Res.string.wct_show_live_chat),
                        )
                    }
                    if (chatVisible) {
                        IconButton(onClick = { chatSettingsOpen = !chatSettingsOpen }) {
                            Icon(Icons.Outlined.Tune, tx(Res.string.wct_live_chat_appearance))
                        }
                    }
                }
                IconButton({ toggleDesktopAppFullscreen() }) { Icon(Icons.Outlined.Fullscreen, tx(Res.string.wct_fullscreen)) }
                if (room.music) TextButton(model::cycleMusicRepeat) { Text(tx(Res.string.wct_repeat_x_2, shown(model.musicRepeat.label))) }
            }
            if (room.music) MusicOnlineQueue(model) { room.goBack() }
        }
    }
}
