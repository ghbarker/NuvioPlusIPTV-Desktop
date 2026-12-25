package com.nuvio.app.features.player

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.nuvio.app.AppControllerNavigation
import com.nuvio.app.AppScreenTab
import com.nuvio.app.controller.ControllerDirection
import com.nuvio.app.controller.ControllerEvent
import com.nuvio.app.controller.ControllerFocusEngine
import com.nuvio.app.controller.ControllerManager
import com.nuvio.app.controller.ControllerScreenType
import com.nuvio.app.controller.XboxButton
import com.nuvio.app.navigation.PlayerRoute
import com.nuvio.app.navigation.TabsRoute
import com.nuvio.app.neighbouringTab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerControllerInputTest {
    private fun press(button: XboxButton) = ControllerFocusEngine.handleEvent(ControllerEvent.ButtonPressed(button))

    @Test fun thePadsButtonsInThePlayer() {
        fun of(button: XboxButton, lists: Boolean) = playerCommandFor(ControllerEvent.ButtonPressed(button), lists)
        assertEquals(PlayerCommand.TogglePlayback, of(XboxButton.A, false))
        assertEquals(PlayerCommand.Back, of(XboxButton.B, false))
        assertEquals(PlayerCommand.SeekForward, of(XboxButton.RB, false))
        assertEquals(PlayerCommand.VolumeUp,
            playerCommandFor(ControllerEvent.Navigate(ControllerDirection.Up), false))
        // The track and source lists would open behind a native video.
        assertNull(of(XboxButton.X, false))
        assertNull(of(XboxButton.Menu, false))
        assertEquals(PlayerCommand.Audio, of(XboxButton.X, true))
    }

    @Test fun aBusyPlayerKeepsOnlyBack() {
        val taken = mutableListOf<PlayerCommand>()
        var busy = false
        PlayerControllerBridge.register(null, accepts = { playerTakesCommand(it, busy) },
            handler = { taken += it; true })
        try {
            assertTrue(PlayerControllerBridge.dispatch(PlayerCommand.SeekBack))
            busy = true
            assertFalse(PlayerControllerBridge.dispatch(PlayerCommand.TogglePlayback))
            assertTrue(PlayerControllerBridge.dispatch(PlayerCommand.Back))
            assertEquals(listOf(PlayerCommand.SeekBack, PlayerCommand.Back), taken)
        } finally {
            PlayerControllerBridge.register(null, null)
        }
    }

    @Test fun bumpersSkipThePhonesMorePage() {
        assertEquals(AppScreenTab.Search, neighbouringTab(AppScreenTab.Home, 1))
        assertEquals(AppScreenTab.Settings, neighbouringTab(AppScreenTab.Home, -1))
        assertEquals(AppScreenTab.Home, neighbouringTab(AppScreenTab.Settings, 1))
    }

    @Test fun thePadGoesBackChangesPageAndTheKeyboardKnowsThePlayer() {
        var left = 0
        var searched = 0
        var tab = AppScreenTab.Home
        fun show(player: Boolean, check: () -> Unit) {
            val scene = ImageComposeScene(100, 100, Density(1f)) {
                AppControllerNavigation(if (player) PlayerRoute(1L) else TabsRoute, tab,
                    { left++ }, { tab = it }) { searched++ }
            }
            try {
                repeat(3) { scene.render(it * 16_000_000L) }
                check()
            } finally {
                scene.close()
            }
        }
        show(player = false) {
            assertTrue(press(XboxButton.B))
            assertEquals(1, left)
            assertTrue(press(XboxButton.RB))
            assertEquals(AppScreenTab.Search, tab)
            assertTrue(press(XboxButton.Y))
            assertEquals(1, searched)
        }
        show(player = true) {
            assertEquals(ControllerScreenType.Player, ControllerManager.screenContext.value.screenType)
        }
    }
}
