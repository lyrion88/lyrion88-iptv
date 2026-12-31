package app.iptvplayer.core.xmltv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

private const val CHANNELS = 500
private const val TARGET_BYTES = 100L * 1024 * 1024
private const val MB = 1024.0 * 1024

/** Erzeugt XMLTV erst beim Lesen, damit die Testdaten selbst keinen Speicher belegen. */
private class GeneratedXmltv : InputStream() {
    var bytes = 0L
        private set
    var programmes = 0
        private set
    private var channels = 0
    private var closed = false
    private var chunk = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><!DOCTYPE tv SYSTEM \"xmltv.dtd\"><tv>".toByteArray()
    private var position = 0

    private fun next(): Boolean {
        val text = when {
            channels < CHANNELS -> "<channel id=\"sender$channels.de\"><display-name>Sender $channels</display-name></channel>\n"
                .also { channels++ }
            bytes < TARGET_BYTES -> programme(programmes++)
            !closed -> "</tv>".also { closed = true }
            else -> return false
        }
        chunk = text.toByteArray()
        position = 0
        return true
    }

    private fun programme(n: Int): String {
        val slot = n / CHANNELS
        val day = 1 + slot / 48
        val start = "202612%02d%02d%02d00 +0100".format(minOf(day, 31), slot % 48 / 2, slot % 2 * 30)
        val stop = if (n % 10 == 0) "" else " stop=\"$start\""
        return "<programme start=\"$start\"$stop channel=\"sender${n % CHANNELS}.de\">" +
            "<title lang=\"de\">Sendung $n über Land &amp; Leute</title><sub-title>Folge ${n % 100}</sub-title>" +
            "<desc lang=\"de\">" + "Eine Beschreibung mit Umlauten äöü und etwas Länge. ".repeat(5) + "</desc></programme>\n"
    }

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (position == chunk.size && !next()) return -1
        val count = minOf(len, chunk.size - position)
        System.arraycopy(chunk, position, b, off, count)
        position += count
        bytes += count
        return count
    }
}

class XmltvStressTest {
    private fun usedHeap(): Long {
        val runtime = Runtime.getRuntime()
        repeat(3) { System.gc() }
        return runtime.totalMemory() - runtime.freeMemory()
    }

    @Test(timeout = 40_000)
    fun parsesHundredMegabytesInConstantMemory() {
        val source = GeneratedXmltv()
        var accepted = 0
        var channels = 0
        var peak = 0L
        var samples = 0
        var seen = 0
        val before = usedHeap()
        val started = System.nanoTime()
        var measuring = 0L

        XmltvParser.parse(
            source,
            object : XmltvListener {
                override fun channel(channel: XmltvChannel) {
                    channels++
                }

                override fun wants(channelId: String): Boolean {
                    if (++seen % 50_000 == 0) {
                        val from = System.nanoTime()
                        peak = maxOf(peak, usedHeap())
                        samples++
                        measuring += System.nanoTime() - from
                    }
                    // Jeder fünfte Kanal wird gebraucht.
                    return channelId.substring(6, channelId.length - 3).toInt() % 5 == 0
                }

                override fun programme(programme: XmltvProgramme) {
                    accepted++
                }
            },
        )

        val seconds = (System.nanoTime() - started - measuring) / 1e9
        val growth = (peak - before) / MB
        println(
            "XMLTV-Belastung: %.1f MB, %d Sendungen, %d übernommen, %.1f s, Heap-Zuwachs höchstens %.1f MB (%d Messungen)"
                .format(source.bytes / MB, source.programmes, accepted, seconds, growth, samples),
        )
        assertEquals(CHANNELS, channels)
        assertTrue(source.bytes >= TARGET_BYTES)
        assertTrue(accepted > source.programmes / 6)
        assertTrue(samples >= 3)
        assertTrue("Heap wächst um $growth MB", growth < 16)
    }
}
