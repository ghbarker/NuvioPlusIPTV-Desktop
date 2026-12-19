/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.features.sharing.SharingCatalog
import com.nuvio.app.features.sharing.WindowsSharingKeys
import java.io.File
import kotlin.test.*

class WindowsMediaTest {
    @Test fun webSessionsAreScopedToAccountAndProfile() {
        val profile = mediaProfile("some-account", 1)
        assertEquals(32, profile.length)
        assertTrue(profile.all { it in "0123456789abcdef" })
        assertEquals(profile, mediaProfile("some-account", 1))
        assertNotEquals(profile, mediaProfile("another-account", 1))
        assertNotEquals(profile, mediaProfile("some-account", 2))
    }

    @Test fun localQueueOnlyAcceptsLocalMusic() {
        assertTrue(supportedAudio(File("test.FLAC").absoluteFile))
        assertFalse(supportedAudio(File("test.flac")))
        assertFalse(supportedAudio(File("https://example.org/audio.mp3")))
        assertFalse(supportedAudio(File("test.m3u").absoluteFile))
        assertFalse(supportedAudio(File("test.mp3.exe").absoluteFile))
    }

    @Test fun onlyPortableMenuChoicesEnterSharing() {
        val fields = SharingCatalog.fields.filter { it.owner == "native:windows_tv_menu" }
        assertEquals(setOf("music", "videos", "background", "modern", "first_click", "autoplay",
            "speed", "skip_silence"), fields.map { it.key }.toSet())
        for (field in fields) {
            assertTrue(field.profiled)
            assertTrue(field.canCopy)
            assertEquals(field.valueType, WindowsSharingKeys.key(field)?.type)
        }
    }

    @Test fun controlsAndCredentialsAreExcludedFromWebhookPayload() {
        val data = PlaybackEvent("playback_started", PlayingItem(MediaKind.LIVE, "token",
            "https://example.org/private"), chapter = ChapterMarker(2, "http://secret", 0, 1, false)).json()
        assertFalse("private" in data || "secret" in data || "token" in data)
    }
}
