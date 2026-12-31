package app.iptvplayer.core.xtream

import app.iptvplayer.core.Movie
import app.iptvplayer.core.ProviderException
import app.iptvplayer.core.Series
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class XtreamDetailsTest {
    private val known = Movie("7", "Liste", "3", null, null, 6f, 5, "mkv")

    private fun movie(text: String, known: Movie? = this.known) =
        XtreamDetails.movie(text.byteInputStream(), "7", known)

    private fun series(text: String, known: Series? = null) =
        XtreamDetails.series(text.byteInputStream(), "9", known)

    @Test fun `Filmdetails ergaenzen den Listeneintrag`() {
        val details = movie(
            """{"info":{"movie_image":"http://x/p.jpg","backdrop_path":["http://x/b.jpg"],"plot":"Handlung",
                "duration":"01:30:05","genre":"Drama","director":null,"actors":"A, B","releasedate":"1999-01-02",
                "rating":"9"},
                "movie_data":{"stream_id":7,"name":"Anders","container_extension":"avi"}}""",
        )!!
        assertEquals(known.copy(posterUrl = "http://x/p.jpg", year = 1999), details.movie)
        assertEquals("Handlung", details.description)
        assertEquals("http://x/b.jpg", details.backdropUrl)
        assertEquals(5_405_000L, details.durationMs)
        assertEquals("", details.director)
        assertEquals("A, B", details.cast)
    }

    @Test fun `Ohne Listeneintrag zaehlt movie_data`() {
        val details = movie(
            """{"info":[],"movie_data":{"name":"Titel","container_extension":"avi","category_id":"4",
                "added":"10"}}""",
            known = null,
        )!!
        assertEquals(Movie("7", "Titel", "4", null, null, null, 10_000, "avi"), details.movie)
        assertNull(details.durationMs)
        assertEquals(60_000L, movie("""{"info":{"duration_secs":"60","duration":"09:00:00"}}""")!!.durationMs)
    }

    @Test fun `Leere und kaputte Antworten`() {
        listOf("[]", "{}", "false", "", """{"info":[]}""").forEach { assertNull(it, movie(it)) }
        assertThrows(ProviderException.InvalidResponse::class.java) { movie("<html></html>") }
        assertThrows(ProviderException.InvalidResponse::class.java) { movie("""{"info":""") }
        assertThrows(ProviderException.WrongCredentials::class.java) { movie("""{"user_info":{"auth":0}}""") }
    }

    @Test fun `Folgen als Zuordnung`() {
        val details = series(
            """{"seasons":[{"season_number":"2","name":"Zweite"},{"season_number":3,"name":"Leer"}],
                "info":{"name":" Serie ","backdrop_path":"http://x/b.jpg","releaseDate":"2018-01-01"},
                "episodes":{
                  "2":[{"id":"21","episode_num":2,"title":"Zwei  b","container_extension":"mkv",
                        "info":{"duration_secs":100,"movie_image":"http://x/e.jpg","plot":"P"}},
                       {"id":"20","episode_num":"1","title":"","info":[]},
                       {"title":"ohne Kennung"}, "kaputt"],
                  "1":[{"id":11,"title":"Eins"}]
                }}""",
        )!!
        assertEquals("Serie", details.series.title)
        assertEquals(2018, details.series.year)
        assertEquals(listOf(1, 2), details.seasons.map { it.number })
        assertEquals(listOf("Staffel 1", "Zweite"), details.seasons.map { it.name })
        val second = details.seasons[1].episodes
        assertEquals(listOf("20", "21"), second.map { it.id })
        assertEquals("Folge 1", second[0].title)
        assertEquals("mp4", second[0].extension)
        assertEquals("Zwei b", second[1].title)
        assertEquals(100_000L, second[1].durationMs)
        assertEquals("http://x/e.jpg", second[1].imageUrl)
        assertEquals("9", second[1].seriesId)
    }

    @Test fun `Folgen als Liste von Listen`() {
        val details = series(
            """{"info":{"name":"S"},"episodes":[[{"id":1,"season":1}],[{"id":2},{"id":3,"season":"2"}]]}""",
        )!!
        assertEquals(listOf(1, 2), details.seasons.map { it.number })
        assertEquals(listOf("2", "3"), details.seasons[1].episodes.map { it.id })
        assertEquals(listOf(1, 2), details.seasons[1].episodes.map { it.number })
    }

    @Test fun `Serie ohne Folgen oder ohne Angaben`() {
        val known = Series("9", "Liste", "1", null, null, "kurz", "Drama", null, null, 4)
        val details = series("""{"info":{"plot":"lang"},"episodes":[]}""", known)!!
        assertEquals("Liste", details.series.title)
        assertEquals("lang", details.series.description)
        assertEquals("Drama", details.series.genre)
        assertEquals(0, details.seasons.size)
        assertNull(series("""{"info":[],"episodes":[],"seasons":[]}""", known))
    }

    @Test fun `Folgentitel ohne Serienname und Kennung`() {
        fun title(raw: String) = XtreamDetails.episodeTitle(raw, "Harz (2020)")
        assertEquals("Insel", title("Harz (2020) - S01E02 - Insel"))
        assertEquals("Insel", title("Insel S01 E02"))
        assertEquals("Insel", title("Insel"))
        assertNull(title("Harz (2020) - S01E02"))
        assertNull(title("s1e2"))
    }
}
