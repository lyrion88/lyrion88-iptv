package app.iptvplayer.core.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val RATE = 48_000

class AudioEnhancerTest {
    private val layouts = listOf(1 to 1, 2 to 2, 6 to 6, 8 to 8, 6 to 2, 8 to 2)

    private fun enhancer(inputs: Int, outputs: Int, speech: SpeechLevel = SpeechLevel.Off, night: Boolean = false) =
        AudioEnhancer(RATE, inputs, outputs).also {
            it.speech = speech
            it.night = night
            it.reset()
        }

    private fun AudioEnhancer.run(input: FloatArray): FloatArray {
        val frames = input.size / inputChannels
        val output = FloatArray(frames * outputChannels)
        process(input, output, frames)
        return output
    }

    private fun signal(channels: Int, seconds: Double, value: (channel: Int, t: Double) -> Double): FloatArray {
        val frames = (RATE * seconds).toInt()
        return FloatArray(frames * channels) { value(it % channels, (it / channels).toDouble() / RATE).toFloat() }
    }

    private fun sine(t: Double, hz: Int) = sin(2 * PI * hz * t)

    private fun FloatArray.channel(channels: Int, c: Int, skipFrames: Int = 0) =
        FloatArray(size / channels - skipFrames) { this[(it + skipFrames) * channels + c] }

    private fun rmsDb(values: FloatArray) = 20 * log10(sqrt(values.sumOf { it.toDouble() * it } / values.size) + 1e-12)

    @Test
    fun `Vollaussteuerung auf allen Kanaelen uebersteuert nie`() {
        val square = { _: Int, t: Double -> if (sine(t, 2500) >= 0) 1.0 else -1.0 }
        val random = Random(1)
        for ((inputs, outputs) in layouts) {
            for (speech in SpeechLevel.entries) {
                for (night in listOf(false, true)) {
                    val loud = signal(inputs, 0.3, square)
                    val noise = FloatArray(RATE / 2 * inputs) { if (random.nextBoolean()) 1f else -1f }
                    // Leise, dann schlagartig voll: hier steht der Nachtmodus auf Anheben.
                    val burst = signal(inputs, 3.0) { _, t -> (if (t < 2.5) 0.01 else 1.0) * sine(t, 2500) }
                    for (input in listOf(loud, noise, burst)) {
                        val peak = enhancer(inputs, outputs, speech, night).run(input).maxOf { abs(it) }
                        assertTrue("$inputs>$outputs $speech $night: $peak", peak <= Limiter.CEILING + 1e-4f)
                    }
                }
            }
        }
    }

    @Test
    fun `Stille bleibt Stille`() {
        for ((inputs, outputs) in layouts) {
            val output = enhancer(inputs, outputs, SpeechLevel.Strong, night = true).run(FloatArray(RATE * inputs))
            assertTrue(output.all { it == 0f })
        }
    }

    @Test
    fun `Ohne Wunsch bleibt gleiche Kanalzahl unveraendert`() {
        for (channels in listOf(1, 2, 6, 8)) {
            val input = signal(channels, 0.1) { c, t -> 0.5 * sine(t, 200 + c * 100) }
            assertArrayEquals(input, enhancer(channels, channels).run(input), 1e-6f)
        }
    }

    @Test
    fun `Links und rechts bleiben getrennt`() {
        for (speech in SpeechLevel.entries) {
            for (night in listOf(false, true)) {
                val stereo = enhancer(2, 2, speech, night).run(signal(2, 0.5) { c, t -> if (c == 0) sine(t, 1000) else 0.0 })
                assertTrue(stereo.channel(2, 1).all { it == 0f })
                assertTrue(stereo.channel(2, 0).any { abs(it) > 0.1f })
                for (inputs in listOf(6, 8)) {
                    // FL, BL und bei 7.1 SL.
                    for (left in listOfNotNull(0, 4, 6.takeIf { inputs == 8 })) {
                        val input = signal(inputs, 0.2) { c, t -> if (c == left) sine(t, 1000) else 0.0 }
                        val down = enhancer(inputs, 2, speech, night).run(input)
                        assertTrue("$inputs $left", down.channel(2, 1).all { it == 0f })
                        assertTrue("$inputs $left", down.channel(2, 0).any { abs(it) > 0.1f })
                    }
                }
            }
        }
    }

    @Test
    fun `Abmischen setzt jeden Kanal an seinen Platz`() {
        // FL FR FC LFE BL BR
        val expected = mapOf(0 to (0.5f to 0f), 1 to (0f to 0.5f), 2 to (0.5f to 0.5f), 3 to (0f to 0f), 4 to (0.5f to 0f), 5 to (0f to 0.5f))
        for ((channel, sides) in expected) {
            val input = FloatArray(6 * 100) { if (it % 6 == channel) 0.5f else 0f }
            val output = enhancer(6, 2).run(input)
            assertEquals("links $channel", sides.first > 0, output[0] != 0f)
            assertEquals("rechts $channel", sides.second > 0, output[1] != 0f)
        }
    }

    @Test
    fun `Sprache hebt den Center gegenueber dem Rest`() {
        for ((outputs, gains) in listOf(2 to listOf(4.0, 8.0), 6 to listOf(4.5, 9.0))) {
            fun ratio(speech: SpeechLevel): Double {
                val input = signal(6, 0.5) { c, t -> if (c == 2) 0.1 * sine(t, 800) else if (c == 0) 0.1 * sine(t, 300) else 0.0 }
                val out = enhancer(6, outputs, speech).run(input)
                // Center liegt rechts allein (abgemischt) bzw. auf Kanal 2.
                val center = out.channel(outputs, if (outputs == 2) 1 else 2)
                val rightMinusLeft = out.channel(outputs, 0).let { left ->
                    if (outputs == 2) FloatArray(left.size) { left[it] - center[it] } else left
                }
                return rmsDb(center) - rmsDb(rightMinusLeft)
            }
            val off = ratio(SpeechLevel.Off)
            assertEquals(gains[0], ratio(SpeechLevel.Light) - off, 0.3)
            assertEquals(gains[1], ratio(SpeechLevel.Strong) - off, 0.3)
        }
    }

    @Test
    fun `Bei Stereo hebt Sprache den Praesenzbereich`() {
        fun level(speech: SpeechLevel, hz: Int): Double {
            val out = enhancer(2, 2, speech).run(signal(2, 0.5) { _, t -> 0.1 * sine(t, hz) })
            return rmsDb(out.channel(2, 0, RATE / 10))
        }
        for ((speech, boost) in listOf(SpeechLevel.Light to 3.0, SpeechLevel.Strong to 6.0)) {
            val relative = (level(speech, 2500) - level(SpeechLevel.Off, 2500)) -
                (level(speech, 150) - level(SpeechLevel.Off, 150))
            assertEquals(boost, relative, 0.5)
        }
    }

    @Test
    fun `Nachtmodus verringert den Abstand zwischen leise und laut`() {
        val compressor = enhancer(2, 2, night = true)
        fun settled(db: Double): Double {
            compressor.reset()
            val amplitude = Math.pow(10.0, db / 20) * sqrt(2.0)
            val out = compressor.run(signal(2, 8.0) { _, t -> amplitude * sine(t, 1000) })
            return rmsDb(out.channel(2, 0, RATE * 7))
        }
        val quiet = settled(-40.0)
        val loud = settled(-8.0)
        assertEquals(-32.0, quiet, 0.7)
        assertEquals(-18.7, loud, 1.0)
        assertEquals(-24.0, settled(-24.0), 0.7)
        // Rauschen unter -65 dBFS wird nicht angehoben.
        assertEquals(-70.0, settled(-70.0), 0.5)
    }

    @Test
    fun `Nachtmodus pumpt nicht in Sprechpausen`() {
        // Laut, 0,3 s Pause mit leisem Rest, wieder laut.
        val input = signal(2, 4.0) { _, t -> (if (t in 2.0..2.3) 0.01 else 0.5) * sine(t, 1000) }
        val out = enhancer(2, 2, night = true).run(input).channel(2, 0)
        fun gainAt(t: Double): Double {
            val from = (t * RATE).toInt()
            val range = from until from + 480
            return range.maxOf { abs(out[it]) }.toDouble() / range.maxOf { abs(input[it * 2]) }
        }
        assertEquals(20 * log10(gainAt(1.9)), 20 * log10(gainAt(2.25)), 0.5)
    }

    @Test
    fun `Umschalten waehrend der Wiedergabe springt nicht`() {
        // Gleichspannung macht jeden Sprung der Verstaerkung sichtbar.
        for ((inputs, outputs) in layouts) {
            val input = FloatArray(RATE / 10 * inputs) { 0.2f }
            val enhancer = enhancer(inputs, outputs)
            var last = enhancer.run(input)
            var biggest = 0f
            val steps = listOf(
                SpeechLevel.Strong to false, SpeechLevel.Light to true, SpeechLevel.Off to false,
            )
            for ((speech, night) in steps) {
                enhancer.speech = speech
                enhancer.night = night
                val next = enhancer.run(input)
                var previous = last.copyOfRange(last.size - outputs, last.size)
                for (i in next.indices) {
                    biggest = maxOf(biggest, abs(next[i] - previous[i % outputs]))
                    previous[i % outputs] = next[i]
                }
                last = next
            }
            assertTrue("$inputs>$outputs: $biggest", biggest < 0.01f)
        }
    }

    @Test
    fun `Stueckelung aendert nichts`() {
        val input = signal(6, 0.4) { c, t -> 0.4 * sine(t, 200 + c * 90) }
        val whole = enhancer(6, 2, SpeechLevel.Strong, night = true).run(input)
        val pieces = enhancer(6, 2, SpeechLevel.Strong, night = true)
        var at = 0
        val joined = ArrayList<Float>()
        val random = Random(3)
        while (at < input.size) {
            val frames = minOf(1 + random.nextInt(700), (input.size - at) / 6)
            joined.addAll(pieces.run(input.copyOfRange(at, at + frames * 6)).asList())
            at += frames * 6
        }
        assertArrayEquals(whole, joined.toFloatArray(), 0f)
    }

    @Test
    fun `PCM 16 Bit und Float hin und zurueck`() {
        val values = floatArrayOf(0f, 0.5f, -0.5f, 1f, -1f, 2f, -2f)
        for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            val buffer = ByteBuffer.allocate(64).order(order)
            val back = FloatArray(values.size)
            buffer.writePcm16(2, values, values.size)
            buffer.readPcm16(2, back, values.size)
            assertArrayEquals(floatArrayOf(0f, 0.5f, -0.5f, 32767 / 32768f, -1f, 32767 / 32768f, -1f), back, 0f)
            buffer.writePcmFloat(4, values, values.size)
            buffer.readPcmFloat(4, back, values.size)
            assertArrayEquals(values, back, 0f)
        }
    }

    /** Kein harter Grenzwert fuer die Zeit, nur die Zahl fuer den Bericht. */
    @Test
    fun `Rechenaufwand`() {
        for ((inputs, outputs) in listOf(2 to 2, 6 to 2, 6 to 6, 8 to 2)) {
            val frames = 1024
            val enhancer = enhancer(inputs, outputs, SpeechLevel.Strong, night = true)
            val buffer = ByteBuffer.allocateDirect(frames * inputs * 2).order(ByteOrder.nativeOrder())
            val result = ByteBuffer.allocateDirect(frames * outputs * 2).order(ByteOrder.nativeOrder())
            val input = FloatArray(frames * inputs)
            val output = FloatArray(frames * outputs)
            val random = Random(5)
            repeat(frames * inputs) { buffer.putShort(it * 2, random.nextInt(-20000, 20000).toShort()) }
            fun pass() {
                buffer.readPcm16(0, input, input.size)
                enhancer.process(input, output, frames)
                result.writePcm16(0, output, output.size)
            }
            repeat(2_000) { pass() }
            val rounds = RATE * 20 / frames
            val started = System.nanoTime()
            repeat(rounds) { pass() }
            val percent = (System.nanoTime() - started) / 1e9 / (rounds * frames.toDouble() / RATE) * 100
            println("Rechenaufwand $inputs>$outputs: %.3f %% eines Kerns".format(percent))
            assertTrue(percent < 25)
        }
    }
}
