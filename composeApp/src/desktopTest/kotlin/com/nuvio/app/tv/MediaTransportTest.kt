/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import kotlin.test.*

class MediaTransportTest {
    @Test fun queueSkipsFoldersAndTracksTheLastSelectionAcrossBack() {
        val first = MediaTile("/watch?v=AB12cde3_-4", "One")
        val folder = MediaTile("/playlist?list=abc", "Collection")
        val last = MediaTile("/shorts/12345678901", "Two")
        for (music in listOf(false, true)) {
            val catalog = MediaCatalog(music)
            val source = catalog.current
            assertTrue(catalog.receive(0, MediaPage(listOf(first, folder, last)), false))
            catalog.select(first)
            assertEquals("/player/AB12cde3_-4", catalog.targetPath)
            assertNull(catalog.neighbour(-1))
            assertEquals(last, catalog.neighbour(1))
            val previous = catalog.request
            catalog.move(1)
            assertEquals("/player/12345678901", catalog.targetPath)
            assertEquals(first, catalog.neighbour(-1))
            assertFalse(catalog.receive(previous, MediaPage(web = true), false))
            catalog.move(1)
            assertEquals(last, catalog.playing)
            catalog.useProvider()
            assertEquals(last.path, catalog.targetPath)
            assertNull(catalog.playing)
            assertNull(catalog.neighbour(-1))
            assertTrue(catalog.back())
            assertSame(source, catalog.current)
            assertEquals(last.path, source.selected)
            assertFalse(catalog.canReturn)
        }
    }

    @Test fun progressBelongsToTheActiveVideoOnly() {
        val raw = """{"id":"12345678901","ready":true,"state":1,"position":2,"duration":99,"muted":true,"error":0}"""
        val id = "12345678901"
        val status = assertNotNull(OnlineStatus.parse(raw, id))
        assertTrue(status.playing && status.usable && status.muted)
        assertNull(OnlineStatus.parse(raw, "98765432100"))
        assertNull(OnlineStatus.parse(raw.replace(":99", ":-1"), id))
        assertNull(OnlineStatus.parse(raw.take(20), id))
        assertNull(OnlineStatus.parse(raw.repeat(10), id))
        assertFalse(status.copy(error = 150).usable)
        assertFalse(status.copy(state = 2).playing)
        assertEquals("0:00", mediaTime(-1))
        assertEquals("3:07", mediaTime(187))
        assertEquals("1:03:07", mediaTime(3787))
    }
}
