package com.nuvio.app.features.settings

import com.nuvio.app.features.player.ExternalPlayerPlatform
import com.nuvio.app.features.player.PlayerSettingsStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopExternalPlayerSettingsTest {
    @Test
    fun invalidCustomPathDoesNotReplaceTheSavedPlayer() {
        val path = PlayerSettingsStorage.loadCustomPlayerPath()
        assertNull(ExternalPlayerPlatform.selectCustomPlayer(java.io.File("missing-player/no-player.exe")))
        assertEquals(path, PlayerSettingsStorage.loadCustomPlayerPath())
    }

    @Test
    fun explicitPlayerSelectionSurvivesReload() {
        val original = PlayerSettingsStorage.loadExternalPlayerId()
        try {
            PlayerSettingsStorage.saveExternalPlayerId("mpv")
            assertEquals("mpv", PlayerSettingsStorage.loadExternalPlayerId())
        } finally {
            PlayerSettingsStorage.saveExternalPlayerId(original)
        }
    }
}
