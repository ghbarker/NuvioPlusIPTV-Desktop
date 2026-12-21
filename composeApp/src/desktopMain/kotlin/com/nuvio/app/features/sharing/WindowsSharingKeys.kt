package com.nuvio.app.features.sharing

internal data class WindowsSharingKey(val store: String, val key: String, val type: String)

internal object WindowsSharingKeys {
    private val mappings = buildMap<Pair<String, String>, WindowsSharingKey> {
        fun add(store: String, type: String, vararg names: String) {
            for (name in names) put("native:$store" to name, WindowsSharingKey(store, name, type))
        }

        add("windows_tv_menu", "b", "music", "videos", "background", "first_click", "sports_split", "sports_rows", "sports_hero", "sports_clock", "tv_details", "modern",
            "autoplay", "skip_silence")
        add("windows_tv_menu", "f", "speed")
        add("windows_tv_menu", "str", "equalizer", "discover")
        add("livetv_dns", "str", "choice")
        add("nuvio_autosync_settings", "b",
            "auto_sync_aggressive_mode",
            "preferred_subtitle_auto_sync_on_start",
        )
        add("nuvio_autosync_settings", "i", "auto_sync_tolerance_ms")
        add("nuvio_card_depth_style", "str", "card_depth_style_payload")
        put("native:nuvio_collection_mobile_settings" to "collection_mobile_settings_payload", WindowsSharingKey("nuvio_collection_mobile_settings", "collection_mobile_settings", "str"))
        put("native:nuvio_continue_watching_preferences" to "continue_watching_preferences_payload", WindowsSharingKey("nuvio_continue_watching_preferences", "continue_watching_preferences", "str"))
        add("nuvio_custom_poster_url", "s", "custom_poster_enabled_screens")
        add("nuvio_custom_poster_url", "str", "custom_poster_url_pattern")
        add("nuvio_debrid_settings", "b",
            "debrid_cloud_library_enabled",
            "debrid_enabled",
        )
        add("nuvio_debrid_settings", "i",
            "debrid_instant_playback_preparation_limit",
            "debrid_stream_max_results",
        )
        add("nuvio_debrid_settings", "str",
            "debrid_preferred_resolver_provider_id",
            "debrid_stream_codec_filter",
            "debrid_stream_description_template",
            "debrid_stream_dolby_vision_filter",
            "debrid_stream_hdr_filter",
            "debrid_stream_minimum_quality",
            "debrid_stream_name_template",
            "debrid_stream_preferences",
            "debrid_stream_sort_mode",
        )
        add("nuvio_discover_selection", "str", "discover_catalog_key")
        put("native:nuvio_episode_release_notifications" to "episode_release_notifications_payload", WindowsSharingKey("nuvio_episode_release_notifications", "episode_release_notifications", "str"))
        put("native:nuvio_home_catalog_settings" to "catalog_settings_payload", WindowsSharingKey("nuvio_home_catalog_settings", "home_catalog_settings", "str"))
        add("nuvio_library_display_settings", "str", "library_display_settings_payload")
        add("nuvio_mdblist_settings", "b",
            "mdblist_enabled",
            "mdblist_show_on_hero",
            "mdblist_use_audience",
            "mdblist_use_imdb",
            "mdblist_use_letterboxd",
            "mdblist_use_mal",
            "mdblist_use_metacritic",
            "mdblist_use_tmdb",
            "mdblist_use_tomatoes",
            "mdblist_use_trakt",
        )
        put("native:nuvio_meta_screen_settings" to "meta_screen_settings_payload", WindowsSharingKey("nuvio_meta_screen_settings", "meta_screen_settings", "str"))
        add("nuvio_player_settings", "b",
            "animeskip_enabled",
            "auto_skip_movie_credits",
            "auto_skip_post_credits",
            "auto_switch_playback_engine_on_error",
            "chapter_title_enabled",
            "hold_to_speed_enabled",
            "intro_submit_enabled",
            "pause_overlay_enabled",
            "preload_next_episode_sources",
            "remember_audio_delay_per_device",
            "show_loading_overlay",
            "show_parental_guide",
            "show_player_loading_status",
            "skip_intro_enabled",
            "still_watching_enabled",
            "stream_auto_play_fallback_on_failure",
            "stream_auto_play_next_episode_enabled",
            "stream_auto_play_next_episode_fallback_enabled",
            "stream_auto_play_prefer_binge_group",
            "stream_auto_play_reuse_binge_group",
            "stream_reuse_last_link_enabled",
            "subtitle_bold",
            "subtitle_outline_enabled",
            "subtitle_show_only_preferred_languages",
            "subtitle_strip_sdh",
            "subtitle_use_forced_subtitles",
            "use_legacy_player_layout",
            "use_libass",
        )
        add("nuvio_player_settings", "f",
            "hold_to_speed_value",
            "next_episode_threshold_minutes_before_end_v2",
            "next_episode_threshold_percent_v2",
            "playback_brightness",
        )
        add("nuvio_player_settings", "i",
            "still_watching_episode_threshold",
            "stream_auto_play_fallback_max_sources",
            "stream_auto_play_fallback_startup_timeout_seconds",
            "stream_auto_play_timeout_seconds",
            "stream_reuse_last_link_cache_hours",
            "subtitle_bottom_offset",
            "subtitle_font_size_sp",
            "subtitle_outline_width",
        )
        add("nuvio_player_settings", "s",
            "auto_skip_segment_types",
            "stream_auto_play_selected_addons",
            "stream_auto_play_selected_plugins",
        )
        add("nuvio_player_settings", "str",
            "audio_output_channels",
            "next_episode_threshold_mode",
            "preferred_audio_language",
            "preferred_subtitle_language",
            "resize_mode",
            "secondary_preferred_audio_language",
            "secondary_preferred_subtitle_language",
            "stream_auto_play_mode",
            "stream_auto_play_regex",
            "stream_auto_play_source",
            "subtitle_appearance",
            "subtitle_ass_style",
            "subtitle_background_color",
            "subtitle_outline_color",
            "subtitle_text_color",
        )
        put("native:nuvio_poster_card_style" to "poster_card_style_payload", WindowsSharingKey("nuvio_poster_card_style", "poster_card_style", "str"))
        add("nuvio_season_view_mode", "str", "season_view_mode")
        add("nuvio_stream_badge_settings", "b",
            "show_addon_logo",
            "show_badges_in_player",
            "show_file_size_badges",
        )
        add("nuvio_stream_badge_settings", "str",
            "debrid_stream_badge_rules",
            "player_badge_source",
            "stream_background_mode",
            "stream_badge_placement",
            "stream_badge_rules",
        )
        add("nuvio_theme_settings", "b",
            "amoled_enabled",
            "nav_bar_glow_enabled",
        )
        add("nuvio_theme_settings", "str",
            "custom_theme_colors",
            "nav_bar_style",
            "selected_app_language",
            "selected_theme",
        )
        add("nuvio_tmdb_settings", "b",
            "tmdb_enabled",
            "tmdb_use_artwork",
            "tmdb_use_basic_info",
            "tmdb_use_collections",
            "tmdb_use_credits",
            "tmdb_use_details",
            "tmdb_use_episodes",
            "tmdb_use_more_like_this",
            "tmdb_use_networks",
            "tmdb_use_productions",
            "tmdb_use_season_posters",
            "tmdb_use_trailers",
        )
        add("nuvio_tmdb_settings", "str", "tmdb_language")
        put("native:nuvio_trakt_settings" to "trakt_settings_payload", WindowsSharingKey("nuvio_trakt_settings", "trakt_settings", "str"))
    }

    fun hasStore(store: String): Boolean = store in registeredStores
    private val registeredStores = mappings.values.mapTo(mutableSetOf()) { it.store }
    fun key(field: SharingField): WindowsSharingKey? = mappings[field.owner to field.key]
    private val byStore = SharingCatalog.fields.filter { it.profiled && !it.ownerManaged }.groupBy { key(it)?.store }
    fun profileFields(store: String, key: String): List<SharingField> = byStore[store].orEmpty().filter { WindowsSharingKeys.key(it)?.key == key }
}
