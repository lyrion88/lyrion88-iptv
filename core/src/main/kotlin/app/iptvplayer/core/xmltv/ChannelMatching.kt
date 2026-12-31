package app.iptvplayer.core.xmltv

import app.iptvplayer.core.Channel
import java.text.Normalizer

/** [key] ist der vergleichbare Teil des Namens, [country] der Code aus dem Vorsatz ("de"), falls es einen gab. */
data class ChannelName(val key: String, val country: String?)

private const val PIPES = "|┃│¦▎"

private val countries: Map<String, String> = buildMap {
    for (code in listOf(
        "de", "at", "ch", "uk", "us", "fr", "it", "es", "pt", "nl", "be", "pl", "tr", "gr", "ro", "bg", "hr", "rs",
        "ba", "si", "sk", "cz", "hu", "al", "ru", "ua", "se", "no", "dk", "fi", "ie", "ca", "au", "in", "ar", "br",
        "mx", "il", "ir", "pk", "lt", "lv", "ee", "is", "lu", "mk", "me", "xk", "cy", "mt",
    )) put(code, code)
    put("ger", "de")
    put("deu", "de")
    put("aut", "at")
    put("sui", "ch")
    put("usa", "us")
    put("gb", "uk")
    put("eng", "uk")
    put("fra", "fr")
    put("ita", "it")
    put("esp", "es")
    put("pol", "pl")
    put("tur", "tr")
}

/** Vorsätze, die wie Länderkürzel aussehen, aber keines sind. */
private val markers = setOf("vip", "hd", "fhd", "uhd", "sd", "4k", "raw")

private val qualities = setOf(
    "sd", "hd", "hd+", "fhd", "uhd", "4k", "8k", "hevc", "h264", "h265", "raw", "hdr", "fullhd",
    "720p", "1080p", "1080i", "2160p", "576p", "576i",
)

private val boxedPrefix = Regex("^[$PIPES]\\s*([A-Za-z0-9]{2,4})\\s*[$PIPES]")
private val bracketPrefix = Regex("^[\\[(]\\s*([A-Za-z0-9]{2,4})\\s*[\\])]")
// Ohne Klammern nur Großbuchstaben, damit "Sky: ..." stehen bleibt.
private val openPrefix = Regex("^([A-Z0-9]{2,4})(?:\\s*[$PIPES:]|\\s+-\\s)")

// Geschweifte Klammern maskiert, Androids Regex-Engine ist da strenger als die der JVM.
private val brackets = Regex("[\\[(\\{]([^\\[\\]()\\{\\}]*)[\\])\\}]")
private val marks = Regex("\\p{Mn}+")
private val separators = Regex("[^\\p{L}\\p{N}+]+")
private val phrases = listOf(
    Regex("\\bfull\\s*hd\\b") to " fullhd ",
    Regex("\\b(?:50|60)\\s*fps\\b") to " ",
    Regex("\\bh[\\s.]*26([45])\\b") to " h26$1 ",
)

/**
 * Macht Namen vergleichbar: ohne Länderkürzel, Qualitätsangaben, Klammerzusätze, Satzzeichen,
 * Akzente und Leerzeichen. Ziffern und "+" bleiben, weil sie andere Sender bezeichnen.
 */
fun channelName(raw: String): ChannelName {
    var text = stripSuperscripts(raw).trim()
    var country: String? = null
    while (true) {
        val match = boxedPrefix.find(text) ?: bracketPrefix.find(text) ?: openPrefix.find(text) ?: break
        val code = match.groupValues[1].lowercase()
        val known = countries[code]
        if (known == null && code !in markers) break
        val rest = text.substring(match.range.last + 1).trim()
        if (rest.isEmpty()) break
        country = country ?: known
        text = rest
    }

    text = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(marks, "").lowercase().replace("ß", "ss")
    text = brackets.replace(text) { match ->
        val inner = match.groupValues[1]
        // "(Backup)" fällt weg, "(+1)" oder "(2)" bezeichnen aber ein anderes Programm.
        val meaningful = tokens(inner).any { it !in qualities && it.any { c -> c.isDigit() || c == '+' } }
        if (meaningful) " $inner " else " "
    }

    // Qualitätsangaben stehen oft auch vor der Nummer ("Sport HD 1"), nur das erste Wort bleibt immer.
    val words = tokens(text).filterIndexed { index, word -> index == 0 || word !in qualities }
    return ChannelName(words.joinToString("").replace("+", "plus"), country)
}

private fun tokens(text: String): List<String> {
    var result = text
    for ((pattern, replacement) in phrases) result = pattern.replace(result, replacement)
    return result.split(separators).filter { it.isNotEmpty() }
}

/** Entfernt hochgestellte Zusätze wie "ᴴᴰ" oder "⁵⁰ᶠᵖˢ". Reine Ziffernfolgen wie "²" bleiben. */
private fun stripSuperscripts(text: String): String {
    if (text.all { it < '\u0280' }) return text
    val result = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        if (!isSuperscript(text[i])) {
            result.append(text[i++])
            continue
        }
        var end = i
        var letters = false
        while (end < text.length && isSuperscript(text[end])) {
            if (!text[end].isSuperscriptDigit()) letters = true
            end++
        }
        if (letters) result.append(' ') else result.append(text, i, end)
        i = end
    }
    return result.toString()
}

private fun Char.isSuperscriptDigit() = this in '\u2070'..'\u2079' || this == '\u00B2' || this == '\u00B3' || this == '\u00B9'

private fun isSuperscript(c: Char): Boolean =
    c in '\u02B0'..'\u02FF' || c in '\u1D00'..'\u1DBF' || c in '\u2070'..'\u209C' || c == '\u029C' || c == '\u0280' || c == '\uA730' ||
        c == '\u00B2' || c == '\u00B3' || c == '\u00B9'

private val idSuffix = Regex("\\.([A-Za-z]{2})$")

private val germanSpeaking = setOf("de", "at", "ch")

/**
 * Ordnet Sender des Anbieters XMLTV-Kanälen zu: erst über [Channel.epgId] genau, dann ohne Groß- und
 * Kleinschreibung, dann über den normalisierten Namen. Bleibt es mehrdeutig, gibt es keine Zuordnung,
 * denn ein falsches Programm ist schlimmer als keines.
 *
 * [hasData] entscheidet nur zwischen sonst gleichwertigen Kanälen.
 */
class EpgMatcher(epgChannels: List<XmltvChannel>, private val hasData: (String) -> Boolean = { false }) {
    private class Candidate(val id: String, val country: String?, val names: List<String>)

    private val ids = HashSet<String>()
    private val byLowerId = HashMap<String, MutableList<String>>()
    private val byName = HashMap<String, MutableList<Candidate>>()

    init {
        for (channel in epgChannels) {
            if (!ids.add(channel.id)) continue
            byLowerId.getOrPut(channel.id.lowercase()) { ArrayList(1) }.add(channel.id)
            if (channel.displayNames.isEmpty()) continue
            val names = channel.displayNames.map(::channelName)
            val country = idSuffix.find(channel.id)?.let { countries[it.groupValues[1].lowercase()] }
                ?: names.firstNotNullOfOrNull { it.country }
            val candidate = Candidate(channel.id, country, channel.displayNames)
            for (key in names.mapTo(HashSet()) { it.key }) {
                if (key.isNotEmpty()) byName.getOrPut(key) { ArrayList(1) }.add(candidate)
            }
        }
    }

    /** ID des XMLTV-Kanals oder null. */
    fun match(channel: Channel): String? {
        val epgId = channel.epgId?.trim().orEmpty()
        if (epgId.isNotEmpty()) {
            if (epgId in ids) return epgId
            byLowerId[epgId.lowercase()]?.let { same -> return same.firstOrNull(hasData) ?: same.first() }
        }
        return matchName(channel.name)
    }

    private fun matchName(name: String): String? {
        val wanted = channelName(name)
        var candidates: List<Candidate> = byName[wanted.key] ?: return null
        val country = wanted.country
        if (country != null) {
            // Deutschsprachige Länder teilen sich viele Sender, sonst zählt nur dasselbe Land.
            candidates = candidates.filter { it.country == country }
                .ifEmpty { candidates.filter { it.country == null } }
                .ifEmpty { candidates.filter { country in germanSpeaking && it.country in germanSpeaking } }
        }
        if (candidates.mapNotNullTo(HashSet()) { it.country }.size > 1) return null
        if (candidates.size > 1) {
            val literal = candidates.filter { c -> c.names.any { it.equals(name.trim(), ignoreCase = true) } }
            if (literal.isNotEmpty()) candidates = literal
        }
        return (candidates.firstOrNull { hasData(it.id) } ?: candidates.firstOrNull())?.id
    }
}
