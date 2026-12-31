package app.iptvplayer.core.xtream

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Server liefern denselben Wert mal als Zahl, mal als Text, mal gar nicht. Keine dieser Funktionen wirft.

private val gaps = Regex("[\\s\\p{Z}\\p{Cc}\\u200B\\uFEFF]+")
private val yearPattern = Regex("(?<!\\d)(19|20)\\d{2}(?!\\d)")
private val safeId = Regex("[A-Za-z0-9_-]+")
private val safeExtension = Regex("[a-z0-9]{1,8}")

/** Text ohne Rand-Leerzeichen, null wenn leer, fehlend oder kein einfacher Wert. */
internal fun JsonElement?.text(): String? =
    if (this is JsonPrimitive && this !is JsonNull) content.trim().takeIf { it.isNotEmpty() } else null

/** Wie [text], zusaetzlich mit vereinheitlichten Zwischenraeumen. */
internal fun JsonElement?.line(): String? = text()?.replace(gaps, " ")?.trim()?.takeIf { it.isNotEmpty() }

/** Ein Text oder eine Liste von Texten. */
internal fun JsonElement?.joined(): String =
    if (this is JsonArray) mapNotNull { it.line() }.joinToString(", ") else line().orEmpty()

internal fun JsonElement?.long(): Long? = text()?.let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() }

internal fun JsonElement?.int(): Int? = long()?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

internal fun JsonElement?.flag(): Boolean? = when (text()?.lowercase()) {
    "1", "true" -> true
    "0", "false" -> false
    else -> null
}

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject

/** Kennungen landen in Stream-Adressen, deshalb nur harmlose Zeichen. */
internal fun JsonElement?.id(): String? {
    val text = text() ?: return null
    return text.removeSuffix(".0").takeIf { safeId.matches(it) }
}

internal fun JsonObject.categoryId(): String =
    this["category_id"].id() ?: (this["category_ids"] as? JsonArray)?.firstNotNullOfOrNull { it.id() } ?: ""

/** Erste brauchbare Bildadresse, der Wert darf eine Liste sein. */
internal fun JsonElement?.imageUrl(): String? {
    if (this is JsonArray) return firstNotNullOfOrNull { it.imageUrl() }
    val url = text() ?: return null
    return when {
        url.startsWith("//") -> "http:$url"
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true) -> url
        else -> null
    }
}

internal fun JsonObject.imageUrl(vararg keys: String): String? = keys.firstNotNullOfOrNull { this[it].imageUrl() }

internal fun JsonObject.year(): Int? = listOf("year", "releaseDate", "release_date", "releasedate")
    .firstNotNullOfOrNull { key -> this[key].text()?.let { yearPattern.find(it)?.value?.toInt() } }

/** 0 bis 10, eine Null heisst bei den Anbietern "nicht bewertet". */
internal fun JsonObject.rating(): Float? {
    fun read(key: String) = this[key].text()?.replace(',', '.')?.toFloatOrNull()?.takeIf { it > 0f }
    return (read("rating") ?: read("rating_5based")?.times(2))?.takeIf { it <= 10f }
}

/** Sekunden seit 1970, manche Server liefern schon Millisekunden. */
internal fun JsonElement?.epochMs(): Long? =
    long()?.takeIf { it > 0 }?.let { if (it < 100_000_000_000L) it * 1000 else it }

internal fun JsonElement?.extension(): String? =
    text()?.lowercase()?.removePrefix(".")?.takeIf { safeExtension.matches(it) }

internal fun JsonObject.durationMs(): Long? {
    this["duration_secs"].long()?.takeIf { it > 0 }?.let { return it * 1000 }
    val parts = this["duration"].text()?.split(':') ?: return null
    if (parts.size !in 2..3) return null
    val seconds = parts.fold(0L) { total, part -> total * 60 + (part.trim().toLongOrNull() ?: return null) }
    return seconds.takeIf { it > 0 }?.let { it * 1000 }
}
