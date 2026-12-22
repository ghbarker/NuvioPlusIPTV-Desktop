// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopTest/kotlin/com/nuvio/app/features/livetv/record/DesktopRecordingAlarmTest.kt
package com.nuvio.app.features.livetv.record

import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS
import kotlinx.coroutines.flow.first
import kotlin.test.*

class DesktopRecordingAlarmTest {
    @Test fun failedWritesLeaveExistingAlarmsUnchanged() {
        var fail = false
        var stored = ""
        DesktopRecordingAlarms({ null }, { if (fail) error("disk full") else stored = it }, { null }).use { alarms ->
            alarms.schedule("existing", Long.MAX_VALUE)
            val before = stored
            fail = true
            assertFails { alarms.schedule("new", 123L) }
            assertFails { alarms.cancel("existing") }
            assertEquals(mapOf("existing" to Long.MAX_VALUE), alarms.queued.value)
            assertEquals(before, stored)
        }
    }

    @Test fun recordingSnapshotPublishesOnlyAfterSuccessfulWrite() {
        var published = false
        assertFalse(commitRecordingSnapshot({ false }) { published = true })
        assertFalse(published)
        assertFalse(commitRecordingSnapshot({ error("disk full") }) { published = true })
        assertFalse(published)
        assertTrue(commitRecordingSnapshot({ true }) { published = true })
        assertTrue(published)
    }
    @Test fun dispatchKeepsAppAliveWithoutBlockingOtherAlarms() {
        val delivered = LinkedBlockingQueue<String>()
        val first = kotlinx.coroutines.Job()
        val second = kotlinx.coroutines.Job()
        DesktopRecordingAlarms({ null }, {}, { id ->
            delivered.add(id)
            when (id) {
                "first" -> first
                "second" -> second
                else -> error("dispatch failed")
            }
        }, { 100L }).use { alarms ->
            alarms.schedule("first", 1L)
            alarms.schedule("failed", 2L)
            alarms.schedule("second", 3L)
            alarms.start()
            assertEquals(listOf("first", "failed", "second"), List(3) { delivered.poll(3, SECONDS) })
            assertTrue(alarms.queued.value.isEmpty())
            assertEquals(2, alarms.starting.value)
            first.complete()
            second.cancel()
            kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(3_000) { alarms.starting.first { it == 0 } }
            }
            assertEquals(0, alarms.starting.value)
        }
    }

    @Test fun schedulesReplacesAndCancelsPendingAlarms() {
        val fired = LinkedBlockingQueue<String>()
        DesktopRecordingAlarms({ null }, {}, { fired.add(it); null }).use { alarms ->
            val now = System.currentTimeMillis()
            alarms.schedule("cancelled", now + 25)
            alarms.cancel("cancelled")
            alarms.schedule("replaced", now + 25)
            alarms.schedule("replaced", now + 60_000)
            alarms.start()
            alarms.schedule("active", now + 70)
            assertEquals("active", fired.poll(3, SECONDS))
            assertTrue(fired.isEmpty())
        }
    }

    @Test fun restartRearmsFutureAlarmAndPassesPastDueToSharedDispatch() {
        val root = Files.createTempDirectory("recording-alarms-").toFile()
        val file = root.resolve("alarms.json")
        val fired = LinkedBlockingQueue<String>()
        fun session() = DesktopRecordingAlarms({ file.takeIf { it.isFile }?.readText() },
            { atomicRecordingText(file, it) }, { fired.add(it); null })
        try {
            val now = System.currentTimeMillis()
            session().use {
                it.schedule("rem:past", now - 60_000)
                it.schedule("sport:future", now + 250)
                it.schedule("cancelled", now - 1)
                it.cancel("cancelled")
            }
            assertTrue(fired.isEmpty())
            session().use {
                it.start()
                assertEquals("rem:past", fired.poll(3, SECONDS))
                assertEquals("sport:future", fired.poll(3, SECONDS))
                assertEquals("{}", file.readText())
            }
        } finally { root.deleteRecursively() }
    }
}
