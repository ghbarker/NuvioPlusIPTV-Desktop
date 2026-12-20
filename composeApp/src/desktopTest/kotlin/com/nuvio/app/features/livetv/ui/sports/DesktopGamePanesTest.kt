/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.*
import com.nuvio.app.core.ui.*
import kotlin.test.*
import kotlinx.coroutines.*

class DesktopGamePanesTest {
    @Test fun resizingAcrossTheBreakpointKeepsOnePreviewAndRoomForTheList() = runBlocking {
        withContext(Dispatchers.Main) {
            for (scale in listOf(1f, 1.5f)) {
                var wide by mutableStateOf(true)
                var mounts = 0
                var disposed = 0
                var video = IntSize.Zero
                var listHeight = 0
                var second = false
                val scene = ImageComposeScene(width = 1280, height = 720, density = Density(scale)) {
                    Box(Modifier.fillMaxSize()) {
                        BoxWithConstraints(Modifier.width(if (wide) 1280.dp else 480.dp).height(if (wide) 720.dp else 320.dp)) {
                            val heightLimit = desktopPreviewHeight(maxHeight)
                            DesktopGamePanes(
                                wide = maxWidth >= 1024.dp && maxHeight >= 440.dp,
                                preview = {
                                    DisposableEffect(Unit) {
                                        mounts++
                                        onDispose { disposed++ }
                                    }
                                    Box(Modifier.heightIn(max = heightLimit).aspectRatio(16f / 9f)
                                        .onGloballyPositioned { video = it.size })
                                    Spacer(Modifier.height(48.dp))
                                },
                                firstList = { Box(Modifier.fillMaxSize().onGloballyPositioned { listHeight = it.size.height }) },
                                channels = { DisposableEffect(Unit) { second = true; onDispose { second = false } } },
                            )
                        }
                    }
                }
                try {
                    for (width in listOf(true, false, true, false, true)) {
                        wide = width
                        repeat(4) { scene.render(System.nanoTime()).close() }
                        assertTrue(video.height > 0)
                        assertEquals(16f / 9, video.width.toFloat() / video.height, .02f)
                        assertTrue(listHeight >= 80 * scale)
                        assertEquals(width && scale == 1f, second, "wide=$width density=$scale video=$video")
                        assertEquals(1, mounts)
                        assertEquals(0, disposed)
                    }
                } finally { scene.close() }
                assertEquals(1, disposed)
            }
        }
    }

    @Test fun secondaryAndBackAreDistinctFromPlayAndWheelUsesOnlyHorizontalMotion() = runBlocking {
        withContext(Dispatchers.Main) {
            var back = 0
            var menus = 0
            var plays = 0
            var horizontal = 0f
            val scene = ImageComposeScene(width = 640, height = 360, density = Density(1f)) {
                Box(Modifier.fillMaxSize().onDesktopMouseBack { back++ }.onDesktopHorizontalWheel { horizontal += it }) {
                    Box(Modifier.size(180.dp).onDesktopSecondaryClick { menus++ }.clickable { plays++ })
                }
            }
            try {
                repeat(4) { scene.render(System.nanoTime()).close() }
                val point = Offset(40f, 40f)
                // Input sequence adapted from tacodong's LiveTvDesktopRenderTest.
                fun click(button: PointerButton) {
                    scene.sendPointerEvent(PointerEventType.Move, point, type = PointerType.Mouse)
                    scene.sendPointerEvent(PointerEventType.Press, point, type = PointerType.Mouse, button = button,
                        buttons = PointerButtons(isPrimaryPressed = button == PointerButton.Primary,
                            isSecondaryPressed = button == PointerButton.Secondary, isBackPressed = button == PointerButton.Back))
                    scene.sendPointerEvent(PointerEventType.Release, point, type = PointerType.Mouse, button = button)
                    scene.render(System.nanoTime()).close()
                }
                click(PointerButton.Secondary)
                assertEquals(1, menus)
                assertEquals(0, plays)
                click(PointerButton.Back)
                assertEquals(1, back)
                assertEquals(0, plays)
                click(PointerButton.Primary)
                assertEquals(1, plays)
                scene.sendPointerEvent(PointerEventType.Scroll, point, type = PointerType.Mouse, scrollDelta = Offset(0f, 2f))
                assertEquals(0f, horizontal)
                scene.sendPointerEvent(PointerEventType.Scroll, point, type = PointerType.Mouse, scrollDelta = Offset(2f, 0f))
                assertTrue(horizontal > 0f)
            } finally { scene.close() }
        }
    }
}
