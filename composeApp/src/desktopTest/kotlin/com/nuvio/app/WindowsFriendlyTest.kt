/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.nuvio.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.nuvio.app.core.ui.DesktopEscapeShortcut
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.ui.ChannelActionsSheet
import com.nuvio.app.features.livetv.ui.ManualRecordingDialog
import com.nuvio.app.features.livetv.ui.ParentalPinDialog
import com.nuvio.app.features.livetv.ui.PickFavoritesSheet
import com.nuvio.app.tv.MusicPlaylistPicker
import com.nuvio.app.tv.LibraryTrack
import com.nuvio.app.tv.MusicShelf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.skia.EncodedImageFormat

/** Mouse, keyboard and screen scaling on screens drawn off screen, with made-up channels. */
class WindowsFriendlyTest {
    private val channels = (1..40).map {
        LiveChannel(key = "c$it", sourceId = "s", sourceName = "Test list", name = "Station $it", tvgId = null,
            tvgName = null, logo = null, groupId = "g", group = "Test", number = it, url = "http://127.0.0.1:1/$it.ts")
    }

    private class Screen(val scene: ImageComposeScene, val width: Int, val height: Int) {
        private fun SemanticsNode.walk(): Sequence<SemanticsNode> = sequenceOf(this) + children.asSequence().flatMap { it.walk() }
        fun nodes() = scene.semanticsOwners.asSequence().flatMap { it.unmergedRootSemanticsNode.walk() }
        suspend fun settle(frames: Int = 40) = repeat(frames) { scene.render(System.nanoTime()).close(); delay(16) }
        /** Where [text] is drawn, when all of it is inside the window; null otherwise. */
        fun seen(text: String) = nodes()
            .filter { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }
            .firstOrNull { node ->
                val at = node.positionInRoot
                node.size.height > 0 && at.x >= 0 && at.y >= 0 && at.x + node.size.width <= width &&
                    at.y + node.size.height <= height && node.boundsInRoot.height >= node.size.height - 1
            }
        suspend fun wheelDown() {
            repeat(20) {
                scene.sendPointerEvent(PointerEventType.Scroll, Offset(width / 2f, height * 0.6f),
                    scrollDelta = Offset(0f, 5f), type = PointerType.Mouse)
                settle(2)
            }
            settle()
        }
        fun press(key: Key) {
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
        }
    }

    private fun screen(width: Int = 1920, height: Int = 1080, density: Float = 2f, content: @Composable () -> Unit,
        check: suspend Screen.() -> Unit) = runBlocking {
        withContext(Dispatchers.Main) {
            val scene = ImageComposeScene(width, height, Density(density)) {
                NuvioTheme(darkTheme = true) { Surface(Modifier.fillMaxSize()) { content() } }
            }
            try {
                val screen = Screen(scene, width, height)
                screen.settle()
                screen.check()
            } finally { scene.close() }
        }
    }

    @Test fun channelMenuReachesHideOnAScaledScreen() {
        val hide = runBlocking { getString(Res.string.livetv_action_hide) }
        screen(content = { ChannelActionsSheet(channels.first(), false, emptyList(), onDismiss = {}, onPlay = {}) }) {
            wheelDown()
            assertNotNull(seen(hide), "\"$hide\" can't be reached at 200%")
        }
    }

    @Test fun pickFavoritesKeepsSaveOnAScaledScreen() {
        val save = runBlocking { getString(Res.string.action_save) }
        screen(content = { PickFavoritesSheet("Test", channels, emptySet()) {} }) {
            assertNotNull(seen(save), "\"$save\" is off screen at 200%")
        }
    }

    @Test fun recordingDialogReachesItsButtonOnAShortScreen() {
        val cancel = runBlocking { getString(Res.string.action_cancel) }
        screen(1280, 500, content = { ManualRecordingDialog(channels.first(), false) {} }) {
            wheelDown()
            assertNotNull(seen(cancel), "the buttons can't be reached on a short screen")
        }
    }

    @Test fun pinBoxIsReadyToTypeAndEnterSubmits() {
        val tried = mutableListOf<String>()
        screen(content = { ParentalPinDialog("PIN", onDismiss = {}, onPin = { tried += it; false }) }) {
            val field = assertNotNull(nodes().firstOrNull { SemanticsActions.SetText in it.config })
            assertTrue(field.config.getOrNull(SemanticsProperties.Focused) == true, "the PIN box isn't focused")
            field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("1234"))
            settle()
            press(Key.Enter)
            settle()
            assertEquals(listOf("1234"), tried)
        }
    }

    @Test fun escapeClosesAMusicDialogAndStaysOnThePage() {
        var left = 0
        var closed = 0
        val open = mutableStateOf(false)
        screen(content = {
            PlatformBackHandler(true) { left++ }
            val show by open
            if (show) MusicPlaylistPicker(LibraryTrack("t", "Song"), MusicShelf(), dismiss = { closed++; open.value = false }, add = {})
        }) {
            open.value = true
            settle()
            assertNotNull(DesktopEscapeShortcut.onBack).invoke()
            settle()
            assertEquals(1 to 0, closed to left, "Escape should close the dialog and keep the page")
        }
    }
}
