package app.iptvplayer.core.playback

import app.iptvplayer.core.Programme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val HOUR = 3_600_000L

class SeekTest {
    private fun hold(durationMs: Long, forMs: Long, base: Long = 10_000, start: Long = 0): SeekState {
        var state = seekPress(null, start, durationMs, base, 1, false, 0)!!
        // Tastenwiederholung wie am Geraet: erste nach 400 ms, dann alle 50 ms.
        var time = 400L
        while (time <= forMs) {
            state = seekPress(state, start, durationMs, base, 1, true, time)!!
            time += 50
        }
        return state
    }

    @Test
    fun `einzelne Druecke summieren sich`() {
        var state = seekPress(null, 60_000, HOUR, 10_000, 1, false, 0)!!
        state = seekPress(state.copy(released = true), 61_000, HOUR, 10_000, 1, false, 300)!!
        assertEquals(80_000, state.targetMs)
        state = seekPress(state, 61_000, HOUR, 10_000, -1, false, 600)!!
        assertEquals(70_000, state.targetMs)
    }

    @Test
    fun `halten beschleunigt, ohne jede Wiederholung zu zaehlen`() {
        assertEquals(70_000, hold(2 * HOUR, 1_400).targetMs)
        val long = hold(2 * HOUR, 6_000).targetMs
        // Deutlich schneller als linear, aber nicht mit 20 Spruengen pro Sekunde.
        assertTrue("$long", long in 600_000..1_200_000)
    }

    @Test
    fun `grosse Schritte bleiben an die Laenge gebunden`() {
        // 60-s-Taste bei 20 Minuten Laenge: hoechstens 60 s je Schritt.
        val state = hold(20 * 60_000L, 7_000, base = 60_000)
        assertTrue(state.targetMs <= 20 * 60_000L - 5_000)
    }

    @Test
    fun `Grenzen`() {
        assertEquals(0, seekPress(null, 4_000, HOUR, 10_000, -1, false, 0)!!.targetMs)
        assertEquals(HOUR - 5_000, seekPress(null, HOUR - 8_000, HOUR, 10_000, 1, false, 0)!!.targetMs)
        assertEquals(HOUR - 2_000, seekPress(null, HOUR - 2_000, HOUR, 10_000, 1, false, 0)!!.targetMs)
        assertNull(seekPress(null, 0, 0, 10_000, 1, false, 0))
    }

    @Test
    fun `jedes Ereignis aendert den Zustand`() {
        val first = seekPress(null, 0, HOUR, 10_000, -1, false, 0)!!
        val second = seekPress(first, 0, HOUR, 10_000, -1, true, 50)!!
        assertEquals(first.targetMs, second.targetMs)
        assertTrue(first != second)
    }

    @Test
    fun `Uhrzeiten`() {
        assertEquals("0:00", formatClock(-5))
        assertEquals("4:07", formatClock(247_900))
        assertEquals("1:04:07", formatClock(HOUR + 247_000))
    }

    @Test
    fun `Countdown nur in den letzten 30 Sekunden`() {
        assertNull(nextEpisodeCountdown(0, 100_000))
        assertNull(nextEpisodeCountdown(69_999, 100_000))
        assertEquals(30, nextEpisodeCountdown(70_000, 100_000))
        assertEquals(1, nextEpisodeCountdown(99_500, 100_000))
        assertEquals(0, nextEpisodeCountdown(100_200, 100_000))
        assertNull(nextEpisodeCountdown(0, 0))
    }

    @Test
    fun `zu fruehes Ende`() {
        assertTrue(endedEarly(10_000, HOUR))
        assertTrue(!endedEarly(HOUR - 1_000, HOUR))
        assertTrue(!endedEarly(10_000, 0))
    }

    @Test
    fun `jetzt und danach`() {
        fun programme(start: Long, end: Long) = Programme("a", start, end, "$start")
        val list = listOf(programme(0, 10), programme(10, 20), programme(30, 40))
        assertEquals(NowNext(list[1], list[2]), nowAndNext(list, 10))
        assertEquals(NowNext(null, list[2]), nowAndNext(list, 25))
        assertEquals(NowNext(list[2], null), nowAndNext(list, 35))
        assertEquals(NowNext(), nowAndNext(emptyList(), 5))
    }
}
