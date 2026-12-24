// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/desktopTest/kotlin/com/nuvio/app/core/storage/DesktopAccountsTest.kt
package com.nuvio.app.core.storage

import java.nio.file.Files
import com.nuvio.app.core.auth.DesktopAccountSessionStore
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.auth.user.UserSession
import io.github.jan.supabase.createSupabaseClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.time.Instant
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class DesktopAccountsTest {
    @get:Rule val temp = TemporaryFolder()
    private val root: Path get() = temp.root.toPath().resolve("data")
    private val cache: Path get() = temp.root.toPath().resolve("cache")
    private val legacyImages: Path get() = temp.root.toPath().resolve("old-image-cache")
    private val directories get() = DesktopAccountDirectories(root, cache, legacyImages)
    private val primary = "primary@example.test"
    private val secondary = "secondary@example.test"
    private val server = "https://test.invalid"

    @Test
    fun `keeps the legacy folder and assigns distinct folders to added accounts`() {
        writeLegacyData()
        val first = DesktopAccounts(root)
        assertEquals(LegacyDesktopAccount, first.currentId)
        assertEquals(root, directories.data(first.currentId))
        assertEquals(cache, directories.cache(first.currentId))
        val second = addTwoAccounts(first)
        assertEquals(root.resolve("accounts").resolve(second.currentId), directories.data(second.currentId))
        assertEquals(cache.resolve("accounts").resolve(second.currentId), directories.cache(second.currentId))
        assertEquals("legacy settings", root.resolve("livetv.properties").readText())
        assertFailsWith<IllegalArgumentException> { directories.data("../legacy") }
    }

    @Test
    fun `reopens the saved account list and restores the selected slot`() {
        val second = addTwoAccounts(DesktopAccounts(root))
        val reopened = DesktopAccounts(root)
        assertEquals(second.currentId, reopened.currentId)
        assertEquals(listOf(primary, secondary), reopened.state.value.accounts.map { it.email })
        reopened.switchTo(LegacyDesktopAccount) { }
        assertEquals(LegacyDesktopAccount, DesktopAccounts(root).currentId)
        assertEquals(second.currentId, reopened.currentId, "Active process paths must not change")
    }

    @Test
    fun `failed relaunch rolls back the saved selection`() {
        val second = addTwoAccounts(DesktopAccounts(root))
        assertFailsWith<IllegalStateException> {
            second.switchTo(LegacyDesktopAccount) { error("fixture launch failure") }
        }
        assertEquals(second.currentId, DesktopAccounts(root).currentId)
        assertEquals(2, second.state.value.accounts.size)
    }

    @Test
    fun `signing out of an added account wipes only its data cache and session`() {
        writeLegacyData()
        val second = addTwoAccounts(DesktopAccounts(root))
        val secondData = directories.data(second.currentId).createDirectories()
        val secondCache = directories.cache(second.currentId).createDirectories()
        secondData.resolve("auth.json").writeText("fixture session")
        secondCache.resolve("guide.db").writeText("fixture cache")
        second.queueSignOut()

        val after = DesktopAccounts(root)
        assertEquals(LegacyDesktopAccount, after.currentId)
        after.completeSignOut(directories::wipe)
        assertFalse(secondData.exists())
        assertFalse(secondCache.exists())
        assertEquals("legacy settings", root.resolve("livetv.properties").readText())
        assertTrue(cache.resolve("legacy.cache").exists())
        assertTrue(legacyImages.resolve("images").exists())
        assertEquals(listOf(primary), DesktopAccounts(root).state.value.accounts.map { it.email })
    }

    @Test
    fun `legacy sign-out does not wipe another account or the index`() {
        writeLegacyData()
        val second = addTwoAccounts(DesktopAccounts(root))
        val otherData = directories.data(second.currentId).createDirectories().resolve("livetv.properties")
        val otherCache = directories.cache(second.currentId).createDirectories().resolve("guide.db")
        otherData.writeText("other settings")
        otherCache.writeText("other cache")
        second.switchTo(LegacyDesktopAccount) { }
        DesktopAccounts(root).queueSignOut()

        val after = DesktopAccounts(root)
        assertEquals(second.currentId, after.currentId)
        after.completeSignOut(directories::wipe)
        assertFalse(root.resolve("livetv.properties").exists())
        assertFalse(cache.resolve("legacy.cache").exists())
        assertFalse(legacyImages.exists())
        assertEquals("other settings", otherData.readText())
        assertEquals("other cache", otherCache.readText())
        assertEquals(listOf(secondary), DesktopAccounts(root).state.value.accounts.map { it.email })
        assertNull(DesktopAccounts(root).state.value.pendingWipe)
    }

    @Test
    fun signOutDetachesAnAddedAccountsMediaWithoutExposingItToTheNextAccount() {
        val second = addTwoAccounts(DesktopAccounts(root))
        val data = directories.data(second.currentId)
        data.resolve("livetv/recordings/rec1").createDirectories().resolve("video.ts").writeText("recording")
        data.resolve("downloads").createDirectories().resolve("film.mp4").writeText("download")
        directories.wipe(second.currentId)
        assertFalse(data.exists())
        fun saved(folder: String, file: String) = Files.list(root.resolve(folder)).use { paths ->
            paths.map { it.resolve(file).readText() }.toList()
        }
        assertEquals(listOf("recording"), saved("saved-recordings", "rec1/video.ts"))
        assertEquals(listOf("download"), saved("saved-downloads", "film.mp4"))
    }

    @Test
    fun signingOutOfTheFirstSlotKeepsTheLiveTvSetupRecordingsAndDownloads() {
        val kept = listOf("livetv/recordings/rec1/video.ts", "livetv/playlists/p", "livetv-settings.dat",
            "databases/ondemand.db", "downloads/film.mp4", "nuvio_downloads.properties", "music-library-1.properties")
        val wiped = listOf("nuvio_auth.properties", "nuvio_profiles.properties", "youtube-accounts-1.properties")
        for (name in kept + wiped) root.resolve(name).also { it.parent.createDirectories() }.writeText(name)
        directories.wipe(LegacyDesktopAccount)
        for (name in kept) assertTrue(root.resolve(name).exists(), name)
        for (name in wiped) assertFalse(root.resolve(name).exists(), name)
    }

    @Test
    fun `legacy wipe preserves the shared instance lock`() {
        checkNotNull(lockDesktopAccountStorage(root)).use {
            directories.wipe(LegacyDesktopAccount)
            assertNull(lockDesktopAccountStorage(root))
        }
        checkNotNull(lockDesktopAccountStorage(root)).close()
    }

    @Test
    fun `legacy session is imported and stays outside the account index`() = runBlocking {
        val accounts = DesktopAccounts(root)
        val sample = session("primary")
        val old = object : SessionManager {
            var current: UserSession? = sample
            override suspend fun saveSession(session: UserSession) { current = session }
            override suspend fun loadSession() = current
            override suspend fun deleteSession() { current = null }
        }
        val file = root.resolve("auth/session.json")
        assertEquals(sample, DesktopAccountSessionStore(file, old) { accounts.completeLegacyAuthMigration() }.loadSession())
        assertNull(old.current)
        if (System.getProperty("os.name").startsWith("Windows")) {
            assertFalse(file.readText().contains(sample.refreshToken))
        }
        assertEquals(sample, DesktopAccountSessionStore(file).loadSession())
        assertTrue(DesktopAccounts(root).state.value.legacyAuthMigrated)
        assertFalse(root.resolve("desktop-accounts.json").readText().contains(sample.refreshToken))
    }

    @Test
    fun `switching preserves both SDK sessions and never calls remote sign out`() = runBlocking {
        val second = addTwoAccounts(DesktopAccounts(root))
        val primaryFile = directories.data(LegacyDesktopAccount).resolve("auth/session.json")
        val secondaryFile = directories.data(second.currentId).resolve("auth/session.json")
        val primarySession = session("primary")
        val secondarySession = session("secondary")
        DesktopAccountSessionStore(primaryFile).saveSession(primarySession)
        DesktopAccountSessionStore(secondaryFile).saveSession(secondarySession)
        val requests = mutableListOf<String>()
        suspend fun open(file: Path): UserSession? {
            val client = createSupabaseClient(server, "fixture-public-key") {
                httpEngine = MockEngine { request ->
                    requests += request.url.encodedPath
                    respond("{}", HttpStatusCode.OK)
                }
                install(Auth) { sessionManager = DesktopAccountSessionStore(file) }
            }
            return try {
                val status = withTimeout(5_000) { client.auth.sessionStatus.first { it !is SessionStatus.Initializing } }
                (status as? SessionStatus.Authenticated)?.session
            } finally {
                client.close()
            }
        }

        suspend fun verifyOpened(expected: UserSession, path: Path) {
            val store = DesktopAccountSessionStore(path)
            assertEquals(expected, store.loadSession())
            assertEquals(expected, open(path))
            assertEquals(expected, store.loadSession())
        }
        verifyOpened(secondarySession, secondaryFile)
        val beforeSwitch = DesktopAccountSessionStore(secondaryFile).loadSession()
        var restarts = 0
        second.switchTo(LegacyDesktopAccount) { restarts++ }
        assertEquals(1, restarts)
        assertEquals(LegacyDesktopAccount, DesktopAccounts(root).currentId)
        verifyOpened(primarySession, primaryFile)
        assertEquals(beforeSwitch, DesktopAccountSessionStore(secondaryFile).loadSession())
        assertTrue(requests.isEmpty(), "Switching must not make an auth logout request")
    }

    @Test
    fun `rejected refresh clears the SDK session but leaves the slot and its data`() = runBlocking {
        writeLegacyData()
        val second = addTwoAccounts(DesktopAccounts(root))
        second.switchTo(LegacyDesktopAccount) { }
        val selected = DesktopAccounts(root)
        val store = DesktopAccountSessionStore(root.resolve("auth/session.json"))
        store.saveSession(session("primary").copy(expiresAt = Instant.fromEpochSeconds(0)))
        val client = createSupabaseClient(server, "fixture-public-key") {
            httpEngine = MockEngine { request ->
                assertEquals("/auth/v1/token", request.url.encodedPath)
                assertEquals("refresh_token", request.url.parameters["grant_type"])
                respond(
                    """{"code":400,"error_code":"refresh_token_not_found","msg":"Refresh Token Not Found"}""",
                    HttpStatusCode.BadRequest,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            }
            install(Auth) { sessionManager = store }
        }
        try {
            val status = withTimeout(5_000) { client.auth.sessionStatus.first { it !is SessionStatus.Initializing } }
            assertTrue(status is SessionStatus.NotAuthenticated)
            assertNull(store.loadSession())
            assertTrue(selected.hasSavedIdentity())
            assertEquals("legacy settings", root.resolve("livetv.properties").readText())
            assertEquals(2, DesktopAccounts(root).state.value.accounts.size)
        } finally {
            client.close()
        }
    }

    private fun addTwoAccounts(first: DesktopAccounts): DesktopAccounts {
        first.remember("user-one", primary, server)
        first.add { }
        return DesktopAccounts(root).also {
            assertFalse(it.canUseIdentity("user-one", server))
            it.remember("user-two", secondary, server)
        }
    }

    private fun writeLegacyData() {
        root.createDirectories().resolve("livetv.properties").writeText("legacy settings")
        cache.createDirectories().resolve("legacy.cache").writeText("legacy cache")
        legacyImages.createDirectories().resolve("images").writeText("legacy images")
    }

    private fun session(label: String) = UserSession(
        accessToken = "fixture-access-$label",
        refreshToken = "fixture-refresh-$label",
        expiresIn = 3_600,
        tokenType = "bearer",
        user = null,
    )
}
