package app.iptvplayer.core.xmltv

import app.iptvplayer.core.EpgChannel
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelSuggestionsTest {
    private fun channel(id: String, name: String, data: Boolean = false) = EpgChannel(id, listOf(name), data)

    private val suggestions = EpgSuggestions(
        "DE: Sport Eins HD 1",
        listOf(
            channel("kika.de", "KiKA"),
            channel("sporteins2.de", "Sport Eins 2"),
            channel("sporteins1.at", "Sport Eins 1"),
            channel("sporteins1.de", "Sport Eins 1"),
            channel("sport.de", "Sport Eins"),
        ),
    )

    @Test
    fun `aehnlichste zuerst, eigenes Land vor anderem`() {
        assertEquals(
            listOf("sporteins1.de", "sporteins1.at"),
            suggestions.search("").take(2).map { it.id },
        )
        assertEquals("kika.de", suggestions.search("").last().id)
    }

    @Test
    fun `Suche ueber Name und Kennung`() {
        assertEquals(listOf("kika.de"), suggestions.search("kik").map { it.id })
        assertEquals(listOf("sporteins1.at"), suggestions.search("eins .at").map { it.id })
        assertEquals(emptyList<String>(), suggestions.search("nichts").map { it.id })
    }
}
