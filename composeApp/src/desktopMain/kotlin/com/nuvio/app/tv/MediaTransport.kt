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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import com.nuvio.app.features.player.desktop.toggleDesktopAppFullscreen
import com.nuvio.app.TvChoice
import com.nuvio.app.tvTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// The Windows shell owns the queue and transport. Only the official visible player
// handles YouTube media. No provider URLs, session data or media bytes cross here.
@Serializable
internal data class OnlineStatus(
    val id: String, val ready: Boolean, val state: Int, val position: Int,
    val duration: Int, val muted: Boolean, val error: Int, val ticket: Int = 0,
) {
    val usable get() = ready && error == 0
    val playing get() = state == 1 || state == 3
    companion object {
        fun parse(raw: String?, expected: String, ticket: Int? = null): OnlineStatus? {
            if (raw == null || raw.length > 512) return null
            return runCatching { Json.decodeFromString<OnlineStatus>(raw) }.getOrNull()?.takeIf {
                it.id == expected && (ticket == null || it.ticket == ticket) &&
                    it.state in -1..5 && it.position >= 0 && it.duration >= 0
            }
        }
    }
}

internal class NuTubePlayback(private val tile: MediaTile, private val ticket: Int) {
    private var played = false
    private var ended = false
    var progress: Pair<Int, Int>? = null
        private set

    fun observe(sample: OnlineStatus): Boolean {
        if (ended || !sample.usable || sample.id != tile.videoId || sample.ticket != ticket) return false
        if (sample.state == 1) played = true
        if (!played) return false
        ended = sample.state == 0
        if (!tile.live && !tile.upcoming && sample.duration > 0 && (sample.position > 0 || ended)) {
            val position = if (ended) sample.duration else sample.position.coerceAtMost(sample.duration)
            progress = position to sample.duration
        }
        return ended
    }
}

internal fun mediaTime(seconds: Int): String {
    val n = seconds.coerceAtLeast(0)
    val h = if (n >= 3600) "${n / 3600}:" else ""
    return h + (n / 60 % 60).toString().padStart(if (h.isEmpty()) 1 else 2, '0') +
        ":" + (n % 60).toString().padStart(2, '0')
}

@Composable
internal fun NowPlayingHeader(room: MediaDesk.Room, tile: MediaTile) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        IconButton(room::goBack, Modifier.tvTarget("mediaBack", first = true)) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, tx(Res.string.wct_back_to_results), tint = Color.White)
        }
        Column(Modifier.weight(1f)) {
            Text(tile.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (tile.author.isNotBlank()) Text(tile.author, color = Color.LightGray,
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!room.music && !tile.live && !tile.upcoming) {
            IconButton(room.catalog::restart, Modifier.tvTarget("mediaRestart")) {
                Icon(Icons.Outlined.Replay, tx(Res.string.wct_start_from_beginning), tint = Color.White)
            }
        }
        IconButton({ toggleDesktopAppFullscreen() }, Modifier.tvTarget("mediaFullscreen")) {
            Icon(Icons.Outlined.Fullscreen, tx(Res.string.wct_toggle_window_fullscreen), tint = Color.White)
        }
    }
}

@Composable
internal fun OnlineTransport(
    room: MediaDesk.Room, tile: MediaTile, epoch: Long, advanceMusic: Boolean,
    videoSettings: NuTubeSettings?, history: NuTubeHistory?,
) {
    val model = room.catalog
    val ticket = model.request
    val id = tile.videoId ?: return
    val advance by rememberUpdatedState(advanceMusic)
    var status by remember(epoch, id) { mutableStateOf<OnlineStatus?>(null) }
    var waiting by remember(epoch, id) { mutableStateOf(false) }
    LaunchedEffect(epoch, ticket) {
        if (epoch == 0L) return@LaunchedEffect
        var playback = NuTubePlayback(tile, ticket)
        var saved: Pair<Int, Int>? = null
        var sampledAt = 0L
        var savedAt = 0L
        var previousState: Int? = null
        var attempts = 0
        val submit = room.lastFm?.takeIf { room.music && tile.author.isNotBlank() }?.onTrackStarted()
        val listen = submit?.let { LastFmListen(System.currentTimeMillis() / 1000) }
        var lastSample: Pair<Int, Boolean>? = null
        suspend fun saveProgress() {
            val entry = playback.progress ?: return
            if (history == null || entry == saved) return
            withContext(Dispatchers.IO) { history.record(tile, entry.first, entry.second, sampledAt) }
            saved = entry
            savedAt = System.nanoTime()
        }
        try {
            while (room.epoch == epoch && MediaDesk.room.value === room && ticket == model.request) {
                val sample = OnlineStatus.parse(NativePlayerBridge.mediaCards(epoch), id, ticket)
                if (sample != null) {
                    status = sample
                    if (sample.error != 0) break
                    if (listen != null && submit != null && sample.usable && sample.duration > 0) {
                        val eligible = sample.state == 1 && !sample.muted
                        val point = sample.position to eligible
                        if (point != lastSample) {
                            lastSample = point
                            listen.sample(LastFmTrack(tile.title, tile.author, ""), sample.position * 1000L,
                                sample.duration * 1000L, System.nanoTime() / 1_000_000, eligible)?.let(submit)
                        }
                    }
                    val before = playback.progress
                    val ended = playback.observe(sample)
                    if (playback.progress != before) sampledAt = System.currentTimeMillis()
                    val paused = sample.state == 2 && previousState != 2
                    if (ended || paused || saved == null || System.nanoTime() - savedAt >= 10_000_000_000L) saveProgress()
                    previousState = sample.state
                    if (ended) {
                        if (room.epoch == epoch && MediaDesk.room.value === room) {
                            if (room.music) model.finishMusic(ticket, advance)
                            else model.finishVideo(ticket, autoplay = videoSettings?.autoplay == true)
                        }
                        if (!room.music || ticket != model.request) break
                        playback = NuTubePlayback(tile, ticket)
                    }
                }
                if (++attempts == 35) waiting = true
                delay(if (sample?.usable == true && !sample.playing) 650L else 280L)
            }
        } finally {
            withContext(NonCancellable) { saveProgress() }
        }
    }
    PlaybackBar(status, waiting, model.neighbour(-1) != null, model.neighbour(1) != null, model::move,
        musicRepeat = model.musicRepeat.takeIf { room.music }, cycleRepeat = model::cycleMusicRepeat,
        live = tile.live || tile.upcoming) {
        if (ticket == model.request && room.epoch == epoch) room.navigate(it)
    }
    if (room.music) {
        MusicOnlineQueue(model) {
            if (ticket != model.request) return@MusicOnlineQueue
            val position = status?.takeIf { it.usable }?.position ?: 0
            room.navigate(121)
            model.watchMusicVideo(position)
        }
    }
}

@Composable
internal fun MusicOnlineQueue(model: MediaCatalog, watch: () -> Unit) {
    val queue = model.musicQueue
    val current = model.playing
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (queue.isNotEmpty()) TvChoice(tx(Res.string.wct_queue), model.showMusicQueue, Icons.Outlined.QueueMusic) {
            model.showMusicQueue = !model.showMusicQueue
        }
        if (model.musicMixTracks().isNotEmpty()) TvChoice(tx(Res.string.wct_start_mix), false, Icons.Outlined.Radio, click = model::startMusicMix)
        if (model.hasRadio) TvChoice(tx(Res.string.wct_start_radio), false, Icons.Outlined.Radio) { model.startRadio() }
        TvChoice(tx(Res.string.wct_watch_on_youtube), false, Icons.Outlined.Videocam, click = watch)
    }
    if (model.showMusicQueue) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 174.dp).padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(queue, key = { _, song -> song.catalogKey }) { index, song ->
                val playing = song.catalogKey == current?.catalogKey
                MusicLine(song.title, song.author, playing, open = { model.playMusicFromQueue(song) }) {
                    if (!playing) {
                        if (index > 0) IconButton({ model.moveMusicQueueItem(song, -1) }, Modifier.tvTarget("Move ${song.title} up")) {
                            Icon(Icons.Outlined.KeyboardArrowUp, tx(Res.string.wct_move_up))
                        }
                        if (index < queue.lastIndex) IconButton({ model.moveMusicQueueItem(song, 1) }, Modifier.tvTarget("Move ${song.title} down")) {
                            Icon(Icons.Outlined.KeyboardArrowDown, tx(Res.string.wct_move_down))
                        }
                        IconButton({ model.removeFromMusicQueue(song) }, Modifier.tvTarget("Remove ${song.title}")) {
                            Icon(Icons.Outlined.Close, tx(Res.string.wct_remove_from_queue))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlaybackBar(
    state: OnlineStatus?, waiting: Boolean, previous: Boolean, next: Boolean,
    move: (Int) -> Unit, musicRepeat: MusicRepeatMode? = null, cycleRepeat: () -> Unit = {}, live: Boolean = false,
    command: (Int) -> Unit,
) {
    val active = state?.usable == true
    val playing = state?.playing == true
    val muted = state?.muted == true
    val duration = state?.duration ?: 0
    val seek = active && duration > 0 && !live
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        @Composable fun action(icon: ImageVector, label: String, enabled: Boolean, click: () -> Unit) {
            IconButton(click, Modifier.tvTarget("transport:$label"), enabled = enabled) {
                Icon(icon, label, tint = if (enabled) Color.White else Color.DarkGray)
            }
        }
        action(Icons.Outlined.SkipPrevious, tx(Res.string.wct_previous), previous) { move(-1) }
        action(Icons.Outlined.Replay10, tx(Res.string.wct_back_10_seconds), seek) { command(122) }
        action(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
            if (playing) tx(Res.string.wct_pause) else tx(Res.string.wct_play), active) { command(if (playing) 121 else 120) }
        action(Icons.Outlined.Forward30, tx(Res.string.wct_forward_30_seconds), seek) { command(123) }
        action(Icons.Outlined.SkipNext, tx(Res.string.wct_next), next) { move(1) }
        Box(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            if (!active) {
                val problem = (state?.error ?: 0) != 0 || waiting
                Text(if (problem) tx(Res.string.wct_unable_to_play_here_open_the_original_pa) else tx(Res.string.wct_opening_player),
                    color = Color.LightGray, maxLines = 2, overflow = TextOverflow.Ellipsis)
            } else if (!seek) Text(tx(Res.string.wct_live), color = Color.White)
            else MediaSeek(state?.position ?: 0, duration) { command(130000 + (it * 10000).toInt()) }
        }
        action(if (muted) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,
            if (muted) tx(Res.string.wct_unmute) else tx(Res.string.wct_mute), active) { command(if (muted) 125 else 124) }
        if (musicRepeat != null) {
            action(if (musicRepeat == MusicRepeatMode.One) Icons.Outlined.RepeatOne else Icons.Outlined.Repeat,
                tx(Res.string.wct_repeat_x, shown(musicRepeat.label).lowercase()), active, cycleRepeat)
        }
    }
}

@Composable
internal fun MediaSeek(position: Int, duration: Int, change: (Float) -> Unit) {
    var target by remember { mutableStateOf<Float?>(null) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(mediaTime(target?.let { (it * duration).toInt() } ?: position), color = Color.White)
        Slider(target ?: (position.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f),
            { target = it }, Modifier.weight(1f).padding(horizontal = 14.dp),
            onValueChangeFinished = { target?.let(change); target = null })
        Text(mediaTime(duration), color = Color.LightGray)
    }
}
