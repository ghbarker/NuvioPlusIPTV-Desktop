/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv.music

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.tv.DeskSettings
import com.nuvio.app.tv.MediaDesk
import com.nuvio.app.tv.MusicEntry
import com.nuvio.app.tv.NuTubeSettings
import com.nuvio.app.tv.TvYouTubeAuth
import com.nuvio.app.tv.WindowsDownloads
import com.nuvio.app.tv.WindowsTv
import java.io.Closeable
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

internal enum class UnifiedMusicTab(val label: String) {
    Home("Home"),
    Discover("Discover"),
    Explore("Explore"),
    Library("Library"),
    Local("Local"),
    Search("Search"),
}

internal data class UnifiedHomeState(
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val shelves: List<HomeShelf> = emptyList(),
    val continuation: String? = null,
    val error: String? = null,
    val curation: MusicCuration = MusicCuration(),
    val curationLoading: Boolean = false,
    val accountShelves: List<HomeShelf> = emptyList(),
)

internal data class UnifiedExploreState(
    val loading: Boolean = false,
    val extrasLoading: Boolean = false,
    val sections: List<MoodGenreSection> = emptyList(),
    val selectedMood: MoodGenre? = null,
    val moodLoading: Boolean = false,
    val moodShelves: List<HomeShelf> = emptyList(),
    val moodError: String? = null,
    val releases: List<HomeShelf> = emptyList(),
    val charts: List<HomeShelf> = emptyList(),
    val error: String? = null,
)

internal data class UnifiedSearchState(
    val query: String = "",
    val filter: SearchFilter = SearchFilter.ALL,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val rows: List<SearchResult> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val continuation: String? = null,
    val error: String? = null,
)

internal data class UnifiedAccountLibraryState(
    val signedIn: Boolean = false,
    val loading: Boolean = false,
    val liked: List<Song> = emptyList(),
    val playlists: List<ShelfItem> = emptyList(),
    val error: String? = null,
)

internal data class UnifiedDetailState(
    val page: DetailPage? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

internal class UnifiedMusicController(
    val profile: String,
    val settings: DeskSettings,
    val host: WindowsDownloads,
    val repository: YtMusicRepository = YtMusicRepository(),
) : Closeable {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val auth: TvYouTubeAuth = TvYouTubeAuth.forProfile(profile)
    val store: DesktopStorage.Store = DesktopStorage.store("music-unified-$profile")
    val curator: WindowsMusicCurator = WindowsMusicCurator(store, repository)
    val onlineDownloads: WindowsOnlineMusicDownloads = WindowsOnlineMusicDownloads(
        owner = profile,
        folderProvider = {
            host.library?.shelf?.value?.folder?.let(::File)
                ?: host.library?.defaultFolder
                ?: DesktopStorage.rootDir.resolve("downloads/music/$profile").toFile()
        },
        qualityProvider = { settings.musicDownloadQuality },
        wifiOnlyProvider = { settings.musicWifiOnlyDownloads },
        store = store,
    )

    private val _tab = MutableStateFlow(UnifiedMusicTab.Home)
    val tab: StateFlow<UnifiedMusicTab> = _tab.asStateFlow()

    private val _home = MutableStateFlow(UnifiedHomeState(curation = curator.loadCached() ?: MusicCuration()))
    val home: StateFlow<UnifiedHomeState> = _home.asStateFlow()

    private val _explore = MutableStateFlow(UnifiedExploreState())
    val explore: StateFlow<UnifiedExploreState> = _explore.asStateFlow()

    private val _search = MutableStateFlow(UnifiedSearchState())
    val search: StateFlow<UnifiedSearchState> = _search.asStateFlow()

    private val _accountLibrary = MutableStateFlow(UnifiedAccountLibraryState(signedIn = auth.signedIn))
    val accountLibrary: StateFlow<UnifiedAccountLibraryState> = _accountLibrary.asStateFlow()

    private val _detail = MutableStateFlow(UnifiedDetailState())
    val detail: StateFlow<UnifiedDetailState> = _detail.asStateFlow()

    private val _likedOnlineSongs = MutableStateFlow(loadLikedOnline())
    val likedOnlineSongs: StateFlow<List<Song>> = _likedOnlineSongs.asStateFlow()

    private var homeJob: Job? = null
    private var homeMoreJob: Job? = null
    private var curationJob: Job? = null
    private var exploreJob: Job? = null
    private var moodJob: Job? = null
    private var searchJob: Job? = null
    private var searchMoreJob: Job? = null
    private var suggestJob: Job? = null
    private var libraryJob: Job? = null
    private var detailJob: Job? = null
    private var radioJob: Job? = null

    private fun currentRegion(): String =
        NuTubeSettings.forProfile(profile).region.ifBlank { Locale.getDefault().country.ifBlank { "US" } }

    private suspend fun authHeader(): MusicAuthHeader? {
        if (!auth.signedIn) return null
        val token = auth.accessToken() ?: return null
        return MusicAuthHeader(accessToken = token, pageId = auth.selectedPageId)
    }

    fun selectTab(next: UnifiedMusicTab) {
        _tab.value = next
        if (_detail.value.page != null || _detail.value.loading || _detail.value.error != null) {
            closeDetail()
        }
        when (next) {
            UnifiedMusicTab.Home, UnifiedMusicTab.Discover -> {
                if (_home.value.shelves.isEmpty() && !_home.value.loading) loadHome()
                else refreshCurationIfStale()
            }
            UnifiedMusicTab.Explore -> {
                if (_explore.value.sections.isEmpty() && !_explore.value.loading) loadExplore()
            }
            UnifiedMusicTab.Library -> {
                loadAccountLibrary(force = false)
            }
            UnifiedMusicTab.Local, UnifiedMusicTab.Search -> Unit
        }
    }

    fun onAccountChanged() {
        _accountLibrary.update {
            UnifiedAccountLibraryState(signedIn = auth.signedIn)
        }
        loadHome(force = true)
        if (_tab.value == UnifiedMusicTab.Library || auth.signedIn) {
            loadAccountLibrary(force = true)
        }
    }

    fun loadHome(force: Boolean = false) {
        if (!force && (_home.value.loading || _home.value.shelves.isNotEmpty())) {
            refreshCurationIfStale()
            return
        }
        homeJob?.cancel()
        homeJob = scope.launch {
            _home.update { it.copy(loading = true, error = null) }
            val region = currentRegion()
            val ytJob = async { repository.home(region) }
            val acctJob = async {
                val header = authHeader() ?: return@async emptyList()
                repository.accountHome(header, region).getOrDefault(emptyList())
            }
            val ytResult = ytJob.await()
            val acctShelves = acctJob.await()
            ytResult.onSuccess { feed ->
                _home.update {
                    it.copy(
                        loading = false,
                        shelves = feed.shelves,
                        continuation = feed.continuation,
                        accountShelves = acctShelves,
                        error = null,
                    )
                }
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                _home.update {
                    it.copy(
                        loading = false,
                        accountShelves = acctShelves,
                        error = if (it.shelves.isEmpty() && acctShelves.isEmpty()) {
                            failure.message ?: tx(Res.string.wct_could_not_load_youtube_music_home)
                        } else null,
                    )
                }
            }
            refreshCurationIfStale(force = force)
        }
    }

    fun loadMoreHome() {
        val state = _home.value
        val token = state.continuation?.takeIf { it.isNotBlank() } ?: return
        if (state.loading || state.loadingMore) return
        homeMoreJob?.cancel()
        homeMoreJob = scope.launch {
            _home.update { it.copy(loadingMore = true) }
            repository.moreHome(token, currentRegion()).onSuccess { feed ->
                _home.update { current ->
                    val merged = current.shelves + feed.shelves.withoutRepeatsOf(current.shelves)
                    current.copy(
                        loadingMore = false,
                        shelves = merged,
                        continuation = feed.continuation,
                    )
                }
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                _home.update { it.copy(loadingMore = false) }
            }
        }
    }

    private fun refreshCurationIfStale(force: Boolean = false) {
        if (curationJob?.isActive == true && !force) return
        curationJob?.cancel()
        curationJob = scope.launch {
            val liked = (_accountLibrary.value.liked + _likedOnlineSongs.value).distinctBy { it.videoId }
            val recents = curator.history.recents(30).map {
                Song(
                    videoId = it.videoId,
                    title = it.title,
                    artist = it.artist,
                    thumbnailUrl = it.thumbnailUrl,
                    artistId = it.artistId,
                )
            }
            val fp = curator.fingerprint(liked = liked, recents = recents)
            val current = _home.value.curation
            if (!force && !current.isEmpty && !curator.isStale(current, fp)) return@launch
            if (liked.isEmpty() && recents.isEmpty() && curator.history.allTracks().isEmpty()) return@launch
            _home.update { it.copy(curationLoading = true) }
            val built = runCatching {
                curator.build(liked = liked, recents = recents, region = currentRegion())
            }.getOrNull()
            // Offline: the saved mixes stay, unless there are none ([WindowsMusicCurator.build] saves a good one).
            if (built != null && built.replaces(current)) {
                _home.update { it.copy(curation = built, curationLoading = false) }
            } else {
                _home.update { it.copy(curationLoading = false) }
            }
        }
    }

    fun loadExplore(force: Boolean = false) {
        val current = _explore.value
        if (!force && (current.loading || current.sections.isNotEmpty())) return
        exploreJob?.cancel()
        exploreJob = scope.launch {
            _explore.update { it.copy(loading = true, extrasLoading = true, error = null) }
            val region = currentRegion()
            val moodsTask = async { repository.moodAndGenres(region) }
            val releasesTask = async { repository.newReleases(region) }
            val chartsTask = async { repository.charts(region) }

            val moodsResult = moodsTask.await()
            moodsResult.onSuccess { sections ->
                _explore.update { it.copy(loading = false, sections = sections, error = null) }
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                _explore.update {
                    it.copy(
                        loading = false,
                        error = failure.message ?: tx(Res.string.wct_could_not_load_moods_and_genres),
                    )
                }
            }

            val releases = releasesTask.await().getOrDefault(emptyList())
            val charts = chartsTask.await().getOrDefault(emptyList())
            _explore.update {
                it.copy(
                    extrasLoading = false,
                    releases = releases,
                    charts = charts,
                    error = if (it.sections.isEmpty() && releases.isEmpty() && charts.isEmpty()) it.error else null,
                )
            }
        }
    }

    fun openMood(mood: MoodGenre) {
        moodJob?.cancel()
        _explore.update {
            it.copy(
                selectedMood = mood,
                moodLoading = true,
                moodShelves = emptyList(),
                moodError = null,
            )
        }
        moodJob = scope.launch {
            repository.moodGenreShelves(mood.browseId, mood.params, currentRegion())
                .onSuccess { shelves ->
                    _explore.update {
                        if (it.selectedMood != mood) it
                        else it.copy(moodLoading = false, moodShelves = shelves, moodError = null)
                    }
                }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    _explore.update {
                        if (it.selectedMood != mood) it
                        else it.copy(
                            moodLoading = false,
                            moodError = failure.message ?: tx(Res.string.wct_could_not_load_x, mood.title),
                        )
                    }
                }
        }
    }

    fun closeMood() {
        moodJob?.cancel()
        _explore.update {
            it.copy(selectedMood = null, moodLoading = false, moodShelves = emptyList(), moodError = null)
        }
    }

    fun loadAccountLibrary(force: Boolean = false) {
        val signedIn = auth.signedIn
        if (!signedIn) {
            _accountLibrary.value = UnifiedAccountLibraryState(signedIn = false)
            return
        }
        val current = _accountLibrary.value
        if (!force && (current.loading || current.liked.isNotEmpty() || current.playlists.isNotEmpty())) return
        libraryJob?.cancel()
        libraryJob = scope.launch {
            _accountLibrary.update { it.copy(signedIn = true, loading = true, error = null) }
            val header = authHeader()
            if (header == null) {
                _accountLibrary.update {
                    it.copy(signedIn = auth.signedIn, loading = false, error = tx(Res.string.wct_sign_in_to_load_your_youtube_music_libra))
                }
                return@launch
            }
            repository.accountLibrary(header, currentRegion()).onSuccess { shelves ->
                val likedShelf = shelves.firstOrNull { it.title.equals("Liked Music", ignoreCase = true) }
                val likedSongs = likedShelf?.items.orEmpty().mapNotNull { it.toSong() }
                val playlistItems = shelves
                    .filterNot { it === likedShelf }
                    .flatMap { it.items }
                    .distinctBy { it.browseId ?: it.title }
                _accountLibrary.value = UnifiedAccountLibraryState(
                    signedIn = true,
                    loading = false,
                    liked = likedSongs,
                    playlists = playlistItems,
                    error = null,
                )
                if (likedSongs.isNotEmpty()) refreshCurationIfStale()
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                _accountLibrary.update {
                    it.copy(
                        signedIn = true,
                        loading = false,
                        error = failure.message ?: tx(Res.string.wct_could_not_load_youtube_music_library),
                    )
                }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _search.update { it.copy(query = query) }
        suggestJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            _search.update { it.copy(suggestions = emptyList()) }
            return
        }
        suggestJob = scope.launch {
            delay(220)
            val list = repository.searchSuggestions(trimmed, currentRegion()).getOrDefault(emptyList())
            _search.update { current ->
                if (current.query.trim() == trimmed) current.copy(suggestions = list.take(8)) else current
            }
        }
    }

    fun submitSearch(query: String = _search.value.query, filter: SearchFilter = _search.value.filter) {
        val trimmed = query.trim()
        suggestJob?.cancel()
        if (trimmed.isEmpty()) {
            _search.update {
                it.copy(query = "", filter = filter, rows = emptyList(), suggestions = emptyList(), continuation = null, error = null)
            }
            return
        }
        searchJob?.cancel()
        searchMoreJob?.cancel()
        _search.update {
            it.copy(
                query = trimmed,
                filter = filter,
                loading = true,
                loadingMore = false,
                suggestions = emptyList(),
                error = null,
            )
        }
        searchJob = scope.launch {
            repository.searchPage(trimmed, filter, currentRegion()).onSuccess { page ->
                _search.update {
                    it.copy(
                        loading = false,
                        rows = page.rows,
                        continuation = page.continuation,
                        error = null,
                    )
                }
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                _search.update {
                    it.copy(
                        loading = false,
                        error = failure.message ?: tx(Res.string.wct_search_failed),
                    )
                }
            }
        }
    }

    fun setSearchFilter(filter: SearchFilter) {
        val query = _search.value.query.trim()
        _search.update { it.copy(filter = filter) }
        if (query.isNotEmpty()) submitSearch(query, filter)
    }

    fun loadMoreSearch() {
        val current = _search.value
        val token = current.continuation?.takeIf { it.isNotBlank() } ?: return
        if (current.loading || current.loadingMore) return
        searchMoreJob?.cancel()
        searchMoreJob = scope.launch {
            _search.update { it.copy(loadingMore = true) }
            repository.searchContinuation(token, current.filter, currentRegion()).onSuccess { page ->
                _search.update { state ->
                    val existingKeys = state.rows.mapTo(HashSet()) { searchKey(it) }
                    val added = page.rows.filter { existingKeys.add(searchKey(it)) }
                    state.copy(
                        loadingMore = false,
                        rows = state.rows + added,
                        continuation = page.continuation,
                    )
                }
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                _search.update { it.copy(loadingMore = false) }
            }
        }
    }

    fun openDetail(
        browseId: String,
        title: String = "",
        subtitle: String = "",
        art: String? = null,
        type: BrowseType = inferBrowseType(browseId),
    ) {
        val cleanId = browseId.trim()
        if (cleanId.isEmpty()) return
        detailJob?.cancel()
        _detail.value = UnifiedDetailState(
            page = DetailPage(
                browseId = cleanId,
                title = title.ifBlank { tx(Res.string.wct_loading) },
                subtitle = subtitle,
                thumbnailUrl = art,
                type = type,
            ),
            loading = true,
            error = null,
        )
        detailJob = scope.launch {
            val region = currentRegion()
            val resolvedType = if (type == BrowseType.OTHER) inferBrowseType(cleanId) else type
            val result: Result<DetailPage> = when {
                cleanId.startsWith("account:playlist:") -> {
                    val playlistId = cleanId.removePrefix("account:playlist:")
                    val header = authHeader()
                    if (header == null) {
                        Result.failure(IllegalStateException(tx(Res.string.wct_sign_in_to_open_this_playlist)))
                    } else {
                        repository.accountPlaylistSongs(playlistId, header, region).map { songs ->
                            DetailPage(
                                browseId = cleanId,
                                title = title.ifBlank { tx(Res.string.wct_playlist) },
                                subtitle = subtitle.ifBlank { tx(Res.string.wct_x_songs, songs.size) },
                                thumbnailUrl = art ?: songs.firstOrNull()?.thumbnailUrl,
                                type = BrowseType.PLAYLIST,
                                songs = songs,
                            )
                        }
                    }
                }
                resolvedType == BrowseType.ARTIST || cleanId.startsWith("UC") -> {
                    repository.artistPage(cleanId, region).map { artist ->
                        DetailPage(
                            browseId = artist.browseId,
                            title = artist.name.ifBlank { title },
                            subtitle = listOfNotNull(
                                artist.monthlyListenerCount?.takeIf { it.isNotBlank() },
                                artist.subscriberCountText?.takeIf { it.isNotBlank() },
                            ).joinToString(" · ").ifBlank { subtitle },
                            thumbnailUrl = artist.thumbnailUrl ?: art,
                            type = BrowseType.ARTIST,
                            songs = artist.songs,
                            description = artist.description,
                            sections = artist.shelves,
                        )
                    }
                }
                else -> repository.detail(cleanId, region).map { detail ->
                    detail.copy(
                        title = detail.title.ifBlank { title },
                        subtitle = detail.subtitle.ifBlank { subtitle },
                        thumbnailUrl = detail.thumbnailUrl ?: art,
                        type = if (detail.type == BrowseType.OTHER) resolvedType else detail.type,
                    )
                }
            }
            result.onSuccess { page ->
                _detail.value = UnifiedDetailState(page = page, loading = false, error = null)
            }.onFailure { failure ->
                if (failure is CancellationException) throw failure
                _detail.update {
                    it.copy(
                        loading = false,
                        error = failure.message ?: tx(Res.string.wct_could_not_load_details),
                    )
                }
            }
        }
    }

    fun openArtistBySong(song: Song) {
        val knownId = song.artistId?.takeIf { it.isNotBlank() }
            ?: song.artists.firstOrNull()?.browseId?.takeIf { it.isNotBlank() }
        if (knownId != null) {
            openDetail(knownId, song.artist, "Artist", song.thumbnailUrl, BrowseType.ARTIST)
            return
        }
        detailJob?.cancel()
        _detail.value = UnifiedDetailState(
            page = DetailPage(
                browseId = "",
                title = song.artist.ifBlank { "Artist" },
                subtitle = "Artist",
                thumbnailUrl = song.thumbnailUrl,
                type = BrowseType.ARTIST,
            ),
            loading = true,
            error = null,
        )
        detailJob = scope.launch {
            val region = currentRegion()
            val fromTrack = repository.trackLinks(song.videoId, region).getOrNull()?.artistId
            val browseId = fromTrack?.takeIf { it.isNotBlank() } ?: run {
                val query = song.artist.trim()
                if (query.isEmpty()) null
                else repository.searchPage(query, SearchFilter.ARTISTS, region).getOrNull()
                    ?.rows
                    ?.filterIsInstance<SearchResult.Browse>()
                    ?.firstOrNull { !it.item.browseId.isNullOrBlank() }
                    ?.item?.browseId
            }
            if (browseId != null) {
                openDetail(browseId, song.artist, "Artist", song.thumbnailUrl, BrowseType.ARTIST)
            } else {
                _detail.update { it.copy(loading = false, error = tx(Res.string.wct_could_not_find_artist_page_for_x, song.artist)) }
            }
        }
    }

    fun openAlbumBySong(song: Song) {
        val knownId = song.albumId?.takeIf { it.isNotBlank() }
        if (knownId != null) {
            openDetail(knownId, song.albumName ?: "Album", song.artist, song.thumbnailUrl, BrowseType.ALBUM)
            return
        }
        detailJob?.cancel()
        _detail.value = UnifiedDetailState(
            page = DetailPage(
                browseId = "",
                title = song.albumName ?: "Album",
                subtitle = song.artist,
                thumbnailUrl = song.thumbnailUrl,
                type = BrowseType.ALBUM,
            ),
            loading = true,
            error = null,
        )
        detailJob = scope.launch {
            val links = repository.trackLinks(song.videoId, currentRegion()).getOrNull()
            val albumId = links?.albumId?.takeIf { it.isNotBlank() }
            if (albumId != null) {
                openDetail(
                    albumId,
                    links.albumName ?: song.albumName ?: "Album",
                    song.artist,
                    song.thumbnailUrl,
                    BrowseType.ALBUM,
                )
            } else {
                _detail.update { it.copy(loading = false, error = tx(Res.string.wct_could_not_find_album_page_for_this_track)) }
            }
        }
    }

    fun closeDetail() {
        detailJob?.cancel()
        _detail.value = UnifiedDetailState()
    }

    fun isOnlineLiked(videoId: String): Boolean =
        _likedOnlineSongs.value.any { it.videoId == videoId } ||
            _accountLibrary.value.liked.any { it.videoId == videoId }

    fun toggleOnlineLike(song: Song): Boolean {
        val current = _likedOnlineSongs.value
        val exists = current.any { it.videoId == song.videoId }
        val next = if (exists) current.filterNot { it.videoId == song.videoId } else listOf(song) + current
        _likedOnlineSongs.value = next.take(500)
        persistLikedOnline(_likedOnlineSongs.value)
        refreshCurationIfStale()
        return !exists
    }

    fun playSongs(songs: List<Song>, index: Int) {
        val safeSongs = songs.filter { it.videoId.isNotBlank() }
        val target = safeSongs.getOrNull(index) ?: return
        val entries = safeSongs.map { song ->
            MusicEntry(song = song, localOffline = onlineDownloads.localFileFor(song.videoId))
        }
        val targetEntry = entries[index]
        WindowsTv.stopPreview()
        curator.history.recordPlay(target)
        MediaDesk.playEntries(
            entries = entries,
            start = index,
            autoplay = settings.autoplay,
            speed = settings.speed,
            skipSilence = settings.skipSilence,
            tone = settings.tone,
            profile = settings.id,
            savedLocal = false,
            lastFm = host.library?.lastFm,
            quality = settings.streamQuality,
            fadeSeconds = settings.fadeSeconds,
            audioQuality = settings.musicAudioQuality,
            onlineAddonProfile = settings.id,
            started = { startedEntry ->
                startedEntry.onlineSong?.let { playedSong ->
                    if (playedSong.videoId != target.videoId) {
                        curator.history.recordPlay(playedSong)
                    }
                    refreshCurationIfStale()
                }
            },
        )
        if (entries.size <= 1) {
            appendRadioRecommendations(target, targetEntry)
        }
    }

    fun startRadio(song: Song) {
        val current = MediaDesk.current.value
        val activeQueue = MediaDesk.queue.value?.takeIf { it.profile == settings.id }
        if (current != null && activeQueue != null && current.onlineSong?.videoId == song.videoId) {
            appendRadioRecommendations(song, current)
        } else {
            playSongs(listOf(song), 0)
        }
    }

    private fun appendRadioRecommendations(seed: Song, currentEntry: MusicEntry) {
        val expectedQueue = MediaDesk.queue.value?.takeIf { it.profile == settings.id } ?: return
        radioJob?.cancel()
        radioJob = scope.launch {
            val related = repository.radio(seed.videoId, currentRegion()).getOrDefault(emptyList())
                .filter { it.videoId != seed.videoId }
                .distinctBy { it.videoId }
                .take(25)
            if (related.isEmpty()) return@launch
            val mixEntries = related.map { song ->
                MusicEntry(song = song, localOffline = onlineDownloads.localFileFor(song.videoId))
            }
            MediaDesk.applyMusicMix(expectedQueue, currentEntry, mixEntries)
        }
    }

    fun playShelfItem(shelf: HomeShelf, index: Int) {
        val clicked = shelf.items.getOrNull(index) ?: return
        val hasBrowseOnly = clicked.videoId.isNullOrBlank() && !clicked.browseId.isNullOrBlank()
        val isContainer = clicked.type in setOf(BrowseType.ALBUM, BrowseType.ARTIST, BrowseType.PLAYLIST) &&
            !clicked.browseId.isNullOrBlank()
        if (hasBrowseOnly || isContainer) {
            openDetail(
                browseId = clicked.browseId!!,
                title = clicked.title,
                subtitle = clicked.subtitle,
                art = clicked.thumbnailUrl,
                type = clicked.type,
            )
            return
        }
        val playable = shelf.items.mapNotNull { it.toSong() }
        val clickedSong = clicked.toSong()
        if (clickedSong != null) {
            val startIndex = playable.indexOfFirst { it.videoId == clickedSong.videoId }.takeIf { it >= 0 } ?: 0
            playSongs(playable.ifEmpty { listOf(clickedSong) }, startIndex)
        } else if (!clicked.browseId.isNullOrBlank()) {
            openDetail(clicked.browseId, clicked.title, clicked.subtitle, clicked.thumbnailUrl, clicked.type)
        }
    }

    private fun loadLikedOnline(): List<Song> = runCatching {
        val raw = store.rawGet(KEY_LIKED_ONLINE) ?: return emptyList()
        json.decodeFromString(ListSerializer(Song.serializer()), raw)
    }.getOrDefault(emptyList())

    private fun persistLikedOnline(songs: List<Song>) {
        runCatching {
            val encoded = json.encodeToString(ListSerializer(Song.serializer()), songs)
            store.updateRaw { it[KEY_LIKED_ONLINE] = encoded }
        }
    }

    private fun searchKey(result: SearchResult): String = when (result) {
        is SearchResult.TopTrack -> "v:${result.song.videoId}"
        is SearchResult.Track -> "v:${result.song.videoId}"
        is SearchResult.Browse -> "b:${result.item.browseId ?: result.item.title}"
    }

    override fun close() {
        scope.cancel()
        onlineDownloads.close()
    }

    companion object {
        private const val KEY_LIKED_ONLINE = "liked_online_songs"

        internal fun inferBrowseType(browseId: String): BrowseType = when {
            browseId.startsWith("MPREb") -> BrowseType.ALBUM
            browseId.startsWith("UC") -> BrowseType.ARTIST
            browseId.startsWith("VL") || browseId.startsWith("PL") ||
                browseId.startsWith("OLAK5uy_") || browseId.startsWith("account:playlist:") -> BrowseType.PLAYLIST
            else -> BrowseType.OTHER
        }
    }
}
