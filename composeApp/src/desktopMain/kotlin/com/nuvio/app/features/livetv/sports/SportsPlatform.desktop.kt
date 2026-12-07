package com.nuvio.app.features.livetv.sports

import com.nuvio.app.features.addons.httpGetTextWithHeaders
import java.text.Normalizer
import java.util.Locale

internal actual object SportsPlatform {
    actual suspend fun get(url: String, headers: Map<String, String>): String = httpGetTextWithHeaders(url, headers)
    actual fun countryCode(): String = Locale.getDefault().country
    actual fun languageCode(): String = Locale.getDefault().language.ifBlank { "en" }
    actual fun pause(ms: Long) { if (ms > 0) Thread.sleep(ms) }
    actual fun composeUnicode(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)
    actual fun foldAccents(text: String): String = SportsAccents.fold(text)
}
