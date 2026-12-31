package app.iptvplayer.tv.ui.settings

import app.iptvplayer.tv.ui.player.OptionGroup
import app.iptvplayer.tv.ui.player.PictureMode
import app.iptvplayer.tv.ui.player.PlayerDefaults
import app.iptvplayer.tv.ui.player.PlayerOption
import java.util.Locale

private val LANGUAGES = listOf("de", "en", "fr", "it", "es", "pl", "tr", "ru")

private const val UNTIL_EXIT = "Im Player lässt es sich jederzeit umstellen. Das gilt dann, bis du ihn verlässt."

private fun languages(selected: String?, choose: (String?) -> Unit) = LANGUAGES.map { code ->
    val name = Locale.forLanguageTag(code).getDisplayLanguage(Locale.GERMAN)
    PlayerOption(name, selected == code) { choose(code) }
}

internal fun audioLanguageGroup(defaults: PlayerDefaults): OptionGroup {
    val none = PlayerOption("Vorgabe des Anbieters", defaults.audioLanguage == null) { defaults.audioLanguage = null }
    return OptionGroup(
        "Bevorzugte Tonsprache",
        languages(defaults.audioLanguage) { defaults.audioLanguage = it } + none,
        note = "Fehlt sie, läuft die Vorgabe des Anbieters. $UNTIL_EXIT",
    )
}

internal fun subtitleGroup(defaults: PlayerDefaults): OptionGroup {
    val off = PlayerOption("Aus", defaults.subtitleLanguage == null) { defaults.subtitleLanguage = null }
    return OptionGroup(
        "Untertitel",
        listOf(off) + languages(defaults.subtitleLanguage) { defaults.subtitleLanguage = it },
        note = "Erscheinen von selbst, wenn es sie in dieser Sprache gibt. $UNTIL_EXIT",
    )
}

internal fun screenRateGroup(defaults: PlayerDefaults) = OptionGroup(
    "Bildrate anpassen",
    listOf(true to "An", false to "Aus").map { (on, title) ->
        PlayerOption(title, defaults.matchScreenRate == on) { defaults.matchScreenRate = on }
    },
    note = "Stellt den Fernseher vor dem Start auf die Bildrate, damit nichts ruckelt. Dabei wird er kurz schwarz, und Soundbar oder Fernseher zeigen neu an, was sie empfangen.",
)

internal fun pictureGroup(defaults: PlayerDefaults) = OptionGroup(
    "Bildformat",
    PictureMode.entries.map { mode -> PlayerOption(mode.title, defaults.pictureMode == mode) { defaults.pictureMode = mode } },
    note = "„Automatisch“ erkennt das Format und blendet schwarze Balken aus. $UNTIL_EXIT",
)
