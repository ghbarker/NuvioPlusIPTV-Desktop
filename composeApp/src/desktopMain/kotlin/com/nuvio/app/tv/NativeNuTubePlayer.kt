/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerEngineController
import com.nuvio.app.features.player.desktop.toggleDesktopAppFullscreen
import com.nuvio.app.features.trailer.TrailerPlaybackResolver
import com.nuvio.app.features.trailer.TrailerPlaybackSource
import com.nuvio.app.features.trailer.TrailerPlaybackState
import com.nuvio.app.features.trailer.TrailerPlayer
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Uses the same native player and controls as the app's trailer playback. */
@Composable
internal fun NativeNuTubePlayer(
    videoId: String,
    modifier: Modifier = Modifier,
    initialPositionMs: Long = 0L,
    onProgress: (PlayerPlaybackSnapshot) -> Unit,
    onEnded: () -> Unit,
    onUnavailable: () -> Unit,
    onBack: () -> Unit,
    title: String = "",
    onController: (PlayerEngineController?) -> Unit = {},
) {
    val ticket by WindowsPlaybackVpn.changes.collectAsState()
    val progress by rememberUpdatedState(onProgress)
    val ended by rememberUpdatedState(onEnded)
    val unavailable by rememberUpdatedState(onUnavailable)
    val controllerChanged by rememberUpdatedState(onController)
    key(videoId, ticket) {
        val state = remember {
            TrailerPlaybackState().also {
                it.snapshot = it.snapshot.copy(positionMs = initialPositionMs.coerceAtLeast(0L))
            }
        }
        var source by remember { mutableStateOf<TrailerPlaybackSource?>(null) }
        var loading by remember { mutableStateOf(true) }
        LaunchedEffect(videoId, ticket) {
            try {
                if (!WindowsPlaybackVpn.isCurrent(ticket) || !videoId.matches(Regex("[A-Za-z0-9_-]{11}"))) {
                    unavailable()
                    return@LaunchedEffect
                }
                val resolved = TrailerPlaybackResolver.resolveFromYouTubeUrl("https://www.youtube.com/watch?v=$videoId")
                if (!WindowsPlaybackVpn.isCurrent(ticket) || resolved == null) {
                    unavailable()
                    return@LaunchedEffect
                }
                source = resolved
                loading = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                unavailable()
            }
        }
        var reportedEnd by remember { mutableStateOf(false) }
        LaunchedEffect(source, loading) {
            if (loading || source == null) return@LaunchedEffect
            try {
                // TrailerPlaybackState.controller is intentionally not Compose state.
                while (state.controller == null && state.error == null) delay(16)
                controllerChanged(state.controller)
                kotlinx.coroutines.awaitCancellation()
            } finally {
                controllerChanged(null)
            }
        }
        LaunchedEffect(state.snapshot, state.error, loading) {
            if (!loading) {
                if (state.error != null) {
                    unavailable()
                } else {
                    progress(state.snapshot)
                    if (state.snapshot.isEnded && !reportedEnd) {
                        reportedEnd = true
                        ended()
                    } else if (!state.snapshot.isEnded) {
                        reportedEnd = false
                    }
                }
            }
        }
        TrailerPlayer(
            source = source,
            sourceHeaders = com.nuvio.app.features.trailer.TrailerExtractionPlatform.defaultHeaders + mapOf("Referer" to "https://www.youtube.com/"),
            state = state,
            isLoading = loading,
            errorMessage = null,
            onRetry = null,
            modifier = modifier,
            title = title,
            onBack = onBack,
            onToggleFullscreen = { toggleDesktopAppFullscreen() },
            onEscapeFullscreen = { toggleDesktopAppFullscreen() },
        )
    }
}
