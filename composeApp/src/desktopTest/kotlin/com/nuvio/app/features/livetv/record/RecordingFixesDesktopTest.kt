/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.record

import com.nuvio.app.features.livetv.data.LiveTvDirs
import com.nuvio.app.features.livetv.data.LiveTvFiles
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

/** The real recording schedule and recorder, with made-up channels, files and a local server. */
class RecordingFixesDesktopTest {
    private val hour = 3_600_000L
    private val now = System.currentTimeMillis()
    private lateinit var root: Path
    private val channel = ChannelSnapshot("p|c1", "p", "Fixture", null, "http://stream.example.invalid/c1.ts", emptyMap(), null)

    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST")
    private fun <T> flow(owner: Any, name: String) = field(owner, name).get(owner) as MutableStateFlow<List<T>>
    private val schedules get() = flow<RecordingSchedule>(LiveTvRecordingScheduler, "_schedules")
    private val series get() = flow<SeriesRule>(LiveTvRecordingScheduler, "_series")
    private val repeats get() = flow<RepeatRule>(LiveTvRecordingScheduler, "_repeats")
    private val recordings get() = flow<LiveTvRecording>(LiveTvRecorder, "_recordings")

    @BeforeTest fun setUp() {
        root = Files.createTempDirectory("recording-fixes-test")
        LiveTvFiles.directoryForTests = root
        field(LiveTvRecordingScheduler, "loadedOnce").setBoolean(LiveTvRecordingScheduler, true)
        field(LiveTvRecorder, "loaded").setBoolean(LiveTvRecorder, true)
        clear()
    }

    @AfterTest fun tearDown() {
        clear()
        RecordingPlatform.queuedAlarms.value.keys.forEach { runCatching { RecordingPlatform.cancelAlarm(it) } }
        LiveTvFiles.directoryForTests = null
        root.toFile().deleteRecursively()
    }

    private fun clear() {
        schedules.value = emptyList(); series.value = emptyList(); repeats.value = emptyList(); recordings.value = emptyList()
    }

    private fun episode(id: String, seriesId: String? = "rule", episode: String? = "S1 E1", isNew: Boolean? = false) =
        RecordingSchedule(id, channel, "Show", episode, null, now + hour, now + 2 * hour, useCatchup = false, seriesId = seriesId,
            preMs = 0, postMs = 0, isNew = isNew, guideStartMs = now + hour)

    private fun recording(id: String, start: Long, status: RecordingStatus = RecordingStatus.DONE, keep: Boolean = false) =
        LiveTvRecording(id = id, channelKey = channel.key, channelName = "Fixture", channelLogo = null, title = "Show",
            programStartMs = start, programStopMs = start + hour, startedAtMs = start, stopAtMs = start + hour,
            dir = root.resolve("none/$id").toString(), seriesId = "rule", status = status, keepForever = keep)

    /** The schedule file can't be replaced while a folder has its name; the alarm file still can. */
    private fun blockScheduleFile() {
        LiveTvFiles.writeSmall(LiveTvDirs.STATE, "recording_schedules.json", "{}")
        val file = Files.walk(root).use { all -> all.filter { it.fileName.toString() == "recording_schedules.json" }.findFirst().get() }
        Files.delete(file)
        Files.createDirectory(file)
        Files.writeString(file.resolve("in-the-way"), "x")
    }

    private fun keptWhenNotSaved(change: () -> Unit) = runBlocking {
        val item = episode("ep")
        val rule = SeriesRule("rule", channel, "Show")
        schedules.value = listOf(item)
        series.value = listOf(rule)
        RecordingPlatform.scheduleAlarm("ep", now + hour)
        blockScheduleFile()
        change()
        delay(700)
        assertEquals(listOf(item), schedules.value)
        assertEquals(listOf(rule), series.value)
        assertEquals(now + hour, RecordingPlatform.queuedAlarms.value["ep"])
    }

    @Test fun aCancelThatCannotBeSavedKeepsTheRecording() = keptWhenNotSaved { LiveTvRecordingScheduler.cancel("ep") }
    @Test fun aCancelFromTheGuideThatCannotBeSavedKeepsTheRecording() =
        keptWhenNotSaved { LiveTvRecordingScheduler.cancel(channel.key, now + hour) }
    @Test fun aSeriesThatCannotBeRemovedKeepsItsRecordings() = keptWhenNotSaved { LiveTvRecordingScheduler.removeSeries("rule") }
    @Test fun newEpisodesOnlyThatCannotBeSavedKeepsTheRecordings() = keptWhenNotSaved { LiveTvRecordingScheduler.setNewOnly("rule", true) }
    @Test fun extraTimeThatCannotBeSavedKeepsTheOldTimes() = keptWhenNotSaved { LiveTvRecordingScheduler.setPadding("rule", 10, 10) }

    @Test fun aRepeatThatCannotBeRemovedKeepsItsRecordings() {
        val repeat = RepeatRule("again", channel, "Show", 60, 60, setOf(1))
        repeats.value = listOf(repeat)
        keptWhenNotSaved { LiveTvRecordingScheduler.removeRepeat("again"); LiveTvRecordingScheduler.removeRepeat("rule") }
        assertEquals(listOf(repeat), repeats.value)
    }

    @Test fun aSavedCancelRemovesTheRecordingItsAlarmAndRemembersTheEpisode() = runBlocking {
        schedules.value = listOf(episode("ep"))
        series.value = listOf(SeriesRule("rule", channel, "Show"))
        RecordingPlatform.scheduleAlarm("ep", now + hour)
        LiveTvRecordingScheduler.cancel("ep")
        withTimeout(5_000) { while (schedules.value.isNotEmpty() || "ep" in RecordingPlatform.queuedAlarms.value) delay(20) }
        assertEquals(listOfNotNull(RecordingRules.episodeKey("S1 E1")), series.value.single().seen)
    }

    @Test fun theNextShowWaitsWhileTheChannelStillRecordsThePreviousOne() = runBlocking {
        val next = episode("next").copy(startMs = now + 30_000)
        val previous = recording("previous", now - hour, RecordingStatus.RECORDING).copy(stopAtMs = now + 5 * 60_000)
        series.value = listOf(SeriesRule("rule", channel, "Show"))
        schedules.value = listOf(next)
        recordings.value = listOf(previous)
        withTimeout(10_000) { LiveTvRecordingScheduler.fire("next").join() }
        assertEquals(listOf(next.copy(nextTryMs = previous.stopAtMs)), schedules.value)
        assertEquals(previous.stopAtMs, RecordingPlatform.queuedAlarms.value["next"])
        assertTrue(series.value.single().seen.isEmpty(), "not recorded yet, so a repeat still counts")
    }

    private fun keepNewest(keep: Int, vararg all: LiveTvRecording): Set<String> {
        series.value = listOf(SeriesRule("rule", channel, "Show", keepLast = keep))
        recordings.value = all.toList()
        LiveTvRecordingScheduler.javaClass.getDeclaredMethod("keepOnlyNewest", String::class.java)
            .apply { isAccessible = true }.invoke(LiveTvRecordingScheduler, "rule")
        return recordings.value.map { it.id }.toSet()
    }

    @Test fun aFailedEpisodeDoesNotPushAGoodOneOut() = assertEquals(setOf("failed", "good"),
        keepNewest(1, recording("failed", now, RecordingStatus.FAILED), recording("good", now - hour), recording("old", now - 2 * hour)))

    @Test fun keepLastNeverDeletesARecordingKeptForever() = assertEquals(setOf("new", "forever"),
        keepNewest(1, recording("new", now), recording("old", now - hour), recording("forever", now - 2 * hour, keep = true)))

    // ---------------------------------------------------------------- HLS pieces that are parts of one file

    private val init = byteArrayOf(0, 0, 0, 8) + "ftyp".encodeToByteArray()
    private val first = byteArrayOf(0, 0, 0, 1) + "first".encodeToByteArray()
    private val second = byteArrayOf(0, 0, 0, 2) + "second!".encodeToByteArray()
    private val whole = init + first + second + byteArrayOf(0, 1) + "tail that is no piece".encodeToByteArray()

    private fun savedFrom(honoursRange: Boolean) = runBlocking<Unit> {
        val list = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXT-X-MAP:URI=\"all.mp4\",BYTERANGE=\"${init.size}@0\"\n" +
            "#EXTINF:6,\n#EXT-X-BYTERANGE:${first.size}@${init.size}\nall.mp4\n" +
            "#EXTINF:6,\n#EXT-X-BYTERANGE:${second.size}\nall.mp4\n#EXT-X-ENDLIST\n"
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")?.takeIf { honoursRange }?.removePrefix("bytes=")?.split('-')
            val body = when {
                exchange.requestURI.path.endsWith(".m3u8") -> list.encodeToByteArray()
                range != null -> whole.copyOfRange(range[0].toInt(), range[1].toInt() + 1)
                else -> whole
            }
            exchange.sendResponseHeaders(if (range != null) 206 else 200, body.size.toLong())
            exchange.responseBody.write(body)
            exchange.close()
        }
        server.start()
        var dir: String? = null
        try {
            val url = "http://127.0.0.1:${server.address.port}/show.m3u8"
            val saved = CompletableDeferred<ByteArray?>()
            val rec = LiveTvRecorder.start(channel.copy(url = url).toChannel(), url, "Show", null, null, now - hour, now, now + hour,
                finite = true, onFinished = { r -> saved.complete(File(r.dir, "recording.mp4").takeIf { it.isFile }?.readBytes()) })
            dir = rec.dir
            assertContentEquals(init + first + second, withTimeoutOrNull(15_000) { saved.await() }, "problem: ${recordings.value.firstOrNull()?.problem}")
        } finally {
            server.stop(0)
            dir?.let { File(it).deleteRecursively() }
        }
    }

    @Test fun eachPieceSavesOnlyItsPartOfTheFile() = savedFrom(honoursRange = true)
    @Test fun aServerThatSendsTheWholeFileStillGivesOnlyThePiece() = savedFrom(honoursRange = false)

    @Test fun lowSpaceHasToLastBeforeItStopsARecording() {
        var room = true
        val watch = LowSpaceWatch(startedAtMs = 0L) { room }
        assertFalse(watch.ranOut(5_000))
        room = false
        assertFalse(watch.ranOut(10_000))
        assertFalse(watch.ranOut(11_000), "checked every 5 seconds only")
        assertFalse(watch.ranOut(15_000))
        assertTrue(watch.ranOut(20_000))
        assertTrue(watch.ranOut(20_001))
        room = true
        assertFalse(watch.ranOut(25_000))
        room = false
        assertFalse(watch.ranOut(30_000), "room in between starts the count again")
    }
}
