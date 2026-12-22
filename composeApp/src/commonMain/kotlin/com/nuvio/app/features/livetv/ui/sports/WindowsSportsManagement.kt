/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.parental.ParentalControls
import com.nuvio.app.features.livetv.data.parseObject
import com.nuvio.app.features.livetv.sports.LeagueNetworks
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsFollows
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsRows
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.sports.teamChannelKey
import com.nuvio.app.tvTarget
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.livetv_search_move_down
import nuvio.composeapp.generated.resources.livetv_search_move_up
import nuvio.composeapp.generated.resources.livetv_sports_games
import nuvio.composeapp.generated.resources.livetv_sports_leagues
import nuvio.composeapp.generated.resources.livetv_sports_networks
import nuvio.composeapp.generated.resources.livetv_sports_nothing_followed
import nuvio.composeapp.generated.resources.livetv_sports_teams
import nuvio.composeapp.generated.resources.windows_sports_arrange
import nuvio.composeapp.generated.resources.windows_sports_arrange_hint
import nuvio.composeapp.generated.resources.windows_sports_channel_links
import nuvio.composeapp.generated.resources.windows_sports_channel_links_empty
import nuvio.composeapp.generated.resources.windows_sports_channel_links_missing_channel
import nuvio.composeapp.generated.resources.windows_sports_channel_links_remove
import nuvio.composeapp.generated.resources.windows_sports_league_network_links
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun WindowsArrangeSportsDialog(onDismiss: () -> Unit) {
    val edit = rememberSportsManagementEdit(onDismiss) ?: return
    val follows by SportsRepository.follows.collectAsStateWithLifecycle()
    val keys = remember(follows) { SportsRows.rowKeys(follows).distinct() }
    SportsManagementDialog(
        title = stringResource(Res.string.windows_sports_arrange),
        message = stringResource(Res.string.windows_sports_arrange_hint),
        onDismiss = onDismiss,
    ) { close ->
        if (keys.isEmpty()) {
            Text(stringResource(Res.string.livetv_sports_nothing_followed))
        } else {
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 324.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(keys, key = { _, key -> key }) { index, key ->
                    val name = sportsRowName(key, follows)
                    val up = remember { FocusRequester() }
                    val down = remember { FocusRequester() }
                    var upFocused by remember { mutableStateOf(false) }
                    var downFocused by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        IconButton(
                            onClick = {
                                if (upFocused && index == 1) (if (index < keys.lastIndex) down else close).requestFocus()
                                edit.moveRow(key, -1)
                            },
                            enabled = index > 0,
                            modifier = Modifier.tvTarget("up-$key").focusRequester(up).onFocusChanged { upFocused = it.isFocused },
                        ) {
                            Icon(Icons.Outlined.KeyboardArrowUp, stringResource(Res.string.livetv_search_move_up, name))
                        }
                        IconButton(
                            onClick = {
                                if (downFocused && index == keys.lastIndex - 1) (if (index > 0) up else close).requestFocus()
                                edit.moveRow(key, 1)
                            },
                            enabled = index < keys.lastIndex,
                            modifier = Modifier.tvTarget("down-$key").focusRequester(down).onFocusChanged { downFocused = it.isFocused },
                        ) {
                            Icon(Icons.Outlined.KeyboardArrowDown, stringResource(Res.string.livetv_search_move_down, name))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun WindowsSportsChannelLinksDialog(onDismiss: () -> Unit) {
    val edit = rememberSportsManagementEdit(onDismiss) ?: return
    val settings by SportsRepository.settings.collectAsStateWithLifecycle()
    val follows by SportsRepository.follows.collectAsStateWithLifecycle()
    val games by SportsRepository.known.collectAsStateWithLifecycle()
    val channels by LiveTvRepository.sportsDisplayChannels.collectAsStateWithLifecycle()
    val liveSettings by LiveTvPreferences.settings.collectAsStateWithLifecycle()
    val user by LiveTvPreferences.userState.collectAsStateWithLifecycle()
    val unlocked by ParentalControls.unlocked.collectAsStateWithLifecycle()
    val names = remember(channels, liveSettings, user.lockedGroups, unlocked) {
        channels.asSequence().filterNot { channel ->
            ParentalControls.isLocked(channel.groupId, channel.group, liveSettings, user.lockedGroups) ||
                (ParentalControls.enabled(liveSettings) && liveSettings.lockAdultContent && ParentalControls.isAdult(channel.name))
        }
            .associate { it.key to it.name }
    }
    val links = remember(settings, follows, games) { savedSportsChannelLinks(settings, follows, games) }
    SportsManagementDialog(
        title = stringResource(Res.string.windows_sports_channel_links),
        onDismiss = onDismiss,
    ) { close ->
        if (links.isEmpty()) {
            Text(stringResource(Res.string.windows_sports_channel_links_empty))
        } else {
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 324.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((kind, entries) in links.groupBy { it.kind }) {
                    item(key = kind.name) {
                        Text(stringResource(kind.title), style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.nuvio.colors.textSecondary)
                    }
                    items(entries, key = { it.kind.name + "/" + it.key }) { link ->
                        SportsChannelLinkRow(link, names[link.channelKey], close) { edit.remove(link) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SportsChannelLinkRow(
    link: SavedSportsChannelLink,
    channelName: String?,
    close: FocusRequester,
    remove: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(link.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(channelName ?: stringResource(Res.string.windows_sports_channel_links_missing_channel),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.nuvio.colors.textSecondary,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        IconButton(
            onClick = {
                if (focused) close.requestFocus()
                remove()
            },
            modifier = Modifier.tvTarget(link.key).onFocusChanged { focused = it.isFocused },
        ) {
            Icon(Icons.Outlined.DeleteOutline, stringResource(Res.string.windows_sports_channel_links_remove, link.label))
        }
    }
}

@Composable
private fun SportsManagementDialog(
    title: String,
    onDismiss: () -> Unit,
    message: String? = null,
    content: @Composable ColumnScope.(FocusRequester) -> Unit,
) {
    DialogSurface(onDismissRequest = onDismiss, title = title, message = message) {
        val close = remember { FocusRequester() }
        val focus = LocalFocusManager.current
        LaunchedEffect(close) {
            withFrameNanos { }
            close.requestFocus()
        }
        Column(
            Modifier.fillMaxWidth().onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val direction = when (event.key) {
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    Key.DirectionLeft -> FocusDirection.Left
                    Key.DirectionRight -> FocusDirection.Right
                    else -> return@onKeyEvent false
                }
                focus.moveFocus(direction)
            },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content(close)
            DialogButtons {
                DialogButton(stringResource(Res.string.action_close), onDismiss, Modifier.tvTarget("close-sports-management")
                    .focusRequester(close))
            }
        }
    }
}

@Composable
private fun rememberSportsManagementEdit(onDismiss: () -> Unit): SportsManagementEdit? {
    val prefs = LiveTvPreferences
    val activeProfile by prefs.activeProfile.collectAsStateWithLifecycle()
    val activeGeneration by prefs.activeProfileGenerationFlow.collectAsStateWithLifecycle()
    val edit = remember { SportsManagementEdit(prefs.activeProfile.value, prefs.activeProfileGeneration) }
    val current = edit.profile == activeProfile && edit.generation == activeGeneration
    LaunchedEffect(current) { if (!current) onDismiss() }
    return edit.takeIf { current }
}

private class SportsManagementEdit(val profile: Int, val generation: Long) {
    // Preference transforms run under the store's lock. Abort a stale edit without writing a value.
    private fun requireCurrent() {
        if (LiveTvPreferences.activeProfile.value != profile ||
            LiveTvPreferences.activeProfileGeneration != generation
        ) throw SportsEditSuperseded
    }

    fun moveRow(key: String, direction: Int) {
        try {
            LiveTvPreferences.editSportsMine { raw ->
                requireCurrent()
                reorderSportsFollowRows(raw, key, direction) ?: throw SportsEditSuperseded
            }
        } catch (_: SportsEditSuperseded) {
            // The dialog or row is no longer current.
        }
    }

    fun remove(link: SavedSportsChannelLink) {
        try {
            SportsRepository.updateSettings { settings ->
                requireCurrent()
                removeSavedSportsChannelLink(settings, link) ?: throw SportsEditSuperseded
            }
        } catch (_: SportsEditSuperseded) {
            // A different profile or a newer saved choice now owns this action.
        }
    }
}

private object SportsEditSuperseded : RuntimeException()

private fun sportsRowName(key: String, follows: SportsFollows) = when {
    key.startsWith("t:") -> follows.teams.firstOrNull { "t:" + it.key == key }?.name ?: key.removePrefix("t:")
    key.startsWith("l:") -> SportsCatalog.league(key.removePrefix("l:"))?.name ?: key.removePrefix("l:")
    else -> key.removePrefix("w:")
}

internal fun reorderSportsFollowRows(raw: String?, key: String, direction: Int): String? {
    if (direction != -1 && direction != 1) return null
    val follows = SportsFollows.fromJson(raw)
    val rows = SportsRows.rowKeys(follows).distinct().toMutableList()
    val index = rows.indexOf(key)
    val target = index + direction
    if (index < 0 || target !in rows.indices) return null
    rows.add(target, rows.removeAt(index))

    // Keep positions belonging to rows this build cannot display. Change only the saved order.
    val active = rows.toSet()
    val placed = HashSet<String>()
    val remaining = rows.iterator()
    val order = buildList {
        for (savedKey in follows.order) {
            if (savedKey !in active) add(savedKey)
            else if (placed.add(savedKey)) add(remaining.next())
        }
        while (remaining.hasNext()) add(remaining.next())
    }
    val saved = raw?.let { runCatching { parseObject(it) }.getOrNull() }
    return JsonObject(saved.orEmpty() + ("order" to JsonArray(order.map(::JsonPrimitive)))).toString()
}

internal enum class SportsChannelLinkKind(val title: StringResource) {
    Network(Res.string.livetv_sports_networks),
    Team(Res.string.livetv_sports_teams),
    League(Res.string.livetv_sports_leagues),
    Game(Res.string.livetv_sports_games),
    LeagueNetwork(Res.string.windows_sports_league_network_links),
}

internal data class SavedSportsChannelLink(
    val kind: SportsChannelLinkKind,
    val key: String,
    val savedValue: String,
    val label: String,
) {
    val channelKey: String get() = if (kind == SportsChannelLinkKind.Game) savedValue.substringBeforeLast('|') else savedValue
}

internal fun savedSportsChannelLinks(settings: SportsSettings, follows: SportsFollows, games: List<SportsEvent>): List<SavedSportsChannelLink> {
    val teams = buildMap {
        follows.teams.forEach { put(teamChannelKey(it.leagueId, it.teamId), it.name) }
        for (game in games) {
            for (side in game.sides) {
                val key = teamChannelKey(game.leagueId, side.team.id)
                if (key !in this) put(key, side.team.name)
            }
        }
    }
    val events = games.associate { it.id to it.title }
    val leagueNetworks = LeagueNetworks.all.associate { it.id to it.name }
    fun entries(kind: SportsChannelLinkKind, saved: Map<String, String>, name: (String) -> String) = saved.map { (key, value) ->
        SavedSportsChannelLink(kind, key, value, name(key))
    }.sortedBy { it.label.lowercase() }
    return entries(SportsChannelLinkKind.Network, settings.networkChannels) { it.uppercase() } +
        entries(SportsChannelLinkKind.Team, settings.teamChannels) { teams[it] ?: it.substringAfter('|') } +
        entries(SportsChannelLinkKind.League, settings.leagueChannels) { SportsCatalog.league(it)?.name ?: it } +
        entries(SportsChannelLinkKind.Game, settings.eventChannels) { events[it] ?: it } +
        entries(SportsChannelLinkKind.LeagueNetwork, settings.leagueNetworkChannels) { leagueNetworks[it] ?: it }
}

internal fun removeSavedSportsChannelLink(settings: SportsSettings, link: SavedSportsChannelLink): SportsSettings? {
    fun without(saved: Map<String, String>) = if (saved[link.key] == link.savedValue) saved - link.key else null
    return when (link.kind) {
        SportsChannelLinkKind.Network -> without(settings.networkChannels)?.let { settings.copy(networkChannels = it) }
        SportsChannelLinkKind.Team -> without(settings.teamChannels)?.let { settings.copy(teamChannels = it) }
        SportsChannelLinkKind.League -> without(settings.leagueChannels)?.let { settings.copy(leagueChannels = it) }
        SportsChannelLinkKind.Game -> without(settings.eventChannels)?.let { settings.copy(eventChannels = it) }
        SportsChannelLinkKind.LeagueNetwork -> without(settings.leagueNetworkChannels)?.let { settings.copy(leagueNetworkChannels = it) }
    }
}
