/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.sports.probe

import kotlin.test.Test
import kotlin.test.assertEquals

class SportsProbeHeadersTest {
    @Test fun publicHeadersReachTheDecoderWithoutForwardingCredentials() {
        assertEquals(
            mapOf("user-agent" to "Player", "referrer" to "https://example.test/",
                "http-header-fields" to "Origin: https://example.test"),
            sportsProbeHeaderOptions(mapOf(
                "user-agent" to "Player", "REFERER" to "https://example.test/",
                "origin" to "https://example.test", "Authorization" to "secret", "Cookie" to "secret",
                "X-Token" to "secret",
            )),
        )
    }

    @Test fun malformedHeadersCannotInjectOptions() {
        assertEquals(emptyMap(), sportsProbeHeaderOptions(mapOf(
            "User-Agent" to "agent\r\nInjected: value", "Referer" to "\u0000",
            "Origin" to "",
        )))
    }
}
