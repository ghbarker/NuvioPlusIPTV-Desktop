/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.ondemand

import kotlin.test.*

/** An episode the provider lists twice shows once. */
class RepeatedEpisodeDesktopTest {
    private fun episode(season: Int, number: Int, id: String) = VodEpisode(season, number, id, "mp4", "Episode $number", null, null, "")

    @Test fun repeatsAreDroppedAndTheRestPutInOrder() {
        val listed = with(OnDemandRepository) {
            listOf(episode(1, 2, "b"), episode(1, 1, "a"), episode(1, 2, "b")).listedOnce()
        }
        assertEquals(listOf("a", "b"), listed.map { it.id })
    }
}
