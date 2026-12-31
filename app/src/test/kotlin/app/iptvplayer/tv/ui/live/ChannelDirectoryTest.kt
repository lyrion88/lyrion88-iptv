package app.iptvplayer.tv.ui.live

import app.iptvplayer.core.Category
import app.iptvplayer.core.Channel
import app.iptvplayer.core.search
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ChannelDirectoryTest {
    private val channels = listOf(
        Channel("1", 1, "DE | Das Erste HD", "de"),
        Channel("2", 2, "Österreich 1", "at"),
        Channel("3", 3, "ohne Kategorie", ""),
    )
    private val directory = ChannelDirectory(listOf(Category("de", "Deutschland"), Category("at", "Austria")), channels)

    @Test
    fun `Suche liefert dasselbe wie die Suche im Kern`() {
        for (query in listOf("", "  ", "erste", "hd das", "osterreich", "ÖSTER 1", "xyz")) {
            assertEquals(query, channels.search(query) { it.name }, directory.search(query))
        }
    }

    @Test
    fun `leere Suche kopiert die Liste nicht`() = assertSame(channels, directory.search(" "))

    @Test
    fun `unbekannte Kategorie ist leer`() {
        assertEquals(listOf("1"), directory.inCategory("de").map { it.id })
        assertEquals(emptyList<Channel>(), directory.inCategory("weg"))
    }
}
