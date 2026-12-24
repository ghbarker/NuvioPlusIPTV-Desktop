/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.data

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Windows refuses to replace a file while it is open, so an update has to outlast a reader. */
class LiveTvFilesInUseDesktopTest {
    private val root = Files.createTempDirectory("livetv-in-use-test")

    @BeforeTest
    fun setUp() {
        LiveTvFiles.directoryForTests = root
    }

    @AfterTest
    fun tearDown() {
        LiveTvFiles.directoryForTests = null
        root.toFile().deleteRecursively()
    }

    @Test
    fun anUpdateWaitsForTheGuideBeingRead() {
        LiveTvFiles.writeText("epg", "guide", "old")
        val reading = CountDownLatch(1)
        val reader = thread {
            LiveTvFiles.readChunks("epg", "guide") { chunks ->
                reading.countDown()
                Thread.sleep(2_000)
                chunks.joinToString("")
            }
        }
        reading.await()

        assertTrue(LiveTvFiles.writeText("epg", "guide", "new"))

        reader.join()
        assertEquals("new", LiveTvFiles.readChunks("epg", "guide") { it.joinToString("") })
    }
}
