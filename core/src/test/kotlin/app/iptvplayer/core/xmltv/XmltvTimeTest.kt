package app.iptvplayer.core.xmltv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class XmltvTimeTest {
    private fun utc(text: String) = LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun readsOffsets() {
        assertEquals(utc("2026-12-29T19:15:00"), parseXmltvTime("20261229201500 +0100"))
        assertEquals(utc("2026-12-29T19:15:00"), parseXmltvTime("20261229201500+0100"))
        assertEquals(utc("2026-12-29T19:15:00"), parseXmltvTime("20261229201500 +01:00"))
        assertEquals(utc("2027-01-01T01:45:00"), parseXmltvTime("20261231201500 -0530"))
        assertEquals(utc("2026-07-01T18:00:00"), parseXmltvTime("20260701200000 CEST"))
    }

    @Test
    fun withoutOffsetIsUtc() {
        assertEquals(utc("2026-12-29T20:15:00"), parseXmltvTime("20261229201500"))
        assertEquals(utc("2026-12-29T20:15:00"), parseXmltvTime(" 20261229201500 Z "))
    }

    @Test
    fun secondsAreOptional() {
        assertEquals(utc("2026-12-29T19:15:00"), parseXmltvTime("202612292015 +0100"))
        assertEquals(utc("2026-12-29T20:15:00"), parseXmltvTime("202612292015"))
    }

    @Test
    fun matchesJavaTimeOverManyYears() {
        var date = LocalDateTime.of(1970, 1, 1, 13, 7, 9)
        while (date.year < 2105) {
            val text = "%04d%02d%02d%02d%02d%02d".format(
                date.year, date.monthValue, date.dayOfMonth, date.hour, date.minute, date.second,
            )
            assertEquals(text, date.toInstant(ZoneOffset.UTC).toEpochMilli(), parseXmltvTime(text))
            date = date.plusDays(17).plusMinutes(61)
        }
    }

    @Test
    fun midnightAsHour24() {
        assertEquals(utc("2026-12-30T00:00:00"), parseXmltvTime("20261229240000"))
    }

    @Test
    fun rejectsBrokenValues() {
        for (text in listOf(
            "", "2026", "20261229", "2026122920150", "20261329201500", "20260230120000", "20261229251500",
            "20261229206100", "20261229201500 +01000000", "20261229201500 XYZ", "20261229201500 +9900",
            "heute", "2026-12-29 20:15",
        )) {
            assertNull(text, parseXmltvTime(text))
        }
    }
}
