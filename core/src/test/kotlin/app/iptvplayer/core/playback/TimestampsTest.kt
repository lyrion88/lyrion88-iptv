package app.iptvplayer.core.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SECOND = 1_000_000L
private const val VIDEO = 1
private const val AUDIO = 2

/** Bild und Ton abwechselnd im 40-ms-Takt, wie in einem TS-Stream. */
private class Muxed {
    var jumps = 0
    val smoother = TimestampSmoother { jumps++ }
    val video = mutableListOf<Long>()
    val audio = mutableListOf<Long>()

    fun play(fromUs: Long, seconds: Int, videoShift: Long = 0, withVideo: Boolean = true) {
        for (i in 0 until seconds * 25) {
            val time = fromUs + i * 40_000L
            if (withVideo) video += smoother.adjust(VIDEO, time + videoShift, true)
            audio += smoother.adjust(AUDIO, time, true)
        }
    }

    fun largestStep(times: List<Long>) = times.zipWithNext { a, b -> b - a }.maxOf { kotlin.math.abs(it) }
    fun drift() = video.last() - audio.last()
}

class TimestampsTest {
    @Test
    fun `wiederholte Datei bleibt durchgehend und synchron`() {
        val stream = Muxed()
        repeat(5) { stream.play(0, 20) }
        assertTrue(stream.largestStep(stream.video) <= 100_000)
        assertTrue(stream.largestStep(stream.audio) <= 100_000)
        assertEquals(0, stream.drift())
        assertEquals(4, stream.jumps)
    }

    @Test
    fun `Sprung nach vorn in beiden Spuren`() {
        val stream = Muxed()
        stream.play(0, 10)
        stream.play(500 * SECOND, 10)
        assertTrue(stream.largestStep(stream.video) <= 100_000)
        assertEquals(0, stream.drift())
        assertEquals(1, stream.jumps)
    }

    @Test
    fun `Sprung nur im Bild wird ausgeglichen`() {
        val stream = Muxed()
        stream.play(0, 10)
        stream.play(10 * SECOND, 10, videoShift = 30 * SECOND)
        assertTrue(stream.largestStep(stream.video) <= 100_000)
        assertTrue(kotlin.math.abs(stream.drift()) <= 100_000)
        assertEquals(1, stream.jumps)
    }

    @Test
    fun `Luecke nur im Bild bleibt eine Luecke, sonst lief der Ton davon`() {
        val stream = Muxed()
        stream.play(0, 10)
        stream.play(10 * SECOND, 15, withVideo = false)
        stream.play(25 * SECOND, 5)
        assertEquals(0, stream.drift())
        assertEquals(0, stream.jumps)
    }

    @Test
    fun `vertauschte Reihenfolge durch B-Bilder ist kein Sprung`() {
        val stream = Muxed()
        listOf(0L, 160, 80, 40, 120, 320, 240, 200, 280).forEach {
            assertEquals(it * 1000, stream.smoother.adjust(VIDEO, it * 1000, true))
        }
        assertEquals(0, stream.jumps)
    }

    @Test
    fun `Untertitel folgen dem Versatz, egal wie selten`() {
        val stream = Muxed()
        stream.play(100 * SECOND, 5)
        assertEquals(101 * SECOND, stream.smoother.adjust(3, 101 * SECOND, false))
        stream.play(0, 5)
        assertTrue(stream.smoother.adjust(3, 2 * SECOND, false) > 104 * SECOND)
        assertEquals(1, stream.jumps)
    }
}
