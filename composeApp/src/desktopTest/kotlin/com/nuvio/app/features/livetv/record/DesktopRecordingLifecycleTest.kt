/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.record

import com.nuvio.app.core.storage.LegacyDesktopAccount
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class DesktopRecordingLifecycleTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun missingDriveNeverRedirectsToInternalStorageAndNetworkStillStagesLocally() {
        val root = File(temp.root, "default")
        val storage = DesktopRecordingStorage { listOf(RecordingStorageChoice("", "", root.path, 0)) }
        assertFails { storage.captureRoot("app-volume:REMOVED") }
        val missing = File(temp.root, "removed")
        val disconnected = DesktopRecordingStorage {
            listOf(RecordingStorageChoice("app-volume:REMOVED", "USB", missing.path, 0))
        }
        assertFails { disconnected.captureRoot("app-volume:REMOVED") }
        assertFails { disconnected.target("app-volume:REMOVED") }
        assertFalse(missing.exists())
        assertFalse(root.exists())
        assertEquals(root, storage.captureRoot(RecordingStorageSelection.NETWORK))
    }

    @Test fun folderPreparationDoesNotClaimOtherFilesOrMixAccounts() {
        val other = temp.newFile("unrelated.ts").apply { writeText("keep") }
        val first = DesktopRecordingFolders.prepare(temp.root, LegacyDesktopAccount)
        val second = DesktopRecordingFolders.prepare(temp.root, "42e27218-0c88-3612-7f02-4f3335d7afcd")
        assertNotEquals(first, second)
        assertTrue(first.listFiles().orEmpty().isEmpty())
        assertEquals(first, DesktopRecordingFolders.prepare(first, LegacyDesktopAccount))
        assertEquals("keep", other.readText())
    }

    @Test fun obsoleteCalendarEditsCannotReplaceTheValidTimerAndOverdueWorkFiresOnce() {
        var saved: String? = null
        val delivered = LinkedBlockingQueue<String>()
        fun alarms(now: Long) = DesktopRecordingAlarms({ saved }, { saved = it }, { delivered.add(it); null }, { now })
        alarms(5).use {
            assertTrue(it.scheduleIfCurrent("game", 100) { true })
            assertFalse(it.scheduleIfCurrent("game", 10) { false })
            assertEquals(mapOf("game" to 100L), it.queued.value)
        }
        alarms(200).use {
            it.start()
            it.start()
            assertEquals("game", delivered.poll(2, TimeUnit.SECONDS))
        }
        alarms(300).use { assertTrue(it.queued.value.isEmpty()) }
        assertTrue(delivered.isEmpty())
    }
}
