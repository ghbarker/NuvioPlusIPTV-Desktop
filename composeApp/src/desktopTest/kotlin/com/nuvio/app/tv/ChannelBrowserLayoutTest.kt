/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.nuvio.app.tv

import androidx.compose.runtime.*
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.livetv.model.ChannelGroup
import com.nuvio.app.features.livetv.ui.LiveGroupSection
import com.nuvio.app.features.livetv.ui.LiveTvListState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals

class ChannelBrowserLayoutTest {
    @Test fun groupRailSelectsGroupAndAll() = runBlocking {
        withContext(Dispatchers.Main) {
            var selected by mutableStateOf<String?>(null)
            val lineup = LiveTvListState(sections = listOf(
                LiveGroupSection(ChannelGroup("sports", "Sports", 0), emptyList()),
            ))
            val scene = ImageComposeScene(1000, 600, Density(1f)) {
                NuvioTheme(darkTheme = true) {
                    ChannelBrowser(lineup, null, 0.dp, selected, { selected = it }, {}, {})
                }
            }
            fun click(x: Float, y: Float) {
                val point = Offset(x, y)
                scene.sendPointerEvent(PointerEventType.Press, point)
                scene.sendPointerEvent(PointerEventType.Release, point)
                scene.render(System.nanoTime()).close()
            }
            try {
                repeat(3) { scene.render(System.nanoTime()).close() }
                click(75f, 170f)
                assertEquals("sports", selected)
                click(75f, 120f)
                assertEquals(null, selected)
            } finally { scene.close() }
        }
    }
}
