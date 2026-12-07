package com.nuvio.app.core.format

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale

internal actual fun formatDateSkeleton(isoDate: String, localeTag: String, skeleton: String): String =
    runCatching {
        val locale = Locale.forLanguageTag(localeTag).takeUnless { it.language.isBlank() } ?: Locale.getDefault()
        val pattern = when {
            skeleton.contains("EEEE") -> "EEEE"
            skeleton.contains('E') && skeleton.contains('M') -> "EEE, MMM d"
            skeleton.contains('E') -> "EEE"
            skeleton.contains('y') -> "MMM d, uuuu"
            else -> "MMM d"
        }
        LocalDate.parse(isoDate).format(DateTimeFormatter.ofPattern(pattern, locale))
    }.getOrDefault(isoDate)

internal actual fun firstDayOfWeek(): Int = WeekFields.of(Locale.getDefault()).firstDayOfWeek.value
