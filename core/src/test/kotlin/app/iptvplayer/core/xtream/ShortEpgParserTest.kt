package app.iptvplayer.core.xtream

import app.iptvplayer.core.Programme
import app.iptvplayer.core.ProviderException
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ShortEpgParserTest {
    private fun parse(text: String) = parseShortEpg(text.byteInputStream(), "7")

    private fun b64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray())

    private fun entry(title: String, start: String, stop: String, extra: String = "") =
        """{"title":"$title","start_timestamp":$start,"stop_timestamp":$stop$extra}"""

    private fun listings(vararg entries: String) = """{"epg_listings":[${entries.joinToString(",")}]}"""

    @Test
    fun `liest Base64 mit Zeitstempeln als Text oder Zahl`() {
        val result = parse(
            listings(
                entry(b64("Frühstück"), "\"1700000000\"", "1700003600", ""","description":"${b64("Grüße & mehr")}""""),
                entry(b64("Danach"), "1700003600", "\"1700007200\""),
            ),
        )
        assertEquals(
            listOf(
                Programme("7", 1_700_000_000_000, 1_700_003_600_000, "Frühstück", "Grüße & mehr"),
                Programme("7", 1_700_003_600_000, 1_700_007_200_000, "Danach"),
            ),
            result,
        )
    }

    @Test
    fun `Klartext bleibt Klartext`() {
        val titles = listOf("Tagesschau", "News", "Sport am Abend", "Tatort: Köln", "Quiz", "ABCD1234", "Heute+")
        val result = parse(listings(*titles.mapIndexed { i, it -> entry(it, "${1000 + i}", "${1001 + i}") }.toTypedArray()))
        assertEquals(titles, result.map { it.title })
    }

    @Test
    fun `sortiert, kuerzt Ueberschneidungen und verwirft Unbrauchbares`() {
        val result = parse(
            listings(
                entry("B", "2000", "3000"),
                entry("A", "1000", "2500"),
                entry("", "3000", "4000"),
                entry("rueckwaerts", "5000", "4000"),
                """{"title":"ohne Zeit","start":"2026-12-30 10:00:00","end":"2026-12-30 11:00:00"}""",
                "17",
                entry("B doppelt", "2000", "3000"),
            ),
        )
        assertEquals(listOf("A", "B"), result.map { it.title })
        assertEquals(2_000_000, result[0].endMs)
    }

    @Test
    fun `leere Antworten sind leer`() {
        for (text in listOf("", "false", "null", "[]", """{"epg_listings":[]}""")) {
            assertEquals(text, emptyList<Programme>(), parse(text))
        }
    }

    @Test
    fun `Fehlerseiten und fremde Antworten werfen`() {
        for (text in listOf("<html></html>", "{}", """{"user_info":{"auth":0}}""", """{"epg_listings":""")) {
            assertThrows(text, ProviderException.InvalidResponse::class.java) { parse(text) }
        }
    }
}
