package app.iptvplayer.core.epg

import app.iptvplayer.core.Programme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShortEpgCacheTest {
    private val requests = ArrayList<Pair<String, Long>>()
    private var active = 0
    private var mostActive = 0
    private var durationMs = 1_000L
    private var fail = false
    private var empty = false

    private fun TestScope.cache() = ShortEpgCache(backgroundScope + SupervisorJob(), { currentTime }, { currentTime }) { id ->
        requests.add(id to currentTime)
        active++
        mostActive = maxOf(mostActive, active)
        try {
            delay(durationMs)
            if (fail) error("kaputt")
            if (empty) emptyList() else listOf(Programme(id, 0, 100 * HOUR_MS, "Sendung $id"))
        } finally {
            active--
        }
    }

    @Test
    fun `nie mehr als zwei zugleich und mit Abstand`() = runTest {
        val cache = cache()
        val results = (1..10).map { async { cache.get("$it") } }.awaitAll()
        assertEquals(10, requests.size)
        assertEquals(2, mostActive)
        assertTrue(results.all { it.size == 1 })
        assertTrue(requests.zipWithNext().all { (a, b) -> b.second - a.second >= 250 })
    }

    @Test
    fun `schnelles Blaettern loest nichts aus`() = runTest {
        val cache = cache()
        repeat(200) {
            val row = launch { cache.get("$it") }
            advanceTimeBy(100)
            row.cancelAndJoin()
        }
        advanceUntilIdle()
        assertEquals(0, requests.size)
    }

    @Test
    fun `dieselbe Anfrage laeuft nur einmal und ueberlebt den Abbruch`() = runTest {
        val cache = cache()
        val first = launch { cache.get("1") }
        val second = async { cache.get("1") }
        advanceTimeBy(700)
        first.cancelAndJoin()
        assertEquals(1, second.await().size)
        assertEquals(1, cache.get("1").size)
        assertEquals(1, requests.size)
    }

    @Test
    fun `hoechstens dreissig je Minute`() = runTest {
        durationMs = 10
        val cache = cache()
        (1..70).map { async { cache.get("$it") } }.awaitAll()
        for ((_, start) in requests) {
            assertTrue(requests.count { it.second >= start && it.second < start + MINUTE_MS } <= 30)
        }
        assertEquals(70, requests.size)
    }

    @Test
    fun `leere Antworten und Fehler werden eine Weile gemerkt`() = runTest {
        val cache = cache()
        empty = true
        cache.get("leer")
        empty = false
        fail = true
        assertEquals(emptyList<Programme>(), cache.get("fehler"))
        fail = false
        advanceTimeBy(4 * MINUTE_MS)
        cache.get("leer")
        cache.get("fehler")
        assertEquals(2, requests.size)
        advanceTimeBy(2 * MINUTE_MS)
        assertEquals(1, cache.get("fehler").size)
        advanceTimeBy(10 * MINUTE_MS)
        assertEquals(1, cache.get("leer").size)
        assertEquals(4, requests.size)
    }

    @Test
    fun `nach drei Fehlern in Folge ruht alles`() = runTest {
        val cache = cache()
        fail = true
        for (id in 1..10) cache.get("$id")
        assertEquals(3, requests.size)
        fail = false
        advanceTimeBy(5 * MINUTE_MS)
        assertEquals(1, cache.get("11").size)
    }

    @Test
    fun `haengende Abrufe geben ihren Platz frei`() = runTest {
        durationMs = HOUR_MS
        val cache = cache()
        (1..4).map { async { cache.get("$it") } }.awaitAll()
        assertEquals(4, requests.size)
        assertEquals(0, active)
    }

    @Test
    fun `clear verwirft laufende Ergebnisse`() = runTest {
        val cache = cache()
        val waiting = launch { cache.get("1") }
        advanceTimeBy(700)
        cache.clear()
        runCurrent()
        waiting.join()
        assertEquals(emptyList<Programme>(), cache.cached("1"))
        assertEquals(0, active)
    }
}
