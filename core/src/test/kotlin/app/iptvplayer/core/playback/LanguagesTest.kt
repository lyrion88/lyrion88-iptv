package app.iptvplayer.core.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguagesTest {
    @Test
    fun `erkennt uebliche Namen`() {
        for (label in listOf("Deutsch", "German AC3 5.1", "[GER] Stereo", "deu", "DE", "Ton (deutsch)")) {
            assertTrue(label, namesLanguage(label, "de"))
        }
        assertTrue(namesLanguage("Türkçe", "tr"))
        assertTrue(namesLanguage("Englisch", "en"))
    }

    @Test
    fun `Wortteile und andere Sprachen zaehlen nicht`() {
        for (label in listOf(null, "", "English", "Der Film", "Gerald kommentiert", "Audio 1")) {
            assertFalse(label.orEmpty(), namesLanguage(label, "de"))
        }
    }
}
