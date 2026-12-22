/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.nuvio.app.tv

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.app.LocalTvSurface
import com.nuvio.app.TvSurface
import com.nuvio.app.core.ui.NuvioTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

class WindowsNuTubeHomeTest {
    @Test
    fun continueWatchingCardResumesAndCanBeRemovedWithoutStartingPlayback() = runBlocking {
        withContext(Dispatchers.Main) {
            val card = MediaTile("/watch?v=abcdefghijk", "Fixture video", art = "data:image/png;base64," +
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aIfoAAAAASUVORK5CYII=")
            val item = NuTubeHistoryEntry(card, 25, 120, 1L)
            val resumed = mutableListOf<NuTubeHistoryEntry>()
            var entries by mutableStateOf(listOf(item))
            val surface = TvSurface()
            val scene = ImageComposeScene(860, 480, Density(1f)) {
                CompositionLocalProvider(LocalTvSurface provides surface) {
                    NuvioTheme(darkTheme = true) {
                        WindowsNuTubeHomeRow(entries, 24.dp, { resumed += it }, { entries = entries - it })
                    }
                }
            }
            try {
                scene.renderFrames()
                scene.click("Resume at 0:25")
                assertEquals(listOf(item), resumed)
                scene.click("Options for Fixture video")
                scene.click("Remove from Continue Watching")
                assertTrue(entries.isEmpty())
                assertEquals(listOf(item), resumed)
                assertTrue(scene.nodes().none { it.hasCaption("Continue Watching · NuTube") })
            } finally {
                scene.close()
            }
        }
    }

    private fun SemanticsNode.descendants(): Sequence<SemanticsNode> =
        sequenceOf(this) + children.asSequence().flatMap { it.descendants() }

    private fun ImageComposeScene.nodes() = semanticsOwners.asSequence()
        .flatMap { it.unmergedRootSemanticsNode.descendants() }

    private fun SemanticsNode.hasCaption(label: String) =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
            config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true

    private suspend fun ImageComposeScene.renderFrames() = repeat(8) {
        render(System.nanoTime()).close()
        delay(16)
    }

    private suspend fun ImageComposeScene.click(label: String) {
        val action = nodes().toList().asReversed().firstNotNullOfOrNull { node ->
            val click = node.config.getOrNull(SemanticsActions.OnClick)
            click?.takeIf { it.label == label || node.descendants().any { child -> child.hasCaption(label) } }?.action
        }
        assertTrue(assertNotNull(action, "Missing action: $label").invoke())
        renderFrames()
    }
}
