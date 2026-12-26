package com.nuvio.app.core.i18n

import nuvio.composeapp.generated.resources.wct_album
import nuvio.composeapp.generated.resources.wct_albums
import nuvio.composeapp.generated.resources.wct_all
import nuvio.composeapp.generated.resources.wct_also_made_in_the_background_while_the_vi
import nuvio.composeapp.generated.resources.wct_artist
import nuvio.composeapp.generated.resources.wct_artists
import nuvio.composeapp.generated.resources.wct_audio
import nuvio.composeapp.generated.resources.wct_back_to_browsing
import nuvio.composeapp.generated.resources.wct_because_you_listened_to_x
import nuvio.composeapp.generated.resources.wct_calendar
import nuvio.composeapp.generated.resources.wct_channel_lists
import nuvio.composeapp.generated.resources.wct_channels
import nuvio.composeapp.generated.resources.wct_clear
import nuvio.composeapp.generated.resources.wct_clear_upcoming
import nuvio.composeapp.generated.resources.wct_daily_mix_x
import nuvio.composeapp.generated.resources.wct_disconnect
import nuvio.composeapp.generated.resources.wct_discover
import nuvio.composeapp.generated.resources.wct_discover_weekly
import nuvio.composeapp.generated.resources.wct_dismiss
import nuvio.composeapp.generated.resources.wct_done
import nuvio.composeapp.generated.resources.wct_downloads
import nuvio.composeapp.generated.resources.wct_exclusive_access
import nuvio.composeapp.generated.resources.wct_explore
import nuvio.composeapp.generated.resources.wct_faster
import nuvio.composeapp.generated.resources.wct_filler
import nuvio.composeapp.generated.resources.wct_gaming
import nuvio.composeapp.generated.resources.wct_guide
import nuvio.composeapp.generated.resources.wct_highlight
import nuvio.composeapp.generated.resources.wct_history
import nuvio.composeapp.generated.resources.wct_home
import nuvio.composeapp.generated.resources.wct_home_assistant_playback_webhooks
import nuvio.composeapp.generated.resources.wct_hook
import nuvio.composeapp.generated.resources.wct_in_menu
import nuvio.composeapp.generated.resources.wct_in_search
import nuvio.composeapp.generated.resources.wct_info
import nuvio.composeapp.generated.resources.wct_interaction_reminder
import nuvio.composeapp.generated.resources.wct_intro
import nuvio.composeapp.generated.resources.wct_keyboard_mouse
import nuvio.composeapp.generated.resources.wct_library
import nuvio.composeapp.generated.resources.wct_liked
import nuvio.composeapp.generated.resources.wct_liked_music
import nuvio.composeapp.generated.resources.wct_live
import nuvio.composeapp.generated.resources.wct_local
import nuvio.composeapp.generated.resources.wct_lyrics
import nuvio.composeapp.generated.resources.wct_menu_features
import nuvio.composeapp.generated.resources.wct_most_played
import nuvio.composeapp.generated.resources.wct_multiview
import nuvio.composeapp.generated.resources.wct_music
import nuvio.composeapp.generated.resources.wct_my_music
import nuvio.composeapp.generated.resources.wct_news
import nuvio.composeapp.generated.resources.wct_next
import nuvio.composeapp.generated.resources.wct_non_music_part
import nuvio.composeapp.generated.resources.wct_off
import nuvio.composeapp.generated.resources.wct_on_demand
import nuvio.composeapp.generated.resources.wct_one
import nuvio.composeapp.generated.resources.wct_only_when_paused_or_seeking
import nuvio.composeapp.generated.resources.wct_original
import nuvio.composeapp.generated.resources.wct_outro
import nuvio.composeapp.generated.resources.wct_party
import nuvio.composeapp.generated.resources.wct_pause
import nuvio.composeapp.generated.resources.wct_pinned_playlists_2
import nuvio.composeapp.generated.resources.wct_playback
import nuvio.composeapp.generated.resources.wct_playback_webhooks
import nuvio.composeapp.generated.resources.wct_playlist
import nuvio.composeapp.generated.resources.wct_playlists
import nuvio.composeapp.generated.resources.wct_preview_2
import nuvio.composeapp.generated.resources.wct_previous
import nuvio.composeapp.generated.resources.wct_profiles
import nuvio.composeapp.generated.resources.wct_queue
import nuvio.composeapp.generated.resources.wct_quick_channels
import nuvio.composeapp.generated.resources.wct_recently_added
import nuvio.composeapp.generated.resources.wct_recordings
import nuvio.composeapp.generated.resources.wct_remove
import nuvio.composeapp.generated.resources.wct_resume
import nuvio.composeapp.generated.resources.wct_right_away
import nuvio.composeapp.generated.resources.wct_save_url
import nuvio.composeapp.generated.resources.wct_search
import nuvio.composeapp.generated.resources.wct_self_promotion
import nuvio.composeapp.generated.resources.wct_settings
import nuvio.composeapp.generated.resources.wct_shorts
import nuvio.composeapp.generated.resources.wct_slower
import nuvio.composeapp.generated.resources.wct_songs
import nuvio.composeapp.generated.resources.wct_sponsor
import nuvio.composeapp.generated.resources.wct_sports
import nuvio.composeapp.generated.resources.wct_stop
import nuvio.composeapp.generated.resources.wct_stop_playback
import nuvio.composeapp.generated.resources.wct_subscriptions
import nuvio.composeapp.generated.resources.wct_subtitles
import nuvio.composeapp.generated.resources.wct_switch_profile
import nuvio.composeapp.generated.resources.wct_the_lightest_choice_nothing_is_made_whil
import nuvio.composeapp.generated.resources.wct_the_whole_video_from_the_start_as_soon_a
import nuvio.composeapp.generated.resources.wct_tv_guide
import nuvio.composeapp.generated.resources.wct_tv_view
import nuvio.composeapp.generated.resources.wct_up_next_3
import nuvio.composeapp.generated.resources.wct_videos
import nuvio.composeapp.generated.resources.wct_watch_later
import nuvio.composeapp.generated.resources.wct_while_watching
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

/** A text in the app's language, usable both while drawing and from click handlers and background work. */
internal fun tx(resource: StringResource, vararg args: Any): String = runBlocking { getString(resource, *args) }

/** For names that stay English in the code (tab keys, menu entries): the words to draw. Unknown names pass through. */
internal fun shown(name: String): String = shownNames[name]?.let { tx(it) } ?: name

/** Only the headings the app makes up itself, so that song and playlist names are never translated. */
internal fun shownMix(name: String): String {
    mixNames[name]?.let { return tx(it) }
    dailyMix.matchEntire(name)?.let { return tx(Res.string.wct_daily_mix_x, it.groupValues[1]) }
    becauseYouListened.matchEntire(name)?.let { return tx(Res.string.wct_because_you_listened_to_x, it.groupValues[1]) }
    return name
}

private val dailyMix = Regex("Daily Mix (\\d+)")
private val becauseYouListened = Regex("Because you listened to (.+)")

private val mixNames: Map<String, StringResource> by lazy {
    mapOf(
        "Discover Weekly" to Res.string.wct_discover_weekly,
        "Liked Music" to Res.string.wct_liked_music,
        "Artist" to Res.string.wct_artist,
        "Album" to Res.string.wct_album,
        "Playlist" to Res.string.wct_playlist,
    )
}

private val shownNames: Map<String, StringResource> by lazy {
    mapOf(
        "Home" to Res.string.wct_home,
        "Discover" to Res.string.wct_discover,
        "Library" to Res.string.wct_library,
        "Liked" to Res.string.wct_liked,
        "Playlists" to Res.string.wct_playlists,
        "History" to Res.string.wct_history,
        "Subscriptions" to Res.string.wct_subscriptions,
        "Live" to Res.string.wct_live,
        "Music" to Res.string.wct_music,
        "Gaming" to Res.string.wct_gaming,
        "News" to Res.string.wct_news,
        "Sports" to Res.string.wct_sports,
        "Shorts" to Res.string.wct_shorts,
        "Channels" to Res.string.wct_channels,
        "Watch later" to Res.string.wct_watch_later,
        "Pinned Playlists" to Res.string.wct_pinned_playlists_2,
        "Videos" to Res.string.wct_videos,
        "All" to Res.string.wct_all,
        "Songs" to Res.string.wct_songs,
        "Albums" to Res.string.wct_albums,
        "Artists" to Res.string.wct_artists,
        "Downloads" to Res.string.wct_downloads,
        "Party" to Res.string.wct_party,
        "Queue" to Res.string.wct_queue,
        "Playback" to Res.string.wct_playback,
        "Recently added" to Res.string.wct_recently_added,
        "Most played" to Res.string.wct_most_played,
        "Explore" to Res.string.wct_explore,
        "Local" to Res.string.wct_local,
        "Search" to Res.string.wct_search,
        "Lyrics" to Res.string.wct_lyrics,
        "Up Next" to Res.string.wct_up_next_3,
        "Info" to Res.string.wct_info,
        "Calendar" to Res.string.wct_calendar,
        "TV Guide" to Res.string.wct_tv_guide,
        "On Demand" to Res.string.wct_on_demand,
        "Recordings" to Res.string.wct_recordings,
        "Menu & features" to Res.string.wct_menu_features,
        "Keyboard & mouse" to Res.string.wct_keyboard_mouse,
        "In Search" to Res.string.wct_in_search,
        "In menu" to Res.string.wct_in_menu,
        "Off" to Res.string.wct_off,
        "One" to Res.string.wct_one,
        "Original" to Res.string.wct_original,
        "Guide" to Res.string.wct_guide,
        "My music" to Res.string.wct_my_music,
        "Resume" to Res.string.wct_resume,
        "Pause" to Res.string.wct_pause,
        "Stop" to Res.string.wct_stop,
        "Done" to Res.string.wct_done,
        "Dismiss" to Res.string.wct_dismiss,
        "TV view" to Res.string.wct_tv_view,
        "Back to browsing" to Res.string.wct_back_to_browsing,
        "Clear" to Res.string.wct_clear,
        "Clear upcoming" to Res.string.wct_clear_upcoming,
        "Remove" to Res.string.wct_remove,
        "Slower" to Res.string.wct_slower,
        "Faster" to Res.string.wct_faster,
        "Save URL" to Res.string.wct_save_url,
        "Disconnect" to Res.string.wct_disconnect,
        "Home Assistant playback webhooks" to Res.string.wct_home_assistant_playback_webhooks,
        "Playback webhooks" to Res.string.wct_playback_webhooks,
        "Previous" to Res.string.wct_previous,
        "Next" to Res.string.wct_next,
        "Audio" to Res.string.wct_audio,
        "Subtitles" to Res.string.wct_subtitles,
        "Channel lists" to Res.string.wct_channel_lists,
        "Multiview" to Res.string.wct_multiview,
        "Quick channels" to Res.string.wct_quick_channels,
        "Stop playback" to Res.string.wct_stop_playback,
        "Switch profile" to Res.string.wct_switch_profile,
        "Settings" to Res.string.wct_settings,
        "Profiles" to Res.string.wct_profiles,
        "Only When Paused or Seeking" to Res.string.wct_only_when_paused_or_seeking,
        "The lightest choice: nothing is made while the video just plays" to Res.string.wct_the_lightest_choice_nothing_is_made_whil,
        "While Watching" to Res.string.wct_while_watching,
        "Also made in the background while the video plays, when it has loaded well ahead" to Res.string.wct_also_made_in_the_background_while_the_vi,
        "Right Away" to Res.string.wct_right_away,
        "The whole video, from the start, as soon as it opens. Uses the most data" to Res.string.wct_the_whole_video_from_the_start_as_soon_a,
        "Artist" to Res.string.wct_artist,
        "Album" to Res.string.wct_album,
        "Playlist" to Res.string.wct_playlist,
        "sponsor" to Res.string.wct_sponsor,
        "selfpromo" to Res.string.wct_self_promotion,
        "interaction" to Res.string.wct_interaction_reminder,
        "intro" to Res.string.wct_intro,
        "outro" to Res.string.wct_outro,
        "preview" to Res.string.wct_preview_2,
        "filler" to Res.string.wct_filler,
        "music_offtopic" to Res.string.wct_non_music_part,
        "hook" to Res.string.wct_hook,
        "exclusive_access" to Res.string.wct_exclusive_access,
        "poi_highlight" to Res.string.wct_highlight,
    )
}
