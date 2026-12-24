package com.nuvio.app.features.livetv.data

import com.nuvio.app.features.livetv.model.EpgProgram
import kotlin.test.Test
import kotlin.test.assertEquals

/** Shows a guide file writes in a less usual way are still kept, with the right times and numbers. */
class XmltvParserShowsTest {
    private val hour = 3_600_000L

    private fun parse(document: String): XmltvResult =
        XmltvParser.parse(document, 0L, Long.MAX_VALUE) { null }

    private fun show(channel: String, startHour: Int, title: String, stopHour: Int? = null, inside: String = "") =
        """<programme channel="$channel" start="20261212${startHour}0000 +0000"""" +
            stopHour?.let { """ stop="20261212${it}0000 +0000"""" }.orEmpty() +
            "><title>$title</title>$inside</programme>"

    @Test
    fun anOnscreenIdDoesNotEraseTheEpisodeNumber() {
        fun episodeOf(onscreen: String) = parse(
            "<tv>" + show("a", 10, "Show", 11, """<episode-num system="xmltv_ns">1.4.</episode-num>""" +
                """<episode-num system="onscreen">$onscreen</episode-num>""") + "</tv>"
        ).programs.getValue("a").single().episode

        assertEquals("S2 E5", episodeOf("EP012345678"))
        // A usable on-screen label still wins.
        assertEquals("2x05", episodeOf("2x05"))
    }

    @Test
    fun anOffsetWrittenWithAColonKeepsItsMinutes() {
        for (offset in listOf("+0530", "-0330", "+0545", "+0000", "-1100")) {
            val colon = offset.take(3) + ":" + offset.drop(3)
            assertEquals(XmltvParser.parseTime("20261212120000 $offset"), XmltvParser.parseTime("20261212120000 $colon"), colon)
        }
    }

    @Test
    fun aShowWithoutAnEndRunsUntilTheChannelsNextOne() {
        val first = XmltvParser.parseTime("20261212100000 +0000")!!
        // Listed a channel at a time, and in time order with the channels mixed.
        for (document in listOf(
            show("a", 10, "One") + show("a", 12, "Two") + show("a", 13, "Three", 15) + show("a", 20, "Last") + show("b", 11, "Other"),
            show("a", 10, "One") + show("b", 11, "Other") + show("a", 12, "Two") + show("a", 13, "Three", 15) + show("a", 20, "Last"),
        )) {
            val shows = parse("<tv>$document</tv>").programs
            assertEquals(listOf("One", "Two", "Three", "Last"), shows["a"].orEmpty().map { it.title })
            assertEquals(listOf(2 * hour, 3 * hour, 5 * hour, 11 * hour), shows.getValue("a").map { it.stopMs - first })
            assertEquals(listOf(2 * hour), shows["b"].orEmpty().map { it.stopMs - first })
            val streamed = HashMap<String, MutableList<EpgProgram>>()
            XmltvParser.parse("<tv>$document</tv>", 0L, Long.MAX_VALUE,
                onPrograms = { id, list -> streamed.getOrPut(id) { ArrayList() } += list }) { null }
            assertEquals(shows, streamed.mapValues { (_, list) -> list.sortedBy { it.startMs } })
        }
    }

    @Test
    fun aShowWithoutAnEndIsNotStretchedOverALongGap() {
        val shows = parse("<tv>" + show("a", 10, "One") + show("a", 23, "Next", 24 - 1) + "</tv>").programs
        assertEquals(6 * hour, shows.getValue("a").first().let { it.stopMs - it.startMs })
    }

    @Test
    fun aChannelListedAfterTheFirstShowCanStillBeKept() {
        fun channel(id: String) = """<channel id="$id"><display-name>$id</display-name></channel>"""
        val document = "<tv>" + channel("a") + show("a", 10, "One", 11) +
            channel("b") + show("b", 10, "Two", 11) + channel("c") + show("c", 10, "Three", 11) + "</tv>"
        val asked = ArrayList<String>()
        val result = XmltvParser.parse(document, 0L, Long.MAX_VALUE,
            selectLater = { asked += it.id; it.id == "b" }) { it.keys.toSet() }
        assertEquals(setOf("a", "b"), result.programs.keys)
        assertEquals(listOf("b", "c"), asked)
    }
}
