/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.TvChoice
import com.nuvio.app.tvTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image as SkiaImage

private enum class MusicNowTab(val title: String) { Queue("Queue"), Lyrics("Lyrics"), Info("Info"), Playback("Playback") }

@Composable
internal fun MusicNowPlaying(
    host: WindowsDownloads,
    close: () -> Unit,
    modifier: Modifier = Modifier,
    openLibrary: (() -> Unit)? = null,
) {
    val library = host.library ?: return
    val queue by MediaDesk.queue.collectAsState()
    val current by MediaDesk.current.collectAsState()
    val owned = queue?.takeIf { it.profile == host.settings.id } ?: return
    val item = current?.takeIf { it in owned.entries } ?: return
    val paused by MediaDesk.paused.collectAsState()
    val progress by MediaDesk.progress.collectAsState()
    val repeat by MediaDesk.repeatMode.collectAsState()
    val shelf by library.shelf.collectAsState()
    val transfers by library.pending.collectAsState()
    val server by library.server.collectAsState()
    val dav by library.dav.collectAsState()
    val source = item.source?.takeIf { it === server || it === dav }
    val remote = item.remote
    val known = remember(item, shelf.tracks) {
        if (remote != null) shelf.tracks[remote.song.id]
        else shelf.tracks.values.firstOrNull { it.source == item.path || it.copy == item.path }
    }
    val track = known ?: remote?.song ?: remember(item) { item.file?.let(LibraryTrack::local) }
    val title = track?.title ?: item.title
    val artist = track?.artist.orEmpty()
    val album = track?.album.orEmpty()
    val playing = progress?.takeIf { it.item === item }
    val duration = playing?.duration ?: track?.duration ?: 0
    val artwork = key(item, source) {
        produceState<ImageBitmap?>(null) {
            value = loadMusicArtwork(item, source as? MusicServer)
        }
    }.value
    var tab by remember(host) { mutableStateOf(MusicNowTab.Queue) }
    var lyricsExpanded by remember(host) { mutableStateOf(false) }
    var playlistTrack by remember(item) { mutableStateOf<LibraryTrack?>(null) }
    var mixLoading by remember(item) { mutableStateOf(false) }
    val mix = remember(item, track, shelf, owned) { track?.let { musicMix(item, it, shelf, owned) }.orEmpty() }
    val mixServer = (source as? MusicServer)?.takeIf { remote?.artistId != null }
    LaunchedEffect(item, mixServer, mixLoading) {
        if (!mixLoading) return@LaunchedEffect
        val similar = remote?.let { mixServer?.similarSongs(it) }.orEmpty()
        if (MediaDesk.current.value === item && MediaDesk.queue.value === owned && (similar.isNotEmpty() || mix.isNotEmpty())) {
            val related = if (similar.isEmpty() || mixServer == null) mix else similar.map { MusicEntry(mixServer, it) }
            host.applyMix(owned, item, related)
            tab = MusicNowTab.Queue
        } else if (MediaDesk.current.value === item && MediaDesk.queue.value === owned) {
            library.problem.value = "No related tracks were found for this mix."
        }
        mixLoading = false
    }
    com.nuvio.app.core.ui.PlatformBackHandler(enabled = lyricsExpanded) { lyricsExpanded = false }

    MusicNowPlayingLayout(close, modifier, lyricsExpanded, openLibrary, player = { wide ->
        MusicPlayingTrack(item, title, artist, album, artwork, wide,
            paused, duration, playing?.position ?: 0, playing != null,
            canGoBack = owned.skipTarget(item, -1, repeat) != null,
            canGoForward = owned.skipTarget(item, 1, repeat) != null,
            previous = { host.skip(-1, from = item) }, next = { host.skip(1, from = item) },
            pause = { if (MediaDesk.current.value === item) MediaDesk.paused.value = !MediaDesk.paused.value },
            seek = { MediaDesk.seek(item, it) },
            actions = {
                TvChoice("Repeat ${repeat.label.lowercase()}", repeat != MusicRepeatMode.Off,
                    if (repeat == MusicRepeatMode.One) Icons.Outlined.RepeatOne else Icons.Outlined.Repeat) {
                    MediaDesk.cycleRepeat(host.settings.id)
                }
                TvChoice("Shuffle", owned.shuffled, Icons.Outlined.Shuffle) { MediaDesk.toggleShuffle(host.settings.id) }
                if (mixLoading) Text("Building mix…", Modifier.align(Alignment.CenterVertically))
                else if (mix.isNotEmpty() || mixServer != null) {
                    TvChoice("Start mix", false, Icons.Outlined.Radio) { mixLoading = true }
                }
                if (known != null) {
                    TvChoice(if (known.liked) "Liked" else "Like", known.liked,
                        if (known.liked) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder) {
                        library.like(known.id)
                    }
                    TvChoice("Add to playlist", false, Icons.AutoMirrored.Outlined.PlaylistAdd) { playlistTrack = known }
                }
                val transfer = track?.id?.let(transfers::get)
                when {
                    known?.copy != null -> Text("Downloaded", Modifier.align(Alignment.CenterVertically))
                    transfer != null -> TransferControl(transfer, library)
                    source != null && remote != null -> TvChoice("Download", false, Icons.Outlined.Download) {
                        library.save(source, listOf(remote))
                    }
                    known?.source != null -> TvChoice("Save offline", false, Icons.Outlined.Download) {
                        library.save(listOf(known))
                    }
                }
            })
    }, panel = {
        LibraryMessage(library)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!lyricsExpanded) MusicNowTab.entries.forEach { page ->
                TvChoice(page.title, tab == page) { tab = page }
            }
            if (tab == MusicNowTab.Lyrics) NowIcon(
                if (lyricsExpanded) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                if (lyricsExpanded) "Exit expanded lyrics" else "Expand lyrics",
            ) { lyricsExpanded = !lyricsExpanded }
        }
        HorizontalDivider()
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when (tab) {
                MusicNowTab.Queue -> MusicPlayingQueue(host, owned, item, shelf)
                MusicNowTab.Lyrics -> key(item) {
                    MusicPlayingLyrics(item.file, title, artist, duration, playing?.position ?: 0,
                        seek = if (playing != null && duration > 0) ({ MediaDesk.seek(item, it) }) else null)
                }
                MusicNowTab.Info -> MusicPlayingInfo(item, title, artist, album, duration, known?.liked)
                MusicNowTab.Playback -> MusicOptions(host.settings)
            }
        }
    })

    playlistTrack?.let { selected ->
        MusicPlaylistPicker(selected, shelf, dismiss = { playlistTrack = null }) { target ->
            library.addToPlaylist(target, selected.id)
            playlistTrack = null
        }
    }
}

@Composable
internal fun MusicNowPlayingLayout(
    close: () -> Unit,
    modifier: Modifier = Modifier,
    lyricsExpanded: Boolean = false,
    openLibrary: (() -> Unit)? = null,
    player: @Composable (Boolean) -> Unit,
    panel: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope {
        while (true) awaitPointerEvent()
    } }, color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 8.dp)) {
            val wide = maxWidth >= 760.dp && maxHeight >= 440.dp
            val back = remember { FocusRequester() }
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NowIcon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", modifier = Modifier.focusRequester(back), click = close)
                    Text("Now Playing", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (openLibrary != null) TextButton(openLibrary, Modifier.tvTarget("My music")) { Text("My music") }
                }
                when {
                    lyricsExpanded -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), content = panel)
                    wide -> Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { player(true) }
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp), content = panel)
                    }
                    else -> {
                        player(false)
                        Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), content = panel)
                    }
                }
            }
            LaunchedEffect(back) { back.requestFocus() }
        }
    }
}

@Composable
private fun MusicPlayingTrack(
    item: MusicEntry, title: String, artist: String, album: String, artwork: ImageBitmap?, wide: Boolean,
    paused: Boolean, duration: Int, position: Int, seekable: Boolean, canGoBack: Boolean, canGoForward: Boolean,
    previous: () -> Unit, next: () -> Unit, pause: () -> Unit, seek: (Float) -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val names: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth()) {
                Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = if (wide) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge)
                for (line in listOf(artist, album).filter(String::isNotBlank)) {
                    Text(line, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (wide) {
            MusicArt(artwork, Modifier.size(210.dp))
            names()
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MusicArt(artwork, Modifier.size(64.dp))
            Box(Modifier.weight(1f)) { names() }
        }
        FlowRow(Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically) { actions() }
        if (seekable && duration > 0) key(item) { MediaSeek(position, duration, seek) }
        else if (duration > 0) Text(mediaTime(duration), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NowIcon(Icons.Outlined.SkipPrevious, "Previous track", enabled = canGoBack, click = previous)
            FilledIconButton(pause, Modifier.tvTarget(if (paused) "Play" else "Pause")) {
                Icon(if (paused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, if (paused) "Play" else "Pause")
            }
            NowIcon(Icons.Outlined.SkipNext, "Next track", enabled = canGoForward, click = next)
        }
    }
}

@Composable
internal fun MusicArt(artwork: ImageBitmap?, modifier: Modifier) {
    Surface(modifier, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (artwork == null) Icon(Icons.Outlined.MusicNote, null, Modifier.fillMaxSize(.35f))
            else Image(artwork, "Album artwork", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun MusicPlayingQueue(host: WindowsDownloads, queue: MusicPlaybackQueue, item: MusicEntry, shelf: MusicShelf) {
    val tracksByPath = remember(shelf.tracks) {
        buildMap {
            shelf.tracks.values.forEach { track ->
                track.source?.let { put(it, track) }
                track.copy?.let { put(it, track) }
            }
        }
    }
    val list = rememberLazyListState()
    LaunchedEffect(item) {
        val index = queue.entries.indexOf(item)
        if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${queue.entries.size} ${if (queue.entries.size == 1) "track" else "tracks"}", Modifier.weight(1f))
            if (queue.entries.size > 1) TextButton(host::clearUpcoming, Modifier.tvTarget("Clear upcoming")) {
                Text("Clear upcoming")
            }
        }
        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(queue.entries, key = { _, row -> row }) { index, row ->
                val track = tracksByPath[row.path] ?: row.remote?.song
                val title = track?.title ?: row.title
                MusicLine(title, track?.artist.orEmpty(), row === item, open = { host.playQueued(row) }) {
                    if (row !== item) {
                        if (index > 0) NowIcon(Icons.Outlined.KeyboardArrowUp, "Move $title up") { host.moveQueueItem(row, -1) }
                        if (index < queue.entries.lastIndex)
                            NowIcon(Icons.Outlined.KeyboardArrowDown, "Move $title down") { host.moveQueueItem(row, 1) }
                        NowIcon(Icons.Outlined.Close, "Remove $title from queue") { host.removeQueueItem(row) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicPlayingLyrics(file: java.io.File?, title: String, artist: String, duration: Int, position: Int,
                              seek: ((Float) -> Unit)?) {
    val sidecar by produceState<List<MusicLyric>?>(if (file == null) emptyList() else null, file) {
        value = withContext(Dispatchers.IO) { file?.let(::readLocalMusicLyrics).orEmpty() }
    }
    var search by remember { mutableStateOf(false) }
    val online by produceState<LyricsLookup?>(null, search) {
        if (search) value = lookupMusicLyrics(title, artist, duration)
    }
    val lines = sidecar?.takeIf { it.isNotEmpty() } ?: (online as? LyricsLookup.Found)?.lines
    if (lines == null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(when {
                online == LyricsLookup.Unavailable -> "Lyrics lookup is unavailable."
                online == LyricsLookup.Missing -> "No matching lyrics found."
                search || sidecar == null -> "Looking up lyrics…"
                else -> "No lyrics available for this track."
            })
            if (!search && sidecar != null && artist.isNotBlank() && title.isNotBlank()) {
                Text("Online lookup sends the title, artist and duration to LRCLIB.", style = MaterialTheme.typography.bodySmall)
                TvChoice("Find lyrics online", false, Icons.Outlined.Search) { search = true }
            }
        }
        return
    }
    val list = rememberLazyListState()
    val active = remember(lines, position) { activeMusicLyric(lines, position * 1000L) }
    LaunchedEffect(active) {
        if (active >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == active }) list.scrollToItem(active)
    }
    LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(lines) { index, line ->
            val start = line.startMs
            val clickable = if (start != null && seek != null) Modifier.clickable {
                seek((start / (duration * 1000f)).coerceIn(0f, 1f))
            } else Modifier
            Text(line.text, Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).then(clickable).padding(6.dp),
                style = MaterialTheme.typography.titleMedium,
                color = if (active == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun MusicPlayingInfo(item: MusicEntry, title: String, artist: String, album: String, duration: Int, liked: Boolean?) {
    val fields = listOf("Title" to title, "Artist" to artist, "Album" to album,
        "Duration" to if (duration > 0) mediaTime(duration) else "",
        "Source" to when (item.source) { is MusicServer -> "Navidrome"; is MusicWebDav -> "WebDAV"; else -> "This PC" },
        "Format" to (item.remote?.suffix ?: item.file?.extension.orEmpty()).uppercase(),
        "Library" to when (liked) { true -> "Liked"; false -> "In My music"; null -> "" })
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        fields.filter { it.second.isNotBlank() }.forEach { (label, value) ->
            Column {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun TransferControl(transfer: MusicTransfer, library: MusicLibrary) {
    val id = transfer.track.id
    when (transfer.state) {
        MusicTransferState.Queued -> TvChoice("Cancel queued download", false, Icons.Outlined.Close) { library.cancel(id) }
        MusicTransferState.Saving -> TvChoice("Pause download${transfer.percent?.let { " ($it%)" }.orEmpty()}",
            false, Icons.Outlined.Pause) { library.cancel(id, pause = true) }
        MusicTransferState.Paused -> TvChoice("Resume download", false, Icons.Outlined.Download) { library.resume(id) }
        MusicTransferState.Failed -> TvChoice("Retry download", false, Icons.Outlined.Refresh) { library.resume(id) }
    }
}

@Composable
private fun NowIcon(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, click: () -> Unit) {
    IconButton(click, modifier.tvTarget(label), enabled = enabled) { Icon(icon, label) }
}

internal fun decodeMusicArtwork(bytes: ByteArray): ImageBitmap? = runCatching {
        SkiaImage.makeFromEncoded(bytes).use { image ->
            check(image.width in 1..2400 && image.height in 1..2400)
            Bitmap.makeFromImage(image).asComposeImageBitmap()
        }
    }.getOrNull()

internal suspend fun loadMusicArtwork(item: MusicEntry, server: MusicServer?): ImageBitmap? {
    val local = item.file
    if (local != null) return withContext(Dispatchers.IO) {
        localArtworkFiles(local).firstNotNullOfOrNull { readMusicSidecar(it, musicArtworkLimit)?.let(::decodeMusicArtwork) }
    }
    val call = item.remote?.let { server?.artwork(it) } ?: return null
    return call.readMusicResponse<ImageBitmap?>(null) { response ->
        if (!response.isSuccessful) return@readMusicResponse null
        val bytes = response.body.byteStream().readNBytes(musicArtworkLimit + 1)
        bytes.takeIf { it.size in 1..musicArtworkLimit }?.let(::decodeMusicArtwork)
    }
}
