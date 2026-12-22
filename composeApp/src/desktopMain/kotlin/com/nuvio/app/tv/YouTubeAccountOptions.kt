/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun YouTubeAccountOptions(profile: String) {
    val accounts = remember(profile) { YouTubeAccounts.forProfile(profile) }
    val revision = accounts.revision
    val scope = rememberCoroutineScope()
    var editing by remember(profile) { mutableStateOf(false) }
    var key by remember(profile, revision) { mutableStateOf(accounts.key) }
    var client by remember(profile, revision) { mutableStateOf(accounts.clientId) }
    var secret by remember(profile, revision) { mutableStateOf(accounts.secret) }
    var busy by remember(profile) { mutableStateOf(false) }
    var message by remember(profile) { mutableStateOf<String?>(null) }
    Text("YouTube account", style = MaterialTheme.typography.titleMedium)
    Text("Connect a Google Desktop OAuth client to use account features. Credentials stay on this Windows device.")
    OutlinedButton({ editing = !editing }) { Text(if (editing) "Close setup" else "YouTube API setup") }
    if (editing) {
        OutlinedTextField(key, { key = it.take(256) }, Modifier.fillMaxWidth(), label = { Text("YouTube Data API key") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true)
        OutlinedTextField(client, { client = it.take(300) }, Modifier.fillMaxWidth(), label = { Text("Desktop OAuth client ID") }, singleLine = true)
        OutlinedTextField(secret, { secret = it.take(300) }, Modifier.fillMaxWidth(), label = { Text("Desktop OAuth client secret") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true)
        Text("Changing the OAuth client removes saved account authorizations from this device.")
        OutlinedButton({ accounts.configure(key, client, secret); editing = false; message = "Setup saved." }) { Text("Save setup") }
    }
    accounts.accounts.forEach { account ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ accounts.select(account.id) }, enabled = account.id != accounts.selected && !busy) {
                Text(account.name + if (account.id == accounts.selected) " · Selected" else "")
            }
            TextButton({ accounts.remove(account.id) }, enabled = !busy) { Text("Remove from device") }
        }
    }
    OutlinedButton({
        busy = true
        message = "Complete sign-in in your browser."
        scope.launch {
            try {
                message = if (accounts.signIn()) "Account connected." else "Sign-in did not complete."
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "Sign-in could not be completed." }
            finally { busy = false }
        }
    }, enabled = accounts.configured && !busy) { Text("Add YouTube account") }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
internal fun YouTubeVideoActions(profile: String, tile: MediaTile, refresh: () -> Unit, dismiss: () -> Unit) {
    val accounts = remember(profile) { YouTubeAccounts.forProfile(profile) }
    val scope = rememberCoroutineScope()
    val catalog = remember(accounts) { YouTubeCatalog(accounts.key, accounts::access) }
    var playlists by remember(tile, accounts) { mutableStateOf<List<MediaTile>?>(null) }
    var message by remember(tile) { mutableStateOf<String?>(null) }
    var busy by remember(tile) { mutableStateOf(false) }
    var creating by remember(tile) { mutableStateOf(false) }
    var title by remember(tile) { mutableStateOf("") }
    var confirmRemove by remember(tile) { mutableStateOf(false) }
    val video = tile.videoId ?: return
    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { action() } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "YouTube could not complete the request." }
            finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(tile.title, maxLines = 2) },
        text = {
            Column(Modifier.heightIn(max = 320.dp)) {
                when (val list = playlists) {
                    null -> {
                        TextButton({ runAction { message = if (catalog.like(video, true)) "Liked on YouTube." else "Could not like video." } }, enabled = !busy) { Text("Like video") }
                        TextButton({ runAction { message = if (catalog.like(video, false)) "Like removed." else "Could not remove like." } }, enabled = !busy) { Text("Remove like") }
                        TextButton({ runAction {
                            playlists = catalog.playlists()?.cards
                            if (playlists == null) message = "Could not load your playlists."
                        } }, enabled = !busy) { Text("Add to playlist") }
                        if (creating) {
                            OutlinedTextField(title, { title = it.take(150) }, label = { Text("Playlist name") }, singleLine = true)
                            TextButton({ runAction {
                                message = if (catalog.createPlaylist(title)) "Private playlist created." else "Could not create playlist."
                                creating = false
                            } }, enabled = !busy && title.isNotBlank()) { Text("Create private playlist") }
                        } else TextButton({ creating = true }) { Text("Create playlist") }
                        if (tile.playlistItemId.isNotBlank()) {
                            if (confirmRemove) {
                                Text("Remove this video from the YouTube playlist?")
                                TextButton({ runAction {
                                    if (catalog.removePlaylistItem(tile.playlistItemId)) { dismiss(); refresh() }
                                    else message = "Could not remove playlist item."
                                } }, enabled = !busy) { Text("Confirm removal") }
                                TextButton({ confirmRemove = false }) { Text("Cancel") }
                            } else TextButton({ confirmRemove = true }) { Text("Remove from playlist") }
                        }
                    }
                    else -> androidx.compose.foundation.lazy.LazyColumn {
                        items(list.size) { index ->
                            val item = list[index]
                            val id = item.path.substringAfter("/playlist?list=", "")
                            TextButton({ runAction {
                                message = if (catalog.addToPlaylist(video, id)) "Added to playlist." else "Could not add to playlist."
                                playlists = null
                            } }, enabled = !busy) { Text(item.title) }
                        }
                    }
                }
                message?.let { Text(it) }
            }
        }, confirmButton = { TextButton(dismiss) { Text("Close") } })
}

@Composable
internal fun YouTubePlaylistActions(profile: String, tile: MediaTile, refresh: () -> Unit, dismiss: () -> Unit) {
    val accounts = remember(profile) { YouTubeAccounts.forProfile(profile) }
    val scope = rememberCoroutineScope()
    var confirm by remember(tile) { mutableStateOf(false) }
    var busy by remember(tile) { mutableStateOf(false) }
    var error by remember(tile) { mutableStateOf(false) }
    val id = tile.path.substringAfter("/playlist?list=", "")
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text(tile.title) },
        text = { Text(if (confirm) "Delete this playlist from your YouTube account? This cannot be undone."
            else if (error) "YouTube could not delete this playlist." else "Manage this YouTube playlist.") },
        confirmButton = {
            TextButton({
                if (!confirm) confirm = true
                else {
                    busy = true
                    scope.launch {
                        try {
                            if (YouTubeCatalog(accounts.key, accounts::access).deletePlaylist(id)) { dismiss(); refresh() }
                            else { error = true; confirm = false }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { error = true; confirm = false }
                        finally { busy = false }
                    }
                }
            }, enabled = !busy) { Text(if (confirm) "Confirm delete" else "Delete playlist") }
        }, dismissButton = { TextButton(dismiss, enabled = !busy) { Text("Cancel") } })
}
