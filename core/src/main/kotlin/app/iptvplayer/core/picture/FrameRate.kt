package app.iptvplayer.core.picture

import kotlin.math.abs
import kotlin.math.roundToInt

private val RATES = listOf(23.976f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f)

/** So viele Bildabstaende trennen auch bei auf Millisekunden gerundeten Zeiten 23,976 von 24. */
private const val WINDOW = 60

/** Abweichung, die erst nach vielen Sekunden ein Bild doppelt zeigt oder auslaesst (60 zu 59,94). */
private const val FINE = 0.0015f
private const val EXACT = 0.0003f

/** Misst die Bildrate an den Zeitstempeln gezeigter Bilder. Sender nennen sie nicht verlaesslich. */
class FrameRateMeter {
    private var first = 0L
    private var last = 0L
    private var count = -1

    /** Die uebliche Rate, sobald genug Bilder in gleichem Abstand kamen, sonst null. */
    fun add(timeUs: Long): Float? {
        val gap = timeUs - last
        val even = when {
            count < 0 || gap <= 0 -> false
            count == 0 -> true
            else -> ((last - first) / count).let { abs(gap - it) <= it / 5 + 1_000 }
        }
        last = timeUs
        if (!even) {
            first = timeUs
            count = 0
            return null
        }
        if (++count < WINDOW) return null
        val measured = count * 1_000_000f / (last - first)
        first = timeUs
        count = 0
        return usualRate(measured)
    }
}

/** Die uebliche Rate, die gemeint ist, null bei keiner. */
fun usualRate(rate: Float): Float? = if (rate <= 0) null else RATES.minBy { abs(it - rate) }.takeIf { abs(it / rate - 1) < 0.005f }

data class ScreenMode(val id: Int, val width: Int, val height: Int, val refreshRate: Float)

private fun ScreenMode.error(rate: Float): Float {
    val times = (refreshRate / rate).roundToInt()
    return if (times == 0) 1f else abs(refreshRate / rate / times - 1)
}

/**
 * Der Modus, in dem jedes Bild gleich lange steht, oder null, wenn [current] schon passt oder es keinen gibt.
 * Die Aufloesung bleibt, langsamer als [slowest] wird es nie. Bei mehreren gewinnt der schnellste, dann bleibt auch die Bedienung fluessig.
 */
fun modeFor(rate: Float, current: ScreenMode, modes: List<ScreenMode>, slowest: Float = 0f): ScreenMode? {
    if (current.error(rate) < FINE) return null
    return modes.filter { it.width == current.width && it.height == current.height && it.refreshRate >= slowest }
        .filter { it.error(rate) < FINE }
        .sortedWith(compareBy({ it.error(rate) >= EXACT }, { -it.refreshRate }))
        .firstOrNull()
}
