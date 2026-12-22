/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.*

class MusicVisualsTest {
    @Test fun largeArtworkIsReducedAndInvalidArtworkIsIgnored() {
        val bytes = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(1200, 800, BufferedImage.TYPE_INT_RGB), "png", it)
        }.toByteArray()
        val image = assertNotNull(decodeCover(bytes))
        assertTrue(image.width <= 320 && image.height <= 320)
        assertNull(decodeCover(byteArrayOf(1, 2, 3)))
    }

    @Test fun albumIdentityIncludesArtistAndPreservesDiscAndTrackOrder() {
        val first = LibraryTrack("1", "First", "Artist", "Album", track = 1)
        val second = first.copy(id = "2", title = "Second", track = 2)
        val other = first.copy(id = "3", artist = "Other")
        val groups = MusicShelf().grouped(listOf(second, other, first))
        assertEquals(2, groups.size)
        assertEquals(listOf("1", "2"), groups.first { it.size == 2 }.map { it.id })
    }
}
