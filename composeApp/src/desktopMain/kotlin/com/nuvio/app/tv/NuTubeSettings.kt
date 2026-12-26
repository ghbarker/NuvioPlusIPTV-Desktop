/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.i18n.shown
import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.i18n.tx
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.tvTarget
import com.nuvio.app.TvChoice
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

private const val FILTER_TEXT_LIMIT = 6000
private val captionTag = Regex("[a-zA-Z]{2,8}(-[a-zA-Z0-9]{1,8})*")
private val settingsJson = Json { ignoreUnknownKeys = true }

@Serializable
internal data class PinnedPlaylist(
    val id: String,
    val title: String,
    val art: String = "",
)

internal class NuTubeSettings(private val store: DesktopStorage.Store) {
    private fun read(key: String, default: Boolean) = store.rawGet(key)?.toBooleanStrictOrNull() ?: default
    private fun put(key: String, value: String) {
        store.updateRaw { it[key] = value }
    }

    private val known = MediaLinks.videos.keys
    var order by mutableStateOf(loadOrder())
        private set
    private var hidden by mutableStateOf(store.rawGet("hidden_tabs").orEmpty().split(',').filter { it in known }.toSet())
    private var continueOnHome by mutableStateOf(read("continue_on_home", false))
    val continueWatchingOnHome get() = continueOnHome
    private var autoplayNext by mutableStateOf(read("autoplay_next", true))
    val autoplay get() = autoplayNext
    private var restoreLastTab by mutableStateOf(read("remember_tab", true))
    val rememberLastTab get() = restoreLastTab
    private var watchedHidden by mutableStateOf(read("hide_watched", false))
    val hideWatched get() = watchedHidden
    private var upcomingHidden by mutableStateOf(read("hide_upcoming", true))
    val hideUpcoming get() = upcomingHidden
    private var liveHidden by mutableStateOf(read("hide_live", false))
    val hideLive get() = liveHidden
    private var hiddenWords by mutableStateOf(filterTerms(store.rawGet("hidden_words").orEmpty()))
    private var hiddenChannels by mutableStateOf(filterTerms(store.rawGet("hidden_channels").orEmpty()))
    val hiddenWordsText get() = hiddenWords.joinToString("\n")
    val hiddenChannelsText get() = hiddenChannels.joinToString("\n")
    private var loadCaptions by mutableStateOf(read("captions_on", false))
    val captionsOn get() = loadCaptions
    private var preferredCaptionTag by mutableStateOf(normalizeCaptionTag(store.rawGet("caption_language").orEmpty()).orEmpty())
    val captionLanguage get() = preferredCaptionTag
    var preferredHeight by mutableIntStateOf(store.rawGet("preferred_height")?.toIntOrNull()
        ?.takeIf { it in qualityChoices } ?: 0)
        private set
    fun updatePreferredHeight(height: Int) {
        if (height !in qualityChoices) return
        put("preferred_height", height.toString())
        preferredHeight = height
    }
    var preferredCodec by mutableStateOf(store.rawGet("video_codec")?.takeIf { it in codecChoices } ?: "auto")
        private set
    fun updatePreferredCodec(codec: String) {
        if (codec !in codecChoices) return
        put("video_codec", codec)
        preferredCodec = codec
    }
    var volumeOffsetDb by mutableIntStateOf(store.rawGet("volume_offset_db")?.toIntOrNull()?.coerceIn(-12, 6) ?: 0)
        private set
    fun updateVolumeOffset(value: Int) {
        val next = value.coerceIn(-12, 6)
        put("volume_offset_db", next.toString())
        volumeOffsetDb = next
    }
    var playbackSpeed by mutableFloatStateOf(
        store.rawGet("playback_speed")?.toFloatOrNull()?.takeIf { it.isFinite() && it in 0.25f..2.0f } ?: 1.0f,
    )
        private set
    fun updatePlaybackSpeed(value: Float) {
        if (!value.isFinite()) return
        val next = value.coerceIn(0.25f, 2.0f)
        put("playback_speed", next.toString())
        playbackSpeed = next
    }
    var compatibilityMode by mutableStateOf(
        store.rawGet("compatibility_mode")?.takeIf { it in compatibilityChoices } ?: "auto",
    )
        private set
    fun updateCompatibilityMode(mode: String) {
        if (mode !in compatibilityChoices) return
        put("compatibility_mode", mode)
        compatibilityMode = mode
    }
    fun effectivePlaybackFormat(): Pair<Int, String> = if (compatibilityMode == "on") {
        val cappedHeight = if (preferredHeight in 1..1080) preferredHeight else 1080
        cappedHeight to "avc"
    } else {
        preferredHeight to preferredCodec
    }
    var pinnedPlaylists by mutableStateOf(loadPinnedPlaylists())
        private set
    private fun loadPinnedPlaylists(): List<PinnedPlaylist> = runCatching {
        val raw = store.rawGet("pinned_playlists") ?: return emptyList()
        settingsJson.decodeFromString<List<PinnedPlaylist>>(raw)
            .filter { it.id.isNotBlank() && it.title.isNotBlank() }
            .distinctBy { it.id }
            .take(50)
    }.getOrDefault(emptyList())
    private fun savePinnedPlaylists(list: List<PinnedPlaylist>) {
        val cleaned = list.filter { it.id.isNotBlank() && it.title.isNotBlank() }.distinctBy { it.id }.take(50)
        put("pinned_playlists", settingsJson.encodeToString(cleaned))
        pinnedPlaylists = cleaned
    }
    fun isPinnedPlaylist(id: String): Boolean = pinnedPlaylists.any { it.id == id }
    fun togglePinnedPlaylist(playlist: PinnedPlaylist) {
        if (playlist.id.isBlank()) return
        if (isPinnedPlaylist(playlist.id)) removePinnedPlaylist(playlist.id)
        else savePinnedPlaylists(pinnedPlaylists + playlist)
    }
    fun removePinnedPlaylist(id: String) {
        savePinnedPlaylists(pinnedPlaylists.filterNot { it.id == id })
    }
    var chatAppearance by mutableStateOf(loadChatAppearance())
        private set
    private fun loadChatAppearance(): NuTubeChatAppearance = runCatching {
        val raw = store.rawGet("chat_appearance") ?: return NuTubeChatAppearance()
        settingsJson.decodeFromString<NuTubeChatAppearance>(raw)
    }.getOrDefault(NuTubeChatAppearance())
    fun updateChatAppearance(next: NuTubeChatAppearance) {
        val safe = next.copy(
            position = next.position.takeIf { it in nuTubeChatPositions } ?: "center_end",
            size = next.size.takeIf { it in nuTubeChatSizes } ?: "medium",
            backgroundOpacity = next.backgroundOpacity.coerceIn(0, 100),
        )
        put("chat_appearance", settingsJson.encodeToString(safe))
        chatAppearance = safe
    }
    var videoPreviews by mutableStateOf(read("video_previews", false))
        private set
    fun updateVideoPreviews(value: Boolean) { put("video_previews", value.toString()); videoPreviews = value }
    var deArrowTitles by mutableStateOf(read("dearrow_titles", true))
        private set
    var deArrowThumbnails by mutableStateOf(read("dearrow_thumbnails", true))
        private set
    fun updateDeArrowTitles(value: Boolean) { put("dearrow_titles", value.toString()); deArrowTitles = value }
    fun updateDeArrowThumbnails(value: Boolean) { put("dearrow_thumbnails", value.toString()); deArrowThumbnails = value }
    var sponsorEnabled by mutableStateOf(read("sponsor_enabled", true))
        private set
    var sponsorAsk by mutableStateOf(read("sponsor_ask", false))
        private set
    var sponsorNotice by mutableStateOf(read("sponsor_notice", true))
        private set
    var sponsorCategories by mutableStateOf(store.rawGet("sponsor_categories")?.split(',')
        ?.filter { it in nuTubeSponsorCategories }?.toSet() ?: setOf("sponsor", "selfpromo", "interaction"))
        private set
    fun updateSponsorEnabled(value: Boolean) { put("sponsor_enabled", value.toString()); sponsorEnabled = value }
    fun updateSponsorAsk(value: Boolean) { put("sponsor_ask", value.toString()); sponsorAsk = value }
    fun updateSponsorNotice(value: Boolean) { put("sponsor_notice", value.toString()); sponsorNotice = value }
    fun setSponsorCategory(category: String, value: Boolean) {
        if (category !in nuTubeSponsorCategories) return
        val next = if (value) sponsorCategories + category else sponsorCategories - category
        put("sponsor_categories", next.joinToString(","))
        sponsorCategories = next
    }
    private var regionCode by mutableStateOf(store.rawGet("region_code").orEmpty())
    val region get() = regionCode
    fun setRegion(value: String): Boolean {
        val code = value.trim().uppercase(Locale.ROOT)
        if (code.isNotEmpty() && (code.length != 2 || code !in Locale.getISOCountries())) return false
        put("region_code", code)
        regionCode = code
        return true
    }
    val captionPath get() = if (captionLanguage.isNotEmpty() || captionsOn) {
        "/${if (captionsOn) 1 else 0}/${captionLanguage.ifEmpty { "-" }}"
    } else ""

    /** [history]: the History page, where only hidden channels are left out. */
    fun allows(tile: MediaTile, history: Boolean = false): Boolean {
        if (!history && (hideUpcoming && tile.upcoming || hideLive && tile.live)) return false
        if (!history && tile.playable && hiddenWords.any { word ->
                tile.title.contains(word, ignoreCase = true) || tile.author.contains(word, ignoreCase = true)
            }) return false
        if (hiddenChannels.isEmpty()) return true
        val channel = channelKey(if (tile.isChannel) tile.path else tile.channel)
        return hiddenChannels.none { entry ->
            entry.equals(tile.author.trim(), ignoreCase = true) ||
                (channel.isNotEmpty() && channelKey(entry).equals(channel, ignoreCase = true)) ||
                (tile.isChannel && entry.equals(tile.title, ignoreCase = true))
        }
    }

    private fun channelKey(value: String) = value.removePrefix("/").removePrefix("channel/")

    private fun filterTerms(text: String): List<String> = text.take(FILTER_TEXT_LIMIT).lineSequence()
        .map { it.trim().take(120) }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }.take(50).toList()

    private fun normalizeCaptionTag(input: String): String? {
        val tag = input.trim()
        if (tag.isEmpty()) return ""
        if (tag.length > 35 || !tag.matches(captionTag)) return null
        return runCatching { Locale.Builder().setLanguageTag(tag).build().toLanguageTag() }.getOrNull()
    }

    fun setHideWatched(value: Boolean) {
        put("hide_watched", value.toString())
        watchedHidden = value
    }

    fun setHideUpcoming(value: Boolean) {
        put("hide_upcoming", value.toString())
        upcomingHidden = value
    }

    fun setHideLive(value: Boolean) {
        put("hide_live", value.toString())
        liveHidden = value
    }

    fun setHiddenWords(value: String) {
        val next = filterTerms(value)
        put("hidden_words", next.joinToString("\n"))
        hiddenWords = next
    }

    fun setHiddenChannels(value: String) {
        val next = filterTerms(value)
        put("hidden_channels", next.joinToString("\n"))
        hiddenChannels = next
    }

    fun setCaptionsOn(value: Boolean) {
        put("captions_on", value.toString())
        loadCaptions = value
    }

    fun setCaptionLanguage(value: String): Boolean {
        val tag = normalizeCaptionTag(value) ?: return false
        put("caption_language", tag)
        preferredCaptionTag = tag
        return true
    }

    private fun loadOrder(): List<String> {
        val saved = store.rawGet("tab_order").orEmpty().split(',').filter { it in known }.distinct()
        return saved + (known - saved.toSet())
    }

    fun isTabVisible(tab: String) = tab in known && tab !in hidden

    fun visibleTabs(hideShorts: Boolean): List<String> = order.filter {
        isTabVisible(it) && (!hideShorts || it != "Shorts")
    }.ifEmpty { listOf("Home") }

    fun initialTab(hideShorts: Boolean): String {
        val visible = visibleTabs(hideShorts)
        return store.rawGet("last_tab")?.takeIf { rememberLastTab && it in visible } ?: visible.first()
    }

    fun remember(tab: String) {
        if (tab in known) put("last_tab", tab)
    }

    fun setTabVisible(tab: String, visible: Boolean, hideShorts: Boolean) {
        if (tab !in known || (hideShorts && tab == "Shorts") || visible == isTabVisible(tab)) return
        if (!visible && visibleTabs(hideShorts).singleOrNull() == tab) return
        val next = if (visible) hidden - tab else hidden + tab
        put("hidden_tabs", next.joinToString(","))
        hidden = next
    }

    fun moveTab(tab: String, direction: Int) {
        val from = order.indexOf(tab)
        val to = from + direction
        if (from !in order.indices || to !in order.indices || direction !in listOf(-1, 1)) return
        val next = order.toMutableList().apply { add(to, removeAt(from)) }
        put("tab_order", next.joinToString(","))
        order = next
    }

    fun setContinueWatchingOnHome(value: Boolean) {
        put("continue_on_home", value.toString())
        continueOnHome = value
    }

    fun setAutoplay(value: Boolean) {
        put("autoplay_next", value.toString())
        autoplayNext = value
    }

    fun setRememberLastTab(value: Boolean) {
        put("remember_tab", value.toString())
        restoreLastTab = value
    }

    companion object {
        val codecChoices = listOf("auto", "avc", "vp9", "av1")
        val qualityChoices = listOf(0, 360, 480, 720, 1080, 1440, 2160)
        val speedChoices = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
        val compatibilityChoices = listOf("auto", "on", "off")
        private val profiles = mutableMapOf<String, NuTubeSettings>()

        @Synchronized fun forProfile(profile: String): NuTubeSettings = profiles.getOrPut(profile) {
            NuTubeSettings(DesktopStorage.store("nutube-settings-$profile"))
        }
    }
}

internal fun nuTubeRegionLabel(code: String): String {
    val normalized = code.trim().uppercase(Locale.ROOT)
    if (normalized.isEmpty()) return tx(Res.string.wct_automatic)
    val display = Locale.Builder().setRegion(normalized).build().getDisplayCountry(Locale.getDefault())
    return if (display.isNotBlank() && !display.equals(normalized, ignoreCase = true)) "$display ($normalized)" else normalized
}

private val nuTubeCountryOptions: List<Pair<String, String>> by lazy {
    listOf("" to tx(Res.string.wct_automatic)) + Locale.getISOCountries()
        .map { code -> code to nuTubeRegionLabel(code) }
        .sortedBy { it.second.lowercase(Locale.ROOT) }
}

@Composable
internal fun NuTubeParityOptions(profile: String, hideShorts: Boolean) {
    val settings = remember(profile) { NuTubeSettings.forProfile(profile) }
    var editing by remember(profile) { mutableStateOf(false) }
    HorizontalDivider()
    Text(tx(Res.string.wct_playback), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Toggle(tx(Res.string.wct_continue_watching_on_home), settings.continueWatchingOnHome, settings::setContinueWatchingOnHome)
    Toggle(tx(Res.string.wct_autoplay_next_video), settings.autoplay, settings::setAutoplay)
    Toggle(tx(Res.string.wct_remember_last_tab), settings.rememberLastTab, settings::setRememberLastTab)
    Toggle(tx(Res.string.wct_silent_video_previews_on_focus), settings.videoPreviews, settings::updateVideoPreviews)
    if (settings.videoPreviews) Text(tx(Res.string.wct_previews_require_bundled_ffmpeg_tools_an), style = MaterialTheme.typography.bodySmall)
    Text(tx(Res.string.wct_preferred_video_quality), style = MaterialTheme.typography.titleMedium)
    Text(tx(Res.string.wct_used_when_the_source_offers_a_matching_f),
        style = MaterialTheme.typography.bodySmall)
    NuTubeSettings.qualityChoices.chunked(3).forEach { choices ->
        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            choices.forEach { height ->
                TvChoice(if (height == 0) tx(Res.string.wct_auto) else "${height}p", settings.preferredHeight == height) {
                    settings.updatePreferredHeight(height)
                }
            }
        }
    }
    Text(tx(Res.string.wct_preferred_video_codec), style = MaterialTheme.typography.titleMedium)
    Text(tx(Res.string.wct_uses_another_codec_when_the_preferred_fo), style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        NuTubeSettings.codecChoices.forEach { codec ->
            TvChoice(if (codec == "avc") "H.264" else codec.uppercase(), settings.preferredCodec == codec) {
                settings.updatePreferredCodec(codec)
            }
        }
    }
    Text(tx(Res.string.wct_player_volume_offset_x_db, settings.volumeOffsetDb), style = MaterialTheme.typography.titleMedium)
    androidx.compose.material3.Slider(
        value = settings.volumeOffsetDb.toFloat(),
        onValueChange = { settings.updateVolumeOffset(kotlin.math.round(it).toInt()) },
        valueRange = -12f..6f, steps = 17,
    )
    Text(tx(Res.string.wct_default_playback_speed), style = MaterialTheme.typography.titleMedium)
    NuTubeSettings.speedChoices.chunked(4).forEach { speeds ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            speeds.forEach { speed ->
                val label = if (speed == speed.toInt().toFloat()) "${speed.toInt()}x" else "${speed}x"
                TvChoice(label, kotlin.math.abs(settings.playbackSpeed - speed) < 0.01f) {
                    settings.updatePlaybackSpeed(speed)
                }
            }
        }
    }
    Text(tx(Res.string.wct_device_compatibility_mode), style = MaterialTheme.typography.titleMedium)
    Text(
        when (settings.compatibilityMode) {
            "on" -> tx(Res.string.wct_always_prefer_h_264_and_cap_starting_qua)
            "off" -> tx(Res.string.wct_full_codec_and_resolution_selection_with)
            else -> tx(Res.string.wct_follow_your_preferred_quality_and_codec)
        },
        style = MaterialTheme.typography.bodySmall,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NuTubeSettings.compatibilityChoices.forEach { mode ->
            val label = when (mode) {
                "on" -> tx(Res.string.wct_on)
                "off" -> tx(Res.string.wct_off)
                else -> tx(Res.string.wct_auto)
            }
            TvChoice(label, settings.compatibilityMode == mode) {
                settings.updateCompatibilityMode(mode)
            }
        }
    }
    HorizontalDivider()
    Text(tx(Res.string.wct_live_chat_overlay), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    val chat = settings.chatAppearance
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TvChoice(tx(Res.string.wct_position_x, chatPositionLabel(chat.position)), false) {
            settings.updateChatAppearance(chat.copy(position = nextChatPosition(chat.position)))
        }
        TvChoice(tx(Res.string.wct_size_x, chatSizeLabel(chat.size)), false) {
            settings.updateChatAppearance(chat.copy(size = nextChatSize(chat.size)))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TvChoice(tx(Res.string.wct_text_x, chatColorLabel(chat.textColor)), false) {
            settings.updateChatAppearance(chat.copy(textColor = nextChatColor(chat.textColor)))
        }
        TvChoice(tx(Res.string.wct_names_x, chatColorLabel(chat.nameColor)), false) {
            settings.updateChatAppearance(chat.copy(nameColor = nextChatColor(chat.nameColor)))
        }
        TvChoice(tx(Res.string.wct_bg_x, chat.backgroundOpacity), false) {
            settings.updateChatAppearance(chat.copy(backgroundOpacity = nextChatOpacity(chat.backgroundOpacity)))
        }
    }
    HorizontalDivider()
    Text(tx(Res.string.wct_pinned_playlists), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    if (settings.pinnedPlaylists.isEmpty()) {
        Text(tx(Res.string.wct_pin_any_playlist_from_its_card_menu_to_k),
            style = MaterialTheme.typography.bodySmall)
    } else {
        settings.pinnedPlaylists.forEach { pinned ->
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(pinned.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                TextButton({ settings.removePinnedPlaylist(pinned.id) }) { Text(tx(Res.string.wct_remove)) }
            }
        }
    }
    HorizontalDivider()
    Text(tx(Res.string.wct_subtitles), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    NuTubeCaptionOptions(settings)
    HorizontalDivider()
    Text(tx(Res.string.wct_community_enhancements), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Toggle(tx(Res.string.wct_dearrow_community_titles), settings.deArrowTitles, settings::updateDeArrowTitles)
    Toggle(tx(Res.string.wct_dearrow_community_thumbnails), settings.deArrowThumbnails, settings::updateDeArrowThumbnails)
    if (settings.deArrowTitles || settings.deArrowThumbnails) {
        Text(tx(Res.string.wct_visible_video_ids_are_sent_to_dearrow_th),
            style = MaterialTheme.typography.bodySmall)
    }
    Toggle(tx(Res.string.wct_sponsorblock), settings.sponsorEnabled, settings::updateSponsorEnabled)
    if (settings.sponsorEnabled) {
        Text(tx(Res.string.wct_fetch_community_segment_times_from_spons),
            style = MaterialTheme.typography.bodySmall)
        Toggle(tx(Res.string.wct_ask_before_skipping), settings.sponsorAsk, settings::updateSponsorAsk)
        Toggle(tx(Res.string.wct_show_skip_notice), settings.sponsorNotice, settings::updateSponsorNotice)
        nuTubeSponsorCategories.forEach { (id, label) ->
            Toggle(label, id in settings.sponsorCategories) { settings.setSponsorCategory(id, it) }
        }
    }
    HorizontalDivider()
    Text(tx(Res.string.wct_feeds_filters), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    NuTubeFilterOptions(settings)
    var region by remember(settings.region) { mutableStateOf(settings.region) }
    var invalidRegion by remember(settings) { mutableStateOf(false) }
    var pickingRegion by remember(settings) { mutableStateOf(false) }
    Text(tx(Res.string.wct_content_region), style = MaterialTheme.typography.titleMedium)
    Box {
        TvChoice(nuTubeRegionLabel(settings.region), false, Icons.Outlined.ArrowDropDown) { pickingRegion = true }
        DropdownMenu(
            expanded = pickingRegion,
            onDismissRequest = { pickingRegion = false },
            modifier = Modifier.heightIn(max = 360.dp),
        ) {
            nuTubeCountryOptions.forEach { (code, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    trailingIcon = {
                        if (code == settings.region) Icon(Icons.Outlined.Check, tx(Res.string.wct_selected))
                    },
                    onClick = {
                        pickingRegion = false
                        settings.setRegion(code)
                        region = settings.region
                        invalidRegion = false
                    },
                )
            }
        }
    }
    OutlinedTextField(region, { region = it.take(2); invalidRegion = false }, Modifier.fillMaxWidth(),
        label = { Text(tx(Res.string.wct_or_enter_two_letter_country_code)) }, placeholder = { Text(tx(Res.string.wct_automatic)) }, singleLine = true,
        supportingText = { Text(if (invalidRegion) tx(Res.string.wct_use_a_two_letter_country_code) else tx(Res.string.wct_for_example_us_or_gb)) },
        isError = invalidRegion)
    OutlinedButton({ invalidRegion = !settings.setRegion(region) }, enabled = region != settings.region) { Text(tx(Res.string.wct_save_region)) }
    HorizontalDivider()
    YouTubeAccountOptions(profile)
    HorizontalDivider()
    Text(tx(Res.string.wct_tabs), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    OutlinedButton({ editing = !editing }, Modifier.tvTarget("nutube-tab-editor")) {
        Text(if (editing) tx(Res.string.wct_done_customizing_tabs) else tx(Res.string.wct_customize_tabs))
    }
    if (!editing) return
    val visibleTabs = settings.visibleTabs(hideShorts)
    val lastVisible = visibleTabs.singleOrNull()
    settings.order.forEachIndexed { index, tab ->
        key(tab) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val filtered = hideShorts && tab == "Shorts"
                Text(shown(tab), Modifier.weight(1f))
                Switch(tab in visibleTabs,
                    { settings.setTabVisible(tab, it, hideShorts) },
                    Modifier.tvTarget("nutube-tab-visible:$tab").semantics { contentDescription = tx(Res.string.wct_show_x_tab, shown(tab)) },
                    enabled = !filtered && lastVisible != tab)
                IconButton({ settings.moveTab(tab, -1) }, Modifier.tvTarget("nutube-tab-up:$tab"), enabled = index > 0) {
                    Icon(Icons.Outlined.KeyboardArrowUp, tx(Res.string.wct_move_x_up, shown(tab)))
                }
                IconButton({ settings.moveTab(tab, 1) }, Modifier.tvTarget("nutube-tab-down:$tab"),
                    enabled = index < settings.order.lastIndex) {
                    Icon(Icons.Outlined.KeyboardArrowDown, tx(Res.string.wct_move_x_down, shown(tab)))
                }
            }
        }
    }
}

@Composable
private fun NuTubeFilterOptions(settings: NuTubeSettings) {
    var editing by remember(settings) { mutableStateOf(false) }
    OutlinedButton({ editing = !editing }, Modifier.tvTarget("nutube-filter-editor")) {
        Text(if (editing) tx(Res.string.wct_close_content_filters) else tx(Res.string.wct_content_filters))
    }
    if (!editing) return
    Toggle(tx(Res.string.wct_hide_watched_videos), settings.hideWatched, settings::setHideWatched)
    Toggle(tx(Res.string.wct_hide_upcoming_videos), settings.hideUpcoming, settings::setHideUpcoming)
    Toggle(tx(Res.string.wct_hide_live_videos), settings.hideLive, settings::setHideLive)
    var words by remember(settings.hiddenWordsText) { mutableStateOf(settings.hiddenWordsText) }
    var channels by remember(settings.hiddenChannelsText) { mutableStateOf(settings.hiddenChannelsText) }
    OutlinedTextField(words, { words = it.take(FILTER_TEXT_LIMIT) }, Modifier.fillMaxWidth(),
        label = { Text(tx(Res.string.wct_hidden_words_or_phrases)) }, supportingText = { Text(tx(Res.string.wct_one_per_line)) }, maxLines = 4)
    OutlinedTextField(channels, { channels = it.take(FILTER_TEXT_LIMIT) }, Modifier.fillMaxWidth(),
        label = { Text(tx(Res.string.wct_hidden_channels)) }, supportingText = { Text(tx(Res.string.wct_enter_one_channel_name_handle_or_id_per)) },
        maxLines = 4)
    OutlinedButton({
        settings.setHiddenWords(words)
        settings.setHiddenChannels(channels)
        words = settings.hiddenWordsText
        channels = settings.hiddenChannelsText
    }, Modifier.tvTarget("nutube-save-filters"),
        enabled = words != settings.hiddenWordsText || channels != settings.hiddenChannelsText) {
        Text(tx(Res.string.wct_save_filters))
    }
}

@Composable
private fun NuTubeCaptionOptions(settings: NuTubeSettings) {
    var language by remember(settings.captionLanguage) { mutableStateOf(settings.captionLanguage) }
    var invalid by remember(settings) { mutableStateOf(false) }
    Toggle(tx(Res.string.wct_turn_on_subtitles_when_opening_the_playe), settings.captionsOn, settings::setCaptionsOn)
    OutlinedTextField(language, { language = it.take(35); invalid = false }, Modifier.fillMaxWidth(),
        label = { Text(tx(Res.string.wct_preferred_subtitle_language)) }, placeholder = { Text(tx(Res.string.wct_automatic)) }, singleLine = true,
        supportingText = {
            Text(if (invalid) tx(Res.string.wct_enter_a_language_code_such_as_en_or_pt_b) else tx(Res.string.wct_use_a_language_code_or_leave_blank_for_a))
        }, isError = invalid)
    OutlinedButton({
        invalid = !settings.setCaptionLanguage(language)
        if (!invalid) language = settings.captionLanguage
    }, Modifier.tvTarget("nutube-save-caption-language"), enabled = language != settings.captionLanguage) {
        Text(tx(Res.string.wct_save_subtitle_language))
    }
}
