/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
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
import java.util.Locale

private const val FILTER_TEXT_LIMIT = 6000
private val captionTag = Regex("[a-zA-Z]{2,8}(-[a-zA-Z0-9]{1,8})*")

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
    private var loadCaptions by mutableStateOf(read("captions_on", true))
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
    var videoPreviews by mutableStateOf(read("video_previews", false))
        private set
    fun updateVideoPreviews(value: Boolean) { put("video_previews", value.toString()); videoPreviews = value }
    var deArrowTitles by mutableStateOf(read("dearrow_titles", false))
        private set
    var deArrowThumbnails by mutableStateOf(read("dearrow_thumbnails", false))
        private set
    fun updateDeArrowTitles(value: Boolean) { put("dearrow_titles", value.toString()); deArrowTitles = value }
    fun updateDeArrowThumbnails(value: Boolean) { put("dearrow_thumbnails", value.toString()); deArrowThumbnails = value }
    var sponsorEnabled by mutableStateOf(read("sponsor_enabled", false))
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

    fun allows(tile: MediaTile): Boolean {
        if (hideUpcoming && tile.upcoming || hideLive && tile.live) return false
        if (tile.playable && hiddenWords.any { word ->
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
        private val profiles = mutableMapOf<String, NuTubeSettings>()

        @Synchronized fun forProfile(profile: String): NuTubeSettings = profiles.getOrPut(profile) {
            NuTubeSettings(DesktopStorage.store("nutube-settings-$profile"))
        }
    }
}

@Composable
internal fun NuTubeParityOptions(profile: String, hideShorts: Boolean) {
    val settings = remember(profile) { NuTubeSettings.forProfile(profile) }
    var editing by remember(profile) { mutableStateOf(false) }
    Toggle("Continue Watching on Home", settings.continueWatchingOnHome, settings::setContinueWatchingOnHome)
    Toggle("Autoplay next video", settings.autoplay, settings::setAutoplay)
    Toggle("Remember last tab", settings.rememberLastTab, settings::setRememberLastTab)
    Text("Preferred video quality", style = MaterialTheme.typography.titleMedium)
    Text("Used when the source offers a matching format. Available quality can vary by video.",
        style = MaterialTheme.typography.bodySmall)
    NuTubeSettings.qualityChoices.chunked(3).forEach { choices ->
        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            choices.forEach { height ->
                TvChoice(if (height == 0) "Auto" else "${height}p", settings.preferredHeight == height) {
                    settings.updatePreferredHeight(height)
                }
            }
        }
    }
    Text("Preferred video codec", style = MaterialTheme.typography.titleMedium)
    Text("Uses another codec when the preferred format is unavailable.", style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        NuTubeSettings.codecChoices.forEach { codec ->
            TvChoice(if (codec == "avc") "H.264" else codec.uppercase(), settings.preferredCodec == codec) {
                settings.updatePreferredCodec(codec)
            }
        }
    }
    Text("Player volume offset Â· ${settings.volumeOffsetDb} dB", style = MaterialTheme.typography.titleMedium)
    androidx.compose.material3.Slider(
        value = settings.volumeOffsetDb.toFloat(),
        onValueChange = { settings.updateVolumeOffset(kotlin.math.round(it).toInt()) },
        valueRange = -12f..6f, steps = 17,
    )
    NuTubeFilterOptions(settings)
    NuTubeCaptionOptions(settings)
    Toggle("Silent video previews on focus", settings.videoPreviews, settings::updateVideoPreviews)
    if (settings.videoPreviews) Text("Previews require bundled FFmpeg tools and load after focus settles.", style = MaterialTheme.typography.bodySmall)
    Toggle("DeArrow community titles", settings.deArrowTitles, settings::updateDeArrowTitles)
    Toggle("DeArrow community thumbnails", settings.deArrowThumbnails, settings::updateDeArrowThumbnails)
    if (settings.deArrowTitles || settings.deArrowThumbnails) {
        Text("Visible video IDs are sent to DeArrow through your playback route to request community artwork and titles.",
            style = MaterialTheme.typography.bodySmall)
    }
    Toggle("SponsorBlock", settings.sponsorEnabled, settings::updateSponsorEnabled)
    if (settings.sponsorEnabled) {
        Text("Fetch community segment times from SponsorBlock when playing a video. A hash prefix is sent through your playback route.",
            style = MaterialTheme.typography.bodySmall)
        Toggle("Ask before skipping", settings.sponsorAsk, settings::updateSponsorAsk)
        Toggle("Show skip notice", settings.sponsorNotice, settings::updateSponsorNotice)
        nuTubeSponsorCategories.forEach { (id, label) ->
            Toggle(label, id in settings.sponsorCategories) { settings.setSponsorCategory(id, it) }
        }
    }
    var region by remember(settings.region) { mutableStateOf(settings.region) }
    var invalidRegion by remember(settings) { mutableStateOf(false) }
    OutlinedTextField(region, { region = it.take(2); invalidRegion = false }, Modifier.fillMaxWidth(),
        label = { Text("Content region") }, placeholder = { Text("Automatic") }, singleLine = true,
        supportingText = { Text(if (invalidRegion) "Use a two-letter country code" else "For example US or GB") },
        isError = invalidRegion)
    OutlinedButton({ invalidRegion = !settings.setRegion(region) }, enabled = region != settings.region) { Text("Save region") }
    YouTubeAccountOptions(profile)
    OutlinedButton({ editing = !editing }, Modifier.tvTarget("nutube-tab-editor")) {
        Text(if (editing) "Done customizing tabs" else "Customize tabs")
    }
    if (!editing) return
    val visibleTabs = settings.visibleTabs(hideShorts)
    val lastVisible = visibleTabs.singleOrNull()
    settings.order.forEachIndexed { index, tab ->
        key(tab) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val filtered = hideShorts && tab == "Shorts"
                Text(tab, Modifier.weight(1f))
                Switch(tab in visibleTabs,
                    { settings.setTabVisible(tab, it, hideShorts) },
                    Modifier.tvTarget("nutube-tab-visible:$tab").semantics { contentDescription = "Show $tab tab" },
                    enabled = !filtered && lastVisible != tab)
                IconButton({ settings.moveTab(tab, -1) }, Modifier.tvTarget("nutube-tab-up:$tab"), enabled = index > 0) {
                    Icon(Icons.Outlined.KeyboardArrowUp, "Move $tab up")
                }
                IconButton({ settings.moveTab(tab, 1) }, Modifier.tvTarget("nutube-tab-down:$tab"),
                    enabled = index < settings.order.lastIndex) {
                    Icon(Icons.Outlined.KeyboardArrowDown, "Move $tab down")
                }
            }
        }
    }
}

@Composable
private fun NuTubeFilterOptions(settings: NuTubeSettings) {
    var editing by remember(settings) { mutableStateOf(false) }
    OutlinedButton({ editing = !editing }, Modifier.tvTarget("nutube-filter-editor")) {
        Text(if (editing) "Close content filters" else "Content filters")
    }
    if (!editing) return
    Toggle("Hide watched videos", settings.hideWatched, settings::setHideWatched)
    Toggle("Hide upcoming videos", settings.hideUpcoming, settings::setHideUpcoming)
    Toggle("Hide live videos", settings.hideLive, settings::setHideLive)
    var words by remember(settings.hiddenWordsText) { mutableStateOf(settings.hiddenWordsText) }
    var channels by remember(settings.hiddenChannelsText) { mutableStateOf(settings.hiddenChannelsText) }
    OutlinedTextField(words, { words = it.take(FILTER_TEXT_LIMIT) }, Modifier.fillMaxWidth(),
        label = { Text("Hidden words or phrases") }, supportingText = { Text("One per line") }, maxLines = 4)
    OutlinedTextField(channels, { channels = it.take(FILTER_TEXT_LIMIT) }, Modifier.fillMaxWidth(),
        label = { Text("Hidden channels") }, supportingText = { Text("Enter one channel name, @handle, or ID per line") },
        maxLines = 4)
    OutlinedButton({
        settings.setHiddenWords(words)
        settings.setHiddenChannels(channels)
        words = settings.hiddenWordsText
        channels = settings.hiddenChannelsText
    }, Modifier.tvTarget("nutube-save-filters"),
        enabled = words != settings.hiddenWordsText || channels != settings.hiddenChannelsText) {
        Text("Save filters")
    }
}

@Composable
private fun NuTubeCaptionOptions(settings: NuTubeSettings) {
    var language by remember(settings.captionLanguage) { mutableStateOf(settings.captionLanguage) }
    var invalid by remember(settings) { mutableStateOf(false) }
    Toggle("Turn on subtitles when opening the player", settings.captionsOn, settings::setCaptionsOn)
    OutlinedTextField(language, { language = it.take(35); invalid = false }, Modifier.fillMaxWidth(),
        label = { Text("Preferred subtitle language") }, placeholder = { Text("Automatic") }, singleLine = true,
        supportingText = {
            Text(if (invalid) "Enter a language code such as en or pt-BR" else "Use a language code or leave blank for automatic")
        }, isError = invalid)
    OutlinedButton({
        invalid = !settings.setCaptionLanguage(language)
        if (!invalid) language = settings.captionLanguage
    }, Modifier.tvTarget("nutube-save-caption-language"), enabled = language != settings.captionLanguage) {
        Text("Save subtitle language")
    }
}
