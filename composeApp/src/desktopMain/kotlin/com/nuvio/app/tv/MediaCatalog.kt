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
) {
    val videoId: String? get() = path.removePrefix("/watch?v=").removePrefix("/shorts/")
        .takeIf { it.length == 11 && (path == "/watch?v=$it" || path == "/shorts/$it") }
    val playable get() = videoId != null
    val isShort get() = path.startsWith("/shorts/")
}

@Serializable
internal data class MediaPage(val cards: List<MediaTile> = emptyList(), val web: Boolean = false)

internal object MediaLinks {
    val videos = linkedMapOf("Home" to "/", "Subscriptions" to "/feed/subscriptions", "Channels" to "/feed/channels",
        "Shorts" to "/shorts/", "Gaming" to "/gaming", "History" to "/feed/history", "Library" to "/feed/you",
        "Playlists" to "/feed/playlists", "Watch later" to "/playlist?list=WL", "Liked" to "/playlist?list=LL")
    val music = linkedMapOf("Home" to "/", "Explore" to "/explore", "Library" to "/library",
        "Liked" to "/playlist?list=LM", "Playlists" to "/library/playlists", "History" to "/history")
    private val path = Regex("""/(?:watch\?v=[a-zA-Z0-9_-]{11}|shorts/[a-zA-Z0-9_-]{11}|playlist\?list=[a-zA-Z0-9_-]{2,160}|(?:channel/|browse/|@)[a-zA-Z0-9_.-]{1,160})""")
    private val image = Regex("""https://(?:i(?:[1-4])?\.ytimg\.com|yt3\.(?:ggpht|googleusercontent)\.com|lh3\.googleusercontent\.com)/[a-zA-Z0-9_./=+%-]{1,450}""")
    private val unsafe = Regex("""[\p{Cc}\u202a-\u202e\u2066-\u2069]""")

    fun search(music: Boolean, text: String): String? {
        val q = text.trim().take(160).takeIf { it.isNotBlank() } ?: return null
        return (if (music) "/search?q=" else "/results?search_query=") + URLEncoder.encode(q, Charsets.UTF_8)
    }

    fun decode(text: String): MediaPage? {
        if (text.length > 262144) return null
        val page = runCatching { Json.decodeFromString<MediaPage>(text) }.getOrNull() ?: return null
        if (page.web) return MediaPage(web = true)
        val cards = page.cards.asSequence().filter { it.path.matches(path) && it.title.isNotBlank() }
            .distinctBy { it.path }.take(240).map {
                it.copy(title = it.title.replace(unsafe, "").take(170), author = it.author.replace(unsafe, "").take(100),
                    duration = it.duration.replace(unsafe, "").take(16),
                    art = it.art.takeIf(image::matches).orEmpty())
            }.toList()
        return MediaPage(cards)
    }
}

internal class MediaCatalog(private val music: Boolean) {
    class Page(val label: String, val path: String, val tile: MediaTile? = null) {
        var cards by mutableStateOf<List<MediaTile>>(emptyList())
        var selected by mutableStateOf<String?>(null)
        var index = 0
        var offset = 0
        var keepViewport = false
    }

    private var shortsHidden by mutableStateOf(false)
    val tabs get() = when {
        music -> MediaLinks.music
        shortsHidden -> MediaLinks.videos - "Shorts"
        else -> MediaLinks.videos
    }
    val visibleCards get() = if (shortsHidden) current.cards.filterNot { it.isShort } else current.cards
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
    val playing get() = current.tile?.takeIf { web && !originalPlayer }
    val targetPath get() = playing?.videoId?.let { "/player/$it" } ?: current.path

    fun neighbour(step: Int): MediaTile? {
        val source = trail.lastOrNull() ?: return null
        val item = playing ?: return null
        if (step != 1 && step != -1) return null
        var i = source.cards.indexOf(item)
        if (i < 0) return null
        while (true) {
            i += step
            val next = source.cards.getOrNull(i) ?: return null
            if (next.playable && (!shortsHidden || !next.isShort)) return next
        }
    }

    fun move(step: Int) {
        val item = neighbour(step) ?: return
        trail.last().selected = item.path
        open(Page(item.title, item.path, item), true)
    }

    fun useProvider() {
        if (playing == null) return
        originalPlayer = true
        request++
    }

    val hasHistory get() = trail.isNotEmpty()
    val canReturn get() = search || web || hasHistory
    val canReturnToCards get() = web && current.tile == null && visibleCards.isNotEmpty()

    fun setHideShorts(value: Boolean) {
        if (music || shortsHidden == value) return
        shortsHidden = value
        if (value && current.path == MediaLinks.videos["Shorts"]) tab("Home")
    }

    fun tab(label: String) {
        val path = tabs[label] ?: return
        trail.clear()
        open(Page(label, path), label == "Shorts")
    }

    fun submit() {
        val path = MediaLinks.search(music, term) ?: return
        push(Page(term.trim(), path), false)
    }

    fun select(tile: MediaTile) {
        if ((shortsHidden && tile.isShort) || current.cards.none { it == tile }) return
        current.selected = tile.path
        push(Page(tile.title, tile.path, tile.takeIf { it.playable }), tile.playable)
    }

    private fun push(page: Page, site: Boolean) {
        if (trail.size >= 8) trail.removeAt(0)
        trail.add(current)
        open(page, site)
    }

    private fun open(page: Page, site: Boolean) {
        current = page
        search = false
        originalPlayer = false
        web = site
        append = false
        loading = !site
        end = false
        request++
    }

    fun original() { search = false; web = true; loading = false }
    fun returnToCards() {
        if (!canReturnToCards) return
        current.keepViewport = true
        web = false
    }
    fun reload() = open(Page(current.label, current.path), false)
    fun back(): Boolean {
        when {
            search -> search = false
            trail.isNotEmpty() -> open(trail.removeAt(trail.lastIndex), false)
            web -> tab("Home")
            else -> return false
        }
        return true
    }

    fun more() { if (!loading && !end) { append = true; loading = true; request++ } }

    fun receive(id: Int, page: MediaPage, append: Boolean): Boolean {
        if (id != request || web) return false
        if (page.web) { original(); return true }
        if (page.cards.isEmpty()) return false
        val cards = if (append) (current.cards + page.cards).distinctBy { it.path }.take(240) else page.cards
        if (append && cards.size == current.cards.size) return false
        // A restored page can already include several batches. Keep its position
        // until a fresh response covers the selected item or the user reloads.
        if (!append && current.selected != null && cards.none { it.path == current.selected } && current.cards.isNotEmpty()) {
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
        if (request != id || web) return
        loading = false
        if (append) end = true else original()
    }
}
