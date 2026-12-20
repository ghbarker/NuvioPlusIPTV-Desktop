// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopTest/kotlin/com/nuvio/app/features/livetv/record/DesktopRecordingAlarmTest.kt
package com.nuvio.app.features.livetv.record

import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.test.*

class DesktopRecordingAlarmTest {
    @Test fun schedulesReplacesAndCancelsPendingAlarms() {
        val fired = LinkedBlockingQueue<String>()
        DesktopRecordingAlarms({ null }, {}, { fired.add(it) }).use { alarms ->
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
            { atomicRecordingText(file, it) }, { fired.add(it) })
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
