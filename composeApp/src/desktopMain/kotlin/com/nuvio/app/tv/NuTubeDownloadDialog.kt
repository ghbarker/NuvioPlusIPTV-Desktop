/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.ui.PlatformBackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.streams.StreamItem

@Composable
internal fun NuTubeDownloadDialog(tile: MediaTile, dismiss: () -> Unit) {
    val id = tile.videoId ?: return
    var result by remember(tile.path) { mutableStateOf<String?>(null) }
    PlatformBackHandler(true, dismiss)
    AlertDialog(onDismissRequest = dismiss, title = { Text(tx(Res.string.wct_download_video)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tile.title)
            if (result == null) {
                Text(tx(Res.string.wct_choose_a_preferred_quality_separate_mp4))
                (listOf(0) + NuTubeSettings.qualityChoices.filter { it != 0 }.reversed()).forEach { height ->
                    TextButton(onClick = {
                        val url = "https://www.youtube.com/watch?v=$id"
                        val identity = "nutube:$id"
                        val outcome = DownloadsRepository.enqueueFromStream(
                            contentType = "movie", videoId = identity, parentMetaId = identity,
                            parentMetaType = "movie", title = tile.title, logo = null,
                            poster = tile.art.takeIf { it.isNotBlank() }, background = null,
                            seasonNumber = null, episodeNumber = null, episodeTitle = null,
                            episodeThumbnail = null,
                            stream = StreamItem(name = "NuTube", url = url, addonName = "NuTube", addonId = "nutube"),
                            folder = com.nuvio.app.tvExtensions?.movieFolder(), nuTubeDownloadHeight = height,
                        )
                        result = outcome.toastMessage()
                    }, modifier = Modifier.fillMaxWidth()) { Text(if (height == 0) tx(Res.string.wct_best_available) else "${height}p") }
                }
            } else Text(result.orEmpty())
        }
    }, confirmButton = { TextButton(dismiss) { Text(tx(Res.string.wct_close)) } })
}
