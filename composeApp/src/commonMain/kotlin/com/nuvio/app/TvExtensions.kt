/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.player.PlayerChapter
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.skip.SkipInterval

/** Installed by the Windows launcher before composition. Other hosts keep their own shell. */
internal var tvExtensions: TvExtensions? = null

internal interface TvDownloads {
    val hasMusic: Boolean
    @Composable fun Options()
    @Composable fun Songs()
}

internal val LocalTvDownloads = androidx.compose.runtime.staticCompositionLocalOf<TvDownloads?> { null }

internal interface TvExtensions {
    @Composable fun rememberDownloads(account: String, profile: Int): TvDownloads? = null
    @Composable fun homeContinueVideos(sectionPadding: Dp): (@Composable () -> Unit)? = null
    fun movieFolder(): com.nuvio.app.features.downloads.DownloadFolder? = null
    val sportsSearch: com.nuvio.app.features.livetv.sports.SportsSearchCache? get() = null
    fun canPlayExternally(request: com.nuvio.app.features.player.ExternalPlayerPlaybackRequest, playerId: String?): Boolean = false
    val useTvMode: Boolean get() = false
    fun fitDetails(profile: Int): Boolean = true
    fun splitSports(profile: Int): Boolean = true
    var diskRewind: Boolean
        get() = false
        set(_) {}
    @Composable fun Toolbar(
        account: String, profile: Int, guide: Boolean, tab: AppScreenTab?,
        navigate: (AppScreenTab) -> Unit, openGuide: () -> Unit, play: (LiveChannel) -> Unit
    )
    fun session(): PlaybackObserver?
    fun preview(channel: LiveChannel): Boolean
    /** True when [channel] is in the preview now, opening it first if need be. False: no preview here. */
    fun holdPreview(channel: LiveChannel): Boolean = preview(channel)
    /** True when [channel] is playing in the preview and that same picture now fills the window. */
    fun expandPreview(channel: LiveChannel): Boolean = false
    val previewFillsWindow: Boolean get() = false
    fun stopPreview()
}

internal interface PlaybackObserver {
    fun sample(
        snapshot: PlayerPlaybackSnapshot, key: String, title: String, episodeTitle: String?,
        season: Int?, episode: Int?, live: Boolean, episodeMedia: Boolean, movie: Boolean,
        wantsPlay: Boolean, autoplay: Boolean, chapters: List<PlayerChapter>, intervals: List<SkipInterval>
    )
    fun close()
}
