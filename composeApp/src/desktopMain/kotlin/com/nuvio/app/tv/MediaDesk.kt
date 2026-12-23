/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.nuvio.app.tv

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import com.nuvio.app.features.trailer.desktop.LibMpv
import com.nuvio.app.tv.music.MusicAudioQuality
import java.io.File
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
import com.nuvio.app.features.vpn.WindowsPreparedMedia
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal fun mediaProfile(account: String, profile: Int): String =
    MessageDigest.getInstance("SHA-256").digest("$account/$profile".encodeToByteArray())
        .take(16).joinToString("") { "%02x".format(it) }

internal fun supportedAudio(file: File) = file.isAbsolute && !file.path.startsWith("\\\\") &&
    file.extension.lowercase() in setOf("mp3", "flac", "ogg", "m4a", "wav", "aac", "opus", "wma", "aiff")

internal enum class MusicTone(val label: String, private val band: String?) {
    Off("Off", null),
    Flat("Flat", null), Bass("Bass boost", "bass=g=4:f=110"),
    Vocal("Vocals", "equalizer=f=1800:t=q:w=1:g=4"), Bright("Treble boost", "treble=g=4:f=4500"),
    Rock("Rock", "bass=g=4:f=110,equalizer=f=1000:t=q:w=1:g=-2,treble=g=4:f=4500");

    fun filters(skipSilence: Boolean): String? {
        val chain = listOfNotNull(
            if (skipSilence) "silenceremove=stop_periods=-1:stop_duration=1:stop_threshold=-55dB" else null,
            band?.let { "volume=-4dB,$it" },
        )
        return if (chain.isEmpty()) null else "lavfi=[${chain.joinToString(",")}]"
    }
}

private data class MusicPlaybackSettings(
    val autoplay: Boolean,
    val speed: Float,
    val skipSilence: Boolean,
    val tone: MusicTone,
    val quality: MusicStreamQuality = MusicStreamQuality.Original,
    val fadeSeconds: Int = 0,
    val audioQuality: MusicAudioQuality = MusicAudioQuality.HIGH,
    val onlineAddonProfile: String? = null,
) {
    val speedOption get() = (speed.takeIf(Float::isFinite)?.coerceIn(0.5f, 2f) ?: 1f).toString()
    val filters get() = tone.filters(skipSilence).orEmpty()
}

// Fade in and out on the playback clock. Unknown durations and gapless mode stay at full volume.
internal fun musicFadeVolume(positionMs: Long, durationMs: Long, speed: Float, seconds: Int): Int {
    if (seconds <= 0 || durationMs <= 0 || !speed.isFinite() || speed <= 0f) return 100
    val window = seconds.coerceIn(0, 4) * 1000.0 * speed
    val elapsed = positionMs.coerceAtLeast(0).toDouble()
    val remaining = (durationMs - positionMs).coerceAtLeast(0).toDouble()
    return (minOf(elapsed / window, remaining / window, 1.0) * 100).toInt().coerceIn(0, 100)
}

internal object MediaDesk {
    private class AudioSession(
        val profile: String?,
        val silentTest: Boolean,
        val ticket: WindowsPlaybackVpn.Ticket?,
        val completed: (() -> Unit)?,
        val started: (MusicEntry) -> Unit,
        val lastFm: MusicLastFm?,
        var settings: MusicPlaybackSettings,
    )

    private fun worker(name: String) = Executors.newSingleThreadExecutor { job ->
        Thread(job, name).apply { isDaemon = true }
    }
    private val rooms = worker("media-room")
    private val tracks = worker("local-audio")
    private val generation = AtomicLong()
    val status = MutableStateFlow("")
    private val playbackQueue = MutableStateFlow<MusicPlaybackQueue?>(null)
    val queue = playbackQueue.asStateFlow()
    private var audioSession: AudioSession? = null
    private val playbackRepeat = MutableStateFlow(MusicRepeatMode.Off)
    val repeatMode = playbackRepeat.asStateFlow()

    @Synchronized fun updatePlaybackSettings(
        profile: String, autoplay: Boolean, speed: Float, skipSilence: Boolean, tone: MusicTone,
        quality: MusicStreamQuality = MusicStreamQuality.Original,
        fadeSeconds: Int = 0,
        audioQuality: MusicAudioQuality = MusicAudioQuality.HIGH,
        onlineAddonProfile: String? = null,
    ) {
        val session = audioSession?.takeIf { it.profile == profile } ?: return
        session.settings = MusicPlaybackSettings(
            autoplay, speed, skipSilence, tone, quality, fadeSeconds, audioQuality, onlineAddonProfile,
        )
    }

    @Synchronized fun cycleRepeat(profile: String) {
        if (audioSession?.profile != profile) return
        val modes = MusicRepeatMode.entries
        playbackRepeat.value = modes[(playbackRepeat.value.ordinal + 1) % modes.size]
    }

    @Synchronized fun toggleShuffle(profile: String) {
        val active = playbackQueue.value?.takeIf { it.profile == profile && (it.entries.size > 1 || it.shuffled) } ?: return
        playbackQueue.value = active.toggleShuffle(current.value)
    }

    @Synchronized fun moveQueueItem(profile: String, item: MusicEntry, direction: Int): List<File>? {
        val active = playbackQueue.value?.takeIf { it.profile == profile } ?: return null
        val moved = active.move(item, direction)
        if (moved === active) return null
        playbackQueue.value = moved
        return if (moved.savedLocal && !moved.shuffled) moved.entries.mapNotNull { it.file } else null
    }

    @Synchronized fun enqueueMusicFile(profile: String, saved: List<File>, file: File, playNext: Boolean): List<File>? {
        if (file in deletingCopies) return null
        val active = playbackQueue.value?.takeIf { it.profile == profile }
        if (active == null) {
            return MusicPlaybackQueue(profile, true, saved.map(::MusicEntry))
                .enqueueLocal(file, null, playNext).savedFiles()
        }
        val updated = active.enqueueLocal(file, current.value, playNext)
        if (updated === active) return null
        playbackQueue.value = updated
        return updated.savedFiles()
    }

    @Synchronized fun applyMusicMix(expected: MusicPlaybackQueue, item: MusicEntry, mix: List<MusicEntry>): List<File>? {
        val active = playbackQueue.value?.takeIf { it === expected } ?: return null
        if (current.value !== item) return null
        val available = mix.filter { it.file !in deletingCopies && (it.source == null || it.source === item.source) }
        val updated = active.replaceUpcoming(item, available)
        if (updated === active) return null
        playbackQueue.value = updated
        return updated.savedFiles()
    }

    @Synchronized fun playQueued(profile: String, item: MusicEntry, expectedCurrent: MusicEntry? = null) {
        val session = audioSession?.takeIf { it.profile == profile } ?: return
        if (expectedCurrent != null && current.value !== expectedCurrent) return
        if (item !in playbackQueue.value?.entries.orEmpty() || item.file in deletingCopies) return
        startTracks(session, item)
    }

    private val deletingCopies = mutableSetOf<File>()
    val current = MutableStateFlow<MusicEntry?>(null)
    private var pendingOpen: Job? = null
    val paused = MutableStateFlow(false)
    data class TrackProgress(val item: MusicEntry, val position: Int, val duration: Int) {
        val file get() = item.file
    }
    val progress = MutableStateFlow<TrackProgress?>(null)
    private val exactPositionMs = MutableStateFlow(0L)
    val currentPositionMs: Long get() = exactPositionMs.value.takeIf { it > 0L } ?: ((progress.value?.position ?: 0) * 1000L)
    private var pendingSeek: Float? = null

    @Synchronized fun seek(file: File, fraction: Float) {
        current.value?.takeIf { it.file == file }?.let { seek(it, fraction) }
    }
    @Synchronized fun seek(track: MusicEntry, fraction: Float) {
        if (current.value === track && progress.value?.item === track && fraction.isFinite()) {
            pendingSeek = fraction.coerceIn(0f, 1f)
        }
    }
    class Room(val profile: String, val music: Boolean, val background: Boolean, val lastFm: MusicLastFm? = null) {
        val catalog = MediaCatalog(music)
        val attached = MutableStateFlow(0L)
        @Volatile var epoch = 0L
        val canGoBack = MutableStateFlow(false)
        fun goBack() {
            if (catalog.web && !catalog.search && !catalog.hasHistory && canGoBack.value) navigate(100)
            else catalog.back()
        }
        fun navigate(action: Int) {
            if (epoch != 0L) NativePlayerBridge.mediaCommand(epoch, action)
        }
    }
    val room = MutableStateFlow<Room?>(null)

    private val timer = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "music-sleep").apply { isDaemon = true }
    }
    private var sleepTask: java.util.concurrent.ScheduledFuture<*>? = null
    val sleepMinutes = MutableStateFlow(0)
    private var deadline = 0L

    @Synchronized fun setSleep(minutes: Int) {
        require(minutes in 0..180)
        sleepTask?.cancel(false)
        sleepTask = null
        sleepMinutes.value = 0
        deadline = 0L
        if (minutes == 0 || current.value == null) return
        val end = System.nanoTime() + minutes * 60_000_000_000L
        deadline = end
        sleepMinutes.value = minutes
        sleepTask = timer.scheduleAtFixedRate({
            synchronized(this) {
                if (deadline == end) {
                    val left = end - System.nanoTime()
                    if (left <= 0L) stop()
                    else sleepMinutes.value = ((left + 59_999_999_999L) / 60_000_000_000L).toInt()
                }
            }
        }, 1, 1, java.util.concurrent.TimeUnit.MINUTES)
    }

    @Synchronized fun stop() {
        setSleep(0)
        generation.incrementAndGet()
        pendingOpen?.cancel()
        pendingOpen = null
        if (room.value?.epoch?.let { it != 0L } == true) runCatching { NativePlayerBridge.closeMediaRoom() }
        room.value = null
        playbackQueue.value = null
        audioSession = null
        playbackRepeat.value = MusicRepeatMode.Off
        current.value = null
        progress.value = null
        exactPositionMs.value = 0L
        pendingSeek = null
        paused.value = false
        status.value = ""
    }

    @Synchronized fun browse(profile: String, music: Boolean, background: Boolean, lastFm: MusicLastFm? = null) {
        if (room.value?.let { it.profile == profile && it.music == music && it.background == (music && background) } == true) return
        stop()
        room.value = Room(profile, music, music && background, lastFm.takeIf { music })
    }

    @Synchronized fun attach(section: Room) {
        if (room.value !== section || section.epoch != 0L) return
        val directory = DesktopStorage.rootDir.resolve("media").resolve(section.profile)
            .resolve(if (section.music) "music" else "videos")
        val id = generation.incrementAndGet()
        rooms.execute {
            val success = runCatching {
                NativePlayerBridge.ensureLoaded()
                java.nio.file.Files.createDirectories(directory)
                val epoch = synchronized(this) {
                    if (id != generation.get() || room.value !== section) return@execute
                    NativePlayerBridge.closeMediaRoom().also { section.epoch = it }
                }
                section.canGoBack.value = false
                section.attached.value = epoch
                NativePlayerBridge.runMediaWithHistory(epoch, directory.toString(), section.music) {
                    if (section.epoch == epoch && room.value === section) section.canGoBack.value = it != 0
                }
            }.getOrDefault(false)
            synchronized(this) {
                if (id == generation.get()) {
                    room.value = null
                    if (!success) status.value = "Could not open this section. Check WebView2 Runtime."
                }
            }
        }
    }

    @Synchronized fun updateSavedQueue(profile: String, files: List<File>) {
        val active = playbackQueue.value?.takeIf { it.profile == profile && it.savedLocal } ?: return
        if (current.value?.file in files) playbackQueue.value = active.withLocalFiles(files)
    }

    @Synchronized fun editSavedQueue(profile: String, files: List<File>, keep: (File) -> Boolean): List<File> {
        val active = playbackQueue.value?.takeIf { it.profile == profile && it.savedLocal }
        val playing = if (active == null) null else current.value?.file
        val remaining = files.filter { it == playing || keep(it) }
        if (active != null) playbackQueue.value = active.withLocalFiles(remaining)
        return remaining
    }

    @Synchronized fun removeQueueItem(profile: String, item: MusicEntry) {
        val active = playbackQueue.value?.takeIf { it.profile == profile && !it.savedLocal } ?: return
        playbackQueue.value = active.without(item, current.value)
    }

    @Synchronized fun clearQueue(profile: String) {
        val active = playbackQueue.value?.takeIf { it.profile == profile && !it.savedLocal } ?: return
        playbackQueue.value = active.keepCurrent(current.value)
    }

    // Reserve before deleting on the library worker so neither manual play nor EOF can open the copy.
    @Synchronized fun reserveCopyDeletion(file: File): Boolean =
        current.value?.file != file && deletingCopies.add(file)

    @Synchronized fun finishCopyDeletion(reserved: Set<File>, removed: Set<File>) {
        if (removed.isNotEmpty()) {
            playbackQueue.value?.let { active ->
                playbackQueue.value = active.filterEntries { it.file !in removed }
            }
        }
        deletingCopies.removeAll(reserved)
    }

    @Synchronized fun play(files: List<File>, start: Int, autoplay: Boolean = true, speed: Float = 1f,
                           skipSilence: Boolean = false, silentTest: Boolean = false, tone: MusicTone = MusicTone.Flat,
                           profile: String? = null, lastFm: MusicLastFm? = null,
                           quality: MusicStreamQuality = MusicStreamQuality.Original, fadeSeconds: Int = 0, started: (File) -> Unit = {}) {
        playEntries(files.map(::MusicEntry), start, autoplay, speed, skipSilence, silentTest, tone,
            profile = profile, savedLocal = true, lastFm = lastFm, quality = quality, fadeSeconds = fadeSeconds) { item -> item.file?.let(started) }
    }

    @Synchronized fun playEntries(
        entries: List<MusicEntry>, start: Int, autoplay: Boolean = true, speed: Float = 1f,
        skipSilence: Boolean = false, silentTest: Boolean = false, tone: MusicTone = MusicTone.Flat,
        profile: String? = null, savedLocal: Boolean = false,
        completed: (() -> Unit)? = null, lastFm: MusicLastFm? = null,
        quality: MusicStreamQuality = MusicStreamQuality.Original, fadeSeconds: Int = 0,
        audioQuality: MusicAudioQuality = MusicAudioQuality.HIGH,
        onlineAddonProfile: String? = null,
        started: (MusicEntry) -> Unit = {}
    ) {
        val first = entries.getOrNull(start) ?: return
        if (first.file in deletingCopies) return
        val repeat = playbackRepeat.value.takeIf { profile != null && audioSession?.profile == profile }
            ?: MusicRepeatMode.Off
        val ticket = if (entries.any { it.source != null || (it.file == null && it.onlineSong != null) }) {
            WindowsPlaybackVpn.current()
        } else null
        stop()
        val session = AudioSession(profile, silentTest, ticket, completed, started, lastFm.takeUnless { silentTest },
            MusicPlaybackSettings(autoplay, speed, skipSilence, tone, quality, fadeSeconds, audioQuality, onlineAddonProfile))
        audioSession = session
        playbackRepeat.value = repeat
        playbackQueue.value = MusicPlaybackQueue(profile, savedLocal, entries)
        startTracks(session, first)
    }

    // The caller holds the lock. Reuse the queue and its timer when selecting one of its entries.
    private fun startTracks(session: AudioSession, first: MusicEntry) {
        val id = generation.incrementAndGet()
        pendingOpen?.cancel()
        pendingOpen = null
        paused.value = false
        status.value = ""
        progress.value = null
        exactPositionMs.value = 0L
        pendingSeek = null
        current.value = first
        tracks.execute {
            val result = runCatching {
                val api = checkNotNull(LibMpv.instance)
                var next: MusicEntry? = first
                while (next != null) {
                    val item = next
                    if (generation.get() != id) return@execute
                    val local = item.file
                    if (local != null) check(supportedAudio(local) && local.isFile)
                    val player = checkNotNull(api.mpv_create())
                    var stream: WindowsPreparedMedia? = null
                    var diagnosis: () -> String = { "" }
                    var endedNaturally = false
                    try {
                        if (local == null) {
                            val opening = Job()
                            synchronized(this) {
                                if (generation.get() != id) return@execute
                                pendingOpen = opening
                            }
                            try {
                                val settings = synchronized(this) { session.settings }
                                runBlocking(opening) {
                                    stream = if (item.onlineSong != null) {
                                        item.prepareOnline(
                                            checkNotNull(session.ticket),
                                            settings.audioQuality,
                                            settings.onlineAddonProfile,
                                            onDiagnosis = { diagnosis = it },
                                        )
                                    } else {
                                        item.prepare(checkNotNull(session.ticket), settings.quality)
                                    }
                                }
                            } finally {
                                opening.complete()
                                synchronized(this) { if (pendingOpen === opening) pendingOpen = null }
                            }
                        }
                        val options = mutableMapOf("config" to "no", "video" to "no", "ytdl" to "no",
                            "audio-display" to "no", "sub-auto" to "no", "idle" to "yes",
                            "load-scripts" to "no", "audio-file-auto" to "no")
                        var applied = synchronized(this) {
                            if (generation.get() != id) return@execute
                            session.settings
                        }
                        var held = paused.value
                        if (held) options["pause"] = "yes"
                        options["speed"] = applied.speedOption
                        if (applied.fadeSeconds > 0) options["volume"] = "0"
                        applied.filters.takeIf(String::isNotEmpty)?.let { options["af"] = it }
                        if (local == null) {
                            options["stream-lavf-o"] = "http_proxy="
                            options["load-unsafe-playlists"] = "no"
                        }
                        if (session.silentTest) options["ao"] = "null"
                        options.forEach { (name, value) -> check(api.mpv_set_option_string(player, name, value) >= 0) }
                        check(api.mpv_initialize(player) >= 0)
                        // A newer selection or Stop may arrive during native initialization.
                        synchronized(this) {
                            if (generation.get() != id) return@execute
                            check(api.mpv_command(player, arrayOf("loadfile", local?.absolutePath ?: checkNotNull(stream).url, "replace")) >= 0)
                        }
                        fun property(name: String): String? = api.mpv_get_property_string(player, name)?.let {
                            try { it.getString(0) }
                            finally { api.mpv_free(it) }
                        }
                        fun millis(name: String): Long? = property(name)?.toDoubleOrNull()
                            ?.takeIf(Double::isFinite)?.let { (it.coerceAtLeast(0.0) * 1000).toLong() }
                        val submitPlay = session.lastFm?.onTrackStarted()
                        var listen: LastFmListen? = null
                        var scrobbleTrack: LastFmTrack? = null
                        var reported = false
                        var nextRead = 0L
                        var durationMs = 0L
                        var lastVolume = if (applied.fadeSeconds > 0) 0 else 100
                        while (generation.get() == id) {
                            if (local == null) WindowsPlaybackVpn.requireCurrent(checkNotNull(session.ticket))
                            val wanted = synchronized(this) {
                                if (generation.get() != id) return@execute
                                session.settings
                            }
                            if (wanted != applied) {
                                val speedAccepted = wanted.speedOption == applied.speedOption ||
                                    api.mpv_set_property_string(player, "speed", wanted.speedOption) >= 0
                                val filtersAccepted = wanted.filters == applied.filters ||
                                    api.mpv_set_property_string(player, "af", wanted.filters) >= 0
                                applied = wanted
                                synchronized(this) {
                                    if (generation.get() == id) {
                                        status.value = if (speedAccepted && filtersAccepted) ""
                                            else "Could not apply the playback setting."
                                    }
                                }
                            }
                            if (held != paused.value) {
                                held = paused.value
                                api.mpv_set_property_string(player, "pause", if (held) "yes" else "no")
                            }
                            val seek = synchronized(this) {
                                if (generation.get() != id) null else pendingSeek.also { pendingSeek = null }
                            }
                            if (seek != null) {
                                api.mpv_command(player, arrayOf("seek", (seek * 100).toString(), "absolute-percent+exact"))
                                nextRead = 0
                            }
                            // Sample the native clock on the existing audio worker, never on the UI thread.
                            val now = System.nanoTime()
                            if (now >= nextRead || nextRead == 0L) {
                                nextRead = now + if (held) 1_000_000_000L else 350_000_000L
                                if (durationMs == 0L) durationMs = millis("duration") ?: 0L
                                val positionMs = millis("time-pos")
                                val volume = if (positionMs != null) musicFadeVolume(positionMs, durationMs, wanted.speed, wanted.fadeSeconds) else 100
                                if (volume != lastVolume) {
                                    api.mpv_set_property_string(player, "volume", volume.toString())
                                    lastVolume = volume
                                }
                                if (positionMs != null && !reported && generation.get() == id) {
                                    reported = true
                                    session.started(item)
                                    if (submitPlay != null) {
                                        val structured = item.remote?.song?.takeIf { item.source is MusicServer }
                                        val title = structured?.title ?: item.onlineSong?.title ?: property("metadata/by-key/title")
                                        val artist = structured?.artist ?: item.onlineSong?.artist ?: property("metadata/by-key/artist")
                                        val album = structured?.album ?: item.onlineSong?.albumName.orEmpty().ifBlank { property("metadata/by-key/album").orEmpty() }
                                        if (!title.isNullOrBlank() && !artist.isNullOrBlank()) {
                                            scrobbleTrack = LastFmTrack(title, artist, album)
                                            listen = LastFmListen(System.currentTimeMillis() / 1000)
                                        }
                                    }
                                }
                                if (durationMs >= 1000L && positionMs != null && generation.get() == id) {
                                    val metadata = scrobbleTrack
                                    if (metadata != null && submitPlay != null) {
                                        val eligible = !held && seek == null && property("seeking") != "yes"
                                        listen?.sample(metadata, positionMs, durationMs, now / 1_000_000, eligible)?.let(submitPlay)
                                    }
                                    synchronized(this) {
                                        if (generation.get() == id) {
                                            exactPositionMs.value = positionMs
                                            progress.value = TrackProgress(item, (positionMs / 1000).toInt(), (durationMs / 1000).toInt())
                                        }
                                    }
                                }
                            }
                            val event = api.mpv_wait_event(player, 0.1) ?: continue
                            when (event.getInt(0)) {
                                LibMpv.EVENT_SHUTDOWN -> error("Player shutdown")
                                LibMpv.EVENT_END_FILE -> {
                                    val reason = event.getPointer(16)?.getInt(0)
                                    if (reason == LibMpv.END_FILE_REASON_ERROR && item.onlineSong != null && local == null) {
                                        // mpv_event_end_file: the error code follows the reason.
                                        throw OnlineAudioUnavailable("player error ${event.getPointer(16)?.getInt(4)}; ${diagnosis()}")
                                    }
                                    // An online song that ends before any sound is a failure, not a finished song.
                                    if (reason == 0 && !reported && item.onlineSong != null && local == null) {
                                        throw OnlineAudioUnavailable("nothing played; ${diagnosis()}")
                                    }
                                    check(reason != LibMpv.END_FILE_REASON_ERROR)
                                    // libmpv emits end-file on cancellation too. Only natural EOF advances the queue.
                                    endedNaturally = reason == 0
                                    break
                                }
                            }
                        }
                    } finally {
                        try { stream?.close() } finally { api.mpv_terminate_destroy(player) }
                    }
                    synchronized(this) {
                        if (generation.get() != id) return@execute
                        val active = playbackQueue.value
                        val available = if (deletingCopies.isEmpty()) active
                            else active?.filterEntries { it.file !in deletingCopies }
                        next = if (endedNaturally) {
                            available?.afterEnd(item, session.settings.autoplay, playbackRepeat.value)
                        } else null
                        next?.let {
                            progress.value = null
                            exactPositionMs.value = 0L
                            pendingSeek = null
                            current.value = it
                        }
                    }
                }
            }
            synchronized(this) {
                if (id == generation.get()) {
                    setSleep(0)
                    result.exceptionOrNull()?.let { failure ->
                        status.value = if (failure is OnlineAudioUnavailable) "YouTube would not play this track (${failure.message})."
                            else "Could not play this track. Check the file, server or connection."
                    }
                    playbackQueue.value = null
                    audioSession = null
                    playbackRepeat.value = MusicRepeatMode.Off
                    val completed = session.completed
                    if (result.isSuccess && completed != null) java.awt.EventQueue.invokeLater {
                        if (generation.get() == id) {
                            completed()
                            synchronized(this) { if (generation.get() == id) current.value = null }
                        }
                    } else current.value = null
                    progress.value = null
                    exactPositionMs.value = 0L
                    pendingSeek = null
                }
            }
        }
    }
}
