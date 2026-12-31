package app.iptvplayer.core.xmltv

import java.io.EOFException
import java.io.InputStream
import java.io.PushbackInputStream
import java.io.Reader
import java.nio.charset.Charset

private const val HEADER = 256

/**
 * Dekodiert selbst, damit ungültige Bytes als Ersatzzeichen ankommen und nicht den Import abbrechen.
 */
internal fun xmlReader(input: InputStream): XmlCleaningReader {
    val pushback = PushbackInputStream(input, HEADER)
    val head = ByteArray(HEADER)
    var size = 0
    while (size < HEADER) {
        val read = pushback.read(head, size, HEADER - size)
        if (read < 0) break
        size += read
    }

    fun at(i: Int) = if (i < size) head[i].toInt() and 0xFF else -1

    var skip = 0
    val charset: Charset = when {
        at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF -> Charsets.UTF_8.also { skip = 3 }
        at(0) == 0xFF && at(1) == 0xFE -> Charsets.UTF_16LE.also { skip = 2 }
        at(0) == 0xFE && at(1) == 0xFF -> Charsets.UTF_16BE.also { skip = 2 }
        at(0) == '<'.code && at(1) == 0 -> Charsets.UTF_16LE
        at(0) == 0 && at(1) == '<'.code -> Charsets.UTF_16BE
        else -> declaredCharset(String(head, 0, size, Charsets.ISO_8859_1))
    }
    if (size > skip) pushback.unread(head, skip, size - skip)
    return XmlCleaningReader(pushback.reader(charset))
}

private val encodingDeclaration = Regex("""^\s*<\?xml[^>]*\bencoding\s*=\s*["']([A-Za-z0-9._\-]+)["']""")

private fun declaredCharset(head: String): Charset {
    val name = encodingDeclaration.find(head)?.groupValues?.get(1) ?: return Charsets.UTF_8
    return runCatching { Charset.forName(name) }.getOrDefault(Charsets.UTF_8)
}

/**
 * Repariert die häufigsten Fehler echter XMLTV-Dateien, an denen ein XML-Parser sonst scheitert:
 * Leerraum vor der Deklaration, nackte "&", Steuerzeichen und HTML-Entitäten ohne Deklaration.
 */
internal class XmlCleaningReader(private val source: Reader) : Reader() {
    private val input = CharArray(8192)
    private var inputSize = 0
    private var endOfInput = false

    // "&" wird im schlimmsten Fall zu fünf Zeichen.
    private val output = CharArray(input.size * 5 + 16)
    private var outputStart = 0
    private var outputEnd = 0

    private var mode = TEXT
    private var atStart = true

    private val tail = StringBuilder()

    /** Erstes Zeichen nach dem Leerraum, null bei leerem Dokument. */
    var firstCharacter: Char? = null
        private set

    /** Ob das Dokument bis zum Ende des Wurzelelements vorliegt. Liest dafür den Rest ein. */
    fun endsWithClosingRoot(): Boolean {
        val rest = CharArray(4096)
        try {
            while (read(rest, 0, rest.size) >= 0) continue
        } catch (_: EOFException) {
            return false
        }
        return "</tv" in tail
    }

    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (outputStart == outputEnd) {
            if (!process()) return -1
        }
        val count = minOf(len, outputEnd - outputStart)
        System.arraycopy(output, outputStart, cbuf, off, count)
        outputStart += count
        return count
    }

    // Der Parser schließt den Leser nach einem Fehler, der Rest wird aber noch gebraucht.
    // Der Strom gehört ohnehin dem Aufrufer.
    override fun close() = Unit

    private fun process(): Boolean {
        while (!endOfInput && inputSize <= LOOKAHEAD) {
            val read = source.read(input, inputSize, input.size - inputSize)
            if (read < 0) endOfInput = true else inputSize += read
        }
        if (inputSize == 0) return false

        outputStart = 0
        outputEnd = 0
        val limit = if (endOfInput) inputSize else inputSize - LOOKAHEAD
        var i = 0
        if (atStart) {
            while (i < limit && input[i] <= ' ') i++
            if (i < limit) {
                atStart = false
                firstCharacter = input[i]
            }
        }
        while (i < limit) {
            val c = input[i]
            when {
                c < ' ' && c != '\n' && c != '\r' && c != '\t' || c >= '\uFFFE' -> {
                    put(' ')
                    i++
                }
                mode == TEXT && c == '&' -> i = reference(i)
                mode == TEXT && c == '<' && matches(i, "<![CDATA[") -> {
                    mode = CDATA
                    i = copy(i, 9)
                }
                mode == TEXT && c == '<' && matches(i, "<!--") -> {
                    mode = COMMENT
                    i = copy(i, 4)
                }
                mode == CDATA && c == ']' && matches(i, "]]>") || mode == COMMENT && c == '-' && matches(i, "-->") -> {
                    mode = TEXT
                    i = copy(i, 3)
                }
                else -> {
                    put(c)
                    i++
                }
            }
        }
        System.arraycopy(input, i, input, 0, inputSize - i)
        inputSize -= i

        tail.appendRange(output, maxOf(0, outputEnd - TAIL), outputEnd)
        if (tail.length > TAIL) tail.delete(0, tail.length - TAIL)
        return true
    }

    private fun put(c: Char) {
        output[outputEnd++] = c
    }

    private fun put(text: String) {
        for (c in text) put(c)
    }

    private fun copy(from: Int, count: Int): Int {
        for (k in from until from + count) put(input[k])
        return from + count
    }

    private fun matches(at: Int, text: String): Boolean {
        if (at + text.length > inputSize) return false
        for (k in text.indices) if (input[at + k] != text[k]) return false
        return true
    }

    /** Behandelt das "&" an [at] und liefert die nächste Leseposition. */
    private fun reference(at: Int): Int {
        var end = at + 1
        val stop = minOf(inputSize, at + MAX_REFERENCE)
        while (end < stop && (input[end].isLetterOrDigit() || input[end] == '#')) end++
        if (end >= stop || input[end] != ';' || end == at + 1) {
            put("&amp;")
            return at + 1
        }
        val name = String(input, at + 1, end - at - 1)
        if (name[0] == '#') {
            val code = if (name.startsWith("#x")) name.substring(2).toIntOrNull(16) else name.substring(1).toIntOrNull()
            return when {
                code == null -> {
                    put("&amp;")
                    at + 1
                }
                isXmlCharacter(code) -> copy(at, end - at + 1)
                else -> {
                    put(' ')
                    end + 1
                }
            }
        }
        if ('#' in name || !name[0].isLetter()) {
            put("&amp;")
            return at + 1
        }
        val replacement = htmlEntities[name] ?: return copy(at, end - at + 1)
        // "&#8222;" ist kürzer als die Eingabe mal fünf, der Ausgabepuffer reicht also.
        put("&#$replacement;")
        return end + 1
    }

    private fun isXmlCharacter(code: Int) = code == 9 || code == 10 || code == 13 ||
        code in 0x20..0xD7FF || code in 0xE000..0xFFFD || code in 0x10000..0x10FFFF

    private companion object {
        const val TEXT = 0
        const val CDATA = 1
        const val COMMENT = 2
        const val MAX_REFERENCE = 32
        const val LOOKAHEAD = 40
        const val TAIL = 256

        val htmlEntities: Map<String, Int> = mapOf(
            "nbsp" to 160, "copy" to 169, "laquo" to 171, "reg" to 174, "deg" to 176, "middot" to 183, "raquo" to 187,
            "Auml" to 196, "Ouml" to 214, "Uuml" to 220, "szlig" to 223, "agrave" to 224, "aacute" to 225,
            "acirc" to 226, "auml" to 228, "ccedil" to 231, "egrave" to 232, "eacute" to 233, "ecirc" to 234,
            "iacute" to 237, "ntilde" to 241, "oacute" to 243, "ocirc" to 244, "ouml" to 246, "uacute" to 250,
            "uuml" to 252, "ndash" to 8211, "mdash" to 8212, "lsquo" to 8216, "rsquo" to 8217, "ldquo" to 8220,
            "rdquo" to 8221, "bdquo" to 8222, "hellip" to 8230, "euro" to 8364,
        )
    }
}
