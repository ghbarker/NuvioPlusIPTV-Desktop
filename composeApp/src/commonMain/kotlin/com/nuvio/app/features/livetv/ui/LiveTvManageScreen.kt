package com.nuvio.app.features.livetv.ui

import androidx.compose.foundation.layout.fillMaxHeight
import com.nuvio.app.core.ui.NuvioDesktopVerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.isWindows
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.Menu
import com.nuvio.app.core.ui.MenuItem
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.model.ChannelGroup
import com.nuvio.app.features.livetv.model.ChannelSort
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvSettings
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.action_save
import nuvio.composeapp.generated.resources.livetv_action_rename
import nuvio.composeapp.generated.resources.livetv_manage
import nuvio.composeapp.generated.resources.livetv_manage_channels
import nuvio.composeapp.generated.resources.livetv_manage_groups
import nuvio.composeapp.generated.resources.livetv_manage_hide_all_groups
import nuvio.composeapp.generated.resources.livetv_manage_hide_all_in_group
import nuvio.composeapp.generated.resources.livetv_manage_hint
import nuvio.composeapp.generated.resources.livetv_manage_move_options
import nuvio.composeapp.generated.resources.livetv_manage_move_to_bottom
import nuvio.composeapp.generated.resources.livetv_manage_move_to_top
import nuvio.composeapp.generated.resources.livetv_manage_reset_order
import nuvio.composeapp.generated.resources.livetv_manage_show_all
import nuvio.composeapp.generated.resources.livetv_manage_show_all_in_group
import nuvio.composeapp.generated.resources.livetv_manage_sort_channel_number
import nuvio.composeapp.generated.resources.livetv_manage_sort_channels
import nuvio.composeapp.generated.resources.livetv_manage_sort_favorites
import nuvio.composeapp.generated.resources.livetv_manage_sort_name
import nuvio.composeapp.generated.resources.livetv_manage_sort_playlist
import nuvio.composeapp.generated.resources.livetv_manage_sort_saved_favorites
import nuvio.composeapp.generated.resources.livetv_manage_your_group
import nuvio.composeapp.generated.resources.livetv_rename_hint
import nuvio.composeapp.generated.resources.livetv_ui_channels_n
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import nuvio.composeapp.generated.resources.home_rows_pick_favorites
import nuvio.composeapp.generated.resources.home_rows_pick_recent
import com.nuvio.app.features.livetv.parental.ParentalControls
import nuvio.composeapp.generated.resources.livetv_parental_pin

/**
 * Manage: groups (drag to reorder, rename, show or hide) and channels (pick a group; drag to
 * reorder, the eye shows or hides each one). Saved under the TV app's keys (group_order,
 * group_names, hidden_groups, channel_order, hidden_channels, favorites, custom_groups), so
 * the arrangement is the same on a TV restored from the same backup.
 */
@Composable
fun LiveTvManageScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    startWithChannels: Boolean = false,
) {
    // This page lists everything, locked groups too, so it asks for the PIN on each visit.
    var allowed by remember { mutableStateOf(false) }
    if (!allowed && ParentalControls.enabled()) {
        ParentalPinDialog(
            title = stringResource(Res.string.livetv_parental_pin),
            onDismiss = { if (!allowed) onBack() },
            onPin = { pin -> ParentalControls.checkPin(pin).also { if (it) allowed = true } },
        )
        return
    }
    val tokens = MaterialTheme.nuvio
    var tab by rememberSaveable { mutableStateOf(if (startWithChannels) "channels" else "groups") }
    var menu by remember { mutableStateOf(false) }
    // The group open on the Channels tab (null = the first one).
    var channelGroupId by rememberSaveable { mutableStateOf<String?>(null) }
    val channels by LiveTvRepository.displayChannels.collectAsStateWithLifecycle()
    val user by LiveTvPreferences.userState.collectAsStateWithLifecycle()
    val settings by LiveTvPreferences.settings.collectAsStateWithLifecycle()
    val playlists by LiveTvPreferences.playlists.collectAsStateWithLifecycle()
    // Everything, hidden and locked included: that's what's being managed.
    val favoritesTitle = stringResource(Res.string.home_rows_pick_favorites)
    val recentTitle = stringResource(Res.string.home_rows_pick_recent)
    val all = remember(channels, user, settings, playlists, favoritesTitle, recentTitle) {
        LiveTvViewState.build(
            channels,
            user.copy(hiddenChannels = emptySet(), hiddenGroups = emptySet()),
            settings.copy(parentalPin = "", showFavoritesGroup = true, showRecentGroup = false),
            playlists.any { it.liveEnabled },
            favoritesTitle = favoritesTitle,
            recentTitle = recentTitle,
        )
    }
    Column(modifier = modifier.fillMaxSize().background(tokens.colors.background).statusBarsPadding().liveTvSideInsets()) {
        NuvioScreenHeader(
            title = stringResource(Res.string.livetv_manage),
            topPadding = MaterialTheme.nuvio.spacing.screenTop,
            onBack = onBack,
            modifier = Modifier.padding(horizontal = NuvioTokens.Space.s8),
            actions = {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.Edit, contentDescription = null, tint = tokens.colors.textPrimary) }
                Menu(expanded = menu, onDismissRequest = { menu = false }) {
                    MenuItem(text = stringResource(Res.string.livetv_manage_reset_order), onClick = {
                        menu = false
                        if (tab == "groups") LiveTvPreferences.resetGroupEdits() else LiveTvPreferences.resetChannelOrder()
                    })
                    MenuItem(text = stringResource(Res.string.livetv_manage_show_all), onClick = {
                        menu = false
                        if (tab == "groups") LiveTvPreferences.clearHiddenGroups() else LiveTvPreferences.clearHiddenChannels()
                    })
                    // Bulk choices, so keeping only a few groups (or channels) doesn't take a tap each.
                    if (tab == "groups") {
                        MenuItem(text = stringResource(Res.string.livetv_manage_hide_all_groups), onClick = {
                            menu = false
                            LiveTvPreferences.updateHiddenGroups(emptySet(), all.sections.map { it.group }.filter { !it.special }.mapTo(HashSet()) { it.id })
                        })
                    } else {
                        val open = manageChannelsSection(all, channelGroupId)
                        val keys = open?.channels.orEmpty().mapTo(HashSet()) { it.key }
                        if (keys.isNotEmpty()) {
                            MenuItem(text = stringResource(Res.string.livetv_manage_hide_all_in_group), onClick = {
                                menu = false
                                LiveTvPreferences.updateHiddenChannels(emptySet(), keys)
                            })
                            MenuItem(text = stringResource(Res.string.livetv_manage_show_all_in_group), onClick = {
                                menu = false
                                LiveTvPreferences.updateHiddenChannels(keys, emptySet())
                            })
                        }
                    }
                }
            },
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = NuvioTokens.Space.s16, vertical = NuvioTokens.Space.s6),
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        ) {
            Chip(stringResource(Res.string.livetv_manage_groups), selected = tab == "groups", onClick = { tab = "groups" })
            Chip(stringResource(Res.string.livetv_manage_channels), selected = tab == "channels", onClick = { tab = "channels" })
        }
        Text(stringResource(Res.string.livetv_manage_hint), style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted, modifier = Modifier.padding(horizontal = NuvioTokens.Space.s16, vertical = NuvioTokens.Space.s4))
        if (tab == "groups") ManageGroups(all.sections.map { it.group }.filter { !it.special }, user.hiddenGroups)
        else ManageChannels(all, user.hiddenChannels, channelGroupId, settings) { channelGroupId = it }
    }
}

/** The group open on the Channels tab: the one picked, else the first one (Recently watched left out). */
private fun manageChannelsSection(all: LiveTvListState, groupId: String?) =
    all.sections.firstOrNull { it.group.id == groupId } ?: all.sections.firstOrNull { it.group.id != ChannelGroup.RECENT }

// ------------------------------------------------------------------ groups

@Composable
private fun ManageGroups(groups: List<ChannelGroup>, hidden: Set<String>) {
    val tokens = MaterialTheme.nuvio
    val haptics = LocalHapticFeedback.current
    // The list being dragged: a copy that follows the finger, saved when the drag ends.
    var order by remember(groups) { mutableStateOf(groups) }
    val listState = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(lazyListState = listState) { from, to ->
        val cur = order.toMutableList()
        val i = cur.indexOfFirst { it.id == from.key }
        val j = cur.indexOfFirst { it.id == to.key }
        if (i >= 0 && j >= 0) { cur.add(j, cur.removeAt(i)); order = cur; haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    }
    fun moveGroup(groupId: String, toTop: Boolean) {
        order = order.movedToEdge(toTop) { it.id == groupId }
        LiveTvPreferences.setGroupOrder(order.map { it.id })
    }
    var renaming by remember { mutableStateOf<ChannelGroup?>(null) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = NuvioTokens.Space.s16, end = NuvioTokens.Space.s16, bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s16)),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4),
        ) {
            itemsIndexed(order, key = { _, group -> group.id }) { index, g ->
                ReorderableItem(reorder, key = g.id) {
                    val isHidden = g.id in hidden
                    ManageRow(
                        title = g.title,
                        subtitle = listOfNotNull(if (g.id.startsWith(ChannelGroup.CUSTOM_PREFIX)) stringResource(Res.string.livetv_manage_your_group) else null, pluralStringResource(Res.plurals.livetv_ui_channels_n, g.count, g.count)).joinToString(" · "),
                        hidden = isHidden,
                        onToggle = { LiveTvPreferences.setGroupHidden(g.id, !isHidden) },
                        onClick = { renaming = g },
                        moveToTop = if (isWindows && index > 0) ({ moveGroup(g.id, toTop = true) }) else null,
                        moveToBottom = if (isWindows && index < order.lastIndex) ({ moveGroup(g.id, toTop = false) }) else null,
                        handle = Modifier.draggableHandle(
                            onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                            onDragStopped = { LiveTvPreferences.setGroupOrder(order.map { it.id }) },
                        ),
                    )
                }
            }
        }
        NuvioDesktopVerticalScrollbar(listState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
    renaming?.let { g ->
        var name by remember(g.id) { mutableStateOf(g.title) }
        fun save() {
            LiveTvPreferences.setGroupName(g.id, name.trim().takeIf { it.isNotBlank() && it != g.title })
            renaming = null
        }
        DialogSurface(onDismissRequest = { renaming = null }, title = stringResource(Res.string.livetv_action_rename)) {
            NuvioInputField(value = name, onValueChange = { name = it }, placeholder = stringResource(Res.string.livetv_rename_hint),
                modifier = Modifier.dialogField { save() })
            DialogButtons {
                DialogButton(text = stringResource(Res.string.action_cancel), onClick = { renaming = null })
                DialogButton(text = stringResource(Res.string.action_save), style = DialogButtonStyle.Primary, onClick = ::save)
            }
        }
    }
}

// ------------------------------------------------------------------ channels

@Composable
private fun ManageChannels(
    all: LiveTvListState,
    hidden: Set<String>,
    groupId: String?,
    settings: LiveTvSettings,
    onGroup: (String) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val haptics = LocalHapticFeedback.current
    val groups = all.sections.map { it.group }.filter { it.id != ChannelGroup.RECENT }
    val selected = manageChannelsSection(all, groupId)
    val selectedId = selected?.group?.id
    val isFavorites = selectedId == ChannelGroup.FAVORITES
    val canSort = selectedId != null && !selectedId.startsWith(ChannelGroup.CUSTOM_PREFIX)
    val sort = if (isFavorites) settings.favoritesSort else settings.channelSort
    val canReorder = !isWindows || !canSort || sort == ChannelSort.PLAYLIST
    val source: List<LiveChannel> = selected?.channels.orEmpty()
    var order by remember(source) { mutableStateOf(source) }
    val listState = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(lazyListState = listState) { from, to ->
        val cur = order.toMutableList()
        val i = cur.indexOfFirst { it.key == from.key }
        val j = cur.indexOfFirst { it.key == to.key }
        if (i >= 0 && j >= 0) { cur.add(j, cur.removeAt(i)); order = cur; haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    }
    fun saveOrder() {
        val g = selected?.group ?: return
        val keys = order.map { it.key }
        // Arranging Favorites / your own group while Name or Number sort is on keeps your order there.
        if ((g.id == ChannelGroup.FAVORITES || g.id.startsWith(ChannelGroup.CUSTOM_PREFIX)) &&
            LiveTvPreferences.settings.value.channelSort != ChannelSort.PLAYLIST
        ) LiveTvPreferences.markOwnOrder(g.id)
        when {
            g.id == ChannelGroup.FAVORITES -> LiveTvPreferences.setFavoritesOrder(keys)
            g.id.startsWith(ChannelGroup.CUSTOM_PREFIX) -> LiveTvPreferences.setCustomGroupOrder(g.id, keys)
            else -> LiveTvPreferences.setChannelOrder(g.id, keys)
        }
    }
    fun moveChannel(key: String, toTop: Boolean) {
        order = order.movedToEdge(toTop) { it.key == key }
        saveOrder()
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().wheelRow().padding(horizontal = NuvioTokens.Space.s16, vertical = NuvioTokens.Space.s4),
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
        ) {
            groups.forEach { g -> Chip(g.title, selected = selected?.group?.id == g.id, onClick = { onGroup(g.id) }) }
        }
        if (isWindows && canSort) {
            ChannelOrderPicker(sort, isFavorites) { choice ->
                LiveTvPreferences.updateSettings {
                    if (isFavorites) it.copy(favoritesSort = choice) else it.copy(channelSort = choice)
                }
            }
        }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = NuvioTokens.Space.s16, end = NuvioTokens.Space.s16, bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s16)),
                verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4),
            ) {
                itemsIndexed(order, key = { _, channel -> channel.key }) { index, c ->
                    ReorderableItem(reorder, key = c.key) {
                        val isHidden = c.key in hidden
                        ManageRow(
                            title = c.name,
                            subtitle = c.group + "  ·  " + c.sourceName,
                            hidden = isHidden,
                            leading = { ChannelLogo(c, size = 36.dp, show = true) },
                            onToggle = { LiveTvPreferences.setChannelHidden(c.key, !isHidden) },
                            onClick = {},
                            reorderEnabled = canReorder,
                            moveToTop = if (isWindows && canReorder && index > 0) ({ moveChannel(c.key, toTop = true) }) else null,
                            moveToBottom = if (isWindows && canReorder && index < order.lastIndex) ({ moveChannel(c.key, toTop = false) }) else null,
                            handle = Modifier.draggableHandle(
                                onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                                onDragStopped = { saveOrder() },
                            ),
                        )
                    }
                }
            }
            NuvioDesktopVerticalScrollbar(listState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun ChannelOrderPicker(sort: ChannelSort, isFavorites: Boolean, onSelect: (ChannelSort) -> Unit) {
    var open by remember(isFavorites) { mutableStateOf(false) }
    val title = stringResource(if (isFavorites) Res.string.livetv_manage_sort_favorites else Res.string.livetv_manage_sort_channels)
    val labels = mapOf(
        ChannelSort.PLAYLIST to stringResource(
            if (isFavorites) Res.string.livetv_manage_sort_saved_favorites else Res.string.livetv_manage_sort_playlist,
        ),
        ChannelSort.NAME to stringResource(Res.string.livetv_manage_sort_name),
        ChannelSort.NUMBER to stringResource(Res.string.livetv_manage_sort_channel_number),
    )
    Box(Modifier.padding(horizontal = NuvioTokens.Space.s16, vertical = NuvioTokens.Space.s4)) {
        Chip(label = "$title · ${labels.getValue(sort)}", selected = open, onClick = { open = true })
        Menu(expanded = open, onDismissRequest = { open = false }) {
            labels.forEach { (choice, label) ->
                MenuItem(text = label, selected = sort == choice, onClick = {
                    open = false
                    onSelect(choice)
                })
            }
        }
    }
}

@Composable
private fun ManageRow(
    title: String,
    subtitle: String,
    hidden: Boolean,
    onToggle: () -> Unit,
    onClick: () -> Unit,
    handle: Modifier,
    reorderEnabled: Boolean = true,
    moveToTop: (() -> Unit)? = null,
    moveToBottom: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier.fillMaxWidth().clip(tokens.shapes.card).background(tokens.colors.surface).clickable(onClick = onClick)
            .padding(start = NuvioTokens.Space.s12, end = NuvioTokens.Space.s4, top = NuvioTokens.Space.s6, bottom = NuvioTokens.Space.s6),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s10),
    ) {
        leading?.invoke()
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (hidden) tokens.colors.textMuted else tokens.colors.textPrimary, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onToggle) {
            Icon(if (hidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = null, tint = if (hidden) tokens.colors.textMuted else tokens.colors.accent)
        }
        if (reorderEnabled) {
            Icon(Icons.Filled.DragHandle, contentDescription = null, tint = tokens.colors.textMuted, modifier = handle.padding(NuvioTokens.Space.s8))
        }
        if (isWindows && reorderEnabled) {
            ManageMoveMenu(moveToTop, moveToBottom)
        }
    }
}

@Composable
private fun ManageMoveMenu(moveToTop: (() -> Unit)?, moveToBottom: (() -> Unit)?) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, enabled = moveToTop != null || moveToBottom != null) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(Res.string.livetv_manage_move_options))
        }
        Menu(expanded = open, onDismissRequest = { open = false }) {
            MenuItem(
                text = stringResource(Res.string.livetv_manage_move_to_top),
                enabled = moveToTop != null,
                onClick = { open = false; moveToTop?.invoke() },
            )
            MenuItem(
                text = stringResource(Res.string.livetv_manage_move_to_bottom),
                enabled = moveToBottom != null,
                onClick = { open = false; moveToBottom?.invoke() },
            )
        }
    }
}

private fun <T> List<T>.movedToEdge(toTop: Boolean, matches: (T) -> Boolean): List<T> {
    val index = indexOfFirst(matches)
    val target = if (toTop) 0 else lastIndex
    if (index < 0 || index == target) return this
    return toMutableList().apply { add(target, removeAt(index)) }
}
