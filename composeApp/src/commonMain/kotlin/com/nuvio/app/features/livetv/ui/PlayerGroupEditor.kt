/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/homelessbrian/NuvioPlusIPTV-Mobile
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.livetv.ui

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.model.*

@Composable
internal fun PlayerGroupEditor(
    settings: LiveTvSettings,
    groups: List<Pair<String, String>>,
    owner: Long,
    onDismiss: () -> Unit,
) {
    var enabled by remember { mutableStateOf(PanelRowLists.shown(settings)) }
    var keep by remember { mutableStateOf(settings.overlayKeepOpen) }
    var last by remember { mutableStateOf(settings.panelRowOpens != "first") }
    var lists by remember { mutableStateOf(PanelRowLists.parse(settings)) }
    val names = groups.toMap()
    val order = lists.filter { it.on && it.id in names }.map { it.id }
    val rank = order.withIndex().associate { it.value to it.index }
    val ids = order + names.keys.filterNot { it in rank }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(tx(Res.string.wct_channel_shortcuts)) },
        confirmButton = {
            TextButton(onClick = {
                if (LiveTvPreferences.activeProfileGeneration == owner) {
                    LiveTvPreferences.updateSettings { current ->
                        PanelRowLists.withLists(PanelRowLists.setShown(current, enabled), lists).copy(
                            panelRowOpens = if (last) "last" else "first",
                            overlayKeepOpen = keep,
                        )
                    }
                }
                onDismiss()
            }) { Text(tx(Res.string.wct_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tx(Res.string.wct_cancel)) } },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item {
                    GroupOption(tx(Res.string.wct_keep_panel_open_after_tuning), keep) { keep = it }
                    GroupOption(tx(Res.string.wct_put_selected_groups_first), enabled) { enabled = it }
                    if (enabled) {
                        GroupOption(tx(Res.string.wct_open_last_shortcut_instead_of_first), last) { last = it }
                        Text(tx(Res.string.wct_all_other_groups_remain_available), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (enabled) items(ids, key = { "group:$it" }) { id ->
                    val index = rank[id] ?: -1
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(index >= 0, onCheckedChange = { on ->
                            lists = lists.filterNot { it.id == id } + PanelRowList(id, on)
                        })
                        Text(names.getValue(id), Modifier.weight(1f))
                        if (index > 0) TextButton(onClick = {
                            val row = lists.first { it.id == id }
                            lists = lists.toMutableList().apply {
                                remove(row)
                                add(indexOfFirst { it.id == order[index - 1] }, row)
                            }
                        }) { Text(tx(Res.string.wct_move_up)) }
                    }
                }
            }
        },
    )
}

@Composable
private fun GroupOption(title: String, checked: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = set)
    }
}
