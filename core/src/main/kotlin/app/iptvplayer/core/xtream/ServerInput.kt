package app.iptvplayer.core.xtream

import java.net.URLDecoder

/** [serverUrl] hat die Form aus [app.iptvplayer.core.Account]. Zugangsdaten nur, wenn sie in der Adresse standen. */
data class ServerInput(
    val serverUrl: String,
    val username: String? = null,
    val password: String? = null,
    /** Ohne Angabe steht in [serverUrl] http. */
    val schemeGiven: Boolean = true,
) {
    override fun toString() = "ServerInput(***)"
}

private val scheme = Regex("^([a-z][a-z0-9+.-]*):/+", RegexOption.IGNORE_CASE)
private val hostName = Regex("[\\p{L}\\p{M}\\p{N}._-]+")
private val ipv6 = Regex("\\[[0-9a-f:.]+]")

/**
 * Macht aus der Eingabe des Nutzers eine Serveradresse. Auch ganze Adressen wie `…/get.php?username=…` sind erlaubt.
 * null, wenn sich kein Server erkennen laesst.
 */
fun parseServerInput(input: String): ServerInput? {
    var rest = input.trim()
    var protocol = "http"
    var schemeGiven = false
    // Mehrfach, weil ein vorbelegtes "http://" leicht doppelt getippt wird.
    while (true) {
        val match = scheme.find(rest) ?: break
        protocol = match.groupValues[1].lowercase()
        if (protocol != "http" && protocol != "https") return null
        schemeGiven = true
        rest = rest.substring(match.range.last + 1)
    }

    val end = rest.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) rest.length else it }
    val authority = rest.substring(0, end).substringAfterLast('@').lowercase()
    val host: String
    val portText: String
    if (authority.startsWith("[")) {
        val close = authority.indexOf(']')
        if (close < 0) return null
        host = authority.substring(0, close + 1)
        val tail = authority.substring(close + 1)
        if (tail.isNotEmpty() && !tail.startsWith(":")) return null
        portText = tail.removePrefix(":")
        if (!ipv6.matches(host)) return null
    } else {
        host = authority.substringBefore(':').trimEnd('.')
        portText = authority.substringAfter(':', "")
        if (!hostName.matches(host)) return null
    }
    val port = if (portText.isEmpty()) null else portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null

    val parameters = rest.substring(end).substringAfter('?', "").split('&').associate {
        it.substringBefore('=').lowercase() to decode(it.substringAfter('=', ""))
    }
    return ServerInput(
        serverUrl = "$protocol://$host" + (port?.let { ":$it" } ?: ""),
        username = parameters["username"]?.takeIf { it.isNotEmpty() },
        password = parameters["password"]?.takeIf { it.isNotEmpty() },
        schemeGiven = schemeGiven,
    )
}

private fun decode(text: String) = try {
    URLDecoder.decode(text, "UTF-8")
} catch (_: IllegalArgumentException) {
    text
}
