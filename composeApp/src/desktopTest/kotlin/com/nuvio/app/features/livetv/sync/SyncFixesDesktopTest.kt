/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.features.livetv.sync

import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.PrefValue
import com.nuvio.app.features.livetv.data.exportForSync
import com.nuvio.app.features.livetv.data.latest
import com.nuvio.app.features.livetv.model.EpgSource
import com.nuvio.app.features.livetv.model.PlaylistSource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

class SyncFixesDesktopTest {
    private val playlistsBefore = LiveTvPreferences.currentPlaylists()

    @AfterTest fun tearDown() = LiveTvPreferences.updatePlaylists { playlistsBefore }

    private fun picks(vararg picks: Pair<String, String>) = buildJsonObject {
        put("epg_overrides", buildJsonObject {
            put("t", "str")
            put("v", JsonObject(picks.associate { (k, v) -> k to JsonPrimitive(v) }).toString())
        })
    }

    private fun merged(base: JsonObject?, local: JsonObject, remote: JsonObject): Map<String, String> {
        val result = LiveTvDriveSync.merge(base, local, remote, localWinsWithoutBase = false, removedHere = emptySet())
        val v = result.getValue("epg_overrides").jsonObject.getValue("v").jsonPrimitive.content
        return Json.parseToJsonElement(v).jsonObject.mapValues { it.value.jsonPrimitive.content }
    }

    @Test fun guidesPickedOnTwoDevicesAreCombinedChannelByChannel() {
        val base = picks("same" to "g/1", "removed here" to "g/2", "removed there" to "g/3", "changed" to "g/4")
        assertEquals(
            mapOf("same" to "g/1", "changed" to "g/5", "added here" to "g/6", "added there" to "g/7"),
            merged(base,
                local = picks("same" to "g/1", "removed there" to "g/3", "changed" to "g/5", "added here" to "g/6"),
                remote = picks("same" to "g/1", "removed here" to "g/2", "changed" to "g/4", "added there" to "g/7")),
        )
    }

    @Test fun theFirstSyncKeepsBothDevicesPicks() =
        assertEquals(mapOf("a" to "g/1", "b" to "g/2"), merged(null, picks("a" to "g/1"), picks("b" to "g/2")))

    private fun playlist(id: String) = PlaylistSource(id, id, "https://example.invalid/$id.m3u")
    private fun ids(data: JsonObject) = Json.parseToJsonElement(data.getValue("playlists").jsonObject.getValue("v").jsonPrimitive.content)
        .jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }.toSet()

    @Test fun aPlaylistAddedWhileDriveAnswersIsKept() = runBlocking {
        LiveTvPreferences.updatePlaylists { listOf(playlist("here")) }
        val read = LiveTvPreferences.exportForSync()
        LiveTvPreferences.updatePlaylists { listOf(playlist("here"), playlist("there")) }
        val merged = LiveTvPreferences.exportForSync()
        LiveTvPreferences.updatePlaylists { listOf(playlist("here"), playlist("meanwhile")) }
        // "there" only ever came from Drive: it was never removed on this device.
        LiveTvPreferences.forgetRemovedSources(setOf("there"))
        assertEquals(setOf("here", "there", "meanwhile"), ids(LiveTvDriveSync.withLaterEdits(merged, read)))
    }

    @Test fun aRenamedChannelKeepsItsCaptionChoice() {
        LiveTvPreferences.editImported { it["channel_captions"] = PrefValue.Str("""{"main|abc|ABC":"en"}""") }
        assertTrue("main|abc|ABC" in LiveTvPreferences.channelKeysInUse())
        LiveTvPreferences.moveChannelKeys(mapOf("main|abc|ABC" to "main|abc|ABC HD"))
        val saved = LiveTvPreferences.exportForSync().getValue("channel_captions").jsonObject.getValue("v").jsonPrimitive.content
        assertEquals("""{"main|abc|ABC HD":"en"}""", saved)
        LiveTvPreferences.editImported { it.remove("channel_captions") }
    }

    @Test fun anOpenDialogSavesOverTheSourceAsItIsNow() {
        val opened = playlist("a")
        val now = opened.copy(channelCount = 40)
        assertEquals(now, listOf(playlist("b"), now).latest(opened))
        assertEquals(opened, listOf(playlist("b")).latest(opened), "gone meanwhile")
        val guide = EpgSource("g", "Guide", "https://example.invalid/g.xml")
        assertEquals(guide.copy(shiftMinutes = 60), listOf(guide.copy(shiftMinutes = 60)).latest(guide))
    }
}
