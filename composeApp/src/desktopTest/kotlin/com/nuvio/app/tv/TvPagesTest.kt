/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
package com.nuvio.app.tv

import androidx.compose.runtime.*
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.app.LocalWindowsTvLayout
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.components.DesktopDetailHero
import com.nuvio.app.LocalTvSurface
import com.nuvio.app.TvSurface
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.TvPlaybackControls
import com.nuvio.app.features.player.TvTransport
import com.nuvio.app.features.search.TvRecentSearches
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

import com.nuvio.app.features.mdblist.repeatedCompletion
import com.nuvio.app.features.player.ExternalPlayerPlaybackRequest
import com.nuvio.app.features.tracking.TrackingScrobbleAction
import kotlin.test.*

class TvPagesTest {
    @Test
    fun onlyAConflictingStopCountsAsAlreadyWatched() {
        assertTrue(repeatedCompletion(TrackingScrobbleAction.STOP, 409))
        assertFalse(repeatedCompletion(TrackingScrobbleAction.START, 409))
        assertFalse(repeatedCompletion(TrackingScrobbleAction.STOP, 401))
        assertFalse(repeatedCompletion(TrackingScrobbleAction.STOP, null))
    }

    @Test
    fun unavailablePlayerOrUnsupportedRequestStaysInsideTheApp() {
        val request = ExternalPlayerPlaybackRequest("https://example.invalid/movie", "Movie")
        assertFalse(WindowsTv.canPlayExternally(request, "uninstalled"))
        assertFalse(WindowsTv.canPlayExternally(request.copy(sourceUrl = "bad://media"), "system"))
        assertFalse(WindowsTv.canPlayExternally(request.copy(sourceHeaders = mapOf("Referer" to "https://example.invalid")), "system"))
    }

    private fun ImageComposeScene.click(x: Float, y: Float) {
        val point = Offset(x, y)
        sendPointerEvent(PointerEventType.Press, point)
        sendPointerEvent(PointerEventType.Release, point)
        render(System.nanoTime()).close()
    }

    @Test
    fun resumeActionIsVisibleInSmallestTvWindowWithoutTheBrowsingRail() = runBlocking {
        withContext(Dispatchers.Main) {
            var plays = 0
            var height = 0
            val meta = MetaDetails("local", "series", "Northbound",
                description = "A railway crew has one winter to reopen a route through the mountains. ".repeat(4),
                releaseInfo = "2026", ageRating = "TV-PG", runtime = "47 min",
                imdbRating = "8.5", genres = listOf("Documentary", "Adventure"))
            val scene = ImageComposeScene(width = 860, height = 480, density = Density(1f)) {
                CompositionLocalProvider(LocalWindowsTvLayout provides true) {
                    com.nuvio.app.core.ui.NuvioTheme(darkTheme = true) {
                        DesktopDetailHero(
                            meta = meta, showOverallRatings = true, isMdbListActive = false,
                            playButtonLabel = "Resume S1 E3", isPrimaryPlayEnabled = true,
                            isSaved = false, isWatched = false, ratingOrder = emptyList(), onHeightChanged = { height = it },
                            heroTrailerSourceUrl = null, heroTrailerReady = false, heroTrailerMuted = true,
                            onHeroTrailerMuteToggle = {}, onPlayClick = { plays++ }, onPlayLongClick = null,
                            onShuffleClick = {}, shuffleEnabled = false, onWatchedClick = {},
                            onSaveClick = {}, onSaveLongClick = null, tvHeight = 480.dp,
                        )
                    }
                }
            }
            try {
                repeat(5) { scene.render(System.nanoTime()).close() }
                assertTrue(height in 340..480)
                scene.click(100f, height - 42f)
                assertEquals(1, plays)
            } finally { scene.close() }
        }
    }

    @Test
    fun clearHistoryDoesNotRunASearch() = runBlocking {
        withContext(Dispatchers.Main) {
            var cleared = 0
            var picked = 0
            val scene = ImageComposeScene(width = 1120, height = 640, density = Density(1f)) {
                CompositionLocalProvider(LocalTvSurface provides remember { TvSurface() }) {
                    androidx.compose.foundation.layout.Column {
                        TvRecentSearches(listOf("Pittsburgh"), { picked++ }, { error("Wrong action") }, { cleared++ })
                    }
                }
            }
            try {
                repeat(3) { scene.render(System.nanoTime()).close() }
                scene.click(1054f, 23f)
                assertEquals(1, cleared)
                assertEquals(0, picked)
                scene.click(75f, 79f)
                assertEquals(1, picked)
            } finally { scene.close() }
        }
    }

    @Test
    fun playerMoreMenuDispatchesSecondaryActionWithoutTogglingPlayback() = runBlocking {
        withContext(Dispatchers.Main) {
            var plays = 0
            var speeds = 0
            val scene = ImageComposeScene(width = 1120, height = 640, density = Density(1f)) {
                TvPlaybackControls(
                    snapshot = PlayerPlaybackSnapshot(isPlaying = true, isLoading = false),
                    position = 0L, chapters = emptyList(),
                    actions = TvTransport(back = {}, play = { plays++ }, rewind = {}, forward = {},
                        subtitles = {}, audio = {}, speed = { speeds++ }, size = {}, info = {}, lock = {}),
                    remaining = false, runtime = {}, scrub = {}, finish = {}, interact = {}, live = true,
                ) {}
            }
            try {
                repeat(3) { scene.render(System.nanoTime()).close() }
                scene.click(69f, 571f)
                // A live source without a seek window has Play, Subtitles, Audio, More.
                scene.click(255f, 571f)
                scene.render(System.nanoTime()).close()
                scene.click(69f, 511f)
                assertEquals(1, speeds)
                assertEquals(1, plays)
            } finally { scene.close() }
        }
    }
}
