package app.iptvplayer.core.xmltv

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.EOFException
import java.io.InputStream
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory

data class XmltvChannel(val id: String, val displayNames: List<String>)

data class XmltvProgramme(
    val channelId: String,
    val startMs: Long,
    val stopMs: Long,
    val title: String,
    val subTitle: String = "",
    val description: String = "",
)

interface XmltvListener {
    fun channel(channel: XmltvChannel) {}

    /** Bei false wird die Sendung überlesen, ohne ihre Texte zu sammeln. Wird je Sendung gefragt. */
    fun wants(channelId: String): Boolean = true

    fun programme(programme: XmltvProgramme)
}

class XmltvException(val reason: Reason, val line: Int = -1) : Exception("XMLTV: $reason, Zeile $line") {
    enum class Reason {
        /** Die Datei bricht vor dem Ende ab. */
        Truncated,

        /** Kaputtes XML. */
        Malformed,

        /** Gültiges XML, aber kein XMLTV. */
        NotXmltv,
    }
}

/**
 * Liest XMLTV als Strom. Im Speicher liegt nur das laufende Element, dazu je Kanal höchstens eine
 * Sendung ohne Ende, die auf den Beginn der nächsten wartet. Deshalb kommen solche Sendungen verspätet an.
 */
object XmltvParser {
    /** Dauer einer Sendung ohne brauchbares Ende, wenn auch keine nächste in Reichweite ist. */
    const val OPEN_END_LIMIT_MS = 6 * 3_600_000L

    /** Längere Angaben sind Datenfehler und werden gekürzt. */
    const val MAX_DURATION_MS = 24 * 3_600_000L

    /**
     * Liefert die Einträge in Dateireihenfolge. Wirft [XmltvException] bei Fehlern in den Daten;
     * was bis dahin geliefert wurde, muss der Aufrufer dann selbst verwerfen. Lesefehler und
     * Ausnahmen aus dem [listener] werden unverändert weitergereicht.
     */
    fun parse(input: InputStream, listener: XmltvListener) {
        val handler = Handler(listener)
        var reader: XmlCleaningReader? = null
        try {
            val cleaned = xmlReader(input)
            reader = cleaned
            val factory = SAXParserFactory.newInstance()
            factory.isNamespaceAware = false
            factory.isValidating = false
            runCatching { factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            val xml = factory.newSAXParser().xmlReader
            // Androids Parser kennt nicht alle Merkmale. Der EntityResolver gilt auf beiden Plattformen.
            for (feature in EXTERNAL_FEATURES) runCatching { xml.setFeature(feature, false) }
            xml.contentHandler = handler
            xml.errorHandler = handler
            xml.entityResolver = handler
            xml.parse(InputSource(cleaned))
        } catch (e: Exception) {
            // Der Parser verpackt Ausnahmen aus den Rückrufen teils neu, deshalb zählt die gemerkte.
            handler.failure?.let { throw it }
            throw when (e) {
                is SAXException -> {
                    val line = (e as? SAXParseException)?.lineNumber ?: handler.line()
                    XmltvException(reason(reader, handler.hasRoot), line)
                }
                // Abgeschnittenes gzip
                is EOFException -> XmltvException(XmltvException.Reason.Truncated, handler.line())
                else -> e
            }
        }
        handler.flush()
    }

    private fun reason(reader: XmlCleaningReader?, hasRoot: Boolean): XmltvException.Reason = when {
        !hasRoot && reader?.firstCharacter.let { it != null && it != '<' } -> XmltvException.Reason.NotXmltv
        reader?.endsWithClosingRoot() == true -> XmltvException.Reason.Malformed
        else -> XmltvException.Reason.Truncated
    }

    private val EXTERNAL_FEATURES = listOf(
        "http://xml.org/sax/features/external-general-entities",
        "http://xml.org/sax/features/external-parameter-entities",
        "http://apache.org/xml/features/nonvalidating/load-external-dtd",
    )
}

private const val MAX_TITLE = 500
private const val MAX_DESCRIPTION = 4_000

/** Sammelt den deutschen Text, sonst den ersten. */
private class Localized {
    var text = ""
        private set
    private var german = false

    fun offer(value: String, language: String?) {
        if (value.isEmpty()) return
        val isGerman = language != null &&
            (language.startsWith("de", ignoreCase = true) || language.equals("ger", ignoreCase = true))
        if (text.isEmpty() || (isGerman && !german)) {
            text = value
            german = isGerman
        }
    }

    fun clear() {
        text = ""
        german = false
    }
}

private class Handler(private val listener: XmltvListener) : DefaultHandler() {
    private var locator: org.xml.sax.Locator? = null
    private var depth = 0

    private var channelId: String? = null
    private val displayNames = ArrayList<String>()

    private var programmeChannel: String? = null
    private var startMs = 0L
    private var stopMs: Long? = null
    private val title = Localized()
    private val subTitle = Localized()
    private val description = Localized()

    private val buffer = StringBuilder()
    private var collecting = 0
    private var language: String? = null
    private var characterCount = 0L

    private val open = LinkedHashMap<String, XmltvProgramme>()

    var failure: Throwable? = null
        private set
    var hasRoot = false
        private set

    private inline fun remembering(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            failure = e
            throw e
        }
    }

    fun line(): Int = locator?.lineNumber ?: -1

    override fun setDocumentLocator(locator: org.xml.sax.Locator?) {
        this.locator = locator
    }

    override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))

    override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) =
        remembering { start(qName, attributes) }

    private fun start(qName: String, attributes: Attributes) {
        depth++
        if (depth == 1) {
            if (qName != "tv") throw XmltvException(XmltvException.Reason.NotXmltv, line())
            hasRoot = true
            return
        }
        if (depth == 2) {
            when (qName) {
                "channel" -> {
                    channelId = attributes.getValue("id")?.trim()?.takeIf { it.isNotEmpty() }
                    displayNames.clear()
                }
                "programme" -> startProgramme(attributes)
            }
            return
        }
        if (depth != 3) return
        val limit = when {
            qName == "display-name" && channelId != null -> MAX_TITLE
            programmeChannel == null -> 0
            qName == "title" || qName == "sub-title" -> MAX_TITLE
            qName == "desc" -> MAX_DESCRIPTION
            else -> 0
        }
        if (limit > 0) {
            collecting = limit
            buffer.setLength(0)
            language = attributes.getValue("lang")
        }
    }

    private fun startProgramme(attributes: Attributes) {
        val channel = attributes.getValue("channel")?.trim()?.takeIf { it.isNotEmpty() } ?: return
        if (!listener.wants(channel)) return
        val start = attributes.getValue("start")?.let(::parseXmltvTime) ?: return
        closeOpen(channel, start)
        programmeChannel = channel
        startMs = start
        stopMs = attributes.getValue("stop")?.let(::parseXmltvTime)?.takeIf { it > start }
        title.clear()
        subTitle.clear()
        description.clear()
    }

    /** Die wartende Sendung des Kanals endet mit dem Beginn der nächsten. */
    private fun closeOpen(channel: String, nextStartMs: Long) {
        if (open.isEmpty()) return
        val waiting = open.remove(channel) ?: return
        if (nextStartMs == waiting.startMs) return
        val limit = waiting.startMs + XmltvParser.OPEN_END_LIMIT_MS
        val stop = if (nextStartMs > waiting.startMs) minOf(nextStartMs, limit) else limit
        listener.programme(waiting.copy(stopMs = stop))
    }

    fun flush() {
        for (waiting in open.values) {
            listener.programme(waiting.copy(stopMs = waiting.startMs + XmltvParser.OPEN_END_LIMIT_MS))
        }
        open.clear()
    }

    override fun characters(ch: CharArray, start: Int, length: Int) = remembering {
        // Schutz vor aufgeblähten Entitäten, wo der Parser keinen eigenen hat.
        characterCount += length
        if (characterCount > MAX_CHARACTERS_WITHOUT_ELEMENT) {
            throw XmltvException(XmltvException.Reason.Malformed, line())
        }
        if (collecting > 0 && buffer.length < collecting) {
            buffer.append(ch, start, minOf(length, collecting - buffer.length))
        }
    }

    override fun endElement(uri: String?, localName: String?, qName: String) = remembering { end(qName) }

    private fun end(qName: String) {
        characterCount = 0
        if (depth == 3 && collecting > 0) {
            val text = buffer.toString().trim()
            when (qName) {
                "display-name" -> if (text.isNotEmpty()) displayNames.add(text)
                "title" -> title.offer(text, language)
                "sub-title" -> subTitle.offer(text, language)
                "desc" -> description.offer(text, language)
            }
            collecting = 0
        } else if (depth == 2) {
            when (qName) {
                "channel" -> {
                    channelId?.let { listener.channel(XmltvChannel(it, displayNames.toList())) }
                    channelId = null
                }
                "programme" -> endProgramme()
            }
        }
        depth--
    }

    private fun endProgramme() {
        val channel = programmeChannel ?: return
        programmeChannel = null
        if (title.text.isEmpty()) return
        val stop = stopMs
        val programme = XmltvProgramme(
            channelId = channel,
            startMs = startMs,
            stopMs = if (stop == null) startMs else minOf(stop, startMs + XmltvParser.MAX_DURATION_MS),
            title = title.text,
            subTitle = subTitle.text,
            description = description.text,
        )
        if (stop == null) open[channel] = programme else listener.programme(programme)
    }

    private companion object {
        const val MAX_CHARACTERS_WITHOUT_ELEMENT = 1_000_000L
    }
}
