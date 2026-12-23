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
    @Test fun movingBetweenMediaSectionsRejectsAnObsoleteBrowserAttach() {
        val profile = mediaProfile("test", 1)
        try {
            MediaDesk.browse(profile, music = true, background = true)
            val first = assertNotNull(MediaDesk.room.value)
            assertTrue(first.background)
            MediaDesk.browse(profile, music = true, background = true)
            assertSame(first, MediaDesk.room.value)
            MediaDesk.browse(profile, music = false, background = true)
            val second = assertNotNull(MediaDesk.room.value)
            assertFalse(second.background)
            MediaDesk.attach(first)
            assertEquals(0L, first.attached.value)
            assertSame(second, MediaDesk.room.value)
            MediaDesk.stop()
            MediaDesk.attach(second)
            assertEquals(0L, second.attached.value)
            assertNull(MediaDesk.room.value)
            assertEquals("", MediaDesk.status.value)
        } finally {
            MediaDesk.stop()
        }
    }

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

    @Test fun flatPreservesAudioAndOtherPresetsCombineWithSilenceSkipping() {
        assertNull(MusicTone.Off.filters(false))
        assertNull(MusicTone.Flat.filters(false))
        for (preset in MusicTone.entries) {
            val filter = assertNotNull(preset.filters(true))
            assertTrue("silenceremove" in filter)
            if (preset != MusicTone.Off && preset != MusicTone.Flat) {
                assertTrue("volume=-4dB" in filter)
                assertFalse("silenceremove" in assertNotNull(preset.filters(false)))
            }
        }
        assertEquals(6, MusicTone.entries.size)
        assertEquals(5, MusicTone.entries.map { it.filters(false) }.distinct().size)
        assertTrue(MusicTone.Off in MusicTone.entries)
        assertTrue(MusicTone.Rock in MusicTone.entries)
        assertEquals(listOf(0, 15, 30, 45, 60, 90), musicSleepTimerChoices)
    }

    @Test fun sleepTimerDoesNotArmForAnIdleQueue() {
        assertNull(MediaDesk.current.value)
        MediaDesk.setSleep(15)
        assertEquals(0, MediaDesk.sleepMinutes.value)
        assertFailsWith<IllegalArgumentException> { MediaDesk.setSleep(-1) }
    }

    @Test fun onlyPortableMenuChoicesEnterSharing() {
        val fields = SharingCatalog.fields.filter { it.owner == "native:windows_tv_menu" }
        assertEquals(setOf("background", "modern", "first_click", "sports_split", "sports_rows", "sports_hero", "sports_clock", "tv_details", "autoplay",
            "speed", "equalizer", "skip_silence", "discover"), fields.map { it.key }.toSet())
        for (field in fields) {
            assertTrue(field.profiled)
            assertTrue(field.canCopy)
            assertEquals(field.valueType, WindowsSharingKeys.key(field)?.type)
        }
        for (key in listOf("live/music_enabled", "live/videos_enabled")) {
            val field = SharingCatalog.byId.getValue(key)
            assertTrue(field.profiled)
            assertTrue(field.canCopy)
            assertTrue(field.requiresDeviceSyncOptIn)
        }
    }

    @Test fun controlsAndCredentialsAreExcludedFromWebhookPayload() {
        val data = PlaybackEvent("playback_started", PlayingItem(MediaKind.LIVE, "token",
            "https://example.org/private"), chapter = ChapterMarker(2, "http://secret", 0, 1, false)).json()
        assertFalse("private" in data || "secret" in data || "token" in data)
    }
}
