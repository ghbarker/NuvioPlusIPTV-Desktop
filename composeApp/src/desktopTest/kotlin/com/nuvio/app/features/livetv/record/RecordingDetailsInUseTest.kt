/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.record

import java.io.FileInputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

class RecordingDetailsInUseTest {
    @Test
    fun recordingDetailsAreSavedWhileTheListReadsThem() {
        val folder = Files.createTempDirectory("recording-details").toFile()
        val info = folder.resolve("info.json").apply { writeText("old") }
        val reading = CountDownLatch(1)
        val reader = thread {
            FileInputStream(info).use { reading.countDown(); Thread.sleep(300) }
        }
        reading.await()

        atomicRecordingText(info, "new")

        reader.join()
        assertEquals("new", info.readText())
        folder.deleteRecursively()
    }
}
