/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.PlaybackObserver
import com.nuvio.app.features.player.PlayerChapter
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.skip.SkipInterval
import kotlinx.coroutines.*

internal class WindowsPlaybackObserver(private val config: HookConfig) : PlaybackObserver {
    private val events = PlaybackEvents { PlaybackHooks.enqueue(config, it) }
    private var timeout: Job? = null
    private var closed = false

    override fun sample(
        snapshot: PlayerPlaybackSnapshot, key: String, title: String, episodeTitle: String?,
        season: Int?, episode: Int?, live: Boolean, episodeMedia: Boolean, movie: Boolean,
        wantsPlay: Boolean, autoplay: Boolean, chapters: List<PlayerChapter>, intervals: List<SkipInterval>
    ) {
        if (closed) return
        val item = when {
            live -> PlayingItem(MediaKind.LIVE, key, title)
            episodeMedia -> PlayingItem(MediaKind.EPISODE, "$key/$season/$episode",
                episodeTitle ?: title, title, season, episode)
            movie -> PlayingItem(MediaKind.MOVIE, key, title)
            else -> return
        }
        if (snapshot.isEnded) {
            if (live) return // The live player can reconnect after EOF.
            events.finish(config.options.continuous && autoplay)
            if (events.waitingForEpisode && timeout == null) {
                timeout = CoroutineScope(Dispatchers.Main).launch { delay(30_000); events.stop() }
            }
            return
        }
        if (snapshot.isLoading) return
        events.update(config.options, item, snapshot.isPlaying, !wantsPlay, snapshot.positionMs,
            snapshot.durationMs, chapters, intervals)
        if (!events.waitingForEpisode) {
            timeout?.cancel()
            timeout = null
        }
    }

    override fun close() {
        closed = true
        timeout?.cancel()
        events.stop()
    }
}
