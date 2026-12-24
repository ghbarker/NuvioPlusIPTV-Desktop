package com.nuvio.app.features.livetv.record

import com.nuvio.app.features.livetv.data.LiveTvFiles
import com.nuvio.app.features.livetv.model.EpgProgram
import com.nuvio.app.features.livetv.model.LiveChannel
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

/** Recording fixes from the Windows against TV audit that the resume tests don't reach. */
class RecordingAuditFixesTest {
    private val hour = 3_600_000L
    private val now = System.currentTimeMillis()
    private lateinit var root: Path
    private val channel = LiveChannel("p|c1", "p", "Provider", "Fixture", null, null, null, "g", "Group", 1, "http://stream.example.invalid/c1.ts")

    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST")
    private fun <T> flow(owner: Any, name: String) = field(owner, name).get(owner) as MutableStateFlow<List<T>>
    private val schedules get() = flow<RecordingSchedule>(LiveTvRecordingScheduler, "_schedules")
    private val series get() = flow<SeriesRule>(LiveTvRecordingScheduler, "_series")
    private val recordings get() = flow<LiveTvRecording>(LiveTvRecorder, "_recordings")

    @BeforeTest fun setUp() {
        root = Files.createTempDirectory("recording-audit-test")
        LiveTvFiles.directoryForTests = root
        field(LiveTvRecordingScheduler, "loadedOnce").setBoolean(LiveTvRecordingScheduler, true)
        field(LiveTvRecorder, "loaded").setBoolean(LiveTvRecorder, true)
        clear()
    }

    @AfterTest fun tearDown() {
        clear()
        LiveTvFiles.directoryForTests = null
        root.toFile().deleteRecursively()
    }

    private fun clear() { schedules.value = emptyList(); series.value = emptyList(); recordings.value = emptyList() }

    private fun recording(id: String, start: Long, status: RecordingStatus = RecordingStatus.DONE) = LiveTvRecording(
        id = id, channelKey = channel.key, channelName = "Fixture", channelLogo = null, title = "Show",
        programStartMs = start, programStopMs = start + hour, startedAtMs = start, stopAtMs = start + hour,
        dir = root.resolve("none/$id").toString(), seriesId = "rule", status = status)

    @Suppress("UNCHECKED_CAST")
    private fun prepare(program: EpgProgram): Pair<RecordingSchedule?, String> {
        val method = LiveTvRecordingScheduler::class.java.declaredMethods
            .first { it.name == "prepare" && it.parameterCount == 5 }.apply { isAccessible = true }
        return method.invoke(LiveTvRecordingScheduler, channel, program, null, program.startMs, true) as Pair<RecordingSchedule?, String>
    }

    @Test fun theShowBeingRecordedIsntStartedAgain() {
        recordings.value = listOf(recording("running", now - 1000, RecordingStatus.RECORDING))
        val (schedule, message) = prepare(EpgProgram(now - 1000, now + hour, "Show"))
        assertNull(schedule)
        assertEquals("This show is already being recorded", message)
    }

    @Test fun theNextShowIsSetWhileTheLastOneStillRecords() {
        recordings.value = listOf(recording("running", now - hour, RecordingStatus.RECORDING))
        assertNotNull(prepare(EpgProgram(now - 1000, now + hour, "Next")).first)
    }

    @Test fun keepingTheNewestCountsShowsNotFiles() = runBlocking {
        series.value = listOf(SeriesRule("rule", ChannelSnapshot.of(channel), "Show", keepLast = 1))
        recordings.value = listOf(recording("new-1", now), recording("new-2", now), recording("old", now - 24 * hour))
        LiveTvRecordingScheduler::class.java.declaredMethods.first { it.name == "keepOnlyNewest" }
            .apply { isAccessible = true }.invoke(LiveTvRecordingScheduler, "rule")
        delay(700)
        assertEquals(setOf("new-1", "new-2"), recordings.value.map { it.id }.toSet())
    }

    @Test fun anEpisodeThatMovedLeavesItsOldTime() = runBlocking {
        val rule = SeriesRule("rule", ChannelSnapshot.of(channel), "Show")
        schedules.value = listOf(RecordingSchedule("moved", ChannelSnapshot.of(channel), "Show", "S1 E2", null,
            now + hour, now + 2 * hour, useCatchup = false, seriesId = "rule"))
        val other = EpgProgram(now + hour, now + 2 * hour, "Film")
        val again = EpgProgram(now + 3 * hour, now + 4 * hour, "Show", episode = "S1 E2")
        LiveTvRecordingScheduler.dropMovedAirings(rule, listOf(other, again), listOf(again), now)
        assertTrue(schedules.value.isEmpty())
    }

    @Test fun whatTheAppStopsAsItClosesIsKeptForNextTime() {
        val note = ChannelSnapshot.of(channel)
        RecordingResumeNotes.write(recording("closing", now), note)
        try {
            LiveTvRecorder.stopForShutdown("closing")
            LiveTvRecorder::class.java.declaredMethods.first { it.name == "forgetResume" }
                .apply { isAccessible = true }.invoke(LiveTvRecorder, "closing")
            assertNotNull(RecordingResumeNotes.read("closing"))
        } finally {
            field(LiveTvRecorder, "closing").setBoolean(LiveTvRecorder, false)
        }
    }

    @Test fun aChannelThatDoesntAnswerAtFirstIsTriedAgain() = runBlocking {
        val asked = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { it.use { exchange -> asked.incrementAndGet(); exchange.sendResponseHeaders(503, -1) } }
        server.start()
        var id: String? = null
        try {
            val url = "http://127.0.0.1:${server.address.port}/live.m3u8"
            val started = LiveTvRecorder.start(channel.copy(url = url), url, "Show", null, null, now, now + hour, now + hour)
            id = started.id
            delay(8_000)
            assertTrue(asked.get() >= 2, "asked ${asked.get()} times")
            assertTrue(recordings.value.first { it.id == started.id }.isRecording)
        } finally {
            id?.let { LiveTvRecorder.stop(it); delay(1_500); LiveTvRecorder.delete(it) }
            server.stop(0)
        }
    }
}
