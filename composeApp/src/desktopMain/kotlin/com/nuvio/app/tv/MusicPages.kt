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
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.*
import kotlinx.coroutines.*

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.features.livetv.ui.browseMouse

// Library sections and album-based offline browsing follow Nuvio One and Brian's TV fork.
private enum class LibraryPage(val label: String) {
    Home("Home"), Songs("Songs"), Discover("Discover"), Albums("Albums"), Artists("Artists"), Playlists("Playlists"), Liked("Liked"),
    History("History"), Downloads("Downloads"), Server("Navidrome"), WebDav("WebDAV"), Party("Party"), Queue("Queue"), Playback("Playback")
}
private enum class SongOrder(val label: String) { Recent("Recently added"), Title("A–Z"), Plays("Most played") }

private val LibraryPage.icon get() = when (this) {
    LibraryPage.Home -> Icons.Outlined.Home
    LibraryPage.Songs -> Icons.Outlined.MusicNote
    LibraryPage.Discover -> Icons.Outlined.Explore
    LibraryPage.Albums -> Icons.Outlined.Album
    LibraryPage.Artists -> Icons.Outlined.Person
    LibraryPage.Playlists -> Icons.Outlined.QueueMusic
    LibraryPage.Liked -> Icons.Outlined.FavoriteBorder
    LibraryPage.History -> Icons.Outlined.History
    LibraryPage.Downloads -> Icons.Outlined.Download
    LibraryPage.Server -> Icons.Outlined.Storage
    LibraryPage.WebDav -> Icons.Outlined.Folder
    LibraryPage.Party -> Icons.Outlined.Groups
    LibraryPage.Queue -> Icons.Outlined.List
    LibraryPage.Playback -> Icons.Outlined.Tune
}

@Composable
internal fun MusicBrowser(
    library: MusicLibrary, downloadsOnly: Boolean,
    play: (List<LibraryTrack>, Int) -> Unit, stream: StartMusicStream,
    enqueue: (LibraryTrack, Boolean) -> Unit,
    queue: @Composable () -> Unit,
    options: @Composable () -> Unit, remove: (List<LibraryTrack>) -> Unit
) {
    val shelf by library.shelf.collectAsState()
    val pending by library.pending.collectAsState()
    val current by MediaDesk.current.collectAsState()
    var page by remember(library, downloadsOnly) {
        mutableStateOf(if (downloadsOnly) LibraryPage.Downloads else LibraryPage.Home)
    }
    var order by remember { mutableStateOf(SongOrder.Recent) }
    var detail by remember { mutableStateOf<String?>(null) }
    var search by remember(page, detail) { mutableStateOf("") }
    var removeSongs by remember { mutableStateOf<List<LibraryTrack>>(emptyList()) }
    var addToList by remember { mutableStateOf<LibraryTrack?>(null) }
    var deleteList by remember { mutableStateOf<String?>(null) }
    if (!downloadsOnly) {
        val strip = rememberScrollState()
        Row(Modifier.fillMaxWidth().browseMouse(null, strip).horizontalScroll(strip),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LibraryPage.entries.forEach { tab ->
                val label = if (tab == LibraryPage.Downloads && pending.isNotEmpty())
                    shown(tab.label) + " (" + pending.size + ")" else shown(tab.label)
                TvChoice(label, tab == page, tab.icon) { page = tab; detail = null }
            }
        }
    }
    when (page) {
        LibraryPage.Home -> {
            MusicHomeShelves(shelf, onOpenAlbum = { album ->
                page = LibraryPage.Albums; detail = album
            }, onPlay = { tracks, index -> play(tracks, index) }, onLibrary = { page = LibraryPage.Songs })
            return
        }
        LibraryPage.Playback -> { options(); return }
        LibraryPage.Queue -> { queue(); return }
        LibraryPage.Server -> { MusicServerPage(library, play, stream); return }
        LibraryPage.Party -> { MusicPartyPage(library); return }
        LibraryPage.WebDav -> { WebDavBrowser(library, play, stream); return }
        else -> Unit
    }
    val saved = page == LibraryPage.Downloads
    val inList = page == LibraryPage.Playlists
    val items = remember(shelf, page, order) {
        val rows = shelf.tracks.values.filter {
            when (page) {
                LibraryPage.Liked -> it.liked
                LibraryPage.History -> it.lastPlayed > 0
                LibraryPage.Downloads -> it.copy != null
                else -> true
            }
        }
        when {
            page == LibraryPage.History -> rows.sortedByDescending { it.lastPlayed }
            order == SongOrder.Plays -> rows.sortedByDescending { it.plays }
            order == SongOrder.Title -> rows.sortedBy { it.title.lowercase() }
            else -> rows.sortedByDescending { it.added }
        }
    }
    val groups = remember(page, items, shelf) {
        when (page) {
            LibraryPage.Albums, LibraryPage.Downloads -> shelf.grouped(items).associateBy { it.first().albumKey }
            LibraryPage.Artists -> items.groupBy { it.artist.ifBlank { tx(Res.string.wct_unknown_artist) } }
            LibraryPage.Playlists -> shelf.playlists.keys.associateWith { shelf.list(it) }
            LibraryPage.Discover -> musicDiscover(shelf)
            else -> null
        }
    }
    val selected = detail
    val folders = selected == null && groups != null
    val visible = remember(groups, selected, items, search) {
        val tracks = if (selected == null) items else groups?.get(selected).orEmpty()
        if (search.isBlank()) tracks else tracks.filter { song ->
            song.title.contains(search, true) || song.artist.contains(search, true) || song.album.contains(search, true)
        }
    }
    val results = remember(visible, groups, search) {
        if (groups == null || search.isBlank()) return@remember groups.orEmpty()
        val ids = visible.mapTo(hashSetOf()) { it.id }
        groups.filter { (key, songs) -> key.contains(search, true) || songs.any { it.id in ids } }
    }
    val tracksToPlay = remember(folders, results, visible) { if (folders) results.values.flatten() else visible }
    PlatformBackHandler(enabled = selected != null) { detail = null }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (selected != null) {
            TvChoice(shown(page.label), false) { detail = null }
            Text(selected.substringAfterLast('\n').ifBlank { tx(Res.string.wct_singles) }, Modifier.weight(1f), maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        }
        OutlinedTextField(search, { search = it }, Modifier.weight(1f), singleLine = true,
            placeholder = { Text(tx(Res.string.wct_search_x, shown(page.label).lowercase())) }, leadingIcon = { Icon(Icons.Outlined.Search, null) })
        if (selected == null && !inList && page != LibraryPage.History && page != LibraryPage.Discover) {
            TvChoice(shown(order.label), false, Icons.AutoMirrored.Outlined.Sort) {
                order = SongOrder.entries[(order.ordinal + 1) % SongOrder.entries.size]
            }
        }
        if (tracksToPlay.isNotEmpty() && !(folders && inList)) {
            TvChoice(tx(Res.string.wct_play_all), false, Icons.Outlined.PlayArrow) { play(tracksToPlay, 0) }
            TvChoice(tx(Res.string.wct_shuffle), false, Icons.Outlined.Shuffle) { play(tracksToPlay.shuffled(), 0) }
        }
    }
    key(page, detail, search) {
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 20.dp)) {
            if (saved && selected == null && pending.isNotEmpty()) {
                item { Text(tx(Res.string.wct_transfers), style = MaterialTheme.typography.titleMedium) }
                items(pending.values.toList(), key = { "job-" + it.track.id }) { TransferRow(it, library) }
                item { HorizontalDivider() }
            }
            if (selected != null) item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!saved && visible.any { it.copy == null && it.source != null })
                        TvChoice(tx(Res.string.wct_save_offline), false, Icons.Outlined.Download) { library.save(visible) }
                    if (saved && visible.isNotEmpty())
                        TvChoice(tx(Res.string.wct_remove_downloads), false, Icons.Outlined.Delete) { removeSongs = visible }
                    if (inList) TvChoice(tx(Res.string.wct_delete_playlist), false) { deleteList = selected }
                }
            }
            if (folders) {
                items(results.entries.toList(), key = { "folder-" + it.key }) { (name, songs) ->
                    val first = songs.firstOrNull()
                    val artist = if (page == LibraryPage.Discover) null else first?.albumArtist?.ifBlank { first.artist }
                    MusicLine(name.substringAfterLast('\n').ifBlank { tx(Res.string.wct_singles) },
                        listOfNotNull(artist?.takeIf { it.isNotBlank() && !inList && page != LibraryPage.Artists && name.isNotEmpty() },
                            tx(Res.string.wct_x_tracks, songs.size)).joinToString("   ·   "),
                        open = { detail = name }) {
                        if (songs.isNotEmpty()) TvChoice(tx(Res.string.wct_play), false) { play(songs, 0) }
                        if (saved) TvChoice(tx(Res.string.wct_remove), false) { removeSongs = songs }
                    }
                }
            } else {
                itemsIndexed(visible, key = { _, song -> "song-" + song.id }) { index, song ->
                    MusicLine(song.title, song.byline, current?.file?.path == song.path, { play(visible, index) },
                        leading = { MusicCover(null, null, song.path?.let { java.io.File(it) }, Modifier.size(48.dp)) }) {
                        IconButton(onClick = { library.like(song.id) }) {
                            Icon(if (song.liked) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                                if (song.liked) tx(Res.string.wct_unlike) else tx(Res.string.wct_like))
                        }
                        IconButton(onClick = { addToList = song }) {
                            Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, tx(Res.string.wct_add_to_playlist))
                        }
                        if (current?.file?.path != song.path && song.path != null) {
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { menu = true }, modifier = Modifier.tvTarget(tx(Res.string.wct_queue_options_for_x, song.title))) {
                                    Icon(Icons.Outlined.MoreVert, tx(Res.string.wct_queue_options))
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    PlatformBackHandler(true) { menu = false }
                                    DropdownMenuItem(text = { Text(tx(Res.string.wct_play_next)) }, onClick = { menu = false; enqueue(song, true) })
                                    DropdownMenuItem(text = { Text(tx(Res.string.wct_add_to_queue)) }, onClick = { menu = false; enqueue(song, false) })
                                }
                            }
                        }
                        when {
                            inList && selected != null -> TvChoice(tx(Res.string.wct_remove), false) {
                                library.playlist(selected, shelf.playlists[selected].orEmpty() - song.id)
                            }
                            saved -> TvChoice(tx(Res.string.wct_remove), false) { removeSongs = listOf(song) }
                            song.copy != null -> Icon(Icons.Outlined.DownloadDone, tx(Res.string.wct_downloaded))
                            pending.containsKey(song.id) -> Text(tx(Res.string.wct_queued))
                            else -> IconButton(onClick = { library.save(listOf(song)) }) {
                                Icon(Icons.Outlined.Download, tx(Res.string.wct_save_offline))
                            }
                        }
                    }
                }
            }
            if (if (folders) results.isEmpty() else visible.isEmpty()) item {
                Text(when {
                    search.isNotEmpty() -> tx(Res.string.wct_no_matching_music)
                    saved -> tx(Res.string.wct_save_songs_or_albums_from_my_music_to_pl)
                    inList && selected == null -> tx(Res.string.wct_use_add_to_playlist_beside_a_song_to_cre)
                    page == LibraryPage.Discover -> tx(Res.string.wct_unplayed_music_from_your_library_will_ap)
                    page == LibraryPage.Songs -> tx(Res.string.wct_add_local_files_or_connect_to_navidrome)
                    else -> tx(Res.string.wct_no_tracks_here_yet)
                }, Modifier.padding(vertical = 20.dp))
            }
        }
    }
    if (removeSongs.isNotEmpty()) {
        ConfirmRemoval(tx(Res.string.wct_remove_x_downloaded_track_s, removeSongs.size),
            tx(Res.string.wct_only_downloaded_copies_will_be_removed_o),
            { removeSongs = emptyList() }) {
            remove(removeSongs)
            removeSongs = emptyList()
            if (saved) detail = null
        }
    }
    deleteList?.let { name ->
        ConfirmRemoval(tx(Res.string.wct_delete_playlist_2), tx(Res.string.wct_your_songs_will_stay_in_my_music), { deleteList = null }) {
            library.playlist(name, null)
            detail = null
            deleteList = null
        }
    }
    addToList?.let { song ->
        MusicPlaylistPicker(song, shelf, dismiss = { addToList = null }) { target ->
            library.addToPlaylist(target, song.id)
            addToList = null
        }
    }
}

@Composable
internal fun MusicPlaylistPicker(song: LibraryTrack, shelf: MusicShelf, dismiss: () -> Unit, add: (String) -> Unit) {
    var name by remember(song) { mutableStateOf("") }
    PlatformBackHandler(true, dismiss)
    AlertDialog(onDismissRequest = dismiss, title = { Text(tx(Res.string.wct_add_to_playlist)) }, text = {
        Column {
            OutlinedTextField(name, { name = it.take(80) }, singleLine = true, label = { Text(tx(Res.string.wct_new_playlist)) })
            LazyColumn(Modifier.heightIn(max = 210.dp)) {
                items(shelf.playlists.keys.toList()) { key ->
                    TextButton(onClick = { add(key) }) { Text(key) }
                }
            }
        }
    }, confirmButton = { TextButton({ add(name.trim()) }, enabled = name.isNotBlank()) { Text(tx(Res.string.wct_add)) } },
        dismissButton = { TextButton(dismiss) { Text(tx(Res.string.wct_cancel)) } })
}

@Composable
private fun ConfirmRemoval(title: String, message: String, cancel: () -> Unit, confirm: () -> Unit) {
    val safe = remember { FocusRequester() }
    PlatformBackHandler(true, cancel)
    AlertDialog(onDismissRequest = cancel, title = { Text(title) }, text = { Text(message) },
        confirmButton = { TextButton(confirm) { Text(tx(Res.string.wct_remove)) } },
        dismissButton = {
            TextButton(cancel, Modifier.focusRequester(safe)) { Text(tx(Res.string.wct_cancel)) }
            LaunchedEffect(safe) { safe.requestFocus() }
        })
}

internal val LibraryTrack.byline: String get() = listOfNotNull(
    artist.takeIf(String::isNotBlank), album.takeIf(String::isNotBlank),
    if (duration > 0) (duration / 60).toString() + ":" + (duration % 60).toString().padStart(2, '0') else null
).joinToString("   ·   ")

@Composable
internal fun MusicLine(title: String, subtitle: String, playing: Boolean = false, open: (() -> Unit)? = null,
                       leading: (@Composable () -> Unit)? = null,
                       actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.onSurface.copy(alpha = .06f),
        MaterialTheme.shapes.medium).padding(start = 12.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val action = if (open == null) Modifier else Modifier.tvTarget(title).clickable(onClick = open)
        Row(Modifier.weight(1f).then(action).padding(8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (leading != null) leading()
            else Icon(if (playing) Icons.AutoMirrored.Outlined.VolumeUp else Icons.Outlined.MusicNote,
                if (playing) tx(Res.string.wct_now_playing_3) else null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                    color = if (playing) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                if (subtitle.isNotEmpty()) Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = LocalContentColor.current.copy(alpha = .75f))
            }
        }
        actions()
    }
}

@Composable
internal fun TransferRow(job: MusicTransfer, lib: MusicLibrary) {
    val id = job.track.id
    MusicLine(job.track.title, when (job.state) {
        MusicTransferState.Saving -> job.percent?.let { tx(Res.string.wct_saving_x, it) } ?: tx(Res.string.wct_saving)
        MusicTransferState.Failed -> tx(Res.string.wct_failed_check_the_format_connection_and_f)
        MusicTransferState.Paused -> tx(Res.string.wct_paused_resume_restarts_this_track)
        MusicTransferState.Queued -> tx(Res.string.wct_queued)
    }) {
        when (job.state) {
            MusicTransferState.Paused -> TvChoice(tx(Res.string.wct_resume), false) { lib.resume(id) }
            MusicTransferState.Failed -> TvChoice(tx(Res.string.wct_retry), false) { lib.resume(id) }
            else -> TvChoice(tx(Res.string.wct_pause), false) { lib.cancel(id, pause = true) }
        }
        TvChoice(tx(Res.string.wct_cancel), false) { lib.cancel(id) }
    }
}
