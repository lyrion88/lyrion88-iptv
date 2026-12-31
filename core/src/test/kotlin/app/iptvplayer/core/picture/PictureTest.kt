package app.iptvplayer.core.picture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val W = 160
private const val H = 90
private const val GREY = 0xFF808080.toInt()
private const val NOISE = 0xFF0C0C0C.toInt()

class PictureTest {
    /** Graues Rechteck auf fast schwarzem Grund. */
    private fun frame(left: Int, top: Int, right: Int, bottom: Int) = IntArray(W * H) {
        if (it % W in left until right && it / W in top until bottom) GREY else NOISE
    }

    private fun bars(x: Int, y: Int) = findBars(frame(x, y, W - x, H - y), W, H)!!

    @Test
    fun `volles Bild hat keine Balken`() = assertEquals(BarSample(PictureArea.Full, true), bars(0, 0))

    @Test
    fun `Balken oben und unten oder rundum`() {
        assertEquals(BarSample(PictureArea(1f, 68f / 90), true), bars(0, 10))
        assertEquals(BarSample(PictureArea(118f / 160, 68f / 90), true), bars(20, 10))
    }

    @Test
    fun `schwarzes Bild sagt nichts`() = assertNull(findBars(IntArray(W * H) { NOISE }, W, H))

    @Test
    fun `ungleiche Raender nehmen den kleineren`() {
        val sample = findBars(frame(0, 10, W, H - 30), W, H)!!
        assertEquals(68f / 90, sample.area.height, 0.001f)
        assertFalse(sample.clearEdges)
    }

    @Test
    fun `einzelner heller Fleck ist kein Bildrand`() {
        val pixels = frame(0, 0, 0, 0)
        for (x in 60 until 100) for (y in 30 until 60) if ((x + y) % 7 == 0) pixels[y * W + x] = GREY
        assertFalse(findBars(pixels, W, H)!!.clearEdges)
    }

    @Test
    fun `schneidet erst nach mehreren gleichen Bildern und gibt schnell frei`() {
        val detector = BarDetector()
        repeat(3) { detector.add(bars(20, 11), WIDE) }
        assertEquals(PictureArea.Full, detector.area)
        detector.add(bars(20, 11), WIDE)
        assertEquals(bars(20, 11).area, detector.area)

        detector.add(bars(0, 0), WIDE)
        detector.add(bars(20, 11), WIDE)
        assertEquals(bars(20, 11).area, detector.area)
        repeat(2) { detector.add(bars(0, 0), WIDE) }
        assertEquals(PictureArea.Full, detector.area)
        repeat(14) { detector.add(bars(20, 11), WIDE) }
        assertEquals(PictureArea.Full, detector.area)
        detector.add(bars(20, 11), WIDE)
        assertEquals(bars(20, 11).area, detector.area)
    }

    @Test
    fun `kleines Logo auf Schwarz loest keinen Ausschnitt aus`() {
        val detector = BarDetector()
        repeat(20) { detector.add(findBars(frame(60, 30, 100, 60), W, H)!!, WIDE) }
        assertEquals(PictureArea.Full, detector.area)
    }

    @Test
    fun `SD ohne Angabe gilt als 16 zu 9`() {
        assertEquals(WIDE, frameAspect(720, 576, 1f), 0.001f)
        assertEquals(WIDE, frameAspect(720, 480, 1f), 0.001f)
        assertEquals(1.364f, frameAspect(720, 576, 12f / 11), 0.001f)
        assertEquals(CLASSIC, frameAspect(640, 480, 1f), 0.001f)
        assertEquals(WIDE, frameAspect(1920, 1080, 1f), 0.001f)
        assertEquals(720f / 304, frameAspect(720, 304, 1f), 0.001f)
    }

    @Test
    fun `Bezeichnungen`() {
        assertEquals("4:3", aspectName(CLASSIC))
        assertEquals("16:9", aspectName(WIDE))
        assertEquals("21:9", aspectName(2.39f))
        assertEquals("1,85:1", aspectName(1.85f))
        assertEquals("2:1", aspectName(2f))
    }

    @Test
    fun `16 zu 9 im 4 zu 3 Bild fuellt den Fernseher`() {
        val area = PictureArea(1f, 0.75f)
        val (width, height) = frameSize(1920f, 1080f, CLASSIC, area)
        assertEquals(1920f, width, 0.5f)
        assertEquals(1440f, height, 0.5f)
    }

    @Test
    fun `Zoom ist immer sichtbar und fuellt den Fernseher`() {
        assertEquals(115, startZoom(WIDE, PictureArea.Full))
        assertEquals(115, startZoom(1.85f, PictureArea.Full))
        assertEquals(135, startZoom(2.39f, PictureArea.Full))
        assertEquals(135, startZoom(WIDE, PictureArea(1f, WIDE / 2.39f)))
        assertEquals(135, startZoom(CLASSIC, PictureArea.Full))
        assertEquals(115, startZoom(0f, PictureArea.Full))
    }

    @Test
    fun `21 zu 9 bleibt vollstaendig, Zoom fuellt`() {
        val area = PictureArea(1f, WIDE / 2.39f)
        assertEquals(1920f, frameSize(1920f, 1080f, WIDE, area).first, 0.5f)
        assertTrue(frameSize(1920f, 1080f, WIDE, area, fill = true).second * area.height >= 1079.5f)
    }
}
