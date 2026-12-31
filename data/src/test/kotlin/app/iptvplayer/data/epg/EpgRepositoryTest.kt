package app.iptvplayer.data.epg

import androidx.test.core.app.ApplicationProvider
import app.iptvplayer.core.Channel
import app.iptvplayer.core.EpgChoice
import app.iptvplayer.core.Programme
import app.iptvplayer.core.ProviderException
import app.iptvplayer.core.xmltv.XmltvException
import app.iptvplayer.core.xmltv.parseXmltvTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import kotlin.time.Duration.Companion.hours

private fun time(text: String) = parseXmltvTime(text)!!

private val NOW = time("20261229120000")

private fun programme(channel: String, start: String, stop: String?, title: String, extra: String = "") =
    """<programme channel="$channel" start="$start"${stop?.let { " stop=\"$it\"" }.orEmpty()}>""" +
        "<title>$title</title>$extra</programme>"

private fun epgChannel(id: String, name: String) = """<channel id="$id"><display-name>$name</display-name></channel>"""

private fun tv(vararg parts: String) =
    """<?xml version="1.0" encoding="UTF-8"?><tv>${parts.joinToString("")}</tv>"""

private fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream()
    .also { out -> GZIPOutputStream(out).use { it.write(bytes) } }
    .toByteArray()

private fun gzip(text: String) = gzip(text.toByteArray())

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class EpgRepositoryTest {
    private val server = MockWebServer()
    private lateinit var repository: EpgRepositoryImpl
    private var url: String? = null
    private var shortUrl: String? = null
    private var now = NOW

    private var channels = listOf(
        Channel("1", 1, "DE | ZDF SD", epgId = "zdf.de"),
        Channel("2", 2, "DE | ZDF HD", epgId = "ZDF.de"),
        Channel("3", 3, "DE: Das Erste FHD"),
    )

    private val standard = tv(
        epgChannel("zdf.de", "ZDF"),
        epgChannel("ard.de", "Das Erste"),
        epgChannel("other.de", "Anderer"),
        programme("zdf.de", "20261229100000", "20261229110000", "Vormittag"),
        programme(
            "zdf.de", "20261229110000", "20261229130000", "Mittag",
            "<sub-title>Folge 1</sub-title><desc>Beschreibung</desc>",
        ),
        programme("zdf.de", "20261229130000", null, "Nachmittag"),
        programme("zdf.de", "20261229140000", "20261229150000", "Danach"),
        programme("ard.de", "20261229110000", "20261229130000", "Ard"),
        programme("other.de", "20261229110000", "20261229130000", "Niemand"),
    )

    @Before
    fun setUp() {
        server.start()
        url = server.url("/xmltv.php?username=nutzer&password=geheim").toString()
        repository = open()
    }

    private fun open() = EpgRepositoryImpl(
        ApplicationProvider.getApplicationContext(),
        OkHttpClient(),
        xmltvUrl = { url },
        channels = { channels },
        clock = { now },
        shortEpgUrl = { id -> shortUrl?.let { "$it?stream_id=$id" } },
    )

    @After
    fun tearDown() {
        repository.close()
        server.close()
    }

    private fun enqueue(body: String, code: Int = 200) =
        server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private fun enqueue(body: ByteArray, encoding: String? = null) {
        val response = MockResponse.Builder().body(Buffer().write(body))
        if (encoding != null) response.addHeader("Content-Encoding", encoding)
        server.enqueue(response.build())
    }

    private fun slow(body: String) = server.enqueue(
        MockResponse.Builder().body(body).throttleBody(2_000, 100, TimeUnit.MILLISECONDS).build(),
    )

    private fun large(title: String) = tv(
        epgChannel("zdf.de", "ZDF"),
        *Array(3_000) { i ->
            val start = "202612%02d%02d%02d00".format(29 + i / 1440, i / 60 % 24, i % 60)
            programme("zdf.de", start, null, "$title $i")
        },
    )

    private suspend fun load(channel: String, from: Long = 0, to: Long = Long.MAX_VALUE) =
        repository.load(channel, from, to)

    private suspend fun titles(channel: String) = load(channel).map { it.title }

    // Robolectric führt den Test auf dem Haupt-Thread aus, dort verweigert Room blockierende Abfragen.
    private suspend fun generation() = withContext(Dispatchers.IO) { repository.dao.state()?.generation ?: 0 }

    private suspend fun stored(generation: Int) =
        withContext(Dispatchers.IO) { repository.dao.countProgrammes(generation) }

    @Test
    fun importsMatchedChannelsOnly() = runBlocking {
        assertEquals(0, repository.version.first())
        assertNull(repository.refreshedAtMs.first())
        enqueue(standard)
        repository.refresh()

        assertEquals(listOf("Vormittag", "Mittag", "Nachmittag", "Danach"), titles("1"))
        assertEquals(titles("1"), titles("2"))
        assertEquals(listOf("Ard"), titles("3"))
        assertEquals(listOf("2", "2", "2", "2"), load("2").map { it.channelId })
        assertEquals("Folge 1\nBeschreibung", load("1")[1].description)
        assertEquals(time("20261229140000"), load("1")[2].endMs)
        // SD und HD teilen sich die Zeilen, der unbekannte Sender fehlt.
        assertEquals(5, stored(generation()))
        assertEquals(1, repository.version.first())
        assertEquals(NOW, repository.refreshedAtMs.first())
    }

    @Test
    fun keepsOnlyTheTimeWindowAndTrimsDescriptions() = runBlocking {
        enqueue(
            tv(
                epgChannel("zdf.de", "ZDF"),
                programme("zdf.de", "20261228100000", "20261228120000", "zu alt"),
                programme("zdf.de", "20261228113000", "20261228123000", "gerade noch"),
                programme("zdf.de", "20261229120000", "20261229130000", "jetzt", "<desc>${"ä".repeat(3_000)}</desc>"),
                programme("zdf.de", "20270105110000", "20270105130000", "letzte"),
                programme("zdf.de", "20270105130000", "20270105140000", "zu spät"),
            ),
        )
        repository.refresh()

        assertEquals(listOf("gerade noch", "jetzt", "letzte"), titles("1"))
        val description = load("1")[1].description
        assertEquals(600, description.length)
        assertTrue(description.endsWith("…"))
    }

    @Test
    fun loadRespectsBordersAndCutsOverlaps() = runBlocking {
        enqueue(
            tv(
                epgChannel("zdf.de", "ZDF"),
                programme("zdf.de", "20261229120000", "20261229133000", "A"),
                programme("zdf.de", "20261229130000", "20261229140000", "B"),
                programme("zdf.de", "20261229130000", "20261229150000", "doppelt"),
                programme("zdf.de", "20261229140000", "20261229150000", "C"),
            ),
        )
        repository.refresh()

        val all = load("1")
        assertEquals(listOf("A", "B", "C"), all.map { it.title })
        assertEquals(time("20261229130000"), all[0].endMs)
        assertTrue(all.zipWithNext().all { (a, b) -> a.endMs <= b.startMs })

        suspend fun between(from: String, to: String) = load("1", time(from), time(to)).map { it.title }
        assertEquals(listOf("B"), between("20261229130000", "20261229140000"))
        assertEquals(listOf("A", "B"), between("20261229125959", "20261229130001"))
        assertEquals(listOf("A"), between("20261229122000", "20261229123000"))
        assertEquals(emptyList<String>(), between("20261229150000", "20261229160000"))
        assertEquals(emptyList<String>(), between("20261229130000", "20261229130000"))
        assertEquals(emptyList<String>(), load("unbekannt").map { it.title })
    }

    @Test
    fun readsGzipWithAndWithoutHeader() = runBlocking {
        enqueue(gzip(standard))
        repository.refresh()
        assertEquals(listOf("Ard"), titles("3"))

        enqueue(gzip(standard.replace("Ard", "Neu")), encoding = "gzip")
        repository.refresh()
        assertEquals(listOf("Neu"), titles("3"))

        // Eine .gz-Datei, die der Server beim Ausliefern noch einmal packt.
        enqueue(gzip(gzip(standard.replace("Ard", "Drei"))), "gzip")
        repository.refresh()
        assertEquals(listOf("Drei"), titles("3"))
    }

    @Test
    fun failuresKeepTheOldProgramme() = runBlocking {
        enqueue(standard)
        repository.refresh()

        suspend fun failure(): ProviderException {
            try {
                repository.refresh()
            } catch (e: ProviderException) {
                assertEquals(listOf("Ard"), titles("3"))
                assertEquals(1, repository.version.first())
                var cause: Throwable? = e
                while (cause != null) {
                    assertFalse(cause.toString(), "geheim" in cause.toString() || "127.0.0.1" in cause.toString())
                    cause = cause.cause
                }
                return e
            }
            fail("Kein Fehler")
            error("")
        }

        fun reason(e: ProviderException) = (e.cause as XmltvException).reason

        val long = large("halb")
        enqueue(long.substring(0, long.length / 2))
        assertEquals(XmltvException.Reason.Truncated, reason(failure()))
        // Ein Teil steht schon in der Datenbank, ist aber unsichtbar.
        assertTrue(stored(2) > 0)

        enqueue(gzip(long).copyOf(2_000))
        assertEquals(XmltvException.Reason.Truncated, reason(failure()))
        enqueue("<html><body>Wartung</body></html>")
        assertEquals(XmltvException.Reason.NotXmltv, reason(failure()))
        enqueue(tv())
        assertTrue(failure() is ProviderException.InvalidResponse)
        enqueue("")
        assertTrue(failure() is ProviderException.InvalidResponse)
        enqueue("", 401)
        assertTrue(failure() is ProviderException.WrongCredentials)
        enqueue("", 503)
        assertTrue(failure() is ProviderException.Unreachable)

        url = "kein schema geheim"
        assertTrue(failure() is ProviderException.Unreachable)
        url = "http://127.0.0.1:1/xmltv.php?password=geheim"
        assertTrue(failure() is ProviderException.Unreachable)

        url = server.url("/xmltv.php").toString()
        enqueue(standard.replace("Ard", "Neu"))
        repository.refresh()
        assertEquals(listOf("Neu"), titles("3"))
        // Nur die aktive Generation bleibt übrig.
        val active = generation()
        assertEquals(5, stored(active))
        for (other in 0..active + 2) {
            if (other != active) assertEquals(0, stored(other))
        }
    }

    @Test
    fun readersSeeTheOldProgrammeDuringImport() = runBlocking {
        enqueue(standard)
        repository.refresh()
        slow(large("neu"))
        val running = launch(Dispatchers.IO) { repository.refresh() }

        withTimeout(20_000) {
            while (stored(2) == 0) delay(20)
        }
        assertEquals(listOf("Ard"), titles("3"))
        assertEquals("Vormittag", titles("1").first())
        assertEquals(1, repository.version.first())

        running.join()
        assertEquals("neu 0", titles("1").first())
        assertEquals(3_000, titles("1").size)
        assertEquals(emptyList<String>(), titles("3"))
        assertEquals(2, repository.version.first())
    }

    @Test
    fun cancellationStopsTheDownload() = runBlocking {
        enqueue(standard)
        repository.refresh()
        server.enqueue(
            MockResponse.Builder().body(large("neu")).throttleBody(500, 1, TimeUnit.SECONDS).build(),
        )
        val running = launch(Dispatchers.IO) { repository.refresh() }
        delay(500)
        withTimeout(5_000) { running.cancelAndJoin() }

        assertEquals(listOf("Ard"), titles("3"))
        enqueue(standard.replace("Ard", "Neu"))
        repository.refresh()
        assertEquals(listOf("Neu"), titles("3"))
    }

    @Test
    fun clearRemovesEverythingAndStopsARunningImport() = runBlocking {
        enqueue(standard)
        repository.refresh()
        server.enqueue(
            MockResponse.Builder().body(large("neu")).throttleBody(500, 1, TimeUnit.SECONDS).build(),
        )
        val running = async(Dispatchers.IO) { repository.refresh() }
        delay(500)
        withTimeout(5_000) {
            repository.clear()
            // Kein Fehler für den Aufrufer, das Ergebnis wird einfach verworfen.
            running.await()
        }

        assertEquals(emptyList<String>(), titles("1"))
        assertNull(repository.refreshedAtMs.first())
        assertEquals(0, stored(1))
        assertTrue(repository.version.first() > 1)
    }

    @Test
    fun concurrentRefreshesLoadOnce() = runBlocking {
        slow(large("a"))
        List(3) { async(Dispatchers.IO) { repository.refresh() } }.awaitAll()
        assertEquals(1, server.requestCount)
        assertEquals(1, repository.version.first())
    }

    @Test
    fun doesNothingWithoutAccountOrChannels() = runBlocking {
        url = null
        repository.refresh()
        url = server.url("/xmltv.php").toString()
        channels = emptyList()
        repository.refresh()
        assertEquals(0, server.requestCount)
        assertEquals(0, repository.version.first())
    }

    @Test
    fun remapsWithoutDownloading() = runBlocking {
        enqueue(standard)
        repository.refresh()

        channels = listOf(
            Channel("10", 1, "ZDF 4K"),
            Channel("11", 2, "Das Erste", epgId = "ard.de"),
            Channel("12", 3, "Anderer"),
        )
        repository.remap()

        assertEquals(4, load("10").size)
        assertEquals(listOf("Ard"), titles("11"))
        // Zugeordnet, aber ohne Daten, weil beim Import nicht gebraucht.
        assertEquals(emptyList<String>(), titles("12"))
        assertEquals(emptyList<String>(), titles("1"))
        assertEquals(2, repository.version.first())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun acceptsProgrammesOfUndeclaredChannelsById() = runBlocking {
        channels = listOf(Channel("1", 1, "Irgendwas", epgId = "Nur.Id"), Channel("2", 2, "ZDF", epgId = "falsch"))
        enqueue(
            tv(
                epgChannel("zdf.de", "ZDF"),
                programme("nur.id", "20261229120000", "20261229130000", "ohne Kanal"),
                programme("ZDF.DE", "20261229120000", "20261229130000", "andere Schreibweise"),
            ),
        )
        repository.refresh()

        assertEquals(listOf("ohne Kanal"), titles("1"))
        assertEquals(listOf("andere Schreibweise"), titles("2"))
        repository.remap()
        assertEquals(listOf("ohne Kanal"), titles("1"))
    }

    private fun shortAnswer(title: String) = """{"epg_listings":[{"title":"$title",""" +
        """"start_timestamp":"${now / 1000 - 600}","stop_timestamp":${now / 1000 + 600}}]}"""

    private suspend fun nowTitles(channel: String) = load(channel, now, now + 1).map { it.title }

    @Test
    fun manualChoiceSurvivesImportRemapAndRestart() = runBlocking {
        enqueue(standard)
        repository.refresh()
        assertEquals(EpgChoice.Automatic, repository.assignment("1").choice)
        assertEquals(listOf("ard.de", "other.de", "zdf.de"), repository.epgChannels().map { it.id }.sorted())
        assertFalse(repository.epgChannels().first { it.id == "other.de" }.hasProgrammes)

        // Gespeicherte Sendungen wirken sofort.
        val version = repository.version.first()
        val swapped = repository.assign("1", EpgChoice.Manual("ard.de"))
        assertEquals("ard.de", swapped.epgChannelId)
        assertTrue(swapped.hasProgrammes)
        assertEquals(listOf("Ard"), titles("1"))
        assertEquals(version + 1, repository.version.first())

        // Nicht gespeicherte erst nach dem nächsten Import, ohne selbst zu laden.
        val missing = repository.assign("3", EpgChoice.Manual("other.de"))
        assertEquals("other.de", missing.epgChannelId)
        assertFalse(missing.hasProgrammes)
        assertEquals(emptyList<String>(), titles("3"))
        repository.assign("2", EpgChoice.Off)
        assertEquals(emptyList<String>(), titles("2"))
        assertEquals(1, server.requestCount)

        enqueue(standard)
        repository.refresh()
        assertEquals(listOf("Ard"), titles("1"))
        assertEquals(emptyList<String>(), titles("2"))
        assertEquals(listOf("Niemand"), titles("3"))

        channels = channels.map { it.copy(name = "${it.name} neu") } + Channel("9", 9, "ZDF")
        repository.remap()
        assertEquals(listOf("Ard"), titles("1"))
        assertEquals(emptyList<String>(), titles("2"))
        assertEquals(listOf("Niemand"), titles("3"))
        assertEquals(4, titles("9").size)

        repository.close()
        repository = open()
        assertEquals(EpgChoice.Manual("ard.de"), repository.assignment("1").choice)
        assertEquals(EpgChoice.Off, repository.assignment("2").choice)

        // Zurück zur Automatik: deren Sendungen sind noch da.
        assertEquals("zdf.de", repository.assign("1", EpgChoice.Automatic).epgChannelId)
        assertEquals("Vormittag", titles("1").first())
        assertEquals(4, repository.assign("2", EpgChoice.Automatic).epgChannelId.let { titles("2").size })
    }

    @Test
    fun missingChoiceFallsBackToAutomaticUntilItReturns() = runBlocking {
        enqueue(standard)
        repository.refresh()
        repository.assign("1", EpgChoice.Manual("ard.de"))

        enqueue(tv(epgChannel("zdf.de", "ZDF"), programme("zdf.de", "20261229110000", "20261229130000", "Zdf")))
        repository.refresh()
        assertEquals(listOf("Zdf"), titles("1"))
        val gone = repository.assignment("1")
        assertTrue(gone.choiceMissing)
        assertEquals(EpgChoice.Manual("ard.de"), gone.choice)
        assertEquals("zdf.de", gone.epgChannelId)

        // Andere Schreibweise ist derselbe Kanal.
        enqueue(standard.replace("ard.de", "ARD.de"))
        repository.refresh()
        assertEquals(listOf("Ard"), titles("1"))
        assertFalse(repository.assignment("1").choiceMissing)
    }

    @Test
    fun choiceMadeDuringImportAppliesAndTriggersAnotherLoad() = runBlocking {
        enqueue(standard)
        repository.refresh()
        slow(large("neu"))
        enqueue(standard)
        val running = launch(Dispatchers.IO) { repository.refresh() }
        withTimeout(20_000) { while (stored(2) == 0) delay(20) }
        // Wartet nicht auf den Import.
        withTimeout(5_000) { repository.assign("3", EpgChoice.Manual("other.de")) }

        // Der laufende Import kennt den Kanal noch nicht, deshalb lädt dieser Aufruf erneut.
        repository.refresh()
        running.join()
        assertEquals(3, server.requestCount)
        assertEquals(listOf("Niemand"), titles("3"))
    }

    @Test
    fun logoutDropsTheChoice() = runBlocking {
        enqueue(standard)
        repository.refresh()
        repository.assign("1", EpgChoice.Manual("ard.de"))
        repository.assign("2", EpgChoice.Off)
        repository.clear()

        assertEquals(EpgChoice.Automatic, repository.assignment("1").choice)
        assertEquals(EpgChoice.Automatic, repository.assignment("2").choice)
        assertEquals(emptyList<String>(), repository.epgChannels().map { it.id })
        enqueue(standard)
        repository.refresh()
        assertEquals("Vormittag", titles("1").first())
    }

    @Test
    fun shortEpgOnlyForChannelsWithoutProgrammes() = runBlocking {
        enqueue(standard)
        repository.refresh()
        channels = channels + Channel("4", 4, "Unbekannt")
        shortUrl = server.url("/player_api.php").toString()

        // Vorhandenes Programm, auch eine Lücke darin, fragt nie.
        assertEquals(listOf("Ard"), nowTitles("3"))
        assertEquals(emptyList<Programme>(), load("3", time("20261229130000"), time("20261229140000")))
        // Vergangenheit und ferne Zukunft auch nicht.
        assertEquals(emptyList<Programme>(), load("4", now - 7_200_000, now - 3_600_000))
        assertEquals(emptyList<Programme>(), load("4", now + 172_800_000, now + 172_900_000))
        assertEquals(emptyList<Programme>(), repository.stored.load("4", now, now + 1))
        assertEquals(1, server.requestCount)

        enqueue(shortAnswer("RXJzYXR6"))
        assertEquals(listOf("Ersatz"), nowTitles("4"))
        assertEquals(listOf("Ersatz"), nowTitles("4"))
        assertEquals(listOf("Ersatz"), repository.stored.load("4", now, now + 1).map { it.title })
        assertEquals(2, server.requestCount)

        repository.assign("4", EpgChoice.Off)
        assertEquals(emptyList<String>(), nowTitles("4"))
        assertEquals(emptyList<Programme>(), repository.stored.load("4", now, now + 1))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun shortEpgAnswersARequestForThisVeryMillisecond() = runBlocking {
        shortUrl = server.url("/player_api.php").toString()
        enqueue(shortAnswer("RXJzYXR6"))
        // So fragt die Senderliste, bis zur Prüfung ist die Uhr schon weiter.
        val asked = now
        now += 5
        assertEquals(listOf("Ersatz"), load("1", asked, asked + 1).map { it.title })
    }

    @Test
    fun shortEpgFailuresStayQuiet() = runBlocking {
        shortUrl = server.url("/player_api.php").toString()
        enqueue("<html></html>")
        assertEquals(emptyList<String>(), nowTitles("1"))
        assertEquals(emptyList<String>(), nowTitles("1"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun workerDecidesByAgeAndError() = runBlocking {
        enqueue(standard)
        assertEquals(Outcome.Success, refreshOutcome(repository, 6.hours, 0, NOW))
        assertEquals(1, server.requestCount)
        // Frisch genug, kein weiterer Abruf
        assertEquals(Outcome.Success, refreshOutcome(repository, 6.hours, 0, NOW + 1))
        assertEquals(1, server.requestCount)

        val later = NOW + 7.hours.inWholeMilliseconds
        enqueue("", 500)
        assertEquals(Outcome.Retry, refreshOutcome(repository, 6.hours, 0, later))
        enqueue("", 500)
        assertEquals(Outcome.Failure, refreshOutcome(repository, 6.hours, 3, later))
        enqueue("", 403)
        assertEquals(Outcome.Failure, refreshOutcome(repository, 6.hours, 0, later))

        assertTrue(EpgRefresh.isStale(null, NOW, 6.hours))
        assertTrue(EpgRefresh.isStale(NOW + 1, NOW, 6.hours))
        assertFalse(EpgRefresh.isStale(NOW, NOW, 6.hours))
    }
}
