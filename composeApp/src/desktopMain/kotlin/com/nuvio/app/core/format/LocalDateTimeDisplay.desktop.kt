package com.nuvio.app.core.format

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

actual fun formatLocalDateTime(epochMs: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(epochMs))

actual fun formatLocalTime(epochMs: Long): String =
    DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(epochMs))

actual fun formatLocalTime12h(epochMs: Long): String =
    DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.getDefault())
        .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(epochMs))

actual fun formatOrdinal(n: Int): String = when (java.util.Locale.getDefault().language) {
    "fr" -> if (n == 1) "1er" else "${n}ᵉ"
    "de", "da", "fi", "pl", "cs", "tr", "nb" -> "$n."
    "es", "pt" -> "$n.º"
    "ja", "zh" -> "第$n"
    else -> englishOrdinal(n)
}
