/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.calendar

import com.nuvio.app.features.livetv.data.LiveTvDirs
import com.nuvio.app.features.livetv.data.LiveTvFiles
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.home.isUpcoming
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.test.*

/** A request that fails must not be saved as an answer of "nothing there". */
class CalendarFixesDesktopTest {
    private class Reply(val code: Int, val body: String, val location: String? = null)

    /** The answer for an address; null stands for no network. */
    @Volatile private var server: (String) -> Reply? = { null }
    private lateinit var root: Path
    private lateinit var clientBefore: Any
    private var keyBefore = ""

    private fun lazyValue(): Pair<Any, java.lang.reflect.Field> {
        val lazy = CalendarSources::class.java.getDeclaredField("client\$delegate").apply { isAccessible = true }.get(null)
        return lazy to lazy.javaClass.getDeclaredField("_value").apply { isAccessible = true }
    }

    @BeforeTest fun setUp() {
        root = Files.createTempDirectory("calendar-test")
        LiveTvFiles.directoryForTests = root
        keyBefore = TmdbSettingsRepository.snapshot().apiKey
        TmdbSettingsRepository.setApiKey("key")
        val (lazy, value) = lazyValue()
        clientBefore = value.get(lazy)
        value.set(lazy, HttpClient(MockEngine { request ->
            val r = server(request.url.toString()) ?: throw java.io.IOException("offline")
            respond(r.body, HttpStatusCode.fromValue(r.code), r.location?.let { headersOf("Location", it) } ?: headersOf())
        }) { followRedirects = false; expectSuccess = false })
        forget()
    }

    @AfterTest fun tearDown() {
        val (lazy, value) = lazyValue()
        value.set(lazy, clientBefore)
        TmdbSettingsRepository.setApiKey(keyBefore)
        forget()
        LiveTvFiles.directoryForTests = null
        root.toFile().deleteRecursively()
    }

    private fun forget() {
        for (name in listOf("ids", "movies", "backdrops", "tmdbImdb"))
            CalendarSources::class.java.getDeclaredField(name).apply { isAccessible = true }.set(CalendarSources, null)
        for (name in listOf("shows", "airingCache"))
            (CalendarSources::class.java.getDeclaredField(name).apply { isAccessible = true }.get(CalendarSources) as MutableMap<*, *>).clear()
    }

    @Test fun aShowIsLookedUpAgainAfterAFailedLookup() = runBlocking {
        assertNull(CalendarSources.tvmazeId("tt1", null, null))
        server = { Reply(301, "", "https://api.tvmaze.com/shows/7") }
        assertEquals(7, CalendarSources.tvmazeId("tt1", null, null))
    }

    @Test fun aShowTvmazeDoesNotKnowIsRemembered() = runBlocking {
        server = { url -> if ("tvmaze" in url) Reply(404, "") else Reply(200, "{}") }
        assertNull(CalendarSources.tvmazeId("tt1", null, null))
        server = { Reply(301, "", "https://api.tvmaze.com/shows/7") }
        assertNull(CalendarSources.tvmazeId("tt1", null, null))
    }

    @Test fun aFailedSeasonsRequestKeepsTheSavedEpisodes() = runBlocking {
        val today = LocalDate.now()
        fun show(url: String) = Reply(200, when {
            url.endsWith("/seasons") -> """[{"id":3,"number":1,"premiereDate":"$today"}]"""
            url.endsWith("/episodes") -> """[{"season":1,"number":1,"airdate":"$today"}]"""
            else -> """{"id":7,"name":"Show"}"""
        })
        server = ::show
        assertEquals(1, CalendarSources.fetchShow(7)?.episodes?.size)
        for (part in listOf("/seasons", "/episodes")) {
            server = { url -> if (url.endsWith(part)) null else show(url) }
            assertNull(CalendarSources.fetchShow(7), part)
            assertEquals(1, CalendarSources.cachedShow(7)?.episodes?.size, part)
        }
    }

    @Test fun aHalfFailedAiringTodayIsNotSaved() = runBlocking {
        val day = checkNotNull(CalendarSources.dayOf(LocalDate.now().toString()))
        server = { url -> if ("/web" in url) Reply(200, "[]") else null }
        assertEquals(0, CalendarSources.airingOn(day, "US").orEmpty().size)
        server = { url -> Reply(200, if ("/web" in url) "[]" else """[{"season":1,"number":1,"show":{"id":7,"name":"Show"}}]""") }
        assertEquals(1, CalendarSources.airingOn(day, "US")?.size)
    }

    @Test fun aFailedTmdbRequestKeepsTheSavedMovieDates() = runBlocking {
        val day = checkNotNull(CalendarSources.dayOf(LocalDate.now().plusDays(3).toString()))
        LiveTvFiles.writeSmall(LiveTvDirs.CALENDAR, "movies.json", """{"tt1|US":{"at":0,"ok":"true","_d":$day}}""")
        assertEquals(day, CalendarSources.movieDates("tt1", 5, "US")?.digitalMs)
        assertEquals(day, CalendarSources.movieDates("tt1", 5, "US", cachedOnly = true)?.digitalMs)
        server = { url -> if ("release_dates" in url) Reply(200, "{}") else null }
        assertEquals(day, CalendarSources.movieDates("tt1", 5, "US")?.digitalMs)
    }

    // ---------------------------------------------------------------- the Calendar's air dates on Home and in Details

    private val now = LiveTvClock.nowMs()
    private val hour = 3_600_000L
    private fun entry(airMs: Long?, dayMs: Long = SportsDates.dayOf(airMs ?: now)) = CalendarEntry(
        key = "k", kind = CalendarKind.EPISODE, contentId = "tt1", type = "series", title = "Show", poster = null, background = null,
        season = 1, episode = 2, airMs = airMs, dayMs = dayMs)
    private fun card(released: String?, nextUp: Boolean = true) = ContinueWatchingItem(parentMetaId = "tt1", parentMetaType = "series", videoId = "tt1:1:2",
        title = "Show", subtitle = "", imageUrl = null, seasonNumber = 1, episodeNumber = 2, released = released, isNextUp = nextUp,
        resumePositionMs = 0, durationMs = 0, progressFraction = 0f, isReleaseAlert = true, isNewSeasonRelease = true)
    private fun iso(ms: Long) = java.time.Instant.ofEpochMilli(ms).toString()

    @Test fun anEpisodeTheCalendarHasLaterIsUpcomingOnHome() {
        val item = CalendarHomeFeed.withAirDates(listOf(card(iso(now - 5 * hour))), listOf(entry(now + 3 * hour)), now).single()
        assertTrue(item.isUpcoming(now))
        assertEquals(now + 3 * hour, java.time.Instant.parse(item.released).toEpochMilli())
        assertFalse(item.isReleaseAlert)
        assertFalse(item.isNewSeasonRelease)
    }

    @Test fun anEpisodeThatIsOutKeepsItsMarks() {
        val item = CalendarHomeFeed.withAirDates(listOf(card(iso(now + 20 * hour))), listOf(entry(now - hour)), now).single()
        assertFalse(item.isUpcoming(now))
        assertTrue(item.isReleaseAlert)
    }

    @Test fun onlyTheDayIsKnown() {
        val day = checkNotNull(CalendarSources.dayOf("2030-03-04"))
        assertEquals("2030-03-04", CalendarHomeFeed.withAirDates(listOf(card(null)), listOf(entry(null, day)), now).single().released)
    }

    @Test fun otherCardsStayAsTheyAre() {
        val watching = card(iso(now), nextUp = false)
        assertEquals(listOf(watching), CalendarHomeFeed.withAirDates(listOf(watching), listOf(entry(now + hour)), now))
        val other = card(iso(now)).copy(episodeNumber = 3, videoId = "tt1:1:3")
        assertEquals(listOf(other), CalendarHomeFeed.withAirDates(listOf(other), listOf(entry(now + hour)), now))
    }

    @Test fun detailsFindTheDateByTheEpisodesOwnId() {
        val at = now + hour
        assertEquals(iso(at), CalendarHomeFeed.airDateOf(listOf(entry(at)), "tt1:1:2", 1, 2)?.let { iso(java.time.Instant.parse(it).toEpochMilli()) })
        assertNull(CalendarHomeFeed.airDateOf(listOf(entry(at)), "tt2:1:2", 1, 2))
    }
}
