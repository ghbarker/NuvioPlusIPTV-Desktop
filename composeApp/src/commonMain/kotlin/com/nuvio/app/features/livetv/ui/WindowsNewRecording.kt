/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvSettings
import com.nuvio.app.features.livetv.model.LiveUserState
import com.nuvio.app.features.livetv.parental.ParentalControls
import com.nuvio.app.tvTarget
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.livetv_calendar_choose_channel
import nuvio.composeapp.generated.resources.livetv_no_results
import nuvio.composeapp.generated.resources.livetv_search_hint
import nuvio.composeapp.generated.resources.windows_new_recording
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun WindowsNewRecordingButton() {
    val title = stringResource(Res.string.windows_new_recording)
    val profile = LiveTvPreferences.activeProfile.collectAsStateWithLifecycle().value
    val generation = LiveTvPreferences.activeProfileGenerationFlow.collectAsStateWithLifecycle().value
    var selecting by remember(profile, generation) { mutableStateOf(false) }
    var selectedKey by remember(profile, generation) { mutableStateOf<String?>(null) }
    fun close() { selecting = false; selectedKey = null }
    PlatformBackHandler(enabled = selecting || selectedKey != null, onBack = ::close)
    IconButton(onClick = { selecting = true }, modifier = Modifier.tvTarget(title)) {
        Icon(Icons.Filled.Add, title, tint = MaterialTheme.nuvio.colors.textPrimary)
    }
    if (!selecting && selectedKey == null) return

    val list by LiveTvViewState.list.collectAsStateWithLifecycle()
    val user by LiveTvPreferences.userState.collectAsStateWithLifecycle()
    val settings by LiveTvPreferences.settings.collectAsStateWithLifecycle()
    val unlocked by ParentalControls.unlocked.collectAsStateWithLifecycle()
    val channels = remember(list.visible, user, settings, unlocked) {
        // Recheck controls in case the profile's visible list is still rebuilding.
        list.visible.filter { it.allowedInRecordingPicker(user, settings) }
    }
    val selected = channels.firstOrNull { it.key == selectedKey }
    LaunchedEffect(selectedKey, selected) {
        if (selectedKey != null && selected == null) close()
    }
    if (selecting) {
        LaunchedEffect(Unit) { LiveTvRepository.ensureLoaded() }
        RecordingChannelPicker(channels, onDismiss = ::close) { channel ->
            if (LiveTvPreferences.activeProfileGeneration != generation || LiveTvPreferences.activeProfile.value != profile) return@RecordingChannelPicker
            val current = LiveTvViewState.list.value.visible.firstOrNull { it.key == channel.key } ?: return@RecordingChannelPicker
            if (!current.allowedInRecordingPicker(LiveTvPreferences.currentUserState(), LiveTvPreferences.currentSettings())) return@RecordingChannelPicker
            selectedKey = current.key
            selecting = false
        }
    } else if (selected != null) {
        ManualRecordingDialog(channel = selected, scheduleOnly = true, onDismiss = ::close)
    }
}

private fun LiveChannel.allowedInRecordingPicker(user: LiveUserState, settings: LiveTvSettings): Boolean =
    !user.hidesPlaylistOf(this) && key !in user.hiddenChannels && groupId !in user.hiddenGroups &&
        !ParentalControls.isLocked(groupId, group, settings, user.lockedGroups)

@Composable
private fun RecordingChannelPicker(channels: List<LiveChannel>, onDismiss: () -> Unit, onPick: (LiveChannel) -> Unit) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(channels, query) {
        val term = query.trim()
        if (term.isEmpty()) channels else channels.filter { it.name.contains(term, ignoreCase = true) || it.number.toString() == term }
    }
    val cancel = remember { FocusRequester() }
    DialogSurface(onDismissRequest = onDismiss, title = stringResource(Res.string.livetv_calendar_choose_channel)) {
        NuvioInputField(value = query, onValueChange = { query = it }, placeholder = stringResource(Res.string.livetv_search_hint))
        if (filtered.isEmpty()) {
            Text(stringResource(Res.string.livetv_no_results), color = MaterialTheme.nuvio.colors.textMuted)
        } else {
            LazyColumn(Modifier.heightIn(max = 240.dp)) {
                items(filtered, key = LiveChannel::key) { channel ->
                    ListItem(
                        headlineContent = { Text(channel.name) },
                        supportingContent = { Text(channel.group) },
                        modifier = Modifier.clickable { onPick(channel) },
                    )
                }
            }
        }
        DialogButtons {
            DialogButton(stringResource(Res.string.action_cancel), onDismiss, Modifier.focusRequester(cancel))
        }
        LaunchedEffect(Unit) { cancel.requestFocus() }
    }
}
