package app.iptvplayer.core

import java.text.Normalizer

private val marks = Regex("\\p{Mn}+")

// "ue" nach a, e und q ist kein Umlaut: blaue, Feuer, Quer.
private val spelledOut = Regex("(?<=[ao])e|(?<=u)(?<![aeq]u)e")

/**
 * Kleinschreibung ohne Akzente und Umlautpunkte, "ß" wird "ss". "loewe", "löwe" und "lowe" ergeben dasselbe,
 * weil Anbieter wie Nutzer beide Schreibweisen verwenden.
 */
fun searchKey(text: String): String =
    Normalizer.normalize(text.lowercase().replace("ß", "ss"), Normalizer.Form.NFD)
        .replace(marks, "")
        .replace(spelledOut, "")

/** Treffer, wenn jedes Wort der Anfrage irgendwo im Namen steht. Leere Anfrage liefert alles. */
fun <T> List<T>.search(query: String, name: (T) -> String): List<T> {
    val words = searchKey(query).split(' ').filter { it.isNotEmpty() }
    if (words.isEmpty()) return this
    return filter { item -> searchKey(name(item)).let { key -> words.all { it in key } } }
}
