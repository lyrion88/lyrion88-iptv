package app.iptvplayer.tv.ui.details

import app.iptvplayer.core.ProviderException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MINUTE = 60_000L

class DetailsFormatTest {
    @Test
    fun durations() {
        assertEquals("1 Std. 52 Min.", formatDuration(112 * MINUTE))
        assertEquals("48 Min.", formatDuration(48 * MINUTE))
        assertEquals("2 Std.", formatDuration(120 * MINUTE))
        assertEquals("1 Std.", formatDuration(59 * MINUTE + 40_000))
        assertEquals("1 Min.", formatDuration(5_000))
        assertEquals("", formatDuration(0))
        assertEquals("", formatDuration(null))
    }

    @Test
    fun timecodes() {
        assertEquals("0:42:10", formatTimecode(42 * MINUTE + 10_999))
        assertEquals("2:00:05", formatTimecode(120 * MINUTE + 5_000))
        assertEquals("0:00:00", formatTimecode(-5))
    }

    @Test
    fun ratings() {
        assertEquals("★ 7,8", formatRating(7.8f))
        assertEquals("", formatRating(0f))
        assertEquals("", formatRating(null))
    }

    @Test
    fun metaLinesSkipWhatIsMissing() {
        assertEquals("2026 · 1 Std. 52 Min. · Drama · ★ 7,8", movieMeta(2026, 112 * MINUTE, "Drama", 7.8f))
        assertEquals("Drama", movieMeta(null, null, "Drama", null))
        assertEquals("", movieMeta(0, 0, " ", 0f))
        assertEquals("2025 · 2 Staffeln · Krimi", seriesMeta(2025, 2, "Krimi", null))
        assertEquals("1 Staffel", seriesMeta(null, 1, "", null))
        assertEquals("2025", seriesMeta(2025, 0, "", null))
        assertEquals("Staffel 2 · Folge 3 · 48 Min.", episodeMeta(2, 3, 48 * MINUTE))
        assertEquals("Specials · Folge 1", episodeMeta(0, 1, null))
    }

    @Test
    fun everyProviderErrorHasAGermanText() {
        val texts = listOf(
            ProviderException.WrongCredentials(),
            ProviderException.AccountInactive(),
            ProviderException.Unreachable(),
            ProviderException.InvalidResponse(),
        ).map { errorText(it) }

        assertEquals(4, texts.distinct().size)
        assertTrue(texts.all { it.endsWith(".") })
    }
}
