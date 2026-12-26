/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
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

    Text(tx(Res.string.wct_youtube_account), style = MaterialTheme.typography.titleMedium)
    Text(
        if (accounts.isEmpty()) {
            tx(Res.string.wct_sign_in_with_youtube_using_a_quick_tv_ac)
        } else {
            tx(Res.string.wct_connected_youtube_accounts_on_this_windo)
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
                    account.name + if (isSelected) " " + tx(Res.string.wct_active) else "",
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
                OutlinedButton({ auth.selectAccount(account.id) }) { Text(tx(Res.string.wct_switch)) }
            }
            TextButton({ auth.signOut(account.id) }) { Text(tx(Res.string.wct_remove)) }
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ showSignIn = true }) {
            Text(if (accounts.isEmpty()) tx(Res.string.wct_sign_in_with_youtube) else tx(Res.string.wct_add_account))
        }
        if (accounts.isNotEmpty()) {
            OutlinedButton({ auth.signOut() }) { Text(tx(Res.string.wct_sign_out)) }
        }
    }

    if (auth.canShare) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tx(Res.string.account_applies_to), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton({ auth.setShared(!auth.shared) }) {
                Text(tx(if (auth.shared) Res.string.sharing_all_profiles else Res.string.sharing_this_profile))
            }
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
            catch (_: Exception) { message = tx(Res.string.wct_youtube_could_not_complete_the_request) }
            finally { busy = false }
        }
    }
    PlatformBackHandler(true, dismiss)
    AlertDialog(onDismissRequest = dismiss, title = { Text(tile.title, maxLines = 2) },
        text = {
            Column(Modifier.heightIn(max = 320.dp)) {
                when (val list = playlists) {
                    null -> {
                        TextButton({ runAction { message = if (catalog.like(video, true)) tx(Res.string.wct_liked_on_youtube) else tx(Res.string.wct_could_not_like_video) } }, enabled = !busy) { Text(tx(Res.string.wct_like_video)) }
                        TextButton({ runAction { message = if (catalog.like(video, false)) tx(Res.string.wct_like_removed) else tx(Res.string.wct_could_not_remove_like) } }, enabled = !busy) { Text(tx(Res.string.wct_remove_like)) }
                        TextButton({ runAction {
                            playlists = catalog.playlists()?.cards
                            if (playlists == null) message = tx(Res.string.wct_could_not_load_your_playlists)
                        } }, enabled = !busy) { Text(tx(Res.string.wct_add_to_playlist)) }
                        if (creating) {
                            OutlinedTextField(title, { title = it.take(150) }, label = { Text(tx(Res.string.wct_playlist_name)) }, singleLine = true)
                            TextButton({ runAction {
                                message = if (catalog.createPlaylist(title)) tx(Res.string.wct_private_playlist_created) else tx(Res.string.wct_could_not_create_playlist)
                                creating = false
                            } }, enabled = !busy && title.isNotBlank()) { Text(tx(Res.string.wct_create_private_playlist)) }
                        } else TextButton({ creating = true }) { Text(tx(Res.string.wct_create_playlist)) }
                        if (tile.playlistItemId.isNotBlank()) {
                            if (confirmRemove) {
                                Text(tx(Res.string.wct_remove_this_video_from_the_youtube_playl))
                                TextButton({ runAction {
                                    if (catalog.removePlaylistItem(tile.playlistItemId)) { dismiss(); refresh() }
                                    else message = tx(Res.string.wct_could_not_remove_playlist_item)
                                } }, enabled = !busy) { Text(tx(Res.string.wct_confirm_removal)) }
                                TextButton({ confirmRemove = false }) { Text(tx(Res.string.wct_cancel)) }
                            } else TextButton({ confirmRemove = true }) { Text(tx(Res.string.wct_remove_from_playlist)) }
                        }
                    }
                    else -> androidx.compose.foundation.lazy.LazyColumn {
                        items(list.size) { index ->
                            val item = list[index]
                            val id = item.path.substringAfter("/playlist?list=", "")
                            TextButton({ runAction {
                                message = if (catalog.addToPlaylist(video, id)) tx(Res.string.wct_added_to_playlist) else tx(Res.string.wct_could_not_add_to_playlist)
                                playlists = null
                            } }, enabled = !busy) { Text(item.title) }
                        }
                    }
                }
                message?.let { Text(it) }
            }
        }, confirmButton = { TextButton(dismiss) { Text(tx(Res.string.wct_close)) } })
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
        text = { Text(if (confirm) tx(Res.string.wct_delete_this_playlist_from_your_youtube_a)
            else if (error) tx(Res.string.wct_youtube_could_not_delete_this_playlist) else tx(Res.string.wct_manage_this_youtube_playlist)) },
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
            }, enabled = !busy) { Text(if (confirm) tx(Res.string.wct_confirm_delete) else tx(Res.string.wct_delete_playlist)) }
        }, dismissButton = { TextButton(dismiss, enabled = !busy) { Text(tx(Res.string.wct_cancel)) } })
}
