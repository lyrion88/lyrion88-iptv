package app.iptvplayer.core.xmltv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class XmltvParserTest {
    private class Result : XmltvListener {
        val channels = mutableListOf<XmltvChannel>()
        val programmes = mutableListOf<XmltvProgramme>()
        override fun channel(channel: XmltvChannel) {
            channels.add(channel)
        }

        override fun programme(programme: XmltvProgramme) {
            programmes.add(programme)
        }
    }

    private fun parse(bytes: ByteArray) = Result().also { XmltvParser.parse(bytes.inputStream(), it) }
    private fun parse(xml: String) = parse(xml.toByteArray())
    private fun tv(body: String) = """<?xml version="1.0" encoding="UTF-8"?><tv>$body</tv>"""
    private fun programme(start: String, stop: String?, title: String, channel: String = "a") =
        """<programme channel="$channel" start="$start"${stop?.let { " stop=\"$it\"" }.orEmpty()}>""" +
            "<title>$title</title></programme>"

    private fun time(text: String) = parseXmltvTime(text)!!

    private fun failure(bytes: ByteArray): XmltvException.Reason {
        try {
            parse(bytes)
        } catch (e: XmltvException) {
            return e.reason
        }
        fail("Kein Fehler")
        error("")
    }

    private fun failure(xml: String) = failure(xml.toByteArray())

    @Test
    fun readsChannelsAndProgrammes() {
        val result = parse(
            """<?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE tv SYSTEM "xmltv.dtd">
            <tv generator-info-name="x">
              <channel id="ard.de">
                <display-name lang="de">Das Erste</display-name>
                <display-name>ARD HD</display-name>
                <icon src="http://example.invalid/a.png"/>
              </channel>
              <programme start="20261229201500 +0100" stop="20261229214500 +0100" channel="ard.de">
                <title lang="de">Tatort</title>
                <sub-title>Die Brücke</sub-title>
                <desc>Ein Fall aus Köln &amp; Umgebung: &#228;rgerlich &lt;laut&gt;.</desc>
                <credits><actor>Jemand</actor></credits>
              </programme>
            </tv>""",
        )
        assertEquals(listOf(XmltvChannel("ard.de", listOf("Das Erste", "ARD HD"))), result.channels)
        assertEquals(
            XmltvProgramme(
                "ard.de",
                time("20261229191500"),
                time("20261229204500"),
                "Tatort",
                "Die Brücke",
                "Ein Fall aus Köln & Umgebung: ärgerlich <laut>.",
            ),
            result.programmes.single(),
        )
    }

    @Test
    fun prefersGermanElseFirstLanguage() {
        val result = parse(
            tv(
                """<programme channel="a" start="202612290000" stop="202612290100">
                <title lang="en">News</title><title lang="de">Nachrichten</title><title lang="fr">Infos</title>
                <desc lang="en">English</desc><desc lang="fr">Français</desc></programme>""",
            ),
        )
        assertEquals("Nachrichten", result.programmes.single().title)
        assertEquals("English", result.programmes.single().description)
    }

    @Test
    fun missingStopUsesNextStartOfSameChannel() {
        val result = parse(
            tv(
                programme("202612291000", null, "A1") +
                    programme("202612291030", null, "B1", "b") +
                    programme("202612291100", "202612291200", "A2") +
                    programme("202612291130", null, "B2", "b"),
            ),
        )
        val stops = result.programmes.associate { it.title to it.stopMs }
        assertEquals(time("202612291100"), stops["A1"])
        assertEquals(time("202612291130"), stops["B1"])
        assertEquals(time("202612291200"), stops["A2"])
        assertEquals(time("202612291130") + XmltvParser.OPEN_END_LIMIT_MS, stops["B2"])
    }

    @Test
    fun missingStopIsCappedAcrossLargeGaps() {
        val result = parse(tv(programme("202612291000", null, "A") + programme("202612311000", null, "B")))
        assertEquals(time("202612291000") + XmltvParser.OPEN_END_LIMIT_MS, result.programmes[0].stopMs)
    }

    @Test
    fun stopBeforeStartCountsAsMissing() {
        val result = parse(
            tv(
                programme("202612291000", "202612290900", "A") +
                    programme("202612291100", "202612291100", "B") +
                    programme("202612291200", "kaputt", "C"),
            ),
        )
        assertEquals(
            listOf("A" to time("202612291100"), "B" to time("202612291200"), "C" to time("202612291800")),
            result.programmes.map { it.title to it.stopMs },
        )
    }

    @Test
    fun skipsUnusableProgrammes() {
        val result = parse(
            tv(
                programme("kaputt", null, "A") +
                    """<programme start="202612291000"><title>ohne Kanal</title></programme>""" +
                    """<programme channel="a" start="202612291000" stop="202612291100"/>""" +
                    programme("202612291200", "202612291300", "gut"),
            ),
        )
        assertEquals(listOf("gut"), result.programmes.map { it.title })
    }

    @Test
    fun endlessDurationIsCapped() {
        val result = parse(tv(programme("202612291000", "203012291000", "A")))
        assertEquals(time("202612291000") + XmltvParser.MAX_DURATION_MS, result.programmes.single().stopMs)
    }

    @Test
    fun skipsUnwantedChannels() {
        val titles = mutableListOf<String>()
        val xml = tv(
            programme("202612291000", null, "A") + programme("202612291000", null, "B", "b") +
                programme("202612291100", "202612291200", "B2", "b"),
        )
        XmltvParser.parse(
            xml.byteInputStream(),
            object : XmltvListener {
                override fun wants(channelId: String) = channelId == "a"
                override fun programme(programme: XmltvProgramme) {
                    titles.add(programme.title)
                }
            },
        )
        assertEquals(listOf("A"), titles)
    }

    @Test
    fun repairsCommonMistakes() {
        val body = tv(
            programme("202612291000", "202612291100", "Tom & Jerry &ndash; M&uuml;ll\u000B!") +
                programme("202612291100", "202612291200", "<![CDATA[R&D &uuml; <b>]]>") +
                "<!-- & --> " +
                programme("202612291200", "202612291300", "AT&T &#11;x &; &#x41;"),
        )
        val result = parse("\n\n   $body")
        assertEquals(
            listOf("Tom & Jerry – Müll !", "R&D &uuml; <b>", "AT&T  x &; A"),
            result.programmes.map { it.title },
        )
    }

    @Test
    fun repairsAcrossBufferBorders() {
        for (padding in 8100..8200 step 7) {
            val title = "x".repeat(400) + " A&B &auml; <![CDATA[&]]>"
            val body = tv(" ".repeat(padding) + programme("202612291000", "202612291100", title))
            assertEquals("x".repeat(400) + " A&B ä &", parse(body).programmes.single().title)
        }
    }

    @Test
    fun readsOtherEncodings() {
        fun document(encoding: String) =
            """<?xml version="1.0" encoding="$encoding"?><tv>${programme("202612291000", null, "Müller")}</tv>"""
        assertEquals("Müller", parse(document("ISO-8859-1").toByteArray(Charsets.ISO_8859_1)).programmes[0].title)
        assertEquals("Müller", parse(document("UTF-16").toByteArray(Charsets.UTF_16)).programmes[0].title)
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        assertEquals("Müller", parse(bom + document("UTF-8").toByteArray()).programmes[0].title)
    }

    @Test
    fun invalidBytesDoNotStopTheImport() {
        // Latin-1-Umlaut in einer angeblichen UTF-8-Datei
        val bytes = tv(programme("202612291000", null, "M?ller")).toByteArray()
        bytes[bytes.indexOf('?'.code.toByte(), from = 45)] = 0xFC.toByte()
        assertEquals("M�ller", parse(bytes).programmes.single().title)
    }

    private fun ByteArray.indexOf(value: Byte, from: Int): Int = (from until size).first { this[it] == value }

    @Test
    fun reportsTruncatedFiles() {
        val full = tv(programme("202612291000", null, "A") + programme("202612291100", null, "B"))
        for (length in listOf(0, 10, 40, full.length / 2, full.length - 30, full.length - 3)) {
            assertEquals("Länge $length", XmltvException.Reason.Truncated, failure(full.substring(0, length)))
        }
    }

    @Test
    fun reportsTruncatedGzip() {
        val packed = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(tv(programme("202612291000", null, "A").repeat(500)).toByteArray()) }
        }.toByteArray()
        try {
            XmltvParser.parse(GZIPInputStream(packed.copyOf(packed.size / 2).inputStream()), Result())
            fail("Kein Fehler")
        } catch (e: XmltvException) {
            assertEquals(XmltvException.Reason.Truncated, e.reason)
        }
    }

    @Test
    fun reportsMalformedAndForeignFiles() {
        assertEquals(XmltvException.Reason.Malformed, failure(tv("<programme></channel>")))
        assertEquals(XmltvException.Reason.Malformed, failure(tv("<a <3>" + "x".repeat(100_000))))
        assertEquals(XmltvException.Reason.NotXmltv, failure("<html><body>Fehler</body></html>"))
        assertEquals(XmltvException.Reason.NotXmltv, failure("{\"user_info\":{}}"))
    }

    @Test
    fun passesReadErrorsOn() {
        val broken = object : InputStream() {
            private val head = """<tv><channel id="a">""".toByteArray()
            private var position = 0
            override fun read(): Int = if (position < head.size) head[position++].toInt() else throw IOException("weg")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b[off] = read().toByte()
                return 1
            }
        }
        try {
            XmltvParser.parse(broken, Result())
            fail("Kein Fehler")
        } catch (e: IOException) {
            assertEquals("weg", e.message)
        }
    }

    @Test
    fun passesListenerExceptionsOn() {
        class Stop : RuntimeException()
        for (listener in listOf(
            object : XmltvListener {
                override fun programme(programme: XmltvProgramme) = throw Stop()
            },
            object : XmltvListener {
                override fun wants(channelId: String): Boolean = throw Stop()
                override fun programme(programme: XmltvProgramme) = Unit
            },
        )) {
            try {
                XmltvParser.parse(tv(programme("202612291000", "202612291100", "A")).byteInputStream(), listener)
                fail("Kein Fehler")
            } catch (_: Stop) {
            }
        }
    }

    @Test
    fun ignoresExternalEntities() {
        val secret = File.createTempFile("secret", ".txt").apply {
            writeText("GEHEIM")
            deleteOnExit()
        }
        val result = runCatching {
            parse(
                """<?xml version="1.0"?>
                <!DOCTYPE tv [ <!ENTITY xxe SYSTEM "${secret.toURI()}"> ]>
                <tv>${programme("202612291000", null, "A&xxe;B")}</tv>""",
            )
        }
        assertFalse(result.getOrNull()?.programmes.orEmpty().any { "GEHEIM" in it.title })
        assertFalse(result.exceptionOrNull()?.message.orEmpty().contains("GEHEIM"))
    }

    @Test
    fun loadsNothingFromTheNetwork() {
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
            val url = "http://127.0.0.1:${server.localPort}"
            val result = parse(
                """<?xml version="1.0"?>
                <!DOCTYPE tv SYSTEM "$url/xmltv.dtd" [
                  <!ENTITY % p SYSTEM "$url/p.dtd"> %p;
                  <!ENTITY e SYSTEM "$url/e.txt">
                ]>
                <tv>${programme("202612291000", null, "A&e;")}</tv>""",
            )
            assertEquals(1, result.programmes.size)
            server.soTimeout = 300
            try {
                server.accept().close()
                fail("Der Parser hat eine Verbindung geöffnet")
            } catch (_: SocketTimeoutException) {
            }
        }
    }

    @Test
    fun stopsBloatedEntities() {
        val xml = """<?xml version="1.0"?>
            <!DOCTYPE tv [ <!ENTITY a "${"x".repeat(2_000)}"> ]>
            <tv>${programme("202612291000", null, "&a;".repeat(1_000))}</tv>"""
        assertEquals(XmltvException.Reason.Malformed, failure(xml))
    }

    @Test
    fun longTextsAreCut() {
        val result = parse(tv(programme("202612291000", null, "x".repeat(100_000))))
        assertTrue(result.programmes.single().title.length <= 500)
    }
}
