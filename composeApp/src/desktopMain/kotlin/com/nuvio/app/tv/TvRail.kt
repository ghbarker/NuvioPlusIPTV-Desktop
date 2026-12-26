/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.core.i18n.shown
import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.i18n.tx
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.foundation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.*
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.sports.SportsRepository

// The AWT keyboard bridge runs before Compose. Route arrows to the same
// focus owner as clicks while the TV layout is mounted.
internal object TvKeyboard {
    @Volatile private var owner: TvSurface? = null
    val active: Boolean get() = owner != null

    // A mouse click may leave Compose with no focused child. Accept unhandled
    // shortcuts from the window too, without sending a second navigation event.
    fun unhandled(event: KeyEvent): Boolean = owner?.shortcut?.invoke(event) == true

    @Composable
    fun Bind(surface: TvSurface) {
        DisposableEffect(surface) {
            owner = surface
            onDispose { if (owner === surface) owner = null }
        }
    }
}

private val shortcutKeys = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)

private class Destination(val icon: ImageVector, val label: String, val selected: Boolean = false, val action: () -> Unit)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TvRail(
    surface: TvSurface, tab: AppScreenTab?, guide: Boolean, navigate: (AppScreenTab) -> Unit,
    openGuide: () -> Unit, quick: () -> Unit,
    music: (() -> Unit)?, videos: (() -> Unit)?, pause: (() -> Unit)?, paused: Boolean, stop: (() -> Unit)?,
    mediaMusic: Boolean? = null, leaveMedia: () -> Unit = {}, searchMedia: (() -> Unit)? = null
) {
    TvKeyboard.Bind(surface)
    val live by LiveTvPreferences.settings.collectAsState()
    val sports by SportsRepository.settings.collectAsState()
    val manager = LocalFocusManager.current
    val start = remember { FocusRequester() }
    val scroll = rememberScrollState()
    // Mouse expansion is temporary. Only a deliberate menu action should move focus.
    DisposableEffect(surface) { onDispose { surface.railHovered = false; surface.shortcut = { false } } }
    val expanded = surface.expanded
    val reveal = animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "sidebar reveal",
    )
    fun dismiss() {
        surface.railHovered = false
        if (!surface.menu) return
        surface.menu = false
        val back = surface.previous
        surface.previous = null
        if (back == null || !runCatching { back.requestFocus() }.getOrDefault(false)) {
            manager.moveFocus(FocusDirection.Right)
        }
    }
    com.nuvio.app.core.ui.PlatformBackHandler(enabled = expanded) { dismiss() }
    val active = LocalTvPage.current.takeIf { mediaMusic == null }
    var dividerAt = -1
    val items = buildList {
        fun page(icon: ImageVector, label: String, target: AppScreenTab) {
            add(Destination(icon, label, mediaMusic == null && tab == target) { navigate(target) })
        }
        with(Icons.Outlined) {
            val menu = TvMenu(live, sports.showInSidebar, music != null, videos != null,
                com.nuvio.app.core.build.AppFeaturePolicy.downloadsEnabled, surface.discoverPlace)
            for (entry in menu.pages) {
                if (!menu.visible(entry) && !(guide && entry == TvPage.Guide)) continue
                if (live.sideMenuLine && dividerAt < 0 && entry.liveFamily) dividerAt = size
                val label = entry.title
                when (entry) {
                    TvPage.Home -> page(Home, label, AppScreenTab.Home)
                    TvPage.Search -> add(Destination(Search, label,
                        mediaMusic == null && tab == AppScreenTab.Search && !surface.exploring) {
                        surface.exploring = false
                        navigate(AppScreenTab.Search)
                    })
                    TvPage.Library -> page(VideoLibrary, label, AppScreenTab.Library)
                    TvPage.Calendar -> add(Destination(DateRange, label, active == TvBrowsePage.Calendar, surface.calendar))
                    TvPage.Guide -> add(Destination(LiveTv, label,
                        guide && mediaMusic == null, openGuide))
                    TvPage.Sports -> add(Destination(SportsSoccer, label,
                        mediaMusic == null && (tab == AppScreenTab.Sports || active == TvBrowsePage.Sports)) {
                        navigate(AppScreenTab.Sports)
                    })
                    TvPage.Demand -> add(Destination(Movie, label, active == TvBrowsePage.OnDemand, surface.onDemand))
                    TvPage.Recordings -> add(Destination(FiberManualRecord, label, active == TvBrowsePage.Recordings, surface.recordings))
                    TvPage.Downloads -> add(Destination(Download, label, active == TvBrowsePage.Downloads, surface.downloads))
                    TvPage.Videos -> if (videos != null) add(Destination(SmartDisplay, label, mediaMusic == false, videos))
                    TvPage.Music -> if (music != null) add(Destination(MusicNote, label, mediaMusic == true, music))
                    TvPage.Discover -> add(Destination(Explore, label,
                        mediaMusic == null && tab == AppScreenTab.Search && surface.exploring) {
                        surface.exploring = true
                        navigate(AppScreenTab.Search)
                    })
                }
            }
            // The Live TV page: the channel lists, group options and Manage, which the guide doesn't have.
            if (menu.visible(TvPage.Guide)) add(Destination(Tv, "Channel lists",
                mediaMusic == null && tab == AppScreenTab.LiveTv) { navigate(AppScreenTab.LiveTv) })
            if (live.showInSidebar) {
                add(Destination(GridView, "Multiview", action = surface.multiview))
                if (tab != AppScreenTab.Sports) add(Destination(ViewList, "Quick channels", action = quick))
            }
            if (pause != null) add(Destination(if (paused) PlayArrow else Pause, if (paused) "Resume" else "Pause", action = pause))
            if (stop != null) add(Destination(Stop, "Stop playback", action = stop))
            add(Destination(Person, "Switch profile", action = surface.profile))
            page(Settings, "Settings", AppScreenTab.Settings)
        }
    }
    fun choose(item: Destination) {
        surface.railHovered = false
        surface.menu = false
        surface.previous = null
        manager.clearFocus()
        if (mediaMusic != null && item.action !== music && item.action !== videos) leaveMedia()
        item.action()
    }
    val pageCount = items.takeWhile { item -> TvPage.entries.any { it.title == item.label } }.size
    SideEffect {
        surface.shortcut = { event ->
            val index = shortcutKeys.indexOf(event.key)
            when {
                event.type != KeyEventType.KeyDown || event.isMetaPressed || event.isShiftPressed -> false
                event.key == Key.F6 && !event.isCtrlPressed && !event.isAltPressed -> {
                    if (surface.menu) dismiss() else surface.menu = true
                    true
                }
                event.isCtrlPressed && !event.isAltPressed && event.key == Key.F && searchMedia != null -> {
                    dismiss()
                    searchMedia()
                    true
                }
                event.isCtrlPressed && !event.isAltPressed && event.key == Key.Comma -> {
                    choose(items.last())
                    true
                }
                guide && mediaMusic == null && event.isCtrlPressed && !event.isAltPressed && !surface.menu ->
                    surface.guideShortcut?.invoke(event.key) == true
                event.isAltPressed && !event.isCtrlPressed && index in 0 until pageCount -> {
                    choose(items[index])
                    true
                }
                else -> false
            }
        }
    }
    val selected = items.indexOfFirst { it.selected }.coerceAtLeast(0)
    LaunchedEffect(surface.menu) {
        if (surface.menu) runCatching { start.requestFocus() }
    }
    if (surface.menu) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f))
        .clickable(remember { MutableInteractionSource() }, null) { dismiss() })
    BoxWithConstraints(Modifier.fillMaxHeight()) {
        val divider = dividerAt > 0
        val buttonHeight = menuButtonHeight(maxHeight.value, items.size, live.sideMenuFit, divider).dp
        Box(Modifier.layout { measurable, constraints ->
            val width = (64.dp.toPx() + 166.dp.toPx() * reveal.value).toInt()
                .coerceIn(constraints.minWidth, constraints.maxWidth)
            val child = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
            layout(width, child.height) { child.place(0, 0) }
        }.fillMaxHeight().clipToBounds()
            .onPointerEvent(PointerEventType.Enter) { event ->
                if (event.changes.any { it.type == PointerType.Mouse }) surface.railHovered = true
            }
            .onPointerEvent(PointerEventType.Exit) { surface.railHovered = false }
            .background(Color(0xff0c0c0e)).onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown && it.key in listOf(Key.Escape, Key.DirectionRight, Key.Back)) {
                    dismiss()
                    true
                } else false
            }) {
        Column(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(230.dp)
            .fillMaxHeight().padding(horizontal = 9.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            IconButton(onClick = { if (surface.menu) dismiss() else surface.menu = true },
                modifier = Modifier.width(46.dp).height(40.dp)) {
                Icon(Icons.Outlined.Menu, tx(Res.string.wct_navigation_menu), tint = Color.White)
            }
            @Composable fun destination(i: Int, item: Destination) {
                key(item.label) {
                    val events = remember { MutableInteractionSource() }
                    val hovered by events.collectIsHoveredAsState()
                    val focused by events.collectIsFocusedAsState()
                    val background = when {
                        focused || hovered -> tvRed
                        item.selected -> Color.White
                        else -> Color.Transparent
                    }
                    val tint = if (background == Color.White) Color.Black else if (focused || hovered) Color.White else Color(0xffb7b8be)
                    Row(Modifier.fillMaxWidth().height(buttonHeight)
                        .then(if (i == selected) Modifier.focusRequester(start) else Modifier)
                        .onFocusChanged { if (it.isFocused) surface.menu = true }
                        .background(background, RoundedCornerShape(24.dp))
                        .clickable(events, null) { choose(item) }, verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(46.dp), contentAlignment = Alignment.Center) {
                            Icon(item.icon, shown(item.label), Modifier.size(23.dp), tint = tint)
                        }
                        Row(Modifier.weight(1f).graphicsLayer { alpha = reveal.value },
                                verticalAlignment = Alignment.CenterVertically) {
                            Text(shown(item.label), Modifier.weight(1f), color = tint, fontSize = 16.sp, maxLines = 1)
                            if (i < pageCount && i < 9) Text("Alt " + (i + 1), Modifier.padding(end = 10.dp),
                                color = tint.copy(alpha = .82f), fontSize = 12.sp)
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                for (i in 0 until items.lastIndex) {
                    if (divider && i == dividerAt) HorizontalDivider(color = Color.White.copy(alpha = .24f))
                    destination(i, items[i])
                }
            }
            // Settings stays reachable even when the playlist tools fill the menu.
            destination(items.lastIndex, items.last())
        }
        }
    }
}
