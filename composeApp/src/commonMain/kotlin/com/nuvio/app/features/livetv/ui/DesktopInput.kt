/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/**
 * A text box in a dialog: ready to type in when the dialog opens (unless [focus] is off), and Enter
 * does [onEnter], what the dialog's main button does.
 */
@Composable
internal fun Modifier.dialogField(focus: Boolean = true, onEnter: (() -> Unit)? = null): Modifier {
    val requester = remember { FocusRequester() }
    if (focus) LaunchedEffect(requester) {
        // The dialog places its content a frame after it is composed.
        withFrameNanos {}
        runCatching { requester.requestFocus() }
    }
    return focusRequester(requester).onPreviewKeyEvent {
        val enter = it.key == Key.Enter || it.key == Key.NumPadEnter
        if (!enter || onEnter == null) false
        else {
            if (it.type == KeyEventType.KeyDown) onEnter()
            true
        }
    }
}

/** The Menu key, or Shift+F10: the keyboard's right click. */
internal fun Modifier.onMenuKey(action: () -> Unit): Modifier = onPreviewKeyEvent {
    val menu = it.key == Key.Menu || it.key == Key.F10 && it.isShiftPressed
    if (menu && it.type == KeyEventType.KeyDown) action()
    menu
}

/** A sideways row of chips that a plain mouse wheel, or a drag, moves. */
internal fun Modifier.wheelRow(): Modifier = composed {
    val state = rememberScrollState()
    browseMouse(null, state).horizontalScroll(state)
}

/** How many posters go across: more on a wide window, so they don't become huge. */
@Composable
internal fun posterColumns(): Int {
    val width = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    return (width.value / 190).toInt().coerceIn(3, 10)
}

/** A row of cards in a page: drag it, or Shift and the wheel; the plain wheel scrolls the page. */
@Composable
internal fun DragRow(
    horizontalArrangement: Arrangement.Horizontal,
    contentPadding: PaddingValues = PaddingValues(),
    content: LazyListScope.() -> Unit,
) {
    val state = rememberLazyListState()
    LazyRow(Modifier.browseMouse(null, state, pageWheel = true), state = state, contentPadding = contentPadding,
        horizontalArrangement = horizontalArrangement, content = content)
}

/** A line of chips: the wheel or a drag moves it. */
@Composable
internal fun ChipRow(horizontalArrangement: Arrangement.Horizontal, content: LazyListScope.() -> Unit) {
    val state = rememberLazyListState()
    LazyRow(Modifier.browseMouse(null, state), state = state, horizontalArrangement = horizontalArrangement,
        content = content)
}
