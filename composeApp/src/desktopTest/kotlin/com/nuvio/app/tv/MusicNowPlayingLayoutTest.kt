/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.nuvio.app.tv

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MusicNowPlayingLayoutTest {
    @Test
    fun overlayConsumesClicksAndKeepsTheLibraryAccessibleAtBothWidths() = runBlocking {
        withContext(Dispatchers.Main) {
            for (width in listOf(620, 980)) {
                var backgroundClicks = 0
                var libraryClicks = 0
                var backClicks = 0
                var playerPosition = Offset.Zero
                var panelPosition = Offset.Zero
                val scene = ImageComposeScene(width, 480, Density(1f)) {
                    MaterialTheme {
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize().clickable { backgroundClicks++ })
                            MusicNowPlayingLayout(close = { backClicks++ }, openLibrary = { libraryClicks++ }, player = { wide ->
                                assertEquals(width == 980, wide)
                                Text("Player", Modifier.height(110.dp).onGloballyPositioned { playerPosition = it.boundsInRoot().topLeft })
                            }, panel = {
                                Text("Panel", Modifier.onGloballyPositioned { panelPosition = it.boundsInRoot().topLeft })
                            })
                        }
                    }
                }
                try {
                    repeat(4) { scene.render(System.nanoTime()).close() }
                    scene.click(40f, 32f)
                    scene.click(width - 56f, 32f)
                    scene.click(width - 5f, 465f)
                    assertEquals(1, backClicks)
                    assertEquals(1, libraryClicks)
                    assertEquals(0, backgroundClicks)
                    if (width == 980) assertTrue(panelPosition.x > playerPosition.x)
                    else assertTrue(panelPosition.y >= playerPosition.y + 110f)
                } finally {
                    scene.close()
                }
            }
        }
    }

    private fun ImageComposeScene.click(x: Float, y: Float) {
        val point = Offset(x, y)
        sendPointerEvent(PointerEventType.Press, point)
        sendPointerEvent(PointerEventType.Release, point)
        render(System.nanoTime()).close()
    }
}
