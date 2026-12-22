/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.features.trailer.parseTrailerCaptions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class NuTubeCaptionsTest {
    @Test fun preferredHeightChoosesBestAvailableBelowTheTarget() {
        val extractor = com.nuvio.app.features.trailer.InAppYouTubeExtractor()
        fun candidate(height: Int) = com.nuvio.app.features.trailer.StreamCandidate(
            "fixture", 0, "https://example.test/$height", 0.0, false, height, 30, "mp4")
        val formats = listOf(360, 720, 1080).map(::candidate)
        assertEquals(formats, extractor.preferVideoHeight(formats, 0))
        assertEquals(listOf(720), extractor.preferVideoHeight(formats, 900).map { it.height })
        assertEquals(listOf(360), extractor.preferVideoHeight(formats, 240).map { it.height })
    }
    @Test fun newProfilesUseTvCaptionAndUpcomingDefaultsWithoutOverwritingChoices() {
        val directory = java.nio.file.Files.createTempDirectory("nutube-defaults")
        try {
            val store = com.nuvio.app.core.storage.DesktopStorage.Store("fixture", directory.resolve("settings.properties"))
            val initial = NuTubeSettings(store)
            assertTrue(initial.captionsOn)
            assertTrue(initial.hideUpcoming)
            initial.setCaptionsOn(false)
            initial.setHideUpcoming(false)
            val restored = NuTubeSettings(store)
            assertFalse(restored.captionsOn)
            assertFalse(restored.hideUpcoming)
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
    @Test fun readsManualAndGeneratedTracksWithoutDuplicates() {
        val response = Json.parseToJsonElement("""
            {"captions":{"playerCaptionsTracklistRenderer":{"captionTracks":[
              {"baseUrl":"https://www.youtube.com/api/timedtext?a=1","languageCode":"en","name":{"runs":[{"text":"English"}]}},
              {"baseUrl":"https://www.youtube.com/api/timedtext?a=2","languageCode":"en","kind":"asr","name":{"simpleText":"English (auto)"}},
              {"baseUrl":"https://www.youtube.com/api/timedtext?a=3","languageCode":"en"},
              {"languageCode":"fr"}
            ]}}}
        """.trimIndent()).jsonObject
        val tracks = parseTrailerCaptions(response)
        assertEquals(listOf("English", "English (auto)"), tracks.map { it.label })
        assertEquals(listOf(false, true), tracks.map { it.generated })
    }

    @Test fun onlyAcceptsSecureServiceCaptionUrls() {
        val url = nuTubeCaptionUrl("https://www.youtube.com/api/timedtext?fmt=xml&v=abc")!!
        assertEquals("vtt", url.queryParameter("fmt"))
        for (bad in listOf("http://youtube.com/api/timedtext", "https://youtube.com.evil.test/api/timedtext",
            "https://user@youtube.com/api/timedtext", "https://youtube.com/watch?v=abc",
            "http://127.0.0.1/api/timedtext")) assertNull(nuTubeCaptionUrl(bad), bad)
    }

    @Test fun rejectsNonCaptionAndOversizedResponses() {
        assertTrue(validWebVtt("\uFEFFWEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHello".encodeToByteArray()))
        assertFalse(validWebVtt("<html>error</html>".encodeToByteArray()))
        assertFalse(validWebVtt(ByteArray(4 * 1024 * 1024 + 1)))
    }
}
