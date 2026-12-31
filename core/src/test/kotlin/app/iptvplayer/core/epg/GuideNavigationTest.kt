package app.iptvplayer.core.epg

import app.iptvplayer.core.Programme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideNavigationTest {
    private val bounds = GuideBounds(0, 2 * DAY_MS, 150 * MINUTE_MS)

    private fun min(value: Int) = value * MINUTE_MS

    private fun programme(from: Int, to: Int) = Programme("c", min(from), min(to), "$from-$to")

    private fun row(vararg programmes: Programme) = timeline(programmes.toList(), bounds.startMs, bounds.endMs)

    private fun List<Segment>.titleAt(position: GuidePosition) = segmentAt(position.anchorMs).programme?.title

    private fun assertContiguous(segments: List<Segment>, from: Long, to: Long) {
        assertEquals(from, segments.first().startMs)
        assertEquals(to, segments.last().endMs)
        segments.zipWithNext { a, b -> assertEquals(a.endMs, b.startMs) }
        assertTrue(segments.all { it.durationMs > 0 })
    }

    private fun assertAnchorVisible(position: GuidePosition) {
        assertTrue(position.anchorMs >= position.viewStartMs)
        assertTrue(position.anchorMs < position.viewStartMs + bounds.spanMs)
    }

    @Test
    fun timelineFillsGaps() {
        val result = row(programme(30, 60), programme(90, 120))
        assertContiguous(result, bounds.startMs, bounds.endMs)
        assertEquals(listOf(null, "30-60", null, "90-120", null), result.map { it.programme?.title })
    }

    @Test
    fun timelineWithoutDataIsOneGap() {
        val result = row()
        assertEquals(1, result.size)
        assertNull(result.single().programme)
        assertContiguous(result, bounds.startMs, bounds.endMs)
    }

    @Test
    fun timelineClipsOverlapsAndIgnoresEmptyOnes() {
        val result = timeline(
            listOf(programme(-20, 30), programme(20, 60), programme(40, 50), programme(60, 60), programme(60, 500)),
            0,
            min(100),
        )
        assertContiguous(result, 0, min(100))
        assertEquals(listOf("-20-30", "20-60", "60-500"), result.map { it.programme?.title })
    }

    @Test
    fun timelineSwallowsTinyGaps() {
        val result = timeline(
            listOf(Programme("c", 0, min(30), "a"), Programme("c", min(30) + 20_000, min(60) - 1, "b")),
            0,
            min(60),
        )
        assertContiguous(result, 0, min(60))
        assertEquals(2, result.size)
    }

    @Test
    fun indexAtUsesExclusiveEnd() {
        val result = row(programme(0, 30), programme(30, 60))
        assertEquals("0-30", result.segmentAt(min(30) - 1).programme?.title)
        assertEquals("30-60", result.segmentAt(min(30)).programme?.title)
        assertEquals("0-30", result.segmentAt(-5).programme?.title)
        assertEquals(result.lastIndex, result.indexAt(bounds.endMs + 5))
    }

    @Test
    fun guideCoversYesterdayToSevenDaysAhead() {
        val now = 100 * DAY_MS + min(75)
        val guide = guideBounds(now, 150 * MINUTE_MS)
        assertEquals(99 * DAY_MS + min(60), guide.startMs)
        assertEquals(107 * DAY_MS + min(90), guide.endMs)
        assertEquals(GuidePosition(now, 100 * DAY_MS + min(60)), guide.positionAt(now))
    }

    @Test
    fun rightAndLeftWalkThroughProgrammesAndGaps() {
        val segments = row(programme(0, 45), programme(45, 90), programme(120, 180))
        var position = GuidePosition(0, 0)
        val seen = mutableListOf(segments.titleAt(position))
        repeat(3) {
            position = bounds.moveRight(segments, position)
            assertAnchorVisible(position)
            seen.add(segments.titleAt(position))
        }
        assertEquals(listOf("0-45", "45-90", null, "120-180"), seen)
        val back = mutableListOf<String?>()
        repeat(3) {
            position = bounds.moveLeft(segments, position)
            assertAnchorVisible(position)
            back.add(segments.titleAt(position))
        }
        assertEquals(listOf(null, "45-90", "0-45"), back)
    }

    @Test
    fun rightScrollsToShowTheNextProgramme() {
        val segments = row(programme(0, 120), programme(120, 210))
        val position = bounds.moveRight(segments, GuidePosition(0, 0))
        assertEquals("120-210", segments.titleAt(position))
        assertEquals(min(60), position.viewStartMs)
        assertAnchorVisible(position)
    }

    @Test
    fun leftScrollsBackToTheStartOfThePreviousProgramme() {
        val segments = row(programme(0, 70), programme(70, 140))
        val position = bounds.moveLeft(segments, GuidePosition(min(90), min(90)))
        assertEquals("0-70", segments.titleAt(position))
        assertEquals(GuidePosition(0, 0), position)
    }

    @Test
    fun longProgrammeIsPagedNotSkipped() {
        val segments = row(programme(0, 400), programme(400, 430))
        var position = GuidePosition(0, 0)

        position = bounds.moveRight(segments, position)
        assertEquals("0-400", segments.titleAt(position))
        assertEquals(min(120), position.viewStartMs)
        position = bounds.moveRight(segments, position)
        assertEquals("0-400", segments.titleAt(position))
        assertEquals(min(240), position.viewStartMs)
        position = bounds.moveRight(segments, position)
        assertEquals("0-400", segments.titleAt(position))
        position = bounds.moveRight(segments, position)
        assertEquals("400-430", segments.titleAt(position))
        assertAnchorVisible(position)

        position = bounds.moveLeft(segments, position)
        assertEquals("0-400", segments.titleAt(position))
        assertAnchorVisible(position)
        repeat(4) {
            position = bounds.moveLeft(segments, position)
            assertEquals("0-400", segments.titleAt(position))
            assertAnchorVisible(position)
        }
        assertEquals(0L, position.viewStartMs)
    }

    @Test
    fun rowWithoutDataPagesAndStopsAtBothEdges() {
        val segments = row()
        var position = GuidePosition(0, 0)
        assertEquals(position, bounds.moveLeft(segments, position))

        repeat(40) {
            position = bounds.moveRight(segments, position)
            assertAnchorVisible(position)
        }
        assertEquals(bounds.maxViewStartMs, position.viewStartMs)
        assertEquals(position, bounds.moveRight(segments, position))

        repeat(40) { position = bounds.moveLeft(segments, position) }
        assertEquals(0L, position.viewStartMs)
    }

    @Test
    fun edgesOfTheWindowDoNotMove() {
        val last = (2 * DAY_MS / MINUTE_MS).toInt()
        val segments = row(programme(0, 30), programme(last - 30, last))
        val start = GuidePosition(0, 0)
        assertEquals(start, bounds.moveLeft(segments, start))
        val end = GuidePosition(min(last - 30), bounds.maxViewStartMs)
        assertEquals(end, bounds.moveRight(segments, end))
    }

    @Test
    fun anchorStaysWhenChangingRows() {
        // Zeilenwechsel aendert die Position nicht; dieselbe Zeit trifft je Zeile die passende Sendung.
        val rows = listOf(
            row(programme(0, 60), programme(60, 90)),
            row(programme(0, 200)),
            row(),
            row(programme(0, 70), programme(70, 140)),
        )
        val position = GuidePosition(min(65), 0)
        assertEquals(listOf("60-90", "0-200", null, "0-70"), rows.map { it.titleAt(position) })
    }

    @Test
    fun dayJumpKeepsTheOffsetAndClamps() {
        val start = GuidePosition(min(60), min(30))
        val forward = bounds.jumpDays(start, 1)
        assertEquals(GuidePosition(DAY_MS + min(60), DAY_MS + min(30)), forward)
        assertEquals(start, bounds.jumpDays(forward, -1))

        val clamped = bounds.jumpDays(forward, 5)
        assertEquals(bounds.maxViewStartMs, clamped.viewStartMs)
        assertAnchorVisible(clamped)
        assertEquals(clamped, bounds.jumpDays(clamped, 1))
        assertEquals(0L, bounds.jumpDays(start, -3).viewStartMs)
    }

    @Test
    fun randomWalkKeepsSelectionVisibleAndNeverSkips() {
        val random = java.util.Random(7)
        repeat(200) {
            val programmes = mutableListOf<Programme>()
            var time = random.nextInt(100)
            while (time < 2880) {
                val length = 5 + random.nextInt(if (random.nextInt(10) == 0) 500 else 120)
                if (random.nextInt(8) != 0) programmes.add(programme(time, time + length))
                time += length
            }
            val segments = timeline(programmes, bounds.startMs, bounds.endMs)
            var position = bounds.positionAt(min(random.nextInt(2880)))
            repeat(100) {
                val before = segments.indexAt(position.anchorMs)
                val right = random.nextBoolean()
                position = if (right) bounds.moveRight(segments, position) else bounds.moveLeft(segments, position)
                val step = segments.indexAt(position.anchorMs) - before
                assertTrue("step $step", if (right) step in 0..1 else step in -1..0)
                assertAnchorVisible(position)
                assertTrue(position.viewStartMs in bounds.startMs..bounds.maxViewStartMs)
                assertEquals(0L, position.viewStartMs % HALF_HOUR_MS)
            }
        }
    }

    @Test
    fun rowsFollowTheSelectionWithMargin() {
        assertEquals(0, firstVisibleRow(0, 0, 7, 500, 2))
        assertEquals(0, firstVisibleRow(0, 4, 7, 500, 2))
        assertEquals(1, firstVisibleRow(0, 5, 7, 500, 2))
        assertEquals(8, firstVisibleRow(20, 10, 7, 500, 2))
        assertEquals(493, firstVisibleRow(493, 499, 7, 500, 2))
        assertEquals(0, firstVisibleRow(0, 2, 7, 3, 2))
    }

    @Test
    fun timeAndXRoundTrip() {
        val x = timeToX(min(75), 0, bounds.spanMs, 1500f)
        assertEquals(750f, x, 0.01f)
        assertEquals(min(75), xToTime(x, 0, bounds.spanMs, 1500f))
        assertNotNull(blockRange(0, 1, HOUR_MS))
        assertEquals(0L..0L, blockRange(0, HOUR_MS, HOUR_MS))
        assertEquals(0L..1L, blockRange(HOUR_MS - 1, HOUR_MS + 1, HOUR_MS))
        assertEquals(-1L..0L, blockRange(-1, 1, HOUR_MS))
    }
}
