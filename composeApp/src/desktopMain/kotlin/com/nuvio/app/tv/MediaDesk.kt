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
import java.io.File
import com.nuvio.app.features.vpn.WindowsPlaybackVpn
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
    Flat("Flat", null), Bass("Bass boost", "bass=g=4:f=110"),
    Vocal("Vocals", "equalizer=f=1800:t=q:w=1:g=4"), Bright("Treble boost", "treble=g=4:f=4500");

    fun filters(skipSilence: Boolean): String? {
        val chain = listOfNotNull(
            if (skipSilence) "silenceremove=stop_periods=-1:stop_duration=1:stop_threshold=-55dB" else null,
            band?.let { "volume=-4dB,$it" },
        )
        return if (chain.isEmpty()) null else "lavfi=[${chain.joinToString(",")}]"
    }
}

internal object MediaDesk {
    private fun worker(name: String) = Executors.newSingleThreadExecutor { job ->
        Thread(job, name).apply { isDaemon = true }
    }
    private val rooms = worker("media-room")
    private val tracks = worker("local-audio")
    private val generation = AtomicLong()
    val status = MutableStateFlow("")
    private val playbackQueue = MutableStateFlow<MusicPlaybackQueue?>(null)
    val queue = playbackQueue.asStateFlow()
    private val deletingCopies = mutableSetOf<File>()
    val current = MutableStateFlow<MusicEntry?>(null)
    private var pendingOpen: Job? = null
    val paused = MutableStateFlow(false)
    data class TrackProgress(val item: MusicEntry, val position: Int, val duration: Int) {
        val file get() = item.file
    }
    val progress = MutableStateFlow<TrackProgress?>(null)
    private var pendingSeek: Float? = null

    @Synchronized fun seek(file: File, fraction: Float) {
        current.value?.takeIf { it.file == file }?.let { seek(it, fraction) }
    }
    @Synchronized fun seek(track: MusicEntry, fraction: Float) {
        if (current.value === track && progress.value?.item === track && fraction.isFinite()) {
            pendingSeek = fraction.coerceIn(0f, 1f)
        }
    }
    class Room(val profile: String, val music: Boolean, val background: Boolean) {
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
        current.value = null
        progress.value = null
        pendingSeek = null
        paused.value = false
        status.value = ""
    }

    @Synchronized fun browse(profile: String, music: Boolean, background: Boolean) {
        if (room.value?.let { it.profile == profile && it.music == music && it.background == (music && background) } == true) return
        stop()
        room.value = Room(profile, music, music && background)
    }

    @Synchronized fun attach(section: Room, parent: Long) {
        if (room.value !== section) return
        if (parent == 0L) {
            stop()
            status.value = "Could not attach this section to Nuvio."
            return
        }
        val directory = DesktopStorage.rootDir.resolve("media").resolve(section.profile)
            .resolve(if (section.music) "music" else "videos")
        val id = generation.incrementAndGet()
        if (section.epoch != 0L) NativePlayerBridge.closeMediaRoom()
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
                NativePlayerBridge.runMediaWithHistory(epoch, parent, directory.toString(), section.music, section.background) {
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
                playbackQueue.value = active.copy(entries = active.entries.filterNot { it.file in removed })
            }
        }
        deletingCopies.removeAll(reserved)
    }

    @Synchronized fun play(files: List<File>, start: Int, autoplay: Boolean = true, speed: Float = 1f,
                           skipSilence: Boolean = false, silentTest: Boolean = false, tone: MusicTone = MusicTone.Flat,
                           profile: String? = null, started: (File) -> Unit = {}) {
        playEntries(files.map(::MusicEntry), start, autoplay, speed, skipSilence, silentTest, tone,
            profile = profile, savedLocal = true) { item -> item.file?.let(started) }
    }

    @Synchronized fun playEntries(
        entries: List<MusicEntry>, start: Int, autoplay: Boolean = true, speed: Float = 1f,
        skipSilence: Boolean = false, silentTest: Boolean = false, tone: MusicTone = MusicTone.Flat,
        profile: String? = null, savedLocal: Boolean = false,
        completed: (() -> Unit)? = null, started: (MusicEntry) -> Unit = {}
    ) {
        if (entries.getOrNull(start)?.file in deletingCopies) return
        stop()
        if (start !in entries.indices) return
        val id = generation.get()
        val first = entries[start]
        val ticket = if (entries.any { it.source != null }) WindowsPlaybackVpn.current() else null
        playbackQueue.value = MusicPlaybackQueue(profile, savedLocal, entries)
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
                    var stream: com.nuvio.app.features.vpn.WindowsPreparedMedia? = null
                    try {
                        if (local == null) {
                            val opening = Job()
                            synchronized(this) {
                                if (generation.get() != id) return@execute
                                pendingOpen = opening
                            }
                            try {
                                runBlocking(opening) { stream = item.prepare(checkNotNull(ticket)) }
                            } finally {
                                opening.complete()
                                synchronized(this) { if (pendingOpen === opening) pendingOpen = null }
                            }
                        }
                        val options = mutableMapOf("config" to "no", "video" to "no", "ytdl" to "no",
                            "audio-display" to "no", "sub-auto" to "no", "idle" to "yes",
                            "load-scripts" to "no", "audio-file-auto" to "no")
                        options["speed"] = speed.coerceIn(0.5f, 2f).toString()
                        tone.filters(skipSilence)?.let { options["af"] = it }
                        if (local == null) {
                            options["stream-lavf-o"] = "http_proxy="
                            options["load-unsafe-playlists"] = "no"
                        }
                        if (silentTest) options["ao"] = "null"
                        options.forEach { (name, value) -> check(api.mpv_set_option_string(player, name, value) >= 0) }
                        check(api.mpv_initialize(player) >= 0)
                        // A newer selection or Stop may arrive during native initialization.
                        synchronized(this) {
                            if (generation.get() != id) return@execute
                            check(api.mpv_command(player, arrayOf("loadfile", local?.absolutePath ?: checkNotNull(stream).url, "replace")) >= 0)
                        }
                        fun seconds(name: String): Int? = api.mpv_get_property_string(player, name)?.let {
                            try { it.getString(0).toDoubleOrNull()?.takeIf(Double::isFinite)?.toInt()?.coerceAtLeast(0) }
                            finally { api.mpv_free(it) }
                        }
                        var reported = false
                        var nextRead = 0L
                        var duration = 0
                        var held = false
                        while (generation.get() == id) {
                            if (local == null) WindowsPlaybackVpn.requireCurrent(checkNotNull(ticket))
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
                                if (duration == 0) duration = seconds("duration") ?: 0
                                val position = seconds("time-pos")
                                if (position != null && !reported && generation.get() == id) {
                                    reported = true
                                    started(item)
                                }
                                if (duration > 0 && position != null) synchronized(this) {
                                    if (generation.get() == id) progress.value = TrackProgress(item, position, duration)
                                }
                            }
                            val event = api.mpv_wait_event(player, 0.1) ?: continue
                            when (event.getInt(0)) {
                                LibMpv.EVENT_SHUTDOWN -> error("Player shutdown")
                                LibMpv.EVENT_END_FILE -> {
                                    check(event.getPointer(16)?.getInt(0) != LibMpv.END_FILE_REASON_ERROR)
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
                        val available = if (deletingCopies.isEmpty()) active else active?.copy(
                            entries = active.entries.filterNot { it.file in deletingCopies }
                        )
                        next = if (autoplay) available?.adjacent(item, 1) else null
                        next?.let {
                            progress.value = null
                            pendingSeek = null
                            current.value = it
                        }
                    }
                }
            }
            synchronized(this) {
                if (id == generation.get()) {
                    setSleep(0)
                    if (result.isFailure) status.value = "Could not play this track. Check the file, server or connection."
                    playbackQueue.value = null
                    if (result.isSuccess && completed != null) java.awt.EventQueue.invokeLater {
                        if (generation.get() == id) {
                            completed()
                            synchronized(this) { if (generation.get() == id) current.value = null }
                        }
                    } else current.value = null
                    progress.value = null
                    pendingSeek = null
                }
            }
        }
    }
}
