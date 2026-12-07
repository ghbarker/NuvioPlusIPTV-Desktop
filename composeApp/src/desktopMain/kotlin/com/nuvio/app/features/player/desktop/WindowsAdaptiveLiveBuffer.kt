package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.player.AdaptiveLiveBufferPolicy
import com.nuvio.app.features.player.AdaptiveLiveBufferSession
import com.nuvio.app.features.player.AdaptiveLiveRate
import kotlin.math.roundToLong

/** Adaptive speed is private to one native player and yields to a manual speed choice. */
internal class WindowsAdaptiveLiveBuffer {
    private val session = AdaptiveLiveBufferSession()
    private var lastSampleMs: Long? = null
    private var addedDelayMs = 0.0
    private var enabled = true

    fun userSpeed(speed: Float): Float = if (session.owns(AdaptiveLiveRate(speed))) 1f else speed

    fun userSelectedSpeed() {
        session.userSelectedRate()
        addedDelayMs = 0.0
    }

    fun suspend(speed: Float, apply: (Float) -> Boolean) {
        lastSampleMs = null
        applyRate(session.suspend(AdaptiveLiveRate(speed)), apply)
    }

    fun disable(speed: Float, apply: (Float) -> Boolean) {
        enabled = false
        suspend(speed, apply)
    }

    fun sample(
        speed: Float,
        nowMs: Long,
        isPlaying: Boolean,
        canCorrectPitch: () -> Boolean,
        readBufferedMs: () -> Long?,
        apply: (Float) -> Boolean,
    ) {
        if (!enabled || !isPlaying) {
            suspend(speed, apply)
            return
        }
        val previous = lastSampleMs
        if (previous != null && nowMs - previous in 0 until 1_000) return
        if (!canCorrectPitch()) {
            suspend(speed, apply)
            return
        }
        val bufferedMs = readBufferedMs()
        if (bufferedMs == null) {
            suspend(speed, apply)
            return
        }
        lastSampleMs = nowMs
        val current = AdaptiveLiveRate(speed)
        if (bufferedMs >= AdaptiveLiveBufferPolicy.TARGET_BUFFER_MS) {
            addedDelayMs = 0.0
        } else if (previous != null && session.owns(current)) {
            addedDelayMs += (nowMs - previous).coerceIn(0L, 2_000L) * (1.0 - speed)
            if (addedDelayMs >= AdaptiveLiveBufferPolicy.TARGET_BUFFER_MS) session.byteCap(bufferedMs.coerceAtLeast(1))
        }
        applyRate(session.sample(current, true, bufferedMs, nowMs), apply)
    }

    private fun applyRate(rate: AdaptiveLiveRate?, apply: (Float) -> Boolean) {
        if (rate != null && apply(rate.speed)) session.onApplied(rate)
    }
}

internal fun windowsAdaptiveBufferedMs(cacheEndSeconds: String, positionMs: Long): Long? {
    val cacheEnd = cacheEndSeconds.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
    val buffered = cacheEnd * 1_000 - positionMs
    // A cache from an old timestamp discontinuity isn't a reliable target.
    return buffered.takeIf { it in -500.0..120_000.0 }?.coerceAtLeast(0.0)?.roundToLong()
}
