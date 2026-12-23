package com.nuvio.app.features.livetv.sports

import com.nuvio.app.features.addons.desktopHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException
import java.text.Normalizer
import java.util.Locale

internal actual object SportsPlatform {
    // The shared Sports code tells failures apart by these words ("HTTP 404"), as on Android,
    // so the app's general "Request failed with HTTP ..." wording must not be used here.
    actual suspend fun get(url: String, headers: Map<String, String>): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .apply { headers.forEach { (name, value) -> header(name, value) } }.build()
        desktopHttpClient.newCall(request).execute().use { reply ->
            if (!reply.isSuccessful) throw IOException("HTTP ${reply.code}")
            reply.body?.string()?.takeIf { it.isNotBlank() } ?: throw IOException("empty answer")
        }
    }
    actual fun countryCode(): String = Locale.getDefault().country
    actual fun languageCode(): String = Locale.getDefault().language.ifBlank { "en" }
    actual fun pause(ms: Long) { if (ms > 0) Thread.sleep(ms) }
    actual fun composeUnicode(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)
    actual fun foldAccents(text: String): String = SportsAccents.fold(text)
}
