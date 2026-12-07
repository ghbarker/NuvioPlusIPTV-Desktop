package com.nuvio.app.features.livetv.ui

import com.nuvio.app.features.livetv.data.LiveTvDns

internal actual fun guideProbeTransportEpoch(): String = LiveTvDns.current().name
