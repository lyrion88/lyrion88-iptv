package app.iptvplayer.core.playback

import kotlin.math.abs

private const val BACK_US = 2_000_000L
private const val FORWARD_US = 10_000_000L
private const val NEAR_US = 2_000_000L
private const val STEP_US = 20_000L

/**
 * Macht aus den Zeitstempeln eines endlosen Live-Streams eine durchgehende Zeitachse. Startet der Anbieter
 * seinen Encoder neu oder wiederholt er eine Datei, springen sie, und der Player bliebe stehen.
 *
 * Eine blosse Luecke in einer Spur ist kein Sprung: passt der neue Stempel zur anderen Spur, bleibt er,
 * sonst liefen Bild und Ton danach auseinander.
 */
class TimestampSmoother(private val onJump: () -> Unit = {}) {
    private class Track {
        var offset = 0L
        var last: Long? = null
    }

    private val tracks = LinkedHashMap<Int, Track>()

    /** Untertitel und Sonstiges ([steady] false) haben beliebige Abstaende und folgen nur den anderen. */
    fun adjust(id: Int, timeUs: Long, steady: Boolean): Long {
        if (!steady) return timeUs + (tracks.values.firstOrNull()?.offset ?: 0)
        val track = tracks.getOrPut(id) {
            Track().also { new -> new.offset = tracks.values.firstOrNull()?.offset ?: 0 }
        }
        val last = track.last
        var time = timeUs + track.offset
        if (last != null && !fits(time, last)) {
            val others = tracks.values.filter { it !== track }
            val gap = others.any { other -> other.last?.let { abs(time - it) <= NEAR_US } == true }
            if (!gap) {
                // Die andere Spur ist schon gesprungen: deren Versatz uebernehmen, damit beide synchron bleiben.
                val adopted = others.firstOrNull { it.offset != track.offset && fits(timeUs + it.offset, last) }
                if (adopted != null) {
                    track.offset = adopted.offset
                } else {
                    track.offset = last + STEP_US - timeUs
                    onJump()
                }
                time = timeUs + track.offset
            }
        }
        track.last = time
        return time
    }

    fun reset() = tracks.clear()

    private fun fits(time: Long, last: Long) = time - last >= -BACK_US && time - last <= FORWARD_US
}
