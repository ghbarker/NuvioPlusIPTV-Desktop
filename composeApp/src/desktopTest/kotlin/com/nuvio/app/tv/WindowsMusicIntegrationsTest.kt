/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.nuvio.app.tv

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.nuvio.app.core.storage.DesktopStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WindowsMusicIntegrationsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun settingsOpensBothServerSetupFormsAndReturnsToIntegrations() = runBlocking {
        val library = MusicLibrary("settings-fixture",
            store = DesktopStorage.Store("fixture", temp.root.toPath().resolve("profile.properties")),
            defaultFolder = temp.root)
        library.use {
            library.ready.await()
            withContext(Dispatchers.Main) {
                val scene = ImageComposeScene(680, 500, Density(1f)) {
                    MaterialTheme {
                        Column { WindowsMusicIntegrations("settings-fixture", library, { _, _ -> }, { _, _, _ -> }) }
                    }
                }
                try {
                    scene.renderFrames()
                    scene.click("Connect Navidrome")
                    assertTrue(scene.nodes().any { it.text("Server address") })
                    scene.click("Back to integrations")
                    scene.click("Connect WebDAV")
                    assertTrue(scene.nodes().any { it.text("Folder address") })
                    scene.click("Back to integrations")
                    assertTrue(scene.nodes().any { it.text("Connect Navidrome") })
                } finally {
                    scene.close()
                }
            }
        }
    }

    private fun SemanticsNode.descendants(): Sequence<SemanticsNode> =
        sequenceOf(this) + children.asSequence().flatMap { it.descendants() }

    private fun SemanticsNode.text(label: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

    private fun ImageComposeScene.nodes() =
        semanticsOwners.asSequence().flatMap { it.unmergedRootSemanticsNode.descendants() }

    private suspend fun ImageComposeScene.renderFrames() = repeat(6) {
        render(System.nanoTime()).close()
        delay(16)
    }

    private suspend fun ImageComposeScene.click(label: String) {
        val action = nodes().toList().asReversed().firstNotNullOfOrNull { node ->
            node.config.getOrNull(SemanticsActions.OnClick)?.action
                ?.takeIf { node.descendants().any { it.text(label) } }
        }
        assertTrue(assertNotNull(action, label).invoke())
        renderFrames()
    }
}
