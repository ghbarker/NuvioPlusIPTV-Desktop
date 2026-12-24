package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.trailer.InAppYouTubeExtractor
import com.nuvio.app.tv.music.BrowseType
import com.nuvio.app.tv.music.DetailPage
import com.nuvio.app.tv.music.Song
import com.nuvio.app.tv.music.YtMusicRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** NuTube and Music fixes from the Windows against TV audit. */
class NuTubeAuditFixesTest {
    @Test fun historyShowsWhatTheFeedFiltersHide() {
        val settings = NuTubeSettings(DesktopStorage.store("nutube-audit-history-test"))
        settings.setHideLive(true)
        settings.setHiddenWords("spoiler")
        val live = MediaTile("/watch?v=aaaaaaaaaaa", "Live now", live = true)
        val word = MediaTile("/watch?v=bbbbbbbbbbb", "A spoiler")
        assertFalse(settings.allows(live) || settings.allows(word))
        assertTrue(settings.allows(live, history = true) && settings.allows(word, history = true))
        val history = MediaCatalog(false)
        history.configureVideoTabs(settings, hideShorts = true)
        history.tab("History")
        val short = MediaTile("/shorts/ccccccccccc", "A short")
        history.receiveApi(history.request, YouTubeCatalog.Result(listOf(short, live, word)), false)
        assertEquals(listOf(short, live, word), history.visibleCards)
    }

    @Test fun aHomeFeedThatPausesCanBeAskedForMore() {
        val model = MediaCatalog(false)
        val card = MediaTile("/watch?v=aaaaaaaaaaa", "One")
        model.beginVideoHome(model.request, "scope")
        assertTrue(model.end)
        model.receiveVideoHome(model.request, VideoHomeFeed.Batch(listOf(VideoHomeFeed.Row("Row", listOf(card))),
            next = null), finished = false, pause = true)
        assertFalse(model.end)
    }

    @Test fun aLongPlaylistIsReadToTheEnd() = runBlocking {
        fun page(from: Int, next: String?) = DetailPage("PL", "Mix", type = BrowseType.PLAYLIST,
            songs = (from until from + 2).map { Song("video$it", "Song $it", "Artist") }, continuation = next)
        val all = YtMusicRepository().allPages(page(0, "a")) { token -> if (token == "a") page(2, "b") else page(4, null) }
        assertEquals((0 until 6).map { "video$it" }, all.songs.map { it.videoId })
    }

    @Test fun anUprightVideosQualityIsItsShortSide() {
        val extractor = InAppYouTubeExtractor()
        assertEquals(1080.0, extractor.pictureQuality(1080.0, 1920.0))
        assertEquals(1080.0, extractor.pictureQuality(1920.0, 1080.0))
        assertEquals(720.0, extractor.pictureQuality(null, 720.0))
    }
}
