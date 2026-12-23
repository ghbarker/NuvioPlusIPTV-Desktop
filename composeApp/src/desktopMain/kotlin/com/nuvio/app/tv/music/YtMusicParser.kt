/*
 * BitChord by Kushagra Singh and contributors, via Nuvio One.
 * Adapted for Nuvio + IPTV Desktop. See MEDIA_CREDITS.md.
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv.music

import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Pure-JVM kotlinx.serialization parser for YouTube Music WEB_REMIX and TVHTML5 responses. */
object YtMusicParser {

    // ---- Home & Explore -----------------------------------------------------

    fun parseHome(root: JsonObject): List<HomeShelf> {
        val singleColumn = root.o("contents")
            .o("singleColumnBrowseResultsRenderer").a("tabs")?.firstOrNull()
            .o("tabRenderer").o("content").o("sectionListRenderer").a("contents")
        val twoColumn = root.o("contents")
            .o("twoColumnBrowseResultsRenderer").o("secondaryContents")
            .o("sectionListRenderer").a("contents")
        val sections = singleColumn ?: twoColumn ?: return parseHomeContinuation(root)
        return sections.mapNotNull(::parseSectionShelf)
    }

    fun parseHomeContinuation(root: JsonObject): List<HomeShelf> {
        val out = mutableListOf<HomeShelf>()
        fun walk(node: JsonElement) {
            when (node) {
                is JsonObject -> {
                    (node["musicCarouselShelfRenderer"] as? JsonObject)
                        ?.let(::parseCarouselShelf)?.let(out::add)
                    (node["musicImmersiveCarouselShelfRenderer"] as? JsonObject)
                        ?.let(::parseCarouselShelf)?.let(out::add)
                    (node["musicShelfRenderer"] as? JsonObject)
                        ?.let(::parsePlainShelf)?.let(out::add)
                    node.values.forEach(::walk)
                }
                is JsonArray -> node.forEach(::walk)
                else -> Unit
            }
        }
        walk(root)
        return out
    }

    fun continuationToken(root: JsonElement): String? {
        val endpoint = collectRenderers(root, "continuationItemRenderer").firstOrNull()
            .o("continuationEndpoint")
        (endpoint.o("continuationCommand")
            ?: endpoint.o("commandExecutorCommand").a("commands")
                ?.firstNotNullOfOrNull { it.o("continuationCommand") })
            .s("token")
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        return collectRenderers(root, "nextContinuationData").firstOrNull().s("continuation")
            ?.takeIf { it.isNotBlank() }
            ?: collectRenderers(root, "nextRadioContinuationData").firstOrNull().s("continuation")
                ?.takeIf { it.isNotBlank() }
    }

    fun parseMoodAndGenres(root: JsonObject): List<MoodGenreSection> {
        val sections = root.o("contents")
            .o("singleColumnBrowseResultsRenderer").a("tabs")?.firstOrNull()
            .o("tabRenderer").o("content").o("sectionListRenderer").a("contents")
            .orEmpty()
        val parsed = sections.mapNotNull { section ->
            val grid = section.o("gridRenderer") ?: return@mapNotNull null
            val title = grid.o("header").o("gridHeaderRenderer").o("title").runs()
            val items = grid.a("items").orEmpty().mapNotNull { item ->
                val button = item.o("musicNavigationButtonRenderer") ?: return@mapNotNull null
                val endpoint = button.o("clickCommand").o("browseEndpoint")
                    ?: button.o("navigationEndpoint").o("browseEndpoint")
                    ?: return@mapNotNull null
                val browseId = endpoint.s("browseId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val label = button.o("buttonText").runs().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                MoodGenre(
                    title = label,
                    browseId = browseId,
                    params = endpoint.s("params"),
                    stripeColor = button.o("solid").s("leftStripeColor")?.toLongOrNull(),
                )
            }
            if (title.isBlank() || items.isEmpty()) null else MoodGenreSection(title, items)
        }
        return parsed.filterIndexed { index, section ->
            val later = parsed.drop(index + 1)
                .flatMapTo(HashSet()) { it.items.map { item -> item.browseId to item.params } }
            val duplicatesLater = section.items.any { (it.browseId to it.params) in later }
            !duplicatesLater && !section.title.equals("For you", ignoreCase = true)
        }
    }

    // ---- Search -------------------------------------------------------------

    fun parseSearchPage(root: JsonObject, includeVideos: Boolean = false): SearchPage {
        val topResults: List<SearchResult> = if (includeVideos) {
            emptyList()
        } else {
            collectRenderers(root, "musicCardShelfRenderer").mapNotNull { card ->
                parseCardShelfSong(card)?.let(SearchResult::TopTrack)
                    ?: parseCardShelfBrowse(card)?.let(SearchResult::Browse)
            }
        }

        val cardCredits: List<Pair<JsonObject, Credits>> = if (includeVideos) {
            emptyList()
        } else {
            collectRenderers(root, "musicCardShelfRenderer").flatMap { card ->
                val credit = cardShelfCredit(card) ?: return@flatMap emptyList()
                collectRenderers(card, "musicResponsiveListItemRenderer").map { it to credit }
            }
        }

        val rows = collectRenderers(root, "musicResponsiveListItemRenderer")
        val seen = HashSet<String>()
        val parsed = buildList {
            topResults.forEach { result ->
                when (result) {
                    is SearchResult.TopTrack -> {
                        if (!result.song.isVideo && seen.add("v:${result.song.videoId}")) add(result)
                    }
                    is SearchResult.Browse -> {
                        val key = result.item.browseId?.let { "b:$it" } ?: return@forEach
                        if (seen.add(key)) add(result)
                    }
                    is SearchResult.Track -> Unit
                }
            }
            rows.forEach { renderer ->
                val browse = parseBrowseShelfItem(renderer)
                if (browse != null && browse.browseId != null) {
                    if (seen.add("b:${browse.browseId}")) add(SearchResult.Browse(browse))
                } else {
                    val fallback = cardCredits.firstOrNull { it.first === renderer }?.second ?: Credits()
                    parseResponsiveListItem(renderer, fallback)?.let { song ->
                        if (song.isVideo == includeVideos && seen.add("v:${song.videoId}")) {
                            add(SearchResult.Track(song))
                        }
                    }
                }
            }
        }
        return SearchPage(rows = parsed, continuation = continuationToken(root))
    }

    fun parseSearchSuggestions(root: JsonObject): List<String> =
        collectRenderers(root, "searchSuggestionRenderer")
            .mapNotNull { renderer ->
                val query = renderer.o("navigationEndpoint").o("searchEndpoint").s("query")
                    ?: renderer.o("suggestion").runs()
                query.takeIf { it.isNotBlank() }
            }
            .distinct()

    // ---- Detail (Artist / Album / Playlist) ---------------------------------

    fun parseArtistPage(browseId: String, root: JsonObject): ArtistPage {
        val sections = root.o("contents")
            .o("singleColumnBrowseResultsRenderer").a("tabs")?.firstOrNull()
            .o("tabRenderer").o("content").o("sectionListRenderer").a("contents")
            .orEmpty()
        val header = root["header"]
        val name = artistName(header).orEmpty()
        val credit = Credits(artistId = browseId.takeIf { it.startsWith("UC") }, artistName = name.takeIf { it.isNotBlank() })

        val songs = mutableListOf<Song>()
        var moreSongsBrowseId: String? = null
        val shelves = mutableListOf<HomeShelf>()

        sections.forEach { section ->
            section.o("musicShelfRenderer")?.let { shelf ->
                shelf.a("contents").orEmpty().forEach { row ->
                    parseResponsiveListItem(row.o("musicResponsiveListItemRenderer"), credit)?.let(songs::add)
                }
                if (moreSongsBrowseId == null) {
                    moreSongsBrowseId = shelf.o("title").a("runs")?.firstOrNull()
                        .o("navigationEndpoint").o("browseEndpoint").s("browseId")
                        ?: shelf.o("bottomEndpoint").o("browseEndpoint").s("browseId")
                }
            }
            (section.o("musicCarouselShelfRenderer") ?: section.o("musicImmersiveCarouselShelfRenderer"))?.let { carousel ->
                parseCarouselShelf(carousel)?.let { parsed ->
                    val filtered = parsed.items.filter { it.browseId != null || it.videoId != null }
                    if (filtered.isNotEmpty()) shelves += parsed.copy(items = filtered)
                }
            }
        }

        return ArtistPage(
            browseId = browseId,
            name = name,
            description = parseDescription(root),
            thumbnailUrl = artistThumbnail(header),
            songs = songs.distinctBy { it.videoId },
            shelves = shelves,
            moreSongsBrowseId = moreSongsBrowseId,
            subscriberCountText = subscriberCount(header),
            monthlyListenerCount = monthlyListeners(header),
        )
    }

    fun parseDetail(browseId: String, root: JsonObject): DetailPage {
        val isArtist = browseId.startsWith("UC") ||
            root["header"].o("musicImmersiveHeaderRenderer") != null ||
            root["header"].o("musicVisualHeaderRenderer") != null
        if (isArtist) {
            val artist = parseArtistPage(browseId, root)
            val subtitle = listOfNotNull(artist.monthlyListenerCount, artist.subscriberCountText)
                .filter { it.isNotBlank() }
                .joinToString(" • ")
            return DetailPage(
                browseId = browseId,
                title = artist.name,
                subtitle = subtitle,
                thumbnailUrl = artist.thumbnailUrl,
                type = BrowseType.ARTIST,
                songs = artist.songs,
                description = artist.description,
                sections = artist.shelves,
                continuation = continuationToken(root),
            )
        }

        val header = parseBrowseHeader(root)
        val description = parseDescription(root)
        val relatedShelves = collectRenderers(root, "musicCarouselShelfRenderer")
            .mapNotNull(::parseCarouselShelf)
            .filter { it.items.isNotEmpty() }

        val playlistShelf = parsePlaylistShelf(root)
        if (playlistShelf != null) {
            val inferredType = inferBrowseType(browseId, header?.subtitle.orEmpty(), default = BrowseType.PLAYLIST)
            return DetailPage(
                browseId = browseId,
                title = header?.title.orEmpty(),
                subtitle = header?.subtitle.orEmpty(),
                thumbnailUrl = header?.thumbnailUrl ?: playlistShelf.songs.firstOrNull()?.thumbnailUrl,
                type = inferredType,
                songs = playlistShelf.songs,
                description = description,
                sections = relatedShelves,
                continuation = playlistShelf.continuation,
            )
        }

        val songs = collectSongsDeep(root, albumIdHint = browseId.takeIf { it.startsWith("MPRE") }, albumTitleHint = header?.title)
        val inferredType = inferBrowseType(browseId, header?.subtitle.orEmpty(), default = BrowseType.OTHER)
        return DetailPage(
            browseId = browseId,
            title = header?.title.orEmpty(),
            subtitle = header?.subtitle.orEmpty(),
            thumbnailUrl = header?.thumbnailUrl ?: songs.firstOrNull()?.thumbnailUrl,
            type = inferredType,
            songs = songs,
            description = description,
            sections = relatedShelves,
            continuation = continuationToken(root),
        )
    }

    fun parseAlbumPlaylistId(root: JsonElement): String? {
        val header = HEADER_RENDERERS.firstNotNullOfOrNull {
            collectRenderers(root, it).firstOrNull()
        }
        if (header != null) {
            collectRenderers(header, "musicPlayButtonRenderer")
                .firstNotNullOfOrNull { it.playlistIdFromPlayAction() }
                ?.let { return it }
            collectRenderers(header, "buttonRenderer")
                .firstNotNullOfOrNull { it.playlistIdFromPlayAction() }
                ?.let { return it }
        }
        val canonical = root.o("microformat").o("microformatDataRenderer").s("urlCanonical")
            ?: return null
        return canonical.substringAfter("list=", "")
            .substringBefore('&')
            .takeIf { it.isNotBlank() }
    }

    // ---- Radio & Track Links (`next`) ---------------------------------------

    fun parseRadio(root: JsonObject): List<Song> {
        val out = LinkedHashMap<String, Song>()
        val replacements = HashMap<String, JsonObject>()
        val dropped = HashSet<String>()

        collectRenderers(root, "playlistPanelVideoWrapperRenderer").forEach { wrapper ->
            val primary = wrapper.o("primaryRenderer").o("playlistPanelVideoRenderer") ?: return@forEach
            val counterparts = wrapper.a("counterpart").orEmpty()
                .mapNotNull { it.o("counterpartRenderer").o("playlistPanelVideoRenderer") }
            val halves = listOfNotNull(primary) + counterparts
            val primaryId = primary.s("videoId") ?: return@forEach
            val audio = halves.firstOrNull { it.isAudioTrack() } ?: primary
            replacements[primaryId] = audio
            halves.filter { it !== primary }.mapNotNullTo(dropped) { it.s("videoId") }
        }

        collectRenderers(root, "playlistPanelVideoRenderer").forEach { renderer ->
            val id = renderer.s("videoId") ?: return@forEach
            if (id in dropped) return@forEach
            val song = parsePanelSong(replacements[id] ?: renderer) ?: return@forEach
            out.putIfAbsent(song.videoId, song)
        }
        return out.values.toList()
    }

    fun parseTrackLinks(root: JsonObject, videoId: String): TrackLinks? {
        val row = collectRenderers(root, "playlistPanelVideoRenderer")
            .firstOrNull { it.s("videoId") == videoId }
            ?: return null
        val song = parsePanelSong(row) ?: return null
        if (song.albumId == null && song.albumName == null && song.artistId == null && song.artist.isBlank()) {
            return null
        }
        return TrackLinks(
            albumId = song.albumId,
            albumName = song.albumName,
            artistId = song.artistId,
            artistName = song.artist.takeIf { it.isNotBlank() },
        )
    }

    // ---- Signed-in TV OAuth (`TVHTML5`) -------------------------------------

    fun parseTvAccountShelves(root: JsonObject): List<HomeShelf> {
        val initial = root.o("contents").o("tvBrowseRenderer").o("content")
            .o("tvSurfaceContentRenderer").o("content")
        val continuation = root.o("continuationContents")
        val surface = initial ?: continuation.o("tvSurfaceContentContinuation").o("content")
        val sectionList = surface.o("sectionListRenderer") ?: continuation.o("sectionListContinuation")
        val topGrid = surface.o("gridRenderer") ?: continuation.o("gridContinuation")

        val shelves = mutableListOf<HomeShelf>()
        sectionList.a("contents").orEmpty().forEach { entry ->
            val shelf = entry.o("shelfRenderer")
            if (shelf != null) {
                val content = shelf.o("content")
                val container = content.o("horizontalListRenderer")
                    ?: content.o("expandedShelfContentsRenderer")
                    ?: content.o("gridRenderer")
                val rawItems = container.a("items").orEmpty().ifEmpty { container.a("contents").orEmpty() }
                val items = rawItems.mapNotNull(::parseTvItem).distinctBy { it.videoId ?: it.browseId ?: it.title }
                if (items.isNotEmpty()) {
                    val title = tvShelfTitle(shelf).ifBlank { "Music" }
                    shelves += HomeShelf(
                        title = title,
                        items = items,
                        layout = ShelfLayout.CAROUSEL,
                        continuation = container?.let(::continuationToken),
                    )
                }
            } else {
                parseSectionShelf(entry)?.let(shelves::add)
                entry.o("gridRenderer")?.let { grid ->
                    val items = grid.a("items").orEmpty().mapNotNull(::parseTvItem)
                        .distinctBy { it.videoId ?: it.browseId ?: it.title }
                    if (items.isNotEmpty()) {
                        val title = grid.o("header").o("gridHeaderRenderer").o("title").runs()
                            .ifBlank { grid.o("title").label() }
                            .ifBlank { "Library" }
                        shelves += HomeShelf(
                            title = title,
                            items = items,
                            layout = ShelfLayout.CAROUSEL,
                            continuation = continuationToken(grid),
                        )
                    }
                }
            }
        }

        if (shelves.isEmpty() && topGrid != null) {
            val items = topGrid.a("items").orEmpty().mapNotNull(::parseTvItem)
                .distinctBy { it.videoId ?: it.browseId ?: it.title }
            if (items.isNotEmpty()) {
                val title = topGrid.o("header").o("gridHeaderRenderer").o("title").runs()
                    .ifBlank { topGrid.o("title").label() }
                    .ifBlank { "Playlists" }
                shelves += HomeShelf(
                    title = title,
                    items = items,
                    layout = ShelfLayout.CAROUSEL,
                    continuation = continuationToken(topGrid),
                )
            }
        }

        return shelves
    }

    fun parseTvPlaylistSongs(root: JsonObject): List<Song> {
        val out = LinkedHashMap<String, Song>()

        fun addSong(song: Song?) {
            if (song != null && song.videoId.isNotBlank()) {
                out.putIfAbsent(song.videoId, song)
            }
        }

        collectRenderers(root, "playlistVideoRenderer").forEach { addSong(parseTvVideoSong(it)) }
        collectRenderers(root, "tvMusicVideoRenderer").forEach { addSong(parseTvMusicVideoSong(it)) }
        collectRenderers(root, "tileRenderer").forEach { addSong(parseTvTileSong(it)) }
        collectRenderers(root, "videoRenderer").forEach { addSong(parseTvVideoSong(it)) }
        collectRenderers(root, "gridVideoRenderer").forEach { addSong(parseTvVideoSong(it)) }
        collectRenderers(root, "musicResponsiveListItemRenderer").forEach { addSong(parseResponsiveListItem(it)) }

        return out.values.toList()
    }

    // ---- Shelf & Renderer Helpers -------------------------------------------

    private fun parseSectionShelf(section: JsonElement): HomeShelf? =
        section.o("musicCarouselShelfRenderer")?.let(::parseCarouselShelf)
            ?: section.o("musicImmersiveCarouselShelfRenderer")?.let(::parseCarouselShelf)
            ?: section.o("musicShelfRenderer")?.let(::parsePlainShelf)

    private fun parseCarouselShelf(carousel: JsonObject): HomeShelf? {
        val header = carousel.o("header").o("musicCarouselShelfBasicHeaderRenderer")
            ?: carousel.o("header").o("musicImmersiveHeaderRenderer")
        val title = header.o("title").runs()
        val strapline = header.o("strapline").runs()
        val contents = carousel.a("contents").orEmpty()

        val parsed = contents.mapNotNull { item ->
            parseTwoRowItem(item.o("musicTwoRowItemRenderer"))
                ?: parseResponsiveListItem(item.o("musicResponsiveListItemRenderer"))?.toShelfItem()
                ?: parseBrowseShelfItem(item.o("musicResponsiveListItemRenderer"))
        }
        val items = if (VIDEO_WORD.containsMatchIn(title)) parsed.filter { it.videoId != null } else parsed
        if (items.isEmpty()) return null

        val shelfTitle = title.ifBlank { "For you" }
        val numPerColumn = carousel.s("numItemsPerColumn")?.toIntOrNull()
        val fromResponsiveList = contents.firstOrNull().o("musicResponsiveListItemRenderer") != null
        val layout = determineShelfLayout(shelfTitle, items, fromResponsiveList, numPerColumn)

        val moreEndpoint = header.o("moreContentButton").o("buttonRenderer")
            .o("navigationEndpoint").o("browseEndpoint")
            ?: header.o("title").a("runs")?.firstNotNullOfOrNull {
                it.o("navigationEndpoint").o("browseEndpoint")
            }
            ?: header.o("navigationEndpoint").o("browseEndpoint")

        return HomeShelf(
            title = shelfTitle,
            items = items,
            layout = layout,
            continuation = continuationToken(carousel),
            subtitle = strapline,
            moreBrowseId = moreEndpoint.s("browseId"),
            moreParams = moreEndpoint.s("params"),
        )
    }

    private fun parsePlainShelf(shelf: JsonObject): HomeShelf? {
        val title = shelf.o("title").runs()
        val items = shelf.a("contents").orEmpty().mapNotNull { item ->
            val row = item.o("musicResponsiveListItemRenderer")
            parseResponsiveListItem(row)?.toShelfItem()
                ?: parseBrowseShelfItem(row)
        }
        if (items.isEmpty()) return null
        val shelfTitle = title.ifBlank { "For you" }
        val layout = if (items.any { it.videoId != null }) ShelfLayout.QUICK_PICKS else ShelfLayout.CAROUSEL
        return HomeShelf(
            title = shelfTitle,
            items = items,
            layout = layout,
            continuation = continuationToken(shelf),
        )
    }

    private fun determineShelfLayout(
        title: String,
        items: List<ShelfItem>,
        fromResponsiveList: Boolean,
        numItemsPerColumn: Int?,
    ): ShelfLayout = when {
        fromResponsiveList && items.any { it.videoId != null } -> ShelfLayout.QUICK_PICKS
        numItemsPerColumn != null && numItemsPerColumn >= 3 -> ShelfLayout.QUICK_PICKS
        (title.equals("Quick picks", ignoreCase = true) || title.equals("Listen again", ignoreCase = true)) &&
            items.any { it.videoId != null } -> ShelfLayout.QUICK_PICKS
        numItemsPerColumn == 2 -> ShelfLayout.TWO_ROW
        else -> ShelfLayout.CAROUSEL
    }

    private data class PlaylistShelfResult(
        val songs: List<Song>,
        val continuation: String?,
    )

    private fun parsePlaylistShelf(root: JsonElement): PlaylistShelfResult? {
        val scope = root.o("continuationContents")
            ?: root.o("contents").o("twoColumnBrowseResultsRenderer").o("secondaryContents")
            ?: root.o("contents").o("singleColumnBrowseResultsRenderer").a("tabs")?.firstOrNull()
                .o("tabRenderer").o("content").o("sectionListRenderer")
            ?: return null
        val playlistScope = scope.o("musicPlaylistShelfContinuation")
            ?: collectRenderers(scope, "musicPlaylistShelfRenderer").firstOrNull()
            ?: return null
        val pageCredit = pageCredit(root)
        val songs = collectRenderers(playlistScope, "musicResponsiveListItemRenderer")
            .mapNotNull { parseResponsiveListItem(it, pageCredit) }
            .distinctBy { it.videoId }
        return PlaylistShelfResult(
            songs = songs,
            continuation = continuationToken(playlistScope),
        )
    }

    private fun collectSongsDeep(
        root: JsonElement,
        albumIdHint: String? = null,
        albumTitleHint: String? = null,
    ): List<Song> {
        val out = LinkedHashMap<String, Song>()
        val pageCredit = pageCredit(root).let { base ->
            if (base.albumId == null && albumIdHint != null) {
                base.copy(albumId = albumIdHint, albumName = base.albumName ?: albumTitleHint)
            } else {
                base
            }
        }
        fun walk(node: JsonElement) {
            when (node) {
                is JsonObject -> {
                    // Skip related carousels so album/detail track lists stay clean.
                    if (node.containsKey("musicCarouselShelfRenderer") ||
                        node.containsKey("musicImmersiveCarouselShelfRenderer")
                    ) {
                        return
                    }
                    (node["musicResponsiveListItemRenderer"] as? JsonObject)?.let { renderer ->
                        parseResponsiveListItem(renderer, pageCredit)?.let { out.putIfAbsent(it.videoId, it) }
                    }
                    node.values.forEach(::walk)
                }
                is JsonArray -> node.forEach(::walk)
                else -> Unit
            }
        }
        walk(root)
        return out.values.toList()
    }

    private fun parseResponsiveListItem(
        renderer: JsonObject?,
        fallback: Credits = Credits(),
    ): Song? {
        if (renderer == null) return null
        val videoId = renderer.o("playlistItemData").s("videoId")
            ?: renderer.o("overlay")
                .o("musicItemThumbnailOverlayRenderer").o("content")
                .o("musicPlayButtonRenderer").o("playNavigationEndpoint")
                .o("watchEndpoint").s("videoId")
            ?: renderer.o("navigationEndpoint").o("watchEndpoint").s("videoId")
            ?: return null

        val columns = renderer.a("flexColumns").orEmpty()
        val title = columns.getOrNull(0)
            .o("musicResponsiveListItemFlexColumnRenderer").o("text").runs()
        if (title.isBlank()) return null

        val subtitleRuns = columns.getOrNull(1)
            .o("musicResponsiveListItemFlexColumnRenderer").o("text").a("runs").orEmpty()
        val subtitle = subtitleRuns.joinToString("") { it.s("text").orEmpty() }
        val parts = subtitle.split(" • ", " · ").map(String::trim).filter { it.isNotBlank() }

        val duration = parts.lastOrNull()?.takeIf { DURATION.matches(it) }
            ?: renderer.a("fixedColumns").orEmpty().firstNotNullOfOrNull { column ->
                column.o("musicResponsiveListItemFixedColumnRenderer")
                    .o("text").runs().takeIf { DURATION.matches(it) }
            }

        val rowType = parts.firstOrNull { it.lowercase(Locale.ROOT) in TYPE_WORDS }?.lowercase(Locale.ROOT)
        val plainArtist = parts.firstOrNull {
            !DURATION.matches(it) && it.lowercase(Locale.ROOT) !in TYPE_WORDS && !TALLY.matches(it)
        }
        val allRuns = columns.flatMap {
            it.o("musicResponsiveListItemFlexColumnRenderer").o("text").a("runs").orEmpty()
        }
        val credits = creditsOf(allRuns)
        val creditedArtists = artistNamesFromRuns(subtitleRuns)
        val resolvedArtist = creditedArtists
            ?: credits.artistName?.takeIf { it.isNotBlank() }
            ?: plainArtist
            ?: fallback.artistName
            ?: "Unknown artist"

        val thumbnails = renderer.o("thumbnail").o("musicThumbnailRenderer")
            .o("thumbnail").a("thumbnails")
        val musicVideoType = renderer.findString("musicVideoType")
        val isEpisode = rowType == "episode" || musicVideoType == "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"
        val isVideo = !isEpisode && (
            rowType == "video" ||
                musicVideoType == "MUSIC_VIDEO_TYPE_OMV" ||
                musicVideoType == "MUSIC_VIDEO_TYPE_UGC" ||
                thumbnails.isNotSquare()
            )

        val artistRefs = completeArtistCredits(
            resolvedArtist,
            credits.artists.ifEmpty { fallback.artists },
        )

        return Song(
            videoId = videoId,
            title = title,
            artist = resolvedArtist,
            artists = artistRefs,
            albumId = credits.albumId ?: fallback.albumId,
            albumName = credits.albumName ?: fallback.albumName,
            thumbnailUrl = thumbnails.best(),
            durationText = duration,
            durationSeconds = duration.parseDurationSeconds(),
            artistId = credits.artistId ?: fallback.artistId ?: artistRefs.firstOrNull()?.browseId,
            isVideo = isVideo,
        )
    }

    private fun parseBrowseShelfItem(renderer: JsonObject?): ShelfItem? {
        if (renderer == null) return null
        val endpoint = renderer.o("navigationEndpoint").o("browseEndpoint") ?: return null
        val browseId = endpoint.s("browseId")?.takeIf { it.isNotBlank() } ?: return null
        val pageType = endpoint.o("browseEndpointContextSupportedConfigs")
            .o("browseEndpointContextMusicConfig").s("pageType").orEmpty()

        val columns = renderer.a("flexColumns").orEmpty()
        val title = columns.getOrNull(0)
            .o("musicResponsiveListItemFlexColumnRenderer").o("text").runs()
        if (title.isBlank()) return null
        val subtitle = columns.getOrNull(1)
            .o("musicResponsiveListItemFlexColumnRenderer").o("text").runs()
        if (VIDEO_WORD.containsMatchIn(title) || VIDEO_WORD.containsMatchIn(subtitle)) return null

        val type = when {
            "ALBUM" in pageType || browseId.startsWith("MPRE") -> BrowseType.ALBUM
            "ARTIST" in pageType || browseId.startsWith("UC") -> BrowseType.ARTIST
            "PLAYLIST" in pageType || browseId.startsWith("VL") || browseId.startsWith("PL") -> BrowseType.PLAYLIST
            else -> BrowseType.OTHER
        }
        return ShelfItem(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = renderer.o("thumbnail").o("musicThumbnailRenderer")
                .o("thumbnail").a("thumbnails").best(),
            videoId = null,
            browseId = browseId,
            type = type,
            artistId = browseId.takeIf { type == BrowseType.ARTIST },
            albumId = browseId.takeIf { type == BrowseType.ALBUM },
            albumName = title.takeIf { type == BrowseType.ALBUM },
        )
    }

    private fun parseCardShelfSong(renderer: JsonObject): Song? {
        val videoId = renderer.o("onTap").o("watchEndpoint").s("videoId") ?: return null
        val title = renderer.o("title").runs()
        if (title.isBlank()) return null

        val subtitleRuns = renderer.o("subtitle").a("runs").orEmpty()
        val subtitle = subtitleRuns.joinToString("") { it.s("text").orEmpty() }
        val parts = subtitle.split(" • ", " · ").map(String::trim).filter { it.isNotBlank() }
        val duration = parts.lastOrNull()?.takeIf { DURATION.matches(it) }
        val rowType = parts.firstOrNull { it.lowercase(Locale.ROOT) in TYPE_WORDS }?.lowercase(Locale.ROOT)
        val credits = creditsOf(subtitleRuns)
        val creditedArtists = artistNamesFromRuns(subtitleRuns)
        val plainArtist = parts.firstOrNull {
            !DURATION.matches(it) && it.lowercase(Locale.ROOT) !in TYPE_WORDS && !TALLY.matches(it)
        }
        val resolvedArtist = creditedArtists
            ?: credits.artistName?.takeIf { it.isNotBlank() }
            ?: plainArtist
            ?: "Unknown artist"
        val thumbnails = renderer.o("thumbnail").o("musicThumbnailRenderer")
            .o("thumbnail").a("thumbnails")
        val artistRefs = completeArtistCredits(resolvedArtist, credits.artists)

        return Song(
            videoId = videoId,
            title = title,
            artist = resolvedArtist,
            artists = artistRefs,
            albumId = credits.albumId,
            albumName = credits.albumName,
            thumbnailUrl = thumbnails.best(),
            durationText = duration,
            durationSeconds = duration.parseDurationSeconds(),
            artistId = credits.artistId ?: artistRefs.firstOrNull()?.browseId,
            isVideo = rowType == "video" || thumbnails.isNotSquare(),
        )
    }

    private fun parseCardShelfBrowse(renderer: JsonObject): ShelfItem? {
        val endpoint = renderer.o("onTap").o("browseEndpoint") ?: return null
        val browseId = endpoint.s("browseId")?.takeIf { it.isNotBlank() } ?: return null
        val pageType = endpoint.o("browseEndpointContextSupportedConfigs")
            .o("browseEndpointContextMusicConfig").s("pageType").orEmpty()
        if ("NON_MUSIC_AUDIO_TRACK" in pageType) return null
        val title = renderer.o("title").runs()
        if (title.isBlank()) return null
        val subtitle = renderer.o("subtitle").runs()
        if (VIDEO_WORD.containsMatchIn(title) || VIDEO_WORD.containsMatchIn(subtitle)) return null

        val type = when {
            "ALBUM" in pageType || browseId.startsWith("MPRE") -> BrowseType.ALBUM
            "ARTIST" in pageType || browseId.startsWith("UC") -> BrowseType.ARTIST
            "PLAYLIST" in pageType || browseId.startsWith("VL") || browseId.startsWith("PL") -> BrowseType.PLAYLIST
            else -> BrowseType.OTHER
        }
        return ShelfItem(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = renderer.o("thumbnail").o("musicThumbnailRenderer")
                .o("thumbnail").a("thumbnails").best(),
            videoId = null,
            browseId = browseId,
            type = type,
            artistId = browseId.takeIf { type == BrowseType.ARTIST },
            albumId = browseId.takeIf { type == BrowseType.ALBUM },
            albumName = title.takeIf { type == BrowseType.ALBUM },
        )
    }

    private fun cardShelfCredit(card: JsonObject): Credits? {
        val endpoint = card.o("onTap").o("browseEndpoint") ?: return null
        val pageType = endpoint.o("browseEndpointContextSupportedConfigs")
            .o("browseEndpointContextMusicConfig").s("pageType").orEmpty()
        if ("ARTIST" !in pageType) return null
        val name = card.o("title").runs().takeIf { it.isNotBlank() } ?: return null
        val id = endpoint.s("browseId")
        return Credits(
            artistId = id,
            artistName = name,
            artists = listOf(ArtistRef(name, id)),
        )
    }

    private fun parseTwoRowItem(renderer: JsonObject?): ShelfItem? {
        if (renderer == null) return null
        val title = renderer.o("title").runs()
        if (title.isBlank()) return null

        val endpoint = renderer.o("navigationEndpoint")
        val browseEndpoint = endpoint.o("browseEndpoint")
        val browseId = browseEndpoint.s("browseId")
        val pageType = browseEndpoint.o("browseEndpointContextSupportedConfigs")
            .o("browseEndpointContextMusicConfig").s("pageType").orEmpty()

        val videoId = endpoint.o("watchEndpoint").s("videoId")
            ?: browseId?.takeIf { it.startsWith("MPED") }?.removePrefix("MPED")
        val resolvedBrowseId = browseId?.takeUnless { it.startsWith("MPED") }
        val thumbnails = renderer.o("thumbnailRenderer").o("musicThumbnailRenderer")
            .o("thumbnail").a("thumbnails")
        val subtitleRuns = renderer.o("subtitle").a("runs").orEmpty()
        val subtitle = subtitleRuns.joinToString("") { it.s("text").orEmpty() }
        val credits = creditsOf(subtitleRuns)

        val isVideo = resolvedBrowseId == null && videoId != null && (
            thumbnails.isNotSquare() || renderer.s("aspectRatio")?.contains("16_9") == true
            )

        if (resolvedBrowseId != null &&
            !resolvedBrowseId.startsWith("VL") &&
            !resolvedBrowseId.startsWith("PL") &&
            !resolvedBrowseId.startsWith("MPRE") &&
            !resolvedBrowseId.startsWith("UC") &&
            (VIDEO_WORD.containsMatchIn(title) || VIDEO_WORD.containsMatchIn(subtitle))
        ) {
            return null
        }

        val type = when {
            isVideo -> BrowseType.VIDEO
            resolvedBrowseId == null && videoId != null -> BrowseType.SONG
            "ALBUM" in pageType || resolvedBrowseId?.startsWith("MPRE") == true -> BrowseType.ALBUM
            "ARTIST" in pageType || resolvedBrowseId?.startsWith("UC") == true -> BrowseType.ARTIST
            "PLAYLIST" in pageType || resolvedBrowseId?.startsWith("VL") == true ||
                resolvedBrowseId?.startsWith("PL") == true -> BrowseType.PLAYLIST
            else -> BrowseType.OTHER
        }

        return ShelfItem(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbnails.best(),
            videoId = videoId,
            browseId = resolvedBrowseId,
            type = type,
            artistId = credits.artistId ?: resolvedBrowseId.takeIf { type == BrowseType.ARTIST },
            albumId = credits.albumId ?: resolvedBrowseId.takeIf { type == BrowseType.ALBUM },
            albumName = credits.albumName ?: title.takeIf { type == BrowseType.ALBUM },
        )
    }

    private fun parsePanelSong(renderer: JsonObject): Song? {
        val videoId = renderer.s("videoId")?.takeIf { it.isNotBlank() } ?: return null
        val title = renderer.o("title").runs()
        if (title.isBlank()) return null

        val bylineRuns = renderer.o("longBylineText").a("runs").orEmpty()
            .ifEmpty { renderer.o("shortBylineText").a("runs").orEmpty() }
        val byline = bylineRuns.map { it.s("text").orEmpty() }
        val artist = byline.takeWhile { !it.contains("•") && !it.contains("·") }.joinToString("").trim()
        val credits = creditsOf(bylineRuns)
        val resolvedArtist = artist.ifBlank { credits.artistName.orEmpty() }.ifBlank { "Unknown artist" }
        val duration = renderer.o("lengthText").runs().takeIf { it.isNotBlank() }
        val artistRefs = completeArtistCredits(resolvedArtist, credits.artists)

        return Song(
            videoId = videoId,
            title = title,
            artist = resolvedArtist,
            artists = artistRefs,
            albumId = credits.albumId,
            albumName = credits.albumName,
            thumbnailUrl = renderer.o("thumbnail").a("thumbnails").best(),
            durationText = duration,
            durationSeconds = duration.parseDurationSeconds(),
            artistId = credits.artistId ?: artistRefs.firstOrNull()?.browseId,
            isVideo = byline.any { it.contains("views", ignoreCase = true) },
        )
    }

    // ---- TVHTML5 Item Helpers -----------------------------------------------

    private fun tvShelfTitle(shelf: JsonObject): String {
        val header = shelf.o("headerRenderer").o("shelfHeaderRenderer")
        return shelf.o("title").label()
            .ifBlank { header.o("title").label() }
            .ifBlank { header.o("avatarLockup").o("avatarLockupRenderer").o("title").label() }
    }

    private fun parseTvItem(item: JsonElement): ShelfItem? {
        val obj = item as? JsonObject ?: return null
        obj.o("musicTwoRowItemRenderer")?.let { return parseTwoRowItem(it) }
        obj.o("musicResponsiveListItemRenderer")?.let { row ->
            return parseResponsiveListItem(row)?.toShelfItem() ?: parseBrowseShelfItem(row)
        }
        obj.o("tvMusicVideoRenderer")?.let { music ->
            val song = parseTvMusicVideoSong(music) ?: return null
            return song.toShelfItem()
        }
        obj.o("tileRenderer")?.let { return parseTvTileItem(it) }
        obj.o("playlistRenderer")?.let { return parseTvPlaylistItem(it) }
        obj.o("gridPlaylistRenderer")?.let { return parseTvPlaylistItem(it) }
        obj.o("channelRenderer")?.let { return parseTvChannelItem(it) }
        obj.o("gridChannelRenderer")?.let { return parseTvChannelItem(it) }
        (obj.o("videoRenderer") ?: obj.o("gridVideoRenderer") ?: obj.o("playlistVideoRenderer")
            ?: obj.o("compactVideoRenderer"))?.let { video ->
            return parseTvVideoSong(video)?.toShelfItem()
        }
        return null
    }

    private fun parseTvTileItem(tile: JsonObject): ShelfItem? {
        val metadata = tile.o("metadata").o("tileMetadataRenderer")
        val header = tile.o("header").o("tileHeaderRenderer")
        val trackHeader = tile.o("header").o("trackTileHeaderRenderer")
        val endpoint = tile.o("onSelectCommand")
        val contentType = tile.s("contentType").orEmpty()
        val contentId = tile.s("contentId")

        val videoId = endpoint.o("watchEndpoint").s("videoId")
            ?: contentId.takeIf { contentType.endsWith("_VIDEO") }
        val playlistId = endpoint.o("watchPlaylistEndpoint").s("playlistId")
            ?: endpoint.o("watchEndpoint").s("playlistId").takeIf { contentType.endsWith("_PLAYLIST") }
            ?: contentId.takeIf { contentType.endsWith("_PLAYLIST") }
        val browseId = endpoint.o("browseEndpoint").s("browseId")
            ?: playlistId?.let { if (it.startsWith("VL")) it else "VL$it" }
            ?: contentId.takeIf { contentType.endsWith("_CHANNEL") }

        val title = metadata.o("title").label()
            .ifBlank { trackHeader.o("title").label() }
        if (title.isBlank()) return null

        val lines = metadata.a("lines").orEmpty().mapNotNull { line ->
            val parts = line.o("lineRenderer").a("items").orEmpty()
                .mapNotNull { it.o("lineItemRenderer").o("text").label().takeIf(String::isNotBlank) }
            parts.takeIf { it.isNotEmpty() }?.joinToString(" • ")
        }
        val subtitle = lines.joinToString(" • ")
        val thumbnails = (header ?: trackHeader).o("thumbnail").a("thumbnails")
        val duration = header.a("thumbnailOverlays").orEmpty()
            .firstNotNullOfOrNull { it.o("thumbnailOverlayTimeStatusRenderer").o("text").label().takeIf(String::isNotBlank) }
            ?: trackHeader.o("duration").label().takeIf(String::isNotBlank)

        val type = when {
            contentType.endsWith("_PLAYLIST") || playlistId != null || browseId?.startsWith("VL") == true -> BrowseType.PLAYLIST
            contentType.endsWith("_CHANNEL") || browseId?.startsWith("UC") == true -> BrowseType.ARTIST
            browseId?.startsWith("MPRE") == true -> BrowseType.ALBUM
            videoId != null -> BrowseType.SONG
            else -> BrowseType.OTHER
        }

        if (videoId == null && browseId == null) return null
        return ShelfItem(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbnails.best(),
            videoId = if (type == BrowseType.PLAYLIST) null else videoId,
            browseId = browseId,
            type = type,
            durationText = duration,
        )
    }

    private fun parseTvTileSong(tile: JsonObject): Song? {
        val item = parseTvTileItem(tile) ?: return null
        val vid = item.videoId ?: return null
        return Song(
            videoId = vid,
            title = item.title,
            artist = item.subtitle.artistFromSubtitle().ifBlank { "Unknown artist" },
            thumbnailUrl = item.thumbnailUrl,
            durationText = item.durationText,
            durationSeconds = item.durationText.parseDurationSeconds(),
        )
    }

    private fun parseTvMusicVideoSong(music: JsonObject): Song? {
        val videoId = music.o("navigationEndpoint").o("watchEndpoint").s("videoId")
            ?: music.s("videoId")
            ?: return null
        val title = music.o("primaryText").label()
        if (title.isBlank()) return null
        val artist = music.o("secondaryText").label().ifBlank { "Unknown artist" }
        val duration = music.o("lengthText").label().takeIf(String::isNotBlank)
        return Song(
            videoId = videoId,
            title = title,
            artist = artist,
            thumbnailUrl = music.o("thumbnail").a("thumbnails").best(),
            durationText = duration,
            durationSeconds = duration.parseDurationSeconds(),
        )
    }

    private fun parseTvVideoSong(video: JsonObject): Song? {
        val videoId = video.s("videoId")
            ?: video.o("navigationEndpoint").o("watchEndpoint").s("videoId")
            ?: return null
        val title = video.o("title").label().ifBlank { video.o("headline").label() }
        if (title.isBlank()) return null
        val bylineRuns = video.o("shortBylineText").a("runs")
            ?: video.o("longBylineText").a("runs")
            ?: video.o("ownerText").a("runs")
            ?: emptyList()
        val artist = video.o("shortBylineText").label()
            .ifBlank { video.o("ownerText").label() }
            .ifBlank { video.o("longBylineText").label() }
            .ifBlank { "Unknown artist" }
        val artistId = bylineRuns.firstNotNullOfOrNull {
            it.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.takeIf { id -> id.startsWith("UC") }
        }
        val duration = video.o("lengthText").label().takeIf(String::isNotBlank)
        return Song(
            videoId = videoId,
            title = title,
            artist = artist,
            artists = artistId?.let { listOf(ArtistRef(artist, it)) }.orEmpty(),
            thumbnailUrl = video.o("thumbnail").a("thumbnails").best(),
            durationText = duration,
            durationSeconds = duration.parseDurationSeconds(),
            artistId = artistId,
        )
    }

    private fun parseTvPlaylistItem(playlist: JsonObject): ShelfItem? {
        val playlistId = playlist.s("playlistId")
            ?: playlist.o("navigationEndpoint").o("browseEndpoint").s("browseId")
            ?: return null
        val title = playlist.o("title").label()
        if (title.isBlank()) return null
        val subtitle = playlist.o("videoCountText").label()
            .ifBlank { playlist.o("shortBylineText").label() }
        val browseId = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
        val thumb = playlist.o("thumbnail").a("thumbnails").best()
            ?: playlist.a("thumbnails")?.firstOrNull().o("thumbnails")?.let { null }
            ?: playlist.a("thumbnails")?.firstOrNull().a("thumbnails").best()
        return ShelfItem(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumb,
            videoId = null,
            browseId = browseId,
            type = BrowseType.PLAYLIST,
        )
    }

    private fun parseTvChannelItem(channel: JsonObject): ShelfItem? {
        val channelId = channel.s("channelId")
            ?: channel.o("navigationEndpoint").o("browseEndpoint").s("browseId")
            ?: return null
        val title = channel.o("title").label()
        if (title.isBlank()) return null
        return ShelfItem(
            title = title,
            subtitle = channel.o("subscriberCountText").label(),
            thumbnailUrl = channel.o("thumbnail").a("thumbnails").best(),
            videoId = null,
            browseId = channelId,
            type = BrowseType.ARTIST,
            artistId = channelId,
        )
    }

    // ---- Header, Description & Credit Helpers -------------------------------

    private data class BrowseHeader(
        val title: String,
        val subtitle: String,
        val thumbnailUrl: String?,
    )

    private fun parseBrowseHeader(root: JsonElement): BrowseHeader? {
        val header = HEADER_RENDERERS.firstNotNullOfOrNull {
            collectRenderers(root, it).firstOrNull()
        } ?: return null
        val title = header.o("title").runs()
        if (title.isBlank()) return null
        val subtitle = HEADER_CREDIT_LINES
            .map { header.o(it).runs() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" • ")
        return BrowseHeader(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = collectRenderers(header, "musicThumbnailRenderer").firstOrNull()
                .o("thumbnail").a("thumbnails").best(),
        )
    }

    private fun parseDescription(root: JsonElement): String? {
        val shelf = collectRenderers(root, "musicDescriptionShelfRenderer")
            .firstOrNull()?.o("description").runs()
        if (shelf.isNotBlank()) return shelf
        return (HEADER_RENDERERS + "musicImmersiveHeaderRenderer").firstNotNullOfOrNull { name ->
            collectRenderers(root, name).firstOrNull()
                ?.o("description").runs().takeIf { it.isNotBlank() }
        }
    }

    private fun artistName(header: JsonElement?): String? {
        val renderer = header.o("musicImmersiveHeaderRenderer")
            ?: header.o("musicVisualHeaderRenderer")
            ?: return null
        return renderer.o("title").runs().takeIf { it.isNotBlank() }
    }

    private fun artistThumbnail(header: JsonElement?): String? {
        if (header == null) return null
        val immersive = header.o("musicImmersiveHeaderRenderer")
        val visual = header.o("musicVisualHeaderRenderer")
        val renderer = (
            immersive.o("thumbnail")
                ?: visual.o("foregroundThumbnail")
                ?: visual.o("thumbnail")
            ).o("musicThumbnailRenderer")
            ?: collectRenderers(header, "musicThumbnailRenderer").firstOrNull()
        return renderer.o("thumbnail").a("thumbnails").best()
    }

    private fun subscriberCount(header: JsonElement?): String? {
        val immersive = header.o("musicImmersiveHeaderRenderer") ?: return null
        val button2 = immersive.o("subscriptionButton2").o("subscribeButtonRenderer")
        val button1 = immersive.o("subscriptionButton").o("subscribeButtonRenderer")
        return button2.o("subscriberCountWithSubscribeText").firstRunText()
            ?: button1.o("longSubscriberCountText").firstRunText()
            ?: button1.o("shortSubscriberCountText").firstRunText()
    }

    private fun monthlyListeners(header: JsonElement?): String? =
        header.o("musicImmersiveHeaderRenderer").o("monthlyListenerCount").firstRunText()

    private fun inferBrowseType(browseId: String, subtitle: String, default: BrowseType): BrowseType {
        val lower = subtitle.lowercase(Locale.ROOT)
        return when {
            browseId.startsWith("UC") -> BrowseType.ARTIST
            browseId.startsWith("MPRE") || lower.contains("album") || lower.contains("single") || lower.startsWith("ep") -> BrowseType.ALBUM
            browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RD") || lower.contains("playlist") -> BrowseType.PLAYLIST
            else -> default
        }
    }

    private data class Credits(
        val artistId: String? = null,
        val artistName: String? = null,
        val artists: List<ArtistRef> = emptyList(),
        val albumId: String? = null,
        val albumName: String? = null,
    )

    private fun creditsOf(runs: List<JsonElement>): Credits {
        var credits = Credits()
        val artists = mutableListOf<ArtistRef>()
        runs.forEach { run ->
            val browse = run.o("navigationEndpoint").o("browseEndpoint")
            val id = browse.s("browseId") ?: return@forEach
            val pageType = browse.o("browseEndpointContextSupportedConfigs")
                .o("browseEndpointContextMusicConfig").s("pageType").orEmpty()
            val name = run.s("text").orEmpty()
            when {
                "ARTIST" in pageType -> {
                    if (name.isNotBlank()) artists += ArtistRef(name = name, browseId = id)
                    if (credits.artistId == null) credits = credits.copy(artistId = id, artistName = name)
                }
                "ALBUM" in pageType -> {
                    if (credits.albumId == null) credits = credits.copy(albumId = id, albumName = name)
                }
            }
        }
        return if (artists.isEmpty()) credits else credits.copy(artists = artists)
    }

    private fun artistNamesFromRuns(runs: List<JsonElement>): String? {
        val groups = mutableListOf<MutableList<JsonElement>>(mutableListOf())
        runs.forEach { run ->
            if (run.s("text")?.trim() in setOf("•", "·")) {
                groups.add(mutableListOf())
            } else {
                groups.last() += run
            }
        }
        val artistGroup = groups.firstOrNull { group ->
            group.any { run ->
                val pageType = run.o("navigationEndpoint").o("browseEndpoint")
                    .o("browseEndpointContextSupportedConfigs")
                    .o("browseEndpointContextMusicConfig").s("pageType").orEmpty()
                "ARTIST" in pageType
            }
        } ?: return null
        return artistGroup.mapIndexedNotNull { index, run ->
            if (index % 2 != 0) return@mapIndexedNotNull null
            run.s("text")?.trim()?.takeIf { it.isNotBlank() }
        }.distinct().joinToString(", ").ifBlank { null }
    }

    private fun pageCredit(root: JsonElement): Credits {
        val header = HEADER_RENDERERS.firstNotNullOfOrNull {
            collectRenderers(root, it).firstOrNull()
        } ?: return Credits()
        val lines = HEADER_CREDIT_LINES.map { header.o(it).a("runs").orEmpty() }
        val parts = lines.flatMap { line ->
            line.joinToString("") { it.s("text").orEmpty() }.split(" • ", " · ").map(String::trim)
        }
        if (parts.none { it.lowercase(Locale.ROOT) in RELEASE_WORDS }) return Credits()
        val credits = creditsOf(lines.flatten())
        val creditedArtists = lines.firstNotNullOfOrNull(::artistNamesFromRuns)
        val albumTitle = header.o("title").runs().takeIf { it.isNotBlank() }
        if (creditedArtists != null) {
            return credits.copy(artistName = creditedArtists, albumName = credits.albumName ?: albumTitle)
        }
        val name = parts.firstOrNull {
            it.isNotBlank() && it.lowercase(Locale.ROOT) !in TYPE_WORDS && !TALLY.matches(it) &&
                !YEAR.matches(it) && !DURATION.matches(it)
        }
        return credits.copy(artistName = name, albumName = credits.albumName ?: albumTitle)
    }

    private fun completeArtistCredits(artistText: String, linked: List<ArtistRef>): List<ArtistRef> {
        if (linked.isNotEmpty() && artistText.isBlank()) return linked
        val byKey = LinkedHashMap<String, ArtistRef>()
        linked.forEach { ref ->
            val key = ref.name.trim().lowercase(Locale.ROOT)
            if (key.isNotBlank()) byKey.putIfAbsent(key, ref)
        }
        artistText.split(ARTIST_SPLIT)
            .map(String::trim)
            .filter { it.isNotBlank() && !it.equals("Unknown artist", ignoreCase = true) }
            .forEach { name ->
                val key = name.lowercase(Locale.ROOT)
                byKey.putIfAbsent(key, ArtistRef(name = name, browseId = null))
            }
        return byKey.values.toList()
    }

    private fun Song.toShelfItem(): ShelfItem = ShelfItem(
        title = title,
        subtitle = artist,
        thumbnailUrl = thumbnailUrl,
        videoId = videoId,
        browseId = null,
        type = if (isVideo) BrowseType.VIDEO else BrowseType.SONG,
        artistId = artistId,
        albumId = albumId,
        albumName = albumName,
        durationText = durationText,
    )

    private fun collectRenderers(root: JsonElement, name: String): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        fun walk(node: JsonElement) {
            when (node) {
                is JsonObject -> {
                    (node[name] as? JsonObject)?.let(out::add)
                    node.values.forEach(::walk)
                }
                is JsonArray -> node.forEach(::walk)
                else -> Unit
            }
        }
        walk(root)
        return out
    }

    private fun JsonElement.playlistIdFromPlayAction(): String? {
        val endpoint = o("playNavigationEndpoint") ?: o("navigationEndpoint") ?: this
        return endpoint.o("watchPlaylistEndpoint").s("playlistId")
            ?: endpoint.o("watchEndpoint").s("playlistId")
    }

    private fun JsonObject.isAudioTrack(): Boolean =
        o("navigationEndpoint").o("watchEndpoint")
            .o("watchEndpointMusicSupportedConfigs")
            .o("watchEndpointMusicConfig")
            .s("musicVideoType") == "MUSIC_VIDEO_TYPE_ATV"

    private val DURATION = Regex("""\d+:\d{2}(?::\d{2})?""")
    private val YEAR = Regex("""\d{4}""")
    private val ARTIST_SPLIT = Regex("""\s*(?:,|&|\bfeat\.?|\bft\.?)\s*""", RegexOption.IGNORE_CASE)
    private val TALLY = Regex(
        """[\d.,]+\s*[KMB]?\s+(plays|views|likes|songs|tracks|subscribers|hours?|minutes?|seconds?)\b.*""",
        RegexOption.IGNORE_CASE,
    )
    private val RELEASE_WORDS = setOf("album", "single", "ep")
    private val HEADER_RENDERERS = listOf("musicResponsiveHeaderRenderer", "musicDetailHeaderRenderer")
    private val HEADER_CREDIT_LINES = listOf("straplineTextOne", "subtitle")
    private val TYPE_WORDS = setOf(
        "song", "video", "album", "single", "ep", "artist", "playlist", "podcast", "episode",
    )
    private val VIDEO_WORD = Regex("""\bvideos?\b""", RegexOption.IGNORE_CASE)
}

// ---- Null-safe JSON helpers -------------------------------------------------

private fun JsonElement?.o(key: String): JsonObject? =
    (this as? JsonObject)?.get(key) as? JsonObject

private fun JsonElement?.a(key: String): JsonArray? =
    (this as? JsonObject)?.get(key) as? JsonArray

private fun JsonElement?.s(key: String): String? =
    ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull

private fun JsonElement?.findString(key: String): String? = when (this) {
    is JsonObject -> (this[key] as? JsonPrimitive)?.contentOrNull
        ?: values.firstNotNullOfOrNull { it.findString(key) }
    is JsonArray -> firstNotNullOfOrNull { it.findString(key) }
    else -> null
}

private fun JsonElement?.runs(): String =
    this.a("runs")?.joinToString("") { it.s("text").orEmpty() }.orEmpty()

private fun JsonElement?.firstRunText(): String? =
    this.a("runs")?.firstOrNull().s("text")

private fun JsonElement?.label(): String =
    this.s("simpleText")
        ?: this.s("content")
        ?: this.runs()

private fun JsonArray?.best(): String? {
    val raw = this?.lastOrNull().s("url")?.takeIf { it.isNotBlank() } ?: return null
    return if (raw.startsWith("//")) "https:$raw" else raw
}

private fun JsonArray?.isNotSquare(): Boolean {
    val last = this?.lastOrNull()
    val width = last.s("width")?.toDoubleOrNull() ?: return false
    val height = last.s("height")?.toDoubleOrNull() ?: return false
    if (width <= 0.0 || height <= 0.0) return false
    return width / height !in 0.85..1.15
}
