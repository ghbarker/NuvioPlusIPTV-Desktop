package com.nuvio.app.features.livetv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.parental.ParentalControls
import com.nuvio.app.features.livetv.record.LiveTvRecorder
import com.nuvio.app.features.livetv.record.LiveTvRecording
import com.nuvio.app.features.livetv.record.openRecordings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/** [recordings] as a page may list and play them under the parental lock (see [openRecordings]). */
@Composable
internal fun rememberOpenRecordings(recordings: List<LiveTvRecording>): List<LiveTvRecording> {
    // The channel list is needed to tell which recordings are of a locked group.
    val channels by remember { LiveTvRepository.ensureLoaded(); LiveTvRepository.sportsChannels }.collectAsStateWithLifecycle()
    val settings by LiveTvPreferences.settings.collectAsStateWithLifecycle()
    val user by LiveTvPreferences.userState.collectAsStateWithLifecycle()
    val groups by ParentalControls.unlocked.collectAsStateWithLifecycle()
    val all by ParentalControls.recordingsUnlocked.collectAsStateWithLifecycle()
    LaunchedEffect(recordings, channels) { LiveTvRecorder.rememberGroups(channels) }
    return remember(recordings, channels, settings, user.lockedGroups, groups, all) {
        openRecordings(recordings, channels, settings, user.lockedGroups, all)
    }
}

/** The same lock for places that aren't pages: applies it to a list, again whenever the lock changes. */
internal fun recordingLock(): Flow<(List<LiveTvRecording>) -> List<LiveTvRecording>> = combine(
    LiveTvRepository.sportsChannels,
    LiveTvPreferences.settings,
    LiveTvPreferences.userState.map { it.lockedGroups }.distinctUntilChanged(),
    ParentalControls.unlocked,
    ParentalControls.recordingsUnlocked,
) { channels, settings, locked, _, all ->
    { recordings: List<LiveTvRecording> -> openRecordings(recordings, channels, settings, locked, all) }
}.onStart { LiveTvRepository.ensureLoaded() }
