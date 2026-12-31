package app.iptvplayer.core.xtream

import app.iptvplayer.core.Programme
import app.iptvplayer.core.ProviderException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

private const val MAX_ANSWER = 1 shl 20
private const val MAX_ENTRIES = 50
private const val MAX_TITLE = 200
private const val MAX_DESCRIPTION = 600

private val base64Text = Regex("[A-Za-z0-9+/]+={0,2}")
private val lineBreaks = Regex("[\\r\\n]")

/**
 * Antwort von `get_short_epg`, aufsteigend und ohne Ueberschneidungen. Eintraege ohne Titel oder Zeitstempel fallen
 * weg: die Textfelder "start" und "end" stehen in der Ortszeit des Servers und sind ohne Zeitzone wertlos.
 * Wirft [ProviderException], wenn die Antwort gar kein Programm sein kann.
 */
fun parseShortEpg(input: InputStream, channelId: String): List<Programme> {
    val root = XtreamParser.document(input, MAX_ANSWER) ?: return emptyList()
    val listings: JsonElement? = if (root is JsonArray) root else root.obj()?.get("epg_listings")
    if (listings !is JsonArray) throw ProviderException.InvalidResponse()

    val sorted = listings.asSequence().take(MAX_ENTRIES).mapNotNull { element ->
        val entry = element.obj() ?: return@mapNotNull null
        val start = entry["start_timestamp"].epochMs() ?: entry["start"].epochMs()
        val end = entry["stop_timestamp"].epochMs() ?: entry["end_timestamp"].epochMs() ?: entry["end"].epochMs()
        val title = decoded(entry["title"].text()).replace(lineBreaks, " ").trim()
        if (start == null || end == null || end <= start || title.isEmpty()) return@mapNotNull null
        val description = decoded(entry["description"].text()).trim()
        Programme(channelId, start, end, title.take(MAX_TITLE), description.take(MAX_DESCRIPTION))
    }.sortedBy { it.startMs }.distinctBy { it.startMs }.toList()

    return sorted.mapIndexed { i, programme ->
        val next = sorted.getOrNull(i + 1)?.startMs
        if (next != null && next < programme.endMs) programme.copy(endMs = next) else programme
    }
}

/**
 * Titel und Beschreibung sind meist Base64, manchmal Klartext. Als Base64 gilt nur, was sich vollstaendig lesen
 * laesst und lesbaren UTF-8-Text ergibt, sonst bleibt der Text wie er ist.
 */
private fun decoded(text: String?): String {
    if (text == null) return ""
    val compact = text.replace(lineBreaks, "")
    if (compact.length % 4 != 0 || !base64Text.matches(compact)) return text
    return try {
        val bytes = Base64.Default.decode(compact)
        val result = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        if (result.any { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' }) text else result
    } catch (_: IllegalArgumentException) {
        text
    } catch (_: CharacterCodingException) {
        text
    }
}
