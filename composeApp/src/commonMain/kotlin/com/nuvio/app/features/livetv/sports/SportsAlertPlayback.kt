/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.sports

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Desktop adaptation of Brian's watched-game policy (homelessbrian/NuvioPlusIPTV#466).
 * Keep the last game on this tune through the feed's live-to-final transition. A station
 * change must drop it immediately, even if a new programme has not been identified yet.
 */
internal class SportsAlertPlayback {
    private class Tune(val event: String?, val otherScores: Boolean)
    private val playing = MutableStateFlow<Tune?>(null)

    fun watch(event: String?, otherScores: Boolean): () -> Unit {
        val tune = Tune(event, otherScores)
        playing.value = tune
        // The incoming player can already own this tune when the old composition leaves.
        return { playing.compareAndSet(tune, null) }
    }

    fun allows(event: String, final: Boolean): Boolean {
        val tune = playing.value ?: return true
        return tune.event != event && (final || tune.otherScores)
    }

    companion object {
        fun watchedId(channel: String?, live: String?, previous: String?, picked: Pair<String, String>?): String? {
            if (channel == null) return null
            return live ?: previous ?: picked?.takeIf { it.first == channel }?.second
        }
    }
}
