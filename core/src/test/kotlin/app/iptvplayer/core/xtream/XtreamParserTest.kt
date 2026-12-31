package app.iptvplayer.core.xtream

import app.iptvplayer.core.Category
import app.iptvplayer.core.Channel
import app.iptvplayer.core.Movie
import app.iptvplayer.core.ProviderException
import app.iptvplayer.core.Series
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private fun stream(text: String): InputStream = text.trimIndent().byteInputStream()

private fun <T> collect(text: String, read: (InputStream, (T) -> Unit) -> ListResult): Pair<List<T>, ListResult> {
    val items = mutableListOf<T>()
    val result = read(stream(text)) { items += it }
    return items to result
}

class XtreamParserTest {
    @Test
    fun `Liste als Objekt mit Nummern wird gelesen`() {
        val names = mutableListOf<String>()
        val text = """{"0":{"stream_id":1,"name":"A"},"7":{"stream_id":"2","name":"B"},"9":null}"""
        val result = XtreamParser.channels(text.byteInputStream()) { names += it.name }
        assertEquals(listOf("A", "B"), names)
        assertEquals(ListResult(isArray = true, elements = 3, accepted = 2), result)
    }

    private val now = 1_800_000_000_000L
    private fun info(text: String) = XtreamParser.accountInfo(stream(text), now)

    @Test fun `Anmeldung mit Texten und Zahlen`() {
        val info = info(
            """{"user_info":{"auth":1,"status":"Active","exp_date":"1900000000","max_connections":"2",
                "allowed_output_formats":["M3U8","ts",null]},"server_info":[]}""",
        )
        assertTrue(info.active)
        assertEquals(1_900_000_000_000L, info.expiresAtMs)
        assertEquals(2, info.maxConnections)
        assertEquals(listOf("m3u8", "ts"), info.outputFormats)
    }

    @Test fun `Fehlende Angaben haben Vorgaben`() {
        val info = info("""{"user_info":{"auth":"1","status":"Trial","exp_date":null,"max_connections":""}}""")
        assertTrue(info.active)
        assertNull(info.expiresAtMs)
        assertNull(info.maxConnections)
        assertEquals(emptyList<String>(), info.outputFormats)
    }

    @Test fun `Abgelaufen und gesperrt ist nicht aktiv`() {
        listOf("Expired", "Banned", "Disabled").forEach {
            assertFalse(it, info("""{"user_info":{"auth":1,"status":"$it"}}""").active)
        }
        assertFalse(info("""{"user_info":{"auth":1,"status":"Active","exp_date":"1000"}}""").active)
    }

    @Test fun `Falsche Zugangsdaten und Unsinn`() {
        assertThrows(ProviderException.WrongCredentials::class.java) { info("""{"user_info":{"auth":0}}""") }
        listOf("<html><body>Error</body></html>", "", "[]", "{}", """{"user_info":[]}""", """{"user_info":{""")
            .forEach { text ->
                assertThrows(text, ProviderException.InvalidResponse::class.java) { info(text) }
            }
    }

    @Test fun `Fehlermeldungen zitieren die Antwort nicht`() {
        val error = assertThrows(ProviderException.InvalidResponse::class.java) {
            info("""{"user_info":{"password":"geheim" """)
        }
        assertNull(error.cause)
    }

    @Test fun `Kategorien`() {
        val (items, result) = collect<Category>(
            """[{"category_id":"5","category_name":"  Sport \t HD ","parent_id":0},
                {"category_id":6,"category_name":"Kino"},
                {"category_id":null,"category_name":"ohne"},
                "kaputt", null, {"category_id":"7"}]""",
            XtreamParser::categories,
        )
        assertEquals(listOf(Category("5", "Sport HD"), Category("6", "Kino")), items)
        assertEquals(ListResult(isArray = true, elements = 6, accepted = 2), result)
    }

    @Test fun `Kaputte Sender werden einzeln uebersprungen`() {
        val (items, _) = collect<Channel>(
            """﻿ [
              {"num":"3","name":" Das  Erste HD ","stream_id":"11","stream_icon":"","epg_channel_id":"",
               "category_id":null,"category_ids":[4,5]},
              {"name":{"x":1},"stream_id":12},
              {"name":"ohne Kennung"},
              [],
              {"num":null,"name":123,"stream_id":13,"stream_icon":"//cdn.example/a.png","epg_channel_id":"zdf.de",
               "category_id":9},
              {"name":"Pfad","stream_id":"../x"}
            ]""",
            XtreamParser::channels,
        )
        assertEquals(
            listOf(
                Channel("11", 3, "Das Erste HD", "4"),
                Channel("13", 2, "123", "9", "http://cdn.example/a.png", "zdf.de"),
            ),
            items,
        )
    }

    @Test fun `Filme mit unterschiedlichen Feldern`() {
        val (items, _) = collect<Movie>(
            """[
              {"stream_id":1,"name":"A","added":"1700000000","rating":"7,5","releaseDate":"2019-05-01",
               "container_extension":"MKV","category_id":"2","stream_icon":"http://x/a.jpg"},
              {"stream_id":"2","title":"B","rating":"","rating_5based":4,"year":2001,"container_extension":null},
              {"stream_id":3,"name":"C","rating":0,"release_date":"N/A","added":null,"stream_icon":"N/A",
               "container_extension":"../../x"}
            ]""",
            XtreamParser::movies,
        )
        assertEquals(Movie("1", "A", "2", "http://x/a.jpg", 2019, 7.5f, 1_700_000_000_000L, "mkv"), items[0])
        assertEquals(Movie("2", "B", "", null, 2001, 8f, 0, "mp4"), items[1])
        assertEquals(Movie("3", "C", "", null, null, null, 0, "mp4"), items[2])
    }

    @Test fun `Serien mit Hintergrund als Liste oder Text`() {
        val (items, _) = collect<Series>(
            """[
              {"series_id":1,"name":"A","backdrop_path":["","http://x/b.jpg"],"genre":"Drama","last_modified":"100",
               "plot":" Text ","cover":"http://x/c.jpg","releaseDate":"2020"},
              {"series_id":"2","name":"B","backdrop_path":"http://x/d.jpg","plot":null,"genre":["Krimi","Thriller"]}
            ]""",
            XtreamParser::series,
        )
        assertEquals(
            Series("1", "A", "", "http://x/c.jpg", "http://x/b.jpg", "Text", "Drama", 2020, null, 100_000),
            items[0],
        )
        assertEquals("http://x/d.jpg", items[1].backdropUrl)
        assertEquals("Krimi, Thriller", items[1].genre)
    }

    @Test fun `Statt einer Liste kommt etwas Leeres`() {
        listOf("{}", "false", "null", "", "  ").forEach {
            val (items, result) = collect<Movie>(it, XtreamParser::movies)
            assertEquals(it, emptyList<Movie>(), items)
            assertFalse(it, result.isArray)
        }
        assertEquals(ListResult(isArray = true), collect<Movie>("[]", XtreamParser::movies).second)
    }

    @Test fun `Statt einer Liste kommt ein Fehler`() {
        fun read(text: String) = XtreamParser.movies(stream(text)) {}
        listOf("<br />\n<b>Fatal error</b>", """{"error":"x"}""", "true", """[{"stream_id":1,"name":"A"},{""")
            .forEach { assertThrows(it, ProviderException.InvalidResponse::class.java) { read(it) } }
        assertThrows(ProviderException.WrongCredentials::class.java) { read("""{"user_info":{"auth":0}}""") }
        assertThrows(ProviderException.AccountInactive::class.java) {
            read("""{"user_info":{"auth":1,"status":"Expired"}}""")
        }
    }

    @Test fun `Fehler des Empfaengers bleiben erhalten`() {
        assertThrows(IllegalStateException::class.java) {
            XtreamParser.movies(stream("""[{"stream_id":1,"name":"A"}]""")) { error("voll") }
        }
    }
}
