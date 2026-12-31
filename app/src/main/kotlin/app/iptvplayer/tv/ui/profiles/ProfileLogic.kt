package app.iptvplayer.tv.ui.profiles

import app.iptvplayer.core.Profile

/** Ab so vielen Profilen lässt sich hier keines mehr anlegen. */
internal const val MAX_PROFILES = 8

/** Schlüssel der Fokusziele, die kein Profil sind. Profil-IDs sind UUIDs und stoßen damit nicht zusammen. */
internal const val NEW_KEY = "+new"
internal const val MANAGE_KEY = "+manage"

private const val JOINER = 0x200D

/**
 * Das erste sichtbare Zeichen des Namens, groß. Zusammengesetzte Zeichen (Familie, Flagge, Hautton) bleiben ganz.
 * Selbst zerlegt, weil Fire OS 6 die neueren Emoji-Folgen noch nicht kennt.
 */
internal fun initial(name: String): String {
    val text = name.trim()
    if (text.isEmpty()) return "?"
    val first = text.codePointAt(0)
    var end = Character.charCount(first)
    var flagOpen = isFlagLetter(first)
    while (end < text.length) {
        val next = text.codePointAt(end)
        if (next == JOINER && end + 1 < text.length) {
            end += 1 + Character.charCount(text.codePointAt(end + 1))
        } else if (extendsPrevious(next)) {
            end += Character.charCount(next)
        } else if (flagOpen && isFlagLetter(next)) {
            end += Character.charCount(next)
            flagOpen = false
        } else {
            break
        }
    }
    // Zeichenweise statt String.uppercase, das aus "ß" zwei Buchstaben machte.
    val upper = String(Character.toChars(Character.toUpperCase(first)))
    return upper + text.substring(Character.charCount(first), end)
}

private fun isFlagLetter(codePoint: Int) = codePoint in 0x1F1E6..0x1F1FF

private fun extendsPrevious(codePoint: Int): Boolean {
    // Hauttöne und die Buchstaben der Regionalflaggen.
    if (codePoint in 0x1F3FB..0x1F3FF || codePoint in 0xE0020..0xE007F) return true
    val type = Character.getType(codePoint)
    return type == Character.NON_SPACING_MARK.toInt() ||
        type == Character.COMBINING_SPACING_MARK.toInt() ||
        type == Character.ENCLOSING_MARK.toInt()
}

/** Die erste Farbe, die noch kein Profil hat, sind alle vergeben, reihum. */
internal fun freeColor(profiles: List<Profile>): Int {
    val used = profiles.mapTo(HashSet()) { it.color }
    return (0 until Profile.COLORS).firstOrNull { it !in used } ?: (profiles.size % Profile.COLORS)
}

/** Die erste Figur, die noch kein Profil hat, sind alle vergeben, reihum. */
internal fun freeFigure(profiles: List<Profile>): String {
    val used = profiles.mapTo(HashSet()) { it.avatar }
    val figures = ProfileFigure.entries
    return (figures.firstOrNull { it.id !in used } ?: figures[profiles.size % figures.size]).id
}

/**
 * Wohin der Fokus in der Auswahl gehört. [wanted] ist das zuletzt fokussierte oder gewünschte Ziel, null am Anfang.
 * Ist es verschwunden, rückt an [lastIndex] das nach, was jetzt dort steht. null ohne Profile.
 */
internal fun focusTarget(ids: List<String>, wanted: String?, lastIndex: Int, activeId: String): String? = when {
    ids.isEmpty() -> null
    wanted == null -> if (activeId in ids) activeId else ids.first()
    wanted == MANAGE_KEY || wanted in ids -> wanted
    wanted == NEW_KEY -> if (ids.size < MAX_PROFILES) NEW_KEY else ids.last()
    else -> ids[lastIndex.coerceIn(0, ids.lastIndex)]
}
