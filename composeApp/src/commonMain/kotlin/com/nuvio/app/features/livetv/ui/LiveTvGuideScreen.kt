// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/commonMain/kotlin/com/nuvio/app/features/livetv/ui/LiveTvGuideScreen.kt
package com.nuvio.app.features.livetv.ui

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.ui.NuvioDesktopHorizontalScrollbar
import com.nuvio.app.core.ui.NuvioDesktopVerticalScrollbar
import com.nuvio.app.core.ui.NuvioBottomSheetActionRow
import com.nuvio.app.core.ui.onDesktopSecondaryClick
import com.nuvio.app.core.ui.onDesktopHorizontalWheel
import nuvio.composeapp.generated.resources.livetv_guide_filtered
import com.nuvio.app.features.player.AbovePreview
import com.nuvio.app.features.player.languageLabelResForCode
import androidx.compose.material.icons.outlined.FilterAlt
import com.nuvio.app.features.livetv.record.matchesGuideAiring
import com.nuvio.app.features.livetv.record.optionalGuideDetails
import com.nuvio.app.features.livetv.model.descriptionText
import com.nuvio.app.features.livetv.model.subTitle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import com.nuvio.app.guideTarget
import com.nuvio.app.tvTarget
import com.nuvio.app.tvRed
import androidx.compose.foundation.layout.BoxWithConstraints
import com.nuvio.app.LocalTvSurface
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import com.nuvio.app.features.livetv.sports.SportsDates
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioProgressBar
import nuvio.composeapp.generated.resources.livetv_search_hint
import nuvio.composeapp.generated.resources.livetv_guide_search_channels
import nuvio.composeapp.generated.resources.livetv_guide_search_shows
import nuvio.composeapp.generated.resources.livetv_guide_search_type_more
import nuvio.composeapp.generated.resources.livetv_guide_search_no_shows
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import com.nuvio.app.features.livetv.model.startingGroup
import com.nuvio.app.features.livetv.model.effectiveGuideSize
import com.nuvio.app.features.livetv.model.GuideTimeSlots
import com.nuvio.app.features.livetv.model.effectiveOpenGroup
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.model.ChannelGroup
import com.nuvio.app.features.livetv.model.EpgProgram
import com.nuvio.app.features.livetv.data.CatchupUrlBuilder
import com.nuvio.app.features.livetv.data.LiveTvTimeZones
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.GuideQuality
import com.nuvio.app.features.livetv.model.LiveTvSettings
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.model.GuideCoverage
import com.nuvio.app.features.livetv.model.GuideCoverageFilter
import com.nuvio.app.features.livetv.model.guideCoverage
import com.nuvio.app.features.livetv.model.isGuidePlaceholder
import com.nuvio.app.features.livetv.player.LiveTvCatchup
import com.nuvio.app.features.livetv.record.LiveTvRecordingScheduler
import com.nuvio.app.features.livetv.reminders.LiveTvReminders
import com.nuvio.app.features.livetv.calendar.CalendarRepository
import com.nuvio.app.features.livetv.calendar.CalendarSources
import com.nuvio.app.features.livetv.model.Reminder
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.core.ui.NuvioToastController
import kotlinx.coroutines.CancellationException
import com.nuvio.app.features.livetv.sports.SportsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.livetv_guide_check_action
import nuvio.composeapp.generated.resources.livetv_channel_open_options
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.livetv_guide
import nuvio.composeapp.generated.resources.livetv_guide_all
import nuvio.composeapp.generated.resources.livetv_guide_event_estimated_end
import nuvio.composeapp.generated.resources.livetv_guide_event_schedule
import nuvio.composeapp.generated.resources.livetv_guide_filter_empty
import nuvio.composeapp.generated.resources.livetv_guide_filter_guide_unavailable
import nuvio.composeapp.generated.resources.livetv_guide_filter_loading_guide
import nuvio.composeapp.generated.resources.livetv_guide_filter_loading_languages
import nuvio.composeapp.generated.resources.livetv_guide_filters
import nuvio.composeapp.generated.resources.livetv_guide_no_info
import nuvio.composeapp.generated.resources.livetv_guide_now
import nuvio.composeapp.generated.resources.livetv_section_catchup
import nuvio.composeapp.generated.resources.livetv_manage_groups
import nuvio.composeapp.generated.resources.livetv_rec_cancel
import nuvio.composeapp.generated.resources.livetv_rec_record
import nuvio.composeapp.generated.resources.livetv_rec_series
import nuvio.composeapp.generated.resources.livetv_rec_series_new_only
import nuvio.composeapp.generated.resources.livetv_replay
import nuvio.composeapp.generated.resources.livetv_remind_me
import nuvio.composeapp.generated.resources.livetv_find_in_nuvio
import nuvio.composeapp.generated.resources.livetv_fix_match
import nuvio.composeapp.generated.resources.livetv_fix_match_guide_scope
import nuvio.composeapp.generated.resources.livetv_find_in_nuvio_finding
import nuvio.composeapp.generated.resources.livetv_find_in_nuvio_pick
import nuvio.composeapp.generated.resources.livetv_reminder_set
import nuvio.composeapp.generated.resources.livetv_ui_groups
import nuvio.composeapp.generated.resources.livetv_watch_from_start
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private val ChannelColumnWidth = 92.dp
private val RowGap = 6.dp
private val HourWidth = 240.dp
private const val HOUR_MS = 60L * 60L * 1000L
private const val SLOT_MS = 30L * 60L * 1000L

internal fun modernGuideHalfHourWidth(timelineWidth: Dp, slots: Int): Dp {
    if (timelineWidth <= 0.dp) return 165.dp
    val count = GuideTimeSlots.normalize(slots)
    return if (count == GuideTimeSlots.AUTO) (timelineWidth / 6.5f).coerceIn(102.dp, 195.dp)
    else timelineWidth / count
}

// Round positions on the same axis as the programme cells. Rounding each slot separately
// shifts the ruler away from the listings as the user scrolls through the day.
internal fun guideTickWidthPx(elapsed: Long, pxPerMs: Float): Int =
    ((elapsed + SLOT_MS) * pxPerMs).roundToInt() - (elapsed * pxPerMs).roundToInt()

/** [show] as the guide lists it now: an update can replace it with another that starts at the same time. */
internal fun currentListing(show: EpgProgram?, shows: List<EpgProgram>): EpgProgram? =
    if (show == null) null else shows.firstOrNull { it.startMs == show.startMs } ?: show

/**
 * The local half hour at or before [t]. Half hours since 1970 are local ones only where the clock is a whole
 * number of half hours from UTC: in Nepal and the Chatham Islands they fall on :15 and :45.
 */
internal fun guideSlot(t: Long): Long {
    val offset = LiveTvTimeZones.offsetMs(LiveTvTimeZones.SYSTEM, t)
    return (t + offset).floorDiv(SLOT_MS) * SLOT_MS - offset
}

/** As in the TV Guide, keep the live marker in view even for very long broadcasts. */
internal fun guideLiveSlot(now: Long, showStart: Long?, visibleMinutes: Int): Long {
    val current = guideSlot(now)
    val earliest = now - (visibleMinutes - 15).coerceAtLeast(0) * 60_000L
    val first = guideSlot(earliest + SLOT_MS - 1)
    val start = guideSlot(showStart ?: now)
    return start.coerceIn(maxOf(current - 2 * HOUR_MS, first).coerceAtMost(current), current)
}

/**
 * The TV guide: a time grid, channels down the side, hours across. Tap a show for its details,
 * a channel's logo to play it; "Now" jumps the grid back to the current time.
 */
@Composable
fun LiveTvGuideScreen(
    onBack: () -> Unit,
    onPlayChannel: (LiveChannel, nowTitle: String?) -> Unit,
    modifier: Modifier = Modifier,
    /** Replay a show from the provider's catch-up (a past show, or the one on now from its start). */
    onPlayCatchup: (LiveChannel, EpgProgram) -> Unit = { _, _ -> },
    /** Find in Nuvio: the show's movie or series page ("movie"/"series", TMDB id, name). */
    onOpenTitle: ((type: String, tmdbId: Int, title: String) -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        GuideGrid(maxWidth, onBack, onPlayChannel, onPlayCatchup, onOpenTitle)
    }
}

@Composable
private fun GuideGrid(
    available: Dp,
    onBack: () -> Unit,
    onPlayChannel: (LiveChannel, String?) -> Unit,
    onPlayCatchup: (LiveChannel, EpgProgram) -> Unit,
    onOpenTitle: ((String, Int, String) -> Unit)?,
) {
    val tokens = MaterialTheme.nuvio
    val state by remember {
        LiveTvRepository.ensureLoaded()
        LiveTvViewState.list
    }.collectAsStateWithLifecycle()
    val generation by LiveTvRepository.guideGeneration.collectAsStateWithLifecycle()
    val settings by LiveTvPreferences.settings.collectAsStateWithLifecycle()
    val now by produceState(LiveTvClock.nowMs()) {
        while (true) { value = LiveTvClock.nowMs(); delay(30_000) }
    }
    val playlists by LiveTvPreferences.playlists.collectAsStateWithLifecycle()
    val renameSources = remember(playlists) { playlists.associateBy { it.id } }
    val savedPlaylist by PlaylistFilter.selected.collectAsStateWithLifecycle()
    val allSections = remember(state.sections) { state.sections.filter { it.channels.isNotEmpty() } }
    val playlistGroupCounts = remember(allSections, playlists) {
        playlists.mapNotNull { p ->
            val n = allSections.count { it.group.sourceId == p.id }
            if (n > 0) p to n else null
        }
    }
    val playlistChoices = playlistGroupCounts.map { (p, n) -> PlaylistChoice(p.id, p.name, pluralStringResource(Res.plurals.livetv_ui_groups, n, n)) }
    val playlistId = PlaylistFilter.effective(savedPlaylist, playlistChoices.map { it.id })
    // Playlists with nothing in the guide because they're hidden: shown dimmed in the menu (not ones whose groups are only locked).
    val hiddenPlaylists = rememberHiddenPlaylists(playlists, remember(state.sections) { state.sections.mapNotNullTo(HashSet()) { it.group.sourceId } })
    val sections = remember(allSections, playlistId) {
        if (playlistId == null) allSections else allSections.filter { it.group.sourceId == null || it.group.sourceId == playlistId }
    }
    // Saved, so backing out of a channel returns to the same group and spot in the guide.
    // The column also lists locked groups (no channels until the PIN is entered).
    val columnSections = remember(state.sections, playlistId) {
        state.sections.filter { (it.channels.isNotEmpty() || it.group.locked) &&
            (playlistId == null || it.group.sourceId == null || it.group.sourceId == playlistId) }
    }
    var unlockGroup by remember { mutableStateOf<ChannelGroup?>(null) }
    val profile by LiveTvPreferences.activeProfile.collectAsStateWithLifecycle()
    val profileGeneration by LiveTvPreferences.activeProfileGenerationFlow.collectAsStateWithLifecycle()
    val tv = LocalTvSurface.current
    val windowed = tv != null
    val desktopGuide = windowed && com.nuvio.app.isWindows
    val openingGroup = settings.effectiveOpenGroup
    val allowAll = settings.showAllChannelsGroup || sections.isEmpty()
    var groupChoice by rememberSaveable(profile, openingGroup) {
        mutableStateOf(settings.startingGroup(LiveTvPreferences.currentUserState().lastGroupId))
    }
    val selectedGroupId = if (sections.isEmpty()) ChannelGroup.ALL else
        groupChoice.takeUnless { it == ChannelGroup.ALL && !allowAll }
    fun selectGroup(id: String) {
        groupChoice = id
        if (openingGroup == "LAST") LiveTvPreferences.setLastGroup(id)
    }
    val selected = sections.firstOrNull { it.group.id == selectedGroupId } ?: sections.firstOrNull()
    val currentGroup = if (selectedGroupId == ChannelGroup.ALL) ChannelGroup.ALL else selected?.group?.id
    val openingPosition = remember(tv, desktopGuide, profileGeneration, playlistId, openingGroup) {
        tv?.guidePosition.takeIf { desktopGuide }
    }
    val restoredPosition = openingPosition?.takeIf { it.matches(profileGeneration, playlistId, openingGroup, currentGroup) }
    unlockGroup?.let { g -> AbovePreview({ unlockGroup = null }) {
        UnlockGroupDialog(g.id, g.title, onDismiss = { unlockGroup = null }, onUnlocked = { selectGroup(g.id) })
    } }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // Back from search: closes it, back to the group you were in (not out of Live TV).
    com.nuvio.app.core.ui.PlatformBackHandler(enabled = searching) { searching = false; query = "" }
    val playlistChannels = remember(state.visible, playlistId) {
        if (playlistId == null) state.visible else state.visible.filter { it.sourceId == playlistId }
    }
    // Search: channels by name, or every airing of a show in the guide.
    var searchShows by rememberSaveable { mutableStateOf(false) }
    val eligibleChannels = when {
        searching && query.isNotBlank() -> remember(playlistChannels, query) { LiveTvViewState.search(playlistChannels, query) }
        selectedGroupId == ChannelGroup.ALL -> remember(state, playlistChannels) { state.guideRows(playlistChannels) }
        else -> selected?.channels.orEmpty()
    }

    var showFilters by rememberSaveable { mutableStateOf(false) }
    val filterSelection by LiveTvGuideFilters.selection.collectAsStateWithLifecycle()
    val (language, includeUnknown, coverageFilter) = filterSelection
    val languageActive = language != null || !includeUnknown
    val coverageActive = coverageFilter != GuideCoverageFilter.ALL
    val rawChannels by LiveTvRepository.channels.collectAsStateWithLifecycle()
    val languagesByKey = rememberGuideChannelLanguages(rawChannels, state, enabled = showFilters || languageActive)
    val languageChannels = remember(eligibleChannels, languagesByKey, language, includeUnknown) {
        if (!languageActive) eligibleChannels else languagesByKey?.let { known ->
            eligibleChannels.filter { channel ->
                val labels = known[channel.key]
                if (labels == null) includeUnknown else language == null || language in labels
            }
        }.orEmpty()
    }

    // Keep each page bounded, even with a week of future programmes available.
    var tab by rememberSaveable(profile, settings.openLiveTvTab) {
        mutableStateOf(TvGuideTab.opening(settings.openLiveTvTab, LiveTvPreferences.lastLiveTvTab(profile)))
    }
    val channelsOnly = windowed && tab == TvGuideTab.Channels
    val showBadges = !windowed || settings.showGuideChannelBadges
    if (windowed) LaunchedEffect(profile, tab) { LiveTvPreferences.setLastLiveTvTab(tab.id, profile) }
    val pastHours = settings.epgPastHours.coerceAtLeast(1)
    val futureDays = if (windowed) settings.epgFutureDays.coerceAtLeast(1) else 1
    var offsetDays by rememberSaveable(futureDays) { mutableStateOf(0) }
    val page = offsetDays.coerceIn(0, futureDays - 1)
    val listingPage = if (channelsOnly) 0 else page
    val today = remember(now / HOUR_MS) { guideSlot(now) }
    val guideStart = today - pastHours * HOUR_MS
    val gridStart = if (listingPage == 0) guideStart else today + listingPage * 24 * HOUR_MS
    val gridEnd = today + (listingPage + 1) * 24 * HOUR_MS
    val listState = rememberLazyListState()
    val hScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var restoredViewport by rememberSaveable(profileGeneration) { mutableStateOf(false) }

    // Coverage only needs a classification per channel. Read a bounded batch at a time
    // instead of retaining a day of programmes for every channel in a large playlist.
    val coverageStart = remember(today, coverageActive) { now }
    val status by LiveTvRepository.status.collectAsStateWithLifecycle()
    val canCheckCoverage = coverageActive && status.loadedOnce && !status.loading
    // Keep the last completed classification while this same view refreshes. Only
    // currently visible channels participate, including after a lock or playlist edit.
    var coverageByKey by remember(profileGeneration, selectedGroupId, playlistId, filterSelection, query, searching) {
        mutableStateOf<Map<String, GuideCoverage>?>(null)
    }
    var guideReadFailed by remember(canCheckCoverage, languageChannels, rawChannels, generation, coverageStart) {
        mutableStateOf(false)
    }
    LaunchedEffect(profileGeneration, selectedGroupId, playlistId, filterSelection, query, searching, canCheckCoverage, languageChannels, rawChannels, generation, coverageStart) {
        if (canCheckCoverage) {
            try {
                coverageByKey = withContext(Dispatchers.Default) {
                    val originals = rawChannels.associateBy { it.key }
                    val end = coverageStart + 24 * HOUR_MS
                    val coverage = HashMap<String, GuideCoverage>(languageChannels.size)
                    for (batch in languageChannels.chunked(150)) {
                        val listings = LiveTvRepository.guideCoverageListings(batch.map { it.key }, coverageStart, end)
                        for (channel in batch) {
                            coverage[channel.key] = guideCoverage(
                                originals[channel.key] ?: channel, listings[channel.key].orEmpty(), coverageStart, end,
                            )
                        }
                    }
                    coverage
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                guideReadFailed = true
            }
        }
    }
    val channels = remember(languageChannels, coverageByKey, coverageFilter) {
        val desired = coverageFilter.coverage
        if (desired == null) languageChannels else coverageByKey?.let { coverage ->
            languageChannels.filter { coverage[it.key] == desired }
        }.orEmpty()
    }

    var nearby by remember(channels, generation, gridStart, gridEnd) {
        mutableStateOf<List<LiveChannel>>(emptyList())
    }
    // Keep the previous frame during a same-profile Guide refresh. A profile change
    // must also invalidate in-flight reads, even when channel keys are identical.
    var cachedPrograms by remember(profileGeneration, windowed, listingPage) { mutableStateOf<Map<String, List<EpgProgram>>>(emptyMap()) }
    var cachedWindow by remember(profileGeneration, windowed, listingPage) { mutableStateOf<WindowsGuideReadWindow?>(null) }
    var guideReadComplete by remember(profileGeneration, channels, generation, gridStart, windowed) { mutableStateOf(false) }
    var archivePrograms by remember(profileGeneration, playlists, channels, generation, gridStart, windowed) {
        mutableStateOf<Map<String, List<EpgProgram>>>(emptyMap())
    }
    val programs = remember(cachedPrograms, archivePrograms) {
        if (archivePrograms.isEmpty()) cachedPrograms else cachedPrograms.toMutableMap().apply {
            archivePrograms.forEach { (key, rows) -> this[key] = mergeGuideArchiveRows(this[key].orEmpty(), rows) }
        }
    }
    // Derived entries stay outside the provider cache and the guide coverage filters.
    val sportsEvents by SportsRepository.events.collectAsStateWithLifecycle()
    val sportsMatches by SportsRepository.matches.collectAsStateWithLifecycle()
    val userState by LiveTvPreferences.userState.collectAsStateWithLifecycle()
    val manualAssignments = userState.epgOverrides.keys
    val playlistUpdated = remember(playlists) { playlists.associate { it.id to it.lastUpdatedMs } }
    var scheduledPrograms by remember(channels, rawChannels, manualAssignments, playlistUpdated, generation) {
        mutableStateOf<Map<String, EpgProgram>>(emptyMap())
    }
    LaunchedEffect(nearby, rawChannels, sportsEvents, sportsMatches, manualAssignments, playlistUpdated, generation, now / SLOT_MS) {
        scheduledPrograms = try {
            withContext(Dispatchers.Default) {
                if (nearby.isEmpty()) return@withContext emptyMap()
                val needed = nearby.mapTo(HashSet()) { it.key }
                val rawByKey = rawChannels.asSequence().filter { it.key in needed }.associateBy { it.key }
                val guideChannels = nearby.map { rawByKey[it.key] ?: it }
                val candidates = EventGuidePrograms.forGuide(
                    guideChannels, sportsEvents, sportsMatches, manualAssignments, now, playlistUpdated,
                )
                val candidateChannels = guideChannels.filter { it.key in candidates }
                buildMap {
                    for (batch in candidateChannels.chunked(150)) {
                        val events = batch.map { candidates.getValue(it.key) }
                        // The grid's light read omits descriptions. Check the full stored rows
                        // before replacing a channel-name block that could be a real listing.
                        val listings = LiveTvRepository.guideCoverageListings(
                            batch.map { it.key }, events.minOf { it.startMs }, events.maxOf { it.stopMs },
                        )
                        for ((index, channel) in batch.withIndex()) {
                            val event = events[index]
                            val hasListing = listings[channel.key].orEmpty().any {
                                it.startMs < event.stopMs && it.stopMs > event.startMs && !isGuidePlaceholder(it, channel)
                            }
                            if (!hasListing) put(channel.key, event)
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyMap()
        }
    }
    var detail by remember { mutableStateOf<Pair<LiveChannel, EpgProgram>?>(null) }
    var stationActions by remember(profileGeneration, selectedGroupId, playlistId) { mutableStateOf<LiveChannel?>(null) }
    var stationToCheck by remember { mutableStateOf<LiveChannel?>(null) }
    LaunchedEffect(scheduledPrograms, programs, guideReadComplete, now) {
        val (channel, open) = detail ?: return@LaunchedEffect
        if (open.eventScheduleEstimatedEnd != null &&
            (!guideReadComplete || open.stopMs <= now || scheduledPrograms[channel.key] != open ||
                open !in EventGuidePrograms.merge(channel, programs[channel.key].orEmpty(), open))
        ) detail = null
    }

    // The TV Guide gives roughly a quarter of the grid to station identities and
    // fits about three hours of programmes beside them. Keep the same shape on resize.
    val groupsVisible = windowed && !searching
    val gridWidth = available - if (groupsVisible) WindowsGuideGroupsWidth else 0.dp
    val stationWidth = when {
        !windowed -> ChannelColumnWidth
        settings.detailedGuideRows -> (gridWidth * .34f).coerceIn(210.dp, 420.dp)
        settings.effectiveGuideSize == "XLARGE" -> (gridWidth * .32f).coerceIn(224.dp, 396.dp)
        settings.effectiveGuideSize == "LARGE" -> (gridWidth * .30f).coerceIn(206.dp, 372.dp)
        else -> (gridWidth * .26f).coerceIn(186.dp, 330.dp)
    }
    val hourWidth = if (windowed) modernGuideHalfHourWidth(gridWidth - stationWidth, settings.guideTimeSlots) * 2 else HourWidth
    // Same font ratios as TV's Classic guide. Keep the user's OS scale and
    // the horizontal timeline's pixel coordinates independent of text size.
    val guideScale = when (settings.effectiveGuideSize) {
        "COMPACT" -> .93f
        "LARGE" -> 1.2f
        "XLARGE" -> 1.4f
        else -> 1f
    }
    val guideDensity = remember(density, guideScale) {
        androidx.compose.ui.unit.Density(density.density, density.fontScale * guideScale)
    }
    val rowHeight = when {
        settings.detailedGuideRows -> 88.dp
        settings.effectiveGuideSize == "COMPACT" && !settings.twoLineChannelNames -> 52.dp
        else -> 64.dp
    } * guideScale.coerceAtLeast(1f)
    val rulerHeight = if (windowed) 8.dp + 34.dp * density.fontScale.coerceAtLeast(1f) else 34.dp
    var lastHourWidth by rememberSaveable { mutableStateOf(hourWidth.value) }
    LaunchedEffect(hourWidth) {
        if (windowed && lastHourWidth != hourWidth.value) {
            val newOffset = (hScroll.value * (hourWidth.value / lastHourWidth)).roundToInt()
            // Wait for the wider ruler and cells to lay out before ScrollState clamps the new position.
            withFrameNanos { }
            hScroll.scrollTo(newOffset)
            lastHourWidth = hourWidth.value
        }
    }
    fun pxPerMs(): Float = with(density) { hourWidth.toPx() } / HOUR_MS
    val timelineWidth = (gridWidth - stationWidth - 9.dp).coerceAtLeast(0.dp)
    val timelineDuration = (with(density) { timelineWidth.toPx() } / pxPerMs()).toLong()
    val restoredPage = restoredPosition?.page(today, pastHours * HOUR_MS, futureDays)
    val restoring = desktopGuide && !restoredViewport && restoredPosition != null
    val readResumeTime = restoredPosition?.time?.takeIf { restoring && restoredPage == page }
    var jumpedToNow by rememberSaveable { mutableStateOf(false) }
    var lastPage by rememberSaveable { mutableStateOf(0) }

    LaunchedEffect(desktopGuide, restoring, restoredPosition, restoredPage, channels.isNotEmpty(), channelsOnly, searching, page) {
        val saved = restoredPosition ?: return@LaunchedEffect
        if (!restoring || channels.isEmpty() || searching) return@LaunchedEffect
        if (!channelsOnly && restoredPage != null && page != restoredPage) {
            offsetDays = restoredPage
            return@LaunchedEffect
        }
        val first = saved.firstRow(channels.map { it.key })
        val inset = saved.firstOffset.takeIf { channels[first].key == saved.firstChannel } ?: 0
        listState.scrollToItem(first, inset)
        if (!channelsOnly && saved.time != null && restoredPage == page) {
            // ScrollState initially has no measured width. Wait once before
            // restoring so the first layout cannot clamp the saved coordinate.
            snapshotFlow { hScroll.maxValue }.first { it != Int.MAX_VALUE }
            hScroll.scrollTo(((saved.time - gridStart) * pxPerMs()).roundToInt().coerceAtLeast(0))
            jumpedToNow = true
            lastPage = page
        }
        restoredViewport = true
    }

    LaunchedEffect(profileGeneration, channels, generation, gridStart, gridEnd, windowed, desktopGuide,
        channelsOnly, timelineDuration, density, hourWidth, page, readResumeTime) {
        var cache = emptyMap<String, List<EpgProgram>>()
        var previousWindow: WindowsGuideReadWindow? = null
        snapshotFlow {
            val first = listState.firstVisibleItemIndex
            val info = listState.layoutInfo.visibleItemsInfo
            val rows = if (windowed) guidePage(first, info.size, channels.size)
                else guideRowWindow(first, info.lastOrNull()?.index ?: first + 9, channels.size)
            val window = if (desktopGuide) {
                val viewportStart = when {
                    channelsOnly -> now
                    readResumeTime != null -> readResumeTime
                    lastPage != page && page > 0 -> gridStart
                    !jumpedToNow && page == 0 -> now
                    else -> gridStart + (hScroll.value / pxPerMs()).toLong()
                }
                windowsGuideReadWindow(gridStart, gridEnd, viewportStart, timelineDuration)
            } else WindowsGuideReadWindow(gridStart, gridEnd)
            rows to window
        }.distinctUntilChanged().collectLatest { (range, window) ->
            val pageChannels = range.map { channels[it] }
            val keys = pageChannels.map { it.key }
            if (previousWindow != window) cache = emptyMap()
            val missing = keys.filterNot(cache::containsKey)
            val loaded = if (missing.isEmpty()) emptyMap() else LiveTvRepository.programsIn(missing, window.start, window.end)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            previousWindow = window
            cache = keys.associateWith { cache[it] ?: loaded[it].orEmpty() }
            cachedPrograms = cache
            cachedWindow = window
            nearby = pageChannels
            archivePrograms = archivePrograms.filterKeys { it in cache }
            guideReadComplete = true
        }
    }

    fun livePosition(): Int {
        val width = listState.layoutInfo.viewportSize.width - with(density) { stationWidth.toPx() }
        val key = channels.getOrNull(listState.firstVisibleItemIndex)?.key
        val live = programs[key]?.firstOrNull { it.isLive(now) }
        val time = if (windowed) guideLiveSlot(now, live?.startMs, (width / pxPerMs() / 60_000).toInt())
            else now - 15 * 60_000L
        return ((time - gridStart).coerceAtLeast(0) * pxPerMs()).toInt()
    }
    fun jumpToNow() {
        if (page != 0) {
            offsetDays = 0
            return
        }
        scope.launch {
            hScroll.animateScrollTo(livePosition())
        }
    }
    // Jump to now only on first open; coming back from a channel keeps the guide where it was.
    LaunchedEffect(page, channelsOnly, guideReadComplete, channels.isNotEmpty(), restoring) {
        if (channelsOnly || restoring) return@LaunchedEffect
        if (!jumpedToNow || lastPage != page) {
            if (page == 0 && windowed && (!guideReadComplete || channels.isEmpty())) return@LaunchedEffect
            hScroll.scrollTo(if (page == 0) livePosition() else 0)
            jumpedToNow = true
            lastPage = page
        }
    }

    var cursor by remember(profileGeneration, playlistId, currentGroup, listingPage, windowed) {
        mutableStateOf<Pair<LiveChannel, EpgProgram?>?>(null)
    }
    var selectionRestored by rememberSaveable(profileGeneration) { mutableStateOf(false) }
    LaunchedEffect(restoredViewport, restoredPosition, guideReadComplete, cachedWindow, channels, programs) {
        val saved = restoredPosition ?: return@LaunchedEffect
        if (!restoredViewport || selectionRestored || !guideReadComplete || searching) return@LaunchedEffect
        if (!channelsOnly && saved.time != null && restoredPage == page &&
            cachedWindow?.let { saved.time in it.start until it.end } != true) return@LaunchedEffect
        if (cursor == null) {
            channels.firstOrNull { it.key == saved.channel }?.let { channel ->
                cursor = channel to programs[channel.key]?.firstOrNull { it.startMs == saved.programStart }
            }
        }
        selectionRestored = true
    }
    LaunchedEffect(tv, desktopGuide, profileGeneration, playlistId, openingGroup, currentGroup, searching, channels,
        channelsOnly, listingPage, gridStart, hourWidth, density, restoring) {
        if (tv == null || !desktopGuide || restoring || searching || channels.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            if (!channelsOnly && (!jumpedToNow || lastPage != page)) return@snapshotFlow null
            val info = listState.layoutInfo.visibleItemsInfo
            val row = listState.firstVisibleItemIndex
            val first = channels.getOrNull(row)?.takeIf { channel -> info.any { it.index == row && it.key == channel.key } }
                ?: return@snapshotFlow null
            val focused = cursor?.takeIf { (channel) -> info.any { it.key == channel.key } }
            WindowsGuidePosition(
                profileGeneration, playlistId, openingGroup, currentGroup,
                first.key, listState.firstVisibleItemScrollOffset, focused?.first?.key, focused?.second?.startMs,
                if (channelsOnly) null else gridStart + (hScroll.value / pxPerMs()).toLong(),
            )
        }.collect { position ->
            if (position == null || profileGeneration != LiveTvPreferences.activeProfileGenerationFlow.value) return@collect
            val prior = tv.guidePosition
            tv.guidePosition = if (channelsOnly && prior?.matches(profileGeneration, playlistId, openingGroup, currentGroup) == true) {
                position.copy(time = prior.time)
            } else position
        }
    }

    val archives = remember(profileGeneration, generation, playlists) {
        com.nuvio.app.features.livetv.data.GuideArchive()
    }
    LaunchedEffect(profileGeneration, channels, gridStart, gridEnd, generation, now / HOUR_MS, archives, windowed,
        manualAssignments, channelsOnly, hourWidth, stationWidth, density) {
        if (channelsOnly) return@LaunchedEffect
        snapshotFlow {
            val rows = listState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                channels.getOrNull(info.index)?.takeIf { it.key == info.key }
            }
            val offset = (hScroll.value / pxPerMs()).toLong()
            val width = (listState.layoutInfo.viewportSize.width - with(density) { stationWidth.toPx() }).coerceAtLeast(0f)
            Triple(rows, (gridStart + offset) to minOf(gridEnd, gridStart + offset + (width / pxPerMs()).toLong()),
                hScroll.isScrollInProgress || listState.isScrollInProgress || !jumpedToNow)
        }.distinctUntilChanged().collectLatest { (visible, window, moving) ->
            if (moving || window.first >= minOf(window.second, LiveTvClock.nowMs())) return@collectLatest
            val xtreamSources = if (!windowed || window.first >= LiveTvClock.nowMs() - SLOT_MS) emptyMap() else playlists.filter {
                it.liveEnabled && it.isXtream && it.useEmbeddedEpg
            }.associateBy { it.id }
            val requestable = visible.filter {
                it.catchup != null && it.sourceId in xtreamSources && it.key !in manualAssignments && it.stalker == null
            }
            val keys = visible.filter { it.stalker != null || it in requestable }.map { it.key }
            if (keys.isEmpty()) return@collectLatest
            // Render the existing cache first. Only missing historical data of on-screen rows uses the portal API.
            val cached = LiveTvRepository.programsIn(keys, window.first, window.second)
            for (channel in visible.filter { it.stalker != null }) {
                val rows = cached[channel.key].orEmpty()
                val current = LiveTvRepository.channels.value.firstOrNull { it.key == channel.key }
                if (rows.isNotEmpty() && current?.stalker?.sourceIdentity == channel.stalker?.sourceIdentity && LiveTvRepository.isCurrentStalkerChannel(channel)) {
                    archivePrograms = archivePrograms + (channel.key to mergeGuideArchiveRows(archivePrograms[channel.key].orEmpty(), rows))
                }
            }
            val needed = archiveChannelsForViewport(visible, window.first, window.second, LiveTvClock.nowMs(), cached)
            for (channel in needed) {
                val history = LiveTvRepository.channelSchedule(channel.key, window.first, window.second)
                val current = LiveTvRepository.channels.value.firstOrNull { it.key == channel.key }
                if (current?.stalker?.sourceIdentity == channel.stalker?.sourceIdentity && LiveTvRepository.isCurrentStalkerChannel(channel)) {
                    archivePrograms = archivePrograms + (channel.key to mergeGuideArchiveRows(archivePrograms[channel.key].orEmpty(), history))
                    detail?.takeIf { it.first.key == channel.key }?.let { open ->
                        history.firstOrNull { it.startMs == open.second.startMs }?.let { detail = channel to it }
                    }
                }
            }
            for (channel in requestable) {
                val source = xtreamSources.getValue(channel.sourceId)
                val rows = archives.missing(channel, source, window.first, window.second, cached[channel.key].orEmpty())
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (rows.isEmpty() || profileGeneration != LiveTvPreferences.activeProfileGenerationFlow.value ||
                    generation != LiveTvRepository.guideGeneration.value) continue
                val current = LiveTvPreferences.currentPlaylists().firstOrNull { it.id == source.id } ?: continue
                if (!current.sameConnection(source) || !current.liveEnabled || !current.useEmbeddedEpg ||
                    current.guideShiftMinutes != source.guideShiftMinutes || current.sportsOnly ||
                    channel.key in LiveTvPreferences.currentUserState().epgOverrides) continue
                archivePrograms = archivePrograms + (channel.key to mergeGuideArchiveRows(archivePrograms[channel.key].orEmpty(), rows))
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(tokens.colors.background).statusBarsPadding().liveTvSideInsets()) {
        val searchFocus = remember { FocusRequester() }
        if (tv != null) {
            // Register only for the lifetime of this page. Leave text editing and
            // popups in control of their own navigation and shortcuts.
            val command by rememberUpdatedState<(Key) -> Boolean> { key ->
                when {
                    showFilters || detail != null || stationActions != null -> false
                    key == Key.F -> {
                        if (searching) searchFocus.requestFocus() else searching = true
                        true
                    }
                    searching || channelsOnly -> false
                    key == Key.MoveHome -> { jumpToNow(); true }
                    key == Key.PageUp -> { offsetDays = (page - 1).coerceAtLeast(0); true }
                    key == Key.PageDown -> { offsetDays = (page + 1).coerceAtMost(futureDays - 1); true }
                    else -> false
                }
            }
            DisposableEffect(tv) {
                val handler: (Key) -> Boolean = { command(it) }
                tv.guideShortcut = handler
                onDispose { if (tv.guideShortcut === handler) tv.guideShortcut = null }
            }
        }
        val controls: @Composable RowScope.() -> Unit = {
                GuideRoundButton(
                    icon = if (searching) Icons.Filled.Close else Icons.Filled.Search,
                    description = stringResource(Res.string.livetv_search_hint),
                    onClick = { searching = !searching; if (!searching) query = "" },
                )
                Spacer(Modifier.width(NuvioTokens.Space.s8))
                GuideRoundButton(
                    icon = Icons.Filled.Tune,
                    description = stringResource(Res.string.livetv_guide_filters),
                    onClick = { showFilters = true },
                    active = languageActive || coverageActive,
                )
                Spacer(Modifier.width(NuvioTokens.Space.s8))
                if (windowed && !channelsOnly && futureDays > 1) {
                    IconButton(enabled = page > 0, onClick = { offsetDays = page - 1 }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.ChevronLeft, contentDescription = tx(Res.string.wct_previous_guide_day),
                            tint = if (page > 0) tokens.colors.textPrimary else tokens.colors.textMuted.copy(alpha = 0.45f))
                    }
                    Text("${page + 1}/$futureDays", style = MaterialTheme.typography.labelMedium, color = tokens.colors.textPrimary)
                    IconButton(enabled = page + 1 < futureDays, onClick = { offsetDays = page + 1 }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.ChevronRight, contentDescription = tx(Res.string.wct_next_guide_day),
                            tint = if (page + 1 < futureDays) tokens.colors.textPrimary else tokens.colors.textMuted.copy(alpha = 0.45f))
                    }
                }
                if (!channelsOnly) GuideRoundButton(
                    icon = Icons.Filled.Schedule, description = stringResource(Res.string.livetv_guide_now), onClick = ::jumpToNow,
                )
        }
        if (tv != null) {
            TvGuideToolbar(tab, now, back = {
                if (searching) { searching = false; query = "" } else onBack()
            }, select = { next ->
                if (tab != next) {
                    tab = next
                    searching = false
                    query = ""
                    cursor = null
                }
            }, controls = controls)
            // Wheel scrolling can dispose the hovered row without focusing its replacement.
            // Only keep a selection while its station is on screen.
            val highlightedKey = cursor?.first?.key
            val selectedVisible by remember(listState, highlightedKey) {
                androidx.compose.runtime.derivedStateOf {
                    highlightedKey != null && listState.layoutInfo.visibleItemsInfo.any { it.key == highlightedKey }
                }
            }
            val visibleSelection = cursor.takeIf { selectedVisible }
            LaunchedEffect(highlightedKey, selectedVisible) {
                if (highlightedKey != null && !selectedVisible && cursor?.first?.key == highlightedKey) cursor = null
            }
            val chosen = visibleSelection?.first ?: channels.getOrNull(listState.firstVisibleItemIndex)
            val listing = currentListing(visibleSelection?.second, programs[chosen?.key].orEmpty()) ?: programs[chosen?.key]?.firstOrNull {
                if (listingPage == 0) it.isLive(now) else it.stopMs > gridStart && it.startMs < gridEnd
            }
            TvGuideHeader(chosen, listing, now) {
                if (chosen != null && listing != null) detail = chosen to listing
            }
        } else NuvioScreenHeader(
            title = stringResource(Res.string.livetv_guide),
            includeStatusBarPadding = false,
            onBack = onBack,
            modifier = Modifier.padding(horizontal = NuvioTokens.Space.s8),
            actions = controls,
        )
        AnimatedVisibility(visible = searching) {
            if (tv != null && searching) LaunchedEffect(searchFocus) { searchFocus.requestFocus() }
            NuvioInputField(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(Res.string.livetv_search_hint),
                modifier = Modifier.focusRequester(searchFocus).padding(horizontal = NuvioTokens.Space.s12, vertical = NuvioTokens.Space.s4),
            )
        }
        if (tv == null || searching || languageActive || coverageActive) Row(
            modifier = Modifier.fillMaxWidth().wheelRow().padding(horizontal = NuvioTokens.Space.s12, vertical = NuvioTokens.Space.s6),
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        ) {
            val searchingNow = searching && query.isNotBlank()
            if (searching) {
                SearchPill(stringResource(Res.string.livetv_guide_search_channels), selected = !searchShows) { searchShows = false }
                SearchPill(stringResource(Res.string.livetv_guide_search_shows), selected = searchShows) { searchShows = true }
            }
            // Channel filters on: a small tag first (tap to change them), so filtered-out channels don't look missing.
            if (!searching && (languageActive || coverageActive)) {
                val tagText = if (!coverageActive && language != null) languageLabelResForCode(language)?.let { stringResource(it) } ?: language
                    else stringResource(Res.string.livetv_guide_filtered)
                GuideFilteredTag(tagText) { showFilters = true }
            }
            if (tv == null && !searching) sections.forEach { s ->
                GroupPill(s.group, showCount = settings.showGroupCounts, selected = !searchingNow && selected?.group?.id == s.group.id && selectedGroupId != ChannelGroup.ALL) {
                    selectGroup(s.group.id); searching = false; query = ""
                }
            }
            if (tv == null && !searching && allowAll) GroupPill(
                ChannelGroup(ChannelGroup.ALL, stringResource(Res.string.livetv_guide_all), 0, special = true),
                selected = !searchingNow && selectedGroupId == ChannelGroup.ALL,
            ) { selectGroup(ChannelGroup.ALL); searching = false; query = "" }
        }
        if (searching && searchShows) {
            GuideShowResults(
                query = query,
                channels = playlistChannels,
                fromMs = guideStart,
                toMs = now + settings.epgFutureDays.coerceAtLeast(1) * 24 * HOUR_MS,
                generation = generation,
                now = now,
                onOpen = { channel, program -> detail = channel to program },
            )
        } else Row(Modifier.fillMaxWidth().weight(1f)) {
        if (groupsVisible) {
            val edge by remember(hScroll, gridStart, hourWidth, density) {
                androidx.compose.runtime.derivedStateOf { gridStart + (hScroll.value / pxPerMs()).toLong() / SLOT_MS * SLOT_MS }
            }
            val day = remember(edge, now / SLOT_MS) {
                when (SportsDates.dayOf(edge)) {
                    SportsDates.dayStart(0, now) -> tx(Res.string.wct_today)
                    SportsDates.dayStart(-1, now) -> tx(Res.string.wct_yesterday)
                    SportsDates.dayStart(1, now) -> tx(Res.string.wct_tomorrow)
                    else -> SportsDates.shortDayLabel(edge)
                }
            }
            WindowsGuideGroups(
                columnSections, currentGroup, allowAll, settings.showGroupCounts, settings.groupIcons,
                hScroll.takeUnless { channelsOnly }, with(density) { (hourWidth / 2).roundToPx() },
                if (channelsOnly) stringResource(Res.string.livetv_manage_groups) else day, rowHeight, rulerHeight,
            ) { id ->
                val locked = columnSections.firstOrNull { it.group.id == id && it.group.locked }
                if (locked != null) unlockGroup = locked.group
                else if (currentGroup != id) {
                    listState.requestScrollToItem(0)
                    cursor = null
                    selectGroup(id)
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
        // Time ruler, with the playlist menu in the corner above the channel column.
        Row(modifier = Modifier.fillMaxWidth().height(rulerHeight), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.width(stationWidth).padding(start = NuvioTokens.Space.s8, end = NuvioTokens.Space.s4)) {
                PlaylistDropdown(
                    choices = playlistChoices,
                    selectedId = playlistId,
                    allDetail = allSections.count { it.group.sourceId != null }.let { pluralStringResource(Res.plurals.livetv_ui_groups, it, it) },
                    onSelect = PlaylistFilter::select,
                    compact = true,
                    hidden = hiddenPlaylists,
                    onRename = { choice, name ->
                        val expected = renameSources[choice.id]?.takeIf { it.name == choice.name }
                        expected != null && LiveTvRepository.renamePlaylist(expected, name)
                    },
                )
            }
            if (!channelsOnly) Box(modifier = Modifier.weight(1f).fillMaxHeight()
                .then(if (com.nuvio.app.isDesktop) Modifier.guideMouse(null, hScroll) else Modifier)
                .horizontalScroll(hScroll, enabled = false)) {
                val clockPill = windowed && settings.showNowLine && now in gridStart until gridEnd
                Row(
                    modifier = Modifier.fillMaxHeight().padding(bottom = if (clockPill) 3.dp else 0.dp),
                    verticalAlignment = if (clockPill) Alignment.Bottom else Alignment.CenterVertically,
                ) {
                    var t = gridStart
                    while (t < gridEnd) {
                        val current = now >= t && now < t + SLOT_MS
                        val tick = t
                        val clockLabel = formatClock(tick)
                        Text(
                            text = if (windowed) remember(tick, now / SLOT_MS, clockLabel) {
                                guideTick(tick, now, clockLabel)
                            } else clockLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (current) tokens.colors.textPrimary else tokens.colors.textMuted,
                            fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            modifier = Modifier.width(with(density) { guideTickWidthPx(tick - gridStart, pxPerMs()).toDp() }).then(
                                if (tv != null) Modifier.graphicsLayer {
                                    alpha = if ((tick - gridStart) * pxPerMs() < hScroll.value - 1) 0f else 1f
                                } else Modifier
                            ).padding(start = NuvioTokens.Space.s6),
                        )
                        t += SLOT_MS
                    }
                }
                if (tv == null) NowLine(gridStart, now, ::pxPerMs, height = rulerHeight)
                else if (clockPill) {
                    val at = with(density) { ((now - gridStart) * pxPerMs()).toDp() }
                    Text(formatClock(now), modifier = Modifier.offset(x = (at - 38.dp).coerceAtLeast(0.dp))
                        .width(76.dp).background(tvRed, RoundedCornerShape(12.dp)).padding(vertical = 3.dp),
                        color = Color.White, textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }
        }
        // The cell whose channel was last sent to the preview: clicking it again plays.
        var previewed by remember { mutableStateOf<String?>(null) }
        fun previewThenPlay(channel: LiveChannel, cell: String, play: () -> Unit) {
            val id = channel.key + "|" + cell
            val again = previewed == id && (tv == null || tv.previewChannel == channel.key)
            if (again || com.nuvio.app.tvExtensions?.holdPreview(channel) != true) play() else previewed = id
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize()
                .then(if (com.nuvio.app.isDesktop) Modifier.guideMouse(listState, hScroll.takeUnless { channelsOnly }) else Modifier),
            verticalArrangement = Arrangement.spacedBy(RowGap),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(top = NuvioTokens.Space.s2, bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s16)),
        ) {
            if (channels.isEmpty() && (languageActive || coverageActive)) {
                item {
                    val message = when {
                        languageActive && languagesByKey == null -> Res.string.livetv_guide_filter_loading_languages
                        coverageActive && guideReadFailed -> Res.string.livetv_guide_filter_guide_unavailable
                        coverageActive && coverageByKey == null -> Res.string.livetv_guide_filter_loading_guide
                        else -> Res.string.livetv_guide_filter_empty
                    }
                    Text(
                        text = stringResource(message),
                        color = tokens.colors.textSecondary,
                        modifier = Modifier.padding(NuvioTokens.Space.s16),
                    )
                }
            }
            items(channels, key = { it.key }) { channel ->
                val provider = programs[channel.key].orEmpty()
                val event = scheduledPrograms[channel.key]?.takeIf { guideReadComplete && channel.key in cachedPrograms && it.stopMs > now }
                val display = remember(channel, provider, event) { EventGuidePrograms.merge(channel, provider, event) }
                val quality = if (showBadges && settings.showQualityBadges) {
                    val measured = GuideQuality.lastPlayed(channel, userState.channelQuality)
                    remember(channel, measured) { GuideQuality.badge(channel, measured) }
                } else null
                val favorite = showBadges && channel.key in state.favoriteKeys
                val running = (if (channelsOnly) display else provider).firstOrNull {
                    it.eventScheduleEstimatedEnd == null && it.isLive(now)
                }
                androidx.compose.runtime.CompositionLocalProvider(LocalDensity provides guideDensity) {
                    if (channelsOnly) Row(
                        Modifier.fillMaxWidth().height(rowHeight).padding(start = 6.dp, end = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GuideChannelTile(channel, settings, quality, favorite,
                            onPlay = { onPlayChannel(channel, running?.title) },
                            modifier = Modifier.width(stationWidth).fillMaxHeight().clip(RoundedCornerShape(14.dp))
                                .onDesktopSecondaryClick { stationActions = channel }
                                .guideTarget(channel.key, first = !groupsVisible) { cursor = channel to running })
                        Column(Modifier.weight(1f)) {
                            if (running != null) {
                                Text(running.title, style = MaterialTheme.typography.bodyMedium,
                                    color = tokens.colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (settings.showProgramTimes) Text(
                                    formatClock(running.startMs) + " – " + formatClock(running.stopMs),
                                    style = MaterialTheme.typography.labelSmall, color = tokens.colors.textMuted, maxLines = 1,
                                )
                            }
                        }
                        IconButton(
                            onClick = { stationActions = channel },
                            modifier = Modifier.tvTarget("channel-options:${channel.key}"),
                        ) {
                            Icon(
                                Icons.Filled.MoreHoriz,
                                contentDescription = stringResource(Res.string.livetv_channel_open_options, channel.name),
                                tint = tokens.colors.textSecondary,
                            )
                        }
                    } else GuideRow(
                        stationWidth = stationWidth,
                        rowHeight = rowHeight,
                        groupsVisible = groupsVisible,
                        showTimes = !windowed || settings.showProgramTimes,
                        channel = channel,
                        quality = quality,
                        isFavorite = favorite,
                        programs = display,
                        loaded = channel.key in cachedPrograms,
                        readWindow = cachedWindow,
                        gridStart = gridStart,
                        gridEnd = gridEnd,
                        now = now,
                        hScroll = hScroll,
                        pxPerMs = ::pxPerMs,
                        onPlay = {
                            if (com.nuvio.app.isDesktop) previewThenPlay(channel, "station") { onPlayChannel(channel, running?.title) }
                            else onPlayChannel(channel, running?.title)
                        },
                        onActions = { stationActions = channel },
                        onHighlight = { cursor = channel to it },
                        onProgram = {
                            if (tv != null) cursor = channel to it
                            // Desktop: a click previews, a second click plays, a right click opens the menu.
                            if (com.nuvio.app.isDesktop && it.startMs <= now) previewThenPlay(channel, it.startMs.toString()) {
                                if (LiveTvCatchup.isReplayable(channel, it, now) && !it.isLive(now)) onPlayCatchup(channel, it)
                                else onPlayChannel(channel, it.title.takeIf { _ -> it.eventScheduleEstimatedEnd == null && it.isLive(now) })
                            } else detail = channel to it
                        },
                        onProgramMenu = {
                            if (tv != null) cursor = channel to it
                            detail = channel to it
                        },
                    )
                }
            }
        }
        if (com.nuvio.app.isDesktop) NuvioDesktopVerticalScrollbar(listState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
        if (com.nuvio.app.isDesktop && !channelsOnly) NuvioDesktopHorizontalScrollbar(
            hScroll, Modifier.fillMaxWidth().padding(start = stationWidth, end = 9.dp).height(12.dp),
        )
        }
        }
    }

    if (showFilters) {
        AbovePreview({ showFilters = false }) { GuideFiltersDialog(languagesByKey, onDismiss = { showFilters = false }) }
    }

    detail?.let { (channel, program) -> AbovePreview({ detail = null }) {
        ProgramDetailsDialog(
            channel, program, now,
            onDismiss = { detail = null },
            onPlay = {
                detail = null
                onPlayChannel(channel, program.title.takeIf { program.eventScheduleEstimatedEnd == null && program.isLive(now) })
            },
            onReplay = if (LiveTvCatchup.isReplayable(channel, program, now)) ({ detail = null; onPlayCatchup(channel, program) }) else null,
            onOpenTitle = onOpenTitle?.let { open -> { type, id, name -> detail = null; open(type, id, name) } },
            onCheckAlternatives = if (CurrentGuideStationProbeHost(channel.key).channels().size >= 2)
                ({ detail = null; stationToCheck = channel }) else null,
        )
    } }
    stationActions?.let { station -> AbovePreview({ stationActions = null }) {
        val current = programs[station.key]?.firstOrNull { it.isLive(now) }
        ChannelActionsSheet(
            channel = station,
            isFavorite = station.key in state.favoriteKeys,
            customGroups = state.customGroups,
            currentGroupId = selectedGroupId,
            onDismiss = { stationActions = null },
            onPlay = { onPlayChannel(station, current?.title) },
            onWatchFromStart = current?.takeIf { LiveTvCatchup.canWatchFromStart(station, it, now) }
                ?.let { program -> { onPlayCatchup(station, program) } },
            extraRows = { close ->
                if (windowed && CurrentGuideStationProbeHost(station.key).channels().size >= 2) {
                    NuvioBottomSheetActionRow(
                        title = stringResource(Res.string.livetv_guide_check_action),
                        icon = Icons.Filled.Tune,
                        onClick = { close { stationToCheck = station } },
                    )
                }
            },
        )
    } }
    stationToCheck?.let { station -> AbovePreview({ stationToCheck = null }) {
        GuideStationChecksDialog(station, onDismiss = { stationToCheck = null }, onPlay = { selected ->
            stationToCheck = null
            onPlayChannel(selected, programs[selected.key]?.firstOrNull { it.isLive(now) }?.title)
        })
    } }
}

@Composable
private fun NowLine(gridStart: Long, now: Long, pxPerMs: () -> Float, height: Dp) {
    // Settings > Live TV > Channel Display > Now line (shared with the TV app).
    val settings by LiveTvPreferences.settings.collectAsStateWithLifecycle()
    if (!settings.showNowLine) return
    val density = LocalDensity.current
    val x = with(density) { ((now - gridStart) * pxPerMs()).toDp() }
    if (x > 0.dp) {
        Box(modifier = Modifier.offset(x = x).width(2.dp).height(height).background(if (LocalTvSurface.current != null) com.nuvio.app.tvRed else MaterialTheme.nuvio.colors.accent))
    }
}

@Composable
private fun GuideRow(
    rowHeight: Dp,
    groupsVisible: Boolean,
    stationWidth: Dp,
    showTimes: Boolean,
    channel: LiveChannel,
    quality: String?,
    isFavorite: Boolean,
    programs: List<EpgProgram>,
    loaded: Boolean,
    readWindow: WindowsGuideReadWindow?,
    gridStart: Long,
    gridEnd: Long,
    now: Long,
    hScroll: androidx.compose.foundation.ScrollState,
    pxPerMs: () -> Float,
    onPlay: () -> Unit,
    onActions: () -> Unit,
    onHighlight: (EpgProgram?) -> Unit,
    onProgram: (EpgProgram) -> Unit,
    onProgramMenu: (EpgProgram) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val density = LocalDensity.current
    val settings by LiveTvPreferences.settings.collectAsStateWithLifecycle()
    val tv = LocalTvSurface.current != null
    Row(modifier = Modifier.fillMaxWidth().height(rowHeight).onDesktopHorizontalWheel { hScroll.dispatchRawDelta(it) }) {
        GuideChannelTile(
            channel = channel,
            settings = settings,
            quality = quality,
            isFavorite = isFavorite,
            onPlay = onPlay,
            modifier = Modifier.width(stationWidth).fillMaxHeight().padding(horizontal = NuvioTokens.Space.s6)
                .clip(RoundedCornerShape(14.dp)).onDesktopSecondaryClick(onActions).onMenuKey(onActions)
                .guideTarget(channel.key, first = !groupsVisible) { onHighlight(null) },
        )
        Box(modifier = Modifier.weight(1f).fillMaxHeight().horizontalScroll(hScroll)) {
            val totalWidth = with(density) { ((gridEnd - gridStart) * pxPerMs()).toDp() }
            Box(modifier = Modifier.width(totalWidth).fillMaxHeight()) {
                if (loaded && programs.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(end = NuvioTokens.Space.s4).clip(RoundedCornerShape(NuvioTokens.Radius.lg)).background(tokens.colors.surface.copy(alpha = 0.6f))
                            .onDesktopSecondaryClick(onActions).clickable(onClick = onPlay),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(stringResource(Res.string.livetv_guide_no_info), style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted, modifier = Modifier.padding(start = NuvioTokens.Space.s12))
                    }
                }
                // Already aired on a catch-up channel with nothing listed: an hour at a time, each
                // replayable by the clock (named after the channel). Portals replay listed shows only.
                if (loaded && readWindow != null && channel.catchup != null && channel.stalker == null) {
                    // A time outside the current SQLite read is not a known gap.
                    pastGaps(programs, maxOf(gridStart, readWindow.start), minOf(now, gridEnd, readWindow.end)).forEach { gap ->
                        if (!CatchupUrlBuilder.isAvailable(channel.catchup, gap.startMs, now)) return@forEach
                        val x = with(density) { ((gap.startMs - gridStart) * pxPerMs()).toDp() }
                        val w = with(density) { ((gap.stopMs - gap.startMs) * pxPerMs()).toDp() } - NuvioTokens.Space.s4
                        if (w <= 0.dp) return@forEach
                        val shape = RoundedCornerShape(NuvioTokens.Radius.lg)
                        Box(
                            modifier = Modifier
                                .offset(x = x)
                                .width(w)
                                .fillMaxHeight()
                                .clip(shape)
                                .background(tokens.colors.surface)
                                .border(1.dp, tokens.colors.textPrimary.copy(alpha = 0.06f), shape)
                                .onDesktopSecondaryClick { onProgramMenu(EpgProgram(startMs = gap.startMs, stopMs = gap.stopMs, title = channel.name)) }
                                .clickable { onProgram(EpgProgram(startMs = gap.startMs, stopMs = gap.stopMs, title = channel.name)) },
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Row(modifier = Modifier.padding(horizontal = NuvioTokens.Space.s10), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4)) {
                                Icon(Icons.Filled.Replay, contentDescription = null, tint = tokens.colors.textMuted, modifier = Modifier.width(12.dp).height(12.dp))
                                Text(formatClock(gap.startMs), style = MaterialTheme.typography.labelSmall, color = tokens.colors.textMuted, maxLines = 1)
                            }
                        }
                    }
                }
                programs.forEach { p ->
                    val start = p.startMs.coerceAtLeast(gridStart)
                    val stop = p.stopMs.coerceAtMost(gridEnd)
                    if (stop <= start) return@forEach
                    val x = with(density) { ((start - gridStart) * pxPerMs()).toDp() }
                    val w = with(density) { ((stop - start) * pxPerMs()).toDp() } - NuvioTokens.Space.s4
                    if (w <= 0.dp) return@forEach
                    val fromSchedule = p.eventScheduleEstimatedEnd != null
                    val live = !fromSchedule && p.isLive(now)
                    val replayable = !live && LiveTvCatchup.isReplayable(channel, p, now)
                    val displayTimes = w > 50.dp && (showTimes || fromSchedule)
                    val titleLines = if (tv && settings.twoLineProgramTitles && !displayTimes) 2 else 1
                    val shape = RoundedCornerShape(NuvioTokens.Radius.lg)
                    Box(
                        modifier = Modifier
                            .offset(x = x)
                            .width(w)
                            .fillMaxHeight()
                            .clip(shape)
                            .then(if (tv) Modifier.background(if (live) tvRed.copy(alpha = .14f) else tokens.colors.surface)
                                else Modifier.background(if (live) tokens.colors.accent.copy(alpha = .22f).compositeOver(tokens.colors.surfaceCard) else tokens.colors.surface)
                                    .border(1.dp, if (live) tokens.colors.accent.copy(alpha = .4f) else tokens.colors.textPrimary.copy(alpha = .06f), shape))
                            .guideTarget(p.startMs) { onHighlight(p) }
                            .onDesktopSecondaryClick { onProgramMenu(p) }
                            .onMenuKey { onProgramMenu(p) }
                            .clickable { onProgram(p) },
                    ) {
                        val content = if (LocalTvSurface.current == null) Modifier else Modifier.layout { measurable, constraints ->
                            // Pin the text to the visible part without moving the programme or its progress bar.
                            val inset = (hScroll.value - x.roundToPx()).coerceIn(0, constraints.maxWidth)
                            val available = constraints.maxWidth - inset
                            val child = measurable.measure(constraints.copy(minWidth = 0, maxWidth = available))
                            layout(constraints.maxWidth, child.height) { child.placeRelative(inset, 0) }
                        }
                        Column(modifier = content.padding(horizontal = NuvioTokens.Space.s10, vertical = NuvioTokens.Space.s6)
                            .then(if (tv) Modifier.fillMaxHeight() else Modifier), verticalArrangement = Arrangement.Center) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4)) {
                                if (replayable) {
                                    Icon(Icons.Filled.Replay, contentDescription = null, tint = tokens.colors.textMuted, modifier = Modifier.width(12.dp).height(12.dp))
                                }
                                Text(
                                    text = localizedGuideTitle(p.title) +
                                        (p.episode?.takeIf { settings.showEpisodeNumbers }?.let { "  ·  $it" } ?: ""),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = tokens.colors.textPrimary,
                                    fontWeight = if (live) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = titleLines,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (settings.detailedGuideRows && w > 90.dp) {
                                (p.category ?: p.description)?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall, color = tokens.colors.textSecondary,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (displayTimes) {
                                Text(
                                    text = when {
                                        fromSchedule -> stringResource(Res.string.livetv_guide_event_schedule)
                                        w > 120.dp -> formatClock(p.startMs) + " – " + formatClock(p.stopMs)
                                        else -> formatClock(p.startMs)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.colors.textMuted,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (live && w > 70.dp) {
                            if (tv) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(p.progress(now).coerceIn(0f, 1f))
                                .height(3.dp).background(tvRed))
                            else NuvioProgressBar(
                                progress = p.progress(now),
                                height = NuvioTokens.Space.s3,
                                fillColor = tokens.colors.accent,
                                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = NuvioTokens.Space.s10, end = NuvioTokens.Space.s10, bottom = NuvioTokens.Space.s6),
                            )
                        }
                    }
                }
                NowLine(gridStart, now, pxPerMs, height = rowHeight)
            }
        }
    }
}

/** The channel's tile in the guide: logo, name and number, as the Channel Display settings say. */
@Composable
private fun GuideChannelTile(
    channel: LiveChannel,
    settings: LiveTvSettings,
    quality: String?,
    isFavorite: Boolean,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val showLogo = settings.phoneChannelLogos
    val showName = settings.phoneChannelNames
    val showNumber = settings.phoneChannelNumbers
    val shape = RoundedCornerShape(NuvioTokens.Radius.lg)
    Box(modifier = modifier) {
        val tv = LocalTvSurface.current
        if (tv != null) {
            val outline = if (settings.markPlayingChannel && tv.previewChannel == channel.key)
                Modifier.border(2.dp, com.nuvio.app.tvRed, shape) else Modifier
            Row(Modifier.fillMaxSize().then(outline).clip(shape).background(tokens.colors.surface).clickable(onClick = onPlay).padding(9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (showNumber) Text(channel.number.toString(), style = MaterialTheme.typography.labelSmall,
                    color = tokens.colors.textMuted, maxLines = 1)
                // Initials repeat the adjacent channel name and clip on small
                // screens at large text sizes. Keep real logos and logo-only fallbacks.
                if (showLogo && (!showName || !channel.logo.isNullOrBlank())) {
                    LogoFill(channel, if (showName) Modifier.size(32.dp) else Modifier.weight(1f).fillMaxHeight())
                }
                if (showName || (!showLogo && !showNumber)) Text(channel.name,
                    style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textPrimary,
                    maxLines = if (settings.twoLineChannelNames) 2 else 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (settings.showGuideChannelBadges) {
                    if (isFavorite && settings.showGuideFavoriteBadge) FavoriteBadge(Modifier)
                    if (channel.catchup != null && settings.showGuideCatchupBadge) Icon(Icons.Filled.History, contentDescription = stringResource(Res.string.livetv_section_catchup),
                        tint = tokens.colors.textMuted, modifier = Modifier.size(15.dp))
                    if (quality != null) GuideQualityBadge(quality)
                }
            }
        } else Column(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .background(tokens.colors.surface)
                .border(1.dp, tokens.colors.textPrimary.copy(alpha = 0.06f), shape)
                .clickable(onClick = onPlay)
                .padding(top = if (!showLogo && quality != null) NuvioTokens.Space.s12 else 0.dp)
                .padding(NuvioTokens.Space.s3),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            when {
                // Only logos: the logo fills the tile.
                showLogo && !showName && !showNumber -> LogoFill(channel, Modifier.fillMaxSize())
                showLogo -> {
                    LogoFill(channel, Modifier.fillMaxWidth().weight(1f))
                    val line = listOfNotNull(
                        channel.number.toString().takeIf { showNumber },
                        channel.name.takeIf { showName },
                    ).joinToString("  ")
                    Text(line, style = MaterialTheme.typography.labelSmall, color = tokens.colors.textSecondary, maxLines = if (settings.twoLineChannelNames) 2 else 1, overflow = TextOverflow.Ellipsis)
                }
                else -> {
                    if (showNumber) {
                        Text(
                            channel.number.toString(),
                            style = if (showName) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
                            color = if (showName) tokens.colors.textMuted else tokens.colors.textPrimary,
                            fontWeight = if (showName) FontWeight.Normal else FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    if (showName) {
                        Text(
                            channel.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.colors.textPrimary,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = if (showNumber) 2 else 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (tv == null) {
            if (quality != null) GuideQualityBadge(quality, Modifier.align(Alignment.TopStart).padding(NuvioTokens.Space.s3))
            if (isFavorite) FavoriteBadge(Modifier.align(Alignment.TopEnd).padding(NuvioTokens.Space.s3))
        }
    }
}

@Composable
private fun GuideQualityBadge(quality: String, modifier: Modifier = Modifier) {
    Text(
        quality,
        modifier = modifier.background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(4.dp))
            .padding(horizontal = NuvioTokens.Space.s3),
        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1,
    )
}

@Composable
private fun LogoFill(channel: LiveChannel, modifier: Modifier) {
    val tokens = MaterialTheme.nuvio
    val logo = channel.logo?.takeIf { it.isNotBlank() }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (logo != null) {
            AsyncImage(model = logo, contentDescription = channel.name, modifier = Modifier.fillMaxSize().padding(NuvioTokens.Space.s2), contentScale = ContentScale.Fit)
        } else {
            Text(channel.name.trim().take(3).uppercase(), style = MaterialTheme.typography.labelLarge, color = tokens.colors.textMuted, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/** A group in the guide's top row (its name as written in the playlist): filled with the theme colour when picked. */
@Composable
private fun GroupPill(group: ChannelGroup, selected: Boolean, showCount: Boolean = false, onClick: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(NuvioTokens.Radius.full)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) tokens.colors.accent else Color.Transparent)
            .border(1.dp, if (selected) tokens.colors.accent else tokens.colors.textPrimary.copy(alpha = 0.16f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = NuvioTokens.Space.s12, vertical = NuvioTokens.Space.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
    ) {
        val color = if (selected) tokens.colors.onAccent else tokens.colors.textSecondary
        Text(if (showCount) group.title + " · " + group.count else group.title, style = MaterialTheme.typography.labelLarge, color = color, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
    }
}

@Composable
private fun GuideFilteredTag(text: String, onClick: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    val shape = RoundedCornerShape(NuvioTokens.Radius.full)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(tokens.colors.accent.copy(alpha = 0.16f))
            .clickable(onClick = onClick)
            .padding(horizontal = NuvioTokens.Space.s12, vertical = NuvioTokens.Space.s8),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4),
    ) {
        Icon(Icons.Outlined.FilterAlt, contentDescription = null, tint = tokens.colors.accent, modifier = Modifier.size(14.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, color = tokens.colors.accent, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun SearchPill(title: String, selected: Boolean, onClick: () -> Unit) {
    GroupPill(ChannelGroup("search:$title", title, 0, special = true), selected = selected, onClick = onClick)
}

/** The guide search's "Shows" list: every airing of a show (past, on now and ahead), soonest first. */
@Composable
private fun GuideShowResults(
    query: String,
    channels: List<LiveChannel>,
    fromMs: Long,
    toMs: Long,
    generation: Any?,
    now: Long,
    onOpen: (LiveChannel, EpgProgram) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val byKey = remember(channels) { channels.associateBy { it.key } }
    val q = query.trim()
    val results by produceState<List<Pair<String, EpgProgram>>?>(null, q, byKey, fromMs / HOUR_MS, toMs / HOUR_MS, generation) {
        value = null
        if (q.length < 3) { value = emptyList(); return@produceState }
        delay(250) // typing
        value = runCatching { LiveTvRepository.titleAirings(q, byKey.keys, fromMs, toMs, playableOn = byKey) }.getOrDefault(emptyList())
    }
    val list = results
    when {
        q.length < 3 -> GuideSearchNote(stringResource(Res.string.livetv_guide_search_type_more))
        list == null -> Unit
        list.isEmpty() -> GuideSearchNote(stringResource(Res.string.livetv_guide_search_no_shows))
        else -> LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(RowGap),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = NuvioTokens.Space.s12, end = NuvioTokens.Space.s12,
                top = NuvioTokens.Space.s4, bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s16),
            ),
        ) {
            items(list, key = { (ch, p) -> "$ch|${p.startMs}" }) { (key, p) ->
                val channel = byKey[key] ?: return@items
                val live = p.isLive(now)
                val replayable = !live && LiveTvCatchup.isReplayable(channel, p, now)
                val shape = RoundedCornerShape(NuvioTokens.Radius.lg)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(if (live) tokens.colors.accent.copy(alpha = 0.22f).compositeOver(tokens.colors.surfaceCard) else tokens.colors.surface)
                        .clickable { onOpen(channel, p) }
                        .padding(NuvioTokens.Space.s8),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s10),
                ) {
                    ChannelLogo(channel, width = 56.dp, height = 36.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            localizedGuideTitle(p.title),
                            style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textPrimary,
                            fontWeight = if (live) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            com.nuvio.app.features.livetv.sports.SportsDates.dayLabel(p.startMs) + " · " + formatClock(p.startMs) + " – " + formatClock(p.stopMs) + " · " + channel.name,
                            style = MaterialTheme.typography.labelSmall, color = tokens.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (replayable) Icon(Icons.Filled.Replay, contentDescription = null, tint = tokens.colors.textMuted, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun GuideSearchNote(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.nuvio.colors.textMuted,
        modifier = Modifier.fillMaxWidth().padding(NuvioTokens.Space.s16),
    )
}

@Composable
private fun GuideRoundButton(icon: ImageVector, description: String, onClick: () -> Unit, active: Boolean = false) {
    val tokens = MaterialTheme.nuvio
    Box(
        modifier = Modifier.size(38.dp).clip(CircleShape).background(tokens.colors.surface).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, contentDescription = description,
            tint = if (active) tokens.colors.accent else tokens.colors.textPrimary,
            modifier = Modifier.size(NuvioTokens.Icon.md),
        )
    }
}

@Composable
internal fun ProgramDetailsDialog(
    channel: LiveChannel,
    program: EpgProgram,
    now: Long,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    /** Set when the show can be replayed from catch-up. */
    onReplay: (() -> Unit)? = null,
    /** Find in Nuvio: opens the show's movie or series page ("movie"/"series", TMDB id, name). */
    onOpenTitle: ((type: String, tmdbId: Int, title: String) -> Unit)? = null,
    onCheckAlternatives: (() -> Unit)? = null,
) {
    val tokens = MaterialTheme.nuvio
    val fromSchedule = program.eventScheduleEstimatedEnd != null
    var full by remember(channel.key, program) { mutableStateOf(program) }
    val findable = !fromSchedule && onOpenTitle != null && NuvioTitleFind.canLookUp(program, channel.name)
    var finding by remember(program) { mutableStateOf(false) }
    var pickFor by remember(program) { mutableStateOf<EpgProgram?>(null) }
    /** Fix match open for this show: the pick is saved and used by Find in Nuvio (and Recordings). */
    var fixFor by remember(program) { mutableStateOf<EpgProgram?>(null) }
    val fixes by com.nuvio.app.features.livetv.data.TitleMatchFixes.fixes.collectAsStateWithLifecycle()
    val findScope = rememberCoroutineScope()
    fun openPick(c: com.nuvio.app.features.livetv.data.TitleMatchFixes.Candidate) {
        onOpenTitle?.invoke(if (c.series) "series" else "movie", c.tmdbId, c.name)
    }
    LaunchedEffect(channel.key, program) {
        if (!fromSchedule) {
            optionalGuideDetails { LiveTvRepository.programDetails(channel.key, program.startMs) }
                ?.takeIf { program.matchesGuideAiring(it) }?.let { full = it }
        }
    }
    val schedules by remember { LiveTvRecordingScheduler.start(); LiveTvRecordingScheduler.schedules }.collectAsStateWithLifecycle()
    val scheduled = remember(schedules, program) { LiveTvRecordingScheduler.isScheduled(channel.key, program) }
    val user by LiveTvPreferences.userState.collectAsStateWithLifecycle()
    val reminded = remember(user.reminders, program) { user.reminders.any { it.channelKey == com.nuvio.app.features.livetv.model.ChannelPlacement.baseKeyOf(channel.key) && it.startMs == program.startMs } }
    val upcoming = !fromSchedule && program.startMs > now
    val calendarBell = rememberCalendarLiveBell(full, channel, enabled = !fromSchedule)
    // Record: a show still to come or on now; a past show too when the channel keeps it in catch-up.
    val recordable = !fromSchedule && !LiveTvRepository.isPlaceholderTitle(program.title) &&
        (program.stopMs > now || LiveTvCatchup.isReplayable(channel, program, now))
    DialogSurface(
        onDismissRequest = onDismiss,
        title = com.nuvio.app.features.livetv.model.guideTitleWithSub(localizedGuideTitle(full.title), full.subTitle),
        // Room for every button on a desktop window; the content scrolls when the window is short.
        maxWidth = if (com.nuvio.app.isDesktop) 760.dp else null,
        scrollable = true,
    ) {
        Text(
            text = channel.name + "  ·  " + formatClock(full.startMs) + " – " + formatClock(full.stopMs) + (full.episode?.let { "  ·  $it" } ?: ""),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.textSecondary,
        )
        if (fromSchedule) {
            Text(
                text = stringResource(
                    if (program.eventScheduleEstimatedEnd == true) Res.string.livetv_guide_event_estimated_end
                    else Res.string.livetv_guide_event_schedule,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textMuted,
            )
        }
        if (recordable || upcoming || calendarBell != null || findable) {
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
                verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
            ) {
                // One clear match: its page. Otherwise a short list of likely titles to pick from.
                if (findable) Chip(
                    label = stringResource(if (finding) Res.string.livetv_find_in_nuvio_finding else Res.string.livetv_find_in_nuvio),
                    selected = false,
                    onClick = {
                        if (finding) return@Chip
                        finding = true
                        findScope.launch {
                            val match = NuvioTitleFind.clearMatch(full)
                            finding = false
                            if (match != null) openPick(match) else pickFor = full
                        }
                    },
                )
                // Find in Nuvio opens a different title with the same name: pick the right one.
                if (findable) Chip(
                    label = stringResource(Res.string.livetv_fix_match),
                    selected = com.nuvio.app.features.livetv.data.TitleMatchFixes.recordingKey(full.title) in fixes,
                    onClick = { fixFor = full },
                )
                calendarBell?.let { CalendarLiveBellChip(it) }
                if (upcoming) {
                    Chip(
                        label = stringResource(if (reminded) Res.string.livetv_reminder_set else Res.string.livetv_remind_me),
                        selected = reminded,
                        onClick = {
                            LiveTvReminders.start()
                            LiveTvReminders.toggle(Reminder(channel.key, channel.name, full.title, program.startMs))
                        },
                    )
                }
                if (recordable) Chip(
                    label = stringResource(if (scheduled) Res.string.livetv_rec_cancel else Res.string.livetv_rec_record),
                    selected = scheduled,
                    onClick = {
                        if (scheduled) LiveTvRecordingScheduler.cancel(channel.key, program.startMs)
                        else NuvioToastController.show(LiveTvRecordingScheduler.add(channel, full))
                        onDismiss()
                    },
                )
                val series = LiveTvRecordingScheduler.seriesFor(channel.key, program.title)
                if (recordable) Chip(
                    label = stringResource(Res.string.livetv_rec_series),
                    selected = series != null,
                    onClick = {
                        if (series != null) LiveTvRecordingScheduler.removeSeries(series.id)
                        else NuvioToastController.show(LiveTvRecordingScheduler.addSeries(channel, full))
                        onDismiss()
                    },
                )
                // Only the airings the guide marks as NEW (no repeats).
                if (recordable && series == null) Chip(
                    label = stringResource(Res.string.livetv_rec_series_new_only),
                    selected = false,
                    onClick = {
                        NuvioToastController.show(LiveTvRecordingScheduler.addSeries(channel, full, newOnly = true))
                        onDismiss()
                    },
                )
            }
        }
        full.category?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = tokens.colors.textMuted) }
        full.descriptionText?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textPrimary, maxLines = 12, overflow = TextOverflow.Ellipsis)
        }
        if (full.people.isNotEmpty()) {
            Text(full.people.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        pickFor?.let { p ->
            val series = NuvioTitleFind.seriesHint(p)
            FixMatchSheet(
                title = channel.name,
                scopeNote = localizedGuideTitle(p.title),
                key = "",
                initialQuery = NuvioTitleFind.queryOf(p, series),
                initialSeries = series,
                initialYear = NuvioTitleFind.yearOf(p, series),
                onDismiss = { pickFor = null },
                heading = stringResource(Res.string.livetv_find_in_nuvio_pick),
                onPicked = { c -> pickFor = null; openPick(c) },
            )
        }
        fixFor?.let { p ->
            val series = NuvioTitleFind.seriesHint(p)
            FixMatchSheet(
                title = localizedGuideTitle(p.title),
                scopeNote = stringResource(Res.string.livetv_fix_match_guide_scope),
                key = com.nuvio.app.features.livetv.data.TitleMatchFixes.recordingKey(p.title),
                initialQuery = NuvioTitleFind.queryOf(p, series),
                initialSeries = series,
                initialYear = NuvioTitleFind.yearOf(p, series),
                onDismiss = { fixFor = null },
            )
        }
        DialogButtons {
            DialogButton(text = stringResource(Res.string.action_close), onClick = onDismiss)
            if (onCheckAlternatives != null) DialogButton(text = stringResource(Res.string.livetv_guide_check_action), onClick = onCheckAlternatives)
            if (onReplay != null) {
                DialogButton(
                    text = stringResource(if (program.isLive(now)) Res.string.livetv_watch_from_start else Res.string.livetv_replay),
                    style = if (program.isLive(now)) DialogButtonStyle.Secondary else DialogButtonStyle.Primary,
                    onClick = onReplay,
                )
            }
            if (program.isLive(now)) {
                DialogButton(text = stringResource(Res.string.action_play), style = DialogButtonStyle.Primary, onClick = onPlay)
            }
        }
    }
}

/** A stretch of the guide with nothing listed. */
private class GuideGap(val startMs: Long, val stopMs: Long)

/**
 * The times between [fromMs] and [toMs] (already aired) that no show in [programs] covers, each
 * cut at the hour so every part can be replayed on its own.
 */
private fun pastGaps(programs: List<EpgProgram>, fromMs: Long, toMs: Long): List<GuideGap> {
    if (toMs <= fromMs) return emptyList()
    val hour = 3_600_000L
    val out = ArrayList<GuideGap>()
    var t = fromMs
    fun addGap(a: Long, b: Long) {
        var s = a
        while (s < b) {
            val nextHour = s - ((s % hour) + hour) % hour + hour
            val e = minOf(nextHour, b)
            if (e - s >= 60_000L) out += GuideGap(s, e)
            s = e
        }
    }
    for (p in programs.sortedBy { it.startMs }) {
        if (p.stopMs <= t) continue
        if (p.startMs >= toMs) break
        if (p.startMs > t) addGap(t, p.startMs)
        t = maxOf(t, p.stopMs)
        if (t >= toMs) break
    }
    if (t < toMs) addGap(t, toMs)
    return out
}

// Align to blocks so a single channel move typically needs no database work.
internal fun guidePage(first: Int, visible: Int, total: Int): IntRange {
    if (total <= 0) return IntRange.EMPTY
    val page = 24
    val base = first.coerceIn(0, total - 1) / page * page
    return maxOf(0, base - page) until minOf(total, base + 2 * page + maxOf(0, visible - page))
}

internal fun guideTick(time: Long, now: Long, clock: String): String =
    if (SportsDates.localDayKey(time) == SportsDates.localDayKey(now)) clock
    else SportsDates.weekdayLabel(time) + " " + clock

/** Bucket by eight rows so a one-row scroll need not requery the database. */
internal fun guideRowWindow(first: Int, last: Int, size: Int): IntRange {
    if (size <= 0) return IntRange.EMPTY
    val start = first.coerceIn(0, size - 1)
    val end = last.coerceIn(start, size - 1)
    return (start / 8 * 8 - 8).coerceAtLeast(0) until minOf(size, end / 8 * 8 + 16)
}
