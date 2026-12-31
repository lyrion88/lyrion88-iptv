package app.iptvplayer.core.xmltv

import app.iptvplayer.core.EpgChannel
import app.iptvplayer.core.searchKey

/**
 * Sortiert die EPG-Kanaele fuer die Auswahl von Hand: die aehnlichsten Namen zuerst. Die Vorbereitung ist teuer
 * und gehoert nicht auf den Haupt-Thread, [search] danach ist billig.
 */
class EpgSuggestions(senderName: String, channels: List<EpgChannel>) {
    private val sender = channelName(senderName)
    private val senderPairs = pairs(sender.key)

    private class Ranked(val channel: EpgChannel, val score: Float, val text: String)

    private val ranked = channels.map { channel ->
        Ranked(channel, score(channel), searchKey((channel.names + channel.id).joinToString(" ")))
    }.sortedWith(compareByDescending<Ranked> { it.score }.thenBy { it.text })

    /** Alle Woerter der Anfrage muessen in Name oder Kennung vorkommen, die Rangfolge bleibt. */
    fun search(query: String): List<EpgChannel> {
        val words = searchKey(query).split(' ').filter { it.isNotEmpty() }
        return ranked.mapNotNull { r -> r.channel.takeIf { words.all { it in r.text } } }
    }

    private fun score(channel: EpgChannel): Float {
        var best = 0f
        var country: String? = idCountry(channel.id)
        for (name in channel.names.ifEmpty { listOf(channel.id.substringBeforeLast('.')) }) {
            val other = channelName(name)
            country = country ?: other.country
            best = maxOf(best, similarity(other.key))
        }
        if (best == 0f) return 0f
        // Bei gleich aehnlichen Namen zuerst das eigene Land, dann was schon Sendungen hat.
        if (country != null && country == sender.country) best += 0.05f
        if (channel.hasProgrammes) best += 0.01f
        return best
    }

    private fun similarity(key: String): Float {
        if (key.isEmpty() || sender.key.isEmpty()) return 0f
        if (key == sender.key) return 1f
        val other = pairs(key)
        var common = 0
        for (pair in senderPairs) if (pair in other) common++
        val total = senderPairs.size + other.size
        var score = if (total == 0) 0f else 2f * common / total
        if (key in sender.key || sender.key in key) score = maxOf(score, 0.6f)
        // "Sport 1" und "Sport 2" sehen sich aehnlich, sind aber verschiedene Sender.
        if (key.filter(Char::isDigit) != sender.key.filter(Char::isDigit)) score *= 0.7f
        return score.coerceAtMost(0.99f)
    }

    private fun idCountry(id: String): String? =
        id.substringAfterLast('.', "").lowercase().takeIf { it.length == 2 }

    private fun pairs(text: String): Set<String> = (0 until text.length - 1).mapTo(HashSet()) { text.substring(it, it + 2) }
}
