/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Constraints
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.multiview.MultiviewScreen
import com.nuvio.app.features.livetv.multiview.MultiviewSession
import com.nuvio.app.features.livetv.ui.LiveTvViewState
import kotlin.math.roundToInt

/** The Swing host must keep its native peer. Move its bounds, never the host or its controller. */
internal class WindowsLiveGrid(profile: Int, val original: LiveChannel) {
    val session = MultiviewSession(profile).apply {
        assign(0, original)
        focus(0)
    }
    var retired by mutableStateOf(false)
        private set
    private var origin by mutableStateOf(Offset.Zero)
    private var slot by mutableStateOf(Rect.Zero)

    fun holdsOriginal(): Boolean {
        val selection = session.selection.value
        val pane = selection.paneIds.indexOf(0)
        return !retired && pane in 0 until selection.layout.paneCount &&
            selection.channels[pane]?.let { it.key == original.key && it.url == original.url } == true
    }

    // Back from the grid keeps the audible decoder, even if its pane changed position.
    fun returnToOriginal(): Boolean {
        val selected = session.selection.value.singlePlaying()
        return holdsOriginal() && selected?.focusedOwnerId == 0
    }

    val playerBounds = Modifier.layout { measurable, constraints ->
        val bounds = slot
        val w = bounds.width.roundToInt().coerceIn(1, constraints.maxWidth.coerceAtLeast(1))
        val h = bounds.height.roundToInt().coerceIn(1, constraints.maxHeight.coerceAtLeast(1))
        val child = measurable.measure(Constraints.fixed(w, h))
        layout(constraints.maxWidth, constraints.maxHeight) {
            child.place((bounds.left - origin.x).roundToInt(), (bounds.top - origin.y).roundToInt())
        }
    }

    @Composable
    fun Show(controller: PlayerEngineController?, onBack: () -> Unit) {
        val selection by session.selection.collectAsStateWithLifecycle()
        val visible by LiveTvViewState.list.collectAsStateWithLifecycle()
        val retain = remember(selection, visible, retired) {
            holdsOriginal() && visible.visible.any { it.key == original.key && it.url == original.url }
        }
        val muted = !retain || selection.focusedOwnerId != 0
        LaunchedEffect(controller, muted) { controller?.setMuted(muted) }
        SideEffect { if (!retain) retired = true }
        MultiviewScreen(
            onBack = onBack,
            session = session,
            modifier = Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() },
            retainedChannelKey = original.key.takeIf { retain },
            retainedSlot = {
                Box(Modifier.fillMaxSize().onGloballyPositioned {
                    val position = it.positionInRoot()
                    slot = Rect(position.x, position.y, position.x + it.size.width, position.y + it.size.height)
                })
            },
        )
    }
}
