package com.nuvio.app.features.settings

import com.nuvio.app.core.i18n.shown
import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.i18n.tx
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.isDesktop
import com.nuvio.app.features.player.thumbs.SEEK_THUMB_STORAGE_CHOICES
import com.nuvio.app.features.player.thumbs.SeekThumbWhen
import com.nuvio.app.features.player.thumbs.SeekThumbsPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.livetv_guide_check_checking
import nuvio.composeapp.generated.resources.livetv_thumbs_clear_title
import nuvio.composeapp.generated.resources.livetv_thumbs_clear_uses
import nuvio.composeapp.generated.resources.livetv_thumbs_days_ago
import nuvio.composeapp.generated.resources.livetv_thumbs_desc
import nuvio.composeapp.generated.resources.livetv_thumbs_hours_ago
import nuvio.composeapp.generated.resources.livetv_thumbs_include_4k_desc
import nuvio.composeapp.generated.resources.livetv_thumbs_include_4k_title
import nuvio.composeapp.generated.resources.livetv_thumbs_just_now
import nuvio.composeapp.generated.resources.livetv_thumbs_last_paused
import nuvio.composeapp.generated.resources.livetv_thumbs_less_than_1mb
import nuvio.composeapp.generated.resources.livetv_thumbs_low_memory
import nuvio.composeapp.generated.resources.livetv_thumbs_min_ago
import nuvio.composeapp.generated.resources.livetv_thumbs_size_mb
import nuvio.composeapp.generated.resources.livetv_thumbs_storage_desc
import nuvio.composeapp.generated.resources.livetv_thumbs_storage_title
import nuvio.composeapp.generated.resources.livetv_thumbs_title
import nuvio.composeapp.generated.resources.livetv_thumbs_when_detail
import nuvio.composeapp.generated.resources.livetv_thumbs_when_right_away_detail
import nuvio.composeapp.generated.resources.livetv_thumbs_when_right_away_label
import nuvio.composeapp.generated.resources.livetv_thumbs_when_seeking_detail
import nuvio.composeapp.generated.resources.livetv_thumbs_when_seeking_label
import nuvio.composeapp.generated.resources.livetv_thumbs_when_title
import nuvio.composeapp.generated.resources.livetv_thumbs_when_watching_detail
import nuvio.composeapp.generated.resources.livetv_thumbs_when_watching_label
import nuvio.composeapp.generated.resources.livetv_thumbs_works
import org.jetbrains.compose.resources.stringResource

/**
 * Settings > Playback > Video: Seek Thumbnails.
 */
@Composable
internal fun PlaybackSeekThumbnailSettings(isTablet: Boolean) {
    if (!SeekThumbsPlatform.supported) return
    val s by SeekThumbsPlatform.settings.collectAsState()
    val lowMemory = remember { SeekThumbsPlatform.isLowMemoryDevice() }
    var savedBytes by remember { mutableStateOf<Long?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh, s.enabled) {
        savedBytes = withContext(Dispatchers.IO) { runCatching { SeekThumbsPlatform.savedBytes() }.getOrNull() }
    }
    val padding = Modifier.padding(horizontal = if (isTablet) 20.dp else 16.dp, vertical = 6.dp)

    SettingsSection(title = stringResource(Res.string.livetv_thumbs_title), isTablet = isTablet) {
        SettingsGroup(isTablet = isTablet) {
            SettingsSwitchRow(
                title = tx(Res.string.wct_seek_thumbnails),
                description = if (isDesktop) tx(Res.string.wct_shows_a_preview_picture_while_seeking_in)
                else tx(Res.string.wct_shows_a_preview_picture_above_the_seek_b),
                checked = s.enabled,
                isTablet = isTablet,
                onCheckedChange = { on -> SeekThumbsPlatform.updateSettings { it.copy(enabled = on) } },
            )
            Text(
                if (isDesktop) tx(Res.string.wct_pictures_are_made_as_you_seek_and_saved)
                else tx(Res.string.wct_works_on_movies_and_shows_including_stre) +
                    tx(Res.string.wct_doesn_t_work_on_live_channels_torrents_d),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = padding,
            )
            if (lowMemory) {
                Text(
                    stringResource(Res.string.livetv_thumbs_low_memory),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = padding,
                )
            }
            SettingsGroupDivider(isTablet = isTablet)
            SettingsSwitchRow(
                title = tx(Res.string.wct_include_4k_and_hdr),
                description = if (isDesktop) tx(Res.string.wct_also_makes_thumbnails_for_local_4k_and_h)
                else tx(Res.string.wct_also_makes_thumbnails_for_4k_and_hdr_vid),
                checked = s.include4k,
                enabled = s.enabled,
                isTablet = isTablet,
                onCheckedChange = { on -> SeekThumbsPlatform.updateSettings { it.copy(include4k = on) } },
            )
            if (!isDesktop) {
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = tx(Res.string.wct_when_to_make_thumbnails) + " " + shown(s.whenToMake.label),
                    description = shown(s.whenToMake.detail) + tx(Res.string.wct_tap_to_change),
                    enabled = s.enabled,
                    isTablet = isTablet,
                    onClick = {
                        val all = SeekThumbWhen.entries
                        SeekThumbsPlatform.updateSettings { it.copy(whenToMake = all[(all.indexOf(it.whenToMake) + 1) % all.size]) }
                    },
                )
            }
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = stringResource(Res.string.livetv_thumbs_storage_title, s.storageMb),
                description = stringResource(Res.string.livetv_thumbs_storage_desc),
                enabled = s.enabled,
                isTablet = isTablet,
                onClick = {
                    val all = SEEK_THUMB_STORAGE_CHOICES
                    SeekThumbsPlatform.updateSettings { it.copy(storageMb = all[(all.indexOf(it.storageMb) + 1) % all.size]) }
                },
            )
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = stringResource(Res.string.livetv_thumbs_clear_title),
                description = savedBytes?.let { stringResource(Res.string.livetv_thumbs_clear_uses, formatThumbBytes(it)) } ?: stringResource(Res.string.livetv_guide_check_checking),
                isTablet = isTablet,
                onClick = {
                    SeekThumbsPlatform.clearAll()
                    refresh++
                },
            )
            if (s.lastLowMemoryAt > 0L) {
                Text(
                    stringResource(Res.string.livetv_thumbs_last_paused, agoLabel(com.nuvio.app.features.livetv.model.LiveTvClock.nowMs() - s.lastLowMemoryAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = padding,
                )
            }
        }
    }
}

@Composable
private fun whenLabel(whenToMake: SeekThumbWhen): String = stringResource(
    when (whenToMake) {
        SeekThumbWhen.SEEKING -> Res.string.livetv_thumbs_when_seeking_label
        SeekThumbWhen.WATCHING -> Res.string.livetv_thumbs_when_watching_label
        SeekThumbWhen.RIGHT_AWAY -> Res.string.livetv_thumbs_when_right_away_label
    },
)

@Composable
private fun whenDetail(whenToMake: SeekThumbWhen): String = stringResource(
    when (whenToMake) {
        SeekThumbWhen.SEEKING -> Res.string.livetv_thumbs_when_seeking_detail
        SeekThumbWhen.WATCHING -> Res.string.livetv_thumbs_when_watching_detail
        SeekThumbWhen.RIGHT_AWAY -> Res.string.livetv_thumbs_when_right_away_detail
    },
)

@Composable
private fun formatThumbBytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb < 1.0) stringResource(Res.string.livetv_thumbs_less_than_1mb)
    else stringResource(Res.string.livetv_thumbs_size_mb, (mb * 10).toLong() / 10.0)
}

@Composable
private fun agoLabel(ms: Long): String {
    val min = (ms / 60_000L).coerceAtLeast(0L)
    return when {
        min < 1 -> stringResource(Res.string.livetv_thumbs_just_now)
        min < 60 -> stringResource(Res.string.livetv_thumbs_min_ago, min)
        min < 48 * 60 -> stringResource(Res.string.livetv_thumbs_hours_ago, min / 60)
        else -> stringResource(Res.string.livetv_thumbs_days_ago, min / (24 * 60))
    }
}
