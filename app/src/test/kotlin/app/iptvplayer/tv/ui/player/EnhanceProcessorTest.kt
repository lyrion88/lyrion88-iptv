package app.iptvplayer.tv.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import app.iptvplayer.core.audio.AudioSettings
import app.iptvplayer.core.audio.OutputMode
import app.iptvplayer.core.audio.SpeechLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(UnstableApi::class)
class EnhanceProcessorTest {
    private var settings = AudioSettings()
    private val processor = EnhanceProcessor({ settings }) { 8 }

    private fun configure(channels: Int, encoding: Int = C.ENCODING_PCM_16BIT): AudioProcessor.AudioFormat {
        val result = processor.configure(AudioProcessor.AudioFormat(48_000, channels, encoding))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        return result
    }

    private fun buffer(bytes: Int) = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

    @Test
    fun `Voreinstellung liegt nicht im Signalweg`() {
        for (channels in listOf(1, 2, 6, 8)) {
            configure(channels)
            assertFalse(processor.isActive)
        }
    }

    @Test
    fun `Stereo mischt 5_1 in 16 Bit und Float`() {
        settings = AudioSettings(output = OutputMode.Stereo)
        for ((encoding, bytes) in listOf(C.ENCODING_PCM_16BIT to 2, C.ENCODING_PCM_FLOAT to 4)) {
            assertEquals(2, configure(6, encoding).channelCount)
            assertTrue(processor.isActive)
            // Mehr als ein Rechenschritt.
            val frames = 2000
            val input = buffer(frames * 6 * bytes)
            for (frame in 0 until frames) {
                // Nur der linke Kanal traegt Ton.
                if (bytes == 2) {
                    input.putShort(frame * 12, 16384)
                } else {
                    input.putFloat(frame * 24, 0.5f)
                }
            }
            processor.queueInput(input)
            assertFalse(input.hasRemaining())
            val output = processor.output
            assertEquals(frames * 2 * bytes, output.remaining())
            val last = (frames - 1) * 2 * bytes
            val left = if (bytes == 2) output.getShort(last) / 32768f else output.getFloat(last)
            val right = if (bytes == 2) output.getShort(last + 2) / 32768f else output.getFloat(last + 4)
            assertEquals(0.5f * 0.707f, left, 0.001f)
            assertEquals(0f, right, 0f)
        }
    }

    @Test
    fun `Stufe wechselt ohne Neuaufbau`() {
        settings = AudioSettings(speech = SpeechLevel.Light)
        assertEquals(6, configure(6).channelCount)
        fun center(): Int {
            val input = buffer(4800 * 12)
            repeat(4800) { input.putShort(it * 12 + 4, 1000) }
            processor.queueInput(input)
            return processor.output.getShort(4799 * 12 + 4).toInt()
        }
        assertEquals(1413, center())
        settings = settings.copy(speech = SpeechLevel.Strong)
        assertEquals(1995, center())
    }

    @Test
    fun `Ende wird gemeldet`() {
        settings = AudioSettings(night = true)
        configure(2)
        processor.queueInput(buffer(400))
        processor.queueEndOfStream()
        assertFalse(processor.isEnded)
        processor.output
        assertTrue(processor.isEnded)
    }
}
