/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.ui

import com.nuvio.app.features.player.AbovePreview
import androidx.compose.material.icons.filled.Lock
import nuvio.composeapp.generated.resources.livetv_group_delete_message
import nuvio.composeapp.generated.resources.livetv_group_delete
import nuvio.composeapp.generated.resources.livetv_group_rename
import nuvio.composeapp.generated.resources.livetv_rename_hint
import nuvio.composeapp.generated.resources.action_delete
import nuvio.composeapp.generated.resources.action_save
import nuvio.composeapp.generated.resources.action_cancel
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import com.nuvio.app.core.ui.onDesktopSecondaryClick
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.parental.ParentalControls
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButton
import androidx.compose.foundation.ScrollState
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Folder
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.draw.clip
import com.nuvio.app.tvRed
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioDesktopVerticalScrollbar
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.model.ChannelGroup
import com.nuvio.app.guideTarget
import kotlin.math.abs
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.livetv_guide_all
import org.jetbrains.compose.resources.stringResource

/**
 * A programme is a clickable child inside two perpendicular scrollables. Choose
 * one axis before either nested scrollable can consume a Windows wheel or drag.
 * Leave clicks, secondary actions and touch gestures with the original controls.
 */
internal fun Modifier.guideMouse(vertical: ScrollableState?, time: ScrollState? = null): Modifier =
    browseMouse(vertical, time)

internal fun Modifier.browseMouse(vertical: ScrollableState?, time: ScrollableState?, pageWheel: Boolean = false): Modifier =
    pointerInput(vertical, time, pageWheel) {
        val wheelStep = 48.dp.toPx()
        val slop = 4.dp.toPx()
        awaitPointerEventScope {
            var down: Offset? = null
            var drag: ScrollableState? = null
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull() ?: continue
                if (change.type != PointerType.Mouse) continue
                when (event.type) {
                    PointerEventType.Scroll -> {
                        if (change.isConsumed || event.keyboardModifiers.isCtrlPressed) continue
                        val delta = change.scrollDelta
                        val sideways = abs(delta.x) > abs(delta.y)
                        // [pageWheel]: a row in a page. The plain wheel is the page's.
                        if (pageWheel && !sideways && !event.keyboardModifiers.isShiftPressed) continue
                        val target = if (time != null && (vertical == null || sideways ||
                            event.keyboardModifiers.isShiftPressed)) time else vertical
                        val distance = if (sideways && target === time) delta.x else delta.y
                        // A row with nowhere to go leaves the wheel to the page around it.
                        if (target != null && distance != 0f && target.dispatchRawDelta(distance * wheelStep) != 0f) {
                            change.consume()
                        }
                    }
                    PointerEventType.Press -> {
                        down = change.position.takeIf { event.buttons.isPrimaryPressed && !change.isConsumed }
                        drag = null
                    }
                    PointerEventType.Move -> {
                        val start = down ?: continue
                        if (!event.buttons.isPrimaryPressed) {
                            down = null
                            drag = null
                            continue
                        }
                        val delta = if (drag == null) change.position - start else change.position - change.previousPosition
                        if (drag == null) {
                            if (maxOf(abs(delta.x), abs(delta.y)) < slop) continue
                            drag = if (abs(delta.x) > abs(delta.y)) time else vertical
                            if (drag == null) { down = null; continue }
                        }
                        drag.dispatchRawDelta(if (drag === time) -delta.x else -delta.y)
                        change.consume()
                    }
                    PointerEventType.Release -> {
                        if (drag != null) change.consume()
                        down = null
                        drag = null
                    }
                }
            }
        }
    }

internal val WindowsGuideGroupsWidth = 182.dp

@Composable
internal fun WindowsGuideGroups(
    sections: List<LiveGroupSection>, selectedId: String?, allowAll: Boolean, counts: Boolean,
    icons: Boolean, time: ScrollState?, stepPx: Int, day: String, rowHeight: Dp,
    rulerHeight: Dp = 42.dp, select: (String) -> Unit,
) {
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.nuvio.colors
    // Right-click a group to tidy the list without leaving the Guide.
    var menuFor by remember { mutableStateOf<LiveGroupSection?>(null) }
    var renaming by remember { mutableStateOf<ChannelGroup?>(null) }
    var deleting by remember { mutableStateOf<ChannelGroup?>(null) }
    var managing by remember { mutableStateOf(false) }
    val pinGate = rememberPinGate()
    fun guarded(group: ChannelGroup, action: () -> Unit) {
        val locked = ParentalControls.isLocked(group.id, group.title, LiveTvPreferences.currentSettings(), LiveTvPreferences.currentUserState().lockedGroups)
        if (locked) pinGate.run(action) else action()
    }
    val selectedIndex = remember(sections, selectedId) { sections.indexOfFirst { it.group.id == selectedId } }
    LaunchedEffect(selectedIndex, selectedId) {
        if (selectedIndex >= 0 && state.layoutInfo.visibleItemsInfo.none { it.index == selectedIndex }) {
            state.scrollToItem(selectedIndex)
        }
    }
    Column(Modifier.fillMaxHeight().width(WindowsGuideGroupsWidth)) {
        Row(Modifier.fillMaxWidth().height(rulerHeight), verticalAlignment = Alignment.CenterVertically) {
            Text(day, Modifier.weight(1f).padding(start = 10.dp), color = colors.textSecondary,
                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (time != null) for (ahead in listOf(false, true)) {
                val available = if (ahead) time.canScrollForward else time.canScrollBackward
                IconButton(modifier = Modifier.size(32.dp), enabled = available,
                    onClick = { scope.launch { time.animateScrollTo(time.value + if (ahead) stepPx else -stepPx) } }) {
                    Icon(if (ahead) Icons.Filled.ChevronRight else Icons.Filled.ChevronLeft,
                        if (ahead) "Later listings" else "Earlier listings",
                        tint = if (available) colors.textPrimary else colors.textMuted.copy(alpha = .45f))
                }
            }
        }
        if (allowAll) {
            Box(Modifier.guideMouse(state).padding(end = 9.dp, bottom = 6.dp)) {
                GroupChoice(ChannelGroup.ALL, stringResource(Res.string.livetv_guide_all), selectedId, rowHeight, icons, select,
                    onActions = { managing = true })
            }
        }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().guideMouse(state).padding(end = 9.dp), state = state,
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(sections, key = { it.group.id }) {
                    val group = it.group
                    GroupChoice(group.id, if (counts && !group.locked) group.title + " · " + group.count else group.title,
                        selectedId, rowHeight, icons, select, onActions = { menuFor = it }, locked = group.locked)
                }
            }
            NuvioDesktopVerticalScrollbar(state, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
    // Over the running preview these need the window above the video, or it hides them.
    menuFor?.let { section -> AbovePreview({ menuFor = null }) {
        val group = section.group
        val own = group.id.startsWith(ChannelGroup.CUSTOM_PREFIX)
        // Locking needs a PIN to be set, and taking a lock off asks for it (as on the TV).
        val lockable = group.id != ChannelGroup.ALL && group.id != ChannelGroup.SEARCH && ParentalControls.enabled()
        val lockSet = ParentalControls.isLockedByChoice(group.id)
        GroupActionsSheet(group, section.channels, manage = GroupManageActions(
            onLock = { LiveTvPreferences.setGroupLocked(group.id, true) }.takeIf { lockable && !lockSet },
            onRemoveLock = { pinGate.run { LiveTvPreferences.setGroupLocked(group.id, false) } }.takeIf { lockable && lockSet },
            onRename = { guarded(group) { renaming = group } }.takeUnless { group.special },
            onHide = { LiveTvPreferences.setGroupHidden(group.id, true); Unit }.takeUnless { group.special },
            onDelete = { guarded(group) { deleting = group } }.takeIf { own },
            onManage = { managing = true },
        ), onDismiss = { menuFor = null })
    } }
    renaming?.let { group -> AbovePreview({ renaming = null }) {
        var name by remember(group.id) { mutableStateOf(group.title) }
        DialogSurface(onDismissRequest = { renaming = null }, title = stringResource(Res.string.livetv_group_rename)) {
            NuvioInputField(value = name, onValueChange = { name = it }, placeholder = stringResource(Res.string.livetv_rename_hint))
            DialogButtons {
                DialogButton(text = stringResource(Res.string.action_cancel), onClick = { renaming = null })
                DialogButton(text = stringResource(Res.string.action_save), style = DialogButtonStyle.Primary, onClick = {
                    LiveTvPreferences.setGroupName(group.id, name.trim().takeIf { it.isNotBlank() && it != group.title })
                    renaming = null
                })
            }
        }
    } }
    deleting?.let { group -> AbovePreview({ deleting = null }) {
        DialogSurface(onDismissRequest = { deleting = null }, title = stringResource(Res.string.livetv_group_delete),
            message = stringResource(Res.string.livetv_group_delete_message, group.title)) {
            DialogButtons {
                DialogButton(text = stringResource(Res.string.action_cancel), onClick = { deleting = null })
                DialogButton(text = stringResource(Res.string.action_delete), style = DialogButtonStyle.Primary, onClick = {
                    LiveTvPreferences.deleteCustomGroup(group.id)
                    deleting = null
                })
            }
        }
    } }
    if (managing) AbovePreview({ managing = false }) {
        Dialog(onDismissRequest = { managing = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            LiveTvManageScreen(onBack = { managing = false }, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun GroupChoice(id: String, label: String, current: String?, height: Dp, showIcon: Boolean, select: (String) -> Unit,
    onActions: () -> Unit, locked: Boolean = false) {
    val colors = MaterialTheme.nuvio.colors
    val active = id == current
    Row(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(14.dp))
        .background(if (active) tvRed.copy(alpha = .16f) else colors.surface)
        .guideTarget(id, first = true)
        .onDesktopSecondaryClick(onActions)
        .onMenuKey(onActions)
        .selectable(active, role = Role.Tab) { select(id) }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val icon = when (id) {
            ChannelGroup.ALL -> Icons.Filled.GridView
            ChannelGroup.RECENT -> Icons.Filled.History
            ChannelGroup.FAVORITES -> Icons.Filled.Star
            else -> Icons.Filled.Folder
        }
        if (locked) Icon(Icons.Filled.Lock, "Locked", Modifier.size(19.dp), tint = colors.textMuted)
        else if (showIcon) Icon(icon, null, Modifier.size(19.dp), tint = if (active) colors.textPrimary else colors.textMuted)
        Text(label, color = if (active) colors.textPrimary else colors.textSecondary,
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
