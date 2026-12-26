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
import java.io.File

import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.nuvio.app.core.ui.PlatformBackHandler

@Composable
internal fun WebDavBrowser(lib: MusicLibrary, play: (List<LibraryTrack>, Int) -> Unit, stream: StartMusicStream) {
    val server by lib.dav.collectAsState()
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf(emptyList<MusicWebDav.Folder>()) }
    var contents by remember { mutableStateOf<MusicWebDav.Listing?>(null) }
    var failure by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    fun open(next: List<MusicWebDav.Folder>, address: String = "", user: String = "", password: String = "",
             persist: Boolean = false) {
        if (loading) return
        val current = server
        loading = true
        failure = false
        scope.launch {
            try {
                val (client, folder, listing) = withContext(Dispatchers.IO) {
                    val client = current ?: MusicWebDav(address, user, password)
                    val folder = next.ifEmpty { listOf(client.root) }
                    Triple(client, folder, client.list(folder.last()))
                }
                contents = listing
                path = folder
                if (current == null) lib.connectDav(client, persist)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failure = true }
            finally { loading = false }
        }
    }
    val active = server
    LaunchedEffect(active) { if (active != null && contents == null) open(emptyList()) }
    if (failure) Text(tx(Res.string.wct_could_not_read_this_folder_check_the_htt),
        color = MaterialTheme.colorScheme.error)
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (active == null) {
        var url by remember { mutableStateOf("") }
        var user by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var keep by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tx(Res.string.wct_connect_a_webdav_folder), style = MaterialTheme.typography.titleLarge)
            Text(tx(Res.string.wct_browse_your_own_music_play_directly_from))
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(tx(Res.string.wct_folder_address)) }, placeholder = { Text("https://example.org/music/") })
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(user, { user = it }, Modifier.weight(1f), singleLine = true, label = { Text(tx(Res.string.wct_username)) })
                OutlinedTextField(password, { password = it }, Modifier.weight(1f), singleLine = true,
                    label = { Text(tx(Res.string.wct_password)) }, visualTransformation = PasswordVisualTransformation())
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(keep, { keep = it })
                Text(tx(Res.string.wct_remember_on_this_pc))
                Spacer(Modifier.weight(1f))
                Button({ open(emptyList(), url, user.trim(), password, keep) }, enabled = !loading && url.isNotBlank()) {
                    Text(tx(Res.string.wct_connect))
                }
            }
        }
        return
    }
    fun parent() { if (path.size > 1) open(path.dropLast(1)) }
    PlatformBackHandler(enabled = path.size > 1) { parent() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(path.joinToString("   /   ") { it.name }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        TextButton({ open(path) }, enabled = !loading) { Text(tx(Res.string.wct_refresh)) }
        TextButton({
            lib.connectDav(null)
            path = emptyList()
            contents = null
            failure = false
        }, enabled = !loading) { Text(tx(Res.string.wct_disconnect)) }
    }
    contents?.let { listing ->
        key(path) {
            RemoteSongs(lib, active, path.last().name, listing.tracks, play, stream,
                if (path.size > 1) tx(Res.string.wct_up_a_folder) else null, ::parent) {
                items(listing.folders) { folder ->
                    TvChoice(folder.name, false, Icons.Outlined.Folder, modifier = Modifier.fillMaxWidth()) {
                        open(path + folder)
                    }
                }
                if (listing.folders.isEmpty() && listing.tracks.isEmpty()) item { Text(tx(Res.string.wct_no_music_in_this_folder)) }
            }
        }
    }
}
