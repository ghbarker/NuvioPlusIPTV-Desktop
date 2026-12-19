/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
package com.nuvio.app.tv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.*
import com.nuvio.app.*
import kotlin.test.*
import kotlinx.coroutines.*

class TvSurfaceTest {
    @Test
    fun rowEndsAndMenuRestore() = runBlocking {
        withContext(Dispatchers.Main) {
            val surface = TvSurface()
            val start = FocusRequester()
            var invoked = -1
            val scene = ImageComposeScene(width = 640, height = 360, density = Density(1f)) {
                CompositionLocalProvider(LocalTvSurface provides surface) {
                    Row(Modifier.fillMaxSize().tvNavigation(true)) {
                        repeat(3) { index ->
                            Box(Modifier.size(96.dp)
                                .then(if (index == 0) Modifier.focusRequester(start) else Modifier)
                                .tvTarget(index, first = index == 0, last = index == 2)
                                .clickable { invoked = index })
                        }
                    }
                }
            }
            try {
                fun frame() { scene.render(System.nanoTime()).close() }
                fun press(key: Key) {
                    scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                    scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
                    frame()
                }
                frame()
                assertTrue(start.requestFocus())
                press(Key.DirectionLeft)
                assertTrue(surface.menu)
                surface.menu = false
                assertTrue(surface.previous!!.requestFocus())
                press(Key.DirectionRight)
                press(Key.Enter)
                assertEquals(1, invoked)
                repeat(3) { press(Key.DirectionRight) }
                press(Key.Enter)
                assertEquals(2, invoked)
                assertFalse(surface.menu)
            } finally { scene.close() }
        }
    }

    @Test
    fun previewAnchorClearsOnExit() = runBlocking {
        withContext(Dispatchers.Main) {
            val surface = TvSurface()
            var visible by mutableStateOf(true)
            val scene = ImageComposeScene(width = 640, height = 360, density = Density(1f)) {
                CompositionLocalProvider(LocalTvSurface provides surface) {
                    if (visible) TvPreviewSlot(Modifier.width(320.dp).height(180.dp))
                }
            }
            try {
                scene.render(System.nanoTime()).close()
                assertEquals(320f, surface.slot?.width)
                assertEquals(180f, surface.slot?.height)
                visible = false
                repeat(3) { scene.render(System.nanoTime()).close() }
                assertNull(surface.slot)
            } finally { scene.close() }
        }
    }
}
