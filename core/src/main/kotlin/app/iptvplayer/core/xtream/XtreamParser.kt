package app.iptvplayer.core.xtream

import app.iptvplayer.core.AccountInfo
import app.iptvplayer.core.Category
import app.iptvplayer.core.Channel
import app.iptvplayer.core.Movie
import app.iptvplayer.core.ProviderException
import app.iptvplayer.core.Series
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeToSequence

/**
 * Ergebnis einer Listenabfrage. [isArray] ist false bei `{}`, `false`, `null` oder leerer Antwort: dann ist offen,
 * ob der Anbieter wirklich nichts hat. [elements] zaehlt die Eintraege der Liste, [accepted] die brauchbaren.
 */
data class ListResult(val isArray: Boolean, val elements: Int = 0, val accepted: Int = 0)

/**
 * Liest die Antworten von player_api.php. Listen werden Eintrag fuer Eintrag gelesen, kaputte Eintraege uebersprungen.
 * Wirft [ProviderException], reicht IOExceptions des Stroms durch.
 */
@OptIn(ExperimentalSerializationApi::class)
object XtreamParser {
    private val json = Json.Default

    /** Groesste Antwort, die als Ganzes gelesen wird, wenn keine Liste kommt oder bei der Anmeldung. */
    private const val MAX_OBJECT = 1 shl 20
    private const val MAX_LIST_OBJECT = 32 shl 20

    /** Antwort ohne `action`. Ein abgelaufener Zugang kommt als [AccountInfo.active] = false zurueck. */
    fun accountInfo(input: InputStream, nowMs: Long): AccountInfo {
        val root = document(input, MAX_OBJECT).obj() ?: throw invalid()
        return accountInfo(root, nowMs)
    }

    private fun accountInfo(root: JsonObject, nowMs: Long): AccountInfo {
        val user = root["user_info"].obj() ?: throw invalid()
        val auth = user["auth"].flag()
        if (auth == false) throw ProviderException.WrongCredentials()
        val status = user["status"].text()?.lowercase()
        if (auth == null && status == null) throw invalid()
        val expiresAtMs = user["exp_date"].epochMs()
        val formats = user["allowed_output_formats"]
        return AccountInfo(
            active = status !in setOf("expired", "banned", "disabled") && (expiresAtMs == null || expiresAtMs > nowMs),
            expiresAtMs = expiresAtMs,
            maxConnections = user["max_connections"].int()?.takeIf { it > 0 },
            outputFormats = (if (formats is JsonArray) formats else listOf(formats))
                .mapNotNull { it.line()?.lowercase() },
        )
    }

    fun categories(input: InputStream, onEach: (Category) -> Unit): ListResult = list(input) { entry, _ ->
        val id = entry["category_id"].id()
        val name = entry["category_name"].line()
        if (id == null || name == null) return@list false
        onEach(Category(id, name))
        true
    }

    fun channels(input: InputStream, onEach: (Channel) -> Unit): ListResult = list(input) { entry, position ->
        val id = entry["stream_id"].id()
        val name = entry["name"].line()
        if (id == null || name == null) return@list false
        onEach(
            Channel(
                id = id,
                number = entry["num"].int() ?: (position + 1),
                name = name,
                categoryId = entry.categoryId(),
                logoUrl = entry.imageUrl("stream_icon"),
                epgId = entry["epg_channel_id"].text(),
            ),
        )
        true
    }

    fun movies(input: InputStream, onEach: (Movie) -> Unit): ListResult = list(input) { entry, _ ->
        val id = entry["stream_id"].id()
        val title = entry["name"].line() ?: entry["title"].line()
        if (id == null || title == null) return@list false
        onEach(
            Movie(
                id = id,
                title = title,
                categoryId = entry.categoryId(),
                posterUrl = entry.imageUrl("stream_icon", "cover"),
                year = entry.year(),
                rating = entry.rating(),
                addedAtMs = entry["added"].epochMs() ?: 0,
                extension = entry["container_extension"].extension() ?: "mp4",
            ),
        )
        true
    }

    fun series(input: InputStream, onEach: (Series) -> Unit): ListResult = list(input) { entry, _ ->
        val id = entry["series_id"].id()
        val title = entry["name"].line() ?: entry["title"].line()
        if (id == null || title == null) return@list false
        onEach(
            Series(
                id = id,
                title = title,
                categoryId = entry.categoryId(),
                posterUrl = entry.imageUrl("cover", "stream_icon"),
                backdropUrl = entry.imageUrl("backdrop_path"),
                description = entry["plot"].text() ?: entry["description"].text().orEmpty(),
                genre = entry["genre"].joined(),
                year = entry.year(),
                rating = entry.rating(),
                updatedAtMs = entry["last_modified"].epochMs() ?: 0,
            ),
        )
        true
    }

    private fun list(input: InputStream, accept: (JsonObject, Int) -> Boolean): ListResult {
        val stream = BufferedInputStream(input)
        if (peek(stream) != '['.code) return noList(stream, accept)

        var elements = 0
        var accepted = 0
        // Nur das Lesen wird uebersetzt, Fehler aus [accept] sollen unveraendert ankommen.
        val iterator = reading {
            json.decodeToSequence(stream, JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED).iterator()
        }
        while (reading { iterator.hasNext() }) {
            val entry = reading { iterator.next() }.obj()
            elements++
            if (entry != null && accept(entry, accepted)) accepted++
        }
        return ListResult(isArray = true, elements = elements, accepted = accepted)
    }

    private fun noList(stream: InputStream, accept: (JsonObject, Int) -> Boolean): ListResult {
        val text = bytes(stream, MAX_LIST_OBJECT).toString(Charsets.UTF_8).trim()
        if (text in setOf("", "{}", "false", "null", "\"\"")) return ListResult(isArray = false)
        val root = reading { json.parseToJsonElement(text) }.obj() ?: throw invalid()
        if (root.isEmpty()) return ListResult(isArray = false)
        // PHP macht aus Listen mit Luecken ein Objekt mit Nummern als Schluessel.
        if (root.keys.all { it.toIntOrNull() != null }) {
            var accepted = 0
            for (entry in root.values) if (entry is JsonObject && accept(entry, accepted)) accepted++
            return ListResult(isArray = true, elements = root.size, accepted = accepted)
        }
        // Abgelehnte oder abgelaufene Zugaenge antworten auf jede Abfrage mit ihrem user_info.
        if (!accountInfo(root, System.currentTimeMillis()).active) throw ProviderException.AccountInactive()
        throw invalid()
    }

    /** Ganze Antwort als Baum, null bei leerer Antwort. */
    internal fun document(input: InputStream, limit: Int): JsonElement? {
        val stream = BufferedInputStream(input)
        val first = peek(stream)
        if (first < 0) return null
        // Fehlerseiten in HTML sofort verwerfen.
        if (first != '{'.code && first != '['.code) {
            val text = bytes(stream, 16).toString(Charsets.UTF_8).trim()
            if (text == "false" || text == "null" || text == "\"\"") return null
            throw invalid()
        }
        val text = bytes(stream, limit).toString(Charsets.UTF_8)
        return reading { json.parseToJsonElement(text) }
    }

    /** Ueberspringt BOM und Leerraum, liefert das naechste Zeichen ohne es zu verbrauchen. */
    private fun peek(stream: BufferedInputStream): Int {
        while (true) {
            stream.mark(1)
            val next = stream.read()
            val skip = next == ' '.code || next == '\n'.code || next == '\r'.code || next == '\t'.code ||
                next == 0xEF || next == 0xBB || next == 0xBF
            if (!skip) {
                if (next >= 0) stream.reset()
                return next
            }
        }
    }

    private fun bytes(stream: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) return out.toByteArray()
            out.write(buffer, 0, read)
            if (out.size() > limit) throw invalid()
        }
    }

    private inline fun <T> reading(block: () -> T): T = try {
        block()
    } catch (_: IllegalArgumentException) {
        // Ohne Ursache: die Meldung zitiert die Antwort, und darin koennen Zugangsdaten stehen.
        throw invalid()
    }

    private fun invalid() = ProviderException.InvalidResponse()
}
