/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.features.livetv.ui.WindowsGuidePosition
import kotlinx.coroutines.delay

internal val LocalTvSurface = staticCompositionLocalOf<TvSurface?> { null }
internal val tvRed = Color(0xffed1742)

@Stable
internal class TvSurface {
    var discoverPlace by mutableStateOf(DiscoverPlace.Search)
    var exploring by mutableStateOf(false)
    var sportsRows by mutableStateOf(true)
    var sportsHero by mutableStateOf(true)
    var sportsClock by mutableStateOf(true)
    var menu by mutableStateOf(false)
    var railHovered by mutableStateOf(false)
    val expanded get() = menu || railHovered
    var previous: FocusRequester? = null
    var slot by mutableStateOf<Rect?>(null)
    var slotOwner: Any? = null
    var playing by mutableStateOf(false)
    var previewChannel by mutableStateOf<String?>(null)
    var windowsOptions by mutableStateOf<(@Composable (TvOption) -> Unit)?>(null)
    var shortcut: (KeyEvent) -> Boolean = { false }
    var guideShortcut: ((Key) -> Boolean)? = null
    var guidePosition: WindowsGuidePosition? = null
    var profile: () -> Unit = {}
    var recordings: () -> Unit = {}
    var onDemand: () -> Unit = {}
    var calendar: () -> Unit = {}
    var downloads: () -> Unit = {}
    var multiview: () -> Unit = {}
    var stop: () -> Unit = {}
    var fullscreen: () -> Unit = {}
}

@Composable
internal fun TvPreviewSlot(modifier: Modifier) {
    val surface = LocalTvSurface.current ?: return
    val token = remember { Any() }
    DisposableEffect(surface) {
        onDispose {
            if (surface.slotOwner === token) {
                surface.slotOwner = null
                surface.slot = null
            }
        }
    }
    Box(modifier.background(Color.Black, RoundedCornerShape(12.dp)).onGloballyPositioned {
        surface.slotOwner = token
        surface.slot = it.boundsInRoot()
    }.clickable(enabled = surface.playing) { surface.fullscreen() }, contentAlignment = Alignment.Center) {
        if (!surface.playing) Text(tx(Res.string.wct_select_a_channel_to_preview), fontSize = 14.sp, color = Color.LightGray)
    }
}

// Keep the native click and long-click actions of the control this decorates.
@Composable
internal fun Modifier.tvTarget(
    identity: Any?, first: Boolean = false, last: Boolean = false,
    onHighlight: () -> Unit = {}
): Modifier = tvHighlight(identity, first, last, guide = false, onHighlight = onHighlight)

@Composable
internal fun Modifier.guideTarget(
    identity: Any?, first: Boolean = false, onHighlight: () -> Unit = {}
): Modifier = tvHighlight(identity, first, last = false, guide = true, onHighlight = onHighlight)

@Composable
private fun Modifier.tvHighlight(
    identity: Any?, first: Boolean, last: Boolean, guide: Boolean,
    onHighlight: () -> Unit = {}
): Modifier {
    val surface = LocalTvSurface.current ?: return this
    val requester = remember { FocusRequester() }
    val source = remember { MutableInteractionSource() }
    val hover by source.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val highlight by rememberUpdatedState(onHighlight)
    // Apart, so that moving the pointer off the focused item doesn't announce it again over the one now pointed at.
    LaunchedEffect(hover, identity) {
        if (hover) {
            delay(120)
            highlight()
        }
    }
    LaunchedEffect(focused, identity) {
        if (focused) {
            delay(120)
            highlight()
        }
    }
    return focusRequester(requester).onFocusChanged { focused = it.isFocused }.hoverable(source)
        .onPreviewKeyEvent {
            when {
                it.type != KeyEventType.KeyDown -> false
                first && it.key == Key.DirectionLeft -> {
                    surface.previous = requester
                    surface.menu = true
                    true
                }
                last && it.key == Key.DirectionRight -> true
                else -> false
            }
        }.then(when {
            !focused && !hover -> Modifier
            guide -> Modifier.drawWithContent {
                drawContent()
                drawRect(Color.White.copy(alpha = .12f))
                drawRect(tvRed, Offset(0f, size.height * .2f), Size(4.dp.toPx(), size.height * .6f))
            }
            else -> Modifier.border(3.dp, tvRed, RoundedCornerShape(12.dp))
        })
}


// Desktop forwards Tab traversal, but an unhandled arrow need not move focus.
// Let text inputs, popups, horizontal scrollers and row-edge actions go first.
@Composable
internal fun Modifier.tvNavigation(enabled: Boolean, overPage: Boolean = false): Modifier {
    // A full screen preview covers the page: its keys mustn't move or play anything underneath.
    // What is drawn over the preview itself says so with overPage, and keeps its keys.
    val covered = onPreviewKeyEvent {
        !overPage && tvExtensions?.previewFillsWindow == true && it.key != Key.Escape && it.key != Key.Back && it.key != Key.F11
    }
    if (!enabled) return covered
    val manager = LocalFocusManager.current
    val shell = LocalTvSurface.current
    return covered.onPreviewKeyEvent { shell?.shortcut?.invoke(it) == true }.onKeyEvent {
        if (it.type != KeyEventType.KeyDown || it.isAltPressed || it.isCtrlPressed || it.isMetaPressed) return@onKeyEvent false
        when (it.key) {
            Key.DirectionLeft -> manager.moveFocus(FocusDirection.Left)
            Key.DirectionRight -> manager.moveFocus(FocusDirection.Right)
            Key.DirectionUp -> manager.moveFocus(FocusDirection.Up)
            Key.DirectionDown -> manager.moveFocus(FocusDirection.Down)
            else -> false
        }
    }
}
