/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.tv.music.WindowsOnlineMusicDownloads
import com.sun.jna.platform.win32.Crypt32Util
import java.nio.file.Files
import java.util.Base64
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.*

@OptIn(ExperimentalPathApi::class)
class SharedSignInDownloadsTest {
    private val dir = Files.createTempDirectory("shared")
    private val stores = mutableMapOf<String, DesktopStorage.Store>()
    private fun open(name: String) = stores.getOrPut(name) { DesktopStorage.Store(name, dir.resolve("$name.properties")) }

    @AfterTest fun cleanup() { dir.deleteRecursively() }

    private fun signedIn(store: DesktopStorage.Store) {
        val vault = """{"accounts":[{"id":"a","name":"A","refreshToken":"r"}],"selectedId":"a"}"""
        store.updateRaw {
            it["tv_auth_vault"] = Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(vault.encodeToByteArray()))
        }
    }

    private fun auth(profile: String) = TvYouTubeAuth(open("auth-$profile"), sharedStore = open("auth-shared"))

    @Test fun aSignInStaysWithItsProfileUntilItIsShared() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        signedIn(open("auth-1"))
        assertFalse(auth("2").signedIn)

        auth("1").setShared(true)

        assertTrue(auth("1").shared)
        assertTrue(auth("2").signedIn)
        auth("2").setShared(false)
        assertFalse(auth("1").signedIn)
        assertTrue(auth("2").signedIn)
    }

    @Test fun aSecondSignInCannotTakeOverTheSharedOne() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        signedIn(open("auth-shared"))
        signedIn(open("auth-2"))

        assertFalse(auth("2").canShare)
        auth("2").setShared(true)

        assertFalse(auth("2").shared)
        assertTrue(auth("3").signedIn)
    }

    @Test fun signingOutOfTheSharedSignInEndsTheSharing() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        signedIn(open("auth-shared"))
        val one = auth("1")

        one.signOut()

        assertFalse(one.shared)
        assertFalse(auth("2").signedIn)
    }

    @Test fun songListsFromEveryProfileBecomeOne() {
        fun song(id: String) = """[{"song":{"videoId":"$id","title":"$id","artist":""},"status":"COMPLETE"}]"""
        open("music-online-downloads-1").updateRaw { it["online_music_downloads"] = song("a") }
        open("music-online-downloads-2").updateRaw { it["online_music_downloads"] = song("b") }

        val shared = WindowsOnlineMusicDownloads.sharedList(dir, ::open)

        val list = assertNotNull(shared.rawGet("online_music_downloads"))
        assertTrue("\"a\"" in list && "\"b\"" in list)
        assertNull(open("music-online-downloads-1").rawGet("online_music_downloads"))
    }
}
