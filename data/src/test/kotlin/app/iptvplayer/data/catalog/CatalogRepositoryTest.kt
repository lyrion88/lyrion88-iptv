package app.iptvplayer.data.catalog

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.iptvplayer.core.Account
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.ProviderException
import app.iptvplayer.core.TitleFilter
import app.iptvplayer.data.account.HttpClients
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class CatalogRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val provider = FakeProvider()
    private val database = CatalogDatabase.create(context)
    private val temporary = File(context.cacheDir, "catalog")
    private val account = MutableStateFlow<Account?>(null)
    private var now = 1_000_000_000_000L
    private val repository = CatalogRepositoryImpl(database, temporary, account, HttpClients.create()) { now }

    @Before fun setUp() {
        provider.fill()
        account.value = Account(provider.url, "nutzer", "geheim")
    }

    @After fun tearDown() {
        database.close()
        provider.close()
    }

    private fun categories(kind: ContentKind) = runBlocking {
        repository.categories(kind).first().map { (category, count) -> category.name to count }
    }

    private fun channels() = runBlocking { repository.channels().first().map { it.name } }

    private fun movies(filter: TitleFilter = TitleFilter.All) = runBlocking { repository.movies(filter).map { it.id } }

    private fun search(query: String) = movies(TitleFilter.Search(query))

    private fun refresh() = runBlocking { repository.refresh() }

    private inline fun <reified T : Throwable> failsWith(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw e
        }
        fail("${T::class.java.simpleName} erwartet")
        error("")
    }

    @Test fun `Katalog in der Reihenfolge des Anbieters`() {
        assertNull(runBlocking { repository.refreshedAtMs.first() })
        refresh()
        assertEquals(now, runBlocking { repository.refreshedAtMs.first() })
        assertEquals(listOf("Zweite" to 1, "Erste" to 1), categories(ContentKind.Live))
        assertEquals(listOf("Drama" to 2), categories(ContentKind.Movie))
        assertEquals(listOf("Krimi" to 1), categories(ContentKind.Series))
        assertEquals(listOf("Eins", "Zwei", "Drei"), channels())
        assertEquals(listOf("1", "2", "3"), movies())
        assertEquals(listOf("1", "2"), movies(TitleFilter.InCategory("5")))
        assertEquals(listOf("2", "3"), movies(TitleFilter.Newest(2)))
        assertEquals(listOf("3", "1"), movies(TitleFilter.ByIds(listOf("3", "fehlt", "1"))))
        val series = runBlocking { repository.series(TitleFilter.All) }
        assertEquals(400, series.single().description.length)
        assertEquals("", runBlocking { repository.channels().first() }.first().streamUrl)
        assertTrue(temporary.listFiles().orEmpty().isEmpty())
        assertEquals(
            listOf(
                "get_live_categories", "get_live_streams", "get_vod_categories", "get_vod_streams",
                "get_series_categories", "get_series",
            ),
            provider.requests.toList(),
        )
    }

    @Test fun `Suche ohne Akzente, alle Worte, Sonderzeichen woertlich`() {
        refresh()
        assertEquals(listOf("1", "3"), search("brucke"))
        assertEquals(listOf("3"), search("  BRÜCKE amelie "))
        assertEquals(listOf("2"), search("strasse"))
        assertEquals(listOf("2"), search("100%"))
        assertEquals(emptyList<String>(), search("_"))
        assertEquals(emptyList<String>(), search("\\"))
        assertEquals(listOf("1", "2", "3"), search("   "))
        assertEquals(1, runBlocking { repository.series(TitleFilter.Search("tat")) }.size)
    }

    @Test fun `Ein Serverfehler laesst den alten Stand und die anderen Arten laufen weiter`() {
        refresh()
        now += 1000
        provider.answer("get_vod_streams", "kaputt", code = 500)
        provider.answer("get_live_streams", """[{"stream_id":13,"name":"Neu"}]""")
        provider.answer("get_series", """[{"series_id":21,"name":"Neue Serie"}]""")

        failsWith<ProviderException.InvalidResponse> { refresh() }

        assertEquals(listOf("1", "2", "3"), movies())
        assertEquals(listOf("Drama" to 2), categories(ContentKind.Movie))
        assertEquals(listOf("Neu"), channels())
        assertEquals("Neue Serie", runBlocking { repository.series(TitleFilter.All) }.single().title)
        // Zwei von drei Arten sind neu, sonst kaeme man bei einem Anbieter ohne Serien nie ueber das erste Laden hinaus.
        assertEquals(now, runBlocking { repository.refreshedAtMs.first() })
    }

    @Test fun `Unbrauchbare Antworten loeschen nichts`() {
        refresh()
        val bad = listOf(
            "{}", "false", "", "<html>Error</html>", """[{"stream_id":1,"name":"A"},{"stre""",
            """[{"fehler":1}]""",
        )
        for (body in bad) {
            provider.answer("get_vod_streams", body)
            failsWith<ProviderException.InvalidResponse> { refresh() }
            assertEquals(body, listOf("1", "2", "3"), movies())
        }
        provider.fill()
        provider.answer("get_vod_categories", "{}")
        failsWith<ProviderException.InvalidResponse> { refresh() }
        assertEquals(listOf("Drama" to 2), categories(ContentKind.Movie))
    }

    @Test fun `Eine leere Liste leert`() {
        refresh()
        provider.answer("get_vod_streams", "[]")
        provider.answer("get_vod_categories", "[]")
        refresh()
        assertEquals(emptyList<String>(), movies())
        assertEquals(emptyList<Pair<String, Int>>(), categories(ContentKind.Movie))
    }

    @Test fun `Anbieter ohne Filme`() {
        provider.answer("get_vod_categories", "{}")
        provider.answer("get_vod_streams", "false")
        refresh()
        assertEquals(emptyList<String>(), movies())
        assertNotNull(runBlocking { repository.refreshedAtMs.first() })
    }

    @Test fun `Netzfehler brechen sofort ab, ohne Adresse in der Meldung`() {
        refresh()
        provider.close()
        val error = failsWith<ProviderException.Unreachable> { refresh() }
        val text = error.stackTraceToString()
        listOf("localhost", "127.0.0.1", "nutzer", "geheim").forEach { assertTrue(it, it !in text) }
        assertEquals(listOf("1", "2", "3"), movies())
    }

    @Test fun `Ohne Zugang passiert nichts`() {
        account.value = null
        refresh()
        assertTrue(provider.requests.isEmpty())
    }

    @Test fun `Gleichzeitige Aufrufe laden nur einmal`() = runBlocking {
        val release = CountDownLatch(1)
        provider.beforeResponse = { release.await(10, TimeUnit.SECONDS) }
        val calls = List(3) { async(Dispatchers.IO) { repository.refresh() } }
        delay(300)
        release.countDown()
        calls.awaitAll()
        assertEquals(6, provider.requests.size)
        repository.refresh()
        assertEquals(12, provider.requests.size)
    }

    @Test fun `Loeschen waehrend der Aktualisierung gewinnt`() = runBlocking {
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        provider.beforeResponse = {
            if (it == "get_vod_streams") {
                reached.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        val running = launch(Dispatchers.IO) { repository.refresh() }
        assertTrue(reached.await(10, TimeUnit.SECONDS))
        repository.clear()
        release.countDown()
        running.join()
        assertTrue(repository.channels().first().isEmpty())
        assertTrue(repository.movies(TitleFilter.All).isEmpty())
        assertNull(repository.refreshedAtMs.first())
    }

    private val movieInfo = """{"info":{"plot":"Handlung","duration_secs":60,"movie_image":"http://x/p.jpg"},
        "movie_data":{"stream_id":1,"name":"Die Brücke","direct_source":"http://x/nutzer/geheim/1.mkv"}}"""

    @Test fun `Filmdetails bleiben sieben Tage gueltig und offline erhalten`() = runBlocking {
        refresh()
        provider.answer("get_vod_info", movieInfo)
        val details = repository.movieDetails("1")
        assertEquals("Handlung", details.description)
        assertEquals("mkv", details.movie.extension)
        assertEquals(60_000L, details.durationMs)

        fun asked() = provider.requests.count { it == "get_vod_info" }
        now += TimeUnit.DAYS.toMillis(6)
        assertEquals(details, repository.movieDetails("1"))
        assertEquals(1, asked())
        now += TimeUnit.DAYS.toMillis(2)
        assertEquals(details, repository.movieDetails("1"))
        assertEquals(2, asked())

        now += TimeUnit.DAYS.toMillis(8)
        provider.close()
        assertEquals(details, repository.movieDetails("1"))
        failsWith<ProviderException.Unreachable> { runBlocking { repository.movieDetails("2") } }
        Unit
    }

    @Test fun `Film ohne Angaben bleibt abspielbar und wird nicht gemerkt`() = runBlocking {
        refresh()
        provider.answer("get_vod_info", "[]")
        assertEquals("Die Brücke", repository.movieDetails("1").movie.title)
        repository.movieDetails("1")
        assertEquals(2, provider.requests.count { it == "get_vod_info" })
        failsWith<ProviderException.InvalidResponse> { runBlocking { repository.movieDetails("404") } }
        Unit
    }

    @Test fun `Seriendetails, neue Folgen holen neu`() = runBlocking {
        refresh()
        provider.answer(
            "get_series_info",
            """{"seasons":[{"season_number":1,"name":"Anfang"}],"info":{"plot":"lang"},
                "episodes":{"1":[{"id":"31","episode_num":1,"title":"Eins","container_extension":"mkv"}],
                            "2":[{"id":"32","episode_num":1,"title":"Zwei"}]}}""",
        )
        val details = repository.seriesDetails("20")
        assertEquals(listOf("Anfang", "Staffel 2"), details.seasons.map { it.name })
        assertEquals("lang", details.series.description)
        assertEquals(details, repository.seriesDetails("20"))
        assertEquals(details, repository.storedSeriesDetails("20"))
        assertNull(repository.storedSeriesDetails("nie geoeffnet"))
        assertEquals(1, provider.requests.count { it == "get_series_info" })

        provider.answer("get_series", """[{"series_id":20,"name":"Tatort","last_modified":"200"}]""")
        repository.refresh()
        provider.answer("get_series_info", """{"info":{},"episodes":{"1":[{"id":"33"}]}}""")
        assertEquals(listOf("33"), repository.seriesDetails("20").seasons.single().episodes.map { it.id })
        assertEquals(2, provider.requests.count { it == "get_series_info" })

        repository.clear()
        provider.responses["get_series_info"] = MockResponse.Builder().code(500).build()
        failsWith<ProviderException.InvalidResponse> { runBlocking { repository.seriesDetails("20") } }
        Unit
    }
}
