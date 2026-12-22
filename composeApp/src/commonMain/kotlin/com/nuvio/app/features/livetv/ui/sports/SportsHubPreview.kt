/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DontMemoize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.model.EpgProgram
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.multiview.isMultiviewSupported
import com.nuvio.app.features.livetv.parental.ParentalControls
import com.nuvio.app.features.livetv.player.LiveTvCatchup
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsAutoplay
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsLive
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.sports.SportsWatchRules
import com.nuvio.app.features.livetv.sports.probe.SportsChannelChecks
import com.nuvio.app.features.profiles.ProfileRepository
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private data class CardKeyPress(val key: Key, val gameId: String, val started: TimeMark?)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.sportsGameClickable(
    gameId: String,
    onHold: (() -> Unit)?,
    onClickLabel: String? = null,
    onClick: () -> Unit,
): Modifier {
    if (onHold == null) return clickable(onClickLabel = onClickLabel, onClick = onClick)
    val holdThreshold = LocalViewConfiguration.current.longPressTimeoutMillis
    var focused by remember { mutableStateOf(false) }
    var press by remember { mutableStateOf<CardKeyPress?>(null) }
    SideEffect {
        // The featured card can change under keyboard focus when a mouse highlights a row.
        press?.takeIf { it.gameId != gameId && it.started != null }?.let { press = it.copy(started = null) }
    }
    return onFocusChanged {
        focused = it.isFocused
        if (!focused) press = null
    }.onPreviewKeyEvent { event ->
        if (!focused || (event.key != Key.Enter && event.key != Key.NumPadEnter &&
                event.key != Key.DirectionCenter && event.key != Key.Spacebar)
        ) return@onPreviewKeyEvent false
        when (event.type) {
            KeyEventType.KeyDown -> {
                if (press == null && (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed)) {
                    return@onPreviewKeyEvent false
                }
                if (press == null) press = CardKeyPress(event.key, gameId, TimeSource.Monotonic.markNow())
                true
            }
            KeyEventType.KeyUp -> {
                val pressed = press?.takeIf { it.key == event.key } ?: return@onPreviewKeyEvent false
                press = null
                // Finish on release so a newly opened game page cannot receive repeats from this hold.
                val elapsed = pressed.started?.takeIf { pressed.gameId == gameId }?.elapsedNow()
                if (elapsed != null) {
                    if (elapsed.inWholeMilliseconds >= holdThreshold) onHold() else onClick()
                }
                true
            }
            else -> false
        }
    }.combinedClickable(onClickLabel = onClickLabel, onClick = onClick, onLongClick = onHold)
}

private data class HubPreview(val gameId: String, val channel: LiveChannel)

@Composable
internal fun WindowsSportsHubPlayback(
    settings: SportsSettings,
    actions: SportsActions,
    content: @Composable ((SportsEvent) -> Unit, (SportsEvent) -> Unit, () -> Unit) -> Unit,
) {
    val prefs = LiveTvPreferences
    val repo = SportsRepository
    val screenActive = LocalScreenActive.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateAsState()
    val active = screenActive && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val currentProfile by prefs.activeProfile.collectAsStateWithLifecycle()
    val currentGeneration by prefs.activeProfileGenerationFlow.collectAsStateWithLifecycle()
    val profile = currentProfile
    val profileGeneration = currentGeneration
    val videoWindow = settings.videoWindow && isMultiviewSupported
    var preview by remember(profile, profileGeneration, screenActive, videoWindow) { mutableStateOf<HubPreview?>(null) }
    val scope = rememberCoroutineScope()
    var selectAfterPreview by remember { mutableStateOf<Job?>(null) }
    val latestScreenActive by rememberUpdatedState(screenActive)

    fun currentHub(): Boolean = latestScreenActive && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
        prefs.activeProfileGenerationFlow.value == profileGeneration &&
        prefs.activeProfile.value == profile && ProfileRepository.activeProfileId == profile

    fun mayPlay(gameId: String, channel: LiveChannel): Boolean =
        currentHub() && SportsChannelChecks.mayPreview(gameId, profile, channel)

    fun cancelSelection() {
        selectAfterPreview?.cancel()
        selectAfterPreview = null
        SportsAutoplay.cancelPendingSelection()
    }

    fun clearForExplicitAction() {
        cancelSelection()
        preview = null
    }

    fun select(game: SportsEvent) {
        if (preview == null && selectAfterPreview?.isActive != true) {
            SportsAutoplay.selectGame(game, actions)
            return
        }
        clearForExplicitAction()
        selectAfterPreview = scope.launch {
            stopSportsChannelPreview()
            if (currentHub()) SportsAutoplay.selectGame(game, actions)
        }
    }

    fun playFullscreen(eventId: String, channel: LiveChannel) {
        if (!mayPlay(eventId, channel)) return
        preview = null
        val event = repo.eventById(eventId) ?: return
        SportsLive.picked.value = channel.key to eventId
        actions.onPlay(channel, event.title)
    }

    fun hold(game: SportsEvent) {
        if (!currentHub()) return
        val current = repo.eventById(game.id) ?: return
        cancelSelection()
        if (current.state == GameState.POST) {
            val replay = heldGameReplay(current)
            if (replay == null) SportsAutoplay.openDetails(current, actions)
            else {
                preview = null
                actions.onPlayCatchup(replay.first, replay.second)
            }
            return
        }
        // Keep the Windows matcher order, including user picks, preferred groups and quality.
        val match = repo.matches.value[current.id].orEmpty().firstOrNull { mayPlay(current.id, it.channel) }
        if (match == null) {
            SportsAutoplay.openDetails(current, actions)
        } else {
            if (videoWindow && repo.settings.value.videoWindow) preview = HubPreview(current.id, match.channel)
            else playFullscreen(current.id, match.channel)
        }
    }

    val pendingPreview = preview
    val selected = if (pendingPreview != null && active) {
        val playlists by prefs.playlists.collectAsStateWithLifecycle()
        val matches by repo.matches.collectAsStateWithLifecycle()
        val user by prefs.userState.collectAsStateWithLifecycle()
        val live by prefs.settings.collectAsStateWithLifecycle()
        val unlocked by ParentalControls.unlocked.collectAsStateWithLifecycle()
        val addons by AddonRepository.uiState.collectAsStateWithLifecycle()
        val channels by LiveTvRepository.sportsDisplayChannels.collectAsStateWithLifecycle()
        val events by repo.events.collectAsStateWithLifecycle()
        val known by repo.known.collectAsStateWithLifecycle()
        remember(pendingPreview, profileGeneration, playlists, matches, user, live, unlocked, addons, channels, events, known, settings) {
            pendingPreview.takeIf { mayPlay(it.gameId, it.channel) }
        }
    } else null
    LaunchedEffect(active, pendingPreview, selected) {
        if (active && pendingPreview != null && selected == null && preview == pendingPreview) preview = null
    }
    Column(Modifier.fillMaxWidth()) {
        if (selected != null) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Leave room for the featured card, preview controls and a navigable game row.
                val videoHeight = minOf(desktopPreviewHeight(maxHeight), (maxHeight - 340.dp).coerceAtLeast(72.dp))
                SportsChannelPreview(
                    eventId = selected.gameId,
                    channel = selected.channel,
                    active = active,
                    mayPlayChannel = { mayPlay(selected.gameId, it) },
                    onFullscreen = { playFullscreen(selected.gameId, selected.channel) },
                    onClose = { preview = null },
                    modifier = Modifier.padding(horizontal = NuvioTokens.Space.s16),
                    maxVideoHeight = videoHeight,
                )
            }
        }
        // A retained pager page must invoke the current profile's and settings' handlers.
        val latestHold by rememberUpdatedState(@DontMemoize { event: SportsEvent -> hold(event) })
        val latestSelect by rememberUpdatedState(@DontMemoize { event: SportsEvent -> select(event) })
        val latestClear by rememberUpdatedState(@DontMemoize { clearForExplicitAction() })
        content(
            remember { { event -> latestHold(event) } },
            remember { { event -> latestSelect(event) } },
            remember { { latestClear() } },
        )
    }
}

private fun heldGameReplay(event: SportsEvent): Pair<LiveChannel, EpgProgram>? {
    val prefs = LiveTvPreferences
    val repo = SportsRepository
    val rules = SportsWatchRules(prefs.currentUserState(), prefs.currentSettings(), repo.settings.value,
        emptySet(), ParentalControls.unlocked.value)
    val channels = LiveTvRepository.sportsDisplayChannels.value
    val playlists = prefs.currentPlaylists()
    val now = LiveTvClock.nowMs()
    return repo.matches.value[event.id].orEmpty().firstNotNullOfOrNull { match ->
        val source = match.channel
        val current = channels.firstOrNull { it.key == source.key && it.sourceId == source.sourceId }
            ?: return@firstNotNullOfOrNull null
        if (!rules.permitsOvertime(event, current, matched = true) ||
            playlists.none { it.id == current.sourceId && it.enabled && it.importLive }
        ) return@firstNotNullOfOrNull null
        val program = catchupProgram(event, match)
        if (LiveTvCatchup.isReplayable(current, program, now)) current to program else null
    }
}
