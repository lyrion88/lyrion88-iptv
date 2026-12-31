package app.iptvplayer.tv.ui.details

import app.iptvplayer.core.ProviderException
import java.util.Locale

private const val SEPARATOR = " · "

/** "1 Std. 52 Min.", auf Minuten gerundet. Leer, wenn die Dauer unbekannt ist. */
fun formatDuration(durationMs: Long?): String {
    if (durationMs == null || durationMs <= 0) return ""
    val minutes = ((durationMs + 30_000) / 60_000).coerceAtLeast(1)
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours == 0L -> "$rest Min."
        rest == 0L -> "$hours Std."
        else -> "$hours Std. $rest Min."
    }
}

/** Stelle im Film als "0:42:10". */
fun formatTimecode(positionMs: Long): String {
    val seconds = positionMs.coerceAtLeast(0) / 1000
    return String.format(Locale.GERMANY, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}

/** "★ 7,8" bei einer Bewertung von 0 bis 10, sonst leer. 0 heißt bei den Anbietern "keine". */
fun formatRating(rating: Float?): String =
    if (rating == null || rating <= 0f) "" else String.format(Locale.GERMANY, "★ %.1f", rating)

private fun metaLine(vararg parts: String): String = parts.filter { it.isNotBlank() }.joinToString(SEPARATOR)

private fun formatYear(year: Int?): String = if (year == null || year <= 0) "" else year.toString()

fun movieMeta(year: Int?, durationMs: Long?, genre: String, rating: Float?): String =
    metaLine(formatYear(year), formatDuration(durationMs), genre, formatRating(rating))

/** [seasons] ohne Specials, 0 solange unbekannt. */
fun seriesMeta(year: Int?, seasons: Int, genre: String, rating: Float?): String {
    val count = when {
        seasons <= 0 -> ""
        seasons == 1 -> "1 Staffel"
        else -> "$seasons Staffeln"
    }
    return metaLine(formatYear(year), count, genre, formatRating(rating))
}

fun episodeMeta(season: Int, episode: Int, durationMs: Long?): String =
    metaLine(seasonName(season), "Folge $episode", formatDuration(durationMs))

fun errorText(error: ProviderException): String = when (error) {
    is ProviderException.WrongCredentials -> "Der Anbieter hat die Anmeldung abgelehnt."
    is ProviderException.AccountInactive -> "Der Zugang ist abgelaufen oder gesperrt."
    is ProviderException.Unreachable -> "Der Server ist nicht erreichbar."
    is ProviderException.InvalidResponse -> "Der Server hat unerwartet geantwortet."
}
