package com.nuvio.app.features.livetv.stalker

import com.nuvio.app.features.player.desktop.DesktopMediaRelay
import java.io.Closeable

/** Stalker retains its provider-specific headers, route and TLS constraints. */
internal class DesktopStalkerRelay private constructor(private val relay: DesktopMediaRelay) : Closeable {
    val url: String get() = relay.url

    override fun close() = relay.close()

    companion object {
        fun open(origin: String, policy: StalkerMediaPolicy, streamType: String? = null): DesktopStalkerRelay {
            val relay = DesktopMediaRelay.open(origin, StalkerMediaHttp.calls(policy),
                { target -> policy.headersFor(target.toString()) }, streamType)
            return DesktopStalkerRelay(relay)
        }
    }
}
