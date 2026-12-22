/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/homelessbrian/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

class SportsCardActivationTest {
    @Test
    fun heldEnterActsOnceAndAnUpdatedCardRequiresAFreshPress() = runBlocking {
        withContext(Dispatchers.Main) {
            val focus = FocusRequester()
            val actions = mutableListOf<String>()
            var game by mutableStateOf("first")
            var holdTimeout = 0L
            val scene = ImageComposeScene(width = 320, height = 180, density = Density(1f)) {
                val displayedGame = game
                holdTimeout = LocalViewConfiguration.current.longPressTimeoutMillis
                Box(Modifier.fillMaxSize().focusRequester(focus).sportsGameClickable(
                    gameId = displayedGame,
                    onHold = { actions += "preview $displayedGame" },
                    onClick = { actions += "select $displayedGame" },
                ))
            }
            fun render() { repeat(4) { scene.render(System.nanoTime()).close() } }
            fun send(type: KeyEventType) { scene.sendKeyEvent(KeyEvent(Key.Enter, type)) }
            try {
                render()
                assertTrue(focus.requestFocus())
                send(KeyEventType.KeyDown)
                delay(holdTimeout + 40)
                repeat(3) { send(KeyEventType.KeyDown) }
                send(KeyEventType.KeyUp)
                send(KeyEventType.KeyUp)
                assertEquals(listOf("preview first"), actions)

                send(KeyEventType.KeyDown)
                game = "second"
                render()
                repeat(3) { send(KeyEventType.KeyDown) }
                delay(holdTimeout + 40)
                send(KeyEventType.KeyUp)
                assertEquals(listOf("preview first"), actions)

                send(KeyEventType.KeyDown)
                send(KeyEventType.KeyUp)
                send(KeyEventType.KeyUp)
                assertEquals(listOf("preview first", "select second"), actions)
            } finally {
                scene.close()
            }
        }
    }
}