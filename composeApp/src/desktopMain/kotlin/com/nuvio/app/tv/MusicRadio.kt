/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.storage.DesktopStorage
import com.sun.jna.platform.win32.Crypt32Util
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Base64
import java.util.UUID

@Serializable
internal class RadioStation(val id: String, val name: String, val url: String)

/** User-supplied direct audio streams. URLs stay encrypted on this device. */
internal class MusicRadio(private val store: DesktopStorage.Store) : MusicSource {
    var stations by mutableStateOf(load())
        private set

    private fun load(): List<RadioStation> = runCatching {
        val saved = store.rawGet("radio_stations") ?: return emptyList()
        val bytes = Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(saved))
        try { Json.decodeFromString<List<RadioStation>>(bytes.decodeToString()) } finally { bytes.fill(0) }
    }.getOrDefault(emptyList())

    private fun save(next: List<RadioStation>) {
        val bytes = Json.encodeToString(next).encodeToByteArray()
        val encrypted = try { Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(bytes)) }
            finally { bytes.fill(0) }
        store.updateRaw { it["radio_stations"] = encrypted }
        stations = next
    }

    fun add(name: String, address: String): Boolean {
        val url = address.trim().toHttpUrlOrNull() ?: return false
        if (name.isBlank() || url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null || stations.size >= 200) return false
        save(stations + RadioStation(UUID.randomUUID().toString(), name.trim().take(100), url.toString()))
        return true
    }

    fun remove(id: String) {
        if (MediaDesk.queue.value?.entries?.any { it.source === this && it.remote?.remoteId == id } == true) MediaDesk.stop()
        save(stations.filterNot { it.id == id })
    }
    fun track(station: RadioStation) = ServerTrack(LibraryTrack(station.id, station.name, artist = "Internet radio"),
        station.id, "stream")
    override fun playback(track: ServerTrack): Request = Request.Builder().url(
        stations.first { it.id == track.remoteId }.url
    ).build()
    override fun audio(track: ServerTrack, quality: MusicQuality): Call = throw UnsupportedOperationException("Live radio cannot be downloaded")
    override fun protectedLogin(): String = error("Radio is stored separately")
}

@Composable
internal fun MusicRadioPage(radio: MusicRadio, stream: StartMusicStream) {
  Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    Text(tx(Res.string.wct_internet_radio), style = MaterialTheme.typography.titleLarge)
    Text(tx(Res.string.wct_add_a_direct_audio_stream_url_stations_a))
    OutlinedTextField(name, { name = it.take(100); invalid = false }, label = { Text(tx(Res.string.wct_station_name)) }, singleLine = true)
    OutlinedTextField(url, { url = it.take(4096); invalid = false }, label = { Text(tx(Res.string.wct_stream_url)) },
        visualTransformation = PasswordVisualTransformation(), singleLine = true)
    OutlinedButton({
        if (radio.add(name, url)) { name = ""; url = ""; invalid = false } else invalid = true
    }) { Text(tx(Res.string.wct_add_station)) }
    if (invalid) Text(tx(Res.string.wct_enter_a_name_and_a_valid_http_or_https_a))
    radio.stations.forEach { station ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ stream(radio, listOf(radio.track(station)), 0) }) { Text(station.name) }
            TextButton({ radio.remove(station.id) }) { Text(tx(Res.string.wct_remove)) }
        }
    }
  }
}
