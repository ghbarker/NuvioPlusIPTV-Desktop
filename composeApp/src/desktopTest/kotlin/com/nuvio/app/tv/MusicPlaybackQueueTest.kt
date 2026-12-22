/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class MusicPlaybackQueueTest {
    private val before = MusicEntry(File("Before.wav"))
    private val current = MusicEntry(File("Current.wav"))
    private val after = MusicEntry(File("After.wav"))
    private val next = MusicEntry(File("Next.wav"))

    @Test fun savedQueueEditsChangeNeighboursWithoutReplacingCurrentEntry() {
        val queue = MusicPlaybackQueue("profile", true, listOf(before, current, after, next))
        val updated = queue.withLocalFiles(listOf(File("Current.wav"), File("Next.wav"), File("Added.wav")))

        assertSame(current, updated.entries.first())
        assertNull(updated.adjacent(current, -1))
        assertSame(next, updated.adjacent(current, 1))
        assertEquals(File("Added.wav"), updated.adjacent(next, 1)?.file)
    }

    @Test fun removingOneOccurrenceOfARemoteTrackKeepsItsOtherOccurrences() {
        val source = MusicServer("https://example.test", "fixture", "fixture")
        val remote = ServerTrack(LibraryTrack("song", "Online track"), "song", "mp3")
        val first = MusicEntry(source, remote)
        val second = MusicEntry(source, remote)
        val queue = MusicPlaybackQueue("profile", false, listOf(first, current, second, next))

        val updated = queue.without(second, current)

        assertEquals(listOf(first, current, next), updated.entries)
        assertSame(first, updated.adjacent(current, -1))
        assertSame(next, updated.adjacent(current, 1))
        assertNull(updated.adjacent(second, 1))
    }

    @Test fun currentTrackSurvivesRemovalAndClearUpcoming() {
        val queue = MusicPlaybackQueue("profile", false, listOf(before, current, after))

        assertSame(queue, queue.without(current, current))
        val cleared = queue.keepCurrent(current)
        assertEquals(listOf(current), cleared.entries)
        assertNull(cleared.adjacent(current, -1))
        assertNull(cleared.adjacent(current, 1))
    }
}
