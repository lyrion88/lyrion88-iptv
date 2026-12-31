package app.iptvplayer.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchTest {
    private val names = listOf("Das Erste HD", "ZDF", "Küche & Straße", "ZDF Info HD")

    private fun find(query: String) = names.search(query) { it }

    @Test fun `leere Anfrage liefert alles`() = assertEquals(names, find("  "))

    @Test fun `alle Woerter muessen vorkommen, Reihenfolge egal`() =
        assertEquals(listOf("ZDF Info HD"), find("hd zdf"))

    @Test fun `Umlaute und scharfes s sind egal`() {
        assertEquals(listOf("Küche & Straße"), find("kuche strasse"))
        assertEquals(listOf("Küche & Straße"), find("KÜCHE"))
    }

    @Test fun `ausgeschriebene Umlaute passen in beide Richtungen`() {
        for (query in listOf("loewe", "löwe", "lowe")) {
            assertEquals(listOf("Löwen TV", "Loewen Kino"), listOf("Löwen TV", "Loewen Kino", "Luxe").search(query) { it })
        }
        assertEquals(listOf("Küche & Straße"), find("kueche"))
        assertEquals("feuer quer neue", searchKey("Feuer quer neue"))
    }

    @Test fun `kein Treffer`() = assertEquals(emptyList<String>(), find("arte"))
}
