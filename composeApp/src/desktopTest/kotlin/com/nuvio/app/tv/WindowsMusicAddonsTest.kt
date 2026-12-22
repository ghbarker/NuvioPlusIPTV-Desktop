/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import kotlin.test.*

class WindowsMusicAddonsTest {
    @Test fun manifestQualityAndDefaultsAreSentToBothEndpoints() {
        val manifest = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"id":"test","name":"Test","resources":["search"],"settings":[
              {"key":"region","default":"US"},
              {"key":"quality","options":[{"value":"LOSSLESS","label":"Lossless"},{"value":"HIGH","label":"High"}]}
            ]}"""
        ) as kotlinx.serialization.json.JsonObject
        val addon = kotlin.test.assertNotNull(musicAddonOptions(manifest, "https://example.org"))
        kotlin.test.assertEquals("LOSSLESS", addon.requestOptions()["quality"])
        kotlin.test.assertEquals("US", addon.requestOptions()["region"])
        kotlin.test.assertEquals("HIGH", addon.copy(quality = "HIGH").requestOptions()["quality"])
        kotlin.test.assertEquals("LOSSLESS", addon.copy(quality = "invalid").requestOptions()["quality"])
    }
    @Test fun matchRequiresTheSameArtistAndTitle() {
        assertEquals(musicMatchText("Song (Official Audio)"), musicMatchText("Song"))
        assertNotEquals(musicMatchText("Live at Home"), musicMatchText("Home"))
        assertNotEquals(musicMatchText("Artist One"), musicMatchText("Artist Two"))
    }
    @Test fun acceptsOnlySafeAddonBases() {
        assertEquals("https://music.example/", musicAddonBase("https://music.example/manifest.json")?.toString())
        assertNotNull(musicAddonBase("http://localhost:8080"))
        assertNull(musicAddonBase("http://music.example"))
        assertNull(musicAddonBase("https://user:pass@music.example"))
        assertNull(musicAddonBase("https://music.example/?token=secret"))
    }
}
