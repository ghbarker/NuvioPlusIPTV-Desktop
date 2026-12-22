/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NuTubeDeArrowTest {
    @Test fun acceptsOnlyTrustedCommunityBranding() {
        val result = parseDeArrowBranding("""{
            "titles":[{"title":"Untrusted","votes":-2},{"title":"Useful title","votes":1}],
            "thumbnails":[{"timestamp":12.5,"locked":true}]
        }""")
        assertEquals("Useful title", result.title)
        assertEquals(12.5, result.thumbnailTime)
    }
    @Test fun originalAndMalformedDataFallBack() {
        assertNull(parseDeArrowBranding("""{"titles":[{"title":"Original","original":true,"votes":2}]}""").title)
        assertNull(parseDeArrowBranding("{").thumbnailTime)
    }
}
