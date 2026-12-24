package com.nuvio.app.features.livetv.calendar

import com.nuvio.app.features.livetv.data.CivilTime
import com.nuvio.app.features.livetv.data.LiveTvTimeZones
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.buildContinueWatchingEpisodeSubtitle
import kotlin.time.Instant

/**
 * The Calendar on Home, using Nuvio's own Continue Watching cards:
 *  - a "new episode" card for shows you follow whose next episode is out and unwatched, and
 *  - the next episode of each followed show in the Upcoming row (when it hasn't aired yet).
 * A show Continue Watching already has a card for keeps its own card.
 */
internal object CalendarHomeFeed {
    private const val DAY = 24 * 3_600_000L

    /**
     * Next Up cards with the Calendar's air time where it has one: an add-on's date is often a day
     * off, so an episode could show as out before it aired. One not out yet loses its "new" marks.
     */
    fun withAirDates(items: List<ContinueWatchingItem>, entries: List<CalendarEntry>, nowMs: Long): List<ContinueWatchingItem> {
        if (entries.isEmpty() || items.none { it.isNextUp }) return items
        val byEpisode = HashMap<String, CalendarEntry>()
        for (e in entries) if (e.season != null && e.episode != null) byEpisode["${e.contentId}:${e.season}:${e.episode}"] = e
        return items.map { item ->
            if (!item.isNextUp || item.seasonNumber == null || item.episodeNumber == null) return@map item
            val entry = byEpisode["${item.parentMetaId}:${item.seasonNumber}:${item.episodeNumber}"] ?: byEpisode[item.videoId] ?: return@map item
            val aired = (entry.airMs ?: entry.dayMs) <= nowMs
            item.copy(
                released = released(entry),
                isReleaseAlert = item.isReleaseAlert && aired,
                isNewSeasonRelease = item.isNewSeasonRelease && aired,
            )
        }
    }

    /** The Calendar's air time for an episode in Details, by the episode's own id ("tt123:2:5"); null when it has none. */
    fun airDateOf(entries: List<CalendarEntry>, videoId: String, season: Int?, episode: Int?): String? {
        if (season == null || episode == null) return null
        val show = videoId.removeSuffix(":$season:$episode")
        return entries.firstOrNull { it.season == season && it.episode == episode && it.contentId == show }?.let(::released)
    }

    /** The exact time, or just the day when that's all that is known. */
    private fun released(e: CalendarEntry): String = e.airMs?.let { Instant.fromEpochMilliseconds(it).toString() }
        ?: CivilTime.at(e.dayMs + DAY / 2, LiveTvTimeZones.SYSTEM).let { t ->
            "${t.year}-${t.month.toString().padStart(2, '0')}-${t.day.toString().padStart(2, '0')}"
        }

    fun items(
        entries: List<CalendarEntry>,
        nowMs: Long,
        newEpisodeCards: Boolean,
        upcomingRow: Boolean,
        skipShows: Set<String>,
        dismissed: Set<String>,
    ): List<ContinueWatchingItem> {
        if (!newEpisodeCards && !upcomingRow) return emptyList()
        return entries.asSequence()
            .filter { it.kind == CalendarKind.EPISODE && it.followed && !it.watched && it.season != null && it.episode != null }
            .filter { (it.airMs ?: it.dayMs) >= nowMs - 14 * DAY }
            .sortedBy { it.airMs ?: it.dayMs }
            .distinctBy { it.contentId }
            .filter { it.contentId !in skipShows && !it.contentId.startsWith("calendar:") }
            .mapNotNull { e ->
                val at = e.airMs ?: e.dayMs
                val aired = at <= nowMs
                if (aired && !newEpisodeCards) return@mapNotNull null
                if (!aired && !upcomingRow) return@mapNotNull null
                val key = "${e.contentId.trim()}|${e.season}|${e.episode}"
                if (key in dismissed) return@mapNotNull null
                val videoId = e.videoId ?: "${e.contentId}:${e.season}:${e.episode}"
                val title = if (e.spoiler) null else e.episodeTitle
                val thumb = if (e.spoiler) null else e.episodeImage
                ContinueWatchingItem(
                    parentMetaId = e.contentId,
                    parentMetaType = e.type,
                    videoId = videoId,
                    title = e.title,
                    subtitle = buildContinueWatchingEpisodeSubtitle(e.season, e.episode, title),
                    imageUrl = thumb ?: e.background ?: e.poster,
                    poster = e.poster,
                    background = e.background,
                    seasonNumber = e.season,
                    episodeNumber = e.episode,
                    episodeTitle = title,
                    episodeThumbnail = thumb,
                    released = released(e),
                    isNextUp = true,
                    resumePositionMs = 0L,
                    durationMs = 0L,
                    progressFraction = 0f,
                    isReleaseAlert = aired,
                )
            }
            .toList()
    }
}
