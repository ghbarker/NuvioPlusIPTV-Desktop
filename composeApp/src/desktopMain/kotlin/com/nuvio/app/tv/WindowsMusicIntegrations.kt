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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nuvio.app.TvChoice
import com.nuvio.app.core.ui.PlatformBackHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class MusicIntegration { Navidrome, WebDav, Radio }

@Composable
internal fun WindowsMusicIntegrations(
    profile: String,
    library: MusicLibrary,
    play: (List<LibraryTrack>, Int) -> Unit,
    stream: StartMusicStream,
) {
    var selected by remember(library) { mutableStateOf<MusicIntegration?>(null) }
    PlatformBackHandler(enabled = selected != null) { selected = null }
    val integration = selected
    if (integration == null) {
        val navidrome by library.server.collectAsState()
        val webDav by library.dav.collectAsState()
        Text(tx(Res.string.wct_integrations), style = MaterialTheme.typography.titleMedium)
        TvChoice(if (navidrome == null) tx(Res.string.wct_connect_navidrome) else tx(Res.string.wct_open_navidrome), selected = false) {
            selected = MusicIntegration.Navidrome
        }
        TvChoice(if (webDav == null) tx(Res.string.wct_connect_webdav) else tx(Res.string.wct_open_webdav), selected = false) {
            selected = MusicIntegration.WebDav
        }
        TvChoice(tx(Res.string.wct_internet_radio), selected = false) { selected = MusicIntegration.Radio }
        LastFmSetup(library)
        library.lastFm?.let { LastFmSettings(it) }
        YouTubeAccountOptions(profile)
        LibraryMessage(library)
        return
    }
    TvChoice(tx(Res.string.wct_back_to_integrations), selected = false) { selected = null }
    LibraryMessage(library)
    Column(
        Modifier.fillMaxWidth().height(360.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (integration) {
            MusicIntegration.Navidrome -> MusicServerPage(library, play, stream)
            MusicIntegration.WebDav -> WebDavBrowser(library, play, stream)
            MusicIntegration.Radio -> MusicRadioPage(library.radio, stream)
        }
    }
}

@Composable
private fun LastFmSetup(library: MusicLibrary) {
    val scope = rememberCoroutineScope()
    var open by remember(library) { mutableStateOf(false) }
    var key by remember(library) { mutableStateOf("") }
    var secret by remember(library) { mutableStateOf("") }
    var message by remember(library) { mutableStateOf<String?>(null) }
    var busy by remember(library) { mutableStateOf(false) }
    TvChoice(if (library.lastFm == null) tx(Res.string.wct_set_up_last_fm) else tx(Res.string.wct_last_fm_api_setup), open) { open = !open }
    message?.let { Text(it) }
    if (!open) return
    Text(tx(Res.string.wct_enter_the_api_key_and_shared_secret_for))
    androidx.compose.material3.OutlinedTextField(key, { key = it.take(32) }, label = { Text(tx(Res.string.wct_api_key)) },
        visualTransformation = PasswordVisualTransformation(), singleLine = true)
    androidx.compose.material3.OutlinedTextField(secret, { secret = it.take(32) }, label = { Text(tx(Res.string.wct_shared_secret)) },
        visualTransformation = PasswordVisualTransformation(), singleLine = true)
    TvChoice(tx(Res.string.wct_save_last_fm_setup), false) {
        if (!busy) {
            busy = true
            scope.launch {
                try {
                    if (library.configureLastFm(key, secret)) {
                        key = ""; secret = ""; open = false
                        message = tx(Res.string.wct_last_fm_setup_saved)
                    } else message = tx(Res.string.wct_enter_a_32_character_hexadecimal_key_and)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { message = tx(Res.string.wct_could_not_save_last_fm_setup) }
                finally { busy = false }
            }
        }
    }
}

@Composable
private fun LastFmSettings(lastFm: MusicLastFm) {
    val account by lastFm.status.collectAsState()
    val scope = rememberCoroutineScope()
    val browser = LocalUriHandler.current
    var token by remember(lastFm) { mutableStateOf<String?>(null) }
    var busy by remember(lastFm) { mutableStateOf(false) }
    var message by remember(lastFm) { mutableStateOf<String?>(null) }
    fun update(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = tx(Res.string.wct_last_fm_could_not_complete_the_request)
            } finally {
                busy = false
            }
        }
    }

    Text("Last.fm", style = MaterialTheme.typography.titleMedium)
    Text(tx(Res.string.wct_scrobbling_sends_track_and_artist_detail))
    val connected = account
    val approval = token
    when {
        connected != null -> {
            Text(tx(Res.string.wct_connected_as_x, connected.user))
            if (!busy) {
                Toggle(tx(Res.string.wct_scrobble_to_last_fm), connected.enabled) { enabled ->
                    update { lastFm.enabled(enabled) }
                }
                TvChoice(tx(Res.string.wct_disconnect_last_fm), selected = false) {
                    update { lastFm.save(null, enabled = false) }
                }
            }
        }
        approval != null -> {
            if (!busy) {
                TvChoice(tx(Res.string.wct_open_last_fm_approval), selected = false) {
                    update { browser.openUri(lastFm.api.approvalUrl(approval).toString()) }
                }
                TvChoice(tx(Res.string.wct_finish_connecting_last_fm), selected = false) {
                    update {
                        val session = lastFm.api.session(approval)
                        if (session != null) {
                            lastFm.save(session, enabled = false)
                            token = null
                        } else {
                            message = tx(Res.string.wct_approve_the_request_in_your_browser_or_s)
                        }
                    }
                }
                TvChoice(tx(Res.string.wct_cancel_last_fm_connection), selected = false) { token = null; message = null }
            }
        }
        !busy -> TvChoice(tx(Res.string.wct_connect_last_fm), selected = false) {
            update {
                val requested = lastFm.api.token()
                if (requested == null) message = tx(Res.string.wct_could_not_request_permission_from_last_f)
                else {
                    token = requested
                    browser.openUri(lastFm.api.approvalUrl(requested).toString())
                }
            }
        }
    }
    if (busy) Text(tx(Res.string.wct_contacting_last_fm))
    message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}
