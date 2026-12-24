/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.record

import com.nuvio.app.features.livetv.data.LiveTvFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

/** A recording cut off by the app closing is picked up once, and a catch-up save is set again. */
class RecordingResumeDesktopTest {
    private val hour = 3_600_000L
    private val now = System.currentTimeMillis()
    private lateinit var root: Path
    private val channel = ChannelSnapshot("p|c1", "p", "Fixture", null, "http://stream.example.invalid/c1.ts", emptyMap(), null)

    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST")
    private val schedules get() = field(LiveTvRecordingScheduler, "_schedules").get(LiveTvRecordingScheduler) as MutableStateFlow<List<RecordingSchedule>>

    @BeforeTest fun setUp() {
        root = Files.createTempDirectory("recording-resume-test")
        LiveTvFiles.directoryForTests = root
        field(LiveTvRecordingScheduler, "loadedOnce").setBoolean(LiveTvRecordingScheduler, true)
        field(LiveTvRecorder, "loaded").setBoolean(LiveTvRecorder, true)
        schedules.value = emptyList()
    }

    @AfterTest fun tearDown() {
        schedules.value = emptyList()
        RecordingPlatform.queuedAlarms.value.keys.forEach { runCatching { RecordingPlatform.cancelAlarm(it) } }
        LiveTvFiles.directoryForTests = null
        root.toFile().deleteRecursively()
    }

    private fun cut(id: String, fromCatchup: Boolean = false) = LiveTvRecording(
        id = id, channelKey = channel.key, channelName = "Fixture", channelLogo = null, title = "Show",
        programStartMs = now - 2 * hour, programStopMs = now - hour, startedAtMs = now - hour, stopAtMs = now + hour,
        dir = root.resolve("none/$id").toString(), fromCatchup = fromCatchup)

    private fun schedule(attempts: Int) = RecordingSchedule("s1", channel, "Show", null, null, now - 2 * hour, now - hour,
        useCatchup = true, attempts = attempts)

    @Test fun aCutOffRecordingIsHandedOutOnce() {
        RecordingResumeNotes.write(cut("r1"), channel)
        assertEquals("r1", LiveTvRecorder.takeInterrupted().single().recording.id)
        assertTrue(LiveTvRecorder.takeInterrupted().isEmpty())
    }

    @Test fun aCatchupSaveCutOffIsSetAgain() = runBlocking {
        RecordingResumeNotes.write(cut("r2", fromCatchup = true), channel)
        LiveTvRecorder.noteSchedule("r2", schedule(attempts = 0).toJson().toString())
        LiveTvRecordingScheduler.resumeInterrupted()
        val again = schedules.value.single()
        assertEquals(1, again.attempts)
        assertEquals(now - 2 * hour, again.startMs)
    }

    @Test fun aCatchupSaveOutOfTriesIsLeft() = runBlocking {
        RecordingResumeNotes.write(cut("r3", fromCatchup = true), channel, schedule(RecordingRules.MAX_TRIES).toJson().toString())
        LiveTvRecordingScheduler.resumeInterrupted()
        assertTrue(schedules.value.isEmpty())
    }
}
