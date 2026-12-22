/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NuTubeSponsorBlockTest {
    @Test fun filtersOtherVideosInvalidRangesAndNonSkipActions() {
        val json = """[
            {"videoID":"other","segments":[{"category":"sponsor","actionType":"skip","segment":[1,5]}]},
            {"videoID":"abcdefghijk","segments":[
                {"category":"sponsor","actionType":"skip","segment":[2.5,9]},
                {"category":"sponsor","actionType":"skip","segment":[2.5,9]},
                {"category":"intro","actionType":"skip","segment":[0,1]},
                {"category":"sponsor","actionType":"skip","segment":[9,2]},
                {"category":"sponsor","actionType":"mute","segment":[10,12]}
            ]}
        ]"""
        assertEquals(listOf(NuTubeSegment("sponsor:2500:9000", "sponsor", 2500, 9000)),
            parseNuTubeSegments(json, "abcdefghijk", setOf("sponsor")))
    }

    @Test fun malformedResponsesFailClosed() {
        assertTrue(parseNuTubeSegments("{", "abcdefghijk", setOf("sponsor")).isEmpty())
        assertTrue(parseNuTubeSegments("[]", "invalid", setOf("sponsor")).isEmpty())
    }
}
