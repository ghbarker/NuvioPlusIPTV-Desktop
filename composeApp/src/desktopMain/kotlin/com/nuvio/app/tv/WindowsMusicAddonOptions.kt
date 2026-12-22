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
    Text("Music add-ons", style = MaterialTheme.typography.titleMedium)
    Toggle("Prefer matching add-on recordings", enabled) { addons.setEnabled(it); enabled = it }
    Text("When enabled, matching title and artist searches are tried briefly before the normal source.",
        style = MaterialTheme.typography.bodySmall)
    sources.forEachIndexed { index, source ->
        var qualityMenu by remember(source.base) { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(source.name, Modifier.weight(1f))
            Switch(source.enabled, { value ->
                sources = sources.toMutableList().apply { this[index] = source.copy(enabled = value) }
                addons.save(sources)
            })
            TextButton({ sources = sources.filterIndexed { i, _ -> i != index }; addons.save(sources) }) { Text("Remove") }
        }
        if (source.qualities.isNotEmpty()) {
            Box {
                TextButton({ qualityMenu = true }) {
                    Text("Quality · " + (source.qualities.firstOrNull { it.value == source.quality }?.label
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
                        if (refreshed == null) message = "Could not refresh add-on options."
                        else {
                            sources = sources.map { if (it.base == source.base) refreshed.copy(enabled = it.enabled) else it }
                            addons.save(sources)
                            message = "Add-on options refreshed."
                        }
                    } finally { busy = false }
                }
            }) { Text("Refresh options") }
        }
    }
    OutlinedTextField(address, { address = it.take(1500) }, Modifier.fillMaxWidth(),
        label = { Text("Music add-on URL") }, singleLine = true)
    OutlinedButton({
        busy = true
        scope.launch {
            try {
                val source = addons.inspect(address, WindowsPlaybackVpn.current())
                if (source == null) message = "Could not verify this music add-on."
                else if (sources.any { it.base == source.base }) message = "This add-on is already listed."
                else {
                    sources = sources + source
                    addons.save(sources)
                    address = ""
                    message = "Add-on added."
                }
            } finally { busy = false }
        }
    }, enabled = !busy && address.isNotBlank() && sources.size < 12) { Text(if (busy) "Checking…" else "Add music add-on") }
    if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
}
