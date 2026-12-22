package com.nuvio.app.features.livetv.sports.probe

import com.nuvio.app.features.livetv.model.LiveChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

internal data class SportsProbePage(val eventId: String, val profileId: Int, val automatic: Boolean = true)

/** Main-dispatcher queue. A cancelled check must close before this worker starts another. */
internal class SportsProbeQueue(
    scope: CoroutineScope,
    private val history: SportsProbeHistory,
    private val now: () -> Long,
    private val allowed: (SportsProbePage, LiveChannel) -> Boolean,
    private val blocked: () -> Boolean,
    private val previewKey: () -> String?,
    /** A manual Recheck of a source whose last check timed out: given longer than a normal check. */
    private val recheckTimedOut: (suspend (SportsProbePage, LiveChannel) -> SportsProbeResult)? = null,
    private val check: suspend (SportsProbePage, LiveChannel) -> SportsProbeResult,
) {
    private data class Candidate(val channel: LiveChannel, val key: String)
    private class Autoplay(val keys: List<String>) {
        val checked = mutableSetOf<String>()
    }

    private val pending = Channel<Unit>(Channel.CONFLATED)
    private val status = MutableStateFlow<Map<String, SportsProbeResult>>(emptyMap())
    val results = status.asStateFlow()
    private val manualCheckEnabled = MutableStateFlow(false)
    val canRecheck = manualCheckEnabled.asStateFlow()
    private var page: SportsProbePage? = null
    private var candidates = emptyMap<String, Candidate>()
    private var priority = emptyList<String>()
    private var autoplay: Autoplay? = null
    private var stopped = false
    private var generation = 0
    private val local = mutableMapOf<String, SportsProbeResult>()
    private val rechecks = mutableSetOf<String>()
    /** Rechecks whose previous result was a time-out (the longer check). */
    private val longerRechecks = mutableSetOf<String>()
    private var active: Deferred<SportsProbeResult>? = null
    private var activeCandidate: Candidate? = null

    init {
        scope.launch {
            for (signal in pending) {
                while (true) {
                    showResults()
                    val current = page ?: break
                    val order = autoplay?.keys?.asSequence() ?: (priority.asSequence() + candidates.keys.asSequence()).distinct()
                    val candidate = order
                        .firstNotNullOfOrNull { key -> candidates[key]?.takeIf { status.value[key]?.status == SportsProbeStatus.QUEUED } }
                        ?: break
                    val revision = generation
                    val watchRetry = autoplay?.let { candidate.channel.key in it.keys && candidate.key !in it.checked } == true
                    val longer = candidate.key in rechecks && candidate.key in longerRechecks ||
                        watchRetry && currentResult(candidate.key, now())?.let {
                            it.status == SportsProbeStatus.UNVERIFIED && it.detail == SPORTS_PROBE_TIMED_OUT
                        } == true
                    activeCandidate = candidate
                    showResults()
                    val result = try {
                        supervisorScope {
                            val child = async(start = CoroutineStart.LAZY) {
                                val slow = recheckTimedOut
                                if (longer && slow != null) slow(current, candidate.channel) else check(current, candidate.channel)
                            }
                            active = child
                            try {
                                child.await()
                            } finally {
                                child.cancelAndJoin()
                                active = null
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        SportsProbeResult(SportsProbeStatus.DEFERRED)
                    } catch (_: Exception) {
                        SportsProbeResult(SportsProbeStatus.UNVERIFIED)
                    } finally {
                        activeCandidate = null
                    }
                    if (current == page && revision == generation && !stopped && !blocked() &&
                        previewKey() != candidate.channel.key && candidates[candidate.channel.key] == candidate &&
                        allowed(current, candidate.channel)) {
                        // A transport hold is local to this page and may be retried after a route change.
                        rechecks.remove(candidate.key)
                        longerRechecks.remove(candidate.key)
                        autoplay?.takeIf { candidate.channel.key in it.keys }?.checked?.add(candidate.key)
                        local[candidate.key] = history.remember(candidate.key, result, now())
                    }
                }
            }
        }
    }

    fun open(next: SportsProbePage, channels: List<LiveChannel>) {
        updateCandidates(next, channels)
        refresh()
    }

    /** Retry this game's failed, unverified and unchecked sources without discarding evidence. */
    fun recheck(current: SportsProbePage): Boolean {
        if (page != current || stopped || rechecks.isNotEmpty() || autoplay != null) return false
        val preview = previewKey()
        for ((key, candidate) in candidates) {
            val previous = status.value[key]
            if (key != preview && canRetry(previous) && allowed(current, candidate.channel)) {
                rechecks.add(candidate.key)
                if (previous?.status == SportsProbeStatus.UNVERIFIED && previous.detail == SPORTS_PROBE_TIMED_OUT) {
                    longerRechecks.add(candidate.key)
                }
            }
        }
        if (rechecks.isEmpty()) return false
        refresh()
        return true
    }

    /** A Watch request stays active through a temporary loss of authorization while the source index is rebuilt. */
    fun beginAutoplay(current: SportsProbePage, keys: List<String>): Any? {
        if (page != current || stopped) return null
        val request = Autoplay(keys.distinct().filter { it in candidates })
        if (request.keys.isEmpty()) return null
        autoplay = request
        refresh()
        return request
    }

    fun endAutoplay(request: Any) {
        if (autoplay !== request) return
        autoplay = null
        refresh()
    }

    private fun updateCandidates(next: SportsProbePage, channels: List<LiveChannel>) {
        if (next != page) {
            reset()
            page = next
        }
        val old = candidates
        candidates = channels.distinctBy { it.key }.associate { channel ->
            channel.key to (old[channel.key]?.takeIf { it.channel == channel }
                ?: Candidate(channel, SportsProbeHistory.key(next.profileId, channel)))
        }
        val keys = candidates.values.mapTo(HashSet()) { it.key }
        local.keys.retainAll(keys)
        rechecks.retainAll(keys)
        longerRechecks.retainAll(keys)
    }

    fun close(eventId: String) {
        if (page?.eventId != eventId) return
        reset()
        page = null
        status.value = emptyMap()
        manualCheckEnabled.value = false
    }

    fun prioritize(eventId: String, keys: List<String>) {
        if (page?.eventId != eventId) return
        priority = keys.distinct().filter { it in candidates }
        pending.trySend(Unit)
    }

    fun refresh() {
        val current = page
        val running = activeCandidate
        if (running != null && (current == null || stopped || blocked() || previewKey() == running.channel.key ||
                candidates[running.channel.key] != running || !allowed(current, running.channel) ||
                autoplay?.let { running.channel.key !in it.keys } == true ||
                (!current.automatic && autoplay == null && running.key !in rechecks))) {
            cancelActive()
        }
        showResults()
        pending.trySend(Unit)
    }

    fun transportChanged() {
        local.clear()
        rechecks.clear()
        longerRechecks.clear()
        autoplay?.checked?.clear()
        // Prior measurements still describe the same feed; its availability needs the new route.
        history.clear()
        cancelActive()
        refresh()
    }

    suspend fun stopAndJoin(eventId: String) {
        if (page?.eventId != eventId) return
        stopped = true
        pauseAndJoin()
    }

    /**
     * The caller installs its playback guard before giving the current request time to close.
     * The check drops its connection as soon as it's cancelled; its own clean-up can take longer
     * on a slow phone, so playback waits at most [HANDOFF_WAIT_MS].
     */
    suspend fun pauseAndJoin() {
        val running = active
        refresh()
        if (running != null) kotlinx.coroutines.withTimeoutOrNull(HANDOFF_WAIT_MS) { running.join() }
    }

    companion object {
        /** How long a picked channel waits for a cancelled check before it starts anyway. */
        const val HANDOFF_WAIT_MS = 1_000L
    }

    fun resume(eventId: String) {
        if (page?.eventId != eventId) return
        stopped = false
        refresh()
    }

    fun rememberPlayback(profileId: Int, channel: LiveChannel, result: SportsProbeResult) {
        val key = SportsProbeHistory.key(profileId, channel)
        val evidence = history.remember(key, result, now())
        if (page?.profileId == profileId && candidates[channel.key]?.key == key) {
            local[key] = evidence
            refresh()
        }
    }

    private fun showResults() {
        val current = page ?: return
        val hold = stopped || blocked()
        val preview = previewKey()
        val time = now()
        val explicit = autoplay
        var eligible = false
        status.value = buildMap {
            for ((channelKey, candidate) in candidates) {
                if (!allowed(current, candidate.channel)) {
                    rechecks.remove(candidate.key)
                    longerRechecks.remove(candidate.key)
                    continue
                }
                val retrying = candidate.key in rechecks
                val remembered = currentResult(candidate.key, time)
                val watch = explicit?.takeIf { channelKey in it.keys }
                // The source can become eligible after Watch was tapped. Retry earlier failures
                // once when that happens, while keeping failures from this Watch request final.
                val retryForWatch = watch != null && candidate.key !in watch.checked && canRetry(remembered)
                val previous = remembered.takeUnless { retrying || retryForWatch }
                // With automatic checks off, a page shows remembered evidence and only starts
                // work for eligible streams included in a user-requested retry.
                if (previous == null && (!current.automatic || explicit != null) && !retrying && watch == null) {
                    if (preview != channelKey) eligible = true
                    continue
                }
                val result = previous ?: when {
                    hold || preview == channelKey -> SportsProbeResult(SportsProbeStatus.DEFERRED)
                    activeCandidate == candidate && active?.isCancelled != true -> SportsProbeResult(SportsProbeStatus.CHECKING)
                    else -> SportsProbeResult(SportsProbeStatus.QUEUED)
                }
                if (preview != channelKey && canRetry(result)) eligible = true
                put(channelKey, result)
            }
        }
        manualCheckEnabled.value = !stopped && explicit == null && rechecks.isEmpty() && eligible
    }

    private fun canRetry(result: SportsProbeResult?): Boolean = when (result?.status) {
        SportsProbeStatus.WORKING, SportsProbeStatus.PROTECTED, SportsProbeStatus.CHECKING -> false
        else -> true
    }

    private fun currentResult(key: String, time: Long): SportsProbeResult? =
        local[key]?.takeIf {
            it.checkedAtMs == 0L || time - it.checkedAtMs in 0 until SportsProbeHistory.RETENTION_MS
        } ?: history.find(key, time)

    private fun cancelActive() {
        generation++
        active?.cancel()
    }

    private fun reset() {
        cancelActive()
        candidates = emptyMap()
        priority = emptyList()
        autoplay = null
        local.clear()
        rechecks.clear()
        longerRechecks.clear()
        stopped = false
    }
}
