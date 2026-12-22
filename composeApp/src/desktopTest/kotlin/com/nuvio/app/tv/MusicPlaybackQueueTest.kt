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
import kotlin.test.assertTrue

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
    @Test fun repeatModesDistinguishAutomaticAndManualAdvance() {
        val queue = MusicPlaybackQueue("profile", false, listOf(before, current, after))

        assertNull(queue.afterEnd(after, autoplay = true, repeat = MusicRepeatMode.Off))
        assertNull(queue.afterEnd(current, autoplay = false, repeat = MusicRepeatMode.Off))
        assertSame(after, queue.afterEnd(current, autoplay = true, repeat = MusicRepeatMode.Off))
        assertSame(current, queue.afterEnd(current, autoplay = false, repeat = MusicRepeatMode.One))
        assertSame(before, queue.afterEnd(after, autoplay = false, repeat = MusicRepeatMode.All))
        assertSame(after, queue.skipTarget(current, 1, MusicRepeatMode.One))
        assertNull(queue.skipTarget(after, 1, MusicRepeatMode.One))
        assertSame(before, queue.skipTarget(after, 1, MusicRepeatMode.All))
        assertNull(queue.skipTarget(next, 1, MusicRepeatMode.All))
    }

    @Test fun turningShuffleOffRestoresOrderWithoutRevivingRemovedTracks() {
        val queue = MusicPlaybackQueue("profile", false, listOf(before, current, after, next))
        val shuffled = queue.toggleShuffle(current, kotlin.random.Random(4))
        assertEquals(listOf(current, before, after, next).toSet(), shuffled.entries.toSet())
        assertSame(current, shuffled.entries.first())

        val restored = shuffled.without(after, current).toggleShuffle(current)
        assertEquals(listOf(before, current, next), restored.entries)
    }

    @Test fun editingSavedFilesDuringShufflePreservesActiveEntryAndRestoresSavedOrder() {
        val added = File("Added.wav")
        val queue = MusicPlaybackQueue("profile", true, listOf(before, current, after))
        val edited = queue.toggleShuffle(current, kotlin.random.Random(4))
            .withLocalFiles(listOf(after.file!!, current.file!!, added))

        assertSame(current, edited.entries.first())
        assertEquals(listOf(after.file, current.file, added), edited.toggleShuffle(current).entries.map { it.file })
    }

    @Test fun movingAnEntryKeepsTheSameTrackObjectsAndBounds() {
        val queue = MusicPlaybackQueue("profile", true, listOf(before, current, after))
        assertSame(queue, queue.move(before, -1))
        val moved = queue.move(current, 1)
        assertEquals(listOf(before, after, current), moved.entries)
        assertSame(current, moved.adjacent(after, 1))
    }

    @Test fun playNextMovesAnExistingFileOnceAndUpdatesTheUnshuffledQueueToo() {
        val queue = MusicPlaybackQueue("profile", true, listOf(before, current, after))
            .toggleShuffle(current, kotlin.random.Random(4))
        val edited = queue.enqueueLocal(before.file!!, current, playNext = true)

        assertTrue(edited.shuffled)
        assertSame(before, edited.adjacent(current, 1))
        assertEquals(listOfNotNull(current.file, before.file, after.file), edited.savedFiles())
        assertSame(edited, edited.enqueueLocal(before.file!!, current, playNext = false))
        assertSame(edited, edited.enqueueLocal(current.file!!, current, playNext = true))
    }

    @Test fun mixReplacesUpcomingWithoutRestartingTheSeedOrRepeatingPriorTracks() {
        val queue = MusicPlaybackQueue("profile", true, listOf(before, current, after))
        val result = queue.replaceUpcoming(current, listOf(MusicEntry(before.file!!), next))

        assertEquals(listOfNotNull(current.file, before.file, next.file), result.savedFiles())
        assertSame(current, result.entries.first())
        assertSame(next, result.entries.last())
        assertSame(queue, queue.replaceUpcoming(next, listOf(after)))
    }

}
