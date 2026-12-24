package com.nuvio.app.features.livetv

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.livetv_network_tips
import org.jetbrains.compose.resources.getString

/** Compose resources show a backslash before a quotation mark as written, unlike Android's. */
class MessageQuotesDesktopTest {
    private val upstream = setOf("strings.xml", "strings_mdblist.xml", "strings_servers.xml")
    private val escapedQuote = Regex("""\\['"]""")

    @Test fun theMessagesLiveTvShowsHaveNoBackslashes() = runBlocking {
        assertFalse('\\' in getString(Res.string.livetv_network_tips, "x"), getString(Res.string.livetv_network_tips, "x"))
    }

    /** Every message in the app's own text files, and its own lines in upstream's. */
    @Test fun noOwnMessageEscapesAQuotationMark() {
        val files = File("src/commonMain/composeResources").walkTopDown().filter { it.extension == "xml" && it.parentFile.name.startsWith("values") }.toList()
        assertFalse(files.isEmpty(), "no text files found from ${File("").absolutePath}")
        val entry = Regex("""<(string|plurals|string-array)\b[^>]*?name="([^"]*)"[^>]*>(.*?)</\1>""", RegexOption.DOT_MATCHES_ALL)
        val bad = files.flatMap { file ->
            entry.findAll(file.readText()).filter { (file.name !in upstream || it.groupValues[2].startsWith("livetv_")) &&
                escapedQuote.containsMatchIn(it.groupValues[3]) }.map { "${file.parentFile.name}/${file.name}:${it.groupValues[2]}" }.toList()
        }
        assertEquals(emptyList(), bad.take(20), "${bad.size} messages")
    }
}
