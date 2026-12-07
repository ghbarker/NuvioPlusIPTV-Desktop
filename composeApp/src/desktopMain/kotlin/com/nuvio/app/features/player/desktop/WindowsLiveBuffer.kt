package com.nuvio.app.features.player.desktop

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToLong

internal data class WindowsLiveBufferPolicy(
    val enabled: Boolean,
    val rewindAlways: Boolean,
    val minutes: Int,
    val adaptiveEnabled: Boolean,
)

internal class WindowsLiveBuffer(private val policy: WindowsLiveBufferPolicy, initiallyPaused: Boolean) {
    private val maximumSeconds = policy.minutes.coerceIn(1, 30) * 60
    private val historyMiB = (policy.minutes.coerceIn(1, 30) * 8).coerceAtMost(104)
    private var hasPaused = initiallyPaused && policy.enabled
    private var discarded = false
    private var appliedLimits: CacheLimits = limits()
    private val canKeepHistory get() = policy.enabled && !discarded && (policy.rewindAlways || hasPaused)

    val initialLimits get() = appliedLimits

    fun update(paused: Boolean, apply: (CacheLimits) -> Unit) {
        if (paused && policy.enabled && !discarded) hasPaused = true
        val limits = limits()
        if (limits != appliedLimits) {
            apply(limits)
            appliedLimits = limits
        }
    }

    private fun limits(): CacheLimits {
        val forwardMiB = when {
            policy.enabled && !discarded -> historyMiB.coerceIn(24, 64)
            policy.adaptiveEnabled && !discarded -> 96
            else -> 24
        }
        val forwardSeconds = when {
            policy.enabled && !discarded -> maximumSeconds
            policy.adaptiveEnabled && !discarded -> 24
            else -> 2
        }
        return CacheLimits(forwardMiB, if (canKeepHistory) minOf(historyMiB, 128 - forwardMiB) else 0, forwardSeconds)
    }

    fun discard() {
        discarded = true
    }

    fun seekRange(positionMs: Long, readCache: () -> String): LongRange? {
        if (!canKeepHistory) return null
        return cachedLiveSeekRange(readCache(), positionMs, maximumSeconds * 1_000L)
    }

    data class CacheLimits(val forwardMiB: Int, val backMiB: Int, val forwardSeconds: Int)
}

internal fun cachedLiveSeekRange(cacheState: String, positionMs: Long, maximumHistoryMs: Long): LongRange? {
    val state = runCatching { Json.parseToJsonElement(cacheState) as? JsonObject }.getOrNull()
    val ranges = state?.get("seekable-ranges") as? JsonArray ?: return null
    for (element in ranges) {
        val range = element as? JsonObject ?: continue
        val start = (range["start"] as? JsonPrimitive)?.doubleOrNull?.milliseconds() ?: continue
        val end = (range["end"] as? JsonPrimitive)?.doubleOrNull?.milliseconds() ?: continue
        // A continuous stream may be paused before the first keyframe available for a seek.
        if (end <= start || positionMs < start - 2_000 || positionMs > end + 500) continue
        val first = maxOf(start, end - maximumHistoryMs)
        val last = end - 100 // Leave room for the next frame after an exact seek.
        if (last > first) return first..last
    }
    return null
}

private fun Double.milliseconds(): Long? =
    takeIf { it.isFinite() && it >= 0 && it <= Long.MAX_VALUE / 2_000.0 }
        ?.let { (it * 1_000).roundToLong() }
