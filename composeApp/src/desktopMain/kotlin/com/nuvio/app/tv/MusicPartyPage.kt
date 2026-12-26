/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.i18n.tx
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

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.net.Inet4Address

@Composable internal fun MusicPartyPage(lib: MusicLibrary) {
    val party by lib.party.collectAsState()
    val session = party
    if (session == null) {
        var addresses by remember { mutableStateOf<List<Inet4Address>?>(null) }
        var refresh by remember { mutableIntStateOf(0) }
        LaunchedEffect(refresh) {
            addresses = withContext(Dispatchers.IO) { runCatching { musicAddresses() }.getOrDefault(emptyList()) }
        }
        val shelf by lib.shelf.collectAsState()
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text(tx(Res.string.wct_music_party), style = MaterialTheme.typography.headlineSmall) }
            item { Text(tx(Res.string.wct_on_a_trusted_network_let_guests_search_t)) }
            if (shelf.tracks.isEmpty()) item { Text(tx(Res.string.wct_add_music_to_this_library_first)) }
            else if (addresses?.isEmpty() == true) item { Text(tx(Res.string.wct_connect_to_a_private_network_to_start_a)) }
            else items(addresses.orEmpty()) { address ->
                TvChoice(tx(Res.string.wct_start_party_on_x, address.hostAddress), false, Icons.Outlined.Groups) { lib.startParty(address) }
            }
            item { TvChoice(tx(Res.string.wct_refresh_networks), false) { refresh++ } }
        }
    } else ActiveParty(session, lib::endParty)
}

@Composable private fun ActiveParty(session: MusicParty, end: () -> Unit) {
    val room by session.state.collectAsState()
    val code = remember(session) { QRCodeWriter().encode(session.url, BarcodeFormat.QR_CODE, 1, 1) }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Canvas(Modifier.size(176.dp).background(Color.White)) {
                    val unit = kotlin.math.floor(size.minDimension / code.width)
                    val pad = kotlin.math.floor((size.minDimension - unit * code.width) / 2)
                    for (y in 0 until code.height) for (x in 0 until code.width) {
                        if (code[x, y]) drawRect(Color.Black, Offset(pad + unit * x, pad + unit * y), Size(unit, unit))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tx(Res.string.wct_join_on_the_same_network), style = MaterialTheme.typography.titleLarge)
                    Text(session.url)
                    Text(tx(Res.string.wct_two_guests_can_skip_a_track_ending_the_p))
                    TvChoice(tx(Res.string.wct_end_party), false, click = end)
                }
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvChoice(if (room.locked) tx(Res.string.wct_unlock_requests) else tx(Res.string.wct_lock_requests), room.locked) { session.lock(!room.locked) }
                TvChoice(if (room.approval) tx(Res.string.wct_approval_required) else tx(Res.string.wct_auto_approve), room.approval) { session.approval(!room.approval) }
                if (room.requests.any { it.approved } || room.playing != null) {
                    TvChoice(if (room.playing == null) tx(Res.string.wct_play_queue) else tx(Res.string.wct_skip), false) { session.next() }
                }
            }
        }
        item {
            Text(room.playing?.let { tx(Res.string.wct_playing_x, it.title) + "   ·   " + tx(Res.string.wct_skip_votes_x_2, room.votes.size) }
                ?: tx(Res.string.wct_requests_x, room.requests.size), style = MaterialTheme.typography.titleMedium)
        }
        items(room.requests, key = { it.id }) { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(row.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!row.approved) TvChoice(tx(Res.string.wct_approve), false) { session.review(row, true) }
                else Text(tx(Res.string.wct_queued))
                TvChoice(tx(Res.string.wct_remove), false) { session.review(row, false) }
            }
        }
    }
}
