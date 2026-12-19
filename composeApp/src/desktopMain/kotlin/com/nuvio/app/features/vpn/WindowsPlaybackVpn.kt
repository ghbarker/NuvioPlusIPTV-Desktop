package com.nuvio.app.features.vpn

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.userId
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.vpn.core.ProtectionMode
import java.io.Closeable
import java.io.IOException
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A Windows opt-in. A portable Android Full app setting must not activate a weaker route here. */
internal object WindowsPlaybackVpn {
    data class Ticket internal constructor(
        val mode: ProtectionMode,
        internal val profile: Int,
        internal val account: String?,
        internal val revision: Long,
        internal val settingsRevision: Long,
        val includeProviderData: Boolean = false,
        val includeAppWeb: Boolean = false,
    ) {
        val enabled get() = mode.isPlaybackScoped
    }

    private data class Setting(val mode: ProtectionMode, val revision: Long = 0, val providerData: Boolean = false, val appWeb: Boolean = false)
    private class Slot(val ticket: Ticket) {
        val ready = CompletableDeferred<WindowsVpnSession>()
        var refs = 0
        var idle: Job? = null
        var retired = false
    }

    class Lease internal constructor(val session: WindowsVpnSession, private val release: () -> Unit) : Closeable {
        private val closed = AtomicBoolean()
        override fun close() { if (closed.compareAndSet(false, true)) release() }
    }

    private val preferences = DesktopStorage.store("windows_vpn_playback")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val selectedMode = MutableStateFlow(readMode())
    private var slot: Slot? = null

    val changes = combine(selectedMode, WindowsVpnProfiles.revision, LiveTvPreferences.activeProfile, AuthRepository.state) { _, _, _, _ ->
        current()
    }
        .stateIn(scope, SharingStarted.Eagerly, current())

    init {
        scope.launch {
            changes.collect {
                synchronized(lock) {
                    slot?.takeIf { !isCurrent(it.ticket) }?.let(::retire)
                }
            }
        }
    }

    fun current(): Ticket {
        val setting = selectedMode.value
        val profileRevision = if (setting.mode.isPlaybackScoped) WindowsVpnProfiles.revision.value else 0L
        return Ticket(
            setting.mode,
            LiveTvPreferences.activeProfile.value,
            AuthRepository.state.value.userId,
            profileRevision,
            setting.revision,
            setting.providerData,
            setting.appWeb,
        )
    }

    fun setMode(mode: ProtectionMode, providerData: Boolean = false, appWeb: Boolean = false) {
        require(!appWeb || providerData)
        require(!providerData || mode == ProtectionMode.HTTP_HTTPS)
        require(mode == ProtectionMode.OFF || mode.isPlaybackScoped)
        synchronized(lock) {
            if (selectedMode.value.mode == mode && selectedMode.value.providerData == providerData && selectedMode.value.appWeb == appWeb) return
            preferences.putString("scope", if (appWeb) "HTTP_HTTPS_WEB" else if (providerData) "HTTP_HTTPS_IPTV" else mode.name)
            selectedMode.value = Setting(mode, selectedMode.value.revision + 1, providerData, appWeb)
            slot?.let(::retire)
        }
        if (mode.isPlaybackScoped) {
            com.nuvio.app.features.usenet.UsenetPlatform.stopForPlaybackVpn()
            com.nuvio.app.features.p2p.P2pStreamingEngine.stopForPlaybackVpn()
        }
    }

    fun requireCurrent(ticket: Ticket) {
        if (!isCurrent(ticket)) throw IOException("VPN settings changed. Reopen the stream.")
    }

    fun isCurrent(ticket: Ticket): Boolean = current() == ticket

    suspend fun awaitChange(ticket: Ticket) {
        if (isCurrent(ticket)) changes.filter { !isCurrent(ticket) }.first()
    }

    fun requiresRelay(ticket: Ticket, source: String): Boolean {
        requireCurrent(ticket)
        if (!ticket.enabled || isLocalMedia(source)) return false
        val url = source.toHttpUrlOrNull() ?: throw IOException("This source cannot use Windows playback protection.")
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.host == "localhost" ||
            url.host.startsWith("127.") || url.host == "::1"
        ) throw IOException("This stream address cannot use Windows playback protection.")
        return true
    }

    fun isLocalSubtitle(source: String): Boolean =
        localPath(source)?.fileName?.toString()?.substringAfterLast('.')?.lowercase() in
            setOf("srt", "ass", "ssa", "vtt", "sub", "idx")

    fun isLocalMedia(source: String): Boolean =
        localPath(source)?.fileName?.toString()?.substringAfterLast('.')?.lowercase() in
            setOf("mp4", "m4v", "mkv", "mov", "webm", "avi", "ts", "mpeg", "mpg", "m2ts", "mp3", "flac")

    suspend fun acquire(ticket: Ticket): Lease {
        check(ticket.enabled)
        val leased = synchronized(lock) {
            requireCurrent(ticket)
            val current = slot?.takeIf { it.ticket == ticket && !it.retired && canReuse(it) }
                ?: Slot(ticket).also { next ->
                    slot?.let(::retire)
                    slot = next
                    scope.launch { connect(next) }
                }
            current.idle?.cancel()
            current.idle = null
            current.refs++
            current
        }
        try {
            val session = leased.ready.await()
            requireCurrent(ticket)
            if (!session.alive()) throw IOException("The Windows VPN tunnel closed.")
            return Lease(session) { release(leased) }
        } catch (failure: Throwable) {
            release(leased)
            throw failure
        }
    }

    fun shutdown() { synchronized(lock) { slot?.let(::retire) } }

    private fun readMode(): Setting {
        val value = preferences.getString("scope")
        if (value == "HTTP_HTTPS_WEB") return Setting(ProtectionMode.HTTP_HTTPS, providerData = true, appWeb = true)
        if (value == "HTTP_HTTPS_IPTV") return Setting(ProtectionMode.HTTP_HTTPS, providerData = true)
        return Setting(ProtectionMode.entries.firstOrNull { it.name == value && it.isPlaybackScoped } ?: ProtectionMode.OFF)
    }

    private fun localPath(source: String): Path? = runCatching {
        val value = if (source.startsWith("file:", true)) Path.of(URI(source)) else Path.of(source)
        value.takeIf { it.isAbsolute && !it.toString().startsWith("\\\\") }
    }.getOrNull()

    private fun canReuse(slot: Slot): Boolean {
        if (!slot.ready.isCompleted) return true
        return !slot.ready.isCancelled && slotSession(slot)?.alive() == true
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun slotSession(slot: Slot): WindowsVpnSession? =
        runCatching { slot.ready.getCompleted() }.getOrNull()

    private fun connect(slot: Slot) {
        val ticket = slot.ticket
        try {
            requireCurrent(ticket)
            val id = WindowsVpnProfiles.preferences(ticket.profile).selectedProfileId
                ?: throw IOException("Select a VPN profile in VPN profiles.")
            val configuration = WindowsVpnProfiles.configuration(id)
            requireCurrent(ticket)
            val session = WindowsVpnRuntime.start(configuration, ticket.mode)
            synchronized(lock) {
                if (slot.retired || !isCurrent(ticket)) {
                    scope.launch { session.close() }
                    slot.ready.completeExceptionally(IOException("VPN settings changed. Reopen the stream."))
                } else {
                    slot.ready.complete(session)
                }
            }
        } catch (failure: CancellationException) {
            slot.ready.cancel(failure)
        } catch (failure: Exception) {
            // The helper never returns provider configuration. Keep these UI errors fixed.
            slot.ready.completeExceptionally(
                if (failure is IOException) failure else IOException("The Windows VPN could not start."),
            )
        }
    }

    private fun release(held: Slot) = synchronized(lock) {
        held.refs--
        if (held.refs == 0 && !held.retired) {
            // Keep one same-profile helper across the short gap when changing channels.
            held.idle = scope.launch {
                delay(2_000)
                synchronized(lock) { if (held.refs == 0) retire(held) }
            }
        }
    }

    private fun retire(held: Slot) {
        if (held.retired) return
        held.retired = true
        if (slot === held) slot = null
        held.idle?.cancel()
        if (held.ready.isCompleted) slotSession(held)?.let { session -> scope.launch { session.close() } }
        else held.ready.completeExceptionally(IOException("VPN settings changed. Reopen the stream."))
    }
}