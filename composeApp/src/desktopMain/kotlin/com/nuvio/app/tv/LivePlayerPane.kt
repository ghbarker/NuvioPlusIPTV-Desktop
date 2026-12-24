package com.nuvio.app.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.player.LiveTvPlayback
import com.nuvio.app.features.player.LivePane
import com.nuvio.app.features.player.PlayerLaunchStore
import com.nuvio.app.features.player.PlayerScreen
import kotlinx.coroutines.CancellationException

/**
 * The full player, placed by [modifier]: small over the Guide's preview slot, or filling the
 * window. It stays the same player in both, so the stream carries on.
 */
@Composable
internal fun LivePlayerPane(
    channel: LiveChannel,
    full: Boolean,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
    onPlaying: (String) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var launchId by remember { mutableStateOf<Long?>(null) }
    var playingKey by remember { mutableStateOf<String?>(null) }
    val stop by rememberUpdatedState(onStop)

    LaunchedEffect(channel.key) {
        // The player moved there itself: it is already playing this.
        println("DBG pane effect key=${channel.key} playing=$playingKey")
        if (channel.key == playingKey) return@LaunchedEffect
        launchId = null
        LivePane.launchId = null
        try {
            val id = LiveTvPlayback.prepareQuietly(channel, LiveTvPreferences.activeProfile.value)
            playingKey = channel.key
            LivePane.startingSession = true
            LivePane.launchId = id
            launchId = id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            NuvioToastController.show(e.message ?: channel.name)
            stop()
        }
    }
    DisposableEffect(Unit) {
        println("DBG pane composed")
        onDispose {
            println("DBG pane disposed " + Throwable().stackTrace.size)
            LivePane.launchId = null
            LivePane.full = false
            LivePane.startingSession = false
            LivePane.expand = {}
            LivePane.collapse = {}
            LivePane.playing = {}
        }
    }
    SideEffect {
        LivePane.full = full
        LivePane.expand = onExpand
        LivePane.collapse = onCollapse
        LivePane.playing = { now ->
            if (now != playingKey) {
                playingKey = now
                onPlaying(now)
            }
        }
    }

    Box(modifier.background(Color.Black)) {
        val id = launchId
        if (id != null) key(id) {
            val launch = remember { PlayerLaunchStore.get(id) }
            if (launch != null) PlayerScreen(
                profileId = launch.profileId,
                title = launch.title,
                sourceUrl = launch.sourceUrl,
                sourceAudioUrl = launch.sourceAudioUrl,
                sourceHeaders = launch.sourceHeaders,
                stalkerMediaPolicy = launch.stalkerMediaPolicy,
                sourceResponseHeaders = launch.sourceResponseHeaders,
                externalSubtitles = launch.externalSubtitles,
                streamType = launch.streamType,
                logo = launch.logo,
                poster = launch.poster,
                background = launch.background,
                streamTitle = launch.streamTitle,
                streamSubtitle = launch.streamSubtitle,
                pauseDescription = launch.pauseDescription,
                providerName = launch.providerName,
                providerAddonId = launch.providerAddonId,
                contentType = launch.contentType,
                videoId = launch.videoId,
                parentMetaId = launch.parentMetaId,
                parentMetaType = launch.parentMetaType,
                initialPositionMs = launch.initialPositionMs,
                launchId = id,
                onBack = { release -> release({ stop() }) { } },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
