/*
 * BitChord by Kushagra Singh and contributors, via Nuvio One.
 * Adapted for Nuvio + IPTV Desktop. See MEDIA_CREDITS.md.
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv.music

import co.touchlab.kermit.Logger
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Suspend repository wrapping [YtMusicInnertube] and [YtMusicParser] with in-memory
 * mood/genre shelf caching and [Result] returns.
 */
internal open class YtMusicRepository(
    private val innertube: YtMusicInnertube = YtMusicInnertube(),
) {
    private val log = Logger.withTag(TAG)
    private val moodGenreShelfCache = ConcurrentHashMap<String, List<HomeShelf>>()

    open suspend fun home(region: String? = null): Result<HomeFeed> = call("home") {
        val raw = innertube.browse("FEmusic_home", region = region)
        HomeFeed(
            shelves = YtMusicParser.parseHome(raw),
            continuation = YtMusicParser.continuationToken(raw),
        )
    }

    open suspend fun moreHome(token: String, region: String? = null): Result<HomeFeed> = call("home:more") {
        val raw = innertube.browseContinuation(token, region = region)
        HomeFeed(
            shelves = YtMusicParser.parseHomeContinuation(raw),
            continuation = YtMusicParser.continuationToken(raw),
        )
    }

    open suspend fun moodAndGenres(region: String? = null): Result<List<MoodGenreSection>> =
        call("moods-and-genres") {
            YtMusicParser.parseMoodAndGenres(innertube.browse("FEmusic_moods_and_genres", region = region))
        }

    open suspend fun moodGenreShelves(
        browseId: String,
        params: String? = null,
        region: String? = null,
    ): Result<List<HomeShelf>> {
        val cacheKey = "${region.orEmpty()}:$browseId:${params.orEmpty()}"
        moodGenreShelfCache[cacheKey]?.let { return Result.success(it) }
        return call("mood-genre:$browseId") {
            YtMusicParser.parseHome(innertube.browse(browseId, params = params, region = region))
        }.also { result ->
            result.getOrNull()?.let { moodGenreShelfCache.putIfAbsent(cacheKey, it) }
        }
    }

    open suspend fun newReleases(region: String? = null): Result<List<HomeShelf>> = call("new-releases") {
        coroutineScope {
            val albums = async {
                runCatching { YtMusicParser.parseHome(innertube.browse("FEmusic_new_releases_albums", region = region)) }
                    .getOrDefault(emptyList())
            }
            val all = async {
                runCatching { YtMusicParser.parseHome(innertube.browse("FEmusic_new_releases", region = region)) }
                    .getOrDefault(emptyList())
            }
            val combined = (albums.await() + all.await())
                .distinctBy { shelf -> shelf.title.ifBlank { shelf.items.firstOrNull()?.title.orEmpty() } }
            combined.withoutRepeatsOf(emptyList())
        }
    }

    open suspend fun charts(region: String? = null): Result<List<HomeShelf>> = call("charts") {
        YtMusicParser.parseHome(
            innertube.browse("FEmusic_charts", params = CHARTS_PARAMS, region = region),
        )
    }

    open suspend fun searchPage(
        query: String,
        filter: SearchFilter = SearchFilter.ALL,
        region: String? = null,
    ): Result<SearchPage> = call("search:${filter.name}") {
        val page = YtMusicParser.parseSearchPage(
            innertube.search(query, params = filter.params, region = region),
            includeVideos = filter == SearchFilter.VIDEOS,
        )
        page.copy(rows = page.rows.distinctBy(::searchIdentityKey))
    }

    open suspend fun searchContinuation(
        token: String,
        filter: SearchFilter = SearchFilter.ALL,
        region: String? = null,
    ): Result<SearchPage> = call("search:continuation") {
        val page = YtMusicParser.parseSearchPage(
            innertube.searchContinuation(token, region = region),
            includeVideos = filter == SearchFilter.VIDEOS,
        )
        page.copy(rows = page.rows.distinctBy(::searchIdentityKey))
    }

    open suspend fun searchSuggestions(
        input: String,
        region: String? = null,
    ): Result<List<String>> = call("search:suggest") {
        YtMusicParser.parseSearchSuggestions(innertube.searchSuggestions(input, region = region))
    }

    open suspend fun artistPage(
        browseId: String,
        region: String? = null,
    ): Result<ArtistPage> = call("artist:$browseId") {
        YtMusicParser.parseArtistPage(browseId, innertube.browse(browseId, region = region))
    }

    open suspend fun detail(
        browseId: String,
        region: String? = null,
    ): Result<DetailPage> = call("detail:$browseId") {
        allPages(firstDetailPage(browseId, region)) { token ->
            YtMusicParser.parseDetail(browseId = "", root = innertube.browseContinuation(token, region = region))
        }
    }

    private suspend fun firstDetailPage(browseId: String, region: String?): DetailPage {
        val raw = innertube.browse(browseId, region = region)
        val parsed = YtMusicParser.parseDetail(browseId, raw)
        if (!browseId.startsWith("MPREb")) return parsed

        val backingPlaylist = YtMusicParser.parseAlbumPlaylistId(raw) ?: return parsed
        val playlistRaw = runCatching {
            innertube.browse("VL${backingPlaylist.removePrefix("VL")}", region = region)
        }.getOrNull() ?: return parsed
        val playlistDetail = YtMusicParser.parseDetail(browseId, playlistRaw)
        val useBacking = playlistDetail.songs.size > parsed.songs.size ||
            (playlistDetail.songs.isNotEmpty() && playlistDetail.continuation != null)
        if (!useBacking) return parsed

        return parsed.copy(
            songs = playlistDetail.songs.map { song ->
                if (song.albumId == null) song.copy(albumId = browseId, albumName = song.albumName ?: parsed.title)
                else song
            },
            continuation = playlistDetail.continuation,
        )
    }

    /**
     * A long playlist comes about 100 songs at a time: the rest is added, so Play and Download all
     * cover the whole list. A page that fails keeps what was read.
     */
    internal suspend fun allPages(first: DetailPage, more: suspend (String) -> DetailPage): DetailPage {
        if (first.type == BrowseType.ARTIST) return first
        var songs = first.songs
        var token = first.continuation
        val seen = HashSet<String>()
        while (songs.isNotEmpty() && !token.isNullOrBlank() && seen.add(token) && seen.size <= MAX_PAGES) {
            val page = try {
                more(token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.w { "a later page failed: ${e.message}" }
                break
            }
            val known = songs.mapTo(HashSet()) { it.videoId }
            val added = page.songs.filter { it.videoId !in known }
            if (added.isEmpty()) break
            songs = songs + added
            token = page.continuation
        }
        return first.copy(songs = songs, continuation = null)
    }

    open suspend fun moreDetail(
        token: String,
        region: String? = null,
    ): Result<DetailPage> = call("detail:more") {
        val raw = innertube.browseContinuation(token, region = region)
        YtMusicParser.parseDetail(browseId = "", root = raw)
    }

    open suspend fun radio(
        videoId: String,
        region: String? = null,
    ): Result<List<Song>> = call("radio:$videoId") {
        YtMusicParser.parseRadio(innertube.next(videoId, region = region))
    }

    open suspend fun trackLinks(
        videoId: String,
        region: String? = null,
    ): Result<TrackLinks?> = call("trackLinks:$videoId") {
        YtMusicParser.parseTrackLinks(innertube.next(videoId, region = region), videoId)
    }

    open suspend fun accountHome(
        auth: MusicAuthHeader,
        region: String? = null,
    ): Result<List<HomeShelf>> = call("account:home") {
        YtMusicParser.parseTvAccountShelves(
            innertube.browseTvAccount("FEtopics_music", auth = auth, region = region),
        )
    }

    open suspend fun accountLibrary(
        auth: MusicAuthHeader,
        region: String? = null,
    ): Result<List<HomeShelf>> = call("account:library") {
        coroutineScope {
            val likedJob = async {
                runCatching {
                    val raw = innertube.browseTvAccount(LIKED_MUSIC_BROWSE_ID, auth = auth, region = region)
                    YtMusicParser.parseTvPlaylistSongs(raw)
                }
            }
            val playlistsJob = async {
                runCatching {
                    val raw = innertube.browseTvAccount(ACCOUNT_PLAYLISTS_BROWSE_ID, auth = auth, region = region)
                    YtMusicParser.parseTvAccountShelves(raw)
                }
            }
            val likedResult = likedJob.await()
            val playlistsResult = playlistsJob.await()
            if (likedResult.isFailure && playlistsResult.isFailure) {
                throw (likedResult.exceptionOrNull() ?: playlistsResult.exceptionOrNull()!!)
            }

            buildList {
                val likedSongs = likedResult.getOrDefault(emptyList())
                if (likedSongs.isNotEmpty()) {
                    add(
                        HomeShelf(
                            title = "Liked Music",
                            items = likedSongs.map { song ->
                                ShelfItem(
                                    title = song.title,
                                    subtitle = song.artist,
                                    thumbnailUrl = song.thumbnailUrl,
                                    videoId = song.videoId,
                                    browseId = null,
                                    type = if (song.isVideo) BrowseType.VIDEO else BrowseType.SONG,
                                    artistId = song.artistId,
                                    albumId = song.albumId,
                                    albumName = song.albumName,
                                    durationText = song.durationText,
                                )
                            },
                            layout = ShelfLayout.QUICK_PICKS,
                        ),
                    )
                }
                addAll(playlistsResult.getOrDefault(emptyList()))
            }
        }
    }

    open suspend fun accountPlaylistSongs(
        playlistId: String,
        auth: MusicAuthHeader,
        region: String? = null,
    ): Result<List<Song>> = call("account:playlist:$playlistId") {
        val normalizedId = when {
            playlistId.startsWith("VL") || playlistId.startsWith("FE") -> playlistId
            else -> "VL$playlistId"
        }
        val first = innertube.browseTvAccount(normalizedId, auth = auth, region = region)
        val songs = LinkedHashMap<String, Song>()
        YtMusicParser.parseTvPlaylistSongs(first).forEach { songs.putIfAbsent(it.videoId, it) }
        var token = YtMusicParser.continuationToken(first)
        val seen = HashSet<String>()
        while (songs.isNotEmpty() && token != null && seen.add(token) && seen.size <= MAX_PAGES) {
            val next = try {
                innertube.browseTvAccount(auth = auth, region = region, continuation = token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                break
            }
            YtMusicParser.parseTvPlaylistSongs(next).forEach { songs.putIfAbsent(it.videoId, it) }
            token = YtMusicParser.continuationToken(next)
        }
        songs.values.toList()
    }

    private fun searchIdentityKey(result: SearchResult): String = when (result) {
        is SearchResult.TopTrack -> "v:${result.song.videoId}"
        is SearchResult.Track -> "v:${result.song.videoId}"
        is SearchResult.Browse -> "b:${result.item.browseId ?: result.item.title}"
    }

    private suspend fun <T> call(label: String, block: suspend () -> T): Result<T> =
        withContext(Dispatchers.IO) {
            runCatching { block() }
                .onFailure { if (it is CancellationException) throw it }
                .onSuccess { log.d { "$label ok" } }
                .onFailure { log.w { "$label failed: ${it.message}" } }
        }

    companion object {
        private const val TAG = "YtMusicRepository"
        private const val MAX_PAGES = 50
        private const val CHARTS_PARAMS = "sgYPRkVtdXNpY19leHBsb3Jl"
        private const val LIKED_MUSIC_BROWSE_ID = "VLLM"
        private const val ACCOUNT_PLAYLISTS_BROWSE_ID = "FEplaylist_aggregation"
    }
}
