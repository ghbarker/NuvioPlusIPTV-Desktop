/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.ui.PlatformBackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun YouTubeAccountOptions(profile: String) {
    val auth = remember(profile) { TvYouTubeAuth.forProfile(profile) }
    val revision = auth.revision
    val accounts = remember(auth, revision) { auth.accounts }
    val selected = remember(auth, revision) { auth.selectedAccount }
    var showSignIn by remember(profile) { mutableStateOf(false) }

    Text("YouTube account", style = MaterialTheme.typography.titleMedium)
    Text(
        if (accounts.isEmpty()) {
            "Sign in with YouTube using a quick TV activation code or QR code to access your subscriptions, history, playlists, and personalized Home feed."
        } else {
            "Connected YouTube accounts on this Windows device. Tokens are encrypted locally and never synced."
        },
        style = MaterialTheme.typography.bodySmall,
    )

    accounts.forEach { account ->
        val isSelected = account.id == selected?.id
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (account.avatarUrl.isNotBlank()) {
                AsyncImage(
                    model = account.avatarUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(32.dp).clip(CircleShape),
                )
            } else {
                Icon(Icons.Outlined.AccountCircle, null, modifier = Modifier.size(32.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    account.name + if (isSelected) " · Active" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (account.detail.isNotBlank()) {
                    Text(
                        account.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!isSelected) {
                OutlinedButton({ auth.selectAccount(account.id) }) { Text("Switch") }
            }
            TextButton({ auth.signOut(account.id) }) { Text("Remove") }
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ showSignIn = true }) {
            Text(if (accounts.isEmpty()) "Sign in with YouTube" else "Add account")
        }
        if (accounts.isNotEmpty()) {
            OutlinedButton({ auth.signOut() }) { Text("Sign out") }
        }
    }

    if (showSignIn) {
        TvSignInDialog(
            auth = auth,
            onSignedIn = { showSignIn = false },
            onDismiss = { showSignIn = false },
        )
    }
}

@Composable
internal fun YouTubeVideoActions(profile: String, tile: MediaTile, refresh: () -> Unit, dismiss: () -> Unit) {
    val accounts = remember(profile) { YouTubeAccounts.forProfile(profile) }
    val tvAuth = remember(profile) { TvYouTubeAuth.forProfile(profile) }
    val scope = rememberCoroutineScope()
    val catalog = remember(accounts, tvAuth) {
        YouTubeCatalog(accounts.key, access = { tvAuth.accessToken() ?: accounts.access() })
    }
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
    PlatformBackHandler(true, dismiss)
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
    val tvAuth = remember(profile) { TvYouTubeAuth.forProfile(profile) }
    val scope = rememberCoroutineScope()
    var confirm by remember(tile) { mutableStateOf(false) }
    var busy by remember(tile) { mutableStateOf(false) }
    var error by remember(tile) { mutableStateOf(false) }
    val id = tile.path.substringAfter("/playlist?list=", "")
    PlatformBackHandler(true) { if (!busy) dismiss() }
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
                            val catalog = YouTubeCatalog(accounts.key, access = { tvAuth.accessToken() ?: accounts.access() })
                            if (catalog.deletePlaylist(id)) { dismiss(); refresh() }
                            else { error = true; confirm = false }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { error = true; confirm = false }
                        finally { busy = false }
                    }
                }
            }, enabled = !busy) { Text(if (confirm) "Confirm delete" else "Delete playlist") }
        }, dismissButton = { TextButton(dismiss, enabled = !busy) { Text("Cancel") } })
}
