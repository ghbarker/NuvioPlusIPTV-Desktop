/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import kotlinx.coroutines.launch

@Composable
internal fun WindowsMusicAddonOptions(profile: String) {
    val addons = remember(profile) { WindowsMusicAddons.forProfile(profile) }
    val scope = rememberCoroutineScope()
    var enabled by remember(profile) { mutableStateOf(addons.enabled()) }
    var sources by remember(profile) { mutableStateOf(addons.list()) }
    var address by remember(profile) { mutableStateOf("") }
    var message by remember(profile) { mutableStateOf("") }
    var busy by remember(profile) { mutableStateOf(false) }
    Text(tx(Res.string.wct_music_add_ons), style = MaterialTheme.typography.titleMedium)
    Toggle(tx(Res.string.wct_prefer_matching_add_on_recordings), enabled) { addons.setEnabled(it); enabled = it }
    Text(tx(Res.string.wct_when_enabled_matching_title_and_artist_s),
        style = MaterialTheme.typography.bodySmall)
    sources.forEachIndexed { index, source ->
        var qualityMenu by remember(source.base) { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(source.name, Modifier.weight(1f))
            Switch(source.enabled, { value ->
                sources = sources.toMutableList().apply { this[index] = source.copy(enabled = value) }
                addons.save(sources)
            })
            TextButton({ sources = sources.filterIndexed { i, _ -> i != index }; addons.save(sources) }) { Text(tx(Res.string.wct_remove)) }
        }
        if (source.qualities.isNotEmpty()) {
            Box {
                TextButton({ qualityMenu = true }) {
                    Text(tx(Res.string.wct_quality) + " " + (source.qualities.firstOrNull { it.value == source.quality }?.label
                        ?: source.qualities.first().label))
                }
                DropdownMenu(qualityMenu, { qualityMenu = false }) {
                    source.qualities.forEach { quality ->
                        DropdownMenuItem(text = { Text(quality.label) }, onClick = {
                            sources = sources.toMutableList().apply { this[index] = source.copy(quality = quality.value) }
                            addons.save(sources)
                            qualityMenu = false
                        })
                    }
                }
            }
        }
        if (source.qualities.isEmpty()) {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        val refreshed = addons.inspect(source.base, WindowsPlaybackVpn.current())
                        if (refreshed == null) message = tx(Res.string.wct_could_not_refresh_add_on_options)
                        else {
                            sources = sources.map { if (it.base == source.base) refreshed.copy(enabled = it.enabled) else it }
                            addons.save(sources)
                            message = tx(Res.string.wct_add_on_options_refreshed)
                        }
                    } finally { busy = false }
                }
            }) { Text(tx(Res.string.wct_refresh_options)) }
        }
    }
    OutlinedTextField(address, { address = it.take(1500) }, Modifier.fillMaxWidth(),
        label = { Text(tx(Res.string.wct_music_add_on_url)) }, singleLine = true)
    OutlinedButton({
        busy = true
        scope.launch {
            try {
                val source = addons.inspect(address, WindowsPlaybackVpn.current())
                if (source == null) message = tx(Res.string.wct_could_not_verify_this_music_add_on)
                else if (sources.any { it.base == source.base }) message = tx(Res.string.wct_this_add_on_is_already_listed)
                else {
                    sources = sources + source
                    addons.save(sources)
                    address = ""
                    message = tx(Res.string.wct_add_on_added)
                }
            } finally { busy = false }
        }
    }, enabled = !busy && address.isNotBlank() && sources.size < 12) { Text(if (busy) tx(Res.string.wct_checking) else tx(Res.string.wct_add_music_add_on)) }
    if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
}
