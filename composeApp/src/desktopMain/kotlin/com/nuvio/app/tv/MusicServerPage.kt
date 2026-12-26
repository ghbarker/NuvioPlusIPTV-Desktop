/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.*
import kotlinx.coroutines.*

import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.nuvio.app.core.ui.PlatformBackHandler

@Composable
internal fun MusicServerPage(lib: MusicLibrary, play: (List<LibraryTrack>, Int) -> Unit, stream: StartMusicStream) {
    val server by lib.server.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var playlist by remember { mutableStateOf(false) }
    var albums by remember { mutableStateOf<List<MusicCollection>>(emptyList()) }
    var hasMore by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<MusicCollection?>(null) }
    var songs by remember { mutableStateOf<List<ServerTrack>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    fun load(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = false
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
            finally { busy = false }
        }
    }
    fun browse(client: MusicServer, lists: Boolean, more: Boolean = false) {
        load {
            val offset = if (more) albums.size else 0
            val page = withContext(Dispatchers.IO) { client.browse(lists, offset) }
            playlist = lists
            albums = if (more) (albums + page).distinctBy { it.id } else page
            hasMore = !lists && page.size == MusicServer.PAGE && albums.size > offset
            loaded = true
        }
    }
    val active = server
    LaunchedEffect(active) { if (active != null && !loaded) browse(active, false) }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (error) Text(tx(Res.string.wct_could_not_load_music_check_the_https_add),
        color = MaterialTheme.colorScheme.error)
    if (active == null) {
        var url by remember { mutableStateOf("") }
        var user by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var keep by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tx(Res.string.wct_connect_your_music_server), style = MaterialTheme.typography.titleLarge)
            Text(tx(Res.string.wct_use_navidrome_or_another_subsonic_server))
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(tx(Res.string.wct_server_address)) }, placeholder = { Text("https://music.example.org") })
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(user, { user = it }, Modifier.weight(1f), singleLine = true, label = { Text(tx(Res.string.wct_username)) })
                OutlinedTextField(password, { password = it }, Modifier.weight(1f), singleLine = true,
                    label = { Text(tx(Res.string.wct_password)) }, visualTransformation = PasswordVisualTransformation())
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(keep, { keep = it })
                Text(tx(Res.string.wct_remember_on_this_pc))
                Spacer(Modifier.weight(1f))
                Button(onClick = {
                    val login = Triple(url, user.trim(), password)
                    val save = keep
                    load {
                        val (client, rows) = withContext(Dispatchers.IO) {
                            val client = MusicServer(login.first, login.second, login.third)
                            client to client.browse(false)
                        }
                        albums = rows
                        hasMore = rows.size == MusicServer.PAGE
                        loaded = true
                        lib.connect(client, save)
                    }
                }, enabled = !busy && url.isNotBlank() && user.isNotBlank() && password.isNotEmpty()) { Text(tx(Res.string.wct_connect)) }
            }
        }
        return
    }
    val selection = selected
    PlatformBackHandler(enabled = selection != null) { selected = null }
    if (selection == null) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TvChoice(tx(Res.string.wct_albums), !playlist) { browse(active, false) }
            TvChoice(tx(Res.string.wct_playlists), playlist) { browse(active, true) }
            Spacer(Modifier.weight(1f))
            TextButton(enabled = !busy, onClick = {
                lib.connect(null)
                albums = emptyList()
                songs = emptyList()
                playlist = false
                loaded = false
                error = false
            }) { Text(tx(Res.string.wct_disconnect)) }
        }
        key(playlist) {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(albums) { album ->
                    MusicLine(album.name, album.artist, leading = {
                        MusicCover(active, album.coverArt, null, Modifier.size(48.dp))
                    }, open = {
                        load {
                            songs = withContext(Dispatchers.IO) { active.tracks(album) }
                            selected = album
                        }
                    })
                }
                if (hasMore) item { TvChoice(tx(Res.string.wct_more_albums), false) { browse(active, false, true) } }
                if (albums.isEmpty() && !busy && !error) item { Text(tx(Res.string.wct_nothing_here_yet_2)) }
            }
        }
    } else {
        RemoteSongs(lib, active, selection.name, songs, play, stream, if (playlist) tx(Res.string.wct_playlists) else tx(Res.string.wct_albums),
            up = { selected = null }, collection = selection)
    }
}

internal typealias StartMusicStream = (MusicSource, List<ServerTrack>, Int) -> Unit

@Composable internal fun RemoteSongs(
    lib: MusicLibrary, source: MusicSource, name: String, songs: List<ServerTrack>,
    play: (List<LibraryTrack>, Int) -> Unit, stream: StartMusicStream, parent: String?,
    up: () -> Unit, collection: MusicCollection? = null, directories: LazyListScope.() -> Unit = {}
) {
    val shelf by lib.shelf.collectAsState()
    val pending by lib.pending.collectAsState()
    val current by MediaDesk.current.collectAsState()
    val offline = songs.mapNotNull { shelf.tracks[it.song.id] }
    val missing = songs.filter { shelf.tracks[it.song.id] == null && it.song.id !in pending }
    if (collection != null) {
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.large) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                MusicCover(source as? MusicServer, collection.coverArt, null, Modifier.size(104.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (collection.playlist) tx(Res.string.wct_playlist) else tx(Res.string.wct_album), style = MaterialTheme.typography.labelLarge)
                    Text(collection.name, style = MaterialTheme.typography.headlineSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (collection.artist.isNotBlank()) Text(collection.artist, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(tx(Res.string.wct_x_tracks, songs.size), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (parent != null) TvChoice(parent, false, click = up)
        Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (songs.isNotEmpty()) TvChoice(tx(Res.string.wct_play_all), false, Icons.Outlined.PlayArrow) { stream(source, songs, 0) }
        if (offline.isNotEmpty()) TvChoice(tx(Res.string.wct_play_saved), false) { play(offline, 0) }
        if (missing.isNotEmpty()) TvChoice(tx(Res.string.wct_download_all), false, Icons.Outlined.Download) { lib.save(source, missing) }
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        directories()
        itemsIndexed(songs) { index, track ->
            val saved = shelf.tracks[track.song.id]
            val job = pending[track.song.id]
            if (job != null) TransferRow(job, lib)
            else MusicLine(track.song.title, track.song.byline, current?.remote?.song?.id == track.song.id,
                open = { stream(source, songs, index) },
                leading = { MusicCover(source as? MusicServer, track.coverArt, null, Modifier.size(48.dp)) }) {
                TvChoice(tx(Res.string.wct_play), false) { stream(source, songs, index) }
                if (saved != null) TvChoice(tx(Res.string.wct_play_saved), false) { play(offline, offline.indexOf(saved)) }
                else TvChoice(tx(Res.string.wct_download), false) { lib.save(source, listOf(track)) }
            }
        }
    }
}
