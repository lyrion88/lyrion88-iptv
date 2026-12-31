package app.iptvplayer.tv.ui.details

import app.iptvplayer.core.Episode
import app.iptvplayer.core.Season
import app.iptvplayer.core.SeriesDetails
import app.iptvplayer.core.WatchItem
import app.iptvplayer.data.user.WatchProgress

/** Staffel 0 sind die Specials. */
fun seasonName(number: Int): String = if (number == 0) "Specials" else "Staffel $number"

/** Staffeln mit Folgen in der Reihenfolge der Seite: aufsteigend, Specials zuletzt, Folgen nach Nummer. */
fun orderedSeasons(details: SeriesDetails): List<Season> = details.seasons
    .filter { it.episodes.isNotEmpty() }
    .sortedWith(compareBy({ it.number == 0 }, { it.number }))
    .map { season -> season.copy(episodes = season.episodes.sortedBy { it.number }) }

/**
 * Folge nach [episodeId], auch über Staffelgrenzen, für die automatische Wiedergabe. Null am Ende der Serie
 * oder bei unbekannter Folge. Aus der letzten Staffel geht es nicht in die Specials.
 */
fun nextEpisode(details: SeriesDetails, episodeId: String): Episode? =
    nextIn(orderedSeasons(details), episodeId)

private fun nextIn(seasons: List<Season>, episodeId: String): Episode? {
    seasons.forEachIndexed { s, season ->
        val e = season.episodes.indexOfFirst { it.id == episodeId }
        if (e < 0) return@forEachIndexed
        season.episodes.getOrNull(e + 1)?.let { return it }
        val next = seasons.getOrNull(s + 1) ?: return null
        return if (next.number == 0) null else next.episodes.first()
    }
    return null
}

/** Folge vor [episodeId], auch über Staffelgrenzen. Null am Anfang der Serie und am Anfang der Specials. */
fun previousEpisode(details: SeriesDetails, episodeId: String): Episode? {
    val seasons = orderedSeasons(details)
    seasons.forEachIndexed { s, season ->
        val e = season.episodes.indexOfFirst { it.id == episodeId }
        if (e < 0) return@forEachIndexed
        season.episodes.getOrNull(e - 1)?.let { return it }
        return if (season.number == 0) null else seasons.getOrNull(s - 1)?.episodes?.last()
    }
    return null
}

/** Wo eine Folge beginnt, zu der man im Player wechselt: an der gemerkten Stelle, sonst vorn. */
fun startOf(episode: Episode, positions: Map<String, WatchItem>): Long = positions[episode.id]
    ?.takeIf { WatchProgress.isResumable(it.positionMs, it.durationMs) }?.positionMs ?: 0

enum class ResumeKind { Play, Continue }

/** Was der Hauptknopf der Serie abspielt. */
data class ResumeTarget(val episode: Episode, val positionMs: Long, val kind: ResumeKind) {
    val label: String
        get() = when {
            kind == ResumeKind.Continue && episode.season == 0 -> "Special ${episode.number} fortsetzen"
            kind == ResumeKind.Continue -> "Folge ${episode.number} fortsetzen"
            episode.season == 0 -> "Special ${episode.number} abspielen"
            else -> "Staffel ${episode.season}, Folge ${episode.number} abspielen"
        }
}

/**
 * Die zuletzt gesehene angefangene Folge, sonst die nach der zuletzt zu Ende gesehenen, sonst die erste.
 * [seasons] kommt aus [orderedSeasons], [positions] aus `episodePositions`. Null ohne Folgen.
 */
fun resumeTarget(seasons: List<Season>, positions: Map<String, WatchItem>): ResumeTarget? {
    var resume: Episode? = null
    var resumeAt: WatchItem? = null
    var finished: Episode? = null
    var finishedAtMs = Long.MIN_VALUE
    for (season in seasons) {
        for (episode in season.episodes) {
            val item = positions[episode.id] ?: continue
            if (WatchProgress.isFinished(item.positionMs, item.durationMs)) {
                // ">=": bei gleicher Zeit zählt die spätere Folge.
                if (item.watchedAtMs >= finishedAtMs) {
                    finished = episode
                    finishedAtMs = item.watchedAtMs
                }
            } else if (WatchProgress.isStarted(item.positionMs)) {
                if (item.watchedAtMs >= (resumeAt?.watchedAtMs ?: Long.MIN_VALUE)) {
                    resume = episode
                    resumeAt = item
                }
            }
        }
    }
    if (resume != null) return ResumeTarget(resume, resumeAt!!.positionMs, ResumeKind.Continue)
    val next = finished?.let { nextIn(seasons, it.id) }
        ?: seasons.firstOrNull()?.episodes?.firstOrNull()
        ?: return null
    return ResumeTarget(next, 0, ResumeKind.Play)
}

/** Folge, die nach dem Player ausgewählt wird: die zuletzt gespielte, sonst die gestartete. */
fun focusAfterPlayback(positions: Map<String, WatchItem>, startedId: String, markAtStartMs: Long): String {
    // Der Player kann selbst weitergeschaltet haben. Neuer als beim Start ist nur, was er gespeichert hat.
    val newest = positions.values.maxByOrNull { it.watchedAtMs }
    return if (newest != null && newest.watchedAtMs > markAtStartMs) newest.id else startedId
}
