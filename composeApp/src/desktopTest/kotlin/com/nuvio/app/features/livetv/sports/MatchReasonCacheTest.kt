/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.livetv.sports

import kotlin.test.Test
import kotlin.test.assertEquals

class MatchReasonCacheTest {
    @Test fun encodedAndLegacyReasonsKeepTheirMeaning() {
        for (reason in listOf(
            MatchReason.ChannelName, MatchReason.YourPick, MatchReason.LeagueNetwork,
            MatchReason.YourChannel("ABC"), MatchReason.Guide("A\\B\u0001C"),
            MatchReason.ListedByEspn("CBS"), MatchReason.FromAddon("Game"),
            MatchReason.Video(VideoKind.REPLAY, "Game", null), MatchReason.Legacy("p")
        )) {
            assertEquals(reason, MatchReason.decode(reason.encode()))
        }
        assertEquals(MatchReason.YourPick, MatchReason.decode("Your pick"))
        assertEquals(MatchReason.LeagueNetwork, MatchReason.decode("League network"))
        assertEquals(MatchReason.ChannelName, MatchReason.decode("Channel name"))
        assertEquals(MatchReason.Legacy("unknown"), MatchReason.decode("unknown"))
    }
}
