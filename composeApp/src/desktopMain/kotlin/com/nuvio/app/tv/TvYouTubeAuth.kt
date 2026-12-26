/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.nuvio.app.tv

import com.nuvio.app.core.i18n.tx
import nuvio.composeapp.generated.resources.*
import com.nuvio.app.core.ui.PlatformBackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.vpn.appWebVpn
import com.sun.jna.platform.win32.Crypt32Util
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.awt.Desktop
import java.net.URI
import java.time.OffsetDateTime
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

@Serializable
internal data class TvAccount(
    val id: String,
    val name: String,
    val detail: String = "",
    val avatarUrl: String = "",
    val pageId: String? = null,
    val refreshToken: String,
)

internal data class TvDeviceCode(
    val userCode: String,
    val deviceCode: String,
    val verificationUrl: String,
    val intervalSeconds: Int,
    val expiresAtMs: Long,
) {
    val activateLink: String
        get() {
            val clean = verificationUrl
                .removePrefix("https://")
                .removePrefix("http://")
                .removePrefix("www.")
                .ifBlank { "youtube.com/activate" }
            val code = userCode.trim().replace(" ", "-")
            return "https://www.$clean?user_code=$code"
        }
}

internal data class TvClientCredentials(
    val clientId: String,
    val clientSecret: String,
)

@Serializable
private data class TvAuthVault(
    val deviceId: String = "",
    val accounts: List<TvAccount> = emptyList(),
    val selectedId: String = "",
    val cachedClientId: String = "",
    val cachedClientSecret: String = "",
)

/**
 * Dynamic YouTube TV device-code sign-in (youtube.com/activate + QR code) matching MediaServiceCore.
 * Credentials are extracted dynamically from https://www.youtube.com/tv -> base-js (with m=main fallback)
 * and tokens are stored encrypted per Windows user/profile via DPAPI.
 */
internal class TvYouTubeAuth(
    private val store: DesktopStorage.Store,
    private val client: Call.Factory = OkHttpClient.Builder()
        .addInterceptor(appWebVpn(redirects = false))
        .followRedirects(false)
        .callTimeout(20, TimeUnit.SECONDS)
        .build(),
    private val tvPageUrl: String = "https://www.youtube.com/tv",
    private val deviceCodeUrl: String = "https://www.youtube.com/o/oauth2/device/code",
    private val tokenUrl: String = "https://www.youtube.com/o/oauth2/token",
    private val accountsListUrl: String = "https://www.youtube.com/youtubei/v1/account/accounts_list",
    private val minPollIntervalMs: Long = 5_000L,
    /** Where a sign-in that applies to all profiles is kept (null: this one can't be shared). */
    private val sharedStore: DesktopStorage.Store? = null,
) {
    /** The profile's own store, or the shared one: a profile with a sign-in of its own keeps it. */
    private var active: DesktopStorage.Store =
        sharedStore?.takeIf { readVault(store).accounts.isEmpty() && readVault(it).accounts.isNotEmpty() } ?: store
    private var vault = readVault(active)
    var revision by mutableIntStateOf(0)
        private set

    private val tokenMutex = Mutex()
    private val credMutex = Mutex()
    private var cachedAccessToken: String? = null
    private var accessExpiresAtMs: Long = 0L
    private var accessAccountId: String? = null
    private var cachedCreds: TvClientCredentials? =
        vault.cachedClientId.takeIf { it.isNotBlank() }?.let { id ->
            vault.cachedClientSecret.takeIf { it.isNotBlank() }?.let { secret ->
                TvClientCredentials(id, secret)
            }
        }

    val accounts: List<TvAccount> get() = vault.accounts
    val selectedAccount: TvAccount?
        get() = vault.accounts.firstOrNull { it.id == vault.selectedId } ?: vault.accounts.firstOrNull()
    val signedIn: Boolean get() = selectedAccount != null
    val selectedPageId: String? get() = selectedAccount?.pageId

    /** This sign-in applies to all profiles. */
    val shared: Boolean get() = sharedStore != null && active === sharedStore
    /** Only one sign-in is shared at a time, so a profile with its own can't take that place from another. */
    val canShare: Boolean
        get() = sharedStore != null && signedIn && (shared || sharedStore.rawGet(VAULT_KEY) == null)

    /** "Applies to": all profiles, or this one only. */
    @Synchronized
    fun setShared(on: Boolean) {
        val everyone = sharedStore ?: return
        if (on == shared || !canShare) return
        val from = active
        active = if (on) everyone else store
        // Saved in the new place before the old copy goes, so a failure in between loses nothing.
        saveVault(vault)
        from.updateRaw { it.remove(VAULT_KEY) }
        forgetOthers(this)
    }

    private fun readVault(from: DesktopStorage.Store): TvAuthVault = runCatching {
        val data = from.rawGet(VAULT_KEY) ?: return TvAuthVault()
        val bytes = Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(data))
        try {
            jsonParser.decodeFromString<TvAuthVault>(bytes.decodeToString())
        } finally {
            bytes.fill(0)
        }
    }.getOrDefault(TvAuthVault())

    @Synchronized
    private fun saveVault(next: TvAuthVault, bumpRevision: Boolean = true) {
        val bytes = jsonParser.encodeToString(TvAuthVault.serializer(), next).encodeToByteArray()
        val encrypted = try {
            Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(bytes))
        } finally {
            bytes.fill(0)
        }
        val everyone = sharedStore?.takeIf { it === active }
        // Signed out of the shared sign-in: the next one here is this profile's own again.
        if (everyone != null && next.accounts.isEmpty() && vault.accounts.isNotEmpty()) active = store
        active.updateRaw { it[VAULT_KEY] = encrypted }
        if (everyone != null) {
            if (active !== everyone) everyone.updateRaw { it.remove(VAULT_KEY) }
            forgetOthers(this)
        }
        vault = next
        if (bumpRevision) revision++
    }

    @Synchronized
    private fun ensureDeviceId(): String {
        val existing = vault.deviceId
        if (existing.isNotBlank()) return existing
        val created = UUID.randomUUID().toString()
        saveVault(vault.copy(deviceId = created), bumpRevision = false)
        return created
    }

    @Synchronized
    fun selectAccount(id: String) {
        if (vault.accounts.none { it.id == id }) return
        cachedAccessToken = null
        accessExpiresAtMs = 0L
        accessAccountId = null
        saveVault(vault.copy(selectedId = id))
    }

    @Synchronized
    fun signOut(id: String? = null) {
        val target = if (id != null) {
            vault.accounts.firstOrNull { it.id == id }
        } else {
            selectedAccount
        } ?: return
        val remaining = if (id != null) {
            vault.accounts.filterNot { it.id == id }
        } else {
            // Signing out removes all channel/brand profiles tied to the same refresh token.
            vault.accounts.filterNot { it.refreshToken == target.refreshToken }
        }
        val nextSelected = vault.selectedId
            .takeIf { sel -> remaining.any { it.id == sel } }
            ?: remaining.firstOrNull()?.id.orEmpty()
        cachedAccessToken = null
        accessExpiresAtMs = 0L
        accessAccountId = null
        saveVault(vault.copy(accounts = remaining, selectedId = nextSelected))
    }

    suspend fun resolveClientCredentials(forceRefresh: Boolean = false): TvClientCredentials? {
        if (!forceRefresh) {
            cachedCreds?.let { return it }
        }
        return credMutex.withLock {
            if (!forceRefresh) {
                cachedCreds?.let { return@withLock it }
            }
            val html = fetchText(tvPageUrl, maxBytes = 4L * 1024 * 1024) ?: return@withLock null
            val baseJsUrl = parseBaseJsUrl(html, tvPageUrl) ?: return@withLock null
            val baseJs = fetchText(baseJsUrl, maxBytes = 12L * 1024 * 1024)
            val parsed = baseJs?.let(::parseClientCredentials) ?: run {
                val legacyUrl = legacyClientUrl(baseJsUrl)
                if (legacyUrl != baseJsUrl) {
                    fetchText(legacyUrl, maxBytes = 12L * 1024 * 1024)?.let(::parseClientCredentials)
                } else null
            } ?: return@withLock null

            synchronized(this) {
                cachedCreds = parsed
                saveVault(
                    vault.copy(
                        cachedClientId = parsed.clientId,
                        cachedClientSecret = parsed.clientSecret,
                    ),
                    bumpRevision = false,
                )
            }
            parsed
        }
    }

    suspend fun startDeviceCode(): TvDeviceCode? {
        val creds = resolveClientCredentials() ?: return null
        val deviceId = ensureDeviceId()
        val payload = buildJsonObject {
            put("client_id", creds.clientId)
            put("device_id", deviceId)
            put("model_name", MODEL_NAME)
            put("scope", APP_SCOPE)
        }
        val response = postJson(deviceCodeUrl, payload) ?: return null
        val userCode = response.str("user_code") ?: return null
        val deviceCode = response.str("device_code") ?: return null
        val verificationUrl = response.str("verification_url")
            ?.removePrefix("https://")
            ?.removePrefix("http://")
            ?.removePrefix("www.")
            ?.ifBlank { "youtube.com/activate" }
            ?: "youtube.com/activate"
        val interval = (response.int("interval") ?: 5).coerceAtLeast(1)
        val expiresIn = (response.long("expires_in") ?: 1800L).coerceAtLeast(60L)
        return TvDeviceCode(
            userCode = userCode,
            deviceCode = deviceCode,
            verificationUrl = verificationUrl,
            intervalSeconds = interval,
            expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L,
        )
    }

    suspend fun pollUntilApproved(code: TvDeviceCode): Result<List<TvAccount>> {
        val creds = resolveClientCredentials()
            ?: return Result.failure(IllegalStateException(tx(Res.string.wct_could_not_initialize_youtube_tv_sign_in)))
        var intervalMs = maxOf(code.intervalSeconds * 1000L, minPollIntervalMs)
        var consecutiveFailures = 0
        val maxAttempts = 200

        for (attempt in 0 until maxAttempts) {
            coroutineContext.ensureActive()
            if (System.currentTimeMillis() >= code.expiresAtMs) {
                return Result.failure(IllegalStateException(tx(Res.string.wct_the_sign_in_code_expired_please_try_agai)))
            }
            delay(intervalMs)
            coroutineContext.ensureActive()

            val payload = buildJsonObject {
                put("code", code.deviceCode)
                put("client_id", creds.clientId)
                put("client_secret", creds.clientSecret)
                put("grant_type", GRANT_TYPE_DEVICE)
            }
            val tokenJson = postJson(tokenUrl, payload, acceptErrorBody = true)
            if (tokenJson == null) {
                consecutiveFailures++
                if (consecutiveFailures >= 3) {
                    intervalMs = minOf(intervalMs + 5_000L, 15_000L)
                    consecutiveFailures = 0
                }
                continue
            }
            consecutiveFailures = 0

            val refreshToken = tokenJson.str("refresh_token")
            val accessToken = tokenJson.str("access_token")
            if (!refreshToken.isNullOrBlank()) {
                val expiresIn = tokenJson.long("expires_in") ?: 3600L
                val fetched = if (!accessToken.isNullOrBlank()) {
                    fetchAccountsListWithRetry(accessToken, refreshToken)
                } else {
                    emptyList()
                }
                val discovered = fetched.ifEmpty {
                    listOf(
                        ParsedAccount(
                            account = TvAccount(
                                id = "token:${refreshToken.take(12)}",
                                name = "YouTube Account",
                                refreshToken = refreshToken,
                            ),
                            selected = true,
                        ),
                    )
                }
                val savedAccounts = synchronized(this) {
                    val existingById = vault.accounts.associateByTo(LinkedHashMap()) { it.id }
                    discovered.forEach { existingById[it.account.id] = it.account }
                    val merged = existingById.values.toList()
                    val primary = discovered.firstOrNull { it.selected }?.account
                        ?: discovered.first().account
                    if (!accessToken.isNullOrBlank()) {
                        cachedAccessToken = accessToken
                        accessExpiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
                        accessAccountId = primary.id
                    } else {
                        cachedAccessToken = null
                        accessExpiresAtMs = 0L
                        accessAccountId = null
                    }
                    saveVault(vault.copy(accounts = merged, selectedId = primary.id))
                    discovered.map { it.account }
                }
                return Result.success(savedAccounts)
            }

            when (tokenJson.str("error")) {
                "authorization_pending" -> Unit
                "slow_down" -> intervalMs = minOf(intervalMs + 5_000L, 15_000L)
                "access_denied" -> return Result.failure(IllegalStateException(tx(Res.string.wct_sign_in_was_declined)))
                "expired_token" -> return Result.failure(IllegalStateException(tx(Res.string.wct_the_sign_in_code_expired_please_try_agai)))
                null -> Unit
                else -> {
                    // Transient or unrecognized error; keep polling unless expired.
                }
            }
        }
        return Result.failure(IllegalStateException(tx(Res.string.wct_youtube_didn_t_finish_signing_in_please)))
    }

    suspend fun accessToken(): String? = tokenMutex.withLock {
        val snapshot = synchronized(this) {
            val account = selectedAccount ?: return@withLock null
            val now = System.currentTimeMillis()
            if (cachedAccessToken != null && accessAccountId == account.id && now + 60_000L < accessExpiresAtMs) {
                return@withLock cachedAccessToken
            }
            Triple(revision, account.id, account.refreshToken)
        }

        suspend fun refresh(forceCreds: Boolean): Pair<JsonObject?, Boolean> {
            val creds = resolveClientCredentials(forceRefresh = forceCreds) ?: return null to false
            val payload = buildJsonObject {
                put("refresh_token", snapshot.third)
                put("client_id", creds.clientId)
                put("client_secret", creds.clientSecret)
                put("grant_type", GRANT_TYPE_REFRESH)
            }
            val body = postJson(tokenUrl, payload, acceptErrorBody = true)
            val invalidClient = body?.str("error") == "invalid_client"
            return body to invalidClient
        }

        var (response, invalidClient) = refresh(forceCreds = false)
        if (invalidClient) {
            response = refresh(forceCreds = true).first
        }
        val value = response?.str("access_token")?.takeIf { it.isNotBlank() } ?: return@withLock null
        val expiresIn = response.long("expires_in") ?: 300L
        synchronized(this) {
            if (revision != snapshot.first || selectedAccount?.id != snapshot.second) {
                return@withLock null
            }
            cachedAccessToken = value
            accessExpiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
            accessAccountId = snapshot.second
            value
        }
    }

    private suspend fun fetchAccountsListWithRetry(accessToken: String, refreshToken: String): List<ParsedAccount> {
        repeat(2) { attempt ->
            val payload = buildAccountsListPayload()
            val response = postJson(accountsListUrl, payload, accessToken = accessToken)
            if (response != null) {
                val parsed = parseAccountsListDetailed(response.toString(), refreshToken)
                if (parsed.isNotEmpty()) return parsed
            }
            if (attempt == 0) delay(1_500L)
        }
        return emptyList()
    }

    private fun buildAccountsListPayload(): JsonObject {
        val locale = Locale.getDefault()
        val lang = locale.language.ifBlank { "en" }
        val region = locale.country.ifBlank { "US" }
        return buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "TVHTML5")
                    put("clientVersion", TV_CLIENT_VERSION)
                    put("clientScreen", "WATCH")
                    put("userAgent", TV_USER_AGENT)
                    put("browserName", "Cobalt")
                    put("browserVersion", TV_COBALT_VERSION)
                    put("acceptLanguage", lang)
                    put("acceptRegion", region)
                    put("hl", locale.toLanguageTag())
                    put("gl", region)
                    put("utcOffsetMinutes", OffsetDateTime.now().offset.totalSeconds / 60)
                }
                putJsonObject("user") {
                    put("enableSafetyMode", false)
                    put("lockedSafetyMode", false)
                }
            }
            putJsonObject("accountReadMask") {
                put("returnOwner", true)
                put("returnBrandAccounts", true)
                put("returnPersonaAccounts", false)
            }
        }
    }

    private suspend fun fetchText(url: String, maxBytes: Long): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", TV_USER_AGENT)
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()
        return client.newCall(request).readMusicResponse<String?>(null) { response ->
            if (!response.isSuccessful) return@readMusicResponse null
            val source = response.body.source()
            if (source.request(maxBytes + 1)) return@readMusicResponse null
            source.readUtf8()
        }
    }

    private suspend fun postJson(
        url: String,
        body: JsonObject,
        accessToken: String? = null,
        acceptErrorBody: Boolean = false,
    ): JsonObject? {
        val request = Request.Builder()
            .url(url)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/tv")
            .header("User-Agent", TV_USER_AGENT)
            .apply { if (!accessToken.isNullOrBlank()) header("Authorization", "Bearer $accessToken") }
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return client.newCall(request).readMusicResponse<JsonObject?>(null) { response ->
            if (!response.isSuccessful && !acceptErrorBody) return@readMusicResponse null
            val source = response.body.source()
            if (source.request(1_048_577L)) return@readMusicResponse null
            runCatching { jsonParser.parseToJsonElement(source.readUtf8()) as? JsonObject }.getOrNull()
        }
    }

    private data class ParsedAccount(val account: TvAccount, val selected: Boolean)

    companion object {
        private const val VAULT_KEY = "tv_auth_vault"
        private const val MODEL_NAME = "ytlr::"
        private const val APP_SCOPE = "http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content"
        private const val GRANT_TYPE_DEVICE = "http://oauth.net/grant_type/device/1.0"
        private const val GRANT_TYPE_REFRESH = "refresh_token"
        private const val TV_CLIENT_VERSION = "7.20260901.15.00"
        private const val TV_COBALT_VERSION = "22.lts.3.306369-gold"
        internal const val TV_USER_AGENT =
            "Mozilla/5.0 (Linux armeabi-v7a; Android 7.1.2; Fire OS 6.0) Cobalt/22.lts.3.306369-gold " +
                "(unlike Gecko) v8/8.8.278.8-jit gles Starboard/13, Amazon_ATV_mediatek8695_2019/NS6294 " +
                "(Amazon, AFTMM, Wireless) com.amazon.firetv.youtube/22.3.r2.v66.0"

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val jsonParser = Json { ignoreUnknownKeys = true }

        private val baseJsPatterns = listOf(
            Regex("""id="base-js"\s+src="(.*?)""""),
            Regex("""\.src\s*=\s*'(.*?m=base)'"""),
            Regex("""\.src\s*=\s*'(.*?)';\s*.\.id\s*=\s*'base-js'"""),
        )

        private val clientCredsPattern =
            Regex("""clientId:"([-\w]+\.apps\.googleusercontent\.com)",\n?[$\w]+:"(\w+)"""")

        private val profiles = mutableMapOf<String, TvYouTubeAuth>()

        @Synchronized
        fun forProfile(profile: String): TvYouTubeAuth = profiles.getOrPut(profile) {
            TvYouTubeAuth(
                DesktopStorage.store("youtube-tv-auth-$profile"),
                sharedStore = DesktopStorage.store("youtube-tv-auth-shared"),
            )
        }

        /** Other profiles read the shared sign-in again the next time they open. */
        @Synchronized
        private fun forgetOthers(keep: TvYouTubeAuth) { profiles.values.removeAll { it !== keep } }

        internal fun parseBaseJsUrl(html: String, baseOrigin: String = "https://www.youtube.com"): String? {
            val raw = baseJsPatterns.firstNotNullOfOrNull { pattern ->
                pattern.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
            } ?: return null
            val cleaned = raw
                .replace("\\/", "/")
                .replace("\\u0026", "&")
                .trim()
            return when {
                cleaned.startsWith("https://") || cleaned.startsWith("http://") -> cleaned
                cleaned.startsWith("//") -> "https:$cleaned"
                cleaned.startsWith("/") -> {
                    val origin = runCatching {
                        val uri = URI(baseOrigin)
                        val port = if (uri.port > 0) ":${uri.port}" else ""
                        "${uri.scheme}://${uri.host}$port"
                    }.getOrDefault("https://www.youtube.com")
                    "$origin$cleaned"
                }
                else -> "https://www.youtube.com/$cleaned"
            }
        }

        internal fun legacyClientUrl(clientUrl: String): String =
            clientUrl
                .replace("/dg=0/", "/exm=base/ed=1/")
                .replace("/m=base", "/m=main")

        internal fun parseClientCredentials(js: String): TvClientCredentials? {
            val match = clientCredsPattern.find(js) ?: return null
            val id = match.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
            val secret = match.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() } ?: return null
            return TvClientCredentials(id, secret)
        }

        internal fun parseAccountsList(json: String, refreshToken: String): List<TvAccount> =
            parseAccountsListDetailed(json, refreshToken).map { it.account }

        private fun parseAccountsListDetailed(json: String, refreshToken: String): List<ParsedAccount> {
            val root = runCatching { jsonParser.parseToJsonElement(json) as? JsonObject }.getOrNull()
                ?: return emptyList()
            var headerEmail = ""
            val accountItems = mutableListOf<JsonObject>()

            fun walk(element: JsonElement) {
                when (element) {
                    is JsonObject -> {
                        element.obj("googleAccountHeaderRenderer")?.let { header ->
                            if (headerEmail.isBlank()) {
                                headerEmail = header.obj("email").label().ifBlank { header.str("email").orEmpty() }
                            }
                        }
                        element.obj("accountItem")?.let { accountItems.add(it) }
                        element.obj("accountItemRenderer")?.let { accountItems.add(it) }
                        element.values.forEach(::walk)
                    }
                    is JsonArray -> element.forEach(::walk)
                    else -> Unit
                }
            }
            walk(root)

            val seen = LinkedHashSet<String>()
            val result = mutableListOf<ParsedAccount>()
            for (item in accountItems) {
                val name = item.obj("accountName").label()
                    .ifBlank { item.obj("name").label() }
                    .trim()
                val byline = item.obj("accountByline").label()
                    .ifBlank { item.obj("channelHandle").label() }
                    .ifBlank { headerEmail }
                    .trim()
                if (name.isBlank() && byline.isBlank()) continue
                val tokens = item.obj("serviceEndpoint")
                    ?.obj("selectActiveIdentityEndpoint")
                    ?.objects("supportedTokens")
                    .orEmpty()
                val pageId = tokens.firstNotNullOfOrNull { it.obj("pageIdToken")?.str("pageId") }
                    ?.takeIf { it.isNotBlank() }
                val datasyncId = tokens.firstNotNullOfOrNull { it.obj("datasyncIdToken")?.str("datasyncIdToken") }
                    ?.takeIf { it.isNotBlank() }
                val thumbnails = item.obj("accountPhoto")?.objects("thumbnails").orEmpty()
                val avatarRaw = thumbnails.lastOrNull()?.str("url").orEmpty()
                val avatarUrl = when {
                    avatarRaw.startsWith("//") -> "https:$avatarRaw"
                    else -> avatarRaw
                }
                val displayName = name.ifBlank { byline }
                val detail = byline.takeIf { it.isNotBlank() && !it.equals(displayName, ignoreCase = true) }.orEmpty()
                val id = when {
                    pageId != null -> "page:$pageId"
                    datasyncId != null -> "ds:$datasyncId"
                    else -> "acct:${displayName.lowercase(Locale.ROOT)}|${detail.lowercase(Locale.ROOT)}"
                }
                if (!seen.add(id)) continue
                val selected = item.bool("isSelected") == true
                result.add(
                    ParsedAccount(
                        account = TvAccount(
                            id = id,
                            name = displayName,
                            detail = detail,
                            avatarUrl = avatarUrl,
                            pageId = pageId,
                            refreshToken = refreshToken,
                        ),
                        selected = selected,
                    ),
                )
            }
            return result
        }

        private fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.int(key: String) = (get(key) as? JsonPrimitive)?.intOrNull
        private fun JsonObject.long(key: String) = (get(key) as? JsonPrimitive)?.longOrNull
        private fun JsonObject.bool(key: String) = (get(key) as? JsonPrimitive)?.booleanOrNull
        private fun JsonObject.obj(key: String) = get(key) as? JsonObject
        private fun JsonObject.objects(key: String) = (get(key) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        private fun JsonObject?.label(): String =
            this?.str("simpleText")
                ?: this?.str("content")
                ?: this?.objects("runs").orEmpty().joinToString("") { it.str("text").orEmpty() }
    }
}

@Composable
internal fun TvSignInDialog(
    auth: TvYouTubeAuth,
    onSignedIn: () -> Unit,
    onDismiss: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var code by remember { mutableStateOf<TvDeviceCode?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    val latestOnSignedIn by rememberUpdatedState(onSignedIn)
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(auth, attempt) {
        loading = true
        error = null
        code = null
        try {
            val deviceCode = auth.startDeviceCode()
            if (deviceCode == null) {
                loading = false
                error = "Could not start YouTube sign-in. Check your connection and try again."
                return@LaunchedEffect
            }
            code = deviceCode
            loading = false
            val result = auth.pollUntilApproved(deviceCode)
            result.onSuccess {
                latestOnSignedIn()
                latestOnDismiss()
            }.onFailure { failure ->
                error = failure.message ?: "Sign-in did not complete."
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loading = false
            error = "Could not connect to YouTube. Please try again."
        }
    }

    val qrBitmap = remember(code?.activateLink) {
        code?.activateLink?.let { generateQrBitmap(it, 320) }
    }

    PlatformBackHandler(true, onDismiss)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sign in to YouTube") },
        text = {
            Column(
                modifier = Modifier.widthIn(min = 420.dp, max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when {
                    loading -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                            Text("Getting activation code…")
                        }
                    }
                    code != null -> {
                        val active = code!!
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (qrBitmap != null) {
                                Box(
                                    modifier = Modifier
                                        .size(180.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color.White)
                                        .padding(10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Image(
                                        bitmap = qrBitmap,
                                        contentDescription = "Scan to activate YouTube",
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "1. Scan the QR code or visit:",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                // Selectable, to copy and paste into a browser.
                                androidx.compose.foundation.text.selection.SelectionContainer {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            active.verificationUrl,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            "2. Enter this code:",
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Text(
                                            active.userCode,
                                            fontSize = 28.sp,
                                            lineHeight = 34.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 2.sp,
                                        )
                                    }
                                }
                                Text(
                                    "Waiting for approval…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (Desktop.isDesktopSupported()) {
                            OutlinedButton(
                                onClick = {
                                    runCatching { Desktop.getDesktop().browse(URI(active.activateLink)) }
                                },
                            ) {
                                Icon(Icons.Outlined.OpenInBrowser, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Open in browser")
                            }
                        }
                    }
                }
                error?.let { msg ->
                    Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (error != null) {
                Button(onClick = { attempt++ }) { Text("Try again") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
internal fun TvAccountPickerDialog(
    auth: TvYouTubeAuth,
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val revision = auth.revision
    val accounts = remember(auth, revision) { auth.accounts }
    val selected = remember(auth, revision) { auth.selectedAccount }
    var addingAccount by remember { mutableStateOf(false) }

    if (addingAccount) {
        TvSignInDialog(
            auth = auth,
            onSignedIn = {
                addingAccount = false
                onChanged()
                onDismiss()
            },
            onDismiss = { addingAccount = false },
        )
        return
    }

    PlatformBackHandler(true, onDismiss)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("YouTube account") },
        text = {
            Column(
                modifier = Modifier.widthIn(min = 360.dp, max = 480.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (accounts.isEmpty()) {
                    Text("Not signed in to YouTube.")
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(accounts, key = { it.id }) { account ->
                            val isSelected = account.id == selected?.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                        else Color.Transparent,
                                    )
                                    .clickable {
                                        if (!isSelected) {
                                            auth.selectAccount(account.id)
                                            onChanged()
                                        }
                                        onDismiss()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (account.avatarUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = account.avatarUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(38.dp).clip(CircleShape),
                                    )
                                } else {
                                    Icon(
                                        Icons.Outlined.AccountCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(38.dp),
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        account.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (account.detail.isNotBlank()) {
                                        Text(
                                            account.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Icon(
                                        Icons.Outlined.Check,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = { addingAccount = true }) {
                        Text(if (accounts.isEmpty()) "Sign in" else "Add account")
                    }
                    if (accounts.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                auth.signOut()
                                onChanged()
                                onDismiss()
                            },
                        ) {
                            Text("Sign out", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
