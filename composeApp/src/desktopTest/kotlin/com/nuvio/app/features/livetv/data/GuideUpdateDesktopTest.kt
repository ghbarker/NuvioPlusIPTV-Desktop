package com.nuvio.app.features.livetv.data

import com.nuvio.app.features.livetv.db.StoreContext
import com.nuvio.app.features.livetv.model.ChannelPlacement
import com.nuvio.app.features.livetv.model.EpgAssignment
import com.nuvio.app.features.livetv.model.EpgProgram
import com.nuvio.app.features.livetv.model.EpgSource
import com.nuvio.app.features.livetv.model.LiveTvLoadReport
import com.nuvio.app.features.livetv.model.PlaylistSource
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Guide updates from start to finish: the real queue, downloads, parsers and guide database, with made-up files. */
class GuideUpdateDesktopTest {
    private val hour = 3_600_000L
    private val now = System.currentTimeMillis() / 1000 * 1000
    private val bodies = ConcurrentHashMap<String, () -> String>()
    private val downloads = ConcurrentHashMap<String, Int>()
    private lateinit var root: Path
    private lateinit var server: HttpServer
    private lateinit var base: String
    private var playlistsBefore: List<PlaylistSource> = emptyList()
    private var guidesBefore: List<EpgSource> = emptyList()

    @BeforeTest fun setUp() {
        root = Files.createTempDirectory("guide-update-test")
        LiveTvFiles.directoryForTests = root
        resetStore()
        EpgStore.initialize(StoreContext(root.resolve("databases")))
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.toString()
            downloads.merge(path, 1, Int::plus)
            val body = bodies[path]?.invoke()?.encodeToByteArray()
            exchange.sendResponseHeaders(if (body == null) 404 else 200, body?.size?.toLong() ?: -1)
            body?.let { exchange.responseBody.write(it) }
            exchange.close()
        }
        server.start()
        base = "http://127.0.0.1:${server.address.port}"
        playlistsBefore = LiveTvPreferences.currentPlaylists()
        guidesBefore = LiveTvPreferences.currentEpgSources()
        bodies["/one.m3u"] = { playlist(0 until 20) }
        bodies["/two.m3u"] = { playlist(20 until 40) }
        bodies["/guide.xml"] = { guide(0 until 40, "Fixture programme") }
        playlists(listOf("one", "two").map { PlaylistSource(it, it, "$base/$it.m3u", useEmbeddedEpg = false) })
        guides(listOf(EpgSource("guide", "Guide", "$base/guide.xml")))
        LiveTvPreferences.clearEpgOverrides()
    }

    @AfterTest fun tearDown() {
        server.stop(0)
        playlists(playlistsBefore)
        guides(guidesBefore)
        LiveTvPreferences.clearEpgOverrides()
        @Suppress("UNCHECKED_CAST")
        (field("_channels") as MutableStateFlow<List<Any>>).value = emptyList()
        resetStore()
        LiveTvFiles.directoryForTests = null
        root.toFile().deleteRecursively()
    }

    private fun resetStore() {
        val f = EpgStore::class.java.getDeclaredField("helper").apply { isAccessible = true }
        f.get(EpgStore)?.let { h -> runCatching { h.javaClass.getMethod("close").apply { isAccessible = true }.invoke(h) } }
        f.set(EpgStore, null)
    }

    private fun field(name: String): Any? = LiveTvRepository::class.java.getDeclaredField(name).apply { isAccessible = true }.get(LiveTvRepository)
    private fun playlists(list: List<PlaylistSource>) = LiveTvPreferences.updatePlaylists { list }
    private fun guides(list: List<EpgSource>) = LiveTvPreferences.updateEpgSources { list }

    private suspend fun update(request: GuideRefreshRequest) =
        withTimeout(25_000) { (field("refreshQueue") as GuideRefreshQueue).submit(request) }

    private fun channels() = LiveTvRepository.sportsChannels.value
    private fun keyOf(tvgId: String) = channels().first { it.tvgId == tvgId }.key
    private fun shows(key: String): List<EpgProgram> = EpgStore.channelRange(key, 0, Long.MAX_VALUE)
    private fun onNow(): Map<String, String> = EpgStore.range(now, now + 1, light = false, channels = null).mapValues { it.value.first().title }
    private fun report() = LiveTvLoadReport.lines.value.takeLast(30).joinToString("\n")

    private fun playlist(ids: Iterable<Int>, head: String = "") = "#EXTM3U$head\n" + ids.joinToString("") {
        "#EXTINF:-1 tvg-id=\"c$it\" group-title=\"Fixture\",Channel $it\nhttp://stream.example.invalid/channel-$it.ts\n"
    }

    private fun named(ids: Iterable<Int>) = ids.joinToString("") { "<channel id=\"c$it\"><display-name>Channel $it</display-name></channel>" }
    private fun show(channel: Int, start: Long, stop: Long, title: String): String {
        val fmt = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return "<programme channel=\"c$channel\" start=\"${fmt.format(Date(start))}\" stop=\"${fmt.format(Date(stop))}\"><title>$title</title></programme>"
    }
    private fun guide(ids: Iterable<Int>, title: String, withShows: Iterable<Int> = ids) =
        "<tv>" + named(ids) + withShows.joinToString("") { show(it, now - 60_000, now + hour, title) } + "</tv>"

    @Test fun aGuideIsDownloadedMatchedAndStored() = runBlocking {
        update(GuideRefreshRequest(forceEpg = true))
        assertEquals(40, onNow().size, report())
        assertEquals(setOf("Fixture programme"), onNow().values.toSet())
    }

    @Test fun aChannelGivenADeletedGuideIsMatchedAutomaticallyAgain() = runBlocking {
        val first = LiveTvPreferences.currentEpgSources()
        guides(first + EpgSource("other", "Other guide", "$base/other.xml"))
        bodies["/other.xml"] = { guide(0 until 40, "Other listing") }
        update(GuideRefreshRequest(forceEpg = true))
        val key = channels().first().key
        LiveTvPreferences.setEpgOverride(key, EpgAssignment("other", "c3"))
        update(GuideRefreshRequest(forceEpg = true))
        assertEquals("Other listing", onNow()[key])
        assertFalse(LiveTvRepository.guideIsGone("other"))
        guides(first)
        update(GuideRefreshRequest(download = false, rebuildChannels = true, quiet = true))
        assertTrue(LiveTvRepository.guideIsGone("other"))
        assertEquals("Fixture programme", onNow()[key], report())
    }

    @Test fun aGuidePickedForAnotherProfilesCopyIsKeptForIt() = runBlocking {
        update(GuideRefreshRequest(forceEpg = true))
        // Copies belong to a profile, guide picks to all of them: the profile in use has no such copy.
        val copy = ChannelPlacement.keyFor(channels().first().key, "custom:other-profile")
        LiveTvPreferences.setEpgOverride(copy, EpgAssignment("guide", "c7"))
        update(GuideRefreshRequest(forceEpg = true))
        assertEquals(41, onNow().size, report())
        assertTrue(shows(copy).isNotEmpty())
    }

    @Test fun aWebPageIsNotSavedOverTheChannelListOfAPlaylistWithItsOwnUserAgent() = runBlocking {
        LiveTvPreferences.updatePlaylists { list -> list.map { it.copy(userAgent = "Player/1.0") } }
        update(GuideRefreshRequest(forceEpg = true))
        bodies["/one.m3u"] = { "<!DOCTYPE html><html><head><title>Sign in</title></head><body>Sign in</body></html>" }
        update(GuideRefreshRequest(forcePlaylists = true))
        assertEquals(20, channels().count { it.sourceId == "one" }, report())
        assertTrue(LiveTvPreferences.currentPlaylists().first { it.id == "one" }.lastError.orEmpty().isNotEmpty())
    }

    /** Both playlists name the same guide link as their own; the second one has a guide time shift. */
    private fun shareTheGuide(shiftMinutes: Int) {
        bodies["/one.m3u"] = { playlist(0 until 20, " url-tvg=\"$base/guide.xml\"") }
        bodies["/two.m3u"] = { playlist(20 until 40, " url-tvg=\"$base/guide.xml\"") }
        guides(emptyList())
        LiveTvPreferences.updatePlaylists { list ->
            list.map { it.copy(useEmbeddedEpg = true, guideShiftMinutes = if (it.id == "two") shiftMinutes else 0) }
        }
    }

    @Test fun playlistsSharingABuiltInGuideEachKeepTheirOwnTimeShift() = runBlocking {
        shareTheGuide(60)
        update(GuideRefreshRequest(forceEpg = true))
        fun starts() = channels().groupBy({ it.sourceId }) { shows(it.key).single().startMs - (now - 60_000) }.mapValues { it.value.toSet() }
        assertEquals(mapOf("one" to setOf(0L), "two" to setOf(hour)), starts(), report())
        assertEquals(hour, LiveTvRepository.guideShiftMs(channels().first { it.sourceId == "two" }))
        shareTheGuide(120)
        update(GuideRefreshRequest(download = false, rebuildChannels = true, quiet = true))
        assertEquals(mapOf("one" to setOf(0L), "two" to setOf(2 * hour)), starts())
    }

    @Test fun updatingTheSecondPlaylistOfASharedGuideDownloadsTheGuideToo() = runBlocking {
        shareTheGuide(0)
        update(GuideRefreshRequest(forceEpg = true))
        val before = downloads["/guide.xml"]
        update(GuideRefreshRequest(forceIds = setOf("two")))
        assertEquals(before!! + 1, downloads["/guide.xml"])
    }

    /** 60 channels on the guide under test, and 60 more on a guide that never changes. */
    private fun twoGuides(path: String, withShows: Int, name: String) {
        bodies["/one.m3u"] = { playlist(0 until 60) }
        bodies["/two.m3u"] = { playlist(100 until 200) }
        bodies["/steady.xml"] = { guide(100 until 200, "Steady") }
        bodies[path] = { guide(0 until 60, name, 0 until withShows) }
        if (LiveTvPreferences.currentEpgSources().none { it.id == "steady" }) {
            LiveTvPreferences.updateEpgSources { it + EpgSource("steady", "Steady guide", "$base/steady.xml") }
        }
    }
    private fun titlesOfOne() = channels().filter { it.sourceId == "one" }.mapNotNull { onNow()[it.key] }

    @Test fun aGuideFileStillBeingFilledInDoesNotReplaceTheStoredListings() = runBlocking {
        twoGuides("/guide.xml", 60, "Full guide")
        update(GuideRefreshRequest(forceEpg = true))
        assertEquals(60, titlesOfOne().size, report())
        for (download in 1..2) {
            twoGuides("/guide.xml", 5, "Part $download")
            update(GuideRefreshRequest(forceEpg = true))
            // The same file again isn't another download.
            update(GuideRefreshRequest(forceEpg = true))
            assertEquals(60, titlesOfOne().size, report())
            assertEquals(setOf("Full guide"), titlesOfOne().toSet())
            assertEquals(160, onNow().size)
        }
        // A guide that really did shrink is taken on the third download in a row.
        twoGuides("/guide.xml", 5, "Part 3")
        update(GuideRefreshRequest(forceEpg = true))
        assertEquals(List(5) { "Part 3" }, titlesOfOne(), report())
    }

    @Test fun aSmallerGuideAtANewLinkIsUsedStraightAway() = runBlocking {
        twoGuides("/guide.xml", 60, "Old link")
        update(GuideRefreshRequest(forceEpg = true))
        assertEquals(60, titlesOfOne().size)
        twoGuides("/small.xml", 5, "New link")
        LiveTvRepository.updateEpg(LiveTvPreferences.currentEpgSources().first { it.id == "guide" }.copy(url = "$base/small.xml"))
        update(GuideRefreshRequest(forceEpg = true))
        assertEquals(List(5) { "New link" }, titlesOfOne(), report())
    }

    @Test fun pastShowsMoveWithAChangedGuideTimeShift() = runBlocking {
        val old = show(0, now - 5 * hour, now - 4 * hour, "Aired")
        val current = show(0, now - 60_000, now + 3 * hour, "Current")
        fun times() = shows(keyOf("c0")).filter { it.title == "Aired" }.map { Math.round((it.startMs - now) / hour.toDouble()) }
        fun shift(minutes: Int) = LiveTvPreferences.updateEpgSources { l -> l.map { it.copy(shiftMinutes = minutes) } }
        bodies["/guide.xml"] = { "<tv>" + named(0 until 40) + old + current + "</tv>" }
        update(GuideRefreshRequest(forceEpg = true))
        assertEquals(listOf(-5L), times(), report())
        // The same file, moved: listed once, at the new time.
        shift(120)
        update(GuideRefreshRequest(forceEpg = true))
        assertEquals(listOf(-3L), times())
        // The provider's file no longer has it: carried over from the stored guide, and moved.
        bodies["/guide.xml"] = { "<tv>" + named(0 until 40) + current + "</tv>" }
        shift(0)
        update(GuideRefreshRequest(forceEpg = true))
        assertEquals(listOf(-5L), times(), report())
    }

    @Test fun aChannelListedJustBeforeItsOwnShowsKeepsThem() = runBlocking {
        bodies["/guide.xml"] = {
            "<tv>" + (0 until 40).joinToString("") { named(listOf(it)) + show(it, now - 60_000, now + hour, "Own $it") } + "</tv>"
        }
        update(GuideRefreshRequest(forceEpg = true))
        assertEquals(40, onNow().size, report())
    }
}
