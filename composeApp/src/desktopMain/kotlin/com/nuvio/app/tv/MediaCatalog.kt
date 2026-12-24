/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import androidx.compose.runtime.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URLEncoder

// Windows presentation of NuTube and Music, inspired by Nuvio One and Brian's TV layouts.
// Keep only this window's navigation in memory. Never copy web sessions to profile sync.
@Serializable
internal data class MediaTile(
    val path: String, val title: String, val author: String = "", val duration: String = "", val art: String = "",
    val live: Boolean = false, val upcoming: Boolean = false, val channel: String = "",
    val playlistItemId: String = "",
    val shelf: String = "",
    val shelfKey: String = "",
    val meta: String = "",
    val percentWatched: Int = 0,
) {
    val videoId: String? get() = path.removePrefix("/watch?v=").removePrefix("/shorts/")
        .takeIf { it.matches(videoIdPattern) && (path == "/watch?v=$it" || path == "/shorts/$it") }
    val playable get() = videoId != null
    val catalogKey get() = when {
        shelfKey.isNotBlank() -> "$shelfKey:$path"
        playlistItemId.isNotBlank() -> "playlist-item:$playlistItemId"
        else -> path
    }
    val isShort get() = path.startsWith("/shorts/")
    val isChannel get() = path.matches(channelPathPattern)
}

private val videoIdPattern = Regex("[a-zA-Z0-9_-]{11}")
private val channelPathPattern = Regex("""/(?:channel/[a-zA-Z0-9_-]{1,160}|@[\p{L}\p{N}_.-]{1,160})""")

@Serializable
internal data class MediaPage(
    val cards: List<MediaTile> = emptyList(),
    val web: Boolean = false,
    val publicHome: Boolean = false,
)

internal object MediaLinks {
    val videos = linkedMapOf(
        "Home" to "/",
        "Subscriptions" to "/feed/subscriptions",
        "History" to "/feed/history",
        "Playlists" to "/feed/playlists",
        "Live" to "/live",
        "Music" to "/music",
        "Gaming" to "/gaming",
        "News" to "/news",
        "Sports" to "/sports",
        "Shorts" to "/shorts/",
    )
    val music = linkedMapOf("Home" to "/", "Discover" to "/explore", "Library" to "/library",
        "Liked" to "/playlist?list=LM", "Playlists" to "/library/playlists", "History" to "/history")

    fun tvBrowseIdFor(path: String): String? = when (path) {
        "/" -> "default"
        "/feed/subscriptions" -> "FEsubscriptions"
        "/feed/history" -> "FEhistory"
        "/feed/playlists" -> "FEplaylist_aggregation"
        "/live" -> "FEtopics_live"
        "/music" -> "FEtopics_music"
        "/gaming" -> "FEtopics_gaming"
        "/news" -> "FEtopics_news"
        "/sports" -> "FEtopics_sports"
        "/shorts/" -> "FEshorts"
        else -> null
    }
    private val path = Regex("""/(?:watch\?v=[a-zA-Z0-9_-]{11}|shorts/[a-zA-Z0-9_-]{11}|playlist\?list=[a-zA-Z0-9_-]{2,160}|(?:channel/|browse/|@)[a-zA-Z0-9_.-]{1,160})""")
    private val image = Regex("""https://(?:i(?:[1-9])?\.ytimg\.com|yt[34]\.(?:ggpht|googleusercontent)\.com|lh3\.googleusercontent\.com)/[a-zA-Z0-9_./=+%-]{1,450}(?:\?[a-zA-Z0-9_.=&%+/~:-]{1,300})?""")
    private val unsafe = Regex("""[\p{Cc}\u202a-\u202e\u2066-\u2069]""")

    fun search(music: Boolean, text: String): String? {
        val q = text.trim().take(160).takeIf { it.isNotBlank() } ?: return null
        return (if (music) "/search?q=" else "/results?search_query=") + URLEncoder.encode(q, Charsets.UTF_8)
    }

    fun decode(text: String): MediaPage? {
        if (text.length > 262144) return null
        val page = runCatching { Json.decodeFromString<MediaPage>(text) }.getOrNull() ?: return null
        if (page.web) return MediaPage(web = true)
        val cards = page.cards.asSequence().mapNotNull(::safeTile).distinctBy { it.path }.take(240).toList()
        return page.copy(cards = cards)
    }

    fun safeTile(tile: MediaTile): MediaTile? {
        if (!tile.path.matches(path)) return null
        val title = tile.title.replace(unsafe, "").trim().take(170).takeIf { it.isNotBlank() } ?: return null
        return tile.copy(title = title, author = tile.author.replace(unsafe, "").take(100),
            duration = tile.duration.replace(unsafe, "").take(16), art = tile.art.takeIf(image::matches).orEmpty(),
            channel = tile.channel.takeIf(channelPathPattern::matches).orEmpty(),
            shelf = tile.shelf.replace(unsafe, "").trim().take(100),
            meta = tile.meta.replace(unsafe, "").trim().take(120),
            percentWatched = tile.percentWatched.coerceIn(0, 100),
            playlistItemId = tile.playlistItemId.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,128}")) }.orEmpty())
    }
}

/** Keep unlabelled cards visible even when the provider also supplies named rows. */
internal fun mediaHomeShelves(cards: List<MediaTile>, defaultTitle: String): Map<String, List<MediaTile>> =
    cards.groupBy { it.shelf.ifBlank { defaultTitle } }

internal enum class NuTubeSearchFilter(val label: String) {
    All("All"), Videos("Videos"), Channels("Channels"), Live("Live"), Shorts("Shorts");

    fun includes(tile: MediaTile): Boolean = when (this) {
        All -> true
        Videos -> tile.playable && !tile.isShort && !tile.live
        Channels -> tile.isChannel
        Live -> tile.playable && tile.live
        Shorts -> tile.isShort
    }
}

private val searchFiltersWithoutShorts = NuTubeSearchFilter.entries - NuTubeSearchFilter.Shorts

internal class MediaCatalog(private val music: Boolean) {
    class Page(val label: String, val path: String, val tile: MediaTile? = null, val fromStart: Boolean = false) {
        var cards by mutableStateOf<List<MediaTile>>(emptyList())
        val videoSearch get() = path.startsWith("/results?search_query=")
        var searchFilter by mutableStateOf(NuTubeSearchFilter.All)
            internal set
        var selected by mutableStateOf<String?>(null)
        var index = 0
        var offset = 0
        var keepViewport = false
        /** How many cards there were, and the filter, when [moreNear] last went on past hidden ones. */
        var hiddenLoad: Pair<Int, NuTubeSearchFilter>? = null
        var videoHomeScope: Any? = null
        var videoHomeNext: VideoHomeFeed.Cursor? = null
        var videoHomeSignIn by mutableStateOf(false)
        var videoHomeFinished = false
        var videoHomeRowCount = 0
        val videoHomeRowNext = mutableStateMapOf<String, VideoHomeFeed.Cursor>()
        val videoHomeRowShorts = mutableSetOf<String>()
        val videoHomeRowLoading = mutableSetOf<String>()
    }

    private var videoSettings: NuTubeSettings? = null
    private var videoHistory: NuTubeHistory? = null
    private var videoTabs by mutableStateOf(MediaLinks.videos.toMap(), referentialEqualityPolicy())
    private var shortsHidden by mutableStateOf(false)
    val tabs get() = if (music) MediaLinks.music else videoTabs
    val visibleCards get() = if (music) current.cards else current.cards.filter(visibleVideo(current))
    val searchFilters get() = if (shortsHidden) searchFiltersWithoutShorts else NuTubeSearchFilter.entries
    val isVideoHome get() = !music && current.path == "/" && !web
    val isTvVideoBrowse get() = !music && !web

    private fun visibleVideo(page: Page): (MediaTile) -> Boolean {
        val settings = videoSettings
        // History shows what you watched: only hidden channels and a search filter apply to it.
        val history = page.path == MediaLinks.videos["History"]
        val watched = if (settings?.hideWatched == true && !history) {
            videoHistory?.entries?.value.orEmpty().filter { it.percent >= 90 }.mapNotNull { it.tile.videoId }.toSet()
        } else emptySet()
        return { tile ->
            (history || !shortsHidden || !tile.isShort) && page.searchFilter.includes(tile) &&
                tile.videoId !in watched && (settings?.allows(tile, history) != false)
        }
    }
    private val trail = mutableStateListOf<Page>()
    var current by mutableStateOf(Page("Home", "/"))
        private set
    var web by mutableStateOf(false)
        private set
    var search by mutableStateOf(false)
    var term by mutableStateOf("")
    var request by mutableIntStateOf(0)
        private set
    var append = false
        private set
    var loading by mutableStateOf(true)
        private set
    var end by mutableStateOf(false)
        private set
    private var originalPlayer by mutableStateOf(false)
    private var musicVideoPath by mutableStateOf<String?>(null)
    private var musicSwitchPosition = 0
    val playing get() = current.tile?.takeIf { web && !originalPlayer }
    val targetPath get() = musicVideoPath ?: playing?.videoId?.let { "/player/$it" } ?: current.path
    var musicRepeat by mutableStateOf(MusicRepeatMode.Off)
        private set
    private var editedMusicQueue by mutableStateOf<List<MediaTile>?>(null)
    val musicQueue: List<MediaTile> get() = if (music && playing != null) {
        editedMusicQueue ?: trail.lastOrNull()?.cards.orEmpty().filter { it.playable }.distinctBy { it.catalogKey }
    } else emptyList()
    var showMusicQueue by mutableStateOf(false)
    private var recommendations by mutableStateOf<List<MediaTile>>(emptyList())
    private val playedRecommendations = LinkedHashSet<String>()
    var apiNext by mutableStateOf<String?>(null)
        private set
    var apiProblem by mutableStateOf(false)
        private set
    private var failedApiAppend = false
    val hasRadio get() = music && recommendations.isNotEmpty()

    fun acceptRecommendations(ticket: Int, items: List<MediaTile>) {
        if (request != ticket || playing == null) return
        recommendations = items.filter { it.playable && !it.live && !it.upcoming && it.videoId != playing?.videoId &&
            it.videoId !in playedRecommendations }
            .distinctBy { it.videoId }
    }

    fun startRadio(): Boolean {
        val item = playing?.takeIf { music } ?: return false
        if (recommendations.isEmpty()) return false
        editedMusicQueue = (musicQueue + recommendations).distinctBy { it.catalogKey }
        showMusicQueue = true
        return item.videoId != null
    }

    fun receiveApi(ticket: Int, result: YouTubeCatalog.Result?, append: Boolean) {
        if (ticket != request || web) return
        loading = false
        apiProblem = result == null
        if (result == null) {
            failedApiAppend = append
            // Keep the continuation token and existing cards until the user retries.
            end = !append
            return
        }
        current.cards = (if (append) current.cards + result.cards else result.cards).distinctBy { it.catalogKey }.take(240)
        apiNext = result.next
        end = apiNext == null || current.cards.size >= 240
    }

    fun beginVideoHome(ticket: Int, scope: Any): Boolean {
        if (ticket != request || !isTvVideoBrowse) return false
        val page = current
        if (page.videoHomeScope != scope) {
            page.videoHomeScope = scope
            page.cards = emptyList()
            page.selected = null
            page.index = 0
            page.offset = 0
            page.videoHomeNext = null
            page.videoHomeSignIn = false
            page.videoHomeFinished = false
            page.videoHomeRowCount = 0
            page.videoHomeRowNext.clear()
            page.videoHomeRowShorts.clear()
            page.videoHomeRowLoading.clear()
        }
        loading = !page.videoHomeFinished && page.cards.isEmpty()
        end = true // TV Innertube browse follows continuation batches itself.
        apiProblem = false
        return !page.videoHomeFinished
    }

    fun receiveVideoHome(ticket: Int, batch: VideoHomeFeed.Batch?, finished: Boolean, pause: Boolean = false): Boolean {
        if (ticket != request || !isTvVideoBrowse) return false
        val page = current
        if (batch == null) {
            apiProblem = true
            failedApiAppend = false
        } else {
            val incoming = batch.rows.flatMap { row ->
                val key = "tv-home-${page.videoHomeRowCount++}"
                if (row.next != null) page.videoHomeRowNext[key] = row.next
                if (row.shorts) page.videoHomeRowShorts.add(key)
                row.cards.map { it.copy(shelf = row.title, shelfKey = key) }
            }
            if (incoming.isNotEmpty()) {
                val combined = page.cards + incoming
                page.cards = if (isVideoHome) combined.sortedBy { VideoHomeFeed.rank(it.shelf) } else combined
            }
            page.videoHomeNext = batch.next
            page.videoHomeSignIn = batch.signIn
            page.videoHomeFinished = finished
            if (pause) end = false
        }
        loading = false
        return true
    }

    fun beginVideoHomeRow(ticket: Int, shelfKey: String): Pair<VideoHomeFeed.Cursor, Boolean>? {
        if (ticket != request || !isTvVideoBrowse) return null
        val page = current
        val cursor = page.videoHomeRowNext[shelfKey] ?: return null
        if (!page.videoHomeRowLoading.add(shelfKey)) return null
        return cursor to (shelfKey in page.videoHomeRowShorts)
    }

    fun receiveVideoHomeRow(ticket: Int, shelfKey: String, batch: VideoHomeFeed.RowBatch?): Boolean {
        val page = current
        page.videoHomeRowLoading.remove(shelfKey)
        if (ticket != request || !isTvVideoBrowse) return false
        if (batch == null) {
            page.videoHomeRowNext.remove(shelfKey)
            return false
        }
        val existingRow = page.cards.filter { it.shelfKey == shelfKey }
        if (existingRow.isEmpty()) {
            page.videoHomeRowNext.remove(shelfKey)
            return false
        }
        val existingPaths = existingRow.mapTo(HashSet()) { it.path }
        val rowTitle = existingRow.first().shelf
        val added = batch.cards.filter { it.path !in existingPaths }
            .map { it.copy(shelf = rowTitle, shelfKey = shelfKey) }
        if (added.isNotEmpty()) {
            val lastIndex = page.cards.indexOfLast { it.shelfKey == shelfKey }
            page.cards = buildList(page.cards.size + added.size) {
                addAll(page.cards.subList(0, lastIndex + 1))
                addAll(added)
                if (lastIndex + 1 < page.cards.size) addAll(page.cards.subList(lastIndex + 1, page.cards.size))
            }
        }
        val next = batch.next?.takeIf { added.isNotEmpty() }
        if (next != null) page.videoHomeRowNext[shelfKey] = next else page.videoHomeRowNext.remove(shelfKey)
        return true
    }

    fun playbackPath(resume: Int): String {
        val id = playing?.videoId ?: return targetPath
        val start = if (music) musicSwitchPosition else if (current.fromStart) 0 else resume.coerceAtLeast(0)
        return "/player/$id/$request/$start" + videoSettings?.captionPath.orEmpty()
    }

    fun neighbour(step: Int): MediaTile? = neighbour(step, allowLive = true)
        ?: if (music && step == 1 && musicRepeat == MusicRepeatMode.All && playing != null) {
            musicQueue.firstOrNull()
        } else null

    private fun neighbour(step: Int, allowLive: Boolean): MediaTile? {
        val source = trail.lastOrNull() ?: return null
        val item = playing ?: return null
        if (step != 1 && step != -1) return null
        if (music) {
            val queue = musicQueue
            val index = queue.indexOfFirst { it.catalogKey == item.catalogKey }
            return if (index < 0) null else queue.getOrNull(index + step)
        }
        val visible = visibleVideo(source)
        var i = source.cards.indexOfFirst { it.catalogKey == item.catalogKey }
        if (i >= 0) while (true) {
            i += step
            val next = source.cards.getOrNull(i) ?: break
            if (next.playable && (allowLive || (!next.live && !next.upcoming)) && next.videoId != item.videoId &&
                visible(next)) return next
        }
        if (step != 1) return null
        return recommendations.firstOrNull { visible(it) && it.videoId != item.videoId }
    }

    fun move(step: Int) {
        val item = neighbour(step) ?: return
        switchTo(item)
    }

    private fun switchTo(item: MediaTile) {
        val source = trail.lastOrNull() ?: return
        if (source.cards.any { it.catalogKey == item.catalogKey }) source.selected = item.catalogKey
        playing?.videoId?.let { playedRecommendations.add(it) }
        if (playedRecommendations.size > 240) playedRecommendations.remove(playedRecommendations.first())
        open(Page(item.title, item.path, item), true)
    }

    fun finishVideo(ticket: Int, autoplay: Boolean) {
        if (music || request != ticket || playing == null) return
        val next = if (autoplay && playing?.let { !it.live && !it.upcoming } == true) {
            neighbour(1, allowLive = false)
        } else null
        if (next != null) switchTo(next) else back()
    }

    fun cycleMusicRepeat() {
        if (!music) return
        val modes = MusicRepeatMode.entries
        musicRepeat = modes[(musicRepeat.ordinal + 1) % modes.size]
    }

    fun playMusicFromQueue(item: MediaTile) {
        if (item in musicQueue && item.catalogKey != playing?.catalogKey) switchTo(item)
    }

    fun removeFromMusicQueue(item: MediaTile) {
        val queue = musicQueue
        if (item in queue && item.catalogKey != playing?.catalogKey) editedMusicQueue = queue - item
    }

    fun moveMusicQueueItem(item: MediaTile, step: Int) {
        if (step != -1 && step != 1 || item.catalogKey == playing?.catalogKey) return
        val queue = musicQueue
        val from = queue.indexOf(item)
        val to = from + step
        if (from in queue.indices && to in queue.indices) {
            editedMusicQueue = queue.toMutableList().apply { add(to, removeAt(from)) }
        }
    }

    fun musicMixTracks(): List<MediaTile> {
        val item = playing?.takeIf { music && it.author.isNotBlank() } ?: return emptyList()
        return trail.lastOrNull()?.cards.orEmpty().asSequence()
            .filter { it.playable && it.videoId != item.videoId && it.author.trim().equals(item.author.trim(), true) }
            .distinctBy { it.videoId }.take(30).toList()
    }

    fun startMusicMix() {
        val item = playing ?: return
        val related = musicMixTracks()
        if (related.isNotEmpty()) {
            editedMusicQueue = listOf(item) + related
            showMusicQueue = true
        }
    }

    fun watchMusicVideo(position: Int) {
        val id = playing?.videoId?.takeIf { music } ?: return
        musicSwitchPosition = position.coerceAtLeast(0)
        musicVideoPath = "/music-video/$id/$musicSwitchPosition"
        originalPlayer = true
        request++
    }

    fun finishMusic(ticket: Int, autoplay: Boolean) {
        val item = playing ?: return
        if (!music || request != ticket) return
        when {
            musicRepeat == MusicRepeatMode.One -> open(Page(item.title, item.path, item), true)
            autoplay || musicRepeat == MusicRepeatMode.All -> move(1)
        }
    }

    fun restart() {
        if (music) return
        val item = playing ?: return
        open(Page(item.title, item.path, item, fromStart = true), true)
    }

    val hasHistory get() = trail.isNotEmpty()
    val canReturn get() = search || web || hasHistory

    fun setHideShorts(value: Boolean, preferred: String? = null) {
        if (music) return
        if (value && !shortsHidden) {
            (trail + current).filter { it.searchFilter == NuTubeSearchFilter.Shorts }.forEach { page ->
                page.searchFilter = NuTubeSearchFilter.All
                page.selected = null
                page.index = 0
                page.offset = 0
            }
        }
        shortsHidden = value
        updateVideoTabs(preferred)
    }

    fun configureVideoTabs(settings: NuTubeSettings, hideShorts: Boolean, history: NuTubeHistory? = null) {
        if (music) return
        val first = videoSettings == null && request == 0 && current.path == "/"
        videoSettings = settings
        videoHistory = history
        setHideShorts(hideShorts, preferred = if (first) settings.initialTab(hideShorts) else null)
    }

    private fun updateVideoTabs(preferred: String? = null) {
        val labels = videoSettings?.visibleTabs(shortsHidden)
            ?: MediaLinks.videos.keys.filter { !shortsHidden || it != "Shorts" }
        // Map equality ignores order, but the order here is what the tab bar displays.
        if (labels != videoTabs.keys.toList()) videoTabs = labels.associateWith(MediaLinks.videos::getValue)
        val hiddenCurrent = current.path in MediaLinks.videos.values && current.path !in videoTabs.values
        val next = preferred ?: videoTabs.keys.first().takeIf { hiddenCurrent }
        if (next != null && tabs[next] != current.path) openTab(next, remember = false)
    }

    fun tab(label: String) = openTab(label, remember = true)

    private fun openTab(label: String, remember: Boolean) {
        val path = tabs[label] ?: return
        trail.clear()
        if (remember) videoSettings?.remember(label)
        open(Page(label, path), false)
    }

    fun openPath(label: String, path: String) {
        if (path.isBlank()) return
        push(Page(label.ifBlank { path }, path), false)
    }

    fun submit() {
        val path = MediaLinks.search(music, term) ?: return
        push(Page(term.trim(), path), false)
    }

    fun setSearchFilter(filter: NuTubeSearchFilter) {
        if (!current.videoSearch || current.searchFilter == filter || filter !in searchFilters) return
        current.selected = null
        current.index = 0
        current.offset = 0
        current.searchFilter = filter
    }

    fun select(tile: MediaTile) {
        if (tile !in current.cards || (!music && !visibleVideo(current)(tile))) return
        current.selected = tile.catalogKey
        push(Page(tile.title, tile.path, tile.takeIf { it.playable }), tile.playable)
    }

    fun playFromHistory(tile: MediaTile) {
        if (music || !tile.playable || tile.live || tile.upcoming || (shortsHidden && tile.isShort)) return
        if (playing != null || originalPlayer) {
            open(Page(tile.title, tile.path, tile), true)
        } else {
            push(Page(tile.title, tile.path, tile), true)
        }
    }

    private fun push(page: Page, site: Boolean) {
        if (site) {
            playedRecommendations.clear()
            page.tile?.videoId?.let(playedRecommendations::add)
        }
        if (trail.size >= 8) trail.removeAt(0)
        trail.add(current)
        open(page, site)
    }

    private fun open(page: Page, site: Boolean) {
        current = page
        search = false
        originalPlayer = false
        musicVideoPath = null
        musicSwitchPosition = 0
        if (page.tile == null) {
            editedMusicQueue = null
            showMusicQueue = false
        }
        web = site
        append = false
        loading = !site && (page.videoHomeScope == null || !page.videoHomeFinished && page.cards.isEmpty())
        end = page.videoHomeScope != null
        apiNext = null
        apiProblem = false
        recommendations = emptyList()
        request++
    }

    private fun browseUnavailable() {
        search = false
        web = false
        loading = false
        apiProblem = true
        end = true
    }

    fun reload() = open(Page(current.label, current.path).also { it.searchFilter = current.searchFilter }, false)
    fun back(): Boolean {
        when {
            search -> search = false
            musicVideoPath != null -> {
                musicVideoPath = null
                originalPlayer = false
                request++
            }
            trail.isNotEmpty() -> {
                val returned = trail.removeAt(trail.lastIndex)
                if (!music && returned.path in MediaLinks.videos.values && returned.path !in tabs.values) {
                    openTab(tabs.keys.first(), remember = false)
                } else open(returned, false)
            }
            web -> openTab(tabs.keys.first(), remember = false)
            else -> return false
        }
        return true
    }

    fun more() { if (!loading && !end) { append = true; loading = true; request++ } }

    /** The grid shows up to card [lastVisible]: loads on near its end, or when your filters hide every card so far. */
    fun moreNear(lastVisible: Int) {
        if (loading || end || apiProblem || web) return
        val shown = visibleCards.size
        if (shown > 0) {
            if (lastVisible >= (shown - 8).coerceAtLeast(0)) more()
            return
        }
        // Only on from cards that are new since the last time, so an empty page isn't asked for over and over.
        val hidden = current.cards.size to current.searchFilter
        if (hidden.first == 0 || hidden == current.hiddenLoad) return
        current.hiddenLoad = hidden
        more()
    }

    fun retryApi() {
        if (!apiProblem || loading) return
        append = failedApiAppend
        apiProblem = false
        loading = true
        request++
    }

    fun receive(id: Int, page: MediaPage, append: Boolean): Boolean {
        if (id != request || web || current.videoHomeScope != null) return false
        if (page.web) { browseUnavailable(); return true }
        if (page.cards.isEmpty()) return false
        val cards = if (append) (current.cards + page.cards).distinctBy { it.path }.take(240) else page.cards
        if (append && cards.size == current.cards.size) return false
        apiProblem = false
        // A restored page can already include several batches. Keep its position
        // until a fresh response covers the selected item or the user reloads.
        if (!append && current.selected != null && cards.none { it.catalogKey == current.selected } && current.cards.isNotEmpty()) {
            loading = false
            end = true
            return true
        }
        current.cards = cards
        loading = false
        end = cards.size >= 240
        return true
    }

    fun expired(id: Int, append: Boolean) {
        if (request != id || web || current.videoHomeScope != null) return
        loading = false
        if (append) end = true else browseUnavailable()
    }
}
