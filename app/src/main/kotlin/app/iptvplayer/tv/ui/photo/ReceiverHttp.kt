package app.iptvplayer.tv.ui.photo

import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom

internal const val MAX_HEAD_BYTES = 8 * 1024
internal const val MAX_BODY_BYTES = 12 * 1024 * 1024

/** Ohne i, l, o, 0 und 1, weil man den Code vom Fernseher abtippt. */
internal const val CODE_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

internal fun newCode(random: SecureRandom = SecureRandom()): String =
    String(CharArray(6) { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] })

/** Eine Anfrage, die mit [status] abgewiesen wird. */
internal class HttpError(val status: Int) : IOException()

/** Kopf einer Anfrage, die Namen der Felder klein geschrieben. */
internal class RequestHead(val method: String, val path: String, val headers: Map<String, String>)

/** Liest bis zur Leerzeile und keinen Schritt weiter, der Rest ist der Körper. */
internal fun readHead(input: InputStream): RequestHead {
    val bytes = ByteArray(MAX_HEAD_BYTES)
    var size = 0
    while (true) {
        val next = input.read()
        if (next < 0) throw HttpError(400)
        // Sofort, sonst wartet ein Browser, der zuerst HTTPS versucht, bis zum Zeitlimit.
        if (size == 0 && next !in 'A'.code..'Z'.code) throw HttpError(400)
        if (size == MAX_HEAD_BYTES) throw HttpError(431)
        bytes[size++] = next.toByte()
        if (next == '\n'.code && size >= 4 && bytes[size - 2] == CR && bytes[size - 3] == LF && bytes[size - 4] == CR) break
    }
    val lines = String(bytes, 0, size - 4, Charsets.ISO_8859_1).split("\r\n")
    val start = lines.first().split(' ')
    if (start.size != 3 || !start[2].startsWith("HTTP/1.")) throw HttpError(400)
    val headers = HashMap<String, String>()
    for (line in lines.drop(1)) {
        val colon = line.indexOf(':')
        if (colon <= 0 || line[0] == ' ' || line[0] == '\t') throw HttpError(400)
        val name = line.substring(0, colon)
        if (name != name.trim()) throw HttpError(400)
        val previous = headers.put(name.lowercase(), line.substring(colon + 1).trim())
        // Doppelt wären sie mehrdeutig.
        if (previous != null && name.lowercase() in UNIQUE_HEADERS) throw HttpError(400)
    }
    return RequestHead(start[0], start[1], headers)
}

private const val CR = '\r'.code.toByte()
private const val LF = '\n'.code.toByte()
private val UNIQUE_HEADERS = setOf("host", "origin", "content-length", "transfer-encoding")

internal sealed interface Route {
    data object Page : Route
    class Upload(val length: Int) : Route

    /** [guess] zählt zu den Versuchen, den Code zu erraten. */
    class Reject(val status: Int, val guess: Boolean = false) : Route
}

/** [authority] ist die eigene Adresse als "192.168.0.2:40000", [code] der Zufallscode. */
internal fun route(head: RequestHead, authority: String, code: String): Route {
    // Zuerst: eine fremde Seite, die per DNS-Rebinding hierher zeigt, erfährt nichts über den Pfad.
    if (head.headers["host"] != authority) return Route.Reject(403)
    if (head.path != "/$code") return Route.Reject(404, guess = !isBrowserExtra(head.path))
    return when (head.method) {
        "GET" -> Route.Page
        "POST" -> upload(head, authority)
        else -> Route.Reject(405)
    }
}

/** Danach fragen Browser von selbst, auch wenn sich niemand vertippt hat. */
private fun isBrowserExtra(path: String): Boolean =
    path == "/favicon.ico" || path.startsWith("/apple-touch-icon")

private fun upload(head: RequestHead, authority: String): Route {
    val origin = head.headers["origin"]
    if (origin != null && origin != "http://$authority") return Route.Reject(403)
    val declared = head.headers["content-length"]
    if ("transfer-encoding" in head.headers || declared == null) return Route.Reject(411)
    if (declared.isEmpty() || declared.any { it !in '0'..'9' }) return Route.Reject(400)
    val length = declared.toLongOrNull() ?: return Route.Reject(413)
    return when {
        length == 0L -> Route.Reject(400)
        length > MAX_BODY_BYTES -> Route.Reject(413)
        else -> Route.Upload(length.toInt())
    }
}
