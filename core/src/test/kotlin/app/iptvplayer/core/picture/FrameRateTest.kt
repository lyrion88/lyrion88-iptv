package app.iptvplayer.core.picture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.roundToLong

class FrameRateTest {
    /** Die Modi des Fire TV Stick 4K Max an einem 4K-Fernseher. */
    private val modes = listOf(60f, 59.94f, 50f, 30f, 29.97f, 25f, 24f, 23.976f)
        .mapIndexed { i, rate -> ScreenMode(i, 3840, 2160, rate) } + ScreenMode(20, 1920, 1080, 50f)

    private fun mode(rate: Float) = modes.first { it.refreshRate == rate }

    private fun measure(times: Sequence<Long>): Float? {
        val meter = FrameRateMeter()
        return times.firstNotNullOfOrNull { meter.add(it) }
    }

    @Test
    fun `misst uebliche Raten auch bei gerundeten Zeiten`() {
        for (rate in listOf(23.976, 24.0, 25.0, 29.97, 50.0, 59.94)) {
            val exact = generateSequence(0) { it + 1 }.take(200).map { (it * 1_000_000 / rate).roundToLong() }
            assertEquals(rate.toFloat(), measure(exact)!!, 0.001f)
            assertEquals(rate.toFloat(), measure(exact.map { (it + 500) / 1_000 * 1_000 })!!, 0.001f)
        }
    }

    @Test
    fun `Luecken und Spruenge verfaelschen nichts`() {
        val gap = (0L until 40).map { it * 20_000 } + (0L until 100).map { 5_000_000 + it * 20_000 }
        assertEquals(50f, measure(gap.asSequence()))
        val back = (0L until 40).map { 9_000_000 + it * 40_000 } + (0L until 100).map { it * 40_000 }
        assertEquals(25f, measure(back.asSequence()))
    }

    @Test
    fun `ungleichmaessige und unuebliche Raten ergeben nichts`() {
        assertNull(measure((0L until 300).asSequence().map { it * 20_000 + if (it % 3 == 0L) 9_000 else 0 }))
        assertNull(measure((0L until 300).asSequence().map { it * 66_667 }))
    }

    @Test
    fun `Sender und Filme bekommen den passenden Modus`() {
        val usual = mode(59.94f)
        assertEquals(mode(50f), modeFor(50f, usual, modes))
        assertEquals(mode(50f), modeFor(25f, usual, modes))
        assertEquals(mode(23.976f), modeFor(23.976f, usual, modes))
        assertEquals(mode(24f), modeFor(24f, usual, modes))
        assertEquals(mode(59.94f), modeFor(29.97f, mode(50f), modes))
    }

    @Test
    fun `Live schaltet nie auf langsame Modi`() {
        assertEquals(mode(50f), modeFor(25f, mode(59.94f), modes, slowest = 49f))
        assertNull(modeFor(23.976f, mode(50f), modes, slowest = 49f))
        assertNull(modeFor(24f, mode(59.94f), modes, slowest = 49f))
    }

    @Test
    fun `Angaben aus Dateien werden zur ueblichen Rate`() {
        assertEquals(23.976f, usualRate(23.976025f))
        assertEquals(24f, usualRate(24.0001f))
        assertEquals(25f, usualRate(24.98f))
        assertNull(usualRate(15f))
        assertNull(usualRate(-1f))
        assertNull(usualRate(0f))
    }

    @Test
    fun `passt der Modus schon, bleibt er`() {
        assertNull(modeFor(60f, mode(59.94f), modes))
        assertNull(modeFor(25f, mode(50f), modes))
        assertNull(modeFor(24f, mode(59.94f), listOf(mode(59.94f))))
    }
}
