/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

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
import androidx.compose.ui.unit.dp
import com.nuvio.app.TvChoice
import com.nuvio.app.core.ui.PlatformBackHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class MusicIntegration { Navidrome, WebDav }

@Composable
internal fun WindowsMusicIntegrations(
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
        Text("Integrations", style = MaterialTheme.typography.titleMedium)
        TvChoice(if (navidrome == null) "Connect Navidrome" else "Open Navidrome", selected = false) {
            selected = MusicIntegration.Navidrome
        }
        TvChoice(if (webDav == null) "Connect WebDAV" else "Open WebDAV", selected = false) {
            selected = MusicIntegration.WebDav
        }
        library.lastFm?.let { LastFmSettings(it) }
        LibraryMessage(library)
        return
    }
    TvChoice("Back to integrations", selected = false) { selected = null }
    LibraryMessage(library)
    Column(
        Modifier.fillMaxWidth().height(360.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (integration) {
            MusicIntegration.Navidrome -> MusicServerPage(library, play, stream)
            MusicIntegration.WebDav -> WebDavBrowser(library, play, stream)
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
                message = "Last.fm could not complete the request."
            } finally {
                busy = false
            }
        }
    }

    Text("Last.fm", style = MaterialTheme.typography.titleMedium)
    Text("Scrobbling sends track and artist details for eligible plays from this profile to Last.fm.")
    val connected = account
    val approval = token
    when {
        connected != null -> {
            Text("Connected as ${connected.user}")
            if (!busy) {
                Toggle("Scrobble to Last.fm", connected.enabled) { enabled ->
                    update { lastFm.enabled(enabled) }
                }
                TvChoice("Disconnect Last.fm", selected = false) {
                    update { lastFm.save(null, enabled = false) }
                }
            }
        }
        approval != null -> {
            if (!busy) {
                TvChoice("Open Last.fm approval", selected = false) {
                    update { browser.openUri(lastFm.api.approvalUrl(approval).toString()) }
                }
                TvChoice("Finish connecting Last.fm", selected = false) {
                    update {
                        val session = lastFm.api.session(approval)
                        if (session != null) {
                            lastFm.save(session, enabled = false)
                            token = null
                        } else {
                            message = "Approve the request in your browser, or start a new connection if it expired."
                        }
                    }
                }
                TvChoice("Cancel Last.fm connection", selected = false) { token = null; message = null }
            }
        }
        !busy -> TvChoice("Connect Last.fm", selected = false) {
            update {
                val requested = lastFm.api.token()
                if (requested == null) message = "Could not request permission from Last.fm."
                else {
                    token = requested
                    browser.openUri(lastFm.api.approvalUrl(requested).toString())
                }
            }
        }
    }
    if (busy) Text("Contacting Last.fm…")
    message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}
