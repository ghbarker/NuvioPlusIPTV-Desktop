/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.record

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.test.*

class WindowsRecordingWakeTest {
    private fun marker() = Files.createTempDirectory("recording-wake").resolve("alarm")

    @Test fun reschedulingOnlyRegistersTheEarliestRemainingRecording() {
        val tasks = mutableListOf<Long?>()
        DesktopRecordingAlarms({ null }, {}, { null }, { 0L }, tasks::add).use { alarms ->
            alarms.schedule("rem:1", 3000L)
            alarms.schedule("sport:2", 2000L)
            alarms.schedule("live:3", 1000L)
            alarms.schedule("episode", 90_000L)
            alarms.schedule("other", 100_000L)
            assertTrue(tasks.isEmpty())
            alarms.start()
            assertEquals(90_000L, tasks.last())
            alarms.schedule("other", 80_000L)
            assertEquals(80_000L, tasks.last())
            alarms.cancel("other")
            assertEquals(90_000L, tasks.last())
            alarms.cancel("episode")
            assertNull(tasks.last())
        }
    }

    @Test fun backgroundDispatchPreservesOtherAlarmsUntilTheWindowOpens() {
        val fired = LinkedBlockingQueue<String>()
        DesktopRecordingAlarms({ null }, {}, { fired.add(it); null }, { 5000L }).use { alarms ->
            alarms.schedule("rem:1", 1000L)
            alarms.schedule("live:1", 2000L)
            alarms.schedule("sport:1", 3000L)
            alarms.schedule("episode", 4000L)
            alarms.start(onlyRecordings = true)
            assertEquals("episode", fired.poll(3, SECONDS))
            assertEquals(3, alarms.queued.value.size)
            alarms.start()
            assertEquals(listOf("rem:1", "live:1", "sport:1"), List(3) { fired.poll(3, SECONDS) })
            assertNull(fired.poll())
        }
    }

    @Test fun saveThenQuitFlushesTheTaskAndRejectsTheWrongAccountAndOldTime() {
        val path = marker()
        val actions = mutableListOf<Pair<String?, Long>>()
        var now = 0L
        fun controller(account: String) = WindowsRecordingWake(path, account, { arg, at ->
            actions.add(arg to at)
            true
        }, { now })
        controller("one").use { wake ->
            wake.update(150_000)
            wake.update(90_000)
        }
        val (arg, whenMs) = actions.single()
        assertEquals(60_000L, whenMs)
        assertTrue(assertNotNull(arg).matches(Regex("--recording-wake=[0-9a-f-]{36}")))
        controller("one").use { assertFalse(it.accept(arg)) }
        now = 61_000L
        controller("two").use { assertFalse(it.accept(arg)) }
        controller("one").use {
            assertTrue(it.accept(arg))
            it.update(90_000L)
            it.update(210_000L)
        }
        assertEquals(180_000L, actions.last().second)
        controller("one").use {
            assertFalse(it.accept(arg))
            it.update(null)
        }
        assertNull(actions.last().first)
        assertFalse(Files.exists(path))
    }

    @Test fun failedTaskLeavesTheTrayResponsible() {
        val wake = WindowsRecordingWake(marker(), "test", { _, _ -> false }, { 0L })
        wake.use { it.update(120_000L) }
        assertTrue(wake.failed)
        assertFalse(wake.covers(120_000L))
    }

    @Test fun cancellationDuringRegistrationCannotLeaveAnArmedTask() {
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val changes = mutableListOf<Boolean>()
        val path = marker()
        val wake = WindowsRecordingWake(path, "profile", { action, _ ->
            if (action != null) {
                entered.countDown()
                resume.await(3, SECONDS)
            }
            changes.add(action != null)
            true
        }, { 0L })
        wake.use {
            it.update(120_000L)
            assertTrue(entered.await(4, SECONDS))
            it.update(null)
            resume.countDown()
        }
        assertEquals(listOf(true, false), changes)
        assertFalse(wake.covers(120_000L))
        assertFalse(Files.exists(path))
    }

    @Test fun imminentStartsStayInTheTrayEvenAfterRegistration() {
        var now = 0L
        val wake = WindowsRecordingWake(marker(), "test", { _, _ -> true }, { now })
        wake.use { it.update(120_000L) }
        assertTrue(wake.covers(120_000L))
        assertFalse(wake.covers(130_000L))
        now = 95_000L
        assertFalse(wake.covers(120_000L))
    }
}
