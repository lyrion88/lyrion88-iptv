package app.iptvplayer.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSettingsTest {
    private val stereo = AudioSettings(output = OutputMode.Stereo)
    private val speech = AudioSettings(speech = SpeechLevel.Light)

    @Test
    fun `Voreinstellung laesst alles unberuehrt`() {
        val default = AudioSettings()
        assertFalse(default.forceDecode)
        for (channels in 1..8) {
            for (device in listOf(2, 6, 10)) assertNull(default.outputChannels(channels, device))
        }
    }

    @Test
    fun `Stereo mischt nur Mehrkanal`() {
        assertTrue(stereo.forceDecode)
        assertNull(stereo.outputChannels(1, 10))
        assertNull(stereo.outputChannels(2, 10))
        assertEquals(2, stereo.outputChannels(6, 10))
        assertEquals(2, stereo.outputChannels(8, 10))
    }

    @Test
    fun `Bearbeitung behaelt Mehrkanal, wenn das Geraet ihn annimmt`() {
        assertTrue(speech.forceDecode)
        assertEquals(6, speech.outputChannels(6, 6))
        assertEquals(2, speech.outputChannels(6, 2))
        assertEquals(1, speech.outputChannels(1, 2))
        assertEquals(2, AudioSettings(night = true).outputChannels(2, 2))
        assertNull(speech.outputChannels(12, 10))
    }

    @Test
    fun `Neuaufbau nur, wenn sich der Weg aendert`() {
        assertEquals(speech.path, speech.copy(speech = SpeechLevel.Strong).path)
        assertEquals(speech.path, speech.copy(night = true).path)
        assertEquals(AudioSettings().path, AudioSettings(delayMs = 100).path)
        assertNotEquals(AudioSettings().path, speech.path)
        assertNotEquals(AudioSettings().path, stereo.path)
        assertNotEquals(AudioSettings().path, AudioSettings(decoder = DecoderChoice.Bundled).path)
    }

    @Test
    fun `Mitgelieferter Dekoder dekodiert, ohne den Ton zu bearbeiten`() {
        val bundled = AudioSettings(decoder = DecoderChoice.Bundled)
        assertTrue(bundled.forceDecode)
        assertNull(bundled.outputChannels(6, 2))
    }

    @Test
    fun `Versatz in Schritten und Grenzen`() {
        val settings = AudioSettings()
        assertEquals(500, settings.withDelay(900).delayMs)
        assertEquals(-500, settings.withDelay(-900).delayMs)
        assertEquals(25, settings.withDelay(30).delayMs)
        assertEquals(-25, settings.withDelay(-30).delayMs)
    }

    @Test
    fun `Ton spaeter heisst Stelle weiter vorn`() {
        assertEquals(1_000_000L, delayedPositionUs(1_000_000, 0, 1f))
        assertEquals(1_200_000L, delayedPositionUs(1_000_000, 200, 1f))
        assertEquals(800_000L, delayedPositionUs(1_000_000, -200, 1f))
        assertEquals(1_300_000L, delayedPositionUs(1_000_000, 200, 1.5f))
    }
}
