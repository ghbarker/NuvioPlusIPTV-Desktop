/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.features.livetv.data.needsArchive
import com.nuvio.app.features.livetv.data.xtreamPastRows
import com.nuvio.app.features.livetv.data.GuideArchive
import com.nuvio.app.features.livetv.data.XtreamClient
import com.nuvio.app.features.livetv.model.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class GuideArchiveTest {
    @Test fun missingRowsAndShift() {
        val rows = xtreamPastRows("""{"epg_listings":[
            {"start_timestamp":"30","end_timestamp":"40","title":"A live game"},
            {"start_timestamp":10,"stop_timestamp":30,"title":"TmV3cw=="},
            {"start_timestamp":10,"stop_timestamp":30,"title":"duplicate"},
            {"start_timestamp":50,"stop_timestamp":40,"title":"invalid"},
            {"start_timestamp":45,"stop_timestamp":60,"title":"future"}]}""", 1000L, 5000L, 51000L)
        assertEquals(listOf("News", "A live game"), rows.map { it.title })
        assertEquals(11000L, rows.first().startMs)
        assertFalse(needsArchive(11000L, 41000L, rows))
        assertTrue(needsArchive(10000L, 41000L, rows))
        assertTrue(needsArchive(11000L, 42000L, rows))
    }
    @Test fun gapsOnly() {
        assertTrue(needsArchive(10, 50, listOf(EpgProgram(5, 20, "Before"), EpgProgram(21, 55, "After"))))
        assertFalse(needsArchive(10, 10, emptyList()))
        assertTrue(xtreamPastRows("""{"epg_listings":[null,{},{"title":"bad"}]}""", 0, 0, 5000).isEmpty())
        assertTrue(xtreamPastRows("{}", 0, 0, 5000).isEmpty())
    }

    @Test fun skipCoveredOrDisabledChannelsAndCachePastRows() = runBlocking {
        val now = LiveTvClock.nowMs()
        var calls = 0
        val client = HttpClient(MockEngine {
            calls++
            assertEquals("get_simple_data_table", it.url.parameters["action"])
            assertEquals("12", it.url.parameters["stream_id"])
            val start = now / 1000 - 3600
            val stop = now / 1000 - 600
            respond("""{"epg_listings":[{"start_timestamp":$start,"end_timestamp":$stop,"title":"A live game"}]}""")
        })
        try {
            val cache = GuideArchive(XtreamClient(client))
            val source = PlaylistSource("test", "Test", "", xtreamServer = "https://provider.invalid")
            val channel = LiveChannel("test:12","test","Test","Example",null,null,null,"g","Test",1,
                "https://provider.invalid/live/mock/mock/12.ts", catchup = CatchupInfo("xtream", null, 2))
            val from = now - 7200000
            suspend fun fetch(src: PlaylistSource, existing: List<EpgProgram> = emptyList()) =
                cache.missing(channel, src, from, now, existing)
            assertTrue(fetch(source.copy(useEmbeddedEpg = false)).isEmpty())
            assertTrue(fetch(source.copy(enabled = false)).isEmpty())
            assertTrue(fetch(source, listOf(EpgProgram(from, now, "Full coverage"))).isEmpty())
            assertEquals(0, calls)
            assertEquals("A live game", fetch(source).single().title)
            assertTrue(fetch(source, listOf(EpgProgram(now - 2000000, now, "Local data"))).isEmpty())
            assertEquals(1, calls)
        } finally {
            client.close()
        }
    }
}
