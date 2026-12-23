/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.nuvio.app.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.multiview.MultiviewLayout
import com.nuvio.app.features.livetv.multiview.MultiviewSession
import com.nuvio.app.features.livetv.multiview.MultiviewVideoGrid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WindowsMultiviewReturnTest {
    @Test fun backPromotesTheSelectedOwnerAndOnlyOnce() {
        val first = channel("first")
        val second = channel("second")
        val session = MultiviewSession(1)
        session.assign(0, first)
        session.assign(1, second)
        session.focus(1)
        val audible = session.selection.value.focusedOwnerId

        assertTrue(session.returnToPlayingPane())
        val fullscreen = session.selection.value
        assertTrue(fullscreen.fullscreenPlayback)
        assertEquals(MultiviewLayout.SINGLE, fullscreen.layout)
        assertEquals(listOf(second), fullscreen.channels.filterNotNull())
        assertEquals(audible, fullscreen.focusedOwnerId)
        assertFalse(session.returnToPlayingPane())

        session.setLayout(MultiviewLayout.DUAL)
        val reopened = session.selection.value
        assertFalse(reopened.fullscreenPlayback)
        assertEquals(audible, reopened.focusedOwnerId)
        assertEquals(listOf(second), reopened.channels.filterNotNull())
    }

    @Test fun aManuallySelectedSingleLayoutCanStillReturnToFullscreen() {
        val session = MultiviewSession(1)
        session.setLayout(MultiviewLayout.SINGLE)
        val saved = channel("saved")
        session.assign(0, saved)
        assertTrue(session.returnToPlayingPane())
        assertTrue(session.selection.value.fullscreenPlayback)
        assertEquals(saved, session.selection.value.channels.first())
        session.leaveFullscreen()
        assertFalse(session.selection.value.fullscreenPlayback)
    }

    @Test fun aRevokedPaneCannotBePromoted() {
        val session = MultiviewSession(1)
        session.assign(0, channel("revoked"))
        session.focus(0)
        session.retainAllowed(emptyMap())

        assertFalse(session.returnToPlayingPane())
        assertFalse(session.selection.value.fullscreenPlayback)
    }

    @Test fun fullscreenKeepsTheSelectedSurfaceMountedWhileItResizes() = runBlocking {
        withContext(Dispatchers.Main) {
            val session = MultiviewSession(1).apply {
                assign(0, channel("first"))
                assign(1, channel("second"))
                focus(1)
            }
            var selection by mutableStateOf(session.selection.value)
            val mounts = mutableListOf<Int>()
            val disposed = mutableListOf<Int>()
            val sizes = mutableMapOf<Int, IntSize>()
            val scene = ImageComposeScene(800, 450, Density(1f)) {
                MultiviewVideoGrid(selection, null, false, Modifier.fillMaxSize()) { pane, modifier ->
                    val owner = selection.paneIds[pane]
                    if (selection.channels[pane] != null) {
                        DisposableEffect(owner) {
                            mounts.add(owner)
                            onDispose { disposed.add(owner) }
                        }
                        Box(modifier.onSizeChanged { sizes[owner] = it })
                    }
                }
            }
            fun render() = repeat(4) { scene.render(System.nanoTime()).close() }
            try {
                render()
                assertEquals(listOf(0, 1), mounts)
                assertEquals(IntSize(400, 450), sizes[1])
                assertTrue(session.returnToPlayingPane())
                selection = session.selection.value
                render()
                assertEquals(listOf(0), disposed)
                assertEquals(listOf(0, 1), mounts)
                assertEquals(IntSize(800, 450), sizes[1])
            } finally {
                scene.close()
            }
        }
    }

    private fun channel(id: String) = LiveChannel(
        id, "test", "Test", id, null, null, null, "group", "Sports", 1, "https://example.invalid/$id.ts",
    )
}
