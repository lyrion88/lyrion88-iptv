package app.iptvplayer.core.playback

import java.util.Locale

/** Kuerzel, die Java nicht kennt, aber in Dateien stehen. */
private val BIBLIOGRAPHIC = mapOf("de" to "ger", "fr" to "fre", "nl" to "dut", "cs" to "cze", "el" to "gre", "ro" to "rum")

/** Ob der Name einer Tonspur die Sprache [code] ("de") nennt, auf Deutsch, Englisch, in ihr selbst oder als Kuerzel. */
fun namesLanguage(label: String?, code: String): Boolean {
    if (label.isNullOrBlank()) return false
    val language = Locale.forLanguageTag(code)
    val names = setOfNotNull(
        code,
        language.isO3Language,
        BIBLIOGRAPHIC[code],
        language.getDisplayLanguage(Locale.GERMAN),
        language.getDisplayLanguage(Locale.ENGLISH),
        language.getDisplayLanguage(language),
    ).mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
    return label.lowercase(Locale.ROOT).split(Regex("[^\\p{L}]+")).any { it in names }
}
