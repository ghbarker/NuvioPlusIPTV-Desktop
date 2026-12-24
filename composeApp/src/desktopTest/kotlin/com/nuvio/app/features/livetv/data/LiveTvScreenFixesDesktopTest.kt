package com.nuvio.app.features.livetv.data

import com.nuvio.app.features.livetv.db.StoreContext
import com.nuvio.app.features.livetv.model.ChannelPlacement
import com.nuvio.app.features.livetv.model.EpgProgram
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvSettings
import com.nuvio.app.features.livetv.ui.GuideStations
import com.nuvio.stalker.StalkerClient
import com.nuvio.stalker.StalkerConfig
import com.nuvio.stalker.StalkerException
import com.nuvio.stalker.StalkerHttpResponse
import com.nuvio.stalker.StalkerTransport
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking

/** Live TV fixes brought over from the TV app: guide search, copied channels and portal lists. */
class LiveTvScreenFixesDesktopTest {
    private val hour = 3_600_000L

    private fun resetStore() {
        val f = EpgStore::class.java.getDeclaredField("helper").apply { isAccessible = true }
        f.get(EpgStore)?.let { h -> runCatching { h.javaClass.getMethod("close").apply { isAccessible = true }.invoke(h) } }
        f.set(EpgStore, null)
    }

    @Test fun guideSearchIgnoresTheCaseOfAccentedAndForeignLetters() {
        val root = Files.createTempDirectory("guide-search-test")
        resetStore()
        try {
            EpgStore.initialize(StoreContext(root))
            EpgStore.replaceAll("test", mapOf(
                "a" to listOf(EpgProgram(hour, 2 * hour, "ÉQUIPE DE FRANCE")),
                "b" to listOf(EpgProgram(hour, 2 * hour, "НОВОСТИ")),
                "c" to listOf(EpgProgram(hour, 2 * hour, "Aquipe", "xquipe")),
                "d" to listOf(EpgProgram(hour, 2 * hour, "100% Football")),
            ), emptyMap())
            fun find(word: String) = EpgStore.findByWords(0, 3 * hour, 0, listOf(word), true).map { it.first }
            assertEquals(listOf("a"), find("équipe"))
            assertEquals(listOf("b"), find("новости"))
            assertEquals(listOf("d"), find("100% foot"))
            assertEquals(emptyList(), find("100_ foot"))
        } finally {
            resetStore()
            root.toFile().deleteRecursively()
        }
    }

    private fun feed(i: Int, name: String) =
        LiveChannel("feed$i", "p$i", "Provider $i", name, null, null, null, "g$i", "USA Sports", i, "https://example.invalid/$i.ts")

    @Test fun copiedChannelsOfOneStationShareARowLikeTheOriginals() {
        val raw = listOf(feed(1, "ESPN HD"), feed(2, "ESPN FHD"), feed(3, "TNT HD"))
        val stations = GuideStations.build(raw, raw, LiveTvSettings(groupDuplicateChannels = true), raw.associate { it.sourceId to it.sourceName })
        val eligible = raw.mapTo(HashSet()) { it.key }
        val copies = raw.map { it.copy(key = ChannelPlacement.keyFor(it.key, "custom:mine")) }
        val originals = stations.rows(raw, eligible).map { it.key }
        assertEquals(2, originals.size)
        assertEquals(originals, stations.rows(copies, eligible).map { ChannelPlacement.baseKeyOf(it.key) })
    }

    private fun portal(rows: String) = StalkerClient(
        StalkerConfig("https://portal.example.test/c/", "02:00:00:00:00:01"),
        StalkerTransport { url, _ ->
            StalkerHttpResponse(200, when {
                "action=handshake" in url -> """{"js":{"token":"fixture"}}"""
                "action=get_profile" in url -> """{"js":{"id":"fixture","status":0}}"""
                else -> """{"js":{"data":[$rows]}}"""
            }, finalUrl = url)
        }, { 1_800_000_000_000L },
    )

    @Test fun oneBadPortalRowDoesNotLoseTheWholeChannelList() = runBlocking {
        val one = """{"id":"1","name":"One","cmd":"ffrt4://ch/1"}"""
        val rows = """$one,$one,{"name":"No ID","cmd":"ffrt4://ch/x"},{"id":"2","name":"Two","cmd":"ffrt4://ch/2"}"""
        assertEquals(listOf("1", "2"), portal(rows).liveChannels().map { it.id })
        assertFailsWith<StalkerException> { portal("""{"name":"No ID"}""").liveChannels() }
        Unit
    }
}
